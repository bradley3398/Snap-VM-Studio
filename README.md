<div align="center">

<img src="docs/assets/logo.png" alt="SnapVM Studio Logo" width="116" height="116" />

# SnapVM Studio v27.0

### Native ARM64, x86_64 & i386 QEMU 11.1.4 Virtualization Engine for Android

**Created & Architected by Lord Bradley Callison**

[![Official Website](https://img.shields.io/badge/Official%20Website-bradley3398.github.io%2FSnapVM-0ea5e9?style=for-the-badge&logo=googlechrome&logoColor=white)](https://bradley3398.github.io/SnapVM/)
[![Latest Release](https://img.shields.io/github/v/release/bradley3398/SnapVM?style=for-the-badge&color=10b981&label=Latest%20APK)](https://github.com/bradley3398/SnapVM/releases/latest)
[![License: GPL v2](https://img.shields.io/badge/License-GPL--2.0--only-34d399?style=for-the-badge&logo=gnu&logoColor=white)](LICENSE)
[![Android 15 & 16 16KB](https://img.shields.io/badge/Android%2015%20%26%2016-16%20KB%20Page%20Aligned-38bdf8?style=for-the-badge&logo=android&logoColor=white)](#16-kb-page-size-compliance-verification)
[![QEMU 11.1.4](https://img.shields.io/badge/Engine-QEMU%2011.1.4%20ARM64-a78bfa?style=for-the-badge&logo=qemu&logoColor=white)](#native-binary-source-code--gplv2-compliance)

[Live Official Website](https://bradley3398.github.io/SnapVM/) • [12 Real Device Screenshots](#real-device-screenshots-samsung-galaxy-s25) • [v27.0 Features](#key-capabilities-in-v270) • [Hardware Matrix](#hardware-gpu-audio--bootloader-matrix) • [Build & Verify](#build-from-source) • [Google Search & Pages SEO](#public-github--google-search-indexing)

</div>

---

**SnapVM Studio** runs desktop-class **Windows 7 (Aero Glass 3D)**, **Windows 10/11 ARM64**, and **Linux** natively on Android with **zero root**, **zero Termux**, and **zero `proot`**. It ships **136 bundled 16 KB page-aligned ARM64 native ELF shared libraries** and **87 authentic BIOS, EDK2 UEFI (AAVMF/OVMF), iPXE, and VGA VBIOS firmware ROMs** compiled from open-source upstream trees.

## Architecture At A Glance

| Metric | Specification |
| :--- | :--- |
| **Virtualization Engine** | **QEMU 11.1.4** (`aarch64`, `x86_64`, `i386`, `qemu-img`) with modern `-object monitor-qmp` control |
| **Bundled Native Binaries** | **136 ARM64 `.so` ELF libraries** — 100% verified **16 KB (`0x4000`)** aligned for Android 15 & 16 |
| **Bundled Firmware Pack** | **87 authentic ROMs** — TianoCore EDK2 UEFI (AAVMF/OVMF), SeaBIOS, iPXE & Video VBIOS |
| **Virtual Disk Formats** | **6 native formats** — `.qcow2`, `.raw`, `.vmdk`, `.vhdx`, `.vhd`, `.vdi` + **LUKS AES-256** encryption |
| **3D Graphics & Display** | **VirtIO-GPU 3D / VirGL / Native Context**, Mesa Turnip/Zink, QXL, VMware SVGA, Multi-Monitor (`max_outputs=2`), AGSL Retro Shaders |
| **Live Guest Audio** | **44.1 kHz Stereo Intel HDA** (`intel-hda` + `hda-duplex`) bridged directly to Android `AudioTrack` with auto-recovery |
| **True OS UI Themes** | **6 themes** — SnapVM Studio Dark, Windows 95 Classic, Windows XP Luna, Windows 7 Aero Glass, Windows 11 Fluent Mica, macOS Dark |
| **License** | **GNU General Public License v2.0 (`GPL-2.0-only`)** — 100% Public & Auditable |

---

## Real Device Screenshots (Samsung Galaxy S25+)

All 12 captures below were taken live on a **Samsung Galaxy S25+ (Snapdragon 8 Elite)** running SnapVM Studio. View the interactive full-screen zoom gallery at **[bradley3398.github.io/SnapVM](https://bradley3398.github.io/SnapVM/#screenshots)**.

<table>
  <tr>
    <td align="center" width="25%">
      <a href="docs/screenshots/01_edit_vm_windows7_x64.jpg"><img src="docs/screenshots/01_edit_vm_windows7_x64.jpg" alt="Windows 7 x64 VM Architect" width="100%" /></a><br />
      <sub><b>01. Windows 7 x64 Architect</b></sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/screenshots/02_vm_manager_dashboard.jpg"><img src="docs/screenshots/02_vm_manager_dashboard.jpg" alt="VM Manager Dashboard" width="100%" /></a><br />
      <sub><b>02. Multi-Arch VM Dashboard</b></sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/screenshots/03_live_display_console.jpg"><img src="docs/screenshots/03_live_display_console.jpg" alt="Live Display & Edge Slider HUD" width="100%" /></a><br />
      <sub><b>03. Live Display &amp; HUD</b></sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/screenshots/04_virtual_disks_snapshots.jpg"><img src="docs/screenshots/04_virtual_disks_snapshots.jpg" alt="Virtual Disks & Snapshots" width="100%" /></a><br />
      <sub><b>04. 6 Disk Types &amp; Snapshots</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="25%">
      <a href="docs/screenshots/05_proc_telemetry_snapdragon.jpg"><img src="docs/screenshots/05_proc_telemetry_snapdragon.jpg" alt="Live /proc Snapdragon Telemetry" width="100%" /></a><br />
      <sub><b>05. Live /proc Telemetry</b></sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/screenshots/06_qemu_bundled_file_pack.jpg"><img src="docs/screenshots/06_qemu_bundled_file_pack.jpg" alt="QEMU 11.1.4 & 87 ROM Pack" width="100%" /></a><br />
      <sub><b>06. QEMU 11.1.4 &amp; 87 ROMs</b></sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/screenshots/07_hardware_driver_matrix.jpg"><img src="docs/screenshots/07_hardware_driver_matrix.jpg" alt="Hardware & Driver Matrix" width="100%" /></a><br />
      <sub><b>07. Hardware &amp; Driver Matrix</b></sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/screenshots/08_tools_and_prober.jpg"><img src="docs/screenshots/08_tools_and_prober.jpg" alt="Studio Tools & Hardware Prober" width="100%" /></a><br />
      <sub><b>08. Tools &amp; Prober</b></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="25%">
      <a href="docs/screenshots/09_vm_download_catalog.jpg"><img src="docs/screenshots/09_vm_download_catalog.jpg" alt="VM & ISO Download Catalog" width="100%" /></a><br />
      <sub><b>09. OS &amp; ISO Catalog</b></sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/screenshots/10_boot_firmware_uefi.jpg"><img src="docs/screenshots/10_boot_firmware_uefi.jpg" alt="EDK2 UEFI & 14+ Bootloaders" width="100%" /></a><br />
      <sub><b>10. UEFI &amp; 14+ Bootloaders</b></sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/screenshots/11_gpu_virgl_3d_config.jpg"><img src="docs/screenshots/11_gpu_virgl_3d_config.jpg" alt="VirtIO-GPU VirGL 3D Config" width="100%" /></a><br />
      <sub><b>11. VirtIO-GPU &amp; VirGL 3D</b></sub>
    </td>
    <td align="center" width="25%">
      <a href="docs/screenshots/12_snapdragon_profiles.jpg"><img src="docs/screenshots/12_snapdragon_profiles.jpg" alt="Snapdragon 8 Elite Tuning Profiles" width="100%" /></a><br />
      <sub><b>12. Snapdragon Profiles</b></sub>
    </td>
  </tr>
</table>

---

## Key Capabilities in v27.0

### QEMU 11.1.4 Core & Silicon Acceleration
- **Zero-Deprecation QMP Control Bus**: Uses QEMU 11's `-object monitor-qmp,id=qmp0,chardev=qmpchar0` with automatic Cold Boot recovery whenever a warm snapshot is absent.
- **UFS 4.1 Direct I/O Write Booster**: Enables `cache=none`, `aio=io_uring`, and `discard=unmap` for rapid disk writes and automatic TRIM reclamation.
- **ARM64 SVE/SME & 32-Bit ARM Mode**: Toggle Scalable Vector/Matrix extensions on ARMv9 SoCs or `aarch64=off` for legacy 32-bit ARM guests.
- **VirtIO-GPU 3D Native Context, VirGL & Multi-Monitor**: Hardware-accelerated 3D rendering (`virtio-gpu-gl-pci,max_outputs=2`) plus QXL and VMware SVGA for Windows 7 Aero Glass.

### Display, Audio & Android 16 UX
- **Right-Edge Draggable Fullscreen Slider HUD**: Slim edge pull-tab keeps 100% of the guest desktop clear until needed.
- **Full-Container Live Performance Monitor**: Covers the entire VM viewport on demand with live FPS, host `/proc` CPU/RAM metrics, thermals, and audio stream health.
- **Live 44.1 kHz Guest Audio**: Real-time PCM audio streaming from QEMU `intel-hda` to Android `AudioTrack` with automatic recovery.
- **Race-Free VNC Client**: Generation-guarded coroutine teardown prevents transient reconnect races.
- **AGSL Retro Shaders, Android 16 ARR Sync, External Display + Touchpad Mode & Picture-in-Picture**.
- **6 True OS Themes**: Instant DataStore-backed switching across SnapVM Dark, Windows 95, Windows XP Luna, Windows 7 Aero Glass, Windows 11 Fluent Mica, and macOS Dark.

### Storage, Security, Remote & Diagnostics
- **6 Virtual Disk Formats** (`.qcow2`, `.raw`, `.vmdk`, `.vhdx`, `.vhd`, `.vdi`), **Copy-on-Write Linked Clones**, **Snapshot Tree + Auto-Checkpoint**, and **LUKS AES-256 Encryption**.
- **Linux Cloud-Init ISO Generator**: Build NoCloud `cidata.iso` images directly on Android.
- **HTTP/HTTPS Remote ISO Streaming**: Boot cloud ISOs over HTTPS via QEMU `curl` blockdev without local pre-downloads.
- **LAN QR-Code Remote Desktop**, **Live Hardware H.264 MP4 Video Recorder**, **Smart Crash Analyzer with 1-Tap Auto-Fix**, and **`.snapvm` Portable Package Manager**.

---

## Hardware, GPU, Audio & Bootloader Matrix

| Guest Arch | Machine & CPU | GPU / 3D Drivers | Boot Firmware (87 ROMs) | Audio & Network |
| :--- | :--- | :--- | :--- | :--- |
| **`aarch64`** | `virt` (`max,sve=on` / `aarch64=off`) | `virtio-gpu-gl-pci` (VirGL / Native Context), `ramfb`, `max_outputs=2` | EDK2 `QEMU_EFI.fd` (AAVMF), Direct Kernel + Initrd, iPXE | `intel-hda` + `hda-duplex` (44.1 kHz), `virtio-net-pci` |
| **`x86_64`** | `q35` / `pc` (Multi-thread TCG) | `qxl-vga`, `vmware-svga`, `virtio-gpu-gl-pci`, `std`, `cirrus` | EDK2 OVMF UEFI, SeaBIOS `bios-256k.bin`, VGA VBIOS | `intel-hda` + `hda-duplex`, `e1000e`, `virtio-net-pci` |
| **`i386`** | `pc` (`pentium3` / `qemu32` / `max`) | `vmware-svga`, `cirrus`, `std`, `qxl-vga` | SeaBIOS Legacy BIOS, Cirrus/Bochs VBIOS, PXE ROMs | `ac97` / `sb16` / `intel-hda`, `rtl8139` / `ne2k_pci` |

---

## Build From Source

### Prerequisites
- JDK 17+
- Android SDK (`compileSdk 36`, `minSdk 30`)
- Gradle 8.x / Kotlin & Jetpack Compose

### Compile & Test Locally
```bash
git clone https://github.com/bradley3398/SnapVM.git
cd SnapVM

# Run JVM & Robolectric unit tests
./gradlew :app:testDebugUnitTest

# Build ARM64 Release APK & Play App Bundle (AAB)
./gradlew :app:assembleRelease :app:bundleRelease
```

### 16 KB Page-Size Compliance Verification
Verify that all 136 bundled ARM64 `.so` libraries meet Android 15 / Android 16 `0x4000` (16 KB) ELF LOAD alignment:
```bash
for f in app/src/main/jniLibs/arm64-v8a/*.so; do
  readelf -l "$f" | grep -q "0x4000" || echo "CHECK ALIGNMENT: $f"
done
```

---

## Native Binary Source Code & GPLv2 Compliance

SnapVM Studio is released under **`GPL-2.0-only`**. Every bundled native binary and firmware ROM originates from public open-source upstream projects:

- **QEMU 11.1.4** (`GPL-2.0-only`): https://gitlab.com/qemu-project/qemu
- **VirGLRenderer** (`MIT`): https://gitlab.freedesktop.org/virgl/virglrenderer
- **Mesa 3D Turnip / Zink** (`MIT`): https://gitlab.freedesktop.org/mesa/mesa
- **TianoCore EDK2 UEFI** (`BSD-2-Clause-Patent`): https://github.com/tianocore/edk2
- **SeaBIOS** (`LGPL-3.0`): https://www.seabios.org/SeaBIOS
- **iPXE** (`GPL-2.0`): https://ipxe.org/

---

## Public GitHub & Google Search Indexing

This repository ships complete GitHub Actions CI/CD and Google Search SEO configuration out of the box:

- **Live Website**: [https://bradley3398.github.io/SnapVM/](https://bradley3398.github.io/SnapVM/)
- **Google Sitemap + Image Index**: [docs/sitemap.xml](https://bradley3398.github.io/SnapVM/sitemap.xml)
- **Crawler Rules**: [docs/robots.txt](https://bradley3398.github.io/SnapVM/robots.txt)
- **Web App Manifest**: [docs/site.webmanifest](https://bradley3398.github.io/SnapVM/site.webmanifest)
- **Auto-Deploy Workflow**: `.github/workflows/pages.yml` (publishes `/docs`, verifies SEO/image files, and syncs repository homepage & topics)
- **Android CI & Release Workflow**: `.github/workflows/build.yml` (verifies 16 KB alignment, runs unit tests, builds signed APK/AAB, and publishes GitHub Releases)

To enforce public visibility and search topics from the GitHub CLI:
```bash
gh repo edit bradley3398/SnapVM \
  --visibility public \
  --homepage "https://bradley3398.github.io/SnapVM/" \
  --description "SnapVM Studio v27.0 by Lord Bradley Callison — Native ARM64 & x86_64 QEMU 11.1.4 Virtualization Engine for Android with Windows 7 Aero 3D, Windows 11 ARM & Linux" \
  --add-topic android,qemu,virtualization,windows-7,windows-11-arm,snapdragon,virgl,kvm,hypervisor,kotlin,jetpack-compose,android-16
```

---

## License

Copyright © Lord Bradley Callison. Licensed under the **GNU General Public License v2.0 (`GPL-2.0-only`)**. See [`LICENSE`](LICENSE) for full terms.
