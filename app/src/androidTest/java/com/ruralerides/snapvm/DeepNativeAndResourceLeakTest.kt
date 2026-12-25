package com.ruralerides.snapvm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Build
import android.os.StrictMode
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost
import com.ruralerides.snapvm.core.display.NativeDisplayJniBridge
import com.ruralerides.snapvm.core.display.SnapNativeSurfaceBlitter
import com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge
import com.ruralerides.snapvm.engine.WineSyncAndTopologyEngine
import com.ruralerides.snapvm.lab.SnapLabAutomationHooks
import com.ruralerides.snapvm.service.SnapVmSessionService
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.AssumptionViolatedException
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * On-Device Instrumentation Audit #1: JNI Surface Blitter Fuzzing, AAudio/Wakelock Release Hygiene,
 * Seccomp/Memory Hygiene, and StrictMode Main-Thread Session Service Verification.
 *
 * Flushes `<ClassName>_<testName>.json` to `targetContext.getExternalFilesDir("snapvm_lab")`
 * inside every test's `finally` block and never deletes telemetry JSONs on teardown.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class DeepNativeAndResourceLeakTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @After
    fun tearDown() {
        runCatching { SnapAudioRuntimeHost.stop() }
        SnapLabAutomationHooks.purgeTempTestCacheArtifacts(context)
    }

    @Test
    fun test01_JniBlitterBoundsFuzz_NeverSegfaultsOrThrows() {
        val testName = "test01_JniBlitterBoundsFuzz_NeverSegfaultsOrThrows"
        val notes = linkedMapOf<String, String>()
        var status = "PASS"
        var failureMsg: String? = null
        val readers = mutableListOf<ImageReader>()
        val blitters = mutableListOf<SnapNativeSurfaceBlitter>()
        try {
            notes["nativeDisplayLoaded"] = NativeDisplayJniBridge.isNativeLoaded.toString()

            // 1. Clamp math edge cases (0x0, 1x1, odd widths, negative offsets, integer overflow)
            assertNull("0x0 framebuffer must clamp to null", SnapNativeSurfaceBlitter.clampRect(0, 0, 0, 0, 0, 0))
            assertNull("Negative size must clamp to null", SnapNativeSurfaceBlitter.clampRect(0, 0, -16, 16, 128, 128))
            assertNull("Fully OOB rect must clamp to null", SnapNativeSurfaceBlitter.clampRect(500, 500, 32, 32, 128, 128))
            assertNull("Fully negative rect must clamp to null", SnapNativeSurfaceBlitter.clampRect(-100, -100, 50, 50, 128, 128))

            val oneByOne = SnapNativeSurfaceBlitter.clampRect(-5, -5, 10, 10, 1, 1)
            assertNotNull("1x1 intersection must succeed", oneByOne)
            assertEquals(0, oneByOne!!.left)
            assertEquals(0, oneByOne.top)
            assertEquals(1, oneByOne.width)
            assertEquals(1, oneByOne.height)

            val overflowClamp = SnapNativeSurfaceBlitter.clampRect(10, 10, Int.MAX_VALUE, Int.MAX_VALUE, 127, 63)
            assertNotNull("Overflowing dirty rect must clamp safely", overflowClamp)
            assertEquals(117, overflowClamp!!.width)
            assertEquals(53, overflowClamp.height)

            // 2. Real ANativeWindow fuzzing across 0x0 constructor, 1x1, and odd-width framebuffers
            val zeroBlitter = SnapNativeSurfaceBlitter(initialWidth = 0, initialHeight = 0).also { blitters.add(it) }
            assertFalse("Unbound blitter must refuse present cleanly", zeroBlitter.presentRgbaDirect(ByteBuffer.allocateDirect(16), 0, 0))
            assertFalse("Invalid shmFd must be rejected cleanly", zeroBlitter.presentShmFd(-1, 0, 64, 64, 256))
            assertFalse("Zero copyRect must be rejected cleanly", zeroBlitter.copyRect(0, 0, 0, 0, 0, 0))

            val surfaceDimensions = listOf(1 to 1, 13 to 17, 127 to 63, 333 to 199)
            var fuzzPresentCalls = 0
            for ((w, h) in surfaceDimensions) {
                val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2).also { readers.add(it) }
                val blitter = SnapNativeSurfaceBlitter(initialWidth = w, initialHeight = h).also { blitters.add(it) }
                blitter.bindSurface(reader.surface, w, h)
                notes["backend_${w}x${h}"] = blitter.activeBackend().name

                val rgbaBuf = ByteBuffer.allocateDirect(w * h * 4)
                val rgb565Buf = ByteBuffer.allocateDirect(w * h * 2)
                val dirtyFuzzCases = listOf(
                    intArrayOf(0, 0, w, h),
                    intArrayOf(0, 0, 0, 0),
                    intArrayOf(-25, -13, w + 50, h + 50),
                    intArrayOf(w - 1, h - 1, 100, 100),
                    intArrayOf(w + 500, h + 500, 64, 64),
                    intArrayOf(Int.MIN_VALUE, Int.MIN_VALUE, 128, 128),
                    intArrayOf(1, 1, Int.MAX_VALUE, Int.MAX_VALUE),
                    intArrayOf(0, 0, -5, -5)
                )
                for (r in dirtyFuzzCases) {
                    blitter.presentRgbaDirect(rgbaBuf, w, h, w * 4, r[0], r[1], r[2], r[3])
                    blitter.presentBgraRegionDirect(rgbaBuf, w, h, w * 4, r[0], r[1], r[2], r[3])
                    blitter.presentRgb565RegionDirect(rgb565Buf, w, h, w * 2, r[0], r[1], r[2], r[3])
                    fuzzPresentCalls += 3
                }

                // Exercise Bitmap present, CopyRect bounds, and hardware cursor edge cases
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                try {
                    blitter.presentBitmap(bmp, -4, -4, w + 10, h + 10)
                    blitter.presentBitmap(bmp, w + 20, h + 20, 10, 10)
                } finally {
                    bmp.recycle()
                }
                blitter.copyRect(-10, -10, 0, 0, w + 20, h + 20)
                blitter.copyRect(0, 0, w + 10, h + 10, 8, 8)
                blitter.copyRect(0, 0, 0, 0, -1, -1)
                blitter.updateCursor(null, 0, 0, 0, 0, -10, -10, false)
                blitter.updateCursor(IntArray(16) { 0xFFFFFFFF.toInt() }, 4, 4, -2, -2, w + 10, h + 10, true)
                blitter.presentShmFd(-1, -16, w, h, w * 4)

                // Unbind and double-close idempotency
                blitter.bindSurface(null, w, h)
                blitter.close()
                blitter.close()
            }
            notes["fuzzPresentCalls"] = fuzzPresentCalls.toString()
            assertTrue("Must execute fuzz matrix across all test dimensions", fuzzPresentCalls >= 96)
        } catch (skip: AssumptionViolatedException) {
            status = "SKIPPED"
            failureMsg = skip.message
            throw skip
        } catch (t: Throwable) {
            status = "FAIL"
            failureMsg = "${t.javaClass.simpleName}: ${t.message}"
            throw t
        } finally {
            blitters.forEach { runCatching { it.close() } }
            readers.forEach { runCatching { it.close() } }
            notes["status"] = status
            failureMsg?.let { notes["failure"] = it }
            val (_, jsonFile) = SnapLabAutomationHooks.captureAndSaveSnapshot(
                context = context,
                testName = "${javaClass.simpleName}_$testName",
                engine = "native_jni",
                extraNotes = notes
            )
            if (status == "PASS") {
                assertTrue("Telemetry JSON must exist and be flushed", jsonFile.exists() && jsonFile.length() > 0L)
            }
        }
    }

    @Test
    fun test02_AudioRuntimeHost_PcmWrite_HotSwapRecovery_AndFullRelease() {
        val testName = "test02_AudioRuntimeHost_PcmWrite_HotSwapRecovery_AndFullRelease"
        val notes = linkedMapOf<String, String>()
        var status = "PASS"
        var failureMsg: String? = null
        try {
            SnapAudioRuntimeHost.stop()
            val engine = SnapAudioRuntimeHost.ensureStarted(
                context = context,
                sampleRateHz = SnapAudioEngine.DEFAULT_SAMPLE_RATE,
                channels = SnapAudioEngine.DEFAULT_CHANNELS,
                preferExclusive = true
            )
            val startedState = engine.state.value
            notes["backendBeforeSwap"] = startedState.backend.name
            notes["framesPerBurst"] = startedState.framesPerBurst.toString()
            notes["bufferFrames"] = startedState.bufferSizeInFrames.toString()
            notes["memfdRingActive"] = startedState.memfdRingActive.toString()

            assertTrue("SnapAudioRuntimeHost must report running after start", startedState.running)
            assertTrue(
                "Backend must not be IDLE while running",
                startedState.backend != SnapAudioEngine.AudioBackendKind.IDLE
            )

            // Allow main-thread AudioDeviceCallback sticky registration to settle and assert zero s#1->s#2 churn
            Thread.sleep(250L)
            val settledStartState = engine.state.value
            notes["startupRouteChurnCount"] = settledStartState.routeChangeCount.toString()
            assertEquals(
                "Cold audio start must not trigger sticky-callback double-open churn",
                0,
                settledStartState.routeChangeCount
            )

            // Write 4 bursts of PCM-16 stereo silence/test frames
            val pcmFrameBlock = ByteArray(192 * 2 * 2)
            var writeAttempts = 0
            repeat(4) {
                SnapAudioRuntimeHost.writePcm16IfRunning(pcmFrameBlock)
                writeAttempts++
            }
            notes["pcmWriteAttempts"] = writeAttempts.toString()

            // Simulate Bluetooth/USB-C audio route hot-swap recovery (idempotent single-flight)
            val recovered = engine.handleAudioRouteChanged("lab_simulated_bt_hotswap")
            val burstLatch = java.util.concurrent.CountDownLatch(3)
            val burstSuccesses = java.util.concurrent.atomic.AtomicInteger(0)
            repeat(3) { idx ->
                Thread({
                    try {
                        if (engine.handleAudioRouteChanged("lab_simulated_bt_hotswap_burst_$idx")) {
                            burstSuccesses.incrementAndGet()
                        }
                    } finally {
                        burstLatch.countDown()
                    }
                }, "lab-audio-hotswap-$idx").start()
            }
            burstLatch.await(3_000L, java.util.concurrent.TimeUnit.MILLISECONDS)

            val postSwapState = engine.state.value
            notes["hotSwapRecovered"] = recovered.toString()
            notes["hotSwapBurstSuccesses"] = burstSuccesses.get().toString()
            notes["backendAfterSwap"] = postSwapState.backend.name
            notes["routeChangeCount"] = postSwapState.routeChangeCount.toString()
            assertTrue("Audio hot-swap recovery must succeed", recovered)
            assertTrue("Route change counter must increment", postSwapState.routeChangeCount >= 1)
            assertTrue("Audio engine must stay running after hot-swap recovery", postSwapState.running)

            // Write another PCM burst post-recovery
            SnapAudioRuntimeHost.writePcm16IfRunning(pcmFrameBlock)

            // Stop with hard timeout and verify full release + 4-second idle non-resurrection
            val stoppedInTime = SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            assertTrue("Audio stopWithTimeout must finish cleanly within 1.5s", stoppedInTime)
            Thread.sleep(4_000L)
            val stoppedState = engine.state.value
            notes["stoppedInTime"] = stoppedInTime.toString()
            notes["runningAfter4sIdle"] = stoppedState.running.toString()
            notes["backendAfterStop"] = stoppedState.backend.name
            notes["audioFocusAfterStop"] = stoppedState.audioFocus.name

            assertNull("sharedOrNull() must be null after stop()", SnapAudioRuntimeHost.sharedOrNull())
            assertFalse("Native AAudio ring must be inactive after 4s idle", SnapAudioRuntimeHost.isNativeAAudioRingActive())
            assertFalse("Engine state must report running=false after 4s idle", stoppedState.running)
            assertEquals(SnapAudioEngine.AudioBackendKind.IDLE, stoppedState.backend)
            assertFalse("memfd PCM ring must be released after stop()", stoppedState.memfdRingActive)
            assertEquals(SnapAudioEngine.AudioFocusState.UNREQUESTED, stoppedState.audioFocus)
            assertFalse("Writes after stop() must return false", SnapAudioRuntimeHost.writePcm16IfRunning(pcmFrameBlock))
        } catch (skip: AssumptionViolatedException) {
            status = "SKIPPED"
            failureMsg = skip.message
            throw skip
        } catch (t: Throwable) {
            status = "FAIL"
            failureMsg = "${t.javaClass.simpleName}: ${t.message}"
            throw t
        } finally {
            runCatching { com.ruralerides.snapvm.lab.SnapLabTeardownGuard.drainBeforeExit(context) }
            notes["status"] = status
            failureMsg?.let { notes["failure"] = it }
            val (_, jsonFile) = SnapLabAutomationHooks.captureAndSaveSnapshot(
                context = context,
                testName = "${javaClass.simpleName}_$testName",
                engine = "audio_aaudio",
                extraNotes = notes
            )
            if (status == "PASS") {
                assertTrue("Telemetry JSON must exist and be flushed", jsonFile.exists() && jsonFile.length() > 0L)
            }
        }
    }

    @Test
    fun test03_Seccomp_MemoryHygiene_And_SessionServiceStrictModeAudit() {
        val testName = "test03_Seccomp_MemoryHygiene_And_SessionServiceStrictModeAudit"
        val notes = linkedMapOf<String, String>()
        var status = "PASS"
        var failureMsg: String? = null
        val hookId = "deep_native_lab_hook"
        try {
            val seccomp = SnapLabAutomationHooks.readSeccompMode()
            val pageSize = SnapMemoryHygieneBridge.runtimePageSizeBytes()
            val raisedNoFile = SnapMemoryHygieneBridge.raiseNoFileLimitOrNull()
            notes["seccomp"] = seccomp
            notes["pageSizeBytes"] = pageSize.toString()
            notes["memoryBridgeLoaded"] = SnapMemoryHygieneBridge.isNativeLoaded.toString()
            notes["raisedNoFile"] = (raisedNoFile ?: -1L).toString()

            assertTrue("Runtime page size must be 4096 or 16384 (got $pageSize)", pageSize == 4096 || pageSize == 16384)
            if (SnapMemoryHygieneBridge.isNativeLoaded) {
                assertNotNull("RLIMIT_NOFILE elevation must succeed when native library is loaded", raisedNoFile)
                assertTrue("Raised RLIMIT_NOFILE must be >= 1024 (got $raisedNoFile)", (raisedNoFile ?: 0L) >= 1024L)

                // Reusable page-aligned buffer reservation + MADV_DONTNEED + free hygiene
                val handle = SnapMemoryHygieneBridge.nativeReserveReusableBuffer(128L * 1024L)
                assertTrue("Reusable buffer handle must be non-zero", handle != 0L)
                assertTrue("MADV_DONTNEED release must succeed", SnapMemoryHygieneBridge.nativeReleaseBufferPagesDontNeed(handle))
                SnapMemoryHygieneBridge.nativeFreeReusableBuffer(handle)
                SnapMemoryHygieneBridge.onWorkerIdle()
                SnapMemoryHygieneBridge.onSessionShutdown()
            }

            // Seccomp: 2 short-circuit audit — must NEVER invoke syscall 449 (futex_waitv)
            val futexProbe = SnapMemoryHygieneBridge.probeFutexWaitvOrNull()
            val kernelSync = WineSyncAndTopologyEngine.probeKernelSync()
            notes["futexProbe"] = futexProbe.toString()
            notes["kernelSyncMode"] = kernelSync.activeMode.name
            notes["kernelSyncReason"] = kernelSync.reason
            assertEquals("probeFutexWaitvOrNull must short-circuit to false on Android", false, futexProbe)
            assertFalse("probeKernelSync must keep hasFutexWaitv=false under Android Seccomp", kernelSync.hasFutexWaitv)
            assertTrue("RLIMIT_NOFILE reported by probeKernelSync must be > 0", kernelSync.rlimitNoFile > 0L)

            // Main-thread StrictMode audit for SnapVmSessionService start / wakelock-release / stop
            val violations = CopyOnWriteArrayList<String>()
            val listenerExec = Executors.newSingleThreadExecutor()
            var mainElapsedMs = 0L
            try {
                SnapVmSessionService.registerShutdownHook(hookId) { _ -> }
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    val prevPolicy = StrictMode.getThreadPolicy()
                    val policyBuilder = StrictMode.ThreadPolicy.Builder()
                        .detectDiskReads()
                        .detectDiskWrites()
                        .detectNetwork()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        policyBuilder.penaltyListener(listenerExec) { v ->
                            violations.add("${v.javaClass.simpleName}: ${v.message}")
                        }
                    } else {
                        policyBuilder.penaltyLog()
                    }
                    StrictMode.setThreadPolicy(policyBuilder.build())
                    try {
                        val t0 = SystemClock.elapsedRealtime()
                        SnapVmSessionService.start(
                            context = context,
                            containerName = "Lab StrictMode Probe",
                            statusText = "Non-blocking service audit",
                            holdCpuWakeLock = false
                        )
                        SnapVmSessionService.releaseProvisioningWakeLock(context)
                        SnapVmSessionService.stop(context)
                        mainElapsedMs = SystemClock.elapsedRealtime() - t0
                    } finally {
                        StrictMode.setThreadPolicy(prevPolicy)
                    }
                }
            } finally {
                SnapVmSessionService.unregisterShutdownHook(hookId)
                listenerExec.shutdown()
            }

            notes["sessionServiceMainThreadMs"] = mainElapsedMs.toString()
            notes["strictModeViolations"] = violations.size.toString()
            if (violations.isNotEmpty()) {
                notes["strictModeDetail"] = violations.take(3).joinToString(" | ")
            }
            assertTrue(
                "Session service start/stop dispatch must not block main thread (took ${mainElapsedMs}ms)",
                mainElapsedMs < 1_500L
            )
            assertEquals(
                "Session service start/stop dispatch must be StrictMode-clean on main thread: $violations",
                0,
                violations.size
            )
        } catch (skip: AssumptionViolatedException) {
            status = "SKIPPED"
            failureMsg = skip.message
            throw skip
        } catch (t: Throwable) {
            status = "FAIL"
            failureMsg = "${t.javaClass.simpleName}: ${t.message}"
            throw t
        } finally {
            runCatching { SnapVmSessionService.stop(context) }
            notes["status"] = status
            failureMsg?.let { notes["failure"] = it }
            val (_, jsonFile) = SnapLabAutomationHooks.captureAndSaveSnapshot(
                context = context,
                testName = "${javaClass.simpleName}_$testName",
                engine = "seccomp_hygiene",
                extraNotes = notes
            )
            if (status == "PASS") {
                assertTrue("Telemetry JSON must exist and be flushed", jsonFile.exists() && jsonFile.length() > 0L)
            }
        }
    }
}
