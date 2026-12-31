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
