# THIRD_PARTY_NOTICES.md — SnapVM Studio v79.0.0

**Independent First-Party Software:** SnapVM Studio (including **SnapVM Display**, **SnapVM Audio**, **SnapVM Linux**, **SnapVM Compatibility Layer**, and **SnapUEFI**) is an independent project by **Bradley Callison / Rural ERides**.

**Repository:** https://github.com/bradley3398/Snap-VM-Studio

## Upstream Open-Source Attribution & License Ledger

| Component | License | Role | Upstream |
| :--- | :--- | :--- | :--- |
| **QEMU 11.2.0** | `GPL-2.0-only` | Full-system virtualization core (custom Android patches in `qemu-patches/11.2.0/`) | https://gitlab.com/qemu-project/qemu |
| **PRoot** | `GPL-2.0-or-later` | Rootless userspace execution engine for SnapVM Linux | https://github.com/termux/proot |
| **Wine & Proton ARM64EC** | `LGPL-2.1-or-later` | Windows compatibility runtime | https://gitlab.winehq.org/wine/wine |
| **Mesa 3D (Turnip / Zink / LLVMpipe)** | `MIT` | Vulkan ICD & OpenGL gallium drivers | https://gitlab.freedesktop.org/mesa/mesa |
| **Box64 & FEX-Emu** | `MIT` | Dynamic x86/x86_64 binary translators for ARM64 | https://github.com/ptitSeb/box64 / https://github.com/FEX-Emu/FEX |
| **X.Org / X11R6 Protocol** | `MIT` | Display protocol powering SnapVM Display | https://www.x.org/ |
| **PulseAudio** | `LGPL-2.1-or-later` | Loopback audio transport powering SnapVM Audio | https://www.freedesktop.org/wiki/Software/PulseAudio/ |
| **TianoCore EDK2 & SeaBIOS** | `BSD-2-Clause-Patent / LGPL-3.0` | UEFI & legacy BIOS firmware images for SnapUEFI | https://github.com/tianocore/edk2 |
| **DXVK & VKD3D-Proton** | `zlib / LGPL-2.1-or-later` | Direct3D 8–12 to Vulkan translation layers | https://github.com/doitsujin/dxvk |
| **Linux Distributions (Debian / Arch / Fedora / Alpine)** | `GPL-2.0 / Mixed OSS` | User-selected guest Linux environments | Official upstream mirrors |
| **AndroidX, Jetpack Compose & Kotlin** | `Apache-2.0` | Android UI framework & runtime | https://developer.android.com/ |

All upstream copyrights and license headers remain intact. See `GPLv2_SOURCE_OFFER.md` and `DISCLAIMER.md` for full compliance details.
