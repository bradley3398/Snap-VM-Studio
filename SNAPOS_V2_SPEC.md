# SNAPVM STUDIO v2.0 — COMPLETE UNABRIDGED ALL-IN-ONE APEX SPECIFICATION

> Authoritative 13-section architectural blueprint locked in repository for SnapVM Studio v2.0
> (Multi-Container Linux OS + Wine / Proton 11 + QEMU + SnapShell + SnapAI).
> Strictly obeys `ARCHITECTURE_RULES.md`, preserves permanent signing keys, 16KB ELF page
> alignment (4KB and 16KB devices), `targetSdk = 28`, untouched `jniLibs/`, and `Dispatchers.IO`
> isolation for all PTY, socket, archive, cloning, network, and file I/O.

---

## Core Universality & Engineering Guardrails

1. **Zero Device-Specific Hardcoding**:
   - Dynamically resolve all paths via `context.filesDir`, `context.cacheDir`, and `context.applicationInfo.nativeLibraryDir`.
   - Dynamically probe CPU core frequencies/capacities via sysfs; never hardcode core indices.
   - Never force Adreno/Turnip Vulkan drivers on non-Adreno GPUs (Mali, Immortalis, Xclipse, PowerVR, Intel).
   - Never embed private API keys, tokens, or personal device paths in source or APK.
   - Never commit proprietary Valve/Steam or Microsoft binaries; fetch official bootstrappers (`steam.deb`) and open-source runtimes (`proot`, Turnip, Box64/Box86) on-demand into app-private storage.
2. **PRoot-Native Execution Model**:
   - Never rely on `systemd`, `snapd`, `flatpak` bubblewrap, `NetworkManager`, or kernel `FUSE` inside PRoot.
   - Use PRoot-native equivalents: `dbus-run-session`, `/usr/local/bin/snap-svc`, `gvfs`, and `--appimage-extract-and-run`.
3. **Engine Separation & Invariants**:
   - Preserve `bionic_proton_11_arm64ec` (`[WINE-ARM64EC-CXX-AUDIT]`, `libc++.so` quarantine fix, `curCtrlVideo` UTF-16LE `REG_LINK` fix), `bionic_proton_11_x86_64`, `bionic_vanilla_wine_x86_64`, QEMU (`SnapUEFI`/`SnapBIOS`, `SnapDrivers`, `QemuCommandBuilder.kt`), embedded `SNAPVM-X11`, and PulseAudio.

---

## 1. Universal HAL, Whole-App Sharpness, Safe Mode & Public GitHub CI
- **120 Hz Zero-Jank Jetpack Compose**: Strict 8dp rhythm, Cyber Obsidian (`#0B0F14` / `#121821`) with 1dp borders, `@Stable`/`@Immutable` states, `derivedStateOf`, `WindowSizeClass` adaptive layouts, and 48dp touch targets.
- **Boot-Loop Guard & Safe Mode**: Auto-boots `llvmpipe` + Cyber Obsidian + cleared custom overrides after 2 consecutive crashes or manual Safe Mode trigger.
- **Zero-Leak Process Watchdogs & `SnapTaskMgr`**: Unified live cross-engine process monitor and deterministic shutdown for SnapLinux, Wine/Box64/FEX, and QEMU.
- **`UniversalDeviceProfiler`**: GPU auto-routing (Adreno 6xx/7xx/8xx Turnip+Zink vs Mali/Immortalis/Xclipse System Vulkan/VirGL/llvmpipe), custom `.adpkg`/`.zip`/`.so` driver importer, dynamic E/P/Prime CPU topology, SSBS/esync/fsync/ntsync/page-size probing, RAM tiering (`<=6GB`, `8GB`, `12GB+`), OEM Phantom Process Killer guides, and GitHub CI (`.github/workflows/android-ci.yml`).

## 2. Razor-Sharp Wine / Proton 11 Engine, Driver Manager & Storage Manager
- Preserves ARM64EC Proton 11 `[WINE-ARM64EC-CXX-AUDIT]`, `libc++.so` quarantine, and `curCtrlVideo` registry sync.
- **Quiet Default `WINEDEBUG`**: Normal launches default to quiet `-all` / `err+all` (suppressing `+x11drv` drag trace spam) with a per-container **"Verbose X11/Process Debug Log"** toggle (`verboseX11DebugLog`).
- 1:1 Native X11 rendering, VSync (`vblank_mode=3`, `MESA_VK_WSI_PRESENT_MODE=mailbox`), ClearType/FreeType LCD smoothing, `LogPixels` DPI, thin shared-base runtime slots, Chromium/Electron flags, `ucrtbase.dll` check, Visual DLL Override Editor, Save Auto-Backup to `~/SnapShared/Saves`, and `SnapStorageManager` (`StatFs` 3x preflight, single-flight locks, real multi-container Linux + Wine + QEMU breakdown).

## 3. Razor-Sharp QEMU Full-System VM Overhaul & Built-In OS Catalog
- Preserves `SnapUEFI`/`SnapBIOS`, `SnapDrivers`, `QemuCommandBuilder.kt`, and `acpi=off` guards, with subtle Bradley Callison / Keep It Rural Y'all SMBIOS/firmware metadata.
- Auto-matched EDID resolution, smart display adapter routing (VirtIO-GPU 3D VirGL/Venus, QXL/VMware SVGA, VirtIO-2D/StdVGA), Verified Open-Source OS ISO Catalog (Alpine, Debian 13 Netinst, FreeDOS, ReactOS, Haiku, TinyCore), VirtIO-Net port forwarding, VirtIO-9p `~/SnapShared`, QCOW2 snapshots, QMP/HMP bridge (`snap-vm`), and LAN VNC/SPICE with PIN + QR.

## 4. Razor-Sharp SnapShell — Real Interactive Linux Terminal
- Live interactive PTY/`ProcessBuilder` terminal running `/bin/bash` or `/bin/sh` inside the selected SnapLinux PRoot container (or BusyBox/Android sh fallback) with persistent `pwd`, Up/Down history, Tab autocomplete, live stdout/stderr, red `Ctrl+C` Kill button, extra-keys toolbar, multi-tab sessions, and real executable super-commands in `/usr/local/bin/`.
- One-Tap Anonymized GitHub Diagnostic Bundle Exporter.

## 5. SnapLinux — Multi-Container Engine, Real PRoot, True-OS Plumbing & Desktop
- **A. Multi-Source ARM64 PRoot Resolver (`ensureArm64ProotBinary()`)**: Zero `EXALAB/AnLinux-Resources` URLs; checks local bundled `libproot.so`/`proot` -> `ahmed-alnassif/proot` GitHub Releases API -> `proot-me/proot` fallback + local SAF import; enforces HTTP 200 + ELF64 `EM_AARCH64` + atomic `.part` rename + `chmod 755`.
- **B. Multi-Container Linux Manager**: Unlimited independent named containers stored in `filesDir/snaplinux_containers/<container_id>/rootfs/` + `config.json` (plus backward-compatible legacy `snaplinux_rootfs/`), Local Rootfs Tarball Cache (`snaplinux_rootfs_cache`), Distros (Debian 13, Ubuntu 24.04/26.04, Alpine, Arch, Fedora, Kali + XoDos local `.tar.xz`/`.tar.gz` import), DEs (XFCE 4.20, LXQt 2.4, MATE 1.28, KDE Plasma, i3/Openbox Tiling WM, Terminal Only), and container actions (`Deploy Desktop`, `Open Shell`, `Clone`, `Snapshot`, `Settings`, `Steam Setup`, `Delete`).
- **C. Deep True-OS Plumbing & PRoot Shims**: Writable `/dev/shm` bind mount, persistent `/etc/machine-id` & `/var/lib/dbus/machine-id`, read/write `/mnt/WineDrives` bind mount, Android DNS sync, `gvfs`/`tumbler`/`librsvg`/`xdg-desktop-portal-gtk`/`xfce4-clipman`/`xfce4-notifyd`, HiDPI + FreeType LCD, universal GPU acceleration (Adreno Turnip+Zink vs Mali/Xclipse System Vulkan/VirGL/llvmpipe), PulseAudio `127.0.0.1:4713`.
- **D. Borderless Root Desktop, 4-Mode Layout Switcher & `snap-svc`**: Launch `xfwm4 --compositor=off --daemon` FIRST before `xfce4-panel`/`xfdesktop` so `_NET_WM_WINDOW_TYPE_DESKTOP` renders borderless without a framed `- [] X` window; 4 live layouts (SnapOS Flagship Win11 Centered, Classic Left Start, macOS Top Bar + Dock, Ubuntu Left Dock); `/usr/local/bin/snap-svc` daemon manager (`dbus`, `clipboard-sync`, `pulseaudio-bridge`, `ssh-server` port `2222`, `vnc-server`, `local-http`, `code-server`, `syncthing`, `snapai-server`).
- **E. Inside-Linux Power-User OS Suite**: `rofi` Spotlight (`Super+Space`), Quake drop-down terminal (`F12`), `conky` Obsidian HUD, `snapos-settings` (resolution `xrandr`, Night Light `sct`), 12 Thunar `uca.xml` right-click actions (ffmpeg converter, tesseract OCR, archive, checksum, OpenSSL encrypt, Proton/QEMU/AppImage/Android share), `snap-webapp` PWA builder, `snap-clean-cache`, and PRoot-safe `/usr/local/bin/firefox` wrapper.

## 6. Expanded Desktop App Suite, Real SnapStore, 64-Bit Steam & Gaming Stack
- Pre-installed first-boot working suite (PRoot-safe Firefox/Chromium, LibreOffice/AbiWord, Mousepad, Galculator, VLC/MPV, Ristretto, Flameshot, Thunar, Geany, htop/btop/fastfetch, yt-dlp).
- Real SnapStore driving `apt`/`apk`/`pacman`/`dnf` (`Install`, `Remove`, `Update All`, `Repair Broken Packages`) + SnapDev Stacks + Creative/Gaming/Emulator catalog.
- **64-Bit Steam + Box64/Box86 + `MangoHud`**: glibc vs musl (Alpine) compatibility check offering Debian 13 creation or Wine Proton 11 launch; runtime-fetched official Valve `steam.deb`; `/usr/local/bin/snap-steam` (`STEAMOS=1`, `STEAM_RUNTIME=1`, `PROTON_USE_WOW64=1`, `BOX64_DYNAREC=1`, `BOX86_DYNAREC=1`, `-no-cef-sandbox`, optional Turnip+Zink & `MANGOHUD=1`); Obsidian `MangoHud.conf` and `snap-gamemode`.

## 7. SnapAI — Local ARM64 Inference, MCP Bridge, LAN Offload & BYOK
- Working local ARM64 `llama-server` / Ollama on `127.0.0.1:11434`, RAM-aware GGUF catalog in app-private storage, OpenAI-compatible API, local `~/SnapShared` MCP bridge, crash log analyzer, Remote LAN server URL, and optional user-entered BYOK (never baked into APK).

## 8. SnapAPI — Native Android-to-Linux Hardware Bridge
- Loopback IPC exposing `/usr/local/bin/snap-notify`, `snap-clip`, `snap-battery`, `snap-thermals`, `snap-tts`, and `snap-open-android`.

## 9. True Fullscreen Landscape, External Monitor / DeX Mode & Global Spotlight
- True Fullscreen Immersive Landscape Mode (`WindowInsetsControllerCompat` transient bars + `SCREEN_ORIENTATION_SENSOR_LANDSCAPE`) hiding top chrome and switching to a tiny draggable auto-dimming **Floating SnapOS Pill**.
- External display scaling (`720p`..`4K`) + Phone Controller Deck trackpad + Global SnapOS Spotlight (`Super+Space`).

## 10. SnapPerf — Real-Time Telemetry, Thermal Guard & Foreground Service
- Live FPS/CPU/GPU/RAM/Battery/Thermal HUD, dynamic Eco / Balanced / Performance Turbo profiles, and persistent foreground session service.

## 11. SnapSync — Wi-Fi File Server, `.snapbox` Backups & USB-C OTG
- SnapDrop LAN HTTP UI with PIN + QR, portable `schemaVersion = 2` `.snapbox` archive export/import with `UniversalDeviceProfiler` remapping, and SAF USB-C OTG storage bridge.

## 12. SnapCapture, Automation Macros & Smart Hardware Onboarding
- Built-in X11 PNG screenshots & recording, `onBoot`/`onLaunch`/`onExit` container hooks, Workspace Recipes, and skippable SnapOS Welcome hardware diagnostics wizard.

## 13. Unified SnapOS Workspace, Invisible Theme Pipeline, Icons & Branding
- Unified dashboard switching cleanly between Saved Linux Containers, Wine/Proton 11, QEMU VMs, SnapShell, SnapStore, SnapAI, SnapSync, SnapTaskMgr, and Storage Health.
- Cross-world theme pipeline (`SnapOS-Obsidian-Rural` GTK3/GTK4/Xfwm4, `SnapOS-Icons` SVGs, generated PNG wallpaper, `rofi`/`conky`/`xfconf` XMLs) + subtle Rural Erides (`@bradleycallison`) signature branding (pre-trusted `~/Desktop/RuralErides.desktop`, quiet MOTD, opt-in About links).
