#include "studio_common.h"

static ULONGLONG FileTimeToU64(const FILETIME *ft) {
    return (((ULONGLONG)ft->dwHighDateTime) << 32) | (ULONGLONG)ft->dwLowDateTime;
}

static ULONGLONG g_prevIdle = 0, g_prevKernel = 0, g_prevUser = 0;

static bool CheckIsAdmin(void) {
    BOOL isAdmin = FALSE;
    SID_IDENTIFIER_AUTHORITY ntAuth = SECURITY_NT_AUTHORITY;
    PSID adminGroup = NULL;
    if (AllocateAndInitializeSid(&ntAuth, 2, SECURITY_BUILTIN_DOMAIN_RID,
                                 DOMAIN_ALIAS_RID_ADMINS, 0, 0, 0, 0, 0, 0, &adminGroup)) {
        CheckTokenMembership(NULL, adminGroup, &isAdmin);
        FreeSid(adminGroup);
    }
    return isAdmin ? true : false;
}

static bool CheckIs64BitOs(void) {
#if defined(_WIN64)
    return true;
#else
    BOOL wow64 = FALSE;
    HMODULE hK = GetModuleHandleW(L"kernel32.dll");
    if (hK) {
        typedef BOOL (WINAPI *PFN_IsWow64Process)(HANDLE, PBOOL);
        FARPROC fp = GetProcAddress(hK, "IsWow64Process");
        if (fp) {
            PFN_IsWow64Process fn = NULL;
            memcpy(&fn, &fp, sizeof(fn));
            fn(GetCurrentProcess(), &wow64);
        }
    }
    return wow64 ? true : false;
#endif
}

bool Drv_FindSnapDriversIso(wchar_t *outDrive, size_t cap) {
    if (!outDrive || cap < 4) return false;
    outDrive[0] = 0;
    DWORD mask = GetLogicalDrives();
    for (int i = 0; i < 26; i++) {
        if (!(mask & (1u << i))) continue;
        wchar_t root[8] = { (wchar_t)(L'A' + i), L':', L'\\', 0 };
        UINT dt = GetDriveTypeW(root);
        if (dt != DRIVE_CDROM && dt != DRIVE_FIXED && dt != DRIVE_REMOVABLE) continue;
        wchar_t probe[MAX_PATH];
        _snwprintf(probe, MAX_PATH - 1, L"%sSTART_HERE.CMD", root);
        if (GetFileAttributesW(probe) != INVALID_FILE_ATTRIBUTES) {
            wcsncpy(outDrive, root, cap - 1);
            outDrive[cap - 1] = 0;
            return true;
        }
        _snwprintf(probe, MAX_PATH - 1, L"%sAERO\\SETUP_AERO.CMD", root);
        if (GetFileAttributesW(probe) != INVALID_FILE_ATTRIBUTES) {
            wcsncpy(outDrive, root, cap - 1);
            outDrive[cap - 1] = 0;
            return true;
        }
    }
    return false;
}

bool Drv_FindAeroToolsIso(wchar_t *outDrive, size_t cap) {
    if (!outDrive || cap < 4) return false;
    outDrive[0] = 0;
    DWORD mask = GetLogicalDrives();
    for (int i = 0; i < 26; i++) {
        if (!(mask & (1u << i))) continue;
        wchar_t root[8] = { (wchar_t)(L'A' + i), L':', L'\\', 0 };
        if (GetDriveTypeW(root) != DRIVE_CDROM) continue;
        wchar_t probe[MAX_PATH];
        _snwprintf(probe, MAX_PATH - 1, L"%sDISPLAY\\ADD_ULTRAWIDE_WIN7.CMD", root);
        if (GetFileAttributesW(probe) != INVALID_FILE_ATTRIBUTES) {
            wcsncpy(outDrive, root, cap - 1);
            outDrive[cap - 1] = 0;
            return true;
        }
        _snwprintf(probe, MAX_PATH - 1, L"%sSnapVMStudio.exe", root);
        if (GetFileAttributesW(probe) != INVALID_FILE_ATTRIBUTES) {
            wcsncpy(outDrive, root, cap - 1);
            outDrive[cap - 1] = 0;
            return true;
        }
    }
    return false;
}

void Drv_DetectGuestInfo(GuestInfo *info) {
    if (!info) return;
    memset(info, 0, sizeof(*info));

    /* True OS version via ntdll!RtlGetVersion (bypasses manifest version lie) */
    HMODULE hNt = GetModuleHandleW(L"ntdll.dll");
    if (hNt) {
        typedef LONG (WINAPI *PFN_RtlGetVersion)(PRTL_OSVERSIONINFOW);
        FARPROC fp = GetProcAddress(hNt, "RtlGetVersion");
        if (fp) {
            PFN_RtlGetVersion fn = NULL;
            memcpy(&fn, &fp, sizeof(fn));
            RTL_OSVERSIONINFOW vi;
            memset(&vi, 0, sizeof(vi));
            vi.dwOSVersionInfoSize = sizeof(vi);
            if (fn(&vi) == 0) {
                info->osMajor = vi.dwMajorVersion;
                info->osMinor = vi.dwMinorVersion;
                info->osBuild = vi.dwBuildNumber;
            }
        }
    }
    info->is64BitOs = CheckIs64BitOs();
    info->isAdmin   = CheckIsAdmin();

    const wchar_t *osName = L"Windows";
    if (info->osMajor == 5 && info->osMinor == 1) osName = L"Windows XP";
    else if (info->osMajor == 5 && info->osMinor == 2) osName = L"Windows XP x64";
    else if (info->osMajor == 6 && info->osMinor == 0) osName = L"Windows Vista";
    else if (info->osMajor == 6 && info->osMinor == 1) osName = L"Windows 7";
    else if (info->osMajor == 6 && info->osMinor == 2) osName = L"Windows 8";
    else if (info->osMajor == 6 && info->osMinor == 3) osName = L"Windows 8.1";
    else if (info->osMajor >= 10 && info->osBuild >= 22000) osName = L"Windows 11";
    else if (info->osMajor >= 10) osName = L"Windows 10";

    _snwprintf(info->osLabel, 127, L"%s %s (Build %lu)", osName, info->is64BitOs ? L"x64" : L"x86",
               (unsigned long)info->osBuild);

    SYSTEM_INFO si;
    GetSystemInfo(&si);
    info->cpuCores = si.dwNumberOfProcessors;

    HKEY hkCpu = NULL;
    if (RegOpenKeyExW(HKEY_LOCAL_MACHINE, L"HARDWARE\\DESCRIPTION\\System\\CentralProcessor\\0", 0, KEY_READ, &hkCpu) == ERROR_SUCCESS) {
        DWORD sz = sizeof(info->cpuBrand) - 2;
        RegQueryValueExW(hkCpu, L"ProcessorNameString", NULL, NULL, (LPBYTE)info->cpuBrand, &sz);
        RegCloseKey(hkCpu);
    }
    if (!info->cpuBrand[0]) wcsncpy(info->cpuBrand, L"SnapVM Virtual CPU", 95);

    DISPLAY_DEVICEW dd;
    memset(&dd, 0, sizeof(dd));
    dd.cb = sizeof(dd);
    if (EnumDisplayDevicesW(NULL, 0, &dd, 0)) {
        wcsncpy(info->gpuAdapter, dd.DeviceString, 127);
    }
    DEVMODEW dm;
    memset(&dm, 0, sizeof(dm));
    dm.dmSize = sizeof(dm);
    if (EnumDisplaySettingsW(NULL, ENUM_CURRENT_SETTINGS, &dm)) {
        info->screenW  = (int)dm.dmPelsWidth;
        info->screenH  = (int)dm.dmPelsHeight;
        info->screenHz = (int)dm.dmDisplayFrequency;
    }

    /* Check Aero / DWM composition dynamically */
    HMODULE hDwm = LoadLibraryW(L"dwmapi.dll");
    if (hDwm) {
        typedef HRESULT (WINAPI *PFN_DwmIsCompositionEnabled)(BOOL *);
        FARPROC fp = GetProcAddress(hDwm, "DwmIsCompositionEnabled");
        if (fp) {
            PFN_DwmIsCompositionEnabled fn = NULL;
            memcpy(&fn, &fp, sizeof(fn));
            BOOL en = FALSE;
            if (SUCCEEDED(fn(&en))) info->aeroDwmActive = en ? true : false;
        }
        FreeLibrary(hDwm);
    }

    Drv_FindSnapDriversIso(info->isoDrive, 8);
    Drv_FindAeroToolsIso(info->aeroIsoDrive, 8);
    Drv_SampleCpuRam(info);
}

void Drv_SampleCpuRam(GuestInfo *info) {
    if (!info) return;
    MEMORYSTATUSEX ms;
    ms.dwLength = sizeof(ms);
    if (GlobalMemoryStatusEx(&ms)) {
        info->ramTotalMb  = (DWORD)(ms.ullTotalPhys / (1024ULL * 1024ULL));
        info->ramAvailMb  = (DWORD)(ms.ullAvailPhys / (1024ULL * 1024ULL));
        info->ramUsagePct = (int)ms.dwMemoryLoad;
    }

    FILETIME ftIdle, ftKern, ftUser;
    if (GetSystemTimes(&ftIdle, &ftKern, &ftUser)) {
        ULONGLONG idle = FileTimeToU64(&ftIdle);
        ULONGLONG kern = FileTimeToU64(&ftKern);
        ULONGLONG user = FileTimeToU64(&ftUser);
        if (g_prevKernel != 0 || g_prevUser != 0) {
            ULONGLONG dIdle = idle - g_prevIdle;
            ULONGLONG dTot  = (kern - g_prevKernel) + (user - g_prevUser);
            if (dTot > 0) {
                int pct = (int)(((dTot - dIdle) * 100ULL) / dTot);
                if (pct < 0) pct = 0;
                if (pct > 100) pct = 100;
                info->cpuUsagePct = pct;
            }
        }
        g_prevIdle   = idle;
        g_prevKernel = kern;
        g_prevUser   = user;
    }

    DEVMODEW dm;
    memset(&dm, 0, sizeof(dm));
    dm.dmSize = sizeof(dm);
    if (EnumDisplaySettingsW(NULL, ENUM_CURRENT_SETTINGS, &dm)) {
        info->screenW  = (int)dm.dmPelsWidth;
        info->screenH  = (int)dm.dmPelsHeight;
        info->screenHz = (int)dm.dmDisplayFrequency;
    }
}

bool Drv_InstallOemBranding(wchar_t *logOut, size_t logCap) {
    wchar_t sysDir[MAX_PATH] = {0};
    GetSystemDirectoryW(sysDir, MAX_PATH);
    wchar_t oobeDir[MAX_PATH], infoDir[MAX_PATH], bmpDest[MAX_PATH];
    _snwprintf(oobeDir, MAX_PATH - 1, L"%s\\oobe", sysDir);
    _snwprintf(infoDir, MAX_PATH - 1, L"%s\\oobe\\info", sysDir);
    _snwprintf(bmpDest, MAX_PATH - 1, L"%s\\oobe\\info\\SnapVM_OEM.bmp", sysDir);
    CreateDirectoryW(oobeDir, NULL);
    CreateDirectoryW(infoDir, NULL);

    /* Extract embedded IDB_SNAPVM_OEM BMP resource to oobe\info\SnapVM_OEM.bmp */
    HRSRC hr = FindResourceW(g_app.hInst, MAKEINTRESOURCEW(IDB_SNAPVM_OEM), RT_BITMAP);
    if (hr) {
        HGLOBAL hg = LoadResource(g_app.hInst, hr);
        DWORD sz = SizeofResource(g_app.hInst, hr);
        const void *ptr = hg ? LockResource(hg) : NULL;
        if (ptr && sz > sizeof(BITMAPINFOHEADER)) {
            BITMAPFILEHEADER bfh;
            memset(&bfh, 0, sizeof(bfh));
            bfh.bfType    = 0x4D42;
            bfh.bfOffBits = sizeof(BITMAPFILEHEADER) + sizeof(BITMAPINFOHEADER);
            bfh.bfSize    = sizeof(BITMAPFILEHEADER) + sz;
            HANDLE hf = CreateFileW(bmpDest, GENERIC_WRITE, 0, NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
            if (hf != INVALID_HANDLE_VALUE) {
                DWORD wr = 0;
                WriteFile(hf, &bfh, sizeof(bfh), &wr, NULL);
                WriteFile(hf, ptr, sz, &wr, NULL);
                CloseHandle(hf);
            }
        }
    }

    HKEY hk = NULL;
    LONG rc = RegCreateKeyExW(HKEY_LOCAL_MACHINE,
        L"SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\OEMInformation",
        0, NULL, 0, KEY_SET_VALUE | KEY_WOW64_64KEY, NULL, &hk, NULL);
    if (rc != ERROR_SUCCESS) {
        rc = RegCreateKeyExW(HKEY_LOCAL_MACHINE,
            L"SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\OEMInformation",
            0, NULL, 0, KEY_SET_VALUE, NULL, &hk, NULL);
    }
    if (rc != ERROR_SUCCESS) {
        if (logOut) wcsncpy(logOut, L"OEM Branding requires Administrator privileges.", logCap - 1);
        return false;
    }

    const wchar_t *mfg   = L"Rural ERides";
    const wchar_t *model = L"SnapVM Studio Virtual Workstation";
    const wchar_t *hours = L"Created by Bradley Callison \x2022 Rural ERides";
    const wchar_t *url   = L"https://ruralerides.com";
    RegSetValueExW(hk, L"Manufacturer", 0, REG_SZ, (const BYTE *)mfg, (DWORD)((wcslen(mfg) + 1) * sizeof(wchar_t)));
    RegSetValueExW(hk, L"Model", 0, REG_SZ, (const BYTE *)model, (DWORD)((wcslen(model) + 1) * sizeof(wchar_t)));
    RegSetValueExW(hk, L"SupportHours", 0, REG_SZ, (const BYTE *)hours, (DWORD)((wcslen(hours) + 1) * sizeof(wchar_t)));
    RegSetValueExW(hk, L"SupportURL", 0, REG_SZ, (const BYTE *)url, (DWORD)((wcslen(url) + 1) * sizeof(wchar_t)));
    RegSetValueExW(hk, L"Logo", 0, REG_SZ, (const BYTE *)bmpDest, (DWORD)((wcslen(bmpDest) + 1) * sizeof(wchar_t)));
    RegCloseKey(hk);

    if (logOut) {
        _snwprintf(logOut, logCap - 1, L"Installed Rural ERides / Bradley Callison OEM branding + logo (%s).", bmpDest);
    }
    return true;
}

static bool CreateShellShortcut(const wchar_t *lnkPath, const wchar_t *targetExe,
                                const wchar_t *args, const wchar_t *desc) {
    IShellLinkW *psl = NULL;
    HRESULT hr = CoCreateInstance(&CLSID_ShellLink, NULL, CLSCTX_INPROC_SERVER, &IID_IShellLinkW, (void **)&psl);
    if (FAILED(hr) || !psl) return false;
    psl->lpVtbl->SetPath(psl, targetExe);
    if (args && args[0]) psl->lpVtbl->SetArguments(psl, args);
    psl->lpVtbl->SetDescription(psl, desc);
    psl->lpVtbl->SetIconLocation(psl, targetExe, 0);

    IPersistFile *ppf = NULL;
    hr = psl->lpVtbl->QueryInterface(psl, &IID_IPersistFile, (void **)&ppf);
    bool ok = false;
    if (SUCCEEDED(hr) && ppf) {
        ok = SUCCEEDED(ppf->lpVtbl->Save(ppf, lnkPath, TRUE));
        ppf->lpVtbl->Release(ppf);
    }
    psl->lpVtbl->Release(psl);
    return ok;
}

bool Drv_InstallShortcutsAndSendTo(wchar_t *logOut, size_t logCap) {
    wchar_t exePath[MAX_PATH] = {0};
    GetModuleFileNameW(NULL, exePath, MAX_PATH);

    wchar_t dir[MAX_PATH] = {0};
    wchar_t lnk[MAX_PATH] = {0};
    int made = 0;

    if (SUCCEEDED(SHGetFolderPathW(NULL, CSIDL_DESKTOPDIRECTORY, NULL, 0, dir))) {
        _snwprintf(lnk, MAX_PATH - 1, L"%s\\SnapVM Guest Studio.lnk", dir);
        if (CreateShellShortcut(lnk, exePath, L"", STUDIO_BRAND_CREATOR)) made++;
    }
    if (SUCCEEDED(SHGetFolderPathW(NULL, CSIDL_PROGRAMS, NULL, 0, dir))) {
        _snwprintf(lnk, MAX_PATH - 1, L"%s\\SnapVM Guest Studio.lnk", dir);
        if (CreateShellShortcut(lnk, exePath, L"", STUDIO_BRAND_CREATOR)) made++;
    }
    if (SUCCEEDED(SHGetFolderPathW(NULL, CSIDL_SENDTO, NULL, 0, dir))) {
        _snwprintf(lnk, MAX_PATH - 1, L"%s\\Send to Android (SnapVM).lnk", dir);
        if (CreateShellShortcut(lnk, exePath, L"--upload", L"Send file directly to Android Host Share")) made++;
    }
    if (logOut) {
        _snwprintf(logOut, logCap - 1, L"Created %d shortcuts (Desktop, Start Menu, Send-To Android).", made);
    }
    return made > 0;
}

bool Drv_RunIsoScript(const wchar_t *driveRoot, const wchar_t *relScript, bool elevate, wchar_t *logOut, size_t logCap) {
    if (!driveRoot || !driveRoot[0]) {
        if (logOut) wcsncpy(logOut, L"SnapDrivers / AeroTools CD-ROM not found.", logCap - 1);
        return false;
    }
    wchar_t full[MAX_PATH];
    _snwprintf(full, MAX_PATH - 1, L"%s%s", driveRoot, relScript);
    if (GetFileAttributesW(full) == INVALID_FILE_ATTRIBUTES) {
        if (logOut) _snwprintf(logOut, logCap - 1, L"Script not found: %s", full);
        return false;
    }
    wchar_t args[MAX_PATH + 32];
    _snwprintf(args, MAX_PATH + 31, L"/c \"%s\"", full);
    HINSTANCE r = ShellExecuteW(g_app.hwndMain, elevate ? L"runas" : L"open", L"cmd.exe", args, driveRoot, SW_SHOWNORMAL);
    bool ok = ((INT_PTR)r > 32);
    if (logOut) _snwprintf(logOut, logCap - 1, ok ? L"Launched %s" : L"Failed to launch %s", full);
    return ok;
}

bool Drv_RunPnputilOnDir(const wchar_t *dirPath, wchar_t *logOut, size_t logCap) {
    wchar_t params[MAX_PATH + 64];
    _snwprintf(params, MAX_PATH + 63, L"/c pnputil -i -a \"%s\\*.inf\"", dirPath);
    HINSTANCE r = ShellExecuteW(g_app.hwndMain, L"runas", L"cmd.exe", params, NULL, SW_SHOWNORMAL);
    bool ok = ((INT_PTR)r > 32);
    if (logOut) _snwprintf(logOut, logCap - 1, ok ? L"Invoked pnputil on %s" : L"pnputil launch failed", dirPath);
    return ok;
}

bool Drv_CaptureScreenToBmp(const wchar_t *bmpPath) {
    int w = GetSystemMetrics(SM_CXSCREEN);
    int h = GetSystemMetrics(SM_CYSCREEN);
    if (w <= 0 || h <= 0) return false;

    HDC hScr = GetDC(NULL);
    HDC hMem = CreateCompatibleDC(hScr);
    BITMAPINFO bmi;
    memset(&bmi, 0, sizeof(bmi));
    bmi.bmiHeader.biSize        = sizeof(BITMAPINFOHEADER);
    bmi.bmiHeader.biWidth       = w;
    bmi.bmiHeader.biHeight      = h;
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

    HBITMAP old = (HBITMAP)SelectObject(hMem, hBmp);
    BitBlt(hMem, 0, 0, w, h, hScr, 0, 0, SRCCOPY);
    SelectObject(hMem, old);

    DWORD stride = (DWORD)(((w * 3) + 3) & ~3);
    DWORD imgBytes = stride * (DWORD)h;
    BITMAPFILEHEADER bfh;
    memset(&bfh, 0, sizeof(bfh));
    bfh.bfType    = 0x4D42;
    bfh.bfOffBits = sizeof(BITMAPFILEHEADER) + sizeof(BITMAPINFOHEADER);
    bfh.bfSize    = bfh.bfOffBits + imgBytes;

    HANDLE hf = CreateFileW(bmpPath, GENERIC_WRITE, 0, NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
    bool ok = false;
    if (hf != INVALID_HANDLE_VALUE) {
        DWORD wr = 0;
        WriteFile(hf, &bfh, sizeof(bfh), &wr, NULL);
        WriteFile(hf, &bmi.bmiHeader, sizeof(bmi.bmiHeader), &wr, NULL);
        WriteFile(hf, bits, imgBytes, &wr, NULL);
        CloseHandle(hf);
        ok = true;
    }

    DeleteObject(hBmp);
    DeleteDC(hMem);
    ReleaseDC(NULL, hScr);
    return ok;
}

bool Drv_ApplyCustomResolution(int width, int height, int hz, wchar_t *logOut, size_t logCap) {
    if (width < 640 || height < 480) {
        if (logOut) wcsncpy(logOut, L"Resolution must be at least 640x480.", logCap - 1);
        return false;
    }
    DEVMODEW dm;
    memset(&dm, 0, sizeof(dm));
    dm.dmSize = sizeof(dm);
    if (!EnumDisplaySettingsW(NULL, ENUM_CURRENT_SETTINGS, &dm)) {
        if (logOut) wcsncpy(logOut, L"EnumDisplaySettingsW failed.", logCap - 1);
        return false;
    }
    dm.dmPelsWidth  = (DWORD)width;
    dm.dmPelsHeight = (DWORD)height;
    dm.dmFields     = DM_PELSWIDTH | DM_PELSHEIGHT;
    if (hz >= 50 && hz <= 240) {
        dm.dmDisplayFrequency = (DWORD)hz;
        dm.dmFields |= DM_DISPLAYFREQUENCY;
    }

    LONG res = ChangeDisplaySettingsExW(NULL, &dm, NULL, CDS_UPDATEREGISTRY, NULL);
    if (res == DISP_CHANGE_SUCCESSFUL) {
        if (logOut) _snwprintf(logOut, logCap - 1, L"Applied %dx%d @ %dHz immediately.", width, height, hz > 0 ? hz : 60);
        return true;
    }

    /* Fallback: invoke bundled snapvm_res.exe from ISO or same folder if mode needs VMVGA registry registration */
    wchar_t exeDir[MAX_PATH] = {0}, toolPath[MAX_PATH] = {0};
    GetModuleFileNameW(NULL, exeDir, MAX_PATH);
    wchar_t *sl = wcsrchr(exeDir, L'\\');
    if (sl) sl[1] = 0;
    _snwprintf(toolPath, MAX_PATH - 1, L"%ssnapvm_res.exe", exeDir);
    if (GetFileAttributesW(toolPath) == INVALID_FILE_ATTRIBUTES && g_app.guest.aeroIsoDrive[0]) {
        _snwprintf(toolPath, MAX_PATH - 1, L"%sDISPLAY\\snapvm_res.exe", g_app.guest.aeroIsoDrive);
    }
    if (GetFileAttributesW(toolPath) != INVALID_FILE_ATTRIBUTES) {
        wchar_t args[128];
        _snwprintf(args, 127, L"--set %dx%d --hz %d", width, height, hz > 0 ? hz : 60);
        HINSTANCE r = ShellExecuteW(g_app.hwndMain, L"runas", toolPath, args, NULL, SW_SHOWNORMAL);
        if ((INT_PTR)r > 32) {
            if (logOut) _snwprintf(logOut, logCap - 1, L"Invoked snapvm_res.exe for %dx%d @ %dHz.", width, height, hz > 0 ? hz : 60);
            return true;
        }
    }

    if (logOut) _snwprintf(logOut, logCap - 1, L"ChangeDisplaySettingsExW returned %ld (register mode via VMVGA tool).", (long)res);
    return false;
}

bool Drv_AutoFitToAndroidViewport(wchar_t *logOut, size_t logCap) {
    EnterCriticalSection(&g_app.lock);
    int vpW = g_app.host.viewportW;
    int vpH = g_app.host.viewportH;
    int hz  = g_app.host.targetRefreshHz;
    LeaveCriticalSection(&g_app.lock);

    if (vpW < 640 || vpH < 480) {
        if (logOut) wcsncpy(logOut, L"Android viewport size unavailable (check relay connection).", logCap - 1);
        return false;
    }
    /* Round to even dimensions for VMVGA / DWM alignment */
    int targetW = (vpW / 2) * 2;
    int targetH = (vpH / 2) * 2;
    if (targetW > 2560) {
        targetH = (targetH * 2560) / targetW;
        targetW = 2560;
        targetH = (targetH / 2) * 2;
    }
    return Drv_ApplyCustomResolution(targetW, targetH, hz > 0 ? hz : 60, logOut, logCap);
}
