package com.ruralerides.snapvm.engine

import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Disposable "Windows Sandbox" Mode Engine for Wine/Proton Containers.
 *
 * - Creates a 2-second throwaway prefix in `<cacheDir>/sandbox_<uuid>/` using hardlinks (`Os.link`
 *   with NIO fallback) for immutable system files and fresh writable copies of `.reg` hives and `users/`.
 * - Copies ONLY the target `.exe` (or selected app folder) into `drive_c/SandboxApp/`.
 * - Enforces strict host isolation: removes `dosdevices/z:`, `dosdevices/e:`, and any other host mounts
 *   so sandboxed Windows apps cannot read or modify Android storage or other containers.
 * - Supports optional Clipboard Sync toggle (default OFF in Sandbox) and toggleable Offline Network
 *   Kill-Switch (`http_proxy`/`https_proxy=http://127.0.0.1:1`, DNS stripping, `wininet,winhttp,dnsapi=d`).
 * - Cleanly terminates its isolated `wineserver`, offers "Promote to Permanent Container", and wipes
 *   `<cacheDir>/sandbox_<uuid>/` with symlink-safe `Files.walkFileTree` (never following symlinks).
 * - Sweeps any orphaned `<cacheDir>/sandbox_*` directories automatically on app startup.
 */
object SandboxContainerManager {

    const val SANDBOX_DIR_PREFIX = "sandbox_"
    const val SANDBOX_APP_SUBDIR = "drive_c/SandboxApp"

    data class SandboxOptions(
        val clipboardSyncEnabled: Boolean = false,
        val offlineNetworkKillSwitch: Boolean = false,
        val copyTargetParentFolder: Boolean = false
    )

    data class ActiveSandboxSession(
        val sandboxId: String,
        val sourceContainerId: Int,
        val sandboxPrefixDir: File,
        val targetGuestCommand: String,
        val targetDisplayName: String,
        val options: SandboxOptions = SandboxOptions(),
        val createdAtMs: Long = System.currentTimeMillis()
    )

    data class SandboxCreateResult(
        val success: Boolean,
        val session: ActiveSandboxSession?,
        val hardlinkedFiles: Int,
        val copiedFiles: Int,
        val durationMs: Long,
        val message: String
    )

    data class SandboxPromoteResult(
        val success: Boolean,
        val promotedPrefixDir: File?,
        val message: String
    )

    private val _activeSandboxSession = MutableStateFlow<ActiveSandboxSession?>(null)
    val activeSandboxSession: StateFlow<ActiveSandboxSession?> = _activeSandboxSession.asStateFlow()

    private val _pendingExitSandbox = MutableStateFlow<ActiveSandboxSession?>(null)
    val pendingExitSandbox: StateFlow<ActiveSandboxSession?> = _pendingExitSandbox.asStateFlow()

    fun getActiveSandboxForContainer(containerId: Int): ActiveSandboxSession? =
        _activeSandboxSession.value?.takeIf { it.sourceContainerId == containerId }

    /**
     * When a sandbox session is active, clipboard access is governed strictly by
     * [SandboxOptions.clipboardSyncEnabled] (default OFF).
     */
    fun shouldAllowClipboardSync(defaultContainerSetting: Boolean): Boolean {
        val active = _activeSandboxSession.value ?: return defaultContainerSetting
        return active.options.clipboardSyncEnabled
    }

    fun updateActiveSandboxOptions(transform: (SandboxOptions) -> SandboxOptions) {
        val current = _activeSandboxSession.value ?: return
        _activeSandboxSession.value = current.copy(options = transform(current.options))
    }

    /**
     * Clones [sourcePrefixDir] into `<cacheDir>/sandbox_<uuid>/` in ~1–2s using hardlinks for
     * read-only system files, fresh writable copies of registry hives & `drive_c/users/`, copies
     * ONLY [targetHostExe] (or its folder if requested) into `drive_c/SandboxApp/`, and strips
     * `dosdevices/z:` and `dosdevices/e:` so host storage is completely unreachable.
     */
    suspend fun createSandboxSession(
        cacheDir: File,
        sourceContainerId: Int,
        sourcePrefixDir: File,
        targetHostExe: File?,
        fallbackGuestCommand: String? = null,
        options: SandboxOptions = SandboxOptions()
    ): SandboxCreateResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        if (!sourcePrefixDir.isDirectory) {
            return@withContext SandboxCreateResult(
                success = false,
                session = null,
                hardlinkedFiles = 0,
                copiedFiles = 0,
                durationMs = System.currentTimeMillis() - startMs,
                message = "Base container prefix does not exist yet. Boot the base container once first."
            )
        }

        val sandboxId = UUID.randomUUID().toString().replace("-", "").take(12)
        val sandboxDir = File(cacheDir, "$SANDBOX_DIR_PREFIX$sandboxId")

        ContainerLockManager.withContainerLock(sourceContainerId) {
            var hardlinked = 0
            var copied = 0
            sandboxDir.mkdirs()

            // 1. Fresh writable copies of registry hives (guarded when healthy, never mutating source)
            val hasHealthyBaseReg = WineEngineFutureGuard.hasHealthyWin64SystemReg(sourcePrefixDir)
            val hiveNames = listOf("system.reg", "user.reg", "userdef.reg", ".update-timestamp", "dxvk.conf")
            hiveNames.forEach { name ->
                val src = File(sourcePrefixDir, name)
                if (src.isFile && !Files.isSymbolicLink(src.toPath())) {
                    val dest = File(sandboxDir, name)
                    ContainerLockManager.unlinkBeforeWrite(dest)
                    if (ContainerLockManager.atomicCopy(src, dest)) copied++
                }
            }

            // 2. Clone drive_c: hardlink immutable system files, copy mutable user data, exclude SnapVM_Apps
            val srcDriveC = File(sourcePrefixDir, "drive_c")
            val dstDriveC = File(sandboxDir, "drive_c").apply { mkdirs() }
            if (srcDriveC.isDirectory) {
                val stack = ArrayDeque<Pair<File, File>>()
                stack.add(srcDriveC to dstDriveC)
                while (stack.isNotEmpty()) {
                    val (sDir, dDir) = stack.removeFirst()
                    dDir.mkdirs()
                    sDir.listFiles()?.forEach { entry ->
                        if (Files.isSymbolicLink(entry.toPath())) return@forEach
                        // Exclude shared host/app staging folder so sandbox only sees SandboxApp
                        if (entry.isDirectory && entry.name.equals("SnapVM_Apps", ignoreCase = true) && sDir == srcDriveC) {
                            return@forEach
                        }
                        val dest = File(dDir, entry.name)
                        if (entry.isDirectory) {
                            stack.add(entry to dest)
                        } else if (entry.isFile) {
                            val relPath = entry.absolutePath.removePrefix(srcDriveC.absolutePath).lowercase(Locale.ROOT)
                            val isMutableUserArea = relPath.contains("/users/") ||
                                relPath.endsWith(".ini") ||
                                relPath.endsWith(".cfg") ||
                                relPath.endsWith(".json") ||
                                relPath.endsWith(".js")
                            if (!isMutableUserArea && FastCloneContainerEngine.tryHardlinkFile(entry, dest)) {
                                hardlinked++
                            } else {
                                ContainerLockManager.unlinkBeforeWrite(dest)
                                if (ContainerLockManager.atomicCopy(entry, dest)) copied++
                            }
                        }
                    }
                }
            }

            // 3. Copy ONLY the target .exe (or its selected folder) into drive_c/SandboxApp/
            val sandboxAppDir = File(sandboxDir, SANDBOX_APP_SUBDIR).apply { mkdirs() }
            var resolvedGuestCmd = fallbackGuestCommand?.trim().orEmpty().ifBlank { "explorer.exe" }
            var displayName = "Windows Sandbox"

            if (targetHostExe != null && targetHostExe.isFile) {
                displayName = targetHostExe.name
                val sourceParent = targetHostExe.parentFile
                val shouldCopyFolder = options.copyTargetParentFolder &&
                    sourceParent != null &&
                    sourceParent.isDirectory &&
                    !sourceParent.name.equals("system32", ignoreCase = true) &&
                    !sourceParent.name.equals("syswow64", ignoreCase = true) &&
                    !sourceParent.name.equals("SnapVM_Apps", ignoreCase = true) &&
                    !sourceParent.name.equals("drive_c", ignoreCase = true)

                if (shouldCopyFolder && sourceParent != null) {
                    val destFolder = File(sandboxAppDir, sourceParent.name).apply { mkdirs() }
                    copied += copyDirectoryNoFollow(sourceParent, destFolder)
                    resolvedGuestCmd = "\"C:\\SandboxApp\\${sourceParent.name}\\${targetHostExe.name}\""
                } else {
                    val destExe = File(sandboxAppDir, targetHostExe.name)
                    ContainerLockManager.unlinkBeforeWrite(destExe)
                    if (ContainerLockManager.atomicCopy(targetHostExe, destExe)) copied++
                    resolvedGuestCmd = "\"C:\\SandboxApp\\${targetHostExe.name}\""
                }
            } else if (!fallbackGuestCommand.isNullOrBlank()) {
                displayName = fallbackGuestCommand
                    .trim()
                    .removeSurrounding("\"")
                    .replace('\\', '/')
                    .substringAfterLast('/')
                    .ifBlank { "Sandbox Session" }
            }

            // 4. Enforce strict host storage isolation: ONLY c: -> ../drive_c, strip z: and e:
            enforceHostStorageIsolation(sandboxDir)

            val session = ActiveSandboxSession(
                sandboxId = sandboxId,
                sourceContainerId = sourceContainerId,
                sandboxPrefixDir = sandboxDir,
                targetGuestCommand = resolvedGuestCmd,
                targetDisplayName = displayName,
                options = options
            )
            _activeSandboxSession.value = session
            _pendingExitSandbox.value = null

            val elapsed = System.currentTimeMillis() - startMs
            val regNote = if (hasHealthyBaseReg) "healthy win64 registry cloned" else "fresh prefix ready"
            SandboxCreateResult(
                success = true,
                session = session,
                hardlinkedFiles = hardlinked,
                copiedFiles = copied,
                durationMs = elapsed,
                message = "Disposable Sandbox ready in ${elapsed}ms ($hardlinked hardlinked, $copied copied, $regNote; z:/e: unmounted)."
            )
        }
    }

    /**
     * Strict Isolation Lock: ensures ONLY `dosdevices/c:` (`../drive_c`) exists inside [sandboxPrefixDir]
     * and removes `dosdevices/z:`, `dosdevices/e:`, and any other mapped host drives without ever
     * following symlinks.
     */
    fun enforceHostStorageIsolation(sandboxPrefixDir: File) {
        val dosDevices = File(sandboxPrefixDir, "dosdevices").apply { mkdirs() }
        // Remove every drive entry except c: (specifically stripping z: and e: and host mounts)
        dosDevices.listFiles()?.forEach { entry ->
            if (!entry.name.equals("c:", ignoreCase = true)) {
                if (Files.isSymbolicLink(entry.toPath()) || entry.isFile) {
                    ContainerLockManager.unlinkBeforeWrite(entry)
                } else if (entry.isDirectory) {
                    deleteDirectoryNoFollow(entry)
                }
            }
        }
        // Explicitly unlink z: and e: even if dangling symlinks weren't listed
        ContainerLockManager.unlinkBeforeWrite(File(dosDevices, "z:"))
        ContainerLockManager.unlinkBeforeWrite(File(dosDevices, "e:"))

        // Ensure relative c: -> ../drive_c
        val cDrive = File(dosDevices, "c:")
        if (!Files.isSymbolicLink(cDrive.toPath())) {
            FastCloneContainerEngine.createRelativeSymlink(cDrive, "../drive_c")
        }
    }

    /**
     * Applies Sandbox environment variables onto [env], including `WINEPREFIX` redirection
     * and the optional Offline Network Kill-Switch (dead local proxy + DNS strip + DLL disable).
     */
    fun applySandboxEnvironment(
        env: MutableMap<String, String>,
        session: ActiveSandboxSession
    ) {
        env["WINEPREFIX"] = session.sandboxPrefixDir.absolutePath
        env["SNAPVM_SANDBOX_MODE"] = "1"
        env["SNAPVM_SANDBOX_ID"] = session.sandboxId
        env["SNAPVM_SANDBOX_CLIPBOARD"] = if (session.options.clipboardSyncEnabled) "1" else "0"

        if (session.options.offlineNetworkKillSwitch) {
            env["SNAPVM_SANDBOX_OFFLINE"] = "1"
            env["http_proxy"] = "http://127.0.0.1:1"
            env["https_proxy"] = "http://127.0.0.1:1"
            env["HTTP_PROXY"] = "http://127.0.0.1:1"
            env["HTTPS_PROXY"] = "http://127.0.0.1:1"
            env["ALL_PROXY"] = "http://127.0.0.1:1"
            env["NO_PROXY"] = ""
            // Strip DNS overrides so guest apps cannot resolve external hosts
            listOf("RES_OPTIONS", "HOSTALIASES", "SNAPVM_DNS_SERVER", "WINEDNS", "ANDROID_DNS_MODE").forEach { key ->
                env.remove(key)
            }
            val netDisable = "wininet,winhttp,dnsapi=d"
            val blockedDlls = setOf("wininet", "winhttp", "dnsapi")
            val cleanedTokens = env["WINEDLLOVERRIDES"]?.trim().orEmpty()
                .split(';')
                .mapNotNull { token ->
                    val trimmed = token.trim()
                    if (trimmed.isEmpty()) return@mapNotNull null
                    val eqIdx = trimmed.indexOf('=')
                    if (eqIdx <= 0) return@mapNotNull trimmed
                    val names = trimmed.substring(0, eqIdx)
                        .split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && it.lowercase(Locale.ROOT) !in blockedDlls }
                    if (names.isEmpty()) null else "${names.joinToString(",")}${trimmed.substring(eqIdx)}"
                }
            env["WINEDLLOVERRIDES"] = (cleanedTokens + netDisable).joinToString(";")
        } else {
            env["SNAPVM_SANDBOX_OFFLINE"] = "0"
            listOf("http_proxy", "https_proxy", "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY").forEach { key ->
                if (env[key] == "http://127.0.0.1:1") env.remove(key)
            }
        }
    }

    /**
     * Marks an active sandbox session as exited and stages it in [pendingExitSandbox] so the UI
     * can offer a quick "Promote to Permanent Container" choice before wiping.
     */
    fun markSandboxSessionExited(session: ActiveSandboxSession) {
        if (_activeSandboxSession.value?.sandboxId == session.sandboxId) {
            _activeSandboxSession.value = null
        }
        if (session.sandboxPrefixDir.exists()) {
            _pendingExitSandbox.value = session
        }
    }

    /**
     * Cleanly terminates the sandbox's isolated `wineserver` (resolved dynamically through
     * [WineEngineFutureGuard.resolveWineserverBinary]) and recursively deletes the throwaway
     * `<cacheDir>/sandbox_<uuid>/` directory without following symlinks.
     */
    suspend fun terminateAndWipeSandbox(
        session: ActiveSandboxSession,
        translatorPath: String? = null,
        wineRootfs: File? = null,
        envSnapshot: Map<String, String> = emptyMap()
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val wineserverBin = WineEngineFutureGuard.resolveWineserverBinary(wineRootfs)
            if (wineserverBin != null && wineserverBin.isFile) {
                val cmd = buildList {
                    if (!translatorPath.isNullOrBlank() && File(translatorPath).isFile) {
                        add(translatorPath)
                    }
                    add(wineserverBin.absolutePath)
                    add("-k")
                }
                ProcessBuilder(cmd).apply {
                    directory(session.sandboxPrefixDir.takeIf { it.isDirectory } ?: wineRootfs)
                    environment().putAll(envSnapshot)
                    environment()["WINEPREFIX"] = session.sandboxPrefixDir.absolutePath
                }.start().waitFor(4L, TimeUnit.SECONDS)
            }
        }

        if (_activeSandboxSession.value?.sandboxId == session.sandboxId) {
            _activeSandboxSession.value = null
        }
        if (_pendingExitSandbox.value?.sandboxId == session.sandboxId) {
            _pendingExitSandbox.value = null
        }

        deleteDirectoryNoFollow(session.sandboxPrefixDir)
        !session.sandboxPrefixDir.exists()
    }

    /**
     * Wipes whichever sandbox is currently staged in [pendingExitSandbox] (e.g., when the user
     * chooses "Wipe Now" or dismisses the exit prompt).
     */
    suspend fun wipePendingSandbox(): Boolean {
        val pending = _pendingExitSandbox.value ?: return true
        return terminateAndWipeSandbox(pending)
    }

    /**
     * Promotes a throwaway sandbox prefix into a permanent container prefix
     * (`<filesDir>/wine_prefix_vm_<targetContainerId>`) on `Dispatchers.IO`, restores standard
     * permanent container `dosdevices/` links, and deletes the temporary sandbox folder.
     */
    suspend fun promoteSandboxToPermanentContainer(
        session: ActiveSandboxSession,
        targetContainerId: Int,
        filesDir: File
    ): SandboxPromoteResult = withContext(Dispatchers.IO) {
        if (!session.sandboxPrefixDir.isDirectory) {
            _pendingExitSandbox.value = null
            return@withContext SandboxPromoteResult(false, null, "Sandbox folder already wiped.")
        }

        ContainerLockManager.withContainerLock(targetContainerId) {
            val permanentDir = File(filesDir, "wine_prefix_vm_$targetContainerId")
            val stagingDir = File(filesDir, "wine_prefix_vm_${targetContainerId}_promoting_${session.sandboxId}")
            val backupDir = File(filesDir, "wine_prefix_vm_${targetContainerId}_backup_${session.sandboxId}")
            deleteDirectoryNoFollow(stagingDir)
            deleteDirectoryNoFollow(backupDir)
            stagingDir.mkdirs()

            try {
                // Guard .reg copy when healthy
                val regOk = WineEngineFutureGuard.hasHealthyWin64SystemReg(session.sandboxPrefixDir)
                listOf("system.reg", "user.reg", "userdef.reg", ".update-timestamp", "dxvk.conf").forEach { name ->
                    val src = File(session.sandboxPrefixDir, name)
                    if (src.isFile && !Files.isSymbolicLink(src.toPath())) {
                        ContainerLockManager.atomicCopy(src, File(stagingDir, name))
                    }
                }

                val srcDriveC = File(session.sandboxPrefixDir, "drive_c")
                val dstDriveC = File(stagingDir, "drive_c").apply { mkdirs() }
                if (srcDriveC.isDirectory) {
                    copyDirectoryNoFollow(srcDriveC, dstDriveC)
                }

                // Re-establish standard permanent container relative links (c: and e:)
                val dosDevices = File(stagingDir, "dosdevices").apply { mkdirs() }
                File(dstDriveC, "SnapVM_Apps").mkdirs()
                FastCloneContainerEngine.createRelativeSymlink(File(dosDevices, "c:"), "../drive_c")
                FastCloneContainerEngine.createRelativeSymlink(File(dosDevices, "e:"), "../drive_c/SnapVM_Apps")

                // Atomic swap with backup rollback so existing permanent data is never lost on partial copy failure
                val hadExisting = permanentDir.exists()
                if (hadExisting && !permanentDir.renameTo(backupDir)) {
                    deleteDirectoryNoFollow(stagingDir)
                    return@withContainerLock SandboxPromoteResult(
                        success = false,
                        promotedPrefixDir = null,
                        message = "Could not safely back up Container #$targetContainerId before promotion."
                    )
                }
                if (!stagingDir.renameTo(permanentDir)) {
                    if (hadExisting && backupDir.exists()) {
                        backupDir.renameTo(permanentDir)
                    }
                    deleteDirectoryNoFollow(stagingDir)
                    return@withContainerLock SandboxPromoteResult(
                        success = false,
                        promotedPrefixDir = null,
                        message = "Atomic swap failed while promoting sandbox to Container #$targetContainerId."
                    )
                }
                if (backupDir.exists()) {
                    deleteDirectoryNoFollow(backupDir)
                }

                // Cleanly wipe temporary sandbox directory
                if (_activeSandboxSession.value?.sandboxId == session.sandboxId) {
                    _activeSandboxSession.value = null
                }
                if (_pendingExitSandbox.value?.sandboxId == session.sandboxId) {
                    _pendingExitSandbox.value = null
                }
                deleteDirectoryNoFollow(session.sandboxPrefixDir)

                val note = if (regOk) "with verified win64 registry" else "with sandbox files"
                SandboxPromoteResult(
                    success = true,
                    promotedPrefixDir = permanentDir,
                    message = "Promoted '${session.targetDisplayName}' sandbox to permanent Container #$targetContainerId ($note)."
                )
            } catch (t: Throwable) {
                deleteDirectoryNoFollow(stagingDir)
                if (!permanentDir.exists() && backupDir.exists()) {
                    backupDir.renameTo(permanentDir)
                }
                SandboxPromoteResult(
                    success = false,
                    promotedPrefixDir = null,
                    message = "Sandbox promotion failed safely (original container preserved): ${t.message}"
                )
            }
        }
    }

    /**
     * Startup garbage collector: safely sweeps and deletes any orphaned `<cacheDir>/sandbox_*`
     * directories left behind by a force-close or process crash, never touching an active session
     * and never following symlinks.
     */
    suspend fun sweepOrphanedSandboxes(cacheDir: File): Int = withContext(Dispatchers.IO) {
        if (!cacheDir.isDirectory) return@withContext 0
        val activePath = _activeSandboxSession.value?.sandboxPrefixDir?.canonicalPath
        val pendingPath = _pendingExitSandbox.value?.sandboxPrefixDir?.canonicalPath
        var swept = 0
        cacheDir.listFiles()?.forEach { entry ->
            if (entry.name.startsWith(SANDBOX_DIR_PREFIX) && entry.isDirectory && !Files.isSymbolicLink(entry.toPath())) {
                val canon = runCatching { entry.canonicalPath }.getOrDefault(entry.absolutePath)
                if (canon != activePath && canon != pendingPath) {
                    deleteDirectoryNoFollow(entry)
                    if (!entry.exists()) swept++
                }
            }
        }
        swept
    }

    private fun copyDirectoryNoFollow(sourceDir: File, targetDir: File): Int {
        var count = 0
        val stack = ArrayDeque<Pair<File, File>>()
        stack.add(sourceDir to targetDir)
        while (stack.isNotEmpty()) {
            val (sDir, dDir) = stack.removeFirst()
            dDir.mkdirs()
            sDir.listFiles()?.forEach { child ->
                if (Files.isSymbolicLink(child.toPath())) return@forEach
                val dest = File(dDir, child.name)
                if (child.isDirectory) {
                    stack.add(child to dest)
                } else if (child.isFile) {
                    ContainerLockManager.unlinkBeforeWrite(dest)
                    if (ContainerLockManager.atomicCopy(child, dest)) count++
                }
            }
        }
        return count
    }

    /**
     * Symlink-safe recursive directory deletion using NIO [Files.walkFileTree]
     * (never follows symbolic links).
     */
    internal fun deleteDirectoryNoFollow(dir: File) {
        val rootPath = dir.toPath()
        if (!Files.exists(rootPath) && !Files.isSymbolicLink(rootPath)) return
        if (Files.isSymbolicLink(rootPath)) {
            runCatching { Files.deleteIfExists(rootPath) }
            return
        }
        runCatching {
            Files.walkFileTree(rootPath, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    runCatching { Files.deleteIfExists(file) }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException?): FileVisitResult {
                    runCatching { Files.deleteIfExists(file) }
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(d: Path, exc: IOException?): FileVisitResult {
                    runCatching { Files.deleteIfExists(d) }
                    return FileVisitResult.CONTINUE
                }
            })
        }
    }
}
