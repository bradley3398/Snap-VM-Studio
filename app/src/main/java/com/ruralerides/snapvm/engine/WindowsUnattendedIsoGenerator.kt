package com.ruralerides.snapvm.engine

import android.content.Context
import java.io.File
import java.nio.charset.StandardCharsets

data class WindowsUnattendedConfig(
    val username: String = "SnapUser",
    val password: String = "",
    val architecture: String = QemuCommandBuilder.ARCH_AARCH64,
    val bypassMicrosoftAccountOobe: Boolean = true,
    val bypassTpmRamSecureBoot: Boolean = true,
    val autoLoadVirtioDrivers: Boolean = true,
    val includeSnappinessTune: Boolean = false
)

data class GeneratedUnattendedResult(
    val xmlText: String,
    val isoFile: File,
    val volumeLabel: String
)

/**
 * Generates a valid Microsoft Windows 10/11 `autounattend.xml` and packages it into a secondary
 * ISO-9660 + Joliet virtual CD image under `filesDir/unattend/` so Windows Setup applies
 * local account creation, Microsoft Account / OOBE bypass, and TPM/RAM/SecureBoot checks automatically.
 */
object WindowsUnattendedIsoGenerator {

    fun buildAutounattendXml(config: WindowsUnattendedConfig): String {
        val cleanUser = config.username.trim()
            .replace(Regex("[<>\"&/\\\\\\[\\]:;|=+*?@,]+"), "")
            .ifBlank { "SnapUser" }
            .take(20)
        val archLower = config.architecture.trim().lowercase()
        val archToken = when {
            archLower == QemuCommandBuilder.ARCH_AARCH64 || archLower == "arm64" -> "arm64"
            archLower == QemuCommandBuilder.ARCH_I386 || archLower == "x86" || archLower == "i686" -> "x86"
            else -> "amd64"
        }

        val bypassRegistryCmds = mutableListOf<Pair<Int, String>>()
        var order = 1
        if (config.bypassTpmRamSecureBoot) {
            bypassRegistryCmds += (order++ to """reg add HKLM\SYSTEM\Setup\LabConfig /v BypassTPMCheck /t REG_DWORD /d 1 /f""")
            bypassRegistryCmds += (order++ to """reg add HKLM\SYSTEM\Setup\LabConfig /v BypassSecureBootCheck /t REG_DWORD /d 1 /f""")
            bypassRegistryCmds += (order++ to """reg add HKLM\SYSTEM\Setup\LabConfig /v BypassRAMCheck /t REG_DWORD /d 1 /f""")
            bypassRegistryCmds += (order++ to """reg add HKLM\SYSTEM\Setup\LabConfig /v BypassCPUCheck /t REG_DWORD /d 1 /f""")
            bypassRegistryCmds += (order++ to """reg add HKLM\SYSTEM\Setup\LabConfig /v BypassStorageCheck /t REG_DWORD /d 1 /f""")
        }
        if (config.autoLoadVirtioDrivers) {
            val osDirs = if (archToken == "x86") {
                listOf("w10", "w8.1", "w8", "2k16")
            } else {
                listOf("w11", "w10", "2k25", "2k22", "2k19", "2k16", "w8.1", "w8")
            }
            val drvDefs = listOf(
                "vioscsi" to "vioscsi.inf",
                "viostor" to "viostor.inf",
                "NetKVM" to "netkvm.inf",
                "Balloon" to "balloon.inf",
                "viorng" to "viorng.inf",
                "vioinput" to "vioinput.inf",
                "viogpudo" to "viogpudo.inf",
                "qxldod" to "qxldod.inf"
            )
            for (osDir in osDirs) {
                for ((drvDir, infName) in drvDefs) {
                    bypassRegistryCmds += (order++ to """for %d in (D E F G H) do if exist %d:\$drvDir\$osDir\$archToken\$infName drvload %d:\$drvDir\$osDir\$archToken\$infName""")
                }
            }
        }

        val peRunSyncBlock = if (bypassRegistryCmds.isNotEmpty()) {
            buildString {
                appendLine("            <RunSynchronous>")
                for ((idx, cmd) in bypassRegistryCmds) {
                    appendLine("                <RunSynchronousCommand wcm:action=\"add\">")
                    appendLine("                    <Order>$idx</Order>")
                    appendLine("                    <Path>${xmlEscape("cmd /c $cmd")}</Path>")
                    appendLine("                </RunSynchronousCommand>")
                }
                appendLine("            </RunSynchronous>")
            }.trimEnd()
        } else {
            ""
        }

        val oobeRunSyncBlock = if (config.bypassMicrosoftAccountOobe) {
            """
            <RunSynchronous>
                <RunSynchronousCommand wcm:action="add">
                    <Order>1</Order>
                    <Path>reg add HKLM\SOFTWARE\Microsoft\Windows\CurrentVersion\OOBE /v BypassNRO /t REG_DWORD /d 1 /f</Path>
                </RunSynchronousCommand>
            </RunSynchronous>""".trimIndent()
        } else {
            ""
        }

        val driverPathsBlock = if (config.autoLoadVirtioDrivers) {
            val driverPaths = buildList {
                val osDirs = if (archToken == "x86") {
                    listOf("w10", "w8.1", "w8")
                } else {
                    listOf("w11", "w10", "2k22", "2k19")
                }
                val drives = listOf("D", "E", "F", "G", "H")
                val drvSubdirs = listOf("viostor", "vioscsi", "NetKVM", "Balloon", "viorng", "vioinput", "viogpudo", "qxldod")
                for (osDir in osDirs) {
                    for (drive in drives) {
                        for (sub in drvSubdirs) {
                            add("$drive:\\$sub\\$osDir\\$archToken")
                        }
                    }
                }
            }
            val entriesXml = driverPaths.mapIndexed { idx, path ->
                """                <PathAndCredentials wcm:action="add" wcm:keyValue="${idx + 1}">
                    <Path>$path</Path>
                </PathAndCredentials>"""
            }.joinToString("\n")
            """
        <component name="Microsoft-Windows-PnpCustomizationsWinPE" processorArchitecture="$archToken" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS" xmlns:wcm="http://schemas.microsoft.com/WMIConfig/2002/State" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
            <DriverPaths>
$entriesXml
            </DriverPaths>
        </component>"""
        } else {
            ""
        }

        val escapedPass = xmlEscape(config.password)
        val escapedUser = xmlEscape(cleanUser)

        return """<?xml version="1.0" encoding="utf-8"?>
<unattend xmlns="urn:schemas-microsoft-com:unattend">
    <settings pass="windowsPE">
        <component name="Microsoft-Windows-Setup" processorArchitecture="$archToken" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS" xmlns:wcm="http://schemas.microsoft.com/WMIConfig/2002/State" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
$peRunSyncBlock
            <UserData>
                <AcceptEula>true</AcceptEula>
                <FullName>$escapedUser</FullName>
                <Organization>SnapVM Studio</Organization>
            </UserData>
        </component>$driverPathsBlock
    </settings>
    <settings pass="specialize">
        <component name="Microsoft-Windows-Deployment" processorArchitecture="$archToken" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS" xmlns:wcm="http://schemas.microsoft.com/WMIConfig/2002/State" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
$oobeRunSyncBlock
        </component>
    </settings>
    <settings pass="oobeSystem">
        <component name="Microsoft-Windows-Shell-Setup" processorArchitecture="$archToken" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS" xmlns:wcm="http://schemas.microsoft.com/WMIConfig/2002/State" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
            <OOBE>
                <HideEULAPage>true</HideEULAPage>
                <HideOEMRegistrationScreen>true</HideOEMRegistrationScreen>
                <HideLocalAccountScreen>false</HideLocalAccountScreen>
                <HideOnlineAccountScreens>${config.bypassMicrosoftAccountOobe}</HideOnlineAccountScreens>
                <HideWirelessSetupInOOBE>${config.bypassMicrosoftAccountOobe}</HideWirelessSetupInOOBE>
                <NetworkLocation>Work</NetworkLocation>
                <ProtectYourPC>3</ProtectYourPC>
                <SkipMachineOOBE>${config.bypassMicrosoftAccountOobe}</SkipMachineOOBE>
                <SkipUserOOBE>${config.bypassMicrosoftAccountOobe}</SkipUserOOBE>
            </OOBE>
            <UserAccounts>
                <LocalAccounts>
                    <LocalAccount wcm:action="add">
                        <Password>
                            <Value>$escapedPass</Value>
                            <PlainText>true</PlainText>
                        </Password>
                        <Name>$escapedUser</Name>
                        <DisplayName>$escapedUser</DisplayName>
                        <Group>Administrators</Group>
                    </LocalAccount>
                </LocalAccounts>
            </UserAccounts>
            <AutoLogon>
                <Password>
                    <Value>$escapedPass</Value>
                    <PlainText>true</PlainText>
                </Password>
                <Enabled>true</Enabled>
                <Username>$escapedUser</Username>
            </AutoLogon>
        </component>
    </settings>
</unattend>
"""
    }

    fun generateIsoForVm(
        context: Context,
        vmTag: String,
        config: WindowsUnattendedConfig
    ): GeneratedUnattendedResult {
        val unattendDir = File(context.filesDir, "unattend").apply { mkdirs() }
        val safeTag = vmTag.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "win_vm" }
        val outIso = File(unattendDir, "unattend_${safeTag}.iso")
        val xml = buildAutounattendXml(config)
        val rawFiles = linkedMapOf<String, ByteArray>(
            "autounattend.xml" to xml.toByteArray(StandardCharsets.UTF_8)
        )
        if (config.includeSnappinessTune) {
            rawFiles["SNAPPY_TUNE.CMD"] = QemuNextGenGpuAndAeroEngine
                .generateWindowsSnappinessTuneCmd()
                .toByteArray(StandardCharsets.UTF_8)
        }
        val res = IsoImagePackager.packageRawFilesToIso(
            rawFiles = rawFiles,
            outputIsoFile = outIso,
            volumeLabel = "OEMDRV"
        )
        return GeneratedUnattendedResult(
            xmlText = xml,
            isoFile = res.isoFile,
            volumeLabel = res.volumeLabel
        )
    }

    private fun xmlEscape(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")
}
