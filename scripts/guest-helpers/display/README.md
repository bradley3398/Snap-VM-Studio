# SnapVM Studio Ultrawide & Display Mode Guest Helpers

Opt-in guest helpers (GPL-2.0-only) staged inside `SnapDrivers.iso` under `DISPLAY/` (also copyable via `hostshare`).

## Recommended Windows 7 (`vm_15`, `vmvga.vgpu=9`) Default
- Keep a **16:9 or 16:10** guest resolution and use SnapVM's **`FIT_ASPECT`** or **`STRETCH_FILL`** scaling mode.
- **Zero automatic boot-flag or registry edits are performed on Windows 7.**

## Manual Backup / Snapshot Step (Required Before Any Registry `CustomMode` Experiment)
1. Shut down Windows 7 cleanly.
2. Take a **VM Snapshot** (or copy the `.qcow2` disk file) from SnapVM Studio's **Disks & Snapshots** tab.
3. Only then inspect modes with `PROBE_MODES_WIN7.CMD` or experiment manually. If a display mode ever fails to render, use **Relaunch Safe 2D Boot (`-vga std`)** in the Live Display Tuner or Machines menu.

## Files
- **`ULTRA_MODE_WIN10_11.PS1`** (Windows 10/11 opt-in):
  - Enumerates modes via `EnumDisplaySettings`.
  - Runs `ChangeDisplaySettingsEx(..., CDS_TEST)` first and reports exact `DISP_CHANGE_*` codes.
  - Saves previous mode to `%TEMP%\snapvm_prev_display_mode.json` and auto-reverts after **15 seconds** unless confirmed with `K`.
- **`ROLLBACK_DISPLAY_WIN.CMD`**: One-click restore of `%TEMP%\snapvm_prev_display_mode.json`.
- **`PROBE_MODES_WIN7.CMD` / `PROBE_MODES_WIN7.PS1`** (Windows 7 read-only default + opt-in test):
  - Queries `Win32_VideoController` and `EnumDisplaySettings`, writing `%TEMP%\snapvm_win7_display_modes.txt` with zero edits.
  - Optional `-TestWidth W -TestHeight H` runs `CDS_TEST`, fails loudly with the Win32 return code, applies non-persistently (`flags=0`, never modifies the registry), and auto-reverts after **15 seconds** unless confirmed with `K`.
- **`ADD_ULTRAWIDE_WIN7.CMD` / `ADD_ULTRAWIDE_WIN7.PS1`** (Windows 7 opt-in CustomMode helper, PowerShell 2.0+):
  - Backs up active VMware SVGA (`vm3dmp`) registry keys (`HKLM\SYSTEM\CurrentControlSet\Control\Video\{GUID}\0000` and `HKLM\SYSTEM\CurrentControlSet\Services\vm3dmp\Device0` if present) to `C:\SnapVM_Display_Backup\` via `reg.exe export` **before** making any edit (aborts loudly on backup failure).
  - Idempotently registers 16-px aligned ultrawide/phone-ratio modes as null-terminated ASCII `REG_BINARY` `Resolution.N` values: `1280x592`, `1560x720`, `1280x544`, `1680x720`, `2560x1080`.
  - Requires a reboot and is never run automatically by SnapVM Studio. Take a **VM Snapshot** first.
- **`RESTORE_WIN7_DISPLAY.CMD`**: One-click Administrator rollback that imports all backed-up `.reg` files from `C:\SnapVM_Display_Backup\` via `reg.exe import`. For instant host-side recovery if a display mode ever fails to render, use **Relaunch Safe 2D Boot (`-vga std`)** in SnapVM Studio.
- **`snapvm_res.exe`** (compiled from open-source `scripts/guest-helpers/snapvm_res.c` via MinGW-w64; auto-staged in `aerotools_vm_*.iso`, `SnapDrivers.iso\DISPLAY\`, and `hostshare\SnapVM_Display\`):
  - `snapvm_res.exe list` — enumerates active adapters & `EDS_RAWMODE` modes (`WxH@Hz`), highlighting ultrawide modes.
  - `snapvm_res.exe set <width> <height> [--no-revert]` — validates even dimensions within driver bounds, runs `ChangeDisplaySettingsExW(..., CDS_TEST)` with exact `DISP_CHANGE_*` reporting, applies via `CDS_UPDATEREGISTRY`, and auto-reverts after **15 seconds** unless confirmed with `Y`.
  - `snapvm_res.exe probe` — read-only probe of `QueryDisplayConfig` (CCD), active `vm3dmp` registry paths, and raw mode ceiling.
  - `snapvm_res.exe register-ultrawide` / `snapvm_res.exe restore` — Administrator-gated backup to `C:\SnapVM_Display_Backup\`, idempotent `REG_BINARY` `Resolution.N` registration (`1280x592`, `1560x720`, `1680x720`, `1920x888`, `1280x544`, `2560x1080`), and one-command restore.


