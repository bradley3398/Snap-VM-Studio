package com.ruralerides.snapvm

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Exhaustive Real-Device Instrumentation Audit — Matrix 2: Audio, Focus & Wakelock Matrix (18 cases).
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LabAudit02AudioFocusWakelockTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val suiteName = "LabAudit02AudioFocusWakelockTest"

    @Test
    fun case01_ManifestDeclaresSnapVmAudioAttributionTag() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case01_ManifestAttribution", "audio_aaudio") { notes ->
            assertEquals("snapvm_audio", SnapAudioEngine.ATTRIBUTION_TAG_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val pkgInfo = context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_ATTRIBUTIONS
                )
                val tags = pkgInfo.attributions?.map { it.tag }.orEmpty()
                notes["declaredAttributions"] = tags.joinToString(",")
                assertTrue("Manifest must declare snapvm_audio attributionTag (found=$tags)", "snapvm_audio" in tags)
            }
        }
    }

    @Test
    fun case02_AttributedContextBindsSnapVmAudioTagOnApi30Plus() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case02_AttributedContext", "audio_aaudio") { notes ->
            val attributed = SnapAudioEngine.attributedContext(context)
            assertNotNull(attributed)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                notes["resolvedAttributionTag"] = attributed.attributionTag.orEmpty()
                assertEquals("snapvm_audio", attributed.attributionTag)
            }
        }
    }

    @Test
    fun case03_ColdStartSingleOpen_ZeroStartupChurn() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case03_ColdStartSingleOpen", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val engine = SnapAudioRuntimeHost.ensureStarted(context)
            Thread.sleep(300L)
            val st = engine.state.value
            notes["backend"] = st.backend.name
            notes["routeChangeCount"] = st.routeChangeCount.toString()
            assertTrue(st.running)
            assertEquals("Cold start must never double-open s#1->s#2", 0, st.routeChangeCount)
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
        }
    }

    @Test
    fun case04_IdempotentDoubleEnsureStarted_ReturnsSameInstanceWithoutChurn() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case04_IdempotentDoubleStart", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val first = SnapAudioRuntimeHost.ensureStarted(context)
            val second = SnapAudioRuntimeHost.ensureStarted(context)
            assertSame(first, second)
            assertEquals(0, second.state.value.routeChangeCount)
            notes["idempotent"] = "true"
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
        }
    }

    @Test
    fun case05_AudioConfig_44100Hz_Stereo_ValidBurstAndBuffer() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case05_44100Stereo", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val engine = SnapAudioRuntimeHost.ensureStarted(context, sampleRateHz = 44100, channels = 2)
            val st = engine.state.value
            assertTrue(st.running)
            assertEquals(2, st.channels)
            assertTrue(st.framesPerBurst >= 64)
            assertTrue(st.bufferSizeInFrames >= st.framesPerBurst)
            notes["burst"] = st.framesPerBurst.toString()
            notes["buf"] = st.bufferSizeInFrames.toString()
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
        }
    }

    @Test
    fun case06_AudioConfig_48000Hz_Stereo_ValidBurstAndBuffer() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case06_48000Stereo", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val engine = SnapAudioRuntimeHost.ensureStarted(context, sampleRateHz = 48000, channels = 2)
            val st = engine.state.value
            assertTrue(st.running)
            assertEquals(2, st.channels)
            assertTrue(st.bufferSizeInFrames >= st.framesPerBurst * 2)
            notes["latencyMs"] = st.estimatedLatencyMs.toString()
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
        }
    }

    @Test
    fun case07_AudioConfig_48000Hz_Mono_ValidBurstAndBuffer() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case07_48000Mono", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val engine = SnapAudioRuntimeHost.ensureStarted(context, sampleRateHz = 48000, channels = 1)
            val st = engine.state.value
            assertTrue(st.running)
            assertEquals(1, st.channels)
            notes["backend"] = st.backend.name
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
        }
    }

    @Test
    fun case08_OutOfRangeSampleRateAndChannels_ClampedSafely() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case08_ClampRateChannels", "audio_aaudio") { notes ->
            val tmpDir = File(context.cacheDir, "test_lab_audio_clamp").apply { deleteRecursively(); mkdirs() }
            val eng = SnapAudioEngine(tmpDir)
            try {
                assertTrue(eng.start(context, sampleRateHz = 1000, channels = 0, preferExclusive = false))
                assertTrue(eng.state.value.sampleRateHz in 16000..96000)
                assertEquals(1, eng.state.value.channels)
                eng.stop()

                assertTrue(eng.start(context, sampleRateHz = 250000, channels = 9, preferExclusive = false))
                assertTrue(eng.state.value.sampleRateHz in 16000..96000)
                assertEquals(2, eng.state.value.channels)
                notes["clampedOk"] = "true"
            } finally {
                eng.stop()
                tmpDir.deleteRecursively()
            }
        }
    }

    @Test
    fun case09_PcmWriteBoundaryFuzz_ZeroOddNegativeOobNeverCrashes() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case09_PcmWriteFuzz", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val engine = SnapAudioRuntimeHost.ensureStarted(context)
            assertEquals(0, engine.writePcm16(ByteArray(0), 0, 0))
            assertTrue(engine.writePcm16(ByteArray(8), -4, 8) <= 0)
            assertTrue(engine.writePcm16(ByteArray(8), 0, 64) <= 0)
            engine.writePcm16(ByteArray(13), 0, 13) // odd byte length
            engine.writePcm16(ByteArray(192 * 4), 0, 192 * 4)
            notes["fuzzSafe"] = "true"
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
        }
    }

    @Test
    fun case10_GainAndMuteClampingBoundaries() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case10_GainMuteClamp", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val engine = SnapAudioRuntimeHost.ensureStarted(context)
            engine.setGain(-5.0f)
            assertEquals(0.0f, engine.state.value.gain, 0.001f)
            engine.setGain(9.0f)
            assertEquals(1.5f, engine.state.value.gain, 0.001f)
            engine.setMuted(true)
            assertTrue(engine.state.value.muted)
            engine.setMuted(false)
            assertFalse(engine.state.value.muted)
            notes["gainClampOk"] = "true"
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
        }
    }

    @Test
    fun case11_RepeatedSequentialBtHotswap_RecoversMonotonically() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case11_SequentialBtHotswap", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val engine = SnapAudioRuntimeHost.ensureStarted(context)
            repeat(3) { i ->
                assertTrue("Sequential hotswap #$i must succeed", engine.handleAudioRouteChanged("lab_simulated_bt_hotswap_$i"))
            }
            assertEquals(3, engine.state.value.routeChangeCount)
            assertTrue(engine.state.value.running)
            notes["routeCount"] = engine.state.value.routeChangeCount.toString()
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
        }
    }

    @Test
    fun case12_ConcurrentBtHotswapBurstRace_SingleFlightIdempotent() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case12_ConcurrentBtRace", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val engine = SnapAudioRuntimeHost.ensureStarted(context)
            val threads = 6
            val startGate = CountDownLatch(1)
            val doneLatch = CountDownLatch(threads)
            val successes = AtomicInteger(0)
            repeat(threads) { idx ->
                Thread({
                    try {
                        startGate.await(1, TimeUnit.SECONDS)
                        if (engine.handleAudioRouteChanged("lab_simulated_bt_hotswap_race_$idx")) {
                            successes.incrementAndGet()
                        }
                    } finally {
                        doneLatch.countDown()
                    }
                }, "audit-bt-race-$idx").start()
            }
            startGate.countDown()
            assertTrue(doneLatch.await(4, TimeUnit.SECONDS))
            assertTrue("At least one hotswap recovery must succeed", successes.get() >= 1)
            assertTrue("Engine must remain running cleanly after concurrent race", engine.state.value.running)
            notes["burstSuccesses"] = successes.get().toString()
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
        }
    }

    @Test
    fun case13_AudioFocusGrantAndAbandonLifecycle() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case13_AudioFocusLifecycle", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val engine = SnapAudioRuntimeHost.ensureStarted(context)
            notes["focusWhileRunning"] = engine.state.value.audioFocus.name
            assertTrue(engine.state.value.audioFocus != SnapAudioEngine.AudioFocusState.UNREQUESTED)
            SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            assertEquals(SnapAudioEngine.AudioFocusState.UNREQUESTED, engine.state.value.audioFocus)
        }
    }

    @Test
    fun case14_StopWithTimeout_CompletesUnderHardBudget() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case14_StopWithTimeout", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.ensureStarted(context)
            val t0 = System.currentTimeMillis()
            val ok = SnapAudioRuntimeHost.stopWithTimeout(1_500L)
            val dt = System.currentTimeMillis() - t0
            assertTrue("stopWithTimeout must succeed", ok)
            assertNull(SnapAudioRuntimeHost.sharedOrNull())
            assertFalse(SnapAudioRuntimeHost.isNativeAAudioRingActive())
            notes["stopElapsedMs"] = dt.toString()
        }
    }

    @Test
    fun case15_StopIfIdleWithTimeout_ReleasesWhenNoGuestActive() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case15_StopIfIdle", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.ensureStarted(context)
            assertFalse("No guest should be active in idle test", SnapAudioRuntimeHost.isAnyGuestAudioSessionActive())
            assertTrue(SnapAudioRuntimeHost.stopIfIdleWithTimeout(1_500L))
            assertNull(SnapAudioRuntimeHost.sharedOrNull())
            notes["releasedIdle"] = "true"
        }
    }

    @Test
    fun case16_OnTrimMemoryUiHidden_ReleasesIdleAudioStream() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case16_TrimMemoryUiHidden", "audio_aaudio") { notes ->
            SnapAudioRuntimeHost.ensureStarted(context)
            val app = context.applicationContext as? SnapVmApplication
            assertNotNull("Expected SnapVmApplication", app)
            app!!.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            Thread.sleep(600L)
            assertNull("onTrimMemory(TRIM_MEMORY_UI_HIDDEN) must release idle audio stream", SnapAudioRuntimeHost.sharedOrNull())
            assertFalse(SnapAudioRuntimeHost.isNativeAAudioRingActive())
            notes["trimReleased"] = "true"
        }
    }

    @Test
    fun case17_BackgroundActivityStop_ZeroMmapLeakAfter4Seconds() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case17_Background4sIdle", "audio_aaudio") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    // Cold launch with no active VM must NOT eagerly open audio
                    assertNull("Cold MainActivity launch must not eagerly open AAudio", SnapAudioRuntimeHost.sharedOrNull())
                    // Background the activity and wait 4 seconds to prove zero delayed MmapPlayback leak
                    scenario.moveToState(Lifecycle.State.CREATED)
                    Thread.sleep(4_000L)
                    assertNull("Audio must remain closed 4s after backgrounding", SnapAudioRuntimeHost.sharedOrNull())
                    assertFalse("AAudio ring must remain inactive 4s after backgrounding", SnapAudioRuntimeHost.isNativeAAudioRingActive())
                    notes["bg4sClean"] = "true"
                }
            }
        }
    }

    @Test
    fun case18_WineAudioBridgeServer_AttributionAndRouteGenerationSafe() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case18_WineAudioBridge", "audio_aaudio") { notes ->
            WineAudioBridgeServer.registerAudioRouteCallback(context)
            val gen = WineAudioBridgeServer.currentAudioRouteGeneration()
            assertTrue("Audio route generation must be non-negative", gen >= 0)
            val am = SnapAudioEngine.attributedContext(context).getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            assertNotNull("Attributed AudioManager must resolve", am)
            notes["routeGen"] = gen.toString()
        }
    }
}
