#include "studio_common.h"

/* ---------------- Animated Branded Splash Screen ---------------- */
static LRESULT CALLBACK SplashWndProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    if (msg == WM_PAINT) {
        PAINTSTRUCT ps;
        HDC hdc = BeginPaint(hwnd, &ps);
        RECT rc;
        GetClientRect(hwnd, &rc);
        const StudioTheme *th = Theme_Get(g_app.themeId);
        Theme_FillRoundRect(hdc, &rc, 14, th->bgSidebar, th->accent);
        Theme_DrawLogo(hdc, 28, 32, 88);
        SetBkMode(hdc, TRANSPARENT);
        HFONT old = (HFONT)SelectObject(hdc, g_app.fontTitle);
        SetTextColor(hdc, th->textPrimary);
        RECT r1 = { 132, 34, rc.right - 20, 68 };
        DrawTextW(hdc, STUDIO_APP_TITLE, -1, &r1, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

        SelectObject(hdc, g_app.fontBodyBold);
        SetTextColor(hdc, th->accent);
        RECT r2 = { 132, 70, rc.right - 20, 96 };
        DrawTextW(hdc, STUDIO_BRAND_CREATOR, -1, &r2, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

        SelectObject(hdc, g_app.fontSmall);
        SetTextColor(hdc, th->textSecondary);
        RECT r3 = { 132, 98, rc.right - 20, 122 };
        DrawTextW(hdc, L"Initializing VMVGA Telemetry, Android Relay & Hardware Bridge...", -1, &r3, DT_LEFT | DT_SINGLELINE);

        SelectObject(hdc, old);
        EndPaint(hwnd, &ps);
        return 0;
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

void Hud_ShowSplash(HINSTANCE hInst) {
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = SplashWndProc;
    wc.hInstance = hInst;
    wc.lpszClassName = L"SnapVMSplashClass";
    RegisterClassExW(&wc);

    int w = 480, h = 154;
    int x = (GetSystemMetrics(SM_CXSCREEN) - w) / 2;
    int y = (GetSystemMetrics(SM_CYSCREEN) - h) / 2;
    HWND hwnd = CreateWindowExW(WS_EX_TOPMOST | WS_EX_TOOLWINDOW | WS_EX_LAYERED,
        L"SnapVMSplashClass", STUDIO_APP_TITLE, WS_POPUP | WS_VISIBLE,
        x, y, w, h, NULL, NULL, hInst, NULL);
    if (!hwnd) return;
    for (int alpha = 60; alpha <= 255; alpha += 39) {
        SetLayeredWindowAttributes(hwnd, 0, (BYTE)alpha, LWA_ALPHA);
        UpdateWindow(hwnd);
        Sleep(24);
    }
    Sleep(320);
    DestroyWindow(hwnd);
}

/* ---------------- System Tray ---------------- */
void Hud_InitTray(HWND hwndMain) {
    if (g_app.trayAdded || !hwndMain) return;
    NOTIFYICONDATAW nid;
    memset(&nid, 0, sizeof(nid));
    nid.cbSize = sizeof(nid);
    nid.hWnd = hwndMain;
    nid.uID = 1;
    nid.uFlags = NIF_ICON | NIF_MESSAGE | NIF_TIP;
    nid.uCallbackMessage = WM_STUDIO_TRAY;
    nid.hIcon = g_app.hIconSmall ? g_app.hIconSmall : g_app.hIconBig;
    wcsncpy(nid.szTip, STUDIO_APP_TITLE L" - " STUDIO_BRAND_SHORT, 127);
    if (Shell_NotifyIconW(NIM_ADD, &nid)) {
        g_app.trayAdded = true;
    }
}

void Hud_RemoveTray(HWND hwndMain) {
    if (!g_app.trayAdded || !hwndMain) return;
    NOTIFYICONDATAW nid;
    memset(&nid, 0, sizeof(nid));
    nid.cbSize = sizeof(nid);
    nid.hWnd = hwndMain;
    nid.uID = 1;
    Shell_NotifyIconW(NIM_DELETE, &nid);
    g_app.trayAdded = false;
}

void Hud_ShowTrayMenu(HWND hwndMain) {
    HMENU hMenu = CreatePopupMenu();
    AppendMenuW(hMenu, MF_STRING, IDM_TRAY_SHOW,       L"Open SnapVM Guest Studio");
    AppendMenuW(hMenu, MF_STRING, IDM_TRAY_OSD,        L"Toggle Telemetry OSD (Ctrl+Alt+O)");
    AppendMenuW(hMenu, MF_STRING, IDM_TRAY_SPOTLIGHT,  L"Command Spotlight (Ctrl+Alt+S)");
    AppendMenuW(hMenu, MF_STRING, IDM_TRAY_AUTOFIT,    L"Auto-Fit to Android Viewport");
    AppendMenuW(hMenu, MF_STRING, IDM_TRAY_SCREENSHOT, L"Send Screenshot to Android");
    AppendMenuW(hMenu, MF_SEPARATOR, 0, NULL);
    AppendMenuW(hMenu, MF_STRING, IDM_TRAY_EXIT,       L"Exit");

    POINT pt;
    GetCursorPos(&pt);
    SetForegroundWindow(hwndMain);
    TrackPopupMenu(hMenu, TPM_RIGHTBUTTON, pt.x, pt.y, 0, hwndMain, NULL);
    DestroyMenu(hMenu);
}

/* ---------------- Click-Through Topmost Telemetry OSD ---------------- */
static LRESULT CALLBACK OsdWndProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    if (msg == WM_ERASEBKGND) return 1;
    if (msg == WM_PAINT) {
        PAINTSTRUCT ps;
        HDC hdc = BeginPaint(hwnd, &ps);
        RECT rc;
        GetClientRect(hwnd, &rc);
        const StudioTheme *th = Theme_Get(g_app.themeId);
        Theme_FillRoundRect(hdc, &rc, 10, th->bgSidebar, th->accent);
        Theme_DrawLogo(hdc, 10, 10, 28);

        EnterCriticalSection(&g_app.lock);
        int cpu = g_app.guest.cpuUsagePct;
        int ram = g_app.guest.ramUsagePct;
        int sw  = g_app.guest.screenW;
        int sh  = g_app.guest.screenH;
        int shz = g_app.guest.screenHz;
        bool hOk = g_app.host.connected;
        int temp = g_app.host.socTempC;
        int batt = g_app.host.batteryPct;
        int thz  = g_app.host.targetRefreshHz;
        LeaveCriticalSection(&g_app.lock);

        SetBkMode(hdc, TRANSPARENT);
        HFONT old = (HFONT)SelectObject(hdc, g_app.fontBodyBold);
        SetTextColor(hdc, th->accent);
        RECT rTitle = { 46, 8, rc.right - 10, 28 };
        DrawTextW(hdc, L"SnapVM OSD \x2022 Rural ERides", -1, &rTitle, DT_LEFT | DT_SINGLELINE);

        SelectObject(hdc, g_app.fontMono);
        SetTextColor(hdc, th->textPrimary);
        wchar_t hzBuf[24], l1[128], l2[128];
        if ((hOk && thz == 0) || shz == 0) {
            wcsncpy(hzBuf, L"Unlocked", 23);
            hzBuf[23] = 0;
        } else {
            int showHz = (hOk && thz > 0 && thz <= 240) ? thz : ((shz > 0 && shz <= 240) ? shz : 60);
            _snwprintf(hzBuf, 23, L"%dHz", showHz);
            hzBuf[23] = 0;
        }
        _snwprintf(l1, 127, L"CPU %2d%%  RAM %2d%%  %dx%d@%s", cpu, ram, sw, sh, hzBuf);
        if (hOk) {
            _snwprintf(l2, 127, L"Android SoC %d\x00B0C  Batt %d%%  Relay OK", temp, batt);
        } else {
            wcsncpy(l2, L"Android Relay Offline (10.0.2.2)", 127);
        }
        RECT rl1 = { 12, 42, rc.right - 10, 62 };
        RECT rl2 = { 12, 64, rc.right - 10, 84 };
        DrawTextW(hdc, l1, -1, &rl1, DT_LEFT | DT_SINGLELINE);
        SetTextColor(hdc, hOk ? th->success : th->warning);
        DrawTextW(hdc, l2, -1, &rl2, DT_LEFT | DT_SINGLELINE);

        SelectObject(hdc, old);
        EndPaint(hwnd, &ps);
        return 0;
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

void Hud_ToggleOsd(bool visible) {
    g_app.osdVisible = visible;
    if (!visible) {
        if (g_app.hwndOsd && IsWindow(g_app.hwndOsd)) {
            DestroyWindow(g_app.hwndOsd);
        }
        g_app.hwndOsd = NULL;
        return;
    }
    if (!g_app.hwndOsd || !IsWindow(g_app.hwndOsd)) {
        WNDCLASSEXW wc;
        memset(&wc, 0, sizeof(wc));
        wc.cbSize = sizeof(wc);
        wc.lpfnWndProc = OsdWndProc;
        wc.hInstance = g_app.hInst;
        wc.lpszClassName = L"SnapVMOsdClass";
        RegisterClassExW(&wc);

        g_app.hwndOsd = CreateWindowExW(
            WS_EX_TOPMOST | WS_EX_LAYERED | WS_EX_TRANSPARENT | WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE,
            L"SnapVMOsdClass", L"SnapVM OSD", WS_POPUP | WS_VISIBLE,
            18, 18, 310, 94, NULL, NULL, g_app.hInst, NULL);
        if (g_app.hwndOsd) {
            SetLayeredWindowAttributes(g_app.hwndOsd, 0, 224, LWA_ALPHA);
        }
    }
    Hud_RefreshOsd();
}

void Hud_RefreshOsd(void) {
    if (g_app.hwndOsd && IsWindow(g_app.hwndOsd)) {
        InvalidateRect(g_app.hwndOsd, NULL, FALSE);
    }
}

/* ---------------- Spotlight Command Palette (Ctrl+Alt+S) ---------------- */
#define IDC_SPOT_EDIT 7001
#define IDC_SPOT_LIST 7002

typedef struct SpotCmd {
    const wchar_t *label;
    int actionCode;
} SpotCmd;

static const SpotCmd kSpotCmds[] = {
    { L"Go to Dashboard",                          100 + TAB_DASHBOARD },
    { L"Go to Drivers & PCI Yellow-Bang Healer",   100 + TAB_DRIVERS   },
    { L"Go to Software Store (TLS 1.3 Relay)",     100 + TAB_STORE     },
    { L"Go to Display & Ultrawide Resolution",     100 + TAB_DISPLAY   },
    { L"Go to Windows Tuner & OEM Branding",       100 + TAB_TUNER     },
    { L"Go to Host Share & AndroidDrop Sync",      100 + TAB_HOSTSHARE },
    { L"Go to Hardware Bridge (Battery/XInput)",   100 + TAB_HWBRIDGE  },
    { L"Go to VM Snapshots (QMP Time-Machine)",    100 + TAB_SNAPSHOTS },
    { L"Go to About Bradley Callison / Rural ERides", 100 + TAB_ABOUT  },
    { L"Action: Auto-Fit Guest Display to Android", 201 },
    { L"Action: Send Screenshot to Android",        202 },
    { L"Action: Toggle Click-Through Telemetry OSD",203 },
    { L"Action: Run Direct3D9 GPU Benchmark",       204 },
    { L"Action: Generate Branded SnapVM Wallpaper", 205 },
    { L"Action: Cycle UI Theme",                    206 }
};

static void PopulateSpotlightList(HWND hList, const wchar_t *filter) {
    SendMessageW(hList, LB_RESETCONTENT, 0, 0);
    int n = (int)(sizeof(kSpotCmds) / sizeof(kSpotCmds[0]));
    for (int i = 0; i < n; i++) {
        if (!filter || !filter[0]) {
            LRESULT idx = SendMessageW(hList, LB_ADDSTRING, 0, (LPARAM)kSpotCmds[i].label);
            SendMessageW(hList, LB_SETITEMDATA, (WPARAM)idx, (LPARAM)kSpotCmds[i].actionCode);
        } else {
            /* Case-insensitive substring match */
            wchar_t lowLbl[128], lowFlt[128];
            wcsncpy(lowLbl, kSpotCmds[i].label, 127); lowLbl[127] = 0;
            wcsncpy(lowFlt, filter, 127); lowFlt[127] = 0;
            _wcslwr(lowLbl);
            _wcslwr(lowFlt);
            if (wcsstr(lowLbl, lowFlt)) {
                LRESULT idx = SendMessageW(hList, LB_ADDSTRING, 0, (LPARAM)kSpotCmds[i].label);
                SendMessageW(hList, LB_SETITEMDATA, (WPARAM)idx, (LPARAM)kSpotCmds[i].actionCode);
            }
        }
    }
    SendMessageW(hList, LB_SETCURSEL, 0, 0);
}

static void ExecuteSpotlightAction(int code) {
    if (code >= 100 && code < 100 + TAB_COUNT) {
        ShowWindow(g_app.hwndMain, SW_RESTORE);
        SetForegroundWindow(g_app.hwndMain);
        Studio_SwitchTab(code - 100);
    } else if (code == 201) {
        wchar_t logBuf[256] = {0};
        Drv_AutoFitToAndroidViewport(logBuf, 256);
        Hud_ShowToast(logBuf);
    } else if (code == 202) {
        Studio_CaptureAndSendScreenshot();
    } else if (code == 203) {
        Hud_ToggleOsd(!g_app.osdVisible);
    } else if (code == 204) {
        Bench_StartAsync(g_app.hwndMain, 4);
    } else if (code == 205) {
        wchar_t p[MAX_PATH] = {0};
        if (Wallpaper_GenerateAndApply(g_app.themeId, 0, 0, p, MAX_PATH)) {
            Hud_ShowToast(L"Branded SnapVM wallpaper applied.");
        }
    } else if (code == 206) {
        Theme_Set((g_app.themeId + 1) % THEME_COUNT);
    }
}

static LRESULT CALLBACK SpotlightWndProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            HWND hEdit = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"",
                WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL,
                14, 14, 432, 30, hwnd, (HMENU)IDC_SPOT_EDIT, g_app.hInst, NULL);
            HWND hList = CreateWindowExW(WS_EX_CLIENTEDGE, L"LISTBOX", L"",
                WS_CHILD | WS_VISIBLE | LBS_NOTIFY | WS_VSCROLL,
                14, 52, 432, 234, hwnd, (HMENU)IDC_SPOT_LIST, g_app.hInst, NULL);
            SendMessageW(hEdit, WM_SETFONT, (WPARAM)g_app.fontSubtitle, TRUE);
            SendMessageW(hList, WM_SETFONT, (WPARAM)g_app.fontBody, TRUE);
            PopulateSpotlightList(hList, L"");
            SetFocus(hEdit);
            return 0;
        }
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            int code = HIWORD(wParam);
            if (id == IDC_SPOT_EDIT && code == EN_CHANGE) {
                wchar_t flt[128] = {0};
                GetDlgItemTextW(hwnd, IDC_SPOT_EDIT, flt, 127);
                PopulateSpotlightList(GetDlgItem(hwnd, IDC_SPOT_LIST), flt);
            } else if (id == IDC_SPOT_LIST && code == LBN_DBLCLK) {
                HWND hList = GetDlgItem(hwnd, IDC_SPOT_LIST);
                LRESULT sel = SendMessageW(hList, LB_GETCURSEL, 0, 0);
                if (sel != LB_ERR) {
                    int act = (int)SendMessageW(hList, LB_GETITEMDATA, (WPARAM)sel, 0);
                    DestroyWindow(hwnd);
                    g_app.hwndSpotlight = NULL;
                    ExecuteSpotlightAction(act);
                }
            }
            return 0;
        }
        case WM_KEYDOWN:
            if (wParam == VK_ESCAPE) {
                DestroyWindow(hwnd);
                g_app.hwndSpotlight = NULL;
                return 0;
            }
            if (wParam == VK_RETURN) {
                HWND hList = GetDlgItem(hwnd, IDC_SPOT_LIST);
                LRESULT sel = SendMessageW(hList, LB_GETCURSEL, 0, 0);
                if (sel != LB_ERR) {
                    int act = (int)SendMessageW(hList, LB_GETITEMDATA, (WPARAM)sel, 0);
                    DestroyWindow(hwnd);
                    g_app.hwndSpotlight = NULL;
                    ExecuteSpotlightAction(act);
                }
                return 0;
            }
            break;
        case WM_ACTIVATE:
            if (LOWORD(wParam) == WA_INACTIVE) {
                DestroyWindow(hwnd);
                g_app.hwndSpotlight = NULL;
            }
            return 0;
        case WM_CTLCOLOREDIT:
        case WM_CTLCOLORLISTBOX:
            return (LRESULT)Theme_HandleCtlColor((HWND)lParam, (HDC)wParam, msg);
        case WM_ERASEBKGND: {
            RECT rc;
            GetClientRect(hwnd, &rc);
            Theme_FillRoundRect((HDC)wParam, &rc, 10, Theme_Get(g_app.themeId)->bgCard, Theme_Get(g_app.themeId)->accent);
            return 1;
        }
        default:
            break;
    }
    return DefWindowProcW(hwnd, msg, wParam, lParam);
}

void Hud_ToggleSpotlight(void) {
    if (g_app.hwndSpotlight && IsWindow(g_app.hwndSpotlight)) {
        DestroyWindow(g_app.hwndSpotlight);
        g_app.hwndSpotlight = NULL;
        return;
    }
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = SpotlightWndProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMSpotlightClass";
    RegisterClassExW(&wc);

    int w = 460, h = 300;
    int x = (GetSystemMetrics(SM_CXSCREEN) - w) / 2;
    int y = (GetSystemMetrics(SM_CYSCREEN) - h) / 3;
    g_app.hwndSpotlight = CreateWindowExW(WS_EX_TOPMOST | WS_EX_TOOLWINDOW,
        L"SnapVMSpotlightClass", L"SnapVM Spotlight", WS_POPUP | WS_VISIBLE | WS_BORDER,
        x, y, w, h, g_app.hwndMain, NULL, g_app.hInst, NULL);
    if (g_app.hwndSpotlight) {
        SetForegroundWindow(g_app.hwndSpotlight);
    }
}

void Hud_ShowToast(const wchar_t *msg) {
    if (!msg) return;
    EnterCriticalSection(&g_app.lock);
    wcsncpy(g_app.toastText, msg, 255);
    g_app.toastText[255] = 0;
    g_app.toastUntilTick = GetTickCount() + 4500;
    LeaveCriticalSection(&g_app.lock);
    if (g_app.hwndMain && IsWindow(g_app.hwndMain)) {
        PostMessageW(g_app.hwndMain, WM_STUDIO_TOAST, 0, 0);
    }
}
