package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Endgame Polish & Skeptic-Killer Engine:
 * 1. Lifecycle-aware Sleep/Wake freeze state machine + accurate playtime accounting + PulseAudio wake probe.
 * 2. In-Linux Edge-AI Server recipe (`llama.cpp` / `ollama`) with Vulkan/CPU auto-detect & localhost-default `SnapPorts` safety.
 * 3. Simple Mode (3-card quick launch) vs. Pro Studio Mode persistence.
 * 4. Full Studio Profile `.zip` Export / Import with SHA-256 manifest verification & Zip-Slip protection.
 */
object SnapEndgameSuiteEngine {

    // =========================================================================
    // 1. SLEEP / WAKE CONSOLE FREEZE & CONTROLLER AUTO-RECONNECT
    // =========================================================================

    data class ViewerFreezeState(
        val sessionStartMs: Long = System.currentTimeMillis(),
        val isPausedByLifecycle: Boolean = false,
        val pausedAtMs: Long = 0L,
        val totalPausedMs: Long = 0L,
        val audioReady: Boolean = true,
        val controllerReconnectCount: Int = 0,
        val lastWakeEventMs: Long = 0L
    ) {
        fun onEnterBackground(nowMs: Long): ViewerFreezeState {
            if (isPausedByLifecycle) return this
            return copy(
                isPausedByLifecycle = true,
                pausedAtMs = nowMs
            )
        }

        fun onResumeForeground(
            nowMs: Long,
            pulseEndpointReachable: Boolean,
            rebindController: Boolean = true
        ): ViewerFreezeState {
            val pausedDelta = if (isPausedByLifecycle && pausedAtMs > 0L) {
                (nowMs - pausedAtMs).coerceAtLeast(0L)
            } else {
                0L
            }
            return copy(
                isPausedByLifecycle = false,
                pausedAtMs = 0L,
                totalPausedMs = totalPausedMs + pausedDelta,
                audioReady = pulseEndpointReachable,
                controllerReconnectCount = if (rebindController) controllerReconnectCount + 1 else controllerReconnectCount,
                lastWakeEventMs = nowMs
            )
        }

        /**
         * Returns active foreground playtime excluding all background sleep intervals.
         */
        fun effectivePlaytimeMs(nowMs: Long): Long {
            val ongoingPause = if (isPausedByLifecycle && pausedAtMs > 0L) {
                (nowMs - pausedAtMs).coerceAtLeast(0L)
            } else {
                0L
            }
            return (nowMs - sessionStartMs - totalPausedMs - ongoingPause).coerceAtLeast(0L)
        }
    }

    fun formatDurationMmSs(durationMs: Long): String {
        val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            String.format(Locale.ROOT, "%d:%02d:%02d", hours, mins, secs)
        } else {
            String.format(Locale.ROOT, "%02d:%02d", mins, secs)
        }
    }

    /**
     * Probes local PulseAudio TCP endpoint (call strictly on `Dispatchers.IO`).
     */
    fun isPulseAudioReachable(host: String = "127.0.0.1", port: Int = 4713, timeoutMs: Int = 350): Boolean =
        runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), timeoutMs)
            }
            true
        }.getOrDefault(false)

    // =========================================================================
    // 2. IN-LINUX EDGE-AI SERVER RECIPE (llama.cpp / ollama + localhost SnapPorts)
    // =========================================================================

    enum class LocalAiBackend(val id: String, val label: String, val defaultPort: Int) {
        LLAMA_CPP("llama_cpp", "llama.cpp Server", 8080),
        OLLAMA("ollama", "Ollama Server", 11434)
    }

    data class LocalAiRecipeSpec(
        val backend: LocalAiBackend,
        val bindHost: String,
        val port: Int,
        val useVulkanIfAvailable: Boolean,
        val shellCommand: String,
        val snapPortLabel: String,
        val localhostOnlySafe: Boolean
    )

    private fun posixSingleQuote(value: String): String =
        "'" + value.replace("'", "'\"'\"'") + "'"

    /**
     * Builds a safe, localhost-default POSIX launch command for running `llama.cpp` or `ollama`
     * inside SnapLinux with Vulkan-vs-CPU auto-detection.
     */
    fun buildLocalAiServerRecipe(
        backend: LocalAiBackend,
        bindHost: String = "127.0.0.1",
        port: Int = backend.defaultPort,
        useVulkanIfAvailable: Boolean = true,
        modelPath: String = "/root/models/model.gguf"
    ): LocalAiRecipeSpec {
        val safeHost = bindHost.trim().ifBlank { "127.0.0.1" }.let { h ->
            if (h == "127.0.0.1" || h == "localhost" || h == "0.0.0.0") h else "127.0.0.1"
        }
        val safePort = port.coerceIn(1024, 65535)
        val localhostOnly = safeHost == "127.0.0.1" || safeHost == "localhost"
        val vulkanDetect = if (useVulkanIfAvailable) {
            """if command -v vulkaninfo >/dev/null 2>&1 || [ -e /dev/dri/renderD128 ]; then GPU_FLAGS="-ngl 99"; echo "[SnapAI] Vulkan device detected — GPU offload enabled"; else GPU_FLAGS="-ngl 0"; echo "[SnapAI] No Vulkan device — CPU safe mode"; fi"""
        } else {
            """GPU_FLAGS="-ngl 0"; echo "[SnapAI] CPU-only mode selected""""
        }
        val cmd = when (backend) {
            LocalAiBackend.LLAMA_CPP -> {
                val quotedModel = posixSingleQuote(modelPath.trim().ifBlank { "/root/models/model.gguf" })
                """set -e
$vulkanDetect
BIN="$(command -v llama-server || command -v /usr/local/bin/llama-server || true)"
if [ -z "${'$'}BIN" ]; then echo "[SnapAI] llama-server not installed yet. Install llama.cpp in this container first."; exit 127; fi
MODEL=${quotedModel}
if [ ! -f "${'$'}MODEL" ]; then echo "[SnapAI] Place a .gguf model at ${'$'}MODEL before starting."; exit 2; fi
exec "${'$'}BIN" -m "${'$'}MODEL" --host ${safeHost} --port ${safePort} ${'$'}GPU_FLAGS -c 2048"""
            }
            LocalAiBackend.OLLAMA -> {
                """set -e
$vulkanDetect
BIN="$(command -v ollama || true)"
if [ -z "${'$'}BIN" ]; then echo "[SnapAI] ollama not installed yet. Install ollama in this container first."; exit 127; fi
export OLLAMA_HOST=${safeHost}:${safePort}
if [ "${'$'}GPU_FLAGS" = "-ngl 0" ]; then export OLLAMA_NUM_GPU=0; fi
exec "${'$'}BIN" serve"""
            }
        }
        return LocalAiRecipeSpec(
            backend = backend,
            bindHost = safeHost,
            port = safePort,
            useVulkanIfAvailable = useVulkanIfAvailable,
            shellCommand = cmd,
            snapPortLabel = "${backend.label} ($safeHost:$safePort)",
            localhostOnlySafe = localhostOnly
        )
    }

    // =========================================================================
    // 3. SIMPLE MODE (3-CARD QUICK LAUNCH) VS PRO STUDIO MODE
    // =========================================================================

    data class QuickLaunchCard(
        val id: String,
        val title: String,
        val subtitle: String,
        val routeKey: String
    )

    val SIMPLE_MODE_QUICK_CARDS: List<QuickLaunchCard> = listOf(
        QuickLaunchCard("linux", "Linux Desktop", "Ubuntu / Debian / Alpine in 1 tap", "linux"),
        QuickLaunchCard("windows", "Windows Apps", "Wine / Proton & DXVK ready", "wine"),
        QuickLaunchCard("vms", "Virtual Machines", "QEMU ARM64 / x86_64 studio", "vms")
    )

    private fun uiModePrefsFile(filesDir: File): File = File(filesDir, "snap_ui_mode_prefs.json")

    fun loadSimpleMode(filesDir: File): Boolean = runCatching {
        val f = uiModePrefsFile(filesDir)
        if (!f.isFile) false else JSONObject(f.readText(Charsets.UTF_8)).optBoolean("isSimpleMode", false)
    }.getOrDefault(false)

    fun saveSimpleMode(filesDir: File, isSimpleMode: Boolean) {
        val json = JSONObject()
            .put("isSimpleMode", isSimpleMode)
            .put("updatedAtMs", System.currentTimeMillis())
        RootfsSafeIo.safeWriteFileAtomic(uiModePrefsFile(filesDir), json.toString(2))
    }

    // =========================================================================
    // 4. FULL STUDIO PROFILE EXPORT / IMPORT (.zip + SHA-256 MANIFEST)
    // =========================================================================

    data class StudioBackupManifestResult(
        val entriesPacked: Int,
        val totalBytes: Long,
        val manifestSha256: String
    )

    data class StudioImportResult(
        val entriesRestored: Int,
        val skippedEntries: Int,
        val verifiedCount: Int
    )

    private val BACKUP_RELATIVE_TARGETS = listOf(
        "snap_recipes",
        "recipes",
        "controller_layouts",
        "snap_remote_profiles.json",
        "remote_bookmarks.json",
        "save_vaults",
        "gpu_driver_scores.json",
        "driver_feed_url.txt",
        "snap_ui_mode_prefs.json",
        "snap_flow_rules.json",
        "snap_hardware_prefs.json"
    )

    private fun sha256OfBytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sha256OfFile(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { inp ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun collectBackupFiles(filesDir: File): List<Pair<String, File>> {
        val out = mutableListOf<Pair<String, File>>()
        val normRoot = filesDir.toPath().toAbsolutePath().normalize()
        for (rel in BACKUP_RELATIVE_TARGETS) {
            val target = File(filesDir, rel)
            if (!target.exists()) continue
            if (target.isFile) {
                val p = target.toPath().toAbsolutePath().normalize()
                if (p.startsWith(normRoot)) {
                    out += rel.replace('\\', '/') to target
                }
            } else if (target.isDirectory) {
                target.walkTopDown().maxDepth(5).forEach { f ->
                    if (f.isFile && !f.name.endsWith(".tmp")) {
                        val relPath = f.relativeTo(filesDir).path.replace('\\', '/')
                        out += relPath to f
                    }
                }
            }
        }
        // Also capture any loose `.snaprecipe.json` files directly under filesDir
        filesDir.listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".snaprecipe.json", ignoreCase = true) }
            .forEach { f ->
                val relPath = f.name
                if (out.none { it.first == relPath }) {
                    out += relPath to f
                }
            }
        return out.sortedBy { it.first }
    }

    /**
     * Exports Studio recipes, controller layouts, remote bookmarks, save vaults, and UI/driver
     * preferences into a verified `.zip` containing `manifest.json` with per-file SHA-256 hashes.
     */
    fun exportFullStudioBackup(filesDir: File, outputZip: File): Result<StudioBackupManifestResult> = runCatching {
        outputZip.parentFile?.mkdirs()
        val items = collectBackupFiles(filesDir)
        val manifestFiles = JSONArray()
        var totalBytes = 0L

        ZipOutputStream(FileOutputStream(outputZip)).use { zos ->
            for ((relPath, file) in items) {
                val sha = sha256OfFile(file)
                val size = file.length()
                totalBytes += size
                manifestFiles.put(
                    JSONObject()
                        .put("path", relPath)
                        .put("size", size)
                        .put("sha256", sha)
                )
                zos.putNextEntry(ZipEntry(relPath))
                FileInputStream(file).use { inp -> inp.copyTo(zos) }
                zos.closeEntry()
            }
            val manifestJson = JSONObject()
                .put("schema", "snapvm.studio.backup.v1")
                .put("createdAtMs", System.currentTimeMillis())
                .put("entryCount", items.size)
                .put("files", manifestFiles)
                .toString(2)
                .toByteArray(Charsets.UTF_8)
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifestJson)
            zos.closeEntry()
            return@runCatching StudioBackupManifestResult(
                entriesPacked = items.size,
                totalBytes = totalBytes,
                manifestSha256 = sha256OfBytes(manifestJson)
            )
        }
    }

    /**
     * Imports a Full Studio Profile `.zip`, strictly rejecting Zip-Slip traversal and
     * verifying every extracted entry against `manifest.json` SHA-256 checksums.
     */
    fun importFullStudioBackup(inputZip: File, filesDir: File): Result<StudioImportResult> = runCatching {
        require(inputZip.isFile) { "Backup archive does not exist." }
        val stageDir = File(filesDir, ".studio_import_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            val normStage = stageDir.toPath().toAbsolutePath().normalize()
            val extracted = linkedMapOf<String, File>()
            var manifestText: String? = null

            ZipInputStream(FileInputStream(inputZip)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val raw = entry.name.replace('\\', '/').trimStart('/')
                    if (raw.split('/').any { it == ".." } || raw.contains(':')) {
                        throw SecurityException("Rejected unsafe path in backup zip: ${entry.name}")
                    }
                    if (entry.isDirectory || raw.isBlank()) {
                        zis.closeEntry()
                        continue
                    }
                    val dest = File(stageDir, raw)
                    if (!dest.toPath().toAbsolutePath().normalize().startsWith(normStage)) {
                        throw SecurityException("Backup entry escaped staging directory: ${entry.name}")
                    }
                    dest.parentFile?.mkdirs()
                    FileOutputStream(dest).use { fos -> zis.copyTo(fos) }
                    if (raw == "manifest.json") {
                        manifestText = dest.readText(Charsets.UTF_8)
                    } else {
                        extracted[raw] = dest
                    }
                    zis.closeEntry()
                }
            }

            val manifestRaw = manifestText ?: error("Backup archive is missing manifest.json.")
            val manifest = JSONObject(manifestRaw)
            require(manifest.optString("schema") == "snapvm.studio.backup.v1") {
                "Unsupported backup schema: ${manifest.optString("schema")}"
            }
            val expectedFiles = manifest.optJSONArray("files") ?: JSONArray()
            val expectedMap = linkedMapOf<String, String>()
            for (i in 0 until expectedFiles.length()) {
                val o = expectedFiles.optJSONObject(i) ?: continue
                val p = o.optString("path").replace('\\', '/').trimStart('/')
                val sha = o.optString("sha256").trim().lowercase(Locale.ROOT)
                if (p.isNotBlank() && sha.length == 64) {
                    expectedMap[p] = sha
                }
            }

            // Strictly verify ALL declared entries before mutating live filesDir
            var verifiedCount = 0
            for ((relPath, expectedSha) in expectedMap) {
                val staged = extracted[relPath]
                    ?: throw SecurityException("Missing backup file declared in manifest: $relPath")
                val actualSha = sha256OfFile(staged)
                if (!MessageDigest.isEqual(actualSha.toByteArray(Charsets.US_ASCII), expectedSha.toByteArray(Charsets.US_ASCII))) {
                    throw SecurityException("SHA-256 mismatch for '$relPath' — backup may be corrupted or tampered.")
                }
                verifiedCount++
            }

            val normRoot = filesDir.toPath().toAbsolutePath().normalize()
            var restored = 0
            var skipped = 0
            for ((relPath, staged) in extracted) {
                if (relPath !in expectedMap) {
                    skipped++
                    continue
                }
                val target = File(filesDir, relPath)
                if (!target.toPath().toAbsolutePath().normalize().startsWith(normRoot)) {
                    throw SecurityException("Target escaped filesDir: $relPath")
                }
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, ".${target.name}.imp.tmp")
                staged.copyTo(tmp, overwrite = true)
                if (!tmp.renameTo(target)) {
                    staged.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                restored++
            }
            StudioImportResult(
                entriesRestored = restored,
                skippedEntries = skipped,
                verifiedCount = verifiedCount
            )
        } finally {
            RootfsSafeIo.deleteDirectoryNoFollow(stageDir)
        }
    }
}
