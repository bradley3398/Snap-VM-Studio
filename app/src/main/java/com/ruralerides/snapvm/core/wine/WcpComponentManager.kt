package com.ruralerides.snapvm.core.wine

import com.ruralerides.snapvm.core.gpu.VerifiedGpuDriverCatalog
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.Locale

/**
 * Modular `.wcp` (Winlator Component Package: `.wcp`, `.tar.xz`, `.tar.zst`, `.zip` with `profile.json`)
 * Manager for **Wine/Proton ARM64EC**, **FEXCore**, **DXVK**, **VKD3D-Proton**, and **Turnip/Vortek**
 * packs — with SHA-256 verification and strict zip-slip path traversal rejection.
 */
object WcpComponentManager {

    enum class WcpComponentType(val id: String, val label: String) {
        WINE_PROTON_ARM64EC("Wine", "Wine / Proton ARM64EC"),
        FEXCORE("FEXCore", "FEXCore x86_64 Emulator"),
        BOX64("Box64", "Box64 Dynarec"),
        DXVK("DXVK", "DXVK (D3D9/10/11 -> Vulkan)"),
        VKD3D_PROTON("VKD3D", "VKD3D-Proton (D3D12 -> Vulkan)"),
        GPU_DRIVER("Turnip", "Turnip / Vortek GPU Driver"),
        UNKNOWN("Unknown", "Generic Runtime Component");

        companion object {
            fun parse(raw: String): WcpComponentType {
                val low = raw.trim().lowercase(Locale.ROOT)
                return when {
                    low.contains("fex") -> FEXCORE
                    low.contains("box64") -> BOX64
                    low.contains("vkd3d") -> VKD3D_PROTON
                    low.contains("dxvk") -> DXVK
                    low.contains("turnip") || low.contains("vortek") || low.contains("driver") -> GPU_DRIVER
                    low.contains("wine") || low.contains("proton") || low.contains("arm64ec") -> WINE_PROTON_ARM64EC
                    else -> UNKNOWN
                }
            }
        }
    }

    data class WcpProfileManifest(
        val type: WcpComponentType,
        val versionName: String,
        val versionCode: Int,
        val description: String,
        val isArm64Ec: Boolean,
        val sha256Expected: String?,
        val architecture: String
    )

    data class InstalledWcpPack(
        val id: String,
        val manifest: WcpProfileManifest,
        val installDirPath: String,
        val verifiedSha256Hex: String,
        val archiveFormat: String
    )

    data class WcpValidationResult(
        val valid: Boolean,
        val manifest: WcpProfileManifest? = null,
        val computedSha256Hex: String = "",
        val format: String = "unknown",
        val error: String? = null
    )

    fun detectArchiveFormat(file: File): String {
        val name = file.name.lowercase(Locale.ROOT)
        if (name.endsWith(".tar.zst") || name.endsWith(".tzst")) return "tar.zst"
        if (name.endsWith(".tar.xz") || name.endsWith(".txz")) return "tar.xz"
        if (name.endsWith(".wcp")) {
            // Inspect magic header since community `.wcp` files may be tar.xz, tar.zst, or zip
            val hdr = ByteArray(6)
            val n = runCatching { FileInputStream(file).use { it.read(hdr) } }.getOrDefault(0)
            return when {
                n >= 6 && hdr[0] == 0xFD.toByte() && hdr[1] == 0x37.toByte() && hdr[2] == 0x7A.toByte() &&
                    hdr[3] == 0x58.toByte() && hdr[4] == 0x5A.toByte() && hdr[5] == 0x00.toByte() -> "tar.xz"
                n >= 4 && hdr[0] == 0x28.toByte() && hdr[1] == 0xB5.toByte() &&
                    hdr[2] == 0x2F.toByte() && hdr[3] == 0xFD.toByte() -> "tar.zst"
                n >= 2 && hdr[0] == 'P'.code.toByte() && hdr[1] == 'K'.code.toByte() -> "zip"
                else -> "wcp-unknown"
            }
        }
        if (name.endsWith(".zip")) return "zip"
        return "unknown"
    }

    /**
     * Parses a `.wcp` `profile.json` manifest safely without trusting missing fields.
     */
    fun parseProfileJson(jsonText: String): Result<WcpProfileManifest> = runCatching {
        val obj = JSONObject(jsonText)
        val rawType = obj.optString("type", "").ifBlank { obj.optString("name", "") }
        val versionName = obj.optString("versionName", obj.optString("version", "")).trim()
        require(versionName.isNotEmpty()) { "Missing versionName in profile.json" }
        val versionCode = obj.optInt("versionCode", 1).coerceAtLeast(1)
        val description = obj.optString("description", "").take(240)
        val arch = obj.optString("arch", obj.optString("architecture", "arm64")).lowercase(Locale.ROOT)
        val isArm64Ec = obj.optBoolean("arm64ec", false) ||
            versionName.contains("arm64ec", ignoreCase = true) ||
            description.contains("arm64ec", ignoreCase = true) ||
            arch.contains("arm64ec")
        val sha256 = obj.optString("sha256", "").trim().lowercase(Locale.ROOT).takeIf { it.length == 64 }
        WcpProfileManifest(
            type = WcpComponentType.parse(rawType),
            versionName = versionName,
            versionCode = versionCode,
            description = description,
            isArm64Ec = isArm64Ec,
            sha256Expected = sha256,
            architecture = arch
        )
    }

    /**
     * Rejects archive member paths containing `..`, absolute roots, or backslashes (zip-slip defense).
     */
    fun isSafeArchiveEntryPath(entryPath: String): Boolean {
        if (entryPath.isBlank() || entryPath.contains('\u0000')) return false
        val normalized = entryPath.replace('\\', '/')
        if (normalized.startsWith("/")) return false
        val segments = normalized.split('/')
        return segments.none { it == ".." }
    }

    /**
     * Validates a downloaded/imported `.wcp` archive and optional SHA-256 checksum.
     */
    fun validateArchive(
        archiveFile: File,
        expectedSha256Hex: String? = null,
        profileJsonOverride: String? = null
    ): WcpValidationResult {
        if (!archiveFile.exists() || !archiveFile.isFile || archiveFile.length() < 16L) {
            return WcpValidationResult(false, error = "Archive missing or empty.")
        }
        val format = detectArchiveFormat(archiveFile)
        if (format !in setOf("tar.xz", "tar.zst", "zip")) {
            return WcpValidationResult(false, format = format, error = "Unsupported .wcp archive format ($format).")
        }
        val sha = VerifiedGpuDriverCatalog.computeSha256Hex(archiveFile)
        val targetSha = expectedSha256Hex?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        if (targetSha != null && sha != targetSha) {
            return WcpValidationResult(false, computedSha256Hex = sha, format = format, error = "SHA-256 checksum mismatch.")
        }
        val parsed = if (profileJsonOverride != null) {
            parseProfileJson(profileJsonOverride).getOrElse {
                return WcpValidationResult(false, computedSha256Hex = sha, format = format, error = "Invalid profile.json: ${it.message}")
            }
        } else {
            null
        }
        if (parsed?.sha256Expected != null && targetSha == null && parsed.sha256Expected != sha) {
            return WcpValidationResult(false, manifest = parsed, computedSha256Hex = sha, format = format, error = "Manifest SHA-256 mismatch.")
        }
        return WcpValidationResult(true, manifest = parsed, computedSha256Hex = sha, format = format)
    }

    fun getComponentsRoot(filesDir: File): File = File(filesDir, "runtimes/wcp_components").apply { mkdirs() }
}

/**
 * Primary Wine / Proton Execution Path Policy:
 * - Makes **Bionic Wine/Proton ARM64EC + FEXCore** the recommended 64-bit flagship path.
 * - Automatically keeps **Box64 Dynarec** for 32-bit/legacy Windows apps and lower-end chips
 *   or when ARM64EC + FEXCore `.wcp` packs are not yet imported.
 */
object WineArm64EcRoutingPolicy {

    enum class WineTranslatorPath(val id: String, val label: String) {
        BIONIC_ARM64EC_FEXCORE("bionic_arm64ec_fexcore", "Bionic Wine/Proton ARM64EC + FEXCore (Flagship 64-bit)"),
        BOX64_DYNAREC("box64_dynarec", "Box64 Dynarec (Legacy / 32-bit & Universal Fallback)")
    }

    data class RoutingDecision(
        val path: WineTranslatorPath,
        val reason: String,
        val recommendedEnvironment: Map<String, String>
    )

    fun selectExecutionPath(
        is64BitWindowsApp: Boolean,
        isLegacyApp: Boolean,
        hostRamMb: Int,
        arm64EcPackInstalled: Boolean,
        fexCorePackInstalled: Boolean,
        isArm64Host: Boolean = true
    ): RoutingDecision {
        val flagshipEligible = isArm64Host &&
            is64BitWindowsApp &&
            !isLegacyApp &&
            hostRamMb >= 5500 &&
            arm64EcPackInstalled &&
            fexCorePackInstalled

        return if (flagshipEligible) {
            RoutingDecision(
                path = WineTranslatorPath.BIONIC_ARM64EC_FEXCORE,
                reason = "64-bit modern Windows app on capable ARM64 device with ARM64EC + FEXCore packs verified.",
                recommendedEnvironment = linkedMapOf(
                    "SNAPVM_WINE_PATH" to "bionic_arm64ec_fexcore",
                    "HODLL" to "libwow64fex.dll",
                    "PROTON_USE_WOW64" to "1",
                    "WINEESYNC" to "1"
                )
            )
        } else {
            val why = when {
                !isArm64Host -> "Non-ARM64 host detected; falling back to Box64."
                isLegacyApp || !is64BitWindowsApp -> "32-bit / legacy Windows app routed to Box64/WoW64 compatibility path."
                hostRamMb < 5500 -> "Lower-RAM device (${hostRamMb} MB) routed to lighter Box64 Dynarec path."
                else -> "ARM64EC/FEXCore .wcp packs not installed yet; seamlessly using Box64 Dynarec."
            }
            RoutingDecision(
                path = WineTranslatorPath.BOX64_DYNAREC,
                reason = why,
                recommendedEnvironment = linkedMapOf(
                    "SNAPVM_WINE_PATH" to "box64_dynarec",
                    "BOX64_DYNAREC" to "1",
                    "BOX64_DYNAREC_BIGBLOCK" to "1",
                    "PROTON_USE_WOW64" to "1"
                )
            )
        }
    }
}
