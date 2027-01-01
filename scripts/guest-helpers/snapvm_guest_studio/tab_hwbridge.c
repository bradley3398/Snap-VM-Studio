#include "studio_common.h"

#define SHWB_MAGIC      0x42574853u /* 'SHWB' LE */
#define SHWB_TYPE_BATT  1
#define SHWB_TYPE_CLIP  2
#define SHWB_TYPE_PAD   5

#define IDC_HW_CLIP_CHK 5701
#define IDC_HW_SENDCLIP 5702

static HANDLE g_hwThread = NULL;
static volatile LONG g_hwStop = 0;

static uint16_t ReadLe16(const uint8_t *p) { return (uint16_t)(p[0] | ((uint16_t)p[1] << 8)); }
static uint32_t ReadLe32(const uint8_t *p) {
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) | ((uint32_t)p[3] << 24);
}
static int16_t ReadLeS16(const uint8_t *p) { return (int16_t)ReadLe16(p); }

static bool ReadExact(HANDLE h, uint8_t *buf, DWORD len) {
    DWORD got = 0;
    while (got < len) {
        if (InterlockedCompareExchange(&g_hwStop, 0, 0)) return false;
        DWORD rd = 0;
        if (!ReadFile(h, buf + got, len - got, &rd, NULL)) return false;
        if (rd == 0) { Sleep(25); continue; }
        got += rd;
    }
    return true;
}

static void SetWinClipboardUtf8(const char *utf8, size_t len) {
    int wlen = MultiByteToWideChar(CP_UTF8, 0, utf8, (int)len, NULL, 0);
    if (wlen <= 0 || wlen > 65536) return;
    HGLOBAL hg = GlobalAlloc(GMEM_MOVEABLE, (size_t)(wlen + 1) * sizeof(wchar_t));
    if (!hg) return;
    wchar_t *dst = (wchar_t *)GlobalLock(hg);
    if (dst) {
        MultiByteToWideChar(CP_UTF8, 0, utf8, (int)len, dst, wlen);
        dst[wlen] = 0;
        GlobalUnlock(hg);
        if (OpenClipboard(NULL)) {
            EmptyClipboard();
            SetClipboardData(CF_UNICODETEXT, hg);
            CloseClipboard();
            return;
        }
    }
    GlobalFree(hg);
}

static DWORD WINAPI HwBridgeWorkerThread(LPVOID lpParam) {
    (void)lpParam;
    static const wchar_t *kPorts[2] = {
        L"\\\\.\\Global\\org.snapvm.hwbridge.0",
        L"\\\\.\\org.snapvm.hwbridge.0"
    };

    while (!InterlockedCompareExchange(&g_hwStop, 0, 0) &&
           !InterlockedCompareExchange(&g_app.shuttingDown, 0, 0)) {
        HANDLE hPort = INVALID_HANDLE_VALUE;
        const wchar_t *openedPath = L"";
        for (int i = 0; i < 2; i++) {
            hPort = CreateFileW(kPorts[i], GENERIC_READ | GENERIC_WRITE,
                                FILE_SHARE_READ | FILE_SHARE_WRITE, NULL, OPEN_EXISTING,
                                FILE_ATTRIBUTE_NORMAL, NULL);
            if (hPort != INVALID_HANDLE_VALUE) {
                openedPath = kPorts[i];
                break;
            }
        }
        if (hPort == INVALID_HANDLE_VALUE) {
            EnterCriticalSection(&g_app.lock);
            g_app.hw.connected = false;
            LeaveCriticalSection(&g_app.lock);
            Sleep(1500);
            continue;
        }

        EnterCriticalSection(&g_app.lock);
        g_app.hw.connected = true;
        wcsncpy(g_app.hw.portPath, openedPath, 127);
        LeaveCriticalSection(&g_app.lock);

        uint8_t hdr[12];
        while (!InterlockedCompareExchange(&g_hwStop, 0, 0) && ReadExact(hPort, hdr, 12)) {
            uint32_t magic = ReadLe32(hdr + 0);
            uint16_t type  = ReadLe16(hdr + 6);
            uint32_t plen  = ReadLe32(hdr + 8);
            if (magic != SHWB_MAGIC || plen > 65536) break;

            uint8_t *payload = plen ? (uint8_t *)malloc(plen + 1) : NULL;
            if (plen && (!payload || !ReadExact(hPort, payload, plen))) {
                free(payload);
                break;
            }
            if (payload) payload[plen] = 0;

            EnterCriticalSection(&g_app.lock);
            g_app.hw.packetsRx++;
            g_app.hw.lastPacketTick = GetTickCount();
            bool clipEn = g_app.hw.clipSyncEnabled;
            if (type == SHWB_TYPE_BATT && payload && plen >= 2) {
                g_app.hw.batteryPct = payload[0];
                g_app.hw.batteryCharging = (payload[1] != 0);
            } else if (type == SHWB_TYPE_PAD && payload && plen >= 20) {
                g_app.hw.padButtons = ReadLe16(payload + 0);
                g_app.hw.padLt      = payload[2];
                g_app.hw.padRt      = payload[3];
                g_app.hw.padLx      = ReadLeS16(payload + 4);
                g_app.hw.padLy      = ReadLeS16(payload + 6);
                g_app.hw.padRx      = ReadLeS16(payload + 8);
                g_app.hw.padRy      = ReadLeS16(payload + 10);
            } else if (type == SHWB_TYPE_CLIP && payload && plen > 0) {
                g_app.hw.clipboardEvents++;
            }
            LeaveCriticalSection(&g_app.lock);

            if (type == SHWB_TYPE_CLIP && clipEn && payload && plen > 0) {
                SetWinClipboardUtf8((const char *)payload, plen);
            }
            free(payload);

            if (g_app.hwndMain && IsWindow(g_app.hwndMain)) {
                PostMessageW(g_app.hwndMain, WM_STUDIO_HWBRIDGE_UPD, 0, 0);
            }
        }
        CloseHandle(hPort);
        EnterCriticalSection(&g_app.lock);
        g_app.hw.connected = false;
        LeaveCriticalSection(&g_app.lock);
        Sleep(1000);
    }
    return 0;
}

void TabHwBridge_StartThread(void) {
    g_app.hw.clipSyncEnabled = true;
    InterlockedExchange(&g_hwStop, 0);
    if (!g_hwThread) {
        g_hwThread = CreateThread(NULL, 0, HwBridgeWorkerThread, NULL, 0, NULL);
    }
}

void TabHwBridge_StopThread(void) {
    InterlockedExchange(&g_hwStop, 1);
    if (g_hwThread) {
        WaitForSingleObject(g_hwThread, 1200);
        CloseHandle(g_hwThread);
        g_hwThread = NULL;
    }
}

static void DrawStickGauge(HDC hdc, int cx, int cy, int r, int16_t ax, int16_t ay, const wchar_t *label) {
    const StudioTheme *th = Theme_Get(g_app.themeId);
    HBRUSH br = CreateSolidBrush(th->bgInput);
    HPEN pen  = CreatePen(PS_SOLID, 1, th->border);
    HBRUSH oldB = (HBRUSH)SelectObject(hdc, br);
    HPEN oldP   = (HPEN)SelectObject(hdc, pen);
    Ellipse(hdc, cx - r, cy - r, cx + r, cy + r);
    SelectObject(hdc, oldB);
    SelectObject(hdc, oldP);
    DeleteObject(br);
    DeleteObject(pen);

    int dx = (int)((ax * (r - 8)) / 32768);
    int dy = (int)((-ay * (r - 8)) / 32768);
    HBRUSH brDot = CreateSolidBrush(th->accent);
    oldB = (HBRUSH)SelectObject(hdc, brDot);
    Ellipse(hdc, cx + dx - 7, cy + dy - 7, cx + dx + 7, cy + dy + 7);
    SelectObject(hdc, oldB);
    DeleteObject(brDot);

    SetBkMode(hdc, TRANSPARENT);
    SetTextColor(hdc, th->textSecondary);
    RECT rl = { cx - r, cy + r + 4, cx + r, cy + r + 24 };
    DrawTextW(hdc, label, -1, &rl, DT_CENTER | DT_SINGLELINE);
}

static void PaintHwBridge(HWND hwnd, HDC hdc) {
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

    EnterCriticalSection(&g_app.lock);
    HwBridgeState hw = g_app.hw;
    HostInfo hi = g_app.host;
    LeaveCriticalSection(&g_app.lock);

    RECT rTop = { 16, 16, w - 16, 152 };
    Theme_DrawCard(mem, &rTop, L"VirtIO-Serial Hardware Bridge (org.snapvm.hwbridge.0 \x2022 SHWB Protocol)");
    SetBkMode(mem, TRANSPARENT);
    HFONT oldF = (HFONT)SelectObject(mem, g_app.fontBody);
    SetTextColor(mem, th->textPrimary);

    int batt = hw.connected ? hw.batteryPct : hi.batteryPct;
    bool chg = hw.connected ? hw.batteryCharging : hi.batteryCharging;
    wchar_t info[320];
    _snwprintf(info, 319,
        L"Bridge Status: %s  (%s)\r\n"
        L"Packets Received: %lu   |   Clipboard Sync Events: %lu\r\n"
        L"Android Host Battery: %d%% %s",
        hw.connected ? L"CONNECTED (Live VirtIO-Serial)" : L"Standby (Install vioserial driver on Drivers tab)",
        hw.portPath[0] ? hw.portPath : L"\\\\.\\Global\\org.snapvm.hwbridge.0",
        (unsigned long)hw.packetsRx, (unsigned long)hw.clipboardEvents,
        batt, chg ? L"(Charging)" : L"(Discharging)");
    RECT ri = { 30, 50, w - 30, 118 };
    DrawTextW(mem, info, -1, &ri, DT_LEFT | DT_WORDBREAK);

    RECT rBat = { 30, 122, w - 30, 138 };
    Theme_DrawProgressBar(mem, &rBat, batt, chg ? th->success : th->accent);

    RECT rPad = { 16, 168, w - 16, 396 };
    Theme_DrawCard(mem, &rPad, L"Live XInput Gamepad Visualizer (SHWB Type 5 \x2022 20-Byte Packet)");
    DrawStickGauge(mem, 120, 276, 62, hw.padLx, hw.padLy, L"Left Stick");
    DrawStickGauge(mem, 290, 276, 62, hw.padRx, hw.padRy, L"Right Stick");

    SelectObject(mem, g_app.fontMono);
    SetTextColor(mem, th->textPrimary);
    wchar_t padTxt[256];
    _snwprintf(padTxt, 255,
        L"Buttons Bitmask: 0x%04X\r\n"
        L"LT Trigger:      %3u / 255\r\n"
        L"RT Trigger:      %3u / 255\r\n"
        L"Left Stick:      X=%6d  Y=%6d\r\n"
        L"Right Stick:     X=%6d  Y=%6d",
        (unsigned)hw.padButtons, (unsigned)hw.padLt, (unsigned)hw.padRt,
        (int)hw.padLx, (int)hw.padLy, (int)hw.padRx, (int)hw.padRy);
    RECT rpt = { 392, 224, w - 30, 376 };
    DrawTextW(mem, padTxt, -1, &rpt, DT_LEFT | DT_WORDBREAK);

    SelectObject(mem, oldF);
    BitBlt(hdc, 0, 0, w, h, mem, 0, 0, SRCCOPY);
    SelectObject(mem, oldBm);
    DeleteObject(bmp);
    DeleteDC(mem);
}

static LRESULT CALLBACK TabHwBridgeProc(HWND hwnd, UINT msg, WPARAM wParam, LPARAM lParam) {
    switch (msg) {
        case WM_CREATE: {
            HWND chk = CreateWindowW(L"BUTTON", L"Auto-Sync Android Clipboard -> Windows Clipboard",
                WS_CHILD | WS_VISIBLE | BS_AUTOCHECKBOX, 16, 412, 380, 26, hwnd, (HMENU)IDC_HW_CLIP_CHK, g_app.hInst, NULL);
            SendMessageW(chk, WM_SETFONT, (WPARAM)g_app.fontBody, TRUE);
            SendMessageW(chk, BM_SETCHECK, BST_CHECKED, 0);
            return 0;
        }
        case WM_ERASEBKGND:
            return 1;
        case WM_PAINT: {
            PAINTSTRUCT ps;
            HDC hdc = BeginPaint(hwnd, &ps);
            PaintHwBridge(hwnd, hdc);
            EndPaint(hwnd, &ps);
            return 0;
        }
        case WM_CTLCOLORSTATIC:
            return (LRESULT)Theme_HandleCtlColor((HWND)lParam, (HDC)wParam, msg);
        case WM_COMMAND:
            if (LOWORD(wParam) == IDC_HW_CLIP_CHK) {
                LRESULT ck = SendDlgItemMessageW(hwnd, IDC_HW_CLIP_CHK, BM_GETCHECK, 0, 0);
                EnterCriticalSection(&g_app.lock);
                g_app.hw.clipSyncEnabled = (ck == BST_CHECKED);
                LeaveCriticalSection(&g_app.lock);
            }
            return 0;
        default:
            return DefWindowProcW(hwnd, msg, wParam, lParam);
    }
}

HWND TabHwBridge_Create(HWND parent) {
    WNDCLASSEXW wc;
    memset(&wc, 0, sizeof(wc));
    wc.cbSize = sizeof(wc);
    wc.lpfnWndProc = TabHwBridgeProc;
    wc.hInstance = g_app.hInst;
    wc.lpszClassName = L"SnapVMTabHwBridge";
    RegisterClassExW(&wc);
    return CreateWindowW(L"SnapVMTabHwBridge", L"", WS_CHILD | WS_CLIPCHILDREN,
        0, 0, 800, 560, parent, NULL, g_app.hInst, NULL);
}

void TabHwBridge_OnShow(HWND hwnd) {
    InvalidateRect(hwnd, NULL, FALSE);
}

void TabHwBridge_Refresh(HWND hwnd) {
    InvalidateRect(hwnd, NULL, FALSE);
}
