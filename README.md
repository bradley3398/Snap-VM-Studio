<div align="center">

<img src="docs/assets/logo.png" alt="SnapVM Studio Logo" width="116" height="116" />

# SnapVM Studio v73.0 (Build 73)

### Native ARM64, x86_64 & i386 QEMU 11.1.4, SnapCore/SnapUEFI & Non-QEMU Wine X11 Suite for Android

**Created & Architected by Lord Bradley Callison**

[![Official Desktop Website](https://img.shields.io/badge/Desktop%20Website-bradley3398.github.io%2FSnap--VM--Studio-00b4d8?style=for-the-badge&logo=googlechrome&logoColor=white)](https://bradley3398.github.io/Snap-VM-Studio/)
[![Mobile App Website](https://img.shields.io/badge/Mobile%20App%20Site-mobile.html-10b981?style=for-the-badge&logo=android&logoColor=white)](https://bradley3398.github.io/Snap-VM-Studio/mobile.html)
[![Latest Release](https://img.shields.io/github/v/release/bradley3398/Snap-VM-Studio?style=for-the-badge&color=10b981&label=Latest%20APK)](https://github.com/bradley3398/Snap-VM-Studio/releases/latest)
[![License: GPL v2](https://img.shields.io/badge/License-GPL--2.0--only-34d399?style=for-the-badge&logo=gnu&logoColor=white)](LICENSE)
[![Android 15–17 16KB](https://img.shields.io/badge/Android%2015--17-16%20KB%20Page%20Aligned-38bdf8?style=for-the-badge&logo=android&logoColor=white)](#16-kb-page-size-compliance-verification)

[Official Desktop Website](https://bradley3398.github.io/Snap-VM-Studio/) • [Mobile App Site](https://bradley3398.github.io/Snap-VM-Studio/mobile.html) • [12 Real Device Screenshots](#real-device-screenshots-samsung-galaxy-s25) • [v73.0 Features](#key-capabilities-in-v730) • [Hardware Matrix](#hardware-gpu-audio--bootloader-matrix) • [Build & Verify](#build-from-source)

</div>

---

**SnapVM Studio v73.0** runs desktop-class **Windows 7 (Aero Glass 3D)**, **Windows 10/11 ARM64 (with Virtual TPM 2.0 & Secure Boot)**, **Linux**, and **non-QEMU Box64/FEX-Emu Wine X11 containers** natively on Android 15–17 with **zero root** and **zero `proot`**. It bundles **134 16 KB page-aligned ARM64 native ELF shared libraries** plus `libbox64.so` and **87 authentic BIOS, EDK2/SnapUEFI (AAVMF/OVMF), iPXE, and VGA VBIOS firmware ROMs**.

## Architecture At A Glance

| Metric | Specification |
| :--- | :--- |
| **Release Version** | **v73.0** (`versionCode = 73`, Android `compileSdk 36.1`, `targetSdk 28`, `minSdk 24`) |
| **Virtualization Core** | **QEMU 11.1.4** (`aarch64`, `x86_64`, `i386`, `qemu-img`) + **SnapCore / SnapAccel** (1–16 vCPU SMP, Virtual TPM 2.0, Secure Boot) + **AVF Microdroid EL2** |
| **Wine Containers (Zero QEMU)** | **SnapVM X11 Server (`127.0.0.1:0`)** + **Box64 / WoWBox64 / FEX-Emu** + **Adreno Turnip / Mesa Zink / DXVK** (never routes through QEMU) |
| **Custom Firmware & Drivers** | **SnapUEFI Studio** (persistent NVRAM, legacy `0x7C00` BIOS/MBR, debugger, COM1 serial) + **SnapDrivers Studio** (ARM64 & x64) |
| **Bundled Native Binaries** | **136 ARM64 `.so` ELF libraries** — 100% verified **16 KB (`0x4000`)** aligned for Android 15–17 |
| **Bundled Firmware Pack** | **87 authentic ROMs** — TianoCore EDK2 UEFI (AAVMF/OVMF), SeaBIOS, iPXE & Video VBIOS |
| **Virtual Disk Formats** | **6 native formats** — `.qcow2`, `.raw`, `.vmdk`, `.vhdx`, `.vhd`, `.vdi` + **LUKS AES-256** encryption |
| **3D Graphics & Display** | **VirtIO-GPU 3D / VirGL / Native Context**, Mesa Turnip/Zink, QXL, VMware SVGA, Multi-Monitor (`max_outputs=2`), AGSL Retro Shaders |
| **True OS UI Themes** | **6 themes** — SnapVM Studio (`#00B4D8` & `#10B981`), Windows 95 Classic, Windows XP Luna, Windows 7 Aero Glass, Windows 11 Fluent Mica, macOS Dark |
| **License** | **GNU General Public License v2.0 (`GPL-2.0-only`)** — 100% Public & Auditable |

---

## Real Device Screenshots (Samsung Galaxy S25+)

All 12 captures below were taken live on a **Samsung Galaxy S25+ (Snapdragon 8 Elite)** running SnapVM Studio. Explore the full gallery on **[Desktop](https://bradley3398.github.io/Snap-VM-Studio/#screenshots)** or the **[Mobile App UI Site](https://bradley3398.github.io/Snap-VM-Studio/mobile.html#display)**.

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

## Key Capabilities in v73.0

### Non-QEMU Wine X11 Engine (Box64 / WoWBox64 / FEX-Emu)
- **True Zero-QEMU Execution**: Wine containers execute directly through native `libbox64.so` Dynarec / FEX-Emu + Android Bionic Vanilla Wine (`x86_64` `.wcp` container packages + local `.wcp` importer) & Proton 9.0, streaming into the built-in loopback **`SnapVM X11`** server (`DISPLAY=127.0.0.1:0`) with 3-layer Installed Apps Start Menu discovery, Browser/Electron compatibility shims, TLS CA & DNS network bridge, and Wine Software Hub — zero `proot`, zero QEMU dependency.
- **Turnip, Zink & DXVK**: Hardware Adreno Vulkan (`libvulkan_freedreno.so`) paired with Mesa Zink and DXVK/VKD3D shaders inside `CreateWineContainerWindow`.
- **Unified Windows 10 Dark Titlebar + 6 Modern Titlebar Themes & Branded 16:9 Wallpaper**: Generates `snapvm_cyber_wallpaper.bmp` inside `drive_c/windows/web/wallpaper/` signed `"SnapVM Studio • By Lord Bradley Callison"`.

### SnapCore, SnapAccel, SnapUEFI & QEMU 11.1.4
- **SnapCore & SnapAccel**: 1–16 vCPU SMP scaling, **Virtual TPM 2.0**, **Secure Boot**, UFS 4.1 Direct I/O (`cache=none`, `aio=io_uring`, `discard=unmap`), and modern `-object monitor-qmp` control.
- **SnapUEFI Custom Firmware**: Persistent NVRAM, legacy **`0x7C00`** BIOS/MBR boot support, interactive debugger, **COM1** serial console, and firmware snapshots.
- **SnapDrivers Studio (ARM64 & x64)**: Packaged guest driver ISO workflows and open-source VirtIO/SVGA tooling.
- **AVF Microdroid EL2 & Specialized Engines**: Reflection-probed Android 15–17 Virtualization Framework plus Firecracker, Cloud Hypervisor, 86Box, PCem, Bochs, DOSBox-X, and TinyEMU.

### Display, Audio & Android 15–17 UX
- **Blue-Cyan & Emerald Material 3 Shell** (`#0A0F14` canvas, `#101720` cards, `#00B4D8` cyan, `#10B981` emerald) plus **6 True OS Themes**.
- **Display Superpowers**: Direct Compose framebuffer streaming for both VNC and Wine X11, right-edge draggable HUD slider, Live Performance Monitor, AGSL shaders, Android 16 ARR Sync, External Display + Touchpad mode, PiP, and 44.1 kHz Intel HDA stereo audio.
- **Storage, Remote & Diagnostics**: 6 disk formats, Linked Clones, AES-256 LUKS encryption, Cloud-Init ISO builder, HTTP/HTTPS remote ISO streaming, LAN QR-Code Remote, and Live H.264 MP4 Recorder.

---

## Hardware, GPU, Audio & Bootloader Matrix

| Engine / Arch | Machine & CPU | GPU / 3D Drivers | Firmware / Runtime | Audio & Network |
| :--- | :--- | :--- | :--- | :--- |
| **`aarch64` (QEMU)** | `virt` (`max,sve=on` / `aarch64=off`) | `virtio-gpu-gl-pci` (VirGL / Native Context), `ramfb`, `max_outputs=2` | SnapUEFI / EDK2 `QEMU_EFI.fd`, Direct Kernel, iPXE | `intel-hda` + `hda-duplex`, `virtio-net-pci` |
| **`x86_64` (QEMU)** | `q35` / `pc` (MTTCG 1–16 vCPU) | `qxl-vga`, `vmware-svga`, `virtio-gpu-gl-pci`, `std`, `cirrus` | SnapUEFI OVMF, `0x7C00` SeaBIOS, VGA VBIOS | `intel-hda` + `hda-duplex`, `e1000e`, `virtio-net-pci` |
| **`i386` (QEMU)** | `pc` (`pentium3` / `qemu32` / `max`) | `vmware-svga`, `cirrus`, `std`, `qxl-vga` | SeaBIOS Legacy BIOS, Cirrus/Bochs VBIOS, PXE ROMs | `ac97` / `sb16` / `intel-hda`, `rtl8139` / `ne2k_pci` |
| **Wine X11 (Zero QEMU)** | `Box64` / `WoWBox64` / `FEX-Emu` | `Turnip Adreno Vulkan` + `Mesa Zink` + `DXVK` | Android Bionic Wine + `SnapVM X11` (`127.0.0.1:0`) | PulseAudio/ALSA Bridge + TLS/DNS Network Bridge |
| **SnapLinux (PRoot)** | Ubuntu 26.04 / Debian 13 / Arch / Fedora / Alpine / Kali | Native HiDPI X11 + XFCE 4.20 / LXQt 2.4 / MATE 1.28 / KDE | `SnapShell` POSIX PTY + `SnapStore` + `~/SnapShared` | Android DNS Sync + PulseAudio `127.0.0.1:4713` + `SnapAPI` |

---

## Universal Android Device & GPU Compatibility Matrix (v2.0)

SnapVM Studio v2.0 dynamically profiles your Android SoC (`UniversalDeviceProfiler`) at runtime—zero hardcoded device paths, zero hardcoded CPU core indices, and full support for **both 4 KB and 16 KB ELF page-size kernels**.

| GPU / SoC Family | Example Devices | Default Graphics Path | Notes |
| :--- | :--- | :--- | :--- |
| **Qualcomm Adreno 6xx / 7xx / 8xx** | Galaxy S23/S24/S25, OnePlus 11–13, RedMagic, Pixel/Fold Snapdragon | **Turnip Vulkan + Zink / DXVK** (Vortek fallback) | Optional `tu_enable_ssbo_emulation=true` toggle gated to Adreno only |
| **ARM Mali / Immortalis** | Google Pixel 7–9 (Tensor), MediaTek Dimensity 8xxx/9xxx | **Native System Vulkan + Zink** (VirGL / llvmpipe fallback) | Turnip never forced on Mali/Immortalis |
| **Samsung Xclipse (RDNA)** | Galaxy S24 / S25 Exynos, Tab S9 FE | **Native System Vulkan + Zink** | Full Vulkan WSI & 16 KB page support |
| **PowerVR / Intel / Generic** | Budget & x86_64 tablets / ChromeOS | **VirGL OpenGL ES / llvmpipe Safe Mode** | Automatic Boot-Loop Safe Mode protection |

### RAM Tier Defaults & OEM Phantom Process Killer Tips
- **<= 6 GB RAM**: 2 GB container/VM default, lightweight Alpine/XFCE profiles, compact <= 2 GB GGUF AI models.
- **8 GB RAM**: 4 GB Wine / 3 GB QEMU defaults, full XFCE/LXQt desktops, 3B–4B quantized GGUF models.
- **12 GB+ RAM**: 6 GB+ containers/VMs, multi-monitor desktop mode, 7B–8B quantized GGUF models.
- **Preventing Android 12–16 Signal 9 Child Kills**: Enable **Developer Options -> Disable child process restrictions** and set SnapVM Studio battery usage to **Unrestricted** (guided automatically per OEM inside SnapVM Studio v2.0 Welcome Wizard).

---

## Build From Source

### Prerequisites
- JDK 21 (Temurin / OpenJDK 21)
- Android SDK (`compileSdk 36.1`, `targetSdk 28`, `minSdk 24`)
- Gradle 9.3.1 / Kotlin & Jetpack Compose

### Compile & Test Locally
```bash
git clone https://github.com/bradley3398/Snap-VM-Studio.git
cd Snap-VM-Studio

# Verify 16 KB ELF alignment across all 136 native libraries
bash scripts/check_16kb_alignment.sh

# Run JVM & Robolectric unit tests
./gradlew :app:testDebugUnitTest

# Build ARM64 Release APK & Play App Bundle (AAB)
./gradlew :app:assembleRelease :app:bundleRelease
```

---

## Native Binary Source Code & GPLv2 Compliance

SnapVM Studio is released under **`GPL-2.0-only`**. Bundled native binaries and firmware ROMs originate from public open-source upstream projects:

- **QEMU 11.1.4** (`GPL-2.0-only`): https://gitlab.com/qemu-project/qemu
- **Box64 / FEX-Emu** (`MIT`): https://github.com/ptitSeb/box64 • https://github.com/FEX-Emu/FEX
- **VirGLRenderer** (`MIT`): https://gitlab.freedesktop.org/virgl/virglrenderer
- **Mesa 3D Turnip / Zink** (`MIT`): https://gitlab.freedesktop.org/mesa/mesa
- **TianoCore EDK2 UEFI** (`BSD-2-Clause-Patent`): https://github.com/tianocore/edk2
- **SeaBIOS** (`LGPL-3.0`): https://www.seabios.org/SeaBIOS
- **iPXE** (`GPL-2.0`): https://ipxe.org/

---

## Public GitHub & Google Search Indexing

- **Desktop Website**: [https://bradley3398.github.io/Snap-VM-Studio/](https://bradley3398.github.io/Snap-VM-Studio/)
- **Mobile App Website**: [https://bradley3398.github.io/Snap-VM-Studio/mobile.html](https://bradley3398.github.io/Snap-VM-Studio/mobile.html)
- **Google Sitemap + Image Index**: [docs/sitemap.xml](https://bradley3398.github.io/Snap-VM-Studio/sitemap.xml)
- **Crawler Rules**: [docs/robots.txt](https://bradley3398.github.io/Snap-VM-Studio/robots.txt)
- **Web App Manifest**: [docs/site.webmanifest](https://bradley3398.github.io/Snap-VM-Studio/site.webmanifest)
- **Auto-Deploy Workflow**: `.github/workflows/pages.yml`
- **Android CI & Release Workflow**: `.github/workflows/build.yml` & `.github/workflows/ci-release-gate.yml`

---

## License

Copyright © Lord Bradley Callison. Licensed under the **GNU General Public License v2.0 (`GPL-2.0-only`)**. See [`LICENSE`](LICENSE) for full terms.
