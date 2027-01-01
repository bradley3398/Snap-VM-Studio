#include "studio_common.h"

#define IDC_SNAP_LIST    5801
#define IDC_SNAP_LABEL   5802
#define IDC_SNAP_CREATE  5803
#define IDC_SNAP_DELETE  5804
#define IDC_SNAP_REFRESH 5805
#define IDC_SNAP_STATUS  5806

static VmSnapshotEntry g_snaps[MAX_VM_SNAPSHOTS];
static int g_snapCount = 0;

static void RefreshSnapshots(HWND hwnd) {
    HWND hLv = GetDlgItem(hwnd, IDC_SNAP_LIST);
    if (!hLv) return;
    ListView_DeleteAllItems(hLv);

    int cnt = 0;
    if (!Relay_FetchSnapshots(g_snaps, MAX_VM_SNAPSHOTS, &cnt)) {
        SetDlgItemTextW(hwnd, IDC_SNAP_STATUS, L"QMP Snapshot Time-Machine unavailable (check Android relay / QMP socket).");
        return;
    }
    g_snapCount = cnt;
    for (int i = 0; i < cnt; i++) {
        LVITEMW lvi;
        memset(&lvi, 0, sizeof(lvi));
        lvi.mask = LVIF_TEXT;
        lvi.iItem = i;
        lvi.pszText = g_snaps[i].id;
        int row = ListView_InsertItem(hLv, &lvi);
        ListView_SetItemText(hLv, row, 1, g_snaps[i].tag);
        ListView_SetItemText(hLv, row, 2, g_snaps[i].vmSize);
        ListView_SetItemText(hLv, row, 3, g_snaps[i].dateStr);
        ListView_SetItemText(hLv, row, 4, g_snaps[i].vmClock);
    }
    wchar_t st[160];
    _snwprintf(st, 159, L"Loaded %d live QCOW2 snapshot(s) via Android QMP Bridge.", cnt);
    SetDlgItemTextW(hwnd, IDC_SNAP_STATUS, st);
}

static void LayoutSnapshots(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    MoveWindow(GetDlgItem(hwnd, IDC_SNAP_LABEL),   16, 16, 260, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_SNAP_CREATE),  284, 16, 168, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_SNAP_DELETE),  460, 16, 148, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_SNAP_REFRESH), 616, 16, 110, 30, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_SNAP_LIST),    16, 58, w - 32, h - 104, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_SNAP_STATUS),  16, h - 36, w - 32, 24, TRUE);
}

static LRESULT CALLBACK TabSnapshotsProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            HWND hEd = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"clean_checkpoint",
                WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL, 16, 16, 260, 30, hwnd, (HMENU)IDC_SNAP_LABEL, g_app.hInst, NULL);
            HWND b1 = CreateWindowW(L"BUTTON", L"Save Live Snapshot", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 160, 30, hwnd, (HMENU)IDC_SNAP_CREATE, g_app.hInst, NULL);
            HWND b2 = CreateWindowW(L"BUTTON", L"Delete Selected",    WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 140, 30, hwnd, (HMENU)IDC_SNAP_DELETE, g_app.hInst, NULL);
            HWND b3 = CreateWindowW(L"BUTTON", L"Refresh",            WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 0, 0, 100, 30, hwnd, (HMENU)IDC_SNAP_REFRESH, g_app.hInst, NULL);
            SendMessageW(hEd, WM_SETFONT, (WPARAM)g_app.fontBody, TRUE);
            SendMessageW(b1,  WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(b2,  WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(b3,  WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            HWND hLv = CreateWindowExW(WS_EX_CLIENTEDGE, WC_LISTVIEWW, L"",
                WS_CHILD | WS_VISIBLE | LVS_REPORT | LVS_SINGLESEL,
                16, 58, 760, 380, hwnd, (HMENU)IDC_SNAP_LIST, g_app.hInst, NULL);
            ListView_SetExtendedListViewStyle(hLv, LVS_EX_FULLROWSELECT | LVS_EX_GRIDLINES);
            SendMessageW(hLv, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            const wchar_t *cols[5] = { L"ID", L"Snapshot Tag", L"VM State Size", L"Date", L"VM Clock" };
            int widths[5] = { 60, 230, 130, 190, 150 };
            for (int c = 0; c < 5; c++) {
                LVCOLUMNW lvc;
                memset(&lvc, 0, sizeof(lvc));
                lvc.mask = LVCF_TEXT | LVCF_WIDTH;
                lvc.pszText = (LPWSTR)cols[c];
                lvc.cx = widths[c];
                ListView_InsertColumn(hLv, c, &lvc);
            }

            HWND hSt = CreateWindowW(L"STATIC", L"Snapshots save full live VM state directly on the Android host via QMP.",
                WS_CHILD | WS_VISIBLE, 16, 460, 760, 24, hwnd, (HMENU)IDC_SNAP_STATUS, g_app.hInst, NULL);
            SendMessageW(hSt, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            LayoutSnapshots(hwnd);
            return 0;
        }
        case WM_SIZE:
            LayoutSnapshots(hwnd);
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
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            if (id == IDC_SNAP_REFRESH) {
                RefreshSnapshots(hwnd);
            } else if (id == IDC_SNAP_CREATE) {
                wchar_t wLbl[96] = {0}, outMsg[256] = {0};
                char u8Lbl[96] = {0};
                GetDlgItemTextW(hwnd, IDC_SNAP_LABEL, wLbl, 95);
                WideToUtf8(wLbl, u8Lbl, sizeof(u8Lbl));
                SetDlgItemTextW(hwnd, IDC_SNAP_STATUS, L"Saving live QCOW2 snapshot via QMP (please wait)...");
                Relay_CreateSnapshot(u8Lbl, outMsg, 256);
                SetDlgItemTextW(hwnd, IDC_SNAP_STATUS, outMsg);
                Hud_ShowToast(outMsg);
                RefreshSnapshots(hwnd);
            } else if (id == IDC_SNAP_DELETE) {
                HWND hLv = GetDlgItem(hwnd, IDC_SNAP_LIST);
                int sel = ListView_GetNextItem(hLv, -1, LVNI_SELECTED);
                if (sel >= 0 && sel < g_snapCount) {
                    char u8Tag[96] = {0};
                    wchar_t outMsg[256] = {0};
                    WideToUtf8(g_snaps[sel].tag, u8Tag, sizeof(u8Tag));
                    Relay_DeleteSnapshot(u8Tag, outMsg, 256);
                    SetDlgItemTextW(hwnd, IDC_SNAP_STATUS, outMsg);
                    Hud_ShowToast(outMsg);
                    RefreshSnapshots(hwnd);
                }
            }
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabSnapshots_Create(HWND parent) {
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = TabSnapshotsProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMTabSnapshots";
    RegisterClassExW(&wc);
    return CreateWindowW(L"SnapVMTabSnapshots", L"", WS_CHILD | WS_CLIPCHILDREN,
        0, 0, 800, 560, parent, NULL, g_app.hInst, NULL);
}

void TabSnapshots_OnShow(HWND hwnd) {
    RefreshSnapshots(hwnd);
}

void TabSnapshots_Refresh(HWND hwnd) {
    RefreshSnapshots(hwnd);
}
