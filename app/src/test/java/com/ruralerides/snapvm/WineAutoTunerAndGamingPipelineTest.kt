package com.ruralerides.snapvm

import com.ruralerides.snapvm.engine.SnapVmAdaptiveGovernor
import com.ruralerides.snapvm.engine.UniversalCompatibilityMatrix
import com.ruralerides.snapvm.engine.WineAppAutoTuner
import com.ruralerides.snapvm.engine.WineAppProfileOverride
import com.ruralerides.snapvm.engine.WineAppProfileStore
import com.ruralerides.snapvm.engine.WineAudioBridgeServer
import com.ruralerides.snapvm.engine.WineContainerProcessManager
import com.ruralerides.snapvm.engine.WineDxWrapperOption
import com.ruralerides.snapvm.engine.WineSyncPrimitiveOption
import com.ruralerides.snapvm.engine.WineTranslatorOption
import com.ruralerides.snapvm.engine.WinlatorBox64Preset
import com.ruralerides.snapvm.engine.WinlatorXServer
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WineAutoTunerAndGamingPipelineTest {

    @Test
    fun normalizeExecutableKey_preservesSpacesAndStripsCliArgs() {
        assertEquals(
            "my game.exe",
            WineAppProfileOverride.normalizeExecutableKey("\"C:\\Games\\My Suite\\My Game.exe\" -windowed -dx11")
        )
        assertEquals(
            "hollow knight.exe",
            WineAppProfileOverride.normalizeExecutableKey("/storage/emulated/0/Games/Hollow Knight.exe --force-d3d11")
        )
        assertEquals(
            "setup wizard.msi",
            WineAppProfileOverride.normalizeExecutableKey("C:\\Temp\\Setup Wizard.msi /quiet")
        )
        assertEquals(
            "wineconsole.exe",
            WineAppProfileOverride.normalizeExecutableKey("wineconsole.exe cmd")
        )
    }

    @Test
    fun profileStore_roundTripsExpandedFieldsAndAppliesEnvSafely() {
        val tempRoot = Files.createTempDirectory("snapvm_wine_profile_").toFile()
        try {
            val profile = WineAppProfileOverride(
                executableKey = "C:\\Games\\My Game.exe",
                displayName = "my game.exe",
                dpiScale = 120,
                resolution = "1280x720",
                box64Preset = WinlatorBox64Preset.INTERMEDIATE,
                dxWrapper = WineDxWrapperOption.DXVK_GPLASYNC,
                fpsLimit = 60,
                graphicsOverride = WineAppProfileOverride.GRAPHICS_DXVK_VULKAN,
                windowMode = WineAppProfileOverride.WINDOW_VIRTUAL_DESKTOP,
                customArgs = "-windowed",
                translatorEngine = WineTranslatorOption.AUTO,
                syncPrimitive = WineSyncPrimitiveOption.FSYNC,
                audioLatencyPresetId = WineAudioBridgeServer.AudioLatencyPreset.GAMING_LOW_40MS.id,
                preferredInputMode = WineAppProfileOverride.INPUT_GAMEPAD_OVERLAY,
                tuDebugSysmem = true,
                autoTunedAtMs = 1734600000000L,
                autoTuneReason = "Balanced • Adreno"
            )
            WineAppProfileStore.upsertProfile(tempRoot, containerId = 7, profile = profile)
            val loaded = WineAppProfileStore.loadProfiles(tempRoot, containerId = 7)
            assertEquals(1, loaded.size)
            val match = WineAppProfileStore.findOverrideForCommand(loaded, "\"C:\\Games\\My Game.exe\" -fullscreen")
            assertNotNull("Must match exe with spaces in filename", match)
            assertEquals(WineSyncPrimitiveOption.FSYNC, match!!.syncPrimitive)
            assertEquals(WineAudioBridgeServer.AudioLatencyPreset.GAMING_LOW_40MS.id, match.audioLatencyPresetId)
            assertEquals(WineAppProfileOverride.INPUT_GAMEPAD_OVERLAY, match.preferredInputMode)
            assertEquals(true, match.tuDebugSysmem)
            assertEquals("Balanced • Adreno", match.autoTuneReason)

            val env = mutableMapOf("TU_DEBUG" to "noconform", "WINEDLLOVERRIDES" to "mscoree=d")
            WineAppProfileStore.applyProfileToLaunchEnv(env, match)
            assertEquals("1", env["WINEFSYNC"])
            assertEquals("40", env["PULSE_LATENCY_MSEC"])
            assertEquals("480", env["PULSE_FRAGSIZE"])
            assertEquals("60", env["DXVK_FRAME_RATE"])
            assertEquals("60", env["SNAPVM_APP_FPS_CAP"])
            assertEquals("sysmem,noconform", env["TU_DEBUG"])
            assertEquals(WineAppProfileOverride.INPUT_GAMEPAD_OVERLAY, env["SNAPVM_APP_INPUT_MODE"])
            assertEquals(WineTranslatorOption.AUTO.id, env["SNAPVM_TRANSLATOR_OVERRIDE"])

            // bypassAllShims must short-circuit engine overrides cleanly
            val rawEnv = mutableMapOf("TU_DEBUG" to "keepme")
            WineAppProfileStore.applyProfileToLaunchEnv(
                rawEnv,
                match.copy(bypassAllShims = true, extraEnvVars = mapOf("CUSTOM_RAW" to "1"))
            )
            assertEquals("1", rawEnv["SNAPVM_BYPASS_SHIMS"])
            assertEquals("1", rawEnv["CUSTOM_RAW"])
            assertNull("bypassAllShims must not inject DXVK_FRAME_RATE", rawEnv["DXVK_FRAME_RATE"])
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun autoTuner_adaptsToRealHardwareTiersWorkloadsAndThermals() {
        val adreno830 = UniversalCompatibilityMatrix.classifyHostProfile(
            gpuRenderer = "Qualcomm Adreno (TM) 830",
            isVulkan13OrHigher = true,
            virtualAddressBits = 48,
            pageSizeBytes = 16384L,
            hasKvmDevice = false
        )
        val dx12Rec = WineAppAutoTuner.autoTune("UnrealGame-Win64-Shipping.exe", adreno830, WineAppAutoTuner.TuningArchetype.MAX_FPS)
        assertEquals(WineDxWrapperOption.VKD3D_PROTON, dx12Rec.profile.dxWrapper)
        assertEquals(true, dx12Rec.profile.tuDebugSysmem)
        assertEquals(90, dx12Rec.profile.fpsLimit)
        assertEquals(WineAudioBridgeServer.AudioLatencyPreset.GAMING_LOW_40MS.id, dx12Rec.profile.audioLatencyPresetId)
        assertEquals(WinlatorBox64Preset.INTERMEDIATE, dx12Rec.profile.box64Preset) // 16KB safe
        assertTrue(dx12Rec.explanations.isNotEmpty())

        // High thermal temperature automatically steps down to Cool 45 FPS
        val hotRec = WineAppAutoTuner.autoTune("Game.exe", adreno830, archetype = null, batteryTempC = 41.5f)
        assertEquals(WineAppAutoTuner.TuningArchetype.COOL_BATTERY, hotRec.archetype)
        assertEquals(45, hotRec.profile.fpsLimit)

        // Mali Vulkan 1.1 steps down to DXVK-Sarek
        val mali = UniversalCompatibilityMatrix.classifyHostProfile(
            gpuRenderer = "ARM Immortalis-G720 Mali",
            isVulkan13OrHigher = false,
            virtualAddressBits = 39,
            pageSizeBytes = 4096L,
            hasKvmDevice = false
        )
        val maliRec = WineAppAutoTuner.autoTune("firefox.exe", mali)
        assertEquals(WineDxWrapperOption.DXVK_SAREK, maliRec.profile.dxWrapper)
        assertEquals("1", maliRec.profile.extraEnvVars["SNAPVM_VA39_SAFE"])
        assertEquals(WineAppProfileOverride.INPUT_DIRECT_TOUCH, maliRec.profile.preferredInputMode)
        assertEquals(120, maliRec.profile.dpiScale)

        // Software GPU falls back to WineD3D OpenGL
        val sw = UniversalCompatibilityMatrix.classifyHostProfile(
            gpuRenderer = "llvmpipe",
            isVulkan13OrHigher = false,
            virtualAddressBits = 48,
            pageSizeBytes = 4096L,
            hasKvmDevice = false
        )
        val swRec = WineAppAutoTuner.autoTune("setup.exe", sw)
        assertEquals(WineDxWrapperOption.WINED3D_OPENGL, swRec.profile.dxWrapper)
        assertEquals(WineAppProfileOverride.GRAPHICS_SOFTWARE_GDI, swRec.profile.graphicsOverride)
    }

    @Test
    fun audioGainScaling_supportsBoostUpTo150PercentWithoutOverClamping() {
        val sample = 10_000.toShort()
        val src = byteArrayOf((sample.toInt() and 0xFF).toByte(), ((sample.toInt() shr 8) and 0xFF).toByte())
        val dst = ByteArray(2)
        WineAudioBridgeServer.scalePcm16LeInto(src, dst, 2, gain = 1.5f)
        val boosted = ((dst[1].toInt() shl 8) or (dst[0].toInt() and 0xFF)).toShort()
        assertEquals("1.5x gain boost must NOT clamp at 1.0x", 15_000, boosted.toInt())

        // High sample must safely saturate at Short.MAX_VALUE
        val loud = 30_000.toShort()
        val loudSrc = byteArrayOf((loud.toInt() and 0xFF).toByte(), ((loud.toInt() shr 8) and 0xFF).toByte())
        WineAudioBridgeServer.scalePcm16LeInto(loudSrc, dst, 2, gain = 1.5f)
        val saturated = ((dst[1].toInt() shl 8) or (dst[0].toInt() and 0xFF)).toShort()
        assertEquals(Short.MAX_VALUE.toInt(), saturated.toInt())
    }

    @Test
    fun xServerFramePacing_respectsPerAppFpsCap() {
        val uncapped = WinlatorXServer.resolveAdaptiveFrameIntervalNs(
            state = SnapVmAdaptiveGovernor.GovernorState.BURST,
            fpsCapOverride = 0
        )
        val cap60 = WinlatorXServer.resolveAdaptiveFrameIntervalNs(
            state = SnapVmAdaptiveGovernor.GovernorState.BURST,
            fpsCapOverride = 60
        )
        val cap45 = WinlatorXServer.resolveAdaptiveFrameIntervalNs(
            state = SnapVmAdaptiveGovernor.GovernorState.BURST,
            fpsCapOverride = 45
        )
        assertTrue("60 FPS cap interval must be >= ~16.6ms", cap60 >= 16_000_000L && cap60 > uncapped)
        assertTrue("45 FPS cap interval must be >= ~22.2ms", cap45 >= 22_000_000L && cap45 > cap60)
    }

    @Test
    fun orphanSweep_killsLingeringBox64FexAndWineHelpersForExactPrefixOnly() {
        val tempRoot = Files.createTempDirectory("snapvm_orphan_sweep_").toFile()
        try {
            val targetPrefix = File(tempRoot, "wine_prefix_vm_42").apply { mkdirs() }
            val otherPrefix = File(tempRoot, "wine_prefix_vm_99").apply { mkdirs() }
            val fakeProc = File(tempRoot, "proc").apply { mkdirs() }

            fun addFakePid(pid: Int, cmd: String, env: String) {
                val d = File(fakeProc, pid.toString()).apply { mkdirs() }
                File(d, "cmdline").writeText(cmd.replace(' ', '\u0000'))
                File(d, "environ").writeText(env)
            }

            addFakePid(1001, "/data/box64 wine64-preloader", "WINEPREFIX=${targetPrefix.absolutePath}\u0000")
            addFakePid(1002, "/data/fex-emu game.exe", "WINEPREFIX=${targetPrefix.absolutePath}\u0000")
            addFakePid(1003, "steamwebhelper.exe", "WINEPREFIX=${targetPrefix.absolutePath}\u0000")
            addFakePid(1004, "conhost.exe", "WINEPREFIX=${targetPrefix.absolutePath}\u0000")
            addFakePid(2001, "wine64-preloader", "WINEPREFIX=${otherPrefix.absolutePath}\u0000")

            val killed = mutableListOf<Int>()
            val count = WineContainerProcessManager.sweepOrphanWinePrefixProcesses(
                prefixDir = targetPrefix,
                procRoot = fakeProc,
                selfPid = 9999,
                killer = { killed.add(it) }
            )
            assertEquals(4, count)
            assertTrue(killed.containsAll(listOf(1001, 1002, 1003, 1004)))
            assertFalse("Other prefix PID must never be killed", killed.contains(2001))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
