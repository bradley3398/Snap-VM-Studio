package com.ruralerides.snapvm

import android.view.KeyEvent
import com.ruralerides.snapvm.engine.FrameEnduranceTracker
import com.ruralerides.snapvm.engine.PhysicalShortcutCapturePolicy
import com.ruralerides.snapvm.engine.ProtonRuntimeAuditor
import com.ruralerides.snapvm.engine.SnapDiagnosticExportEngine
import com.ruralerides.snapvm.engine.SnapExternalDisplayManager
import com.ruralerides.snapvm.engine.SnapProfileSharingEngine
import com.ruralerides.snapvm.engine.SnapResourceFocusEngine
import com.ruralerides.snapvm.engine.SnapResumableDownloadEngine
import com.ruralerides.snapvm.engine.SnapStorageHygieneEngine
import com.ruralerides.snapvm.engine.SnapUxModeAndAutoDefaultsEngine
import com.ruralerides.snapvm.engine.VulkanCapabilityProber
import com.ruralerides.snapvm.engine.WinePeAutopsyEngine
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.ui.components.SnapTouchLayoutStore
import com.ruralerides.snapvm.ui.components.TouchOverlayButton
import com.ruralerides.snapvm.ui.components.TouchOverlayLayoutConfig
import com.ruralerides.snapvm.ui.components.TouchOverlayPreset
import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

/**
 * Unmocked JVM unit test suite for the Flagship Endurance, UX, Storage, Input & Ecosystem Master Pass
 * plus live device error-log regression guards.
 */
class FlagshipEnduranceAndEcosystemTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // -----------------------------------------------------------------------------------------
    // PHASE 1: Thermal Endurance, 1% Low Telemetry, Adaptive Idle Power & Screen-Off Auto-Pause
    // -----------------------------------------------------------------------------------------

    @Test
    fun frameEnduranceTracker_computesAvgAndOnePercentLowAndAdaptiveIdleStepDown() {
        val tracker = FrameEnduranceTracker(windowSize = 120)
        val t0 = 10_000_000_000L
        tracker.reset(t0)

        // Record 99 smooth 60 FPS frames (~16.67 ms) and 1 hitch frame (50.0 ms = 20 FPS 1% low)
        var now = t0
        repeat(99) {
            tracker.recordActivity(nowNs = now, isUserInput = false)
            tracker.recordFrameDurationMs(16.67f, nowNs = now)
            now += 16_670_000L
        }
        // Simulate input-to-blit latency of 12 ms on the 100th frame (exact 50ms hitch frame)
        tracker.recordActivity(nowNs = now, isUserInput = true)
        tracker.recordFrameDurationMs(50.0f, nowNs = now + 12_000_000L)

        val activeSnap = tracker.snapshot(nowNs = now + 20_000_000L)
        assertTrue("Avg FPS should be near 58-60 (got ${activeSnap.avgFps})", activeSnap.avgFps in 55f..62f)
        assertTrue("1% Low FPS should reflect 50ms hitch near 20 FPS (got ${activeSnap.onePercentLowFps})", activeSnap.onePercentLowFps in 18f..22f)
        assertTrue("Input-to-Blit latency should be recorded (~12ms, got ${activeSnap.inputToBlitLatencyMs})", activeSnap.inputToBlitLatencyMs in 8f..16f)
        assertFalse("Should be active right after dirty rect", activeSnap.isIdleThrottled)

        // Advance clock by 2.0 seconds with no dirty rect or user input -> must step down to 3 Hz idle!
        val idleNow = now + 2_000_000_000L
        assertTrue("Should enter visual idle after >1.5s", tracker.isVisuallyIdle(idleNow))
        val idleIntervalNs = tracker.resolvePresentIntervalNs(16_666_666L, nowNs = idleNow)
        assertEquals(FrameEnduranceTracker.IDLE_PRESENT_INTERVAL_NS, idleIntervalNs)
        assertEquals("IDLE (3 Hz)", tracker.snapshot(idleNow).powerStateLabel)

        // First touch/dirty event wakes immediately back to full 60 Hz!
        tracker.recordActivity(nowNs = idleNow + 1_000_000L, isUserInput = true)
        assertFalse("Touch must wake immediately from idle", tracker.isVisuallyIdle(idleNow + 2_000_000L))
        assertEquals(16_666_666L, tracker.resolvePresentIntervalNs(16_666_666L, nowNs = idleNow + 2_000_000L))
    }

    @Test
    fun resourceFocusEngine_screenOffAutoPauseInvokesQmpPauseAndResumeCallbacks() {
        val pausedCalls = AtomicInteger(0)
        val resumedCalls = AtomicInteger(0)
        SnapResourceFocusEngine.setAutoPauseOnScreenOff(context = null, enabled = true)
        SnapResourceFocusEngine.registerQemuPauseResumeCallbacks(
            onPause = { pausedCalls.incrementAndGet(); true },
            onResume = { resumedCalls.incrementAndGet(); true }
        )
        try {
            SnapResourceFocusEngine.onScreenOffStateChanged(screenOff = true)
            assertEquals("Screen off must pause QEMU VM", 1, pausedCalls.get())
            assertTrue(SnapResourceFocusEngine.state.value.isScreenOffPaused)

            SnapResourceFocusEngine.onScreenOffStateChanged(screenOff = false)
            assertEquals("Screen unlock must resume QEMU VM", 1, resumedCalls.get())
            assertFalse(SnapResourceFocusEngine.state.value.isScreenOffPaused)

            val warnPill = SnapResourceFocusEngine.evaluateThermalHeadroomPill(0.96f, SnapResourceFocusEngine.ThermalLevel.SEVERE)
            assertNotNull("Thermal headroom >= 0.95 must emit Thermal Shield warning pill", warnPill)
        } finally {
            SnapResourceFocusEngine.registerQemuPauseResumeCallbacks(null, null)
        }
    }

    // -----------------------------------------------------------------------------------------
    // PHASE 2: Simple vs. Pro Mode & Hardware-Tier Smart Auto Defaults
    // -----------------------------------------------------------------------------------------

    @Test
    fun uxModeAndAutoDefaults_derivesLiteStandardUltraTiersAndQuickStartCards() {
        val lite = SnapUxModeAndAutoDefaultsEngine.deriveSmartAutoDefaults(
            totalRamMb = 4096,
            cpuCoreCount = 4,
            gpuFamily = VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS,
            syncMode = WineSyncAndTopologyEngine.ActiveSyncMode.ESYNC,
            socDisplayName = "Entry ARM64"
        )
        assertEquals(SnapUxModeAndAutoDefaultsEngine.HardwareTier.LITE, lite.hardwareTier)
        assertTrue("Lite QEMU RAM must stay conservative", lite.recommendedQemuRamMb <= 2048)

        val standard = SnapUxModeAndAutoDefaultsEngine.deriveSmartAutoDefaults(
            totalRamMb = 8192,
            cpuCoreCount = 8,
            gpuFamily = VulkanCapabilityProber.GpuFamily.MALI_IMMORTALIS,
            syncMode = WineSyncAndTopologyEngine.ActiveSyncMode.FSYNC,
            socDisplayName = "Dimensity Midrange"
        )
        assertEquals(SnapUxModeAndAutoDefaultsEngine.HardwareTier.STANDARD, standard.hardwareTier)

        val ultra = SnapUxModeAndAutoDefaultsEngine.deriveSmartAutoDefaults(
            totalRamMb = 16384,
            cpuCoreCount = 8,
            gpuFamily = VulkanCapabilityProber.GpuFamily.ADRENO_8XX,
            syncMode = WineSyncAndTopologyEngine.ActiveSyncMode.NTSYNC,
            socDisplayName = "Snapdragon 8 Elite"
        )
        assertEquals(SnapUxModeAndAutoDefaultsEngine.HardwareTier.ULTRA, ultra.hardwareTier)
        assertTrue("Ultra should recommend >= 4096 MB QEMU RAM", ultra.recommendedQemuRamMb >= 4096)

        val wineCard = SnapUxModeAndAutoDefaultsEngine.buildQuickStartCard(
            SnapUxModeAndAutoDefaultsEngine.WorkspaceEngine.WINE,
            ultra
        )
        assertTrue(wineCard.headline.isNotBlank())
        assertTrue(wineCard.primaryCtaLabel.isNotBlank())
    }

    // -----------------------------------------------------------------------------------------
    // PHASE 3: Resumable Downloader (Real Loopback HTTP Server) & Storage Hygiene Engine
    // -----------------------------------------------------------------------------------------

    @Test
    fun resumableDownloader_resumesRangePartAndFailsOverOnSha256Mismatch() {
        val payload = ByteArray(64 * 1024) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        val corruptPayload = ByteArray(64 * 1024) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }

        val refFile = File(tempFolder.root, "reference.bin").apply { writeBytes(payload) }
        val expectedSha = SnapResumableDownloadEngine.computeSha256Hex(refFile)

        // Spin up a real local loopback HTTP server with Range support + a corrupt mirror
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val rangeHeadersSeen = mutableListOf<String>()
        try {
            server.createContext("/corrupt") { ex ->
                ex.sendResponseHeaders(200, corruptPayload.size.toLong())
                ex.responseBody.use { it.write(corruptPayload) }
            }
            server.createContext("/good") { ex ->
                val rangeHeader = ex.requestHeaders.getFirst("Range")
                if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                    rangeHeadersSeen += rangeHeader
                    val start = rangeHeader.removePrefix("bytes=").substringBefore("-").toInt()
                    val slice = payload.copyOfRange(start, payload.size)
                    ex.responseHeaders.add("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                    ex.sendResponseHeaders(206, slice.size.toLong())
                    ex.responseBody.use { it.write(slice) }
                } else {
                    ex.sendResponseHeaders(200, payload.size.toLong())
                    ex.responseBody.use { it.write(payload) }
                }
            }
            server.start()
            val port = server.address.port

            // Test 1: HTTP Range resume from existing 16 KB .part file
            assertEquals("bytes=16384-", SnapResumableDownloadEngine.buildRangeRequestHeader(16384L))
            val resumedTarget = File(tempFolder.root, "resumed_pkg.tar.xz")
            val partFile = SnapResumableDownloadEngine.partFileFor(resumedTarget)
            partFile.writeBytes(payload.copyOfRange(0, 16384))

            val resumeResult = SnapResumableDownloadEngine.downloadWithResumeAndFailover(
                mirrors = listOf(
                    SnapResumableDownloadEngine.DownloadMirror("good", "Loopback Good", "http://127.0.0.1:$port/good")
                ),
                targetFile = resumedTarget,
                expectedSha256Hex = expectedSha,
                initialBackoffMs = 1L
            )
            assertTrue("Expected Success, got $resumeResult", resumeResult is SnapResumableDownloadEngine.DownloadResult.Success)
            val okResume = resumeResult as SnapResumableDownloadEngine.DownloadResult.Success
            assertEquals(16384L, okResume.resumedFromBytes)
            assertEquals(expectedSha, okResume.sha256Hex)
            assertEquals(payload.size.toLong(), resumedTarget.length())
            assertFalse(".part must be promoted/removed after success", partFile.exists())
            assertTrue("Loopback server must have received Range header", rangeHeadersSeen.contains("bytes=16384-"))

            // Test 2: Corrupt Mirror 1 SHA-256 mismatch -> deletes poisoned .part & fails over to Mirror 2
            val failoverTarget = File(tempFolder.root, "failover_pkg.tar.xz")
            val failoverResult = SnapResumableDownloadEngine.downloadWithResumeAndFailover(
                mirrors = listOf(
                    SnapResumableDownloadEngine.DownloadMirror("corrupt", "Corrupt Mirror", "http://127.0.0.1:$port/corrupt"),
                    SnapResumableDownloadEngine.DownloadMirror("good", "Healthy Mirror", "http://127.0.0.1:$port/good")
                ),
                targetFile = failoverTarget,
                expectedSha256Hex = expectedSha,
                maxRetriesPerMirror = 1,
                initialBackoffMs = 1L
            )
            assertTrue("Expected failover Success, got $failoverResult", failoverResult is SnapResumableDownloadEngine.DownloadResult.Success)
            val okFailover = failoverResult as SnapResumableDownloadEngine.DownloadResult.Success
            assertEquals("good", okFailover.mirrorId)
            assertEquals(expectedSha, okFailover.sha256Hex)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun storageHygieneEngine_scansVisualMapBuildsCompactPlanAndSweepsOrphans() {
        val filesDir = File(tempFolder.root, "files").apply { mkdirs() }
        val cacheDir = File(tempFolder.root, "cache").apply { mkdirs() }

        File(filesDir, "linux_debian/rootfs.img").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(4000)) }
        File(filesDir, "wine_prefix_1/system.reg").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(3000)) }
        val qcow2 = File(filesDir, "vms/win11/primary.qcow2").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(8000)) }
        File(cacheDir, "dxvk_shader_cache/game.dxvk-cache").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(2000)) }
        val orphanPart = File(filesDir, "downloads/interrupted.tar.xz.part").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(1500)) }
        val orphanCompact = File(filesDir, "vms/win11/primary.qcow2.compact.tmp").apply { writeBytes(ByteArray(500)) }

        val report = SnapStorageHygieneEngine.scanVisualStorageMap(filesDir, cacheDir)
        assertEquals(19_000L, report.totalBytes)
        assertEquals(4000L, report.sliceFor(SnapStorageHygieneEngine.StorageCategory.LINUX_CONTAINERS).bytes)
        assertEquals(3000L, report.sliceFor(SnapStorageHygieneEngine.StorageCategory.WINE_PREFIXES).bytes)
        assertEquals(8000L, report.sliceFor(SnapStorageHygieneEngine.StorageCategory.QEMU_VM_BUNDLES).bytes)
        assertEquals(2000L, report.sliceFor(SnapStorageHygieneEngine.StorageCategory.SHADER_AND_JIT_CACHES).bytes)
        assertEquals(2000L, report.sliceFor(SnapStorageHygieneEngine.StorageCategory.DOWNLOADS_AND_TEMP).bytes)
        assertEquals(2, report.orphanedTempCount)
        assertEquals(listOf(qcow2), report.compactableQcow2Files)

        // Verify deterministic atomic QCOW2 compaction plan
        val plan = SnapStorageHygieneEngine.buildQcow2CompactPlan(qcow2, "/lib/libqemu-img.so")
        assertEquals(listOf("/lib/libqemu-img.so", "convert", "-p", "-O", "qcow2", qcow2.absolutePath, plan.stagedCompactFile.absolutePath), plan.convertCommand)
        assertEquals(listOf("/lib/libqemu-img.so", "check", plan.stagedCompactFile.absolutePath), plan.verifyCommand)

        // Verify zero-copy SAF /proc/self/fd argument builder
        assertEquals(
            "file=/proc/self/fd/42,media=cdrom,readonly=on,if=ide",
            SnapStorageHygieneEngine.buildQemuDirectFdCdromDriveArg("/proc/self/fd/42")
        )

        // Verify orphan sweeper removes .part and .compact.tmp without touching active primary.qcow2
        val swept = SnapStorageHygieneEngine.sweepOrphanedTempAndPartFiles(filesDir, cacheDir)
        assertEquals(2, swept.deletedFiles)
        assertEquals(2000L, swept.reclaimedBytes)
        assertFalse(orphanPart.exists())
        assertFalse(orphanCompact.exists())
        assertTrue("Active QCOW2 disk must NEVER be deleted by orphan sweeper", qcow2.exists())
    }

    // -----------------------------------------------------------------------------------------
    // PHASE 4: Touch Controller JSON Round-Trip & External Monitor 16:9 / 21:9 Handoff
    // -----------------------------------------------------------------------------------------

    @Test
    fun touchControllerStore_roundTripsPerContainerJsonAndDispatchesX11Macros() {
        val filesDir = File(tempFolder.root, "touch_files").apply { mkdirs() }
        val custom = TouchOverlayLayoutConfig(
            containerId = "wine_prefix_7",
            preset = TouchOverlayPreset.FPS_WASD,
            opacity = 0.82f,
            scaleMultiplier = 1.15f,
            buttons = listOf(
                TouchOverlayButton("w", "W", "KEY_W", 0.18f, 0.52f, 60f, true),
                TouchOverlayButton("copy", "Copy", "MACRO_CTRL_C", 0.80f, 0.75f, 54f, false)
            )
        )

        val savedFile = SnapTouchLayoutStore.saveLayout(filesDir, custom)
        assertTrue(savedFile.isFile)

        val loaded = SnapTouchLayoutStore.loadLayout(filesDir, "wine_prefix_7")
        assertEquals("wine_prefix_7", loaded.containerId)
        assertEquals(TouchOverlayPreset.FPS_WASD, loaded.preset)
        assertEquals(0.82f, loaded.opacity, 0.01f)
        assertEquals(1.15f, loaded.scaleMultiplier, 0.01f)
        assertEquals(2, loaded.buttons.size)
        assertEquals(0.18f, loaded.buttons[0].xFraction, 0.001f)
        assertEquals("MACRO_CTRL_C", loaded.buttons[1].keyBinding)

        val sentKeys = mutableListOf<Pair<Int, Boolean>>()
        val sentMouse = mutableListOf<Pair<Int, Boolean>>()
        SnapTouchLayoutStore.dispatchBindingToX11("MACRO_CTRL_C", true, { s, d -> sentKeys += s to d }, { b, d -> sentMouse += b to d })
        SnapTouchLayoutStore.dispatchBindingToX11("MOUSE_RIGHT", true, { s, d -> sentKeys += s to d }, { b, d -> sentMouse += b to d })
        assertEquals(listOf(0xFFE3 to true, 0x0063 to true, 0x0063 to false, 0xFFE3 to false), sentKeys)
        assertEquals(listOf(3 to true), sentMouse)
    }

    @Test
    fun externalDisplayManager_selects16x9And21x9PresetsAndRestoresPhoneLayoutOnUnplug() {
        val fhd = SnapExternalDisplayManager.resolveExternalDisplayProfile(1920, 1080, 60f)
        assertEquals(SnapExternalDisplayManager.AspectProfile.STANDARD_16_9, fhd.aspectProfile)
        assertEquals(96, fhd.recommendedDpi)
        assertFalse(fhd.isUltrawide)

        val qhd = SnapExternalDisplayManager.resolveExternalDisplayProfile(2560, 1440, 120f)
        assertEquals(SnapExternalDisplayManager.AspectProfile.STANDARD_16_9, qhd.aspectProfile)
        assertEquals(120, qhd.recommendedDpi)

        val ultrawide = SnapExternalDisplayManager.resolveExternalDisplayProfile(3440, 1440, 100f)
        assertEquals(SnapExternalDisplayManager.AspectProfile.ULTRAWIDE_21_9, ultrawide.aspectProfile)
        assertEquals(120, ultrawide.recommendedDpi)
        assertTrue(ultrawide.isUltrawide)

        val attached = SnapExternalDisplayManager.onExternalDisplayAttached(ultrawide, currentPhoneTouchOverlayVisible = true)
        assertTrue(attached.externalDisplayConnected)
        assertTrue(attached.touchOverlayAutoCollapsed)
        assertTrue(attached.preferHardwarePointerCapture)

        val detached = SnapExternalDisplayManager.onExternalDisplayDetached()
        assertFalse(detached.externalDisplayConnected)
        assertFalse(detached.touchOverlayAutoCollapsed)
        assertTrue("Phone touch preference must be preserved across attach/detach", detached.savedPhoneTouchOverlayVisible)

        // Physical keyboard shortcut policy + Right-Ctrl + Shift escape chord
        val altTab = PhysicalShortcutCapturePolicy.evaluateKeyEvent(
            keyCode = KeyEvent.KEYCODE_TAB,
            metaState = KeyEvent.META_ALT_ON,
            captureEnabled = true
        )
        assertTrue(altTab is PhysicalShortcutCapturePolicy.ShortcutDecision.ForwardToGuest)

        val release = PhysicalShortcutCapturePolicy.evaluateKeyEvent(
            keyCode = KeyEvent.KEYCODE_SHIFT_LEFT,
            metaState = KeyEvent.META_CTRL_RIGHT_ON or KeyEvent.META_SHIFT_ON,
            captureEnabled = true
        )
        assertEquals(PhysicalShortcutCapturePolicy.ShortcutDecision.ReleaseCaptureChord, release)
    }

    // -----------------------------------------------------------------------------------------
    // PHASE 5: Privacy-Scrubbed Diagnostic ZIP & Schema-Validated .snapprofile.json Sharing
    // -----------------------------------------------------------------------------------------

    @Test
    fun diagnosticExportEngine_redactsAllSecretsInsideGeneratedZipEntries() {
        val outZip = File(tempFolder.root, "snapvm_test_diag.zip")
        val sensitiveLogs = listOf(
            "Authorization: Bearer super_secret_oauth_token_1234567890",
            "password=MyTopSecretPassword99! api_key=AIzaSyD1234567890abcdefghijkLMNOPQRS",
            "User email alice.smith@example.com logged in from ssid=\"HomePrivateWifi5G\"",
            "Opening /Users/alice/Documents/tax.pdf and C:\\Users\\Alice\\Desktop\\keys.txt",
            "USERNAME=alice_personal /storage/emulated/0/Documents/private_notes.txt"
        )
        val result = SnapDiagnosticExportEngine.buildSanitizedDiagnosticZip(
            outputZipFile = outZip,
            input = SnapDiagnosticExportEngine.DiagnosticBundleInput(
                deviceSummary = "Device=Pixel Test | Android=16",
                cpuTopologySummary = "8 cores (2Prime 6Perf)",
                vulkanProbeSummary = "Adreno 830",
                syncTierSummary = "NTSYNC",
                x11TransportSummary = "Unix MIT-SHM",
                frameEnduranceSummary = "AvgFPS=60.0 | 1%Low=54.2",
                containerConfigJson = """{"password":"LeakMe123","gpu":"Turnip"}""",
                recentLogLines = sensitiveLogs
            )
        )

        assertTrue(outZip.isFile && result.totalBytes > 0L)
        assertTrue("Expected redactions to be recorded", result.redactionCount >= 8)

        ZipFile(outZip).use { zf ->
            val allText = zf.entries().asSequence().joinToString("\n") { entry ->
                zf.getInputStream(entry).bufferedReader(Charsets.UTF_8).readText()
            }
            val forbiddenLeaks = listOf(
                "super_secret_oauth_token_1234567890",
                "MyTopSecretPassword99!",
                "AIzaSyD1234567890abcdefghijkLMNOPQRS",
                "alice.smith@example.com",
                "HomePrivateWifi5G",
                "LeakMe123",
                "alice_personal",
                "private_notes.txt",
                "/Users/alice/",
                "C:\\Users\\Alice\\"
            )
            forbiddenLeaks.forEach { secret ->
                assertFalse("Diagnostic ZIP leaked secret '$secret'!", allText.contains(secret))
            }
            assertTrue("Should preserve non-sensitive telemetry", allText.contains("Adreno 830"))
            assertTrue("Should preserve 1% Low FPS", allText.contains("1%Low=54.2"))
        }
    }

    @Test
    fun profileSharingEngine_roundTripsValidProfileShowsDiffAndRejectsMaliciousPayloads() {
        val base = SnapProfileSharingEngine.SnapAppProfile(
            profileId = "firefox_esr_fast",
            engineKind = SnapProfileSharingEngine.ProfileEngineKind.WINE,
            name = "Firefox ESR Fast",
            description = "Single-process anti-LMKD Gecko config",
            runtimeSlot = "bionic_vanilla_wine_x86_64",
            gpuBackend = "System Vulkan",
            dxWrapper = "dxvk",
            cpuCoreCount = 6,
            ramMb = 4096,
            resolutionWidth = 1280,
            resolutionHeight = 720,
            syncMode = "FSYNC",
            safeEnvVars = mapOf(
                "MOZ_FORCE_DISABLE_E10S" to "1",
                "SECRET_TOKEN" to "should_be_stripped_on_export"
            ),
            commandArgs = listOf("-no-remote")
        )

        val json = SnapProfileSharingEngine.exportProfileToJson(base)
        assertFalse("Export must strip sensitive env keys", json.contains("SECRET_TOKEN"))

        val imported = SnapProfileSharingEngine.importProfileFromJson(json)
        assertTrue("Expected Valid import, got $imported", imported is SnapProfileSharingEngine.ProfileImportResult.Valid)
        val valid = (imported as SnapProfileSharingEngine.ProfileImportResult.Valid).profile
        assertEquals("firefox_esr_fast", valid.profileId)
        assertEquals(6, valid.cpuCoreCount)
        assertEquals("1", valid.safeEnvVars["MOZ_FORCE_DISABLE_E10S"])

        // Preview diff against modified profile
        val updated = valid.copy(ramMb = 6144, gpuBackend = "Turnip")
        val diff = SnapProfileSharingEngine.buildImportPreviewDiff(valid, updated)
        assertTrue(diff.hasChanges)
        assertTrue(diff.changedFields.any { it.fieldName == "RAM (MB)" && it.incomingValue == "6144" })

        // Reject shell injection & malformed JSON & bad schemaVersion
        val shellInjected = json.replace("\"-no-remote\"", "\"-no-remote; rm -rf /\"")
        assertTrue(SnapProfileSharingEngine.importProfileFromJson(shellInjected) is SnapProfileSharingEngine.ProfileImportResult.Rejected)

        val badVersion = json.replace("\"schemaVersion\": 1", "\"schemaVersion\": 99")
        assertTrue(SnapProfileSharingEngine.importProfileFromJson(badVersion) is SnapProfileSharingEngine.ProfileImportResult.Rejected)

        assertTrue(SnapProfileSharingEngine.importProfileFromJson("not valid json") is SnapProfileSharingEngine.ProfileImportResult.Rejected)
    }

    // -----------------------------------------------------------------------------------------
    // LIVE DEVICE ERROR-LOG REGRESSION GUARDS
    // -----------------------------------------------------------------------------------------

    @Test
    fun liveBugRegression_quarantinesUnversionedLiblzmaAndAppliesFirefoxAntiLmkdVars() {
        val filesDir = File(tempFolder.root, "app_files").apply { mkdirs() }
        val wineRoot = File(filesDir, "wine_rootfs/bionic_proton_11_x86_64").apply { mkdirs() }
        val customSoDir = File(filesDir, "custom_so/arm64_bionic").apply { mkdirs() }
        val sysrootLib = File(filesDir, "bionic_arm64_sysroot/usr/lib").apply { mkdirs() }

        // Plant shadow unversioned liblzma.so (which triggers Xzs_Construct crash in /system/lib64/libunwindstack.so)
        val shadowLzma = File(customSoDir, "liblzma.so").apply { writeBytes(ByteArray(32)) }
        // Plant legitimate versioned liblzma.so.5 and libc++_shared.so (must be preserved!)
        val versionedLzma = File(sysrootLib, "liblzma.so.5").apply { writeBytes(ByteArray(64)) }
        val cxxShared = File(sysrootLib, "libc++_shared.so").apply { writeBytes(ByteArray(64)) }

        val env = mutableMapOf("LD_LIBRARY_PATH" to "${customSoDir.absolutePath}:${sysrootLib.absolutePath}:/system/lib64")
        val audit = ProtonRuntimeAuditor.auditArm64EcCxxRuntime(
            wineRoot = wineRoot,
            env = env,
            filesDir = filesDir
        )

        assertFalse("Unversioned liblzma.so MUST be quarantined", shadowLzma.exists())
        assertTrue("Quarantined list must record liblzma.so", audit.quarantinedShadowLibcxxPaths.any { it.contains("liblzma.so") })
        assertTrue("Versioned liblzma.so.5 MUST remain intact", versionedLzma.exists())
        assertTrue("libc++_shared.so MUST remain intact", cxxShared.exists())

        // Verify Gecko / Firefox anti-LMKD single-process env vars
        val firefoxExe = File(tempFolder.root, "firefox.exe").apply {
            // Minimal DOS MZ + PE header with "xul.dll" marker so PE autopsy detects GECKO
            val bytes = ByteArray(1024)
            bytes[0] = 'M'.code.toByte(); bytes[1] = 'Z'.code.toByte()
            bytes[0x3C] = 0x80.toByte()
            bytes[0x80] = 'P'.code.toByte(); bytes[0x81] = 'E'.code.toByte()
            // AMD64 machine 0x8664
            bytes[0x84] = 0x64.toByte(); bytes[0x85] = 0x86.toByte()
            val marker = "xul.dll mozglue.dll firefox.exe".toByteArray(Charsets.US_ASCII)
            System.arraycopy(marker, 0, bytes, 256, marker.size)
            writeBytes(bytes)
        }
        val report = WinePeAutopsyEngine.inspectExecutable(firefoxExe)
        assertEquals(WinePeAutopsyEngine.DetectedEngine.GECKO, report.detectedEngine)
        assertEquals("1", report.recommendedEnv["MOZ_FORCE_DISABLE_E10S"])
        assertEquals("1", report.recommendedEnv["MOZ_DISABLE_CONTENT_SANDBOX"])
        assertEquals("1", report.recommendedEnv["MOZ_DISABLE_GPU_PROCESS"])
        assertEquals("1", report.recommendedEnv["MOZ_DISABLE_RDD_SANDBOX"])
        assertEquals("1", report.recommendedEnv["MOZ_DISABLE_UTILITY_SANDBOX"])
    }
}
