/*
 * SnapVM Studio — Open-Source Windows Guest Hardware Bridge Helper (C11)
 * License: GPL-2.0-only (zero external dependencies; standard Win32 API only).
 *
 * Reads \\.\Global\com.snapvm.hwbridge.0 via VirtIO vioserial and decodes:
 *   - 12-byte LE "SHWB" header (version=1, max payload 32768 bytes)
 *   - MSG_HOST_INFO (0x01) / MSG_BATTERY (0x02) JSON payloads
 *   - MSG_CLIPBOARD_SET (0x03) / MSG_CLIPBOARD_GUEST (0x05) UTF-8 payloads (max 16384 bytes)
 *   - MSG_GAMEPAD_XINPUT (0x04) 20-byte LE XINPUT_STATE packets
 *   - MSG_HEARTBEAT (0x7F) echo
 *
 * Build (MinGW-w64): x86_64-w64-mingw32-gcc -O2 -Wall -Wextra snapvm_hwbridge_win.c -o snapvm_hwbridge_win.exe
 * Build (MSVC):      cl /O2 /W4 snapvm_hwbridge_win.c user32.lib
 */

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#endif

#define SNAP_HWBRIDGE_MAGIC_0 'S'
#define SNAP_HWBRIDGE_MAGIC_1 'H'
#define SNAP_HWBRIDGE_MAGIC_2 'W'
#define SNAP_HWBRIDGE_MAGIC_3 'B'
#define SNAP_HWBRIDGE_VERSION 1u
#define SNAP_HWBRIDGE_HEADER_BYTES 12u
#define SNAP_HWBRIDGE_MAX_PAYLOAD 32768u
#define SNAP_HWBRIDGE_MAX_CLIPBOARD 16384u

#define MSG_HOST_INFO      0x01u
#define MSG_BATTERY        0x02u
#define MSG_CLIPBOARD_SET  0x03u
#define MSG_GAMEPAD_XINPUT 0x04u
#define MSG_CLIPBOARD_GUEST 0x05u
#define MSG_HEARTBEAT      0x7Fu

#define XINPUT_PACKET_BYTES 20u

#pragma pack(push, 1)
typedef struct SnapXInputWirePacket {
    uint32_t dwPacketNumber;
    uint16_t wButtons;
    uint8_t  bLeftTrigger;
    uint8_t  bRightTrigger;
    int16_t  sThumbLX;
    int16_t  sThumbLY;
    int16_t  sThumbRX;
    int16_t  sThumbRY;
    uint8_t  slot;
    uint8_t  connected;
    uint16_t reserved;
} SnapXInputWirePacket;
#pragma pack(pop)

_Static_assert(sizeof(SnapXInputWirePacket) == XINPUT_PACKET_BYTES,
               "SnapXInputWirePacket must be exactly 20 bytes little-endian");

static uint16_t read_le16(const uint8_t *p) {
    return (uint16_t)p[0] | ((uint16_t)p[1] << 8);
}

static uint32_t read_le32(const uint8_t *p) {
    return (uint32_t)p[0]
        | ((uint32_t)p[1] << 8)
        | ((uint32_t)p[2] << 16)
        | ((uint32_t)p[3] << 24);
}

static void write_le16(uint8_t *p, uint16_t v) {
    p[0] = (uint8_t)(v & 0xFFu);
    p[1] = (uint8_t)((v >> 8) & 0xFFu);
}

static void write_le32(uint8_t *p, uint32_t v) {
    p[0] = (uint8_t)(v & 0xFFu);
    p[1] = (uint8_t)((v >> 8) & 0xFFu);
    p[2] = (uint8_t)((v >> 16) & 0xFFu);
    p[3] = (uint8_t)((v >> 24) & 0xFFu);
}

#ifdef _WIN32
static int read_exact(HANDLE h, uint8_t *buf, DWORD count) {
    DWORD total = 0;
    while (total < count) {
        DWORD got = 0;
        if (!ReadFile(h, buf + total, count - total, &got, NULL) || got == 0) {
            return 0;
        }
        total += got;
    }
    return 1;
}

static int send_frame(HANDLE h, uint8_t msg_type, const uint8_t *payload, uint32_t len) {
    if (len > SNAP_HWBRIDGE_MAX_PAYLOAD) {
        return 0;
    }
    uint8_t hdr[SNAP_HWBRIDGE_HEADER_BYTES];
    hdr[0] = SNAP_HWBRIDGE_MAGIC_0;
    hdr[1] = SNAP_HWBRIDGE_MAGIC_1;
    hdr[2] = SNAP_HWBRIDGE_MAGIC_2;
    hdr[3] = SNAP_HWBRIDGE_MAGIC_3;
    hdr[4] = SNAP_HWBRIDGE_VERSION;
    hdr[5] = msg_type;
    write_le16(hdr + 6, 0);
    write_le32(hdr + 8, len);

    DWORD written = 0;
    if (!WriteFile(h, hdr, SNAP_HWBRIDGE_HEADER_BYTES, &written, NULL) || written != SNAP_HWBRIDGE_HEADER_BYTES) {
        return 0;
    }
    if (len > 0 && (!WriteFile(h, payload, len, &written, NULL) || written != len)) {
        return 0;
    }
    return 1;
}

static void apply_clipboard_utf8(const uint8_t *utf8, uint32_t len) {
    if (len > SNAP_HWBRIDGE_MAX_CLIPBOARD) {
        return;
    }
    int wide_len = MultiByteToWideChar(CP_UTF8, 0, (const char *)utf8, (int)len, NULL, 0);
    if (wide_len <= 0) {
        return;
    }
    HGLOBAL mem = GlobalAlloc(GMEM_MOVEABLE, ((SIZE_T)wide_len + 1u) * sizeof(WCHAR));
    if (!mem) {
        return;
    }
    WCHAR *dst = (WCHAR *)GlobalLock(mem);
    if (!dst) {
        GlobalFree(mem);
        return;
    }
    MultiByteToWideChar(CP_UTF8, 0, (const char *)utf8, (int)len, dst, wide_len);
    dst[wide_len] = L'\0';
    GlobalUnlock(mem);

    if (OpenClipboard(NULL)) {
        EmptyClipboard();
        SetClipboardData(CF_UNICODETEXT, mem);
        CloseClipboard();
    } else {
        GlobalFree(mem);
    }
}

int main(int argc, char **argv) {
    const char *port = (argc > 1) ? argv[1] : "\\\\.\\Global\\com.snapvm.hwbridge.0";
    uint8_t *payload = (uint8_t *)malloc(SNAP_HWBRIDGE_MAX_PAYLOAD + 1u);
    if (!payload) {
        fprintf(stderr, "Out of memory allocating SHWB buffer\n");
        return 1;
    }

    printf("[snapvm-hwbridge-win] listening on %s\n", port);
    for (;;) {
        HANDLE h = CreateFileA(port, GENERIC_READ | GENERIC_WRITE, 0, NULL, OPEN_EXISTING, FILE_ATTRIBUTE_NORMAL, NULL);
        if (h == INVALID_HANDLE_VALUE) {
            Sleep(1500);
            continue;
        }
        uint8_t hdr[SNAP_HWBRIDGE_HEADER_BYTES];
        while (read_exact(h, hdr, SNAP_HWBRIDGE_HEADER_BYTES)) {
            if (hdr[0] != SNAP_HWBRIDGE_MAGIC_0 || hdr[1] != SNAP_HWBRIDGE_MAGIC_1 ||
                hdr[2] != SNAP_HWBRIDGE_MAGIC_2 || hdr[3] != SNAP_HWBRIDGE_MAGIC_3) {
                fprintf(stderr, "[snapvm-hwbridge-win] invalid SHWB magic\n");
                break;
            }
            uint8_t version = hdr[4];
            uint8_t msg_type = hdr[5];
            (void)read_le16(hdr + 6); /* flags */
            uint32_t len = read_le32(hdr + 8);
            if (version != SNAP_HWBRIDGE_VERSION || len > SNAP_HWBRIDGE_MAX_PAYLOAD) {
                fprintf(stderr, "[snapvm-hwbridge-win] bad version=%u len=%u\n", version, len);
                break;
            }
            if (len > 0 && !read_exact(h, payload, len)) {
                break;
            }
            payload[len] = '\0';

            if (msg_type == MSG_HOST_INFO) {
                printf("[host_info] %s\n", (char *)payload);
            } else if (msg_type == MSG_BATTERY) {
                printf("[battery] %s\n", (char *)payload);
            } else if (msg_type == MSG_CLIPBOARD_SET) {
                apply_clipboard_utf8(payload, len);
            } else if (msg_type == MSG_GAMEPAD_XINPUT && len == XINPUT_PACKET_BYTES) {
                SnapXInputWirePacket pkt;
                memcpy(&pkt, payload, sizeof(pkt));
                printf("[xinput] slot=%u conn=%u pkt=%u btn=0x%04x lt=%u rt=%u lx=%d ly=%d rx=%d ry=%d\n",
                       pkt.slot, pkt.connected, pkt.dwPacketNumber, pkt.wButtons,
                       pkt.bLeftTrigger, pkt.bRightTrigger,
                       pkt.sThumbLX, pkt.sThumbLY, pkt.sThumbRX, pkt.sThumbRY);
            } else if (msg_type == MSG_HEARTBEAT) {
                send_frame(h, MSG_HEARTBEAT, NULL, 0);
            }
            fflush(stdout);
        }
        CloseHandle(h);
        Sleep(500);
    }
    free(payload);
    return 0;
}
#else
int main(void) {
    printf("SnapHwBridge Windows helper (SHWB v%u, XInput=%u bytes). Compile on Windows/MinGW-w64.\n",
           SNAP_HWBRIDGE_VERSION, XINPUT_PACKET_BYTES);
    return 0;
}
#endif
