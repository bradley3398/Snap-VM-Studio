package com.ruralerides.snapvm

import android.content.SharedPreferences
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.engine.LiveDisplayPathMode
import com.ruralerides.snapvm.engine.PointerAcceleration
import com.ruralerides.snapvm.engine.PreLaunchRamReclaimEngine
import com.ruralerides.snapvm.engine.QemuCapabilities
import com.ruralerides.snapvm.engine.QemuCommandBuilder
import com.ruralerides.snapvm.engine.QemuNextGenGpuAndAeroEngine
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.SnapVmAdbBridge
import com.ruralerides.snapvm.engine.TouchCalibrationConfig
import com.ruralerides.snapvm.engine.TrackpadAccelerationLevel
import com.ruralerides.snapvm.engine.VirtualizationEngineType
import com.ruralerides.snapvm.engine.VmRuntimeTunerConfig
import com.ruralerides.snapvm.engine.VmRuntimeTunerStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PreLaunchRamReclaimAndLiveTunerTest {

    @Test
    fun strictAllowlistNeverTargetsSystemUiLauncherKeyboardGmsImeAccessibilityOrSelf() {
        val selfPkg = "com.aistudio.snapvmstudio.kxmpzq"
        val activeImes = PreLaunchRamReclaimEngine.extractComponentPackages(
            "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
        )
        val activeA11y = PreLaunchRamReclaimEngine.extractComponentPackages(
            "com.example.a11y/.Service"
        )
        val activeVpns = setOf("com.wireguard.android")

        val mustBeProtected = listOf(
            "android",
            "system",
            "com.android.systemui",
            "com.android.phone",
            "com.android.settings",
            "com.android.bluetooth",
            "com.android.networkstack",
            "com.android.networkstack.tethering",
            "com.android.providers.media.module",
            "com.android.providers.contacts",
            "com.google.android.gms",
            "com.sec.android.app.launcher",
            "com.samsung.android.honeyboard",
            "com.samsung.android.incallui",
            "com.samsung.android.messaging",
            "com.android.shell",
            "com.google.android.inputmethod.latin",
            "com.example.a11y",
            "com.wireguard.android",
            selfPkg
        )

        mustBeProtected.forEach { pkg ->
            assertTrue(
                "Package '$pkg' MUST be strictly protected by hard allowlist",
                PreLaunchRamReclaimEngine.isPackageProtected(
                    packageName = pkg,
                    selfPackageName = selfPkg,
                    activeImePackages = activeImes,
                    activeAccessibilityPackages = activeA11y,
                    activeVpnPackages = activeVpns
                )
            )
        }

        val candidates = mustBeProtected + listOf(
            "com.spotify.music",
            "com.reddit.frontpage",
            "com.example.cachedgame"
        )
        val safeTargets = PreLaunchRamReclaimEngine.filterSafeBackgroundCandidates(
            candidates = candidates,
            selfPackageName = selfPkg,
            activeImePackages = activeImes,
            activeAccessibilityPackages = activeA11y,
            activeVpnPackages = activeVpns,
            isSystemAppLookup = { pkg -> pkg.startsWith("com.android.") || pkg == "android" }
        )

        assertEquals(
            listOf("com.spotify.music", "com.reddit.frontpage", "com.example.cachedgame"),
            safeTargets
        )
    }

    @Test
    fun preLaunchReclaimRunsBeforeRamAlignAndUpgradesAutoTbSize() = runBlocking {
        val events = mutableListOf<String>()
        var memReadCount = 0

        val result = PreLaunchRamReclaimEngine.reclaimBeforeLaunch(
            context = null,
            enabled = true,
            settleDelayMs = 0L,
            adbTimeoutMs = 9999L, // must clamp internally to <= 1500 ms
            readMemAvailableMb = {
                memReadCount++
                events += "readMem#$memReadCount"
                if (memReadCount == 1) 2400L else 3600L
            },
            purgeUiHeap = {
                events += "stepA_mallopt"
                true
            },
            runAdbTrim = { _, protectedSet, timeoutMs ->
                events += "stepC_adb:t=$timeoutMs"
                assertTrue("ADB timeout must be clamped <= 1500ms", timeoutMs <= 1500L)
                assertTrue(protectedSet.contains("com.android.systemui"))
                assertTrue(protectedSet.contains("com.samsung.android.honeyboard"))
                SnapVmAdbBridge.AdbRamReclaimResult(
                    adbExecuted = true,
                    killAllRan = true,
                    trimmedPackages = 3,
                    summary = "trimmed"
                )
            }
        )

        assertEquals(2400L, result.beforeMb)
        assertEquals(3600L, result.afterMb)
        assertEquals(1200L, result.freedMb)
        assertTrue(result.usedAdb)
        assertTrue(result.uiHeapPurged)
        assertEquals(
            "[RAM-RECLAIM] MemAvailable 2400MB -> 3600MB (+1200MB reclaimed | adb=true)",
            result.formatLogLine()
        )
        assertEquals("readMem#1", events.first())
        assertEquals("readMem#2", events.last())
        assertTrue(events.indexOf("stepA_mallopt") < events.indexOf("readMem#2"))

        // Verify reclaimed RAM directly upgrades [RAM-ALIGN] auto tb-size for 64-bit Windows
        val baseCmd = listOf("qemu", "-accel", "tcg,thread=multi,tb-size=128", "-m", "2048M")
        val (_, tbBefore) = QemuCommandBuilder.clampCommandTcgTbSizeToHeadroom(
            commandArgs = baseCmd,
            configuredTbSizeMb = 0,
            launchedRamMb = 2048,
            availableHostRamMb = result.beforeMb.toInt(),
            is64BitWindows = true,
            is39BitHost = false
        )
        val (_, tbAfter) = QemuCommandBuilder.clampCommandTcgTbSizeToHeadroom(
            commandArgs = baseCmd,
            configuredTbSizeMb = 0,
            launchedRamMb = 2048,
            availableHostRamMb = result.afterMb.toInt(),
            is64BitWindows = true,
            is39BitHost = false
        )
        assertTrue("Reclaimed RAM should increase or keep auto tb-size ($tbBefore -> $tbAfter)", (tbAfter ?: 0) >= (tbBefore ?: 0))
        assertEquals(512, tbAfter)
    }

    @Test
    fun preLaunchReclaimHandlesAdbTimeoutErrorAndDisabledGracefully() = runBlocking {
        val adbError = PreLaunchRamReclaimEngine.reclaimBeforeLaunch(
            context = null,
            enabled = true,
            settleDelayMs = 0L,
            readMemAvailableMb = { 2800L },
            purgeUiHeap = { true },
            runAdbTrim = { _, _, _ -> throw IllegalStateException("ADB disconnected") }
        )
        assertFalse(adbError.usedAdb)
        assertEquals(0L, adbError.freedMb)
        assertEquals("[RAM-RECLAIM] MemAvailable 2800MB -> 2800MB (+0MB reclaimed | adb=false)", adbError.formatLogLine())

        val adbTimeout = PreLaunchRamReclaimEngine.reclaimBeforeLaunch(
            context = null,
            enabled = true,
            settleDelayMs = 0L,
            adbTimeoutMs = 200L,
            readMemAvailableMb = { 2800L },
            purgeUiHeap = { true },
            runAdbTrim = { _, _, _ ->
                delay(2000L)
                SnapVmAdbBridge.AdbRamReclaimResult(adbExecuted = true)
            }
        )
        assertFalse(adbTimeout.usedAdb)
        assertTrue(adbTimeout.adbTimedOut)

        var ranAnyStep = false
        val disabled = PreLaunchRamReclaimEngine.reclaimBeforeLaunch(
            context = null,
            enabled = false,
            settleDelayMs = 0L,
            readMemAvailableMb = { 3000L },
            purgeUiHeap = { ranAnyStep = true; true },
            runAdbTrim = { _, _, _ -> ranAnyStep = true; SnapVmAdbBridge.AdbRamReclaimResult(adbExecuted = true) }
        )
        assertFalse(disabled.enabled)
        assertFalse(ranAnyStep)
        assertEquals(3000L, disabled.afterMb)
    }

    @Test
    fun qemuProcessManagerRunsPreLaunchRamReclaimBeforeRamAlignAndNeverEmitsMemPrealloc() {
        val managerSrc = File("src/main/java/com/ruralerides/snapvm/engine/QemuProcessManager.kt").readText()
        val reclaimIdx = managerSrc.indexOf("PreLaunchRamReclaimEngine.reclaimBeforeLaunch")
        val ramAlignIdx = managerSrc.indexOf("[RAM-ALIGN] Launched guest")
        assertTrue("QemuProcessManager must call PreLaunchRamReclaimEngine.reclaimBeforeLaunch", reclaimIdx > 0)
        assertTrue("Pre-launch RAM reclaim must execute BEFORE [RAM-ALIGN]", reclaimIdx < ramAlignIdx)

        val vm = VirtualMachineEntity(
            name = "Windows 7 Aero",
            osFamily = "Windows",
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/sdcard/win7.qcow2",
            primaryImageName = "win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            ramPreallocEnabled = true,
            useMemfdBackend = true
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = vm,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/win7.qcow2"
        )
        assertFalse("QEMU must NEVER emit -mem-prealloc on Android", cmd.contains("-mem-prealloc"))
        assertTrue("QEMU must preserve -overcommit mem-lock=off", cmd.contains("mem-lock=off"))

        val displayHostCpp = File("src/main/cpp/snap_display_host.cpp").readText()
        assertFalse(
            "snap_display_host.cpp must not call mallopt() directly (gated behind __ANDROID_API__ >= 26 on minSdk=24 NDK builds)",
            Regex("""\bmallopt\s*\(""").containsMatchIn(displayHostCpp)
        )
        assertTrue(
            "snap_display_host.cpp must resolve mallopt via dlsym(RTLD_DEFAULT, \"mallopt\")",
            displayHostCpp.contains("dlsym(RTLD_DEFAULT, \"mallopt\")")
        )
    }

    @Test
    fun liveTunerStorePersistsClampsAppliesCalibrationAndManagesAutoHeal() {
        val prefs = InMemorySharedPreferences()

        val saved = VmRuntimeTunerStore.saveToPrefs(
            sp = prefs,
            vmId = 42,
            config = VmRuntimeTunerConfig(
                preLaunchRamBoostEnabled = false,
                displayPathMode = LiveDisplayPathMode.MEMFD_2D_SAFE,
                refreshRateHz = 144,
                refreshHzExplicit = true,
                trackpadSpeed = 9.9f,
                trackpadAccelerationLevel = TrackpadAccelerationLevel.HIGH,
                scrollSpeedMultiplier = 5.5f,
                longPressRightClickDelayMs = 50,
                directTouchOffsetX = 99,
                directTouchOffsetY = -88
            )
        )
        assertEquals(120, saved.refreshRateHz)
        assertEquals(3.0f, saved.trackpadSpeed, 0.001f)
        assertEquals(3.0f, saved.scrollSpeedMultiplier, 0.001f)
        assertEquals(200, saved.longPressRightClickDelayMs)
        assertEquals(20, saved.directTouchOffsetX)
        assertEquals(-20, saved.directTouchOffsetY)

        val reloaded = VmRuntimeTunerStore.loadFromPrefs(prefs, vmId = 42)
        assertEquals(saved, reloaded)
        assertFalse(reloaded.preLaunchRamBoostEnabled)
        assertEquals(LiveDisplayPathMode.MEMFD_2D_SAFE, reloaded.displayPathMode)
        assertEquals(TrackpadAccelerationLevel.HIGH, reloaded.trackpadAccelerationLevel)

        // Legacy non-explicit 120 Hz prefs normalize to 60 Hz; explicit user 120 Hz stays 120 Hz
        val legacyPrefs = InMemorySharedPreferences()
        legacyPrefs.edit().putInt("vm_15_refresh_hz", 120).apply()
        val legacyLoaded = VmRuntimeTunerStore.loadFromPrefs(legacyPrefs, vmId = 15, fallbackRefreshHz = 120)
        assertEquals(60, legacyLoaded.refreshRateHz)
        assertFalse(legacyLoaded.refreshHzExplicit)
        VmRuntimeTunerStore.saveToPrefs(legacyPrefs, vmId = 15, legacyLoaded.copy(refreshRateHz = 120, refreshHzExplicit = true))
        val explicitLoaded = VmRuntimeTunerStore.loadFromPrefs(legacyPrefs, vmId = 15, fallbackRefreshHz = 60)
        assertEquals(120, explicitLoaded.refreshRateHz)
        assertTrue(explicitLoaded.refreshHzExplicit)

        val applied = reloaded.applyToTouchCalibration(TouchCalibrationConfig())
        assertEquals(3.0f, applied.pointerSpeedScale, 0.001f)
        assertTrue(applied.trackpadAcceleration)
        assertEquals(TrackpadAccelerationLevel.HIGH, applied.trackpadAccelerationLevel)
        assertEquals(3.0f, applied.scrollSpeedMultiplier, 0.001f)
        assertEquals(200, applied.longPressRightClickDelayMs)
        assertEquals(20f, applied.directTouchOffsetX, 0.001f)
        assertEquals(-20f, applied.directTouchOffsetY, 0.001f)

        // PointerAcceleration 4-level gain ordering
        val offGain = PointerAcceleration.ballisticGain(2.0f, TrackpadAccelerationLevel.OFF)
        val lowGain = PointerAcceleration.ballisticGain(2.0f, TrackpadAccelerationLevel.LOW)
        val medGain = PointerAcceleration.ballisticGain(2.0f, TrackpadAccelerationLevel.MEDIUM)
        val highGain = PointerAcceleration.ballisticGain(2.0f, TrackpadAccelerationLevel.HIGH)
        assertEquals(1.0f, offGain, 0.0001f)
        assertTrue(
            "Expected OFF < LOW < MEDIUM < HIGH ($offGain < $lowGain < $medGain < $highGain)",
            offGain < lowGain && lowGain < medGain && medGain < highGain
        )

        // Per-VM Auto-Heal memory save & reset
        val ahbQuirk = VmRuntimeTunerStore.saveToPrefs(
            prefs,
            vmId = 7,
            VmRuntimeTunerConfig(
                displayPathMode = LiveDisplayPathMode.AUTO_AHB_TO_MEMFD,
                autoHealAhbFallback = true,
                autoHealAhbReason = "SurfaceFlinger rejected AHB format"
            )
        )
        assertTrue(ahbQuirk.hasActiveAutoHealQuirk)
        assertEquals(LiveDisplayPathMode.MEMFD_2D_SAFE, ahbQuirk.effectiveLaunchDisplayPath())

        val vncQuirk = VmRuntimeTunerStore.saveToPrefs(
            prefs,
            vmId = 7,
            ahbQuirk.copy(
                autoHealVncFallback = true,
                autoHealVncReason = "QGE socket timeout"
            )
        )
        assertEquals(LiveDisplayPathMode.VNC_FALLBACK, vncQuirk.effectiveLaunchDisplayPath())

        val reset = VmRuntimeTunerStore.resetAutoHealInPrefs(prefs, vmId = 7)
        assertFalse(reset.hasActiveAutoHealQuirk)
        assertNull(reset.autoHealAhbReason)
        assertNull(reset.autoHealVncReason)
        assertEquals(LiveDisplayPathMode.AUTO_AHB_TO_MEMFD, reset.effectiveLaunchDisplayPath())
    }

    @Test
    fun staleStockQemuVncQuirkAutoClearsWhileExplicitChoiceAndOtherReasonsStay() {
        val prefs = InMemorySharedPreferences()
        // 1. Stale stock-QEMU timeout quirk must be detected and cleared cleanly
        VmRuntimeTunerStore.saveToPrefs(
            prefs,
            vmId = 15,
            VmRuntimeTunerConfig(
                displayPathMode = LiveDisplayPathMode.AUTO_AHB_TO_MEMFD,
                autoHealVncFallback = true,
                autoHealVncReason = "SnapQGE socket timed out after 4500ms (binary may be stock QEMU) — switching to VNC"
            )
        )
        assertTrue(
            VmRuntimeTunerStore.isStaleStockQemuVncQuirkReason(
                VmRuntimeTunerStore.loadFromPrefs(prefs, 15).autoHealVncReason
            )
        )
        val cleared = VmRuntimeTunerStore.clearStaleStockQemuVncQuirkInPrefs(prefs, 15)
        assertFalse(cleared.autoHealVncFallback)
        assertNull(cleared.autoHealVncReason)
        assertEquals(LiveDisplayPathMode.AUTO_AHB_TO_MEMFD, cleared.effectiveLaunchDisplayPath())

        // 2. Real non-stock-QEMU quirk reason must NOT be auto-cleared
        VmRuntimeTunerStore.saveToPrefs(
            prefs,
            vmId = 16,
            VmRuntimeTunerConfig(
                displayPathMode = LiveDisplayPathMode.AUTO_AHB_TO_MEMFD,
                autoHealVncFallback = true,
                autoHealVncReason = "nativeCreateHost failed with EGL_BAD_ALLOC"
            )
        )
        val preservedQuirk = VmRuntimeTunerStore.clearStaleStockQemuVncQuirkInPrefs(prefs, 16)
        assertTrue(preservedQuirk.autoHealVncFallback)
        assertEquals(LiveDisplayPathMode.VNC_FALLBACK, preservedQuirk.effectiveLaunchDisplayPath())

        // 3. Explicit user VNC_FALLBACK preference stays VNC_FALLBACK even if stale quirk is cleared
        VmRuntimeTunerStore.saveToPrefs(
            prefs,
            vmId = 17,
            VmRuntimeTunerConfig(
                displayPathMode = LiveDisplayPathMode.VNC_FALLBACK,
                autoHealVncFallback = true,
                autoHealVncReason = "SnapQGE socket timed out after 4500ms"
            )
        )
        val explicitVnc = VmRuntimeTunerStore.clearStaleStockQemuVncQuirkInPrefs(prefs, 17)
        assertFalse(explicitVnc.autoHealVncFallback)
        assertEquals(LiveDisplayPathMode.VNC_FALLBACK, explicitVnc.effectiveLaunchDisplayPath())
    }

    @Test
    fun snapqgeUsesStaticPthreadMutexAndGuardsAllExportedHooksBeforeInit() {
        val qgeC = File("../scripts/phase2/snapvm_qge.c").readText()
        assertTrue(
            "snapvm_qge.c must statically initialize g_qge_lock with PTHREAD_MUTEX_INITIALIZER",
            qgeC.contains("static pthread_mutex_t g_qge_lock = PTHREAD_MUTEX_INITIALIZER;")
        )
        assertFalse(
            "snapvm_qge.c must not leave uninitialized QemuMutex g_qge_lock",
            qgeC.contains("static QemuMutex g_qge_lock")
        )
        assertFalse(
            "snapvm_qge.c must not call qemu_mutex_lock/init/unlock",
            qgeC.contains("qemu_mutex_lock") || qgeC.contains("qemu_mutex_init") || qgeC.contains("qemu_mutex_unlock")
        )
        assertTrue("snapqge_lock must log errno/strerror on failure", qgeC.contains("[SNAPVM-QGE] pthread_mutex_lock failed rc=%d"))
        listOf(
            "snapqge_is_blackscreen_tripped",
            "snapqge_force_2d_memfd",
            "snapqge_on_mode_switch",
            "snapqge_on_vm_reset",
            "snapqge_submit_ahb_fence"
        ).forEach { fnName ->
            val idx = qgeC.indexOf("$fnName(")
            assertTrue("Missing $fnName definition", idx >= 0)
            // Find the actual implementation body (not the forward declaration)
            val defIdx = qgeC.indexOf(")\n{", qgeC.indexOf("$fnName(", qgeC.indexOf("#ifdef __ANDROID__")))
            assertTrue("Missing $fnName body", defIdx >= 0)
            val bodyHead = qgeC.substring(defIdx, (defIdx + 260).coerceAtMost(qgeC.length))
            assertTrue(
                "$fnName must guard with snapqge_is_active() before taking the mutex",
                bodyHead.contains("if (!snapqge_is_active()")
            )
        }
    }

    @Test
    fun savedAndNormalWin7LaunchesAlwaysEmitPiix3UsbUhciNeverQemuXhci() {
        val savedAeroWin7 = VirtualMachineEntity(
            name = "Windows 7 Aero Glass 3D x64",
            osFamily = "Other", // even if an older saved record had non-Windows osFamily
            engineType = VirtualizationEngineType.QEMU,
            architecture = QemuCommandBuilder.ARCH_X86_64,
            cpuCores = 4,
            ramLimitMb = 3072,
            primaryImageUri = "/sdcard/vm_win7.qcow2",
            primaryImageName = "vm_win7.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32_000_000_000L,
            driverIsoName = "virtio-win10-drivers.iso", // modern driver ISO name must not break Win7 detection
            gpuAccelMode = "AERO_WDDM_3D",
            vgaCard = "vmware-svga",
            storageController = "ahci",
            usbController = "qemu-xhci", // legacy saved default
            usbXhciEnabled = false,
            unattendedIsoPath = "/tmp/unattend.iso"
        )
        assertTrue(QemuCommandBuilder.isLegacyWindows7OrOlderX86(savedAeroWin7))
        val (repaired, _) = QemuCommandBuilder.autoRepairLaunchConfig(savedAeroWin7, isSoftwareTcg = true)
        assertEquals("piix3-usb-uhci", repaired.usbController)

        val cmd = QemuCommandBuilder.buildCommand(
            vm = savedAeroWin7,
            nativeLibraryDir = "/data/app/lib/arm64",
            kvmAccessible = false,
            primaryImagePath = "/sdcard/vm_win7.qcow2",
            driverIsoPath = "/sdcard/virtio-win10-drivers.iso"
        )
        assertTrue("Win7 must emit piix3-usb-uhci,id=uhci: $cmd", cmd.contains("piix3-usb-uhci,id=uhci"))
        assertTrue("usb-tablet must attach to uhci.0: $cmd", cmd.contains("usb-tablet,bus=uhci.0"))
        assertTrue("usb-kbd must attach to uhci.0: $cmd", cmd.contains("usb-kbd,bus=uhci.0"))
        assertTrue("unattend_cd0 must attach to uhci.0: $cmd", cmd.contains("usb-storage,bus=uhci.0,drive=unattend_cd0,removable=on"))
        assertFalse("Win7 normal launch must NEVER emit qemu-xhci: $cmd", cmd.any { it.contains("qemu-xhci") })
    }

    @Test
    fun dxvkWarnLinesAreBenignAndNeverAutoOpenRuntimeErrorPopup() {
        val warnSamples = listOf(
            "warn:  D3D9DeviceEx::SetupFPU: SetupFPU failed",
            "warn:  DXGI: Found monitors not associated with any adapter",
            "warn:  D3D11DeviceFeatures: External memory features not supported",
            "[DXVK] warn:  D3D11DeviceFeatures: External memory features not supported"
        )
        warnSamples.forEach { sample ->
            assertTrue("DXVK startup warn must be benign: $sample", QemuProcessManager.isBenignStderrWarning(sample))
        }
        assertFalse(
            "Real fatal DXVK error must still surface as runtime error",
            QemuProcessManager.isBenignStderrWarning("err:   D3D11Device: Failed to create Vulkan device")
        )
        val screenSrc = File("src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt").readText()
        assertTrue(
            "combinedRuntimeErrors must filter benign stderr warnings",
            screenSrc.contains(".filterNot { QemuProcessManager.isBenignStderrWarning(it.text) }")
        )
    }

    @Test
    fun preLaunchReclaimAttemptsAdbWithoutTlsPairingGateAndRecordsDetail() = runBlocking {
        val reclaimSrc = File("src/main/java/com/ruralerides/snapvm/engine/PreLaunchRamReclaimEngine.kt").readText()
        assertFalse(
            "PreLaunchRamReclaimEngine must not skip ADB when savedPaired/isPaired TLS flag is false",
            reclaimSrc.contains("if (savedPaired || liveConnected)")
        )
        val adbSrc = File("src/main/java/com/ruralerides/snapvm/engine/SnapVmAdbBridge.kt").readText()
        assertTrue(
            "SnapVmAdbBridge.reclaimBackgroundRamSafely must bound per-endpoint TCP connect timeout",
            adbSrc.contains("connectTimeoutMs = 350")
        )
        val res = PreLaunchRamReclaimEngine.reclaimBeforeLaunch(
            context = null,
            enabled = true,
            settleDelayMs = 0L,
            readMemAvailableMb = { 4200L },
            purgeUiHeap = { true },
            runAdbTrim = { _, _, _ ->
                SnapVmAdbBridge.AdbRamReclaimResult(
                    adbExecuted = true,
                    killAllRan = true,
                    trimmedPackages = 2,
                    endpoint = "127.0.0.1:41235",
                    summary = "am kill-all=ok, send-trim-memory=2"
                )
            }
        )
        assertTrue(res.usedAdb)
        assertTrue(res.adbDetail?.contains("127.0.0.1:41235") == true)
    }

    @Test
    fun snapQgeBlackScreenFixesAndTelemetryContractsPresent() {
        val qgeC = File("../scripts/phase2/snapvm_qge.c").readText()
        assertTrue("NEON/scalar must force opaque 0xFF alpha", qgeC.contains("vorrq_u8") && qgeC.contains("0xFF000000U"))
        assertTrue("snapvm_qge.c must handle PIXMAN_TYPE_ABGR & r5g6b5", qgeC.contains("PIXMAN_TYPE_ABGR") && qgeC.contains("bpp == 2"))
        assertTrue("snapvm_qge.c must fix QEMUCursor R/B byte extraction", qgeC.contains("(uint8_t)((pixel >> 16) & 0xffu)") && qgeC.contains("(uint8_t)(pixel & 0xffu)"))
        assertTrue("snapvm_qge.c must sync initial converted frame to both shm slots", qgeC.contains("next_slot ^ 1"))
        assertTrue("snapvm_qge.c must clear 3D AHB latch on dpy_gfx_switch", qgeC.contains("reason=dpy_switch"))
        assertTrue("snapvm_qge.c must log surface_sample & SNAPVM-QGE-INPUT", qgeC.contains("surface_sample") && qgeC.contains("[SNAPVM-QGE-INPUT]"))

        val displayCpp = File("src/main/cpp/snap_display_host.cpp").readText()
        assertTrue("snap_display_host.cpp must use opaque WINDOW_FORMAT_RGBX_8888", displayCpp.contains("WINDOW_FORMAT_RGBX_8888"))
        assertTrue("snap_display_host.cpp must allocate opaque R8G8B8X8_UNORM staging AHB", displayCpp.contains("SNAP_AHARDWAREBUFFER_FORMAT_R8G8B8X8_UNORM"))
        assertTrue(
            "releaseSurfaceControlLocked must hide and detach buffer before releasing SurfaceControl",
            displayCpp.contains("setVisibility(tx, surfaceControl, 0)") && displayCpp.contains("setBuffer(tx, surfaceControl, nullptr, -1)")
        )
        assertTrue("snap_display_host.cpp must log SNAPVM-QGE-INPUT", displayCpp.contains("[SNAPVM-QGE-INPUT]"))
        val qgeKt = File("src/main/java/com/ruralerides/snapvm/engine/SnapQgeDisplayClient.kt").readText()
        assertTrue("SnapQgeDisplayClient must log SNAPVM-QGE-INPUT", qgeKt.contains("[SNAPVM-QGE-INPUT]"))
        val vmvgaScript = File("../scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue("build_qemu_vmvga_android.sh must log first AHB image drained", vmvgaScript.contains("[SNAPVM-VMVGA-WSI] first AHB image drained"))
    }

    @Test
    fun wddmBlackScreenFixesAndFalsePositiveErrorPopupSuppression() {
        val qgeC = File("../scripts/phase2/snapvm_qge.c").readText()
        assertTrue(
            "snapvm_qge.c must always resolve live DisplaySurface via qemu_console_surface()",
            qgeC.contains("snapqge_live_surface_locked") && qgeC.contains("qemu_console_surface(con)")
        )
        assertTrue(
            "snapvm_qge.c must detect surface_data rebind and periodic live-surface heartbeat",
            qgeC.contains("SNAPQGE_LIVE_SYNC_HEARTBEAT_NS") && qgeC.contains("surface_rebound")
        )
        assertTrue(
            "snapvm_qge.c must handle 24-bit bpp==3 surfaces in addition to 32-bit and 16-bit",
            qgeC.contains("bpp == 3")
        )
        assertTrue(
            "snapvm_qge.c must route [SNAPVM-QGE-INPUT] to unbuffered stderr",
            qgeC.contains("fprintf(stderr,\n                \"[SNAPVM-QGE-INPUT]")
        )
        assertTrue(
            "snapvm_qge.c must emit delayed [SNAPVM-QGE-DIAG] wddm_sample to unbuffered stderr",
            qgeC.contains("fprintf(stderr,\n                    \"[SNAPVM-QGE-DIAG] wddm_sample")
        )

        val vmvgaScript = File("../scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue(
            "build_qemu_vmvga_android.sh must export vmsvga3d_dxvk_resize_wsi()",
            vmvgaScript.contains("void vmsvga3d_dxvk_resize_wsi(VMSVGA3DDxvk *dxvk, uint32_t width, uint32_t height)")
        )
        assertTrue(
            "build_qemu_vmvga_android.sh must resize DXVK WSI & flush 2D DisplaySurface in vmware_vga.c on WDDM switch",
            vmvgaScript.contains("SNAPVM_VMVGA_WDDM_WSI_SYNC") &&
                vmvgaScript.contains("vmsvga3d_dxvk_resize_wsi(s->dxvk, s->active_width, s->active_height)")
        )

        val dxvkScript = File("../scripts/phase2/build_dxvk_native_android.sh").readText()
        assertTrue(
            "SnapHeadlessWsiDriver must stay synchronized with host QEMU SDL_GetWindowSize / SDL_SetWindowSize",
            dxvkScript.contains("resolveHostGetWindowSize") && dxvkScript.contains("resolveHostSetWindowSize")
        )

        val displayCpp = File("src/main/cpp/snap_display_host.cpp").readText()
        assertTrue(
            "snap_display_host.cpp must load and apply ASurfaceTransaction_setBufferTransform",
            displayCpp.contains("ASurfaceTransaction_setBufferTransform") &&
                displayCpp.contains("gScApi.setBufferTransform(tx, surfaceControl, 0)")
        )

        // False-positive Errors (2) popup regressions:
        val falsePositiveSamples = listOf(
            "STDERR" to "[SNAPVM-QGE-INPUT] pointer x=512 y=384 fb=1024x768 btn=0x0 rel=0 con=0x1234",
            "STDERR" to "[SNAPVM-QGE-DIAG] wddm_sample w=1024 h=768 nonZero=256/256 ahbFrames=0 dpyUpdates=42",
            "SYSTEM" to "[RAM-RECLAIM-ADB] Wireless ADB offline/skipped (Could not reach Wireless ADB (failed: ECONNREFUSED))",
            "SYSTEM" to "[RAM-RECLAIM-ADB] ADB reclaim failed: ECONNREFUSED",
            "SYSTEM" to "[RAM-RECLAIM] MemAvailable 2400MB -> 2850MB (+450MB reclaimed | adb=false)"
        )
        falsePositiveSamples.forEach { (stream, line) ->
            assertTrue("Must be treated as benign: $line", QemuProcessManager.isBenignStderrWarning(line))
            assertFalse(
                "Must NEVER increment Errors(N) or open floating popup ($stream): $line",
                QemuProcessManager.isRuntimeErrorOrWarningLine(stream, line)
            )
        }

        // Real crashes/errors must still be surfaced!
        assertTrue(
            "Real fatal QEMU error must still trigger runtime error reporting",
            QemuProcessManager.isRuntimeErrorOrWarningLine("STDERR", "qemu-system-x86_64: failed to initialize device vmvga")
        )
    }

    @Test
    fun testWddmDxvkHeadlessFixesPageflipDedupVramCapAndCleanVmvgaEnv() {
        // 1. DXVK headless/SDL2 WSI & Adreno 830 compatibility fixes
        val dxvkScript = File("../scripts/phase2/build_dxvk_native_android.sh").readText()
        assertTrue(
            "build_dxvk_native_android.sh must optionalize both khrSwapchain and khrSurface on Android (supports HEADLESS & opt-in SDL2/AHB)",
            dxvkScript.contains("SNAPVM_ANDROID_HEADLESS_EXTS") &&
                dxvkScript.contains("khrSwapchain=Optional, khrSurface=Optional on Android") &&
                dxvkScript.contains("DxvkExtMode::Optional")
        )
        assertFalse(
            "SnapVM Vulkan Filter must NOT block VK_KHR_shader_float_controls on Adreno (0x5143)",
            dxvkScript.contains("""vendorId == 0x5143u && std::strcmp(name, "VK_KHR_shader_float_controls") == 0""")
        )

        // 2. One-shot 3s [SNAPVM-VMVGA-DIAG] unbuffered stderr telemetry + strict pageflip=1 log deduplication
        val vmvgaScript = File("../scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue(
            "build_qemu_vmvga_android.sh must print one-shot [SNAPVM-VMVGA-DIAG] to stderr ~3s after SVGA_REG_ENABLE=1",
            vmvgaScript.contains("SNAPVM_VMVGA_DIAG_ONESHOT") &&
                vmvgaScript.contains("fprintf(stderr,") &&
                vmvgaScript.contains("[SNAPVM-VMVGA-DIAG] phase=%s presents=%llu blits=%llu readbackOk=%llu readbackFail=%llu ") &&
                vmvgaScript.contains("wsiAcquireOk=%llu wsiAcquireErr=%llu ahbSent=%llu vramMb=%u ")
        )
        assertTrue(
            "ui/console.c must strictly deduplicate [SNAPVM-DPY] dpy_gfx_switch by (w, h, stride, format, path)",
            vmvgaScript.contains("SNAPVM_DPY_DEDUP_STATE") &&
                vmvgaScript.contains("snap_w != snapvm_dpy_last_w || snap_h != snapvm_dpy_last_h")
        )
        assertTrue(
            "ui/vnc.c must strictly deduplicate [SNAPVM-VNC-SRV] vnc_dpy_switch by (w, h, stride, format, pageflip)",
            vmvgaScript.contains("snap_pf != snapvm_vnc_last_pf")
        )

        // 3. Safe 32-bit BAR1 VRAM cap for VMVGA (512 MB -> 256 MB, Auto -> 128 MB) + Win7 UHCI preserved
        assertEquals(
            128,
            QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb(
                QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
                0,
                true
            )
        )
        assertEquals(
            256,
            QemuNextGenGpuAndAeroEngine.resolveEffectiveVramMb(
                QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
                512,
                true
            )
        )
        val win7Vm = VirtualMachineEntity(
            id = 919,
            name = "Win7 Aero SP1",
            osFamily = "Windows",
            architecture = QemuCommandBuilder.ARCH_X86_64,
            primaryImageUri = "file:///tmp/win7_sp1_x64.qcow2",
            primaryImageName = "win7_sp1_x64.qcow2",
            primaryImageFormat = "QCOW2",
            primaryImageSizeBytes = 32L * 1024L * 1024L * 1024L,
            ramLimitMb = 3072,
            cpuCores = 4,
            vgaCard = QemuNextGenGpuAndAeroEngine.CARD_VMVGA_AERO_DXVK,
            gpuAccelMode = "VIRGL_OPENGL_ES",
            displayBackend = QemuCommandBuilder.DISPLAY_QGE,
            enable3dAcceleration = true,
            vramMb = 512,
            tcgTbSizeMb = 512
        )
        val caps = QemuCapabilities(
            supportedDisplayBackends = setOf("none", "vnc"),
            supportedAudioBackends = setOf("none", "aaudio"),
            supportedAccelerators = setOf("tcg"),
            supportedDevices = setOf(
                "vmvga", "vmware-svga", "qxl-vga", "qxl", "VGA",
                "intel-hda", "hda-duplex", "piix3-usb-uhci", "usb-tablet", "usb-kbd"
            ),
            probedBinaryName = QemuNextGenGpuAndAeroEngine.VMVGA_QEMU_X86_64_BINARY,
            probeSucceeded = true
        )
        val cmd = QemuCommandBuilder.buildCommand(
            vm = win7Vm,
            nativeLibraryDir = "/tmp/nonexistent",
            kvmAccessible = false,
            primaryImagePath = "/tmp/win7_sp1_x64.qcow2",
            qemuCapabilities = caps
        )
        assertTrue("512 MB VMVGA request must be safely clamped to vmvga.vgamem_mb=256: $cmd", cmd.contains("vmvga.vgamem_mb=256"))
        assertFalse("512 MB BAR1 must never be emitted for VMVGA: $cmd", cmd.contains("vmvga.vgamem_mb=512"))
        assertTrue("Win7 piix3-usb-uhci must remain intact: $cmd", cmd.any { it.contains("piix3-usb-uhci") })
        assertTrue("tb-size=512 must remain intact: $cmd", cmd.any { it.contains("tb-size=512") })

        // 4. Clean VMVGA environment (zero VirGL env leakage) & accurate GPU label (no stale VIRGL_OPENGL_ES)
        val tmpDir = java.nio.file.Files.createTempDirectory("snapvm_vmvga_env_test").toFile()
        try {
            val attempt = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = tmpDir.absolutePath,
                cacheDir = tmpDir,
                vmSessionDir = tmpDir,
                filesDir = tmpDir,
                extraEnv = mapOf(
                    "VIRGL_RENDER_SERVER_PATH" to "/data/app/lib/arm64/libvirgl_render_server.so",
                    "GALLIUM_DRIVER" to "zink",
                    "MESA_GL_VERSION_OVERRIDE" to "4.3",
                    "EGL_PLATFORM" to "surfaceless",
                    "SNAPVM_QGE_SOCK" to "/tmp/qge.sock"
                )
            )
            assertFalse("VMVGA env must NOT leak VIRGL_RENDER_SERVER_PATH", attempt.cleanEnv.containsKey("VIRGL_RENDER_SERVER_PATH"))
            assertFalse("VMVGA env must NOT leak GALLIUM_DRIVER", attempt.cleanEnv.containsKey("GALLIUM_DRIVER"))
            assertFalse("VMVGA env must NOT leak MESA_GL_VERSION_OVERRIDE", attempt.cleanEnv.containsKey("MESA_GL_VERSION_OVERRIDE"))
            assertFalse("VMVGA env must NOT leak EGL_PLATFORM", attempt.cleanEnv.containsKey("EGL_PLATFORM"))
            assertEquals("/tmp/qge.sock", attempt.cleanEnv["SNAPVM_QGE_SOCK"])
        } finally {
            tmpDir.deleteRecursively()
        }

        val gpuLabel = QemuProcessManager.resolveLoggedGpuModeLabel(
            effectiveVm = win7Vm,
            commandArgs = cmd,
            usesVmvgaSideBySideBinary = true
        )
        assertTrue(
            "VMVGA Env log must report AERO_VGPU* or VMVGA_DXVK (never stale VIRGL_OPENGL_ES): $gpuLabel",
            (gpuLabel.startsWith("AERO_VGPU") || gpuLabel == "VMVGA_DXVK") && gpuLabel != "VIRGL_OPENGL_ES"
        )
        val stdGpuLabel = QemuProcessManager.resolveLoggedGpuModeLabel(
            effectiveVm = win7Vm.copy(vgaCard = "std", gpuAccelMode = "VIRTIO_2D"),
            commandArgs = listOf("libqemu-system-x86_64.so", "-vga", "std"),
            usesVmvgaSideBySideBinary = false
        )
        assertEquals("STANDARD_2D", stdGpuLabel)

        val qgeProbeDir = kotlin.io.path.createTempDirectory("snapqge_probe").toFile()
        try {
            val stockBin = File(qgeProbeDir, "libqemu-system-x86_64.so").apply { writeText("stock qemu binary") }
            val qgeBin = File(qgeProbeDir, "libqemu-system-x86_64-vmvga.so").apply { writeText("prefix SNAPVM_QGE_SOCK suffix") }
            assertFalse("Stock binary must not be detected as SnapQGE-capable", QemuProcessManager.binarySupportsSnapQge(stockBin))
            assertTrue("Phase 2 binary containing SNAPVM_QGE_SOCK must be detected", QemuProcessManager.binarySupportsSnapQge(qgeBin))
        } finally {
            qgeProbeDir.deleteRecursively()
        }
        assertTrue(
            "[SNAPVM-VMVGA-DIAG] must be treated as benign diagnostic telemetry",
            QemuProcessManager.isBenignStderrWarning("[SNAPVM-VMVGA-DIAG] presents=10 blits=4 readbackOk=10 readbackFail=0 wsiAcquireOk=0 wsiAcquireErr=0 ahbSent=0 vramMb=256")
        )

        // 5. Working SnapQGE 2D-memfd & input path remains untouched
        val qgeC = File("../scripts/phase2/snapvm_qge.c").readText()
        assertTrue("snapvm_qge.c 2D-memfd opaque alpha path must stay intact", qgeC.contains("0xFF000000U"))
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = map.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) map.clear()
                pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
        }
    }
}
