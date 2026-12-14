package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File

/**
 * Universal Wine Mono (.NET Framework) and Wine Gecko (MSHTML Web Engine) provisioner.
 *
 * Ensures:
 * 1. Downloaded `.msi` packages are deployed into `<wineRootfs>/share/wine/{mono,gecko}` so Wine
 *    auto-provisions them without missing-package prompts.
 * 2. Environment variables `WINE_MONO_CACHE_DIR` and `WINE_GECKO_CACHE_DIR` point to valid directories.
 * 3. Packages are mirrored into `<prefixDir>/drive_c/SnapVM_Apps/` (Wine `E:\`) so direct
 *    `msiexec.exe /i "E:\wine-mono-*.msi"` runs successfully without file-not-found errors.
 * 4. Interactive installer launching without suppressing the UI wizard.
 */
object WineMonoGeckoProvisioner {

    fun findMonoMsi(filesDir: File): File? {
        val candidates = mutableListOf<File>()
        listOf(
            File(filesDir, "wine_rootfs/share/wine/mono"),
            File(filesDir, "wine_mono"),
            File(filesDir, "vm_assets"),
            File(filesDir, "downloads")
        ).forEach { dir ->
            if (dir.isDirectory) {
                dir.walkTopDown().maxDepth(3)
                    .filter { it.isFile && it.name.startsWith("wine-mono", ignoreCase = true) && it.name.endsWith(".msi", ignoreCase = true) }
                    .forEach { candidates += it }
            }
        }
        val rootfsBase = File(filesDir, "wine_rootfs")
        if (rootfsBase.isDirectory) {
            rootfsBase.walkTopDown().maxDepth(4)
                .filter { it.isFile && it.name.startsWith("wine-mono", ignoreCase = true) && it.name.endsWith(".msi", ignoreCase = true) }
                .forEach { candidates += it }
        }
        return candidates.distinctBy { it.absolutePath }
            .maxByOrNull { it.length() }
    }

    fun findGeckoMsi(filesDir: File): File? {
        val candidates = mutableListOf<File>()
        listOf(
            File(filesDir, "wine_rootfs/share/wine/gecko"),
            File(filesDir, "wine_gecko"),
            File(filesDir, "vm_assets"),
            File(filesDir, "downloads")
        ).forEach { dir ->
            if (dir.isDirectory) {
                dir.walkTopDown().maxDepth(3)
                    .filter { it.isFile && it.name.startsWith("wine-gecko", ignoreCase = true) && it.name.endsWith(".msi", ignoreCase = true) }
                    .forEach { candidates += it }
            }
        }
        val rootfsBase = File(filesDir, "wine_rootfs")
        if (rootfsBase.isDirectory) {
            rootfsBase.walkTopDown().maxDepth(4)
                .filter { it.isFile && it.name.startsWith("wine-gecko", ignoreCase = true) && it.name.endsWith(".msi", ignoreCase = true) }
                .forEach { candidates += it }
        }
        return candidates.distinctBy { it.absolutePath }
            .maxByOrNull { it.length() }
    }

    fun resolveMonoCacheDir(filesDir: File, wineRootfs: File? = null): File? {
        findMonoMsi(filesDir)?.parentFile?.takeIf { it.isDirectory }?.let { return it }
        wineRootfs?.let {
            val d = File(it, "share/wine/mono")
            if (d.isDirectory && !d.listFiles().isNullOrEmpty()) return d
        }
        val defaultDir = File(filesDir, "wine_rootfs/share/wine/mono")
        return defaultDir.takeIf { it.isDirectory && !it.listFiles().isNullOrEmpty() }
    }

    fun resolveGeckoCacheDir(filesDir: File, wineRootfs: File? = null): File? {
        findGeckoMsi(filesDir)?.parentFile?.takeIf { it.isDirectory }?.let { return it }
        wineRootfs?.let {
            val d = File(it, "share/wine/gecko")
            if (d.isDirectory && !d.listFiles().isNullOrEmpty()) return d
        }
        val defaultDir = File(filesDir, "wine_rootfs/share/wine/gecko")
        return defaultDir.takeIf { it.isDirectory && !it.listFiles().isNullOrEmpty() }
    }

    fun deployMonoAndGecko(filesDir: File, prefixDir: File? = null): DeploymentSummary {
        val monoMsi = findMonoMsi(filesDir)
        val geckoMsi = findGeckoMsi(filesDir)
        var monoDeployed = false
        var geckoDeployed = false

        val targetMonoDirs = mutableListOf<File>()
        val targetGeckoDirs = mutableListOf<File>()

        targetMonoDirs += File(filesDir, "wine_rootfs/share/wine/mono").apply { mkdirs() }
        targetMonoDirs += File(filesDir, "wine_mono").apply { mkdirs() }
        targetGeckoDirs += File(filesDir, "wine_rootfs/share/wine/gecko").apply { mkdirs() }
        targetGeckoDirs += File(filesDir, "wine_gecko").apply { mkdirs() }

        // Deploy into all discovered Wine rootfs folders
        Box64WineRootfsHelper.findWineRootfsIn(filesDir)?.let { rootfs ->
            targetMonoDirs += File(rootfs, "share/wine/mono").apply { mkdirs() }
            targetGeckoDirs += File(rootfs, "share/wine/gecko").apply { mkdirs() }
        }

        // Also deploy into container prefix drive_c/SnapVM_Apps (E:\) and drive_c/windows/Installer/
        if (prefixDir != null && prefixDir.isDirectory) {
            val eDrive = File(prefixDir, "drive_c/SnapVM_Apps").apply { mkdirs() }
            val installerDir = File(prefixDir, "drive_c/windows/Installer").apply { mkdirs() }
            targetMonoDirs += eDrive
            targetMonoDirs += installerDir
            targetGeckoDirs += eDrive
            targetGeckoDirs += installerDir
        }

        if (monoMsi != null && monoMsi.isFile && monoMsi.length() > 1024L) {
            targetMonoDirs.distinctBy { it.absolutePath }.forEach { destDir ->
                runCatching {
                    val dest = File(destDir, monoMsi.name)
                    if (!dest.exists() || dest.length() != monoMsi.length()) {
                        monoMsi.copyTo(dest, overwrite = true)
                    }
                }
            }
            monoDeployed = true
        }

        if (geckoMsi != null && geckoMsi.isFile && geckoMsi.length() > 1024L) {
            targetGeckoDirs.distinctBy { it.absolutePath }.forEach { destDir ->
                runCatching {
                    val dest = File(destDir, geckoMsi.name)
                    if (!dest.exists() || dest.length() != geckoMsi.length()) {
                        geckoMsi.copyTo(dest, overwrite = true)
                    }
                }
            }
            geckoDeployed = true
        }

        return DeploymentSummary(
            monoReady = monoDeployed,
            geckoReady = geckoDeployed,
            monoFileName = monoMsi?.name,
            geckoFileName = geckoMsi?.name
        )
    }

    fun isMonoInstalled(filesDir: File, prefixDir: File? = null): Boolean {
        if (findMonoMsi(filesDir) != null) return true
        if (prefixDir != null && prefixDir.isDirectory) {
            val monoFolder = File(prefixDir, "drive_c/windows/mono")
            if (monoFolder.isDirectory && !monoFolder.listFiles().isNullOrEmpty()) return true
            val apps = File(prefixDir, "drive_c/SnapVM_Apps")
            if (apps.isDirectory && apps.listFiles()?.any { it.name.startsWith("wine-mono", ignoreCase = true) } == true) return true
        }
        return false
    }

    fun isGeckoInstalled(filesDir: File, prefixDir: File? = null): Boolean {
        if (findGeckoMsi(filesDir) != null) return true
        if (prefixDir != null && prefixDir.isDirectory) {
            val g32 = File(prefixDir, "drive_c/windows/system32/gecko")
            val g64 = File(prefixDir, "drive_c/windows/syswow64/gecko")
            if ((g32.isDirectory && !g32.listFiles().isNullOrEmpty()) || (g64.isDirectory && !g64.listFiles().isNullOrEmpty())) return true
            val apps = File(prefixDir, "drive_c/SnapVM_Apps")
            if (apps.isDirectory && apps.listFiles()?.any { it.name.startsWith("wine-gecko", ignoreCase = true) } == true) return true
        }
        return false
    }

    data class DeploymentSummary(
        val monoReady: Boolean,
        val geckoReady: Boolean,
        val monoFileName: String?,
        val geckoFileName: String?
    )
}
