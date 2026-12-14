# SnapVM Studio — Architecture Rules & Hard Guardrails

These invariants are mandatory for every change to SnapVM Studio and are enforced automatically by `RegressionContractTest.kt` and `.github/workflows/snapvm-ci.yml`.

## 1. Native Binaries, SDK Target & Signing
- **NEVER touch, move, overwrite, or delete any file inside `app/src/main/jniLibs/`.**
- **NEVER change `targetSdk = 28` or `applicationId` in `app/build.gradle.kts`.**
- **Debug signing & keystore**: Preserve persistent `app/snapvm-dev.jks` signing verification and never alter `signingConfigs` or `debug.keystore` compatibility.
- **Branding**: Use `[SNAPVM-X11]` everywhere. Zero `[WINLATOR-X11]` or `Winlator X11` strings are permitted in `app/src/main/`.
- **No Winetricks**: NEVER add `winetricks` or any bash-based verb runner anywhere in `app/src/main/`.

## 2. Wine Prefix & Registry Integrity
- **Zero pre-boot `.reg` writes**: No component (theme, X11, audio, fonts, DLL overrides, internet settings, app profiles) may create or modify `system.reg`, `user.reg`, or `userdef.reg` before `WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)` returns `true` (`system.reg >= 50_000` bytes AND `#arch=win64` in the first 10 lines).
- **Safe prefix repair**: When `system.reg` is missing, `< 50_000` bytes, or lacks `#arch=win64`:
  1. Restore the latest healthy checkpoint from `<prefixDir>/.reg_backups/` if available.
  2. Otherwise delete ONLY `system.reg`, `user.reg`, `userdef.reg`, `.update-timestamp`, `*.reg.tmp`, and `*.reg.bak` — **ALWAYS preserve `drive_c/` and `dosdevices/`**.
  3. Run `WINEARCH=win64 wineboot --init` (with `WINEDLLOVERRIDES="mscoree,mshtml=d"` ONLY on this init step) + resolved `wineserver -w`.
- **Runtime migration stamping**: Persist `runtimeId`, `wineVersion`, `box64Version`, and `schemaVersion = 2` in `<prefixDir>/.snapvm_meta.json`. On runtime switch or version upgrade, snapshot healthy `.reg` files into `.reg_backups/` (keep 5 newest), run `wineboot -u` + `wineserver -w`, and update `.snapvm_meta.json`.
- **Suppress hanging crash dialog**: On valid `#arch=win64` prefixes, keep `[Software\\Wine\\WineDbg]` `"ShowCrashDialog"=dword:00000000` in `user.reg`.

## 3. Dynamic ELF Discovery (Wine 9.x / 10 / 11+ Unified WoW64 / Proton)
- Resolve `wine` and `wineserver` strictly through `WineEngineFutureGuard.resolveWineBinary(wineRoot)` and `WineEngineFutureGuard.resolveWineserverBinary(wineRoot)`.
- Verify ELF magic (`7F 45 4C 46`) and call `setExecutable(true, false)` before every launch.
- **Zero hardcoded `wineserver.elf` strings are permitted outside `WineEngineFutureGuard.kt`.**

## 4. Verified GPU / Vulkan Fallback Chain
- Probe host page size via `Os.sysconf(OsConstants._SC_PAGESIZE)` and step down cleanly through:
  1. **Turnip Vulkan** (ONLY if Khronos `libvulkan.so.1`, `freedreno_icd.json`, and its referenced `.so` are all valid ELFs on disk).
  2. **System Vulkan** (`vulkan_system` -> `/system/lib64/libvulkan.so`, unsetting `VK_ICD_FILENAMES`/`VK_DRIVER_FILES`).
  3. **WineD3D OpenGL** (`d3d9,d3d10,d3d10_1,d3d10core,d3d11,d3d12,d3d12core,dxgi=b`).
  4. **Software GL**.
- **NEVER pair `loader=khronos` with `icd=none`.** Always show the verified active tier on the Viewer badge.

## 5. App Launch, Working Directory & Architecture Safety
- **NEVER pass `.zip` archives to `wine`**: extract DLL packs (`OpenAL Soft`, `CNC-DDraw`, `DXVK`, `VKD3D-Proton`) into `drive_c/windows/system32/` (64-bit) & `drive_c/windows/syswow64/` (32-bit); extract portable app `.zip`s into `drive_c/Program Files/<AppName>/` and launch the main `.exe`.
- **NEVER pass ARM64 Windows PE (`Machine == 0xAA64`) executables to `wine`**: parse the PE Machine header pre-launch and block immediately with a clear error message.
- **Always set `ProcessBuilder.directory(...)` to the target `.exe`'s parent directory** and respect quoted paths with spaces.
- **Launch Command Prompt via `wineconsole.exe cmd`** so an interactive X11 console window stays open on Android.
- **Guard GStreamer/Media Foundation**: When native `libgstreamer-1.0.so` / `libgstvideo-1.0.so` are absent or launching browsers/Electron apps, append `mfplat,mfreadwrite,winegstreamer=d` to `WINEDLLOVERRIDES`.
