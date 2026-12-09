package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.engine.ProcTelemetryReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("SnapVM Studio", appName)
    }

    @Test
    fun `telemetry reader returns zero when no qemu process is running`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val reader = ProcTelemetryReader(context)
        val snapshot = reader.sampleProcessTelemetry(pid = null, allocatedCores = 4, previousHistory = null)

        assertFalse(snapshot.isRunning)
        assertEquals(0f, snapshot.cpuPercent, 0.001f)
        assertEquals(0, snapshot.ramRssMb)
        assertEquals(0, snapshot.threadCount)
    }

    @Test
    fun `snapvm package zip export and import preserves config and vars fd nvram`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = com.ruralerides.snapvm.data.VirtualMachineEntity(
            name = "Windows 11 ARM64 Turbo",
            osFamily = "Windows",
            engineType = com.ruralerides.snapvm.engine.VirtualizationEngineType.QEMU,
            architecture = com.ruralerides.snapvm.engine.QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 6,
            ramLimitMb = 4096,
            primaryImageUri = "/sdcard/win11.qcow2",
            primaryImageName = "win11.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 20_000_000_000L,
            tcgTbSizeMb = 512,
            cpuExtraFlags = "pmu=off,pauth-impdef=on",
            audioDevice = "ich9-intel-hda",
            audioBackend = "spice"
        )
        val fakeNvram = java.io.File(context.cacheDir, "vm_1_aarch64_vars.fd").apply {
            writeBytes(byteArrayOf(0x55, 0xAA.toByte(), 0x12, 0x34, 0x56, 0x78))
        }
        val restoredNvram = java.io.File(context.cacheDir, "restored_vars.fd")
        try {
            val zipOut = java.io.ByteArrayOutputStream()
            val includedNvram = com.ruralerides.snapvm.engine.SnapVmPackageManager.writeSnapVmZip(zipOut, vm, fakeNvram)
            org.junit.Assert.assertTrue(includedNvram)

            val imported = com.ruralerides.snapvm.engine.SnapVmPackageManager.readSnapVmZip(
                java.io.ByteArrayInputStream(zipOut.toByteArray()),
                restoredNvram
            )
            org.junit.Assert.assertTrue(imported.success)
            assertEquals(vm.name, imported.vm?.name)
            assertEquals(6, imported.vm?.cpuCores)
            assertEquals(512, imported.vm?.tcgTbSizeMb)
            assertEquals("spice", imported.vm?.audioBackend)
            org.junit.Assert.assertTrue(imported.restoredNvramTempFile?.exists() == true)
            assertEquals(6L, imported.restoredNvramTempFile?.length())
        } finally {
            fakeNvram.delete()
            restoredNvram.delete()
        }
    }

    @Test
    fun `qmp live inspector json parsers extract status version kvm balloon and block devices`() {
        val statusPair = com.ruralerides.snapvm.engine.QmpClient.parseStatusJson(
            """{"return":{"running":true,"singlestep":false,"status":"running"}}"""
        )
        assertEquals(true to "running", statusPair)

        val version = com.ruralerides.snapvm.engine.QmpClient.parseVersionJson(
            """{"return":{"qemu":{"micro":4,"minor":1,"major":11},"package":"termux-11.1.4"}}"""
        )
        assertEquals("11.1.4 (termux-11.1.4)", version)

        val kvm = com.ruralerides.snapvm.engine.QmpClient.parseKvmJson(
            """{"return":{"enabled":false,"present":true}}"""
        )
        assertEquals(false to true, kvm)

        val balloonMb = com.ruralerides.snapvm.engine.QmpClient.parseBalloonMbJson(
            """{"return":{"actual":2147483648}}"""
        )
        assertEquals(2048, balloonMb)

        val blocks = com.ruralerides.snapvm.engine.QmpClient.parseBlockJson(
            """{"return":[{"device":"virtio0","removable":false,"tray_open":false,"inserted":{"file":"/sdcard/win11.qcow2","ro":false}},{"device":"cd0","removable":true,"tray_open":true}]}"""
        )
        assertEquals(2, blocks.size)
        assertEquals("virtio0", blocks[0].device)
        assertEquals("/sdcard/win11.qcow2", blocks[0].insertedFile)
        assertFalse(blocks[0].readOnly)
        assertEquals("cd0", blocks[1].device)
        org.junit.Assert.assertTrue(blocks[1].trayOpen)
    }

    @Test
    fun `gamepad overlay layout json and multi-vm cloud config backup round-trip preserve v2 fields`() {
        val gpCfg = com.ruralerides.snapvm.engine.GamepadOverlayConfig(
            opacity = 0.85f,
            dpadAsWasd = false,
            dpadXFraction = 0.22f
        )
        val gpRoundTrip = com.ruralerides.snapvm.engine.GamepadOverlayConfig.fromJson(gpCfg.toJson())
        assertEquals(0.85f, gpRoundTrip.opacity, 0.01f)
        assertFalse(gpRoundTrip.dpadAsWasd)
        assertEquals(0.22f, gpRoundTrip.dpadXFraction, 0.01f)

        val vm = com.ruralerides.snapvm.data.VirtualMachineEntity(
            name = "Backup Test VM",
            osFamily = "Linux",
            engineType = com.ruralerides.snapvm.engine.VirtualizationEngineType.QEMU,
            architecture = com.ruralerides.snapvm.engine.QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 2048,
            primaryImageUri = "/tmp/a.qcow2",
            primaryImageName = "a.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 1024L,
            vmFolderTag = "Work",
            biometricLocked = true,
            adBlockDnsEnabled = true,
            networkProfile = "AIR_GAPPED"
        )
        val backupJson = com.ruralerides.snapvm.engine.SnapVmPackageManager.exportAllVmsConfigBackupJson(listOf(vm))
        val parsed = com.ruralerides.snapvm.engine.SnapVmPackageManager.importAllVmsConfigBackupJson(backupJson)
        assertEquals(1, parsed.size)
        assertEquals("Backup Test VM", parsed[0].name)
        assertEquals("Work", parsed[0].vmFolderTag)
        org.junit.Assert.assertTrue(parsed[0].biometricLocked)
        org.junit.Assert.assertTrue(parsed[0].adBlockDnsEnabled)
        assertEquals("AIR_GAPPED", parsed[0].networkProfile)
    }

    @Test
    fun `wireless adb bridge remembers pairing code endpoints and paired snapvm device state`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.ruralerides.snapvm.engine.SnapVmAdbBridge.clearSavedPairingRecord(context)

        val initial = com.ruralerides.snapvm.engine.SnapVmAdbBridge.getSavedPairingRecord(context)
        assertFalse(initial.isPaired)
        assertEquals("", initial.lastPairingCode)
        assertEquals("SnapVM@localhost", initial.pairedDeviceLabel)

        val saved = com.ruralerides.snapvm.engine.SnapVmAdbBridge.savePairingDetails(
            context = context,
            pairingCode = "064-099",
            pairEndpoint = "192.168.0.22:37677",
            connectEndpoint = "192.168.0.22:43169",
            markPaired = true
        )
        org.junit.Assert.assertTrue(saved.isPaired)
        assertEquals("064099", saved.lastPairingCode)
        assertEquals("192.168.0.22:37677", saved.lastPairEndpoint)
        assertEquals("192.168.0.22:43169", saved.lastConnectEndpoint)
        assertEquals("SnapVM@localhost", saved.pairedDeviceLabel)
        org.junit.Assert.assertTrue(saved.pairedAtMillis > 0L)

        // Updating only connect endpoint must preserve remembered pairing code & paired flag
        val updated = com.ruralerides.snapvm.engine.SnapVmAdbBridge.savePairingDetails(
            context = context,
            connectEndpoint = "192.168.0.22:44001"
        )
        org.junit.Assert.assertTrue(updated.isPaired)
        assertEquals("064099", updated.lastPairingCode)
        assertEquals("192.168.0.22:37677", updated.lastPairEndpoint)
        assertEquals("192.168.0.22:44001", updated.lastConnectEndpoint)

        // Clearing resets saved prefs cleanly
        com.ruralerides.snapvm.engine.SnapVmAdbBridge.clearSavedPairingRecord(context)
        val cleared = com.ruralerides.snapvm.engine.SnapVmAdbBridge.getSavedPairingRecord(context)
        assertFalse(cleared.isPaired)
        assertEquals("", cleared.lastPairingCode)
        assertEquals("", cleared.lastPairEndpoint)
        assertEquals("", cleared.lastConnectEndpoint)
    }

    @Test
    fun `disk manager lists imported vectras cvbi disks and resolves img vs raw conversion outputs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val parser = com.ruralerides.snapvm.engine.DiskImageParser(context)
        val creator = com.ruralerides.snapvm.engine.QemuDiskCreator(context, parser)
        val cvbiFolder = java.io.File(creator.getCvbiImportsDirectory(), "win10_test_12345").apply { mkdirs() }
        val qcow2Disk = java.io.File(cvbiFolder, "vectras_win10.qcow2").apply { writeBytes(ByteArray(128)) }
        val imgDisk = java.io.File(cvbiFolder, "vectras_efi.img").apply { writeBytes(ByteArray(128)) }
        val metadataJson = java.io.File(cvbiFolder, "rom-data.json").apply { writeText("""{"title":"Win10"}""") }
        try {
            val discovered = creator.listCreatedDisks()
            val discoveredPaths = discovered.map { it.uriOrPath }.toSet()
            org.junit.Assert.assertTrue("Expected .cvbi .qcow2 disk to appear in Disk Manager", qcow2Disk.absolutePath in discoveredPaths)
            org.junit.Assert.assertTrue("Expected .cvbi .img disk to appear in Disk Manager", imgDisk.absolutePath in discoveredPaths)
            assertFalse("Non-disk rom-data.json must not appear as a disk image", metadataJson.absolutePath in discoveredPaths)

            val resolvedImg = creator.resolveConvertedDiskFile(qcow2Disk.absolutePath, "img")
            val resolvedRaw = creator.resolveConvertedDiskFile(qcow2Disk.absolutePath, "raw")
            assertEquals("vectras_win10_converted.img", resolvedImg.name)
            assertEquals("vectras_win10_converted.raw", resolvedRaw.name)
            assertEquals(cvbiFolder.absolutePath, resolvedImg.parentFile?.absolutePath)

            org.junit.Assert.assertTrue(creator.deleteLocalDisk(imgDisk.absolutePath))
            assertFalse(imgDisk.exists())
        } finally {
            cvbiFolder.deleteRecursively()
        }
    }

    @Test
    fun `UtmUpstreamReleaseFetcher parses GitHub release payloads for UTM and virtio-gpu-wddm-dod`() {
        val sampleUtmJson = """
            {
              "tag_name": "v4.7.1",
              "name": "UTM v4.7.1",
              "html_url": "https://github.com/utmapp/UTM/releases/tag/v4.7.1",
              "published_at": "2026-03-01T12:00:00Z",
              "body": "Latest upstream QEMU 9.2 + SPICE/VirtIO fixes.",
              "assets": [
                {"name": "UTM.dmg", "browser_download_url": "https://github.com/utmapp/UTM/releases/download/v4.7.1/UTM.dmg"}
              ]
            }
        """.trimIndent()
        val sampleVirtioWddmJson = """
            {
              "tag_name": "v0.1.3",
              "assets": [
                {"name": "virtio-gpu-wddm-dod-v0.1.3.zip", "browser_download_url": "https://github.com/utmapp/virtio-gpu-wddm-dod/releases/download/v0.1.3/virtio-gpu-wddm-dod-v0.1.3.zip"}
              ]
            }
        """.trimIndent()
        val status = com.ruralerides.snapvm.engine.UtmUpstreamReleaseFetcher.parseReleaseJson(
            sampleUtmJson,
            sampleVirtioWddmJson,
            1700000000000L
        )
        assertEquals("v4.7.1", status.latestVersionTag)
        assertEquals("UTM.dmg", status.dmgOrZipAssetName)
        assertEquals("v0.1.3", status.virtioWddmLatestTag)
        org.junit.Assert.assertTrue(status.statusMessage.contains("v4.7.1"))
    }

    @Test
    fun `WineContainerConfigStore persists container json writes dxvk conf and Direct3D GPU spoof reg`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preset = com.ruralerides.snapvm.engine.WineContainerConfig.presetFor(
            containerId = 42,
            name = "Winlator Gaming Test",
            envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING
        ).copy(
            dxWrapper = com.ruralerides.snapvm.engine.WineDxWrapperOption.VKD3D_PROTON,
            box64Preset = com.ruralerides.snapvm.engine.WinlatorBox64Preset.UNITY,
            gpuSpoofCardId = "RTX_4060",
            videoMemorySizeMb = 8192,
            showFpsOverlay = true,
            customEnvVars = linkedMapOf("DXVK_FRAME_RATE" to "60", "CUSTOM_TEST_KEY" to "1")
        )

        val roundTrip = com.ruralerides.snapvm.engine.WineContainerConfigStore.fromJson(preset.toJson(), 42)
        assertEquals(preset.name, roundTrip.name)
        assertEquals(com.ruralerides.snapvm.engine.WineDxWrapperOption.VKD3D_PROTON, roundTrip.dxWrapper)
        assertEquals(com.ruralerides.snapvm.engine.WinlatorBox64Preset.UNITY, roundTrip.box64Preset)
        assertEquals("RTX_4060", roundTrip.gpuSpoofCardId)
        assertEquals(8192, roundTrip.videoMemorySizeMb)
        assertEquals("60", roundTrip.customEnvVars["DXVK_FRAME_RATE"])

        val prefixDir = java.io.File(context.filesDir, "wine_prefix_vm_42_test")
        try {
            com.ruralerides.snapvm.engine.WineContainerConfigStore.applyConfigToPrefix(
                filesDir = context.filesDir,
                prefixDir = prefixDir,
                config = roundTrip
            )
            val dxvkConf = java.io.File(prefixDir, "dxvk.conf").readText()
            org.junit.Assert.assertTrue(dxvkConf.contains("dxgi.maxDeviceMemory = 8192"))
            org.junit.Assert.assertTrue(dxvkConf.contains("dxgi.maxFrameRate = 60"))

            val regText = java.io.File(prefixDir, "snapvm_wine_env.reg").readText()
            org.junit.Assert.assertTrue(regText.contains("NVIDIA GeForce RTX 4060"))
            org.junit.Assert.assertTrue(regText.contains("000010de"))
            org.junit.Assert.assertTrue(regText.contains("00002882"))
            org.junit.Assert.assertTrue(
                com.ruralerides.snapvm.engine.WineContainerConfigStore.configFile(context.filesDir, 42).exists()
            )
        } finally {
            prefixDir.deleteRecursively()
        }
    }

    @Test
    fun `Wine prefix repair generates branded Bradley Callison BMP wallpaper Steam registry fixes and desktop tools`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bmpBytes = com.ruralerides.snapvm.engine.MicrodroidEl2RootfsBridge.generateBrandedWineWallpaperBmp(
            context = context,
            width = 1280,
            height = 720
        )
        // Valid 24-bit uncompressed Windows BMP header ("BM")
        org.junit.Assert.assertTrue("Wallpaper BMP must be non-trivial", bmpBytes.size > 54)
        assertEquals('B'.code.toByte(), bmpBytes[0])
        assertEquals('M'.code.toByte(), bmpBytes[1])

        val vm = com.ruralerides.snapvm.data.VirtualMachineEntity(
            id = 99,
            name = "Steam Gaming Container",
            osFamily = "Windows",
            engineType = com.ruralerides.snapvm.engine.VirtualizationEngineType.FEX_WINE_DXVK,
            architecture = com.ruralerides.snapvm.engine.QemuCommandBuilder.ARCH_AARCH64,
            cpuCores = 4,
            ramLimitMb = 4096,
            primaryImageUri = "",
            primaryImageName = "Wine 9.0 Environment",
            primaryImageFormat = "ROOTFS",
            primaryImageSizeBytes = 0L,
            wineEnvironmentType = "GAMING"
        )
        val gamingCfg = com.ruralerides.snapvm.engine.WineContainerConfig.presetFor(
            containerId = 99,
            name = vm.name,
            envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING
        )
        val prefixDir = java.io.File(context.filesDir, "wine_prefix_vm_99_repair_test").apply { mkdirs() }
        val staleLock = java.io.File(prefixDir, "stale.lock").apply { writeText("orphaned") }
        try {
            val report = com.ruralerides.snapvm.engine.WineContainerConfigStore.repairAndOptimizeWinePrefix(
                filesDir = context.filesDir,
                vm = vm,
                prefixDir = prefixDir,
                config = gamingCfg,
                context = context
            )
            assertEquals(1, report.staleLocksRemoved)
            assertFalse(staleLock.exists())
            org.junit.Assert.assertTrue(report.wallpaperBytes > 54L)
            org.junit.Assert.assertTrue(report.desktopLaunchersWritten >= 3)

            val regText = java.io.File(prefixDir, "snapvm_wine_env.reg").readText()
            org.junit.Assert.assertTrue(regText.contains("Valve\\Steam"))
            org.junit.Assert.assertTrue(regText.contains("GPUAccelWebViewsV3"))
            org.junit.Assert.assertTrue(regText.contains("TLS 1.2"))

            val desktopDir = java.io.File(prefixDir, "drive_c/users/root/Desktop")
            org.junit.Assert.assertTrue(java.io.File(desktopDir, "Launch_Steam_Fixed.bat").exists())
            org.junit.Assert.assertTrue(java.io.File(desktopDir, "Start_Wine_Explorer.bat").exists())
            org.junit.Assert.assertTrue(java.io.File(desktopDir, "Run_Task_Manager.bat").exists())
            org.junit.Assert.assertTrue(java.io.File(prefixDir, "drive_c/windows/web/wallpaper/snapvm_cyber_wallpaper.bmp").exists())
        } finally {
            prefixDir.deleteRecursively()
        }
    }

    @Test
    fun `WineContainerConfigStore auto-sets branded wallpaper theme controller profile productivity tools and ultrawide config into live user reg`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cfg = com.ruralerides.snapvm.engine.WineContainerConfig.presetFor(
            containerId = 777,
            name = "Ultrawide DualSense Pro",
            envType = com.ruralerides.snapvm.engine.SnapVmUserspaceContainerTuner.WineEnvironmentType.GAMING
        ).copy(
            screenSize = "3440x1440",
            wineDesktopTheme = "SNAPVM_EMERALD_PRO",
            gameControllerProfile = com.ruralerides.snapvm.engine.WineGameControllerProfile.PLAYSTATION_DUALSENSE,
            controllerDeadzonePercent = 10,
            controllerRumbleEnabled = true,
            autoShowTouchGamepadOverlay = true,
            fpsLimit = 90,
            clipboardSyncEnabled = true,
            virtualPdfPrinterEnabled = true,
            autoMountAndroidStorage = true,
            clearTypeSubpixelEnabled = true,
            windowManagerMode = com.ruralerides.snapvm.engine.WineWindowManagerMode.SEAMLESS_WINDOWS
        )

        val roundTrip = com.ruralerides.snapvm.engine.WineContainerConfigStore.fromJson(cfg.toJson(), 777)
        assertEquals("3440x1440", roundTrip.screenSize)
        assertEquals("SNAPVM_EMERALD_PRO", roundTrip.wineDesktopTheme)
        assertEquals(com.ruralerides.snapvm.engine.WineGameControllerProfile.PLAYSTATION_DUALSENSE, roundTrip.gameControllerProfile)
        assertEquals(10, roundTrip.controllerDeadzonePercent)
        assertEquals(90, roundTrip.fpsLimit)
        assertEquals(com.ruralerides.snapvm.engine.WineWindowManagerMode.SEAMLESS_WINDOWS, roundTrip.windowManagerMode)
        org.junit.Assert.assertTrue(roundTrip.virtualPdfPrinterEnabled)
        org.junit.Assert.assertTrue(roundTrip.clipboardSyncEnabled)
        org.junit.Assert.assertTrue(roundTrip.clearTypeSubpixelEnabled)

        val prefixDir = java.io.File(context.filesDir, "wine_prefix_vm_777_autoreg_test")
        try {
            com.ruralerides.snapvm.engine.WineContainerConfigStore.applyConfigToPrefix(
                filesDir = context.filesDir,
                prefixDir = prefixDir,
                config = roundTrip,
                context = context
            )
            // Verify live user.reg was auto-generated with wallpaper, emerald theme, DualSense VID:PID, PDF printer, ClearType, and Steam keys
            val userReg = java.io.File(prefixDir, "user.reg").readText()
            org.junit.Assert.assertTrue(userReg.contains("snapvm_cyber_wallpaper.bmp"))
            org.junit.Assert.assertTrue(userReg.contains("AppsUseLightTheme"))
            org.junit.Assert.assertTrue(userReg.contains("\"ActiveTitle\"=\"13 148 136\""))
            org.junit.Assert.assertTrue(userReg.contains("054c"))
            org.junit.Assert.assertTrue(userReg.contains("0ce6"))
            org.junit.Assert.assertTrue(userReg.contains("SnapVM PDF Printer"))
            org.junit.Assert.assertTrue(userReg.contains("FontSmoothing"))
            org.junit.Assert.assertTrue(userReg.contains("Valve\\\\Steam") || userReg.contains("Valve\\Steam"))

            // Verify PDF printer spooler folder & dxvk frame limit were written automatically
            org.junit.Assert.assertTrue(java.io.File(prefixDir, "drive_c/users/root/Documents/Printed_PDFs").isDirectory)
            org.junit.Assert.assertTrue(java.io.File(prefixDir, "drive_c/windows/web/wallpaper/snapvm_cyber_wallpaper.bmp").exists())
            val dxvkConf = java.io.File(prefixDir, "dxvk.conf").readText()
            org.junit.Assert.assertTrue(dxvkConf.contains("dxgi.maxFrameRate = 90"))
        } finally {
            prefixDir.deleteRecursively()
        }
    }

    @Test
    fun `WinlatorSysrootProvisioner precreates wineserver socket dir and FexWineDxvkGamingEngine propagates QEMU_LD_PREFIX`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempRoot = kotlin.io.path.createTempDirectory("snapvm_wine_launch_test").toFile()
        val nativeLibDir = java.io.File(tempRoot, "native_libs").apply { mkdirs() }
        val sysroot = java.io.File(context.filesDir, "winlator_sysroot_amd64").apply { mkdirs() }
        val wineRootfsBase = java.io.File(context.filesDir, "wine_rootfs").apply { mkdirs() }
        val wineRootfs = java.io.File(wineRootfsBase, "wine-10.0-amd64").apply { mkdirs() }
        val prefixDir = java.io.File(context.filesDir, "wine_prefix_vm_888").apply { mkdirs() }
        try {
            val elfStub = ByteArray(8192).also {
                it[0] = 0x7F
                it[1] = 'E'.code.toByte()
                it[2] = 'L'.code.toByte()
                it[3] = 'F'.code.toByte()
            }
            // Minimal valid ELF binaries for translator, ld-linux loader, wine64, wineserver
            java.io.File(nativeLibDir, "libqemu-x86_64.so").writeBytes(elfStub)
            java.io.File(sysroot, "usr/lib/x86_64-linux-gnu").mkdirs()
            java.io.File(sysroot, "usr/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2").writeBytes(elfStub)
            java.io.File(wineRootfs, "bin").mkdirs()
            java.io.File(wineRootfs, "bin/wine64").writeBytes(elfStub)
            val fakeWsBytes = elfStub + "\u0000/tmp/.wine-%u/server-%llx-%llx\u0000".toByteArray(Charsets.US_ASCII)
            val wineServerFile = java.io.File(wineRootfs, "bin/wineserver").apply { writeBytes(fakeWsBytes) }
            org.junit.Assert.assertTrue(
                com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.ensureWineServerRelativeTmpPath(wineServerFile)
            )
            val patchedWsBytes = wineServerFile.readBytes()
            assertEquals(fakeWsBytes.size, patchedWsBytes.size)
            org.junit.Assert.assertTrue(
                patchedWsBytes.toString(Charsets.US_ASCII).contains("tmp//.wine-%u/server-%llx-%llx")
            )
            assertFalse(patchedWsBytes.toString(Charsets.US_ASCII).contains("/tmp/.wine-"))

            val expectedDirName = com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.computeWineServerDirName(prefixDir)
            org.junit.Assert.assertNotNull(expectedDirName)
            org.junit.Assert.assertTrue(expectedDirName!!.startsWith("server-"))

            val precreated = com.ruralerides.snapvm.engine.WinlatorSysrootProvisioner.ensureQuickSysrootLoaderAndTmp(sysroot, prefixDir)
            org.junit.Assert.assertNotNull(precreated)
            assertEquals(expectedDirName, precreated!!.name)
            org.junit.Assert.assertTrue(precreated.isDirectory)
            org.junit.Assert.assertTrue(java.io.File(sysroot, "etc/passwd").exists())
            org.junit.Assert.assertTrue(java.io.File(sysroot, "etc/group").exists())

            val vm = com.ruralerides.snapvm.data.VirtualMachineEntity(
                id = 888,
                name = "Wine Test Container",
                osFamily = "Windows",
                engineType = com.ruralerides.snapvm.engine.VirtualizationEngineType.FEX_WINE_DXVK,
                architecture = com.ruralerides.snapvm.engine.QemuCommandBuilder.ARCH_X86_64,
                cpuCores = 4,
                ramLimitMb = 4096,
                primaryImageUri = wineRootfs.absolutePath,
                primaryImageName = "wine-10.0-amd64",
                primaryImageFormat = "ROOTFS",
                primaryImageSizeBytes = 0L,
                wineEnvironmentType = "GAMING"
            )
            val engine = com.ruralerides.snapvm.engine.FexWineDxvkGamingEngine()
            val plan = engine.prepareLaunchPlan(
                context = context,
                vm = vm,
                nativeLibraryDir = nativeLibDir.absolutePath,
                kvmAccessible = false,
                primaryImagePath = wineRootfs.absolutePath,
                driverIsoPath = null,
                uefiBiosPath = null,
                qmpSocketPath = null,
                sharedFolderHostPath = null,
                kernelPath = null,
                initrdPath = null,
                dtbPath = null,
                guestAgentSocketPath = null,
                audioStreamWavPath = null,
                qemuCapabilities = com.ruralerides.snapvm.engine.QemuCapabilities(),
                vncUnixSocketPath = null,
                loadVmTag = null,
                sandboxSnapshotMode = false,
                luksPassphrase = null,
                lanVncBindAll = false
            )
            org.junit.Assert.assertTrue(plan.binaryPath.endsWith("libqemu-x86_64.so"))
            org.junit.Assert.assertTrue(plan.commandArgs.contains("QEMU_LD_PREFIX=${sysroot.absolutePath}"))
            org.junit.Assert.assertTrue(plan.commandArgs.any { it.startsWith("WINESERVER=") && it.endsWith("bin/wineserver") })
            val ldArg = plan.commandArgs.firstOrNull { it.startsWith("LD_LIBRARY_PATH=") } ?: ""
            org.junit.Assert.assertTrue("Guest LD_LIBRARY_PATH must include nativeLibraryDir for child execve", ldArg.contains(nativeLibDir.absolutePath))
            assertEquals(sysroot.absolutePath, plan.environmentVars["QEMU_LD_PREFIX"])
            assertEquals(precreated.absolutePath, plan.environmentVars["WINLATOR_SERVER_DIR"])
        } finally {
            tempRoot.deleteRecursively()
            sysroot.deleteRecursively()
            wineRootfsBase.deleteRecursively()
            prefixDir.deleteRecursively()
        }
    }
}




