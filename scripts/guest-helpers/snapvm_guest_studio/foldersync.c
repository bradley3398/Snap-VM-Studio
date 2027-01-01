#include "studio_common.h"

static HANDLE g_syncThread = NULL;
static volatile LONG g_syncStop = 0;
static volatile LONG g_syncForceNow = 0;

void FolderSync_Init(void) {
    wchar_t desk[MAX_PATH] = {0};
    if (SUCCEEDED(SHGetFolderPathW(NULL, CSIDL_DESKTOPDIRECTORY, NULL, 0, desk))) {
        _snwprintf(g_app.sync.localDir, MAX_PATH - 1, L"%s\\AndroidDrop", desk);
    } else {
        wcsncpy(g_app.sync.localDir, L"C:\\AndroidDrop", MAX_PATH - 1);
    }
    wcsncpy(g_app.sync.lastAction, L"Idle (Auto-Sync off)", 191);
}

static void SyncOneCycle(const wchar_t *localDir) {
    CreateDirectoryW(localDir, NULL);

    /* 1. Pull remote files from Android HostShare/AndroidDrop that do not exist locally */
    HostShareItem remote[64];
    int rCount = 0;
    if (Relay_FetchHostShareList("AndroidDrop", remote, 64, &rCount)) {
        for (int i = 0; i < rCount; i++) {
            if (remote[i].isDir || !remote[i].name[0]) continue;
            wchar_t localFile[MAX_PATH];
            _snwprintf(localFile, MAX_PATH - 1, L"%s\\%s", localDir, remote[i].name);
            if (GetFileAttributesW(localFile) == INVALID_FILE_ATTRIBUTES) {
                char u8Rel[300] = {0}, enc[600] = {0}, url[700] = {0};
                WideToUtf8(remote[i].relPath[0] ? remote[i].relPath : remote[i].name, u8Rel, sizeof(u8Rel));
                UrlEncodeComponent(u8Rel, enc, sizeof(enc));
                _snprintf(url, sizeof(url) - 1, "/api/hostshare/get?path=%s", enc);
                int64_t got = 0;
                if (Relay_DownloadToFile(url, localFile, NULL, NULL, &got)) {
                    EnterCriticalSection(&g_app.lock);
                    g_app.sync.filesDownloaded++;
                    _snwprintf(g_app.sync.lastAction, 191, L"Pulled %s (%I64d B)", remote[i].name, (long long)got);
                    LeaveCriticalSection(&g_app.lock);
                }
            }
        }
    }

    /* 2. Push local files that are not yet present in Android HostShare/AndroidDrop */
    wchar_t pat[MAX_PATH];
    _snwprintf(pat, MAX_PATH - 1, L"%s\\*", localDir);
    WIN32_FIND_DATAW fd;
    HANDLE hf = FindFirstFileW(pat, &fd);
    if (hf != INVALID_HANDLE_VALUE) {
        do {
            if (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) continue;
            bool existsRemote = false;
            for (int i = 0; i < rCount; i++) {
                if (_wcsicmp(remote[i].name, fd.cFileName) == 0) {
                    existsRemote = true;
                    break;
                }
            }
            if (!existsRemote) {
                wchar_t full[MAX_PATH];
                _snwprintf(full, MAX_PATH - 1, L"%s\\%s", localDir, fd.cFileName);
                char u8Name[256] = {0}, enc[512] = {0}, url[640] = {0};
                WideToUtf8(fd.cFileName, u8Name, sizeof(u8Name));
                UrlEncodeComponent(u8Name, enc, sizeof(enc));
                _snprintf(url, sizeof(url) - 1, "/api/hostshare/put?path=AndroidDrop/%s", enc);
                HttpResponse resp;
                memset(&resp, 0, sizeof(resp));
                if (Relay_UploadFile(url, full, "application/octet-stream", &resp) &&
                    resp.statusCode >= 200 && resp.statusCode < 300) {
                    EnterCriticalSection(&g_app.lock);
                    g_app.sync.filesUploaded++;
                    _snwprintf(g_app.sync.lastAction, 191, L"Pushed %s to Android", fd.cFileName);
                    LeaveCriticalSection(&g_app.lock);
                }
                Http_Free(&resp);
            }
        } while (FindNextFileW(hf, &fd));
        FindClose(hf);
    }

    if (g_app.hwndMain && IsWindow(g_app.hwndMain)) {
        PostMessageW(g_app.hwndMain, WM_STUDIO_SYNC_EVENT, 0, 0);
    }
}

static DWORD WINAPI FolderSyncThreadProc(LPVOID lpParam) {
    (void)lpParam;
    wchar_t dir[MAX_PATH];
    EnterCriticalSection(&g_app.lock);
    wcsncpy(dir, g_app.sync.localDir, MAX_PATH - 1);
    dir[MAX_PATH - 1] = 0;
    LeaveCriticalSection(&g_app.lock);

    CreateDirectoryW(dir, NULL);
    HANDLE hChange = FindFirstChangeNotificationW(dir, FALSE,
        FILE_NOTIFY_CHANGE_FILE_NAME | FILE_NOTIFY_CHANGE_SIZE | FILE_NOTIFY_CHANGE_LAST_WRITE);

    while (!InterlockedCompareExchange(&g_syncStop, 0, 0) &&
           !InterlockedCompareExchange(&g_app.shuttingDown, 0, 0)) {
        SyncOneCycle(dir);
        for (int i = 0; i < 40; i++) {
            if (InterlockedCompareExchange(&g_syncStop, 0, 0)) break;
            if (InterlockedExchange(&g_syncForceNow, 0)) break;
            if (hChange && hChange != INVALID_HANDLE_VALUE) {
                if (WaitForSingleObject(hChange, 150) == WAIT_OBJECT_0) {
                    FindNextChangeNotification(hChange);
                    Sleep(250);
                    break;
                }
            } else {
                Sleep(150);
            }
        }
    }

    if (hChange && hChange != INVALID_HANDLE_VALUE) {
        FindCloseChangeNotification(hChange);
    }
    return 0;
}

void FolderSync_Start(const wchar_t *localDir) {
    FolderSync_Stop();
    EnterCriticalSection(&g_app.lock);
    if (localDir && localDir[0]) {
        wcsncpy(g_app.sync.localDir, localDir, MAX_PATH - 1);
        g_app.sync.localDir[MAX_PATH - 1] = 0;
    }
    g_app.sync.enabled = true;
    wcsncpy(g_app.sync.lastAction, L"Auto-Sync running (AndroidDrop)", 191);
    LeaveCriticalSection(&g_app.lock);

    InterlockedExchange(&g_syncStop, 0);
    g_syncThread = CreateThread(NULL, 0, FolderSyncThreadProc, NULL, 0, NULL);
}

void FolderSync_Stop(void) {
    InterlockedExchange(&g_syncStop, 1);
    if (g_syncThread) {
        WaitForSingleObject(g_syncThread, 1500);
        CloseHandle(g_syncThread);
        g_syncThread = NULL;
    }
    EnterCriticalSection(&g_app.lock);
    g_app.sync.enabled = false;
    LeaveCriticalSection(&g_app.lock);
}

void FolderSync_TriggerNow(void) {
    InterlockedExchange(&g_syncForceNow, 1);
}

void FolderSync_GetState(FolderSyncState *outState) {
    if (!outState) return;
    EnterCriticalSection(&g_app.lock);
    *outState = g_app.sync;
    LeaveCriticalSection(&g_app.lock);
}
