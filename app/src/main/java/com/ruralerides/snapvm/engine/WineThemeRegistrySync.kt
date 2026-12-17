package com.ruralerides.snapvm.engine

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.Locale

/**
 * Syncs interior Win32 theme colors (`HKCU\Control Panel\Colors`), `WindowMetrics`,
 * ClearType font smoothing (`FontSmoothing="2"`, `FontSmoothingType=dword:00000002`),
 * X11 driver `Managed="Y"`/`Decorated="N"` framing, and metric-compatible Core Windows
 * `FontSubstitutes` into `user.reg`.
 *
 * HARD GUARDRAIL: NEVER writes to ANY `.reg` file unless [WineEngineFutureGuard.hasHealthyWin64SystemReg]
 * passes (`system.reg >= 50_000L` bytes AND `#arch=win64` in first 10 lines).
 */
object WineThemeRegistrySync {

    data class InteriorPalette(
        val era: SnapVmWindowDecorator.WindowsEraTheme,
        val activeTitle: String,
        val gradientActiveTitle: String = activeTitle,
        val inactiveTitle: String = "128 128 128",
        val gradientInactiveTitle: String = "192 192 192",
        val titleText: String,
        val inactiveTitleText: String = "212 208 200",
        val buttonFace: String,
        val buttonText: String,
        val windowBg: String,
        val windowText: String,
        val hilight: String,
        val hilightText: String,
        val menuBg: String,
        val menuText: String,
        val desktopBackground: String = "10 20 26",
        val activeBorder: String = buttonFace,
        val buttonHilight: String = "255 255 255",
        val buttonShadow: String = "128 128 128"
    )

    fun resolveHighContrastPalette(era: SnapVmWindowDecorator.WindowsEraTheme): InteriorPalette {
        return when (era) {
            SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC -> InteriorPalette(
                era = era,
                activeTitle = "0 0 128",
                gradientActiveTitle = "16 132 208",
                titleText = "255 255 255",
                buttonFace = "212 208 200",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "10 36 106",
                hilightText = "255 255 255",
                menuBg = "212 208 200",
                menuText = "0 0 0",
                desktopBackground = "58 110 165",
                activeBorder = "212 208 200"
            )
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_BLUE -> InteriorPalette(
                era = era,
                activeTitle = "0 84 227",
                gradientActiveTitle = "61 149 255",
                inactiveTitle = "122 150 223",
                titleText = "255 255 255",
                buttonFace = "236 233 216",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "49 106 197",
                hilightText = "255 255 255",
                menuBg = "255 255 255",
                menuText = "0 0 0",
                desktopBackground = "36 94 220",
                activeBorder = "8 49 217",
                buttonShadow = "172 168 153"
            )
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_OLIVE -> InteriorPalette(
                era = era,
                activeTitle = "107 142 35",
                gradientActiveTitle = "164 186 103",
                titleText = "255 255 255",
                buttonFace = "236 233 216",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "147 160 112",
                hilightText = "255 255 255",
                menuBg = "255 255 255",
                menuText = "0 0 0",
                desktopBackground = "85 114 28"
            )
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_SILVER -> InteriorPalette(
                era = era,
                activeTitle = "140 146 168",
                gradientActiveTitle = "197 201 216",
                titleText = "16 24 40",
                buttonFace = "224 223 227",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "178 180 191",
                hilightText = "0 0 0",
                menuBg = "255 255 255",
                menuText = "0 0 0",
                desktopBackground = "108 114 136"
            )
            SnapVmWindowDecorator.WindowsEraTheme.XP_CLASSIC -> InteriorPalette(
                era = era,
                activeTitle = "10 36 106",
                gradientActiveTitle = "166 202 240",
                titleText = "255 255 255",
                buttonFace = "212 208 200",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "10 36 106",
                hilightText = "255 255 255",
                menuBg = "212 208 200",
                menuText = "0 0 0",
                desktopBackground = "58 110 165",
                activeBorder = "212 208 200"
            )
            SnapVmWindowDecorator.WindowsEraTheme.VISTA_AERO -> InteriorPalette(
                era = era,
                activeTitle = "27 43 52",
                gradientActiveTitle = "47 79 90",
                titleText = "255 255 255",
                buttonFace = "240 240 240",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "51 153 255",
                hilightText = "255 255 255",
                menuBg = "245 245 245",
                menuText = "0 0 0",
                desktopBackground = "27 56 77"
            )
            SnapVmWindowDecorator.WindowsEraTheme.WIN7_AERO -> InteriorPalette(
                era = era,
                activeTitle = "82 146 212",
                gradientActiveTitle = "158 208 250",
                inactiveTitle = "132 174 218",
                titleText = "15 27 41",
                buttonFace = "240 244 249",
                buttonText = "15 23 42",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "51 153 255",
                hilightText = "255 255 255",
                menuBg = "240 244 249",
                menuText = "0 0 0",
                desktopBackground = "24 75 130",
                activeBorder = "140 194 240"
            )
            SnapVmWindowDecorator.WindowsEraTheme.WIN81_METRO -> InteriorPalette(
                era = era,
                activeTitle = "223 172 76",
                gradientActiveTitle = "223 172 76",
                inactiveTitle = "235 235 235",
                titleText = "17 17 17",
                inactiveTitleText = "90 90 90",
                buttonFace = "240 240 240",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "214 148 36",
                hilightText = "255 255 255",
                menuBg = "245 245 245",
                menuText = "0 0 0",
                desktopBackground = "230 162 26",
                activeBorder = "223 172 76"
            )
            SnapVmWindowDecorator.WindowsEraTheme.WIN10_DARK,
            SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_DARK -> InteriorPalette(
                // High-contrast interior surfaces so classic Win32 dialogs & DirectX Setup remain crisp
                era = era,
                activeTitle = "31 36 42",
                titleText = "248 250 252",
                buttonFace = "238 242 247",
                buttonText = "15 23 42",
                windowBg = "255 255 255",
                windowText = "15 23 42",
                hilight = "0 120 212",
                hilightText = "255 255 255",
                menuBg = "244 247 250",
                menuText = "15 23 42"
            )
            SnapVmWindowDecorator.WindowsEraTheme.WIN10_LIGHT,
            SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_LIGHT -> InteriorPalette(
                era = era,
                activeTitle = "243 245 248",
                titleText = "15 23 42",
                buttonFace = "243 244 246",
                buttonText = "15 23 42",
                windowBg = "255 255 255",
                windowText = "15 23 42",
                hilight = "0 120 212",
                hilightText = "255 255 255",
                menuBg = "255 255 255",
                menuText = "15 23 42",
                desktopBackground = "225 234 245"
            )
        }
    }

    fun ensureLightMsstyles(prefixDir: File): File {
        val themeDir = File(prefixDir, "drive_c/windows/resources/themes/light").apply { mkdirs() }
        val msstylesFile = File(themeDir, "light.msstyles")
        if (msstylesFile.isFile && msstylesFile.length() > 0L) return msstylesFile

        // Search active wine runtimes
        val parentDir = prefixDir.parentFile ?: prefixDir
        val runtimeCandidates = listOf(
            File(parentDir, "bionic_vanilla_wine_x86_64"),
            File(parentDir, "wine_rootfs"),
            File(parentDir, "bionic_proton_x86_64")
        )
        for (root in runtimeCandidates) {
            if (root.isDirectory && !Files.isSymbolicLink(root.toPath())) {
                val candidate = root.walkTopDown()
                    .onEnter { !Files.isSymbolicLink(it.toPath()) }
                    .firstOrNull { !Files.isSymbolicLink(it.toPath()) && it.isFile && it.name.equals("light.msstyles", ignoreCase = true) }
                if (candidate != null) {
                    runCatching {
                        ContainerLockManager.unlinkBeforeWrite(msstylesFile)
                        candidate.copyTo(msstylesFile, overwrite = true)
                        return msstylesFile
                    }
                }
            }
        }

        // If not found in runtime, create a valid resource DLL container stub with MZ/PE marker
        if (!msstylesFile.isFile || msstylesFile.length() == 0L) {
            runCatching {
                ContainerLockManager.unlinkBeforeWrite(msstylesFile)
                val header = ByteArray(512)
                header[0] = 'M'.code.toByte()
                header[1] = 'Z'.code.toByte()
                header[0x3C] = 0x80.toByte() // PE offset
                header[0x80] = 'P'.code.toByte()
                header[0x81] = 'E'.code.toByte()
                msstylesFile.writeBytes(header)
            }
        }
        return msstylesFile
    }

    fun importCustomMsstyles(prefixDir: File, sourceFile: File, displayName: String = sourceFile.name): File {
        val destDir = File(prefixDir, "drive_c/windows/resources/themes/custom").apply { mkdirs() }
        val cleanName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val target = File(destDir, if (cleanName.endsWith(".msstyles", ignoreCase = true)) cleanName else "$cleanName.msstyles")
        ContainerLockManager.unlinkBeforeWrite(target)
        sourceFile.copyTo(target, overwrite = true)
        val standardCustom = File(destDir, "custom.msstyles")
        if (target.absolutePath != standardCustom.absolutePath) {
            ContainerLockManager.unlinkBeforeWrite(standardCustom)
            target.copyTo(standardCustom, overwrite = true)
        }
        return target
    }

    fun resetToBuiltInModernTheme(prefixDir: File, eraId: String): Boolean {
        val customDir = File(prefixDir, "drive_c/windows/resources/themes/custom")
        if (customDir.exists()) {
            WineContainerConfigStore.deleteDirectorySymlinkSafe(customDir)
        }
        return syncThemeToRegistry(prefixDir, eraId)
    }

    private fun upsertSectionEntries(
        lines: MutableList<String>,
        sectionName: String,
        entries: List<Pair<String, String>>
    ) {
        val targetLower = sectionName.lowercase(Locale.ROOT)
        var sectionStart = -1
        var sectionEnd = lines.size
        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed.startsWith("[") && trimmed.contains("]")) {
                val header = trimmed.substringAfter("[").substringBefore("]")
                if (sectionStart < 0 && header.lowercase(Locale.ROOT) == targetLower) {
                    sectionStart = i
                } else if (sectionStart >= 0) {
                    sectionEnd = i
                    break
                }
            }
        }
        if (sectionStart < 0) {
            lines.add("")
            lines.add("[$sectionName] ${System.currentTimeMillis() / 1000L}")
            entries.forEach { (k, rawVal) -> lines.add("\"$k\"=$rawVal") }
            return
        }
        for ((k, rawVal) in entries) {
            val formatted = "\"$k\"=$rawVal"
            var replaced = false
            for (i in (sectionStart + 1) until sectionEnd) {
                if (lines[i].trim().startsWith("\"$k\"=", ignoreCase = true)) {
                    lines[i] = formatted
                    replaced = true
                    break
                }
            }
            if (!replaced) {
                var insertAt = sectionEnd
                while (insertAt > sectionStart + 1 && lines[insertAt - 1].isBlank()) {
                    insertAt--
                }
                lines.add(insertAt, formatted)
                sectionEnd++
            }
        }
    }

    fun syncThemeToRegistry(
        prefixDir: File,
        eraId: String,
        clearTypeEnabled: Boolean = true,
        reparentedManagedFrame: Boolean = true,
        customMsstylesPath: String? = null
    ): Boolean = ContainerLockManager.withSyncPrefixLock(prefixDir) {
        // HARD GUARDRAIL: Never touch .reg files before system.reg >= 50 KB #arch=win64
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return@withSyncPrefixLock false

        val era = SnapVmWindowDecorator.WindowsEraTheme.fromId(eraId)
        val p = resolveHighContrastPalette(era)
        val userReg = File(prefixDir, "user.reg")
        val existing = if (userReg.isFile) {
            runCatching { userReg.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        } else ""

        val isModern = era == SnapVmWindowDecorator.WindowsEraTheme.WIN10_DARK ||
            era == SnapVmWindowDecorator.WindowsEraTheme.WIN10_LIGHT ||
            era == SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_DARK ||
            era == SnapVmWindowDecorator.WindowsEraTheme.WIN11_MICA_LIGHT

        val isWin95 = era == SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC

        if (isModern) {
            ensureLightMsstyles(prefixDir)
        }

        val activeThemePath = when {
            isWin95 -> ""
            !customMsstylesPath.isNullOrBlank() && File(customMsstylesPath).isFile -> {
                val rel = customMsstylesPath.substringAfter("drive_c/", customMsstylesPath).replace('/', '\\')
                "C:\\$rel"
            }
            File(prefixDir, "drive_c/windows/resources/themes/custom/custom.msstyles").isFile -> {
                "C:\\windows\\resources\\themes\\custom\\custom.msstyles"
            }
            else -> "C:\\windows\\resources\\themes\\light\\light.msstyles"
        }

        fun extractDesktopKeyValue(keyName: String): String? {
            val sectionMatch = Regex("""\[Control Panel\\\\Desktop\][^\[]*""", RegexOption.IGNORE_CASE)
                .find(existing)
                ?.value
                ?: return null
            val kvMatch = Regex("""(?im)^\s*"${Regex.escape(keyName)}"\s*=\s*(.+)$""")
                .find(sectionMatch)
                ?: return null
            return kvMatch.groupValues[1].trim()
        }
        val rawWallpaper = extractDesktopKeyValue("Wallpaper")?.trim()
        val preservedWallpaper = if (rawWallpaper != null &&
            rawWallpaper.trim('"').endsWith(".bmp", ignoreCase = true)
        ) {
            rawWallpaper
        } else {
            "\"${MicrodroidEl2RootfsBridge.WALLPAPER_WIN_PATH}\""
        }
        val preservedWallpaperStyle = extractDesktopKeyValue("WallpaperStyle") ?: "\"2\""
        val preservedTileWallpaper = extractDesktopKeyValue("TileWallpaper") ?: "\"0\""

        val lines = if (existing.isNotEmpty()) {
            existing.lines().toMutableList()
        } else {
            mutableListOf("WINE REGISTRY Version 2", "#arch=win64", "")
        }

        // Upsert each section in-place so existing keys in [Software\\Wine\\X11 Driver] and
        // [Control Panel\\Desktop] (e.g. ScreenDepth, GrabFullscreen, UseTakeFocus, LogPixels) are preserved.
        upsertSectionEntries(
            lines,
            "Control Panel\\\\Colors",
            listOf(
                "ActiveTitle" to "\"${p.activeTitle}\"",
                "GradientActiveTitle" to "\"${p.gradientActiveTitle}\"",
                "InactiveTitle" to "\"${p.inactiveTitle}\"",
                "GradientInactiveTitle" to "\"${p.gradientInactiveTitle}\"",
                "TitleText" to "\"${p.titleText}\"",
                "InactiveTitleText" to "\"${p.inactiveTitleText}\"",
                "ActiveBorder" to "\"${p.activeBorder}\"",
                "Background" to "\"${p.desktopBackground}\"",
                "ButtonFace" to "\"${p.buttonFace}\"",
                "ButtonHilight" to "\"${p.buttonHilight}\"",
                "ButtonShadow" to "\"${p.buttonShadow}\"",
                "ButtonText" to "\"${p.buttonText}\"",
                "Window" to "\"${p.windowBg}\"",
                "WindowText" to "\"${p.windowText}\"",
                "Hilight" to "\"${p.hilight}\"",
                "HilightText" to "\"${p.hilightText}\"",
                "Menu" to "\"${p.menuBg}\"",
                "MenuText" to "\"${p.menuText}\""
            )
        )

        upsertSectionEntries(
            lines,
            "Control Panel\\\\Desktop",
            listOf(
                "Wallpaper" to preservedWallpaper,
                "WallpaperStyle" to preservedWallpaperStyle,
                "TileWallpaper" to preservedTileWallpaper,
                "FontSmoothing" to "\"${if (clearTypeEnabled) "2" else "0"}\"",
                "FontSmoothingType" to "dword:${if (clearTypeEnabled) "00000002" else "00000000"}",
                "FontSmoothingOrientation" to "dword:00000001"
            )
        )

        upsertSectionEntries(
            lines,
            "Software\\\\Wine\\\\X11 Driver",
            listOf(
                "Managed" to "\"Y\"",
                "Decorated" to "\"${if (isModern) "Y" else if (reparentedManagedFrame) "N" else "Y"}\""
            )
        )

        val escapedThemePath = activeThemePath.replace("\\", "\\\\")
        upsertSectionEntries(
            lines,
            "Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\ThemeManager",
            if (isWin95) {
                listOf(
                    "ThemeActive" to "\"0\"",
                    "DllName" to "\"\""
                )
            } else {
                listOf(
                    "ThemeActive" to "\"1\"",
                    "DllName" to "\"$escapedThemePath\"",
                    "ColorName" to "\"NormalColor\"",
                    "SizeName" to "\"NormalSize\""
                )
            }
        )

        ContainerLockManager.unlinkBeforeWrite(userReg)
        ContainerLockManager.atomicWriteText(userReg, lines.joinToString("\n") + "\n")
    }

    fun writeCoreFontSubstitutes(prefixDir: File): Boolean =
        ContainerLockManager.withSyncPrefixLock(prefixDir) {
            if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return@withSyncPrefixLock false
            val userReg = File(prefixDir, "user.reg")
            val lines = if (userReg.isFile) {
                runCatching { userReg.readLines(StandardCharsets.UTF_8).toMutableList() }
                    .getOrElse { mutableListOf("WINE REGISTRY Version 2", "#arch=win64", "") }
            } else {
                mutableListOf("WINE REGISTRY Version 2", "#arch=win64", "")
            }
            upsertSectionEntries(
                lines,
                "Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\FontSubstitutes",
                listOf(
                    "Arial" to "\"Liberation Sans\"",
                    "Times New Roman" to "\"Liberation Serif\"",
                    "Courier New" to "\"Liberation Mono\"",
                    "Calibri" to "\"Carlito\"",
                    "Cambria" to "\"Caladea\"",
                    "Segoe UI" to "\"Noto Sans\"",
                    "Tahoma" to "\"Liberation Sans\"",
                    "Verdana" to "\"Liberation Sans\""
                )
            )
            ContainerLockManager.unlinkBeforeWrite(userReg)
            ContainerLockManager.atomicWriteText(userReg, lines.joinToString("\n") + "\n")
        }
}
