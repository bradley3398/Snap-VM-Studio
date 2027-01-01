#include "studio_common.h"

#define IDC_DRV_LIST      5201
#define IDC_DRV_SCAN      5202
#define IDC_DRV_HEAL      5203
#define IDC_DRV_AERO      5204
#define IDC_DRV_VIRTIO    5205
#define IDC_DRV_OEM       5206
#define IDC_DRV_SHORTCUTS 5207
#define IDC_DRV_LOG       5208

static PciDeviceEntry g_pciList[MAX_PCI_DEVICES];
static int g_pciCount = 0;

static void PopulatePciListView(HWND hwnd) {
    HWND hLv = GetDlgItem(hwnd, IDC_DRV_LIST);
    if (!hLv) return;
    ListView_DeleteAllItems(hLv);

    int probs = 0;
    g_pciCount = Pci_ScanAll(g_pciList, MAX_PCI_DEVICES, &probs);
    for (int i = 0; i < g_pciCount; i++) {
        LVITEMW lvi;
        memset(&lvi, 0, sizeof(lvi));
        lvi.mask = LVIF_TEXT;
        lvi.iItem = i;
        lvi.pszText = g_pciList[i].description;
        int row = ListView_InsertItem(hLv, &lvi);

        wchar_t status[64];
        if (g_pciList[i].hasProblem) {
            _snwprintf(status, 63, L"YELLOW BANG (Code %lu)", (unsigned long)g_pciList[i].problemCode);
        } else {
            wcsncpy(status, L"Healthy", 63);
        }
        ListView_SetItemText(hLv, row, 1, status);
        ListView_SetItemText(hLv, row, 2, g_pciList[i].serviceName[0] ? g_pciList[i].serviceName : L"-");
        ListView_SetItemText(hLv, row, 3, g_pciList[i].hardwareId);
        ListView_SetItemText(hLv, row, 4, g_pciList[i].suggestedInfRel[0] ? g_pciList[i].suggestedInfRel : L"-");
    }

    wchar_t summary[256];
    _snwprintf(summary, 255, L"Scanned %d PCI device(s) | Yellow-bang errors: %d | SnapDrivers ISO: %s",
        g_pciCount, probs, g_app.guest.isoDrive[0] ? g_app.guest.isoDrive : L"Not Mounted");
    SetDlgItemTextW(hwnd, IDC_DRV_LOG, summary);
}

static void LayoutDrivers(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    int ids[6] = { IDC_DRV_SCAN, IDC_DRV_HEAL, IDC_DRV_AERO, IDC_DRV_VIRTIO, IDC_DRV_OEM, IDC_DRV_SHORTCUTS };
    int bw = 132;
    for (int i = 0; i < 6; i++) {
        MoveWindow(GetDlgItem(hwnd, ids[i]), 16 + i * (bw + 8), 16, bw, 32, TRUE);
    }
    MoveWindow(GetDlgItem(hwnd, IDC_DRV_LIST), 16, 60, w - 32, h - 166, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_DRV_LOG),  16, h - 96, w - 32, 80, TRUE);
}

static LRESULT CALLBACK TabDriversProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            const wchar_t *labels[6] = {
                L"Scan PCI Devices", L"Auto-Heal All", L"Install Aero/VMVGA",
                L"Stage VirtIO INF", L"OEM Brand Logo", L"Install Shortcuts"
            };
            int ids[6] = { IDC_DRV_SCAN, IDC_DRV_HEAL, IDC_DRV_AERO, IDC_DRV_VIRTIO, IDC_DRV_OEM, IDC_DRV_SHORTCUTS };
            for (int i = 0; i < 6; i++) {
                HWND b = CreateWindowW(L"BUTTON", labels[i], WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                    0, 0, 128, 32, hwnd, (HMENU)(INT_PTR)ids[i], g_app.hInst, NULL);
                SendMessageW(b, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }

            HWND hLv = CreateWindowExW(WS_EX_CLIENTEDGE, WC_LISTVIEWW, L"",
                WS_CHILD | WS_VISIBLE | LVS_REPORT | LVS_SINGLESEL,
                16, 60, 760, 340, hwnd, (HMENU)IDC_DRV_LIST, g_app.hInst, NULL);
            ListView_SetExtendedListViewStyle(hLv, LVS_EX_FULLROWSELECT | LVS_EX_GRIDLINES);
            SendMessageW(hLv, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            const wchar_t *cols[5] = { L"Device Name", L"Status", L"Driver", L"PCI Hardware ID", L"SnapDrivers INF" };
            int widths[5] = { 210, 145, 95, 220, 130 };
            for (int c = 0; c < 5; c++) {
                LVCOLUMNW lvc;
                memset(&lvc, 0, sizeof(lvc));
                lvc.mask = LVCF_TEXT | LVCF_WIDTH;
                lvc.pszText = (LPWSTR)cols[c];
                lvc.cx = widths[c];
                ListView_InsertColumn(hLv, c, &lvc);
            }

            HWND hLog = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"",
                WS_CHILD | WS_VISIBLE | ES_MULTILINE | ES_READONLY | WS_VSCROLL,
                16, 420, 760, 80, hwnd, (HMENU)IDC_DRV_LOG, g_app.hInst, NULL);
            SendMessageW(hLog, WM_SETFONT, (WPARAM)g_app.fontMono, TRUE);

            LayoutDrivers(hwnd);
            return 0;
        }
        case WM_SIZE:
            LayoutDrivers(hwnd);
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
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            wchar_t logBuf[1024] = {0};
            if (id == IDC_DRV_SCAN) {
                Drv_FindSnapDriversIso(g_app.guest.isoDrive, 8);
                PopulatePciListView(hwnd);
            } else if (id == IDC_DRV_HEAL) {
                Drv_FindSnapDriversIso(g_app.guest.isoDrive, 8);
                const wchar_t *iso = g_app.guest.isoDrive[0] ? g_app.guest.isoDrive : g_app.guest.aeroIsoDrive;
                Pci_AutoHealAllYellowBangs(iso, logBuf, 1024);
                SetDlgItemTextW(hwnd, IDC_DRV_LOG, logBuf);
                PopulatePciListView(hwnd);
                Hud_ShowToast(L"PCI yellow-bang auto-heal finished.");
            } else if (id == IDC_DRV_AERO) {
                Drv_FindSnapDriversIso(g_app.guest.isoDrive, 8);
                Drv_RunIsoScript(g_app.guest.isoDrive, L"AERO\\SETUP_AERO.CMD", true, logBuf, 1024);
                SetDlgItemTextW(hwnd, IDC_DRV_LOG, logBuf);
            } else if (id == IDC_DRV_VIRTIO) {
                Drv_FindSnapDriversIso(g_app.guest.isoDrive, 8);
                wchar_t vdir[MAX_PATH];
                _snwprintf(vdir, MAX_PATH - 1, L"%sVIRTIO", g_app.guest.isoDrive);
                Drv_RunPnputilOnDir(vdir, logBuf, 1024);
                SetDlgItemTextW(hwnd, IDC_DRV_LOG, logBuf);
            } else if (id == IDC_DRV_OEM) {
                Drv_InstallOemBranding(logBuf, 1024);
                SetDlgItemTextW(hwnd, IDC_DRV_LOG, logBuf);
                Hud_ShowToast(logBuf);
            } else if (id == IDC_DRV_SHORTCUTS) {
                Drv_InstallShortcutsAndSendTo(logBuf, 1024);
                SetDlgItemTextW(hwnd, IDC_DRV_LOG, logBuf);
                Hud_ShowToast(logBuf);
            }
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabDrivers_Create(HWND parent) {
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = TabDriversProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMTabDrivers";
    RegisterClassExW(&wc);
    return CreateWindowW(L"SnapVMTabDrivers", L"", WS_CHILD | WS_CLIPCHILDREN,
        0, 0, 800, 560, parent, NULL, g_app.hInst, NULL);
}

void TabDrivers_OnShow(HWND hwnd) {
    PopulatePciListView(hwnd);
}
