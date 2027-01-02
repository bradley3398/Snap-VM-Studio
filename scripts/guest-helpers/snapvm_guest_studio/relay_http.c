#include "studio_common.h"
#include <wincrypt.h>

/* MinGW-w64 gates CALG_SHA_256 behind _WIN32_WINNT >= 0x0502; Studio targets 0x0501 (XP SP3+). */
#ifndef CALG_SHA_256
#define CALG_SHA_256 0x0000800c
#endif
#ifndef PROV_RSA_AES
#define PROV_RSA_AES 24
#endif

static bool g_wsaStarted = false;

bool Relay_InitWinsock(void) {
    if (g_wsaStarted) return true;
    WSADATA wd;
    if (WSAStartup(MAKEWORD(2, 2), &wd) == 0) {
        g_wsaStarted = true;
        return true;
    }
    return false;
}

void Relay_CleanupWinsock(void) {
    if (g_wsaStarted) {
        WSACleanup();
        g_wsaStarted = false;
    }
}

void Http_Free(HttpResponse *resp) {
    if (!resp) return;
    if (resp->body) {
        free(resp->body);
        resp->body = NULL;
    }
    resp->bodyLen = 0;
}

void Utf8ToWide(const char *src, wchar_t *dst, size_t dstCap) {
    if (!dst || dstCap == 0) return;
    dst[0] = 0;
    if (!src || !src[0]) return;
    MultiByteToWideChar(CP_UTF8, 0, src, -1, dst, (int)dstCap);
    dst[dstCap - 1] = 0;
}

void WideToUtf8(const wchar_t *src, char *dst, size_t dstCap) {
    if (!dst || dstCap == 0) return;
    dst[0] = 0;
    if (!src || !src[0]) return;
    WideCharToMultiByte(CP_UTF8, 0, src, -1, dst, (int)dstCap, NULL, NULL);
    dst[dstCap - 1] = 0;
}

void UrlEncodeComponent(const char *src, char *dst, size_t dstCap) {
    if (!dst || dstCap == 0) return;
    size_t j = 0;
    static const char hex[] = "0123456789ABCDEF";
    for (size_t i = 0; src && src[i] && j + 4 < dstCap; i++) {
        unsigned char c = (unsigned char)src[i];
        if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') ||
            (c >= '0' && c <= '9') || c == '-' || c == '_' || c == '.' || c == '~' || c == '/') {
            dst[j++] = (char)c;
        } else {
            dst[j++] = '%';
            dst[j++] = hex[(c >> 4) & 0xF];
            dst[j++] = hex[c & 0xF];
        }
    }
    dst[j] = 0;
}

static SOCKET ConnectRelaySocket(int timeoutMs) {
    if (!g_wsaStarted && !Relay_InitWinsock()) return INVALID_SOCKET;
    SOCKET s = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    if (s == INVALID_SOCKET) return INVALID_SOCKET;

    DWORD tv = (DWORD)((timeoutMs > 0) ? timeoutMs : 4000);
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, (const char *)&tv, sizeof(tv));
    setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, (const char *)&tv, sizeof(tv));

    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port   = htons((unsigned short)STUDIO_RELAY_PORT);
    addr.sin_addr.s_addr = inet_addr(STUDIO_RELAY_HOST);

    if (connect(s, (struct sockaddr *)&addr, sizeof(addr)) != 0) {
        closesocket(s);
        return INVALID_SOCKET;
    }
    return s;
}

static bool SendAll(SOCKET s, const char *buf, size_t len) {
    size_t sent = 0;
    while (sent < len) {
        int chunk = (len - sent > 32768) ? 32768 : (int)(len - sent);
        int n = send(s, buf + sent, chunk, 0);
        if (n <= 0) return false;
        sent += (size_t)n;
    }
    return true;
}

bool Relay_Request(const char *method, const char *path, const void *reqBody, size_t reqLen,
                   const char *contentType, HttpResponse *outResp, int timeoutMs) {
    if (!outResp) return false;
    memset(outResp, 0, sizeof(*outResp));

    SOCKET s = ConnectRelaySocket(timeoutMs);
    if (s == INVALID_SOCKET) return false;

    char hdr[1024];
    int hlen = _snprintf(
        hdr, sizeof(hdr) - 1,
        "%s %s HTTP/1.1\r\n"
        "Host: %s:%d\r\n"
        "Connection: close\r\n"
        "User-Agent: SnapVMGuestStudio/2.0\r\n"
        "%s%s%s"
        "Content-Length: %I64u\r\n\r\n",
        method ? method : "GET",
        path ? path : "/",
        STUDIO_RELAY_HOST, STUDIO_RELAY_PORT,
        contentType ? "Content-Type: " : "",
        contentType ? contentType : "",
        contentType ? "\r\n" : "",
        (unsigned __int64)reqLen);
    hdr[sizeof(hdr) - 1] = 0;

    if (hlen <= 0 || !SendAll(s, hdr, (size_t)hlen)) {
        closesocket(s);
        return false;
    }
    if (reqBody && reqLen > 0 && !SendAll(s, (const char *)reqBody, reqLen)) {
        closesocket(s);
        return false;
    }

    size_t cap = 16384;
    size_t total = 0;
    char *raw = (char *)malloc(cap);
    if (!raw) {
        closesocket(s);
        return false;
    }
    for (;;) {
        if (total + 8192 >= cap) {
            if (cap >= 16 * 1024 * 1024) break;
            cap *= 2;
            char *nb = (char *)realloc(raw, cap);
            if (!nb) {
                free(raw);
                closesocket(s);
                return false;
            }
            raw = nb;
        }
        int n = recv(s, raw + total, 8192, 0);
        if (n <= 0) break;
        total += (size_t)n;
    }
    closesocket(s);
    raw[total] = 0;

    char *sep = strstr(raw, "\r\n\r\n");
    if (!sep) {
        free(raw);
        return false;
    }
    /* Parse HTTP status line */
    char *sp = strchr(raw, ' ');
    if (sp) outResp->statusCode = atoi(sp + 1);

    size_t hdrBytes = (size_t)(sep - raw) + 4;
    size_t bodyBytes = (total > hdrBytes) ? (total - hdrBytes) : 0;
    outResp->body = (char *)malloc(bodyBytes + 1);
    if (!outResp->body) {
        free(raw);
        return false;
    }
    if (bodyBytes > 0) memcpy(outResp->body, raw + hdrBytes, bodyBytes);
    outResp->body[bodyBytes] = 0;
    outResp->bodyLen = bodyBytes;
    free(raw);
    return outResp->statusCode > 0;
}

bool Relay_DownloadToFile(const char *path, const wchar_t *destPath,
                          void (*progressCb)(int64_t got, int64_t total, void *ctx), void *ctx,
                          int64_t *outBytes) {
    if (outBytes) *outBytes = 0;
    SOCKET s = ConnectRelaySocket(15000);
    if (s == INVALID_SOCKET) return false;

    char hdr[1024];
    int hlen = _snprintf(hdr, sizeof(hdr) - 1,
        "GET %s HTTP/1.1\r\nHost: %s:%d\r\nConnection: close\r\nUser-Agent: SnapVMGuestStudio/2.0\r\n\r\n",
        path, STUDIO_RELAY_HOST, STUDIO_RELAY_PORT);
    if (hlen <= 0 || !SendAll(s, hdr, (size_t)hlen)) {
        closesocket(s);
        return false;
    }

    char hbuf[8192];
    size_t hgot = 0;
    char *sep = NULL;
    while (hgot < sizeof(hbuf) - 1) {
        int n = recv(s, hbuf + hgot, (int)(sizeof(hbuf) - 1 - hgot), 0);
        if (n <= 0) break;
        hgot += (size_t)n;
        hbuf[hgot] = 0;
        sep = strstr(hbuf, "\r\n\r\n");
        if (sep) break;
    }
    if (!sep) {
        closesocket(s);
        return false;
    }

    int status = 0;
    char *sp = strchr(hbuf, ' ');
    if (sp) status = atoi(sp + 1);
    if (status < 200 || status >= 300) {
        closesocket(s);
        return false;
    }

    int64_t contentLen = -1;
    char *cl = strstr(hbuf, "Content-Length:");
    if (!cl) cl = strstr(hbuf, "content-length:");
    if (cl && cl < sep) {
        contentLen = _atoi64(cl + 15);
    }

    HANDLE hf = CreateFileW(destPath, GENERIC_WRITE, 0, NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
    if (hf == INVALID_HANDLE_VALUE) {
        closesocket(s);
        return false;
    }

    size_t hdrBytes = (size_t)(sep - hbuf) + 4;
    int64_t writtenTotal = 0;
    if (hgot > hdrBytes) {
        DWORD wr = 0;
        WriteFile(hf, hbuf + hdrBytes, (DWORD)(hgot - hdrBytes), &wr, NULL);
        writtenTotal += wr;
    }
    if (progressCb) progressCb(writtenTotal, contentLen, ctx);

    char chunk[32768];
    for (;;) {
        int n = recv(s, chunk, sizeof(chunk), 0);
        if (n <= 0) break;
        DWORD wr = 0;
        if (!WriteFile(hf, chunk, (DWORD)n, &wr, NULL)) break;
        writtenTotal += wr;
        if (progressCb) progressCb(writtenTotal, contentLen, ctx);
    }

    CloseHandle(hf);
    closesocket(s);
    if (outBytes) *outBytes = writtenTotal;
    return writtenTotal > 0;
}

static bool ExtractHeaderValueCI(const char *headers, const char *hdrEnd, const char *name, char *out, size_t outCap) {
    if (!headers || !hdrEnd || !name || !out || outCap == 0) return false;
    out[0] = 0;
    size_t nlen = strlen(name);
    const char *p = headers;
    while (p < hdrEnd) {
        const char *lineEnd = strstr(p, "\r\n");
        if (!lineEnd || lineEnd > hdrEnd) lineEnd = hdrEnd;
        size_t llen = (size_t)(lineEnd - p);
        if (llen > nlen + 1 && _strnicmp(p, name, nlen) == 0 && p[nlen] == ':') {
            const char *val = p + nlen + 1;
            while (val < lineEnd && (*val == ' ' || *val == '\t')) val++;
            size_t vlen = (size_t)(lineEnd - val);
            while (vlen > 0 && (val[vlen - 1] == ' ' || val[vlen - 1] == '\t')) vlen--;
            if (vlen >= outCap) vlen = outCap - 1;
            memcpy(out, val, vlen);
            out[vlen] = 0;
            return vlen > 0;
        }
        if (lineEnd == hdrEnd) break;
        p = lineEnd + 2;
    }
    return false;
}

static bool ComputeFileSha256Hex(const wchar_t *path, char *outHex, size_t outCap) {
    if (!path || !outHex || outCap < 65) return false;
    outHex[0] = 0;

    HCRYPTPROV hProv = 0;
    HCRYPTHASH hHash = 0;
    if (!CryptAcquireContextW(&hProv, NULL, NULL, PROV_RSA_AES, CRYPT_VERIFYCONTEXT)) {
        return false; /* Graceful skip on legacy XP CSPs without SHA-256 */
    }
    if (!CryptCreateHash(hProv, CALG_SHA_256, 0, 0, &hHash)) {
        CryptReleaseContext(hProv, 0);
        return false;
    }
    HANDLE hf = CreateFileW(path, GENERIC_READ, FILE_SHARE_READ, NULL, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
    if (hf == INVALID_HANDLE_VALUE) {
        CryptDestroyHash(hHash);
        CryptReleaseContext(hProv, 0);
        return false;
    }
    BYTE buf[32768];
    DWORD rd = 0;
    bool ok = true;
    while (ReadFile(hf, buf, sizeof(buf), &rd, NULL) && rd > 0) {
        if (!CryptHashData(hHash, buf, rd, 0)) {
            ok = false;
            break;
        }
    }
    CloseHandle(hf);

    if (ok) {
        BYTE digest[32];
        DWORD dlen = sizeof(digest);
        if (CryptGetHashParam(hHash, HP_HASHVAL, digest, &dlen, 0) && dlen == 32) {
            static const char hex[] = "0123456789abcdef";
            for (DWORD i = 0; i < 32; i++) {
                outHex[i * 2]     = hex[(digest[i] >> 4) & 0xF];
                outHex[i * 2 + 1] = hex[digest[i] & 0xF];
            }
            outHex[64] = 0;
        } else {
            ok = false;
        }
    }
    CryptDestroyHash(hHash);
    CryptReleaseContext(hProv, 0);
    return ok;
}

bool Relay_DownloadPackageVerified(const char *pkgId, const wchar_t *destPath,
                                   void (*progressCb)(int64_t got, int64_t total, void *ctx), void *ctx,
                                   int64_t *outBytes, bool *outShaOk, char *outShaHex, size_t outShaCap) {
    if (outBytes) *outBytes = 0;
    if (outShaOk) *outShaOk = true;
    if (outShaHex && outShaCap > 0) outShaHex[0] = 0;
    if (!pkgId || !pkgId[0] || !destPath || !destPath[0]) return false;

    char encId[128] = {0};
    char path[256] = {0};
    UrlEncodeComponent(pkgId, encId, sizeof(encId));
    _snprintf(path, sizeof(path) - 1, "/api/download?id=%s", encId);

    SOCKET s = ConnectRelaySocket(30000);
    if (s == INVALID_SOCKET) return false;

    char hdr[1024];
    int hlen = _snprintf(hdr, sizeof(hdr) - 1,
        "GET %s HTTP/1.1\r\nHost: %s:%d\r\nConnection: close\r\nUser-Agent: SnapVMGuestStudio/2.0\r\n\r\n",
        path, STUDIO_RELAY_HOST, STUDIO_RELAY_PORT);
    if (hlen <= 0 || !SendAll(s, hdr, (size_t)hlen)) {
        closesocket(s);
        return false;
    }

    char hbuf[8192];
    size_t hgot = 0;
    char *sep = NULL;
    while (hgot < sizeof(hbuf) - 1) {
        int n = recv(s, hbuf + hgot, (int)(sizeof(hbuf) - 1 - hgot), 0);
        if (n <= 0) break;
        hgot += (size_t)n;
        hbuf[hgot] = 0;
        sep = strstr(hbuf, "\r\n\r\n");
        if (sep) break;
    }
    if (!sep) {
        closesocket(s);
        return false;
    }

    int status = 0;
    char *sp = strchr(hbuf, ' ');
    if (sp) status = atoi(sp + 1);
    if (status < 200 || status >= 300) {
        closesocket(s);
        return false;
    }

    int64_t contentLen = -1;
    char clVal[64] = {0};
    if (ExtractHeaderValueCI(hbuf, sep, "Content-Length", clVal, sizeof(clVal))) {
        contentLen = _atoi64(clVal);
    }

    char expectedSha[80] = {0};
    ExtractHeaderValueCI(hbuf, sep, "X-SnapVM-SHA256", expectedSha, sizeof(expectedSha));
    if (outShaHex && outShaCap > 0 && expectedSha[0]) {
        snprintf(outShaHex, outShaCap, "%s", expectedSha);
    }

    wchar_t partPath[MAX_PATH];
    _snwprintf(partPath, MAX_PATH - 1, L"%s.part", destPath);
    partPath[MAX_PATH - 1] = 0;

    HANDLE hf = CreateFileW(partPath, GENERIC_WRITE, 0, NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
    if (hf == INVALID_HANDLE_VALUE) {
        closesocket(s);
        return false;
    }

    size_t hdrBytes = (size_t)(sep - hbuf) + 4;
    int64_t writtenTotal = 0;
    bool writeOk = true;
    if (hgot > hdrBytes) {
        DWORD wr = 0;
        if (!WriteFile(hf, hbuf + hdrBytes, (DWORD)(hgot - hdrBytes), &wr, NULL)) {
            writeOk = false;
        } else {
            writtenTotal += wr;
        }
    }
    if (progressCb) progressCb(writtenTotal, contentLen, ctx);

    char chunk[32768];
    while (writeOk) {
        int n = recv(s, chunk, sizeof(chunk), 0);
        if (n <= 0) break;
        DWORD wr = 0;
        if (!WriteFile(hf, chunk, (DWORD)n, &wr, NULL) || wr != (DWORD)n) {
            writeOk = false;
            break;
        }
        writtenTotal += wr;
        if (progressCb) progressCb(writtenTotal, contentLen, ctx);
    }

    CloseHandle(hf);
    closesocket(s);

    if (!writeOk || writtenTotal <= 0) {
        DeleteFileW(partPath);
        return false;
    }

    /* Optional SHA-256 verification against X-SnapVM-SHA256 (skips gracefully on XP CSPs lacking SHA-256) */
    if (strlen(expectedSha) == 64) {
        char actualSha[80] = {0};
        if (ComputeFileSha256Hex(partPath, actualSha, sizeof(actualSha))) {
            bool match = (_stricmp(expectedSha, actualSha) == 0);
            if (outShaOk) *outShaOk = match;
            if (!match) {
                DeleteFileW(partPath);
                if (outBytes) *outBytes = 0;
                return false;
            }
        }
    }

    if (!MoveFileExW(partPath, destPath, MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH)) {
        DeleteFileW(destPath);
        if (!MoveFileW(partPath, destPath)) {
            DeleteFileW(partPath);
            return false;
        }
    }
    if (outBytes) *outBytes = writtenTotal;
    return true;
}

bool Relay_UploadFile(const char *path, const wchar_t *srcPath, const char *contentType, HttpResponse *outResp) {
    HANDLE hf = CreateFileW(srcPath, GENERIC_READ, FILE_SHARE_READ, NULL, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
    if (hf == INVALID_HANDLE_VALUE) return false;
    LARGE_INTEGER li;
    if (!GetFileSizeEx(hf, &li) || li.QuadPart < 0 || li.QuadPart > 64 * 1024 * 1024) {
        CloseHandle(hf);
        return false;
    }
    size_t len = (size_t)li.QuadPart;
    char *buf = (char *)malloc(len + 1);
    if (!buf) {
        CloseHandle(hf);
        return false;
    }
    size_t got = 0;
    while (got < len) {
        DWORD rd = 0;
        DWORD want = (len - got > 65536) ? 65536 : (DWORD)(len - got);
        if (!ReadFile(hf, buf + got, want, &rd, NULL) || rd == 0) break;
        got += rd;
    }
    CloseHandle(hf);
    bool ok = Relay_Request("PUT", path, buf, got, contentType ? contentType : "application/octet-stream", outResp, 20000);
    free(buf);
    return ok;
}

static const char *FindJsonKey(const char *json, const char *key) {
    if (!json || !key) return NULL;
    char pat[128];
    _snprintf(pat, sizeof(pat) - 1, "\"%s\"", key);
    pat[sizeof(pat) - 1] = 0;
    const char *p = json;
    while ((p = strstr(p, pat)) != NULL) {
        const char *q = p + strlen(pat);
        while (*q == ' ' || *q == '\t' || *q == '\r' || *q == '\n') q++;
        if (*q == ':') {
            q++;
            while (*q == ' ' || *q == '\t' || *q == '\r' || *q == '\n') q++;
            return q;
        }
        p++;
    }
    return NULL;
}

bool Json_ExtractString(const char *json, const char *key, char *out, size_t outCap) {
    if (!out || outCap == 0) return false;
    out[0] = 0;
    const char *v = FindJsonKey(json, key);
    if (!v || *v != '"') return false;
    v++;
    size_t j = 0;
    while (*v && *v != '"' && j + 1 < outCap) {
        if (*v == '\\' && v[1]) {
            v++;
            if (*v == 'n') out[j++] = '\n';
            else if (*v == 'r') out[j++] = '\r';
            else if (*v == 't') out[j++] = '\t';
            else out[j++] = *v;
        } else {
            out[j++] = *v;
        }
        v++;
    }
    out[j] = 0;
    return true;
}

bool Json_ExtractInt64(const char *json, const char *key, int64_t *outVal) {
    const char *v = FindJsonKey(json, key);
    if (!v) return false;
    if (*v != '-' && (*v < '0' || *v > '9')) return false;
    *outVal = _atoi64(v);
    return true;
}

bool Json_ExtractBool(const char *json, const char *key, bool *outVal) {
    const char *v = FindJsonKey(json, key);
    if (!v) return false;
    if (strncmp(v, "true", 4) == 0) { *outVal = true; return true; }
    if (strncmp(v, "false", 5) == 0) { *outVal = false; return true; }
    return false;
}

bool Relay_FetchHostInfo(HostInfo *outInfo) {
    if (!outInfo) return false;
    HttpResponse r;
    if (!Relay_Request("GET", "/api/hostinfo", NULL, 0, NULL, &r, 2500)) {
        return false;
    }
    bool ok = (r.statusCode == 200 && r.body && r.bodyLen > 2);
    if (ok) {
        char tmp[192];
        int64_t iv = 0;
        bool bv = false;
        outInfo->connected = true;
        outInfo->lastOkTick = GetTickCount();
        if (Json_ExtractString(r.body, "deviceModel", tmp, sizeof(tmp))) Utf8ToWide(tmp, outInfo->deviceModel, 128);
        if (Json_ExtractString(r.body, "socName", tmp, sizeof(tmp))) Utf8ToWide(tmp, outInfo->androidVersion, 64);
        if (Json_ExtractString(r.body, "gpuName", tmp, sizeof(tmp))) Utf8ToWide(tmp, outInfo->gpuRenderer, 128);
        if (Json_ExtractString(r.body, "displayPath", tmp, sizeof(tmp))) Utf8ToWide(tmp, outInfo->displayMode, 64);
        if (Json_ExtractString(r.body, "vmName", tmp, sizeof(tmp))) Utf8ToWide(tmp, outInfo->vmName, 128);
        if (Json_ExtractInt64(r.body, "vmId", &iv)) _snwprintf(outInfo->vmId, 63, L"vm_%I64d", (long long)iv);
        if (Json_ExtractInt64(r.body, "socTempC", &iv)) outInfo->socTempC = (int)iv;
        if (Json_ExtractInt64(r.body, "batteryPercent", &iv)) outInfo->batteryPct = (int)iv;
        if (Json_ExtractBool(r.body, "isCharging", &bv)) outInfo->batteryCharging = bv;
        if (Json_ExtractInt64(r.body, "viewportWidth", &iv)) outInfo->viewportW = (int)iv;
        if (Json_ExtractInt64(r.body, "viewportHeight", &iv)) outInfo->viewportH = (int)iv;
        if (Json_ExtractInt64(r.body, "targetHz", &iv)) outInfo->targetRefreshHz = (int)iv;
        if (Json_ExtractInt64(r.body, "hostAvailableRamMb", &iv)) outInfo->hostRamFreeMb = (int)iv;
        if (Json_ExtractInt64(r.body, "hostTotalRamMb", &iv)) outInfo->hostRamTotalMb = (int)iv;
        outInfo->qmpAvailable = true;
        outInfo->hostShareReady = true;
    }
    Http_Free(&r);
    return ok;
}

static const char *FindMatchingBrace(const char *openBrace) {
    int depth = 0;
    bool inStr = false;
    for (const char *p = openBrace; *p; p++) {
        if (*p == '"' && (p == openBrace || p[-1] != '\\')) inStr = !inStr;
        if (inStr) continue;
        if (*p == '{') depth++;
        else if (*p == '}') {
            depth--;
            if (depth == 0) return p;
        }
    }
    return NULL;
}

bool Relay_FetchCatalog(CatalogItem *items, int maxItems, int *outCount) {
    if (outCount) *outCount = 0;
    HttpResponse r;
    if (!Relay_Request("GET", "/api/catalog", NULL, 0, NULL, &r, 5000)) return false;
    if (r.statusCode != 200 || !r.body) { Http_Free(&r); return false; }

    const char *arr = strstr(r.body, "\"packages\"");
    if (!arr) arr = strstr(r.body, "[");
    int count = 0;
    if (arr) {
        const char *p = strchr(arr, '[');
        while (p && count < maxItems) {
            const char *ob = strchr(p, '{');
            if (!ob) break;
            const char *cb = FindMatchingBrace(ob);
            if (!cb) break;
            size_t segLen = (size_t)(cb - ob) + 1;
            char *seg = (char *)malloc(segLen + 1);
            if (!seg) break;
            memcpy(seg, ob, segLen);
            seg[segLen] = 0;

            CatalogItem *it = &items[count];
            memset(it, 0, sizeof(*it));
            char tmp[256];
            Json_ExtractString(seg, "id", it->id, sizeof(it->id));
            if (Json_ExtractString(seg, "title", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->name, 128);
            if (Json_ExtractString(seg, "category", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->category, 48);
            if (Json_ExtractString(seg, "versionLabel", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->version, 48);
            if (Json_ExtractString(seg, "description", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->summary, 192);
            if (Json_ExtractString(seg, "osMatch", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->minOs, 32);
            if (Json_ExtractString(seg, "targetOs", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->targetOs, 24);
            if (Json_ExtractString(seg, "installHint", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->installHint, 24);
            if (Json_ExtractString(seg, "fileName", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->fileName, 128);
            Json_ExtractInt64(seg, "cachedBytes", &it->sizeBytes);
            Json_ExtractBool(seg, "cached", &it->cached);
            it->requiresAdmin = true;
            free(seg);
            if (it->id[0]) count++;
            p = cb + 1;
        }
    }
    Http_Free(&r);
    if (outCount) *outCount = count;
    return true;
}

bool Relay_FetchHostShareList(const char *subPath, HostShareItem *items, int maxItems, int *outCount) {
    (void)subPath;
    if (outCount) *outCount = 0;
    HttpResponse r;
    if (!Relay_Request("GET", "/api/hostshare/list", NULL, 0, NULL, &r, 5000)) return false;
    if (r.statusCode != 200 || !r.body) { Http_Free(&r); return false; }

    const char *arr = strstr(r.body, "\"files\"");
    if (!arr) arr = strstr(r.body, "[");
    int count = 0;
    if (arr) {
        const char *p = strchr(arr, '[');
        while (p && count < maxItems) {
            const char *ob = strchr(p, '{');
            if (!ob) break;
            const char *cb = FindMatchingBrace(ob);
            if (!cb) break;
            size_t segLen = (size_t)(cb - ob) + 1;
            char *seg = (char *)malloc(segLen + 1);
            if (!seg) break;
            memcpy(seg, ob, segLen);
            seg[segLen] = 0;

            HostShareItem *it = &items[count];
            memset(it, 0, sizeof(*it));
            char tmp[260];
            if (Json_ExtractString(seg, "name", tmp, sizeof(tmp))) {
                Utf8ToWide(tmp, it->relPath, 260);
                const char *base = strrchr(tmp, '/');
                Utf8ToWide(base ? (base + 1) : tmp, it->name, 160);
            }
            Json_ExtractInt64(seg, "size", &it->sizeBytes);
            Json_ExtractInt64(seg, "modifiedMs", &it->modifiedMs);
            it->isDir = false;
            free(seg);
            if (it->name[0]) count++;
            p = cb + 1;
        }
    }
    Http_Free(&r);
    if (outCount) *outCount = count;
    return true;
}

bool Relay_UploadScreenshotBmp(const wchar_t *bmpPath, char *outSavedName, size_t outSavedCap) {
    HttpResponse r;
    memset(&r, 0, sizeof(r));
    bool ok = Relay_UploadFile("/api/screenshot", bmpPath, "image/bmp", &r);
    if (ok && r.statusCode >= 200 && r.statusCode < 300) {
        if (outSavedName && outSavedCap > 0 && r.body) {
            Json_ExtractString(r.body, "filename", outSavedName, outSavedCap);
        }
        Http_Free(&r);
        return true;
    }
    Http_Free(&r);
    return false;
}

bool Relay_OpenUrlOnAndroid(const char *url) {
    if (!url || !url[0]) return false;
    char body[1024];
    _snprintf(body, sizeof(body) - 1, "{\"url\":\"%s\"}", url);
    HttpResponse r;
    bool ok = Relay_Request("POST", "/api/open-url", body, strlen(body), "application/json", &r, 4000);
    bool good = (ok && r.statusCode >= 200 && r.statusCode < 300);
    Http_Free(&r);
    return good;
}

bool Relay_FetchSnapshots(VmSnapshotEntry *items, int maxItems, int *outCount) {
    if (outCount) *outCount = 0;
    HttpResponse r;
    if (!Relay_Request("GET", "/api/vm/snapshots", NULL, 0, NULL, &r, 8000)) return false;
    if (r.statusCode != 200 || !r.body) { Http_Free(&r); return false; }

    const char *arr = strstr(r.body, "\"snapshots\"");
    int count = 0;
    if (arr) {
        const char *p = strchr(arr, '[');
        while (p && count < maxItems) {
            const char *ob = strchr(p, '{');
            if (!ob) break;
            const char *cb = FindMatchingBrace(ob);
            if (!cb) break;
            size_t segLen = (size_t)(cb - ob) + 1;
            char *seg = (char *)malloc(segLen + 1);
            if (!seg) break;
            memcpy(seg, ob, segLen);
            seg[segLen] = 0;

            VmSnapshotEntry *it = &items[count];
            memset(it, 0, sizeof(*it));
            char tmp[128];
            if (Json_ExtractString(seg, "id", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->id, 32);
            if (Json_ExtractString(seg, "tag", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->tag, 96);
            if (Json_ExtractString(seg, "vmSize", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->vmSize, 32);
            if (Json_ExtractString(seg, "date", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->dateStr, 48);
            if (Json_ExtractString(seg, "vmClock", tmp, sizeof(tmp))) Utf8ToWide(tmp, it->vmClock, 32);
            free(seg);
            if (it->tag[0]) count++;
            p = cb + 1;
        }
    }
    Http_Free(&r);
    if (outCount) *outCount = count;
    return true;
}

bool Relay_CreateSnapshot(const char *label, wchar_t *outMsg, size_t outMsgCap) {
    char enc[256] = {0}, url[384] = {0};
    UrlEncodeComponent(label ? label : "snap", enc, sizeof(enc));
    _snprintf(url, sizeof(url) - 1, "/api/vm/snapshot?label=%s", enc);
    HttpResponse r;
    bool ok = Relay_Request("POST", url, "", 0, "application/json", &r, 45000);
    if (outMsg && outMsgCap > 0) {
        char m[256] = {0};
        if (r.body && Json_ExtractString(r.body, "message", m, sizeof(m))) {
            Utf8ToWide(m, outMsg, outMsgCap);
        } else {
            _snwprintf(outMsg, outMsgCap - 1, ok ? L"Snapshot saved (HTTP %d)." : L"Relay unreachable.", r.statusCode);
        }
    }
    bool good = (ok && r.statusCode >= 200 && r.statusCode < 300);
    Http_Free(&r);
    return good;
}

bool Relay_DeleteSnapshot(const char *label, wchar_t *outMsg, size_t outMsgCap) {
    char enc[256] = {0}, url[384] = {0};
    UrlEncodeComponent(label ? label : "", enc, sizeof(enc));
    _snprintf(url, sizeof(url) - 1, "/api/vm/snapshot?label=%s", enc);
    HttpResponse r;
    bool ok = Relay_Request("DELETE", url, NULL, 0, NULL, &r, 30000);
    if (outMsg && outMsgCap > 0) {
        char m[256] = {0};
        if (r.body && Json_ExtractString(r.body, "message", m, sizeof(m))) {
            Utf8ToWide(m, outMsg, outMsgCap);
        } else {
            _snwprintf(outMsg, outMsgCap - 1, ok ? L"Snapshot deleted (HTTP %d)." : L"Relay unreachable.", r.statusCode);
        }
    }
    bool good = (ok && r.statusCode >= 200 && r.statusCode < 300);
    Http_Free(&r);
    return good;
}

bool Relay_GetClipboard(char *outUtf8, size_t outCap, int64_t *outSeq) {
    if (outUtf8 && outCap > 0) outUtf8[0] = 0;
    if (outSeq) *outSeq = 0;
    HttpResponse r;
    if (!Relay_Request("GET", "/api/clipboard", NULL, 0, NULL, &r, 3000)) return false;
    bool good = (r.statusCode == 200 && r.body);
    if (good) {
        int64_t seq = 0;
        if (Json_ExtractInt64(r.body, "seq", &seq) && outSeq) {
            *outSeq = seq;
        }
        if (outUtf8 && outCap > 0) {
            Json_ExtractString(r.body, "text", outUtf8, outCap);
        }
    }
    Http_Free(&r);
    return good;
}

bool Relay_SetClipboard(const char *utf8Text, int64_t *outSeq) {
    if (outSeq) *outSeq = 0;
    const char *payload = utf8Text ? utf8Text : "";
    size_t len = strlen(payload);
    if (len > 262144u) len = 262144u;
    HttpResponse r;
    bool ok = Relay_Request("POST", "/api/clipboard", payload, len, "text/plain; charset=utf-8", &r, 4000);
    bool good = (ok && r.statusCode >= 200 && r.statusCode < 300);
    if (good && outSeq && r.body) {
        int64_t seq = 0;
        if (Json_ExtractInt64(r.body, "seq", &seq)) {
            *outSeq = seq;
        }
    }
    Http_Free(&r);
    return good;
}
