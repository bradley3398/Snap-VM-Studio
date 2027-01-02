package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

/**
 * On-demand modular native binary pack manager for GitHub-Release builds (targetSdk = 28).
 *
 * Security invariants:
 * - Zero binaries committed to Git.
 * - Strict hardcoded HTTPS allowlist + strict pack ID regex (no path traversal).
 * - Atomic .part download + mandatory SHA-256 verification before activating any pack.
 * - Turnip Vulkan pack is strictly Adreno-gated so Mali/Xclipse/PowerVR never load it.
 */
object SnapModularPackManager {

    val ALLOWED_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "api.github.com",
        "huggingface.co"
    )

    private val PACK_ID_REGEX = Regex("^[a-z0-9_]{3,40}$")
    private const val MAX_PACK_BYTES = 512L * 1024L * 1024L

    data class ModularPackSpec(
        val id: String,
        val title: String,
        val description: String,
        val targetAbi: String,
        val repoPageUrl: String,
        val integrationHint: String,
        val adrenoOnly: Boolean = false
    )

    data class InstalledPackInfo(
        val id: String,
        val directory: File,
        val sizeBytes: Long,
        val verifiedSha256: String,
        val shaVerified: Boolean
    )

    val CATALOG: List<ModularPackSpec> = listOf(
        ModularPackSpec(
            id = "pack_llamacpp_arm64",
            title = "Local Offline AI Pack (llama.cpp ARM64)",
            description = "Official ggml-org/llama.cpp server pack wired into SnapAI Tier 2 (http://127.0.0.1:8080/v1/chat/completions).",
            targetAbi = "arm64-v8a",
            repoPageUrl = "https://github.com/ggml-org/llama.cpp/releases/latest",
            integrationHint = "SnapAI Tier 2 Local Endpoint"
        ),
        ModularPackSpec(
            id = "pack_turnip_adreno",
            title = "Custom Mesa Turnip Vulkan Pack (Adreno Only)",
            description = "Managed custom Vulkan ICD pack slot integrated with VulkanDriverManager. Strictly blocked on Mali/Xclipse/PowerVR.",
            targetAbi = "arm64-v8a",
            repoPageUrl = "https://github.com/K11MCH1/AdrenoToolsDrivers/releases/latest",
            integrationHint = "VulkanDriverManager Slot",
            adrenoOnly = true
        )
    )

    fun isValidPackId(packId: String?): Boolean =
        !packId.isNullOrBlank() && PACK_ID_REGEX.matches(packId)

    fun isAllowedHttpsPackUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        if (!"https".equals(uri.scheme, ignoreCase = true)) return false
        if (uri.userInfo != null) return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        return host in ALLOWED_HOSTS
    }

    fun isPackCompatibleWithGpu(spec: ModularPackSpec, gpuRenderer: String): Boolean {
        if (!spec.adrenoOnly) return true
        return gpuRenderer.contains("adreno", ignoreCase = true)
    }

    fun packsRoot(context: Context): File = File(context.filesDir, "packs").apply { mkdirs() }

    fun listInstalledPacks(context: Context): List<InstalledPackInfo> {
        val root = packsRoot(context)
        val dirs = root.listFiles()?.filter { it.isDirectory && isValidPackId(it.name) } ?: return emptyList()
        return dirs.map { dir ->
            val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            val shaFile = File(dir, "SHA256.verified")
            val sha = if (shaFile.isFile) shaFile.readText().trim().lowercase(Locale.US) else ""
            val validSha = sha.length == 64 && sha.all { it in '0'..'9' || it in 'a'..'f' }
            InstalledPackInfo(
                id = dir.name,
                directory = dir,
                sizeBytes = size,
                verifiedSha256 = sha,
                shaVerified = validSha
            )
        }.sortedBy { it.id }
    }

    fun totalInstalledBytes(context: Context): Long =
        listInstalledPacks(context).sumOf { it.sizeBytes }

    fun uninstallPack(context: Context, packId: String): Boolean {
        if (!isValidPackId(packId)) return false
        val dir = File(packsRoot(context), packId)
        val canonicalRoot = runCatching { packsRoot(context).canonicalPath }.getOrNull() ?: return false
        val canonicalDir = runCatching { dir.canonicalPath }.getOrNull() ?: return false
        if (!canonicalDir.startsWith("$canonicalRoot/")) return false
        return dir.exists() && dir.deleteRecursively()
    }

    fun downloadAndVerifyPack(
        context: Context,
        packId: String,
        httpsDownloadUrl: String,
        expectedSha256Hex: String,
        fileName: String,
        gpuRenderer: String = ""
    ): Pair<Boolean, String> {
        if (!isValidPackId(packId)) return false to "invalid_pack_id"
        val spec = CATALOG.firstOrNull { it.id == packId }
        if (spec != null && gpuRenderer.isNotBlank() && !isPackCompatibleWithGpu(spec, gpuRenderer)) {
            return false to "gpu_incompatible_adreno_only"
        }
        if (!isAllowedHttpsPackUrl(httpsDownloadUrl)) return false to "url_not_allowlisted"
        val expected = expectedSha256Hex.trim().lowercase(Locale.US)
        if (expected.length != 64 || !expected.all { it in '0'..'9' || it in 'a'..'f' }) {
            return false to "missing_or_invalid_expected_sha256"
        }
        val safeFile = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (safeFile.isBlank() || safeFile.contains("..")) return false to "invalid_filename"

        val packDir = File(packsRoot(context), packId).apply { mkdirs() }
        val target = File(packDir, safeFile)
        val part = File(packDir, "$safeFile.part")
        if (part.exists()) part.delete()

        return runCatching {
            val conn = (URL(httpsDownloadUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "SnapVM-Studio-PackManager")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    return@runCatching false to "http_${conn.responseCode}"
                }
                conn.inputStream.use { input ->
                    FileOutputStream(part).use { out ->
                        val buf = ByteArray(16 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_PACK_BYTES) {
                                part.delete()
                                return@runCatching false to "pack_too_large"
                            }
                            out.write(buf, 0, n)
                        }
                        out.flush()
                    }
                }
            } finally {
                conn.disconnect()
            }
            val actual = SnapGitHubSelfUpdater.sha256HexOfFile(part)
            if (actual != expected) {
                part.delete()
                return@runCatching false to "sha256_mismatch"
            }
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) {
                part.copyTo(target, overwrite = true)
                part.delete()
            }
            File(packDir, "SHA256.verified").writeText(actual)
            true to "pack_verified_installed"
        }.getOrElse {
            if (part.exists()) part.delete()
            false to (it.message ?: "pack_download_failed")
        }
    }
}
