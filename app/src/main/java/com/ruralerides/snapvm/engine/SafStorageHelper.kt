package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.FileDescriptor

data class ResolvedStorageTarget(
    val pathForQemu: String,
    val inheritablePfd: ParcelFileDescriptor? = null,
    val dupedFd: FileDescriptor? = null
)

/**
 * Handles Android Storage Access Framework (SAF) file and directory tree URI persistence,
 * metadata lookup, and resolving real paths or inheritable /proc/self/fd/<fd> descriptors for QEMU.
 */
class SafStorageHelper(private val context: Context) {

    fun persistUriPermission(uri: Uri) {
        val resolver = context.contentResolver
        try {
            resolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (_: SecurityException) {
            try {
                resolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
            }
        }
    }

    fun queryUriDisplayNameAndSize(uri: Uri): Pair<String, Long> {
        var displayName = uri.lastPathSegment ?: "image.bin"
        var sizeBytes = 0L
        try {
            val cursor: Cursor? = context.contentResolver.query(uri, null, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val nameIdx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = it.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx != -1) {
                        displayName = it.getString(nameIdx) ?: displayName
                    }
                    if (sizeIdx != -1 && !it.isNull(sizeIdx)) {
                        sizeBytes = it.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return displayName to sizeBytes
    }

    fun queryDirectoryTreeName(treeUri: Uri): String {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            docId.substringAfterLast(':').ifBlank { docId }
        } catch (_: Exception) {
            treeUri.lastPathSegment ?: "SharedFolder"
        }
    }

    /**
     * Resolves a SAF directory tree URI to a real host path for QEMU virtio-9p or SMB sharing,
     * falling back to an app-local shared folder directory if the provider is virtual.
     */
    fun resolveDirectoryPathForQemu(treeUriOrPath: String?): String? {
        if (treeUriOrPath.isNullOrBlank()) return null
        if (!treeUriOrPath.startsWith("content://")) {
            val dir = File(treeUriOrPath)
            if (dir.exists() && dir.isDirectory) return dir.absolutePath
        }
        return try {
            val uri = Uri.parse(treeUriOrPath)
            if (uri.authority == "com.android.externalstorage.documents") {
                val docId = DocumentsContract.getTreeDocumentId(uri)
                val parts = docId.split(":")
                if (parts.size >= 2 && parts[0].equals("primary", ignoreCase = true)) {
                    val candidate = File(Environment.getExternalStorageDirectory(), parts[1])
                    if (candidate.exists()) return candidate.absolutePath
                }
            }
            val fallbackDir = File(context.filesDir, "shared_folder").apply { mkdirs() }
            fallbackDir.absolutePath
        } catch (_: Exception) {
            File(context.filesDir, "shared_folder").apply { mkdirs() }.absolutePath
        }
    }

    /**
     * Resolves a persisted SAF file URI or filesystem path into a real POSIX path that child
     * QEMU processes spawned via Android `ProcessBuilder` can open directly.
     *
     * Note: Android's `ProcessBuilder` / ART closes file descriptors > 2 (`FD_CLOEXEC` / `close_range`)
     * on `exec()`, so `/proc/self/fd/<N>` fails in child processes with ENOENT. When scoped storage
     * blocks direct path access to a SAF `content://` URI, we stage the file once into
     * `filesDir/saf_cache/` (reusing it instantly on subsequent launches when file size matches).
     */
    fun resolveForQemuProcess(
        uriOrPath: String,
        readOnly: Boolean,
        onProgress: ((String) -> Unit)? = null
    ): ResolvedStorageTarget? {
        if (!uriOrPath.startsWith("content://") && !uriOrPath.startsWith("file://")) {
            val f = File(uriOrPath)
            return if (f.exists() && f.canRead()) ResolvedStorageTarget(f.absolutePath) else null
        }

        val uri = Uri.parse(uriOrPath)
        if (uri.scheme == "file") {
            val path = uri.path ?: return null
            val f = File(path)
            return if (f.exists() && f.canRead()) ResolvedStorageTarget(f.absolutePath) else null
        }

        tryResolveExternalStoragePath(uri)?.let { directPath ->
            val file = File(directPath)
            if (file.exists() && file.canRead() && (readOnly || file.canWrite())) {
                // Verify we can actually open with the required mode (not blocked by Android 11+ scoped storage)
                val directOpenOk = try {
                    if (readOnly) {
                        java.io.FileInputStream(file).use { it.read() }
                    } else {
                        java.io.RandomAccessFile(file, "rw").use { it.length() }
                    }
                    true
                } catch (_: Exception) {
                    false
                }
                if (directOpenOk) {
                    return ResolvedStorageTarget(file.absolutePath)
                }
            }
        }

        val (rawDisplayName, expectedSize) = queryUriDisplayNameAndSize(uri)
        val safeName = rawDisplayName
            .substringAfterLast('/')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "saf_image.bin" }
            .take(64)
        val uriHash = (uriOrPath.hashCode().toUInt().toString(16)).padStart(8, '0')
        val cacheDir = File(context.filesDir, "saf_cache").apply { mkdirs() }
        val targetFile = File(cacheDir, "${uriHash}_$safeName")

        if (targetFile.exists() && targetFile.length() > 0L) {
            if (expectedSize <= 0L || targetFile.length() == expectedSize) {
                onProgress?.invoke("Using cached SAF image '${targetFile.name}' (${targetFile.length() / (1024 * 1024)} MB)")
                return ResolvedStorageTarget(targetFile.absolutePath)
            }
        }

        if (expectedSize > 0L && cacheDir.usableSpace < expectedSize + (64L * 1024L * 1024L)) {
            onProgress?.invoke(
                "Not enough free internal storage to stage '$safeName' (need ${expectedSize / (1024 * 1024)} MB, free ${cacheDir.usableSpace / (1024 * 1024)} MB)"
            )
            return null
        }

        val partFile = File(cacheDir, "${uriHash}_$safeName.part")
        if (partFile.exists()) partFile.delete()

        return try {
            val input = context.contentResolver.openInputStream(uri) ?: return null
            val totalMb = if (expectedSize > 0L) expectedSize / (1024 * 1024) else -1L
            onProgress?.invoke(
                if (totalMb > 0L) "Staging SAF file '$safeName' ($totalMb MB) for native QEMU access..."
                else "Staging SAF file '$safeName' for native QEMU access..."
            )
            var copied = 0L
            var lastLoggedMb = 0L
            input.use { src ->
                java.io.FileOutputStream(partFile).use { dst ->
                    val buf = ByteArray(4 * 1024 * 1024)
                    var read: Int
                    while (src.read(buf).also { read = it } != -1) {
                        dst.write(buf, 0, read)
                        copied += read
                        val copiedMb = copied / (1024 * 1024)
                        if (copiedMb - lastLoggedMb >= 256L) {
                            lastLoggedMb = copiedMb
                            if (totalMb > 0L) {
                                onProgress?.invoke("Staging '$safeName': $copiedMb / $totalMb MB...")
                            } else {
                                onProgress?.invoke("Staging '$safeName': $copiedMb MB...")
                            }
                        }
                    }
                    dst.flush()
                }
            }
            if (targetFile.exists()) targetFile.delete()
            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
            onProgress?.invoke("Staged '$safeName' (${copied / (1024 * 1024)} MB) ready for QEMU.")
            ResolvedStorageTarget(targetFile.absolutePath)
        } catch (e: Exception) {
            partFile.delete()
            onProgress?.invoke("Failed to stage SAF file '$safeName': ${e.message ?: e.javaClass.simpleName}")
            null
        }
    }

    private fun tryResolveExternalStoragePath(uri: Uri): String? {
        return try {
            if (!DocumentsContract.isDocumentUri(context, uri)) return null
            if (uri.authority != "com.android.externalstorage.documents") return null
            val docId = DocumentsContract.getDocumentId(uri)
            val parts = docId.split(":")
            if (parts.size >= 2 && parts[0].equals("primary", ignoreCase = true)) {
                val base = Environment.getExternalStorageDirectory().absolutePath
                "$base/${parts[1]}"
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun getSafCacheSizeBytes(): Long {
        val cacheDir = File(context.filesDir, "saf_cache")
        if (!cacheDir.exists()) return 0L
        return cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun getSafCacheFileCount(): Int {
        val cacheDir = File(context.filesDir, "saf_cache")
        if (!cacheDir.exists()) return 0
        return cacheDir.listFiles()?.count { it.isFile } ?: 0
    }

    fun clearSafCache(): Pair<Int, Long> {
        val cacheDir = File(context.filesDir, "saf_cache")
        if (!cacheDir.exists()) return 0 to 0L
        var count = 0
        var freedBytes = 0L
        cacheDir.listFiles()?.forEach { file ->
            if (file.isFile) {
                val len = file.length()
                if (file.delete()) {
                    count++
                    freedBytes += len
                }
            }
        }
        return count to freedBytes
    }

    companion object {
        /**
         * Pass 9 #4: Checks whether a disk/container path resides inside app-private POSIX storage
         * (`/data/user/0/...` or `/data/data/...`) for direct UFS 4.0 I/O without FUSE overhead.
         */
        fun isDirectPosixAppPrivatePath(pathOrUri: String): Boolean {
            val trimmed = pathOrUri.trim()
            return trimmed.startsWith("/data/user/") ||
                trimmed.startsWith("/data/data/") ||
                trimmed.contains("/files/disks/") ||
                trimmed.contains("/files/containers/")
        }

        fun isFuseOrSafExternalPath(pathOrUri: String): Boolean {
            val trimmed = pathOrUri.trim()
            if (trimmed.isBlank()) return false
            return trimmed.startsWith("content://") ||
                trimmed.startsWith("/storage/emulated/") ||
                trimmed.startsWith("/sdcard/") ||
                trimmed.startsWith("/mnt/runtime/")
        }

        fun buildFuseSafPerformanceWarning(pathOrUri: String): String? {
            if (!isFuseOrSafExternalPath(pathOrUri)) return null
            return "Scoped Storage FUSE / SAF path detected ($pathOrUri). " +
                "Stage disk or Wine prefix into Direct POSIX App-Private UFS 4.0 storage (context.filesDir) " +
                "to avoid 3×–5× small-file metadata latency."
        }
    }
}

