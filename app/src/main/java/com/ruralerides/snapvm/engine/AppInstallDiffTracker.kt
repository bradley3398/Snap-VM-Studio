package com.ruralerides.snapvm.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Tracks newly installed Windows application files by diffing `Program Files`,
 * `Program Files (x86)`, and `SnapVM_Apps` before and after every install, persisting
 * owned file manifests in `<prefixDir>/.installed_manifests/<appId>.json` for
 * 1-tap Clean Uninstall with zero leftover bloat.
 */
object AppInstallDiffTracker {

    const val MANIFESTS_DIR_NAME = ".installed_manifests"

    private val WATCHED_ROOTS = listOf(
        "drive_c/Program Files",
        "drive_c/Program Files (x86)",
        "drive_c/SnapVM_Apps"
    )

    data class DirectorySnapshot(
        val capturedAtMs: Long,
        val files: Set<String>
    )

    data class InstalledAppManifest(
        val appId: String,
        val displayName: String,
        val primaryExeRelativePath: String?,
        val installedAtMs: Long,
        val ownedFiles: List<String>,
        val appDefaultsKey: String?
    )

    data class CleanUninstallResult(
        val success: Boolean,
        val deletedFiles: Int,
        val deletedDirs: Int,
        val message: String
    )

    fun capturePreInstallSnapshot(prefixDir: File): DirectorySnapshot {
        val set = linkedSetOf<String>()
        WATCHED_ROOTS.forEach { relRoot ->
            val root = File(prefixDir, relRoot)
            if (!root.isDirectory) return@forEach
            root.walkTopDown().forEach { f ->
                if (f.isFile) {
                    val rel = f.relativeTo(prefixDir).path.replace('\\', '/')
                    set += rel
                }
            }
        }
        return DirectorySnapshot(System.currentTimeMillis(), set)
    }

    fun recordPostInstallManifest(
        prefixDir: File,
        preSnapshot: DirectorySnapshot,
        displayName: String,
        appDefaultsKey: String? = null
    ): InstalledAppManifest? {
        val after = capturePreInstallSnapshot(prefixDir)
        val added = after.files.filter { it !in preSnapshot.files }.sorted()
        if (added.isEmpty()) return null

        val primaryExe = added.firstOrNull { rel ->
            val name = rel.substringAfterLast('/').lowercase(Locale.ROOT)
            name.endsWith(".exe") &&
                !name.startsWith("unins") &&
                !name.contains("crashreporter") &&
                !name.contains("updater") &&
                !name.contains("openal-info") &&
                !name.contains("makemhr") &&
                !name.contains("alsoft-config")
        }

        val appId = displayName.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "app_${System.currentTimeMillis()}" }

        val manifest = InstalledAppManifest(
            appId = appId,
            displayName = displayName.trim().ifBlank { appId },
            primaryExeRelativePath = primaryExe,
            installedAtMs = System.currentTimeMillis(),
            ownedFiles = added,
            appDefaultsKey = appDefaultsKey ?: primaryExe?.substringAfterLast('/')
        )

        val dir = File(prefixDir, MANIFESTS_DIR_NAME).apply { mkdirs() }
        val obj = JSONObject().apply {
            put("appId", manifest.appId)
            put("displayName", manifest.displayName)
            put("primaryExeRelativePath", manifest.primaryExeRelativePath ?: JSONObject.NULL)
            put("installedAtMs", manifest.installedAtMs)
            put("appDefaultsKey", manifest.appDefaultsKey ?: JSONObject.NULL)
            put("ownedFiles", JSONArray(manifest.ownedFiles))
        }
        ContainerLockManager.atomicWriteText(File(dir, "$appId.json"), obj.toString(2))
        return manifest
    }

    fun listInstalledManifests(prefixDir: File): List<InstalledAppManifest> {
        val dir = File(prefixDir, MANIFESTS_DIR_NAME)
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.mapNotNull { file ->
                runCatching {
                    val obj = JSONObject(file.readText(StandardCharsets.UTF_8))
                    val filesArr = obj.optJSONArray("ownedFiles") ?: JSONArray()
                    val files = buildList {
                        for (i in 0 until filesArr.length()) {
                            val s = filesArr.optString(i, "")
                            if (s.isNotBlank()) add(s)
                        }
                    }
                    InstalledAppManifest(
                        appId = obj.optString("appId", file.nameWithoutExtension),
                        displayName = obj.optString("displayName", file.nameWithoutExtension),
                        primaryExeRelativePath = obj.optString("primaryExeRelativePath").takeIf { it.isNotBlank() && it != "null" },
                        installedAtMs = obj.optLong("installedAtMs", file.lastModified()),
                        ownedFiles = files,
                        appDefaultsKey = obj.optString("appDefaultsKey").takeIf { it.isNotBlank() && it != "null" }
                    )
                }.getOrNull()
            }
            ?.sortedByDescending { it.installedAtMs }
            .orEmpty()
    }

    suspend fun cleanUninstall(
        containerId: Int,
        prefixDir: File,
        appId: String
    ): CleanUninstallResult = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            cleanUninstallLocked(prefixDir, appId)
        }
    }

    fun cleanUninstallLocked(prefixDir: File, appId: String): CleanUninstallResult {
        val manifestFile = File(File(prefixDir, MANIFESTS_DIR_NAME), "$appId.json")
        if (!manifestFile.isFile) {
            return CleanUninstallResult(false, 0, 0, "Install manifest for '$appId' not found.")
        }
        val manifest = listInstalledManifests(prefixDir).firstOrNull { it.appId == appId }
            ?: return CleanUninstallResult(false, 0, 0, "Failed to parse manifest for '$appId'.")

        val candidateDirs = linkedSetOf<File>()
        var deletedFiles = 0
        manifest.ownedFiles.forEach { rel ->
            val target = File(prefixDir, rel)
            if (target.isFile && target.canonicalPath.startsWith(prefixDir.canonicalPath)) {
                target.parentFile?.let { candidateDirs += it }
                if (runCatching { target.delete() }.getOrDefault(false)) {
                    deletedFiles++
                }
            }
        }

        // Prune empty parent directories bottom-up, never deleting protected roots
        val protectedCanonical = WATCHED_ROOTS.map { File(prefixDir, it).canonicalPath }.toSet()
        var deletedDirs = 0
        candidateDirs.sortedByDescending { it.path.length }.forEach { dir ->
            var cursor: File? = dir
            while (cursor != null && cursor.isDirectory && cursor.canonicalPath !in protectedCanonical &&
                cursor.canonicalPath.startsWith(prefixDir.canonicalPath)
            ) {
                if (cursor.listFiles().isNullOrEmpty()) {
                    if (runCatching { cursor.delete() }.getOrDefault(false)) {
                        deletedDirs++
                    }
                    cursor = cursor.parentFile
                } else {
                    break
                }
            }
        }

        runCatching { manifestFile.delete() }
        return CleanUninstallResult(
            success = true,
            deletedFiles = deletedFiles,
            deletedDirs = deletedDirs,
            message = "Cleanly uninstalled ${manifest.displayName} ($deletedFiles files, $deletedDirs folders removed)."
        )
    }
}
