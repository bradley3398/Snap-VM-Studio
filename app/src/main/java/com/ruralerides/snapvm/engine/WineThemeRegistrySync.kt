package com.ruralerides.snapvm.engine

import java.io.File
import java.nio.charset.StandardCharsets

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
        val menuText: String
    )

    fun resolveHighContrastPalette(era: SnapVmWindowDecorator.WindowsEraTheme): InteriorPalette {
        return when (era) {
            SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC -> InteriorPalette(
                era = era,
                activeTitle = "0 0 128",
                titleText = "255 255 255",
                buttonFace = "192 192 192",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "0 0 128",
                hilightText = "255 255 255",
                menuBg = "192 192 192",
                menuText = "0 0 0"
            )
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_BLUE -> InteriorPalette(
                era = era,
                activeTitle = "0 88 230",
                titleText = "255 255 255",
                buttonFace = "236 233 216",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "49 106 197",
                hilightText = "255 255 255",
                menuBg = "255 255 255",
                menuText = "0 0 0"
            )
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_OLIVE -> InteriorPalette(
                era = era,
                activeTitle = "107 142 35",
                titleText = "255 255 255",
                buttonFace = "236 233 216",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "147 160 112",
                hilightText = "255 255 255",
                menuBg = "255 255 255",
                menuText = "0 0 0"
            )
            SnapVmWindowDecorator.WindowsEraTheme.XP_LUNA_SILVER -> InteriorPalette(
                era = era,
                activeTitle = "140 146 168",
                titleText = "16 24 40",
                buttonFace = "224 223 227",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "178 180 191",
                hilightText = "0 0 0",
                menuBg = "255 255 255",
                menuText = "0 0 0"
            )
            SnapVmWindowDecorator.WindowsEraTheme.XP_CLASSIC -> InteriorPalette(
                era = era,
                activeTitle = "10 36 106",
                titleText = "255 255 255",
                buttonFace = "212 208 200",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "10 36 106",
                hilightText = "255 255 255",
                menuBg = "212 208 200",
                menuText = "0 0 0"
            )
            SnapVmWindowDecorator.WindowsEraTheme.VISTA_AERO -> InteriorPalette(
                era = era,
                activeTitle = "27 43 52",
                titleText = "255 255 255",
                buttonFace = "240 240 240",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "51 153 255",
                hilightText = "255 255 255",
                menuBg = "245 245 245",
                menuText = "0 0 0"
            )
            SnapVmWindowDecorator.WindowsEraTheme.WIN7_AERO -> InteriorPalette(
                era = era,
                activeTitle = "74 144 217",
                titleText = "255 255 255",
                buttonFace = "240 244 249",
                buttonText = "15 23 42",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "51 153 255",
                hilightText = "255 255 255",
                menuBg = "248 250 252",
                menuText = "0 0 0"
            )
            SnapVmWindowDecorator.WindowsEraTheme.WIN81_METRO -> InteriorPalette(
                era = era,
                activeTitle = "0 120 215",
                titleText = "255 255 255",
                buttonFace = "242 242 242",
                buttonText = "0 0 0",
                windowBg = "255 255 255",
                windowText = "0 0 0",
                hilight = "0 120 215",
                hilightText = "255 255 255",
                menuBg = "245 245 245",
                menuText = "0 0 0"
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
                menuText = "15 23 42"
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
            if (root.isDirectory) {
                val candidate = root.walkTopDown().firstOrNull { it.isFile && it.name.equals("light.msstyles", ignoreCase = true) }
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
        if (customDir.isDirectory) {
            customDir.deleteRecursively()
        }
        return syncThemeToRegistry(prefixDir, eraId)
    }

    fun syncThemeToRegistry(
        prefixDir: File,
        eraId: String,
        clearTypeEnabled: Boolean = true,
        reparentedManagedFrame: Boolean = true,
        customMsstylesPath: String? = null
    ): Boolean {
        // HARD GUARDRAIL: Never touch .reg files before system.reg >= 50 KB #arch=win64
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return false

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

        val block = buildString {
            appendLine()
            appendLine("[Control Panel\\\\Colors] 1700000000")
            appendLine("\"ActiveTitle\"=\"${p.activeTitle}\"")
            appendLine("\"GradientActiveTitle\"=\"${p.gradientActiveTitle}\"")
            appendLine("\"InactiveTitle\"=\"${p.inactiveTitle}\"")
            appendLine("\"GradientInactiveTitle\"=\"${p.gradientInactiveTitle}\"")
            appendLine("\"TitleText\"=\"${p.titleText}\"")
            appendLine("\"InactiveTitleText\"=\"${p.inactiveTitleText}\"")
            appendLine("\"ButtonFace\"=\"${p.buttonFace}\"")
            appendLine("\"ButtonText\"=\"${p.buttonText}\"")
            appendLine("\"Window\"=\"${p.windowBg}\"")
            appendLine("\"WindowText\"=\"${p.windowText}\"")
            appendLine("\"Hilight\"=\"${p.hilight}\"")
            appendLine("\"HilightText\"=\"${p.hilightText}\"")
            appendLine("\"Menu\"=\"${p.menuBg}\"")
            appendLine("\"MenuText\"=\"${p.menuText}\"")
            appendLine()
            appendLine("[Control Panel\\\\Desktop] 1700000000")
            appendLine("\"FontSmoothing\"=\"${if (clearTypeEnabled) "2" else "0"}\"")
            appendLine("\"FontSmoothingType\"=dword:${if (clearTypeEnabled) "00000002" else "00000000"}")
            appendLine("\"FontSmoothingOrientation\"=dword:00000001")
            appendLine()
            appendLine("[Software\\\\Wine\\\\X11 Driver] 1700000000")
            appendLine("\"Managed\"=\"Y\"")
            appendLine("\"Decorated\"=\"${if (isModern) "Y" else if (reparentedManagedFrame) "N" else "Y"}\"")
            appendLine()
            appendLine("[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\ThemeManager] 1700000000")
            if (isWin95) {
                appendLine("\"ThemeActive\"=\"0\"")
                appendLine("\"DllName\"=\"\"")
            } else {
                appendLine("\"ThemeActive\"=\"1\"")
                appendLine("\"DllName\"=\"$activeThemePath\"")
                appendLine("\"ColorName\"=\"NormalColor\"")
                appendLine("\"SizeName\"=\"NormalSize\"")
            }
        }

        val cleaned = existing
            .replace(Regex("""\[Control Panel\\\\Colors\][^\[]*"""), "")
            .replace(Regex("""\[Control Panel\\\\Desktop\][^\[]*"""), "")
            .replace(Regex("""\[Software\\\\Wine\\\\X11 Driver\][^\[]*"""), "")
            .replace(Regex("""\[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\ThemeManager\][^\[]*"""), "")
            .trimEnd()
        return ContainerLockManager.atomicWriteText(userReg, "$cleaned\n$block")
    }

    fun writeCoreFontSubstitutes(prefixDir: File): Boolean {
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return false
        val userReg = File(prefixDir, "user.reg")
        val existing = if (userReg.isFile) {
            runCatching { userReg.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        } else ""
        if (existing.contains("[Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\FontSubstitutes]")) {
            return true
        }
        val block = """

[Software\\Microsoft\\Windows NT\\CurrentVersion\\FontSubstitutes] 1700000000
"Arial"="Liberation Sans"
"Times New Roman"="Liberation Serif"
"Courier New"="Liberation Mono"
"Calibri"="Carlito"
"Cambria"="Caladea"
"Segoe UI"="Noto Sans"
"Tahoma"="Liberation Sans"
"Verdana"="Liberation Sans"
""".trimStart()
        return ContainerLockManager.atomicWriteText(userReg, "$existing\n$block")
    }
}
