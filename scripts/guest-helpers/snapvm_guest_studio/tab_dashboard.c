#include "studio_common.h"

#define IDC_DASH_AUTOFIT     5101
#define IDC_DASH_HEAL        5102
#define IDC_DASH_BENCH       5103
#define IDC_DASH_WALLPAPER   5104
#define IDC_DASH_SCREENSHOT  5105
#define IDC_DASH_OEM         5106
#define IDC_DASH_UFO         5107
#define IDC_DASH_AI          5108

static void PaintDashboard(HWND hwnd, HDC hdc) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    const StudioTheme *th = Theme_Get(g_app.themeId);

    HDC mem = CreateCompatibleDC(hdc);
    HBITMAP bmp = CreateCompatibleBitmap(hdc, w, h);
    HBITMAP oldBm = (HBITMAP)SelectObject(mem, bmp);

    HBRUSH br = CreateSolidBrush(th->bgWindow);
    FillRect(mem, &rc, br);
    DeleteObject(br);

    EnterCriticalSection(&g_app.lock);
    HostInfo hi = g_app.host;
    GuestInfo gi = g_app.guest;
    BenchmarkResult brs = g_app.bench;
    int cpuHist[60], ramHist[60], tmpHist[60];
    memcpy(cpuHist, g_app.cpuHistory, sizeof(cpuHist));
    memcpy(ramHist, g_app.ramHistory, sizeof(ramHist));
    memcpy(tmpHist, g_app.tempHistory, sizeof(tmpHist));
    int hpos = g_app.histPos;
    LeaveCriticalSection(&g_app.lock);

    /* Hero Brand Banner */
    RECT rcHero = { 16, 14, w - 16, 114 };
    Theme_FillRoundRect(mem, &rcHero, 12, th->bgCard, th->accent);
    Theme_DrawLogo(mem, 30, 28, 72);
    SetBkMode(mem, TRANSPARENT);

    HFONT oldF = (HFONT)SelectObject(mem, g_app.fontTitle);
    SetTextColor(mem, th->textPrimary);
    RECT rh1 = { 116, 26, w - 30, 56 };
    DrawTextW(mem, L"SnapVM Guest Studio \x2014 Command Center", -1, &rh1, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

    SelectObject(mem, g_app.fontBodyBold);
    SetTextColor(mem, th->accent);
    RECT rh2 = { 116, 58, w - 30, 80 };
    DrawTextW(mem, STUDIO_BRAND_CREATOR, -1, &rh2, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

    SelectObject(mem, g_app.fontSmall);
    SetTextColor(mem, th->textSecondary);
    wchar_t sub[256];
    _snwprintf(sub, 255, L"OS: %s  |  GPU: %s  |  Aero DWM: %s  |  SnapDrivers: %s",
        gi.osLabel, gi.gpuAdapter[0] ? gi.gpuAdapter : L"VMVGA",
        gi.aeroDwmActive ? L"ON" : L"OFF",
        gi.isoDrive[0] ? gi.isoDrive : L"Not Mounted");
    RECT rh3 = { 116, 82, w - 30, 104 };
    DrawTextW(mem, sub, -1, &rh3, DT_LEFT | DT_SINGLELINE | DT_END_ELLIPSIS);

    /* 2-Column Telemetry Cards */
    int mid = w / 2;
    RECT rcHost = { 16, 128, mid - 8, 300 };
    RECT rcGuest = { mid + 8, 128, w - 16, 300 };
    Theme_DrawCard(mem, &rcHost, L"Android Host Telemetry (10.0.2.2:18745)");
    Theme_DrawCard(mem, &rcGuest, L"Windows Guest Telemetry");

    SelectObject(mem, g_app.fontBody);
    SetTextColor(mem, th->textPrimary);
    wchar_t hostText[512];
    if (hi.connected) {
        wchar_t hzStr[24];
        if (hi.targetRefreshHz == 0) {
            wcsncpy(hzStr, L"Unlocked", 23);
            hzStr[23] = 0;
        } else {
            int clampedHz = (hi.targetRefreshHz > 240) ? 240 : hi.targetRefreshHz;
            _snwprintf(hzStr, 23, L"%dHz", clampedHz);
            hzStr[23] = 0;
        }
        _snwprintf(hostText, 511,
            L"Device:   %s (Android %s)\r\n"
            L"GPU:      %s\r\n"
            L"Display:  %s  (%dx%d @ %s)\r\n"
            L"SoC Temp: %d\x00B0C    Battery: %d%% %s\r\n"
            L"Host RAM: %d / %d MB free  |  QMP: %s\r\n"
            L"Power:    DirectStorage=%s  KeyCap=%s  Shizuku=%s  Upd=%s",
            hi.deviceModel[0] ? hi.deviceModel : L"Android",
            hi.androidVersion[0] ? hi.androidVersion : L"-",
            hi.gpuRenderer[0] ? hi.gpuRenderer : L"Vulkan/Turnip",
            hi.displayMode[0] ? hi.displayMode : L"QGE",
            hi.viewportW, hi.viewportH, hzStr,
            hi.socTempC, hi.batteryPct, hi.batteryCharging ? L"(Charging)" : L"",
            hi.hostRamFreeMb, hi.hostRamTotalMb,
            hi.qmpAvailable ? L"Ready" : L"Offline",
            hi.directStorageReady ? L"ON" : L"SAF",
            hi.keyCaptureEnabled ? L"ON" : L"OFF",
            hi.shizukuReady ? L"ON" : L"OFF",
            hi.updateAvailable ? L"YES" : L"NO");
    } else {
        wcsncpy(hostText,
            L"Status: Waiting for SnapVM Android Relay (10.0.2.2:18745)\r\n"
            L"Ensure VM is running inside SnapVM Studio with User/SLIRP networking.\r\n"
            L"All local Windows tools (PCI Healer, Display, Tuner, Benchmark)\r\n"
            L"remain 100% functional even offline.", 511);
    }
    RECT rht = { rcHost.left + 14, rcHost.top + 36, rcHost.right - 14, rcHost.bottom - 10 };
    DrawTextW(mem, hostText, -1, &rht, DT_LEFT | DT_WORDBREAK);

    wchar_t guestText[512];
    _snwprintf(guestText, 511,
        L"CPU:      %s (%lu vCPU)\r\n"
        L"CPU Load: %d%%    RAM: %d%% (%lu MB free / %lu MB)\r\n"
        L"Display:  %dx%d @ %dHz\r\n"
        L"Account:  %s\r\n"
        L"Media:    Drivers=%s   AeroTools=%s",
        gi.cpuBrand, (unsigned long)gi.cpuCores,
        gi.cpuUsagePct, gi.ramUsagePct,
        (unsigned long)gi.ramAvailMb, (unsigned long)gi.ramTotalMb,
        gi.screenW, gi.screenH, gi.screenHz,
        gi.isAdmin ? L"Administrator" : L"Standard User",
        gi.isoDrive[0] ? gi.isoDrive : L"-",
        gi.aeroIsoDrive[0] ? gi.aeroIsoDrive : L"-");
    RECT rgt = { rcGuest.left + 14, rcGuest.top + 36, rcGuest.right - 14, rcGuest.bottom - 10 };
    DrawTextW(mem, guestText, -1, &rgt, DT_LEFT | DT_WORDBREAK);

    /* Sparkline Row (CPU, RAM, Host SoC Temp) */
    int spW = (w - 48) / 3;
    RECT rSp1 = { 16, 314, 16 + spW - 6, 424 };
    RECT rSp2 = { 16 + spW + 2, 314, 16 + spW * 2 - 4, 424 };
    RECT rSp3 = { 16 + spW * 2 + 4, 314, w - 16, 424 };
    wchar_t t1[48], t2[48], t3[48];
    _snwprintf(t1, 47, L"Guest CPU (%d%%)", gi.cpuUsagePct);
    _snwprintf(t2, 47, L"Guest RAM (%d%%)", gi.ramUsagePct);
    _snwprintf(t3, 47, L"Android SoC (%d\x00B0C)", hi.socTempC);
    Theme_DrawCard(mem, &rSp1, t1);
    Theme_DrawCard(mem, &rSp2, t2);
    Theme_DrawCard(mem, &rSp3, t3);

    RECT g1 = { rSp1.left + 12, rSp1.top + 36, rSp1.right - 12, rSp1.bottom - 12 };
    RECT g2 = { rSp2.left + 12, rSp2.top + 36, rSp2.right - 12, rSp2.bottom - 12 };
    RECT g3 = { rSp3.left + 12, rSp3.top + 36, rSp3.right - 12, rSp3.bottom - 12 };
    Theme_DrawSparkline(mem, &g1, cpuHist, 60, hpos, 100, th->accent);
    Theme_DrawSparkline(mem, &g2, ramHist, 60, hpos, 100, th->success);
    Theme_DrawSparkline(mem, &g3, tmpHist, 60, hpos, 100, th->warning);

    /* Benchmark & Quick Actions Card */
    RECT rcBench = { 16, 438, w - 16, h - 14 };
    Theme_DrawCard(mem, &rcBench, L"Quick Actions & Live Direct3D 9 / VMVGA GPU Benchmark");
    SelectObject(mem, g_app.fontBody);
    SetTextColor(mem, th->textSecondary);
    wchar_t benchStr[384];
    if (brs.running) {
        wcsncpy(benchStr, L"Benchmark running... measuring Direct3D 9 HAL & TCG CPU throughput...", 383);
    } else if (brs.completed) {
        _snwprintf(benchStr, 383,
            L"SnapScore: %.1f/9.9 (Prev %.1f) | 3D: %.1f FPS (1%% Low %.1f, Peak %.1f) | %s\r\n"
            L"2D: %d | CPU: %d | Storage: %d | RAM/Relay: %d (%.1f ms) | TCG Profile: %d (%lu vCPU AVX:%s UHCI:%s)",
            brs.snapScoreComposite, brs.prevSnapScore,
            brs.avgFps, brs.low1PctFps, brs.peakFps, brs.rendererName,
            brs.score2d, brs.scoreCpu, brs.scoreStorage, brs.scoreRamBridge, brs.bridgePingMs,
            brs.tcgCpuScore,
            (unsigned long)(brs.vcpuCount ? brs.vcpuCount : gi.cpuCores),
            brs.hasAvx ? L"Yes" : L"No",
            brs.hasUhci ? L"Yes" : L"No");
    } else {
        _snwprintf(benchStr, 383,
            L"Click 'Run GPU Bench' to measure VMVGA Direct3D 9 FPS & TCG CPU Score (%lu vCPU detected).",
            (unsigned long)gi.cpuCores);
    }
    RECT rbt = { rcBench.left + 14, rcBench.top + 78, rcBench.right - 14, rcBench.bottom - 10 };
    DrawTextW(mem, benchStr, -1, &rbt, DT_LEFT | DT_WORDBREAK);

    SelectObject(mem, oldF);
    BitBlt(hdc, 0, 0, w, h, mem, 0, 0, SRCCOPY);
    SelectObject(mem, oldBm);
    DeleteObject(bmp);
    DeleteDC(mem);
}

static void LayoutDashboard(HWND hwnd) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int y = 472;
    int x = 30;
    int bw = (rc.right - 60 - 7 * 6) / 8;
    if (bw < 84) bw = 84;
    if (bw > 116) bw = 116;
    int ids[8] = { IDC_DASH_AUTOFIT, IDC_DASH_HEAL, IDC_DASH_BENCH, IDC_DASH_UFO, IDC_DASH_WALLPAPER, IDC_DASH_SCREENSHOT, IDC_DASH_OEM, IDC_DASH_AI };
    for (int i = 0; i < 8; i++) {
        HWND b = GetDlgItem(hwnd, ids[i]);
        if (b) {
            MoveWindow(b, x + i * (bw + 6), y, bw, 32, TRUE);
        }
    }
}

static LRESULT CALLBACK TabDashboardProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            const wchar_t *labels[8] = {
                L"Auto-Fit", L"Drivers", L"SnapMark Pro", L"UFO 240Hz",
                L"Wallpaper", L"Screenshot", L"OEM Brand", L"Ask SnapAI"
            };
            int ids[8] = { IDC_DASH_AUTOFIT, IDC_DASH_HEAL, IDC_DASH_BENCH, IDC_DASH_UFO, IDC_DASH_WALLPAPER, IDC_DASH_SCREENSHOT, IDC_DASH_OEM, IDC_DASH_AI };
            for (int i = 0; i < 8; i++) {
                HWND b = CreateWindowW(L"BUTTON", labels[i], WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                    0, 0, 100, 32, hwnd, (HMENU)(INT_PTR)ids[i], g_app.hInst, NULL);
                SendMessageW(b, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }
            LayoutDashboard(hwnd);
            return 0;
        }
        case WM_SIZE:
            LayoutDashboard(hwnd);
            InvalidateRect(hwnd, NULL, FALSE);
            return 0;
        case WM_ERASEBKGND:
            return 1;
        case WM_PAINT: {
            PAINTSTRUCT ps;
            HDC hdc = BeginPaint(hwnd, &ps);
            PaintDashboard(hwnd, hdc);
            EndPaint(hwnd, &ps);
            return 0;
        }
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            wchar_t logBuf[512] = {0};
            if (id == IDC_DASH_AUTOFIT) {
                Drv_AutoFitToAndroidViewport(logBuf, 512);
                Hud_ShowToast(logBuf);
            } else if (id == IDC_DASH_HEAL) {
                Studio_SwitchTab(TAB_DRIVERS);
            } else if (id == IDC_DASH_BENCH) {
                Bench_StartAsync(g_app.hwndMain, 4);
                InvalidateRect(hwnd, NULL, FALSE);
            } else if (id == IDC_DASH_UFO) {
                Bench_OpenUfoTestWindow(hwnd);
            } else if (id == IDC_DASH_AI) {
                wchar_t ctx[256] = {0};
                if (g_app.bench.completed) {
                    _snwprintf(ctx, 255, L"SnapScore %.1f/9.9 | 3D %.1f FPS | 2D %d | CPU %d | Storage %d | RAM %d",
                               g_app.bench.snapScoreComposite, g_app.bench.avgFps, g_app.bench.score2d,
                               g_app.bench.scoreCpu, g_app.bench.scoreStorage, g_app.bench.scoreRamBridge);
                }
                Studio_AskAiWithPrompt(L"Analyze my SnapMark Pro benchmark and suggest safe VM speedups:", ctx);
            } else if (id == IDC_DASH_WALLPAPER) {
                wchar_t wp[MAX_PATH] = {0};
                if (Wallpaper_GenerateAndApply(g_app.themeId, 0, 0, wp, MAX_PATH)) {
                    Hud_ShowToast(L"SnapVM Studio wallpaper applied!");
                }
            } else if (id == IDC_DASH_SCREENSHOT) {
                Studio_CaptureAndSendScreenshot();
            } else if (id == IDC_DASH_OEM) {
                Drv_InstallOemBranding(logBuf, 512);
                Hud_ShowToast(logBuf);
            }
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabDashboard_Create(HWND parent) {
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = TabDashboardProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMTabDashboard";
    RegisterClassExW(&wc);
    return CreateWindowW(L"SnapVMTabDashboard", L"", WS_CHILD | WS_CLIPCHILDREN,
        0, 0, 800, 560, parent, NULL, g_app.hInst, NULL);
}

void TabDashboard_OnShow(HWND hwnd) {
    InvalidateRect(hwnd, NULL, FALSE);
}

void TabDashboard_Refresh(HWND hwnd) {
    InvalidateRect(hwnd, NULL, FALSE);
}
