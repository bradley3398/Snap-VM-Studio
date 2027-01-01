package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.EngineModeRouter
import com.ruralerides.snapvm.engine.ProcTelemetryReader
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuFirmwareManager
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.SnapRealFirmwareEngine
import com.ruralerides.snapvm.engine.ThermalThrottleGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class LastMileWiringAuditTest {

    private fun repoRoot(): File =
        generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, ".github/workflows/build.yml").exists() }

    @Test
    fun `option 1 dxvk state cache persists under filesDir and removes dead DXVK_ASYNC`() {
        val tempRoot = Files.createTempDirectory("snapvm_opt1_dxvk").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val sessionDir = File(filesDir, "vms/vm_15").apply { mkdirs() }
            val nativeLibDir = File(tempRoot, "lib64").apply { mkdirs() }

            val createdDirs = EngineModeRouter.ensureWorkspaceDirectories(filesDir)
            assertTrue("ensureWorkspaceDirectories must create dxvk_state_cache", createdDirs.contains("dxvk_state_cache"))
            assertTrue(File(filesDir, "dxvk_state_cache").isDirectory)

            val attempt = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeLibDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                extraEnv = mapOf("DXVK_ASYNC" to "1")
            )
            assertEquals("1", attempt.cleanEnv["DXVK_STATE_CACHE"])
            assertNull("Dead DXVK_ASYNC must be removed for bundled libdxvk_*.so", attempt.cleanEnv["DXVK_ASYNC"])
            val expectedPath = File(filesDir, "dxvk_state_cache").absolutePath
            assertEquals(expectedPath, attempt.cleanEnv["DXVK_STATE_CACHE_PATH"])
            assertTrue(File(expectedPath).isDirectory && File(expectedPath).canWrite())
            assertTrue(
                "Launch diagnostic summary must log resolved DXVK_STATE_CACHE_PATH",
                attempt.diagnosticSummary.contains("DXVK_STATE_CACHE_PATH=$expectedPath")
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `option 2 separates 82C SoC default (55-85C range) from 45C warn 48C protect 46C release battery guard`() {
        assertEquals(82f, ThermalThrottleGovernor.DEFAULT_THRESHOLD_C, 0.01f)
        assertEquals(55f, ThermalThrottleGovernor.MIN_USER_SOC_THRESHOLD_C, 0.01f)
        assertEquals(85f, ThermalThrottleGovernor.MAX_USER_SOC_THRESHOLD_C, 0.01f)
        assertEquals(listOf(55f, 65f, 70f, 75f, 80f, 82f, 85f), ThermalThrottleGovernor.SELECTABLE_THRESHOLDS_C)
        assertEquals(45f, ThermalThrottleGovernor.BATTERY_WARNING_C, 0.01f)
        assertEquals(48f, ThermalThrottleGovernor.BATTERY_PROTECT_C, 0.01f)
        assertEquals(46f, ThermalThrottleGovernor.BATTERY_RELEASE_C, 0.01f)

        // 1. Thermal zone selector must ignore battery/skin zones and prefer SoC/CPU/GPU zones
        val socTemp = ProcTelemetryReader.selectSocThermalZoneTempC(
            listOf(
                "battery" to 49.0f,
                "skin-msm-therm" to 44.0f,
                "cpu-1-0" to 72.5f,
                "gpuss-0" to 69.0f
            )
        )
        assertEquals(72.5f, socTemp, 0.01f)

        val batteryOnly = ProcTelemetryReader.selectSocThermalZoneTempC(
            listOf("battery" to 47.0f, "bms" to 46.5f)
        )
        assertEquals(0f, batteryOnly, 0.01f)

        // 2. SoC at 72°C (below 75°C default) with cool battery (40°C) -> NOT throttled
        assertFalse(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 72.0f,
                thresholdC = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
                thermalStatusCode = 0,
                batteryTempC = 40.0f
            )
        )

        // 3. Battery at 45.5°C -> warning active, NOT yet hard-throttled
        assertTrue(ThermalThrottleGovernor.isBatteryTempWarning(45.5f))
        assertFalse(ThermalThrottleGovernor.isBatteryTempProtected(45.5f))
        assertFalse(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 70.0f,
                thresholdC = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
                thermalStatusCode = 0,
                batteryTempC = 45.5f
            )
        )

        // 4. Battery hits 48.0°C even while SoC is 70°C -> hard battery guard engages!
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 70.0f,
                thresholdC = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
                thermalStatusCode = 0,
                batteryTempC = 48.0f
            )
        )
        val battReason = ThermalThrottleGovernor.buildTriggerReason(
            currentTempC = 70.0f,
            thresholdC = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
            thermalStatusCode = 0,
            thermalStatusLabel = "Normal",
            batteryTempC = 48.2f
        )
        assertTrue(battReason.contains("Battery thermal guard"))

        // 5. Battery hysteresis holds at 46.5°C and releases at 46.0°C
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 70.0f,
                thresholdC = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
                thermalStatusCode = 0,
                batteryTempC = 46.5f
            )
        )
        assertFalse(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 70.0f,
                thresholdC = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
                thermalStatusCode = 0,
                batteryTempC = 46.0f
            )
        )

        // 6. SoC below 82.0°C default is not throttled; hits 82.0°C default triggers; explicit 75.0°C override still works
        assertFalse(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 80.0f,
                thresholdC = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
                thermalStatusCode = 0,
                batteryTempC = 39.0f
            )
        )
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 82.0f,
                thresholdC = ThermalThrottleGovernor.DEFAULT_THRESHOLD_C,
                thermalStatusCode = 0,
                batteryTempC = 39.0f
            )
        )
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 75.0f,
                thresholdC = 75.0f,
                thermalStatusCode = 0,
                batteryTempC = 39.0f
            )
        )
        assertFalse(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 83.0f,
                thresholdC = 85.0f,
                thermalStatusCode = 0,
                batteryTempC = 39.0f
            )
        )
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 85.0f,
                thresholdC = 85.0f,
                thermalStatusCode = 0,
                batteryTempC = 39.0f
            )
        )
    }

    @Test
    fun `option 3 usbredir bridge verifies struct ABI offsets and wires single-threaded async transfers with cancel drain`() {
        val cpp = File(repoRoot(), "app/src/main/cpp/snap_usbredir_bridge.cpp").readText()
        // ABI static_assert checks matching bundled libusbredirparser.so
        assertTrue(cpp.contains("offsetof(usbredirparser, callb_priv) == 0x00"))
        assertTrue(cpp.contains("offsetof(usbredirparser, control_packet_func) == 0xc8"))
        assertTrue(cpp.contains("offsetof(usbredirparser, bulk_packet_func) == 0xd0"))
        assertTrue(cpp.contains("offsetof(usbredirparser, iso_packet_func) == 0xd8"))
        assertTrue(cpp.contains("offsetof(usbredirparser, interrupt_packet_func) == 0xe0"))
        assertTrue(cpp.contains("offsetof(usbredirparser, hello_func) == 0x108"))
        // Full callback wiring + async libusb transfer forwarding + drain on disconnect
        assertTrue(cpp.contains("session->parser->control_packet_func = cbControlPacket"))
        assertTrue(cpp.contains("session->parser->bulk_packet_func = cbBulkPacket"))
        assertTrue(cpp.contains("session->parser->interrupt_packet_func = cbInterruptPacket"))
        assertTrue(cpp.contains("session->parser->iso_packet_func = cbIsoPacket"))
        assertTrue(cpp.contains("session->parser->reset_func = cbReset"))
        assertTrue(cpp.contains("session->parser->set_configuration_func = cbSetConfiguration"))
        assertTrue(cpp.contains("session->parser->set_alt_setting_func = cbSetAltSetting"))
        assertTrue(cpp.contains("session->parser->cancel_data_packet_func = cbCancelDataPacket"))
        assertTrue(cpp.contains("handle_events_timeout_completed"))
        assertTrue(cpp.contains("cancelAndDrainInFlightTransfers()"))
        // Standing NO_DEVICE_DISCOVERY order
        val optIdx = cpp.indexOf("set_option(nullptr, kLibusbOptionNoDeviceDiscovery)")
        val initIdx = cpp.indexOf("rt.init(&session->ctx)")
        assertTrue(optIdx in 1 until initIdx)
    }

    @Test
    fun `option 4 snapbios splash defaults on non-vmvga VMs and rolls back to stock bios-256k on crash guard`() {
        val tempRoot = Files.createTempDirectory("snapvm_opt4_bios").toFile()
        try {
            val shareDir = File(tempRoot, "share").apply { mkdirs() }
            val snapBios = File(shareDir, QemuFirmwareManager.SNAPBIOS_256K).apply { writeBytes(ByteArray(262_144) { 1 }) }
            val stockBios = File(shareDir, QemuFirmwareManager.STOCK_SEABIOS_256K).apply { writeBytes(ByteArray(262_144) { 2 }) }
            val splashBmp = File(tempRoot, "snapbios_splash.bmp").apply { writeBytes(ByteArray(64) { 3 }) }
            val disk = File(tempRoot, "win10.qcow2").apply { writeBytes(ByteArray(64)) }

            val vm = VirtualMachineEntity(
                id = 42,
                name = "Linux Desktop",
                osFamily = "Linux",
                architecture = QemuCommandBuilder.ARCH_X86_64,
                cpuCores = 4,
                ramLimitMb = 2048,
                primaryImageUri = disk.absolutePath,
                primaryImageName = disk.name,
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = disk.length(),
                vgaCard = "virtio-vga",
                bootloaderMode = SnapRealFirmwareEngine.BOOTLOADER_SNAPBIOS_LEGACY_REAL,
                bootMenuEnabled = true,
                bootSplashImagePath = splashBmp.absolutePath
            )

            // Default launch uses snapbios-256k.bin + real 24-bpp splash + boot menu
            val normalArgs = QemuCommandBuilder.buildCommand(
                vm = vm,
                nativeLibraryDir = tempRoot.absolutePath,
                kvmAccessible = false,
                primaryImagePath = disk.absolutePath,
                uefiBiosPath = snapBios.absolutePath,
                qemuShareDirPath = shareDir.absolutePath,
                forceStockBiosNoSplash = false
            )
            assertTrue("Normal SnapBIOS launch should pass snapbios-256k.bin", normalArgs.contains(snapBios.absolutePath))
            assertTrue(
                "Normal non-vmvga SnapBIOS launch should include splash=",
                normalArgs.any { it.contains("splash=${splashBmp.absolutePath}") }
            )

            // Crash rollback guard forces stock bios-256k.bin and omits splash= / splash-time=
            val rolledBackArgs = QemuCommandBuilder.buildCommand(
                vm = vm,
                nativeLibraryDir = tempRoot.absolutePath,
                kvmAccessible = false,
                primaryImagePath = disk.absolutePath,
                uefiBiosPath = snapBios.absolutePath,
                qemuShareDirPath = shareDir.absolutePath,
                bootSplashOptIn = true,
                forceStockBiosNoSplash = true
            )
            assertTrue("Rollback guard must select stock bios-256k.bin", rolledBackArgs.contains(stockBios.absolutePath))
            assertFalse("Rollback guard must not select snapbios-256k.bin", rolledBackArgs.contains(snapBios.absolutePath))
            assertFalse("Rollback guard must omit splash=", rolledBackArgs.any { it.contains("splash=") })
            assertFalse("Rollback guard must omit splash-time=", rolledBackArgs.any { it.contains("splash-time=") })

            // vm_15 (vmvga) remains strictly protected (splash OFF by default)
            val vmvgaVm = vm.copy(id = 15, vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK)
            val vmvgaArgs = QemuCommandBuilder.buildCommand(
                vm = vmvgaVm,
                nativeLibraryDir = tempRoot.absolutePath,
                kvmAccessible = false,
                primaryImagePath = disk.absolutePath,
                uefiBiosPath = stockBios.absolutePath,
                qemuShareDirPath = shareDir.absolutePath,
                bootSplashOptIn = false
            )
            assertFalse("vm_15 vmvga must stay splash-off by default", vmvgaArgs.any { it.contains("splash=") })
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `option 5 both workflows stage clean HWBRIDGE DISPLAY START_HERE and enforce ISO verification gates`() {
        val root = repoRoot()
        for (wf in listOf(".github/workflows/build.yml", ".github/workflows/snapvm-native-phase2.yml")) {
            val text = File(root, wf).readText()
            assertTrue("$wf must stage HWBRIDGE regular files only", text.contains("find scripts/guest-helpers -maxdepth 1 -type f"))
            assertTrue("$wf must stage DISPLAY regular files", text.contains("find scripts/guest-helpers/display -maxdepth 1 -type f"))
            assertTrue("$wf must stage START_HERE.CMD", text.contains("START_HERE.CMD"))
            assertTrue("$wf must stage README_HELPERS.TXT", text.contains("README_HELPERS.TXT"))
            assertTrue("$wf ISO gate must assert HWBRIDGE", text.contains("assert b\"HWBRIDGE\" in iso"))
            assertTrue("$wf ISO gate must assert DISPLAY", text.contains("assert b\"DISPLAY\" in iso"))
            assertTrue("$wf ISO gate must assert START_HERE.CMD", text.contains("assert b\"START_HERE.CMD\" in iso"))
        }
    }
}
