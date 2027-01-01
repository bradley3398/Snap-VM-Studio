#include "studio_common.h"

bool Wallpaper_GenerateAndApply(int styleIdx, int width, int height, wchar_t *outPath, size_t outPathCap) {
    if (width < 640) width = GetSystemMetrics(SM_CXSCREEN);
    if (height < 480) height = GetSystemMetrics(SM_CYSCREEN);
    if (width < 640) width = 1280;
    if (height < 480) height = 720;

    HDC hScr = GetDC(NULL);
    HDC hMem = CreateCompatibleDC(hScr);
    BITMAPINFO bmi;
    memset(&bmi, 0, sizeof(bmi));
    bmi.bmiHeader.biSize        = sizeof(BITMAPINFOHEADER);
    bmi.bmiHeader.biWidth       = width;
    bmi.bmiHeader.biHeight      = height;
    bmi.bmiHeader.biPlanes      = 1;
    bmi.bmiHeader.biBitCount    = 24;
    bmi.bmiHeader.biCompression = BI_RGB;

    void *bits = NULL;
    HBITMAP hBmp = CreateDIBSection(hScr, &bmi, DIB_RGB_COLORS, &bits, NULL, 0);
    if (!hBmp || !bits) {
        if (hBmp) DeleteObject(hBmp);
        DeleteDC(hMem);
        ReleaseDC(NULL, hScr);
        return false;
    }

    HBITMAP oldBmp = (HBITMAP)SelectObject(hMem, hBmp);

    /* Procedural vertical gradient per style */
    COLORREF topC, botC, gridC, accentC;
    switch (styleIdx % 4) {
        case 1: /* Rural ERides Electric Emerald */
            topC = RGB(6, 20, 18); botC = RGB(16, 48, 38); gridC = RGB(24, 72, 58); accentC = RGB(24, 224, 142);
            break;
        case 2: /* Aero Glass Aurora */
            topC = RGB(12, 46, 92); botC = RGB(36, 118, 186); gridC = RGB(66, 152, 218); accentC = RGB(128, 226, 255);
            break;
        case 3: /* Sunset Forged Copper */
            topC = RGB(22, 12, 28); botC = RGB(68, 28, 44); gridC = RGB(96, 44, 62); accentC = RGB(255, 168, 64);
            break;
        default: /* Obsidian Cyan Cyber */
            topC = RGB(8, 14, 26); botC = RGB(18, 34, 62); gridC = RGB(28, 52, 88); accentC = RGB(0, 204, 255);
            break;
    }

    TRIVERTEX v[2];
    v[0].x = 0; v[0].y = 0;
    v[0].Red   = (COLOR16)(GetRValue(topC) << 8);
    v[0].Green = (COLOR16)(GetGValue(topC) << 8);
    v[0].Blue  = (COLOR16)(GetBValue(topC) << 8);
    v[0].Alpha = 0xFF00;
    v[1].x = width; v[1].y = height;
    v[1].Red   = (COLOR16)(GetRValue(botC) << 8);
    v[1].Green = (COLOR16)(GetGValue(botC) << 8);
    v[1].Blue  = (COLOR16)(GetBValue(botC) << 8);
    v[1].Alpha = 0xFF00;
    GRADIENT_RECT gr = { 0, 1 };
    GradientFill(hMem, v, 2, &gr, 1, GRADIENT_FILL_RECT_V);

    /* Subtle technical grid */
    HPEN penGrid = CreatePen(PS_SOLID, 1, gridC);
    HPEN oldPen  = (HPEN)SelectObject(hMem, penGrid);
    int step = 64;
    for (int x = 0; x < width; x += step) {
        MoveToEx(hMem, x, 0, NULL);
        LineTo(hMem, x, height);
    }
    for (int y = 0; y < height; y += step) {
        MoveToEx(hMem, 0, y, NULL);
        LineTo(hMem, width, y);
    }
    SelectObject(hMem, oldPen);
    DeleteObject(penGrid);

    /* Center Emblem Card with Real SnapVM Studio Icon + Branding */
    int cardW = 540, cardH = 190;
    RECT rcCard = { (width - cardW) / 2, (height - cardH) / 2, (width + cardW) / 2, (height + cardH) / 2 };
    Theme_FillRoundRect(hMem, &rcCard, 18, topC, accentC);

    Theme_DrawLogo(hMem, rcCard.left + 28, rcCard.top + 31, 128);

    SetBkMode(hMem, TRANSPARENT);
    HFONT fBig = CreateFontW(-34, 0, 0, 0, FW_BOLD, FALSE, FALSE, FALSE,
        DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY,
        DEFAULT_PITCH | FF_SWISS, L"Segoe UI");
    HFONT fSub = CreateFontW(-18, 0, 0, 0, FW_SEMIBOLD, FALSE, FALSE, FALSE,
        DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY,
        DEFAULT_PITCH | FF_SWISS, L"Segoe UI");
    HFONT fTag = CreateFontW(-15, 0, 0, 0, FW_NORMAL, FALSE, FALSE, FALSE,
        DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY,
        DEFAULT_PITCH | FF_SWISS, L"Segoe UI");

    HFONT oldF = (HFONT)SelectObject(hMem, fBig);
    SetTextColor(hMem, RGB(242, 248, 255));
    RECT r1 = { rcCard.left + 174, rcCard.top + 38, rcCard.right - 20, rcCard.top + 84 };
    DrawTextW(hMem, L"SnapVM Studio", -1, &r1, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

    SelectObject(hMem, fSub);
    SetTextColor(hMem, accentC);
    RECT r2 = { rcCard.left + 174, rcCard.top + 88, rcCard.right - 20, rcCard.top + 118 };
    DrawTextW(hMem, STUDIO_BRAND_CREATOR, -1, &r2, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

    SelectObject(hMem, fTag);
    SetTextColor(hMem, RGB(176, 198, 224));
    wchar_t meta[128];
    _snwprintf(meta, 127, L"%dx%d  \x2022  %s  \x2022  VMVGA Accelerated", width, height, g_app.guest.osLabel);
    RECT r3 = { rcCard.left + 174, rcCard.top + 124, rcCard.right - 20, rcCard.top + 154 };
    DrawTextW(hMem, meta, -1, &r3, DT_LEFT | DT_SINGLELINE | DT_VCENTER);

    SelectObject(hMem, oldF);
    DeleteObject(fBig);
    DeleteObject(fSub);
    DeleteObject(fTag);
    SelectObject(hMem, oldBmp);

    /* Save 24-bit BMP */
    wchar_t folder[MAX_PATH] = {0};
    if (FAILED(SHGetFolderPathW(NULL, CSIDL_LOCAL_APPDATA, NULL, 0, folder))) {
        GetTempPathW(MAX_PATH, folder);
    }
    wchar_t appDir[MAX_PATH], bmpPath[MAX_PATH];
    _snwprintf(appDir, MAX_PATH - 1, L"%s\\SnapVMStudio", folder);
    CreateDirectoryW(appDir, NULL);
    _snwprintf(bmpPath, MAX_PATH - 1, L"%s\\SnapVM_Wallpaper.bmp", appDir);

    DWORD stride = (DWORD)(((width * 3) + 3) & ~3);
    DWORD imgBytes = stride * (DWORD)height;
    BITMAPFILEHEADER bfh;
    memset(&bfh, 0, sizeof(bfh));
    bfh.bfType    = 0x4D42;
    bfh.bfOffBits = sizeof(BITMAPFILEHEADER) + sizeof(BITMAPINFOHEADER);
    bfh.bfSize    = bfh.bfOffBits + imgBytes;

    bool saved = false;
    HANDLE hf = CreateFileW(bmpPath, GENERIC_WRITE, 0, NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
    if (hf != INVALID_HANDLE_VALUE) {
        DWORD wr = 0;
        WriteFile(hf, &bfh, sizeof(bfh), &wr, NULL);
        WriteFile(hf, &bmi.bmiHeader, sizeof(bmi.bmiHeader), &wr, NULL);
        WriteFile(hf, bits, imgBytes, &wr, NULL);
        CloseHandle(hf);
        saved = true;
    }

    DeleteObject(hBmp);
    DeleteDC(hMem);
    ReleaseDC(NULL, hScr);

    if (!saved) return false;
    if (outPath && outPathCap > 0) {
        wcsncpy(outPath, bmpPath, outPathCap - 1);
        outPath[outPathCap - 1] = 0;
    }
    SystemParametersInfoW(SPI_SETDESKWALLPAPER, 0, bmpPath, SPIF_UPDATEINIFILE | SPIF_SENDCHANGE);
    return true;
}
