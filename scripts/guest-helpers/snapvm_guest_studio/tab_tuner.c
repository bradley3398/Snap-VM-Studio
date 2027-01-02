#include "studio_common.h"

#define IDC_TUNE_HIGHPERF   5501
#define IDC_TUNE_NOHIBER    5502
#define IDC_TUNE_AERO       5503
#define IDC_TUNE_EXPLORER   5504
#define IDC_TUNE_WIN11MENU  5505
#define IDC_TUNE_TELEMETRY  5506
#define IDC_TUNE_TIMECORR   5507
#define IDC_TUNE_NOSLEEP    5508
#define IDC_TUNE_ANTI7B     5509
#define IDC_TUNE_LOG        5520
#define WM_TUNE_PREP_DONE   (WM_APP + 141)

static volatile LONG g_tuneBusy = 0;

static DWORD WINAPI TunerAnti7bWorker(LPVOID lpParam) {
    HWND hwnd = (HWND)lpParam;
    wchar_t *buf = (wchar_t *)calloc(2048, sizeof(wchar_t));
    if (buf) {
        Pci_PrepVirtioBootAndZeroUhci(buf, 2048);
        if (hwnd && IsWindow(hwnd)) {
            PostMessageW(hwnd, WM_TUNE_PREP_DONE, 0, (LPARAM)buf);
        } else {
            free(buf);
        }
    }
    InterlockedExchange(&g_tuneBusy, 0);
    return 0;
}

static void AppendTunerLog(HWND hwnd, const wchar_t *line) {
    HWND hEdit = GetDlgItem(hwnd, IDC_TUNE_LOG);
    if (!hEdit) return;
    int len = GetWindowTextLengthW(hEdit);
    SendMessageW(hEdit, EM_SETSEL, (WPARAM)len, (LPARAM)len);
    SendMessageW(hEdit, EM_REPLACESEL, FALSE, (LPARAM)line);
    SendMessageW(hEdit, EM_REPLACESEL, FALSE, (LPARAM)L"\r\n");
}

static bool SetRegDword(HKEY root, const wchar_t *subKey, const wchar_t *valName, DWORD val) {
    HKEY hk = NULL;
    if (RegCreateKeyExW(root, subKey, 0, NULL, 0, KEY_SET_VALUE, NULL, &hk, NULL) != ERROR_SUCCESS) {
        return false;
    }
    LONG r = RegSetValueExW(hk, valName, 0, REG_DWORD, (const BYTE *)&val, sizeof(val));
    RegCloseKey(hk);
    return (r == ERROR_SUCCESS);
}

static void RunCmdQuiet(const wchar_t *args, bool elevate) {
    ShellExecuteW(g_app.hwndMain, elevate ? L"runas" : L"open", L"cmd.exe", args, NULL, SW_HIDE);
}

static LRESULT CALLBACK TabTunerProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            const wchar_t *labels[8] = {
                L"High Performance Power Plan",
                L"Disable Hibernation (Free Disk)",
                L"Force Aero Glass DWM Keys",
                L"Show File Extensions & Hidden",
                L"Win11 Classic Context Menu",
                L"Reduce Win10/11 Telemetry",
                L"Sync Windows Time Service",
                L"Disable Idle Sleep & Dimming"
            };
            int ids[8] = {
                IDC_TUNE_HIGHPERF, IDC_TUNE_NOHIBER, IDC_TUNE_AERO, IDC_TUNE_EXPLORER,
                IDC_TUNE_WIN11MENU, IDC_TUNE_TELEMETRY, IDC_TUNE_TIMECORR, IDC_TUNE_NOSLEEP
            };
            for (int i = 0; i < 8; i++) {
                int col = i % 2;
                int row = i / 2;
                HWND b = CreateWindowW(L"BUTTON", labels[i], WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                    16 + col * 340, 18 + row * 48, 324, 38, hwnd, (HMENU)(INT_PTR)ids[i], g_app.hInst, NULL);
                SendMessageW(b, WM_SETFONT, (WPARAM)g_app.fontBody, TRUE);
            }

            HWND bAnti = CreateWindowW(L"BUTTON",
                L"Prep VirtIO Boot & Zero-UHCI Drivers (Anti-0x7B Guard)",
                WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                16, 212, 664, 36, hwnd, (HMENU)IDC_TUNE_ANTI7B, g_app.hInst, NULL);
            SendMessageW(bAnti, WM_SETFONT, (WPARAM)g_app.fontBodyBold, TRUE);

            HWND hLog = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT",
                L"SnapVM Windows Guest Tuner Ready (XP / Vista / 7 / 8 / 10 / 11).\r\n"
                L"Each tweak applies real Windows registry or powercfg commands.\r\n",
                WS_CHILD | WS_VISIBLE | ES_MULTILINE | ES_READONLY | WS_VSCROLL,
                16, 260, 780, 260, hwnd, (HMENU)IDC_TUNE_LOG, g_app.hInst, NULL);
            SendMessageW(hLog, WM_SETFONT, (WPARAM)g_app.fontMono, TRUE);
            return 0;
        }
        case WM_SIZE: {
            RECT rc;
            GetClientRect(hwnd, &rc);
            MoveWindow(GetDlgItem(hwnd, IDC_TUNE_LOG), 16, 260, (rc.right - rc.left) - 32, (rc.bottom - rc.top) - 276, TRUE);
            return 0;
        }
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
            if (id == IDC_TUNE_HIGHPERF) {
                RunCmdQuiet(L"/c powercfg -setactive 8c5e7fda-e8bf-4a96-9a85-a6e23a8c635c", true);
                AppendTunerLog(hwnd, L"[OK] Activated High Performance power plan.");
            } else if (id == IDC_TUNE_NOHIBER) {
                RunCmdQuiet(L"/c powercfg -h off", true);
                AppendTunerLog(hwnd, L"[OK] Disabled hibernation (powercfg -h off).");
            } else if (id == IDC_TUNE_AERO) {
                SetRegDword(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\DWM", L"Composition", 1);
                SetRegDword(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\DWM", L"CompositionPolicy", 2);
                SetRegDword(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\DWM", L"EnableAeroPeek", 1);
                SetRegDword(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\DWM", L"ColorizationOpaqueBlend", 0);
                AppendTunerLog(hwnd, L"[OK] Wrote DWM Aero Glass composition & transparency registry keys.");
            } else if (id == IDC_TUNE_EXPLORER) {
                SetRegDword(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\Advanced", L"HideFileExt", 0);
                SetRegDword(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\Advanced", L"Hidden", 1);
                AppendTunerLog(hwnd, L"[OK] Enabled visible file extensions and hidden files in Explorer.");
            } else if (id == IDC_TUNE_WIN11MENU) {
                HKEY hk = NULL;
                if (RegCreateKeyExW(HKEY_CURRENT_USER,
                    L"Software\\Classes\\CLSID\\{86ca1aa0-34aa-4e8b-a509-50c905bae2a2}\\InprocServer32",
                    0, NULL, 0, KEY_SET_VALUE, NULL, &hk, NULL) == ERROR_SUCCESS) {
                    const wchar_t *empty = L"";
                    RegSetValueExW(hk, NULL, 0, REG_SZ, (const BYTE *)empty, sizeof(wchar_t));
                    RegCloseKey(hk);
                    AppendTunerLog(hwnd, L"[OK] Enabled classic Windows 11 context menu (restart Explorer to apply).");
                }
            } else if (id == IDC_TUNE_TELEMETRY) {
                bool ok = SetRegDword(HKEY_LOCAL_MACHINE, L"SOFTWARE\\Policies\\Microsoft\\Windows\\DataCollection", L"AllowTelemetry", 0);
                AppendTunerLog(hwnd, ok ? L"[OK] Set AllowTelemetry=0 policy." : L"[WARN] Telemetry key requires Administrator.");
            } else if (id == IDC_TUNE_TIMECORR) {
                RunCmdQuiet(L"/c net start w32time & w32tm /resync /force", true);
                AppendTunerLog(hwnd, L"[OK] Requested Windows Time resynchronization.");
            } else if (id == IDC_TUNE_NOSLEEP) {
                RunCmdQuiet(L"/c powercfg -change -monitor-timeout-ac 0 & powercfg -change -standby-timeout-ac 0", true);
                AppendTunerLog(hwnd, L"[OK] Disabled AC display timeout and standby sleep.");
            } else if (id == IDC_TUNE_ANTI7B) {
                if (InterlockedCompareExchange(&g_tuneBusy, 1, 0) == 0) {
                    AppendTunerLog(hwnd, L"[...] Staging VirtIO drivers (viostor, NetKVM, vioserial, vioinput) & setting viostor Start=0...");
                    HANDLE h = CreateThread(NULL, 0, TunerAnti7bWorker, hwnd, 0, NULL);
                    if (h) CloseHandle(h);
                    else InterlockedExchange(&g_tuneBusy, 0);
                } else {
                    Hud_ShowToast(L"VirtIO Anti-0x7B prep is already running.");
                }
            }
            Hud_ShowToast(L"Tuner action executed.");
            return 0;
        }
        case WM_TUNE_PREP_DONE: {
            wchar_t *buf = (wchar_t *)lParam;
            if (buf) {
                AppendTunerLog(hwnd, buf);
                Hud_ShowToast(L"VirtIO Anti-0x7B prep finished.");
                free(buf);
            }
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabTuner_Create(HWND parent) {
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = TabTunerProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMTabTuner";
    RegisterClassExW(&wc);
    return CreateWindowW(L"SnapVMTabTuner", L"", WS_CHILD | WS_CLIPCHILDREN,
        0, 0, 800, 560, parent, NULL, g_app.hInst, NULL);
}

void TabTuner_OnShow(HWND hwnd) {
    (void)hwnd;
}
