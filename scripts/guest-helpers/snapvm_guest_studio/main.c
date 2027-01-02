#include "studio_common.h"

StudioApp g_app;

static const wchar_t *kTabLabels[TAB_COUNT] = {
    L"  Dashboard",
    L"  Drivers & Healer",
    L"  Software Store",
    L"  Display & Res",
    L"  Win Tuner",
    L"  Host Share",
    L"  Hardware Bridge",
    L"  VM Snapshots",
    L"  About & Brand",
    L"  Phone Link",
    L"  SnapAI Studio",
    L"  SnapCare Diag"
};

static const int kSidebarW = 224;
static const int kHeaderH  = 56;
static const int kFooterH  = 34;

static int g_hoverTab = -1;
static HANDLE g_telemetryThread = NULL;
static DWORD g_lastThermalWarnTick = 0;

static void LayoutMainChildren(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    int contentX = kSidebarW;
    int contentY = kHeaderH;
    int contentW = (w > kSidebarW + 100) ? (w - kSidebarW) : 100;
    int contentH = (h > kHeaderH + kFooterH + 80) ? (h - kHeaderH - kFooterH) : 80;

    for (int i = 0; i < TAB_COUNT; i++) {
        if (g_app.hwndTabs[i]) {
            MoveWindow(g_app.hwndTabs[i], contentX, contentY, contentW, contentH, TRUE);
        }
    }

    HWND hBtnTheme = GetDlgItem(hwnd, IDC_BTN_THEME_CYCLE);
    HWND hBtnOsd   = GetDlgItem(hwnd, IDC_BTN_OSD_TOGGLE);
    HWND hBtnSpot  = GetDlgItem(hwnd, IDC_BTN_SPOTLIGHT);
    HWND hBtnShot  = GetDlgItem(hwnd, IDC_BTN_SCREENSHOT);
    int rx = w - 16;
    if (hBtnTheme) { rx -= 104; MoveWindow(hBtnTheme, rx, 13, 104, 30, TRUE); rx -= 8; }
    if (hBtnOsd)   { rx -= 96;  MoveWindow(hBtnOsd,   rx, 13, 96,  30, TRUE); rx -= 8; }
    if (hBtnShot)  { rx -= 114; MoveWindow(hBtnShot,  rx, 13, 114, 30, TRUE); rx -= 8; }
    if (hBtnSpot)  { rx -= 116; MoveWindow(hBtnSpot,  rx, 13, 116, 30, TRUE); }
}

void Studio_SwitchTab(int tabIdx) {
    if (tabIdx < 0 || tabIdx >= TAB_COUNT) return;
    g_app.activeTab = tabIdx;
    for (int i = 0; i < TAB_COUNT; i++) {
        if (g_app.hwndTabs[i]) {
            ShowWindow(g_app.hwndTabs[i], (i == tabIdx) ? SW_SHOW : SW_HIDE);
        }
    }
    HWND active = g_app.hwndTabs[tabIdx];
    if (active) {
        switch (tabIdx) {
            case TAB_DASHBOARD: TabDashboard_OnShow(active); break;
            case TAB_DRIVERS:   TabDrivers_OnShow(active);   break;
            case TAB_STORE:     TabStore_OnShow(active);     break;
            case TAB_DISPLAY:   TabDisplay_OnShow(active);   break;
            case TAB_TUNER:     TabTuner_OnShow(active);     break;
            case TAB_HOSTSHARE: TabHostShare_OnShow(active); break;
            case TAB_HWBRIDGE:  TabHwBridge_OnShow(active);  break;
            case TAB_SNAPSHOTS: TabSnapshots_OnShow(active); break;
            case TAB_ABOUT:     TabAbout_OnShow(active);     break;
            case TAB_PHONELINK: TabPhoneLink_OnShow(active); break;
            case TAB_AI:        TabAi_OnShow(active);        break;
            case TAB_DIAG:      TabDiag_OnShow(active);      break;
            default: break;
        }
    }
    if (g_app.hwndMain) {
        InvalidateRect(g_app.hwndMain, NULL, FALSE);
    }
}

void Studio_AskAiWithPrompt(const wchar_t *promptText, const wchar_t *contextText) {
    if (!g_app.hwndMain) return;
    ShowWindow(g_app.hwndMain, SW_RESTORE);
    SetForegroundWindow(g_app.hwndMain);
    Studio_SwitchTab(TAB_AI);
    if (g_app.hwndTabs[TAB_AI]) {
        TabAi_SetPromptAndRun(g_app.hwndTabs[TAB_AI], promptText, contextText, true);
    }
}

void Studio_PushClipboardVault(const wchar_t *text) {
    if (!text || !text[0]) return;
    EnterCriticalSection(&g_app.lock);
    if (g_app.clipVaultCount > 0 && wcsncmp(g_app.clipVault[0], text, 511) == 0) {
        LeaveCriticalSection(&g_app.lock);
        return;
    }
    int maxMove = (g_app.clipVaultCount < CLIP_VAULT_SLOTS) ? g_app.clipVaultCount : (CLIP_VAULT_SLOTS - 1);
    for (int i = maxMove; i > 0; i--) {
        memcpy(g_app.clipVault[i], g_app.clipVault[i - 1], sizeof(g_app.clipVault[0]));
    }
    size_t len = wcslen(text);
    if (len > 511) len = 511;
    memcpy(g_app.clipVault[0], text, len * sizeof(wchar_t));
    g_app.clipVault[0][len] = 0;
    if (g_app.clipVaultCount < CLIP_VAULT_SLOTS) g_app.clipVaultCount++;
    LeaveCriticalSection(&g_app.lock);
}

void Studio_ShowClipboardVault(void) {
    if (!g_app.hwndMain) return;
    HMENU hMenu = CreatePopupMenu();
    if (!hMenu) return;
    EnterCriticalSection(&g_app.lock);
    int cnt = g_app.clipVaultCount;
    for (int i = 0; i < cnt; i++) {
        wchar_t lbl[64];
        size_t n = wcslen(g_app.clipVault[i]);
        if (n > 44) n = 44;
        _snwprintf(lbl, 63, L"%d. ", i + 1);
        size_t p = wcslen(lbl);
        for (size_t k = 0; k < n && p + 4 < 63; k++) {
            wchar_t c = g_app.clipVault[i][k];
            lbl[p++] = (c == L'\r' || c == L'\n' || c == L'\t') ? L' ' : c;
        }
        lbl[p] = 0;
        AppendMenuW(hMenu, MF_STRING, (UINT_PTR)(4500 + i), lbl);
    }
    LeaveCriticalSection(&g_app.lock);
    if (cnt == 0) {
        AppendMenuW(hMenu, MF_STRING | MF_GRAYED, 0, L"(Clipboard Vault empty)");
    }
    POINT pt;
    GetCursorPos(&pt);
    SetForegroundWindow(g_app.hwndMain);
    int cmd = TrackPopupMenu(hMenu, TPM_RETURNCMD | TPM_RIGHTBUTTON, pt.x, pt.y, 0, g_app.hwndMain, NULL);
    DestroyMenu(hMenu);
    if (cmd >= 4500 && cmd < 4500 + CLIP_VAULT_SLOTS) {
        int idx = cmd - 4500;
        wchar_t picked[512] = {0};
        EnterCriticalSection(&g_app.lock);
        if (idx < g_app.clipVaultCount) memcpy(picked, g_app.clipVault[idx], sizeof(picked));
        LeaveCriticalSection(&g_app.lock);
        if (picked[0]) {
            char utf8[1024] = {0};
            WideToUtf8(picked, utf8, sizeof(utf8));
            Studio_SetGuestClipboardUtf8(utf8);
            Hud_ShowToast(L"Restored item from Clipboard Vault!");
        }
    }
}

static uint64_t ComputeFnv1a64(const char *s) {
    uint64_t h = 14695981039346656037ULL;
    if (!s) return h;
    for (const unsigned char *p = (const unsigned char *)s; *p; p++) {
        h ^= (uint64_t)(*p);
        h *= 1099511628211ULL;
    }
    return h;
}

bool Studio_GetGuestClipboardUtf8(char *outUtf8, size_t outCap) {
    if (!outUtf8 || outCap == 0) return false;
    outUtf8[0] = 0;
    if (!OpenClipboard(g_app.hwndMain)) return false;
    bool ok = false;
    HANDLE hData = GetClipboardData(CF_UNICODETEXT);
    if (hData) {
        const wchar_t *wtxt = (const wchar_t *)GlobalLock(hData);
        if (wtxt) {
            WideToUtf8(wtxt, outUtf8, outCap);
            ok = (outUtf8[0] != 0);
            GlobalUnlock(hData);
        }
    }
    CloseClipboard();
    return ok;
}

bool Studio_SetGuestClipboardUtf8(const char *utf8Text) {
    if (!utf8Text) return false;
    int wNeed = MultiByteToWideChar(CP_UTF8, 0, utf8Text, -1, NULL, 0);
    if (wNeed <= 0 || wNeed > 262144) return false;
    if (!OpenClipboard(g_app.hwndMain)) return false;
    bool ok = false;
    EmptyClipboard();
    HGLOBAL hMem = GlobalAlloc(GMEM_MOVEABLE, (size_t)wNeed * sizeof(wchar_t));
    if (hMem) {
        wchar_t *dst = (wchar_t *)GlobalLock(hMem);
        if (dst) {
            MultiByteToWideChar(CP_UTF8, 0, utf8Text, -1, dst, wNeed);
            dst[wNeed - 1] = 0;
            GlobalUnlock(hMem);
            if (SetClipboardData(CF_UNICODETEXT, hMem)) {
                ok = true;
                hMem = NULL; /* Ownership transferred to OS */
            }
        }
        if (hMem) GlobalFree(hMem);
    }
    CloseClipboard();
    return ok;
}

bool Studio_PushClipboardToAndroid(bool showToast) {
    char *buf = (char *)calloc(1, 65536);
    if (!buf) return false;
    bool got = Studio_GetGuestClipboardUtf8(buf, 65536);
    if (!got || !buf[0]) {
        free(buf);
        if (showToast) Hud_ShowToast(L"Guest clipboard is empty (text only).");
        return false;
    }
    int64_t newSeq = 0;
    bool ok = Relay_SetClipboard(buf, &newSeq);
    if (ok) {
        uint64_t h = ComputeFnv1a64(buf);
        EnterCriticalSection(&g_app.lock);
        g_app.lastGuestClipHash = h;
        if (newSeq > g_app.lastClipSeq) g_app.lastClipSeq = newSeq;
        g_app.clipSyncCount++;
        LeaveCriticalSection(&g_app.lock);
        if (showToast) Hud_ShowToast(L"Sent guest clipboard text to Android!");
    } else if (showToast) {
        Hud_ShowToast(L"Clipboard push failed (relay offline).");
    }
    free(buf);
    return ok;
}

bool Studio_PullClipboardFromAndroid(bool showToast) {
    char *buf = (char *)calloc(1, 65536);
    if (!buf) return false;
    int64_t seq = 0;
    bool ok = Relay_GetClipboard(buf, 65536, &seq);
    if (ok && buf[0]) {
        if (Studio_SetGuestClipboardUtf8(buf)) {
            uint64_t h = ComputeFnv1a64(buf);
            EnterCriticalSection(&g_app.lock);
            g_app.lastGuestClipHash = h;
            if (seq > g_app.lastClipSeq) g_app.lastClipSeq = seq;
            g_app.clipSyncCount++;
            LeaveCriticalSection(&g_app.lock);
            if (showToast) Hud_ShowToast(L"Pulled Android clipboard into Windows!");
            free(buf);
            return true;
        }
    }
    free(buf);
    if (showToast) Hud_ShowToast(ok ? L"Android clipboard is empty." : L"Clipboard pull failed (relay offline).");
    return false;
}

static void SyncClipboardTick(void) {
    if (!g_app.clipboardSyncEnabled) return;
    char *guestBuf = (char *)calloc(1, 65536);
    char *hostBuf  = (char *)calloc(1, 65536);
    if (!guestBuf || !hostBuf) {
        free(guestBuf);
        free(hostBuf);
        return;
    }

    /* 1. Check if Windows guest clipboard changed since last sync */
    if (Studio_GetGuestClipboardUtf8(guestBuf, 65536) && guestBuf[0]) {
        uint64_t gHash = ComputeFnv1a64(guestBuf);
        EnterCriticalSection(&g_app.lock);
        uint64_t prevHash = g_app.lastGuestClipHash;
        LeaveCriticalSection(&g_app.lock);
        if (gHash != prevHash) {
            wchar_t wClip[512] = {0};
            Utf8ToWide(guestBuf, wClip, 512);
            Studio_PushClipboardVault(wClip);
            int64_t newSeq = 0;
            if (Relay_SetClipboard(guestBuf, &newSeq)) {
                EnterCriticalSection(&g_app.lock);
                g_app.lastGuestClipHash = gHash;
                if (newSeq > g_app.lastClipSeq) g_app.lastClipSeq = newSeq;
                g_app.clipSyncCount++;
                LeaveCriticalSection(&g_app.lock);
                free(guestBuf);
                free(hostBuf);
                return;
            }
        }
    }

    /* 2. Pull newer Android clipboard text if relay seq advanced */
    int64_t seq = 0;
    if (Relay_GetClipboard(hostBuf, 65536, &seq) && seq > 0) {
        EnterCriticalSection(&g_app.lock);
        int64_t prevSeq = g_app.lastClipSeq;
        LeaveCriticalSection(&g_app.lock);
        if (seq > prevSeq && hostBuf[0]) {
            if (Studio_SetGuestClipboardUtf8(hostBuf)) {
                uint64_t h = ComputeFnv1a64(hostBuf);
                EnterCriticalSection(&g_app.lock);
                g_app.lastClipSeq = seq;
                g_app.lastGuestClipHash = h;
                g_app.clipSyncCount++;
                LeaveCriticalSection(&g_app.lock);
            }
        }
    }

    free(guestBuf);
    free(hostBuf);
}

static DWORD WINAPI TelemetryWorkerThread(LPVOID lpParam) {
    (void)lpParam;
    while (!InterlockedCompareExchange(&g_app.shuttingDown, 0, 0)) {
        HostInfo info;
        memset(&info, 0, sizeof(info));
        bool ok = Relay_FetchHostInfo(&info);

        EnterCriticalSection(&g_app.lock);
        g_app.host = info;
        g_app.host.connected = ok;
        Drv_SampleCpuRam(&g_app.guest);
        g_app.cpuHistory[g_app.histPos] = g_app.guest.cpuUsagePct;
        g_app.ramHistory[g_app.histPos] = g_app.guest.ramUsagePct;
        g_app.tempHistory[g_app.histPos] = ok ? info.socTempC : 0;
        g_app.histPos = (g_app.histPos + 1) % 60;
        LeaveCriticalSection(&g_app.lock);

        if (ok) {
            SyncClipboardTick();
        }

        if (ok && info.socTempC >= 79) {
            DWORD now = GetTickCount();
            if (g_lastThermalWarnTick == 0 || (now - g_lastThermalWarnTick) >= 60000u) {
                g_lastThermalWarnTick = now;
                Hud_ShowToast(L"Thermal warning: Host SoC >= 79\x00B0C (near 82\x00B0C limit)! Switch to Fast 2D Basic (Display tab) or trim RAM.");
            }
        }

        if (g_app.hwndMain && IsWindow(g_app.hwndMain)) {
            PostMessageW(g_app.hwndMain, WM_STUDIO_TELEMETRY, 0, 0);
        }

        for (int s = 0; s < 20; s++) {
            if (InterlockedCompareExchange(&g_app.shuttingDown, 0, 0)) break;
            Sleep(100);
        }
    }
    return 0;
}

static DWORD WINAPI ScreenshotWorkerThread(LPVOID lpParam) {
    (void)lpParam;
    wchar_t tempDir[MAX_PATH] = {0};
    wchar_t bmpPath[MAX_PATH] = {0};
    GetTempPathW(MAX_PATH, tempDir);
    _snwprintf(bmpPath, MAX_PATH - 1, L"%sSnapVM_Shot_%lu.bmp", tempDir, (unsigned long)GetTickCount());
    if (!Drv_CaptureScreenToBmp(bmpPath)) {
        Hud_ShowToast(L"Screenshot capture failed.");
        return 1;
    }
    char saved[128] = {0};
    if (Relay_UploadScreenshotBmp(bmpPath, saved, sizeof(saved))) {
        wchar_t wSaved[128] = {0};
        wchar_t msg[256] = {0};
        Utf8ToWide(saved, wSaved, 128);
        _snwprintf(msg, 255, L"Screenshot sent to Android: %s", wSaved[0] ? wSaved : L"saved");
        Hud_ShowToast(msg);
    } else {
        Hud_ShowToast(L"Saved local BMP (Android relay offline).");
    }
    DeleteFileW(bmpPath);
    return 0;
}

void Studio_CaptureAndSendScreenshot(void) {
    HANDLE h = CreateThread(NULL, 0, ScreenshotWorkerThread, NULL, 0, NULL);
    if (h) CloseHandle(h);
}

typedef struct UploadJob {
    wchar_t filePath[MAX_PATH];
} UploadJob;

static DWORD WINAPI UploadFileWorker(LPVOID lpParam) {
    UploadJob *job = (UploadJob *)lpParam;
    if (!job) return 1;
    const wchar_t *base = wcsrchr(job->filePath, L'\\');
    if (!base) base = wcsrchr(job->filePath, L'/');
    base = base ? (base + 1) : job->filePath;

    char utf8Name[256] = {0};
    char encName[512] = {0};
    char path[640] = {0};
    WideToUtf8(base, utf8Name, sizeof(utf8Name));
    UrlEncodeComponent(utf8Name, encName, sizeof(encName));
    _snprintf(path, sizeof(path) - 1, "/api/hostshare/put?path=%s", encName);

    HttpResponse resp;
    memset(&resp, 0, sizeof(resp));
    WIN32_FILE_ATTRIBUTE_DATA fad;
    unsigned long long sizeKb = 0;
    if (GetFileAttributesExW(job->filePath, GetFileExInfoStandard, &fad)) {
        ULARGE_INTEGER uli;
        uli.LowPart = fad.nFileSizeLow;
        uli.HighPart = fad.nFileSizeHigh;
        sizeKb = (uli.QuadPart + 1023ULL) / 1024ULL;
    }
    bool ok = Relay_UploadFile(path, job->filePath, "application/octet-stream", &resp);
    wchar_t msg[256] = {0};
    if (ok && resp.statusCode >= 200 && resp.statusCode < 300) {
        _snwprintf(msg, 255, L"Sent to Android Host Share: %s (%I64u KB)", base, sizeKb);
        if (g_app.hwndTabs[TAB_HOSTSHARE]) {
            PostMessageW(g_app.hwndMain, WM_STUDIO_SYNC_EVENT, 0, 0);
        }
    } else {
        _snwprintf(msg, 255, L"Upload failed for %s (HTTP %d)", base, resp.statusCode);
    }
    Http_Free(&resp);
    Hud_ShowToast(msg);
    free(job);
    return 0;
}

void Studio_UploadFileCliOrDrop(const wchar_t *filePath) {
    if (!filePath || !filePath[0]) return;
    UploadJob *job = (UploadJob *)calloc(1, sizeof(UploadJob));
    if (!job) return;
    wcsncpy(job->filePath, filePath, MAX_PATH - 1);
    HANDLE h = CreateThread(NULL, 0, UploadFileWorker, job, 0, NULL);
    if (h) CloseHandle(h);
    else free(job);
}

static RECT GetTabRect(int idx) {
    RECT r;
    r.left   = 12;
    r.right  = kSidebarW - 12;
    r.top    = 96 + idx * 36;
    r.bottom = r.top + 31;
    return r;
}

static void PaintMainShell(HWND hwnd, HDC hdc) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    const StudioTheme *th = Theme_Get(g_app.themeId);

    HDC memDc = CreateCompatibleDC(hdc);
    HBITMAP memBmp = CreateCompatibleBitmap(hdc, w, h);
    HBITMAP oldBmp = (HBITMAP)SelectObject(memDc, memBmp);

    /* Background fill */
    HBRUSH brBg = CreateSolidBrush(th->bgWindow);
    FillRect(memDc, &rc, brBg);
    DeleteObject(brBg);

    /* Left Sidebar */
    RECT rcSide = { 0, 0, kSidebarW, h };
    HBRUSH brSide = CreateSolidBrush(th->bgSidebar);
    FillRect(memDc, &rcSide, brSide);
    DeleteObject(brSide);

    /* Sidebar right divider */
    HPEN penDiv = CreatePen(PS_SOLID, 1, th->border);
    HPEN oldPen = (HPEN)SelectObject(memDc, penDiv);
    MoveToEx(memDc, kSidebarW - 1, 0, NULL);
    LineTo(memDc, kSidebarW - 1, h);

    /* Top Header Bar */
    RECT rcHead = { kSidebarW, 0, w, kHeaderH };
    HBRUSH brHead = CreateSolidBrush(th->bgCard);
    FillRect(memDc, &rcHead, brHead);
    DeleteObject(brHead);
    MoveToEx(memDc, kSidebarW, kHeaderH - 1, NULL);
    LineTo(memDc, w, kHeaderH - 1);

    /* Bottom Status Strip */
    RECT rcFoot = { kSidebarW, h - kFooterH, w, h };
    HBRUSH brFoot = CreateSolidBrush(th->bgSidebar);
    FillRect(memDc, &rcFoot, brFoot);
    DeleteObject(brFoot);
    MoveToEx(memDc, kSidebarW, h - kFooterH, NULL);
    LineTo(memDc, w, h - kFooterH);
    SelectObject(memDc, oldPen);
    DeleteObject(penDiv);

    /* Sidebar Brand Header: Real SnapVM Studio Icon + Title + Author */
    Theme_DrawLogo(memDc, 16, 16, 48);
    SetBkMode(memDc, TRANSPARENT);

    HFONT oldFont = (HFONT)SelectObject(memDc, g_app.fontSubtitle);
    SetTextColor(memDc, th->textPrimary);
    RECT rcBrandTitle = { 72, 16, kSidebarW - 8, 40 };
    DrawTextW(memDc, L"SnapVM Studio", -1, &rcBrandTitle, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

    SelectObject(memDc, g_app.fontSmall);
    SetTextColor(memDc, th->accent);
    RECT rcBrandSub = { 72, 38, kSidebarW - 8, 56 };
    DrawTextW(memDc, L"Rural ERides", -1, &rcBrandSub, DT_LEFT | DT_SINGLELINE);

    SetTextColor(memDc, th->textSecondary);
    RECT rcBrandAuthor = { 16, 70, kSidebarW - 12, 92 };
    DrawTextW(memDc, L"by Bradley Callison", -1, &rcBrandAuthor, DT_LEFT | DT_SINGLELINE);

    /* Navigation tabs */
    for (int i = 0; i < TAB_COUNT; i++) {
        RECT tr = GetTabRect(i);
        bool active = (i == g_app.activeTab);
        bool hover  = (i == g_hoverTab);
        if (active) {
            Theme_FillRoundRect(memDc, &tr, 8, th->accent, th->accent);
            SetTextColor(memDc, th->accentText);
            SelectObject(memDc, g_app.fontBodyBold);
        } else if (hover) {
            Theme_FillRoundRect(memDc, &tr, 8, th->bgCardAlt, th->border);
            SetTextColor(memDc, th->textPrimary);
            SelectObject(memDc, g_app.fontBody);
        } else {
            SetTextColor(memDc, th->textSecondary);
            SelectObject(memDc, g_app.fontBody);
        }
        RECT rcTxt = tr;
        rcTxt.left += 10;
        DrawTextW(memDc, kTabLabels[i], -1, &rcTxt, DT_LEFT | DT_SINGLELINE | DT_VCENTER);
    }

    /* Sidebar bottom badge */
    RECT rcBadge = { 12, h - 62, kSidebarW - 12, h - 12 };
    Theme_FillRoundRect(memDc, &rcBadge, 8, th->bgCard, th->border);
    SelectObject(memDc, g_app.fontSmall);
    SetTextColor(memDc, th->textPrimary);
    RECT rcB1 = { 20, h - 56, kSidebarW - 16, h - 38 };
    DrawTextW(memDc, L"Created by Bradley Callison", -1, &rcB1, DT_LEFT | DT_SINGLELINE | DT_END_ELLIPSIS);
    SetTextColor(memDc, th->accent);
    RECT rcB2 = { 20, h - 36, kSidebarW - 16, h - 18 };
    DrawTextW(memDc, L"Rural ERides \x2022 Guest Suite", -1, &rcB2, DT_LEFT | DT_SINGLELINE | DT_END_ELLIPSIS);

    /* Top Header Active Tab Title & Host Pill */
    SelectObject(memDc, g_app.fontTitle);
    SetTextColor(memDc, th->textPrimary);
    RECT rcTitle = { kSidebarW + 18, 12, kSidebarW + 300, 44 };
    DrawTextW(memDc, kTabLabels[g_app.activeTab] + 2, -1, &rcTitle, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

    EnterCriticalSection(&g_app.lock);
    bool hostUp = g_app.host.connected;
    int socC = g_app.host.socTempC;
    int batt = g_app.host.batteryPct;
    wchar_t devModel[128];
    wcsncpy(devModel, g_app.host.deviceModel, 127);
    devModel[127] = 0;
    wchar_t dispMode[64];
    wcsncpy(dispMode, g_app.host.displayMode, 63);
    dispMode[63] = 0;
    int vpW = g_app.host.viewportW;
    int vpH = g_app.host.viewportH;
    int hz  = g_app.host.targetRefreshHz;
    LeaveCriticalSection(&g_app.lock);

    wchar_t pill[96];
    if (hostUp) {
        _snwprintf(pill, 95, L"Android Online \x2022 %d\x00B0C \x2022 %d%%", socC, batt);
        Theme_DrawStatusPill(memDc, kSidebarW + 250, 15, pill, th->success, RGB(10, 14, 18));
    } else {
        Theme_DrawStatusPill(memDc, kSidebarW + 250, 15, L"Relay Offline (10.0.2.2)", th->warning, RGB(16, 16, 16));
    }

    /* Footer live telemetry strip */
    SelectObject(memDc, g_app.fontSmall);
    SetTextColor(memDc, th->textSecondary);
    wchar_t foot[320];
    if (hostUp) {
        wchar_t hzStr[24];
        if (hz == 0) {
            wcsncpy(hzStr, L"Unlocked", 23);
            hzStr[23] = 0;
        } else {
            _snwprintf(hzStr, 23, L"%dHz", (hz > 240) ? 240 : hz);
            hzStr[23] = 0;
        }
        _snwprintf(foot, 319,
            L"Host: %s  |  Path: %s  |  Viewport: %dx%d @ %s  |  Guest: %s  |  %s",
            devModel[0] ? devModel : L"Android",
            dispMode[0] ? dispMode : L"QGE",
            vpW, vpH, hzStr,
            g_app.guest.osLabel,
            STUDIO_BRAND_CREATOR);
    } else {
        _snwprintf(foot, 319,
            L"Guest: %s (%dx%d)  |  Theme: %s  |  Hotkeys: Ctrl+Alt+O OSD, Ctrl+Alt+S Spotlight  |  %s",
            g_app.guest.osLabel, g_app.guest.screenW, g_app.guest.screenH,
            th->name, STUDIO_BRAND_CREATOR);
    }
    RECT rcFootTxt = { kSidebarW + 14, h - kFooterH + 4, w - 14, h - 4 };
    DrawTextW(memDc, foot, -1, &rcFootTxt, DT_LEFT | DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);

    /* Toast banner overlay */
    if (g_app.toastText[0] && GetTickCount() < g_app.toastUntilTick) {
        RECT rcToast = { w - 420, h - kFooterH - 54, w - 18, h - kFooterH - 12 };
        if (rcToast.left < kSidebarW + 16) rcToast.left = kSidebarW + 16;
        Theme_FillRoundRect(memDc, &rcToast, 8, th->accent, th->border);
        SelectObject(memDc, g_app.fontBodyBold);
        SetTextColor(memDc, th->accentText);
        RECT rcTT = rcToast;
        rcTT.left += 12;
        rcTT.right -= 12;
        DrawTextW(memDc, g_app.toastText, -1, &rcTT, DT_LEFT | DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS);
    }

    SelectObject(memDc, oldFont);
    BitBlt(hdc, 0, 0, w, h, memDc, 0, 0, SRCCOPY);
    SelectObject(memDc, oldBmp);
    DeleteObject(memBmp);
    DeleteDC(memDc);
}

static LRESULT CALLBACK MainWndProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            DragAcceptFiles(hwnd, TRUE);
            CreateWindowW(L"BUTTON", L"Spotlight", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                          0, 0, 100, 30, hwnd, (HMENU)IDC_BTN_SPOTLIGHT, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Screenshot", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                          0, 0, 100, 30, hwnd, (HMENU)IDC_BTN_SCREENSHOT, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"OSD HUD", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                          0, 0, 90, 30, hwnd, (HMENU)IDC_BTN_OSD_TOGGLE, g_app.hInst, NULL);
            CreateWindowW(L"BUTTON", L"Theme", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                          0, 0, 96, 30, hwnd, (HMENU)IDC_BTN_THEME_CYCLE, g_app.hInst, NULL);

            int btns[4] = { IDC_BTN_SPOTLIGHT, IDC_BTN_SCREENSHOT, IDC_BTN_OSD_TOGGLE, IDC_BTN_THEME_CYCLE };
            for (int i = 0; i < 4; i++) {
                SendDlgItemMessageW(hwnd, btns[i], WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }

            g_app.hwndTabs[TAB_DASHBOARD] = TabDashboard_Create(hwnd);
            g_app.hwndTabs[TAB_DRIVERS]   = TabDrivers_Create(hwnd);
            g_app.hwndTabs[TAB_STORE]     = TabStore_Create(hwnd);
            g_app.hwndTabs[TAB_DISPLAY]   = TabDisplay_Create(hwnd);
            g_app.hwndTabs[TAB_TUNER]     = TabTuner_Create(hwnd);
            g_app.hwndTabs[TAB_HOSTSHARE] = TabHostShare_Create(hwnd);
            g_app.hwndTabs[TAB_HWBRIDGE]  = TabHwBridge_Create(hwnd);
            g_app.hwndTabs[TAB_SNAPSHOTS] = TabSnapshots_Create(hwnd);
            g_app.hwndTabs[TAB_ABOUT]     = TabAbout_Create(hwnd);
            g_app.hwndTabs[TAB_PHONELINK] = TabPhoneLink_Create(hwnd);
            g_app.hwndTabs[TAB_AI]        = TabAi_Create(hwnd);
            g_app.hwndTabs[TAB_DIAG]      = TabDiag_Create(hwnd);

            LayoutMainChildren(hwnd);
            Studio_SwitchTab(TAB_DASHBOARD);

            RegisterHotKey(hwnd, HOTKEY_TOGGLE_OSD, MOD_CONTROL | MOD_ALT, 'O');
            RegisterHotKey(hwnd, HOTKEY_SPOTLIGHT,  MOD_CONTROL | MOD_ALT, 'S');
            RegisterHotKey(hwnd, HOTKEY_SNAPAI,     MOD_CONTROL | MOD_ALT, 'A');
            RegisterHotKey(hwnd, HOTKEY_CLIPVAULT,  MOD_CONTROL | MOD_ALT, 'V');
            SetTimer(hwnd, TIMER_TOAST_DISMISS, 400, NULL);
            Hud_InitTray(hwnd);
            Theme_ApplyDwmBackdrop(hwnd);
            return 0;
        }
        case WM_SIZE:
            if (wParam == SIZE_MINIMIZED) {
                ShowWindow(hwnd, SW_HIDE);
                Hud_ShowToast(L"SnapVM Guest Studio minimized to tray.");
            } else {
                LayoutMainChildren(hwnd);
                InvalidateRect(hwnd, NULL, FALSE);
            }
            return 0;
        case WM_ERASEBKGND:
            return 1;
        case WM_PAINT: {
            PAINTSTRUCT ps;
            HDC hdc = BeginPaint(hwnd, &ps);
            PaintMainShell(hwnd, hdc);
            EndPaint(hwnd, &ps);
            return 0;
        }
        case WM_MOUSEMOVE: {
            POINT pt = { (int)(short)LOWORD(lParam), (int)(short)HIWORD(lParam) };
            int found = -1;
            if (pt.x < kSidebarW) {
                for (int i = 0; i < TAB_COUNT; i++) {
                    RECT tr = GetTabRect(i);
                    if (PtInRect(&tr, pt)) { found = i; break; }
                }
            }
            if (found != g_hoverTab) {
                g_hoverTab = found;
                InvalidateRect(hwnd, NULL, FALSE);
            }
            return 0;
        }
        case WM_LBUTTONDOWN: {
            POINT pt = { (int)(short)LOWORD(lParam), (int)(short)HIWORD(lParam) };
            if (pt.x < kSidebarW) {
                for (int i = 0; i < TAB_COUNT; i++) {
                    RECT tr = GetTabRect(i);
                    if (PtInRect(&tr, pt)) {
                        Studio_SwitchTab(i);
                        break;
                    }
                }
            }
            return 0;
        }
        case WM_DROPFILES: {
            HDROP hDrop = (HDROP)wParam;
            UINT count = DragQueryFileW(hDrop, 0xFFFFFFFFu, NULL, 0);
            for (UINT i = 0; i < count; i++) {
                wchar_t path[MAX_PATH] = {0};
                if (DragQueryFileW(hDrop, i, path, MAX_PATH)) {
                    Studio_UploadFileCliOrDrop(path);
                }
            }
            DragFinish(hDrop);
            return 0;
        }
        case WM_HOTKEY:
            if (wParam == HOTKEY_TOGGLE_OSD) {
                Hud_ToggleOsd(!g_app.osdVisible);
            } else if (wParam == HOTKEY_SPOTLIGHT) {
                Hud_ToggleSpotlight();
            } else if (wParam == HOTKEY_SNAPAI) {
                ShowWindow(hwnd, SW_RESTORE);
                SetForegroundWindow(hwnd);
                Studio_SwitchTab(TAB_AI);
            } else if (wParam == HOTKEY_CLIPVAULT) {
                Studio_ShowClipboardVault();
            }
            return 0;
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            if (id == IDC_BTN_THEME_CYCLE) {
                Theme_Set((g_app.themeId + 1) % THEME_COUNT);
                wchar_t msg[128];
                _snwprintf(msg, 127, L"Theme switched: %s", Theme_Get(g_app.themeId)->name);
                Hud_ShowToast(msg);
            } else if (id == IDC_BTN_OSD_TOGGLE) {
                Hud_ToggleOsd(!g_app.osdVisible);
            } else if (id == IDC_BTN_SPOTLIGHT) {
                Hud_ToggleSpotlight();
            } else if (id == IDC_BTN_SCREENSHOT) {
                Studio_CaptureAndSendScreenshot();
            } else if (id == IDM_TRAY_SHOW) {
                ShowWindow(hwnd, SW_RESTORE);
                SetForegroundWindow(hwnd);
            } else if (id == IDM_TRAY_OSD) {
                Hud_ToggleOsd(!g_app.osdVisible);
            } else if (id == IDM_TRAY_AUTOFIT) {
                wchar_t logBuf[256] = {0};
                Drv_AutoFitToAndroidViewport(logBuf, 256);
                Hud_ShowToast(logBuf[0] ? logBuf : L"Auto-Fit requested.");
            } else if (id == IDM_TRAY_SCREENSHOT) {
                Studio_CaptureAndSendScreenshot();
            } else if (id == IDM_TRAY_SPOTLIGHT) {
                Hud_ToggleSpotlight();
            } else if (id == IDM_TRAY_EXIT) {
                DestroyWindow(hwnd);
            }
            return 0;
        }
        case WM_STUDIO_TELEMETRY:
            if (g_app.activeTab == TAB_DASHBOARD && g_app.hwndTabs[TAB_DASHBOARD]) {
                TabDashboard_Refresh(g_app.hwndTabs[TAB_DASHBOARD]);
            } else if (g_app.activeTab == TAB_DISPLAY && g_app.hwndTabs[TAB_DISPLAY]) {
                TabDisplay_Refresh(g_app.hwndTabs[TAB_DISPLAY]);
            }
            if (g_app.osdVisible) {
                Hud_RefreshOsd();
            }
            InvalidateRect(hwnd, NULL, FALSE);
            return 0;
        case WM_STUDIO_HWBRIDGE_UPD:
            if (g_app.activeTab == TAB_HWBRIDGE && g_app.hwndTabs[TAB_HWBRIDGE]) {
                TabHwBridge_Refresh(g_app.hwndTabs[TAB_HWBRIDGE]);
            }
            return 0;
        case WM_STUDIO_SYNC_EVENT:
            if (g_app.hwndTabs[TAB_HOSTSHARE]) {
                TabHostShare_Refresh(g_app.hwndTabs[TAB_HOSTSHARE]);
            }
            return 0;
        case WM_STUDIO_BENCH_DONE:
            if (g_app.hwndTabs[TAB_DASHBOARD]) {
                TabDashboard_Refresh(g_app.hwndTabs[TAB_DASHBOARD]);
            }
            return 0;
        case WM_STUDIO_SWITCH_TAB:
            Studio_SwitchTab((int)wParam);
            return 0;
        case WM_STUDIO_TOAST:
            InvalidateRect(hwnd, NULL, FALSE);
            return 0;
        case WM_STUDIO_TRAY:
            if (lParam == WM_LBUTTONDBLCLK || lParam == WM_LBUTTONUP) {
                ShowWindow(hwnd, SW_RESTORE);
                SetForegroundWindow(hwnd);
            } else if (lParam == WM_RBUTTONUP) {
                Hud_ShowTrayMenu(hwnd);
            }
            return 0;
        case WM_TIMER:
            if (wParam == TIMER_TOAST_DISMISS) {
                if (g_app.toastText[0] && GetTickCount() >= g_app.toastUntilTick) {
                    g_app.toastText[0] = 0;
                    InvalidateRect(hwnd, NULL, FALSE);
                }
            }
            return 0;
        case WM_CLOSE:
            DestroyWindow(hwnd);
            return 0;
        case WM_DESTROY:
            InterlockedExchange(&g_app.shuttingDown, 1);
            UnregisterHotKey(hwnd, HOTKEY_TOGGLE_OSD);
            UnregisterHotKey(hwnd, HOTKEY_SPOTLIGHT);
            UnregisterHotKey(hwnd, HOTKEY_SNAPAI);
            UnregisterHotKey(hwnd, HOTKEY_CLIPVAULT);
            Hud_ToggleOsd(false);
            Hud_RemoveTray(hwnd);
            FolderSync_Stop();
            TabHwBridge_StopThread();
            PostQuitMessage(0);
            return 0;
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

int WINAPI wWinMain(HINSTANCE hInstance, HINSTANCE hPrevInstance, PWSTR lpCmdLine, int nCmdShow) {
    (void)hPrevInstance;
    (void)lpCmdLine;

    memset(&g_app, 0, sizeof(g_app));
    g_app.hInst = hInstance;
    g_app.themeId = THEME_OBSIDIAN;
    g_app.clipboardSyncEnabled = true;
    InitializeCriticalSection(&g_app.lock);

    /* Enable PerMonitor DPI awareness dynamically if available */
    HMODULE hUser = GetModuleHandleW(L"user32.dll");
    if (hUser) {
        typedef BOOL (WINAPI *PFN_SetProcessDPIAware)(void);
        FARPROC fp = GetProcAddress(hUser, "SetProcessDPIAware");
        if (fp) {
            PFN_SetProcessDPIAware fn = NULL;
            memcpy(&fn, &fp, sizeof(fn));
            fn();
        }
    }

    INITCOMMONCONTROLSEX icc;
    icc.dwSize = sizeof(icc);
    icc.dwICC = ICC_STANDARD_CLASSES | ICC_LISTVIEW_CLASSES | ICC_PROGRESS_CLASS | ICC_BAR_CLASSES;
    InitCommonControlsEx(&icc);
    OleInitialize(NULL);
    Relay_InitWinsock();

    /* Parse CLI arguments: --upload <path>, --minimized, --autofit, --osd */
    int argc = 0;
    LPWSTR *argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    wchar_t uploadTarget[MAX_PATH] = {0};
    wchar_t printTarget[MAX_PATH] = {0};
    wchar_t galleryTarget[MAX_PATH] = {0};
    wchar_t aiAskPrompt[1024] = {0};
    wchar_t aiFilePath[MAX_PATH] = {0};
    if (argv) {
        for (int i = 1; i < argc; i++) {
            if (_wcsicmp(argv[i], L"--minimized") == 0) {
                g_app.minimizedStart = true;
            } else if (_wcsicmp(argv[i], L"--autofit") == 0) {
                g_app.autoFitStart = true;
            } else if (_wcsicmp(argv[i], L"--osd") == 0) {
                g_app.osdVisible = true;
            } else if (_wcsicmp(argv[i], L"--upload") == 0 && i + 1 < argc) {
                wcsncpy(uploadTarget, argv[++i], MAX_PATH - 1);
            } else if (_wcsicmp(argv[i], L"--print") == 0 && i + 1 < argc) {
                wcsncpy(printTarget, argv[++i], MAX_PATH - 1);
            } else if (_wcsicmp(argv[i], L"--gallery") == 0 && i + 1 < argc) {
                wcsncpy(galleryTarget, argv[++i], MAX_PATH - 1);
            } else if (_wcsicmp(argv[i], L"--ai-ask") == 0 && i + 1 < argc) {
                wcsncpy(aiAskPrompt, argv[++i], 1023);
            } else if (_wcsicmp(argv[i], L"--ai-file") == 0 && i + 1 < argc) {
                wcsncpy(aiFilePath, argv[++i], MAX_PATH - 1);
            }
        }
        LocalFree(argv);
    }

    if (printTarget[0]) {
        wchar_t msg[256] = {0};
        bool ok = Relay_PhonePrintFile(printTarget, msg, 256);
        Relay_CleanupWinsock();
        OleUninitialize();
        DeleteCriticalSection(&g_app.lock);
        return ok ? 0 : 1;
    }
    if (galleryTarget[0]) {
        wchar_t msg[256] = {0};
        bool ok = Relay_PhoneGallerySave(galleryTarget, "image/bmp", msg, 256);
        Relay_CleanupWinsock();
        OleUninitialize();
        DeleteCriticalSection(&g_app.lock);
        return ok ? 0 : 1;
    }

    /* Fast headless CLI mode for Send-To --upload */
    if (uploadTarget[0]) {
        const wchar_t *base = wcsrchr(uploadTarget, L'\\');
        base = base ? (base + 1) : uploadTarget;
        char utf8Name[256] = {0}, encName[512] = {0}, path[640] = {0};
        WideToUtf8(base, utf8Name, sizeof(utf8Name));
        UrlEncodeComponent(utf8Name, encName, sizeof(encName));
        _snprintf(path, sizeof(path) - 1, "/api/hostshare/put?path=%s", encName);
        HttpResponse resp;
        memset(&resp, 0, sizeof(resp));
        bool ok = Relay_UploadFile(path, uploadTarget, "application/octet-stream", &resp);
        Http_Free(&resp);
        Relay_CleanupWinsock();
        OleUninitialize();
        DeleteCriticalSection(&g_app.lock);
        return (ok && resp.statusCode >= 200 && resp.statusCode < 300) ? 0 : 1;
    }

    /* Fast CLI mode for --autofit */
    if (g_app.autoFitStart) {
        HostInfo hi;
        memset(&hi, 0, sizeof(hi));
        if (Relay_FetchHostInfo(&hi)) {
            g_app.host = hi;
            g_app.host.connected = true;
        }
        wchar_t logBuf[256] = {0};
        Drv_AutoFitToAndroidViewport(logBuf, 256);
    }

    Drv_DetectGuestInfo(&g_app.guest);
    Theme_InitResources();
    FolderSync_Init();

    if (!g_app.minimizedStart) {
        Hud_ShowSplash(hInstance);
    }

    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize        = sizeof(wc);
    wc.lpfnWndProc   = MainWndProc;
    wc.hInstance     = hInstance;
    wc.hIcon         = g_app.hIconBig;
    wc.hIconSm       = g_app.hIconSmall;
    wc.hCursor       = LoadCursorW(NULL, IDC_ARROW);
    wc.lpszClassName = L"SnapVMGuestStudioMain";
    RegisterClassExW(&wc);

    int winW = 1120;
    int winH = 720;
    int scrW = GetSystemMetrics(SM_CXSCREEN);
    int scrH = GetSystemMetrics(SM_CYSCREEN);
    if (winW > scrW - 40) winW = scrW - 40;
    if (winH > scrH - 60) winH = scrH - 60;
    int posX = (scrW - winW) / 2;
    int posY = (scrH - winH) / 2;

    g_app.hwndMain = CreateWindowExW(
        WS_EX_APPWINDOW,
        L"SnapVMGuestStudioMain",
        STUDIO_APP_TITLE L" \x2014 " STUDIO_BRAND_CREATOR,
        WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN,
        posX, posY, winW, winH,
        NULL, NULL, hInstance, NULL);

    if (!g_app.hwndMain) {
        Theme_FreeResources();
        Relay_CleanupWinsock();
        OleUninitialize();
        DeleteCriticalSection(&g_app.lock);
        return 1;
    }

    if (g_app.minimizedStart) {
        ShowWindow(g_app.hwndMain, SW_HIDE);
    } else {
        ShowWindow(g_app.hwndMain, nCmdShow ? nCmdShow : SW_SHOW);
        UpdateWindow(g_app.hwndMain);
    }

    if (g_app.osdVisible) {
        Hud_ToggleOsd(true);
    }

    if (aiAskPrompt[0]) {
        Studio_AskAiWithPrompt(aiAskPrompt, L"");
    } else if (aiFilePath[0]) {
        wchar_t ctx[1024] = {0};
        HANDLE hf = CreateFileW(aiFilePath, GENERIC_READ, FILE_SHARE_READ, NULL, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
        if (hf != INVALID_HANDLE_VALUE) {
            char raw[2048] = {0};
            DWORD rd = 0;
            ReadFile(hf, raw, 2047, &rd, NULL);
            CloseHandle(hf);
            Utf8ToWide(raw, ctx, 1024);
        }
        Studio_AskAiWithPrompt(L"Explain this file and highlight any errors or useful tips:", ctx);
    }

    g_telemetryThread = CreateThread(NULL, 0, TelemetryWorkerThread, NULL, 0, NULL);
    TabHwBridge_StartThread();

    MSG msg;
    while (GetMessageW(&msg, NULL, 0, 0) > 0) {
        TranslateMessage(&msg);
        DispatchMessageW(&msg);
    }

    InterlockedExchange(&g_app.shuttingDown, 1);
    if (g_telemetryThread) {
        WaitForSingleObject(g_telemetryThread, 1500);
        CloseHandle(g_telemetryThread);
    }

    Theme_FreeResources();
    Relay_CleanupWinsock();
    OleUninitialize();
    DeleteCriticalSection(&g_app.lock);
    return (int)msg.wParam;
}
