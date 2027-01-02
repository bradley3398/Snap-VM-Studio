#include "studio_common.h"

#define IDC_DISP_AUTOFIT    5401
#define IDC_DISP_P1         5402
#define IDC_DISP_P2         5403
#define IDC_DISP_P3         5404
#define IDC_DISP_P4         5405
#define IDC_DISP_P5         5406
#define IDC_DISP_P6         5407
#define IDC_DISP_EDIT_W     5410
#define IDC_DISP_EDIT_H     5411
#define IDC_DISP_EDIT_HZ    5412
#define IDC_DISP_APPLY      5413
#define IDC_DISP_ADD_UW     5414
#define IDC_DISP_RESTORE     5415
#define IDC_DISP_TOGGLE_AERO 5416
#define IDC_DISP_WP0        5420
#define IDC_DISP_WP1        5421
#define IDC_DISP_WP2        5422
#define IDC_DISP_WP3        5423
#define IDC_DISP_INFO       5430

static const int kPresetW[6] = { 1280, 1600, 1920, 1920, 2340, 2560 };
static const int kPresetH[6] = {  720,  720,  886, 1080, 1080, 1080 };
static const wchar_t *kPresetLabels[6] = {
    L"1280 x 720 (HD)",
    L"1600 x 720 (20:9)",
    L"1920 x 886 (Phone UW)",
    L"1920 x 1080 (FHD)",
    L"2340 x 1080 (S25+ UW)",
    L"2560 x 1080 (21:9)"
};

static void UpdateDisplayInfoText(HWND hwnd) {
    EnterCriticalSection(&g_app.lock);
    GuestInfo gi = g_app.guest;
    HostInfo hi = g_app.host;
    LeaveCriticalSection(&g_app.lock);

    wchar_t buf[512];
    _snwprintf(buf, 511,
        L"Active Guest Display: %dx%d @ %dHz  |  Adapter: %s  |  Aero DWM: %s\r\n"
        L"Android Host Viewport: %dx%d @ %dHz  |  Display Path: %s\r\n"
        L"Tip: Toggle 'Aero Glass / Fast 2D' (UxSms) to boost Win7 TCG FPS, or use 'Register Win7 Ultrawide' for phone aspect ratios.",
        gi.screenW, gi.screenH, gi.screenHz,
        gi.gpuAdapter[0] ? gi.gpuAdapter : L"VMVGA",
        gi.aeroDwmActive ? L"Enabled (Glass)" : L"Disabled (Fast 2D Basic)",
        hi.viewportW, hi.viewportH, hi.targetRefreshHz,
        hi.displayMode[0] ? hi.displayMode : L"QGE");
    SetDlgItemTextW(hwnd, IDC_DISP_INFO, buf);
}

static LRESULT CALLBACK TabDisplayProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            HWND hInfo = CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"",
                WS_CHILD | WS_VISIBLE | ES_MULTILINE | ES_READONLY,
                16, 16, 820, 74, hwnd, (HMENU)IDC_DISP_INFO, g_app.hInst, NULL);
            SendMessageW(hInfo, WM_SETFONT, (WPARAM)g_app.fontMono, TRUE);

            HWND bAuto = CreateWindowW(L"BUTTON", L"Auto-Fit Viewport",
                WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 16, 102, 206, 36, hwnd, (HMENU)IDC_DISP_AUTOFIT, g_app.hInst, NULL);
            HWND bAero = CreateWindowW(L"BUTTON", L"Toggle Aero Glass / Fast 2D",
                WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 230, 102, 214, 36, hwnd, (HMENU)IDC_DISP_TOGGLE_AERO, g_app.hInst, NULL);
            HWND bAdd = CreateWindowW(L"BUTTON", L"Register Win7 Ultrawide",
                WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 452, 102, 204, 36, hwnd, (HMENU)IDC_DISP_ADD_UW, g_app.hInst, NULL);
            HWND bRes = CreateWindowW(L"BUTTON", L"Restore 1280x720",
                WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON, 664, 102, 172, 36, hwnd, (HMENU)IDC_DISP_RESTORE, g_app.hInst, NULL);
            SendMessageW(bAuto, WM_SETFONT, (WPARAM)g_app.fontBodyBold, TRUE);
            SendMessageW(bAero, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(bAdd,  WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(bRes,  WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            for (int i = 0; i < 6; i++) {
                int col = i % 3;
                int row = i / 3;
                HWND bp = CreateWindowW(L"BUTTON", kPresetLabels[i], WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                    16 + col * 220, 156 + row * 44, 210, 36, hwnd, (HMENU)(INT_PTR)(IDC_DISP_P1 + i), g_app.hInst, NULL);
                SendMessageW(bp, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }

            CreateWindowW(L"STATIC", L"Custom Width:",  WS_CHILD | WS_VISIBLE, 16, 264, 96, 24, hwnd, NULL, g_app.hInst, NULL);
            CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"1920", WS_CHILD | WS_VISIBLE | ES_NUMBER, 114, 260, 74, 26, hwnd, (HMENU)IDC_DISP_EDIT_W, g_app.hInst, NULL);
            CreateWindowW(L"STATIC", L"Height:", WS_CHILD | WS_VISIBLE, 200, 264, 54, 24, hwnd, NULL, g_app.hInst, NULL);
            CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"886",  WS_CHILD | WS_VISIBLE | ES_NUMBER, 256, 260, 74, 26, hwnd, (HMENU)IDC_DISP_EDIT_H, g_app.hInst, NULL);
            CreateWindowW(L"STATIC", L"Hz:",     WS_CHILD | WS_VISIBLE, 342, 264, 30, 24, hwnd, NULL, g_app.hInst, NULL);
            CreateWindowExW(WS_EX_CLIENTEDGE, L"EDIT", L"60",   WS_CHILD | WS_VISIBLE | ES_NUMBER, 374, 260, 56, 26, hwnd, (HMENU)IDC_DISP_EDIT_HZ, g_app.hInst, NULL);
            HWND bApp = CreateWindowW(L"BUTTON", L"Apply Custom Resolution", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                444, 258, 190, 30, hwnd, (HMENU)IDC_DISP_APPLY, g_app.hInst, NULL);
            SendMessageW(bApp, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);

            CreateWindowW(L"STATIC", L"SnapVM Studio Branded Wallpaper Generator (with Real Icon + Rural ERides):",
                WS_CHILD | WS_VISIBLE, 16, 316, 560, 24, hwnd, NULL, g_app.hInst, NULL);
            const wchar_t *wpLbls[4] = { L"Obsidian Cyber", L"Rural ERides Electric", L"Aero Glass Aurora", L"Forged Copper" };
            for (int i = 0; i < 4; i++) {
                HWND bw = CreateWindowW(L"BUTTON", wpLbls[i], WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                    16 + i * 172, 346, 162, 36, hwnd, (HMENU)(INT_PTR)(IDC_DISP_WP0 + i), g_app.hInst, NULL);
                SendMessageW(bw, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }
            UpdateDisplayInfoText(hwnd);
            return 0;
        }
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
            wchar_t logBuf[256] = {0};
            if (id == IDC_DISP_AUTOFIT) {
                Drv_AutoFitToAndroidViewport(logBuf, 256);
                Hud_ShowToast(logBuf);
            } else if (id >= IDC_DISP_P1 && id <= IDC_DISP_P6) {
                int idx = id - IDC_DISP_P1;
                Drv_ApplyCustomResolution(kPresetW[idx], kPresetH[idx], 60, logBuf, 256);
                Hud_ShowToast(logBuf);
            } else if (id == IDC_DISP_APPLY) {
                int cw = (int)GetDlgItemInt(hwnd, IDC_DISP_EDIT_W, NULL, FALSE);
                int ch = (int)GetDlgItemInt(hwnd, IDC_DISP_EDIT_H, NULL, FALSE);
                int hz = (int)GetDlgItemInt(hwnd, IDC_DISP_EDIT_HZ, NULL, FALSE);
                Drv_ApplyCustomResolution(cw, ch, hz, logBuf, 256);
                Hud_ShowToast(logBuf);
            } else if (id == IDC_DISP_ADD_UW) {
                Drv_FindAeroToolsIso(g_app.guest.aeroIsoDrive, 8);
                const wchar_t *iso = g_app.guest.aeroIsoDrive[0] ? g_app.guest.aeroIsoDrive : g_app.guest.isoDrive;
                Drv_RunIsoScript(iso, L"DISPLAY\\ADD_ULTRAWIDE_WIN7.CMD", true, logBuf, 256);
                Hud_ShowToast(logBuf);
            } else if (id == IDC_DISP_TOGGLE_AERO) {
                bool nowActive = false;
                Drv_ToggleAeroDwm(&nowActive, logBuf, 256);
                Hud_ShowToast(logBuf);
            } else if (id == IDC_DISP_RESTORE) {
                Drv_ApplyCustomResolution(1280, 720, 60, logBuf, 256);
                Hud_ShowToast(logBuf);
            } else if (id >= IDC_DISP_WP0 && id <= IDC_DISP_WP3) {
                wchar_t path[MAX_PATH] = {0};
                if (Wallpaper_GenerateAndApply(id - IDC_DISP_WP0, 0, 0, path, MAX_PATH)) {
                    Hud_ShowToast(L"Branded SnapVM wallpaper generated & applied!");
                } else {
                    Hud_ShowToast(L"Wallpaper generation failed.");
                }
            }
            Drv_SampleCpuRam(&g_app.guest);
            UpdateDisplayInfoText(hwnd);
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabDisplay_Create(HWND parent) {
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = TabDisplayProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMTabDisplay";
    RegisterClassExW(&wc);
    return CreateWindowW(L"SnapVMTabDisplay", L"", WS_CHILD | WS_CLIPCHILDREN,
        0, 0, 800, 560, parent, NULL, g_app.hInst, NULL);
}

void TabDisplay_OnShow(HWND hwnd) {
    UpdateDisplayInfoText(hwnd);
}

void TabDisplay_Refresh(HWND hwnd) {
    UpdateDisplayInfoText(hwnd);
}
