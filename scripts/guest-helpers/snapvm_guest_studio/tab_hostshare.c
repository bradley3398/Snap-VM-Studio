#include "studio_common.h"

#define IDC_HS_LIST     5601
#define IDC_HS_REFRESH  5602
#define IDC_HS_UP       5603
#define IDC_HS_UPLOAD   5604
#define IDC_HS_DOWNLOAD 5605
#define IDC_HS_DELETE   5606
#define IDC_HS_SYNC_BTN 5607
#define IDC_HS_URL_EDIT 5608
#define IDC_HS_URL_SEND 5609
#define IDC_HS_STATUS   5610
#define IDC_HS_CLIP_PUSH 5611
#define IDC_HS_CLIP_PULL 5612
#define IDC_HS_CLIP_SYNC 5613
#define IDC_HS_DROP_HINT 5614

static HostShareItem g_hsItems[MAX_HOSTSHARE_ITEMS];
static int g_hsCount = 0;
static char g_curSubPath[260] = "";

static void RefreshHostShareList(HWND hwnd) {
    HWND hLv = GetDlgItem(hwnd, IDC_HS_LIST);
    if (!hLv) return;
    ListView_DeleteAllItems(hLv);

    int cnt = 0;
    if (!Relay_FetchHostShareList(g_curSubPath, g_hsItems, MAX_HOSTSHARE_ITEMS, &cnt)) {
        SetDlgItemTextW(hwnd, IDC_HS_STATUS, L"Host Share offline (check Android relay on 10.0.2.2:18745).");
        return;
    }
    g_hsCount = cnt;
    for (int i = 0; i < cnt; i++) {
        LVITEMW lvi;
        memset(&lvi, 0, sizeof(lvi));
        lvi.mask = LVIF_TEXT;
        lvi.iItem = i;
        lvi.pszText = g_hsItems[i].name;
        int row = ListView_InsertItem(hLv, &lvi);
        ListView_SetItemText(hLv, row, 1, g_hsItems[i].isDir ? L"<DIR>" : L"File");
        wchar_t sz[48];
        if (g_hsItems[i].isDir) wcsncpy(sz, L"-", 47);
        else _snwprintf(sz, 47, L"%I64d B", (long long)g_hsItems[i].sizeBytes);
        ListView_SetItemText(hLv, row, 2, sz);
        ListView_SetItemText(hLv, row, 3, g_hsItems[i].relPath);
    }

    FolderSyncState fs;
    FolderSync_GetState(&fs);
    wchar_t wSub[260] = {0}, st[384] = {0};
    Utf8ToWide(g_curSubPath, wSub, 260);
    _snwprintf(st, 383, L"Path: /%s (%d items) | Auto-Sync: %s (%lu up/%lu down) | Clip Sync: %s (%lu)",
        wSub, cnt, fs.enabled ? L"ON" : L"OFF",
        (unsigned long)fs.filesUploaded, (unsigned long)fs.filesDownloaded,
        g_app.clipboardSyncEnabled ? L"ON" : L"OFF",
        (unsigned long)g_app.clipSyncCount);
    SetDlgItemTextW(hwnd, IDC_HS_STATUS, st);
    SetDlgItemTextW(hwnd, IDC_HS_SYNC_BTN, fs.enabled ? L"Stop Auto-Sync" : L"Start AndroidDrop Sync");
    SetDlgItemTextW(hwnd, IDC_HS_CLIP_SYNC, g_app.clipboardSyncEnabled ? L"Clip Sync: ON" : L"Clip Sync: OFF");
}

static void LayoutHostShare(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    MoveWindow(GetDlgItem(hwnd, IDC_HS_REFRESH),   16, 14, 88, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_UP),        110, 14, 68, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_UPLOAD),    184, 14, 114, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_DOWNLOAD),  304, 14, 122, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_DELETE),    432, 14, 82, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_SYNC_BTN),  520, 14, 174, 30, TRUE);

    MoveWindow(GetDlgItem(hwnd, IDC_HS_CLIP_PUSH), 16, 50, 148, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_CLIP_PULL), 170, 50, 148, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_CLIP_SYNC), 324, 50, 122, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_DROP_HINT), 456, 55, (w > 476) ? (w - 472) : 120, 22, TRUE);

    MoveWindow(GetDlgItem(hwnd, IDC_HS_LIST),      16, 86, w - 32, (h > 172) ? (h - 172) : 120, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_URL_EDIT),  16, h - 76, w - 210, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_URL_SEND),  w - 186, h - 76, 170, 28, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_HS_STATUS),    16, h - 40, w - 32, 24, TRUE);
}

static LRESULT CALLBACK TabHostShareProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            const wchar_t *lbls[6] = { L"Refresh", L"Up", L"Upload File...", L"Download Sel...", L"Delete", L"Start AndroidDrop Sync" };
            int ids[6] = { IDC_HS_REFRESH, IDC_HS_UP, IDC_HS_UPLOAD, IDC_HS_DOWNLOAD, IDC_HS_DELETE, IDC_HS_SYNC_BTN };
            for (int i = 0; i < 6; i++) {
                HWND b = CreateWindowW(L"BUTTON", lbls[i], WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 100, 32, hwnd, (HMENU)(INT_PTR)ids[i], g_app.hInst, NULL);
                SendMessageW(b, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }
            HWND hLv = CreateWindowExW(WS_EX_CLIENTEDGE, WC_LISTVIEWW, L"",
                WS_CHILD | WS_VISIBLE | LVS_REPORT | LVS_SINGLESEL,
                16, 58, 760, 340, hwnd, (HMENU)IDC_HS_LIST, g_app.hInst, NULL);
            ListView_SetExtendedListViewStyle(hLv, LVS_EX_FULLROWSELECT | LVS_EX_GRIDLINES);
            SendMessageW(hLv, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            const wchar_t *cols[4] = { L"Name", L"Type", L"Size", L"Relative Path" };
            int widths[4] = { 260, 80, 120, 320 };
            for (int c = 0; c < 4; c++) {
                LVCOLUMNW lvc;
                memset(&lvc, 0, sizeof(lvc));
                lvc.mask = LVCF_TEXT | LVCF_WIDTH;
                lvc.pszText = (LPWSTR)cols[c];
                lvc.cx = widths[c];
                ListView_InsertColumn(hLv, c, &lvc);
            }

            HWND hUrl = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"https://ruralerides.com",
                WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL, 16, 420, 560, 28, hwnd, (HMENU)IDC_HS_URL_EDIT, g_app.hInst, NULL);
            HWND bUrl = CreateWindowW(L"BUTTON", L"Open URL on Android",
                WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 586, 420, 170, 28, hwnd, (HMENU)IDC_HS_URL_SEND, g_app.hInst, NULL);
            HWND hSt = CreateWindowW(L"STATIC", L"Drag & drop any file onto Host Share to upload straight to Android.",
                WS_CHILD | WS_VISIBLE, 16, 456, 760, 24, hwnd, (HMENU)IDC_HS_STATUS, g_app.hInst, NULL);
            HWND bClipPush = CreateWindowW(L"BUTTON", L"Push Clip -> Android",
                WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 148, 28, hwnd, (HMENU)IDC_HS_CLIP_PUSH, g_app.hInst, NULL);
            HWND bClipPull = CreateWindowW(L"BUTTON", L"Pull Clip <- Android",
                WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 148, 28, hwnd, (HMENU)IDC_HS_CLIP_PULL, g_app.hInst, NULL);
            HWND bClipSync = CreateWindowW(L"BUTTON", L"Clip Sync: ON",
                WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 122, 28, hwnd, (HMENU)IDC_HS_CLIP_SYNC, g_app.hInst, NULL);
            HWND hHint = CreateWindowW(L"STATIC", L"Drop files here to send to Android",
                WS_CHILD | WS_VISIBLE, 0, 0, 240, 22, hwnd, (HMENU)IDC_HS_DROP_HINT, g_app.hInst, NULL);
            SendMessageW(hUrl, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(bUrl, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(hSt,  WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(bClipPush, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(bClipPull, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(bClipSync, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(hHint, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            DragAcceptFiles(hwnd, TRUE);
            LayoutHostShare(hwnd);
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
        case WM_SIZE:
            LayoutHostShare(hwnd);
            return 0;
        case WM_ERASEBKGND: {
            RECT rc;
            GetClientRect(hwnd, &rc);
            FillRect((HDC)wParam, &rc, g_app.brWindow);
            return 1;
        }
        case WM_CTLCOLORSTATIC:
        case WM_CTLCOLOREDIT:
            return (LRESULT)Theme_HandleCtlColor((HWND)lParam, (HDC)wParam, msg);
        case WM_NOTIFY: {
            NMHDR *nm = (NMHDR *)lParam;
            if (nm && nm->idFrom == IDC_HS_LIST && nm->code == NM_DBLCLK) {
                HWND hLv = GetDlgItem(hwnd, IDC_HS_LIST);
                int sel = ListView_GetNextItem(hLv, -1, LVNI_SELECTED);
                if (sel >= 0 && sel < g_hsCount && g_hsItems[sel].isDir) {
                    WideToUtf8(g_hsItems[sel].relPath, g_curSubPath, sizeof(g_curSubPath));
                    RefreshHostShareList(hwnd);
                }
            }
            return 0;
        }
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            if (id == IDC_HS_REFRESH) {
                RefreshHostShareList(hwnd);
            } else if (id == IDC_HS_UP) {
                char *sl = strrchr(g_curSubPath, '/');
                if (sl) *sl = 0; else g_curSubPath[0] = 0;
                RefreshHostShareList(hwnd);
            } else if (id == IDC_HS_UPLOAD) {
                wchar_t file[MAX_PATH] = {0};
                OPENFILENAMEW ofn;
                memset(&ofn, 0, sizeof(ofn));
                ofn.lStructSize = sizeof(ofn);
                ofn.hwndOwner = hwnd;
                ofn.lpstrFile = file;
                ofn.nMaxFile = MAX_PATH;
                ofn.Flags = OFN_FILEMUSTEXIST | OFN_PATHMUSTEXIST;
                if (GetOpenFileNameW(&ofn)) {
                    Studio_UploadFileCliOrDrop(file);
                }
            } else if (id == IDC_HS_DOWNLOAD) {
                HWND hLv = GetDlgItem(hwnd, IDC_HS_LIST);
                int sel = ListView_GetNextItem(hLv, -1, LVNI_SELECTED);
                if (sel >= 0 && sel < g_hsCount && !g_hsItems[sel].isDir) {
                    wchar_t savePath[MAX_PATH] = {0};
                    wcsncpy(savePath, g_hsItems[sel].name, MAX_PATH - 1);
                    OPENFILENAMEW ofn;
                    memset(&ofn, 0, sizeof(ofn));
                    ofn.lStructSize = sizeof(ofn);
                    ofn.hwndOwner = hwnd;
                    ofn.lpstrFile = savePath;
                    ofn.nMaxFile = MAX_PATH;
                    ofn.Flags = OFN_OVERWRITEPROMPT;
                    if (GetSaveFileNameW(&ofn)) {
                        char u8[300] = {0}, enc[600] = {0}, url[700] = {0};
                        WideToUtf8(g_hsItems[sel].relPath, u8, sizeof(u8));
                        UrlEncodeComponent(u8, enc, sizeof(enc));
                        _snprintf(url, sizeof(url) - 1, "/api/hostshare/get?path=%s", enc);
                        int64_t got = 0;
                        bool ok = Relay_DownloadToFile(url, savePath, NULL, NULL, &got);
                        Hud_ShowToast(ok ? L"Downloaded from Android Host Share!" : L"Download failed.");
                    }
                }
            } else if (id == IDC_HS_DELETE) {
                HWND hLv = GetDlgItem(hwnd, IDC_HS_LIST);
                int sel = ListView_GetNextItem(hLv, -1, LVNI_SELECTED);
                if (sel >= 0 && sel < g_hsCount) {
                    char u8[300] = {0}, enc[600] = {0}, url[700] = {0};
                    WideToUtf8(g_hsItems[sel].relPath, u8, sizeof(u8));
                    UrlEncodeComponent(u8, enc, sizeof(enc));
                    _snprintf(url, sizeof(url) - 1, "/api/hostshare/delete?path=%s", enc);
                    HttpResponse r;
                    bool ok = Relay_Request("DELETE", url, NULL, 0, NULL, &r, 5000);
                    Http_Free(&r);
                    Hud_ShowToast(ok ? L"Deleted from Host Share." : L"Delete failed.");
                    RefreshHostShareList(hwnd);
                }
            } else if (id == IDC_HS_SYNC_BTN) {
                FolderSyncState fs;
                FolderSync_GetState(&fs);
                if (fs.enabled) {
                    FolderSync_Stop();
                    Hud_ShowToast(L"AndroidDrop Auto-Sync stopped.");
                } else {
                    FolderSync_Start(fs.localDir);
                    Hud_ShowToast(L"AndroidDrop Auto-Sync started on Desktop\\AndroidDrop.");
                }
                RefreshHostShareList(hwnd);
            } else if (id == IDC_HS_URL_SEND) {
                wchar_t wUrl[512] = {0};
                char u8Url[512] = {0};
                GetDlgItemTextW(hwnd, IDC_HS_URL_EDIT, wUrl, 511);
                WideToUtf8(wUrl, u8Url, sizeof(u8Url));
                bool ok = Relay_OpenUrlOnAndroid(u8Url);
                Hud_ShowToast(ok ? L"Opened URL on Android browser!" : L"Only http/https URLs supported (or relay offline).");
            } else if (id == IDC_HS_CLIP_PUSH) {
                Studio_PushClipboardToAndroid(true);
                RefreshHostShareList(hwnd);
            } else if (id == IDC_HS_CLIP_PULL) {
                Studio_PullClipboardFromAndroid(true);
                RefreshHostShareList(hwnd);
            } else if (id == IDC_HS_CLIP_SYNC) {
                g_app.clipboardSyncEnabled = !g_app.clipboardSyncEnabled;
                SetDlgItemTextW(hwnd, IDC_HS_CLIP_SYNC, g_app.clipboardSyncEnabled ? L"Clip Sync: ON" : L"Clip Sync: OFF");
                Hud_ShowToast(g_app.clipboardSyncEnabled ? L"Bidirectional clipboard sync enabled." : L"Bidirectional clipboard sync paused.");
                RefreshHostShareList(hwnd);
            }
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabHostShare_Create(HWND parent) {
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = TabHostShareProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMTabHostShare";
    RegisterClassExW(&wc);
    return CreateWindowW(L"SnapVMTabHostShare", L"", WS_CHILD | WS_CLIPCHILDREN,
        0, 0, 800, 560, parent, NULL, g_app.hInst, NULL);
}

void TabHostShare_OnShow(HWND hwnd) {
    RefreshHostShareList(hwnd);
}

void TabHostShare_Refresh(HWND hwnd) {
    RefreshHostShareList(hwnd);
}
