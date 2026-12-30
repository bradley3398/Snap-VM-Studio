package com.ruralerides.snapvm

import android.content.SharedPreferences
import com.ruralerides.snapvm.engine.DebugBundleExporter
import com.ruralerides.snapvm.engine.DeviceHardwareProfiler
import com.ruralerides.snapvm.engine.LiveDisplayPathMode
import com.ruralerides.snapvm.engine.NativeBinaryAuditor
import com.ruralerides.snapvm.engine.QemuProcessManager
import com.ruralerides.snapvm.engine.VmRuntimeTunerConfig
import com.ruralerides.snapvm.engine.VmRuntimeTunerStore
import com.ruralerides.snapvm.engine.VmvgaVulkanIcdMode
import com.ruralerides.snapvm.engine.Win7VmvgaDiagParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Win7DiagParserAndQuickFixTest {

    private class FakeSharedPreferences : SharedPreferences {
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
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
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
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) map.clear()
                for ((k, v) in pending) {
                    if (v == null) map.remove(k) else map[k] = v
                }
            }
        }
    }

    @Test
    fun `parser extracts qge_black diag, d3d9 failures, and avoids fabricated zeros when empty`() {
        val empty = Win7VmvgaDiagParser.parse(emptyList())
        assertFalse(empty.hasAnySignal)
        assertNull(empty.latestDiag)
        assertNull(empty.firstD3d9FailureSummary)
        assertTrue(empty.toFormattedSummary().contains("not reported"))

        val sampleLogs = listOf(
            "[SNAPVM-VMVGA-D3D11] initialized OK (d3d11Ready=1 featureLevel=0xb000 hr=0x00000000)",
            "[SNAPVM-VMVGA] SVGA_REG_ENABLE=1 w=1024 h=768 bpp=32 stride=4096 vramMb=256 dxvkReady=1 dxvkD3d11Ready=1 dxCapable=0",
            "[SNAPVM-VMVGA-D3D9] fail stage=create_ps sid=2 hr=0x8876086c",
            "[SNAPVM-VMVGA-D3D9] fail stage=create_ps sid=2 hr=0x8876086c",
            "[SNAPVM-VMVGA-DIAG] phase=post_watchdog presents=0 blits=0 readbackOk=0 readbackFail=0 wsiAcquireOk=0 wsiAcquireErr=0 ahbSent=0 vramMb=256 dxvkReady=1 dxvkD3d11Ready=1 dxCapable=0 screenDef=1 gmrfbBlits=0 gbUpdates=38 syncRbOk=0 syncRbFail=0 d3d9RbOk=0 d3d11RbOk=0 cpuShadowOnly=35 d3d9Resident=0 d3d11Resident=0 deferred=0 holdFrames=0 directActive=0 activeSid=1 shadowNonZero=256 screenNonZero=256 shadowFirstRgb=0x093c7b screenFirstRgb=0x093c7b con=0x1 qgeCon=0x1 conMatch=1 frontData=0x2 scrBase=0x2 frontMatch=1 backingValid=0 d3d11Hr=0x00000000 d3d11Fl=0xb000 d3d9FailStage=create_ps d3d9FailHr=0x8876086c lastVkResult=0 lastWsiRc=0",
            "[SNAPVM-QGE-WATCHDOG] sustained_all_black samples=2 w=1024 h=768 ahbFrames=0 dpyUpdates=1482 srcNz=0/256 dstNz=0/256 firstSrcRgb=0x000000 firstDstRgb=0x000000",
            "[SNAPVM-VMVGA-DIAG] phase=qge_black presents=0 blits=0 readbackOk=0 readbackFail=0 wsiAcquireOk=0 wsiAcquireErr=0 ahbSent=0 vramMb=256 dxvkReady=1 dxvkD3d11Ready=1 dxCapable=0 screenDef=1 gmrfbBlits=0 gbUpdates=42 syncRbOk=0 syncRbFail=0 d3d9RbOk=0 d3d11RbOk=0 cpuShadowOnly=39 d3d9Resident=0 d3d11Resident=0 deferred=0 holdFrames=0 directActive=0 activeSid=1 shadowNonZero=0 screenNonZero=0 shadowFirstRgb=0x000000 screenFirstRgb=0x000000 con=0x1 qgeCon=0x1 conMatch=1 frontData=0x2 scrBase=0x2 frontMatch=1 backingValid=0 d3d11Hr=0x00000000 d3d11Fl=0xb000 d3d9FailStage=create_ps d3d9FailHr=0x8876086c lastVkResult=0 lastWsiRc=0"
        )

        val report = Win7VmvgaDiagParser.parse(sampleLogs)
        assertTrue(report.hasAnySignal)
        assertEquals(listOf("post_watchdog", "qge_black"), report.diagPhasesSeen)
        assertEquals("qge_black", report.latestDiag?.phase)
        assertEquals("create_ps", report.latestDiag?.d3d9FailStage)
        assertEquals("0x8876086c", report.latestDiag?.d3d9FailHr)
        assertEquals(0, report.latestDiag?.screenNonZero)
        assertEquals(true, report.latestDiag?.conMatch)
        assertEquals(true, report.latestDiag?.frontMatch)
        assertEquals(2, report.d3d9Failures.size)
        assertEquals(1, report.watchdogEvents.size)
        assertTrue(report.buildRootCauseHeadline().contains("create_ps"))
        assertTrue(report.buildRootCauseHeadline().contains("0x8876086c"))

        val formatted = report.toFormattedSummary(
            vmName = "Windows 7 Ultimate",
            tunerConfig = VmRuntimeTunerConfig(
                autoHealAhbFallback = true,
                autoHealAhbReason = "sustained_all_black"
            )
        )
        assertTrue(formatted.contains("count=2"))
        assertTrue(formatted.contains("Auto-Heal AHB Quirk: ACTIVE (sustained_all_black)"))
        assertTrue(formatted.contains("post_watchdog -> qge_black"))
    }

    @Test
    fun `debug bundle exporter includes parsed d3d9 summary and sanitizes secrets`() {
        val profile = com.ruralerides.snapvm.engine.DeviceHardwareProfile(
            deviceModel = "SM-S936U",
            socModel = "Snapdragon 8 Elite",
            primaryAbi = "arm64-v8a",
            supportedAbis = listOf("arm64-v8a"),
            coreCount = 8,
            bigCoreIndices = listOf(6, 7),
            littleCoreIndices = listOf(0, 1, 2, 3, 4, 5),
            clusterMaxFreqKhz = listOf(3_530_000L, 4_470_000L),
            cpuTopology = com.ruralerides.snapvm.engine.HostCpuTopologyClass.BIG_LITTLE,
            cpuFeatures = com.ruralerides.snapvm.engine.HostCpuFeatureFlags(hasAsimd = true, hasAtomicsLse = true),
            glRenderer = "Adreno 830",
            glVendor = "Qualcomm",
            gpuFamily = com.ruralerides.snapvm.engine.HostGpuFamily.ADRENO_8XX,
            vulkanApiVersion = "1.3",
            supportsAhbExternalMemory = true,
            supportsNativeBcnCompression = true,
            totalRamMb = 12288L,
            availableRamMb = 6144L,
            ramTier = com.ruralerides.snapvm.engine.HostRamTier.FLAGSHIP_12GB,
            virtualizationTier = com.ruralerides.snapvm.engine.HostVirtualizationTier.TIER_3_PROTECTED_AVF_ONLY,
            supportedRefreshRatesHz = listOf(60, 120),
            supportsLtpoVariableRefresh = true,
            nativeAudioSampleRateHz = 48000,
            nativeAudioFramesPerBurst = 192,
            supportsLowLatencyAAudioMmap = true
        )
        val text = DebugBundleExporter.buildSanitizedReportText(
            profile = profile,
            binaryReport = NativeBinaryAuditor.NativeBinaryAuditReport(components = emptyMap()),
            vm = null,
            rawLaunchCommandArgs = listOf("-drive", "file=/storage/emulated/0/ISOs/win7.iso", "token=supersecret123"),
            recentLogLines = listOf(
                "[SNAPVM-VMVGA-D3D9] fail stage=draw_primitive sid=10 hr=0x88760868"
            ),
            tunerConfig = VmRuntimeTunerConfig(displayPathMode = LiveDisplayPathMode.MEMFD_2D_SAFE)
        )
        assertTrue(text.contains("Win7 / VMVGA / D3D9 / QGE Forensic Summary"))
        assertTrue(text.contains("stage=draw_primitive"))
        assertTrue(text.contains("0x88760868"))
        assertTrue(text.contains("token=<REDACTED>"))
        assertFalse(text.contains("supersecret123"))
        assertTrue(text.contains("<redacted_path>/win7.iso"))
    }

    @Test
    fun `tuner store clears ahb and vnc quirks independently and toggles display mode`() {
        val prefs = FakeSharedPreferences()
        VmRuntimeTunerStore.saveToPrefs(
            prefs,
            vmId = 7,
            config = VmRuntimeTunerConfig(
                displayPathMode = LiveDisplayPathMode.AUTO_AHB_TO_MEMFD,
                autoHealAhbFallback = true,
                autoHealAhbReason = "zero_presents",
                autoHealVncFallback = true,
                autoHealVncReason = "socket_reset"
            )
        )

        val afterClearAhb = VmRuntimeTunerStore.clearAhbQuirkInPrefs(prefs, 7)
        assertFalse(afterClearAhb.autoHealAhbFallback)
        assertNull(afterClearAhb.autoHealAhbReason)
        assertTrue(afterClearAhb.autoHealVncFallback)
        assertEquals("socket_reset", afterClearAhb.autoHealVncReason)

        val afterSafe2d = VmRuntimeTunerStore.setDisplayPathModeInPrefs(prefs, 7, LiveDisplayPathMode.MEMFD_2D_SAFE)
        assertEquals(LiveDisplayPathMode.MEMFD_2D_SAFE, afterSafe2d.displayPathMode)
        assertTrue(afterSafe2d.autoHealVncFallback)

        val afterClearVnc = VmRuntimeTunerStore.clearVncQuirkInPrefs(prefs, 7)
        assertFalse(afterClearVnc.autoHealVncFallback)
        assertNull(afterClearVnc.autoHealVncReason)
        assertEquals(LiveDisplayPathMode.MEMFD_2D_SAFE, afterClearVnc.displayPathMode)
    }

    @Test
    fun `watchdog banner, quick fix panel, and one-tap diag export are wired in ui`() {
        val root = if (File("app").exists()) File(".") else File("..")
        val display = File(root, "app/src/main/java/com/ruralerides/snapvm/ui/screens/DisplayAndConsoleScreen.kt").readText()
        val editSheet = File(root, "app/src/main/java/com/ruralerides/snapvm/ui/screens/EditVmSheet.kt").readText()
        val tunerSheet = File(root, "app/src/main/java/com/ruralerides/snapvm/ui/components/LiveDisplayInputTunerSheet.kt").readText()

        assertTrue(display.contains("WatchdogRecoveryBanner("))
        assertTrue(display.contains("Win7VmvgaDiagParser.parse("))
        assertTrue(display.contains("launchSanitizedDiagBundleShare("))
        assertTrue(editSheet.contains("VmQuickFixAndQuirkPanel("))
        assertTrue(editSheet.contains("VmRuntimeTunerStore"))
        assertTrue(editSheet.contains(".clearAhbQuirk("))
        assertTrue(editSheet.contains(".clearVncQuirk("))
        assertTrue(tunerSheet.contains("live_tuner_export_diag_button"))
    }

    @Test
    fun `parser extracts sid transitions, zero-surface, and evict events`() {
        val sidOnly = Win7VmvgaDiagParser.parse(
            listOf("[SNAPVM-VMVGA-SID] event=bind path=2d oldSid=1 newSid=8 flags=0x400 fmt=1 1024x768 mobid=42 contentValid=1 d3d9Res=0 d3d11Res=0 mip0=0x1000 mobAuth=0")
        )
        assertTrue(sidOnly.hasAnySignal)
        assertEquals(1, sidOnly.sidTransitions.size)
        assertTrue(sidOnly.zeroSurfaceEvents.isEmpty())
        assertTrue(sidOnly.evictEvents.isEmpty())

        val combined = Win7VmvgaDiagParser.parse(
            listOf(
                "[SNAPVM-VMVGA-SID] event=bind path=3d oldSid=1 newSid=8 flags=0x400 fmt=1 1024x768 mobid=42 contentValid=1 d3d9Res=0 d3d11Res=0 mip0=0x1000 mobAuth=0",
                "[SNAPVM-VMVGA-SID] event=suppress_black_overwrite sid=8 mobid=42 mobReadOk=1 mobPitch=4096 hostPitch=4096 shadowNz=0 screenNz=256 screenRgb=0x093c7b d3d9Res=0 d3d11Res=0 contentValid=1 backingValid=0",
                "[SNAPVM-VMVGA-ZERO] path=3d sid=8 sub=0 backend=cpu flags=0x400 fmt=1 1024x768 mobid=42 d3d9Res=0 d3d11Res=0",
                "[SNAPVM-VMVGA-EVICT] sid=8 activeSid=8 flags=0x400 fmt=1 1024x768 mobid=42 d3d9Res=0 d3d11Res=0"
            )
        )
        assertTrue(combined.hasAnySignal)
        assertEquals(2, combined.sidTransitions.size)
        assertEquals(1, combined.zeroSurfaceEvents.size)
        assertEquals(1, combined.evictEvents.size)
        val summary = combined.toFormattedSummary()
        assertTrue(summary.contains("SID / GB-Update / Overwrite Events (2):"))
        assertTrue(summary.contains("suppress_black_overwrite"))
        assertTrue(summary.contains("Zero-Surface Events (1):"))
        assertTrue(summary.contains("Surface Evict Events (1):"))
    }

    @Test
    fun `tuner store preserves first-failure quirk reasons by default`() {
        val prefs = FakeSharedPreferences()
        val firstAhb = VmRuntimeTunerStore.recordAutoHealAhbFallbackInPrefs(
            prefs, vmId = 15, reason = "first_ahb_watchdog_failure"
        )
        assertTrue(firstAhb.autoHealAhbFallback)
        assertEquals("first_ahb_watchdog_failure", firstAhb.autoHealAhbReason)

        val secondAhb = VmRuntimeTunerStore.recordAutoHealAhbFallbackInPrefs(
            prefs, vmId = 15, reason = "cascading_stderr_watchdog"
        )
        assertEquals("first_ahb_watchdog_failure", secondAhb.autoHealAhbReason)

        val overwrittenAhb = VmRuntimeTunerStore.recordAutoHealAhbFallbackInPrefs(
            prefs, vmId = 15, reason = "manual_override", preserveExistingReason = false
        )
        assertEquals("manual_override", overwrittenAhb.autoHealAhbReason)

        val firstVnc = VmRuntimeTunerStore.recordAutoHealVncFallbackInPrefs(
            prefs, vmId = 15, reason = "first_socket_reset"
        )
        assertEquals("first_socket_reset", firstVnc.autoHealVncReason)
        val secondVnc = VmRuntimeTunerStore.recordAutoHealVncFallbackInPrefs(
            prefs, vmId = 15, reason = "second_eof"
        )
        assertEquals("first_socket_reset", secondVnc.autoHealVncReason)
    }

    @Test
    fun `parser extracts build fingerprints, mob diagnostics, surface lifecycle, and balloon correlation`() {
        val logs = listOf(
            "[SNAPVM-BUILD-FP] app=79.0.0(79) bin=libqemu-system-x86_64-vmvga.so size=32895040 sha256=abcdef123456 hasQge=1 vgpu=9 display=AUTO_AHB_TO_MEMFD ahb=1",
            "[SNAPVM-VMVGA-BUILD] rev=vmvga_rev_2026_12_29_b qgeRev=qge_rev_2026_12_29_b w=1024 h=768 vramMb=256 dxvkReady=1 dxvkD3d11Ready=1 dxCapable=0",
            "[SNAPVM-VMVGA-SURF] event=create path=3d sid=8 activeSid=1 redefined=0 flags=0x400 fmt=1 1024x768 mips=1 mobid=28",
            "[SNAPVM-VMVGA-MOB] path=2d-cpu sid=8 sub=0 mobid=28 mobSize=3145728 runCount=12 pageCount=768 hostBacked=0 subOff=0 mobPitch=4096 hostPitch=4096 mipCount=1 box=0,0,0/1024x768x1 mobAuth=1 bufBytes=3145728 nzBytes=0 firstNzOff=-1",
            "[BALLOON] App backgrounded applied target=945MB (cap=1891MB memAvail=600MB memTotal=12000MB pressure=HIGH reason=host_ram_pressure_high) -> ok",
            "[SNAPVM-VMVGA-DIAG] phase=qge_black activeSid=8 shadowNonZero=0 screenNonZero=0 conMatch=1 frontMatch=1 backingValid=0"
        )
        val report = Win7VmvgaDiagParser.parse(logs)
        assertTrue(report.hasAnySignal)
        assertTrue(report.appBuildFingerprint?.contains("sha256=abcdef123456") == true)
        assertTrue(report.vmvgaBuildFingerprint?.contains("vmvga_rev_2026_12_29_b") == true)
        assertEquals(1, report.surfaceLifecycleEvents.size)
        assertEquals(1, report.mobDiagnostics.size)
        assertEquals(1, report.balloonEvents.size)
        assertTrue(report.balloonChurnBeforeBlackout)
        assertTrue(report.buildRootCauseHeadline().contains("balloon shrink"))

        val summary = report.toFormattedSummary()
        assertTrue(summary.contains("App Build FP:"))
        assertTrue(summary.contains("VMVGA Build FP:"))
        assertTrue(summary.contains("MOB Diagnostics (1):"))
        assertTrue(summary.contains("Surface Lifecycle Events (1):"))
        assertTrue(summary.contains("[CORRELATED before qge_black/watchdog]"))
    }

    @Test
    fun `skipped background balloon log does not flag blackout correlation`() {
        val report = Win7VmvgaDiagParser.parse(
            listOf(
                "[BALLOON] App backgrounded skipped (cap=1891MB memAvail=5400MB memTotal=12000MB pressure=HEALTHY reason=host_ram_healthy)",
                "[SNAPVM-VMVGA-DIAG] phase=qge_black activeSid=8 shadowNonZero=0 screenNonZero=0 conMatch=1 frontMatch=1 backingValid=0"
            )
        )
        assertEquals(1, report.balloonEvents.size)
        assertFalse(report.balloonChurnBeforeBlackout)
    }

    @Test
    fun `parser extracts command summary, command failure events, and offscreen d3d9 residency headline`() {
        val offscreenReport = Win7VmvgaDiagParser.parse(
            listOf(
                "[SNAPVM-VMVGA-BUILD] rev=vmvga_rev_2026_12_29_c qgeRev=qge_rev_2026_12_29_b w=1024 h=768 vramMb=256 dxvkReady=1 dxvkD3d11Ready=1 dxCapable=0",
                "[SNAPVM-VMVGA-DIAG] phase=qge_black presents=0 blits=0 gbUpdates=191 cpuShadowOnly=185 d3d9Resident=0 d3d11Resident=0 d3d9ResTotal=4 d3d11ResTotal=1 lastRt0Sid=12 cbErr=0 stalls=0 activeSid=8 shadowNonZero=0 screenNonZero=0 conMatch=1 frontMatch=1 backingValid=0",
                "[SNAPVM-VMVGA-CMDS] phase=qge_black drawPrim=42 draw=0 drawIdx=0 clear=18 surfCopy=9 stretchBlt=3 surfDma=0 intraCopy=2 gbUpImg=191 gbUpSurf=0 gbRb=0 gbZero=4 gmrfbBlit=0 cmd2dUpd=0 rectCopy=0 discardScreen=0 stalls=0 cbErr=0 d3d9ResTotal=4 d3d11ResTotal=1 lastRt0Sid=12"
            )
        )
        assertTrue(offscreenReport.hasAnySignal)
        assertEquals(4, offscreenReport.latestDiag?.d3d9ResTotal)
        assertEquals(1, offscreenReport.latestDiag?.d3d11ResTotal)
        assertEquals("12", offscreenReport.latestDiag?.lastRt0Sid)
        assertEquals(42L, offscreenReport.latestCmdSummary?.drawPrim)
        assertEquals(3L, offscreenReport.latestCmdSummary?.stretchBlt)
        assertEquals(2L, offscreenReport.latestCmdSummary?.intraCopy)
        val offscreenHeadline = offscreenReport.buildRootCauseHeadline()
        assertTrue(offscreenHeadline.contains("d3d9ResTotal=4"))
        assertTrue(offscreenHeadline.contains("lastRt0Sid=12"))
        val offscreenSummary = offscreenReport.toFormattedSummary()
        assertTrue(offscreenSummary.contains("Latest CMD Summary (qge_black):"))
        assertTrue(offscreenSummary.contains("stretchBlt=3"))

        val cmdFailReport = Win7VmvgaDiagParser.parse(
            listOf(
                "[SNAPVM-VMVGA-CMD] fail cmd=surface_stretchblt stage=linear_cpu_fallback sid=8 arg=0xc err=0xffffffff",
                "[SNAPVM-VMVGA-DIAG] phase=qge_black cbErr=1 stalls=0 d3d9Resident=0 d3d9ResTotal=0 screenNonZero=0"
            )
        )
        assertEquals(1, cmdFailReport.cmdEvents.size)
        assertTrue(cmdFailReport.buildRootCauseHeadline().contains("SVGA command/FIFO failure observed"))
        assertTrue(cmdFailReport.toFormattedSummary().contains("Command / FIFO Events (1):"))
    }

    @Test
    fun `parser extracts post_d3d9_res draw breakdown, d3d9_rb samples, vk loader, aaudio, and cap_reached`() {
        val logs = listOf(
            "[SNAPVM-VMVGA-VK] loader=/system/lib64/libvulkan.so device=Adreno (TM) 830 vendor=0x5143",
            "[SNAPVM-AAUDIO] stream_opened rate=48000 burst=192 capacity=8192",
            "[SNAPVM-AAUDIO] xrun count=2 framesWritten=48000",
            "[SNAPVM-VMVGA-READBACK] d3d9_rb sid=8 1024x768 nz=0/256 firstRgb=0x000000 cap_reached=1",
            "[SNAPVM-VMVGA-DIAG] phase=post_d3d9_res presents=0 blits=0 gbUpdates=92 d3d9RbOk=2 d3d9Resident=1 d3d9ResTotal=2 lastRt0Sid=4294967295 activeSid=8 shadowNonZero=0 screenNonZero=0 conMatch=1 frontMatch=1 backingValid=0",
            "[SNAPVM-VMVGA-CMDS] phase=post_d3d9_res drawPrim=14 draw=0 drawIdx=0 drawOk=0 drawStateReject=14 drawUnavail=0 drawFail=0 clear=1 surfCopy=922 stretchBlt=0 surfDma=0 intraCopy=0 gbUpImg=92 gbUpSurf=0 gbRb=2 gbZero=0 gmrfbBlit=0 cmd2dUpd=0 rectCopy=0 discardScreen=0 stalls=0 cbErr=0 d3d9ResTotal=2 d3d11ResTotal=0 lastRt0Sid=4294967295"
        )
        val report = Win7VmvgaDiagParser.parse(logs)
        assertTrue(report.hasAnySignal)
        assertEquals(listOf("post_d3d9_res"), report.diagPhasesSeen)
        assertEquals(0L, report.latestCmdSummary?.drawOk)
        assertEquals(14L, report.latestCmdSummary?.drawStateReject)
        assertEquals(0L, report.latestCmdSummary?.drawUnavail)
        assertEquals(0L, report.latestCmdSummary?.drawFail)
        assertEquals(1, report.d3d9ReadbackSamples.size)
        assertTrue(report.readbackErrors.isEmpty())
        assertEquals(1, report.vkLoaderEvents.size)
        assertEquals(2, report.aaudioEvents.size)
        assertTrue(report.cappedTags.contains("SNAPVM-VMVGA-READBACK"))

        val headline = report.buildRootCauseHeadline()
        assertTrue(headline.contains("D3D9 draw calls dropped/failed"))
        assertTrue(headline.contains("stateReject=14"))

        val summary = report.toFormattedSummary()
        assertTrue(summary.contains("drawOk=0 drawStateReject=14"))
        assertTrue(summary.contains("D3D9 Readback Samples (1):"))
        assertTrue(summary.contains("Vulkan Loader / GPU Events (1):"))
        assertTrue(summary.contains("AAudio Events (2):"))
        assertTrue(summary.contains("Capped Diagnostic Streams (cap_reached=1): SNAPVM-VMVGA-READBACK"))
    }

    @Test
    fun `isBenignStderrWarning never hides real errors or watchdogs while keeping routine telemetry quiet`() {
        val mustSurfaceAsError = listOf(
            "err:   D3D9DeviceEx: Failed to create Vulkan swapchain",
            "[DXVK] err: VkResult=-2",
            "[SNAPVM-VMVGA-D3D9] fail stage=draw_primitive sid=8 hr=0x88760868",
            "[SNAPVM-VMVGA-CMD] fail cmd=draw_primitives stage=state_reject sid=8",
            "[SNAPVM-VMVGA-WATCHDOG] zero_presents elapsed=15s",
            "[SNAPVM-QGE-WATCHDOG] sustained_all_black samples=3",
            "[SNAPVM-VMVGA-D3D11] FAILED to initialize hr=0x80004005",
            "[SNAPVM-VMVGA-VK] dlopen_failed lib=/tmp/bad.so err=file not found",
            "[SNAPVM-AAUDIO] xrun count=4",
            "[SNAPVM-QGE-INPUT] dropped_abs_pointer reason=no_tablet"
        )
        for (line in mustSurfaceAsError) {
            assertFalse("Error line must NOT be marked benign: $line", QemuProcessManager.isBenignStderrWarning(line))
        }

        val routineTelemetry = listOf(
            "[SNAPVM-VMVGA-DIAG] phase=post_d3d9_res readbackFail=0 cbErr=0 lastVkResult=0",
            "[SNAPVM-VMVGA-CMDS] phase=post_d3d9_res drawPrim=14 drawFail=0 cbErr=0",
            "[SNAPVM-VMVGA-SID] event=bind oldSid=1 newSid=8",
            "[SNAPVM-VMVGA-MOB] sid=8 mobid=25 nzBytes=0 firstNzOff=-1",
            "[SNAPVM-VMVGA-VK] loader=/system/lib64/libvulkan.so device=Adreno (TM) 830",
            "[SNAPVM-AAUDIO] stream_opened rate=48000 burst=192 capacity=8192"
        )
        for (line in routineTelemetry) {
            assertTrue("Routine telemetry should stay benign: $line", QemuProcessManager.isBenignStderrWarning(line))
        }
    }

    @Test
    fun `buildVmvgaAttemptEnvironment sets DXVK_LOG_PATH=none and wires SNAPVM_DXVK_VULKAN_LIB only for Turnip opt-in`() {
        val tmpRoot = File(System.getProperty("java.io.tmpdir"), "snapvm_vk_env_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val nativeLibDir = File(tmpRoot, "nativeLibs").apply { mkdirs() }
            val cacheDir = File(tmpRoot, "cache").apply { mkdirs() }
            val sessionDir = File(tmpRoot, "session").apply { mkdirs() }
            val filesDir = File(tmpRoot, "files").apply { mkdirs() }

            // Create fake libvulkan_loader_generic.so + verified Turnip ICD JSON & .so containing VK_KHR_surface + vk_icdGetInstanceProcAddr
            File(nativeLibDir, "libvulkan_loader_generic.so").writeBytes(ByteArray(64) { 0x7f })
            val turnipDir = File(filesDir, "vulkan_drivers").apply { mkdirs() }
            val turnipSo = File(turnipDir, "libvulkan_freedreno.so")
            turnipSo.writeBytes("ELF_HEADER_vk_icdGetInstanceProcAddr_VK_KHR_surface_VK_KHR_swapchain".toByteArray(Charsets.US_ASCII))
            val turnipJson = File(turnipDir, "freedreno_icd.aarch64.json")
            turnipJson.writeText("""{"ICD":{"library_path":"${turnipSo.absolutePath}","api_version":"1.3.0"}}""")

            val defaultAttempt = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeLibDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = false,
                activeTurnipDriverId = "turnip_test"
            )
            assertFalse(defaultAttempt.usingTurnipFallback)
            assertEquals("none", defaultAttempt.cleanEnv["DXVK_LOG_PATH"])
            assertEquals("warn", defaultAttempt.cleanEnv["DXVK_LOG_LEVEL"])
            assertNull(defaultAttempt.cleanEnv["SNAPVM_DXVK_VULKAN_LIB"])
            assertNull(defaultAttempt.cleanEnv["VK_ICD_FILENAMES"])

            val turnipAttempt = QemuProcessManager.buildVmvgaAttemptEnvironment(
                nativeLibraryDir = nativeLibDir.absolutePath,
                cacheDir = cacheDir,
                vmSessionDir = sessionDir,
                filesDir = filesDir,
                useVmvgaTurnipIcdFallback = true,
                activeTurnipDriverId = "turnip_test"
            )
            assertTrue(turnipAttempt.usingTurnipFallback)
            assertEquals("none", turnipAttempt.cleanEnv["DXVK_LOG_PATH"])
            assertEquals(turnipJson.absolutePath, turnipAttempt.cleanEnv["VK_ICD_FILENAMES"])
            val stagedVk = turnipAttempt.cleanEnv["SNAPVM_DXVK_VULKAN_LIB"]
            assertTrue("Expected SNAPVM_DXVK_VULKAN_LIB to point to staged vmvga_vk_loader/libvulkan.so, got=$stagedVk",
                stagedVk != null && stagedVk.endsWith("vmvga_vk_loader/libvulkan.so") && File(stagedVk).exists())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun `tuner store defaults vmvgaVulkanIcdMode to SYSTEM_DEFAULT and round-trips TURNIP_CUSTOM`() {
        val prefs = FakeSharedPreferences()
        val initial = VmRuntimeTunerStore.loadFromPrefs(prefs, vmId = 21)
        assertEquals(VmvgaVulkanIcdMode.SYSTEM_DEFAULT, initial.vmvgaVulkanIcdMode)

        VmRuntimeTunerStore.saveToPrefs(
            prefs,
            vmId = 21,
            config = initial.copy(vmvgaVulkanIcdMode = VmvgaVulkanIcdMode.TURNIP_CUSTOM)
        )
        val reloaded = VmRuntimeTunerStore.loadFromPrefs(prefs, vmId = 21)
        assertEquals(VmvgaVulkanIcdMode.TURNIP_CUSTOM, reloaded.vmvgaVulkanIcdMode)
    }

    @Test
    fun `mergeSessionLogAndRing preserves startup headers, recent tail, and unique ring lines`() {
        val fileLines = (1..3000).map { idx ->
            when (idx) {
                1 -> "[SNAPVM-BUILD-FP] app=80.0.0 bin=libqemu-system-x86_64-vmvga.so"
                2 -> "[SNAPVM-VMVGA-BUILD] rev=vmvga_rev_2026_12_30_a"
                else -> "session_line_$idx"
            }
        }
        val merged = DebugBundleExporter.mergeSessionLogAndRing(
            sessionLogText = fileLines.joinToString("\n"),
            recentLogLines = listOf("session_line_3000", "[SNAPVM-VMVGA-DIAG] phase=post_d3d9_res screenNonZero=128"),
            maxMergedLines = 1000
        )
        assertTrue(merged.first().contains("[SNAPVM-BUILD-FP]"))
        assertTrue(merged[1].contains("vmvga_rev_2026_12_30_a"))
        assertTrue(merged.any { it.contains("truncated") })
        assertTrue(merged.any { it == "session_line_3000" })
        assertEquals("[SNAPVM-VMVGA-DIAG] phase=post_d3d9_res screenNonZero=128", merged.last())
        assertEquals(1, merged.count { it == "session_line_3000" })
    }

    @Test
    fun `draw divisor expansion telemetry parses cleanly and Phase 2 rev_b invariants are present`() {
        val line = "[SNAPVM-VMVGA-DRAW-DIV] expanded numDecls=10 numStreams=1 numDivisors=1 div0=0x00000001 rawStream0=0x80 resolvedStream0=0 vbSid0=14 cap_reached=0"
        assertTrue(QemuProcessManager.isBenignStderrWarning(line))

        val report = Win7VmvgaDiagParser.parse(listOf(line))
        assertTrue(report.hasAnySignal)
        assertEquals(1, report.drawDivisorEvents.size)
        assertTrue(report.toFormattedSummary().contains("Draw Divisor Expansion Events (1):"))
        assertTrue(report.toFormattedSummary().contains("rawStream0=0x80"))

        val root = if (File("app").exists()) File(".") else File("..")
        val vmvgaSh = File(root, "scripts/phase2/build_qemu_vmvga_android.sh").readText()
        assertTrue(vmvgaSh.contains("rev=vmvga_rev_2026_12_30_b"))
        assertTrue(vmvgaSh.contains("SNAPVM_VMVGA_DRAW_DIVISOR_EXPANSION"))
        assertTrue(vmvgaSh.contains("SVGA3D_VERTEX_ELEMENT_RESPECT_STREAM"))
        assertTrue(vmvgaSh.contains("snapvm_build_per_decl_divisors"))
        assertTrue(vmvgaSh.contains("SNAPVM_VMVGA_VGPU9_DIVISOR_SPLIT"))
    }

    @Test
    fun `parser tracks screenPresents, QGE host telemetry, post-watchdog recovery, and overrides stale watchdog headline`() {
        val logs = listOf(
            "[SNAPVM-VMVGA-BUILD] rev=vmvga_rev_2026_12_30_b qgeRev=qge_rev_2026_12_30_b w=1024 h=768 vramMb=256 dxvkReady=1 dxvkD3d11Ready=1 dxCapable=0",
            "[SNAPVM-VMVGA-WATCHDOG] fallback=cpu_readback reason=zero_presents_and_zero_ahb delayMs=15000 dxvkD3d11Ready=1 dxCapable=0 d3d11Hr=0x00000000 d3d11Fl=0xb000 lastVkResult=0 lastWsiRc=0 screenDef=1 presents=0 ahbSent=0",
            "[SNAPVM-QGE-WATCHDOG] sustained_all_black samples=3",
            "[SNAPVM-QGE] blackscreen_recovered w=1280 h=720 nonZeroPixels=256/256 firstDstRgb=0x01409f shmFrames=42",
            "[SNAPVM-VMVGA-WATCHDOG] recovered d3d9RbOk=18 d3d11RbOk=0 screenPresents=64 screenNz=256 qgeShmFrames=42 qgeLastNz=256 qgeLastRgb=0x01409f",
            "[SNAPVM-QGE-HOST] first_nonzero_frame mode=2d_bitmap_canvas shmFrames=12 nz=256/256 rgb=0x01409f",
            "[SNAPVM-VMVGA-DIAG] phase=post_d3d9_res presents=0 blits=0 d3d9RbOk=18 d3d9Resident=1 d3d9ResTotal=9 screenNonZero=256 screenFirstRgb=0x01409f conMatch=1 frontMatch=1 backingValid=1 screenPresents=64 qgeShmFrames=42 qgeDpyUpdates=1912 qgeLastNz=256 qgeLastRgb=0x01409f"
        )
        val report = Win7VmvgaDiagParser.parse(logs)
        assertTrue(report.hasAnySignal)
        assertTrue(report.hasPostWatchdogRecovery)
        assertEquals(2, report.recoveryEvents.size)
        assertEquals(1, report.qgeHostEvents.size)
        assertEquals(64L, report.latestDiag?.screenPresents)
        assertEquals(42L, report.latestDiag?.qgeShmFrames)
        assertEquals(1912L, report.latestDiag?.qgeDpyUpdates)
        assertEquals(256, report.latestDiag?.qgeLastNz)
        assertEquals("0x01409f", report.latestDiag?.qgeLastRgb)

        val headline = report.buildRootCauseHeadline()
        assertTrue("Expected active post-watchdog recovery headline, got=$headline", headline.contains("D3D9 + QGE 2D-memfd active after early watchdog"))
        assertTrue(headline.contains("qgeShmFrames=42"))

        val summary = report.toFormattedSummary()
        assertTrue(summary.contains("screenPresents=64 qgeShmFrames=42 qgeDpyUpdates=1912 qgeLastNz=256/256 (0x01409f)"))
    }

    @Test
    fun `isAhbOrWsiWatchdogFailure ignores early-boot benign fallback and recovery lines while catching real AHB or Vulkan failures`() {
        val benignOrRecovery = listOf(
            "[SNAPVM-VMVGA-WATCHDOG] fallback=cpu_readback reason=zero_presents_and_zero_ahb lastVkResult=0 lastWsiRc=0",
            "[SNAPVM-QGE-WATCHDOG] sustained_all_black samples=3",
            "[SNAPVM-VMVGA-WATCHDOG] recovered d3d9RbOk=18 screenNz=256",
            "[SNAPVM-QGE] blackscreen_recovered w=1280 h=720 nonZeroPixels=256/256"
        )
        for (line in benignOrRecovery) {
            assertFalse("Must NOT poison AHB quirk on: $line", QemuProcessManager.isAhbOrWsiWatchdogFailure(line))
        }

        val realFailures = listOf(
            "[SNAPVM-VMVGA-WATCHDOG] fallback=cpu_readback reason=zero_presents_and_zero_ahb lastVkResult=-4 lastWsiRc=0",
            "[SNAPVM-VMVGA-WATCHDOG] fallback=cpu_readback reason=wsi_acquire_failed lastVkResult=0 lastWsiRc=-10000",
            "[SNAPVM-QGE-WATCHDOG] ahb_recv_handle_failed err=-1"
        )
        for (line in realFailures) {
            assertTrue("Must detect real AHB/WSI failure on: $line", QemuProcessManager.isAhbOrWsiWatchdogFailure(line))
        }
    }
}
