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
        val titleText: String,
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

    fun syncThemeToRegistry(
        prefixDir: File,
        eraId: String,
        clearTypeEnabled: Boolean = true,
        reparentedManagedFrame: Boolean = true
    ): Boolean {
        // HARD GUARDRAIL: Never touch .reg files before system.reg >= 50 KB #arch=win64
        if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) return false

        val era = SnapVmWindowDecorator.WindowsEraTheme.fromId(eraId)
        val p = resolveHighContrastPalette(era)
        val userReg = File(prefixDir, "user.reg")
        val existing = if (userReg.isFile) {
            runCatching { userReg.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        } else ""

        val block = buildString {
            appendLine()
            appendLine("[Control Panel\\\\Colors] 1700000000")
            appendLine("\"ActiveTitle\"=\"${p.activeTitle}\"")
            appendLine("\"TitleText\"=\"${p.titleText}\"")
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
            appendLine("\"Decorated\"=\"${if (reparentedManagedFrame) "N" else "Y"}\"")
        }

        val cleaned = existing
            .replace(Regex("""\[Control Panel\\\\Colors\][^\[]*"""), "")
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
