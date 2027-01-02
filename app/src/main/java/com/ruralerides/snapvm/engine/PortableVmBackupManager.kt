package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Exports and imports portable `.snapvm` VM backup bundles with a JSON manifest
 * and per-entry SHA-256 integrity checks plus strict Zip-Slip path rejection.
 */
object PortableVmBackupManager {

    const val MANIFEST_ENTRY_NAME = "snapvm_manifest.json"
    const val BACKUP_EXTENSION = ".snapvm"
    const val FORMAT_VERSION = 1

    data class BackupEntryDigest(
        val relativePath: String,
        val sizeBytes: Long,
        val sha256Hex: String
    )

    data class BackupManifest(
        val formatVersion: Int,
        val vmName: String,
        val architecture: String,
        val osFamily: String,
        val createdAtMs: Long,
        val entries: List<BackupEntryDigest>
    )

    data class ImportResult(
        val ok: Boolean,
        val manifest: BackupManifest?,
        val extractedFiles: List<File>,
        val error: String? = null
    )

    fun exportBackup(
        vmName: String,
        architecture: String,
        osFamily: String,
        filesToInclude: List<Pair<String, File>>,
        outputZipFile: File
    ): BackupManifest {
        outputZipFile.parentFile?.mkdirs()
        val digests = mutableListOf<BackupEntryDigest>()

        ZipOutputStream(BufferedOutputStream(FileOutputStream(outputZipFile))).use { zos ->
            for ((rawRel, file) in filesToInclude) {
                if (!file.isFile) continue
                val rel = sanitizeRelativePath(rawRel) ?: continue
                val sha = MessageDigest.getInstance("SHA-256")
                var bytesWritten = 0L
                zos.putNextEntry(ZipEntry(rel))
                BufferedInputStream(FileInputStream(file)).use { input ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        sha.update(buf, 0, n)
                        zos.write(buf, 0, n)
                        bytesWritten += n
                    }
                }
                zos.closeEntry()
                digests.add(BackupEntryDigest(rel, bytesWritten, sha.digest().toHexUpper()))
            }

            val manifest = BackupManifest(
                formatVersion = FORMAT_VERSION,
                vmName = vmName,
                architecture = architecture,
                osFamily = osFamily,
                createdAtMs = System.currentTimeMillis(),
                entries = digests
            )
            zos.putNextEntry(ZipEntry(MANIFEST_ENTRY_NAME))
            zos.write(encodeManifestJson(manifest).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            return manifest
        }
    }

    fun importBackup(
        backupZipFile: File,
        targetDir: File,
        maxTotalBytes: Long = 8L * 1024L * 1024L * 1024L
    ): ImportResult {
        if (!backupZipFile.isFile) {
            return ImportResult(false, null, emptyList(), "Backup file not found.")
        }
        targetDir.mkdirs()
        val canonicalRoot = targetDir.canonicalPath + File.separator
        val extracted = mutableListOf<File>()
        val actualDigests = mutableMapOf<String, Pair<Long, String>>()
        var manifest: BackupManifest? = null
        var totalBytes = 0L

        return try {
            ZipInputStream(BufferedInputStream(FileInputStream(backupZipFile))).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }
                    if (entry.name == MANIFEST_ENTRY_NAME) {
                        val json = zis.readBytes().toString(Charsets.UTF_8)
                        manifest = decodeManifestJson(json)
                        zis.closeEntry()
                        continue
                    }
                    val safeRel = sanitizeRelativePath(entry.name)
                        ?: return ImportResult(false, null, emptyList(), "Rejected unsafe archive path: ${entry.name}")
                    val outFile = File(targetDir, safeRel)
                    if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                        return ImportResult(false, null, emptyList(), "Zip-Slip attempt rejected.")
                    }
                    outFile.parentFile?.mkdirs()
                    val sha = MessageDigest.getInstance("SHA-256")
                    var fileBytes = 0L
                    BufferedOutputStream(FileOutputStream(outFile)).use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            totalBytes += n
                            fileBytes += n
                            if (totalBytes > maxTotalBytes) {
                                return ImportResult(false, null, emptyList(), "Backup exceeds safety size limit.")
                            }
                            sha.update(buf, 0, n)
                            out.write(buf, 0, n)
                        }
                    }
                    actualDigests[safeRel] = fileBytes to sha.digest().toHexUpper()
                    extracted.add(outFile)
                    zis.closeEntry()
                }
            }
            val mf = manifest ?: return ImportResult(false, null, extracted, "Missing snapvm_manifest.json")
            for (expected in mf.entries) {
                val actual = actualDigests[expected.relativePath]
                    ?: return ImportResult(false, mf, extracted, "Missing entry: ${expected.relativePath}")
                if (actual.second != expected.sha256Hex.uppercase()) {
                    return ImportResult(false, mf, extracted, "SHA-256 mismatch for ${expected.relativePath}")
                }
            }
            ImportResult(true, mf, extracted, null)
        } catch (e: Exception) {
            ImportResult(false, manifest, extracted, e.message ?: "Import failed")
        }
    }

    fun encodeManifestJson(manifest: BackupManifest): String {
        val arr = JSONArray()
        for (e in manifest.entries) {
            arr.put(
                JSONObject()
                    .put("path", e.relativePath)
                    .put("size", e.sizeBytes)
                    .put("sha256", e.sha256Hex)
            )
        }
        return JSONObject()
            .put("formatVersion", manifest.formatVersion)
            .put("vmName", manifest.vmName)
            .put("architecture", manifest.architecture)
            .put("osFamily", manifest.osFamily)
            .put("createdAtMs", manifest.createdAtMs)
            .put("entries", arr)
            .toString(2)
    }

    fun decodeManifestJson(json: String): BackupManifest {
        val obj = JSONObject(json)
        val arr = obj.optJSONArray("entries") ?: JSONArray()
        val list = mutableListOf<BackupEntryDigest>()
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            list.add(
                BackupEntryDigest(
                    relativePath = e.getString("path"),
                    sizeBytes = e.optLong("size", 0L),
                    sha256Hex = e.optString("sha256", "")
                )
            )
        }
        return BackupManifest(
            formatVersion = obj.optInt("formatVersion", 1),
            vmName = obj.optString("vmName", "SnapVM Backup"),
            architecture = obj.optString("architecture", "x86_64"),
            osFamily = obj.optString("osFamily", "Windows"),
            createdAtMs = obj.optLong("createdAtMs", 0L),
            entries = list
        )
    }

    fun sanitizeRelativePath(raw: String): String? {
        val norm = raw.replace('\\', '/').trimStart('/')
        if (norm.isBlank() || norm.contains('\u0000')) return null
        val parts = norm.split('/')
        if (parts.any { it.isBlank() || it == "." || it == ".." || it.contains(':') }) return null
        return parts.joinToString("/")
    }

    private fun ByteArray.toHexUpper(): String = joinToString("") { "%02X".format(it) }
}
