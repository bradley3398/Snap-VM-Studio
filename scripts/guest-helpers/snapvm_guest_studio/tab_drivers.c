#include "studio_common.h"

#define IDC_DRV_LIST        5201
#define IDC_DRV_SCAN        5202
#define IDC_DRV_HEAL        5203
#define IDC_DRV_AERO        5204
#define IDC_DRV_VIRTIO      5205
#define IDC_DRV_OEM         5206
#define IDC_DRV_SHORTCUTS   5207
#define IDC_DRV_LOG         5208
#define IDC_DRV_TCG_HINT    5209
#define IDC_DRV_AUTOFIX_ONE 5210
#define IDC_DRV_FIXALL_SNAP 5211
#define IDC_DRV_PREP_ANTI7B 5212

#define WM_DRV_WORKER_DONE  (WM_APP + 140)

static PciDeviceEntry g_pciList[MAX_PCI_DEVICES];
static int g_pciCount = 0;
static volatile LONG g_drvBusy = 0;

typedef struct DrvWorkerJob {
    HWND hwndTab;
    int  mode; /* 1=autofix one, 2=fix all w/ snapshot, 3=prep virtio anti-0x7B */
    PciDeviceEntry dev;
} DrvWorkerJob;

static DWORD WINAPI DriversWorkerThread(LPVOID lpParam) {
    DrvWorkerJob *job = (DrvWorkerJob *)lpParam;
    if (!job) return 1;

    wchar_t *logBuf = (wchar_t *)calloc(2048, sizeof(wchar_t));
    if (logBuf) {
        if (job->mode == 1) {
            Pci_AutoFixDeviceFromRelay(&job->dev, logBuf, 2048);
        } else if (job->mode == 2) {
            Pci_FixAllMissingWithSnapshot(logBuf, 2048);
        } else if (job->mode == 3) {
            Pci_PrepVirtioBootAndZeroUhci(logBuf, 2048);
        }
        if (job->hwndTab && IsWindow(job->hwndTab)) {
            PostMessageW(job->hwndTab, WM_DRV_WORKER_DONE, (WPARAM)job->mode, (LPARAM)logBuf);
        } else {
            free(logBuf);
        }
    }
    InterlockedExchange(&g_drvBusy, 0);
    free(job);
    return 0;
}

static void StartDriversJob(HWND hwnd, int mode, const PciDeviceEntry *dev) {
    if (InterlockedCompareExchange(&g_drvBusy, 1, 0) != 0) {
        Hud_ShowToast(L"A driver operation is already running.");
        return;
    }
    DrvWorkerJob *job = (DrvWorkerJob *)calloc(1, sizeof(DrvWorkerJob));
    if (!job) {
        InterlockedExchange(&g_drvBusy, 0);
        return;
    }
    job->hwndTab = hwnd;
    job->mode = mode;
    if (dev) job->dev = *dev;

    if (mode == 1) {
        SetDlgItemTextW(hwnd, IDC_DRV_LOG, L"Downloading & staging missing driver via Android relay...");
    } else if (mode == 2) {
        SetDlgItemTextW(hwnd, IDC_DRV_LOG, L"Saving QMP snapshot (pre_driver_autofix) & auto-fixing all missing drivers...");
    } else {
        SetDlgItemTextW(hwnd, IDC_DRV_LOG, L"Preparing VirtIO boot drivers (viostor, NetKVM, vioserial, vioinput) & setting viostor Start=0...");
    }

    HANDLE h = CreateThread(NULL, 0, DriversWorkerThread, job, 0, NULL);
    if (h) CloseHandle(h);
    else {
        free(job);
        InterlockedExchange(&g_drvBusy, 0);
    }
}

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
        } else if (g_pciList[i].isUhci) {
            wcsncpy(status, L"Healthy (UHCI)", 63);
        } else {
            wcsncpy(status, L"Healthy", 63);
        }
        status[63] = 0;
        ListView_SetItemText(hLv, row, 1, status);
        ListView_SetItemText(hLv, row, 2, g_pciList[i].serviceName[0] ? g_pciList[i].serviceName : L"-");
        ListView_SetItemText(hLv, row, 3, g_pciList[i].hardwareId);
        ListView_SetItemText(hLv, row, 4, g_pciList[i].suggestedInfRel[0] ? g_pciList[i].suggestedInfRel : L"-");

        wchar_t wPkg[64] = L"-";
        if (g_pciList[i].catalogPkgId[0]) {
            Utf8ToWide(g_pciList[i].catalogPkgId, wPkg, 64);
        }
        ListView_SetItemText(hLv, row, 5, wPkg);
    }

    wchar_t summary[256];
    _snwprintf(summary, 255, L"Scanned %d PCI device(s) | Yellow-bang errors: %d | SnapDrivers ISO: %s",
        g_pciCount, probs, g_app.guest.isoDrive[0] ? g_app.guest.isoDrive : L"Not Mounted");
    summary[255] = 0;
    SetDlgItemTextW(hwnd, IDC_DRV_LOG, summary);
}

static void LayoutDrivers(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;

    int row1[5] = { IDC_DRV_SCAN, IDC_DRV_AUTOFIX_ONE, IDC_DRV_FIXALL_SNAP, IDC_DRV_PREP_ANTI7B, IDC_DRV_HEAL };
    int r1w[5]  = { 116, 166, 198, 178, 126 };
    int x = 16;
    for (int i = 0; i < 5; i++) {
        MoveWindow(GetDlgItem(hwnd, row1[i]), x, 14, r1w[i], 30, TRUE);
        x += r1w[i] + 6;
    }

    int row2[4] = { IDC_DRV_AERO, IDC_DRV_VIRTIO, IDC_DRV_OEM, IDC_DRV_SHORTCUTS };
    int r2w[4]  = { 150, 150, 140, 150 };
    x = 16;
    for (int i = 0; i < 4; i++) {
        MoveWindow(GetDlgItem(hwnd, row2[i]), x, 50, r2w[i], 28, TRUE);
        x += r2w[i] + 6;
    }

    MoveWindow(GetDlgItem(hwnd, IDC_DRV_TCG_HINT), 16, 84, w - 32, 22, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_DRV_LIST),     16, 110, w - 32, h - 220, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_DRV_LOG),      16, h - 102, w - 32, 86, TRUE);
}

static LRESULT CALLBACK TabDriversProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            const struct { int id; const wchar_t *label; } buttons[9] = {
                { IDC_DRV_SCAN,        L"Scan PCI" },
                { IDC_DRV_AUTOFIX_ONE, L"Auto-Fix Missing Driver" },
                { IDC_DRV_FIXALL_SNAP, L"Fix ALL Missing (Snapshot)" },
                { IDC_DRV_PREP_ANTI7B, L"Prep VirtIO / Zero-UHCI" },
                { IDC_DRV_HEAL,        L"Auto-Heal ISO" },
                { IDC_DRV_AERO,        L"SVGA Driver Only" },
                { IDC_DRV_VIRTIO,      L"Stage VirtIO INF" },
                { IDC_DRV_OEM,         L"OEM Brand Logo" },
                { IDC_DRV_SHORTCUTS,   L"Install Shortcuts" }
            };
            for (int i = 0; i < 9; i++) {
                HWND b = CreateWindowW(L"BUTTON", buttons[i].label, WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                    0, 0, 128, 30, hwnd, (HMENU)(INT_PTR)buttons[i].id, g_app.hInst, NULL);
                SendMessageW(b, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }

            HWND hHint = CreateWindowW(L"STATIC",
                L"Recommended for TCG: Standalone SVGA Driver Only (Skip Full VMware Tools Bloat) + Anti-0x7B VirtIO prep (viostor Start=0).",
                WS_CHILD | WS_VISIBLE | SS_LEFT,
                16, 84, 760, 22, hwnd, (HMENU)IDC_DRV_TCG_HINT, g_app.hInst, NULL);
            SendMessageW(hHint, WM_SETFONT, (WPARAM)g_app.fontBodyBold, TRUE);

            HWND hLv = CreateWindowExW(WS_EX_CLIENTEDGE, WC_LISTVIEWW, L"",
                WS_CHILD | WS_VISIBLE | LVS_REPORT | LVS_SINGLESEL,
                16, 110, 760, 300, hwnd, (HMENU)IDC_DRV_LIST, g_app.hInst, NULL);
            ListView_SetExtendedListViewStyle(hLv, LVS_EX_FULLROWSELECT | LVS_EX_GRIDLINES);
            SendMessageW(hLv, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            const wchar_t *cols[6] = { L"Device Name", L"Status", L"Driver", L"PCI Hardware ID", L"SnapDrivers INF", L"Relay Catalog ID" };
            int widths[6] = { 185, 130, 80, 195, 115, 145 };
            for (int c = 0; c < 6; c++) {
                LVCOLUMNW lvc;
                memset(&lvc, 0, sizeof(lvc));
                lvc.mask = LVCF_TEXT | LVCF_WIDTH;
                lvc.pszText = (LPWSTR)cols[c];
                lvc.cx = widths[c];
                ListView_InsertColumn(hLv, c, &lvc);
            }

            HWND hLog = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"",
                WS_CHILD | WS_VISIBLE | ES_MULTILINE | ES_READONLY | WS_VSCROLL,
                16, 420, 760, 86, hwnd, (HMENU)IDC_DRV_LOG, g_app.hInst, NULL);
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
        case WM_DRV_WORKER_DONE: {
            wchar_t *logBuf = (wchar_t *)lParam;
            if (logBuf) {
                SetDlgItemTextW(hwnd, IDC_DRV_LOG, logBuf);
                Hud_ShowToast(wParam == 3 ? L"VirtIO Anti-0x7B prep finished." : L"Relay driver auto-fix finished.");
                free(logBuf);
            }
            return 0;
        }
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            wchar_t logBuf[1024] = {0};
            if (id == IDC_DRV_SCAN) {
                Drv_FindSnapDriversIso(g_app.guest.isoDrive, 8);
                PopulatePciListView(hwnd);
            } else if (id == IDC_DRV_AUTOFIX_ONE) {
                HWND hLv = GetDlgItem(hwnd, IDC_DRV_LIST);
                int sel = ListView_GetNextItem(hLv, -1, LVNI_SELECTED);
                if (sel < 0 || sel >= g_pciCount) {
                    Hud_ShowToast(L"Select a PCI device row first.");
                    return 0;
                }
                StartDriversJob(hwnd, 1, &g_pciList[sel]);
            } else if (id == IDC_DRV_FIXALL_SNAP) {
                StartDriversJob(hwnd, 2, NULL);
            } else if (id == IDC_DRV_PREP_ANTI7B) {
                StartDriversJob(hwnd, 3, NULL);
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
