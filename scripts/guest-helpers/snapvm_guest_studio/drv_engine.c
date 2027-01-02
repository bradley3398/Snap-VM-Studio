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

bool Drv_CreateDesktopShortcut(const wchar_t *name, const wchar_t *targetExe,
                               const wchar_t *args, const wchar_t *desc) {
    if (!name || !name[0] || !targetExe || !targetExe[0]) return false;
    wchar_t dir[MAX_PATH] = {0};
    wchar_t lnk[MAX_PATH] = {0};
    if (FAILED(SHGetFolderPathW(NULL, CSIDL_DESKTOPDIRECTORY, NULL, 0, dir))) {
        return false;
    }
    _snwprintf(lnk, MAX_PATH - 1, L"%s\\%s.lnk", dir, name);
    lnk[MAX_PATH - 1] = 0;
    return CreateShellShortcut(lnk, targetExe, args ? args : L"", desc ? desc : STUDIO_BRAND_CREATOR);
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
    if (g_app.guest.osMajor >= 10) {
        _snwprintf(params, MAX_PATH + 63, L"/c pnputil /add-driver \"%s\\*.inf\" /install", dirPath);
    } else {
        _snwprintf(params, MAX_PATH + 63, L"/c pnputil -i -a \"%s\\*.inf\"", dirPath);
    }
    HINSTANCE r = ShellExecuteW(g_app.hwndMain, L"runas", L"cmd.exe", params, NULL, SW_HIDE);
    bool ok = ((INT_PTR)r > 32);
    if (logOut) _snwprintf(logOut, logCap - 1, ok ? L"Invoked pnputil on %s" : L"pnputil launch failed", dirPath);
    return ok;
}

static void AppendLogLineW(wchar_t *buf, size_t cap, const wchar_t *line) {
    if (!buf || cap == 0 || !line || !line[0]) return;
    size_t cur = wcslen(buf);
    size_t add = wcslen(line);
    if (cur + add + 3 < cap) {
        wcscat(buf, line);
        wcscat(buf, L"\r\n");
    }
}

static void InstallInfsRecursive(const wchar_t *dir, int depth, int *outInstalled, int *outFailed) {
    if (depth > 5 || !dir || !dir[0]) return;
    wchar_t pat[MAX_PATH];
    _snwprintf(pat, MAX_PATH - 1, L"%s\\*", dir);
    pat[MAX_PATH - 1] = 0;

    WIN32_FIND_DATAW fd;
    HANDLE hf = FindFirstFileW(pat, &fd);
    if (hf == INVALID_HANDLE_VALUE) return;
    do {
        if (wcscmp(fd.cFileName, L".") == 0 || wcscmp(fd.cFileName, L"..") == 0) continue;
        wchar_t full[MAX_PATH];
        _snwprintf(full, MAX_PATH - 1, L"%s\\%s", dir, fd.cFileName);
        full[MAX_PATH - 1] = 0;
        if (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) {
            InstallInfsRecursive(full, depth + 1, outInstalled, outFailed);
        } else {
            size_t len = wcslen(fd.cFileName);
            if (len > 4 && _wcsicmp(fd.cFileName + len - 4, L".inf") == 0) {
                wchar_t destInf[MAX_PATH] = {0};
                if (SetupCopyOEMInfW(full, dir, SPOST_PATH, 0, destInf, MAX_PATH, NULL, NULL)) {
                    if (outInstalled) (*outInstalled)++;
                } else {
                    if (outFailed) (*outFailed)++;
                }
            }
        }
    } while (FindNextFileW(hf, &fd));
    FindClose(hf);
}

bool Drv_OpenDeviceManager(void) {
    HINSTANCE r = ShellExecuteW(g_app.hwndMain, L"open", L"devmgmt.msc", NULL, NULL, SW_SHOWNORMAL);
    return ((INT_PTR)r > 32);
}

static bool RunProcessWait(wchar_t *cmdLine, DWORD timeoutMs, DWORD *outExitCode) {
    STARTUPINFOW si;
    PROCESS_INFORMATION pi;
    memset(&si, 0, sizeof(si));
    memset(&pi, 0, sizeof(pi));
    si.cb = sizeof(si);
    si.dwFlags = STARTF_USESHOWWINDOW;
    si.wShowWindow = SW_HIDE;
    if (!CreateProcessW(NULL, cmdLine, NULL, NULL, FALSE, CREATE_NO_WINDOW, NULL, NULL, &si, &pi)) {
        return false;
    }
    DWORD waitRes = WaitForSingleObject(pi.hProcess, timeoutMs);
    DWORD exitCode = 1;
    if (waitRes == WAIT_OBJECT_0) {
        GetExitCodeProcess(pi.hProcess, &exitCode);
    } else {
        TerminateProcess(pi.hProcess, 1);
    }
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
    if (outExitCode) *outExitCode = exitCode;
    return (waitRes == WAIT_OBJECT_0 && exitCode == 0);
}

static bool FileExistsW(const wchar_t *path) {
    DWORD attr = GetFileAttributesW(path);
    return (attr != INVALID_FILE_ATTRIBUTES && (attr & FILE_ATTRIBUTE_DIRECTORY) == 0);
}

static bool DirExistsW(const wchar_t *path) {
    DWORD attr = GetFileAttributesW(path);
    return (attr != INVALID_FILE_ATTRIBUTES && (attr & FILE_ATTRIBUTE_DIRECTORY) != 0);
}

static void EnsureDirTreeW(const wchar_t *path) {
    if (!path || !path[0]) return;
    wchar_t tmp[MAX_PATH];
    wcsncpy(tmp, path, MAX_PATH - 1);
    tmp[MAX_PATH - 1] = 0;
    for (wchar_t *p = tmp; *p; p++) {
        if (*p == L'\\' || *p == L'/') {
            if (p > tmp && p[-1] != L':') {
                wchar_t saved = *p;
                *p = 0;
                CreateDirectoryW(tmp, NULL);
                *p = saved;
            }
        }
    }
    CreateDirectoryW(tmp, NULL);
}

bool Drv_ExtractArchiveToDir(const wchar_t *archivePath, const wchar_t *destDir, wchar_t *logOut, size_t logCap) {
    if (!archivePath || !archivePath[0] || !destDir || !destDir[0]) return false;
    EnsureDirTreeW(destDir);

    wchar_t sysDir[MAX_PATH] = {0};
    GetSystemDirectoryW(sysDir, MAX_PATH);
    DWORD ec = 1;

    /* 1. Try built-in Windows 10/11 tar.exe (handles .zip and .iso via libarchive) */
    wchar_t tarExe[MAX_PATH];
    _snwprintf(tarExe, MAX_PATH - 1, L"%s\\tar.exe", sysDir);
    if (FileExistsW(tarExe)) {
        wchar_t cmd[MAX_PATH * 3];
        _snwprintf(cmd, MAX_PATH * 3 - 1, L"\"%s\" -xf \"%s\" -C \"%s\"", tarExe, archivePath, destDir);
        cmd[MAX_PATH * 3 - 1] = 0;
        if (RunProcessWait(cmd, 90000, &ec)) {
            if (logOut) _snwprintf(logOut, logCap - 1, L"Extracted via tar.exe -> %s", destDir);
            return true;
        }
    }

    /* 2. Try installed 7-Zip (handles .7z, .zip, .iso, and self-extracting archives — zero bundled binaries) */
    const wchar_t *sevenZCandidates[2] = {
        L"C:\\Program Files\\7-Zip\\7z.exe",
        L"C:\\Program Files (x86)\\7-Zip\\7z.exe"
    };
    for (int i = 0; i < 2; i++) {
        if (FileExistsW(sevenZCandidates[i])) {
            wchar_t cmd[MAX_PATH * 3];
            _snwprintf(cmd, MAX_PATH * 3 - 1, L"\"%s\" x -y \"-o%s\" \"%s\"",
                       sevenZCandidates[i], destDir, archivePath);
            cmd[MAX_PATH * 3 - 1] = 0;
            if (RunProcessWait(cmd, 90000, &ec)) {
                if (logOut) _snwprintf(logOut, logCap - 1, L"Extracted via 7-Zip -> %s", destDir);
                return true;
            }
        }
    }

    /* 3. Try PowerShell Expand-Archive for .zip on Windows 7/8/10/11 */
    size_t alen = wcslen(archivePath);
    if (alen > 4 && _wcsicmp(archivePath + alen - 4, L".zip") == 0) {
        wchar_t psExe[MAX_PATH];
        _snwprintf(psExe, MAX_PATH - 1, L"%s\\WindowsPowerShell\\v1.0\\powershell.exe", sysDir);
        if (FileExistsW(psExe)) {
            wchar_t cmd[MAX_PATH * 3];
            _snwprintf(cmd, MAX_PATH * 3 - 1,
                L"\"%s\" -NoProfile -ExecutionPolicy Bypass -Command \"Expand-Archive -LiteralPath '%s' -DestinationPath '%s' -Force\"",
                psExe, archivePath, destDir);
            cmd[MAX_PATH * 3 - 1] = 0;
            if (RunProcessWait(cmd, 90000, &ec)) {
                if (logOut) _snwprintf(logOut, logCap - 1, L"Extracted via Expand-Archive -> %s", destDir);
                return true;
            }
        }
    }

    if (logOut) {
        _snwprintf(logOut, logCap - 1,
            L"Could not extract %s automatically (install 7-Zip from Software Store for .7z/.iso on XP/Win7).",
            archivePath);
    }
    return false;
}

bool Drv_StagePackageDrivers(const char *pkgId, const wchar_t *archivePath, const wchar_t *osSubHint,
                             wchar_t *outDir, size_t outDirCap, wchar_t *logOut, size_t logCap) {
    if (!pkgId || !pkgId[0] || !archivePath || !archivePath[0]) return false;
    wchar_t wPkg[80] = {0};
    Utf8ToWide(pkgId, wPkg, 80);

    wchar_t baseDir[MAX_PATH];
    _snwprintf(baseDir, MAX_PATH - 1, L"C:\\SnapVM_Drivers\\%s", wPkg);
    baseDir[MAX_PATH - 1] = 0;
    EnsureDirTreeW(baseDir);

    size_t alen = wcslen(archivePath);
    bool isExe = (alen > 4 && _wcsicmp(archivePath + alen - 4, L".exe") == 0);
    bool ok = false;

    if (isExe) {
        /* Copy installer into staging dir and launch elevated for user-approved installation */
        const wchar_t *base = wcsrchr(archivePath, L'\\');
        base = base ? (base + 1) : archivePath;
        wchar_t stagedExe[MAX_PATH];
        _snwprintf(stagedExe, MAX_PATH - 1, L"%s\\%s", baseDir, base);
        CopyFileW(archivePath, stagedExe, FALSE);
        HINSTANCE r = ShellExecuteW(g_app.hwndMain, L"runas", stagedExe, NULL, baseDir, SW_SHOWNORMAL);
        ok = ((INT_PTR)r > 32);
        if (logOut) {
            _snwprintf(logOut, logCap - 1,
                ok ? L"Staged & launched driver installer: %s" : L"Failed to launch driver installer: %s",
                stagedExe);
        }
    } else {
        ok = Drv_ExtractArchiveToDir(archivePath, baseDir, logOut, logCap);
    }

    if (outDir && outDirCap > 0) {
        outDir[0] = 0;
        if (osSubHint && osSubHint[0]) {
            wchar_t sub[MAX_PATH];
            _snwprintf(sub, MAX_PATH - 1, L"%s\\%s", baseDir, osSubHint);
            if (DirExistsW(sub)) {
                wcsncpy(outDir, sub, outDirCap - 1);
                outDir[outDirCap - 1] = 0;
                return ok;
            }
        }
        /* Check standard VMware / VirtIO / QXL OS-matched driver subfolders */
        const wchar_t *candidates[12] = {
            L"w11\\amd64", L"w10\\amd64", L"w8.1\\amd64", L"w7\\amd64",
            L"w7\\x86", L"xp\\x86", L"video_wddm", L"video_xpdm",
            L"NetKVM", L"viostor", L"vioscsi", L"vioserial"
        };
        for (int i = 0; i < 12; i++) {
            wchar_t probe[MAX_PATH];
            _snwprintf(probe, MAX_PATH - 1, L"%s\\%s", baseDir, candidates[i]);
            if (DirExistsW(probe)) {
                wcsncpy(outDir, probe, outDirCap - 1);
                outDir[outDirCap - 1] = 0;
                return ok;
            }
        }
        wcsncpy(outDir, baseDir, outDirCap - 1);
        outDir[outDirCap - 1] = 0;
    }
    return ok;
}

bool Drv_InstallAllInfsInTree(const wchar_t *rootDir, int *outInstalled, int *outFailed, wchar_t *logOut, size_t logCap) {
    if (outInstalled) *outInstalled = 0;
    if (outFailed) *outFailed = 0;
    if (!rootDir || !rootDir[0] || !DirExistsW(rootDir)) {
        if (logOut) _snwprintf(logOut, logCap - 1, L"Driver directory not found: %s", rootDir ? rootDir : L"(null)");
        return false;
    }

    int installed = 0;
    int failed = 0;
    bool pnpOk = false;
    wchar_t sysDir[MAX_PATH] = {0};
    GetSystemDirectoryW(sysDir, MAX_PATH);
    wchar_t pnpExe[MAX_PATH] = {0};
    _snwprintf(pnpExe, MAX_PATH - 1, L"%s\\pnputil.exe", sysDir);

    /* Fast path on Windows 10/11: pnputil /add-driver /subdirs /install */
    if (g_app.guest.osMajor >= 10 && FileExistsW(pnpExe)) {
        wchar_t cmd[MAX_PATH * 2];
        _snwprintf(cmd, MAX_PATH * 2 - 1, L"\"%s\" /add-driver \"%s\\*.inf\" /subdirs /install", pnpExe, rootDir);
        cmd[MAX_PATH * 2 - 1] = 0;
        DWORD ec = 1;
        pnpOk = RunProcessWait(cmd, 120000, &ec);
        if (pnpOk || ec == 259 || ec == 3010) {
            /* 3010 = ERROR_SUCCESS_REBOOT_REQUIRED */
            pnpOk = true;
            installed++;
        }
    }

    /* Always stage OEM INFs via SetupCopyOEMInfW (works XP through Win11 even without pnputil) */
    InstallInfsRecursive(rootDir, 0, &installed, &failed);

    if (outInstalled) *outInstalled = installed;
    if (outFailed) *outFailed = failed;
    if (logOut && logCap > 0) {
        _snwprintf(logOut, logCap - 1,
            L"Installed %d INF package(s) from %s%s (skipped/failed: %d).",
            installed, rootDir, pnpOk ? L" [pnputil /subdirs OK]" : L"", failed);
        logOut[logCap - 1] = 0;
    }
    return (pnpOk || installed > 0);
}

bool Drv_InstallRecommendedRuntimes(void (*progressCb)(int64_t got, int64_t total, void *ctx), void *ctx,
                                    void (*statusCb)(const wchar_t *msg, void *ctx),
                                    wchar_t *logOut, size_t logCap) {
    if (logOut && logCap > 0) logOut[0] = 0;
    CreateDirectoryW(L"C:\\SnapVM_Drivers", NULL);
    CreateDirectoryW(L"C:\\SnapVM_Drivers\\Runtimes", NULL);

    const char *vcPkg = g_app.guest.is64BitOs ? "vcredist_x64" : "vcredist_x86";
    const char *pkgs[2] = { vcPkg, "runtime_directx_jun2010" };
    const wchar_t *labels[2] = {
        g_app.guest.is64BitOs ? L"Visual C++ 2015-2022 Redist (x64)" : L"Visual C++ 2015-2022 Redist (x86)",
        L"DirectX End-User Runtime (June 2010)"
    };

    int okCount = 0;
    for (int i = 0; i < 2; i++) {
        wchar_t msg[256];
        _snwprintf(msg, 255, L"[Runtime %d/2] Downloading %s...", i + 1, labels[i]);
        msg[255] = 0;
        if (statusCb) statusCb(msg, ctx);

        wchar_t wPkg[64] = {0};
        Utf8ToWide(pkgs[i], wPkg, 64);
        wchar_t dest[MAX_PATH];
        _snwprintf(dest, MAX_PATH - 1, L"C:\\SnapVM_Drivers\\Runtimes\\%s.exe", wPkg);
        dest[MAX_PATH - 1] = 0;

        int64_t gotBytes = 0;
        bool shaOk = true;
        char shaHex[80] = {0};
        if (!Relay_DownloadPackageVerified(pkgs[i], dest, progressCb, ctx, &gotBytes, &shaOk, shaHex, sizeof(shaHex))) {
            wchar_t errLine[256];
            _snwprintf(errLine, 255, L"[FAIL] %s: %s",
                labels[i], shaOk ? L"download failed (relay offline?)" : L"SHA-256 mismatch");
            errLine[255] = 0;
            AppendLogLineW(logOut, logCap, errLine);
            continue;
        }

        bool launched = false;
        if (i == 0) {
            HINSTANCE r = ShellExecuteW(g_app.hwndMain, L"runas", dest,
                L"/install /passive /norestart", L"C:\\SnapVM_Drivers\\Runtimes", SW_SHOWNORMAL);
            launched = ((INT_PTR)r > 32);
        } else {
            CreateDirectoryW(L"C:\\SnapVM_Drivers\\Runtimes\\DX_Jun2010", NULL);
            SHELLEXECUTEINFOW sei;
            memset(&sei, 0, sizeof(sei));
            sei.cbSize = sizeof(sei);
            sei.fMask = SEE_MASK_NOCLOSEPROCESS;
            sei.hwnd = g_app.hwndMain;
            sei.lpVerb = L"runas";
            sei.lpFile = dest;
            sei.lpParameters = L"/Q /T:C:\\SnapVM_Drivers\\Runtimes\\DX_Jun2010";
            sei.lpDirectory = L"C:\\SnapVM_Drivers\\Runtimes";
            sei.nShow = SW_SHOWNORMAL;
            if (ShellExecuteExW(&sei)) {
                launched = true;
                if (sei.hProcess) {
                    WaitForSingleObject(sei.hProcess, 60000);
                    CloseHandle(sei.hProcess);
                }
                const wchar_t *dxSetup = L"C:\\SnapVM_Drivers\\Runtimes\\DX_Jun2010\\DXSETUP.exe";
                if (FileExistsW(dxSetup)) {
                    if (statusCb) statusCb(L"[Runtime 2/2] Running DXSETUP.exe /silent...", ctx);
                    HINSTANCE dr = ShellExecuteW(g_app.hwndMain, L"runas", dxSetup,
                        L"/silent", L"C:\\SnapVM_Drivers\\Runtimes\\DX_Jun2010", SW_SHOWNORMAL);
                    launched = ((INT_PTR)dr > 32);
                }
            }
        }
        if (launched) okCount++;
        wchar_t line[256];
        _snwprintf(line, 255, L"[%s] %s (%I64d KB) -> %s",
            launched ? L"OK" : L"WARN", labels[i], (long long)(gotBytes / 1024),
            launched ? (i == 1 ? L"extracted & DXSETUP launched" : L"installer launched") : L"saved, launch manually as Admin");
        line[255] = 0;
        AppendLogLineW(logOut, logCap, line);
    }
    return okCount > 0;
}

bool Drv_EnsureServiceBootStart(const wchar_t *svcName, wchar_t *logOut, size_t logCap) {
    if (!svcName || !svcName[0]) return false;
    bool ok = false;
    SC_HANDLE scm = OpenSCManagerW(NULL, NULL, SC_MANAGER_CONNECT);
    if (scm) {
        SC_HANDLE svc = OpenServiceW(scm, svcName, SERVICE_CHANGE_CONFIG);
        if (svc) {
            if (ChangeServiceConfigW(svc, SERVICE_NO_CHANGE, SERVICE_BOOT_START,
                                     SERVICE_NO_CHANGE, NULL, NULL, NULL, NULL, NULL, NULL, NULL)) {
                ok = true;
                if (logOut) _snwprintf(logOut, logCap - 1, L"Set %s service to SERVICE_BOOT_START (Start=0).", svcName);
            }
            CloseServiceHandle(svc);
        }
        CloseServiceHandle(scm);
    }

    if (!ok) {
        /* Fallback via elevated reg.exe for Start=0 (anti-0x7B boot protection) */
        wchar_t args[MAX_PATH];
        _snwprintf(args, MAX_PATH - 1,
            L"add \"HKLM\\SYSTEM\\CurrentControlSet\\Services\\%s\" /v Start /t REG_DWORD /d 0 /f",
            svcName);
        HINSTANCE r = ShellExecuteW(g_app.hwndMain, L"runas", L"reg.exe", args, NULL, SW_HIDE);
        ok = ((INT_PTR)r > 32);
        if (logOut) {
            _snwprintf(logOut, logCap - 1,
                ok ? L"Requested Start=0 for %s via elevated reg.exe." : L"Failed to update Start=0 for %s.",
                svcName);
        }
    }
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

static bool QueryDwmCompositionActive(bool *outActive) {
    if (!outActive) return false;
    *outActive = false;
    HMODULE hDwm = LoadLibraryW(L"dwmapi.dll");
    if (!hDwm) return false;
    bool queried = false;
    typedef HRESULT (WINAPI *PFN_DwmIsCompositionEnabled)(BOOL *);
    FARPROC fp = GetProcAddress(hDwm, "DwmIsCompositionEnabled");
    if (fp) {
        PFN_DwmIsCompositionEnabled fn = NULL;
        memcpy(&fn, &fp, sizeof(fn));
        BOOL en = FALSE;
        if (SUCCEEDED(fn(&en))) {
            *outActive = en ? true : false;
            queried = true;
        }
    }
    FreeLibrary(hDwm);
    return queried;
}

bool Drv_ToggleAeroDwm(bool *outNowActive, wchar_t *logOut, size_t logCap) {
    if (outNowActive) *outNowActive = g_app.guest.aeroDwmActive;
    if (logOut && logCap > 0) logOut[0] = 0;

    bool dwmActive = false;
    QueryDwmCompositionActive(&dwmActive);

    SC_HANDLE scm = OpenSCManagerW(NULL, NULL, SC_MANAGER_CONNECT);
    if (!scm) {
        if (logOut && logCap > 0) {
            _snwprintf(logOut, logCap - 1, L"Could not open Service Control Manager (error %lu).", (unsigned long)GetLastError());
            logOut[logCap - 1] = 0;
        }
        return false;
    }

    SC_HANDLE svcQuery = OpenServiceW(scm, L"UxSms", SERVICE_QUERY_STATUS);
    if (!svcQuery) {
        DWORD err = GetLastError();
        CloseServiceHandle(scm);
        if (err == ERROR_SERVICE_DOES_NOT_EXIST) {
            if (outNowActive) *outNowActive = dwmActive;
            if (logOut && logCap > 0) {
                wcsncpy(logOut, L"Aero Glass (UxSms) toggle applies to Windows Vista / 7 only; DWM is always on in Windows 8/10/11.", logCap - 1);
                logOut[logCap - 1] = 0;
            }
            return false;
        }
        if (logOut && logCap > 0) {
            _snwprintf(logOut, logCap - 1, L"Could not query UxSms service (error %lu).", (unsigned long)err);
            logOut[logCap - 1] = 0;
        }
        return false;
    }

    SERVICE_STATUS st;
    memset(&st, 0, sizeof(st));
    bool uxRunning = false;
    if (QueryServiceStatus(svcQuery, &st)) {
        uxRunning = (st.dwCurrentState == SERVICE_RUNNING || st.dwCurrentState == SERVICE_START_PENDING);
    }
    CloseServiceHandle(svcQuery);

    bool currentlyActive = uxRunning || dwmActive;
    bool wantEnable = !currentlyActive;
    bool ok = false;
    bool usedUac = false;

    DWORD actionErr = 0;
    DWORD desired = SERVICE_QUERY_STATUS | (wantEnable ? SERVICE_START : SERVICE_STOP);
    SC_HANDLE svcCtrl = OpenServiceW(scm, L"UxSms", desired);
    if (svcCtrl) {
        if (wantEnable) {
            if (StartServiceW(svcCtrl, 0, NULL)) {
                ok = true;
            } else {
                actionErr = GetLastError();
                ok = (actionErr == ERROR_SERVICE_ALREADY_RUNNING);
            }
        } else {
            if (ControlService(svcCtrl, SERVICE_CONTROL_STOP, &st)) {
                ok = true;
            } else {
                actionErr = GetLastError();
                ok = (actionErr == ERROR_SERVICE_NOT_ACTIVE);
            }
        }
        CloseServiceHandle(svcCtrl);
    } else {
        actionErr = GetLastError();
        if (actionErr == ERROR_ACCESS_DENIED) {
            HINSTANCE r = ShellExecuteW(
                g_app.hwndMain,
                L"runas",
                L"sc.exe",
                wantEnable ? L"start UxSms" : L"stop UxSms",
                NULL,
                SW_HIDE
            );
            ok = ((INT_PTR)r > 32);
            if (!ok) actionErr = GetLastError();
            usedUac = true;
        }
    }
    CloseServiceHandle(scm);

    if (ok && !usedUac) {
        /* Brief settle wait so live status updates immediately without blocking UI */
        Sleep(300);
        bool afterDwm = false;
        QueryDwmCompositionActive(&afterDwm);
        dwmActive = afterDwm;
    } else if (ok) {
        dwmActive = wantEnable;
    }

    EnterCriticalSection(&g_app.lock);
    g_app.guest.aeroDwmActive = ok ? (usedUac ? wantEnable : dwmActive) : currentlyActive;
    bool finalActive = g_app.guest.aeroDwmActive;
    LeaveCriticalSection(&g_app.lock);

    if (outNowActive) *outNowActive = finalActive;
    if (logOut && logCap > 0) {
        if (ok) {
            if (usedUac) {
                _snwprintf(logOut, logCap - 1, L"Requested %s via UAC (sc.exe %s UxSms).",
                           wantEnable ? L"Aero Glass" : L"Fast 2D Basic",
                           wantEnable ? L"start" : L"stop");
            } else {
                _snwprintf(logOut, logCap - 1, L"Switched desktop mode to %s.",
                           wantEnable ? L"Aero Glass (UxSms started)" : L"Fast 2D Basic (UxSms stopped for higher TCG FPS)");
            }
        } else {
            _snwprintf(logOut, logCap - 1, L"Failed to toggle UxSms (error %lu). Try running as Administrator.", (unsigned long)actionErr);
        }
        logOut[logCap - 1] = 0;
    }
    return ok;
}

