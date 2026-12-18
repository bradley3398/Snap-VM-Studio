# SNAPVM STUDIO v2.0 — UNIVERSAL APEX & RAZOR-SHARP ARCHITECTURE SPECIFICATION

> Authoritative 13-section architectural blueprint locked in repository for SnapVM Studio v2.0.
> All implementations MUST strictly obey `ARCHITECTURE_RULES.md`, preserve permanent signing keys,
> maintain 16KB ELF page alignment compatibility (supporting both 4KB and 16KB page-size devices),
> keep `targetSdk = 28`, keep `jniLibs/` untouched, and run all PTY, socket, archive, network,
> and file I/O strictly on `Dispatchers.IO`.

---

## Core Universality & Engineering Guardrails

1. **Zero Device-Specific Hardcoding**:
   - Never hardcode package paths; resolve dynamically via `context.filesDir`, `context.cacheDir`, and `context.applicationInfo.nativeLibraryDir`.
   - Never hardcode CPU core indices (e.g., `6,7`); probe `/sys/devices/system/cpu/cpu*/cpufreq/cpuinfo_max_freq` and `cpu_capacity` at runtime.
   - Never force Adreno/Turnip Vulkan drivers on non-Adreno GPUs (Mali, Immortalis, Xclipse, PowerVR, Intel).
   - Never embed private API keys, tokens, or personal device paths in source or docs.
2. **Engine Separation & Invariants**:
   - Preserve `bionic_proton_11_x86_64`, `bionic_vanilla_wine_x86_64`, `bionic_proton_11_arm64ec`, embedded `SNAPVM-X11`, PulseAudio, and QEMU `.so` separation.
   - Never weaken `hasHealthyWin64SystemReg`, ELF architecture routing, `c000007b` auto-heal, or GPU isolation.
3. **Zero Shortcuts / Live Production Code**:
   - Every UI button, shell command, IPC endpoint, storage probe, ISO catalog entry, and diagnostic exporter executes real runtime operations.

---

## Section 1 — Universal HAL, Whole-App Sharpness, Safe Mode & Public GitHub CI

- **120 Hz Zero-Jank Jetpack Compose Hierarchy**:
  - Strict `8.dp` spacing rhythm, obsidian surfaces (`#0B0F14` / `#121821`) with `1.dp` hairline borders, minimum `48.dp` touch targets, edge-to-edge insets, and `Modifier.testTag` on primary interactive controls.
- **Universal Device HAL (`UniversalDeviceProfiler`)**:
  - Dynamic E / P / Prime CPU core clustering via sysfs `cpuinfo_max_freq` and `cpu_capacity`.
  - `/proc/cpuinfo` and runtime capability probing for ARM64 `ssbs`, `eventfd`/esync/fsync/ntsync support, and `Os.sysconf(_SC_PAGESIZE)` (4KB vs 16KB).
  - Universal GPU routing: Adreno 6xx/7xx/8xx (Turnip / Freedreno + Vortek fallback), Mali/Immortalis/Xclipse/PowerVR/Intel (Native Vulkan / Zink / VirGL / llvmpipe).
  - RAM tiering (`<=6 GB`, `8 GB`, `12 GB+`) driving container defaults, swap/zRAM guidance, and local AI model gating.
  - OEM-specific Phantom Process Killer guidance keyed by `Build.MANUFACTURER` (Samsung, Pixel, OnePlus/OPPO/Realme, Xiaomi/MIUI/HyperOS, Nothing, Motorola, Asus, Generic Android).
- **Boot-Loop Safe Mode & Process Watchdog (`BootLoopSafeModeGuard`, `SessionProcessWatchdog`)**:
  - Tracks consecutive crashes per container and at app scope; after 2 consecutive rapid crashes, automatically boots into Safe Mode (`llvmpipe` software rasterizer, Cyber Obsidian default theme, custom user env overrides bypassed) with a prominent recovery banner.
  - Deterministic process tree teardown and loopback port cleanup for Wine, QEMU, and SnapLinux sessions.
- **Centralized Branding (`AppBrandConfig`) & Public CI (`.github/workflows/android-ci.yml`)**:
  - Single source of truth for GitHub repository links, YouTube channel (`@bradleycallison` — Rural Erides), license/credits, and version identity.
  - CI runs `:app:verifyPermanentSigningKey`, `:app:verify16KbAlignment`, `:app:testDebugUnitTest`, and `:app:assembleDebug`.
  - Universal Device & GPU Compatibility Matrix documented in `README.md`.

---

## Section 2 — ARM64EC Linker Fix, Wine/Proton v2.0 Sharpness & Storage Manager

- **Android 14 (SDK 34) ARM64EC `libc++.so` / `/system/lib64/liblog.so` Fix**:
  - Never create a `libc++.so` symlink inside `bionic_arm64_sysroot/usr/lib` or runtime `lib/` directories that shadows `/system/lib64/libc++.so` (Android platform libc++ required by `/system/lib64/liblog.so` for `_ZNSt3__112basic_stringIcNS_11char_traitsIcEENS_9allocatorIcEEE6assignERKS5_mm`).
  - Preserve `libc++_shared.so` for Termux/Bionic binaries that explicitly require `DT_NEEDED: libc++_shared.so`.
  - Quarantine stale `libc++.so` shadows across app-private library paths before launch, keep `/system/lib64` & `/vendor/lib64` ordered after app/sysroot paths, and log `[WINE-ARM64EC-CXX-AUDIT]` with paths and byte sizes.
- **Display Registry Sync & Visual Sharpness**:
  - Eliminate the `WINE-DISPLAY-CONFIG-DIAG` `curCtrlVideo=false` / `repaired=true` / `needsWineboot=true` loop by properly recognizing `ControlSet001` & `CurrentControlSet` symlink/backing entries and updating post-repair state cleanly.
  - ClearType / FreeType LCD subpixel font smoothing, host-matched `LogPixels` DPI, 1:1 native X11 surface sizing, and tear-free VSync (`vblank_mode=3`, `MESA_VK_WSI_PRESENT_MODE=mailbox`).
- **Capability-Gated Performance & Integrity Controls**:
  - Per-container toggles for ARM64 SSBS, `WINE_FAST_YIELD=1`, esync/fsync/ntsync probing, and Adreno-only `tu_enable_ssbo_emulation=true`.
  - Thin shared-base runtime slot pointers to eliminate duplicate multi-GB rootfs copies.
  - Chromium / Supermium / Electron compatibility flags (`--no-sandbox --disable-gpu --in-process-gpu`) and `ucrtbase.dll` integrity verification across `system32` and `syswow64`.
  - Visual DLL Override Editor (`WINEDLLOVERRIDES`) and automatic saves backup to `~/SnapShared/Saves`.
- **Storage & Download Integrity (`SnapStorageManager`)**:
  - `StatFs` preflight requiring `compressedBytes + (3 * unpackedEstimateBytes)` free space before downloading/extracting.
  - Startup stale lock cleanup, `try/finally` single-flight locks, immediate partial archive deletion on checksum/extraction failure, disk breakdown by category, and zstd snapshot compaction.

---

## Section 3 — QEMU Full-System Overhaul & Built-In Open-Source OS ISO Catalog

- **Verified Open-Source OS ISO Catalog (`QemuOsIsoCatalog`)**:
  - Alpine Linux (aarch64/x86_64), Debian 13 Trixie Netinst, FreeDOS 1.3/1.4, ReactOS, Haiku R1, and TinyCore Linux with SHA-256 verification and architecture/RAM recommendations.
- **Smart Display & Hardware Pipeline**:
  - Viewport-matched EDID resolution selection.
  - Smart display adapter routing: VirtIO-GPU 3D (VirGL/Venus) when GPU acceleration is supported, QXL/VMware SVGA for x86 desktop guests, VirtIO-2D / StdVGA safe fallback.
  - VirtIO-Net hostfwd port-forwarding rule builder (TCP/UDP host->guest mapping).
  - VirtIO-9p automatic mounting of `~/SnapShared` into Linux guests.
  - Live QMP/HMP Monitor bridge (`snap-vm` integration) and LAN VNC/SPICE sharing with one-time PIN & QR code.

---

## Section 4 — SnapShell Self-Contained POSIX Terminal & Super-Commands

- Self-contained PTY/POSIX environment rooted in `context.filesDir/snapshell` (zero Termux external app dependency).
- Generates `.bashrc`, `.zshrc`, `.profile`, and executable wrappers in `snapshell/bin/`:
  `snap-store`, `snap-gpu`, `snap-wine`, `snap-linux`, `snap-vm`, `snap-logs`, `snap-snapshot`,
  `snap-share`, `snap-export`, `snap-doctor`, `snap-ai`, `snap-notify`, `snap-clip`, `snap-battery`,
  `snap-tts`, `snap-open-android`, `rural`, `snapvm-about`.
- Anonymized GitHub Issue diagnostic bundle exporter scrubbing personal paths/usernames/tokens.

---

## Section 5 — SnapLinux Multi-Distro PRoot Workspaces & Dual-Pane Auto-Provisioner

- **Distro Catalog (`SnapLinuxContainerEngine`)**:
  - Ubuntu 26.04 LTS, Debian 13 Trixie, Arch Linux, Fedora, Alpine Linux, Kali Linux.
- **Desktop GUI Profiles**:
  - XFCE 4.20, LXQt 2.4, MATE 1.28, KDE Plasma, or Terminal Only.
- **Sharpness & Host Integration**:
  - Unified HiDPI (`Xft.dpi`, `GDK_SCALE`, `QT_SCALE_FACTOR`, FreeType LCD subpixel rendering).
  - Shared `~/SnapShared`, Android DNS sync (`/etc/resolv.conf`), PulseAudio (`127.0.0.1:4713`), bidirectional clipboard, and FUSE-less `snap-appimage` (`--appimage-extract-and-run`).
  - Time Machine zstd container snapshots + Dual-Pane Auto-Provisioner pipeline (live progress + scrollable log stream).

---

## Section 6 — SnapStore Package Hub & Unified SnapOS App Drawer

- **PRoot-Native Package Manager Driver (`SnapStoreAndAppHubEngine`)**:
  - Supports `apt`, `pacman`, `apk`, and `dnf` with broken-package repair commands (`dpkg --configure -a && apt-get -f install`, etc.).
  - One-tap **SnapDev Stacks** (Python/AI, Web/Node, Systems C/Rust, Java/Kotlin, Reverse-Engineering/Security) and curated Linux desktop apps.
- **Unified App Drawer & Cross-World File Handlers**:
  - Scans Linux `.desktop` entries and Wine Start Menu `.lnk`/`.desktop` entries into a single searchable `SnapOS App Drawer`.
  - Cross-world handlers for `.exe`, `.msi`, `.iso`, `.qcow2`, and `.AppImage`.
  - Generates pre-trusted `~/Desktop/RuralErides.desktop` (`gio set ... metadata::trusted true`).

---

## Section 7 — SnapAI Local Inference, MCP Bridge & Crash Analyzer

- **Local OpenAI-Compatible Runtime (`SnapAiLocalEngine`)**:
  - Manages Ollama / `llama.cpp` server on `127.0.0.1:11434` (plus optional LAN Remote AI Server offload toggle).
  - RAM & `StatFs`-aware GGUF model catalog (Qwen2.5-Coder, Llama-3.2, Phi-4-mini, Gemma-3, DeepSeek-R1-Distill).
  - Local MCP Tool Bridge scoped strictly to `~/SnapShared` (read/list/search/summarize workspace files).
  - Live Crash Log Analyzer reading Wine/QEMU/SnapLinux failure logs to pinpoint missing DLLs, linker errors, or OOM events.

---

## Section 8 — SnapAPI Loopback Android-Guest IPC Bridge

- Localhost HTTP/JSON bridge (`SnapApiBridgeServer` on `127.0.0.1`, running strictly on `Dispatchers.IO` with per-session bearer token):
  - `/v1/notify` (`snap-notify`): Posts Android notification via app notification channel.
  - `/v1/clipboard` (`snap-clip`): Reads/writes Android system clipboard.
  - `/v1/telemetry` (`snap-battery`, `snap-thermals`): Real Android `BatteryManager` + thermal/CPU stats.
  - `/v1/tts` (`snap-tts`): Android `TextToSpeech` voice output.
  - `/v1/open` (`snap-open-android`): Opens safe URLs / shared files via Android Intent chooser.

---

## Section 9 — External Display, Desktop Mode & Global Spotlight Launcher

- Adaptive multi-form-factor layout (`Compact`, `Medium`, `Expanded`) for phones, foldables, tablets, and Samsung DeX / external HDMI/USB-C monitors.
- Global `SnapSpotlightOverlay` (`Ctrl+Space` or HUD trigger): instant fuzzy search across Wine apps, SnapLinux `.desktop` apps, QEMU VMs, SnapShell commands, and `~/SnapShared` files.

---

## Section 10 — SnapPerf Power Profiles, Thermal Governor & Rich Foreground Service

- **Power Profiles (`SnapPerfPowerEngine`)**:
  - `ECO_COOL` (E-core affinity, capped frame rate, lower CPU threads),
  - `BALANCED_DAILY` (P+E cores, adaptive VSync),
  - `PERFORMANCE_TURBO` (P+Prime affinity, max threads, unlocked GPU budget with thermal guard downclocking).
- Rich foreground notification controls in `SnapVmSessionService` displaying active engine, thermal state, power profile, and quick stop/switch actions.

---

## Section 11 — SnapDrop LAN Sync, Portable `.snapbox` Bundles & USB-C OTG

- **`SnapDrop` LAN File Server (`SnapSyncAndSnapboxEngine`)**:
  - Real `ServerSocket` HTTP file drop server on `Dispatchers.IO` with one-time 6-digit PIN + QR code payload pointing directly to `~/SnapShared`.
- **Portable `.snapbox` v2 Export/Import**:
  - `schemaVersion = 2` JSON manifest + tar/zstd payload with automatic `UniversalDeviceProfiler` hardware remapping on import to a different phone/tablet.
- **Zero-Permission SAF USB-C OTG Bridge**:
  - Uses Android Storage Access Framework (`Intent.ACTION_OPEN_DOCUMENT_TREE`) to mount/copy ISOs, `.snapbox` archives, and game saves without requesting broad storage permissions.

---

## Section 12 — SnapCapture, Container Macros & Onboarding Wizard

- **Capture & Automation (`SnapCaptureAndMacrosEngine`)**:
  - Instant PNG screenshot capture into `~/SnapShared/Captures` and session frame recording pipeline.
  - Per-container lifecycle macros (`onBoot`, `onLaunch`, `onExit`) and reusable Workspace Recipes.
- **Universal Onboarding Wizard (`SnapOsWelcomeWizardSheet`)**:
  - Hardware-detected welcome flow showing probed CPU clusters, GPU vendor/driver path, RAM tier, page size (4KB/16KB), and OEM Phantom Process Killer instructions.

---

## Section 13 — Unified SnapOS Theme Engine, HUD Pill & Rural Erides Branding

- **Shared Cross-World Themes (`SnapOsThemeAndBrandingEngine`)**:
  - Synchronizes **Cyber Obsidian**, **Windows 11 Mica & Bloom**, **Rural Blue-Green**, and **Classic 95–98** across Compose UI, SnapShell ANSI palettes, Wine registry themes, GTK3/4 (`settings.ini`), Qt (`qt5ct`/`qt6ct`), Xfwm4/Openbox, and custom SVG icons.
- **Floating HUD Pill (`SnapOsHudPillOverlay`)**:
  - Compact draggable live telemetry pill (FPS, CPU/SoC temp, RAM, active GPU driver, quick Spotlight / Capture / Power Profile / Safe Mode / Panic Stop).
- **Rural Erides Brand Polish**:
  - Clean fastfetch/MOTD banner, `rural` & `snapvm-about` commands, and pre-trusted `RuralErides.desktop` shortcut linking to `https://www.youtube.com/@bradleycallison`.
