package com.ruralerides.snapvm

import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.core.audio.SnapAudioEngine
import com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapStartupSelfCheck
import com.ruralerides.snapvm.service.SnapVmSessionService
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
class AudioSessionAndSelfCheckUnitTest {

    @Test
    fun audioEngine_attributionTagAndSingleFlightLifecycle() {
        assertEquals("snapvm_audio", SnapAudioEngine.ATTRIBUTION_TAG_AUDIO)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val attributed = SnapAudioEngine.attributedContext(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            assertEquals("snapvm_audio", attributed.attributionTag)
        }
        val tmpDir = Files.createTempDirectory("snapvm_audio_unit_").toFile()
        try {
            val engine = SnapAudioEngine(tmpDir)
            assertTrue(engine.start(context = context))
            assertTrue(engine.state.value.running)
            assertEquals(0, engine.state.value.routeChangeCount)

            // Repeated start must be idempotent without double-opening or bumping route count
            assertTrue(engine.start(context = context))
            assertEquals(0, engine.state.value.routeChangeCount)

            // Route change recovery succeeds cleanly and increments routeChangeCount
            assertTrue(engine.handleAudioRouteChanged("unit_test_bt_hotswap"))
            assertEquals(1, engine.state.value.routeChangeCount)

            engine.stop()
            assertFalse(engine.state.value.running)
            assertEquals(SnapAudioEngine.AudioBackendKind.IDLE, engine.state.value.backend)
            assertFalse(engine.handleAudioRouteChanged("after_stop_noop"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun audioRuntimeHost_stopWithTimeout_isIdempotentWhenIdle() {
        assertTrue(SnapAudioRuntimeHost.stopWithTimeout(500L))
        assertFalse(SnapAudioRuntimeHost.isNativeAAudioRingActive())
    }

    @Test
    fun sessionService_generationCounterPreventsDuplicateCleanup() {
        val gen1 = SnapVmSessionService.advanceGenerationForTest()
        val gen2 = SnapVmSessionService.advanceGenerationForTest()
        assertTrue(gen2 > gen1)
        assertEquals(gen2, SnapVmSessionService.currentGeneration())

        // Single-flight cleanup guard marks each generation cleaned exactly once
        assertTrue(SnapVmSessionService.tryMarkGenerationCleaned(gen2))
        assertFalse(SnapVmSessionService.tryMarkGenerationCleaned(gen2))
    }

    @Test
    fun startupSelfCheck_parsesSeccompAndTracksConfigBackupRecovery() {
        SnapStartupSelfCheck.resetCountersForTest()
        assertEquals(2, SnapStartupSelfCheck.parseSeccompMode("Name:\tapp\nSeccomp:\t2\nThreads:\t12\n"))
        assertEquals(0, SnapStartupSelfCheck.parseSeccompMode("Seccomp:\t0\n"))
        assertEquals(-1, SnapStartupSelfCheck.parseSeccompMode(""))

        val tmpContainer = Files.createTempDirectory("snapvm_cfg_bak_").toFile()
        try {
            val valid = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "unit_bak_c1",
                name = "Unit Recovery",
                distroId = "alpine_3_21"
            )
            File(tmpContainer, "${SnapLinuxContainerConfigStore.CONFIG_FILE_NAME}.bak")
                .writeText(SnapLinuxContainerConfigStore.serializeJson(valid))
            File(tmpContainer, SnapLinuxContainerConfigStore.CONFIG_FILE_NAME)
                .writeText("{BROKEN_TRUNCATED")

            val recovered = SnapLinuxContainerConfigStore.loadConfig(tmpContainer)
            assertNotNull(recovered)
            assertEquals("Unit Recovery", recovered!!.name)
            assertEquals(1, SnapStartupSelfCheck.configBackupRecoveryCount())
        } finally {
            tmpContainer.deleteRecursively()
        }
    }
}
