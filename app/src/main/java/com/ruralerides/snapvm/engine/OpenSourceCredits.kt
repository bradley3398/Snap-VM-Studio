package com.ruralerides.snapvm.engine

/**
 * Upstream open-source project attribution, independent authorship notice, and GPL/LGPL written
 * source offer for SnapVM Studio.
 */
data class UpstreamCreditEntry(
    val id: String,
    val name: String,
    val spdxLicense: String,
    val repositoryUrl: String,
    val roleInSnapVm: String,
    val copyrightNotice: String
)

object OpenSourceCredits {

    const val INDEPENDENT_AUTHORSHIP_NOTICE: String =
        "SnapVM Studio is an independent Android virtualization and Windows userspace studio " +
            "created and maintained by Lord Bradley Callison. SnapVM Studio is NOT affiliated with, " +
            "endorsed by, or forked from Winlator or Vectras VM."

    const val WRITTEN_SOURCE_OFFER: String =
        "Written Source Offer (GNU GPL-2.0 / LGPL-2.1): Complete corresponding source code for " +
            "SnapVM Studio and any modified GPL/LGPL components (including QEMU binaries and " +
            "Wine/DXVK/VKD3D companion libraries) is publicly hosted at " +
            "https://github.com/bradley3398/Snap-VM-Studio and is also available on physical media or " +
            "direct written request to the maintainer (Lord Bradley Callison) for a period of at " +
            "least three (3) years from binary distribution, in compliance with GNU GPL v2 Section 3(b) " +
            "and GNU LGPL v2.1 Section 4(b)."

    val CORE_UPSTREAM_PROJECTS: List<UpstreamCreditEntry> = listOf(
        UpstreamCreditEntry(
            id = "qemu",
            name = "QEMU (qemu-system-aarch64 / x86_64 / i386 / qemu-img)",
            spdxLicense = "GPL-2.0-only",
            repositoryUrl = "https://gitlab.com/qemu-project/qemu",
            roleInSnapVm = "Full-system hardware virtualizer and MTTCG JIT engine powering VM Mode.",
            copyrightNotice = "Copyright (c) 2003-2026 Fabrice Bellard and the QEMU Project contributors."
        ),
        UpstreamCreditEntry(
            id = "wine",
            name = "Wine (Windows Compatibility Layer)",
            spdxLicense = "LGPL-2.1-or-later",
            repositoryUrl = "https://gitlab.winehq.org/wine/wine",
            roleInSnapVm = "Userspace Windows API & WoW64 compatibility runtime for SnapVM Wine Containers.",
            copyrightNotice = "Copyright (c) WineHQ Contributors."
        ),
        UpstreamCreditEntry(
            id = "box64",
            name = "Box64 (x86_64 → ARM64 Userspace Translator)",
            spdxLicense = "MIT",
            repositoryUrl = "https://github.com/ptitSeb/box64",
            roleInSnapVm = "Dynamic x86_64-to-ARM64 Dynarec binary translation and library wrapping.",
            copyrightNotice = "Copyright (c) ptitSeb and Box64 Contributors."
        ),
        UpstreamCreditEntry(
            id = "dxvk",
            name = "DXVK & DXVK-GPLAsync (Direct3D 8/9/10/11 over Vulkan)",
            spdxLicense = "zlib",
            repositoryUrl = "https://github.com/doitsujin/dxvk",
            roleInSnapVm = "Translates Direct3D 8, 9, 10, and 11 calls to native Android Vulkan.",
            copyrightNotice = "Copyright (c) Philip Rebohle (doitsujin) and DXVK Contributors."
        ),
        UpstreamCreditEntry(
            id = "vkd3d_proton",
            name = "VKD3D-Proton (Direct3D 12 over Vulkan)",
            spdxLicense = "LGPL-2.1-or-later",
            repositoryUrl = "https://github.com/HansKristian-Work/vkd3d-proton",
            roleInSnapVm = "DirectX 12 to Vulkan translation layer for modern Windows applications and games.",
            copyrightNotice = "Copyright (c) Valve Corporation & VKD3D-Proton Contributors."
        ),
        UpstreamCreditEntry(
            id = "mesa_turnip",
            name = "Mesa 3D / Freedreno Turnip Vulkan Driver",
            spdxLicense = "MIT",
            repositoryUrl = "https://gitlab.freedesktop.org/mesa/mesa",
            roleInSnapVm = "Open-source Adreno Freedreno Turnip Vulkan ICD and Mesa Zink OpenGL-on-Vulkan.",
            copyrightNotice = "Copyright (c) Mesa 3D & Freedreno Contributors."
        ),
        UpstreamCreditEntry(
            id = "wine_mono_gecko",
            name = "Wine Mono (.NET) & Wine Gecko (MSHTML)",
            spdxLicense = "MIT / MPL-2.0 / LGPL-2.1",
            repositoryUrl = "https://github.com/wine-mono/wine-mono",
            roleInSnapVm = "Open-source .NET Framework runtime and HTML/browser engine for Windows prerequisites.",
            copyrightNotice = "Copyright (c) Wine Mono & Wine Gecko Contributors (https://gitlab.winehq.org/wine/wine-gecko)."
        ),
        UpstreamCreditEntry(
            id = "termux_packages",
            name = "Termux Packages (ARM64 Bionic ELF Shared Libraries)",
            spdxLicense = "GPL-2.0-only / Apache-2.0 / MIT",
            repositoryUrl = "https://github.com/termux/termux-packages",
            roleInSnapVm = "Pre-built Android aarch64 Bionic runtime libraries (X11, FreeType, Fontconfig, GLib, libzstd) downloaded cleanly on demand.",
            copyrightNotice = "Copyright (c) Termux Contributors."
        ),
        UpstreamCreditEntry(
            id = "adrenotools_turnip",
            name = "AdrenoTools & Community Turnip Driver Maintainers",
            spdxLicense = "MIT / Apache-2.0",
            repositoryUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers",
            roleInSnapVm = "Community Qualcomm Adreno Turnip .zip driver packaging standard and live releases (whitebelyash, StevenMXZ, K11MCH1).",
            copyrightNotice = "Copyright (c) Bystander / AdrenoTools & Community Turnip Maintainers."
        ),
        UpstreamCreditEntry(
            id = "kotlin_androidx_compose",
            name = "Kotlin, AndroidX & Jetpack Compose",
            spdxLicense = "Apache-2.0",
            repositoryUrl = "https://developer.android.com/jetpack/compose",
            roleInSnapVm = "Declarative Material Design 3 user interface, Kotlin Coroutines, Room, and AndroidX runtime.",
            copyrightNotice = "Copyright (c) JetBrains s.r.o. & The Android Open Source Project."
        ),
        UpstreamCreditEntry(
            id = "avf_crosvm",
            name = "Android Virtualization Framework (AVF / AOSP crosvm / pKVM)",
            spdxLicense = "Apache-2.0 / BSD-3-Clause",
            repositoryUrl = "https://android.googlesource.com/platform/packages/modules/Virtualization",
            roleInSnapVm = "Hardware-accelerated ARM64 EL2 virtualization integration on Android 14+.",
            copyrightNotice = "Copyright (c) The Android Open Source Project & The Chromium OS Authors."
        ),
        UpstreamCreditEntry(
            id = "edk2_virtio",
            name = "TianoCore EDK2 UEFI Firmware & Fedora VirtIO-Win",
            spdxLicense = "BSD-2-Clause-Patent / Apache-2.0",
            repositoryUrl = "https://github.com/tianocore/edk2",
            roleInSnapVm = "ARM64 and x86_64 UEFI boot firmware and Windows VirtIO guest drivers.",
            copyrightNotice = "Copyright (c) TianoCore EDK2 Contributors & Red Hat / Fedora Project."
        ),
        UpstreamCreditEntry(
            id = "renegade_edk2",
            name = "Project Renegade (edk2-sdm845 & WOA-Drivers)",
            spdxLicense = "BSD-2-Clause-Patent / MIT",
            repositoryUrl = "https://github.com/edk2-porting/edk2-sdm845",
            roleInSnapVm = "Windows-on-ARM Snapdragon ACPI/UEFI reference profiles.",
            copyrightNotice = "Copyright (c) Project Renegade & edk2-porting Contributors."
        ),
        UpstreamCreditEntry(
            id = "virgl_gl4es",
            name = "VirGLRenderer & GL4ES (3D Acceleration Server)",
            spdxLicense = "MIT",
            repositoryUrl = "https://gitlab.freedesktop.org/virgl/virglrenderer",
            roleInSnapVm = "VirtIO-GPU OpenGL ES 3D acceleration backend for VM Mode.",
            copyrightNotice = "Copyright (c) VirGLRenderer & GL4ES Contributors."
        ),
        UpstreamCreditEntry(
            id = "qubevm",
            name = "QubeVM (X11 KeySym & Hardware Profile Reference)",
            spdxLicense = "GPL-3.0-only",
            repositoryUrl = "https://github.com/rhn-1k/QubeVM",
            roleInSnapVm = "X11 KeySym lookup tables and sub-pixel pointer acceleration math.",
            copyrightNotice = "Copyright (c) Max Kastanas & Rhn."
        ),
        UpstreamCreditEntry(
            id = "cloud_hv",
            name = "Cloud Hypervisor & AWS Firecracker",
            spdxLicense = "Apache-2.0 / BSD-3-Clause",
            repositoryUrl = "https://github.com/cloud-hypervisor/cloud-hypervisor",
            roleInSnapVm = "Optional Rust VMM launch adapters and configuration schemas.",
            copyrightNotice = "Copyright (c) Cloud Hypervisor Authors & Amazon.com, Inc."
        ),
        UpstreamCreditEntry(
            id = "bochs_86box_tinyemu",
            name = "Bochs, 86Box, DOSBox-X & TinyEMU",
            spdxLicense = "LGPL-2.1 / GPL-2.0 / MIT",
            repositoryUrl = "https://github.com/86Box/86Box",
            roleInSnapVm = "Optional retro x86/RISC-V emulator execution adapters.",
            copyrightNotice = "Copyright (c) Bochs, 86Box, DOSBox-X Contributors, and Fabrice Bellard."
        )
    ) + com.ruralerides.snapvm.core.licenses.OpenSourceLicensesRegistry.entries
        .filterNot { it.id in setOf("qemu", "mesa_turnip", "wine_proton", "box64") }
        .map { reg ->
            UpstreamCreditEntry(
                id = reg.id,
                name = reg.component,
                spdxLicense = reg.license,
                repositoryUrl = reg.upstreamUrl,
                roleInSnapVm = reg.linkingModel,
                copyrightNotice = reg.notice
            )
        }
}
