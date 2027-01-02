package com.ruralerides.snapvm

import android.content.SharedPreferences
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.ProcTelemetryReader
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.VmRuntimeTunerStore
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineV2SharpnessAndStorageEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Contract & unit tests covering:
 *  - Opt-in TCG Hyper-FPS Lab toggles (`tcgLeanCpuNoAvx`, `leanWindowsBusNoUhci`, `primeCore2VcpuTurbo`)
 *  - Safe default `vm_15` (Win7/Vista) boot behavior unchanged when all 3 toggles are false
 *  - `ProcTelemetryReader.selectPrimeCoreCpuMask` top-clock Prime core pinning
 *  - `QemuProcessManager.parseQgePerfLine` parsing live `[SNAPVM-PERF-QGE]` lines
 *  - `WineV2SharpnessAndStorageEngine` & `WineEnvironmentConfig` unlocked FPS guards
 *  - `VmRuntimeTunerStore` persistence round-trip for the 3 new toggles
 *  - Guest Studio C11 source contracts (`tab_display.c` Aero Glass / Fast 2D toggle, `tab_drivers.c` TCG driver-only tip)
 */
class TcgHyperFpsLabAndGuestStudioTest {

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = linkedSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply {
                if (key != null) { pending[key] = value; removals.remove(key) }
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) { pending[key] = values?.toMutableSet(); removals.remove(key) }
            }
            override fun putInt(key: String?, value: Int) = apply {
                if (key != null) { pending[key] = value; removals.remove(key) }
            }
            override fun putLong(key: String?, value: Long) = apply {
                if (key != null) { pending[key] = value; removals.remove(key) }
            }
            override fun putFloat(key: String?, value: Float) = apply {
                if (key != null) { pending[key] = value; removals.remove(key) }
            }
            override fun putBoolean(key: String?, value: Boolean) = apply {
                if (key != null) { pending[key] = value; removals.remove(key) }
            }
            override fun remove(key: String?) = apply {
                if (key != null) { removals.add(key); pending.remove(key) }
            }
            override fun clear() = apply { clearAll = true; pending.clear(); removals.clear() }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                data.putAll(pending)
            }
        }
    }

    private fun win7Vm(): VirtualMachineEntity = VirtualMachineEntity(
        id = 15,
        name = "Windows 7 Aero",
        osFamily = "Windows 7",
        architecture = "x86_64",
        cpuCores = 4,
        ramLimitMb = 3072,
        primaryImageUri = "/data/user/0/com.ruralerides.snapvm/files/win7.qcow2",
        primaryImageName = "win7.qcow2",
        primaryImageFormat = "QCOW2",
        primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
        useKvmIfAvailable = false,
        gpuAccelMode = "VMVGA",
        vgaCard = "vmware-svga",
        sharedFolderUri = "/data/user/0/com.ruralerides.snapvm/files/snap_shared_fabric",
        sharedFolderName = "hostshare",
        sharedFolderMode = "virtio-9p",
        storageController = "ahci",
        usbController = "piix3-usb-uhci",
        unattendedIsoPath = "/data/user/0/com.ruralerides.snapvm/files/unattend.iso"
    )

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "scripts/guest-helpers/snapvm_guest_studio").isDirectory) return dir
            dir = dir.parentFile
        }
        return File(".").absoluteFile
    }

    @Test
    fun `default vm_15 command remains safe with all TCG Hyper-FPS Lab toggles off`() {
        val cmd = QemuCommandBuilder.buildCommand(
            vm = win7Vm(),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/user/0/com.ruralerides.snapvm/files/win7.qcow2",
            driverIsoPath = "/data/user/0/com.ruralerides.snapvm/files/SnapDrivers.iso",
            sharedFolderHostPath = "/data/user/0/com.ruralerides.snapvm/files/snap_shared_fabric",
            tcgLeanCpuNoAvx = false,
            leanWindowsBusNoUhci = false,
            primeCore2VcpuTurbo = false
        )
        val joined = cmd.joinToString(" ")
        val cpuIdx = cmd.indexOf("-cpu")
        assertTrue("Default Win7 must pass -cpu flag", cpuIdx >= 0 && cpuIdx + 1 < cmd.size)
        assertTrue("Default Win7 must retain -cpu max, got ${cmd[cpuIdx + 1]}", cmd[cpuIdx + 1].startsWith("max"))
        assertTrue("Default Win7 must retain piix3-usb-uhci", joined.contains("piix3-usb-uhci"))
        val smpIdx = cmd.indexOf("-smp")
        assertTrue("Default Win7 must retain -smp 4", smpIdx >= 0 && cmd[smpIdx + 1].startsWith("4"))
    }

    @Test
    fun `tcgLeanCpuNoAvx emits qemu64 SSE4_2 POPCNT without AVX or FMA`() {
        val cmd = QemuCommandBuilder.buildCommand(
            vm = win7Vm(),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/user/0/com.ruralerides.snapvm/files/win7.qcow2",
            tcgLeanCpuNoAvx = true
        )
        val cpuIdx = cmd.indexOf("-cpu")
        assertTrue("Must emit -cpu", cpuIdx >= 0 && cpuIdx + 1 < cmd.size)
        val cpuSpec = cmd[cpuIdx + 1]
        assertFalse("Must strip -cpu max when tcgLeanCpuNoAvx=true: $cpuSpec", cpuSpec.startsWith("max"))
        assertTrue("Must use qemu64: $cpuSpec", cpuSpec.startsWith("qemu64,"))
        assertTrue(cpuSpec.contains("+ssse3"))
        assertTrue(cpuSpec.contains("+sse4.1"))
        assertTrue(cpuSpec.contains("+sse4.2"))
        assertTrue(cpuSpec.contains("+popcnt"))
        assertTrue(cpuSpec.contains("+cx16"))
        assertTrue(cpuSpec.contains("-avx"))
        assertTrue(cpuSpec.contains("-avx2"))
        assertTrue(cpuSpec.contains("-fma"))
        assertTrue(cpuSpec.contains("l3-cache=on"))
        assertTrue(cpuSpec.contains("migratable=off"))
    }

    @Test
    fun `leanWindowsBusNoUhci drops UHCI USB HID 9P and idle SCSI and moves unattend ISO to ahci0_3`() {
        val cmd = QemuCommandBuilder.buildCommand(
            vm = win7Vm(),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/user/0/com.ruralerides.snapvm/files/win7.qcow2",
            driverIsoPath = "/data/user/0/com.ruralerides.snapvm/files/SnapDrivers.iso",
            sharedFolderHostPath = "/data/user/0/com.ruralerides.snapvm/files/snap_shared_fabric",
            leanWindowsBusNoUhci = true
        )
        val joined = cmd.joinToString(" ")
        assertFalse("Must drop piix3-usb-uhci: $joined", joined.contains("piix3-usb-uhci"))
        assertFalse("Must drop usb-tablet: $joined", joined.contains("usb-tablet"))
        assertFalse("Must drop usb-kbd: $joined", joined.contains("usb-kbd"))
        assertFalse("Must drop virtio-9p-pci: $joined", joined.contains("virtio-9p-pci"))
        assertFalse("Must drop idle virtio-scsi-pci: $joined", joined.contains("virtio-scsi-pci"))
        assertTrue("Must attach cdrom0 on ahci0.1: $joined", joined.contains("id=cdrom0") && joined.contains("bus=ahci0.1"))
        assertTrue("Must keep cdrom1 slot on ahci0.2: $joined", joined.contains("id=cdrom1") && joined.contains("bus=ahci0.2"))
        assertTrue("Must shift unattend_cd0 onto ahci0.3: $joined", joined.contains("id=unattend_cd0") && joined.contains("bus=ahci0.3"))
        assertTrue("Must retain vmport=on for PS/2 + vmmouse: $joined", joined.contains("vmport=on"))
    }

    @Test
    fun `primeCore2VcpuTurbo emits smp 2 and selects top-clock Prime core mask`() {
        val cmd = QemuCommandBuilder.buildCommand(
            vm = win7Vm(),
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/data/user/0/com.ruralerides.snapvm/files/win7.qcow2",
            primeCore2VcpuTurbo = true
        )
        val smpIdx = cmd.indexOf("-smp")
        assertTrue("Must emit -smp", smpIdx >= 0 && smpIdx + 1 < cmd.size)
        assertEquals("2,sockets=1,cores=2,threads=1", cmd[smpIdx + 1])

        // Snapdragon 8 Elite style: 6 Performance (3532800) + 2 Prime (4320000) on cpu6/cpu7
        val freqs = listOf(
            0 to 3_532_800L, 1 to 3_532_800L, 2 to 3_532_800L,
            3 to 3_532_800L, 4 to 3_532_800L, 5 to 3_532_800L,
            6 to 4_320_000L, 7 to 4_320_000L
        )
        val (cores, mask) = ProcTelemetryReader.selectPrimeCoreCpuMask(freqs, maxPrimeCount = 2)
        assertEquals(listOf(6, 7), cores)
        assertEquals("0xc0", mask)
    }

    @Test
    fun `parseQgePerfLine parses real SNAPVM-PERF-QGE format accurately`() {
        val sample = "[SNAPVM-PERF-QGE] win=5.0s fps=62.4 bb=18 guest_gap_ms=12.34/21.50 dxvk_present_ms=2.15/4.80 ahb_drain_send_ms=0.65/1.20"
        val parsed = QemuProcessManager.parseQgePerfLine(sample)
        assertNotNull(parsed)
        parsed!!
        assertEquals(5.0f, parsed.windowSec, 0.001f)
        assertEquals(62.4f, parsed.fps, 0.001f)
        assertEquals(12.34f, parsed.guestGapAvgMs, 0.001f)
        assertEquals(21.50f, parsed.guestGapMaxMs, 0.001f)
        assertEquals(2.15f, parsed.dxvkPresentAvgMs, 0.001f)
        assertEquals(4.80f, parsed.dxvkPresentMaxMs, 0.001f)
        assertEquals(0.65f, parsed.ahbDrainSendAvgMs, 0.001f)
        assertEquals(1.20f, parsed.ahbDrainSendMaxMs, 0.001f)

        assertNull(QemuProcessManager.parseQgePerfLine("unrelated qemu stderr log line"))
    }

    @Test
    fun `Wine unlocked FPS env vars are preserved by sharpness helper and emitted explicitly`() {
        val env = linkedMapOf(
            "vblank_mode" to "0",
            "MESA_VK_WSI_PRESENT_MODE" to "immediate",
            "DXVK_FRAME_RATE" to "0"
        )
        WineV2SharpnessAndStorageEngine.applyV2SharpnessAndCapabilities(
            env = env,
            caps = WineV2SharpnessAndStorageEngine.WineV2ContainerCapabilities(enableVsyncMailbox = true),
            deviceProfile = null
        )
        assertEquals("0", env["vblank_mode"])
        assertEquals("immediate", env["MESA_VK_WSI_PRESENT_MODE"])
        assertEquals("0", env["DXVK_FRAME_RATE"])

        val wineConfig = WineContainerConfig(
            containerId = 1,
            fpsLimit = 0,
            mesaVkWsiPresentMode = "immediate"
        )
        val builtEnv = wineConfig.buildRuntimeEnvironment(
            baseEnv = mapOf("WINEPREFIX" to "/tmp/snapvm_test_wine"),
            cacheDir = File("/tmp/snapvm_test_wine/cache"),
            nativeLibraryDir = "/data/app/lib/arm64",
            prefixDir = File("/tmp/snapvm_test_wine")
        )
        assertEquals("0", builtEnv["DXVK_FRAME_RATE"])
        assertEquals("0", builtEnv["VKD3D_FRAME_RATE"])
        assertEquals("0", builtEnv["vblank_mode"])
    }

    @Test
    fun `VmRuntimeTunerStore round-trips all three TCG Hyper-FPS Lab toggles`() {
        val prefs = InMemorySharedPreferences()
        val defaults = VmRuntimeTunerStore.loadFromPrefs(prefs, vmId = 15)
        assertFalse(defaults.tcgLeanCpuNoAvx)
        assertFalse(defaults.leanWindowsBusNoUhci)
        assertFalse(defaults.primeCore2VcpuTurbo)

        VmRuntimeTunerStore.saveToPrefs(
            prefs,
            vmId = 15,
            defaults.copy(
                tcgLeanCpuNoAvx = true,
                leanWindowsBusNoUhci = true,
                primeCore2VcpuTurbo = true
            )
        )
        val reloaded = VmRuntimeTunerStore.loadFromPrefs(prefs, vmId = 15)
        assertTrue(reloaded.tcgLeanCpuNoAvx)
        assertTrue(reloaded.leanWindowsBusNoUhci)
        assertTrue(reloaded.primeCore2VcpuTurbo)
    }

    @Test
    fun `Guest Studio C11 includes Aero Glass Fast 2D toggle and TCG driver-only recommendation`() {
        val studioDir = File(repoRoot(), "scripts/guest-helpers/snapvm_guest_studio")
        val header = File(studioDir, "studio_common.h").readText()
        val drvEngine = File(studioDir, "drv_engine.c").readText()
        val tabDisplay = File(studioDir, "tab_display.c").readText()
        val tabDrivers = File(studioDir, "tab_drivers.c").readText()

        assertTrue(header.contains("bool Drv_ToggleAeroDwm(bool *outNowActive, wchar_t *logOut, size_t logCap);"))
        assertTrue(drvEngine.contains("Drv_ToggleAeroDwm"))
        assertTrue(drvEngine.contains("L\"UxSms\""))
        assertTrue(drvEngine.contains("ERROR_SERVICE_DOES_NOT_EXIST"))
        assertTrue(tabDisplay.contains("IDC_DISP_TOGGLE_AERO"))
        assertTrue(tabDisplay.contains("Toggle Aero Glass / Fast 2D"))
        assertTrue(tabDisplay.contains("Drv_ToggleAeroDwm"))
        assertTrue(tabDrivers.contains("Standalone SVGA Driver Only"))
        assertTrue(tabDrivers.contains("Skip Full VMware Tools Bloat"))
    }
}
