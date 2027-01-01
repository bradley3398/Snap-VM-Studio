package com.ruralerides.snapvm

import android.os.PowerManager
import com.ruralerides.snapvm.engine.QemuElf16KbInspector
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.ThermalThrottleGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

class TurnipIcdAndThermalStabilityTest {

    private fun buildSyntheticElf64(
        eMachine: Int = 183,
        pAlign: Long = 0x1000L,
        embeddedAscii: String = ""
    ): ByteArray {
        val ehdrSize = 64
        val phdrSize = 56
        val payload = embeddedAscii.toByteArray(Charsets.US_ASCII)
        val total = maxOf(ehdrSize + phdrSize + payload.size, 4096)
        val buf = ByteArray(total)
        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        buf[0] = 0x7F
        buf[1] = 'E'.code.toByte()
        buf[2] = 'L'.code.toByte()
        buf[3] = 'F'.code.toByte()
        buf[4] = 2 // ELFCLASS64
        buf[5] = 1 // ELFDATA2LSB
        buf[6] = 1 // EV_CURRENT
        bb.putShort(16, 3) // ET_DYN
        bb.putShort(18, eMachine.toShort())
        bb.putInt(20, 1) // EV_CURRENT
        bb.putLong(32, ehdrSize.toLong()) // e_phoff
        bb.putShort(52, ehdrSize.toShort()) // e_ehsize
        bb.putShort(54, phdrSize.toShort()) // e_phentsize
        bb.putShort(56, 1) // e_phnum

        // PT_LOAD segment
        bb.putInt(ehdrSize, 1) // PT_LOAD
        bb.putInt(ehdrSize + 4, 5) // PF_R | PF_X
        bb.putLong(ehdrSize + 8, 0L) // p_offset
        bb.putLong(ehdrSize + 16, 0L) // p_vaddr
        bb.putLong(ehdrSize + 24, 0L) // p_paddr
        bb.putLong(ehdrSize + 32, total.toLong()) // p_filesz
        bb.putLong(ehdrSize + 40, total.toLong()) // p_memsz
        bb.putLong(ehdrSize + 48, pAlign) // p_align

        if (payload.isNotEmpty()) {
            System.arraycopy(payload, 0, buf, ehdrSize + phdrSize, payload.size)
        }
        return buf
    }

    @Test
    fun inspectTurnipIcdCapabilities_handlesEscapedSlashesFromAndroidJsonObject() {
        val tempDir = Files.createTempDirectory("snapvm_icd_escape").toFile()
        try {
            val soFile = File(tempDir, "libvulkan_freedreno.so").apply {
                writeBytes(
                    buildSyntheticElf64(
                        pAlign = 0x1000L,
                        embeddedAscii = "vk_icdGetInstanceProcAddr\u0000VK_KHR_surface\u0000VK_KHR_android_surface\u0000VK_ANDROID_external_memory_android_hardware_buffer\u0000"
                    )
                )
            }
            val escapedPath = soFile.absolutePath.replace("/", "\\/")
            val icdFile = File(tempDir, "freedreno_icd.json").apply {
                writeText(
                    """
                    {
                      "file_format_version": "1.0.0",
                      "ICD": {
                        "library_path": "$escapedPath",
                        "api_version": "1.3.296"
                      }
                    }
                    """.trimIndent()
                )
            }

            val caps = QemuProcessManager.inspectTurnipIcdCapabilities(icdFile)
            assertNotNull("Escaped-slash JSON library_path must resolve cleanly", caps)
            assertEquals(soFile.absolutePath, caps!!.libraryPath)
            assertTrue(caps.supportsSurface)
            assertTrue(caps.hasAndroidSurface)
            assertTrue(caps.hasAndroidAhb)
            assertTrue(QemuProcessManager.verifyTurnipIcdSupportsSurface(icdFile))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun resolveVmvgaTurnipIcdJson_discoversGpuDriverSlotAndSnapIcdJson() {
        val rootA = Files.createTempDirectory("snapvm_slot_discovery").toFile()
        val rootB = Files.createTempDirectory("snapvm_snap_icd_discovery").toFile()
        try {
            // Case A: bare .so inside gpu_drivers/slots/adrenotools_x11_wsi -> auto-generates freedreno_icd.json
            val slotDir = File(rootA, "gpu_drivers/slots/adrenotools_x11_wsi").apply { mkdirs() }
            val slotSo = File(slotDir, "vulkan.ad0830.so").apply {
                writeBytes(
                    buildSyntheticElf64(
                        pAlign = 0x1000L,
                        embeddedAscii = "vk_icdGetInstanceProcAddr\u0000VK_KHR_surface\u0000"
                    )
                )
            }
            val resolvedSlotIcd = QemuProcessManager.resolveVmvgaTurnipIcdJson(
                filesDir = rootA,
                nativeLibraryDir = File(rootA, "empty_native").apply { mkdirs() }.absolutePath
            )
            assertNotNull("Should discover bare Turnip .so in gpu_drivers/slots/adrenotools_x11_wsi", resolvedSlotIcd)
            assertTrue(resolvedSlotIcd!!.isFile)
            assertFalse(
                "Generated freedreno_icd.json should not escape slashes",
                resolvedSlotIcd.readText().contains("\\/")
            )
            val slotCaps = QemuProcessManager.inspectTurnipIcdCapabilities(resolvedSlotIcd)
            assertNotNull(slotCaps)
            assertEquals(slotSo.absolutePath, slotCaps!!.libraryPath)
            assertTrue(slotCaps.supportsSurface)

            // Case B: snap_icd.json inside custom_gpu_drivers/<id>/ pointing to a nested .so
            val snapDir = File(rootB, "custom_gpu_drivers/snap_a830").apply { mkdirs() }
            val snapSo = File(snapDir, "lib/vulkan.ad0830.so").apply {
                parentFile?.mkdirs()
                writeBytes(
                    buildSyntheticElf64(
                        pAlign = 0x4000L,
                        embeddedAscii = "vk_icdGetInstanceProcAddr\u0000VK_KHR_surface\u0000"
                    )
                )
            }
            val snapIcd = File(snapDir, "snap_icd.json").apply {
                writeText(
                    """{"file_format_version":"1.0.0","ICD":{"library_path":"${snapSo.absolutePath}","api_version":"1.3.0"}}"""
                )
            }
            val resolvedSnap = QemuProcessManager.resolveVmvgaTurnipIcdJson(
                filesDir = rootB,
                nativeLibraryDir = File(rootB, "empty_native").apply { mkdirs() }.absolutePath
            )
            assertEquals(snapIcd.absolutePath, resolvedSnap?.absolutePath)
            assertTrue(QemuProcessManager.verifyTurnipIcdSupportsSurface(resolvedSnap!!))
        } finally {
            rootA.deleteRecursively()
            rootB.deleteRecursively()
        }
    }

    @Test
    fun buildVmvgaAttemptEnvironment_reportsExactFailureReasonAndActivatesValidTurnipFallback() {
        val root = Files.createTempDirectory("snapvm_vmvga_attempt2").toFile()
        try {
            val filesDir = File(root, "files").apply { mkdirs() }
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val sessionDir = File(root, "session").apply { mkdirs() }
            val nativeDir = File(root, "native").apply { mkdirs() }
            File(nativeDir, "libvulkan_loader_generic.so").writeBytes(buildSyntheticElf64(pAlign = 0x4000L))

            // 1. Missing Turnip ICD -> diagnostic includes explicit "reason="
            val missingCfg = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = true
            )
            assertFalse(missingCfg.usingTurnipFallback)
            assertTrue(
                "Expected explicit reason in diagnostic: ${missingCfg.diagnosticSummary}",
                missingCfg.diagnosticSummary.contains("reason=no Turnip ICD JSON")
            )

            // 2. Headless Turnip ICD (missing VK_KHR_surface) -> explicit missing VK_KHR_surface reason
            val driverDir = File(filesDir, "drivers/turnip_headless").apply { mkdirs() }
            val headlessSo = File(driverDir, "libvulkan_freedreno.so").apply {
                writeBytes(
                    buildSyntheticElf64(
                        pAlign = 0x1000L,
                        embeddedAscii = "vk_icdGetInstanceProcAddr\u0000"
                    )
                )
            }
            val icdFile = File(driverDir, "freedreno_icd.json").apply {
                writeText(
                    """{"file_format_version":"1.0.0","ICD":{"library_path":"${headlessSo.absolutePath.replace("/", "\\/")}","api_version":"1.3.0"}}"""
                )
            }
            val headlessCfg = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = true
            )
            assertFalse(headlessCfg.usingTurnipFallback)
            assertTrue(
                "Expected missing VK_KHR_surface reason: ${headlessCfg.diagnosticSummary}",
                headlessCfg.diagnosticSummary.contains("missing VK_KHR_surface")
            )

            // 3. Valid Khronos v5 Turnip ICD (even with escaped slashes in JSON) -> Attempt 2 activates Path 1!
            headlessSo.writeBytes(
                buildSyntheticElf64(
                    pAlign = 0x1000L,
                    embeddedAscii = "vk_icdGetInstanceProcAddr\u0000vk_icdNegotiateLoaderICDInterfaceVersion\u0000VK_KHR_surface\u0000"
                )
            )
            val validCfg = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = true
            )
            assertTrue(
                "Attempt 2 must activate Khronos v5 Turnip fallback when valid ICD exists: ${validCfg.diagnosticSummary}",
                validCfg.usingTurnipFallback
            )
            assertEquals(QemuProcessManager.TurnipLoaderBackend.KHRONOS_GENERIC_LOADER, validCfg.loaderBackend)
            assertEquals(icdFile.absolutePath, validCfg.cleanEnv["VK_ICD_FILENAMES"])
            assertEquals(icdFile.absolutePath, validCfg.cleanEnv["VK_DRIVER_FILES"])
            assertEquals("error,warn,driver", validCfg.cleanEnv["VK_LOADER_DEBUG"])
            assertTrue(
                "Khronos v5 path must append driver directory to LD_LIBRARY_PATH",
                validCfg.cleanEnv["LD_LIBRARY_PATH"].orEmpty().split(':').contains(driverDir.absolutePath)
            )
        } finally {
            root.deleteRecursively()
        }
    }

    private fun stageAdrenoToolsNativeStack(nativeDir: File) {
        val elf16k = buildSyntheticElf64(pAlign = 0x4000L)
        listOf(
            "libsnap_adrenotools_vk.so",
            "libadrenotools.so",
            "libhook_impl.so",
            "libmain_hook.so"
        ).forEach { name ->
            File(nativeDir, name).writeBytes(elf16k)
        }
    }

    @Test
    fun buildVmvgaAttemptEnvironment_path2AdrenoToolsHalWiresShimAndEnforcesRecursionGuard() {
        val root = Files.createTempDirectory("snapvm_adrenotools_path2").toFile()
        try {
            val filesDir = File(root, "files").apply { mkdirs() }
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val sessionDir = File(root, "session").apply { mkdirs() }
            val nativeDir = File(root, "native").apply { mkdirs() }
            stageAdrenoToolsNativeStack(nativeDir)
            File(nativeDir, "libvulkan_loader_generic.so").writeBytes(buildSyntheticElf64(pAlign = 0x4000L))

            val driverId = "Turnip_v27.0.0-R4-Unified_1798058550"
            val driverDir = File(filesDir, "custom_gpu_drivers/$driverId").apply { mkdirs() }
            val turnipSo = File(driverDir, "vulkan.ad0830.so").apply {
                writeBytes(
                    buildSyntheticElf64(
                        pAlign = 0x4000L,
                        embeddedAscii = "vk_icdGetInstanceProcAddr\u0000VK_KHR_surface\u0000VK_KHR_android_surface\u0000VK_ANDROID_external_memory_android_hardware_buffer\u0000libnativewindow.so\u0000"
                    )
                )
            }
            File(driverDir, "freedreno_icd.json").writeText(
                """{"file_format_version":"1.0.0","ICD":{"library_path":"${turnipSo.absolutePath}","api_version":"1.3.296"}}"""
            )

            // Path 2 active on Adreno host
            val cfg = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = true,
                activeTurnipDriverId = driverId,
                enableTurnipSysmemFallback = true,
                isAdrenoHost = true
            )
            assertTrue("Path 2 AdrenoTools HAL must activate: ${cfg.diagnosticSummary}", cfg.usingTurnipFallback)
            assertEquals(QemuProcessManager.TurnipLoaderBackend.ADRENOTOOLS_SHIM, cfg.loaderBackend)
            assertEquals(QemuProcessManager.TurnipDriverKind.ANDROID_HAL_ADRENOTOOLS, cfg.turnipIcdCapabilities?.driverKind)
            assertEquals(File(nativeDir, "libsnap_adrenotools_vk.so").absolutePath, cfg.cleanEnv["SNAPVM_DXVK_VULKAN_LIB"])
            assertEquals("${driverDir.absolutePath}/", cfg.cleanEnv["SNAPVM_ADRENOTOOLS_DRIVER_DIR"])
            assertEquals(turnipSo.name, cfg.cleanEnv["SNAPVM_ADRENOTOOLS_DRIVER_NAME"])
            assertEquals("${nativeDir.absolutePath}/", cfg.cleanEnv["SNAPVM_ADRENOTOOLS_HOOK_DIR"])
            val tmpDir = cfg.cleanEnv["SNAPVM_ADRENOTOOLS_TMP_DIR"]
            assertNotNull(tmpDir)
            assertTrue("SNAPVM_ADRENOTOOLS_TMP_DIR must end with '/'", tmpDir!!.endsWith("/"))
            assertTrue("SNAPVM_ADRENOTOOLS_TMP_DIR must exist", File(tmpDir).isDirectory)
            assertEquals("sysmem", cfg.cleanEnv["TU_DEBUG"])

            // CRITICAL recursion guard: NO vmvga_vk_loader shadowing and NO Khronos ICD env vars
            assertNull("Path 2 must never stage vmvga_vk_loader", cfg.loaderDir)
            assertFalse(
                "LD_LIBRARY_PATH must never contain vmvga_vk_loader under Path 2",
                cfg.cleanEnv["LD_LIBRARY_PATH"].orEmpty().contains("vmvga_vk_loader")
            )
            assertNull(cfg.cleanEnv["VK_ICD_FILENAMES"])
            assertNull(cfg.cleanEnv["VK_DRIVER_FILES"])
            assertNull(cfg.cleanEnv["VK_LOADER_DEBUG"])

            // SYSTEM_DEFAULT (Attempt 1) must strip all AdrenoTools and Turnip env vars
            val sysCfg = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                extraEnv = mapOf(
                    "SNAPVM_DXVK_VULKAN_LIB" to "/should/be/stripped.so",
                    "SNAPVM_ADRENOTOOLS_DRIVER_DIR" to "/should/be/stripped/",
                    "TU_DEBUG" to "sysmem"
                ),
                useVmvgaTurnipIcdFallback = false,
                activeTurnipDriverId = driverId,
                isAdrenoHost = true
            )
            assertFalse(sysCfg.usingTurnipFallback)
            assertEquals(QemuProcessManager.TurnipLoaderBackend.NONE, sysCfg.loaderBackend)
            assertNull(sysCfg.cleanEnv["SNAPVM_DXVK_VULKAN_LIB"])
            assertNull(sysCfg.cleanEnv["SNAPVM_ADRENOTOOLS_DRIVER_DIR"])
            assertNull(sysCfg.cleanEnv["SNAPVM_ADRENOTOOLS_DRIVER_NAME"])
            assertNull(sysCfg.cleanEnv["SNAPVM_ADRENOTOOLS_HOOK_DIR"])
            assertNull(sysCfg.cleanEnv["SNAPVM_ADRENOTOOLS_TMP_DIR"])
            assertNull(sysCfg.cleanEnv["TU_DEBUG"])
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun buildVmvgaAttemptEnvironment_classifiesAndSafelyFallsBackOnIncompatibleOrNonAdrenoDrivers() {
        val root = Files.createTempDirectory("snapvm_turnip_safeguards").toFile()
        try {
            val filesDir = File(root, "files").apply { mkdirs() }
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val sessionDir = File(root, "session").apply { mkdirs() }
            val nativeWithGenericOnly = File(root, "native_generic_only").apply { mkdirs() }
            File(nativeWithGenericOnly, "libvulkan_loader_generic.so").writeBytes(buildSyntheticElf64(pAlign = 0x4000L))
            val nativeWithFullStack = File(root, "native_full").apply { mkdirs() }
            stageAdrenoToolsNativeStack(nativeWithFullStack)
            File(nativeWithFullStack, "libvulkan_loader_generic.so").writeBytes(buildSyntheticElf64(pAlign = 0x4000L))

            // Case 1: Real ELF Android HAL Turnip driver (no vk_icdNegotiateLoaderICDInterfaceVersion)
            // when AdrenoTools shim is missing -> MUST NOT pass to libvulkan_loader_generic.so (-9 prevention)
            val halDir = File(filesDir, "custom_gpu_drivers/hal_only").apply { mkdirs() }
            val halSo = File(halDir, "vulkan.adreno.so").apply {
                writeBytes(
                    buildSyntheticElf64(
                        pAlign = 0x4000L,
                        embeddedAscii = "vk_icdGetInstanceProcAddr\u0000VK_KHR_surface\u0000VK_KHR_android_surface\u0000HMI\u0000"
                    )
                )
            }
            File(halDir, "freedreno_icd.json").writeText(
                """{"file_format_version":"1.0.0","ICD":{"library_path":"${halSo.absolutePath}","api_version":"1.3.0"}}"""
            )
            val missingShimCfg = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeWithGenericOnly.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = true,
                activeTurnipDriverId = "hal_only",
                isAdrenoHost = true
            )
            assertFalse("HAL driver must not fall through to Khronos generic loader", missingShimCfg.usingTurnipFallback)
            assertEquals(QemuProcessManager.TurnipLoaderBackend.NONE, missingShimCfg.loaderBackend)
            assertNull(missingShimCfg.cleanEnv["VK_ICD_FILENAMES"])
            assertNull(missingShimCfg.cleanEnv["SNAPVM_DXVK_VULKAN_LIB"])
            assertTrue(
                "Expected missing AdrenoTools stack reason: ${missingShimCfg.diagnosticSummary}",
                missingShimCfg.diagnosticSummary.contains("libsnap_adrenotools_vk.so")
            )

            // Case 2: Same Android HAL driver on non-Adreno host -> clean fallback to System Vulkan
            val nonAdrenoCfg = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeWithFullStack.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = true,
                activeTurnipDriverId = "hal_only",
                isAdrenoHost = false
            )
            assertFalse("Android HAL Turnip must not load on non-Adreno host", nonAdrenoCfg.usingTurnipFallback)
            assertEquals(QemuProcessManager.TurnipLoaderBackend.NONE, nonAdrenoCfg.loaderBackend)
            assertTrue(
                "Expected non-Adreno host reason: ${nonAdrenoCfg.diagnosticSummary}",
                nonAdrenoCfg.diagnosticSummary.contains("non-Adreno")
            )

            // Case 3: Real ELF lacking both Android HAL markers and vk_icdNegotiateLoaderICDInterfaceVersion -> INCOMPATIBLE
            val brokenDir = File(filesDir, "custom_gpu_drivers/broken_elf").apply { mkdirs() }
            val brokenSo = File(brokenDir, "libvulkan_broken.so").apply {
                writeBytes(
                    buildSyntheticElf64(
                        pAlign = 0x4000L,
                        embeddedAscii = "vk_icdGetInstanceProcAddr\u0000VK_KHR_surface\u0000"
                    )
                )
            }
            val brokenIcd = File(brokenDir, "freedreno_icd.json").apply {
                writeText("""{"file_format_version":"1.0.0","ICD":{"library_path":"${brokenSo.absolutePath}","api_version":"1.3.0"}}""")
            }
            val brokenCaps = QemuProcessManager.inspectTurnipIcdCapabilities(brokenIcd)
            assertNotNull(brokenCaps)
            assertEquals(QemuProcessManager.TurnipDriverKind.INCOMPATIBLE, brokenCaps!!.driverKind)
            val brokenCfg = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeWithFullStack.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = true,
                activeTurnipDriverId = "broken_elf",
                isAdrenoHost = true
            )
            assertFalse(brokenCfg.usingTurnipFallback)
            assertEquals(QemuProcessManager.TurnipLoaderBackend.NONE, brokenCfg.loaderBackend)
            assertTrue(
                "Expected missing vk_icdNegotiateLoaderICDInterfaceVersion reason: ${brokenCfg.diagnosticSummary}",
                brokenCfg.diagnosticSummary.contains("vk_icdNegotiateLoaderICDInterfaceVersion")
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun adrenoToolsShim_cmakeAndCiPackagingContractsAreWired() {
        val repoRoot = listOf(File("."), File("..")).firstOrNull {
            File(it, "app/src/main/cpp/CMakeLists.txt").isFile
        } ?: error("Unable to locate repository root")

        val cmakeText = File(repoRoot, "app/src/main/cpp/CMakeLists.txt").readText()
        assertTrue(cmakeText.contains("add_library(\n    snap_adrenotools_vk"))
        assertTrue(cmakeText.contains("snap_adrenotools_vk.cpp"))
        assertTrue(cmakeText.contains("max-page-size=16384"))

        val shimCpp = File(repoRoot, "app/src/main/cpp/snap_adrenotools_vk.cpp").readText()
        assertTrue(shimCpp.contains("adrenotools_open_libvulkan"))
        assertTrue(shimCpp.contains("SNAPVM_ADRENOTOOLS_DRIVER_DIR"))
        assertTrue(shimCpp.contains("/system/lib64/libvulkan.so"))
        assertTrue(shimCpp.contains("backend=adrenotools_turnip"))
        assertTrue(shimCpp.contains("backend=system_vulkan_fallback"))

        val requiredVkExports = listOf(
            "vkGetInstanceProcAddr",
            "vkGetDeviceProcAddr",
            "vkEnumerateInstanceVersion",
            "vkCreateInstance",
            "vkDestroyInstance",
            "vkEnumerateInstanceExtensionProperties",
            "vkEnumerateInstanceLayerProperties",
            "vkEnumeratePhysicalDevices",
            "vkEnumeratePhysicalDeviceGroups",
            "vkEnumerateDeviceExtensionProperties",
            "vkEnumerateDeviceLayerProperties",
            "vkGetPhysicalDeviceProperties",
            "vkGetPhysicalDeviceProperties2",
            "vkGetPhysicalDeviceFeatures",
            "vkGetPhysicalDeviceFeatures2",
            "vkGetPhysicalDeviceQueueFamilyProperties",
            "vkGetPhysicalDeviceQueueFamilyProperties2",
            "vkGetPhysicalDeviceMemoryProperties",
            "vkGetPhysicalDeviceMemoryProperties2",
            "vkGetPhysicalDeviceFormatProperties",
            "vkGetPhysicalDeviceFormatProperties2",
            "vkGetPhysicalDeviceImageFormatProperties",
            "vkGetPhysicalDeviceImageFormatProperties2",
            "vkGetPhysicalDeviceSparseImageFormatProperties",
            "vkGetPhysicalDeviceSparseImageFormatProperties2",
            "vkGetPhysicalDeviceExternalBufferProperties",
            "vkGetPhysicalDeviceExternalFenceProperties",
            "vkGetPhysicalDeviceExternalSemaphoreProperties",
            "vkCreateDevice",
            "vkDestroyDevice",
            "vkCreateAndroidSurfaceKHR",
            "vkCreateHeadlessSurfaceEXT",
            "vkDestroySurfaceKHR",
            "vkGetPhysicalDeviceSurfaceSupportKHR",
            "vkGetPhysicalDeviceSurfaceCapabilitiesKHR",
            "vkGetPhysicalDeviceSurfaceFormatsKHR",
            "vkGetPhysicalDeviceSurfacePresentModesKHR"
        )
        requiredVkExports.forEach { sym ->
            val exportRegex = Regex("""SNAP_VK_EXPORT\s+\S+\s+$sym\s*\(""")
            assertTrue(
                "snap_adrenotools_vk.cpp must export $sym via SNAP_VK_EXPORT",
                exportRegex.containsMatchIn(shimCpp)
            )
        }

        val buildYml = File(repoRoot, ".github/workflows/build.yml").readText()
        assertTrue(buildYml.contains("lib/arm64-v8a/libsnap_adrenotools_vk.so"))
        assertTrue(buildYml.contains("base/lib/arm64-v8a/libsnap_adrenotools_vk.so"))
        assertTrue(buildYml.contains("verify_elf64_16kb"))
        assertTrue(buildYml.contains("verify_elf64_dynsym_exports"))
        assertTrue(buildYml.contains("\"vkEnumerateDeviceExtensionProperties\""))

        val prePush = File(repoRoot, "scripts/verify_pre_push.sh").readText()
        assertTrue(prePush.contains("app/src/main/cpp/snap_adrenotools_vk.cpp"))
    }

    @Test
    fun elfValidator_gates16KbAlignmentByFlagWhileAlwaysRejectingGlibc() {
        val tempDir = Files.createTempDirectory("snapvm_elf_4k_gate").toFile()
        try {
            val arm64Bionic4k = File(tempDir, "libvulkan_freedreno_4k.so").apply {
                writeBytes(buildSyntheticElf64(eMachine = 183, pAlign = 0x1000L))
            }
            val arm64Glibc4k = File(tempDir, "libvulkan_glibc_4k.so").apply {
                writeBytes(buildSyntheticElf64(eMachine = 183, pAlign = 0x1000L, embeddedAscii = "libc.so.6\u0000"))
            }

            // Strict 16 KB mode (default): rejects 4 KB driver
            val strictAudit = QemuElf16KbInspector.validateAndroidVulkanDriverSo(arm64Bionic4k, require16KbAlignment = true)
            assertFalse(strictAudit.isValid)
            assertFalse(strictAudit.is16KbAligned)

            // 4 KB host kernel mode: accepts valid ARM64 Bionic 4 KB driver
            val kernel4kAudit = QemuElf16KbInspector.validateAndroidVulkanDriverSo(arm64Bionic4k, require16KbAlignment = false)
            assertTrue("Valid ARM64 Bionic 4 KB driver must be accepted on 4 KB kernel: ${kernel4kAudit.reason}", kernel4kAudit.isValid)
            assertTrue(kernel4kAudit.isArm64)

            // Desktop glibc driver is ALWAYS rejected even on 4 KB host kernel
            val glibcAudit = QemuElf16KbInspector.validateAndroidVulkanDriverSo(arm64Glibc4k, require16KbAlignment = false)
            assertFalse(glibcAudit.isValid)
            assertTrue(glibcAudit.hasForbiddenDesktopLibc)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun thermalGovernor_dampsSpikesEnforcesDwellAndKeepsBatteryGuardImmediate() {
        // 1. EMA damps a 1-second 78°C spike from 68°C baseline -> 71.5°C (< 82°C default threshold)
        val ema1 = ThermalThrottleGovernor.smoothSocTempC(previousEmaC = 68f, rawSocTempC = 78f)
        assertEquals(71.5f, ema1, 0.05f)
        assertTrue(ema1 < ThermalThrottleGovernor.DEFAULT_THRESHOLD_C)

        // 2. Sustained SoC >= 75°C requires 3 consecutive ticks before triggering
        var hotTicks = 0
        hotTicks = ThermalThrottleGovernor.updateConsecutiveHotTicks(hotTicks, 76f, 75f)
        assertEquals(1, hotTicks)
        assertFalse(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 76f,
                thresholdC = 75f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_NONE,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
                batteryTempC = 36f,
                consecutiveSocHotTicks = hotTicks
            )
        )
        hotTicks = ThermalThrottleGovernor.updateConsecutiveHotTicks(hotTicks, 76.5f, 75f)
        assertEquals(2, hotTicks)
        assertFalse(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 76.5f,
                thresholdC = 75f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_NONE,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
                batteryTempC = 36f,
                consecutiveSocHotTicks = hotTicks
            )
        )
        hotTicks = ThermalThrottleGovernor.updateConsecutiveHotTicks(hotTicks, 77f, 75f)
        assertEquals(3, hotTicks)
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 77f,
                thresholdC = 75f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_NONE,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
                batteryTempC = 36f,
                consecutiveSocHotTicks = hotTicks
            )
        )

        // 3. Battery hard guard (48°C) and OS SEVERE trigger IMMEDIATELY even with 0 SoC hot ticks
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 50f,
                thresholdC = 75f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_NONE,
                batteryTempC = 48.0f,
                consecutiveSocHotTicks = 0
            )
        )
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = false,
                currentTempC = 50f,
                thresholdC = 75f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_SEVERE,
                batteryTempC = 36f,
                consecutiveSocHotTicks = 0
            )
        )

        // 4. Minimum 15s dwell time prevents 1-2s unthrottle flapping even if SoC cools to 65°C
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 65f,
                thresholdC = 75f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_NONE,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
                batteryTempC = 35f,
                consecutiveSocHotTicks = 0,
                nowMs = 102_000L,
                lastTransitionMs = 100_000L,
                minDwellMs = ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS,
                osThermalReleaseMaxCode = PowerManager.THERMAL_STATUS_LIGHT
            )
        )

        // 5. After 15s dwell, still holds if OS thermal is MODERATE (requires <= LIGHT) or SoC > 70°C (5°C hysteresis)
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 68f,
                thresholdC = 75f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_MODERATE,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
                batteryTempC = 35f,
                consecutiveSocHotTicks = 0,
                nowMs = 120_000L,
                lastTransitionMs = 100_000L,
                minDwellMs = ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS,
                osThermalReleaseMaxCode = PowerManager.THERMAL_STATUS_LIGHT
            )
        )
        assertTrue(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 71.5f,
                thresholdC = 75f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_LIGHT,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
                batteryTempC = 35f,
                consecutiveSocHotTicks = 0,
                nowMs = 120_000L,
                lastTransitionMs = 100_000L,
                minDwellMs = ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS,
                osThermalReleaseMaxCode = PowerManager.THERMAL_STATUS_LIGHT
            )
        )

        // 6. Releases cleanly once dwell elapsed (>=15s), SoC <= 70°C, battery <= 46°C, and OS <= LIGHT
        assertFalse(
            ThermalThrottleGovernor.evaluateShouldThrottle(
                enabled = true,
                currentlyThrottled = true,
                currentTempC = 69.5f,
                thresholdC = 75f,
                thermalStatusCode = PowerManager.THERMAL_STATUS_LIGHT,
                hysteresisC = ThermalThrottleGovernor.SOC_HYSTERESIS_C,
                batteryTempC = 38f,
                consecutiveSocHotTicks = 0,
                nowMs = 120_000L,
                lastTransitionMs = 100_000L,
                minDwellMs = ThermalThrottleGovernor.MIN_THROTTLE_DWELL_MS,
                osThermalReleaseMaxCode = PowerManager.THERMAL_STATUS_LIGHT
            )
        )
    }

    @Test
    fun thermalGovernor_audioThreadsAreProtectedDuringThrottle() {
        val audioComms = listOf("snap_aaudio_push", "AAudio", "audio_out", "snd-pcm", "hda-duplex", "pulse_sink")
        audioComms.forEach { comm ->
            assertTrue("Expected audio thread comm '$comm' to be protected", QemuProcessManager.isAudioThreadComm(comm))
        }
        val nonAudioComms = listOf("CPU 0/KVM", "qemu-system-x86", "worker", "qge_tx", "vk_present", "", "   ")
        nonAudioComms.forEach { comm ->
            assertFalse("Expected non-audio comm '$comm' NOT to be excluded", QemuProcessManager.isAudioThreadComm(comm))
        }
        assertFalse(QemuProcessManager.isAudioThreadComm(null))

        val tempTaskDir = Files.createTempDirectory("snapvm_task_dir_").toFile()
        try {
            val threadMap = linkedMapOf(
                1001 to "qemu-system-x86\n",
                1002 to "CPU 0/TCG\n",
                1003 to "snap_aaudio_push\n",
                1004 to "audio_out\n",
                1005 to "snd-pcm\n",
                1006 to "hda-duplex\n",
                1007 to "pulse_sink\n",
                1008 to "qge_tx\n"
            )
            threadMap.forEach { (tid, comm) ->
                val tidDir = File(tempTaskDir, tid.toString()).apply { mkdirs() }
                File(tidDir, "comm").writeText(comm)
            }

            val throttledTids = mutableListOf<Int>()
            val protectedResult = QemuProcessManager.applyPriorityToTaskThreads(
                taskDir = tempTaskDir,
                fallbackPid = 1001,
                nicePriority = 10,
                protectAudioThreads = true,
                applyNice = { tid, nice ->
                    assertEquals(10, nice)
                    throttledTids += tid
                }
            )
            assertEquals(3, protectedResult.updatedCount)
            assertEquals(5, protectedResult.protectedAudioCount)
            assertEquals(setOf(1001, 1002, 1008), throttledTids.toSet())

            val allTids = mutableListOf<Int>()
            val unprotectedResult = QemuProcessManager.applyPriorityToTaskThreads(
                taskDir = tempTaskDir,
                fallbackPid = 1001,
                nicePriority = 0,
                protectAudioThreads = false,
                applyNice = { tid, _ -> allTids += tid }
            )
            assertEquals(threadMap.size, unprotectedResult.updatedCount)
            assertEquals(0, unprotectedResult.protectedAudioCount)
            assertEquals(threadMap.keys, allTids.toSet())
        } finally {
            tempTaskDir.deleteRecursively()
        }
    }
}
