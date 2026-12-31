package com.ruralerides.snapvm

import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.EngineModeRouter
import com.ruralerides.snapvm.engine.LiveDisplayPathMode
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.UsbOtgDeviceInfo
import com.ruralerides.snapvm.engine.VmRuntimeTunerConfig
import com.ruralerides.snapvm.engine.VmvgaVulkanIcdMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Verifies all 4 P1 audit fixes (plus the Turnip AHB extension probe):
 * 1. START_HERE.CMD & README_HELPERS.TXT AERO\SETUP_AERO.CMD paths + ISO gate assertions.
 * 2. CI Job 2 NDK/CMake 3.22.1 guarantee + post-build APK libsnapvm_core.so assertion.
 * 3. End-to-end USB OTG redirection wiring (with vm_15 default CLI untouched when empty).
 * 4. Turnip active driver resolution, per-VM TU_DEBUG=sysmem toggle, Turnip AHB Auto-Heal bypass,
 *    and VK_KHR_android_surface / VK_ANDROID_external_memory_android_hardware_buffer probing.
 */
class P1AuditFixesVerificationTest {

    private fun repoRoot(): File =
        generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, ".github/workflows/build.yml").exists() }

    @Test
    fun `p1_1 both workflows fix START_HERE and README_HELPERS paths to AERO SETUP_AERO CMD and assert in ISO gate`() {
        val root = repoRoot()
        for (wf in listOf(".github/workflows/build.yml", ".github/workflows/snapvm-native-phase2.yml")) {
            val text = File(root, wf).readText()
            assertTrue("$wf must reference AERO\\SETUP_AERO.CMD in README_HELPERS.TXT", text.contains("- AERO\\SETUP_AERO.CMD"))
            assertTrue("$wf must call %ROOT%AERO\\SETUP_AERO.CMD in START_HERE.CMD", text.contains("""call "%ROOT%AERO\SETUP_AERO.CMD""""))
            assertFalse("$wf must not contain broken %ROOT%SETUP_AERO.CMD call", text.contains("""call "%ROOT%SETUP_AERO.CMD""""))
            assertTrue("$wf ISO gate must assert AERO\\\\SETUP_AERO.CMD", text.contains("""assert b"AERO\\SETUP_AERO.CMD" in iso"""))
            assertTrue("$wf ISO gate must forbid broken %ROOT%SETUP_AERO.CMD", text.contains("""assert b"%ROOT%SETUP_AERO.CMD" not in iso"""))
        }
    }

    @Test
    fun `p1_2 build workflow guarantees NDK and CMake 3_22_1 and asserts libsnapvm_core_so in built APK`() {
        val buildYml = File(repoRoot(), ".github/workflows/build.yml").readText()
        assertTrue(buildYml.contains("cmake;3.22.1"))
        assertTrue(buildYml.contains("sdkmanager"))
        assertTrue(buildYml.contains("lib/arm64-v8a/libsnapvm_core.so"))
        assertTrue(buildYml.contains("FATAL: APK is missing"))
    }

    @Test
    fun `p1_3 usb otg redirection keeps vm_15 CLI unchanged when empty and wires chardev plus usb-redir when attached`() {
        val tempRoot = Files.createTempDirectory("snapvm_p1_usbredir").toFile()
        try {
            val disk = File(tempRoot, "win7.qcow2").apply { writeBytes(ByteArray(64)) }
            val vm15 = VirtualMachineEntity(
                id = 15,
                name = "Windows 7 Aero",
                osFamily = "Windows",
                architecture = QemuCommandBuilder.ARCH_X86_64,
                cpuCores = 4,
                ramLimitMb = 3072,
                primaryImageUri = disk.absolutePath,
                primaryImageName = disk.name,
                primaryImageFormat = "QCOW2",
                primaryImageSizeBytes = disk.length(),
                vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
                usbController = "usb-ehci"
            )

            // 1. Empty USB list -> zero usb-redir flags, vm_15 CLI completely untouched
            val emptySpecs = QemuProcessManager.buildAttachedUsbRedirSpecsForVm(15, tempRoot, emptyList())
            assertTrue(emptySpecs.isEmpty())
            val baselineArgs = QemuCommandBuilder.buildCommand(
                vm = vm15,
                nativeLibraryDir = tempRoot.absolutePath,
                kvmAccessible = false,
                primaryImagePath = disk.absolutePath,
                attachedUsbRedirDevices = emptySpecs
            )
            assertFalse("vm_15 default CLI must not contain usb-redir when no USB OTG device is attached", baselineArgs.any { it.contains("usb-redir") })
            assertFalse("vm_15 default CLI must not contain usbredir_ch_ when empty", baselineArgs.any { it.contains("usbredir_ch_") })

            // 2. Attached USB OTG device -> deterministic socket path + -chardev socket + -device usb-redir
            val dev = UsbOtgDeviceInfo(
                deviceId = 1007,
                deviceName = "/dev/bus/usb/001/002",
                productName = "SanDisk Ultra",
                manufacturerName = "SanDisk",
                vendorId = 0x0781,
                productId = 0x5581,
                deviceClass = 8,
                classLabel = "Mass Storage",
                interfaceCount = 1,
                hasPermission = true
            )
            val specs = QemuProcessManager.buildAttachedUsbRedirSpecsForVm(15, tempRoot, listOf(dev))
            assertEquals(1, specs.size)
            assertTrue(specs[0].socketPath.endsWith("usbredir_vm_15_dev_1007.sock"))

            val attachedArgs = QemuCommandBuilder.buildCommand(
                vm = vm15,
                nativeLibraryDir = tempRoot.absolutePath,
                kvmAccessible = false,
                primaryImagePath = disk.absolutePath,
                attachedUsbRedirDevices = specs
            )
            assertTrue(
                attachedArgs.any { it.contains("socket,path=${specs[0].socketPath},server=on,wait=off,id=usbredir_ch_1007") }
            )
            assertTrue(
                attachedArgs.any { it.startsWith("usb-redir,chardev=usbredir_ch_1007,id=usbredir_dev_1007,bus=") }
            )

            // 3. Verify QmpClient, QemuProcessManager, VirtualizationEngine, and DisplayAndConsoleScreen wiring
            val root = repoRoot()
            val pmSrc = File(root, "app/src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
            assertTrue(pmSrc.contains("usbOtgManager.openDeviceFd("))
            assertTrue(pmSrc.contains("SnapUsbRedirNativeBridge.startBridge("))
            assertTrue(pmSrc.contains("SnapUsbRedirNativeBridge.stopBridge("))
            assertTrue(pmSrc.contains("stopAllUsbRedirSessions()"))
            assertTrue(pmSrc.contains("prepareLaunchPlanWithUsbRedir("))

            val qmpSrc = File(root, "app/src/main/java/com/ruralerides/snapvm/engine/QmpClient.kt").readText()
            assertTrue(qmpSrc.contains("suspend fun hotPlugUsbRedir("))
            assertTrue(qmpSrc.contains("suspend fun hotUnplugUsbRedir("))

            val uiSrc = File(root, "app/src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt").readText()
            assertTrue(uiSrc.contains("usb_otg_attach_"))
            assertTrue(uiSrc.contains("usb_otg_detach_"))
            assertTrue(uiSrc.contains("attachUsbOtgDevice("))
            assertTrue(uiSrc.contains("detachUsbOtgDevice("))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `p1_4a turnip driver resolution honors VulkanDriverManager active id and probes surface plus AHB extensions`() {
        val tempRoot = Files.createTempDirectory("snapvm_p1_turnip_icd").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val nativeLibDir = File(tempRoot, "lib64").apply { mkdirs() }
            val activeDriverId = "turnip_adreno830_r25"
            val driverDir = File(filesDir, "drivers/$activeDriverId").apply { mkdirs() }
            val soFile = File(driverDir, "libvulkan_freedreno.so").apply {
                writeBytes(
                    (
                        "ELF_FAKE_DRIVER\u0000" +
                            "vk_icdGetInstanceProcAddr\u0000" +
                            "VK_KHR_surface\u0000" +
                            "VK_KHR_android_surface\u0000" +
                            "VK_ANDROID_external_memory_android_hardware_buffer\u0000"
                        ).toByteArray(Charsets.ISO_8859_1)
                )
            }
            val icdJson = File(driverDir, "freedreno_icd.aarch64.json").apply {
                writeText(
                    """
                    {
                      "file_format_version": "1.0.0",
                      "ICD": {
                        "library_path": "${soFile.absolutePath}",
                        "api_version": "1.3.0"
                      }
                    }
                    """.trimIndent(),
                    Charsets.UTF_8
                )
            }

            val resolved = QemuProcessManager.resolveVmvgaTurnipIcdJson(
                filesDir = filesDir,
                nativeLibraryDir = nativeLibDir.absolutePath,
                activeTurnipDriverId = activeDriverId
            )
            assertNotNull("Must resolve active VulkanDriverManager driver directory", resolved)
            assertEquals(icdJson.absolutePath, resolved!!.absolutePath)

            val caps = QemuProcessManager.inspectTurnipIcdCapabilities(resolved)
            assertNotNull(caps)
            assertTrue(caps!!.supportsSurface)
            assertTrue(caps.hasKhrSurface)
            assertTrue(caps.hasAndroidSurface)
            assertTrue(caps.hasAndroidAhb)
            val summary = caps.formatExtensionSummary()
            assertTrue(summary.contains("VK_KHR_android_surface=yes"))
            assertTrue(summary.contains("VK_ANDROID_external_memory_android_hardware_buffer=yes"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `p1_4b TU_DEBUG sysmem is injected strictly for TURNIP_CUSTOM while forbidden for System Vulkan and EngineModeRouter`() {
        val tempRoot = Files.createTempDirectory("snapvm_p1_turnip_sysmem").toFile()
        try {
            val filesDir = File(tempRoot, "files").apply { mkdirs() }
            val cacheDir = File(tempRoot, "cache").apply { mkdirs() }
            val sessionDir = File(filesDir, "vms/vm_15").apply { mkdirs() }
            val nativeLibDir = File(tempRoot, "lib64").apply { mkdirs() }

            File(nativeLibDir, "libvulkan_loader_generic.so").writeBytes(ByteArray(32) { 1 })
            val driverId = "turnip_a830"
            val driverDir = File(filesDir, "drivers/$driverId").apply { mkdirs() }
            val driverSo = File(driverDir, "libvulkan_freedreno.so").apply {
                writeBytes(
                    "vk_icdGetInstanceProcAddr\u0000VK_KHR_surface\u0000VK_KHR_android_surface\u0000VK_ANDROID_external_memory_android_hardware_buffer\u0000"
                        .toByteArray(Charsets.ISO_8859_1)
                )
            }
            File(driverDir, "freedreno_icd.aarch64.json").writeText(
                """{"file_format_version":"1.0.0","ICD":{"library_path":"${driverSo.absolutePath}","api_version":"1.3.0"}}"""
            )

            // EngineModeRouter MUST remain untouched and continue stripping TU_DEBUG globally
            assertFalse(EngineModeRouter.isAllowedQemuEnvEntry("TU_DEBUG", "sysmem"))

            // 1. System Vulkan (Attempt 1) MUST NEVER receive TU_DEBUG even if enableTurnipSysmemFallback=true
            val systemAttempt = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeLibDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = false,
                activeTurnipDriverId = driverId,
                enableTurnipSysmemFallback = true
            )
            assertFalse(systemAttempt.usingTurnipFallback)
            assertNull("System Vulkan must NEVER receive TU_DEBUG", systemAttempt.cleanEnv["TU_DEBUG"])

            // 2. Turnip opt-in with sysmem toggle OFF -> no TU_DEBUG
            val turnipDefault = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeLibDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = true,
                activeTurnipDriverId = driverId,
                enableTurnipSysmemFallback = false
            )
            assertTrue(turnipDefault.usingTurnipFallback)
            assertNull("Turnip default (toggle OFF) must not set TU_DEBUG", turnipDefault.cleanEnv["TU_DEBUG"])
            assertTrue(turnipDefault.diagnosticSummary.contains("VK_ANDROID_external_memory_android_hardware_buffer=yes"))

            // 3. Turnip opt-in with sysmem toggle ON -> TU_DEBUG=sysmem injected
            val turnipSysmem = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeLibDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = true,
                activeTurnipDriverId = driverId,
                enableTurnipSysmemFallback = true
            )
            assertTrue(turnipSysmem.usingTurnipFallback)
            assertEquals("sysmem", turnipSysmem.cleanEnv["TU_DEBUG"])
            assertTrue(turnipSysmem.diagnosticSummary.contains("TU_DEBUG=sysmem"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `p1_4c stale System Vulkan autoHealAhbFallback is bypassed strictly for TURNIP_CUSTOM while SYSTEM_DEFAULT stays safe`() {
        val systemWithQuirk = VmRuntimeTunerConfig(
            displayPathMode = LiveDisplayPathMode.AUTO_AHB_TO_MEMFD,
            autoHealAhbFallback = true,
            vmvgaVulkanIcdMode = VmvgaVulkanIcdMode.SYSTEM_DEFAULT
        )
        assertFalse(systemWithQuirk.isAhbAutoHealBypassedForTurnip())
        assertEquals(
            "SYSTEM_DEFAULT must continue honoring autoHealAhbFallback",
            LiveDisplayPathMode.MEMFD_2D_SAFE,
            systemWithQuirk.effectiveLaunchDisplayPath(supportsAhbDirect = true)
        )

        val turnipWithQuirk = systemWithQuirk.copy(vmvgaVulkanIcdMode = VmvgaVulkanIcdMode.TURNIP_CUSTOM)
        assertTrue(turnipWithQuirk.isAhbAutoHealBypassedForTurnip())
        assertEquals(
            "TURNIP_CUSTOM must bypass stale System-Vulkan autoHealAhbFallback so 3D-AHB can be A/B tested",
            LiveDisplayPathMode.AUTO_AHB_TO_MEMFD,
            turnipWithQuirk.effectiveLaunchDisplayPath(supportsAhbDirect = true)
        )

        val turnipExplicit2d = turnipWithQuirk.copy(displayPathMode = LiveDisplayPathMode.MEMFD_2D_SAFE)
        assertFalse(turnipExplicit2d.isAhbAutoHealBypassedForTurnip())
        assertEquals(
            LiveDisplayPathMode.MEMFD_2D_SAFE,
            turnipExplicit2d.effectiveLaunchDisplayPath(supportsAhbDirect = true)
        )

        assertFalse(VmRuntimeTunerConfig().vmvgaTurnipSysmemFallback)
    }
}
