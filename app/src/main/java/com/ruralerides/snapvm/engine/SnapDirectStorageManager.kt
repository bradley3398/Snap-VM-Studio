package com.ruralerides.snapvm.engine

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale

/**
 * Zero-copy direct disk & ISO access manager for GitHub-Release builds.
 *
 * Uses MANAGE_EXTERNAL_STORAGE (Android 11+) or legacy READ/WRITE_EXTERNAL_STORAGE
 * (Android 9–10) when explicitly granted by the user so QEMU can bind directly to
 * /sdcard/Downloads/, /sdcard/SnapVM/, or mounted external volumes without copying
 * multi-gigabyte images. Falls back seamlessly to SAF whenever ungranted.
 */
object SnapDirectStorageManager {

    private val APPROVED_EXTENSIONS = setOf(
        "iso", "img", "qcow2", "qcow", "raw", "vmdk", "vhd", "vhdx", "vdi", "bin", "fd", "rom"
    )

    private val DEFAULT_ALLOWED_ROOT_PREFIXES = listOf(
        "/sdcard/Download",
        "/sdcard/Downloads",
        "/sdcard/SnapVM",
        "/storage/emulated/0/Download",
        "/storage/emulated/0/Downloads",
        "/storage/emulated/0/SnapVM",
        "/storage/"
    )

    data class DirectStorageStatus(
        val allFilesAccessGranted: Boolean,
        val modeLabel: String,
        val fallbackMode: String,
        val recommendedDir: String
    )

    data class PathValidationResult(
        val allowed: Boolean,
        val canonicalPath: String? = null,
        val reason: String
    )

    fun isDirectStorageGranted(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            val readOk = ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            readOk
        }
    }

    fun status(context: Context): DirectStorageStatus {
        val granted = isDirectStorageGranted(context)
        val snapDir = runCatching {
            File(Environment.getExternalStorageDirectory(), "SnapVM").absolutePath
        }.getOrDefault("/sdcard/SnapVM")
        return if (granted) {
            DirectStorageStatus(
                allFilesAccessGranted = true,
                modeLabel = "Zero-Copy Direct Disk & ISO",
                fallbackMode = "Active",
                recommendedDir = snapDir
            )
        } else {
            DirectStorageStatus(
                allFilesAccessGranted = false,
                modeLabel = "SAF Copy Fallback (Grant All Files Access for Zero-Copy)",
                fallbackMode = "SAF",
                recommendedDir = snapDir
            )
        }
    }

    fun buildManageAllFilesIntent(packageName: String): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                val uri = runCatching { Uri.fromParts("package", packageName, null) }.getOrNull()
                if (uri != null) data = uri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                val uri = runCatching { Uri.fromParts("package", packageName, null) }.getOrNull()
                if (uri != null) data = uri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun openManageAllFilesSettings(context: Context): Boolean {
        val primary = buildManageAllFilesIntent(context.packageName)
        val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return UniversalOemSurvivalGuide.launchFirstAvailable(context, listOf(primary, fallback))
    }

    /**
     * Pure-JVM canonical path validator for zero-copy disk/ISO binding.
     * Rejects null bytes, relative traversal segments, private app-data paths of other apps,
     * unapproved extensions, and falls back to SAF when permission is not granted.
     */
    fun validateDirectBindPath(
        rawPath: String,
        allFilesGranted: Boolean,
        allowedRoots: List<String> = DEFAULT_ALLOWED_ROOT_PREFIXES,
        requireExists: Boolean = false
    ): PathValidationResult {
        if (!allFilesGranted) {
            return PathValidationResult(false, null, "saf_fallback_permission_not_granted")
        }
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty() || trimmed.contains('\u0000')) {
            return PathValidationResult(false, null, "empty_or_invalid_path")
        }
        if (trimmed.split('/', '\\').any { it == ".." }) {
            return PathValidationResult(false, null, "path_traversal_rejected")
        }
        val file = File(trimmed)
        if (!file.isAbsolute) {
            return PathValidationResult(false, null, "path_must_be_absolute")
        }
        val canonical = runCatching { file.canonicalPath }.getOrElse {
            return PathValidationResult(false, null, "canonicalization_failed")
        }
        // Block private Android/data and Android/obb directories to avoid cross-app poking.
        val lower = canonical.lowercase(Locale.US)
        if (lower.contains("/android/data/") || lower.contains("/android/obb/") || lower.startsWith("/data/")) {
            return PathValidationResult(false, null, "restricted_android_private_path")
        }
        val rootMatched = allowedRoots.any { prefix ->
            val normPrefix = prefix.trimEnd('/')
            canonical == normPrefix || canonical.startsWith("$normPrefix/")
        }
        if (!rootMatched) {
            return PathValidationResult(false, null, "outside_approved_storage_roots")
        }
        val ext = file.extension.lowercase(Locale.US)
        if (ext.isNotEmpty() && ext !in APPROVED_EXTENSIONS) {
            return PathValidationResult(false, null, "unsupported_disk_extension")
        }
        if (requireExists && (!file.exists() || !file.isFile || !file.canRead())) {
            return PathValidationResult(false, null, "file_not_readable")
        }
        return PathValidationResult(true, canonical, "ok_zero_copy")
    }
}
