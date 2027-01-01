#include "studio_common.h"

#define IDC_STORE_LIST    5301
#define IDC_STORE_REFRESH 5302
#define IDC_STORE_INSTALL 5303
#define IDC_STORE_FOLDER  5304
#define IDC_STORE_PROG    5305
#define IDC_STORE_STATUS  5306

static CatalogItem g_catalog[MAX_CATALOG_ITEMS];
static int g_catalogCount = 0;
static volatile LONG g_storeBusy = 0;

typedef struct StoreDlJob {
    HWND hwndTab;
    CatalogItem item;
} StoreDlJob;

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

static DWORD WINAPI StoreDownloadWorker(LPVOID lpParam) {
    StoreDlJob *job = (StoreDlJob *)lpParam;
    if (!job) return 1;

    wchar_t dlDir[MAX_PATH] = {0};
    if (FAILED(SHGetFolderPathW(NULL, CSIDL_PROFILE, NULL, 0, dlDir))) {
        GetTempPathW(MAX_PATH, dlDir);
    }
    wchar_t storeDir[MAX_PATH], destFile[MAX_PATH];
    _snwprintf(storeDir, MAX_PATH - 1, L"%s\\Downloads", dlDir);
    CreateDirectoryW(storeDir, NULL);
    _snwprintf(storeDir, MAX_PATH - 1, L"%s\\Downloads\\SnapVM_Store", dlDir);
    CreateDirectoryW(storeDir, NULL);

    const wchar_t *fname = job->item.fileName[0] ? job->item.fileName : L"package_setup.exe";
    _snwprintf(destFile, MAX_PATH - 1, L"%s\\%s", storeDir, fname);

    char encId[128] = {0}, url[256] = {0};
    UrlEncodeComponent(job->item.id, encId, sizeof(encId));
    _snprintf(url, sizeof(url) - 1, "/api/download?id=%s", encId);

    int64_t gotBytes = 0;
    bool ok = Relay_DownloadToFile(url, destFile, StoreProgressCb, job->hwndTab, &gotBytes);
    if (ok && gotBytes > 0) {
        wchar_t msg[300];
        _snwprintf(msg, 299, L"Downloaded %s (%I64d KB). Launching installer...", job->item.name, (long long)(gotBytes / 1024));
        SetDlgItemTextW(job->hwndTab, IDC_STORE_STATUS, msg);
        Hud_ShowToast(msg);
        ShellExecuteW(g_app.hwndMain, job->item.requiresAdmin ? L"runas" : L"open", destFile, NULL, storeDir, SW_SHOWNORMAL);
    } else {
        wchar_t msg[256];
        _snwprintf(msg, 255, L"Download failed for %s (check Android internet & relay).", job->item.name);
        SetDlgItemTextW(job->hwndTab, IDC_STORE_STATUS, msg);
        Hud_ShowToast(msg);
    }

    PostMessageW(job->hwndTab, WM_STUDIO_STORE_PROG, 0, -1);
    InterlockedExchange(&g_storeBusy, 0);
    free(job);
    return 0;
}

static void RefreshCatalog(HWND hwnd) {
    HWND hLv = GetDlgItem(hwnd, IDC_STORE_LIST);
    if (!hLv) return;
    ListView_DeleteAllItems(hLv);

    int cnt = 0;
    if (!Relay_FetchCatalog(g_catalog, MAX_CATALOG_ITEMS, &cnt)) {
        SetDlgItemTextW(hwnd, IDC_STORE_STATUS, L"Android TLS 1.3 Relay offline (10.0.2.2:18745). Click Refresh when online.");
        return;
    }
    g_catalogCount = cnt;
    for (int i = 0; i < cnt; i++) {
        LVITEMW lvi;
        memset(&lvi, 0, sizeof(lvi));
        lvi.mask = LVIF_TEXT;
        lvi.iItem = i;
        lvi.pszText = g_catalog[i].name;
        int row = ListView_InsertItem(hLv, &lvi);
        ListView_SetItemText(hLv, row, 1, g_catalog[i].category);
        ListView_SetItemText(hLv, row, 2, g_catalog[i].version);
        ListView_SetItemText(hLv, row, 3, g_catalog[i].minOs);
        ListView_SetItemText(hLv, row, 4, g_catalog[i].summary);
    }
    wchar_t st[160];
    _snwprintf(st, 159, L"Loaded %d verified packages via Android TLS 1.3 Relay (SHA-256 allowlist).", cnt);
    SetDlgItemTextW(hwnd, IDC_STORE_STATUS, st);
}

static void LayoutStore(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_REFRESH), 16, 16, 140, 32, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_INSTALL), 166, 16, 190, 32, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_FOLDER),  366, 16, 170, 32, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_LIST),    16, 60, w - 32, h - 134, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_PROG),    16, h - 64, w - 32, 20, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_STORE_STATUS),  16, h - 38, w - 32, 24, TRUE);
}

static LRESULT CALLBACK TabStoreProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            HWND b1 = CreateWindowW(L"BUTTON", L"Refresh Catalog", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 140, 32, hwnd, (HMENU)IDC_STORE_REFRESH, g_app.hInst, NULL);
            HWND b2 = CreateWindowW(L"BUTTON", L"Download & Install Selected", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 190, 32, hwnd, (HMENU)IDC_STORE_INSTALL, g_app.hInst, NULL);
            HWND b3 = CreateWindowW(L"BUTTON", L"Open Downloads Folder", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 170, 32, hwnd, (HMENU)IDC_STORE_FOLDER, g_app.hInst, NULL);
            SendMessageW(b1, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(b2, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(b3, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            HWND hLv = CreateWindowExW(WS_EX_CLIENTEDGE, WC_LISTVIEWW, L"",
                WS_CHILD | WS_VISIBLE | LVS_REPORT | LVS_SINGLESEL,
                16, 60, 760, 380, hwnd, (HMENU)IDC_STORE_LIST, g_app.hInst, NULL);
            ListView_SetExtendedListViewStyle(hLv, LVS_EX_FULLROWSELECT | LVS_EX_GRIDLINES);
            SendMessageW(hLv, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            const wchar_t *cols[5] = { L"Package", L"Category", L"Version", L"Min OS", L"Description" };
            int widths[5] = { 180, 105, 85, 85, 345 };
            for (int c = 0; c < 5; c++) {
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

            HWND hSt = CreateWindowW(L"STATIC", L"Ready. Select a package to download over Android TLS 1.3.",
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
        case WM_CTLCOLORSTATIC:
            return (LRESULT)Theme_HandleCtlColor((HWND)lParam, (HDC)wParam, msg);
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
            if (id == IDC_STORE_REFRESH) {
                RefreshCatalog(hwnd);
            } else if (id == IDC_STORE_INSTALL) {
                if (InterlockedCompareExchange(&g_storeBusy, 1, 0) != 0) {
                    Hud_ShowToast(L"A download is already in progress.");
                    return 0;
                }
                HWND hLv = GetDlgItem(hwnd, IDC_STORE_LIST);
                int sel = ListView_GetNextItem(hLv, -1, LVNI_SELECTED);
                if (sel < 0 || sel >= g_catalogCount) {
                    InterlockedExchange(&g_storeBusy, 0);
                    Hud_ShowToast(L"Select a package first.");
                    return 0;
                }
                StoreDlJob *job = (StoreDlJob *)calloc(1, sizeof(StoreDlJob));
                if (!job) { InterlockedExchange(&g_storeBusy, 0); return 0; }
                job->hwndTab = hwnd;
                job->item = g_catalog[sel];
                HANDLE h = CreateThread(NULL, 0, StoreDownloadWorker, job, 0, NULL);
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
