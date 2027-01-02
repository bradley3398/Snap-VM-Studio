#include "studio_common.h"

static bool IsUhciHardwareOrDesc(const wchar_t *hwid, const wchar_t *desc) {
    if (hwid && hwid[0]) {
        const wchar_t *ids[12] = {
            L"VEN_8086&DEV_7112", L"VEN_8086&DEV_2412", L"VEN_8086&DEV_2422",
            L"VEN_8086&DEV_2442", L"VEN_8086&DEV_2482", L"VEN_8086&DEV_2484",
            L"VEN_8086&DEV_2487", L"VEN_8086&DEV_2934", L"VEN_8086&DEV_2935",
            L"VEN_8086&DEV_2936", L"VEN_8086&DEV_2937", L"VEN_8086&DEV_2938"
        };
        for (int i = 0; i < 12; i++) {
            if (wcsstr(hwid, ids[i])) return true;
        }
    }
    if (desc && desc[0]) {
        if (wcsstr(desc, L"UHCI") || wcsstr(desc, L"Universal Host Controller")) return true;
    }
    return false;
}

static void SuggestInfForHardwareId(const wchar_t *hwid, wchar_t *outRel, size_t outCap) {
    outRel[0] = 0;
    if (!hwid || !hwid[0]) return;
    if (wcsstr(hwid, L"VEN_15AD&DEV_0405")) {
        wcsncpy(outRel, L"AERO\\vm3dmp", outCap - 1);
    } else if (wcsstr(hwid, L"VEN_1B36&DEV_0100")) {
        wcsncpy(outRel, L"QXL\\qxldod", outCap - 1);
    } else if (wcsstr(hwid, L"VEN_1AF4&DEV_1000") || wcsstr(hwid, L"VEN_1AF4&DEV_1041")) {
        wcsncpy(outRel, L"VIRTIO\\NetKVM", outCap - 1);
    } else if (wcsstr(hwid, L"VEN_1AF4&DEV_1001") || wcsstr(hwid, L"VEN_1AF4&DEV_1042")) {
        wcsncpy(outRel, L"VIRTIO\\viostor", outCap - 1);
    } else if (wcsstr(hwid, L"VEN_1AF4&DEV_1003") || wcsstr(hwid, L"VEN_1AF4&DEV_1043")) {
        wcsncpy(outRel, L"VIRTIO\\vioserial", outCap - 1);
    } else if (wcsstr(hwid, L"VEN_1AF4&DEV_1004") || wcsstr(hwid, L"VEN_1AF4&DEV_1048")) {
        wcsncpy(outRel, L"VIRTIO\\vioscsi", outCap - 1);
    } else if (wcsstr(hwid, L"VEN_1AF4&DEV_1005") || wcsstr(hwid, L"VEN_1AF4&DEV_1044")) {
        wcsncpy(outRel, L"VIRTIO\\viorng", outCap - 1);
    } else if (wcsstr(hwid, L"VEN_1AF4&DEV_1002") || wcsstr(hwid, L"VEN_1AF4&DEV_1045")) {
        wcsncpy(outRel, L"VIRTIO\\Balloon", outCap - 1);
    } else if (wcsstr(hwid, L"VEN_1AF4&DEV_1052")) {
        wcsncpy(outRel, L"VIRTIO\\vioinput", outCap - 1);
    } else if (wcsstr(hwid, L"VEN_1AF4")) {
        wcsncpy(outRel, L"VIRTIO", outCap - 1);
    } else if (wcsstr(hwid, L"VEN_8086&DEV_2415")) {
        wcsncpy(outRel, L"AUDIO\\AC97", outCap - 1);
    }
}

bool Pci_ResolveCatalogPkgId(const wchar_t *hwid, const GuestInfo *gi, char *outPkgId, size_t outCap) {
    if (!outPkgId || outCap == 0) return false;
    outPkgId[0] = 0;
    if (!hwid || !hwid[0]) return false;

    DWORD maj = gi ? gi->osMajor : 6;
    DWORD min = gi ? gi->osMinor : 1;
    bool is64 = gi ? gi->is64BitOs : true;
    bool isXp = (maj == 5);
    bool isVistaOr7 = (maj == 6 && (min == 0 || min == 1));

    const char *pkg = NULL;
    if (wcsstr(hwid, L"VEN_15AD&DEV_0405")) {
        if (isXp) {
            pkg = is64 ? "vmware_tools_winxp_x64" : "vmware_tools_winxp_x86";
        } else if (isVistaOr7) {
            pkg = is64 ? "vmware_tools_win7_x64" : "vmware_tools_win7_x86";
        } else {
            pkg = is64 ? "vmware_tools_win10_x64" : "vmware_tools_win7_x86";
        }
    } else if (wcsstr(hwid, L"VEN_1B36&DEV_0100")) {
        pkg = isVistaOr7 ? "drv_spice_guest_tools" : "drv_qxl_wddm_dod";
    } else if (wcsstr(hwid, L"VEN_1AF4&DEV_1000") || wcsstr(hwid, L"VEN_1AF4&DEV_1041") ||
               wcsstr(hwid, L"VEN_1AF4&DEV_1001") || wcsstr(hwid, L"VEN_1AF4&DEV_1042") ||
               wcsstr(hwid, L"VEN_1AF4&DEV_1003") || wcsstr(hwid, L"VEN_1AF4&DEV_1043") ||
               wcsstr(hwid, L"VEN_1AF4&DEV_1004") || wcsstr(hwid, L"VEN_1AF4&DEV_1048") ||
               wcsstr(hwid, L"VEN_1AF4&DEV_1002") || wcsstr(hwid, L"VEN_1AF4&DEV_1045") ||
               wcsstr(hwid, L"VEN_1AF4&DEV_1005") || wcsstr(hwid, L"VEN_1AF4&DEV_1044") ||
               wcsstr(hwid, L"VEN_1AF4&DEV_1052") || wcsstr(hwid, L"VEN_1AF4")) {
        if (isXp) pkg = "virtio_win_xp";
        else if (isVistaOr7) pkg = "virtio_win_0_1_173_9";
        else pkg = "virtio_win_stable_iso";
    }

    if (!pkg) return false;
    strncpy(outPkgId, pkg, outCap - 1);
    outPkgId[outCap - 1] = 0;
    return true;
}

int Pci_ScanAll(PciDeviceEntry *outList, int maxItems, int *outProblemCount) {
    if (outProblemCount) *outProblemCount = 0;
    if (!outList || maxItems <= 0) return 0;

    HDEVINFO hDevInfo = SetupDiGetClassDevsW(NULL, L"PCI", NULL, DIGCF_ALLCLASSES | DIGCF_PRESENT);
    if (hDevInfo == INVALID_HANDLE_VALUE) return 0;

    int count = 0;
    int probs = 0;
    SP_DEVINFO_DATA devData;
    devData.cbSize = sizeof(devData);

    for (DWORD i = 0; count < maxItems && SetupDiEnumDeviceInfo(hDevInfo, i, &devData); i++) {
        PciDeviceEntry *e = &outList[count];
        memset(e, 0, sizeof(*e));

        if (!SetupDiGetDeviceRegistryPropertyW(hDevInfo, &devData, SPDRP_FRIENDLYNAME, NULL,
                                               (PBYTE)e->description, sizeof(e->description) - 2, NULL)) {
            if (!SetupDiGetDeviceRegistryPropertyW(hDevInfo, &devData, SPDRP_DEVICEDESC, NULL,
                                                   (PBYTE)e->description, sizeof(e->description) - 2, NULL)) {
                wcsncpy(e->description, L"Unknown PCI Device", 127);
            }
        }
        SetupDiGetDeviceRegistryPropertyW(hDevInfo, &devData, SPDRP_HARDWAREID, NULL,
                                          (PBYTE)e->hardwareId, sizeof(e->hardwareId) - 2, NULL);
        SetupDiGetDeviceRegistryPropertyW(hDevInfo, &devData, SPDRP_SERVICE, NULL,
                                          (PBYTE)e->serviceName, sizeof(e->serviceName) - 2, NULL);
        SetupDiGetDeviceRegistryPropertyW(hDevInfo, &devData, SPDRP_DRIVER, NULL,
                                          (PBYTE)e->driverKey, sizeof(e->driverKey) - 2, NULL);
        SetupDiGetDeviceInstanceIdW(hDevInfo, &devData, e->instanceId, 199, NULL);

        ULONG devStatus = 0;
        ULONG devProb = 0;
        if (CM_Get_DevNode_Status(&devStatus, &devProb, devData.DevInst, 0) == CR_SUCCESS) {
            if ((devStatus & DN_HAS_PROBLEM) != 0 && devProb != 0) {
                e->hasProblem = true;
                e->problemCode = devProb;
                probs++;
            }
        }

        if (wcsstr(e->hardwareId, L"VEN_15AD&DEV_0405")) e->isVmvga = true;
        if (wcsstr(e->hardwareId, L"VEN_1AF4")) e->isVirtio = true;
        if (wcsstr(e->hardwareId, L"VEN_1B36&DEV_0100")) e->isQxl = true;
        e->isUhci = IsUhciHardwareOrDesc(e->hardwareId, e->description);
        SuggestInfForHardwareId(e->hardwareId, e->suggestedInfRel, 128);
        Pci_ResolveCatalogPkgId(e->hardwareId, &g_app.guest, e->catalogPkgId, sizeof(e->catalogPkgId));
        count++;
    }

    SetupDiDestroyDeviceInfoList(hDevInfo);
    if (outProblemCount) *outProblemCount = probs;
    return count;
}

bool Pci_HasUhciController(void) {
    PciDeviceEntry list[MAX_PCI_DEVICES];
    int probs = 0;
    int total = Pci_ScanAll(list, MAX_PCI_DEVICES, &probs);
    for (int i = 0; i < total; i++) {
        if (list[i].isUhci) return true;
    }
    return false;
}

static bool FindFirstInfRecursive(const wchar_t *dir, wchar_t *outInf, size_t outCap, int depth) {
    if (depth > 5) return false;
    wchar_t pat[MAX_PATH];
    _snwprintf(pat, MAX_PATH - 1, L"%s\\*", dir);
    WIN32_FIND_DATAW fd;
    HANDLE hf = FindFirstFileW(pat, &fd);
    if (hf == INVALID_HANDLE_VALUE) return false;
    bool found = false;
    do {
        if (wcscmp(fd.cFileName, L".") == 0 || wcscmp(fd.cFileName, L"..") == 0) continue;
        wchar_t full[MAX_PATH];
        _snwprintf(full, MAX_PATH - 1, L"%s\\%s", dir, fd.cFileName);
        if (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) {
            if (FindFirstInfRecursive(full, outInf, outCap, depth + 1)) {
                found = true;
                break;
            }
        } else {
            size_t len = wcslen(fd.cFileName);
            if (len > 4 && _wcsicmp(fd.cFileName + len - 4, L".inf") == 0) {
                wcsncpy(outInf, full, outCap - 1);
                outInf[outCap - 1] = 0;
                found = true;
                break;
            }
        }
    } while (FindNextFileW(hf, &fd));
    FindClose(hf);
    return found;
}

bool Pci_InstallInfForDevice(const PciDeviceEntry *dev, const wchar_t *isoRoot, wchar_t *logOut, size_t logCap) {
    if (!dev || !isoRoot || !isoRoot[0]) return false;
    wchar_t searchDir[MAX_PATH] = {0};
    if (dev->suggestedInfRel[0]) {
        _snwprintf(searchDir, MAX_PATH - 1, L"%s%s", isoRoot, dev->suggestedInfRel);
    } else {
        _snwprintf(searchDir, MAX_PATH - 1, L"%sVIRTIO", isoRoot);
    }

    wchar_t infPath[MAX_PATH] = {0};
    if (!FindFirstInfRecursive(searchDir, infPath, MAX_PATH, 0)) {
        if (logOut) _snwprintf(logOut, logCap - 1, L"No .inf found under %s for %s", searchDir, dev->hardwareId);
        return false;
    }

    /* Try newdev.dll UpdateDriverForPlugAndPlayDevicesW first */
    HMODULE hNewDev = LoadLibraryW(L"newdev.dll");
    bool ok = false;
    if (hNewDev) {
        typedef BOOL (WINAPI *PFN_UpdateDriver)(HWND, LPCWSTR, LPCWSTR, DWORD, PBOOL);
        FARPROC fp = GetProcAddress(hNewDev, "UpdateDriverForPlugAndPlayDevicesW");
        if (fp) {
            PFN_UpdateDriver fn = NULL;
            memcpy(&fn, &fp, sizeof(fn));
            BOOL reboot = FALSE;
            if (fn(g_app.hwndMain, dev->hardwareId, infPath, 0x00000001u, &reboot)) {
                ok = true;
                if (logOut) _snwprintf(logOut, logCap - 1, L"Installed %s for %s%s", infPath, dev->description, reboot ? L" (reboot recommended)" : L"");
            }
        }
        FreeLibrary(hNewDev);
    }

    if (!ok) {
        wchar_t destInf[MAX_PATH] = {0};
        if (SetupCopyOEMInfW(infPath, NULL, SPOST_PATH, 0, destInf, MAX_PATH, NULL, NULL)) {
            ok = true;
            if (logOut) _snwprintf(logOut, logCap - 1, L"Staged OEM INF %s for %s", destInf, dev->description);
        } else {
            ok = Drv_RunPnputilOnDir(searchDir, logOut, logCap);
        }
    }
    return ok;
}

int Pci_AutoHealAllYellowBangs(const wchar_t *isoRoot, wchar_t *logOut, size_t logCap) {
    PciDeviceEntry list[MAX_PCI_DEVICES];
    int probs = 0;
    int total = Pci_ScanAll(list, MAX_PCI_DEVICES, &probs);
    if (probs == 0) {
        if (logOut) wcsncpy(logOut, L"All PCI devices are healthy (0 yellow-bang errors).", logCap - 1);
        return 0;
    }

    int healed = 0;
    wchar_t accum[1024] = {0};
    for (int i = 0; i < total; i++) {
        if (!list[i].hasProblem) continue;
        wchar_t line[256] = {0};
        if (Pci_InstallInfForDevice(&list[i], isoRoot, line, 256)) {
            healed++;
        }
        if (wcslen(accum) + wcslen(line) + 4 < 1023) {
            wcscat(accum, line);
            wcscat(accum, L"\r\n");
        }
    }

    /* Trigger PnP rescan via CM_Locate_DevNodeW + CM_Reenumerate_DevNode */
    DEVINST rootInst = 0;
    if (CM_Locate_DevNodeW(&rootInst, NULL, CM_LOCATE_DEVNODE_NORMAL) == CR_SUCCESS) {
        CM_Reenumerate_DevNode(rootInst, CM_REENUMERATE_NORMAL);
    }

    if (logOut) {
        _snwprintf(logOut, logCap - 1, L"Healed %d of %d yellow-bang device(s).\r\n%s", healed, probs, accum);
    }
    return healed;
}

static const wchar_t *ResolvePackageFileExt(const char *pkgId) {
    if (!pkgId) return L".exe";
    if (strcmp(pkgId, "virtio_win_xp") == 0 ||
        strcmp(pkgId, "virtio_win_0_1_173_9") == 0 ||
        strcmp(pkgId, "virtio_win_stable_iso") == 0 ||
        strcmp(pkgId, "virtio_win_iso_stable") == 0 ||
        strcmp(pkgId, "drv_softgpu") == 0) {
        return L".iso";
    }
    if (strcmp(pkgId, "drv_qxl_wddm_dod") == 0) return L".zip";
    if (strcmp(pkgId, "drv_mesa3d_x64") == 0 || strcmp(pkgId, "drv_mesa3d_x86") == 0) return L".7z";
    return L".exe";
}

bool Pci_AutoFixDeviceFromRelay(const PciDeviceEntry *dev, wchar_t *logOut, size_t logCap) {
    if (!dev) return false;
    char pkgId[64] = {0};
    if (dev->catalogPkgId[0]) {
        strncpy(pkgId, dev->catalogPkgId, sizeof(pkgId) - 1);
    } else if (!Pci_ResolveCatalogPkgId(dev->hardwareId, &g_app.guest, pkgId, sizeof(pkgId))) {
        if (logOut) _snwprintf(logOut, logCap - 1, L"No relay catalog driver mapped for %s", dev->hardwareId);
        return false;
    }

    CreateDirectoryW(L"C:\\SnapVM_Drivers", NULL);
    wchar_t wPkg[64] = {0};
    Utf8ToWide(pkgId, wPkg, 64);
    wchar_t dlPath[MAX_PATH];
    _snwprintf(dlPath, MAX_PATH - 1, L"C:\\SnapVM_Drivers\\%s%s", wPkg, ResolvePackageFileExt(pkgId));
    dlPath[MAX_PATH - 1] = 0;

    int64_t gotBytes = 0;
    bool shaOk = true;
    char shaHex[80] = {0};
    if (!Relay_DownloadPackageVerified(pkgId, dlPath, NULL, NULL, &gotBytes, &shaOk, shaHex, sizeof(shaHex))) {
        if (logOut) {
            _snwprintf(logOut, logCap - 1,
                shaOk ? L"Relay download failed for %s (%s)." : L"SHA-256 verification failed for %s.",
                wPkg, dev->description);
        }
        return false;
    }

    wchar_t stagedDir[MAX_PATH] = {0};
    wchar_t stageLog[256] = {0};
    bool staged = Drv_StagePackageDrivers(pkgId, dlPath, NULL, stagedDir, MAX_PATH, stageLog, 256);
    if (!staged) {
        if (logOut) wcsncpy(logOut, stageLog, logCap - 1);
        return false;
    }

    const wchar_t *ext = ResolvePackageFileExt(pkgId);
    if (_wcsicmp(ext, L".exe") != 0 && stagedDir[0]) {
        wchar_t pnpLog[256] = {0};
        Drv_RunPnputilOnDir(stagedDir, pnpLog, 256);
        if (logOut) {
            _snwprintf(logOut, logCap - 1, L"Fixed %s via %s (%I64d KB) -> %s",
                dev->description, wPkg, (long long)(gotBytes / 1024), pnpLog);
        }
    } else {
        if (logOut) {
            _snwprintf(logOut, logCap - 1, L"Staged %s (%I64d KB) for %s -> %s",
                wPkg, (long long)(gotBytes / 1024), dev->description, stageLog);
        }
    }
    return true;
}

int Pci_FixAllMissingWithSnapshot(wchar_t *logOut, size_t logCap) {
    wchar_t snapMsg[256] = {0};
    bool snapOk = Relay_CreateSnapshot("pre_driver_autofix", snapMsg, 256);

    PciDeviceEntry list[MAX_PCI_DEVICES];
    int probs = 0;
    int total = Pci_ScanAll(list, MAX_PCI_DEVICES, &probs);

    wchar_t accum[1024] = {0};
    _snwprintf(accum, 1023, L"[Snapshot] %s (%s)\r\n",
        snapOk ? L"Saved pre_driver_autofix" : L"Skipped/offline", snapMsg);

    if (probs == 0) {
        if (wcslen(accum) + 64 < 1023) wcscat(accum, L"All PCI devices are healthy (0 yellow bangs).");
        if (logOut) wcsncpy(logOut, accum, logCap - 1);
        return 0;
    }

    int fixed = 0;
    char donePkgs[16][64];
    int doneCount = 0;

    for (int i = 0; i < total; i++) {
        if (!list[i].hasProblem) continue;
        if (!list[i].catalogPkgId[0]) {
            wchar_t skipLine[192];
            _snwprintf(skipLine, 191, L"[Skip] No catalog mapping for %s\r\n", list[i].hardwareId);
            if (wcslen(accum) + wcslen(skipLine) + 1 < 1023) wcscat(accum, skipLine);
            continue;
        }
        bool alreadyDone = false;
        for (int d = 0; d < doneCount; d++) {
            if (strcmp(donePkgs[d], list[i].catalogPkgId) == 0) {
                alreadyDone = true;
                break;
            }
        }
        if (alreadyDone) {
            fixed++;
            continue;
        }
        wchar_t line[256] = {0};
        if (Pci_AutoFixDeviceFromRelay(&list[i], line, 256)) {
            fixed++;
            if (doneCount < 16) {
                strncpy(donePkgs[doneCount], list[i].catalogPkgId, 63);
                donePkgs[doneCount][63] = 0;
                doneCount++;
            }
        }
        if (wcslen(accum) + wcslen(line) + 4 < 1023) {
            wcscat(accum, line);
            wcscat(accum, L"\r\n");
        }
    }

    DEVINST rootInst = 0;
    if (CM_Locate_DevNodeW(&rootInst, NULL, CM_LOCATE_DEVNODE_NORMAL) == CR_SUCCESS) {
        CM_Reenumerate_DevNode(rootInst, CM_REENUMERATE_NORMAL);
    }

    if (logOut) {
        _snwprintf(logOut, logCap - 1, L"Auto-fixed %d of %d missing driver device(s).\r\n%s", fixed, probs, accum);
    }
    return fixed;
}

bool Pci_PrepVirtioBootAndZeroUhci(wchar_t *logOut, size_t logCap) {
    wchar_t accum[1024] = {0};
    Drv_FindSnapDriversIso(g_app.guest.isoDrive, 8);
    wchar_t virtioRoot[MAX_PATH] = {0};

    if (g_app.guest.isoDrive[0]) {
        wchar_t probe[MAX_PATH];
        _snwprintf(probe, MAX_PATH - 1, L"%sVIRTIO", g_app.guest.isoDrive);
        DWORD attr = GetFileAttributesW(probe);
        if (attr != INVALID_FILE_ATTRIBUTES && (attr & FILE_ATTRIBUTE_DIRECTORY) != 0) {
            wcsncpy(virtioRoot, probe, MAX_PATH - 1);
        }
    }

    if (!virtioRoot[0]) {
        /* Download OS-matched VirtIO ISO via localhost relay and stage into C:\SnapVM_Drivers */
        char pkgId[64] = {0};
        Pci_ResolveCatalogPkgId(L"VEN_1AF4&DEV_1001", &g_app.guest, pkgId, sizeof(pkgId));
        if (!pkgId[0]) strncpy(pkgId, "virtio_win_0_1_173_9", sizeof(pkgId) - 1);

        CreateDirectoryW(L"C:\\SnapVM_Drivers", NULL);
        wchar_t wPkg[64] = {0};
        Utf8ToWide(pkgId, wPkg, 64);
        wchar_t dlPath[MAX_PATH];
        _snwprintf(dlPath, MAX_PATH - 1, L"C:\\SnapVM_Drivers\\%s.iso", wPkg);
        int64_t gotBytes = 0;
        bool shaOk = true;
        char shaHex[80] = {0};
        if (Relay_DownloadPackageVerified(pkgId, dlPath, NULL, NULL, &gotBytes, &shaOk, shaHex, sizeof(shaHex))) {
            wchar_t stageLog[256] = {0};
            Drv_StagePackageDrivers(pkgId, dlPath, NULL, virtioRoot, MAX_PATH, stageLog, 256);
            if (wcslen(accum) + wcslen(stageLog) + 4 < 1023) {
                wcscat(accum, stageLog);
                wcscat(accum, L"\r\n");
            }
        } else {
            _snwprintf(accum, 1023, L"[WARN] Mount SnapDrivers/VirtIO ISO or connect relay to download %s.\r\n", wPkg);
        }
    }

    const wchar_t *subs[4] = { L"viostor", L"NetKVM", L"vioserial", L"vioinput" };
    int stagedCount = 0;
    if (virtioRoot[0]) {
        for (int i = 0; i < 4; i++) {
            wchar_t subPath[MAX_PATH];
            _snwprintf(subPath, MAX_PATH - 1, L"%s\\%s", virtioRoot, subs[i]);
            DWORD attr = GetFileAttributesW(subPath);
            if (attr != INVALID_FILE_ATTRIBUTES && (attr & FILE_ATTRIBUTE_DIRECTORY) != 0) {
                wchar_t pnpLog[192] = {0};
                if (Drv_RunPnputilOnDir(subPath, pnpLog, 192)) stagedCount++;
                wchar_t line[256];
                _snwprintf(line, 255, L"[Stage %s] %s\r\n", subs[i], pnpLog);
                if (wcslen(accum) + wcslen(line) + 1 < 1023) wcscat(accum, line);
            }
        }
    }

    /* Enumerate installed OEM driver packages for visibility */
    ShellExecuteW(g_app.hwndMain, L"runas", L"cmd.exe", L"/k pnputil /enum-drivers", NULL, SW_SHOWNORMAL);

    /* Ensure viostor is set to SERVICE_BOOT_START (Start=0) to prevent 0x7B BSOD on switch */
    wchar_t svcLog[256] = {0};
    bool bootOk = Drv_EnsureServiceBootStart(L"viostor", svcLog, 256);
    if (wcslen(accum) + wcslen(svcLog) + 4 < 1023) {
        wcscat(accum, svcLog);
        wcscat(accum, L"\r\n");
    }

    wchar_t hdr[192];
    _snwprintf(hdr, 191, L"Anti-0x7B Prep complete: %d/4 VirtIO groups staged, viostor Start=0: %s.\r\n",
        stagedCount, bootOk ? L"OK" : L"Check Admin");
    if (logOut && logCap > 0) {
        _snwprintf(logOut, logCap - 1, L"%s%s", hdr, accum);
        logOut[logCap - 1] = 0;
    }
    return (stagedCount > 0 || bootOk);
}
