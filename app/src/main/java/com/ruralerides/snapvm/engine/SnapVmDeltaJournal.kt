package com.ruralerides.snapvm.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/**
 * Transactional "Time-Travel" Prefix Shield.
 *
 * Captures a fast, lightweight checkpoint (`.reg` hives + `system32`/`syswow64` file manifest)
 * inside `<prefixDir>/.delta_journal/` before running installers or risky binaries.
 * If an installer crashes or damages `system.reg`, executes an instant atomic rollback
 * restoring pre-launch `.reg` hives and removing newly dropped broken system DLLs.
 */
object SnapVmDeltaJournal {

    const val JOURNAL_DIR_NAME = ".delta_journal"
    const val MAX_CHECKPOINTS = 5
    private val HIVE_FILES = listOf("system.reg", "user.reg", "userdef.reg")

    data class DeltaCheckpoint(
        val id: String,
        val label: String,
        val createdAtMs: Long,
        val checkpointDir: File,
        val trackedFileCount: Int,
        val hadHealthySystemReg: Boolean
    )

    data class DeltaDiffReport(
        val checkpointId: String,
        val addedSystemFiles: List<String>,
        val modifiedSystemFiles: List<String>,
        val removedSystemFiles: List<String>,
        val systemRegHealthyNow: Boolean
    )

    data class RollbackResult(
        val success: Boolean,
        val restoredHives: List<String>,
        val removedAddedFiles: Int,
        val message: String
    )

    suspend fun beginTransaction(
        containerId: Int,
        prefixDir: File,
        label: String
    ): DeltaCheckpoint? = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            beginTransactionLocked(prefixDir, label)
        }
    }

    fun beginTransactionLocked(prefixDir: File, label: String): DeltaCheckpoint? {
        if (!prefixDir.isDirectory) return null
        val journalRoot = File(prefixDir, JOURNAL_DIR_NAME).apply { mkdirs() }
        val now = System.currentTimeMillis()
        val id = "txn_${now}_${System.nanoTime() % 100_000L}"
        val dir = File(journalRoot, id).apply { mkdirs() }

        val healthy = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
        HIVE_FILES.forEach { hive ->
            val src = File(prefixDir, hive)
            if (src.isFile && src.length() > 0L) {
                ContainerLockManager.atomicCopy(src, File(dir, hive))
            }
        }

        val manifest = captureSystemFileManifest(prefixDir)
        val metaObj = JSONObject().apply {
            put("id", id)
            put("label", label)
            put("createdAtMs", now)
            put("hadHealthySystemReg", healthy)
            put("files", manifestToJson(manifest))
        }
        ContainerLockManager.atomicWriteText(File(dir, "manifest.json"), metaObj.toString(2))
        pruneOldCheckpoints(journalRoot)

        return DeltaCheckpoint(
            id = id,
            label = label,
            createdAtMs = now,
            checkpointDir = dir,
            trackedFileCount = manifest.size,
            hadHealthySystemReg = healthy
        )
    }

    fun listCheckpoints(prefixDir: File): List<DeltaCheckpoint> {
        val journalRoot = File(prefixDir, JOURNAL_DIR_NAME)
        if (!journalRoot.isDirectory) return emptyList()
        return journalRoot.listFiles()
            ?.filter { it.isDirectory && File(it, "manifest.json").isFile }
            ?.mapNotNull { dir ->
                runCatching {
                    val obj = JSONObject(File(dir, "manifest.json").readText(StandardCharsets.UTF_8))
                    DeltaCheckpoint(
                        id = obj.optString("id", dir.name),
                        label = obj.optString("label", "Pre-install checkpoint"),
                        createdAtMs = obj.optLong("createdAtMs", dir.lastModified()),
                        checkpointDir = dir,
                        trackedFileCount = obj.optJSONArray("files")?.length() ?: 0,
                        hadHealthySystemReg = obj.optBoolean("hadHealthySystemReg", false)
                    )
                }.getOrNull()
            }
            ?.sortedByDescending { it.createdAtMs }
            .orEmpty()
    }

    private fun resolveSafeCheckpointDir(prefixDir: File, checkpointId: String): File? {
        val clean = checkpointId.trim()
        if (clean.isEmpty() || clean.contains('/') || clean.contains('\\') || clean.contains("..")) {
            return null
        }
        val journalRoot = File(prefixDir, JOURNAL_DIR_NAME)
        val cpDir = File(journalRoot, clean)
        val rootCanon = runCatching { journalRoot.canonicalPath }.getOrNull() ?: return null
        val cpCanon = runCatching { cpDir.canonicalPath }.getOrNull() ?: return null
        if (!cpCanon.startsWith(rootCanon + File.separator)) return null
        return cpDir
    }

    fun computeDiff(prefixDir: File, checkpointId: String): DeltaDiffReport? {
        val cpDir = resolveSafeCheckpointDir(prefixDir, checkpointId) ?: return null
        val manifestFile = File(cpDir, "manifest.json")
        if (!manifestFile.isFile) return null
        val before = runCatching {
            val obj = JSONObject(manifestFile.readText(StandardCharsets.UTF_8))
            jsonToManifest(obj.optJSONArray("files"))
        }.getOrNull() ?: return null
        val after = captureSystemFileManifest(prefixDir)

        val added = after.keys.filter { it !in before }.sorted()
        val removed = before.keys.filter { it !in after }.sorted()
        val modified = after.keys.filter { k ->
            val b = before[k]
            val a = after[k]
            b != null && a != null && (b.first != a.first || b.second != a.second)
        }.sorted()

        return DeltaDiffReport(
            checkpointId = checkpointId,
            addedSystemFiles = added,
            modifiedSystemFiles = modified,
            removedSystemFiles = removed,
            systemRegHealthyNow = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
        )
    }

    suspend fun rollback(
        containerId: Int,
        prefixDir: File,
        checkpointId: String
    ): RollbackResult = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            rollbackLocked(prefixDir, checkpointId)
        }
    }

    fun rollbackLocked(prefixDir: File, checkpointId: String): RollbackResult =
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            val cpDir = resolveSafeCheckpointDir(prefixDir, checkpointId)
            if (cpDir == null || !cpDir.isDirectory) {
                return@withSyncPrefixLock RollbackResult(false, emptyList(), 0, "Checkpoint $checkpointId not found.")
            }

            val diff = computeDiff(prefixDir, checkpointId)
            var removedCount = 0
            val windowsCanon = runCatching { File(prefixDir, "drive_c/windows").canonicalPath }.getOrNull()
            diff?.addedSystemFiles?.forEach { rel ->
                val cleanRel = rel.replace('\\', '/')
                if (cleanRel.split('/').any { it == ".." }) return@forEach
                val target = File(prefixDir, cleanRel)
                val targetCanon = runCatching { target.canonicalPath }.getOrNull() ?: return@forEach
                val withinWindows = windowsCanon != null && targetCanon.startsWith(windowsCanon + File.separator)
                if (withinWindows && !Files.isSymbolicLink(target.toPath()) && target.isFile &&
                    runCatching { target.delete() }.getOrDefault(false)
                ) {
                    removedCount++
                }
            }

            val restored = mutableListOf<String>()
            val checkpointHasHealthySysReg = WineEngineFutureGuard.hasHealthyWin64SystemReg(cpDir)
            val prefixHasHealthySysReg = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
            HIVE_FILES.forEach { hive ->
                val backupHive = File(cpDir, hive)
                if (!backupHive.isFile || backupHive.length() <= 0L) return@forEach
                if (hive == "system.reg" && !checkpointHasHealthySysReg && prefixHasHealthySysReg) {
                    // Never clobber a healthy win64 system.reg with an unhealthy backup hive
                    return@forEach
                }
                val dest = File(prefixDir, hive)
                ContainerLockManager.unlinkBeforeWrite(dest)
                if (ContainerLockManager.atomicCopy(backupHive, dest)) {
                    restored += hive
                }
            }

            val ok = restored.isNotEmpty() || removedCount > 0
            RollbackResult(
                success = ok,
                restoredHives = restored,
                removedAddedFiles = removedCount,
                message = if (ok) {
                    "Rolled back to $checkpointId (restored ${restored.joinToString()}, removed $removedCount added system files)."
                } else {
                    "Checkpoint $checkpointId contained no restorable hives or file deltas."
                }
            )
        }

    private fun captureSystemFileManifest(prefixDir: File): Map<String, Pair<Long, Long>> {
        val out = linkedMapOf<String, Pair<Long, Long>>()
        val targets = listOf("drive_c/windows/system32", "drive_c/windows/syswow64")
        targets.forEach { relBase ->
            val dir = File(prefixDir, relBase)
            if (!dir.isDirectory || Files.isSymbolicLink(dir.toPath())) return@forEach
            dir.listFiles()?.forEach { f ->
                if (!Files.isSymbolicLink(f.toPath()) && f.isFile) {
                    out["$relBase/${f.name}"] = f.length() to f.lastModified()
                }
            }
        }
        return out
    }

    private fun manifestToJson(manifest: Map<String, Pair<Long, Long>>): JSONArray =
        JSONArray().apply {
            manifest.forEach { (rel, meta) ->
                put(JSONObject().apply {
                    put("path", rel)
                    put("size", meta.first)
                    put("mtime", meta.second)
                })
            }
        }

    private fun jsonToManifest(arr: JSONArray?): Map<String, Pair<Long, Long>> {
        val out = linkedMapOf<String, Pair<Long, Long>>()
        if (arr == null) return out
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val path = item.optString("path", "")
            if (path.isNotEmpty()) {
                out[path] = item.optLong("size", 0L) to item.optLong("mtime", 0L)
            }
        }
        return out
    }

    private fun pruneOldCheckpoints(journalRoot: File) {
        val dirs = journalRoot.listFiles()
            ?.filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) && File(it, "manifest.json").isFile }
            ?.sortedByDescending { it.name }
            .orEmpty()
        dirs.drop(MAX_CHECKPOINTS).forEach { stale ->
            runCatching { WineContainerConfigStore.deleteDirectorySymlinkSafe(stale) }
        }
    }
}
