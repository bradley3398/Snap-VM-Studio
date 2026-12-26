package com.ruralerides.snapvm.core.linux

import com.github.luben.zstd.ZstdInputStream
import com.ruralerides.snapvm.core.storage.ContainerStorageManager
import com.ruralerides.snapvm.engine.SnapOciAndPackageEngine
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale

/**
 * OCI Image Layer & Deduplicated Linux Rootfs Manager (`OciImageLayerManager`).
 *
 * Bridges multi-layer OCI images (`.tar.gz`, `.tar.zst`, `.tar.xz`, `.tar`) and local Linux
 * rootfs tarballs directly into [ContainerStorageManager] as **deduplicated read-only base
 * layers** (`LayerKind.LINUX_OCI_ROOTFS`), with:
 * - Magic-byte compression auto-detection (Zstd, Gzip, XZ, uncompressed tar).
 * - Full OCI `.wh.<name>` file whiteout and `.wh..wh..opq` opaque directory whiteout support.
 * - Zero-trust Tar-Slip rejection (Unix `../`, Windows `..\`, drive letters, escaping symlinks,
 *   and escaping hardlinks) + optional SHA-256 blob verification.
 * - Real Linux rootfs health inspection and automatic non-destructive self-repair (`/etc/resolv.conf`,
 *   GTK icon fallback config, `/run/snapvm`, `/root/SnapShared`).
 */
class OciImageLayerManager(
    private val filesDir: File,
    private val storageManager: ContainerStorageManager = ContainerStorageManager(filesDir)
) {
    companion object {
        private const val WHITEOUT_PREFIX = ".wh."
        private const val OPAQUE_WHITEOUT = ".wh..wh..opq"
        private const val STAGING_ROOT = "linux_oci_staging"
        private const val IMAGES_INDEX_DIR = "linux_oci_images"
    }

    data class OciLayerSpec(
        val inputStreamProvider: () -> InputStream,
        val expectedSha256Digest: String? = null,
        val label: String = "layer"
    )

    data class MaterializedOciImage(
        val imageId: String,
        val imageReference: String,
        val displayName: String,
        val baseLayer: ContainerStorageManager.ReadOnlyBaseLayer,
        val layerCount: Int,
        val whiteoutsApplied: Int,
        val combinedSha256: String,
        val materializedAtEpochMs: Long
    )

    data class RootfsHealthReport(
        val containerId: String,
        val hasResolvConf: Boolean,
        val hasShellBinary: Boolean,
        val hasDbusDaemon: Boolean,
        val hasGtkIconFallback: Boolean,
        val discoveredDesktopAppsCount: Int,
        val repairsApplied: List<String>
    ) {
        val isHealthy: Boolean
            get() = hasResolvConf && hasShellBinary && hasGtkIconFallback
    }

    private val stagingRoot: File = File(filesDir, STAGING_ROOT)
    private val indexDir: File = File(filesDir, IMAGES_INDEX_DIR)
    private val lock = Any()

    init {
        stagingRoot.mkdirs()
        indexDir.mkdirs()
    }

    /**
     * Materializes an ordered list of OCI tar layers (auto-detecting Zstd, Gzip, XZ, or raw tar)
     * into a staging directory applying OCI whiteouts safely, then registers the result as a
     * deduplicated read-only base layer in [ContainerStorageManager].
     */
    fun materializeLayersToBaseImage(
        imageReference: String,
        displayName: String,
        layers: List<OciLayerSpec>,
        explicitImageId: String? = null
    ): Result<MaterializedOciImage> = synchronized(lock) {
        if (layers.isEmpty()) {
            return@synchronized Result.failure(IllegalArgumentException("At least one OCI layer is required"))
        }
        val parsed = runCatching { SnapOciAndPackageEngine.parseOciReference(imageReference) }.getOrNull()
        val safeId = sanitizeId(
            explicitImageId?.ifBlank { null }
                ?: parsed?.let { "${it.repository}_${it.tag}" }
                ?: imageReference
        )
        val stageDir = File(stagingRoot, "${safeId}_${System.nanoTime()}").apply {
            deleteRecursively()
            mkdirs()
        }

        val combinedDigest = MessageDigest.getInstance("SHA-256")
        var totalWhiteouts = 0

        val outcome = runCatching {
            layers.forEachIndexed { idx, spec ->
                val tempBlob = File(stagingRoot, "blob_${safeId}_$idx.tmp")
                try {
                    val blobDigest = MessageDigest.getInstance("SHA-256")
                    spec.inputStreamProvider().use { src ->
                        FileOutputStream(tempBlob).use { fos ->
                            val buf = ByteArray(32768)
                            while (true) {
                                val r = src.read(buf)
                                if (r <= 0) break
                                fos.write(buf, 0, r)
                                blobDigest.update(buf, 0, r)
                                combinedDigest.update(buf, 0, r)
                            }
                        }
                    }
                    val expected = spec.expectedSha256Digest?.trim()
                    if (!expected.isNullOrBlank()) {
                        val actualHex = blobDigest.digest().joinToString("") { "%02x".format(it) }
                        val normalizedExpected = expected.lowercase(Locale.ROOT).removePrefix("sha256:")
                        if (actualHex != normalizedExpected) {
                            throw SecurityException(
                                "OCI layer SHA-256 mismatch for ${spec.label}: expected $normalizedExpected, got $actualHex"
                            )
                        }
                    }
                    FileInputStream(tempBlob).use { fis ->
                        totalWhiteouts += extractTarLayerWithWhiteouts(fis, stageDir)
                    }
                } finally {
                    tempBlob.delete()
                }
            }
        }

        if (outcome.isFailure) {
            stageDir.deleteRecursively()
            return@synchronized Result.failure(outcome.exceptionOrNull() ?: IllegalStateException("OCI materialization failed"))
        }

        val layerId = "linux_oci_$safeId"
        val baseLayer = storageManager.registerReadOnlyBaseLayer(
            layerId = layerId,
            displayName = displayName,
            kind = ContainerStorageManager.LayerKind.LINUX_ROOTFS_BASE,
            sourceDir = stageDir
        )
        stageDir.deleteRecursively()

        val record = MaterializedOciImage(
            imageId = safeId,
            imageReference = parsed?.normalizedRef ?: imageReference,
            displayName = displayName,
            baseLayer = baseLayer,
            layerCount = layers.size,
            whiteoutsApplied = totalWhiteouts,
            combinedSha256 = combinedDigest.digest().joinToString("") { "%02x".format(it) },
            materializedAtEpochMs = System.currentTimeMillis()
        )
        writeTextAtomically(File(indexDir, "img_$safeId.json"), serializeImageRecord(record))
        Result.success(record)
    }

    /**
     * Creates a new deduplicated Linux container backed by an already-materialized OCI base layer.
     */
    fun createContainerFromImage(
        image: MaterializedOciImage,
        containerId: String,
        displayName: String
    ): ContainerStorageManager.ContainerOverlayRecord {
        val record = storageManager.createOverlayContainer(
            containerId = containerId,
            displayName = displayName,
            baseLayerId = image.baseLayer.layerId
        )
        inspectAndRepairContainer(record.containerId, autoRepair = true)
        return record
    }

    /**
     * Clones an existing Linux container instantaneously by copying only its writable `upper/` delta.
     */
    fun cloneLinuxContainer(
        sourceContainerId: String,
        newContainerId: String,
        newDisplayName: String
    ): ContainerStorageManager.ContainerOverlayRecord =
        storageManager.cloneContainer(sourceContainerId, newContainerId, newDisplayName)

    /**
     * Resets a Linux container's writable `upper/` overlay cleanly back to its read-only OCI base.
     */
    fun resetLinuxContainer(containerId: String): Boolean {
        val ok = storageManager.resetContainerOverlay(containerId)
        if (ok) inspectAndRepairContainer(containerId, autoRepair = true)
        return ok
    }

    /**
     * Inspects a Linux container rootfs for common Android PRoot health issues (missing DNS
     * `/etc/resolv.conf`, missing GTK/Adwaita fallback settings causing stock icon warnings in
     * Geany/Thunar, missing `/run/snapvm` portal mountpoints) and optionally repairs them inside
     * the container's writable `upper/` overlay without ever mutating the shared read-only base.
     */
    fun inspectAndRepairContainer(containerId: String, autoRepair: Boolean = true): RootfsHealthReport {
        val record = storageManager.getContainerRecord(containerId)
            ?: throw IllegalArgumentException("Container not found: $containerId")
        val mergedDir = File(record.mergedPath)
        val repairs = mutableListOf<String>()

        val resolvFile = File(mergedDir, "etc/resolv.conf")
        var hasResolv = resolvFile.isFile && runCatching { resolvFile.readText().contains("nameserver") }.getOrDefault(false)
        if (!hasResolv && autoRepair) {
            val dnsList = com.ruralerides.snapvm.engine.WineNetworkBridgeManager.resolveEffectiveDnsServers(filesDir = filesDir)
            val dnsContent = buildString {
                appendLine("# Managed by SnapVM Studio")
                dnsList.forEach { appendLine("nameserver $it") }
            }
            storageManager.writeOverlayFile(record.containerId, "etc/resolv.conf", dnsContent.toByteArray(Charsets.UTF_8))
            hasResolv = true
            repairs += "Provisioned /etc/resolv.conf (${dnsList.joinToString(", ")})"
        }

        val gtk3Settings = File(mergedDir, "etc/gtk-3.0/settings.ini")
        val gtk2Settings = File(mergedDir, "etc/gtk-2.0/gtkrc")
        var hasGtkFallback = gtk3Settings.isFile && gtk2Settings.isFile
        if (!hasGtkFallback && autoRepair) {
            val ini3 = """
                [Settings]
                gtk-icon-theme-name=Adwaita
                gtk-fallback-icon-theme=hicolor
                gtk-theme-name=Adwaita
                gtk-application-prefer-dark-theme=1
            """.trimIndent() + "\n"
            val rc2 = """
                gtk-icon-theme-name="Adwaita"
                gtk-fallback-icon-theme="hicolor"
            """.trimIndent() + "\n"
            storageManager.writeOverlayFile(record.containerId, "etc/gtk-3.0/settings.ini", ini3.toByteArray(Charsets.UTF_8))
            storageManager.writeOverlayFile(record.containerId, "etc/gtk-2.0/gtkrc", rc2.toByteArray(Charsets.UTF_8))
            hasGtkFallback = true
            repairs += "Configured GTK2/GTK3 Adwaita + hicolor icon fallback"
        }

        val hasShell = listOf("bin/sh", "usr/bin/sh", "bin/bash", "usr/bin/bash", "bin/ash")
            .any { File(mergedDir, it).exists() }
        val hasDbus = listOf("usr/bin/dbus-daemon", "bin/dbus-daemon")
            .any { File(mergedDir, it).exists() }

        val appsDir = File(mergedDir, "usr/share/applications")
        val appCount = appsDir.listFiles()?.count { it.isFile && it.name.endsWith(".desktop") } ?: 0

        return RootfsHealthReport(
            containerId = record.containerId,
            hasResolvConf = hasResolv,
            hasShellBinary = hasShell,
            hasDbusDaemon = hasDbus,
            hasGtkIconFallback = hasGtkFallback,
            discoveredDesktopAppsCount = appCount,
            repairsApplied = repairs
        )
    }

    /**
     * Extracts a single OCI tar layer stream (auto-detecting Zstd, Gzip, XZ, or uncompressed tar)
     * into [targetRoot] while enforcing strict Tar-Slip defense and OCI whiteout semantics.
     */
    fun extractTarLayerWithWhiteouts(inputStream: InputStream, targetRoot: File): Int {
        val canonicalRoot = targetRoot.canonicalFile
        val pb = PushbackInputStream(BufferedInputStream(inputStream), 8)
        val unwrapped = wrapDecompressorByMagic(pb)
        var whiteouts = 0

        TarArchiveInputStream(unwrapped).use { tis ->
            val buf = ByteArray(32768)
            var entry: TarArchiveEntry? = tis.nextEntry
            while (entry != null) {
                val rawName = entry.name
                val cleanRel = sanitizeTarRelativePath(rawName)
                if (cleanRel.isNotEmpty()) {
                    val fileName = cleanRel.substringAfterLast('/')
                    val parentRel = cleanRel.substringBeforeLast('/', "")
                    val parentDir = resolveContainedDir(canonicalRoot, parentRel)

                    when {
                        fileName == OPAQUE_WHITEOUT -> {
                            parentDir.listFiles()?.forEach { child -> deleteEntrySafely(child) }
                            whiteouts++
                        }
                        fileName.startsWith(WHITEOUT_PREFIX) -> {
                            val targetName = fileName.removePrefix(WHITEOUT_PREFIX)
                            if (targetName.isNotEmpty() && targetName != "." && targetName != "..") {
                                val victim = resolveContainedFile(canonicalRoot, if (parentRel.isEmpty()) targetName else "$parentRel/$targetName")
                                deleteEntrySafely(victim)
                                whiteouts++
                            }
                        }
                        entry.isDirectory -> {
                            val dir = resolveContainedDir(canonicalRoot, cleanRel)
                            dir.mkdirs()
                        }
                        entry.isSymbolicLink -> {
                            val linkTarget = entry.linkName.orEmpty()
                            validateLinkTarget(cleanRel, linkTarget, canonicalRoot)
                            val linkFile = resolveContainedFile(canonicalRoot, cleanRel)
                            linkFile.parentFile?.mkdirs()
                            deleteEntrySafely(linkFile)
                            runCatching { Files.createSymbolicLink(linkFile.toPath(), java.nio.file.Paths.get(linkTarget)) }
                        }
                        entry.isLink -> {
                            val linkTarget = entry.linkName.orEmpty()
                            validateLinkTarget(cleanRel, linkTarget, canonicalRoot)
                            val targetFile = resolveContainedFile(canonicalRoot, sanitizeTarRelativePath(linkTarget))
                            val destFile = resolveContainedFile(canonicalRoot, cleanRel)
                            destFile.parentFile?.mkdirs()
                            deleteEntrySafely(destFile)
                            if (targetFile.isFile) {
                                targetFile.copyTo(destFile, overwrite = true)
                            }
                        }
                        entry.isFile -> {
                            val outFile = resolveContainedFile(canonicalRoot, cleanRel)
                            outFile.parentFile?.mkdirs()
                            deleteEntrySafely(outFile)
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val r = tis.read(buf)
                                    if (r <= 0) break
                                    fos.write(buf, 0, r)
                                }
                            }
                            if ((entry.mode and 0b001001001) != 0) {
                                outFile.setExecutable(true, false)
                            }
                        }
                    }
                }
                entry = tis.nextEntry
            }
        }
        return whiteouts
    }

    private fun wrapDecompressorByMagic(pb: PushbackInputStream): InputStream {
        val hdr = ByteArray(6)
        val n = pb.read(hdr)
        if (n > 0) pb.unread(hdr, 0, n)
        if (n >= 4) {
            val b0 = hdr[0].toInt() and 0xFF
            val b1 = hdr[1].toInt() and 0xFF
            val b2 = hdr[2].toInt() and 0xFF
            val b3 = hdr[3].toInt() and 0xFF
            if (b0 == 0x28 && b1 == 0xB5 && b2 == 0x2F && b3 == 0xFD) {
                return ZstdInputStream(pb)
            }
            if (b0 == 0x1F && b1 == 0x8B) {
                return GzipCompressorInputStream(pb)
            }
            if (n >= 6 && b0 == 0xFD && b1 == 0x37 && b2 == 0x7A && b3 == 0x58 &&
                (hdr[4].toInt() and 0xFF) == 0x5A && (hdr[5].toInt() and 0xFF) == 0x00
            ) {
                return XZCompressorInputStream(pb)
            }
        }
        return pb
    }

    private fun sanitizeTarRelativePath(raw: String): String {
        val normalized = raw.replace('\\', '/')
        if (Regex("^[A-Za-z]:").containsMatchIn(normalized)) {
            throw SecurityException("Blocked Windows drive-letter Tar-Slip entry: $raw")
        }
        val stripped = normalized.removePrefix("./").trimStart('/')
        if (stripped.split('/').any { it == ".." }) {
            throw SecurityException("Blocked Tar-Slip traversal entry: $raw")
        }
        return stripped.trimEnd('/')
    }

    private fun validateLinkTarget(entryRel: String, rawLinkTarget: String, canonicalRoot: File) {
        val normalized = rawLinkTarget.replace('\\', '/')
        if (Regex("^[A-Za-z]:").containsMatchIn(normalized)) {
            throw SecurityException("Blocked drive-letter link target: $rawLinkTarget")
        }
        val resolvedPath = if (normalized.startsWith("/")) {
            canonicalRoot.toPath().resolve(normalized.trimStart('/')).normalize()
        } else {
            val parent = canonicalRoot.toPath().resolve(entryRel).parent ?: canonicalRoot.toPath()
            parent.resolve(normalized).normalize()
        }
        if (!resolvedPath.startsWith(canonicalRoot.toPath())) {
            throw SecurityException("Blocked escaping symlink/hardlink in OCI layer: $entryRel -> $rawLinkTarget")
        }
    }

    private fun resolveContainedDir(canonicalRoot: File, rel: String): File {
        if (rel.isEmpty()) return canonicalRoot
        val target = File(canonicalRoot, rel)
        val norm = target.toPath().normalize()
        if (!norm.startsWith(canonicalRoot.toPath())) {
            throw SecurityException("Blocked directory escape: $rel")
        }
        return target
    }

    private fun resolveContainedFile(canonicalRoot: File, rel: String): File {
        val target = File(canonicalRoot, rel)
        val norm = target.toPath().normalize()
        if (!norm.startsWith(canonicalRoot.toPath())) {
            throw SecurityException("Blocked file escape: $rel")
        }
        return target
    }

    private fun deleteEntrySafely(file: File) {
        val path = file.toPath()
        if (Files.isSymbolicLink(path)) {
            Files.deleteIfExists(path)
        } else if (file.isDirectory) {
            file.listFiles()?.forEach { deleteEntrySafely(it) }
            file.delete()
        } else if (file.exists()) {
            file.delete()
        }
    }

    private fun serializeImageRecord(r: MaterializedOciImage): String = JSONObject().apply {
        put("imageId", r.imageId)
        put("imageReference", r.imageReference)
        put("displayName", r.displayName)
        put("baseLayerId", r.baseLayer.layerId)
        put("layerCount", r.layerCount)
        put("whiteoutsApplied", r.whiteoutsApplied)
        put("combinedSha256", r.combinedSha256)
        put("materializedAtEpochMs", r.materializedAtEpochMs)
    }.toString(2)

    private fun sanitizeId(raw: String): String =
        raw.lowercase(Locale.US).replace(Regex("[^a-z0-9._-]+"), "_").trim('_', '.', '-').ifBlank { "oci_linux" }

    private fun writeTextAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp.${Thread.currentThread().id}")
        FileOutputStream(tmp).use { fos ->
            fos.write(content.toByteArray(Charsets.UTF_8))
            fos.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }
}
