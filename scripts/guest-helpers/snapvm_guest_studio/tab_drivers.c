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
#define IDC_DRV_ONECLICK    5213
#define IDC_DRV_RUNTIMES    5214
#define IDC_DRV_DEVMGMT     5215
#define IDC_DRV_REPORT      5216
#define IDC_DRV_FILTER_ALL  5217
#define IDC_DRV_FILTER_MISS 5218
#define IDC_DRV_FILTER_GPU  5219
#define IDC_DRV_PROGRESS    5220
#define IDC_DRV_AI_EXPLAIN  5221

#define WM_DRV_WORKER_DONE  (WM_APP + 140)
#define WM_DRV_PROGRESS     (WM_APP + 143)
#define WM_DRV_STATUS       (WM_APP + 144)

static PciDeviceEntry g_pciList[MAX_PCI_DEVICES];
static int g_pciCount = 0;
static int g_filterMode = 0; /* 0=All, 1=Missing Only, 2=GPU/VirtIO */
static volatile LONG g_drvBusy = 0;

typedef struct DrvWorkerJob {
    HWND hwndTab;
    int  mode; /* 1=autofix one, 2=fix all w/ snapshot, 3=prep virtio anti-0x7B, 4=one-click all, 5=runtimes */
    PciDeviceEntry dev;
} DrvWorkerJob;

static void DriverProgressCb(int64_t got, int64_t total, void *ctx) {
    DrvWorkerJob *job = (DrvWorkerJob *)ctx;
    if (!job || !job->hwndTab || !IsWindow(job->hwndTab)) return;
    int pct = 0;
    if (total > 0) {
        pct = (int)((got * 100) / total);
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
    } else if (got > 0) {
        pct = (int)((got / 65536) % 95);
    }
    PostMessageW(job->hwndTab, WM_DRV_PROGRESS, (WPARAM)pct, 0);
}

static void DriverStatusCb(const wchar_t *msg, void *ctx) {
    DrvWorkerJob *job = (DrvWorkerJob *)ctx;
    if (!job || !job->hwndTab || !IsWindow(job->hwndTab) || !msg) return;
    size_t len = wcslen(msg);
    wchar_t *copy = (wchar_t *)calloc(len + 1, sizeof(wchar_t));
    if (!copy) return;
    wcsncpy(copy, msg, len);
    copy[len] = 0;
    if (!PostMessageW(job->hwndTab, WM_DRV_STATUS, 0, (LPARAM)copy)) {
        free(copy);
    }
}

static DWORD WINAPI DriversWorkerThread(LPVOID lpParam) {
    DrvWorkerJob *job = (DrvWorkerJob *)lpParam;
    if (!job) return 1;

    wchar_t *logBuf = (wchar_t *)calloc(2560, sizeof(wchar_t));
    if (logBuf) {
        if (job->mode == 1) {
            Pci_AutoFixDeviceWithProgress(&job->dev, DriverProgressCb, job, logBuf, 2560);
        } else if (job->mode == 2) {
            Pci_FixAllMissingWithSnapshot(logBuf, 2560);
        } else if (job->mode == 3) {
            Pci_PrepVirtioBootAndZeroUhci(logBuf, 2560);
        } else if (job->mode == 4) {
            Pci_OneClickDetectAndInstallAll(true, true, DriverProgressCb, job, DriverStatusCb, logBuf, 2560);
        } else if (job->mode == 5) {
            Drv_InstallRecommendedRuntimes(DriverProgressCb, job, DriverStatusCb, logBuf, 2560);
        }
        if (job->hwndTab && IsWindow(job->hwndTab)) {
            if (!PostMessageW(job->hwndTab, WM_DRV_WORKER_DONE, (WPARAM)job->mode, (LPARAM)logBuf)) {
                free(logBuf);
            }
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

    HWND hProg = GetDlgItem(hwnd, IDC_DRV_PROGRESS);
    if (hProg) SendMessageW(hProg, PBM_SETPOS, 5, 0);

    if (mode == 1) {
        SetDlgItemTextW(hwnd, IDC_DRV_LOG, L"Downloading & installing missing driver via Android relay...");
    } else if (mode == 2) {
        SetDlgItemTextW(hwnd, IDC_DRV_LOG, L"Saving QMP snapshot (pre_driver_autofix) & auto-fixing all missing drivers...");
    } else if (mode == 3) {
        SetDlgItemTextW(hwnd, IDC_DRV_LOG, L"Preparing VirtIO boot drivers (viostor, NetKVM, vioserial, vioinput) & setting viostor Start=0...");
    } else if (mode == 4) {
        SetDlgItemTextW(hwnd, IDC_DRV_LOG, L"[1/5] Starting Detect & Install ALL (snapshot + ISO heal + relay download + runtimes)...");
    } else if (mode == 5) {
        SetDlgItemTextW(hwnd, IDC_DRV_LOG, L"[Runtime 1/2] Downloading OS-matched Visual C++ & DirectX June 2010 runtimes...");
    }

    HANDLE h = CreateThread(NULL, 0, DriversWorkerThread, job, 0, NULL);
    if (h) {
        CloseHandle(h);
    } else {
        if (hProg) SendMessageW(hProg, PBM_SETPOS, 0, 0);
        free(job);
        InterlockedExchange(&g_drvBusy, 0);
    }
}

static bool DeviceMatchesFilter(const PciDeviceEntry *e, int mode) {
    if (!e) return false;
    if (mode == 1) return e->hasProblem;
    if (mode == 2) return (e->isDisplay || e->isVmvga || e->isQxl || e->isVirtio);
    return true;
}

static int GetSelectedPciIndex(HWND hLv) {
    if (!hLv) return -1;
    int sel = ListView_GetNextItem(hLv, -1, LVNI_SELECTED);
    if (sel < 0) return -1;
    LVITEMW lvi;
    memset(&lvi, 0, sizeof(lvi));
    lvi.mask = LVIF_PARAM;
    lvi.iItem = sel;
    if (!ListView_GetItem(hLv, &lvi)) return -1;
    int idx = (int)lvi.lParam;
    if (idx < 0 || idx >= g_pciCount) return -1;
    return idx;
}

static void RefreshPciListViewOnly(HWND hwnd, int probs) {
    HWND hLv = GetDlgItem(hwnd, IDC_DRV_LIST);
    if (!hLv) return;
    ListView_DeleteAllItems(hLv);

    int shown = 0;
    for (int i = 0; i < g_pciCount; i++) {
        if (!DeviceMatchesFilter(&g_pciList[i], g_filterMode)) continue;

        LVITEMW lvi;
        memset(&lvi, 0, sizeof(lvi));
        lvi.mask = LVIF_TEXT | LVIF_PARAM;
        lvi.iItem = shown;
        lvi.lParam = (LPARAM)i;
        lvi.pszText = g_pciList[i].description;
        int row = ListView_InsertItem(hLv, &lvi);

        wchar_t status[64];
        if (g_pciList[i].hasProblem) {
            _snwprintf(status, 63, L"MISSING (Code %lu)", (unsigned long)g_pciList[i].problemCode);
        } else if (g_pciList[i].isUhci) {
            wcsncpy(status, L"Healthy (UHCI)", 63);
        } else {
            wcsncpy(status, L"Healthy", 63);
        }
        status[63] = 0;

        ListView_SetItemText(hLv, row, 1, g_pciList[i].deviceClass[0] ? g_pciList[i].deviceClass : L"System");
        ListView_SetItemText(hLv, row, 2, status);
        ListView_SetItemText(hLv, row, 3, g_pciList[i].serviceName[0] ? g_pciList[i].serviceName : L"-");
        ListView_SetItemText(hLv, row, 4, g_pciList[i].hardwareId);
        ListView_SetItemText(hLv, row, 5, g_pciList[i].suggestedInfRel[0] ? g_pciList[i].suggestedInfRel : L"-");

        wchar_t wPkg[64] = L"-";
        if (g_pciList[i].catalogPkgId[0]) {
            Utf8ToWide(g_pciList[i].catalogPkgId, wPkg, 64);
        }
        ListView_SetItemText(hLv, row, 6, wPkg);
        shown++;
    }

    const wchar_t *fltName = (g_filterMode == 1) ? L"Missing" : (g_filterMode == 2 ? L"GPU/VirtIO" : L"All");
    wchar_t summary[256];
    _snwprintf(summary, 255, L"Scanned %d device(s) (showing %d [%s]) | Missing/Problem: %d | SnapDrivers ISO: %s | Double-click a row to auto-fix.",
        g_pciCount, shown, fltName, probs, g_app.guest.isoDrive[0] ? g_app.guest.isoDrive : L"Not Mounted");
    summary[255] = 0;
    SetDlgItemTextW(hwnd, IDC_DRV_LOG, summary);
}

static int CountProblemsCached(void) {
    int p = 0;
    for (int i = 0; i < g_pciCount; i++) {
        if (g_pciList[i].hasProblem) p++;
    }
    return p;
}

static void PopulatePciListView(HWND hwnd) {
    int probs = 0;
    g_pciCount = Pci_ScanAllHardware(g_pciList, MAX_PCI_DEVICES, &probs);
    RefreshPciListViewOnly(hwnd, probs);
}

static void LayoutDrivers(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    if (w < 400) w = 400;
    if (h < 320) h = 320;

    int row1[5] = { IDC_DRV_ONECLICK, IDC_DRV_SCAN, IDC_DRV_AUTOFIX_ONE, IDC_DRV_FIXALL_SNAP, IDC_DRV_PREP_ANTI7B };
    int r1w[5]  = { 196, 100, 166, 186, 168 };
    int x = 16;
    for (int i = 0; i < 5; i++) {
        MoveWindow(GetDlgItem(hwnd, row1[i]), x, 12, r1w[i], 30, TRUE);
        x += r1w[i] + 6;
    }

    int row2[7] = { IDC_DRV_HEAL, IDC_DRV_AERO, IDC_DRV_VIRTIO, IDC_DRV_RUNTIMES, IDC_DRV_DEVMGMT, IDC_DRV_REPORT, IDC_DRV_OEM };
    int r2w[7]  = { 108, 124, 118, 124, 116, 106, 114 };
    x = 16;
    for (int i = 0; i < 7; i++) {
        MoveWindow(GetDlgItem(hwnd, row2[i]), x, 48, r2w[i], 28, TRUE);
        x += r2w[i] + 6;
    }

    int row3[5] = { IDC_DRV_SHORTCUTS, IDC_DRV_FILTER_ALL, IDC_DRV_FILTER_MISS, IDC_DRV_FILTER_GPU, IDC_DRV_AI_EXPLAIN };
    int r3w[5]  = { 122, 76, 102, 100, 126 };
    x = 16;
    for (int i = 0; i < 5; i++) {
        MoveWindow(GetDlgItem(hwnd, row3[i]), x, 82, r3w[i], 26, TRUE);
        x += r3w[i] + 6;
    }

    int progX = x + 6;
    int progW = (w - 16) - progX;
    if (progW < 120) progW = 120;
    MoveWindow(GetDlgItem(hwnd, IDC_DRV_PROGRESS), progX, 86, progW, 18, TRUE);

    MoveWindow(GetDlgItem(hwnd, IDC_DRV_TCG_HINT), 16, 112, w - 32, 20, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_DRV_LIST),     16, 136, w - 32, h - 252, TRUE);
    MoveWindow(GetDlgItem(hwnd, IDC_DRV_LOG),      16, h - 108, w - 32, 92, TRUE);
}

static LRESULT CALLBACK TabDriversProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            const struct { int id; const wchar_t *label; } buttons[17] = {
                { IDC_DRV_ONECLICK,    L"Detect & Install ALL (Auto)" },
                { IDC_DRV_SCAN,        L"Scan Hardware" },
                { IDC_DRV_AUTOFIX_ONE, L"Auto-Fix Missing Driver" },
                { IDC_DRV_FIXALL_SNAP, L"Fix ALL Missing (Snapshot)" },
                { IDC_DRV_PREP_ANTI7B, L"Prep VirtIO / Zero-UHCI" },
                { IDC_DRV_HEAL,        L"Auto-Heal ISO" },
                { IDC_DRV_AERO,        L"SVGA Driver Only" },
                { IDC_DRV_VIRTIO,      L"Stage VirtIO INF" },
                { IDC_DRV_RUNTIMES,    L"Install DX + VC++" },
                { IDC_DRV_DEVMGMT,     L"Device Manager" },
                { IDC_DRV_REPORT,      L"Export Report" },
                { IDC_DRV_OEM,         L"OEM Brand Logo" },
                { IDC_DRV_SHORTCUTS,   L"Install Shortcuts" },
                { IDC_DRV_FILTER_ALL,  L"Filter: All" },
                { IDC_DRV_FILTER_MISS, L"Filter: Missing" },
                { IDC_DRV_FILTER_GPU,  L"GPU / VirtIO" },
                { IDC_DRV_AI_EXPLAIN,  L"Explain With AI" }
            };
            for (int i = 0; i < 17; i++) {
                DWORD style = WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON;
                if (buttons[i].id == IDC_DRV_ONECLICK) style |= BS_DEFPUSHBUTTON;
                HWND b = CreateWindowW(L"BUTTON", buttons[i].label, style,
                    0, 0, 128, 30, hwnd, (HMENU)(INT_PTR)buttons[i].id, g_app.hInst, NULL);
                SendMessageW(b, WM_SETFONT, (WPARAM)(buttons[i].id == IDC_DRV_ONECLICK ? g_app.fontBodyBold : g_app.fontSmall), TRUE);
            }

            HWND hProg = CreateWindowExW(0, PROGRESS_CLASSW, NULL,
                WS_CHILD | WS_VISIBLE | PBS_SMOOTH,
                0, 0, 220, 18, hwnd, (HMENU)IDC_DRV_PROGRESS, g_app.hInst, NULL);
            SendMessageW(hProg, PBM_SETRANGE32, 0, 100);
            SendMessageW(hProg, PBM_SETPOS, 0, 0);

            HWND hHint = CreateWindowW(L"STATIC",
                L"One-click auto-detect scans PCI + non-PCI devices, heals from SnapDrivers ISO, downloads SHA-256 verified OS drivers & runtimes (DX + VC++). Double-click any row to fix.",
                WS_CHILD | WS_VISIBLE | SS_LEFT,
                16, 112, 760, 20, hwnd, (HMENU)IDC_DRV_TCG_HINT, g_app.hInst, NULL);
            SendMessageW(hHint, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            HWND hLv = CreateWindowExW(WS_EX_CLIENTEDGE, WC_LISTVIEWW, L"",
                WS_CHILD | WS_VISIBLE | LVS_REPORT | LVS_SINGLESEL,
                16, 136, 760, 300, hwnd, (HMENU)IDC_DRV_LIST, g_app.hInst, NULL);
            ListView_SetExtendedListViewStyle(hLv, LVS_EX_FULLROWSELECT | LVS_EX_GRIDLINES);
            SendMessageW(hLv, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            const wchar_t *cols[7] = { L"Device Name", L"Class", L"Status", L"Driver", L"Hardware ID", L"SnapDrivers INF", L"Relay Catalog ID" };
            int widths[7] = { 180, 74, 122, 74, 178, 106, 132 };
            for (int c = 0; c < 7; c++) {
                LVCOLUMNW lvc;
                memset(&lvc, 0, sizeof(lvc));
                lvc.mask = LVCF_TEXT | LVCF_WIDTH;
                lvc.pszText = (LPWSTR)cols[c];
                lvc.cx = widths[c];
                ListView_InsertColumn(hLv, c, &lvc);
            }

            HWND hLog = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"",
                WS_CHILD | WS_VISIBLE | ES_MULTILINE | ES_READONLY | WS_VSCROLL,
                16, 420, 760, 92, hwnd, (HMENU)IDC_DRV_LOG, g_app.hInst, NULL);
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
        case WM_NOTIFY: {
            LPNMHDR nm = (LPNMHDR)lParam;
            if (nm && nm->idFrom == IDC_DRV_LIST && nm->code == NM_DBLCLK) {
                int idx = GetSelectedPciIndex(nm->hwndFrom);
                if (idx >= 0) {
                    StartDriversJob(hwnd, 1, &g_pciList[idx]);
                }
            }
            return 0;
        }
        case WM_DRV_PROGRESS: {
            HWND hProg = GetDlgItem(hwnd, IDC_DRV_PROGRESS);
            if (hProg) SendMessageW(hProg, PBM_SETPOS, wParam, 0);
            return 0;
        }
        case WM_DRV_STATUS: {
            wchar_t *msgBuf = (wchar_t *)lParam;
            if (msgBuf) {
                SetDlgItemTextW(hwnd, IDC_DRV_LOG, msgBuf);
                free(msgBuf);
            }
            return 0;
        }
        case WM_DRV_WORKER_DONE: {
            HWND hProg = GetDlgItem(hwnd, IDC_DRV_PROGRESS);
            if (hProg) SendMessageW(hProg, PBM_SETPOS, 0, 0);

            wchar_t *logBuf = (wchar_t *)lParam;
            int probs = 0;
            g_pciCount = Pci_ScanAllHardware(g_pciList, MAX_PCI_DEVICES, &probs);
            RefreshPciListViewOnly(hwnd, probs);
            if (logBuf) {
                SetDlgItemTextW(hwnd, IDC_DRV_LOG, logBuf);
                const wchar_t *toast = L"Relay driver auto-fix finished.";
                if (wParam == 3) toast = L"VirtIO Anti-0x7B prep finished.";
                else if (wParam == 4) toast = L"Auto-detect & driver install finished!";
                else if (wParam == 5) toast = L"DirectX + VC++ runtime setup finished.";
                Hud_ShowToast(toast);
                free(logBuf);
            }
            return 0;
        }
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            wchar_t logBuf[1024] = {0};
            if (id == IDC_DRV_ONECLICK) {
                StartDriversJob(hwnd, 4, NULL);
            } else if (id == IDC_DRV_SCAN) {
                Drv_FindSnapDriversIso(g_app.guest.isoDrive, 8);
                PopulatePciListView(hwnd);
            } else if (id == IDC_DRV_AUTOFIX_ONE) {
                HWND hLv = GetDlgItem(hwnd, IDC_DRV_LIST);
                int idx = GetSelectedPciIndex(hLv);
                if (idx < 0) {
                    Hud_ShowToast(L"Select a hardware device row first.");
                    return 0;
                }
                StartDriversJob(hwnd, 1, &g_pciList[idx]);
            } else if (id == IDC_DRV_FIXALL_SNAP) {
                StartDriversJob(hwnd, 2, NULL);
            } else if (id == IDC_DRV_PREP_ANTI7B) {
                StartDriversJob(hwnd, 3, NULL);
            } else if (id == IDC_DRV_RUNTIMES) {
                StartDriversJob(hwnd, 5, NULL);
            } else if (id == IDC_DRV_DEVMGMT) {
                if (!Drv_OpenDeviceManager()) {
                    Hud_ShowToast(L"Could not open Device Manager (devmgmt.msc).");
                }
            } else if (id == IDC_DRV_REPORT) {
                wchar_t outPath[MAX_PATH] = {0};
                Pci_ExportHardwareReport(outPath, MAX_PATH, logBuf, 1024);
                SetDlgItemTextW(hwnd, IDC_DRV_LOG, logBuf);
                Hud_ShowToast(L"Hardware report exported!");
            } else if (id == IDC_DRV_FILTER_ALL) {
                g_filterMode = 0;
                RefreshPciListViewOnly(hwnd, CountProblemsCached());
            } else if (id == IDC_DRV_FILTER_MISS) {
                g_filterMode = 1;
                RefreshPciListViewOnly(hwnd, CountProblemsCached());
            } else if (id == IDC_DRV_FILTER_GPU) {
                g_filterMode = 2;
                RefreshPciListViewOnly(hwnd, CountProblemsCached());
            } else if (id == IDC_DRV_AI_EXPLAIN) {
                HWND hLv = GetDlgItem(hwnd, IDC_DRV_LIST);
                int idx = GetSelectedPciIndex(hLv);
                if (idx >= 0) {
                    wchar_t ctx[384];
                    _snwprintf(ctx, 383, L"Device: %s | HWID: %s | Code: %lu | Suggested INF: %s",
                               g_pciList[idx].description, g_pciList[idx].hardwareId,
                               (unsigned long)g_pciList[idx].problemCode, g_pciList[idx].suggestedInfRel);
                    Studio_AskAiWithPrompt(L"Explain this Windows device Hardware ID and how to fix any missing driver in SnapVM:", ctx);
                } else {
                    Studio_AskAiWithPrompt(L"Which drivers should I install for best Win7/Win10 VMVGA and VirtIO performance in SnapVM?", L"");
                }
            } else if (id == IDC_DRV_HEAL) {
                Drv_FindSnapDriversIso(g_app.guest.isoDrive, 8);
                const wchar_t *iso = g_app.guest.isoDrive[0] ? g_app.guest.isoDrive : g_app.guest.aeroIsoDrive;
                Pci_AutoHealAllYellowBangs(iso, logBuf, 1024);
                SetDlgItemTextW(hwnd, IDC_DRV_LOG, logBuf);
                PopulatePciListView(hwnd);
                Hud_ShowToast(L"Hardware yellow-bang auto-heal finished.");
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
