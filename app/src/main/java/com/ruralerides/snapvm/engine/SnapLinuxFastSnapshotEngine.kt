package com.ruralerides.snapvm.engine

import androidx.compose.runtime.Immutable
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Fast Workspace Checkpoint & Fast-Resume Engine for SnapLinux containers.
 *
 * Unlike full multi-gigabyte rootfs tarballs that take minutes, a Fast Checkpoint captures
 * the user's active Linux workspace (`config.json`, `/root` user profile/configs/files excluding
 * disposable browser/GPU caches, desktop warm-boot markers, and live open-window resume state)
 * in ~1–2 seconds with symlink-safe I/O via [RootfsSafeIo].
 */
object SnapLinuxFastSnapshotEngine {

    private const val CHECKPOINTS_DIR_NAME = "fast_checkpoints"
    private const val MANIFEST_FILE_NAME = "manifest.json"
    private const val LAST_RESUME_FILE_NAME = ".snapvm_last_resume.json"

    private val SKIPPED_HOME_DIRS = setOf(
        ".cache",
        "Cache",
        "GPUCache",
        "Code Cache",
        "ShaderCache",
        ".thumbnails",
        "SnapShared",
        "WineDrives",
        ".local/share/Trash"
    )

    @Immutable
    data class FastCheckpoint(
        val id: String,
        val label: String,
        val createdAtMs: Long,
        val sizeBytes: Long,
        val fileCount: Int,
        val resolutionLabel: String,
        val openWindows: List<String>,
        val checkpointDir: File
    ) {
        val formattedTime: String
            get() = SimpleDateFormat("MMM d • HH:mm", Locale.US).format(Date(createdAtMs))

        val formattedSize: String
            get() = when {
                sizeBytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
                sizeBytes >= 1024L -> "${sizeBytes / 1024L} KB"
                else -> "${sizeBytes} B"
            }
    }

    @Immutable
    data class FastResumeState(
        val containerId: String,
        val savedAtMs: Long,
        val screenWidth: Int,
        val screenHeight: Int,
        val dpi: Int,
        val openWindows: List<String>,
        val lastCheckpointId: String = ""
    )

    fun checkpointsRootDir(containerDir: File): File = File(containerDir, CHECKPOINTS_DIR_NAME)

    fun createFastCheckpoint(
        containerDir: File,
        label: String = "",
        openWindowTitles: List<String> = emptyList(),
        screenWidth: Int = 1280,
        screenHeight: Int = 720
    ): Result<FastCheckpoint> = runCatching {
        require(containerDir.isDirectory) { "Container directory does not exist: ${containerDir.absolutePath}" }
        val now = System.currentTimeMillis()
        val id = "chk_$now"
        val cleanLabel = label.trim().ifBlank {
            "Checkpoint ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(now))}"
        }
        val destDir = File(checkpointsRootDir(containerDir), id)
        destDir.mkdirs()

        var copiedFiles = 0
        var copiedBytes = 0L

        // 1. Snapshot config.json
        val configFile = File(containerDir, SnapLinuxContainerConfigStore.CONFIG_FILE_NAME)
        if (configFile.isFile) {
            val dstCfg = File(destDir, SnapLinuxContainerConfigStore.CONFIG_FILE_NAME)
            Files.copy(configFile.toPath(), dstCfg.toPath(), StandardCopyOption.REPLACE_EXISTING)
            copiedFiles++
            copiedBytes += dstCfg.length()
        }

        // 2. Snapshot /root user home (symlink-safe, skipping heavy disposable caches)
        val rootfsDir = File(containerDir, "rootfs")
        val guestRootHome = File(rootfsDir, "root")
        if (guestRootHome.isDirectory) {
            val (files, bytes) = copyDirectorySafely(
                srcRoot = guestRootHome,
                dstRoot = File(destDir, "home_root"),
                skipDirNames = SKIPPED_HOME_DIRS
            )
            copiedFiles += files
            copiedBytes += bytes
        }

        // 3. Snapshot warm-boot marker & HiDPI profile
        val etcSnapDir = File(destDir, "etc_snapos").apply { mkdirs() }
        val warmMarker = File(rootfsDir, "etc/snapos-desktop-ready")
        if (warmMarker.isFile) {
            val dst = File(etcSnapDir, "snapos-desktop-ready")
            Files.copy(warmMarker.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
            copiedFiles++
            copiedBytes += dst.length()
        }
        val hidpiProfile = File(rootfsDir, "etc/profile.d/snapvm_hidpi.sh")
        if (hidpiProfile.isFile) {
            val dst = File(etcSnapDir, "snapvm_hidpi.sh")
            Files.copy(hidpiProfile.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
            copiedFiles++
            copiedBytes += dst.length()
        }

        val cleanWindows = openWindowTitles.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(12)
        val resLabel = "${screenWidth.coerceAtLeast(320)}×${screenHeight.coerceAtLeast(240)}"
        val checkpoint = FastCheckpoint(
            id = id,
            label = cleanLabel,
            createdAtMs = now,
            sizeBytes = copiedBytes,
            fileCount = copiedFiles,
            resolutionLabel = resLabel,
            openWindows = cleanWindows,
            checkpointDir = destDir
        )

        RootfsSafeIo.safeWriteFileAtomic(
            target = File(destDir, MANIFEST_FILE_NAME),
            content = serializeManifest(checkpoint),
            backupBak = false,
            executable = false
        )

        saveResumeState(
            containerDir = containerDir,
            state = FastResumeState(
                containerId = containerDir.name,
                savedAtMs = now,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                dpi = SnapLinuxContainerConfigStore.loadConfig(containerDir)?.dpi ?: 120,
                openWindows = cleanWindows,
                lastCheckpointId = id
            )
        )

        checkpoint
    }

    fun listFastCheckpoints(containerDir: File): List<FastCheckpoint> {
        val root = checkpointsRootDir(containerDir)
        if (!root.isDirectory) return emptyList()
        return root.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir -> parseManifest(dir) }
            ?.sortedByDescending { it.createdAtMs }
            ?: emptyList()
    }

    fun restoreFastCheckpoint(
        containerDir: File,
        checkpointId: String
    ): Result<FastCheckpoint> = runCatching {
        val srcDir = File(checkpointsRootDir(containerDir), checkpointId)
        require(srcDir.isDirectory) { "Checkpoint not found: $checkpointId" }
        val manifest = parseManifest(srcDir) ?: error("Checkpoint manifest missing or corrupt: $checkpointId")

        // 1. Restore config.json atomically
        val savedCfg = File(srcDir, SnapLinuxContainerConfigStore.CONFIG_FILE_NAME)
        if (savedCfg.isFile) {
            val text = savedCfg.readText(Charsets.UTF_8)
            RootfsSafeIo.safeWriteFileAtomic(
                target = File(containerDir, SnapLinuxContainerConfigStore.CONFIG_FILE_NAME),
                content = text,
                backupBak = true,
                executable = false
            )
        }

        // 2. Restore /root workspace overlay (preserves live bind-mount folders)
        val rootfsDir = File(containerDir, "rootfs")
        val savedHome = File(srcDir, "home_root")
        if (savedHome.isDirectory && rootfsDir.isDirectory) {
            val targetHome = File(rootfsDir, "root").apply { mkdirs() }
            copyDirectorySafely(
                srcRoot = savedHome,
                dstRoot = targetHome,
                skipDirNames = emptySet()
            )
        }

        // 3. Restore warm-boot marker & HiDPI profile
        val etcSnapDir = File(srcDir, "etc_snapos")
        val savedWarm = File(etcSnapDir, "snapos-desktop-ready")
        if (savedWarm.isFile && rootfsDir.isDirectory) {
            RootfsSafeIo.safeWriteRootfsText(
                rootfsDir = rootfsDir,
                relativePath = "etc/snapos-desktop-ready",
                content = savedWarm.readText(Charsets.UTF_8),
                executable = false
            )
        }
        val savedHidpi = File(etcSnapDir, "snapvm_hidpi.sh")
        if (savedHidpi.isFile && rootfsDir.isDirectory) {
            RootfsSafeIo.safeWriteRootfsText(
                rootfsDir = rootfsDir,
                relativePath = "etc/profile.d/snapvm_hidpi.sh",
                content = savedHidpi.readText(Charsets.UTF_8),
                executable = true
            )
        }

        manifest
    }

    fun deleteFastCheckpoint(containerDir: File, checkpointId: String): Boolean {
        val dir = File(checkpointsRootDir(containerDir), checkpointId)
        if (!dir.exists()) return false
        return dir.deleteRecursively()
    }

    fun saveResumeState(containerDir: File, state: FastResumeState): File {
        containerDir.mkdirs()
        val json = buildString {
            appendLine("{")
            appendLine("  \"containerId\": \"${esc(state.containerId)}\",")
            appendLine("  \"savedAtMs\": ${state.savedAtMs},")
            appendLine("  \"screenWidth\": ${state.screenWidth},")
            appendLine("  \"screenHeight\": ${state.screenHeight},")
            appendLine("  \"dpi\": ${state.dpi},")
            appendLine("  \"openWindows\": [${state.openWindows.joinToString(", ") { "\"${esc(it)}\"" }}],")
            appendLine("  \"lastCheckpointId\": \"${esc(state.lastCheckpointId)}\"")
            appendLine("}")
        }
        return RootfsSafeIo.safeWriteFileAtomic(
            target = File(containerDir, LAST_RESUME_FILE_NAME),
            content = json,
            backupBak = false,
            executable = false
        )
    }

    fun loadResumeState(containerDir: File): FastResumeState? {
        val file = File(containerDir, LAST_RESUME_FILE_NAME)
        if (!file.isFile || file.length() <= 2L) return null
        val json = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        val savedAt = extractLong(json, "savedAtMs") ?: return null
        return FastResumeState(
            containerId = extractString(json, "containerId") ?: containerDir.name,
            savedAtMs = savedAt,
            screenWidth = extractLong(json, "screenWidth")?.toInt() ?: 1280,
            screenHeight = extractLong(json, "screenHeight")?.toInt() ?: 720,
            dpi = extractLong(json, "dpi")?.toInt() ?: 120,
            openWindows = extractStringArray(json, "openWindows"),
            lastCheckpointId = extractString(json, "lastCheckpointId").orEmpty()
        )
    }

    private fun copyDirectorySafely(
        srcRoot: File,
        dstRoot: File,
        skipDirNames: Set<String>
    ): Pair<Int, Long> {
        var files = 0
        var bytes = 0L
        dstRoot.mkdirs()
        val entries = srcRoot.listFiles() ?: return 0 to 0L
        for (entry in entries) {
            val name = entry.name
            if (name in skipDirNames) continue
            val srcPath = entry.toPath()
            if (Files.isSymbolicLink(srcPath)) continue // Never dereference symlinks into host paths
            val dstEntry = File(dstRoot, name)
            if (entry.isDirectory) {
                val (subF, subB) = copyDirectorySafely(entry, dstEntry, skipDirNames)
                files += subF
                bytes += subB
            } else if (entry.isFile && entry.length() <= 32L * 1024L * 1024L) {
                runCatching {
                    dstEntry.parentFile?.mkdirs()
                    Files.copy(srcPath, dstEntry.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    files++
                    bytes += dstEntry.length()
                }
            }
        }
        return files to bytes
    }

    private fun serializeManifest(c: FastCheckpoint): String = buildString {
        appendLine("{")
        appendLine("  \"id\": \"${esc(c.id)}\",")
        appendLine("  \"label\": \"${esc(c.label)}\",")
        appendLine("  \"createdAtMs\": ${c.createdAtMs},")
        appendLine("  \"sizeBytes\": ${c.sizeBytes},")
        appendLine("  \"fileCount\": ${c.fileCount},")
        appendLine("  \"resolutionLabel\": \"${esc(c.resolutionLabel)}\",")
        appendLine("  \"openWindows\": [${c.openWindows.joinToString(", ") { "\"${esc(it)}\"" }}]")
        appendLine("}")
    }

    private fun parseManifest(dir: File): FastCheckpoint? {
        val file = File(dir, MANIFEST_FILE_NAME)
        if (!file.isFile) return null
        val json = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        val id = extractString(json, "id") ?: dir.name
        val label = extractString(json, "label") ?: id
        val createdAtMs = extractLong(json, "createdAtMs") ?: dir.lastModified()
        val sizeBytes = extractLong(json, "sizeBytes") ?: 0L
        val fileCount = extractLong(json, "fileCount")?.toInt() ?: 0
        val resLabel = extractString(json, "resolutionLabel") ?: "1280×720"
        val openWindows = extractStringArray(json, "openWindows")
        return FastCheckpoint(
            id = id,
            label = label,
            createdAtMs = createdAtMs,
            sizeBytes = sizeBytes,
            fileCount = fileCount,
            resolutionLabel = resLabel,
            openWindows = openWindows,
            checkpointDir = dir
        )
    }

    private fun esc(s: String): String = buildString(s.length + 8) {
        s.forEach { ch ->
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }

    private fun extractString(json: String, key: String): String? {
        val pattern = "\"$key\""
        val idx = json.indexOf(pattern)
        if (idx < 0) return null
        val colon = json.indexOf(':', idx + pattern.length)
        if (colon < 0) return null
        var i = colon + 1
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length || json[i] != '"') return null
        val sb = StringBuilder()
        i++
        while (i < json.length) {
            val c = json[i]
            if (c == '\\' && i + 1 < json.length) {
                sb.append(json[i + 1])
                i += 2
            } else if (c == '"') {
                return sb.toString()
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun extractLong(json: String, key: String): Long? {
        val pattern = "\"$key\""
        val idx = json.indexOf(pattern)
        if (idx < 0) return null
        val colon = json.indexOf(':', idx + pattern.length)
        if (colon < 0) return null
        var i = colon + 1
        while (i < json.length && json[i].isWhitespace()) i++
        val start = i
        while (i < json.length && (json[i].isDigit() || json[i] == '-')) i++
        return if (i > start) json.substring(start, i).toLongOrNull() else null
    }

    private fun extractStringArray(json: String, key: String): List<String> {
        val pattern = "\"$key\""
        val idx = json.indexOf(pattern)
        if (idx < 0) return emptyList()
        val bracket = json.indexOf('[', idx + pattern.length)
        if (bracket < 0) return emptyList()
        val list = mutableListOf<String>()
        var i = bracket + 1
        while (i < json.length) {
            when (json[i]) {
                ']' -> return list
                '"' -> {
                    val sb = StringBuilder()
                    i++
                    while (i < json.length) {
                        val c = json[i]
                        if (c == '\\' && i + 1 < json.length) {
                            sb.append(json[i + 1])
                            i += 2
                        } else if (c == '"') {
                            i++
                            break
                        } else {
                            sb.append(c)
                            i++
                        }
                    }
                    list += sb.toString()
                }
                else -> i++
            }
        }
        return list
    }
}
