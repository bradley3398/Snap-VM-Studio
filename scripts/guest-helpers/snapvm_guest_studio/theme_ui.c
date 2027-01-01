#include "studio_common.h"
#include "snapvm_logo_rgba.h"

static const StudioTheme kThemes[THEME_COUNT] = {
    /* THEME_OBSIDIAN */
    {
        L"Obsidian Dark",
        RGB(13, 18, 28),    /* bgWindow */
        RGB(9, 13, 22),     /* bgSidebar */
        RGB(20, 28, 44),    /* bgCard */
        RGB(28, 38, 58),    /* bgCardAlt */
        RGB(14, 20, 32),    /* bgInput */
        RGB(44, 58, 86),    /* border */
        RGB(238, 244, 255), /* textPrimary */
        RGB(148, 166, 196), /* textSecondary */
        RGB(0, 204, 255),   /* accent */
        RGB(56, 224, 255),  /* accentHover */
        RGB(8, 14, 22),     /* accentText */
        RGB(46, 213, 115),  /* success */
        RGB(255, 193, 7),   /* warning */
        RGB(255, 82, 82),   /* danger */
        true
    },
    /* THEME_RURAL_ERIDES */
    {
        L"Rural ERides Electric",
        RGB(12, 20, 18),
        RGB(8, 15, 14),
        RGB(19, 32, 28),
        RGB(26, 44, 38),
        RGB(12, 22, 20),
        RGB(42, 74, 62),
        RGB(236, 252, 244),
        RGB(148, 194, 174),
        RGB(24, 224, 142),
        RGB(68, 242, 172),
        RGB(8, 20, 14),
        RGB(46, 232, 148),
        RGB(255, 196, 36),
        RGB(255, 92, 92),
        true
    },
    /* THEME_AERO_GLASS */
    {
        L"Aero Glass",
        RGB(218, 232, 246),
        RGB(194, 216, 238),
        RGB(240, 247, 255),
        RGB(224, 238, 252),
        RGB(255, 255, 255),
        RGB(142, 176, 212),
        RGB(18, 30, 48),
        RGB(64, 88, 118),
        RGB(22, 118, 210),
        RGB(48, 144, 232),
        RGB(255, 255, 255),
        RGB(28, 152, 76),
        RGB(214, 138, 12),
        RGB(212, 48, 48),
        false
    },
    /* THEME_XP_CLEAN */
    {
        L"XP Luna Clean",
        RGB(236, 233, 216),
        RGB(212, 222, 242),
        RGB(252, 252, 250),
        RGB(238, 242, 250),
        RGB(255, 255, 255),
        RGB(127, 157, 185),
        RGB(20, 26, 36),
        RGB(84, 94, 108),
        RGB(36, 94, 219),
        RGB(60, 118, 242),
        RGB(255, 255, 255),
        RGB(42, 156, 56),
        RGB(206, 132, 10),
        RGB(204, 42, 42),
        false
    }
};

const StudioTheme *Theme_Get(int themeId) {
    if (themeId < 0 || themeId >= THEME_COUNT) themeId = THEME_OBSIDIAN;
    return &kThemes[themeId];
}

static HFONT CreateUiFont(const wchar_t *face, int heightPx, int weight) {
    return CreateFontW(
        -heightPx, 0, 0, 0, weight, FALSE, FALSE, FALSE,
        DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS,
        CLEARTYPE_QUALITY, DEFAULT_PITCH | FF_SWISS, face);
}

static void RebuildBrushes(void) {
    const StudioTheme *th = Theme_Get(g_app.themeId);
    if (g_app.brWindow)  DeleteObject(g_app.brWindow);
    if (g_app.brSidebar) DeleteObject(g_app.brSidebar);
    if (g_app.brCard)    DeleteObject(g_app.brCard);
    if (g_app.brInput)   DeleteObject(g_app.brInput);

    g_app.brWindow  = CreateSolidBrush(th->bgWindow);
    g_app.brSidebar = CreateSolidBrush(th->bgSidebar);
    g_app.brCard    = CreateSolidBrush(th->bgCard);
    g_app.brInput   = CreateSolidBrush(th->bgInput);
}

static HBITMAP CreateLogoDibSection(void) {
    BITMAPINFO bmi;
    memset(&bmi, 0, sizeof(bmi));
    bmi.bmiHeader.biSize        = sizeof(BITMAPINFOHEADER);
    bmi.bmiHeader.biWidth       = SNAPVM_LOGO_W;
    bmi.bmiHeader.biHeight      = -SNAPVM_LOGO_H; /* top-down */
    bmi.bmiHeader.biPlanes      = 1;
    bmi.bmiHeader.biBitCount    = 32;
    bmi.bmiHeader.biCompression = BI_RGB;
    void *bits = NULL;
    HBITMAP hbm = CreateDIBSection(NULL, &bmi, DIB_RGB_COLORS, &bits, NULL, 0);
    if (hbm && bits) {
        memcpy(bits, g_snapvmLogoPbgra, sizeof(g_snapvmLogoPbgra));
    }
    return hbm;
}

void Theme_InitResources(void) {
    const wchar_t *face = (g_app.guest.osMajor >= 6) ? L"Segoe UI" : L"Tahoma";
    g_app.fontTitle    = CreateUiFont(face, 20, FW_BOLD);
    g_app.fontSubtitle = CreateUiFont(face, 16, FW_SEMIBOLD);
    g_app.fontBody     = CreateUiFont(face, 14, FW_NORMAL);
    g_app.fontBodyBold = CreateUiFont(face, 14, FW_SEMIBOLD);
    g_app.fontSmall    = CreateUiFont(face, 12, FW_NORMAL);
    g_app.fontMono     = CreateUiFont(L"Consolas", 13, FW_NORMAL);

    g_app.hIconBig   = (HICON)LoadImageW(g_app.hInst, MAKEINTRESOURCEW(IDI_SNAPVM_APP), IMAGE_ICON, 48, 48, LR_DEFAULTCOLOR);
    g_app.hIconSmall = (HICON)LoadImageW(g_app.hInst, MAKEINTRESOURCEW(IDI_SNAPVM_APP), IMAGE_ICON, 16, 16, LR_DEFAULTCOLOR);
    g_app.hLogoDib   = CreateLogoDibSection();

    if (g_app.guest.osMajor == 5) {
        g_app.themeId = THEME_XP_CLEAN;
    } else {
        g_app.themeId = THEME_OBSIDIAN;
    }
    RebuildBrushes();
}

void Theme_FreeResources(void) {
    if (g_app.fontTitle)    DeleteObject(g_app.fontTitle);
    if (g_app.fontSubtitle) DeleteObject(g_app.fontSubtitle);
    if (g_app.fontBody)     DeleteObject(g_app.fontBody);
    if (g_app.fontBodyBold) DeleteObject(g_app.fontBodyBold);
    if (g_app.fontSmall)    DeleteObject(g_app.fontSmall);
    if (g_app.fontMono)     DeleteObject(g_app.fontMono);
    if (g_app.brWindow)     DeleteObject(g_app.brWindow);
    if (g_app.brSidebar)    DeleteObject(g_app.brSidebar);
    if (g_app.brCard)       DeleteObject(g_app.brCard);
    if (g_app.brInput)      DeleteObject(g_app.brInput);
    if (g_app.hIconBig)     DestroyIcon(g_app.hIconBig);
    if (g_app.hIconSmall)   DestroyIcon(g_app.hIconSmall);
    if (g_app.hLogoDib)     DeleteObject(g_app.hLogoDib);
}

void Theme_ApplyDwmBackdrop(HWND hwnd) {
    if (!hwnd) return;
    HMODULE hDwm = LoadLibraryW(L"dwmapi.dll");
    if (!hDwm) return;
    typedef HRESULT (WINAPI *PFN_DwmSetWindowAttribute)(HWND, DWORD, LPCVOID, DWORD);
    FARPROC fp = GetProcAddress(hDwm, "DwmSetWindowAttribute");
    if (fp) {
        PFN_DwmSetWindowAttribute fn = NULL;
        memcpy(&fn, &fp, sizeof(fn));
        BOOL dark = Theme_Get(g_app.themeId)->isDark ? TRUE : FALSE;
        /* DWMWA_USE_IMMERSIVE_DARK_MODE = 20 (Win10 2004+ / Win11), fallback 19 */
        if (FAILED(fn(hwnd, 20, &dark, sizeof(dark)))) {
            fn(hwnd, 19, &dark, sizeof(dark));
        }
    }
    FreeLibrary(hDwm);
}

void Theme_Set(int themeId) {
    g_app.themeId = (themeId % THEME_COUNT + THEME_COUNT) % THEME_COUNT;
    RebuildBrushes();
    if (g_app.hwndMain) {
        Theme_ApplyDwmBackdrop(g_app.hwndMain);
        InvalidateRect(g_app.hwndMain, NULL, TRUE);
        for (int i = 0; i < TAB_COUNT; i++) {
            if (g_app.hwndTabs[i]) {
                InvalidateRect(g_app.hwndTabs[i], NULL, TRUE);
            }
        }
    }
    if (g_app.osdVisible) {
        Hud_RefreshOsd();
    }
}

void Theme_DrawLogo(HDC hdc, int x, int y, int size) {
    if (g_app.hLogoDib) {
        HDC src = CreateCompatibleDC(hdc);
        HBITMAP old = (HBITMAP)SelectObject(src, g_app.hLogoDib);
        BLENDFUNCTION bf;
        bf.BlendOp             = AC_SRC_OVER;
        bf.BlendFlags          = 0;
        bf.SourceConstantAlpha = 255;
        bf.AlphaFormat         = AC_SRC_ALPHA;
        AlphaBlend(hdc, x, y, size, size, src, 0, 0, SNAPVM_LOGO_W, SNAPVM_LOGO_H, bf);
        SelectObject(src, old);
        DeleteDC(src);
    } else if (g_app.hIconBig) {
        DrawIconEx(hdc, x, y, g_app.hIconBig, size, size, 0, NULL, DI_NORMAL);
    }
}

void Theme_FillRoundRect(HDC hdc, const RECT *rc, int radius, COLORREF fill, COLORREF border) {
    HBRUSH br = CreateSolidBrush(fill);
    HPEN pen  = CreatePen(PS_SOLID, 1, border);
    HBRUSH oldBr = (HBRUSH)SelectObject(hdc, br);
    HPEN oldPen  = (HPEN)SelectObject(hdc, pen);
    RoundRect(hdc, rc->left, rc->top, rc->right, rc->bottom, radius, radius);
    SelectObject(hdc, oldBr);
    SelectObject(hdc, oldPen);
    DeleteObject(br);
    DeleteObject(pen);
}

void Theme_DrawCard(HDC hdc, const RECT *rc, const wchar_t *title) {
    const StudioTheme *th = Theme_Get(g_app.themeId);
    Theme_FillRoundRect(hdc, rc, 10, th->bgCard, th->border);
    if (title && title[0]) {
        SetBkMode(hdc, TRANSPARENT);
        HFONT old = (HFONT)SelectObject(hdc, g_app.fontBodyBold);
        SetTextColor(hdc, th->accent);
        RECT tr = { rc->left + 14, rc->top + 10, rc->right - 14, rc->top + 30 };
        DrawTextW(hdc, title, -1, &tr, DT_LEFT | DT_SINGLELINE | DT_VCENTER);
        SelectObject(hdc, old);
    }
}

void Theme_DrawSparkline(HDC hdc, const RECT *rc, const int *vals, int count, int head, int maxVal, COLORREF lineColor) {
    const StudioTheme *th = Theme_Get(g_app.themeId);
    Theme_FillRoundRect(hdc, rc, 6, th->bgInput, th->border);
    if (!vals || count < 2 || maxVal <= 0) return;

    int w = (rc->right - rc->left) - 8;
    int h = (rc->bottom - rc->top) - 8;
    if (w <= 4 || h <= 4) return;

    HPEN pen = CreatePen(PS_SOLID, 2, lineColor);
    HPEN oldPen = (HPEN)SelectObject(hdc, pen);
    for (int i = 0; i < count; i++) {
        int idx = (head + i) % count;
        int v = vals[idx];
        if (v < 0) v = 0;
        if (v > maxVal) v = maxVal;
        int px = rc->left + 4 + (i * w) / (count - 1);
        int py = rc->bottom - 4 - (v * h) / maxVal;
        if (i == 0) MoveToEx(hdc, px, py, NULL);
        else LineTo(hdc, px, py);
    }
    SelectObject(hdc, oldPen);
    DeleteObject(pen);
}

void Theme_DrawProgressBar(HDC hdc, const RECT *rc, int pct, COLORREF fillColor) {
    const StudioTheme *th = Theme_Get(g_app.themeId);
    if (pct < 0) pct = 0;
    if (pct > 100) pct = 100;
    Theme_FillRoundRect(hdc, rc, 6, th->bgInput, th->border);
    int innerW = (rc->right - rc->left) - 2;
    int fillW  = (innerW * pct) / 100;
    if (fillW > 2) {
        RECT rf = { rc->left + 1, rc->top + 1, rc->left + 1 + fillW, rc->bottom - 1 };
        Theme_FillRoundRect(hdc, &rf, 5, fillColor, fillColor);
    }
}

void Theme_DrawStatusPill(HDC hdc, int x, int y, const wchar_t *text, COLORREF bg, COLORREF fg) {
    HFONT old = (HFONT)SelectObject(hdc, g_app.fontSmall);
    SIZE sz;
    GetTextExtentPoint32W(hdc, text, (int)wcslen(text), &sz);
    RECT r = { x, y, x + sz.cx + 22, y + 24 };
    Theme_FillRoundRect(hdc, &r, 12, bg, bg);
    SetBkMode(hdc, TRANSPARENT);
    SetTextColor(hdc, fg);
    DrawTextW(hdc, text, -1, &r, DT_CENTER | DT_SINGLELINE | DT_VCENTER);
    SelectObject(hdc, old);
}

HBRUSH Theme_HandleCtlColor(HWND hwndCtl, HDC hdc, UINT msg) {
    (void)hwndCtl;
    const StudioTheme *th = Theme_Get(g_app.themeId);
    if (msg == WM_CTLCOLORSTATIC) {
        SetTextColor(hdc, th->textPrimary);
        SetBkColor(hdc, th->bgCard);
        return g_app.brCard;
    }
    if (msg == WM_CTLCOLOREDIT || msg == WM_CTLCOLORLISTBOX) {
        SetTextColor(hdc, th->textPrimary);
        SetBkColor(hdc, th->bgInput);
        return g_app.brInput;
    }
    return g_app.brWindow;
}
