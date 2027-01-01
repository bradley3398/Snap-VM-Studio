#include "studio_common.h"

#define IDC_ABT_TH0  5901
#define IDC_ABT_TH1  5902
#define IDC_ABT_TH2  5903
#define IDC_ABT_TH3  5904
#define IDC_ABT_OEM  5910
#define IDC_ABT_LNK  5911
#define IDC_ABT_WEB  5912

static void PaintAbout(HWND hwnd, HDC hdc) {
    RECT rc;
    GetClientRect(hwnd, &rc);
    int w = rc.right - rc.left;
    int h = rc.bottom - rc.top;
    const StudioTheme *th = Theme_Get(g_app.themeId);

    HDC mem = CreateCompatibleDC(hdc);
    HBITMAP bmp = CreateCompatibleBitmap(hdc, w, h);
    HBITMAP oldBm = (HBITMAP)SelectObject(mem, bmp);
    HBRUSH brBg = CreateSolidBrush(th->bgWindow);
    FillRect(mem, &rc, brBg);
    DeleteObject(brBg);

    RECT rHero = { 16, 16, w - 16, 210 };
    Theme_FillRoundRect(mem, &rHero, 14, th->bgCard, th->accent);
    Theme_DrawLogo(mem, 36, 40, 128);

    SetBkMode(mem, TRANSPARENT);
    HFONT oldF = (HFONT)SelectObject(mem, g_app.fontTitle);
    SetTextColor(mem, th->textPrimary);
    RECT r1 = { 184, 38, w - 30, 74 };
    DrawTextW(mem, L"SnapVM Guest Studio " STUDIO_VERSION_STR, -1, &r1, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

    SelectObject(mem, g_app.fontSubtitle);
    SetTextColor(mem, th->accent);
    RECT r2 = { 184, 76, w - 30, 108 };
    DrawTextW(mem, STUDIO_BRAND_CREATOR, -1, &r2, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

    SelectObject(mem, g_app.fontBody);
    SetTextColor(mem, th->textSecondary);
    RECT r3 = { 184, 114, w - 30, 196 };
    DrawTextW(mem,
        L"Native Win32/Win64 Guest Command Center & Android Continuity Suite.\r\n"
        L"Engineered for Windows XP, Vista, 7, 8, 10 & 11 running on SnapVM Studio\r\n"
        L"with VMVGA / QGE 3D-AHB acceleration, TLS 1.3 Relay & QMP Time-Machine.",
        -1, &r3, DT_LEFT | DT_WORDBREAK);

    RECT rTheme = { 16, 228, w - 16, 330 };
    Theme_DrawCard(mem, &rTheme, L"Live Studio Theme Switcher");

    RECT rBrand = { 16, 346, w - 16, 470 };
    Theme_DrawCard(mem, &rBrand, L"Windows OEM Identity & Continuity Integration");
    SelectObject(mem, g_app.fontSmall);
    SetTextColor(mem, th->textSecondary);
    RECT rbt = { 30, 382, w - 30, 412 };
    DrawTextW(mem, L"Install Rural ERides + Bradley Callison OEM System Properties badge, Desktop/Start Menu shortcuts, and Explorer Send-To Android.", -1, &rbt, DT_LEFT | DT_WORDBREAK);

    SelectObject(mem, oldF);
    BitBlt(hdc, 0, 0, w, h, mem, 0, 0, SRCCOPY);
    SelectObject(mem, oldBm);
    DeleteObject(bmp);
    DeleteDC(mem);
}

static LRESULT CALLBACK TabAboutProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            const wchar_t *thNames[4] = { L"Obsidian Dark", L"Rural ERides Electric", L"Aero Glass", L"XP Luna Clean" };
            for (int i = 0; i < 4; i++) {
                HWND b = CreateWindowW(L"BUTTON", thNames[i], WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                    30 + i * 176, 268, 166, 38, hwnd, (HMENU)(INT_PTR)(IDC_ABT_TH0 + i), g_app.hInst, NULL);
                SendMessageW(b, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            }
            HWND bOem = CreateWindowW(L"BUTTON", L"Install OEM System Logo", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                30, 418, 210, 36, hwnd, (HMENU)IDC_ABT_OEM, g_app.hInst, NULL);
            HWND bLnk = CreateWindowW(L"BUTTON", L"Create Shortcuts & Send-To", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                252, 418, 210, 36, hwnd, (HMENU)IDC_ABT_LNK, g_app.hInst, NULL);
            HWND bWeb = CreateWindowW(L"BUTTON", L"Open Rural ERides on Android", WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON,
                474, 418, 220, 36, hwnd, (HMENU)IDC_ABT_WEB, g_app.hInst, NULL);
            SendMessageW(bOem, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(bLnk, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            SendMessageW(bWeb, WM_SETFONT, (WPARAM)g_app.fontSmall, TRUE);
            return 0;
        }
        case WM_ERASEBKGND:
            return 1;
        case WM_PAINT: {
            PAINTSTRUCT ps;
            HDC hdc = BeginPaint(hwnd, &ps);
            PaintAbout(hwnd, hdc);
            EndPaint(hwnd, &ps);
            return 0;
        }
        case WM_COMMAND: {
            int id = LOWORD(wParam);
            wchar_t logBuf[256] = {0};
            if (id >= IDC_ABT_TH0 && id <= IDC_ABT_TH3) {
                Theme_Set(id - IDC_ABT_TH0);
                InvalidateRect(hwnd, NULL, FALSE);
            } else if (id == IDC_ABT_OEM) {
                Drv_InstallOemBranding(logBuf, 256);
                Hud_ShowToast(logBuf);
            } else if (id == IDC_ABT_LNK) {
                Drv_InstallShortcutsAndSendTo(logBuf, 256);
                Hud_ShowToast(logBuf);
            } else if (id == IDC_ABT_WEB) {
                bool ok = Relay_OpenUrlOnAndroid("https://ruralerides.com");
                Hud_ShowToast(ok ? L"Opened Rural ERides on Android!" : L"Android relay offline.");
            }
            return 0;
        }
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabAbout_Create(HWND parent) {
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = TabAboutProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMTabAbout";
    RegisterClassExW(&wc);
    return CreateWindowW(L"SnapVMTabAbout", L"", WS_CHILD | WS_CLIPCHILDREN,
        0, 0, 800, 560, parent, NULL, g_app.hInst, NULL);
}

void TabAbout_OnShow(HWND hwnd) {
    InvalidateRect(hwnd, NULL, FALSE);
}
