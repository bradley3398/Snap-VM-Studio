package com.ruralerides.snapvm.core.licenses

/**
 * Open-Source License Attribution Registry for all bundled and dynamically loaded runtimes
 * used by SnapVM Studio (GPL, LGPL, MIT, Apache-2.0).
 */
object OpenSourceLicensesRegistry {

    data class LicenseEntry(
        val id: String,
        val component: String,
        val license: String,
        val linkingModel: String,
        val upstreamUrl: String,
        val notice: String
    )

    val entries: List<LicenseEntry> = listOf(
        LicenseEntry(
            id = "qemu",
            component = "QEMU System Emulators (aarch64 / x86_64)",
            license = "GPL-2.0-only",
            linkingModel = "Isolated standalone executables executed via ProcessBuilder (libqemu-system-*.so)",
            upstreamUrl = "https://www.qemu.org/",
            notice = "Copyright (c) QEMU Contributors. Distributed in isolated jniLibs binaries under GPLv2."
        ),
        LicenseEntry(
            id = "mesa_turnip",
            component = "Mesa 3D / Freedreno Turnip & Zink Vulkan Drivers",
            license = "MIT",
            linkingModel = "User-imported isolated ZIP driver slots (AdrenoTools / Wayland KGSL / glibc ICD)",
            upstreamUrl = "https://mesa3d.org/",
            notice = "Copyright (c) Mesa 3D & Freedreno Contributors. Licensed under the MIT License."
        ),
        LicenseEntry(
            id = "wine_proton",
            component = "Wine & Proton Compatibility Layers",
            license = "LGPL-2.1-or-later",
            linkingModel = "User-installed isolated container runtime packages (.wcp / .tar.zst)",
            upstreamUrl = "https://www.winehq.org/",
            notice = "Copyright (c) WineHQ & Valve Proton Contributors. Licensed under LGPL-2.1+."
        ),
        LicenseEntry(
            id = "fexcore",
            component = "FEX-Emu / FEXCore ARM64EC JIT",
            license = "MIT",
            linkingModel = "User-installed dynamically loaded ARM64EC/WoW64 translation libraries",
            upstreamUrl = "https://fex-emu.com/",
            notice = "Copyright (c) FEX-Emu Contributors. Licensed under the MIT License."
        ),
        LicenseEntry(
            id = "box64",
            component = "Box64 / WowBox64",
            license = "MIT",
            linkingModel = "User-installed isolated runtime binary / DLL",
            upstreamUrl = "https://box86.org/",
            notice = "Copyright (c) ptitSeb & Box64 Contributors. Licensed under the MIT License."
        ),
        LicenseEntry(
            id = "wayland_xlorie",
            component = "Wayland Protocol & Termux:X11 (Xlorie)",
            license = "MIT / GPL-3.0 (isolated protocol boundary)",
            linkingModel = "Private app-scoped Unix domain socket IPC boundary",
            upstreamUrl = "https://wayland.freedesktop.org/",
            notice = "Communicates strictly over local Unix domain sockets."
        ),
        LicenseEntry(
            id = "oboe_aaudio",
            component = "Android AAudio / Oboe Low-Latency Audio",
            license = "Apache-2.0",
            linkingModel = "Dynamic runtime dlopen(\"libaaudio.so\")",
            upstreamUrl = "https://github.com/google/oboe",
            notice = "Licensed under the Apache License, Version 2.0."
        ),
        LicenseEntry(
            id = "proot",
            component = "PRoot Userspace Rootfs Runtime",
            license = "GPL-2.0-or-later",
            linkingModel = "Isolated standalone subprocess binary",
            upstreamUrl = "https://proot-me.github.io/",
            notice = "Executed as an isolated child process for Tier-1 Linux fallback."
        ),
        LicenseEntry(
            id = "zstd_jni",
            component = "zstd-jni & Zstandard",
            license = "BSD-2-Clause / BSD-3-Clause",
            linkingModel = "Gradle dependency for .tar.zst / .wcp streaming extraction",
            upstreamUrl = "https://github.com/luben/zstd-jni",
            notice = "Copyright (c) Luben Karavelov & Meta Platforms, Inc."
        ),
        LicenseEntry(
            id = "commons_compress",
            component = "Apache Commons Compress & OkHttp",
            license = "Apache-2.0",
            linkingModel = "Gradle dependencies",
            upstreamUrl = "https://commons.apache.org/proper/commons-compress/",
            notice = "Licensed under the Apache License, Version 2.0."
        ),
        LicenseEntry(
            id = "dxvk_vkd3d_proton",
            component = "DXVK & VKD3D-Proton (Direct3D 9/10/11/12 to Vulkan)",
            license = "Zlib / LGPL-2.1-or-later",
            linkingModel = "User-installed isolated PE/DLL translation libraries inside Wine prefixes",
            upstreamUrl = "https://github.com/doitsujin/dxvk",
            notice = "Copyright (c) Philip Rebohle, Hans-Kristian Arntzen & Contributors."
        ),
        LicenseEntry(
            id = "virgl_venus",
            component = "VirGLRenderer & VirtIO-GPU Vulkan Venus",
            license = "MIT",
            linkingModel = "Isolated QEMU GPU rendering backend over virtio-gpu PCI/vhost protocol",
            upstreamUrl = "https://gitlab.freedesktop.org/virgl/virglrenderer",
            notice = "Copyright (c) Red Hat, Google & VirGLRenderer Contributors. MIT License."
        ),
        LicenseEntry(
            id = "qemu_guest_agent",
            component = "QEMU Guest Agent (QGA) & QMP Protocol",
            license = "GPL-2.0-or-later",
            linkingModel = "JSON-RPC protocol boundary over private app-scoped Unix domain sockets",
            upstreamUrl = "https://www.qemu.org/docs/master/interop/qemu-ga.html",
            notice = "Communicates strictly over local Unix sockets without static linking."
        ),
        LicenseEntry(
            id = "oci_image_spec",
            component = "Open Container Initiative (OCI) Image & Distribution Spec",
            license = "Apache-2.0",
            linkingModel = "Clean-room Kotlin HTTP/SHA-256 client consuming standard OCI manifests",
            upstreamUrl = "https://opencontainers.org/",
            notice = "Copyright (c) Open Container Initiative Contributors. Apache-2.0 License."
        ),
        LicenseEntry(
            id = "xdg_desktop_spec",
            component = "freedesktop.org XDG Desktop Entry & Portal Specifications",
            license = "MIT",
            linkingModel = "Clean-room Kotlin .desktop parser and Android intent/portal bridge",
            upstreamUrl = "https://specifications.freedesktop.org/desktop-entry-spec/latest/",
            notice = "Implements standard freedesktop.org Desktop Entry & Icon specifications."
        )
    )

    data class LicenseAuditResult(
        val totalEntries: Int,
        val uniqueIds: Int,
        val copyleftIsolatedCount: Int,
        val permissiveCount: Int,
        val issues: List<String>
    ) {
        val compliant: Boolean get() = issues.isEmpty() && totalEntries > 0
    }

    /**
     * Audits every registered open-source component for attribution completeness, unique IDs,
     * valid HTTPS upstream URLs, and clear isolation/linking boundary documentation.
     */
    fun auditLicenseCompliance(): LicenseAuditResult {
        val issues = mutableListOf<String>()
        val seenIds = mutableSetOf<String>()
        var copyleftIsolated = 0
        var permissive = 0

        for (entry in entries) {
            if (entry.id.isBlank()) {
                issues += "Blank license entry ID detected"
            } else if (!seenIds.add(entry.id)) {
                issues += "Duplicate license entry ID: ${entry.id}"
            }
            if (entry.component.isBlank()) issues += "${entry.id}: missing component name"
            if (entry.license.isBlank()) issues += "${entry.id}: missing SPDX license string"
            if (entry.linkingModel.isBlank()) issues += "${entry.id}: missing linking/isolation model"
            if (!entry.upstreamUrl.startsWith("https://")) {
                issues += "${entry.id}: upstream URL must use HTTPS (${entry.upstreamUrl})"
            }
            if (entry.notice.isBlank()) issues += "${entry.id}: missing copyright/attribution notice"

            val upper = entry.license.uppercase()
            if (upper.contains("GPL")) {
                copyleftIsolated++
                val modelLower = entry.linkingModel.lowercase()
                val isolated = modelLower.contains("isolated") ||
                    modelLower.contains("socket") ||
                    modelLower.contains("subprocess") ||
                    modelLower.contains("processbuilder") ||
                    modelLower.contains("user-installed")
                if (!isolated) {
                    issues += "${entry.id}: copyleft component must document process/socket/package isolation"
                }
            } else {
                permissive++
            }
        }

        return LicenseAuditResult(
            totalEntries = entries.size,
            uniqueIds = seenIds.size,
            copyleftIsolatedCount = copyleftIsolated,
            permissiveCount = permissive,
            issues = issues
        )
    }

    /**
     * Generates a deterministic plain-text `THIRD_PARTY_NOTICES.txt` document suitable for export.
     */
    fun exportNoticeText(): String = buildString {
        appendLine("SNAPVM STUDIO — OPEN SOURCE LICENSE ATTRIBUTIONS")
        appendLine("================================================")
        appendLine("Total registered components: ${entries.size}")
        appendLine()
        entries.forEachIndexed { idx, e ->
            appendLine("${idx + 1}. ${e.component}")
            appendLine("   ID            : ${e.id}")
            appendLine("   SPDX License  : ${e.license}")
            appendLine("   Isolation     : ${e.linkingModel}")
            appendLine("   Upstream      : ${e.upstreamUrl}")
            appendLine("   Notice        : ${e.notice}")
            appendLine()
        }
    }
}
