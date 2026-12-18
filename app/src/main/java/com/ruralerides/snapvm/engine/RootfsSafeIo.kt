package com.ruralerides.snapvm.engine

import android.system.Os
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale

/**
 * Bulletproof, symlink-safe, jail-clamped filesystem I/O for SnapLinux PRoot rootfs trees,
 * Wine prefixes, and container JSON configs.
 *
 * Prevents:
 * - `FileNotFoundException: ENOENT` when overwriting dangling absolute PRoot symlinks
 *   (e.g. Debian 13 `/usr/share/icons/default/index.theme -> /etc/alternatives/x-cursor-theme`
 *   or `/etc/resolv.conf -> /run/systemd/resolve/stub-resolv.conf`).
 * - Host filesystem escapes through absolute intermediate symlinks (e.g. `/var/run -> /run`).
 * - `EACCES` overwrites on read-only regular files.
 * - `StackOverflowError` / `NoSuchFileException` when walking, sizing, cloning, or deleting
 *   directories containing circular symlinks (`X11 -> .`) or Wine `dosdevices/z: -> /`.
 * - Truncated/corrupt config files via atomic `.snap.tmp` + `fsync` + optional `.bak` backup.
 */
object RootfsSafeIo {

    private const val MAX_SYMLINK_HOPS = 16

    /**
     * Host Android environment variables that must be stripped before spawning PRoot or glibc
     * guest processes so Android Bionic libraries never collide with Debian/Ubuntu/Alpine binaries.
     */
    val HOSTILE_ANDROID_ENV_KEYS: Set<String> = setOf(
        "LD_PRELOAD",
        "LD_LIBRARY_PATH",
        "CLASSPATH",
        "BOOTCLASSPATH",
        "DEX2OATBOOTCLASSPATH",
        "ANDROID_ROOT",
        "ANDROID_DATA",
        "ANDROID_RUNTIME_ROOT",
        "ANDROID_TZDATA_ROOT",
        "ANDROID_I18N_ROOT",
        "ANDROID_ART_ROOT",
        "ANDROID_ASSETS",
        "ANDROID_STORAGE"
    )

    /**
     * Resolves [relativePath] strictly inside [rootfsDir], walking every segment from [rootfsDir]
     * downward:
     * - Normalizes `.` and `..`, clamping so resolution can NEVER escape [rootfsDir].
     * - Remaps intermediate symlinks (including absolute symlinks like `/var/run -> /run` or
     *   usrmerge `/bin -> usr/bin`) safely inside [rootfsDir].
     * - Unlinks dangling intermediate directory symlinks (or symlink loops) and creates a real
     *   directory with `mkdirs()`.
     * - Does NOT follow a symlink at the final target segment so callers can unlink & replace it.
     */
    fun resolveInsideRootfs(rootfsDir: File, relativePath: String): File {
        val normalizedRoot = rootfsDir.toPath().toAbsolutePath().normalize()
        runCatching { Files.createDirectories(normalizedRoot) }

        val rawSegments = splitCleanSegments(relativePath)
        if (rawSegments.isEmpty()) return normalizedRoot.toFile()

        val currentSegments = ArrayDeque<String>()
        val pending = ArrayDeque<String>()
        rawSegments.forEach { pending.addLast(it) }

        var symlinkHops = 0

        while (pending.isNotEmpty()) {
            val seg = pending.removeFirst()
            when (seg) {
                "", "." -> continue
                ".." -> {
                    if (currentSegments.isNotEmpty()) {
                        currentSegments.removeLast()
                    }
                    continue
                }
            }

            val isLastSegment = pending.isEmpty()
            val candidatePath = joinClamped(normalizedRoot, currentSegments, seg)

            if (isLastSegment) {
                return candidatePath.toFile()
            }

            val isSym = runCatching { Files.isSymbolicLink(candidatePath) }.getOrDefault(false)
            if (isSym) {
                if (symlinkHops >= MAX_SYMLINK_HOPS) {
                    // Break symlink loop safely by replacing with a real directory
                    unlinkQuietly(candidatePath)
                    runCatching { Files.createDirectories(candidatePath) }
                    currentSegments.addLast(seg)
                    continue
                }
                val linkTargetRaw = runCatching { Files.readSymbolicLink(candidatePath).toString() }.getOrNull()
                if (linkTargetRaw.isNullOrBlank()) {
                    unlinkQuietly(candidatePath)
                    runCatching { Files.createDirectories(candidatePath) }
                    currentSegments.addLast(seg)
                    continue
                }

                // Remap symlink target strictly inside rootfsDir (NEVER touching host /)
                val remappedSegments = if (linkTargetRaw.startsWith("/")) {
                    splitCleanSegments(linkTargetRaw)
                } else {
                    val merged = mutableListOf<String>()
                    merged.addAll(currentSegments)
                    merged.addAll(splitCleanSegments(linkTargetRaw))
                    collapseSegmentsClamped(merged)
                }

                val targetPath = joinClamped(normalizedRoot, remappedSegments)
                val targetIsRealDir = runCatching {
                    Files.isDirectory(targetPath, LinkOption.NOFOLLOW_LINKS)
                }.getOrDefault(false)
                val targetIsSymlink = runCatching {
                    Files.isSymbolicLink(targetPath)
                }.getOrDefault(false)
                val targetExistsNoFollow = runCatching {
                    Files.exists(targetPath, LinkOption.NOFOLLOW_LINKS)
                }.getOrDefault(false)

                if (targetIsRealDir || targetIsSymlink) {
                    // Follow remapped target strictly inside rootfsDir
                    symlinkHops++
                    currentSegments.clear()
                    // Re-evaluate remapped target segments + remaining pending segments
                    val nextQueue = ArrayDeque<String>()
                    remappedSegments.forEach { nextQueue.addLast(it) }
                    while (pending.isNotEmpty()) nextQueue.addLast(pending.removeFirst())
                    while (nextQueue.isNotEmpty()) pending.addLast(nextQueue.removeFirst())
                    continue
                } else if (!targetExistsNoFollow) {
                    // Dangling intermediate symlink (e.g. /var/run -> /run where <rootfs>/run is absent):
                    // If the remapped target would be inside rootfsDir and doesn't exist, unlink broken
                    // symlink and materialize a real directory inside rootfsDir.
                    unlinkQuietly(candidatePath)
                    runCatching { Files.createDirectories(candidatePath) }
                    currentSegments.addLast(seg)
                    continue
                } else {
                    // Intermediate path points to a regular file inside rootfs; replace safely with dir
                    unlinkQuietly(candidatePath)
                    runCatching { Files.createDirectories(candidatePath) }
                    currentSegments.addLast(seg)
                    continue
                }
            } else {
                // Regular directory or missing directory
                if (Files.exists(candidatePath, LinkOption.NOFOLLOW_LINKS) &&
                    !Files.isDirectory(candidatePath, LinkOption.NOFOLLOW_LINKS)
                ) {
                    unlinkQuietly(candidatePath)
                }
                runCatching { Files.createDirectories(candidatePath) }
                currentSegments.addLast(seg)
            }
        }

        return joinClamped(normalizedRoot, currentSegments).toFile()
    }

    /**
     * Safely unlinks [target] if it is a symbolic link (even dangling/absolute), and if it is a
     * read-only regular file, makes it writable (`0644`) before overwrite.
     */
    fun prepareFileForOverwrite(target: File) {
        val path = target.toPath()
        if (runCatching { Files.isSymbolicLink(path) }.getOrDefault(false)) {
            unlinkQuietly(path)
            return
        }
        if (target.exists() && target.isFile && !target.canWrite()) {
            runCatching { target.setWritable(true, false) }
            runCatching { Os.chmod(target.absolutePath, 0x1A4 /* 0644 */) }
        }
    }

    /**
     * Atomically writes UTF-8 text (normalized to Unix `\n` LF) to [relativePath] inside [rootfsDir].
     * Jail-clamped, symlink-safe, read-only-safe, and atomic via sibling `.snap.tmp`.
     */
    fun safeWriteRootfsText(
        rootfsDir: File,
        relativePath: String,
        content: String,
        executable: Boolean = false
    ): File {
        val normalized = content.replace("\r\n", "\n").replace("\r", "\n")
        return safeWriteRootfsBytes(
            rootfsDir = rootfsDir,
            relativePath = relativePath,
            bytes = normalized.toByteArray(StandardCharsets.UTF_8),
            executable = executable
        )
    }

    /**
     * Atomically writes raw [bytes] to [relativePath] inside [rootfsDir].
     * Jail-clamped, symlink-safe, read-only-safe, and atomic via sibling `.snap.tmp`.
     */
    fun safeWriteRootfsBytes(
        rootfsDir: File,
        relativePath: String,
        bytes: ByteArray,
        executable: Boolean = false
    ): File {
        val target = resolveInsideRootfs(rootfsDir, relativePath)
        return safeWriteFileAtomicBytes(
            target = target,
            bytes = bytes,
            backupBak = false,
            executable = executable
        )
    }

    /**
     * Writes UTF-8 text (normalized to Unix `\n`) atomically to [target], unlinking symlinks,
     * fixing read-only mode, optionally writing a `.bak` backup of the previous valid file,
     * and applying `chmod 0755` when [executable] is `true`.
     */
    fun safeWriteFileAtomic(
        target: File,
        content: String,
        backupBak: Boolean = false,
        executable: Boolean = false
    ): File {
        val normalized = content.replace("\r\n", "\n").replace("\r", "\n")
        return safeWriteFileAtomicBytes(
            target = target,
            bytes = normalized.toByteArray(StandardCharsets.UTF_8),
            backupBak = backupBak,
            executable = executable
        )
    }

    fun safeWriteFileAtomicBytes(
        target: File,
        bytes: ByteArray,
        backupBak: Boolean = false,
        executable: Boolean = false
    ): File {
        val parent = target.parentFile
        if (parent != null) {
            // If parent itself is a broken symlink, clear and recreate directory
            val pPath = parent.toPath()
            if (runCatching { Files.isSymbolicLink(pPath) && !Files.exists(pPath) }.getOrDefault(false)) {
                unlinkQuietly(pPath)
            }
            parent.mkdirs()
        }

        // Preserve valid existing file into .bak before replacing (for config.json / container.json)
        if (backupBak && target.isFile && target.length() > 2L &&
            !runCatching { Files.isSymbolicLink(target.toPath()) }.getOrDefault(false)
        ) {
            val bak = File(target.parentFile, "${target.name}.bak")
            val bakTmp = File(target.parentFile, ".${target.name}.bak.snap.tmp")
            runCatching {
                target.inputStream().use { inp ->
                    FileOutputStream(bakTmp).use { out ->
                        inp.copyTo(out)
                        out.flush()
                        runCatching { out.fd.sync() }
                    }
                }
                moveAtomically(bakTmp, bak)
            }.onFailure {
                runCatching { bakTmp.delete() }
            }
        }

        prepareFileForOverwrite(target)

        val tmp = File(
            target.parentFile ?: File("."),
            ".${target.name}.${System.nanoTime()}.snap.tmp"
        )
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            tmp.setReadable(true, false)
            if (executable) {
                setExecutable755(tmp)
            } else {
                runCatching { Os.chmod(tmp.absolutePath, 0x1A4 /* 0644 */) }
            }
            moveAtomically(tmp, target)
            target.setReadable(true, false)
            if (executable) {
                setExecutable755(target)
            }
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            throw t
        }
        return target
    }

    /**
     * Convenience helper that computes the relative path of [target] under [rootfsDir] and writes
     * safely via [safeWriteRootfsText]. Falls back to [safeWriteFileAtomic] if [target] is already
     * outside [rootfsDir] (e.g., direct unit-test temp dir).
     */
    fun safeWriteUnder(
        rootfsDir: File,
        target: File,
        content: String,
        executable: Boolean = false
    ): File {
        val rootNorm = rootfsDir.toPath().toAbsolutePath().normalize()
        val targetNorm = target.toPath().toAbsolutePath().normalize()
        return if (targetNorm.startsWith(rootNorm)) {
            val rel = rootNorm.relativize(targetNorm).toString().replace('\\', '/')
            safeWriteRootfsText(rootfsDir, rel, content, executable)
        } else {
            safeWriteFileAtomic(target, content, backupBak = false, executable = executable)
        }
    }

    /**
     * Reads a file relative to [rootfsDir] safely (returns null if missing, broken symlink, or unreadable).
     */
    fun safeReadRootfsText(rootfsDir: File, relativePath: String): String? = runCatching {
        val target = resolveInsideRootfs(rootfsDir, relativePath)
        val p = target.toPath()
        if (Files.isSymbolicLink(p) || !Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS)) return@runCatching null
        target.readText(StandardCharsets.UTF_8)
    }.getOrNull()

    /**
     * Strips hostile Android host env vars (`LD_PRELOAD`, `LD_LIBRARY_PATH`, `CLASSPATH`,
     * `BOOTCLASSPATH`, `ANDROID_ROOT`, `ANDROID_DATA`, etc.) from a `ProcessBuilder` environment
     * map, then applies [overrides].
     */
    fun sanitizeChildProcessEnv(
        targetEnv: MutableMap<String, String>,
        overrides: Map<String, String> = emptyMap()
    ) {
        HOSTILE_ANDROID_ENV_KEYS.forEach { targetEnv.remove(it) }
        // Also remove any case-insensitive stray duplicates
        val toRemove = targetEnv.keys.filter { it.uppercase(Locale.ROOT) in HOSTILE_ANDROID_ENV_KEYS }
        toRemove.forEach { targetEnv.remove(it) }
        overrides.forEach { (k, v) ->
            targetEnv[k] = v
        }
    }

    /**
     * Returns true when [throwable] or any of its causes indicates out-of-space (`ENOSPC`).
     */
    fun isOutOfSpaceError(throwable: Throwable?): Boolean {
        var cur = throwable
        var depth = 0
        while (cur != null && depth < 12) {
            val msg = cur.message.orEmpty()
            if (msg.contains("ENOSPC", ignoreCase = true) ||
                msg.contains("No space left on device", ignoreCase = true)
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    /**
     * Returns a concise, user-friendly root-cause message from [throwable], highlighting `ENOSPC`,
     * `EACCES`, and `ENOENT`.
     */
    fun formatIoErrorSummary(throwable: Throwable): String {
        val rawMsg = throwable.message.orEmpty()
        return when {
            isOutOfSpaceError(throwable) ->
                "Device storage is full (ENOSPC). Free up space in Storage Manager and retry."
            rawMsg.contains("EACCES", ignoreCase = true) || rawMsg.contains("Permission denied", ignoreCase = true) ->
                "Permission denied (EACCES): ${rawMsg.take(180)}"
            rawMsg.contains("ENOENT", ignoreCase = true) ->
                "Missing file or dangling symlink (ENOENT): ${rawMsg.take(180)}"
            else -> "${throwable.javaClass.simpleName}: ${rawMsg.ifBlank { "unexpected I/O error" }.take(200)}"
        }
    }

    // =========================================================================
    // NON-FOLLOWING DIRECTORY WALK / SIZE / DELETE / CLONE (NO SYMLINK LOOPS!)
    // =========================================================================

    /**
     * Sums regular file sizes and counts inside [root] using `Files.walkFileTree` with NO
     * `FOLLOW_LINKS`. Circular symlinks (`X11 -> .`) and dangling symlinks never loop or throw.
     */
    fun measureDirectoryNoFollow(root: File, maxDepth: Int = 32): Pair<Long, Int> {
        val rootPath = root.toPath()
        if (!runCatching { Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS) }.getOrDefault(false)) {
            return 0L to 0
        }
        if (runCatching { Files.isSymbolicLink(rootPath) }.getOrDefault(false)) {
            return 0L to 0
        }
        var totalBytes = 0L
        var fileCount = 0
        runCatching {
            Files.walkFileTree(
                rootPath,
                emptySet(),
                maxDepth.coerceAtLeast(1),
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (attrs.isRegularFile && !attrs.isSymbolicLink) {
                            totalBytes += attrs.size()
                            fileCount++
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                        FileVisitResult.CONTINUE

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult =
                        FileVisitResult.CONTINUE
                }
            )
        }
        return totalBytes to fileCount
    }

    /**
     * Safely deletes [root] using `Files.walkFileTree` with NO `FOLLOW_LINKS`:
     * - Deletes symlinks themselves without ever recursing into their targets.
     * - Makes read-only files/directories writable before removal.
     * - Never throws on dangling symlinks, circular symlinks, or missing subtrees.
     */
    fun deleteDirectoryNoFollow(root: File): Boolean {
        val rootPath = root.toPath()
        if (runCatching { Files.isSymbolicLink(rootPath) }.getOrDefault(false)) {
            return unlinkQuietly(rootPath)
        }
        if (!runCatching { Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS) }.getOrDefault(false)) {
            return true
        }
        runCatching {
            Files.walkFileTree(
                rootPath,
                emptySet(),
                Int.MAX_VALUE,
                object : SimpleFileVisitor<Path>() {
                    override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                        runCatching { dir.toFile().setWritable(true, false) }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        runCatching {
                            if (!attrs.isSymbolicLink) {
                                file.toFile().setWritable(true, false)
                            }
                            Files.deleteIfExists(file)
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                        runCatching { Files.deleteIfExists(file) }
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                        runCatching { Files.deleteIfExists(dir) }
                        return FileVisitResult.CONTINUE
                    }
                }
            )
        }
        return !runCatching { Files.exists(rootPath, LinkOption.NOFOLLOW_LINKS) }.getOrDefault(false)
    }

    /**
     * Copies [srcRoot] to [dstRoot] using `Files.walkFileTree` with NO `FOLLOW_LINKS`,
     * preserving symlinks verbatim (even dangling/absolute ones) and executable permissions.
     */
    fun copyDirectoryPreservingSymlinksNoFollow(srcRoot: File, dstRoot: File) {
        val srcPath = srcRoot.toPath().toAbsolutePath().normalize()
        val dstPath = dstRoot.toPath().toAbsolutePath().normalize()
        Files.createDirectories(dstPath)

        Files.walkFileTree(
            srcPath,
            emptySet(),
            Int.MAX_VALUE,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val rel = srcPath.relativize(dir)
                    if (rel.toString().isNotEmpty()) {
                        val targetDir = dstPath.resolve(rel)
                        if (runCatching { Files.isSymbolicLink(targetDir) }.getOrDefault(false)) {
                            unlinkQuietly(targetDir)
                        }
                        runCatching { Files.createDirectories(targetDir) }
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    val rel = srcPath.relativize(file)
                    val target = dstPath.resolve(rel)
                    val targetFile = target.toFile()
                    targetFile.parentFile?.mkdirs()

                    if (attrs.isSymbolicLink) {
                        unlinkQuietly(target)
                        runCatching {
                            val linkTarget = Files.readSymbolicLink(file).toString()
                            createSymlinkSafe(linkTarget, targetFile)
                        }
                    } else if (attrs.isRegularFile) {
                        prepareFileForOverwrite(targetFile)
                        runCatching {
                            Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING, LinkOption.NOFOLLOW_LINKS)
                            if (file.toFile().canExecute()) {
                                setExecutable755(targetFile)
                            }
                        }
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                    FileVisitResult.CONTINUE
            }
        )
    }

    /**
     * Collects `(relativePath, sizeBytes)` for regular files up to [maxDepth] without following symlinks.
     */
    fun collectRegularFilesNoFollow(root: File, maxDepth: Int = 16): List<Pair<String, Long>> {
        val rootPath = root.toPath()
        if (!runCatching { Files.isDirectory(rootPath, LinkOption.NOFOLLOW_LINKS) }.getOrDefault(false)) {
            return emptyList()
        }
        val results = mutableListOf<Pair<String, Long>>()
        runCatching {
            Files.walkFileTree(
                rootPath,
                emptySet(),
                maxDepth.coerceAtLeast(1),
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        if (attrs.isRegularFile && !attrs.isSymbolicLink) {
                            results += rootPath.relativize(file).toString() to attrs.size()
                        }
                        return FileVisitResult.CONTINUE
                    }

                    override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult =
                        FileVisitResult.CONTINUE
                }
            )
        }
        return results
    }

    fun setExecutable755(file: File) {
        runCatching { file.setExecutable(true, false) }
        runCatching { Os.chmod(file.absolutePath, 0x1ED /* 0755 */) }
    }

    fun createSymlinkSafe(target: String, linkFile: File): Boolean {
        val osOk = runCatching {
            Os.symlink(target, linkFile.absolutePath)
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)
        if (osOk) return true
        return runCatching {
            Files.createSymbolicLink(linkFile.toPath(), java.nio.file.Paths.get(target))
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)
    }

    fun unlinkQuietly(path: Path): Boolean =
        runCatching { Files.deleteIfExists(path) }.getOrDefault(false) ||
            runCatching { path.toFile().delete() }.getOrDefault(false)

    private fun moveAtomically(src: File, dst: File) {
        val srcPath = src.toPath()
        val dstPath = dst.toPath()
        try {
            Files.move(
                srcPath,
                dstPath,
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Throwable) {
            try {
                Files.move(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: Throwable) {
                if (!src.renameTo(dst)) {
                    src.copyTo(dst, overwrite = true)
                    runCatching { src.delete() }
                }
            }
        }
    }

    private fun splitCleanSegments(raw: String): List<String> =
        raw.replace('\\', '/')
            .split('/')
            .filter { it.isNotEmpty() && it != "." }

    private fun collapseSegmentsClamped(segments: List<String>): List<String> {
        val out = ArrayDeque<String>()
        for (s in segments) {
            when (s) {
                "", "." -> continue
                ".." -> if (out.isNotEmpty()) out.removeLast()
                else -> out.addLast(s)
            }
        }
        return out.toList()
    }

    private fun joinClamped(root: Path, base: Collection<String>, last: String? = null): Path {
        var cur = root
        for (s in base) {
            if (s.isNotEmpty() && s != "." && s != "..") {
                cur = cur.resolve(s)
            }
        }
        if (!last.isNullOrEmpty() && last != "." && last != "..") {
            cur = cur.resolve(last)
        }
        val norm = cur.normalize()
        return if (norm.startsWith(root)) norm else root
    }

    /**
     * Strict canonical path-confinement check using `Path.startsWith`, preventing sibling-prefix
     * directory traversal (`../root_other/file` falsely matching `root`).
     */
    fun isPathWithinRoot(root: File, candidate: File): Boolean = runCatching {
        val rootPath = root.canonicalFile.toPath()
        val candidatePath = candidate.canonicalFile.toPath()
        candidatePath.startsWith(rootPath)
    }.getOrDefault(false)

    /**
     * Rejects empty, null-byte, drive-colon, absolute, or `..` traversal archive entry paths.
     */
    fun isArchiveEntryPathSafe(entryName: String): Boolean {
        if (entryName.isBlank() || entryName.contains('\u0000') || entryName.contains(':')) return false
        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith("/")) return false
        val segments = normalized.split('/')
        return segments.none { it == ".." }
    }

    /**
     * Constant-time UTF-8 comparison using `MessageDigest.isEqual` to protect PIN/token verification.
     */
    fun constantTimeEquals(expected: String, candidate: String?): Boolean {
        if (expected.isEmpty() || candidate == null) return false
        return java.security.MessageDigest.isEqual(
            expected.toByteArray(StandardCharsets.UTF_8),
            candidate.toByteArray(StandardCharsets.UTF_8)
        )
    }

    /**
     * Strict HTML & attribute escaping (`&`, `<`, `>`, `"`, `'`) to block markup/JS attribute injection.
     */
    fun escapeHtmlStrict(raw: String): String = buildString(raw.length + 8) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }
}
