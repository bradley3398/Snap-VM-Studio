# SnapVM Studio — Architecture Rules & Hard Guardrails (2026)

These invariants are mandatory for every change to SnapVM Studio and are enforced automatically by `RegressionContractTest.kt` and `.github/workflows/snapvm-ci.yml`.

## 1. Native Binaries, SDK Target, Permanent Signing & Zero-LLM Policy
- **NEVER touch, move, overwrite, or delete any file inside `app/src/main/jniLibs/`.**
- **NEVER change `targetSdk = 28` or `applicationId` (`com.aistudio.snapvmstudio.kxmpzq`) in `app/build.gradle.kts`.**
- **Permanent signing token**: Pin the permanent certificate SHA-256 in `app/signing-fingerprint.txt` and enforce `:app:verifyPermanentSigningKey` before every `preBuild` / `assembleDebug` / `assembleRelease`. Never modify `signingConfigs` or `debug.keystore` compatibility.
- **Branding**: Use `[SNAPVM-X11]` everywhere. Zero `[WINLATOR-X11]` or `Winlator X11` strings are permitted in `app/src/main/`.
- **No Winetricks**: NEVER add `winetricks` or any bash-based verb runner anywhere in `app/src/main/`.
- **Zero Local LLM Weights & Safe Snappy Hybrid AI**: Snappy Offline MUST remain 100% deterministic Kotlin (< 1 MB, zero GGUF/local LLM weights). Snappy Online uses only the lightweight Gemini REST API over HTTPS (`BuildConfig.SNAPPY_API_KEY` / `SNAPPY_API_KEY_BACKUP` via GitHub Secrets or optional user key override; ZERO hardcoded keys) and MUST return strictly whitelisted action IDs mapped to verified local Kotlin repair executors — NEVER raw shell commands or raw registry text.
- **No copyrighted DLLs in repo**: Never commit Microsoft OS DLLs or scrape sketchy DLL websites.

## 2. Concurrency, Atomic Writes & Wine Prefix Registry Integrity
- **Atomic writes + Per-container Mutex**: Use `ContainerLockManager.atomicWriteText` / `atomicCopy` + `withContainerLock(containerId)` for all `.reg`, `.json`, `box64rc`, `dxvk.conf`, and `.snaprecipe` files.
- **Proton symlink safety**: Always call `ContainerLockManager.unlinkBeforeWrite(target)` before writing native DLLs into `system32` / `syswow64` so read-only Proton prefix symlinks are safely replaced.
- **Zero pre-boot `.reg` writes**: No component (theme, X11, audio, fonts, DLL overrides, internet settings, app profiles) may create or modify `system.reg`, `user.reg`, or `userdef.reg` before `WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)` returns `true` (`system.reg >= 50_000` bytes AND `#arch=win64` in the first 10 lines).
- **Safe prefix repair**: Restore newest healthy `.reg_backups/` checkpoint first; otherwise delete ONLY `.reg` hives and `.update-timestamp` (strictly preserving `drive_c/` and `dosdevices/`), run `WINEARCH=win64 wineboot --init` (`WINEDLLOVERRIDES="mscoree,mshtml=d"` ONLY during init) + resolved `wineserver -w`.
- **Suppress hanging crash dialog**: On valid `#arch=win64` prefixes, keep `[Software\\Wine\\WineDbg]` `"ShowCrashDialog"=dword:00000000` in `user.reg`.

## 3. Dynamic ELF Discovery, Strict Runtime Isolation & Translators
- Resolve `wine` and `wineserver` strictly through `WineEngineFutureGuard.resolveWineBinary(wineRoot)` and `WineEngineFutureGuard.resolveWineserverBinary(wineRoot)`.
- **Zero hardcoded `wineserver.elf` strings are permitted outside `WineEngineFutureGuard.kt`.**
- **Strict Vanilla/Proton `WINEDLLPATH` isolation**: Set `WINEDLLPATH` and `LD_LIBRARY_PATH` strictly to the active runtime root so Vanilla Wine and Proton never mix DLLs.
- Support Box64 (`box64rc` / `BOX64_RCFILE`) and FEXCore/ARM64EC `HODLL` (`box64cpu.dll`, `libwow64fex.dll`, `libarm64ecfex.dll`) cleanly.

## 4. Verified 5-Tier GPU / Vulkan Stack & Auto-Gated BCn
- Probe host page size (`_SC_PAGESIZE`), Vulkan API version (`1.1` vs `1.3+`), and live extensions (`VK_EXT_graphics_pipeline_library`, `VK_EXT_robustness2`, `VK_KHR_push_descriptor`, `VK_EXT_map_memory_placed`).
- **NEVER pair `loader=khronos` with `icd=none`.**
- **NEVER enable software BCn emulation on Qualcomm Adreno GPUs** (`DISABLE_BCN=all` on Adreno; enable BCn + Mali spec-constant fix on Mali/Xclipse/PowerVR).
- Gate `VKD3D-Proton` strictly on Vulkan 1.3 + `VK_EXT_robustness2` + `VK_KHR_push_descriptor`; step down to `DXVK-Sarek` on Vulkan 1.1; route D3D1–7 via `D7VK` / `CNC-DDraw`.

## 5. App Launch, Working Directory & Architecture Safety
- **NEVER pass `.zip`, `.cab`, or ARM64 Windows PE (`Machine == 0xAA64`) to `wine`.**
- **Always set `ProcessBuilder.directory(...)` to the target `.exe`'s parent directory** and respect quoted paths with spaces.
- **Launch Command Prompt via `wineconsole.exe cmd`.**
- **Guard GStreamer/Media Foundation**: When native `libgstreamer-1.0.so` / `libgstvideo-1.0.so` are absent and `userProvidedNativeMf=false`, append `mfplat,mfreadwrite,winegstreamer=d` to `WINEDLLOVERRIDES`.
