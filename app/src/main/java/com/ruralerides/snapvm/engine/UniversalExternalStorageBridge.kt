package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File
import java.io.FileOutputStream

/**
 * Zero-permission Storage Access Framework (SAF) bridge for microSD cards and USB-C OTG drives.
 * Never requests MANAGE_EXTERNAL_STORAGE or broad legacy storage permissions.
 */
object UniversalExternalStorageBridge {

    private const val PREFS_NAME = "snapvm_saf_storage"
    private const val KEY_TREE_URI = "external_tree_uri"

    fun createFolderPickerIntent(): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }

    fun persistSelectedTreeUri(context: Context, uri: Uri): Boolean {
        return runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_TREE_URI, uri.toString())
                .apply()
            true
        }.getOrDefault(false)
    }

    fun getPersistedTreeUri(context: Context): Uri? {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TREE_URI, null)
            ?.takeIf { it.isNotBlank() }
            ?: return null
        return runCatching { Uri.parse(raw) }.getOrNull()
    }

    fun clearPersistedTreeUri(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_TREE_URI)
            .apply()
    }

    /**
     * Copies a safe, size-bounded file from a SAF tree document URI into the local shared fabric.
     */
    fun importDocumentToLocalDir(
        context: Context,
        documentUri: Uri,
        targetFileName: String,
        targetDir: File,
        maxBytes: Long = 512L * 1024L * 1024L
    ): File? {
        val cleanName = sanitizeFileName(targetFileName) ?: return null
        targetDir.mkdirs()
        val outFile = File(targetDir, cleanName)
        if (!outFile.canonicalPath.startsWith(targetDir.canonicalPath)) return null

        return runCatching {
            var total = 0L
            context.contentResolver.openInputStream(documentUri)?.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > maxBytes) {
                            throw IllegalStateException("File exceeds safety limit")
                        }
                        output.write(buf, 0, read)
                    }
                }
            } ?: return null
            outFile
        }.getOrElse {
            runCatching { outFile.delete() }
            null
        }
    }

    fun isDocumentTreeReadable(context: Context, treeUri: Uri): Boolean {
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            context.contentResolver.query(
                childrenUri,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null
            )?.use { true } ?: false
        }.getOrDefault(false)
    }

    fun sanitizeFileName(raw: String): String? {
        val trimmed = raw.trim().replace('\\', '/').substringAfterLast('/')
        if (trimmed.isBlank() || trimmed == "." || trimmed == ".." || trimmed.contains('\u0000')) return null
        return trimmed.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(128).ifBlank { null }
    }
}
