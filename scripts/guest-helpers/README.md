# SnapVM Studio `SnapHwBridge` Guest Helpers

Zero-dependency open-source guest helpers (GPL-2.0-only) connecting to the QEMU `virtserialport` **`com.snapvm.hwbridge.0`** exposed automatically by SnapVM Studio (`SnapHwBridgeClient.kt`).

## Wire Protocol (`SHWB` v1, Little-Endian)
- **Header (12 bytes):** `magic="SHWB"` (`4s`), `version=1` (`uint8`), `msgType` (`uint8`), `flags` (`uint16`), `payloadLength` (`uint32`, max `32768`).
- **Message IDs:**
  - `0x01` — `MSG_HOST_INFO`: Host hardware summary JSON (`deviceModel`, `socModel`, `gpu`, `totalRamMb`, `availableRamMb`, `appVersion`)
  - `0x02` — `MSG_BATTERY`: Live host battery telemetry JSON (`levelPercent`, `isCharging`, `plugSource`, `temperatureC`, `timestampMs`)
  - `0x03` — `MSG_CLIPBOARD_SET`: Host → Guest UTF-8 clipboard text (max `16384` bytes)
  - `0x04` — `MSG_GAMEPAD_XINPUT`: 20-byte LE `XINPUT_STATE` packet (`<IHBBhhhhBBH`: `dwPacketNumber`, `wButtons`, `bLeftTrigger`, `bRightTrigger`, `sThumbLX`, `sThumbLY`, `sThumbRX`, `sThumbRY`, `slot`, `connected`, `reserved`)
  - `0x05` — `MSG_CLIPBOARD_GUEST`: Guest → Host UTF-8 clipboard text (max `16384` bytes)
  - `0x7F` — `MSG_HEARTBEAT`: Empty keep-alive echo

## Linux Guest Setup
Device path: `/dev/virtio-ports/com.snapvm.hwbridge.0`

```bash
python3 snapvm_hwbridge_linux.py --verbose
# Live status snapshot is written to /tmp/snapvm_hwbridge_status.json
# Push guest clipboard text back to Android:
python3 snapvm_hwbridge_linux.py --send-clipboard "Hello from Linux"
```

Install `wl-copy` (Wayland) or `xclip`/`xsel` (X11) for automatic desktop clipboard sync.

## Windows Guest Setup
1. Mount **`SnapDrivers.iso`** and install the VirtIO Serial (`vioserial`) driver from `VIRTIO/`.
2. Confirm `\\.\Global\com.snapvm.hwbridge.0` is active, then run either helper:
   - **Python 3 (no build required):**
     ```cmd
     python snapvm_hwbridge_win.py --verbose
     ```
   - **Native C11 binary:**
     - MinGW-w64: `x86_64-w64-mingw32-gcc -O2 -Wall -Wextra snapvm_hwbridge_win.c -o snapvm_hwbridge_win.exe`
     - MSVC: `cl /O2 /W4 snapvm_hwbridge_win.c user32.lib`

## Self-Check / Parse a Captured Stream
Both Python scripts support offline parsing:
```bash
python3 snapvm_hwbridge_linux.py --parse-file captured_shwb.bin
python3 snapvm_hwbridge_win.py --parse-file captured_shwb.bin
```
