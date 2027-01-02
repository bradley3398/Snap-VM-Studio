#include "studio_common.h"

#define IDC_STORE_LIST       5301
#define IDC_STORE_REFRESH    5302
#define IDC_STORE_INSTALL    5303
#define IDC_STORE_FOLDER     5304
#define IDC_STORE_PROG       5305
#define IDC_STORE_STATUS     5306
#define IDC_STORE_SEARCH     5307
#define IDC_STORE_CAT_BASE   5320 /* 6 pills: All | Drivers | Runtimes | Browsers | Utilities | Media */
#define IDC_STORE_PACK_BASE  5330 /* 5 starter packs */

#define WM_STORE_BATCH_STATUS (WM_APP + 142)

static const wchar_t *kStarterPackNames[5] = {
    L"Pack: Daily", L"Pack: Gaming", L"Pack: Admin", L"Pack: Dev", L"Pack: Retro"
};
static const char *kStarterPackIds[5][6] = {
    { "7zip_x64", "notepadpp_x64", "sumatrapdf_x64", "vlc_x64", "everything_x64", NULL },
    { "dx_june2010", "vcredist_x64", "dosbox_x_x64", "scummvm_x64", "7zip_x64", NULL },
    { "everything_x64", "bleachbit_portable", "sharex", "notepadpp_x64", "powertoys_x64", NULL },
    { "git_windows_x64", "geany_x64", "notepadpp_x64", "everything_x64", "7zip_x64", NULL },
    { "supermium_150_x64", "dosbox_x_x64", "scummvm_x64", "sumatrapdf_x64", "vlc_x64", NULL }
};

static const wchar_t *kStoreCats[6] = {
    L"All", L"Drivers", L"Runtimes", L"Browsers", L"Utilities", L"Media"
};
static const wchar_t *kStoreCatKeys[6] = {
    L"", L"drivers", L"runtimes", L"browsers", L"utilities", L"media"
};

static CatalogItem g_catalog[MAX_CATALOG_ITEMS];
static int g_catalogCount = 0;
static int g_viewMap[MAX_CATALOG_ITEMS];
static int g_viewCount = 0;
static int g_activeCat = 0;
static volatile LONG g_storeBusy = 0;

typedef struct StoreBatchJob {
    HWND hwndTab;
    int  count;
    CatalogItem items[MAX_CATALOG_ITEMS];
} StoreBatchJob;

static bool WideContainsCI(const wchar_t *haystack, const wchar_t *needle) {
    if (!needle || !needle[0]) return true;
    if (!haystack || !haystack[0]) return false;
    wchar_t h[256], n[128];
    wcsncpy(h, haystack, 255); h[255] = 0;
    wcsncpy(n, needle, 127);   n[127] = 0;
    _wcslwr(h);
    _wcslwr(n);
    return (wcsstr(h, n) != NULL);
}

static bool FindFirstExeInDir(const wchar_t *dir, wchar_t *outExe, size_t outCap, int depth) {
    if (depth > 3 || !dir || !outExe || outCap == 0) return false;
    wchar_t pat[MAX_PATH];
    _snwprintf(pat, MAX_PATH - 1, L"%s\\*", dir);
    WIN32_FIND_DATAW fd;
    HANDLE hf = FindFirstFileW(pat, &fd);
    if (hf == INVALID_HANDLE_VALUE) return false;
    bool found = false;
    do {
        if (wcscmp(fd.cFileName, L".") == 0 || wcscmp(fd.cFileName, L"..") == 0) continue;
        wchar_t full[MAX_PATH];
        _snwprintf(full, MAX_PATH - 1, L"%s\\%s", dir, fd.cFileName);
        if (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) {
            if (FindFirstExeInDir(full, outExe, outCap, depth + 1)) {
                found = true;
                break;
            }
        } else {
            size_t len = wcslen(fd.cFileName);
            if (len > 4 && _wcsicmp(fd.cFileName + len - 4, L".exe") == 0) {
                wcsncpy(outExe, full, outCap - 1);
                outExe[outCap - 1] = 0;
                found = true;
                break;
            }
        }
    } while (FindNextFileW(hf, &fd));
    FindClose(hf);
    return found;
}

static void PostStoreStatus(HWND hwnd, const wchar_t *msg) {
    if (!hwnd || !IsWindow(hwnd) || !msg) return;
    size_t len = wcslen(msg) + 1;
    wchar_t *copy = (wchar_t *)malloc(len * sizeof(wchar_t));
    if (!copy) return;
    memcpy(copy, msg, len * sizeof(wchar_t));
    PostMessageW(hwnd, WM_STORE_BATCH_STATUS, 0, (LPARAM)copy);
}

static void StoreProgressCb(int64_t got, int64_t total, void *ctx) {
    HWND hwnd = (HWND)ctx;
    int pct = 0;
    if (total > 0) {
        pct = (int)((got * 100) / total);
        if (pct > 100) pct = 100;
    } else if (got > 0) {
        pct = (int)((got / 65536) % 95) + 5;
    }
    if (hwnd && IsWindow(hwnd)) {
        PostMessageW(hwnd, WM_STUDIO_STORE_PROG, (WPARAM)pct, (LPARAM)(got / 1024));
    }
}

static void SyncChecksFromListView(HWND hwnd) {
    HWND hLv = GetDlgItem(hwnd, IDC_STORE_LIST);
    if (!hLv) return;
    for (int row = 0; row < g_viewCount; row++) {
        int idx = g_viewMap[row];
        if (idx >= 0 && idx < g_catalogCount) {
            g_catalog[idx].checked = ListView_GetCheckState(hLv, row) ? true : false;
        }
    }
}

static void RebuildStoreListView(HWND hwnd) {
    HWND hLv = GetDlgItem(hwnd, IDC_STORE_LIST);
    if (!hLv) return;

    wchar_t filter[128] = {0};
    GetDlgItemTextW(hwnd, IDC_STORE_SEARCH, filter, 127);

    ListView_DeleteAllItems(hLv);
    g_viewCount = 0;

    const wchar_t *catKey = kStoreCatKeys[g_activeCat];
    for (int i = 0; i < g_catalogCount && g_viewCount < MAX_CATALOG_ITEMS; i++) {
        CatalogItem *it = &g_catalog[i];
        if (catKey[0] && _wcsicmp(it->category, catKey) != 0) continue;
        if (filter[0] && !WideContainsCI(it->name, filter) &&
            !WideContainsCI(it->summary, filter) &&
            !WideContainsCI(it->category, filter) &&
            !WideContainsCI(it->minOs, filter)) {
            continue;
        }

        LVITEMW lvi;
        memset(&lvi, 0, sizeof(lvi));
        lvi.mask = LVIF_TEXT;
        lvi.iItem = g_viewCount;
        lvi.pszText = it->name;
        int row = ListView_InsertItem(hLv, &lvi);
        ListView_SetItemText(hLv, row, 1, it->category);
        ListView_SetItemText(hLv, row, 2, it->version);
        ListView_SetItemText(hLv, row, 3, it->cached ? L"[Cached - Instant]" : L"Download");
        ListView_SetItemText(hLv, row, 4, it->minOs);
        ListView_SetItemText(hLv, row, 5, it->summary);
        ListView_SetCheckState(hLv, row, it->checked ? TRUE : FALSE);
        g_viewMap[g_viewCount++] = i;
    }

    wchar_t st[192];
    _snwprintf(st, 191, L"Showing %d of %d verified packages (%s). Check multiple rows for Ninite-style batch install.",
        g_viewCount, g_catalogCount, kStoreCats[g_activeCat]);
    st[191] = 0;
    SetDlgItemTextW(hwnd, IDC_STORE_STATUS, st);
}

static DWORD WINAPI StoreBatchWorker(LPVOID lpParam) {
    StoreBatchJob *job = (StoreBatchJob *)lpParam;
    if (!job) return 1;

    wchar_t dlDir[MAX_PATH] = {0};
    if (FAILED(SHGetFolderPathW(NULL, CSIDL_PROFILE, NULL, 0, dlDir))) {
        GetTempPathW(MAX_PATH, dlDir);
    }
    wchar_t storeDir[MAX_PATH];
    _snwprintf(storeDir, MAX_PATH - 1, L"%s\\Downloads", dlDir);
    CreateDirectoryW(storeDir, NULL);
    _snwprintf(storeDir, MAX_PATH - 1, L"%s\\Downloads\\SnapVM_Store", dlDir);
    CreateDirectoryW(storeDir, NULL);

    CreateDirectoryW(L"C:\\SnapVM_Apps", NULL);
    CreateDirectoryW(L"C:\\SnapVM_Drivers", NULL);

    int okCount = 0;
    for (int i = 0; i < job->count; i++) {
        if (InterlockedCompareExchange(&g_app.shuttingDown, 0, 0)) break;
        const CatalogItem *it = &job->items[i];
        const wchar_t *fname = it->fileName[0] ? it->fileName : L"package_setup.exe";
        wchar_t destFile[MAX_PATH];
        _snwprintf(destFile, MAX_PATH - 1, L"%s\\%s", storeDir, fname);
        destFile[MAX_PATH - 1] = 0;

        wchar_t st[320];
        _snwprintf(st, 319, L"[%d/%d] Downloading %s (SHA-256 verified)...", i + 1, job->count, it->name);
        PostStoreStatus(job->hwndTab, st);

        int64_t gotBytes = 0;
        bool shaOk = true;
        char shaHex[80] = {0};
        bool ok = Relay_DownloadPackageVerified(it->id, destFile, StoreProgressCb, job->hwndTab,
                                                &gotBytes, &shaOk, shaHex, sizeof(shaHex));
        if (!ok || gotBytes <= 0) {
            _snwprintf(st, 319, shaOk ? L"[%d/%d] Download failed for %s." : L"[%d/%d] SHA-256 mismatch for %s — aborted.",
                i + 1, job->count, it->name);
            PostStoreStatus(job->hwndTab, st);
            Hud_ShowToast(st);
            continue;
        }

        okCount++;
        wchar_t wId[80] = {0};
        Utf8ToWide(it->id, wId, 80);

        if (_wcsicmp(it->installHint, L"portable_zip") == 0) {
            wchar_t appDir[MAX_PATH];
            _snwprintf(appDir, MAX_PATH - 1, L"C:\\SnapVM_Apps\\%s", wId);
            wchar_t exLog[256] = {0};
            if (Drv_ExtractArchiveToDir(destFile, appDir, exLog, 256)) {
                wchar_t mainExe[MAX_PATH] = {0};
                if (FindFirstExeInDir(appDir, mainExe, MAX_PATH, 0)) {
                    Drv_CreateDesktopShortcut(it->name, mainExe, L"", it->summary);
                }
                _snwprintf(st, 319, L"[%d/%d] Installed portable %s -> %s", i + 1, job->count, it->name, appDir);
            } else {
                _snwprintf(st, 319, L"[%d/%d] %s", i + 1, job->count, exLog);
            }
            PostStoreStatus(job->hwndTab, st);
        } else if (_wcsicmp(it->installHint, L"driver_iso") == 0 ||
                   _wcsicmp(it->installHint, L"driver_zip") == 0) {
            wchar_t stagedDir[MAX_PATH] = {0}, stageLog[256] = {0};
            if (Drv_StagePackageDrivers(it->id, destFile, NULL, stagedDir, MAX_PATH, stageLog, 256)) {
                wchar_t pnpLog[192] = {0};
                Drv_RunPnputilOnDir(stagedDir, pnpLog, 192);
                _snwprintf(st, 319, L"[%d/%d] Staged %s (%I64d KB) -> %s",
                    i + 1, job->count, it->name, (long long)(gotBytes / 1024), pnpLog);
            } else {
                _snwprintf(st, 319, L"[%d/%d] %s", i + 1, job->count, stageLog);
            }
            PostStoreStatus(job->hwndTab, st);
        } else {
            _snwprintf(st, 319, L"[%d/%d] Verified %s (%I64d KB). Launching installer...",
                i + 1, job->count, it->name, (long long)(gotBytes / 1024));
            PostStoreStatus(job->hwndTab, st);
            ShellExecuteW(g_app.hwndMain, it->requiresAdmin ? L"runas" : L"open", destFile, NULL, storeDir, SW_SHOWNORMAL);
        }
    }

    wchar_t doneMsg[256];
    _snwprintf(doneMsg, 255, L"Batch complete: %d of %d package(s) processed.", okCount, job->count);
    PostStoreStatus(job->hwndTab, doneMsg);
    Hud_ShowToast(doneMsg);
    {
        char utf8Done[256] = {0};
        WideToUtf8(doneMsg, utf8Done, sizeof(utf8Done));
        Relay_PhoneNotify("SnapVM Store", utf8Done);
    }
    PostMessageW(job->hwndTab, WM_STUDIO_STORE_PROG, 0, -1);
    InterlockedExchange(&g_storeBusy, 0);
    free(job);
    return 0;
}

static void RefreshCatalog(HWND hwnd) {
    int cnt = 0;
    if (!Relay_FetchCatalog(g_catalog, MAX_CATALOG_ITEMS, &cnt)) {
        SetDlgItemTextW(hwnd, IDC_STORE_STATUS, L"Android TLS 1.3 Relay offline (10.0.2.2:18745). Click Refresh when online.");
        return;
    }
    g_catalogCount = cnt;
    RebuildStoreListView(hwnd);
}

static void LayoutStore(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;

    /* Row 1: Action buttons + Search box */
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_REFRESH), 16, 14, 128, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_INSTALL), 152, 14, 160, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_FOLDER),  320, 14, 146, 30, TRUE);
    int searchX = 476;
    int searchW = (w - searchX - 16 > 120) ? (w - searchX - 16) : 120;
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_SEARCH), searchX, 16, searchW, 26, TRUE);

    /* Row 2: Category filter pills + Starter Packs */
    int px = 16;
    int pillW[6] = { 52, 68, 74, 74, 74, 62 };
    for (int i = 0; i < 6; i++) {
        MoveWindow(GetDlgItem(hwnd, IDC_STORE_CAT_BASE + i), px, 50, pillW[i], 26, TRUE);
        px += pillW[i] + 4;
    }
    px += 6;
    for (int i = 0; i < 5; i++) {
        MoveWindow(GetDlgItem(hwnd, IDC_STORE_PACK_BASE + i), px, 50, 86, 26, TRUE);
        px += 90;
    }

    MoveWindow(GetDlgItem(hwnd, IDC_STORE_LIST),   16, 84, w - 32, h - 158, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_PROG),   16, h - 64, w - 32, 20, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_STATUS), 16, h - 38, w - 32, 24, TRUE);
}

static LRESULT CALLBACK TabStoreProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            HWND b1 = CreateWindowW(L"BUTTON", L"Refresh Catalog", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                0, 0, 128, 30, hwnd, (HMENU)IDC_STORE_REFRESH, g_app.hInst, NULL);
            HWND b2 = CreateWindowW(L"BUTTON", L"Install Selected", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                0, 0, 160, 30, hwnd, (HMENU)IDC_STORE_INSTALL, g_app.hInst, NULL);
            HWND b3 = CreateWindowW(L"BUTTON", L"Open Downloads", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                0, 0, 146, 30, hwnd, (HMENU)IDC_STORE_FOLDER, g_app.hInst, NULL);
            SendMessageW(b1, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(b2, WM_SETFONT, (WPARAM)g_app.fontBodyBold, TRUE);
            SendMessageW(b3, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            HWND hSearch = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"",
                WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL,
                0, 0, 200, 26, hwnd, (HMENU)IDC_STORE_SEARCH, g_app.hInst, NULL);
            SendMessageW(hSearch, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(hSearch, 0x1501 /* EM_SETCUEBANNER */, FALSE, (LPARAM)L"Search packages...");

            for (int i = 0; i < 6; i++) {
                HWND bp = CreateWindowW(L"BUTTON", kStoreCats[i],
                    WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                    0, 0, 80, 26, hwnd, (HMENU)(INT_PTR)(IDC_STORE_CAT_BASE + i), g_app.hInst, NULL);
                SendMessageW(bp, WM_SETFONT, (WPARAM)(i == 0 ? g_app.fontBodyBold : g_app.fontSmall), TRUE);
            }
            for (int i = 0; i < 5; i++) {
                HWND bk = CreateWindowW(L"BUTTON", kStarterPackNames[i],
                    WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                    0, 0, 86, 26, hwnd, (HMENU)(INT_PTR)(IDC_STORE_PACK_BASE + i), g_app.hInst, NULL);
                SendMessageW(bk, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }

            HWND hLv = CreateWindowExW(WS_EX_CLIENTEDGE, WC_LISTVIEWW, L"",
                WS_CHILD | WS_VISIBLE | LVS_REPORT,
                16, 84, 760, 360, hwnd, (HMENU)IDC_STORE_LIST, g_app.hInst, NULL);
            ListView_SetExtendedListViewStyle(hLv, LVS_EX_CHECKBOXES | LVS_EX_FULLROWSELECT | LVS_EX_GRIDLINES);
            SendMessageW(hLv, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            const wchar_t *cols[6] = { L"Package", L"Category", L"Version", L"Cache", L"Min OS", L"Description" };
            int widths[6] = { 195, 80, 72, 118, 92, 260 };
            for (int c = 0; c < 6; c++) {
                LVCOLUMNW lvc;
                memset(&lvc, 0, sizeof(lvc));
                lvc.mask = LVCF_TEXT | LVCF_WIDTH;
                lvc.pszText = (LPWSTR)cols[c];
                lvc.cx = widths[c];
                ListView_InsertColumn(hLv, c, &lvc);
            }

            HWND hProg = CreateWindowExW(0, PROGRESS_CLASSW, NULL, WS_CHILD | WS_VISIBLE,
                16, 460, 760, 20, hwnd, (HMENU)IDC_STORE_PROG, g_app.hInst, NULL);
            SendMessageW(hProg, PBM_SETRANGE, 0, MAKELPARAM(0, 100));

            HWND hSt = CreateWindowW(L"STATIC", L"Ready. Check one or more packages to batch install over Android TLS 1.3.",
                WS_CHILD | WS_VISIBLE, 16, 488, 760, 24, hwnd, (HMENU)IDC_STORE_STATUS, g_app.hInst, NULL);
            SendMessageW(hSt, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            LayoutStore(hwnd);
            return 0;
        }
        case WM_SIZE:
            LayoutStore(hwnd);
            return 0;
        case WM_ERASEBKGND: {
            RECT rc;
            GetClientRect(hwnd, &rc);
            FillRect((HDC)wParam, &rc, g_app.brWindow);
            return 1;
        }
        case WM_CTLCOLOREDIT:
        case WM_CTLCOLORSTATIC:
            return (LRESULT)Theme_HandleCtlColor((HWND)lParam, (HDC)wParam, msg);
        case WM_STORE_BATCH_STATUS: {
            wchar_t *msgTxt = (wchar_t *)lParam;
            if (msgTxt) {
                SetDlgItemTextW(hwnd, IDC_STORE_STATUS, msgTxt);
                free(msgTxt);
            }
            return 0;
        }
        case WM_STUDIO_STORE_PROG: {
            int pct = (int)wParam;
            int kb  = (int)lParam;
            SendDlgItemMessageW(hwnd, IDC_STORE_PROG, PBM_SETPOS, (WPARAM)pct, 0);
            if (kb >= 0) {
                wchar_t st[128];
                _snwprintf(st, 127, L"Downloading via Android TLS 1.3 Relay... %d%% (%d KB)", pct, kb);
                SetDlgItemTextW(hwnd, IDC_STORE_STATUS, st);
            }
            return 0;
        }
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            int code = HIWORD(wParam);
            if (id == IDC_STORE_SEARCH && code == EN_CHANGE) {
                SyncChecksFromListView(hwnd);
                RebuildStoreListView(hwnd);
            } else if (id >= IDC_STORE_CAT_BASE && id < IDC_STORE_CAT_BASE + 6) {
                SyncChecksFromListView(hwnd);
                g_activeCat = id - IDC_STORE_CAT_BASE;
                for (int i = 0; i < 6; i++) {
                    SendDlgItemMessageW(hwnd, IDC_STORE_CAT_BASE + i, WM_SETFONT,
                        (WPARAM)(i == g_activeCat ? g_app.fontBodyBold : g_app.fontSmall), TRUE);
                }
                RebuildStoreListView(hwnd);
            } else if (id >= IDC_STORE_PACK_BASE && id < IDC_STORE_PACK_BASE + 5) {
                int pIdx = id - IDC_STORE_PACK_BASE;
                int matched = 0;
                for (int i = 0; i < g_catalogCount; i++) {
                    g_catalog[i].checked = false;
                    for (int k = 0; kStarterPackIds[pIdx][k] != NULL; k++) {
                        if (_stricmp(g_catalog[i].id, kStarterPackIds[pIdx][k]) == 0) {
                            g_catalog[i].checked = true;
                            matched++;
                            break;
                        }
                    }
                }
                g_activeCat = 0;
                RebuildStoreListView(hwnd);
                wchar_t msg[128];
                _snwprintf(msg, 127, L"%s selected (%d packages checked). Click 'Install Selected'!", kStarterPackNames[pIdx], matched);
                SetDlgItemTextW(hwnd, IDC_STORE_STATUS, msg);
            } else if (id == IDC_STORE_REFRESH) {
                RefreshCatalog(hwnd);
            } else if (id == IDC_STORE_INSTALL) {
                if (InterlockedCompareExchange(&g_storeBusy, 1, 0) != 0) {
                    Hud_ShowToast(L"A batch install is already in progress.");
                    return 0;
                }
                SyncChecksFromListView(hwnd);
                StoreBatchJob *job = (StoreBatchJob *)calloc(1, sizeof(StoreBatchJob));
                if (!job) { InterlockedExchange(&g_storeBusy, 0); return 0; }
                job->hwndTab = hwnd;

                for (int i = 0; i < g_catalogCount && job->count < MAX_CATALOG_ITEMS; i++) {
                    if (g_catalog[i].checked) {
                        job->items[job->count++] = g_catalog[i];
                    }
                }
                if (job->count == 0) {
                    HWND hLv = GetDlgItem(hwnd, IDC_STORE_LIST);
                    int selRow = ListView_GetNextItem(hLv, -1, LVNI_SELECTED);
                    if (selRow >= 0 && selRow < g_viewCount) {
                        job->items[job->count++] = g_catalog[g_viewMap[selRow]];
                    }
                }
                if (job->count == 0) {
                    free(job);
                    InterlockedExchange(&g_storeBusy, 0);
                    Hud_ShowToast(L"Check or select one or more packages first.");
                    return 0;
                }
                HANDLE h = CreateThread(NULL, 0, StoreBatchWorker, job, 0, NULL);
                if (h) CloseHandle(h);
                else { free(job); InterlockedExchange(&g_storeBusy, 0); }
            } else if (id == IDC_STORE_FOLDER) {
                wchar_t dir[MAX_PATH] = {0}, full[MAX_PATH] = {0};
                SHGetFolderPathW(NULL, CSIDL_PROFILE, NULL, 0, dir);
                _snwprintf(full, MAX_PATH - 1, L"%s\\Downloads\\SnapVM_Store", dir);
                CreateDirectoryW(full, NULL);
                ShellExecuteW(hwnd, L"open", full, NULL, NULL, SW_SHOWNORMAL);
            }
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabStore_Create(HWND parent) {
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = TabStoreProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMTabStore";
    RegisterClassExW(&wc);
    return CreateWindowW(L"SnapVMTabStore", L"", WS_CHILD | WS_CLIPCHILDREN,
        0, 0, 800, 560, parent, NULL, g_app.hInst, NULL);
}

void TabStore_OnShow(HWND hwnd) {
    if (g_catalogCount == 0) {
        RefreshCatalog(hwnd);
    }
}
