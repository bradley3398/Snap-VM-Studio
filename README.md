<div align="center">

<img src="docs/assets/logo.png" alt="SnapVM Studio Logo" width="116" height="116" />

# SnapVM Studio v79.0.0 (Build 79)

### Universal Android Virtualization • Full QEMU 11.2.0 • SnapVM Linux • SnapVM Compatibility Layer (Wine/Proton ARM64EC)

**Independent Open-Source Project by Bradley Callison / Rural ERides**

[![Website](https://img.shields.io/badge/Website-bradley3398.github.io%2FSnap--VM--Studio-00B4D8?style=for-the-badge&logo=googlechrome&logoColor=white)](https://bradley3398.github.io/Snap-VM-Studio/)
[![Latest Release](https://img.shields.io/github/v/release/bradley3398/Snap-VM-Studio?style=for-the-badge&color=10B981&label=Download%20v79.0.0)](https://github.com/bradley3398/Snap-VM-Studio/releases/latest)
[![License: GPL-2.0](https://img.shields.io/badge/License-GPL--2.0--only-34D399?style=for-the-badge&logo=gnu&logoColor=white)](GPLv2_SOURCE_OFFER.md)
[![16 KB Aligned](https://img.shields.io/badge/Android%2015--17-16%20KB%20ELF%20Aligned-38BDF8?style=for-the-badge&logo=android&logoColor=white)](#build--verification)
<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22com.aistudio.snapvmstudio.kxmpzq%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fbradley3398%2FSnap-VM-Studio%22%2C%22author%22%3A%22Bradley%20Callison%22%2C%22name%22%3A%22SnapVM%20Studio%22%7D"><img src="docs/assets/badge-obtainium.svg" alt="Get it on Obtainium" height="28" /></a>

[GitHub Pages Site](https://bradley3398.github.io/Snap-VM-Studio/) • [Trust & Verification](#trust-provenance--honest-expectations) • [Hardware Matrix](#verified-hardware-matrix) • [Architecture](#architecture-overview) • [Resource Focus](#resource-focus-adpf--gamestate) • [GPLv2 & Legal](#gplv2--trademark-compliance)

</div>

---

**SnapVM Studio v79.0.0** is a rootless, cyber-obsidian Android studio uniting **Full QEMU 11.2.0**, **SnapVM Linux** (Debian, Arch, Fedora, Alpine with XFCE4/LXQt/MATE), **SnapVM Compatibility Layer** (Wine/Proton ARM64EC + Box64/FEXCore), **SnapVM Display** (X11R6 DPMS/dirty-rect/debounced RANDR), **SnapVM Audio** (PulseAudio TCP loopback), and **SnapUEFI** — engineered to adapt automatically from 3 GB budget phones to 16 GB+ flagships and x86_64 Chromebooks.

## What's New in v79.0.0

- **Universal Android Device Support (`UniversalDeviceProfileEngine`):** Multi-ABI routing (`arm64-v8a`, `x86_64`, graceful `armeabi-v7a` capability banner), dynamic **Lite / Standard / Ultra** RAM & CPU scaling, and universal zero-crash GPU routing across Adreno, Mali/Immortalis, Samsung Xclipse (RDNA), PowerVR, and Intel/AMD.
- **Real Android Resource Focus (`SnapResourceFocusEngine`):** Play-Policy-compliant ADPF (`PerformanceHintManager`), `Window.setSustainedPerformanceMode`, Android 13+ `GameManager.setGameState`, live thermal headroom monitoring, internal cache reclamation, and one-tap deep links to DND / Battery / Developer Options + optional ADB/Shizuku guide.
- **Full QEMU 11.2.0 Pipeline & Capability Prober:** Runtime `--version`, `-accel help`, `-audiodev help`, and `-device help` probing (`Qemu112CapabilityEngine`) plus automated `.github/workflows/build-qemu-11-2-android.yml` and dated GPLv2 patches in `qemu-patches/11.2.0/`.
- **Authentic Microsoft Themes Across UI, Wine & Linux:** Official palettes for Windows 95 Classic (`#008080` teal & 3D bevel), Windows XP Luna, Windows 7 Aero Glass, Windows 8.1 Metro, Windows 10 Fluent Dark (`#0078D7`), and Windows 11 Mica Dark (`#60CDFF`), plus Cyber Obsidian & Rural Blue-Green.
- **First-Party Branding & Legal Compliance:** New in-app **Legal, Open-Source Licenses & Non-Affiliation Clause** screen mirrored at `THIRD_PARTY_NOTICES.md`, `DISCLAIMER.md`, and `GPLv2_SOURCE_OFFER.md`.
- **Smooth Touch, Rotation & Diagnostics:** Unified touch gesture handling, instant orientation wallpaper repainting, scrollable Pure Fullscreen Quick Menu, fixed Snapdragon 8 Elite `Prime:2 Perf:6` CPU clustering, and truthful `[SNAPVM-GPU]` + `[SNAPVM-DEVICE]` boot telemetry.

---

## Universal Device Compatibility Matrix

| Tier | Host RAM | QEMU RAM Cap | vCPUs / TB-Size | Recommended Desktop | GPU Routing Highlights |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Lite** | 3–4 GB | `≤ 40%` (max 1.5 GB) | 2 vCPUs • `tb=128` | LXQt (compact caches) | Single-engine focus enforced |
| **Standard** | 6–8 GB | `≤ 55%` (max 4 GB) | P-Core cap • `tb=256` | XFCE4 | Balanced Box64 / FEXCore |
| **Ultra** | 12+ GB | `≤ 60%` (max 8 GB) | Big-Core SMP • `tb=512` | XFCE4 + 21:9 3440×1440 | Turbo translator + AVF/pKVM Tier 0 check |

| GPU Family | Default Route | Adreno `/dev/kgsl-3d0` Probed? | Notes |
| :--- | :--- | :--- | :--- |
| **Qualcomm Adreno (6xx/7xx/8xx)** | Turnip Vulkan ICD + Zink (`snap-gpu-run`) | Yes (guarded) | Falls back safely to VirGL or `llvmpipe` if blocked by SELinux |
| **ARM Mali / Immortalis** | Native System Vulkan / Verified VirGL | **Never** | Zero KGSL probing or crash risk |
| **Samsung Xclipse (RDNA)** | Native System Vulkan / Verified VirGL | **Never** | Safe AMD RDNA routing |
| **Imagination PowerVR** | Native System Vulkan / `llvmpipe` | **Never** | Safe fallback guarantee |
| **Intel / AMD (x86_64 Chromebooks)** | Native Vulkan / `llvmpipe` | **Never** | Routed to `snapvm-runtime-x86_64` pack |

---

## Trust, Provenance & Honest Expectations

### Verify Build Provenance
Each release APK (and Play AAB when signed with release secrets) publishes `SHA256SUMS.txt`, the active signing certificate SHA-256 in release notes, and a GitHub Artifact Attestation signed via Sigstore/OIDC (`actions/attest-build-provenance`):

```bash
gh attestation verify SnapVM-Studio-v79.0.0-arm64-v8a.apk --repo bradley3398/Snap-VM-Studio
```

### Plain-English Install Notes
- **Why Android warns about an older target SDK (`targetSdk = 28`):** Android 10+ enforces W^X rules that block apps targeting newer API levels from executing bundled binaries directly via `execve()` from `nativeLibraryDir`. Keeping `targetSdk = 28` allows rootless execution of QEMU, Box64, and native helpers without root or workarounds — every bundled `.so` is still verified 16 KB ELF page-aligned for Android 15–17.
- **Why the APK is ~428 MB:** SnapVM Studio bundles all three runtimes offline so you can install once without external installer scripts: Full QEMU 11.2.0 (`aarch64`, `x86_64`, `x86_64-vmvga`, `i386`, `qemu-img`) + DXVK-Native/AAudio, SnapVM Linux integration helpers, Wine/Box64 runtime libraries, and firmware ROM packs.

### Honest Expectations
- **QEMU 11.2.0 TCG (full OS emulation, e.g. Windows 7 Aero Glass):** Uses software CPU translation on ARM64 without kernel KVM access. Expect desktop-usable responsiveness for productivity, legacy apps, and Aero Glass UI — not native-speed modern AAA gaming.
- **Wine / Proton ARM64EC (non-QEMU containers):** Runs directly against Android's kernel and native display/audio with zero QEMU overhead, so supported Windows apps and lighter PC games are substantially faster than full OS emulation.
- **AVF / pKVM availability:** Hardware virtualization depends on OEM firmware and kernel capability flags exposed on the device; Qualcomm devices commonly expose limited guest/unprotected AVF capabilities, so SnapVM Studio automatically defaults to verified rootless engines.

---

## Verified Hardware Matrix

| Device | SoC / GPU | Android / Build | Verified Lanes & Notes | Status |
| :--- | :--- | :--- | :--- | :--- |
| **Samsung Galaxy S25+ (`SM-S936U`)** | Snapdragon 8 Elite / Adreno 8xx | Android 15–17 (16 KB check passing) | Full QEMU 11.2.0 `vmvga.vgpu=9` + SnapQGE + Win7 Aero (`vm_15`), SnapVM Linux, Wine/Box64 | **Verified** |
| **Other Adreno 6xx/7xx/8xx Phones** | Qualcomm Adreno | Android 10–17 | Turnip Vulkan + Zink route with automatic `llvmpipe`/VirGL fallback | Community reports welcome |
| **ARM Mali / Immortalis / Samsung Xclipse** | Mali / RDNA | Android 10–17 | Guarded zero-KGSL route using native system Vulkan / VirGL | Community reports welcome |
| **x86_64 Chromebooks / Tablets** | Intel / AMD | ChromeOS / Android | Native Vulkan / `llvmpipe` routing | Community reports welcome |

---

## Architecture Overview

1. **Full QEMU 11.2.0 (`aarch64`, `x86_64`, `qemu-img`):** Dynamic MTTCG big-core SMP, `virtio-scsi` / `virtio-blk` FUA optimization, `virtio-gpu`, `virtio-sound`, `virtio-9p`, `usb-redir`, `zstd` qcow2, QMP snapshots, 64-bit `SnapUEFI`, and legacy SeaBIOS compatibility (handling upstream 11.2.0 dropping 32-bit EDK2).
2. **SnapVM Linux:** Rootless PRoot execution for Debian 13, Arch Linux, Fedora, and Alpine with instant Warm Boot, GTK3/XFWM4 theme self-healing, Firefox hardening, hot-synced DNS, and PulseAudio TCP loopback.
3. **SnapVM Compatibility Layer (Wine / Proton ARM64EC):** Direct X11R6 streaming with zero QEMU overhead, Box64/FEXCore failover, authentic Microsoft `Control Panel\Colors` registry sync, and unified touch input.

## Resource Focus (ADPF & GameState)

Tap **Resource Focus** in the session Quick Menu or **Settings** to engage real Android platform performance APIs:
- **ADPF (`PerformanceHintManager`)** hint session (API 31+)
- **`Window.setSustainedPerformanceMode(true)`** when supported by the OEM power HAL
- **`GameManager.setGameState(MODE_GAMEPLAY_UNINTERRUPTIBLE)`** on Android 13+ (API 33+)
- **Thermal Headroom (`PowerManager.getThermalHeadroom` / listener)** adjusting UI polling before throttling
- **Internal Reclamation** flushing expendable caches and pausing idle SnapVM engines
- **Background Focus Checklist** deep-linking to Do Not Disturb, App Battery Settings, and Developer Options — **zero banned permissions, zero fake RAM boosters.**

## Custom QEMU 11.2.0 Android Build Pipeline

Automated builds live in `.github/workflows/build-qemu-11-2-android.yml` using Android NDK r27c + Meson with strict 16 KB page alignment (`-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384`). See `qemu-patches/11.2.0/` for the dated GPLv2 patch series and `build-qemu-11.2.0-android.sh`.

## Build & Verification

```bash
./gradlew :app:verifyPermanentSigningKey :app:verify16KbAlignment :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
bash scripts/check_16kb_alignment.sh app/build/outputs/apk/debug/app-debug.apk
bash scripts/check_16kb_alignment.sh app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
bash scripts/verify_test_apk_hygiene.sh app/build/outputs/apk/debug/app-debug.apk app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
bash scripts/verify_apk_fingerprint.sh app/build/outputs/apk/debug/app-debug.apk app/signing-fingerprint.txt
```

## GPLv2 & Trademark Compliance

SnapVM Studio is licensed under **GNU GPL-2.0-only** and authored independently by **Bradley Callison / Rural ERides**. It is **not affiliated with, sponsored by, or endorsed by** QEMU, WineHQ, Valve, Microsoft, Google, Canonical, Arch Linux, Debian, Fedora, Alpine, Termux, or Winlator.

- [GPLv2 Source Availability Offer](GPLv2_SOURCE_OFFER.md)
- [Third-Party Notices & License Ledger](THIRD_PARTY_NOTICES.md)
- [Trademark, Non-Affiliation & Hardware Disclaimer](DISCLAIMER.md)
- [QEMU 11.2.0 Android Patches](qemu-patches/11.2.0/README.md)
