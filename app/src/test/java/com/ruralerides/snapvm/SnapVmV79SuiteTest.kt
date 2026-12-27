package com.ruralerides.snapvm

import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.EngineModeRouter
import com.ruralerides.snapvm.engine.Qemu112CapabilityEngine
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager
import com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine
import com.ruralerides.snapvm.engine.SnapOsThemeAndBrandingEngine
import com.ruralerides.snapvm.engine.SnapResourceFocusEngine
import com.ruralerides.snapvm.engine.SnapVmWindowDecorator
import com.ruralerides.snapvm.engine.UniversalDeviceProfileEngine
import com.ruralerides.snapvm.engine.UniversalDeviceProfiler
import com.ruralerides.snapvm.engine.WineAppCompatShims
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineContainerConfigStore
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import com.ruralerides.snapvm.engine.WineNetworkBridgeManager
import com.ruralerides.snapvm.engine.WineThemeRegistrySync
import com.ruralerides.snapvm.engine.WineUserAccount
import com.ruralerides.snapvm.engine.WineUserAccountManager
import com.ruralerides.snapvm.engine.XShmEngine
import com.ruralerides.snapvm.ui.components.SnapLegalNotices
import com.ruralerides.snapvm.ui.theme.OsVisualTheme
import com.ruralerides.snapvm.ui.theme.themeTokensFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files

class SnapVmV79SuiteTest {

    @Test
    fun `UniversalDeviceProfileEngine tiers 3GB 6GB 12GB RAM accurately`() {
        val lite = UniversalDeviceProfileEngine.evaluate(
            supportedAbis = listOf("arm64-v8a"),
            apiLevel = 30,
            totalRamMb = 3072L,
            gpuRendererRaw = "Mali-G57 MC2",
            kgslReadable = false,
            systemVulkanAvailable = true
        )
        assertEquals(UniversalDeviceProfileEngine.DevicePerformanceTier.LITE, lite.tier)
        assertTrue("Lite QEMU cap must be <= 40% of 3072 MB", lite.recommendedQemuRamMb <= (3072 * 0.40).toInt())
        assertEquals(128, lite.recommendedTbSizeMb)
        assertEquals(2, lite.recommendedVcpus)
        assertEquals("LXQt", lite.tier.recommendedDesktop)
        assertTrue(lite.tier.singleEngineFocusEnforced)

        val standard = UniversalDeviceProfileEngine.evaluate(
            supportedAbis = listOf("arm64-v8a"),
            apiLevel = 34,
            totalRamMb = 6144L,
            gpuRendererRaw = "Adreno (TM) 730",
            kgslReadable = true
        )
        assertEquals(UniversalDeviceProfileEngine.DevicePerformanceTier.STANDARD, standard.tier)
        assertEquals(256, standard.recommendedTbSizeMb)
        assertEquals("XFCE4", standard.tier.recommendedDesktop)
        assertTrue(standard.recommendedVcpus in 2..4)

        val ultra = UniversalDeviceProfileEngine.evaluate(
            supportedAbis = listOf("arm64-v8a"),
            apiLevel = 36,
            totalRamMb = 12288L,
            gpuRendererRaw = "Adreno (TM) 830",
            kgslReadable = true,
            avfTier0Available = true
        )
        assertEquals(UniversalDeviceProfileEngine.DevicePerformanceTier.ULTRA, ultra.tier)
        assertEquals(512, ultra.recommendedTbSizeMb)
        assertTrue(ultra.avfTier0Available)
        assertTrue(ultra.tier.externalDisplayPresets.any { it.contains("3440×1440") })
        assertTrue(ultra.toDiagnosticLogLine().contains("[SNAPVM-DEVICE]"))
    }

    @Test
    fun `UniversalDeviceProfileEngine routes Adreno Mali Xclipse PowerVR and ABIs safely`() {
        val adrenoOk = UniversalDeviceProfileEngine.routeGpu("Adreno (TM) 830", kgslReadable = true)
        assertEquals(UniversalDeviceProfileEngine.UniversalGpuRoute.ADRENO_TURNIP_ZINK, adrenoOk.route)
        assertTrue(adrenoOk.route.usesTurnip)

        val adrenoBlocked = UniversalDeviceProfileEngine.routeGpu("Adreno (TM) 830", kgslReadable = false, virglSocketActive = false)
        assertEquals(UniversalDeviceProfileEngine.UniversalGpuRoute.LLVMPIPE_SOFTWARE, adrenoBlocked.route)

        val mali = UniversalDeviceProfileEngine.routeGpu("ARM Mali-G720 Immortalis", kgslReadable = false, systemVulkanAvailable = true)
        assertEquals(UniversalDeviceProfileEngine.UniversalGpuRoute.NATIVE_VULKAN, mali.route)
        assertFalse(mali.route.probesAdrenoKgsl)
        assertEquals("1", mali.environmentOverrides["SNAPVM_SKIP_KGSL_PROBE"])

        val xclipse = UniversalDeviceProfileEngine.routeGpu("Samsung Xclipse 940", kgslReadable = false, virglSocketActive = true)
        assertEquals(UniversalDeviceProfileEngine.UniversalGpuRoute.VIRGL_SOCKET, xclipse.route)
        assertFalse(xclipse.route.probesAdrenoKgsl)

        val powervr = UniversalDeviceProfileEngine.routeGpu("PowerVR Rogue GE8320", kgslReadable = false, systemVulkanAvailable = false)
        assertEquals(UniversalDeviceProfileEngine.UniversalGpuRoute.LLVMPIPE_SOFTWARE, powervr.route)
        assertFalse(powervr.route.probesAdrenoKgsl)

        assertEquals(UniversalDeviceProfileEngine.AbiRuntimeRoute.ARM64_V8A, UniversalDeviceProfileEngine.selectAbiRoute(listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals(UniversalDeviceProfileEngine.AbiRuntimeRoute.X86_64, UniversalDeviceProfileEngine.selectAbiRoute(listOf("x86_64", "x86")))
        val armv7 = UniversalDeviceProfileEngine.selectAbiRoute(listOf("armeabi-v7a"))
        assertEquals(UniversalDeviceProfileEngine.AbiRuntimeRoute.ARMEABI_V7A_LIMITED, armv7)
        assertFalse(armv7.isFull64BitSupported)
        assertTrue(armv7.summary.contains("32-bit"))
    }

    @Test
    fun `UniversalDeviceProfiler classifies Snapdragon 8 Elite 2+6 all-big CPU topology`() {
        val freqs = linkedMapOf(
            0 to 3_532_800L, 1 to 3_532_800L, 2 to 3_532_800L,
            3 to 3_532_800L, 4 to 3_532_800L, 5 to 3_532_800L,
            6 to 4_473_600L, 7 to 4_473_600L
        )
        val topo = UniversalDeviceProfiler.clusterCpuFrequencies(freqs)
        assertEquals(2, topo.primeCores.size)
        assertEquals(6, topo.performanceCores.size)
        assertEquals(0, topo.efficiencyCores.size)
        assertTrue(topo.summary().contains("Prime:2 Perf:6 Eff:0"))
    }

    @Test
    fun `SnapResourceFocusEngine handles API 26 to 36 capability guards and thermal mapping`() {
        val api26 = SnapResourceFocusEngine.evaluateCapabilities(Build.VERSION_CODES.O)
        assertTrue(api26.supportsSustainedPerformanceApi)
        assertFalse(api26.supportsThermalStatusApi)
        assertFalse(api26.supportsAdpfHintApi)
        assertFalse(api26.supportsGameStateApi)

        val api31 = SnapResourceFocusEngine.evaluateCapabilities(Build.VERSION_CODES.S)
        assertTrue(api31.supportsAdpfHintApi)
        assertTrue(api31.supportsThermalHeadroomApi)
        assertFalse(api31.supportsGameStateApi)

        val api33 = SnapResourceFocusEngine.evaluateCapabilities(Build.VERSION_CODES.TIRAMISU)
        assertTrue(api33.supportsGameStateApi)

        val api36 = SnapResourceFocusEngine.evaluateCapabilities(36)
        assertTrue(api36.supportsAdpfHintApi && api36.supportsGameStateApi)

        assertEquals(SnapResourceFocusEngine.ThermalLevel.NORMAL, SnapResourceFocusEngine.mapThermalStatus(PowerManager.THERMAL_STATUS_NONE))
        assertEquals(SnapResourceFocusEngine.ThermalLevel.SEVERE, SnapResourceFocusEngine.mapThermalStatus(PowerManager.THERMAL_STATUS_SEVERE))
        assertTrue(SnapResourceFocusEngine.ThermalLevel.CRITICAL.shouldReduceEffects)

        val checklist = SnapResourceFocusEngine.getBackgroundFocusChecklist()
        assertEquals(3, checklist.size)
        assertTrue(checklist.any { it.settingsAction == Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS })
        assertTrue(checklist.any { it.settingsAction == Settings.ACTION_APPLICATION_DETAILS_SETTINGS })
        assertTrue(checklist.any { it.settingsAction == Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS })
        assertTrue(SnapResourceFocusEngine.ADVANCED_ADB_SHIZUKU_GUIDE.contains("max_phantom_processes"))
    }

    @Test
    fun `Qemu112CapabilityEngine parses versions probes flags and handles 32-bit EDK2 drop`() {
        val v112 = Qemu112CapabilityEngine.parseVersionOutput("QEMU emulator version 11.2.0 (snapvm-android)")
        assertNotNull(v112)
        assertEquals("11.2.0", v112!!.formatted)
        assertTrue(v112.isAtLeast11_2)
        assertTrue(v112.dropped32BitEdk2)
        assertNull(Qemu112CapabilityEngine.parseVersionOutput("no version here"))

        val fullProbe = Qemu112CapabilityEngine.buildProbeSnapshot(
            versionOutput = "QEMU emulator version 11.2.0",
            accelHelpOutput = "Accelerators supported in QEMU binary:\ntcg\nkvm",
            audiodevHelpOutput = "Available audio backends:\nnone\npa\nwav",
            deviceHelpOutput = "name \"virtio-sound-pci\", bus PCI\nname \"virtio-9p-pci\", bus PCI\nname \"usb-redir\", bus USB",
            supportsZstdCompression = true
        )
        assertTrue(fullProbe.supportsPulseAudio)
        assertTrue(fullProbe.supportsVirtioSound)
        assertTrue(fullProbe.supportsVirtio9p)
        assertTrue(fullProbe.supportsUsbRedir)
        val fullFlags = Qemu112CapabilityEngine.buildSafeOptimizationFlags(fullProbe, enableUsbRedir = true)
        assertTrue(fullFlags.contains("fua=on"))
        assertTrue(fullFlags.contains("pa,id=snap_audio,out.latency=60000"))
        assertTrue(fullFlags.contains("virtio-sound-pci,audiodev=snap_audio"))

        val trimmedProbe = Qemu112CapabilityEngine.buildProbeSnapshot(
            versionOutput = "QEMU emulator version 9.2.1",
            accelHelpOutput = "tcg",
            audiodevHelpOutput = "none",
            deviceHelpOutput = "name \"virtio-gpu-pci\""
        )
        val safeFlags = Qemu112CapabilityEngine.buildSafeOptimizationFlags(trimmedProbe, enableUsbRedir = true)
        assertFalse(safeFlags.contains("fua=on"))
        assertFalse(safeFlags.any { it.contains("virtio-sound") })
        assertFalse(safeFlags.any { it.contains("usb-redir") })

        assertEquals("seabios_legacy", Qemu112CapabilityEngine.resolveFirmwareRecommendation("i386", fullProbe))
        assertEquals("snapuefi_aa64", Qemu112CapabilityEngine.resolveFirmwareRecommendation("aarch64", fullProbe))
        assertEquals("snapuefi_x64", Qemu112CapabilityEngine.resolveFirmwareRecommendation("x86_64", fullProbe))
    }

    @Test
    fun `authentic Microsoft themes GTK3 menu spacing and GPU env summary are truthful`() {
        val cssWin10 = SnapOsThemeAndBrandingEngine.buildObsidianGtkCss(
            SnapOsThemeAndBrandingEngine.SnapOsThemeId.WINDOWS_10_FLUENT
        )
        val cssWin11 = SnapOsThemeAndBrandingEngine.buildObsidianGtkCss(
            SnapOsThemeAndBrandingEngine.SnapOsThemeId.WINDOWS_11_MICA
        )
        assertTrue(cssWin10.contains("menubar > menuitem"))
        assertTrue(cssWin10.contains("padding: 4px 10px"))
        assertTrue(cssWin10.contains("#0078D7"))
        assertTrue(cssWin11.contains("#60CDFF"))
        assertTrue(cssWin10 != cssWin11)

        val win10Tokens = themeTokensFor(OsVisualTheme.WINDOWS_10_FLUENT)
        assertEquals(2, win10Tokens.cardTopCornerRadius.value.toInt())

        val win95Reg = WineThemeRegistrySync.resolveHighContrastPalette(SnapVmWindowDecorator.WindowsEraTheme.WIN95_CLASSIC)
        assertEquals("0 128 128", win95Reg.desktopBackground)

        val tmpRoot = Files.createTempDirectory("snapvm_gpu_sum").toFile()
        try {
            val swSummary = SnapLinuxContainerEngine.summarizeGuestGpuEnv(
                env = mapOf("GALLIUM_DRIVER" to "llvmpipe", "LIBGL_ALWAYS_SOFTWARE" to "1"),
                distroRoot = tmpRoot,
                isAdrenoGpu = true
            )
            assertTrue(swSummary.contains("[SNAPVM-GPU]"))
            assertTrue(swSummary.contains("SW-LLVMPIPE"))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `v79 version metadata and GPLv2 non-affiliation legal notices are present`() {
        assertEquals(79, BuildConfig.VERSION_CODE)
        assertEquals("79.0.0", BuildConfig.VERSION_NAME)
        assertTrue(SnapLegalNotices.GPLV2_SOURCE_OFFER.contains("GPL-2.0"))
        assertTrue(SnapLegalNotices.TRADEMARK_NON_AFFILIATION_CLAUSE.contains("NOT affiliated"))
        assertTrue(SnapLegalNotices.UPSTREAM_LEDGER.any { it.project.contains("QEMU 11.2.0") })
        assertTrue(SnapLegalNotices.USER_RESPONSIBILITY_DISCLAIMER.contains("AS IS"))

        // Resolve repo root from module working directory (`app/`) or root
        val candidates = listOf(File(".."), File("."))
        val repoRoot = candidates.firstOrNull { File(it, "settings.gradle.kts").isFile }
        if (repoRoot != null) {
            assertTrue("THIRD_PARTY_NOTICES.md missing", File(repoRoot, "THIRD_PARTY_NOTICES.md").isFile)
            assertTrue("DISCLAIMER.md missing", File(repoRoot, "DISCLAIMER.md").isFile)
            assertTrue("GPLv2_SOURCE_OFFER.md missing", File(repoRoot, "GPLv2_SOURCE_OFFER.md").isFile)
            assertTrue("QEMU 11.2.0 workflow missing", File(repoRoot, ".github/workflows/build-qemu-11-2-android.yml").isFile)
            assertTrue("QEMU 11.2.0 patches missing", File(repoRoot, "qemu-patches/11.2.0/0001-android-16kb-page-align.patch").isFile)
        }
    }

    @Test
    fun `WineUserAccountManager sanitizes usernames, enforces passwordless UAC bypass, and builds reg import cleanly`() {
        assertEquals("SnapUser", WineUserAccountManager.sanitizeUsername("xuser"))
        assertEquals("SnapUser", WineUserAccountManager.sanitizeUsername("CON"))
        assertEquals("SnapUser", WineUserAccountManager.sanitizeUsername("   "))
        assertEquals("Bradley", WineUserAccountManager.suggestDefaultUsername("Lord Bradley Callison"))
        assertEquals("Alice_01", WineUserAccountManager.sanitizeUsername("Alice_01\\/?:"))

        val cfg = WineContainerConfig(
            containerId = 7,
            windowsUsername = "GamerAlex",
            passwordlessAccount = true,
            autoFillUsername = true
        )
        assertEquals("GamerAlex", cfg.windowsUsername)
        assertTrue(cfg.passwordlessAccount)
        assertTrue(cfg.autoFillUsername)
        val env = linkedMapOf<String, String>()
        val tmpPrefix = Files.createTempDirectory("snapvm_wine_acct").toFile()
        try {
            val account = WineUserAccountManager.resolveAccount(cfg)
            WineUserAccountManager.applyAccountEnv(env, account, tmpPrefix)
            assertEquals("GamerAlex", env["USERNAME"])
            assertEquals("GamerAlex", env["USER"])
            assertEquals("LOCALHOST", env["USERDOMAIN"])
            assertEquals("C:\\users\\GamerAlex", env["USERPROFILE"])
            assertEquals("\\users\\GamerAlex", env["HOMEPATH"])
            assertTrue(env["__COMPAT_LAYER"].orEmpty().contains("RunAsInvoker"))
            assertTrue(File(tmpPrefix, "drive_c/users/GamerAlex/Desktop").isDirectory)

            val regFile = WineUserAccountManager.writeLiveUacAndAccountRegFile(tmpPrefix, account)
            val regText = regFile.readText(Charsets.UTF_8)
            assertTrue(regText.contains("Windows Registry Editor Version 5.00"))
            assertTrue(regText.contains("\"EnableLUA\"=dword:00000000"))
            assertTrue(regText.contains("\"AutoAdminLogon\"=\"1\""))
            assertTrue(regText.contains("\"DefaultUserName\"=\"GamerAlex\""))
            assertTrue(regText.contains("\"__COMPAT_LAYER\"=\"RunAsInvoker\""))
            assertTrue(regText.contains("\r\n"))

            val importArgs = WineUserAccountManager.buildRegImportArgs(regFile)
            assertEquals("reg.exe", importArgs[0])
            assertEquals("import", importArgs[1])
            assertTrue(importArgs[2].startsWith("Z:\\"))

            // Password-protected account must not force AutoAdminLogon=1 or DefaultPassword=""
            val lockedReg = WineUserAccountManager.buildLiveUacAndAccountRegFileContent(
                WineUserAccount(username = "AdminBob", passwordless = false, autoFillUsername = true)
            )
            assertTrue(lockedReg.contains("\"AutoAdminLogon\"=\"0\""))
            assertFalse(lockedReg.contains("\"DefaultPassword\"=\"\""))
            assertFalse(lockedReg.contains("\"__COMPAT_LAYER\"=\"RunAsInvoker\""))

            // Healthy system.reg Winlogon upsert
            val sysReg = File(tmpPrefix, "system.reg")
            sysReg.writeText(
                "WINE REGISTRY Version 2\n#arch=win64\n\n" +
                    "[Software\\\\Classes] 12345\n" +
                    "\"Pad\"=\"" + "A".repeat(52000) + "\"\n\n" +
                    "[Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\Winlogon] 111\n" +
                    "\"DefaultUserName\"=\"xuser\"\n"
            )
            assertTrue(WineUserAccountManager.upsertWinlogonInSystemReg(tmpPrefix, account))
            val updatedSysReg = sysReg.readText(Charsets.UTF_8)
            assertTrue(updatedSysReg.contains("\"DefaultUserName\"=\"GamerAlex\""))
            assertTrue(updatedSysReg.contains("\"AutoAdminLogon\"=\"1\""))
            assertFalse(updatedSysReg.contains("\"DefaultUserName\"=\"xuser\""))
        } finally {
            tmpPrefix.deleteRecursively()
        }
    }

    @Test
    fun `Linux provisioning script recovers corrupted dpkg padding files and masks Thumbnailer1`() {
        val aptScript = com.ruralerides.snapvm.engine.SnapLinuxHardeningAndProvisionEngine.generateResilientDesktopInstallScript(
            distroId = "debian_13",
            pm = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.PackageManagerKind.APT,
            desktopProfile = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertTrue("Provisioning script must detect #padding corruption", aptScript.contains("#padding|newline in field name"))
        assertTrue("Provisioning script must clear /var/lib/dpkg/updates/*", aptScript.contains("rm -f /var/lib/dpkg/updates/*"))

        val sessionScript = com.ruralerides.snapvm.engine.SnapLinuxDesktopSessionManager.generateDesktopSessionScript(
            desktopProfile = com.ruralerides.snapvm.engine.SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20
        )
        assertTrue("Session script must mask system Thumbnailer1.service", sessionScript.contains("org.freedesktop.thumbnails.Thumbnailer1.service"))
        assertTrue("Session script must disable thunar thumbnailing", sessionScript.contains("THUMBNAIL_MODE_NEVER"))
    }

    @Test
    fun `WineNetworkBridgeManager fixes Steam online TLS, cert_pem, live DNS, and Wow6432Node WinHttp`() {
        val tmpRoot = Files.createTempDirectory("snapvm_steam_net").toFile()
        try {
            val filesDir = File(tmpRoot, "files").apply { mkdirs() }
            val prefixDir = File(tmpRoot, "prefix").apply { mkdirs() }
            File(filesDir, "resolv.conf").writeText(
                "# live android host dns\nnameserver 192.168.0.1\nnameserver 127.0.0.1\n",
                Charsets.UTF_8
            )
            val userReg = File(prefixDir, "user.reg")
            userReg.writeText(
                "WINE REGISTRY Version 2\n\n" +
                    "[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Internet Settings]\n" +
                    "\"GlobalUserOffline\"=dword:00000001\n" +
                    "\"ProxyEnable\"=dword:00000001\n" +
                    "\"AutoDetect\"=dword:00000001\n" +
                    "\"SecureProtocols\"=dword:00000a80\n",
                Charsets.UTF_8
            )
            val sysReg = File(prefixDir, "system.reg")
            sysReg.writeText(
                "WINE REGISTRY Version 2\n#arch=win64\n\n" +
                    "[Software\\\\Classes] 12345\n" +
                    "\"Pad\"=\"" + "B".repeat(52000) + "\"\n",
                Charsets.UTF_8
            )

            val env = linkedMapOf<String, String>()
            val diag = WineNetworkBridgeManager.applyNetworkEnvironment(
                filesDir = filesDir,
                envMap = env,
                context = null,
                prefixDir = prefixDir
            )
            assertTrue(diag.tlsCaOk)
            assertTrue(diag.certPemOk)
            assertTrue(File(filesDir, "bionic_arm64_sysroot/etc/ssl/cert.pem").isFile)
            assertEquals(diag.caBundleFile.absolutePath, env["X509_CERT_FILE"])
            assertEquals(diag.caBundleFile.absolutePath, env["SSL_CERT_FILE"])
            assertEquals("1", env["WININET_ONLINE"])
            assertEquals("1", env["WINHTTP_ONLINE"])
            assertTrue("Expected live router DNS 192.168.0.1 to be preserved", diag.dnsServers.contains("192.168.0.1"))
            assertFalse("Loopback DNS must be filtered out", diag.dnsServers.contains("127.0.0.1"))
            assertTrue(diag.logLine.contains("cert_pem=OK"))
            assertTrue(diag.logLine.contains("netprofm=PENDING(builtin)"))

            WineNetworkBridgeManager.configureInternetSettingsRegistry(prefixDir, filesDir = filesDir)
            val updatedUser = userReg.readText(Charsets.UTF_8)
            assertTrue(updatedUser.contains("\"GlobalUserOffline\"=dword:00000000"))
            assertTrue(updatedUser.contains("\"ProxyEnable\"=dword:00000000"))
            assertTrue(updatedUser.contains("\"AutoDetect\"=dword:00000000"))
            assertTrue(updatedUser.contains("\"EnableHttp1_1\"=dword:00000001"))
            assertTrue(updatedUser.contains("\"SecureProtocols\"=dword:00002a80"))

            val updatedSys = sysReg.readText(Charsets.UTF_8)
            assertTrue(updatedSys.contains("[Software\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Internet Settings\\\\WinHttp]"))
            assertTrue(updatedSys.contains("[Software\\\\Wow6432Node\\\\Microsoft\\\\Windows\\\\CurrentVersion\\\\Internet Settings\\\\WinHttp]"))
            assertTrue(updatedSys.contains("\"DefaultSecureProtocols\"=dword:00002a80"))
            assertTrue(updatedSys.contains("SCHANNEL\\\\Protocols\\\\TLS 1.2\\\\Client"))
            assertTrue(updatedSys.contains("SCHANNEL\\\\Protocols\\\\TLS 1.3\\\\Client"))
            assertTrue(updatedSys.contains("\"NameServer\"=\"192.168.0.1 1.1.1.1 8.8.8.8 9.9.9.9\""))

            val setupShim = WineAppCompatShims.applyShims(
                exeName = "E:\\SteamSetup.exe",
                prefixDir = prefixDir,
                existingArgs = emptyList(),
                caBundlePath = diag.caBundleFile.absolutePath
            )
            assertEquals("Steam Online Installer", setupShim.profileName)
            assertEquals("1", setupShim.extraEnv["WINHTTP_ONLINE"])
            assertEquals("1", setupShim.extraEnv["WININET_ONLINE"])
            assertEquals(diag.caBundleFile.absolutePath, setupShim.extraEnv["X509_CERT_FILE"])
            assertTrue(setupShim.extraEnv["WINEDLLOVERRIDES"].orEmpty().contains("netprofm"))
            assertTrue("NSIS SteamSetup must not receive CEF flags", setupShim.extraArgs.isEmpty())

            val clientShim = WineAppCompatShims.applyShims(
                exeName = "C:\\Program Files (x86)\\Steam\\steam.exe",
                prefixDir = prefixDir,
                existingArgs = emptyList(),
                caBundlePath = diag.caBundleFile.absolutePath
            )
            assertEquals("Steam CEF Client", clientShim.profileName)
            assertTrue(clientShim.extraArgs.contains("-tcp"))
            assertTrue(clientShim.extraArgs.contains("-no-cef-sandbox"))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `EngineModeRouter ensureWorkspaceDirectories provisions isolated QEMU Linux and Wine dirs`() {
        val tmpFiles = Files.createTempDirectory("snapvm_ws_dirs").toFile()
        try {
            val created = EngineModeRouter.ensureWorkspaceDirectories(tmpFiles)
            assertTrue(created.contains("vms"))
            assertTrue(created.contains("disks"))
            assertTrue(created.contains("firmware"))
            assertTrue(created.contains("snaplinux_containers"))
            assertTrue(created.contains("proot_tmp"))
            assertTrue(created.contains("SnapShared/SnapVM_Apps"))
            assertTrue(created.contains("wine_rootfs"))
            assertTrue(created.contains("wine_prefixes"))
            assertTrue(created.contains("mesa_shader_cache"))
            assertTrue(created.contains("box64_jit_cache"))
            assertTrue(created.contains("fex_disk_cache"))
            assertTrue(created.contains("tmp/.X11-unix"))
            created.forEach { rel ->
                assertTrue("Expected directory to exist: $rel", File(tmpFiles, rel).isDirectory)
            }
        } finally {
            tmpFiles.deleteRecursively()
        }
    }

    @Test
    fun `UniversalDeviceProfileEngine classifyGpuVendor covers Adreno Mali Valhall Xclipse and ANGLE AMD`() {
        assertEquals(
            UniversalDeviceProfiler.GpuVendorFamily.ADRENO_8XX,
            UniversalDeviceProfileEngine.classifyGpuVendor("Adreno (TM) 830", "Qualcomm")
        )
        assertEquals(
            UniversalDeviceProfiler.GpuVendorFamily.MALI_VALHALL_IMMORTALIS,
            UniversalDeviceProfileEngine.classifyGpuVendor("Mali-G720", "ARM")
        )
        assertEquals(
            UniversalDeviceProfiler.GpuVendorFamily.MALI_VALHALL_IMMORTALIS,
            UniversalDeviceProfileEngine.classifyGpuVendor("Valhall MC12", "ARM")
        )
        assertEquals(
            UniversalDeviceProfiler.GpuVendorFamily.SAMSUNG_XCLIPSE,
            UniversalDeviceProfileEngine.classifyGpuVendor("Samsung Xclipse 940", "Samsung")
        )
        assertEquals(
            UniversalDeviceProfiler.GpuVendorFamily.SAMSUNG_XCLIPSE,
            UniversalDeviceProfileEngine.classifyGpuVendor("ANGLE (AMD, Xclipse 920)", "Google")
        )
    }

    @Test
    fun `Linux hardening and helpers provision required config files dirs and tier2 packages`() {
        val tmpRoot = Files.createTempDirectory("snapvm_linux_opt").toFile()
        try {
            val filesDir = File(tmpRoot, "files").apply { mkdirs() }
            val distroRoot = File(tmpRoot, "rootfs").apply { mkdirs() }
            SnapLinuxContainerEngine.writeSharpnessAndIntegrationConfigs(
                filesDir = filesDir,
                distroRoot = distroRoot,
                desktopProfile = SnapLinuxContainerEngine.DesktopGuiProfile.XFCE_4_20,
                distroId = "ubuntu"
            )

            assertTrue(File(distroRoot, "tmp/.X11-unix").isDirectory)
            assertTrue(File(distroRoot, "etc/environment").isFile)
            assertTrue(File(distroRoot, "etc/protocols").isFile)
            assertTrue(File(distroRoot, "etc/services").isFile)
            assertTrue(File(distroRoot, "root/.config/user-dirs.dirs").isFile)
            assertTrue(File(distroRoot, "root/.config/gtk-3.0/settings.ini").isFile)

            val xsettingsFile = File(distroRoot, "root/.config/xfce4/xfconf/xfce-perchannel-xml/xsettings.xml")
            if (xsettingsFile.isFile) {
                assertTrue(xsettingsFile.readText().contains("DoubleClickDistance"))
            }

            listOf(
                "snap-appimage",
                "snap-info",
                "snap-gpu-test",
                "snap-fix-perms",
                "snap-clean",
                "snap-pkg-search",
                "snap-pkg-install"
            ).forEach { helper ->
                val f = File(distroRoot, "usr/local/bin/$helper")
                assertTrue("Expected helper script /usr/local/bin/$helper", f.isFile)
                assertTrue("Expected executable permission on $helper", f.canExecute())
            }

            val aptTier2 = SnapLinuxHardeningAndProvisionEngine.tier2OptionalPlumbingPackages(
                SnapLinuxContainerEngine.PackageManagerKind.APT
            )
            assertTrue(aptTier2.containsAll(listOf("xdg-user-dirs", "ripgrep", "jq", "pciutils", "mesa-vulkan-drivers")))
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `QemuCommandBuilder emits discard write-cache disable_s4 and PC boot splash options`() {
        val x86Vm = VirtualMachineEntity(
            id = 79,
            name = "Fast x86_64 PC",
            architecture = "x86_64",
            osFamily = "LINUX",
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "/tmp/fast_pc.qcow2",
            primaryImageName = "fast_pc.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
            storageController = "virtio-blk",
            diskCacheMode = "writeback",
            nativeSpeedMode = true,
            bootMenuEnabled = true,
            bootSplashImagePath = "/tmp/snap_boot_splash.bmp"
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = x86Vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/tmp/fast_pc.qcow2"
        )
        val joined = cmd.joinToString(" ")
        assertTrue("Expected ICH9-LPC.disable_s4=1: $joined", joined.contains("ICH9-LPC.disable_s4=1"))
        assertTrue("Expected discard=unmap: $joined", joined.contains("discard=unmap"))
        assertTrue("Expected detect-zeroes=unmap: $joined", joined.contains("detect-zeroes=unmap"))
        assertTrue("Expected write-cache=on on virtio-blk: $joined", joined.contains("write-cache=on"))
        assertTrue("Expected boot splash option: $joined", joined.contains("splash=/tmp/snap_boot_splash.bmp"))
    }

    @Test
    fun `XShmEngine releaseClientSegments frees disconnecting client only`() {
        val shm = XShmEngine(
            shmBaseDir = null,
            shmEventBase = 96,
            shmMajorOpcode = 130,
            blitPixelsToDrawable = { _, _, _, _, _, _ -> },
            resolveDrawableBitmap = { null },
            registerPixmap = { _, _, _, _, _ -> },
            sendShmCompletionEvent = { _, _ -> }
        )
        shm.attachMemoryBufferForTest(segId = 1001, buffer = ByteBuffer.allocate(256), ownerClientId = 11)
        shm.attachMemoryBufferForTest(segId = 1002, buffer = ByteBuffer.allocate(256), ownerClientId = 11)
        shm.attachMemoryBufferForTest(segId = 2001, buffer = ByteBuffer.allocate(256), ownerClientId = 22)
        assertEquals(3, shm.activeSegmentCount())

        val released = shm.releaseClientSegments(11)
        assertEquals(2, released)
        assertEquals(1, shm.activeSegmentCount())
        assertEquals(0, shm.releaseClientSegments(11))
        assertEquals(1, shm.releaseClientSegments(22))
        assertEquals(0, shm.activeSegmentCount())
    }

    @Test
    fun `Linux prepareGuestRuntimeBasics and clearStaleDesktopSessionCache remove stale locks`() {
        val distroRoot = Files.createTempDirectory("snapvm_linux_locks").toFile()
        try {
            File(distroRoot, "tmp/.ICE-unix").mkdirs()
            File(distroRoot, "tmp/.X11-unix").mkdirs()
            File(distroRoot, "run/dbus").mkdirs()
            File(distroRoot, "var/run/dbus").mkdirs()
            File(distroRoot, "root/.cache/sessions").mkdirs()

            val iceSock = File(distroRoot, "tmp/.ICE-unix/1234").apply { writeText("stale") }
            val dbusPid = File(distroRoot, "run/dbus/pid").apply { writeText("9999") }
            val dbusSock = File(distroRoot, "run/dbus/system_bus_socket").apply { writeText("stale") }
            val xAuthLock = File(distroRoot, "root/.Xauthority-l").apply { writeText("lock") }
            val xfceCache = File(distroRoot, "root/.cache/sessions/xfce4-session-stale").apply { writeText("bad") }

            SnapLinuxContainerEngine.prepareGuestRuntimeBasics(distroRoot, cleanStaleSessionLocks = true)
            assertFalse(iceSock.exists())
            assertFalse(dbusPid.exists())
            assertFalse(dbusSock.exists())
            assertFalse(xAuthLock.exists())

            File(distroRoot, "tmp/.ICE-unix/5678").writeText("stale2")
            val removedCount = SnapLinuxDesktopSessionManager.clearStaleDesktopSessionCache(distroRoot)
            assertTrue(removedCount >= 2)
            assertFalse(xfceCache.exists())
            assertFalse(File(distroRoot, "tmp/.ICE-unix/5678").exists())
        } finally {
            distroRoot.deleteRecursively()
        }
    }

    @Test
    fun `WineEngineFutureGuard restoreLatestHealthyRegBackup heals corrupted system reg`() {
        val prefixDir = Files.createTempDirectory("snapvm_wine_reg_heal").toFile()
        try {
            val sysReg = File(prefixDir, "system.reg")
            val healthyContent = buildString {
                appendLine("WINE REGISTRY Version 2")
                appendLine(";; All keys relative to \\\\Machine")
                appendLine("#arch=win64")
                while (length < WineEngineFutureGuard.MIN_HEALTHY_WIN64_SYSTEM_REG_BYTES + 256) {
                    appendLine("[Software\\\\SnapVM\\\\Entry] 1700000000")
                    appendLine("\"Healthy\"=\"true\"")
                }
            }
            sysReg.writeText(healthyContent)
            File(prefixDir, "user.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n")
            assertTrue(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))

            val backupDir = WineEngineFutureGuard.snapshotRegBackup(prefixDir)
            assertNotNull(backupDir)

            // Simulate truncated/corrupted system.reg from unexpected crash
            sysReg.writeText("CORRUPT_EMPTY")
            assertFalse(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))

            val healed = WineEngineFutureGuard.restoreLatestHealthyRegBackup(prefixDir)
            assertTrue(healed)
            assertTrue(WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir))
        } finally {
            prefixDir.deleteRecursively()
        }
    }

    @Test
    fun `UniversalDeviceProfileEngine classifies Android 9 through Android 17 OS generations`() {
        assertEquals(
            UniversalDeviceProfileEngine.AndroidOsGeneration.LEGACY_PRE_PIE,
            UniversalDeviceProfileEngine.classifyAndroidOsGeneration(26)
        )
        assertEquals(
            UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_9_PIE,
            UniversalDeviceProfileEngine.classifyAndroidOsGeneration(28)
        )
        assertEquals(
            UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_10_11,
            UniversalDeviceProfileEngine.classifyAndroidOsGeneration(29)
        )
        assertEquals(
            UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_10_11,
            UniversalDeviceProfileEngine.classifyAndroidOsGeneration(30)
        )
        assertEquals(
            UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_12_13,
            UniversalDeviceProfileEngine.classifyAndroidOsGeneration(31)
        )
        assertEquals(
            UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_12_13,
            UniversalDeviceProfileEngine.classifyAndroidOsGeneration(33)
        )
        assertEquals(
            UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_14_15,
            UniversalDeviceProfileEngine.classifyAndroidOsGeneration(34)
        )
        assertEquals(
            UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_14_15,
            UniversalDeviceProfileEngine.classifyAndroidOsGeneration(35)
        )
        assertEquals(
            UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_16_17_LATEST,
            UniversalDeviceProfileEngine.classifyAndroidOsGeneration(36)
        )
        assertEquals(
            UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_16_17_LATEST,
            UniversalDeviceProfileEngine.classifyAndroidOsGeneration(37)
        )

        val pieReport = UniversalDeviceProfileEngine.evaluate(
            supportedAbis = listOf("arm64-v8a"),
            apiLevel = 28,
            totalRamMb = 4096L,
            gpuRendererRaw = "Adreno (TM) 630",
            kgslReadable = true
        )
        assertEquals(UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_9_PIE, pieReport.androidGeneration)
        assertTrue(pieReport.toDiagnosticLogLine().contains("osBand=android_9_pie"))
        assertTrue(pieReport.hardwareSummaryLine.contains("Android 9 (API 28)"))

        val latestReport = UniversalDeviceProfileEngine.evaluate(
            supportedAbis = listOf("arm64-v8a"),
            apiLevel = 37,
            totalRamMb = 16384L,
            gpuRendererRaw = "Adreno (TM) 830",
            kgslReadable = true,
            avfTier0Available = true
        )
        assertEquals(UniversalDeviceProfileEngine.AndroidOsGeneration.ANDROID_16_17_LATEST, latestReport.androidGeneration)
        assertTrue(latestReport.toDiagnosticLogLine().contains("osBand=android_16_17"))
        assertTrue(latestReport.hardwareSummaryLine.contains("Android 16–17+"))
    }

    @Test
    fun `SnapResourceFocusEngine evaluateCapabilities gates APIs cleanly from Android 9 to 17`() {
        val api28 = SnapResourceFocusEngine.evaluateCapabilities(28)
        assertTrue(api28.supportsSustainedPerformanceApi)
        assertTrue(api28.supportsDisplayCutoutApi)
        assertFalse(api28.supportsThermalStatusApi)
        assertFalse(api28.supportsAdpfHintApi)
        assertFalse(api28.supportsGameStateApi)
        assertFalse(api28.supportsArrSyncApi)
        assertFalse(api28.supportsLiveUpdatesApi)

        val api33 = SnapResourceFocusEngine.evaluateCapabilities(33)
        assertTrue(api33.supportsThermalStatusApi)
        assertTrue(api33.supportsThermalHeadroomApi)
        assertTrue(api33.supportsAdpfHintApi)
        assertTrue(api33.supportsGameStateApi)
        assertFalse(api33.supportsArrSyncApi)
        assertFalse(api33.supportsLiveUpdatesApi)

        val api35 = SnapResourceFocusEngine.evaluateCapabilities(35)
        assertTrue(api35.supportsArrSyncApi)
        assertFalse(api35.supportsLiveUpdatesApi)

        val api37 = SnapResourceFocusEngine.evaluateCapabilities(37)
        assertTrue(api37.supportsArrSyncApi)
        assertTrue(api37.supportsLiveUpdatesApi)
    }
}
