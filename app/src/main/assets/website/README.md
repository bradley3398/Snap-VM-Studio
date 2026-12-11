<div align="center">

<img src="docs/assets/logo.png" alt="SnapVM Studio Logo" width="116" height="116" />

# SnapVM Studio v66.0 (Build 66)

### Native ARM64, x86_64 & i386 QEMU 11.1.4, SnapCore/SnapUEFI & Non-QEMU Wine X11 Suite for Android

**Created & Architected by Lord Bradley Callison**

[![Official Desktop Website](https://img.shields.io/badge/Desktop%20Website-bradley3398.github.io%2FSnapVM-00b4d8?style=for-the-badge&logo=googlechrome&logoColor=white)](https://bradley3398.github.io/SnapVM/)
[![Mobile App Website](https://img.shields.io/badge/Mobile%20App%20Site-mobile.html-10b981?style=for-the-badge&logo=android&logoColor=white)](https://bradley3398.github.io/SnapVM/mobile.html)
[![Latest Release](https://img.shields.io/github/v/release/bradley3398/SnapVM?style=for-the-badge&color=10b981&label=Latest%20APK)](https://github.com/bradley3398/SnapVM/releases/latest)
[![License: GPL v2](https://img.shields.io/badge/License-GPL--2.0--only-34d399?style=for-the-badge&logo=gnu&logoColor=white)](LICENSE)
[![Android 15–17 16KB](https://img.shields.io/badge/Android%2015--17-16%20KB%20Page%20Aligned-38bdf8?style=for-the-badge&logo=android&logoColor=white)](#16-kb-page-size-compliance-verification)

[Official Desktop Website](https://bradley3398.github.io/SnapVM/) • [Mobile App Site](https://bradley3398.github.io/SnapVM/mobile.html) • [12 Real Device Screenshots](#real-device-screenshots-samsung-galaxy-s25) • [v66.0 Features](#key-capabilities-in-v660) • [Hardware Matrix](#hardware-gpu-audio--bootloader-matrix) • [Build & Verify](#build-from-source)

</div>

---

**SnapVM Studio v66.0** runs desktop-class **Windows 7 (Aero Glass 3D)**, **Windows 10/11 ARM64 (with Virtual TPM 2.0 & Secure Boot)**, **Linux**, and **non-QEMU Box64/FEX-Emu Wine X11 containers** natively on Android 15–17 with **zero root** and **zero `proot`**. It bundles **134 16 KB page-aligned ARM64 native ELF shared libraries** (`139` packaged in APK) and **87 authentic BIOS, EDK2/SnapUEFI (AAVMF/OVMF), iPXE, and VGA VBIOS firmware ROMs**.

## Architecture At A Glance

| Metric | Specification |
| :--- | :--- |
| **Release Version** | **v66.0** (`versionCode = 66`, Android `compileSdk 36`, `targetSdk 36`, `minSdk 24`) |
| **Virtualization Core** | **QEMU 11.1.4** (`aarch64`, `x86_64`, `i386`, `qemu-img`) + **SnapCore / SnapAccel** (1–16 vCPU SMP, Virtual TPM 2.0, Secure Boot) + **AVF Microdroid EL2** |
| **Wine Containers (Zero QEMU)** | **Winlator X11 Server (`127.0.0.1:0`)** + **Box64 / WoWBox64 / FEX-Emu** + **Adreno Turnip / Mesa Zink / DXVK** (never routes through QEMU) |
| **Custom Firmware & Drivers** | **SnapUEFI Studio** (persistent NVRAM, legacy `0x7C00` BIOS/MBR, debugger, COM1 serial) + **SnapDrivers Studio** (ARM64 & x64) |
| **Bundled Native Binaries** | **136 ARM64 `.so` ELF libraries** — 100% verified **16 KB (`0x4000`)** aligned for Android 15–17 |
| **Bundled Firmware Pack** | **87 authentic ROMs** — TianoCore EDK2 UEFI (AAVMF/OVMF), SeaBIOS, iPXE & Video VBIOS |
| **Virtual Disk Formats** | **6 native formats** — `.qcow2`, `.raw`, `.vmdk`, `.vhdx`, `.vhd`, `.vdi` + **LUKS AES-256** encryption |
| **3D Graphics & Display** | **VirtIO-GPU 3D / VirGL / Native Context**, Mesa Turnip/Zink, QXL, VMware SVGA, Multi-Monitor (`max_outputs=2`), AGSL Retro Shaders |
| **True OS UI Themes** | **6 themes** — SnapVM Studio (`#00B4D8` & `#10B981`), Windows 95 Classic, Windows XP Luna, Windows 7 Aero Glass, Windows 11 Fluent Mica, macOS Dark |
| **License** | **GNU General Public License v2.0 (`GPL-2.0-only`)** — 100% Public & Auditable |

---

## Real Device Screenshots (Samsung Galaxy S25+)

All 12 captures below were taken live on a **Samsung Galaxy S25+ (Snapdragon 8 Elite)** running SnapVM Studio. Explore the full gallery on **[Desktop](https://bradley3398.github.io/SnapVM/#screenshots)** or the **[Mobile App UI Site](https://bradley3398.github.io/SnapVM/mobile.html#display)**.

---

## Key Capabilities in v66.0

### Non-QEMU Wine X11 Engine (Box64 / WoWBox64 / FEX-Emu)
- **True Zero-QEMU Execution**: Wine containers execute directly through native `libbox64.so` Dynarec / FEX-Emu + Android Bionic Vanilla Wine (`x86_64` `.wcp` + local `.wcp` importer) & Proton 9.0, streaming into the built-in loopback **`WinlatorXServer`** (`DISPLAY=127.0.0.1:0`) with automatic Console-to-Desktop switch on first mapped window, Box64-wrapped `wineserver -k` prefix cleanup, and recursive `libgstgl-1.0.so` quarantine — zero `proot`, zero QEMU dependency.
- **Turnip, Zink & DXVK**: Hardware Adreno Vulkan (`libvulkan_freedreno.so`) paired with Mesa Zink and DXVK/VKD3D shaders inside `CreateWineContainerWindow`.
- **3 Selectable Dark-Mode Wine Themes & Branded 16:9 Wallpaper**: Generates `snapvm_cyber_wallpaper.bmp` inside `drive_c/windows/web/wallpaper/` signed `"SnapVM Studio • By Lord Bradley Callison"`.

### SnapCore, SnapAccel, SnapUEFI & QEMU 11.1.4
- **SnapCore & SnapAccel**: 1–16 vCPU SMP scaling, **Virtual TPM 2.0**, **Secure Boot**, UFS 4.1 Direct I/O (`cache=none`, `aio=io_uring`, `discard=unmap`), and modern `-object monitor-qmp` control.
- **SnapUEFI Custom Firmware**: Persistent NVRAM, legacy **`0x7C00`** BIOS/MBR boot support, interactive debugger, **COM1** serial console, and firmware snapshots.
- **SnapDrivers Studio (ARM64 & x64)**: Packaged guest driver ISO workflows and open-source VirtIO/SVGA tooling.
- **AVF Microdroid EL2 & Specialized Engines**: Reflection-probed Android 15–17 Virtualization Framework plus Firecracker, Cloud Hypervisor, 86Box, PCem, Bochs, DOSBox-X, and TinyEMU.

---

## Hardware, GPU, Audio & Bootloader Matrix

| Engine / Arch | Machine & CPU | GPU / 3D Drivers | Firmware / Runtime | Audio & Network |
| :--- | :--- | :--- | :--- | :--- |
| **`aarch64` (QEMU)** | `virt` (`max,sve=on` / `aarch64=off`) | `virtio-gpu-gl-pci` (VirGL / Native Context), `ramfb`, `max_outputs=2` | SnapUEFI / EDK2 `QEMU_EFI.fd`, Direct Kernel, iPXE | `intel-hda` + `hda-duplex`, `virtio-net-pci` |
| **`x86_64` (QEMU)** | `q35` / `pc` (MTTCG 1–16 vCPU) | `qxl-vga`, `vmware-svga`, `virtio-gpu-gl-pci`, `std`, `cirrus` | SnapUEFI OVMF, `0x7C00` SeaBIOS, VGA VBIOS | `intel-hda` + `hda-duplex`, `e1000e`, `virtio-net-pci` |
| **`i386` (QEMU)** | `pc` (`pentium3` / `qemu32` / `max`) | `vmware-svga`, `cirrus`, `std`, `qxl-vga` | SeaBIOS Legacy BIOS, Cirrus/Bochs VBIOS, PXE ROMs | `ac97` / `sb16` / `intel-hda`, `rtl8139` / `ne2k_pci` |
| **Wine X11 (Zero QEMU)** | `Box64` / `WoWBox64` / `FEX-Emu` | `Turnip Adreno Vulkan` + `Mesa Zink` + `DXVK` | Winlator Glibc Sysroot + `WinlatorXServer` (`127.0.0.1:0`) | PulseAudio/ALSA Bridge + Loopback Local Socket |

---

## Build From Source

- **JDK 21** (Temurin / OpenJDK 21)
- **Android SDK** (`compileSdk 36`, `targetSdk 36`, `minSdk 24`)
- **Gradle 9.3.1** / Kotlin & Jetpack Compose

---

## License

Copyright © Lord Bradley Callison. Licensed under the **GNU General Public License v2.0 (`GPL-2.0-only`)**. See [`LICENSE`](LICENSE) for full terms.
