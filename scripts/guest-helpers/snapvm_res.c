/*
 * SnapVM Studio — Open-Source Windows 7+ x64 Ultrawide Display Resolution Tool
 * License: GPL-2.0-only (zero external dependencies; standard Win32 API only).
 *
 * Designed for Windows 7 Aero Glass x64 guests running on QEMU vmvga.vgpu=9
 * with the signed VMware SVGA 3D WDDM driver (vm3dmp.sys 8.17.03).
 * Uses ONLY documented public Win32 APIs (user32, gdi32, advapi32).
 * Does NOT install unsigned kernel drivers (.sys) or invoke undocumented
 * D3DKMT_ESCAPE_DRIVERPRIVATE opcodes.
 *
 * Build (MinGW-w64):
 *   x86_64-w64-mingw32-gcc -O2 -s -Wall -Wextra -o snapvm_res.exe snapvm_res.c -lgdi32 -luser32 -ladvapi32
 *
 * Usage:
 *   snapvm_res.exe list
 *   snapvm_res.exe set <width> <height> [--no-revert]
 *   snapvm_res.exe probe
 *   snapvm_res.exe register-ultrawide
 *   snapvm_res.exe restore
 */

#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0601
#endif
#ifndef WINVER
#define WINVER 0x0601
#endif

#include <ctype.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <conio.h>
#include <windows.h>

#ifndef EDS_RAWMODE
#define EDS_RAWMODE 0x00000002
#endif

#ifndef QDC_ONLY_ACTIVE_PATHS
#define QDC_ONLY_ACTIVE_PATHS 0x00000002
#endif

#define SNAPVM_BACKUP_DIR_W L"C:\\SnapVM_Display_Backup"
#define SNAPVM_REVERT_SECONDS 15
#define SNAPVM_MAX_VIDEO_KEYS 16

typedef struct SnapModeEntry {
    DWORD width;
    DWORD height;
    DWORD bpp;
    DWORD hz;
} SnapModeEntry;

typedef struct SnapRegTarget {
    wchar_t subkey[256];
    wchar_t backup_name[128];
    wchar_t driver_desc[256];
} SnapRegTarget;

static const char *const kUltrawideModes[] = {
    "1280x592",
    "1560x720",
    "1680x720",
    "1920x888",
    "1280x544",
    "2560x1080"
};

static void wide_to_utf8(const wchar_t *src, char *dst, size_t dst_cap) {
    if (!dst || dst_cap == 0) {
        return;
    }
    dst[0] = '\0';
    if (!src || src[0] == L'\0') {
        return;
    }
    int n = WideCharToMultiByte(CP_UTF8, 0, src, -1, dst, (int)dst_cap, NULL, NULL);
    if (n <= 0) {
        dst[0] = '\0';
    }
}

static int ascii_stricmp(const char *a, const char *b) {
    while (*a && *b) {
        int ca = tolower((unsigned char)*a);
        int cb = tolower((unsigned char)*b);
        if (ca != cb) {
            return ca - cb;
        }
        a++;
        b++;
    }
    return tolower((unsigned char)*a) - tolower((unsigned char)*b);
}

static int ascii_contains_ci(const char *haystack, const char *needle) {
    if (!haystack || !needle || !needle[0]) {
        return 0;
    }
    size_t nlen = strlen(needle);
    for (const char *p = haystack; *p; p++) {
        size_t i = 0;
        while (i < nlen && p[i] &&
               tolower((unsigned char)p[i]) == tolower((unsigned char)needle[i])) {
            i++;
        }
        if (i == nlen) {
            return 1;
        }
    }
    return 0;
}

static int is_ultrawide(DWORD w, DWORD h) {
    if (w == 0 || h == 0) {
        return 0;
    }
    /* Strictly wider than 16:9 (w/h > 16/9 => w*9 > h*16) */
    return ((uint64_t)w * 9ULL) > ((uint64_t)h * 16ULL);
}

static const char *disp_change_name(LONG rc) {
    switch (rc) {
        case DISP_CHANGE_SUCCESSFUL:  return "DISP_CHANGE_SUCCESSFUL";
        case DISP_CHANGE_RESTART:     return "DISP_CHANGE_RESTART";
        case DISP_CHANGE_FAILED:      return "DISP_CHANGE_FAILED";
        case DISP_CHANGE_BADMODE:     return "DISP_CHANGE_BADMODE";
        case DISP_CHANGE_NOTUPDATED:  return "DISP_CHANGE_NOTUPDATED";
        case DISP_CHANGE_BADFLAGS:    return "DISP_CHANGE_BADFLAGS";
        case DISP_CHANGE_BADPARAM:    return "DISP_CHANGE_BADPARAM";
#ifdef DISP_CHANGE_BADDUALVIEW
        case DISP_CHANGE_BADDUALVIEW: return "DISP_CHANGE_BADDUALVIEW";
#endif
        default:                      return "DISP_CHANGE_UNKNOWN";
    }
}

static int is_process_elevated(void) {
    BOOL is_admin = FALSE;
    SID_IDENTIFIER_AUTHORITY nt_auth = SECURITY_NT_AUTHORITY;
    PSID admin_group = NULL;

    if (AllocateAndInitializeSid(
            &nt_auth, 2,
            SECURITY_BUILTIN_DOMAIN_RID,
            DOMAIN_ALIAS_RID_ADMINS,
            0, 0, 0, 0, 0, 0,
            &admin_group)) {
        if (!CheckTokenMembership(NULL, admin_group, &is_admin)) {
            is_admin = FALSE;
        }
        FreeSid(admin_group);
    }
    return is_admin ? 1 : 0;
}

static int find_primary_active_display(DISPLAY_DEVICEW *out_dev) {
    DISPLAY_DEVICEW dd;
    DWORD idx = 0;
    int found_any = 0;

    memset(out_dev, 0, sizeof(*out_dev));
    for (idx = 0; ; idx++) {
        memset(&dd, 0, sizeof(dd));
        dd.cb = sizeof(dd);
        if (!EnumDisplayDevicesW(NULL, idx, &dd, 0)) {
            break;
        }
        if ((dd.StateFlags & DISPLAY_DEVICE_ACTIVE) == 0) {
            continue;
        }
        if (!found_any) {
            *out_dev = dd;
            found_any = 1;
        }
        if ((dd.StateFlags & DISPLAY_DEVICE_PRIMARY_DEVICE) != 0) {
            *out_dev = dd;
            return 1;
        }
    }
    return found_any;
}

static int run_reg_exe(const wchar_t *args_w, DWORD *out_exit_code) {
    wchar_t sysdir[MAX_PATH];
    wchar_t cmdline[2048];
    STARTUPINFOW si;
    PROCESS_INFORMATION pi;
    UINT len = GetSystemDirectoryW(sysdir, MAX_PATH);
    if (len == 0 || len >= MAX_PATH - 16) {
        wcscpy(sysdir, L"C:\\Windows\\System32");
    }

    _snwprintf(cmdline, sizeof(cmdline) / sizeof(cmdline[0]) - 1,
               L"\"%ls\\reg.exe\" %ls", sysdir, args_w);
    cmdline[sizeof(cmdline) / sizeof(cmdline[0]) - 1] = L'\0';

    memset(&si, 0, sizeof(si));
    si.cb = sizeof(si);
    memset(&pi, 0, sizeof(pi));

    if (!CreateProcessW(NULL, cmdline, NULL, NULL, FALSE, 0, NULL, NULL, &si, &pi)) {
        DWORD err = GetLastError();
        fprintf(stderr, "[ERROR] CreateProcessW(reg.exe) failed (Win32 error %lu)\n",
                (unsigned long)err);
        if (out_exit_code) {
            *out_exit_code = err;
        }
        return 0;
    }

    WaitForSingleObject(pi.hProcess, 30000);
    DWORD exit_code = 1;
    GetExitCodeProcess(pi.hProcess, &exit_code);
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);

    if (out_exit_code) {
        *out_exit_code = exit_code;
    }
    return (exit_code == 0) ? 1 : 0;
}

static int reg_read_string_utf8(HKEY hkey, const wchar_t *val_name, char *buf, size_t cap) {
    wchar_t wbuf[512];
    DWORD type = 0;
    DWORD bytes = (DWORD)sizeof(wbuf);
    LONG rc = RegQueryValueExW(hkey, val_name, NULL, &type, (LPBYTE)wbuf, &bytes);
    if (rc != ERROR_SUCCESS || (type != REG_SZ && type != REG_EXPAND_SZ)) {
        if (buf && cap > 0) {
            buf[0] = '\0';
        }
        return 0;
    }
    wbuf[(sizeof(wbuf) / sizeof(wbuf[0])) - 1] = L'\0';
    wide_to_utf8(wbuf, buf, cap);
    return 1;
}

static int matches_vm3dmp_signature(const char *text) {
    return ascii_contains_ci(text, "vmware svga")
        || ascii_contains_ci(text, "ven_15ad")
        || ascii_contains_ci(text, "vm3dmp")
        || ascii_contains_ci(text, "vmx_svga");
}

static int discover_vm3dmp_registry_targets(SnapRegTarget *targets, int max_targets) {
    int count = 0;
    HKEY h_video = NULL;

    if (RegOpenKeyExW(HKEY_LOCAL_MACHINE,
                      L"SYSTEM\\CurrentControlSet\\Control\\Video",
                      0, KEY_READ, &h_video) == ERROR_SUCCESS) {
        DWORD idx = 0;
        wchar_t guid_name[128];
        for (;;) {
            DWORD name_len = (DWORD)(sizeof(guid_name) / sizeof(guid_name[0]));
            LONG enum_rc = RegEnumKeyExW(h_video, idx++, guid_name, &name_len,
                                         NULL, NULL, NULL, NULL);
            if (enum_rc != ERROR_SUCCESS) {
                break;
            }
            if (count >= max_targets) {
                break;
            }

            wchar_t subkey[256];
            _snwprintf(subkey, sizeof(subkey) / sizeof(subkey[0]) - 1,
                       L"SYSTEM\\CurrentControlSet\\Control\\Video\\%ls\\0000", guid_name);
            subkey[(sizeof(subkey) / sizeof(subkey[0])) - 1] = L'\0';

            HKEY h_zero = NULL;
            if (RegOpenKeyExW(HKEY_LOCAL_MACHINE, subkey, 0, KEY_READ, &h_zero) != ERROR_SUCCESS) {
                continue;
            }

            char desc[256] = {0};
            char dev_desc[256] = {0};
            char match_id[256] = {0};
            char svc[256] = {0};

            reg_read_string_utf8(h_zero, L"DriverDesc", desc, sizeof(desc));
            reg_read_string_utf8(h_zero, L"Device Description", dev_desc, sizeof(dev_desc));
            reg_read_string_utf8(h_zero, L"MatchingDeviceId", match_id, sizeof(match_id));
            reg_read_string_utf8(h_zero, L"Service", svc, sizeof(svc));
            RegCloseKey(h_zero);

            if (matches_vm3dmp_signature(desc)
                || matches_vm3dmp_signature(dev_desc)
                || matches_vm3dmp_signature(match_id)
                || matches_vm3dmp_signature(svc)) {
                SnapRegTarget *t = &targets[count];
                memset(t, 0, sizeof(*t));
                wcsncpy(t->subkey, subkey, (sizeof(t->subkey) / sizeof(t->subkey[0])) - 1);
                if (count == 0) {
                    wcscpy(t->backup_name, L"win7_vm3dmp_video_0000.reg");
                } else {
                    _snwprintf(t->backup_name,
                               (sizeof(t->backup_name) / sizeof(t->backup_name[0])) - 1,
                               L"win7_vm3dmp_video_0000_%d.reg", count);
                }
                const char *best_desc = desc[0] ? desc : (dev_desc[0] ? dev_desc : "VMware SVGA 3D");
                MultiByteToWideChar(CP_UTF8, 0, best_desc, -1, t->driver_desc,
                                    (int)(sizeof(t->driver_desc) / sizeof(t->driver_desc[0])));
                count++;
            }
        }
        RegCloseKey(h_video);
    }

    if (count < max_targets) {
        HKEY h_svc = NULL;
        const wchar_t *svc_subkey = L"SYSTEM\\CurrentControlSet\\Services\\vm3dmp\\Device0";
        if (RegOpenKeyExW(HKEY_LOCAL_MACHINE, svc_subkey, 0, KEY_READ, &h_svc) == ERROR_SUCCESS) {
            RegCloseKey(h_svc);
            SnapRegTarget *t = &targets[count++];
            memset(t, 0, sizeof(*t));
            wcsncpy(t->subkey, svc_subkey, (sizeof(t->subkey) / sizeof(t->subkey[0])) - 1);
            wcscpy(t->backup_name, L"win7_vm3dmp_service_device0.reg");
            wcscpy(t->driver_desc, L"Services\\vm3dmp\\Device0");
        }
    }

    return count;
}

static void decode_resolution_value(DWORD type, const BYTE *data, DWORD data_len,
                                    char *out, size_t out_cap) {
    out[0] = '\0';
    if (!data || data_len == 0 || out_cap < 2) {
        return;
    }
    if (type == REG_BINARY) {
        size_t pos = 0;
        for (DWORD i = 0; i < data_len && pos + 1 < out_cap; i++) {
            if (data[i] == 0) {
                break;
            }
            if (data[i] >= 0x20 && data[i] <= 0x7E) {
                out[pos++] = (char)data[i];
            }
        }
        out[pos] = '\0';
    } else if (type == REG_SZ || type == REG_EXPAND_SZ) {
        wchar_t wtmp[128];
        size_t wchars = data_len / sizeof(wchar_t);
        if (wchars >= (sizeof(wtmp) / sizeof(wtmp[0]))) {
            wchars = (sizeof(wtmp) / sizeof(wtmp[0])) - 1;
        }
        memcpy(wtmp, data, wchars * sizeof(wchar_t));
        wtmp[wchars] = L'\0';
        wide_to_utf8(wtmp, out, out_cap);
    }
}

static int compare_modes(const void *a, const void *b) {
    const SnapModeEntry *ma = (const SnapModeEntry *)a;
    const SnapModeEntry *mb = (const SnapModeEntry *)b;
    if (ma->width != mb->width) return (ma->width < mb->width) ? -1 : 1;
    if (ma->height != mb->height) return (ma->height < mb->height) ? -1 : 1;
    if (ma->hz != mb->hz) return (ma->hz < mb->hz) ? -1 : 1;
    if (ma->bpp != mb->bpp) return (ma->bpp < mb->bpp) ? -1 : 1;
    return 0;
}

static int cmd_list(void) {
    DISPLAY_DEVICEW dd;
    DWORD dev_idx = 0;
    int active_count = 0;

    printf("SnapVM Studio Display Mode Enumerator (EDS_RAWMODE)\n");
    printf("===================================================\n");

    for (dev_idx = 0; ; dev_idx++) {
        memset(&dd, 0, sizeof(dd));
        dd.cb = sizeof(dd);
        if (!EnumDisplayDevicesW(NULL, dev_idx, &dd, 0)) {
            break;
        }
        if ((dd.StateFlags & DISPLAY_DEVICE_ACTIVE) == 0) {
            continue;
        }
        active_count++;

        char dev_name[128];
        char dev_desc[256];
        wide_to_utf8(dd.DeviceName, dev_name, sizeof(dev_name));
        wide_to_utf8(dd.DeviceString, dev_desc, sizeof(dev_desc));

        DEVMODEW cur;
        memset(&cur, 0, sizeof(cur));
        cur.dmSize = sizeof(cur);
        int has_cur = EnumDisplaySettingsExW(dd.DeviceName, ENUM_CURRENT_SETTINGS, &cur, 0) ? 1 : 0;

        printf("\nAdapter [%d]: %s — %s%s\n",
               active_count,
               dev_name,
               dev_desc,
               (dd.StateFlags & DISPLAY_DEVICE_PRIMARY_DEVICE) ? " (PRIMARY)" : "");
        if (has_cur) {
            printf("  Current : %lux%lu@%luHz (%lu-bit)%s\n",
                   (unsigned long)cur.dmPelsWidth,
                   (unsigned long)cur.dmPelsHeight,
                   (unsigned long)cur.dmDisplayFrequency,
                   (unsigned long)cur.dmBitsPerPel,
                   is_ultrawide(cur.dmPelsWidth, cur.dmPelsHeight) ? " [ULTRAWIDE]" : "");
        }

        size_t cap = 256;
        size_t cnt = 0;
        SnapModeEntry *modes = (SnapModeEntry *)malloc(cap * sizeof(SnapModeEntry));
        if (!modes) {
            fprintf(stderr, "[ERROR] Out of memory enumerating display modes.\n");
            return 1;
        }

        DWORD mode_idx = 0;
        DEVMODEW dm;
        for (;;) {
            memset(&dm, 0, sizeof(dm));
            dm.dmSize = sizeof(dm);
            if (!EnumDisplaySettingsExW(dd.DeviceName, mode_idx++, &dm, EDS_RAWMODE)) {
                break;
            }
            if (dm.dmBitsPerPel < 32) {
                continue;
            }
            if (cnt == cap) {
                cap *= 2;
                SnapModeEntry *grown = (SnapModeEntry *)realloc(modes, cap * sizeof(SnapModeEntry));
                if (!grown) {
                    free(modes);
                    fprintf(stderr, "[ERROR] Out of memory growing display mode list.\n");
                    return 1;
                }
                modes = grown;
            }
            modes[cnt].width = dm.dmPelsWidth;
            modes[cnt].height = dm.dmPelsHeight;
            modes[cnt].bpp = dm.dmBitsPerPel;
            modes[cnt].hz = dm.dmDisplayFrequency;
            cnt++;
        }

        if (cnt > 1) {
            qsort(modes, cnt, sizeof(SnapModeEntry), compare_modes);
        }

        size_t unique_cnt = 0;
        size_t ultrawide_cnt = 0;
        for (size_t i = 0; i < cnt; i++) {
            if (i > 0 &&
                modes[i].width == modes[i - 1].width &&
                modes[i].height == modes[i - 1].height &&
                modes[i].hz == modes[i - 1].hz &&
                modes[i].bpp == modes[i - 1].bpp) {
                continue;
            }
            unique_cnt++;
            int uw = is_ultrawide(modes[i].width, modes[i].height);
            if (uw) {
                ultrawide_cnt++;
            }
            int is_cur = has_cur &&
                         modes[i].width == cur.dmPelsWidth &&
                         modes[i].height == cur.dmPelsHeight &&
                         modes[i].hz == cur.dmDisplayFrequency;
            printf("  %4lux%-4lu @ %3luHz  (%2lu-bit)%s%s\n",
                   (unsigned long)modes[i].width,
                   (unsigned long)modes[i].height,
                   (unsigned long)modes[i].hz,
                   (unsigned long)modes[i].bpp,
                   uw ? "  [ULTRAWIDE]" : "",
                   is_cur ? "  <-- CURRENT" : "");
        }

        printf("  Summary : %lu unique 32-bit raw mode(s), %lu ultrawide mode(s)\n",
               (unsigned long)unique_cnt, (unsigned long)ultrawide_cnt);
        free(modes);
    }

    if (active_count == 0) {
        fprintf(stderr, "[ERROR] No active display adapters found via EnumDisplayDevicesW.\n");
        return 1;
    }
    return 0;
}

static int cmd_set(int argc, char **argv) {
    if (argc < 4) {
        fprintf(stderr, "Usage: snapvm_res.exe set <width> <height> [--no-revert]\n");
        return 1;
    }

    char *end_w = NULL;
    char *end_h = NULL;
    long req_w = strtol(argv[2], &end_w, 10);
    long req_h = strtol(argv[3], &end_h, 10);
    int no_revert = 0;

    for (int i = 4; i < argc; i++) {
        if (ascii_stricmp(argv[i], "--no-revert") == 0) {
            no_revert = 1;
        } else {
            fprintf(stderr, "[ERROR] Unknown option: %s\n", argv[i]);
            return 1;
        }
    }

    if (!end_w || *end_w != '\0' || !end_h || *end_h != '\0' || req_w <= 0 || req_h <= 0) {
        fprintf(stderr, "[ERROR] Invalid dimensions '%s' x '%s'. Expected positive integers.\n",
                argv[2], argv[3]);
        return 1;
    }
    if (req_w < 640 || req_h < 480) {
        fprintf(stderr, "[ERROR] Requested mode %ldx%ld is below safe minimum (640x480).\n",
                req_w, req_h);
        return 1;
    }
    if ((req_w & 1L) != 0 || (req_h & 1L) != 0) {
        fprintf(stderr, "[ERROR] Requested mode %ldx%ld must have even width and height.\n",
                req_w, req_h);
        return 1;
    }

    DISPLAY_DEVICEW dd;
    if (!find_primary_active_display(&dd)) {
        fprintf(stderr, "[ERROR] No active display adapter found.\n");
        return 1;
    }

    char dev_name[128];
    char dev_desc[256];
    wide_to_utf8(dd.DeviceName, dev_name, sizeof(dev_name));
    wide_to_utf8(dd.DeviceString, dev_desc, sizeof(dev_desc));

    DEVMODEW prev_dm;
    memset(&prev_dm, 0, sizeof(prev_dm));
    prev_dm.dmSize = sizeof(prev_dm);
    if (!EnumDisplaySettingsExW(dd.DeviceName, ENUM_CURRENT_SETTINGS, &prev_dm, 0)) {
        fprintf(stderr, "[ERROR] Failed to query current display mode on %s.\n", dev_name);
        return 1;
    }

    DWORD max_w = 0;
    DWORD max_h = 0;
    int exact_raw_match = 0;
    DEVMODEW matched_dm;
    memset(&matched_dm, 0, sizeof(matched_dm));

    DWORD mode_idx = 0;
    DEVMODEW scan_dm;
    for (;;) {
        memset(&scan_dm, 0, sizeof(scan_dm));
        scan_dm.dmSize = sizeof(scan_dm);
        if (!EnumDisplaySettingsExW(dd.DeviceName, mode_idx++, &scan_dm, EDS_RAWMODE)) {
            break;
        }
        if (scan_dm.dmPelsWidth > max_w) max_w = scan_dm.dmPelsWidth;
        if (scan_dm.dmPelsHeight > max_h) max_h = scan_dm.dmPelsHeight;
        if (scan_dm.dmPelsWidth == (DWORD)req_w &&
            scan_dm.dmPelsHeight == (DWORD)req_h &&
            scan_dm.dmBitsPerPel >= 32) {
            if (!exact_raw_match || scan_dm.dmDisplayFrequency == prev_dm.dmDisplayFrequency) {
                matched_dm = scan_dm;
                exact_raw_match = 1;
            }
        }
    }

    DWORD bound_w = (max_w >= 1280) ? max_w : 4096;
    DWORD bound_h = (max_h >= 720) ? max_h : 4096;
    if ((DWORD)req_w > bound_w || (DWORD)req_h > bound_h) {
        fprintf(stderr,
                "[ERROR] Requested %ldx%ld exceeds raw driver ceiling (%lux%lu on %s).\n",
                req_w, req_h, (unsigned long)bound_w, (unsigned long)bound_h, dev_desc);
        return 1;
    }

    printf("Adapter : %s (%s)\n", dev_name, dev_desc);
    printf("Current : %lux%lu@%luHz (%lu-bit)\n",
           (unsigned long)prev_dm.dmPelsWidth,
           (unsigned long)prev_dm.dmPelsHeight,
           (unsigned long)prev_dm.dmDisplayFrequency,
           (unsigned long)prev_dm.dmBitsPerPel);
    printf("Target  : %ldx%ld%s\n",
           req_w, req_h, exact_raw_match ? " (matched EDS_RAWMODE entry)" : " (custom driver request)");

    DEVMODEW target_dm = exact_raw_match ? matched_dm : prev_dm;
    target_dm.dmSize = sizeof(target_dm);
    target_dm.dmPelsWidth = (DWORD)req_w;
    target_dm.dmPelsHeight = (DWORD)req_h;
    if (target_dm.dmBitsPerPel < 16) {
        target_dm.dmBitsPerPel = 32;
    }
    target_dm.dmFields = DM_PELSWIDTH | DM_PELSHEIGHT | DM_BITSPERPEL;
    if (target_dm.dmDisplayFrequency > 0) {
        target_dm.dmFields |= DM_DISPLAYFREQUENCY;
    }

    LONG test_rc = ChangeDisplaySettingsExW(dd.DeviceName, &target_dm, NULL, CDS_TEST, NULL);
    printf("CDS_TEST: %s (%ld)\n", disp_change_name(test_rc), (long)test_rc);
    if (test_rc != DISP_CHANGE_SUCCESSFUL && test_rc != DISP_CHANGE_RESTART) {
        fprintf(stderr, "[ERROR] Driver rejected %ldx%ld during CDS_TEST (%s, code=%ld).\n",
                req_w, req_h, disp_change_name(test_rc), (long)test_rc);
        if (test_rc == DISP_CHANGE_BADMODE) {
            fprintf(stderr,
                    "[HINT] Run 'snapvm_res.exe register-ultrawide' as Administrator, reboot Windows 7,\n"
                    "       then verify with 'snapvm_res.exe list' before re-running 'snapvm_res.exe set'.\n");
        }
        return 1;
    }

    LONG apply_rc = ChangeDisplaySettingsExW(dd.DeviceName, &target_dm, NULL, CDS_UPDATEREGISTRY, NULL);
    printf("APPLY   : %s (%ld)\n", disp_change_name(apply_rc), (long)apply_rc);
    if (apply_rc != DISP_CHANGE_SUCCESSFUL && apply_rc != DISP_CHANGE_RESTART) {
        fprintf(stderr, "[ERROR] ChangeDisplaySettingsExW failed (%s, code=%ld).\n",
                disp_change_name(apply_rc), (long)apply_rc);
        return 1;
    }

    if (no_revert) {
        printf("[OK] Applied %ldx%ld with --no-revert.\n", req_w, req_h);
        return 0;
    }

    printf("\nDisplay switched to %ldx%ld.\n", req_w, req_h);
    printf("Press [Y] within %d seconds to keep this resolution (any other key or timeout reverts)...\n",
           SNAPVM_REVERT_SECONDS);
    fflush(stdout);

    int confirmed = 0;
    int cancelled = 0;
    DWORD start_tick = GetTickCount();
    int last_printed_sec = -1;

    while (!confirmed && !cancelled) {
        DWORD elapsed_ms = GetTickCount() - start_tick;
        int remaining = SNAPVM_REVERT_SECONDS - (int)(elapsed_ms / 1000UL);
        if (remaining <= 0) {
            break;
        }
        if (remaining != last_printed_sec) {
            printf("\r  Reverting to %lux%lu in %2d s... [Y=Keep / N=Revert] ",
                   (unsigned long)prev_dm.dmPelsWidth,
                   (unsigned long)prev_dm.dmPelsHeight,
                   remaining);
            fflush(stdout);
            last_printed_sec = remaining;
        }
        if (_kbhit()) {
            int ch = _getch();
            if (ch == 'y' || ch == 'Y') {
                confirmed = 1;
                break;
            }
            if (ch == 'n' || ch == 'N' || ch == 27) {
                cancelled = 1;
                break;
            }
        }
        Sleep(100);
    }
    printf("\n");

    if (confirmed) {
        printf("[OK] Confirmed %ldx%ld — saved in registry.\n", req_w, req_h);
        return 0;
    }

    printf("[REVERT] %s Reverting to %lux%lu@%luHz...\n",
           cancelled ? "User cancelled." : "Confirmation timed out.",
           (unsigned long)prev_dm.dmPelsWidth,
           (unsigned long)prev_dm.dmPelsHeight,
           (unsigned long)prev_dm.dmDisplayFrequency);
    prev_dm.dmFields = DM_PELSWIDTH | DM_PELSHEIGHT | DM_BITSPERPEL;
    if (prev_dm.dmDisplayFrequency > 0) {
        prev_dm.dmFields |= DM_DISPLAYFREQUENCY;
    }
    LONG rev_rc = ChangeDisplaySettingsExW(dd.DeviceName, &prev_dm, NULL, CDS_UPDATEREGISTRY, NULL);
    printf("REVERT  : %s (%ld)\n", disp_change_name(rev_rc), (long)rev_rc);
    return 2;
}

typedef LONG (WINAPI *PFN_GetDisplayConfigBufferSizes)(UINT32, UINT32 *, UINT32 *);
typedef LONG (WINAPI *PFN_QueryDisplayConfig)(
    UINT32, UINT32 *, DISPLAYCONFIG_PATH_INFO *,
    UINT32 *, DISPLAYCONFIG_MODE_INFO *,
    DISPLAYCONFIG_TOPOLOGY_ID *);

static void probe_ccd_read_only(void) {
    printf("\n[CCD QueryDisplayConfig (Read-Only)]\n");
    HMODULE h_user32 = GetModuleHandleW(L"user32.dll");
    if (!h_user32) {
        printf("  user32.dll handle unavailable.\n");
        return;
    }

    FARPROC raw_sizes = GetProcAddress(h_user32, "GetDisplayConfigBufferSizes");
    FARPROC raw_query = GetProcAddress(h_user32, "QueryDisplayConfig");
    if (!raw_sizes || !raw_query) {
        printf("  QueryDisplayConfig API not exported on this Windows build.\n");
        return;
    }

    PFN_GetDisplayConfigBufferSizes fn_sizes = NULL;
    PFN_QueryDisplayConfig fn_query = NULL;
    memcpy(&fn_sizes, &raw_sizes, sizeof(fn_sizes));
    memcpy(&fn_query, &raw_query, sizeof(fn_query));

    UINT32 path_count = 0;
    UINT32 mode_count = 0;
    LONG rc = fn_sizes(QDC_ONLY_ACTIVE_PATHS, &path_count, &mode_count);
    if (rc != ERROR_SUCCESS) {
        printf("  GetDisplayConfigBufferSizes failed (code=%ld)\n", (long)rc);
        return;
    }
    printf("  Active CCD paths=%lu, modeInfos=%lu\n",
           (unsigned long)path_count, (unsigned long)mode_count);
    if (path_count == 0 || mode_count == 0) {
        return;
    }

    DISPLAYCONFIG_PATH_INFO *paths =
        (DISPLAYCONFIG_PATH_INFO *)calloc(path_count, sizeof(DISPLAYCONFIG_PATH_INFO));
    DISPLAYCONFIG_MODE_INFO *modes =
        (DISPLAYCONFIG_MODE_INFO *)calloc(mode_count, sizeof(DISPLAYCONFIG_MODE_INFO));
    if (!paths || !modes) {
        free(paths);
        free(modes);
        printf("  Out of memory allocating CCD buffers.\n");
        return;
    }

    rc = fn_query(QDC_ONLY_ACTIVE_PATHS, &path_count, paths, &mode_count, modes, NULL);
    if (rc != ERROR_SUCCESS) {
        printf("  QueryDisplayConfig failed (code=%ld)\n", (long)rc);
        free(paths);
        free(modes);
        return;
    }

    for (UINT32 i = 0; i < path_count; i++) {
        UINT32 src_idx = paths[i].sourceInfo.modeInfoIdx;
        UINT32 tgt_idx = paths[i].targetInfo.modeInfoIdx;
        printf("  Path[%lu]: sourceId=%lu targetId=%lu flags=0x%lx",
               (unsigned long)i,
               (unsigned long)paths[i].sourceInfo.id,
               (unsigned long)paths[i].targetInfo.id,
               (unsigned long)paths[i].flags);
        if (src_idx < mode_count && modes[src_idx].infoType == DISPLAYCONFIG_MODE_INFO_TYPE_SOURCE) {
            printf(" source=%lux%lu",
                   (unsigned long)modes[src_idx].sourceMode.width,
                   (unsigned long)modes[src_idx].sourceMode.height);
        }
        if (tgt_idx < mode_count && modes[tgt_idx].infoType == DISPLAYCONFIG_MODE_INFO_TYPE_TARGET) {
            const DISPLAYCONFIG_VIDEO_SIGNAL_INFO *sig =
                &modes[tgt_idx].targetMode.targetVideoSignalInfo;
            unsigned long hz = 0;
            if (sig->vSyncFreq.Denominator != 0) {
                hz = (unsigned long)((sig->vSyncFreq.Numerator + (sig->vSyncFreq.Denominator / 2U))
                                     / sig->vSyncFreq.Denominator);
            }
            printf(" activeSignal=%lux%lu@%luHz",
                   (unsigned long)sig->activeSize.cx,
                   (unsigned long)sig->activeSize.cy,
                   hz);
        }
        printf("\n");
    }

    free(paths);
    free(modes);
}

static int cmd_probe(void) {
    printf("SnapVM Studio Read-Only Display & vm3dmp Probe\n");
    printf("==============================================\n");
    printf("Elevated Admin : %s\n", is_process_elevated() ? "YES" : "NO");

    printf("\n[Active Display Adapters & EDS_RAWMODE Ceiling]\n");
    DISPLAY_DEVICEW dd;
    DWORD dev_idx = 0;
    int active_count = 0;
    for (dev_idx = 0; ; dev_idx++) {
        memset(&dd, 0, sizeof(dd));
        dd.cb = sizeof(dd);
        if (!EnumDisplayDevicesW(NULL, dev_idx, &dd, 0)) {
            break;
        }
        if ((dd.StateFlags & DISPLAY_DEVICE_ACTIVE) == 0) {
            continue;
        }
        active_count++;

        char name[128], desc[256], dev_id[256], dev_key[256];
        wide_to_utf8(dd.DeviceName, name, sizeof(name));
        wide_to_utf8(dd.DeviceString, desc, sizeof(desc));
        wide_to_utf8(dd.DeviceID, dev_id, sizeof(dev_id));
        wide_to_utf8(dd.DeviceKey, dev_key, sizeof(dev_key));

        DEVMODEW cur;
        memset(&cur, 0, sizeof(cur));
        cur.dmSize = sizeof(cur);
        int has_cur = EnumDisplaySettingsExW(dd.DeviceName, ENUM_CURRENT_SETTINGS, &cur, 0) ? 1 : 0;

        DWORD max_w = 0, max_h = 0, raw_total = 0, uw_total = 0;
        DWORD m_idx = 0;
        DEVMODEW dm;
        for (;;) {
            memset(&dm, 0, sizeof(dm));
            dm.dmSize = sizeof(dm);
            if (!EnumDisplaySettingsExW(dd.DeviceName, m_idx++, &dm, EDS_RAWMODE)) {
                break;
            }
            raw_total++;
            if (dm.dmPelsWidth > max_w) max_w = dm.dmPelsWidth;
            if (dm.dmPelsHeight > max_h) max_h = dm.dmPelsHeight;
            if (dm.dmBitsPerPel >= 32 && is_ultrawide(dm.dmPelsWidth, dm.dmPelsHeight)) {
                uw_total++;
            }
        }

        printf("  Adapter[%d] : %s — %s\n", active_count, name, desc);
        printf("    DeviceID : %s\n", dev_id[0] ? dev_id : "(none)");
        printf("    DeviceKey: %s\n", dev_key[0] ? dev_key : "(none)");
        if (has_cur) {
            printf("    Current  : %lux%lu@%luHz (%lu-bit)\n",
                   (unsigned long)cur.dmPelsWidth,
                   (unsigned long)cur.dmPelsHeight,
                   (unsigned long)cur.dmDisplayFrequency,
                   (unsigned long)cur.dmBitsPerPel);
        }
        printf("    RawModes : %lu total, max ceiling=%lux%lu, 32-bit ultrawide entries=%lu\n",
               (unsigned long)raw_total,
               (unsigned long)max_w,
               (unsigned long)max_h,
               (unsigned long)uw_total);
    }

    probe_ccd_read_only();

    printf("\n[Active vm3dmp Registry Paths (Read-Only)]\n");
    SnapRegTarget targets[SNAPVM_MAX_VIDEO_KEYS];
    int n_targets = discover_vm3dmp_registry_targets(targets, SNAPVM_MAX_VIDEO_KEYS);
    if (n_targets == 0) {
        printf("  No VMware SVGA / vm3dmp registry keys found under Control\\Video or Services\\vm3dmp.\n");
    }
    for (int i = 0; i < n_targets; i++) {
        char path_utf8[512];
        char desc_utf8[256];
        wide_to_utf8(targets[i].subkey, path_utf8, sizeof(path_utf8));
        wide_to_utf8(targets[i].driver_desc, desc_utf8, sizeof(desc_utf8));
        printf("  Key[%d]     : HKLM\\%s (%s)\n", i, path_utf8, desc_utf8);

        HKEY hk = NULL;
        if (RegOpenKeyExW(HKEY_LOCAL_MACHINE, targets[i].subkey, 0, KEY_READ, &hk) == ERROR_SUCCESS) {
            DWORD v_idx = 0;
            int found_res = 0;
            for (;;) {
                wchar_t vname[128];
                DWORD vname_len = (DWORD)(sizeof(vname) / sizeof(vname[0]));
                DWORD vtype = 0;
                BYTE vdata[256];
                DWORD vdata_len = sizeof(vdata);
                LONG rc = RegEnumValueW(hk, v_idx++, vname, &vname_len,
                                        NULL, &vtype, vdata, &vdata_len);
                if (rc != ERROR_SUCCESS) {
                    break;
                }
                char vname_utf8[128];
                wide_to_utf8(vname, vname_utf8, sizeof(vname_utf8));
                if (strncmp(vname_utf8, "Resolution.", 11) == 0) {
                    char decoded[128];
                    decode_resolution_value(vtype, vdata, vdata_len, decoded, sizeof(decoded));
                    printf("    %-15s = %s (type=%lu)\n",
                           vname_utf8, decoded[0] ? decoded : "(empty)", (unsigned long)vtype);
                    found_res++;
                }
            }
            if (!found_res) {
                printf("    (no Resolution.N custom modes registered yet)\n");
            }
            RegCloseKey(hk);
        }
    }

    return 0;
}

static int cmd_register_ultrawide(void) {
    printf("SnapVM Studio Windows 7 vm3dmp Ultrawide CustomMode Registration\n");
    printf("================================================================\n");

    if (!is_process_elevated()) {
        fprintf(stderr,
                "[ERROR] Administrator privileges are required to register vm3dmp modes.\n"
                "        Right-click Command Prompt -> 'Run as administrator' and re-run.\n");
        return 1;
    }

    SnapRegTarget targets[SNAPVM_MAX_VIDEO_KEYS];
    int n_targets = discover_vm3dmp_registry_targets(targets, SNAPVM_MAX_VIDEO_KEYS);
    if (n_targets == 0) {
        fprintf(stderr,
                "[ERROR] No active VMware SVGA 3D (vm3dmp) registry branch found under\n"
                "        HKLM\\SYSTEM\\CurrentControlSet\\Control\\Video\\{GUID}\\0000.\n"
                "        No registry modifications were performed.\n");
        return 1;
    }

    if (!CreateDirectoryW(SNAPVM_BACKUP_DIR_W, NULL)) {
        DWORD err = GetLastError();
        if (err != ERROR_ALREADY_EXISTS) {
            fprintf(stderr, "[ERROR] Failed to create backup directory C:\\SnapVM_Display_Backup (err=%lu).\n",
                    (unsigned long)err);
            return 1;
        }
    }

    printf("[1/2] Backing up %d vm3dmp registry branch(es) to C:\\SnapVM_Display_Backup\\...\n", n_targets);
    for (int i = 0; i < n_targets; i++) {
        wchar_t reg_args[1024];
        wchar_t backup_path[512];
        _snwprintf(backup_path, (sizeof(backup_path) / sizeof(backup_path[0])) - 1,
                   L"%ls\\%ls", SNAPVM_BACKUP_DIR_W, targets[i].backup_name);
        backup_path[(sizeof(backup_path) / sizeof(backup_path[0])) - 1] = L'\0';

        _snwprintf(reg_args, (sizeof(reg_args) / sizeof(reg_args[0])) - 1,
                   L"export \"HKLM\\%ls\" \"%ls\" /y", targets[i].subkey, backup_path);
        reg_args[(sizeof(reg_args) / sizeof(reg_args[0])) - 1] = L'\0';

        DWORD exit_code = 1;
        if (!run_reg_exe(reg_args, &exit_code)) {
            fprintf(stderr,
                    "[ERROR] Backup export failed (exit=%lu) for key %d.\n"
                    "        Aborting cleanly — zero registry modifications were performed.\n",
                    (unsigned long)exit_code, i);
            return 1;
        }

        char bpath_utf8[512];
        wide_to_utf8(backup_path, bpath_utf8, sizeof(bpath_utf8));
        printf("  [OK] Backed up -> %s\n", bpath_utf8);
    }

    FILE *manifest = fopen("C:\\SnapVM_Display_Backup\\snapvm_res_backup_manifest.txt", "w");
    if (manifest) {
        fprintf(manifest, "SnapVM Studio snapvm_res.exe Backup Manifest\n");
        for (int i = 0; i < n_targets; i++) {
            char sk_utf8[512], bn_utf8[256];
            wide_to_utf8(targets[i].subkey, sk_utf8, sizeof(sk_utf8));
            wide_to_utf8(targets[i].backup_name, bn_utf8, sizeof(bn_utf8));
            fprintf(manifest, "HKLM\\%s -> C:\\SnapVM_Display_Backup\\%s\n", sk_utf8, bn_utf8);
        }
        fclose(manifest);
    }

    printf("\n[2/2] Registering standard phone/ultrawide Resolution.N entries (REG_BINARY)...\n");
    const size_t n_modes = sizeof(kUltrawideModes) / sizeof(kUltrawideModes[0]);
    int total_added = 0;
    int total_skipped = 0;

    for (int i = 0; i < n_targets; i++) {
        HKEY hk = NULL;
        LONG open_rc = RegOpenKeyExW(HKEY_LOCAL_MACHINE, targets[i].subkey,
                                     0, KEY_READ | KEY_SET_VALUE, &hk);
        if (open_rc != ERROR_SUCCESS) {
            char sk_utf8[512];
            wide_to_utf8(targets[i].subkey, sk_utf8, sizeof(sk_utf8));
            fprintf(stderr, "[ERROR] Failed to open HKLM\\%s for write (code=%ld).\n",
                    sk_utf8, (long)open_rc);
            return 1;
        }

        char existing[64][64];
        int existing_cnt = 0;
        int max_index = -1;

        DWORD v_idx = 0;
        for (;;) {
            wchar_t vname[128];
            DWORD vname_len = (DWORD)(sizeof(vname) / sizeof(vname[0]));
            DWORD vtype = 0;
            BYTE vdata[256];
            DWORD vdata_len = sizeof(vdata);
            LONG rc = RegEnumValueW(hk, v_idx++, vname, &vname_len,
                                    NULL, &vtype, vdata, &vdata_len);
            if (rc != ERROR_SUCCESS) {
                break;
            }
            char vname_utf8[128];
            wide_to_utf8(vname, vname_utf8, sizeof(vname_utf8));
            if (strncmp(vname_utf8, "Resolution.", 11) == 0) {
                char *endp = NULL;
                long idx_val = strtol(vname_utf8 + 11, &endp, 10);
                if (endp && *endp == '\0' && idx_val > max_index) {
                    max_index = (int)idx_val;
                }
                if (existing_cnt < 64) {
                    decode_resolution_value(vtype, vdata, vdata_len,
                                            existing[existing_cnt], sizeof(existing[existing_cnt]));
                    if (existing[existing_cnt][0] != '\0') {
                        existing_cnt++;
                    }
                }
            }
        }

        char sk_utf8[512];
        wide_to_utf8(targets[i].subkey, sk_utf8, sizeof(sk_utf8));
        printf("  Target: HKLM\\%s\n", sk_utf8);

        int next_idx = max_index + 1;
        for (size_t m = 0; m < n_modes; m++) {
            const char *mode_str = kUltrawideModes[m];
            int already = 0;
            for (int e = 0; e < existing_cnt; e++) {
                if (ascii_stricmp(existing[e], mode_str) == 0) {
                    already = 1;
                    break;
                }
            }
            if (already) {
                printf("    [SKIP] %s (already registered)\n", mode_str);
                total_skipped++;
                continue;
            }

            wchar_t val_name[64];
            _snwprintf(val_name, (sizeof(val_name) / sizeof(val_name[0])) - 1,
                       L"Resolution.%d", next_idx++);
            val_name[(sizeof(val_name) / sizeof(val_name[0])) - 1] = L'\0';

            DWORD payload_len = (DWORD)(strlen(mode_str) + 1); /* null-terminated ASCII */
            LONG set_rc = RegSetValueExW(hk, val_name, 0, REG_BINARY,
                                         (const BYTE *)mode_str, payload_len);
            if (set_rc != ERROR_SUCCESS) {
                fprintf(stderr, "    [ERROR] RegSetValueExW failed for %s (code=%ld).\n",
                        mode_str, (long)set_rc);
                RegCloseKey(hk);
                return 1;
            }
            char vname_utf8[64];
            wide_to_utf8(val_name, vname_utf8, sizeof(vname_utf8));
            printf("    [ADD ] %s = %s (REG_BINARY, %lu bytes)\n",
                   vname_utf8, mode_str, (unsigned long)payload_len);
            total_added++;
        }

        RegCloseKey(hk);
    }

    printf("\n[DONE] Added %d entry(s), skipped %d existing entry(s).\n",
           total_added, total_skipped);
    printf("Next steps:\n");
    printf("  1. Reboot Windows 7 so vm3dmp.sys reloads the new Resolution.N modes.\n");
    printf("  2. Run 'snapvm_res.exe list' to confirm ultrawide modes appear.\n");
    printf("  3. Run 'snapvm_res.exe set 1560 720' (auto-reverts in 15s unless you press Y).\n");
    printf("  4. To undo anytime: run 'snapvm_res.exe restore' as Administrator.\n");
    return 0;
}

static int cmd_restore(void) {
    printf("SnapVM Studio Windows 7 vm3dmp Registry Restore\n");
    printf("===============================================\n");

    if (!is_process_elevated()) {
        fprintf(stderr,
                "[ERROR] Administrator privileges are required to restore registry backups.\n"
                "        Right-click Command Prompt -> 'Run as administrator' and re-run.\n");
        return 1;
    }

    WIN32_FIND_DATAW fd;
    HANDLE hfind = FindFirstFileW(L"C:\\SnapVM_Display_Backup\\*.reg", &fd);
    if (hfind == INVALID_HANDLE_VALUE) {
        fprintf(stderr,
                "[ERROR] No .reg backup files found in C:\\SnapVM_Display_Backup\\.\n"
                "        If Windows cannot boot in 3D mode, use SnapVM Studio's\n"
                "        'Relaunch Safe 2D Boot (-vga std)' option.\n");
        return 1;
    }

    int imported = 0;
    int failed = 0;
    do {
        if ((fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) != 0) {
            continue;
        }
        wchar_t full_path[512];
        wchar_t reg_args[1024];
        _snwprintf(full_path, (sizeof(full_path) / sizeof(full_path[0])) - 1,
                   L"%ls\\%ls", SNAPVM_BACKUP_DIR_W, fd.cFileName);
        full_path[(sizeof(full_path) / sizeof(full_path[0])) - 1] = L'\0';

        _snwprintf(reg_args, (sizeof(reg_args) / sizeof(reg_args[0])) - 1,
                   L"import \"%ls\"", full_path);
        reg_args[(sizeof(reg_args) / sizeof(reg_args[0])) - 1] = L'\0';

        char fp_utf8[512];
        wide_to_utf8(full_path, fp_utf8, sizeof(fp_utf8));
        DWORD exit_code = 1;
        if (run_reg_exe(reg_args, &exit_code)) {
            printf("  [OK] Imported %s\n", fp_utf8);
            imported++;
        } else {
            fprintf(stderr, "  [ERROR] Failed to import %s (exit=%lu)\n",
                    fp_utf8, (unsigned long)exit_code);
            failed++;
        }
    } while (FindNextFileW(hfind, &fd));

    FindClose(hfind);

    if (imported == 0 || failed > 0) {
        fprintf(stderr, "[ERROR] Restore finished with %d imported, %d failed.\n",
                imported, failed);
        return 1;
    }

    printf("\n[DONE] Restored %d registry backup file(s). Reboot Windows 7 to apply.\n", imported);
    return 0;
}

static void print_usage(void) {
    printf("SnapVM Studio Windows 7+ x64 Ultrawide Resolution Tool (snapvm_res.exe)\n");
    printf("Usage:\n");
    printf("  snapvm_res.exe list                              Enumerate active adapters & EDS_RAWMODE modes\n");
    printf("  snapvm_res.exe set <width> <height> [--no-revert] Validate (CDS_TEST), apply & 15s auto-revert\n");
    printf("  snapvm_res.exe probe                             Read-only CCD + vm3dmp registry + raw ceiling\n");
    printf("  snapvm_res.exe register-ultrawide                [Admin] Backup & register ultrawide Resolution.N\n");
    printf("  snapvm_res.exe restore                           [Admin] Restore C:\\SnapVM_Display_Backup\\*.reg\n");
}

int main(int argc, char **argv) {
    if (argc < 2) {
        print_usage();
        return 1;
    }
    if (ascii_stricmp(argv[1], "list") == 0) {
        return cmd_list();
    }
    if (ascii_stricmp(argv[1], "set") == 0) {
        return cmd_set(argc, argv);
    }
    if (ascii_stricmp(argv[1], "probe") == 0) {
        return cmd_probe();
    }
    if (ascii_stricmp(argv[1], "register-ultrawide") == 0) {
        return cmd_register_ultrawide();
    }
    if (ascii_stricmp(argv[1], "restore") == 0) {
        return cmd_restore();
    }
    if (ascii_stricmp(argv[1], "-h") == 0 ||
        ascii_stricmp(argv[1], "--help") == 0 ||
        ascii_stricmp(argv[1], "/?") == 0) {
        print_usage();
        return 0;
    }

    fprintf(stderr, "[ERROR] Unknown command: %s\n\n", argv[1]);
    print_usage();
    return 1;
}
#else
int main(void) {
    fprintf(stderr,
            "snapvm_res.c targets Windows x64 (compile with x86_64-w64-mingw32-gcc -O2 -s -Wall -Wextra -o snapvm_res.exe snapvm_res.c -lgdi32 -luser32 -ladvapi32).\n");
    return 1;
}
#endif
