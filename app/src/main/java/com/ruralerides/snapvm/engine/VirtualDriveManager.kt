package com.ruralerides.snapvm.engine

import android.system.Os
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import java.util.Locale

/**
 * Virtual Drive Letter Manager (`D:`, `E:`, `F:`, `G:` ... `Y:`) inside `<prefixDir>/dosdevices/`.
 *
 * Strictly protects `C:` (`drive_c`) and `Z:` (managed by Wine) from accidental deletion or
 * re-binding, and uses verified `Os.symlink` with Java NIO fallback so drive links work cleanly
 * across both Android devices and JVM/Robolectric unit tests.
 */
object VirtualDriveManager {

    data class MountedDrive(
        val letter: Char,
        val linkFile: File,
        val targetPath: String,
        val targetExists: Boolean
    )

    private val PROTECTED_LETTERS = setOf('c', 'z')

    fun normalizeDriveLetter(letter: Char): Char? {
        val low = letter.lowercaseChar()
        return if (low in 'a'..'z' && low !in PROTECTED_LETTERS) low else null
    }

    fun mountDrive(prefixDir: File, driveLetter: Char, hostDir: File): Boolean {
        val clean = normalizeDriveLetter(driveLetter) ?: return false
        if (!hostDir.isDirectory) hostDir.mkdirs()
        val dosDevices = File(prefixDir, "dosdevices").apply { mkdirs() }
        val linkFile = File(dosDevices, "$clean:")
        ContainerLockManager.unlinkBeforeWrite(linkFile)

        val target = hostDir.absolutePath
        val osOk = runCatching {
            Os.symlink(target, linkFile.absolutePath)
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)
        if (osOk) return true

        return runCatching {
            Files.createSymbolicLink(linkFile.toPath(), Paths.get(target))
            Files.isSymbolicLink(linkFile.toPath())
        }.getOrDefault(false)
    }

    fun unmountDrive(prefixDir: File, driveLetter: Char): Boolean {
        val clean = normalizeDriveLetter(driveLetter) ?: return false
        val linkFile = File(prefixDir, "dosdevices/$clean:")
        if (!linkFile.exists() && !Files.isSymbolicLink(linkFile.toPath())) return false
        return ContainerLockManager.unlinkBeforeWrite(linkFile)
    }

    fun listMountedDrives(prefixDir: File): List<MountedDrive> {
        val dosDevices = File(prefixDir, "dosdevices")
        if (!dosDevices.isDirectory) return emptyList()
        return dosDevices.listFiles()
            ?.mapNotNull { entry ->
                val name = entry.name.lowercase(Locale.ROOT)
                if (name.length == 2 && name[1] == ':' && name[0] in 'a'..'z') {
                    val target = runCatching {
                        if (Files.isSymbolicLink(entry.toPath())) {
                            Files.readSymbolicLink(entry.toPath()).toString()
                        } else {
                            entry.canonicalPath
                        }
                    }.getOrDefault(entry.absolutePath)
                    val resolvedFile = if (target.startsWith("/")) File(target) else File(dosDevices, target)
                    MountedDrive(
                        letter = name[0].uppercaseChar(),
                        linkFile = entry,
                        targetPath = target,
                        targetExists = resolvedFile.exists()
                    )
                } else null
            }
            ?.sortedBy { it.letter }
            .orEmpty()
    }
}
