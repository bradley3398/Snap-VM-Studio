package com.ruralerides.snapvm.engine

import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths

/**
 * Fast-Clone Container Engine using hardlinks for immutable system binaries/DLLs and
 * independent copies for mutable registry hives (`.reg`) and user data (`users/`).
 *
 * SAFETY GUARANTEE: Only creates relative intra-prefix `dosdevices/` symlinks
 * (`c:` -> `../drive_c`, `e:` -> `../drive_c/SnapVM_Apps`). NEVER creates symlinks
 * pointing to host root `/` so recursive cleanup tools can never escape the prefix.
 */
object FastCloneContainerEngine {

    data class CloneResult(
        val success: Boolean,
        val hardlinkedFiles: Int,
        val copiedFiles: Int,
        val durationMs: Long,
        val message: String
    )

    suspend fun fastClonePrefix(
        sourceContainerId: Int,
        targetContainerId: Int,
        sourcePrefixDir: File,
        targetPrefixDir: File
    ): CloneResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        if (!sourcePrefixDir.isDirectory) {
            return@withContext CloneResult(
                success = false,
                hardlinkedFiles = 0,
                copiedFiles = 0,
                durationMs = System.currentTimeMillis() - startMs,
                message = "Source container prefix does not exist."
            )
        }

        ContainerLockManager.withContainerLock(sourceContainerId) {
            ContainerLockManager.withContainerLock(targetContainerId) {
                var hardlinked = 0
                var copied = 0
                targetPrefixDir.mkdirs()

                // 1. Copy mutable top-level registry hives independently
                val topLevelMutable = listOf("system.reg", "user.reg", "userdef.reg", ".update-timestamp", "dxvk.conf")
                topLevelMutable.forEach { name ->
                    val src = File(sourcePrefixDir, name)
                    if (src.isFile) {
                        val dest = File(targetPrefixDir, name)
                        ContainerLockManager.unlinkBeforeWrite(dest)
                        if (ContainerLockManager.atomicCopy(src, dest)) copied++
                    }
                }

                // 2. Clone drive_c: hardlink immutable system files, copy mutable user files
                val srcDriveC = File(sourcePrefixDir, "drive_c")
                val dstDriveC = File(targetPrefixDir, "drive_c").apply { mkdirs() }
                if (srcDriveC.isDirectory) {
                    val stack = ArrayDeque<Pair<File, File>>()
                    stack.add(srcDriveC to dstDriveC)
                    while (stack.isNotEmpty()) {
                        val (sDir, dDir) = stack.removeFirst()
                        dDir.mkdirs()
                        sDir.listFiles()?.forEach { entry ->
                            // Never follow symlinks when walking source tree
                            if (Files.isSymbolicLink(entry.toPath())) return@forEach
                            val dest = File(dDir, entry.name)
                            if (entry.isDirectory) {
                                stack.add(entry to dest)
                            } else if (entry.isFile) {
                                val relPath = entry.absolutePath.removePrefix(srcDriveC.absolutePath).lowercase()
                                val isMutableUserArea = relPath.contains("/users/") ||
                                    relPath.endsWith(".ini") ||
                                    relPath.endsWith(".cfg") ||
                                    relPath.endsWith(".json") ||
                                    relPath.endsWith(".js")
                                if (!isMutableUserArea && tryHardlinkFile(entry, dest)) {
                                    hardlinked++
                                } else {
                                    ContainerLockManager.unlinkBeforeWrite(dest)
                                    if (ContainerLockManager.atomicCopy(entry, dest)) copied++
                                }
                            }
                        }
                    }
                }

                // 3. Reconstruct safe relative intra-prefix dosdevices symlinks only
                val dosDevices = File(targetPrefixDir, "dosdevices").apply { mkdirs() }
                File(dstDriveC, "SnapVM_Apps").mkdirs()
                createRelativeSymlink(File(dosDevices, "c:"), "../drive_c")
                createRelativeSymlink(File(dosDevices, "e:"), "../drive_c/SnapVM_Apps")

                val elapsed = System.currentTimeMillis() - startMs
                CloneResult(
                    success = true,
                    hardlinkedFiles = hardlinked,
                    copiedFiles = copied,
                    durationMs = elapsed,
                    message = "Fast-cloned container #$sourceContainerId -> #$targetContainerId ($hardlinked hardlinked, $copied copied in ${elapsed}ms)."
                )
            }
        }
    }

    internal fun tryHardlinkFile(existingFile: File, newLink: File): Boolean {
        ContainerLockManager.unlinkBeforeWrite(newLink)
        newLink.parentFile?.mkdirs()
        // Try Android Os.link first; verify file actually exists (Robolectric stubs Os.link as a no-op)
        val osLinked = runCatching {
            Os.link(existingFile.absolutePath, newLink.absolutePath)
            newLink.isFile
        }.getOrDefault(false)
        if (osLinked) return true

        // Fallback to standard Java NIO Files.createLink
        return runCatching {
            Files.createLink(newLink.toPath(), existingFile.toPath())
            newLink.isFile
        }.getOrDefault(false)
    }

    internal fun createRelativeSymlink(linkFile: File, relativeTarget: String): Boolean {
        ContainerLockManager.unlinkBeforeWrite(linkFile)
        linkFile.parentFile?.mkdirs()
        // Try Android Os.symlink first; verify symlink was actually created (Robolectric stubs Os.symlink)
        val osSym = runCatching {
            Os.symlink(relativeTarget, linkFile.absolutePath)
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)
        if (osSym) return true

        return runCatching {
            Files.createSymbolicLink(linkFile.toPath(), Paths.get(relativeTarget))
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)
    }
}
