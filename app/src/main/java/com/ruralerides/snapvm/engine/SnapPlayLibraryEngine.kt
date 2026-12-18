package com.ruralerides.snapvm.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

/**
 * Checkpoint 3 / Section 5: `SnapPlay` Big-Picture Console Library & Automated Versioned Save Vault.
 *
 * - Symlink-safe offline auto-scanner across `~/SnapShared/Games`, Wine/Proton `drive_c`,
 *   Linux `.desktop` apps, and QEMU `.qcow2` VMs.
 * - Filters Windows installer/redistributable junk (`unins*.exe`, `vcredist*.exe`, etc.).
 * - Parses local Steam `appmanifest_*.acf`, GOG `.info`, and Epic manifest JSON when present.
 * - Persists playtime, last played, custom cover art path, and tags in `snaplibrary_meta.json`.
 * - Rolling timestamped Save-Game Vault inside `<filesDir>/SnapShared/Saves/<game_id>/`.
 */
object SnapPlayLibraryEngine {

    enum class LibraryItemKind(val tagLabel: String) {
        WINDOWS_EXE("Windows"),
        LINUX_APP("Linux"),
        QEMU_VM("VMs"),
        STEAM_MANIFEST("Gaming"),
        GOG_EPIC("Gaming")
    }

    data class SnapLibraryItem(
        val id: String,
        val title: String,
        val kind: LibraryItemKind,
        val targetPath: String,
        val tags: Set<String>,
        val sourceHint: String = "Local",
        val coverArtPath: String? = null,
        val playtimeSeconds: Long = 0L,
        val lastPlayedMs: Long = 0L
    )

    data class SaveSnapshotEntry(
        val id: String,
        val gameId: String,
        val createdAtMs: Long,
        val sizeBytes: Long,
        val dir: File
    )

    private val JUNK_EXE_PATTERNS = listOf(
        Regex("""^unins\d*\.exe$""", RegexOption.IGNORE_CASE),
        Regex("""^uninstall.*\.exe$""", RegexOption.IGNORE_CASE),
        Regex("""^vc_?redist.*\.exe$""", RegexOption.IGNORE_CASE),
        Regex("""^dxsetup\.exe$""", RegexOption.IGNORE_CASE),
        Regex("""^directx.*\.exe$""", RegexOption.IGNORE_CASE),
        Regex("""^dotnet.*\.exe$""", RegexOption.IGNORE_CASE),
        Regex("""^crashreport.*\.exe$""", RegexOption.IGNORE_CASE),
        Regex("""^unitycrashhandler.*\.exe$""", RegexOption.IGNORE_CASE),
        Regex("""^ue4prereq.*\.exe$""", RegexOption.IGNORE_CASE),
        Regex("""^easyanticheat_setup\.exe$""", RegexOption.IGNORE_CASE),
        Regex("""^battleye.*\.exe$""", RegexOption.IGNORE_CASE)
    )

    fun isInstallerJunkExecutable(fileName: String): Boolean {
        val clean = fileName.trim()
        if (!clean.endsWith(".exe", ignoreCase = true)) return false
        return JUNK_EXE_PATTERNS.any { it.matches(clean) }
    }

    /**
     * Parses a local Steam `appmanifest_<appid>.acf` file for `appid` and `name`.
     */
    fun parseSteamAppManifestAcf(content: String, fallbackPath: String): SnapLibraryItem? {
        val appId = Regex(""""appid"\s+"(\d+)"""").find(content)?.groupValues?.get(1) ?: return null
        val name = Regex(""""name"\s+"([^"]+)"""").find(content)?.groupValues?.get(1)?.trim() ?: return null
        if (name.isBlank()) return null
        return SnapLibraryItem(
            id = "steam_$appId",
            title = name,
            kind = LibraryItemKind.STEAM_MANIFEST,
            targetPath = fallbackPath,
            tags = setOf("Windows", "Gaming", "Steam"),
            sourceHint = "Steam ACF #$appId"
        )
    }

    /**
     * Parses a local GOG `goggame-<id>.info` JSON file.
     */
    fun parseGogInfoJson(content: String, fallbackPath: String): SnapLibraryItem? = runCatching {
        val obj = JSONObject(content)
        val gameId = obj.optString("gameId").ifBlank { return@runCatching null }
        val name = obj.optString("name").ifBlank { return@runCatching null }
        SnapLibraryItem(
            id = "gog_$gameId",
            title = name,
            kind = LibraryItemKind.GOG_EPIC,
            targetPath = fallbackPath,
            tags = setOf("Windows", "Gaming", "GOG"),
            sourceHint = "GOG #$gameId"
        )
    }.getOrNull()

    /**
     * Parses a local Epic Games `.item` manifest JSON file.
     */
    fun parseEpicItemManifestJson(content: String, fallbackPath: String): SnapLibraryItem? = runCatching {
        val obj = JSONObject(content)
        val display = obj.optString("DisplayName").ifBlank { return@runCatching null }
        val appName = obj.optString("AppName").ifBlank { display.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "_") }
        SnapLibraryItem(
            id = "epic_$appName",
            title = display,
            kind = LibraryItemKind.GOG_EPIC,
            targetPath = fallbackPath,
            tags = setOf("Windows", "Gaming", "Epic"),
            sourceHint = "Epic Manifest"
        )
    }.getOrNull()

    /**
     * Scans local offline roots (`gamesDirs`, Wine `drive_c` dirs, Linux container rootfs dirs,
     * and QEMU disk dirs) safely without following symlinks, merging saved playtime/cover metadata.
     */
    fun scanOfflineLibrary(
        filesDir: File,
        extraGameDirs: List<File> = emptyList()
    ): List<SnapLibraryItem> {
        val found = linkedMapOf<String, SnapLibraryItem>()
        val scanRoots = buildList {
            add(File(filesDir, "SnapShared/Games"))
            addAll(extraGameDirs)
            filesDir.listFiles()?.filter { it.isDirectory && it.name.startsWith("wine_prefix_") }?.forEach { p ->
                add(File(p, "drive_c"))
            }
        }.filter { it.isDirectory }

        scanRoots.forEach { root ->
            runCatching {
                Files.walkFileTree(
                    root.toPath(),
                    emptySet(),
                    5,
                    object : SimpleFileVisitor<Path>() {
                        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                            if (!attrs.isRegularFile || attrs.isSymbolicLink) return FileVisitResult.CONTINUE
                            val f = file.toFile()
                            val low = f.name.lowercase(Locale.ROOT)
                            when {
                                low.startsWith("appmanifest_") && low.endsWith(".acf") -> {
                                    runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
                                        ?.let { parseSteamAppManifestAcf(it, f.absolutePath) }
                                        ?.let { found[it.id] = it }
                                }
                                low.startsWith("goggame-") && low.endsWith(".info") -> {
                                    runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
                                        ?.let { parseGogInfoJson(it, f.absolutePath) }
                                        ?.let { found[it.id] = it }
                                }
                                low.endsWith(".item") -> {
                                    runCatching { f.readText(Charsets.UTF_8) }.getOrNull()
                                        ?.let { parseEpicItemManifestJson(it, f.absolutePath) }
                                        ?.let { found[it.id] = it }
                                }
                                low.endsWith(".exe") && !isInstallerJunkExecutable(f.name) -> {
                                    val parentName = f.parentFile?.name.orEmpty()
                                    if (!low.startsWith("wine") && !parentName.equals("windows", true) && !parentName.equals("system32", true)) {
                                        val title = f.nameWithoutExtension.replace('_', ' ').replace('-', ' ').trim()
                                        val id = "exe_${f.absolutePath.hashCode().toUInt()}"
                                        found[id] = SnapLibraryItem(
                                            id = id,
                                            title = title.ifBlank { f.name },
                                            kind = LibraryItemKind.WINDOWS_EXE,
                                            targetPath = f.absolutePath,
                                            tags = setOf("Windows", "Gaming"),
                                            sourceHint = parentName.ifBlank { "Wine" }
                                        )
                                    }
                                }
                            }
                            return FileVisitResult.CONTINUE
                        }

                        override fun visitFileFailed(file: Path, exc: java.io.IOException): FileVisitResult =
                            FileVisitResult.CONTINUE
                    }
                )
            }
        }

        // Scan SnapLinux .desktop apps
        File(filesDir, "snaplinux_containers").listFiles()?.filter { it.isDirectory }?.forEach { cDir ->
            val rootfs = File(cDir, "rootfs")
            if (rootfs.isDirectory) {
                SnapLinuxWorkstationToolsEngine.scanDesktopApps(rootfs).take(40).forEach { app ->
                    val id = "linux_${cDir.name}_${app.id}"
                    val isGame = app.categories.any { it.contains("Game", true) }
                    found[id] = SnapLibraryItem(
                        id = id,
                        title = app.name,
                        kind = LibraryItemKind.LINUX_APP,
                        targetPath = "${cDir.name}:${app.desktopFileRelativePath}",
                        tags = if (isGame) setOf("Linux", "Gaming") else setOf("Linux", "Work"),
                        sourceHint = cDir.name
                    )
                }
            }
        }

        // Scan QEMU .qcow2 disks
        listOf(File(filesDir, "vm_disks"), File(filesDir, "disks"), filesDir).forEach { dir ->
            dir.listFiles()?.filter { it.isFile && it.name.endsWith(".qcow2", true) }?.forEach { qcow ->
                val id = "vm_${qcow.nameWithoutExtension.lowercase(Locale.ROOT)}"
                found[id] = SnapLibraryItem(
                    id = id,
                    title = qcow.nameWithoutExtension.replace('_', ' '),
                    kind = LibraryItemKind.QEMU_VM,
                    targetPath = qcow.absolutePath,
                    tags = setOf("VMs", "Work"),
                    sourceHint = "QCOW2"
                )
            }
        }

        val meta = loadPlaytimeMeta(filesDir)
        return found.values.map { item ->
            val m = meta[item.id]
            if (m != null) {
                item.copy(
                    playtimeSeconds = m.playtimeSeconds,
                    lastPlayedMs = m.lastPlayedMs,
                    coverArtPath = m.coverArtPath ?: item.coverArtPath
                )
            } else item
        }.sortedWith(compareByDescending<SnapLibraryItem> { it.lastPlayedMs }.thenBy { it.title.lowercase(Locale.ROOT) })
    }

    // =========================================================================
    // PLAYTIME & COVER ART PERSISTENCE
    // =========================================================================

    data class PlaytimeMeta(
        val playtimeSeconds: Long,
        val lastPlayedMs: Long,
        val coverArtPath: String? = null
    )

    private fun metaFile(filesDir: File): File = File(filesDir, "snaplibrary_meta.json")

    fun loadPlaytimeMeta(filesDir: File): Map<String, PlaytimeMeta> {
        val f = metaFile(filesDir)
        if (!f.isFile) return emptyMap()
        return runCatching {
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            buildMap {
                obj.keys().forEach { k ->
                    val o = obj.optJSONObject(k) ?: return@forEach
                    put(
                        k,
                        PlaytimeMeta(
                            playtimeSeconds = o.optLong("playtimeSeconds", 0L),
                            lastPlayedMs = o.optLong("lastPlayedMs", 0L),
                            coverArtPath = o.optString("coverArtPath").ifBlank { null }
                        )
                    )
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun recordSessionPlaytime(
        filesDir: File,
        gameId: String,
        addedSeconds: Long,
        coverArtPath: String? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val current = loadPlaytimeMeta(filesDir).toMutableMap()
        val prev = current[gameId]
        current[gameId] = PlaytimeMeta(
            playtimeSeconds = (prev?.playtimeSeconds ?: 0L) + addedSeconds.coerceAtLeast(0L),
            lastPlayedMs = nowMs,
            coverArtPath = coverArtPath ?: prev?.coverArtPath
        )
        val out = JSONObject()
        current.forEach { (id, m) ->
            out.put(
                id,
                JSONObject()
                    .put("playtimeSeconds", m.playtimeSeconds)
                    .put("lastPlayedMs", m.lastPlayedMs)
                    .put("coverArtPath", m.coverArtPath ?: "")
            )
        }
        RootfsSafeIo.safeWriteFileAtomic(metaFile(filesDir), out.toString(2))
    }

    fun formatPlaytime(seconds: Long): String = when {
        seconds >= 3600L -> "${seconds / 3600L}h ${(seconds % 3600L) / 60L}m"
        seconds >= 60L -> "${seconds / 60L}m"
        seconds > 0L -> "${seconds}s"
        else -> "Unplayed"
    }

    // =========================================================================
    // AUTOMATED VERSIONED SAVE-GAME VAULT
    // =========================================================================

    fun saveVaultRoot(filesDir: File, gameId: String): File {
        val safe = gameId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(48)
        return File(filesDir, "SnapShared/Saves/$safe").apply { mkdirs() }
    }

    fun snapshotGameSaves(
        filesDir: File,
        gameId: String,
        sourceSaveDir: File,
        keepLastCount: Int = 8
    ): SaveSnapshotEntry {
        val vault = saveVaultRoot(filesDir, gameId)
        val ts = System.currentTimeMillis()
        val snapId = "save_$ts"
        val destDir = File(vault, snapId)
        RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(sourceSaveDir, destDir)
        val (sizeBytes, _) = RootfsSafeIo.measureDirectoryNoFollow(destDir, maxDepth = 10)

        // Rolling retention cleanup
        val all = listSaveSnapshots(filesDir, gameId)
        if (all.size > keepLastCount) {
            all.drop(keepLastCount).forEach { old ->
                RootfsSafeIo.deleteDirectoryNoFollow(old.dir)
            }
        }
        return SaveSnapshotEntry(snapId, gameId, ts, sizeBytes, destDir)
    }

    fun listSaveSnapshots(filesDir: File, gameId: String): List<SaveSnapshotEntry> {
        val vault = saveVaultRoot(filesDir, gameId)
        return vault.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("save_") }
            .map { dir ->
                val ts = dir.name.removePrefix("save_").toLongOrNull() ?: dir.lastModified()
                val (bytes, _) = RootfsSafeIo.measureDirectoryNoFollow(dir, maxDepth = 8)
                SaveSnapshotEntry(dir.name, gameId, ts, bytes, dir)
            }
            .sortedByDescending { it.createdAtMs }
    }

    fun restoreSaveSnapshot(snapshot: SaveSnapshotEntry, destinationSaveDir: File): Boolean {
        if (!snapshot.dir.isDirectory) return false
        RootfsSafeIo.deleteDirectoryNoFollow(destinationSaveDir)
        RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(snapshot.dir, destinationSaveDir)
        return true
    }

    fun filterByTag(items: List<SnapLibraryItem>, tag: String): List<SnapLibraryItem> =
        if (tag.equals("All", true)) items
        else items.filter { item -> item.tags.any { it.equals(tag, true) } }
}
