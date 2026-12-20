package com.ruralerides.snapvm.core.storage

import android.os.StatFs
import android.system.Os
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.util.Locale

/**
 * Deduplicated Read-Only Base + Writable Overlay Storage Manager (`ContainerStorageManager`).
 *
 * Allows multiple Wine prefixes and Linux containers to share immutable read-only base layers
 * (`filesDir/storage/ro_layers/<layerId>/`) while isolating per-container writes inside lightweight
 * writable `upper/` overlay directories (`filesDir/storage/containers/<containerId>/upper/`).
 *
 * - Materializes deduplicated `merged/` views via POSIX symlinks (`Os.symlink` / `Files.createSymbolicLink`)
 *   so creating N prefixes does NOT duplicate gigabytes of Wine/Proton/rootfs runtime files.
 * - Computes real on-disk byte accounting (`StatFs` + recursive filesystem traversal).
 * - Supports instant prefix/container cloning (duplicates only `upper/` diff + relinks base)
 *   and instant clean resets (wipes `upper/` and rematerializes from the untouched base layer).
 */
class ContainerStorageManager(
    private val filesDir: File
) {
    enum class LayerKind(val label: String) {
        WINE_PROTON_RUNTIME("Wine / Proton Runtime"),
        LINUX_ROOTFS_BASE("Linux Distro RootFS"),
        SHARED_DXVK_PACK("Graphics / Support Layer")
    }

    data class ReadOnlyBaseLayer(
        val layerId: String,
        val displayName: String,
        val kind: String,
        val rootPath: String,
        val sizeBytes: Long,
        val fileCount: Int,
        val createdAtEpochMs: Long
    )

    data class ContainerOverlayRecord(
        val containerId: String,
        val displayName: String,
        val baseLayerId: String,
        val upperPath: String,
        val mergedPath: String,
        val createdAtEpochMs: Long
    )

    data class ContainerDiskUsage(
        val record: ContainerOverlayRecord,
        val baseLayerSizeBytes: Long,
        val upperDeltaBytes: Long,
        val logicalTotalBytes: Long,
        val upperFileCount: Int
    )

    data class StorageSummary(
        val baseLayers: List<ReadOnlyBaseLayer> = emptyList(),
        val containers: List<ContainerDiskUsage> = emptyList(),
        val totalBaseLayersBytes: Long = 0L,
        val totalOverlayDeltaBytes: Long = 0L,
        val totalPhysicalBytes: Long = 0L,
        val totalLogicalBytes: Long = 0L,
        val deduplicatedSavingsBytes: Long = 0L,
        val deviceFreeBytes: Long = 0L,
        val deviceTotalBytes: Long = 0L
    )

    private val storageRoot = File(filesDir, "storage")
    private val roLayersRoot = File(storageRoot, "ro_layers")
    private val containersRoot = File(storageRoot, "containers")
    private val storageLock = Any()

    private val _summary = MutableStateFlow(StorageSummary())
    val summary: StateFlow<StorageSummary> = _summary.asStateFlow()

    init {
        roLayersRoot.mkdirs()
        containersRoot.mkdirs()
        refreshSummary()
    }

    /**
     * Registers or updates a shared read-only base layer directory and marks its files read-only.
     */
    fun registerReadOnlyBaseLayer(
        layerId: String,
        displayName: String,
        kind: LayerKind,
        sourceDir: File? = null
    ): ReadOnlyBaseLayer = synchronized(storageLock) {
        val safeId = sanitizeId(layerId)
        val layerDir = File(roLayersRoot, safeId)
        val contentDir = File(layerDir, "content")
        contentDir.mkdirs()

        if (sourceDir != null && sourceDir.isDirectory && sourceDir.canonicalFile != contentDir.canonicalFile) {
            sourceDir.copyRecursively(contentDir, overwrite = true)
        }

        val (bytes, count) = measureRegularFiles(contentDir)
        contentDir.walkTopDown().forEach { f ->
            if (f.isFile) {
                f.setWritable(false, false)
                f.setReadable(true, false)
            }
        }

        val layer = ReadOnlyBaseLayer(
            layerId = safeId,
            displayName = displayName,
            kind = kind.name,
            rootPath = contentDir.absolutePath,
            sizeBytes = bytes,
            fileCount = count,
            createdAtEpochMs = System.currentTimeMillis()
        )
        writeTextAtomically(File(layerDir, "layer_manifest.json"), serializeLayer(layer))
        refreshSummary()
        layer
    }

    /**
     * Creates a new deduplicated container backed by [baseLayerId] without copying base layer files.
     */
    fun createOverlayContainer(
        containerId: String,
        displayName: String,
        baseLayerId: String
    ): ContainerOverlayRecord = synchronized(storageLock) {
        val safeContainerId = sanitizeId(containerId)
        val safeBaseId = sanitizeId(baseLayerId)
        val baseLayer = getBaseLayer(safeBaseId)
            ?: throw IllegalArgumentException("Read-only base layer not found: $safeBaseId")

        val containerDir = File(containersRoot, safeContainerId)
        val upperDir = File(containerDir, "upper").apply { mkdirs() }
        val mergedDir = File(containerDir, "merged").apply { mkdirs() }

        materializeMergedView(File(baseLayer.rootPath), upperDir, mergedDir)

        val record = ContainerOverlayRecord(
            containerId = safeContainerId,
            displayName = displayName,
            baseLayerId = safeBaseId,
            upperPath = upperDir.absolutePath,
            mergedPath = mergedDir.absolutePath,
            createdAtEpochMs = System.currentTimeMillis()
        )
        writeTextAtomically(File(containerDir, "container_manifest.json"), serializeContainer(record))
        refreshSummary()
        record
    }

    /**
     * Writes a container-private file inside the writable `upper/` overlay and refreshes its
     * entry in `merged/` without ever mutating the shared read-only base layer.
     * Strictly blocks `..` traversal or canonical-path escape outside `upperPath`.
     */
    fun writeOverlayFile(containerId: String, relativePath: String, content: ByteArray): File = synchronized(storageLock) {
        val record = getContainerRecord(containerId)
            ?: throw IllegalArgumentException("Container not found: $containerId")
        val normalizedRel = relativePath.replace('\\', '/').trimStart('/')
        if (normalizedRel.isBlank() || normalizedRel.split('/').any { it == ".." }) {
            throw SecurityException("Blocked path traversal in overlay write: $relativePath")
        }
        val upperRootCanonical = File(record.upperPath).canonicalFile
        val mergedRootCanonical = File(record.mergedPath).canonicalFile
        val upperFile = File(upperRootCanonical, normalizedRel).canonicalFile
        val mergedFile = File(mergedRootCanonical, normalizedRel)
        val mergedNormalized = mergedFile.toPath().normalize()
        if (!upperFile.path.startsWith(upperRootCanonical.path + File.separator) ||
            !mergedNormalized.startsWith(mergedRootCanonical.toPath())
        ) {
            throw SecurityException("Blocked canonical escape in overlay write: $relativePath")
        }
        upperFile.parentFile?.mkdirs()
        upperFile.writeBytes(content)

        mergedFile.parentFile?.mkdirs()
        val mergedParentCanonical = mergedFile.parentFile?.canonicalFile
        if (mergedParentCanonical == null ||
            (mergedParentCanonical.path != mergedRootCanonical.path &&
                !mergedParentCanonical.path.startsWith(mergedRootCanonical.path + File.separator))
        ) {
            throw SecurityException("Blocked symlink parent escape in overlay write: $relativePath")
        }
        deleteEntryWithoutFollowingSymlink(mergedFile)
        createSymlinkOrCopy(upperFile, mergedFile)
        refreshSummary()
        upperFile
    }

    /**
     * Instant prefix/container clone: copies ONLY the writable `upper/` overlay delta and
     * re-links the shared read-only base layer (millisecond clone, zero base duplication).
     */
    fun cloneContainer(
        sourceContainerId: String,
        newContainerId: String,
        newDisplayName: String
    ): ContainerOverlayRecord = synchronized(storageLock) {
        val source = getContainerRecord(sourceContainerId)
            ?: throw IllegalArgumentException("Source container not found: $sourceContainerId")
        val baseLayer = getBaseLayer(source.baseLayerId)
            ?: throw IllegalArgumentException("Base layer missing: ${source.baseLayerId}")

        val safeNewId = sanitizeId(newContainerId)
        val newDir = File(containersRoot, safeNewId)
        if (newDir.exists()) {
            clearDirectoryWithoutFollowingSymlinks(File(newDir, "merged"))
            newDir.deleteRecursively()
        }
        val newUpper = File(newDir, "upper").apply { mkdirs() }
        val newMerged = File(newDir, "merged").apply { mkdirs() }

        val srcUpper = File(source.upperPath)
        if (srcUpper.isDirectory) {
            srcUpper.copyRecursively(newUpper, overwrite = true)
        }
        materializeMergedView(File(baseLayer.rootPath), newUpper, newMerged)

        val cloned = ContainerOverlayRecord(
            containerId = safeNewId,
            displayName = newDisplayName,
            baseLayerId = source.baseLayerId,
            upperPath = newUpper.absolutePath,
            mergedPath = newMerged.absolutePath,
            createdAtEpochMs = System.currentTimeMillis()
        )
        writeTextAtomically(File(newDir, "container_manifest.json"), serializeContainer(cloned))
        refreshSummary()
        cloned
    }

    /**
     * Cleanly resets a container's writable `upper/` overlay back to a pristine base layer state.
     */
    fun resetContainerOverlay(containerId: String): Boolean = synchronized(storageLock) {
        val record = getContainerRecord(containerId) ?: return false
        val baseLayer = getBaseLayer(record.baseLayerId) ?: return false
        val upperDir = File(record.upperPath)
        val mergedDir = File(record.mergedPath)

        upperDir.deleteRecursively()
        upperDir.mkdirs()
        clearDirectoryWithoutFollowingSymlinks(mergedDir)
        mergedDir.mkdirs()
        materializeMergedView(File(baseLayer.rootPath), upperDir, mergedDir)
        refreshSummary()
        true
    }

    fun deleteContainer(containerId: String): Boolean = synchronized(storageLock) {
        val safeId = sanitizeId(containerId)
        val dir = File(containersRoot, safeId)
        if (!dir.exists()) return false
        val merged = File(dir, "merged")
        clearDirectoryWithoutFollowingSymlinks(merged)
        val deleted = dir.deleteRecursively()
        refreshSummary()
        deleted
    }

    fun getBaseLayer(layerId: String): ReadOnlyBaseLayer? {
        val manifest = File(File(roLayersRoot, sanitizeId(layerId)), "layer_manifest.json")
        if (!manifest.isFile) return null
        return runCatching { parseLayer(manifest.readText()) }.getOrNull()
    }

    fun getContainerRecord(containerId: String): ContainerOverlayRecord? {
        val manifest = File(File(containersRoot, sanitizeId(containerId)), "container_manifest.json")
        if (!manifest.isFile) return null
        return runCatching { parseContainer(manifest.readText()) }.getOrNull()
    }

    /**
     * Walks real storage directories and queries `StatFs` for exact physical vs logical usage
     * and deduplication savings.
     */
    fun refreshSummary(): StorageSummary {
        val layers = roLayersRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir ->
                val manifest = File(dir, "layer_manifest.json")
                if (!manifest.isFile) return@mapNotNull null
                runCatching {
                    val parsed = parseLayer(manifest.readText())
                    val (liveBytes, liveCount) = measureRegularFiles(File(parsed.rootPath))
                    parsed.copy(sizeBytes = liveBytes, fileCount = liveCount)
                }.getOrNull()
            }
            ?.sortedBy { it.displayName.lowercase(Locale.US) }
            ?: emptyList()

        val layerById = layers.associateBy { it.layerId }

        val usages = containersRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { dir ->
                val manifest = File(dir, "container_manifest.json")
                if (!manifest.isFile) return@mapNotNull null
                runCatching {
                    val rec = parseContainer(manifest.readText())
                    val baseSize = layerById[rec.baseLayerId]?.sizeBytes ?: 0L
                    val (deltaBytes, deltaCount) = measureRegularFiles(File(rec.upperPath))
                    ContainerDiskUsage(
                        record = rec,
                        baseLayerSizeBytes = baseSize,
                        upperDeltaBytes = deltaBytes,
                        logicalTotalBytes = baseSize + deltaBytes,
                        upperFileCount = deltaCount
                    )
                }.getOrNull()
            }
            ?.sortedBy { it.record.displayName.lowercase(Locale.US) }
            ?: emptyList()

        val totalBaseBytes = layers.sumOf { it.sizeBytes }
        val totalDeltaBytes = usages.sumOf { it.upperDeltaBytes }
        val totalPhysical = totalBaseBytes + totalDeltaBytes
        val totalLogical = usages.sumOf { it.logicalTotalBytes }
        val savings = (totalLogical - totalPhysical).coerceAtLeast(0L)

        val (freeBytes, totalDeviceBytes) = readDeviceDiskStats(filesDir)

        val next = StorageSummary(
            baseLayers = layers,
            containers = usages,
            totalBaseLayersBytes = totalBaseBytes,
            totalOverlayDeltaBytes = totalDeltaBytes,
            totalPhysicalBytes = totalPhysical,
            totalLogicalBytes = totalLogical,
            deduplicatedSavingsBytes = savings,
            deviceFreeBytes = freeBytes,
            deviceTotalBytes = totalDeviceBytes
        )
        _summary.value = next
        return next
    }

    private fun materializeMergedView(baseContentDir: File, upperDir: File, mergedDir: File) {
        clearDirectoryWithoutFollowingSymlinks(mergedDir)
        mergedDir.mkdirs()

        // Step 1: Symlink every regular file from the read-only base layer into merged/
        if (baseContentDir.isDirectory) {
            baseContentDir.walkTopDown().forEach { src ->
                if (src == baseContentDir) return@forEach
                val rel = src.relativeTo(baseContentDir).path
                val dst = File(mergedDir, rel)
                if (src.isDirectory) {
                    dst.mkdirs()
                } else if (src.isFile) {
                    dst.parentFile?.mkdirs()
                    createSymlinkOrCopy(src, dst)
                }
            }
        }

        // Step 2: Overlay writable upper/ files on top (replacing base symlinks cleanly)
        if (upperDir.isDirectory) {
            upperDir.walkTopDown().forEach { src ->
                if (src == upperDir) return@forEach
                val rel = src.relativeTo(upperDir).path
                val dst = File(mergedDir, rel)
                if (src.isDirectory) {
                    dst.mkdirs()
                } else if (src.isFile) {
                    dst.parentFile?.mkdirs()
                    deleteEntryWithoutFollowingSymlink(dst)
                    createSymlinkOrCopy(src, dst)
                }
            }
        }
    }

    private fun createSymlinkOrCopy(target: File, link: File) {
        val osLinked = runCatching {
            Os.symlink(target.absolutePath, link.absolutePath)
            Files.exists(link.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        }.getOrDefault(false)
        if (osLinked) return

        val nioLinked = runCatching {
            Files.createSymbolicLink(link.toPath(), target.toPath())
            Files.exists(link.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        }.getOrDefault(false)
        if (!nioLinked) {
            target.copyTo(link, overwrite = true)
        }
    }

    private fun deleteEntryWithoutFollowingSymlink(entry: File) {
        runCatching { Files.deleteIfExists(entry.toPath()) }
            .onFailure { if (entry.exists()) entry.delete() }
    }

    private fun clearDirectoryWithoutFollowingSymlinks(dir: File) {
        if (!dir.exists()) return
        val children = dir.listFiles() ?: return
        for (child in children) {
            val isSym = runCatching { Files.isSymbolicLink(child.toPath()) }.getOrDefault(false)
            if (isSym) {
                deleteEntryWithoutFollowingSymlink(child)
            } else if (child.isDirectory) {
                clearDirectoryWithoutFollowingSymlinks(child)
                child.delete()
            } else {
                child.delete()
            }
        }
    }

    private fun measureRegularFiles(root: File): Pair<Long, Int> {
        if (!root.isDirectory) return 0L to 0
        var bytes = 0L
        var count = 0
        root.walkTopDown().forEach { f ->
            val isSym = runCatching { Files.isSymbolicLink(f.toPath()) }.getOrDefault(false)
            if (!isSym && f.isFile) {
                bytes += f.length()
                count++
            }
        }
        return bytes to count
    }

    private fun readDeviceDiskStats(dir: File): Pair<Long, Long> {
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes to stat.totalBytes
        }.getOrElse {
            dir.usableSpace to dir.totalSpace
        }
    }

    private fun sanitizeId(raw: String): String =
        raw.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9._-]"), "_").ifBlank { "default" }

    private fun serializeLayer(l: ReadOnlyBaseLayer): String = JSONObject().apply {
        put("layerId", l.layerId)
        put("displayName", l.displayName)
        put("kind", l.kind)
        put("rootPath", l.rootPath)
        put("sizeBytes", l.sizeBytes)
        put("fileCount", l.fileCount)
        put("createdAtEpochMs", l.createdAtEpochMs)
    }.toString(2)

    private fun parseLayer(raw: String): ReadOnlyBaseLayer {
        val o = JSONObject(raw)
        return ReadOnlyBaseLayer(
            layerId = o.getString("layerId"),
            displayName = o.optString("displayName", o.getString("layerId")),
            kind = o.optString("kind", LayerKind.WINE_PROTON_RUNTIME.name),
            rootPath = o.getString("rootPath"),
            sizeBytes = o.optLong("sizeBytes", 0L),
            fileCount = o.optInt("fileCount", 0),
            createdAtEpochMs = o.optLong("createdAtEpochMs", 0L)
        )
    }

    private fun serializeContainer(c: ContainerOverlayRecord): String = JSONObject().apply {
        put("containerId", c.containerId)
        put("displayName", c.displayName)
        put("baseLayerId", c.baseLayerId)
        put("upperPath", c.upperPath)
        put("mergedPath", c.mergedPath)
        put("createdAtEpochMs", c.createdAtEpochMs)
    }.toString(2)

    private fun parseContainer(raw: String): ContainerOverlayRecord {
        val o = JSONObject(raw)
        return ContainerOverlayRecord(
            containerId = o.getString("containerId"),
            displayName = o.optString("displayName", o.getString("containerId")),
            baseLayerId = o.getString("baseLayerId"),
            upperPath = o.getString("upperPath"),
            mergedPath = o.getString("mergedPath"),
            createdAtEpochMs = o.optLong("createdAtEpochMs", 0L)
        )
    }

    private fun writeTextAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp.${Thread.currentThread().id}")
        java.io.FileOutputStream(tmp).use { fos ->
            fos.write(content.toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }
}
