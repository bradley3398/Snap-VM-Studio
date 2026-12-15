package com.ruralerides.snapvm.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Manages named 1-tap Container Restore Points, automatic pre-migration `.reg_backups/`
 * (retaining the 5 newest), and non-destructive "Rebuild Windows System (Keep Installed Apps & Saves)".
 */
object ContainerSnapshotManager {

    const val RESTORE_POINTS_DIR_NAME = ".restore_points"
    private val HIVE_FILES = listOf("system.reg", "user.reg", "userdef.reg", ".snapvm_meta.json")

    data class RestorePoint(
        val id: String,
        val name: String,
        val createdAtMs: Long,
        val runtimeId: String,
        val totalBytes: Long,
        val directory: File
    )

    data class SnapshotOpResult(
        val success: Boolean,
        val message: String,
        val restorePoint: RestorePoint? = null
    )

    suspend fun createRestorePoint(
        containerId: Int,
        prefixDir: File,
        name: String
    ): SnapshotOpResult = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            createRestorePointLocked(prefixDir, name)
        }
    }

    fun createRestorePointLocked(prefixDir: File, name: String): SnapshotOpResult {
        if (!prefixDir.isDirectory) {
            return SnapshotOpResult(false, "Prefix directory does not exist.")
        }
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            return SnapshotOpResult(false, "Cannot create restore point: system.reg is missing or unhealthy (< 50 KB or not #arch=win64).")
        }
        val root = File(prefixDir, RESTORE_POINTS_DIR_NAME).apply { mkdirs() }
        val now = System.currentTimeMillis()
        val id = "rp_${now}_${System.nanoTime() % 100_000L}"
        val dir = File(root, id).apply { mkdirs() }

        var totalBytes = 0L
        HIVE_FILES.forEach { fileName ->
            val src = File(prefixDir, fileName)
            if (src.isFile && src.length() > 0L) {
                val dst = File(dir, fileName)
                if (ContainerLockManager.atomicCopy(src, dst)) {
                    totalBytes += dst.length()
                }
            }
        }
        // Snapshot optional dxvk.conf and box64rc
        listOf("dxvk.conf", "box64rc", ".snapvm_app_profiles.json").forEach { extra ->
            val src = File(prefixDir, extra)
            if (src.isFile && src.length() > 0L) {
                val dst = File(dir, extra)
                if (ContainerLockManager.atomicCopy(src, dst)) {
                    totalBytes += dst.length()
                }
            }
        }

        val meta = WineEngineFutureGuard.readPrefixMeta(prefixDir)
        val rpMeta = JSONObject().apply {
            put("id", id)
            put("name", name.trim().ifBlank { "Restore Point" })
            put("createdAtMs", now)
            put("runtimeId", meta?.runtimeId ?: "unknown")
            put("totalBytes", totalBytes)
        }
        ContainerLockManager.atomicWriteText(File(dir, "restore_point.json"), rpMeta.toString(2))

        val rp = RestorePoint(
            id = id,
            name = rpMeta.getString("name"),
            createdAtMs = now,
            runtimeId = rpMeta.getString("runtimeId"),
            totalBytes = totalBytes,
            directory = dir
        )
        return SnapshotOpResult(true, "Saved restore point '${rp.name}'.", rp)
    }

    fun listRestorePoints(prefixDir: File): List<RestorePoint> {
        val root = File(prefixDir, RESTORE_POINTS_DIR_NAME)
        if (!root.isDirectory) return emptyList()
        return root.listFiles()
            ?.filter { it.isDirectory && File(it, "restore_point.json").isFile }
            ?.mapNotNull { dir ->
                runCatching {
                    val obj = JSONObject(File(dir, "restore_point.json").readText(StandardCharsets.UTF_8))
                    RestorePoint(
                        id = obj.optString("id", dir.name),
                        name = obj.optString("name", dir.name),
                        createdAtMs = obj.optLong("createdAtMs", dir.lastModified()),
                        runtimeId = obj.optString("runtimeId", "unknown"),
                        totalBytes = obj.optLong("totalBytes", 0L),
                        directory = dir
                    )
                }.getOrNull()
            }
            ?.sortedByDescending { it.createdAtMs }
            .orEmpty()
    }

    suspend fun restoreFromPoint(
        containerId: Int,
        prefixDir: File,
        restorePointId: String
    ): SnapshotOpResult = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            restoreFromPointLocked(prefixDir, restorePointId)
        }
    }

    fun restoreFromPointLocked(prefixDir: File, restorePointId: String): SnapshotOpResult {
        val dir = File(File(prefixDir, RESTORE_POINTS_DIR_NAME), restorePointId)
        if (!dir.isDirectory || !WineEngineFutureGuard.hasHealthyWin64SystemReg(dir)) {
            return SnapshotOpResult(false, "Restore point '$restorePointId' is missing or corrupt.")
        }
        // Snapshot current hives as a safety backup first if healthy
        WineEngineFutureGuard.snapshotRegBackup(prefixDir)

        var restored = 0
        (HIVE_FILES + listOf("dxvk.conf", "box64rc", ".snapvm_app_profiles.json")).forEach { fileName ->
            val src = File(dir, fileName)
            if (src.isFile && src.length() > 0L) {
                if (ContainerLockManager.atomicCopy(src, File(prefixDir, fileName))) {
                    restored++
                }
            }
        }
        val healthy = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
        return SnapshotOpResult(
            success = healthy && restored > 0,
            message = if (healthy) {
                "Restored $restored files from '$restorePointId' (all apps & saves preserved)."
            } else {
                "Restore failed verification on system.reg."
            }
        )
    }

    suspend fun deleteRestorePoint(
        containerId: Int,
        prefixDir: File,
        restorePointId: String
    ): Boolean = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            val dir = File(File(prefixDir, RESTORE_POINTS_DIR_NAME), restorePointId)
            if (dir.isDirectory) dir.deleteRecursively() else false
        }
    }

    /**
     * Non-destructive "Rebuild Windows System (Keep Installed Apps & Saves)":
     * Backs up current hives if healthy, clears ONLY broken `.reg` hives and `.update-timestamp`,
     * strictly preserves `drive_c/` (Program Files, SnapVM_Apps, users/Documents/Saves) and `dosdevices/`.
     */
    suspend fun prepareNonDestructiveSystemRebuild(
        containerId: Int,
        prefixDir: File
    ): SnapshotOpResult = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            prepareNonDestructiveSystemRebuildLocked(prefixDir)
        }
    }

    fun prepareNonDestructiveSystemRebuildLocked(prefixDir: File): SnapshotOpResult {
        if (!prefixDir.isDirectory) {
            return SnapshotOpResult(false, "Prefix directory does not exist.")
        }
        if (WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
            WineEngineFutureGuard.snapshotRegBackup(prefixDir)
        }
        WineEngineFutureGuard.clearBrokenRegistryHivesOnly(prefixDir)
        return SnapshotOpResult(
            success = true,
            message = "Cleared Windows registry hives while keeping drive_c/ apps, saves, and dosdevices/ intact. Ready for clean win64 wineboot --init."
        )
    }
}
