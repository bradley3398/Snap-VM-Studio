package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuPreFlightStatus
import com.ruralerides.snapvm.engine.SnappyActionExecutor
import com.ruralerides.snapvm.engine.SnappyAiOrchestrator
import com.ruralerides.snapvm.engine.SnappyCloudClient
import com.ruralerides.snapvm.engine.SnappyContextPacker
import com.ruralerides.snapvm.engine.SnappyVmFeaturePack
import com.ruralerides.snapvm.engine.WineContainerConfig
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineEngineFutureGuard
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VmAiAndFeaturePackTest {

    @After
    fun tearDown() {
        SnappyCloudClient.transportOverride = null
        SnappyAiOrchestrator.clearCrashLoopHistory()
    }

    private fun sampleVm(
        id: Int = 7,
        name: String = "Ubuntu Studio",
        osFamily: String = "Linux",
        architecture: String = QemuCommandBuilder.ARCH_AARCH64,
        cpuCores: Int = 4,
        ramLimitMb: Int = 3072,
        vgaCard: String = "virtio-gpu-pci",
        gpuAccelMode: String = "VIRGL_OPENGL_ES",
        ioThreadEnabled: Boolean = true,
        diskCacheMode: String = "writeback",
        primaryImageFormat: String = "QCOW2"
    ): VirtualMachineEntity = VirtualMachineEntity(
        id = id,
        name = name,
        osFamily = osFamily,
        architecture = architecture,
        cpuCores = cpuCores,
        ramLimitMb = ramLimitMb,
        primaryImageUri = "content://disk/ubuntu.qcow2",
        primaryImageName = "ubuntu.qcow2",
        primaryImageFormat = primaryImageFormat,
        primaryImageSizeBytes = 10L * 1024L * 1024L * 1024L,
        vgaCard = vgaCard,
        gpuAccelMode = gpuAccelMode,
        ioThreadEnabled = ioThreadEnabled,
        diskCacheMode = diskCacheMode
    )

    private fun createHealthyPrefix(parent: File, name: String = "wine_prefix"): File {
        val prefix = File(parent, name).apply { mkdirs() }
        val regBody = "WINE REGISTRY Version 2\n#arch=win64\n" + "\"K\"=\"V\"\n".repeat(7500)
        File(prefix, "system.reg").writeText(regBody)
        File(prefix, "user.reg").writeText("WINE REGISTRY Version 2\n#arch=win64\n")
        File(prefix, "drive_c/windows/system32").mkdirs()
        File(prefix, "drive_c/windows/syswow64").mkdirs()
        return prefix
    }

    @Test
    fun `SnappyCloudClient checkApiOnlineStatus enforces Spark-plan Gemini Developer API and rejects AQ keys`() = runBlocking {
        // 1. NoKeyConfigured when keyChain is explicitly empty
        val noKey = SnappyCloudClient.checkApiOnlineStatus(explicitKeyChain = emptyList())
        assertTrue(noKey is SnappyCloudClient.ApiOnlineStatus.NoKeyConfigured)
        assertFalse(noKey.isOnline)

        // 2. AQ.* Vertex AI Express keys are blocked by Spark Plan policy with AuthError(403)
        SnappyCloudClient.transportOverride = { _, _, _ ->
            SnappyCloudClient.HttpAttemptResult(200, """{"candidates":[]}""", gatewayUsed = "Gemini Developer API (Spark Free Tier)")
        }
        val aqBlocked = SnappyCloudClient.checkApiOnlineStatus(
            explicitKeyChain = listOf("user_override" to "AQ.FakeVertexExpressTestKey123456")
        )
        assertTrue("AQ.* Blaze keys must be blocked under Spark Plan policy", aqBlocked is SnappyCloudClient.ApiOnlineStatus.AuthError)
        assertEquals(403, (aqBlocked as SnappyCloudClient.ApiOnlineStatus.AuthError).httpCode)
        assertFalse(aqBlocked.isOnline)

        // 3. HTTP 200 with AIza* key -> Online + Gemini Developer API (Spark Free Tier)
        val geminiOnline = SnappyCloudClient.checkApiOnlineStatus(
            explicitKeyChain = listOf("primary" to "AIzaSyFakeGeminiKeyForTest123456")
        )
        assertTrue(geminiOnline is SnappyCloudClient.ApiOnlineStatus.Online)
        geminiOnline as SnappyCloudClient.ApiOnlineStatus.Online
        assertEquals("Gemini Developer API (Spark Free Tier)", geminiOnline.endpointType)
        assertTrue(geminiOnline.latencyMs > 0L)
        assertTrue(geminiOnline.isOnline)

        // 4. HTTP 429 -> RateLimited
        SnappyCloudClient.transportOverride = { _, _, _ ->
            SnappyCloudClient.HttpAttemptResult(429, "", "Too Many Requests")
        }
        val rateLimited = SnappyCloudClient.checkApiOnlineStatus(
            explicitKeyChain = listOf("primary" to "AIzaSyFakeGeminiKeyForTest123456")
        )
        assertTrue(rateLimited is SnappyCloudClient.ApiOnlineStatus.RateLimited)
        assertEquals(429, (rateLimited as SnappyCloudClient.ApiOnlineStatus.RateLimited).httpCode)

        // 5. HTTP 401 and HTTP 403 -> AuthError
        SnappyCloudClient.transportOverride = { _, _, _ ->
            SnappyCloudClient.HttpAttemptResult(401, "", "Unauthorized")
        }
        val auth401 = SnappyCloudClient.checkApiOnlineStatus(
            explicitKeyChain = listOf("primary" to "AIzaSyFakeGeminiKeyForTest123456")
        )
        assertTrue(auth401 is SnappyCloudClient.ApiOnlineStatus.AuthError)
        assertEquals(401, (auth401 as SnappyCloudClient.ApiOnlineStatus.AuthError).httpCode)

        SnappyCloudClient.transportOverride = { _, _, _ ->
            SnappyCloudClient.HttpAttemptResult(403, "", "Forbidden")
        }
        val auth403 = SnappyCloudClient.checkApiOnlineStatus(
            explicitKeyChain = listOf("primary" to "AIzaSyFakeGeminiKeyForTest123456")
        )
        assertTrue(auth403 is SnappyCloudClient.ApiOnlineStatus.AuthError)
        assertEquals(403, (auth403 as SnappyCloudClient.ApiOnlineStatus.AuthError).httpCode)

        // 6. HTTP 0 -> Offline
        SnappyCloudClient.transportOverride = { _, _, _ ->
            SnappyCloudClient.HttpAttemptResult(0, "", "SocketTimeoutException")
        }
        val offline = SnappyCloudClient.checkApiOnlineStatus(
            explicitKeyChain = listOf("primary" to "AIzaSyFakeGeminiKeyForTest123456")
        )
        assertTrue(offline is SnappyCloudClient.ApiOnlineStatus.Offline)
        assertFalse(offline.isOnline)
    }

    @Test
    fun `SnappyContextPacker builds VM hypervisor JSON and redacts keys and personal paths`() {
        val input = SnappyContextPacker.TelemetryInput(
            containerId = 7,
            containerName = "Win11 VM /storage/emulated/0/ISOs",
            isVmMode = true,
            vmArchitecture = QemuCommandBuilder.ARCH_X86_64,
            vmOsFamily = "Windows",
            vmEngineType = "QEMU",
            vmCpuCores = 4,
            vmRamLimitMb = 4096,
            vmGpuAccelMode = "VIRTIO_2D",
            vmVgaCard = "ramfb",
            vmBootloaderMode = "UEFI_EDK2",
            vmStorageController = "virtio-scsi",
            vmNicModel = "virtio-net-pci",
            vmPortForwards = "tcp::2222-:22",
            vmVncConnected = true,
            vmSerialTail = listOf("boot OK using AIzaSyTestSecretKey9876543210"),
            vmHealthFindings = listOf("Checked AQ.VertexKeySecret1234567890 in /storage/emulated/0/vm"),
            wineLogLines = listOf("qemu error: key AIzaSySecretKey1122334455 at /storage/emulated/0/disk.qcow2")
        )

        val json = SnappyContextPacker.buildSanitizedContextJson(input)
        assertEquals("VIRTUAL_MACHINE", json.optString("workspaceType"))
        assertTrue(json.has("vmHypervisor"))
        val hypervisor = json.getJSONObject("vmHypervisor")
        assertEquals("QEMU", hypervisor.optString("engine"))
        assertEquals(QemuCommandBuilder.ARCH_X86_64, hypervisor.optString("arch"))
        assertEquals("ramfb", hypervisor.optString("vgaCard"))
        assertTrue(hypervisor.optBoolean("vncConnected"))

        val raw = json.toString()
        assertFalse("Must redact AIza keys", raw.contains("AIzaSy"))
        assertFalse("Must redact AQ. keys", raw.contains("AQ.VertexKeySecret"))
        assertFalse("Must redact /storage/emulated/0", raw.contains("/storage/emulated/0"))
    }

    @Test
    fun `SnappyAiOrchestrator VM offline diagnostics and SnappyActionExecutor execute all VM playbooks cleanly`() = runBlocking {
        val tmp = Files.createTempDirectory("snapvm_vm_playbooks").toFile()
        try {
            val settings = SnappyContextPacker.SnappySettings(onlineModeEnabled = false)
            val baseTelemetry = SnappyContextPacker.TelemetryInput(
                containerId = 7,
                containerName = "TestVM",
                isVmMode = true,
                vmArchitecture = QemuCommandBuilder.ARCH_X86_64,
                vmOsFamily = "Windows",
                vmEngineType = "QEMU",
                vmCpuCores = 4,
                vmRamLimitMb = 4096,
                freeRamMb = 2048,
                vmGpuAccelMode = "VIRGL_OPENGL_ES",
                vmVgaCard = "virtio-gpu-gl-pci"
            )

            // 1. Offline VM triage branches
            val oomResp = SnappyAiOrchestrator.buildOfflineResponse("VM exited 137 OOM", baseTelemetry.copy(lastExitCode = 137), settings)
            assertTrue(oomResp.playbookSteps.any { it.actionId == SnappyAiOrchestrator.SnappyActionId.VM_LOWER_RAM_SAFE })

            val blackResp = SnappyAiOrchestrator.buildOfflineResponse("Black screen VGA glitch", baseTelemetry, settings)
            assertTrue(blackResp.playbookSteps.any { it.actionId == SnappyAiOrchestrator.SnappyActionId.VM_FALLBACK_SAFE_VGA })

            val xpResp = SnappyAiOrchestrator.buildOfflineResponse("Windows XP won't boot", baseTelemetry, settings)
            assertTrue(xpResp.playbookSteps.any { it.actionId == SnappyAiOrchestrator.SnappyActionId.VM_FIX_LEGACY_WINDOWS_XP })

            val socketResp = SnappyAiOrchestrator.buildOfflineResponse("VNC address already in use socket", baseTelemetry, settings)
            assertTrue(socketResp.playbookSteps.any { it.actionId == SnappyAiOrchestrator.SnappyActionId.VM_CLEAN_STALE_SOCKETS })

            val slowResp = SnappyAiOrchestrator.buildOfflineResponse("Slow disk I/O boot performance", baseTelemetry, settings)
            assertTrue(slowResp.playbookSteps.any { it.actionId == SnappyAiOrchestrator.SnappyActionId.VM_ENABLE_FAST_IO })
            assertTrue(slowResp.playbookSteps.any { it.actionId == SnappyAiOrchestrator.SnappyActionId.VM_ENABLE_HYPERV_ENLIGHTENMENTS })

            val wakeResp = SnappyAiOrchestrator.buildOfflineResponse("Guest screen is asleep, please wake", baseTelemetry, settings)
            assertTrue(wakeResp.playbookSteps.any { it.actionId == SnappyAiOrchestrator.SnappyActionId.VM_SEND_ACPI_WAKEUP })

            // 2. Execute all 10 VM_* playbooks via SnappyActionExecutor
            val staleSock = File(tmp, "qemu_sockets/qmp_7.sock").apply {
                parentFile?.mkdirs()
                writeText("stale")
            }
            val updates = mutableListOf<VirtualMachineEntity>()
            val callbackActions = mutableListOf<SnappyAiOrchestrator.SnappyActionId>()
            val vmStart = sampleVm(
                osFamily = "Windows",
                architecture = QemuCommandBuilder.ARCH_X86_64,
                ramLimitMb = 4096,
                vgaCard = "virtio-gpu-gl-pci",
                gpuAccelMode = "VIRGL_OPENGL_ES",
                ioThreadEnabled = false,
                diskCacheMode = "writethrough"
            ).copy(hyperVEnlightenments = false, virtioRngEnabled = false, useMemfdBackend = true)

            val execCtx = SnappyActionExecutor.ExecutionContext(
                context = null,
                filesDir = tmp,
                containerId = 7,
                containerName = vmStart.name,
                prefixDir = tmp,
                config = WineContainerConfig(containerId = 7),
                vmEntity = vmStart,
                hostSpecs = SnappyVmFeaturePack.fallbackHostSpecs(totalRamMb = 6144, cpuCoreCount = 8),
                recentLogLines = listOf("qemu-system-x86_64: cannot set up guest memory 'pc.ram': Cannot allocate memory"),
                onUpdateVmEntity = { updates += it },
                onVmActionCallback = { actionId, _ ->
                    callbackActions += actionId
                    true to "Executed ${actionId.name}"
                }
            )

            val vmActions = listOf(
                SnappyAiOrchestrator.SnappyActionId.VM_ENABLE_FAST_IO,
                SnappyAiOrchestrator.SnappyActionId.VM_ENABLE_HYPERV_ENLIGHTENMENTS,
                SnappyAiOrchestrator.SnappyActionId.VM_LOWER_RAM_SAFE,
                SnappyAiOrchestrator.SnappyActionId.VM_FALLBACK_SAFE_VGA,
                SnappyAiOrchestrator.SnappyActionId.VM_FIX_LAST_CRASH,
                SnappyAiOrchestrator.SnappyActionId.VM_AUTO_OPTIMIZE,
                SnappyAiOrchestrator.SnappyActionId.VM_FIX_LEGACY_WINDOWS_XP,
                SnappyAiOrchestrator.SnappyActionId.VM_CLEAN_STALE_SOCKETS,
                SnappyAiOrchestrator.SnappyActionId.VM_QMP_BALLOON_RECLAIM,
                SnappyAiOrchestrator.SnappyActionId.VM_SEND_ACPI_WAKEUP
            ).map { SnappyAiOrchestrator.PlaybookStep(it, it.title) }

            val res = SnappyActionExecutor.executePlaybook(execCtx, vmActions)
            assertTrue(res.summary, res.success)
            assertNotNull(res.updatedVmEntity)
            assertFalse("Stale socket should be deleted by VM_CLEAN_STALE_SOCKETS", staleSock.exists())
            assertTrue("onUpdateVmEntity must be invoked", updates.size >= 6)
            assertEquals(
                setOf(
                    SnappyAiOrchestrator.SnappyActionId.VM_QMP_BALLOON_RECLAIM,
                    SnappyAiOrchestrator.SnappyActionId.VM_SEND_ACPI_WAKEUP
                ),
                callbackActions.toSet()
            )
            // After VM_FIX_LEGACY_WINDOWS_XP + VM_CLEAN_STALE_SOCKETS, verify legacy XP fields persisted
            val finalVm = res.updatedVmEntity!!
            assertEquals("SEABIOS_LEGACY", finalVm.bootloaderMode)
            assertEquals("ide", finalVm.storageController)
            assertFalse(finalVm.useUnixSocketVnc)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `SnappyVmFeaturePack Part A hypervisor utilities analyze, clean sockets, parse ports, check warm-boot & recommend specs`() {
        val tmp = Files.createTempDirectory("snapvm_part_a").toFile()
        try {
            val hostSpecs = SnappyVmFeaturePack.fallbackHostSpecs(totalRamMb = 6144, cpuCoreCount = 8)
            val heavyVm = sampleVm(
                osFamily = "Windows",
                architecture = QemuCommandBuilder.ARCH_X86_64,
                cpuCores = 12,
                ramLimitMb = 5500,
                ioThreadEnabled = false,
                diskCacheMode = "writethrough",
                primaryImageFormat = "RAW"
            ).copy(primaryImageName = "ubuntu.img", hyperVEnlightenments = false, virtioRngEnabled = false, customCliFlags = "-d guest_errors")

            val report = SnappyVmFeaturePack.analyzeVmHardwareBottlenecks(heavyVm, hostSpecs)
            assertTrue(report.score < 70)
            assertTrue(report.findings.any { it.area == "Memory Allocation" && it.severity == "CRITICAL" })
            assertTrue(report.findings.any { it.area == "Disk I/O Pipeline" })
            assertTrue(report.findings.any { it.area == "vCPU Oversubscription" })
            assertTrue(report.findings.any { it.area == "TCG Timer Overhead" })
            assertTrue(report.findings.any { it.area == "Boot Entropy" })

            val cliFlags = SnappyVmFeaturePack.explainQemuCommandLine(heavyVm)
            assertTrue(cliFlags.any { it.flag.contains("-smp 12") })
            assertTrue(cliFlags.any { it.flag == "Custom Flags" })

            // Stale socket cleanup
            val sock1 = File(tmp, "qemu_sockets/vnc_1.sock").apply { parentFile?.mkdirs(); writeText("x") }
            val lock1 = File(tmp, "tmp/qmp_2.lock").apply { parentFile?.mkdirs(); writeText("y") }
            val unrelated = File(tmp, "keep_me.txt").apply { writeText("keep") }
            val cleanRep = SnappyVmFeaturePack.scanAndCleanStaleSockets(tmp)
            assertEquals(2, cleanRep.scannedCount)
            assertEquals(2, cleanRep.removedCount)
            assertFalse(sock1.exists())
            assertFalse(lock1.exists())
            assertTrue(unrelated.exists())

            // Port forwarding & warm-boot checks & JSON export
            val pairs = SnappyVmFeaturePack.parsePortForwardPairs("tcp::2222-:22, udp::5353-:53")
            assertEquals(2, pairs.size)
            assertEquals(2222, pairs[0].second)
            assertEquals(22, pairs[0].third)

            assertFalse(SnappyVmFeaturePack.validateWarmBootReadiness(heavyVm, 0).ready)
            val qcowVm = heavyVm.copy(primaryImageFormat = "QCOW2", warmBootSnapshotTag = "desktop_ready")
            assertTrue(SnappyVmFeaturePack.validateWarmBootReadiness(qcowVm, 1).ready)
            assertTrue(SnappyVmFeaturePack.exportVmJsonSummary(qcowVm).contains("\"architecture\": \"x86_64\""))

            // AI Spec Recommendations across all target scenarios
            val win11 = SnappyVmFeaturePack.recommendVmSpecFromGoal("Run Windows 11 desktop", hostSpecs)
            assertFalse(win11.targetIsWineContainer)
            assertEquals(QemuCommandBuilder.ARCH_AARCH64, win11.architecture)

            val xp = SnappyVmFeaturePack.recommendVmSpecFromGoal("Play retro Windows XP app", hostSpecs)
            assertEquals("SEABIOS_LEGACY", xp.bootloaderMode)
            assertEquals("ide", xp.storageController)

            val steam = SnappyVmFeaturePack.recommendVmSpecFromGoal("Run Steam PC game DirectX 11 .exe", hostSpecs)
            assertTrue(steam.targetIsWineContainer)
            assertEquals(WineDxWrapperOption.DXVK_GPLASYNC, steam.wineDxWrapper)

            val ubuntu = SnappyVmFeaturePack.recommendVmSpecFromGoal("Ubuntu dev workstation docker", hostSpecs)
            assertEquals("Linux", ubuntu.osFamily)
            assertEquals("UEFI_EDK2", ubuntu.bootloaderMode)
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun `SnappyVmFeaturePack Part B log anomalies, frame pacing, command palette, readiness & prefs work cleanly`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()

        val anomalies = SnappyVmFeaturePack.extractLogAnomalies(
            listOf(
                "qemu: Cannot allocate memory (exit=137)",
                "vnc bind failed: Address already in use",
                "virgl egl context fail",
                "0124:err:module:import_dll VCRUNTIME140.dll not found",
                "Kernel panic - not syncing"
            )
        )
        assertEquals(5, anomalies.size)

        val pacing = SnappyVmFeaturePack.computeFramePacingSummary(listOf(60f, 58f, 30f, 59f, 61f, 60f, 57f, 60f, 62f, 59f, 58f, 60f, 61f, 60f, 59f, 60f, 60f, 59f, 61f, 58f))
        assertTrue(pacing.avgFps > 55f)
        assertTrue(pacing.onePercentLowFps <= pacing.avgFps)
        assertTrue(pacing.frameTimeMs in 14f..22f)
        assertTrue(pacing.stabilityPercent in 1..100)

        val fullPalette = SnappyVmFeaturePack.buildStudioCommandPalette()
        assertTrue(fullPalette.size >= 10)
        val aiPalette = SnappyVmFeaturePack.buildStudioCommandPalette("Latency")
        assertTrue(aiPalette.any { it.id == "action_check_api" })

        val preFlight = QemuPreFlightStatus(
            nativeLibraryDir = "/native",
            aarch64BinaryPath = "/native/libqemu_aarch64.so",
            aarch64BinaryExists = true,
            aarch64BinaryExecutable = true,
            x8664BinaryPath = "/native/libqemu_x86_64.so",
            x8664BinaryExists = true,
            x8664BinaryExecutable = true,
            i386BinaryPath = "/native/libqemu_i386.so",
            i386BinaryExists = false,
            i386BinaryExecutable = false,
            qemuImgBinaryPath = "/native/libqemu_img.so",
            qemuImgBinaryExists = true,
            kvmDeviceExists = false,
            kvmAccessible = false,
            recommendedAccel = "tcg",
            virglServerExists = true
        )
        val readiness = SnappyVmFeaturePack.buildSubsystemReadinessReport(
            preFlight = preFlight,
            wineInstalled = true,
            turnipReady = true,
            apiStatus = SnappyCloudClient.ApiOnlineStatus.Online(42L, SnappyCloudClient.MODEL_GEMINI_3_1_FLASH_LITE, "primary", "Gemini Developer API (Spark Free Tier)")
        )
        assertEquals(5, readiness.size)
        assertTrue(readiness.last().ok)

        // Favorites & Thermal Guard SharedPreferences persistence
        val initialFavs = SnappyVmFeaturePack.loadFavoriteIds(ctx)
        val afterToggle = SnappyVmFeaturePack.toggleFavoriteId(ctx, 99)
        assertEquals(!initialFavs.contains(99), afterToggle.contains(99))
        SnappyVmFeaturePack.toggleFavoriteId(ctx, 99)

        SnappyVmFeaturePack.saveThermalGuardC(ctx, 41.5f)
        assertEquals(41.5f, SnappyVmFeaturePack.loadThermalGuardC(ctx), 0.01f)
    }

    @Test
    fun `SnappyVmFeaturePack Part C Wine power suite manages disk breakdown, reg backups, Win ver, DPI, DLLs, fonts & history`() {
        val tmp = Files.createTempDirectory("snapvm_part_c").toFile()
        try {
            val prefix = createHealthyPrefix(tmp)
            File(prefix, "drive_c/Program Files/App/data.bin").apply { parentFile?.mkdirs(); writeBytes(ByteArray(2048)) }
            File(prefix, "drive_c/users/root/save.dat").apply { parentFile?.mkdirs(); writeBytes(ByteArray(1024)) }
            File(prefix, ".shader_cache/cache.bin").apply { parentFile?.mkdirs(); writeBytes(ByteArray(4096)) }

            val usage = SnappyVmFeaturePack.analyzeWinePrefixDiskUsage(prefix)
            assertTrue(usage.programFilesBytes >= 2048L)
            assertTrue(usage.usersBytes >= 1024L)
            assertTrue(usage.shaderAndTempBytes >= 4096L)
            assertTrue(usage.totalBytes > 0L)

            // Registry backups + restore
            val backupDir = File(prefix, "${WineEngineFutureGuard.REG_BACKUPS_DIR_NAME}/ckpt_1").apply { mkdirs() }
            File(backupDir, "user.reg").writeText("WINE REGISTRY Version 2\n#RESTORED_OK\n")
            val backups = SnappyVmFeaturePack.listWineRegistryBackups(prefix)
            assertEquals(1, backups.size)
            assertEquals("ckpt_1", backups.first().id)

            File(prefix, "user.reg").writeText("CORRUPT")
            val (restored, _) = SnappyVmFeaturePack.restoreWineRegistryBackup(prefix, "ckpt_1")
            assertTrue(restored)
            assertTrue(File(prefix, "user.reg").readText().contains("#RESTORED_OK"))

            // Windows Version & DPI read/write
            val cfg0 = WineContainerConfig(containerId = 3)
            val (winOk, cfgWin) = SnappyVmFeaturePack.writeWineWindowsVersion(tmp, prefix, cfg0, "win7")
            assertTrue(winOk)
            assertEquals("win7", cfgWin.windowsVersion)
            assertEquals("win7", SnappyVmFeaturePack.readWineWindowsVersion(prefix, cfgWin))

            val (dpiOk, cfgDpi) = SnappyVmFeaturePack.writeWineVirtualDesktopDpi(tmp, prefix, cfgWin, 144)
            assertTrue(dpiOk)
            assertEquals(144, cfgDpi.dpiScale)
            assertEquals(144, SnappyVmFeaturePack.readWineVirtualDesktopDpi(prefix, cfgDpi))

            // DLL overrides toggle & serialize
            val cfgDll1 = SnappyVmFeaturePack.toggleCommonWineDllOverride(cfgDpi, "msvcp140", "n,b")
            val cfgDll2 = SnappyVmFeaturePack.toggleCommonWineDllOverride(cfgDll1, "d3d9", "b")
            val serialized = SnappyVmFeaturePack.serializeDllOverrides(cfgDll2.customDllOverrides)
            assertTrue(serialized.contains("msvcp140=n,b"))
            assertTrue(serialized.contains("d3d9=b"))

            // Font audit
            val fontsDir = File(prefix, "drive_c/windows/Fonts").apply { mkdirs() }
            File(fontsDir, "LiberationSans-Regular.ttf").writeBytes(ByteArray(64))
            val fontAudit = SnappyVmFeaturePack.auditWineInstalledFonts(prefix)
            assertEquals(1, fontAudit.fontCount)
            assertTrue(fontAudit.hasCoreFonts)

            // Wine CMD history & crash log triage
            SnappyVmFeaturePack.recordWineCmdHistory(tmp, 3, "winecfg")
            SnappyVmFeaturePack.recordWineCmdHistory(tmp, 3, "regedit")
            assertEquals(listOf("regedit", "winecfg"), SnappyVmFeaturePack.loadWineCmdHistory(tmp, 3))

            SnappyVmFeaturePack.recordWineCrashEvent(tmp, 3, "game.exe", 0, "Should ignore exit 0")
            SnappyVmFeaturePack.recordWineCrashEvent(tmp, 3, "game.exe", 137, "39-bit OOM")
            val crashes = SnappyVmFeaturePack.loadWineCrashHistory(tmp, 3)
            assertEquals(1, crashes.size)
            assertEquals("game.exe", crashes.first().exeName)
            assertEquals(137, crashes.first().exitCode)
        } finally {
            tmp.deleteRecursively()
        }
    }
}
