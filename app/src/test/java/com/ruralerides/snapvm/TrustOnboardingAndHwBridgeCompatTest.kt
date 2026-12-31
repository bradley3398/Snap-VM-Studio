package com.ruralerides.snapvm

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ruralerides.snapvm.core.input.SnapGamepadXInputBridge
import com.ruralerides.snapvm.engine.HostBatterySnapshot
import com.ruralerides.snapvm.engine.SmartWindowContextEngine
import com.ruralerides.snapvm.engine.SnapHwBridgeProtocol
import com.ruralerides.snapvm.engine.SnapRealFirmwareEngine
import com.ruralerides.snapvm.engine.SnapWorkstationEcosystemEngine
import com.ruralerides.snapvm.ui.components.FirstRunLane
import com.ruralerides.snapvm.ui.components.FirstRunLaneOnboardingStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TrustOnboardingAndHwBridgeCompatTest {

    private fun resolveRepoRoot(): File {
        return generateSequence(File(".").absoluteFile) { it.parentFile }
            .first { File(it, ".github/workflows/build.yml").isFile }
    }

    @Test
    fun phaseA_buildYmlAndReadmePreserveGuardrailsAndAddTrustMetadata() {
        val root = resolveRepoRoot()
        val buildYml = File(root, ".github/workflows/build.yml").readText()
        val gradleKts = File(root, "app/build.gradle.kts").readText()
        val readme = File(root, "README.md").readText()
        val badgeSvg = File(root, "docs/assets/badge-obtainium.svg")

        // Guardrail: app/build.gradle.kts signingConfigs & targetSdk remain untouched
        assertTrue(gradleKts.contains("targetSdk = 28"))
        assertTrue(gradleKts.contains("keyAlias = \"upload\""))
        assertTrue(gradleKts.contains("verifyPermanentSigningKey"))

        // Provenance permissions + attestation action
        assertTrue(buildYml.contains("id-token: write"))
        assertTrue(buildYml.contains("attestations: write"))
        assertTrue(buildYml.contains("actions/attest-build-provenance@v2"))

        // Optional RELEASE_* signing secrets with alias remap and fallback to existing secrets
        assertTrue(buildYml.contains("RELEASE_KEYSTORE_BASE64"))
        assertTrue(buildYml.contains("RELEASE_KEYSTORE_PASSWORD"))
        assertTrue(buildYml.contains("RELEASE_KEY_ALIAS"))
        assertTrue(buildYml.contains("RELEASE_KEY_PASSWORD"))
        assertTrue(buildYml.contains("keytool -importkeystore"))
        assertTrue(buildYml.contains("KEYSTORE_BASE64"))

        // Active cert SHA-256 & provenance verification printed in release notes (no hardcoded debug-only note)
        assertTrue(buildYml.contains("steps.stage_assets.outputs.signing_sha256"))
        assertTrue(buildYml.contains("steps.stage_assets.outputs.signing_mode"))
        assertTrue(buildYml.contains("gh attestation verify"))

        // SnapDrivers.iso stages guest helpers
        assertTrue(buildYml.contains("scripts/guest-helpers"))
        assertTrue(buildYml.contains("\${STAGE}/HWBRIDGE"))

        // Local Obtainium badge & README sections
        assertTrue("Obtainium badge SVG must exist locally", badgeSvg.isFile && badgeSvg.length() > 100L)
        assertTrue(readme.contains("docs/assets/badge-obtainium.svg"))
        assertTrue(readme.contains("https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/"))
        assertTrue(readme.contains("gh attestation verify"))
        assertTrue(readme.contains("targetSdk = 28"))
        assertTrue(readme.contains("428 MB"))
        assertTrue(readme.contains("Honest Expectations"))
        assertTrue(readme.contains("Verified Hardware Matrix"))
        assertTrue(readme.contains("SM-S936U"))
    }

    @Test
    fun phaseB_firstRunLaneStorePreventsDoublePromptAndSyncsBothStores() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFilesDir = File(context.cacheDir, "first_run_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            assertEquals(3, FirstRunLane.entries.size)
            assertEquals(
                listOf("linux_desktop", "wine_proton", "qemu_full_os"),
                FirstRunLane.entries.map { it.id }
            )

            // Reset SmartWindowContextEngine first-run flag
            context.getSharedPreferences("snapvm_smart_ux_prefs", Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
            assertFalse(SmartWindowContextEngine.isFirstRunCompleted(context))
            assertFalse(SnapWorkstationEcosystemEngine.loadOnboardingState(tempFilesDir).completed)

            // Complete using WINE_PROTON lane
            FirstRunLaneOnboardingStore.markCompletedWithFilesDir(
                context = context,
                filesDir = tempFilesDir,
                selectedLane = FirstRunLane.WINE_PROTON,
                completedAtMs = 123456789L
            )

            assertTrue(SmartWindowContextEngine.isFirstRunCompleted(context))
            val saved = SnapWorkstationEcosystemEngine.loadOnboardingState(tempFilesDir)
            assertTrue(saved.completed)
            assertEquals(SnapWorkstationEcosystemEngine.StarterTrack.GAMING_CONSOLE, saved.selectedTrack)
            assertEquals(123456789L, saved.completedAtMs)
            assertFalse(FirstRunLaneOnboardingStore.shouldShowFirstRunWizard(context))

            // Upgraded user case: SmartWindowContextEngine is unset, legacy JSON is already completed
            context.getSharedPreferences("snapvm_smart_ux_prefs", Context.MODE_PRIVATE)
                .edit()
                .clear()
                .commit()
            SnapWorkstationEcosystemEngine.saveOnboardingState(
                context.filesDir,
                SnapWorkstationEcosystemEngine.OnboardingState(
                    completed = true,
                    selectedTrack = SnapWorkstationEcosystemEngine.StarterTrack.WINDOWS_VM_LAB,
                    completedAtMs = 99L
                )
            )
            assertFalse(FirstRunLaneOnboardingStore.shouldShowFirstRunWizard(context))
            assertTrue(SmartWindowContextEngine.isFirstRunCompleted(context))
        } finally {
            tempFilesDir.deleteRecursively()
        }
    }

    @Test
    fun phaseC_guestHelpersDecodeExactKotlinShwbAndXInput20ByteWireFrames() {
        val root = resolveRepoRoot()
        val linuxHelper = File(root, "scripts/guest-helpers/snapvm_hwbridge_linux.py")
        val winPyHelper = File(root, "scripts/guest-helpers/snapvm_hwbridge_win.py")
        val winCHelper = File(root, "scripts/guest-helpers/snapvm_hwbridge_win.c")
        val helperReadme = File(root, "scripts/guest-helpers/README.md")

        assertTrue(linuxHelper.isFile)
        assertTrue(winPyHelper.isFile)
        assertTrue(winCHelper.isFile)
        assertTrue(helperReadme.isFile)

        val stream = ByteArrayOutputStream()
        stream.write(
            SnapHwBridgeProtocol.encodeHostInfoFrame(
                summary = SnapRealFirmwareEngine.HostHardwareSplashSummary(
                    deviceModel = "SM-S936U",
                    socModel = "Snapdragon 8 Elite",
                    gpuSummary = "Adreno 830",
                    totalRamMb = 12288L,
                    availableRamMb = 6400L
                ),
                appVersion = "79.0.0"
            )
        )
        stream.write(
            SnapHwBridgeProtocol.encodeBatteryFrame(
                HostBatterySnapshot(
                    levelPercent = 83,
                    isCharging = true,
                    plugSourceLabel = "USB-C PD",
                    temperatureC = 31.5f,
                    lastSyncedAtMs = 1735599000000L
                )
            )
        )
        stream.write(SnapHwBridgeProtocol.encodeClipboardFrame("Hello from SnapVM\nLine 2"))

        val padState = SnapGamepadXInputBridge.XInputSlotState(
            slotIndex = 2,
            connected = true,
            buttons = 0x1041,
            leftTrigger = 17,
            rightTrigger = 240,
            thumbLX = -12345,
            thumbLY = 23456,
            thumbRX = -32768,
            thumbRY = 32767,
            packetNumber = 4242
        )
        assertEquals(20, padState.toWirePacket().size)
        stream.write(SnapHwBridgeProtocol.encodeGamepadXInputFrame(padState))
        stream.write(SnapHwBridgeProtocol.encodeFrame(SnapHwBridgeProtocol.MSG_HEARTBEAT, ByteArray(0)))

        val tmpBin = File.createTempFile("snap_hwbridge_test_", ".bin")
        try {
            tmpBin.writeBytes(stream.toByteArray())
            for (helper in listOf(linuxHelper, winPyHelper)) {
                val proc = ProcessBuilder("python3", helper.absolutePath, "--parse-file", tmpBin.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                val out = proc.inputStream.bufferedReader().readText()
                assertTrue("python3 timed out for ${helper.name}", proc.waitFor(10, TimeUnit.SECONDS))
                assertEquals("Helper ${helper.name} failed: $out", 0, proc.exitValue())

                assertTrue("Missing host_info in ${helper.name}: $out", out.contains("\"kind\": \"host_info\""))
                assertTrue("Missing SM-S936U in ${helper.name}: $out", out.contains("\"deviceModel\": \"SM-S936U\""))
                assertTrue("Missing battery in ${helper.name}: $out", out.contains("\"levelPercent\": 83"))
                assertTrue("Missing clipboard in ${helper.name}: $out", out.contains("Hello from SnapVM\\nLine 2"))
                assertTrue("Missing dwPacketNumber in ${helper.name}: $out", out.contains("\"dwPacketNumber\": 4242"))
                assertTrue("Missing wButtons in ${helper.name}: $out", out.contains("\"wButtons\": 4161"))
                assertTrue("Missing bLeftTrigger in ${helper.name}: $out", out.contains("\"bLeftTrigger\": 17"))
                assertTrue("Missing bRightTrigger in ${helper.name}: $out", out.contains("\"bRightTrigger\": 240"))
                assertTrue("Missing sThumbLX in ${helper.name}: $out", out.contains("\"sThumbLX\": -12345"))
                assertTrue("Missing sThumbLY in ${helper.name}: $out", out.contains("\"sThumbLY\": 23456"))
                assertTrue("Missing sThumbRX in ${helper.name}: $out", out.contains("\"sThumbRX\": -32768"))
                assertTrue("Missing sThumbRY in ${helper.name}: $out", out.contains("\"sThumbRY\": 32767"))
                assertTrue("Missing slot in ${helper.name}: $out", out.contains("\"slot\": 2"))
                assertTrue("Missing connected in ${helper.name}: $out", out.contains("\"connected\": 1"))
                assertTrue("Missing heartbeat in ${helper.name}: $out", out.contains("\"kind\": \"heartbeat\""))
            }
        } finally {
            tmpBin.delete()
        }

        // Static contract checks for standalone C11 Windows guest helper
        val cText = winCHelper.readText()
        assertTrue(cText.contains("\\\\.\\\\Global\\\\com.snapvm.hwbridge.0"))
        assertTrue(cText.contains("SNAP_HWBRIDGE_HEADER_BYTES 12u"))
        assertTrue(cText.contains("SNAP_HWBRIDGE_MAX_PAYLOAD 32768u"))
        assertTrue(cText.contains("SNAP_HWBRIDGE_MAX_CLIPBOARD 16384u"))
        assertTrue(cText.contains("sizeof(SnapXInputWirePacket) == XINPUT_PACKET_BYTES"))
        assertTrue(cText.contains("MSG_GAMEPAD_XINPUT 0x04u"))
        assertTrue(cText.contains("MSG_HEARTBEAT      0x7Fu"))
    }
}
