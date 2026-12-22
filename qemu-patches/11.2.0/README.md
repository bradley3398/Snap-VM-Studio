# SnapVM Studio — QEMU 11.2.0 Android Patches (`qemu-patches/11.2.0/`)

**License:** GNU General Public License v2.0 (`GPL-2.0-only`)  
**Upstream:** https://gitlab.com/qemu-project/qemu (`v11.2.0`, released December 2026)  
**Modified By:** Bradley Callison / Rural ERides (`2026-12-22`)

All upstream QEMU copyright notices are preserved verbatim. This directory holds SnapVM Studio's clean, documented Android NDK patches and cross-compilation script fulfilling GNU GPL v2 Section 2(a) & Section 3(a)/(b).

## Contents
- `0001-android-16kb-page-align.patch` — Enforces 16 KB ELF LOAD segment alignment (`max-page-size=16384`, `common-page-size=16384`) for Android 15/16/17 compatibility.
- `0002-android-bionic-audio-fd-guard.patch` — Guards Bionic `memfd`/`shm_open` fallback paths used by PulseAudio (`pa`) and VirtIO-Sound on restricted Android SELinux domains.
- `build-qemu-11.2.0-android.sh` — Reproducible NDK r27c + Meson build script producing `qemu-system-aarch64`, `qemu-system-x86_64`, and `qemu-img` packaged as `.tar.zst` with SHA-256 checksums.

## Firmware Note (QEMU 11.2.0)
Upstream QEMU 11.2.0 removed bundled 32-bit ARM and i386 EDK2 firmware images. SnapVM Studio v79 ships 64-bit `SnapUEFI` (`aarch64` / `x86_64`) and routes legacy 32-bit guests cleanly to SeaBIOS / legacy BIOS.
