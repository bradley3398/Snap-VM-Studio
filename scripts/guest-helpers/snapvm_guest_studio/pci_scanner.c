#include "studio_common.h"

static void SuggestInfForHardwareId(const wchar_t *hwid, wchar_t *outRel, size_t outCap) {
    outRel[0] = 0;
    if (!hwid || !hwid[0]) return;
    if (wcsstr(hwid, L"VEN_15AD&DEV_0405")) {
        wcsncpy(outRel, L"AERO\\vm3dmp", outCap - 1);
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
        SuggestInfForHardwareId(e->hardwareId, e->suggestedInfRel, 128);
        count++;
    }

    SetupDiDestroyDeviceInfoList(hDevInfo);
    if (outProblemCount) *outProblemCount = probs;
    return count;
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
