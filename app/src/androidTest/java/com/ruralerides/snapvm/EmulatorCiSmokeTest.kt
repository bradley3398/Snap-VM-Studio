package com.ruralerides.snapvm

import android.content.Context
import android.os.Build
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.MediumTest
import androidx.test.platform.app.InstrumentationRegistry
import com.ruralerides.snapvm.core.display.NativeDisplayJniBridge
import com.ruralerides.snapvm.engine.TouchInputCalibration
import com.ruralerides.snapvm.engine.VmRuntimeTunerConfig
import com.ruralerides.snapvm.engine.VmRuntimeTunerStore
import com.ruralerides.snapvm.engine.VmvgaVulkanIcdMode
import com.ruralerides.snapvm.ui.components.LiveDisplayInputTunerDialog
import com.ruralerides.snapvm.ui.components.LiveVmHealthSnapshot
import com.ruralerides.snapvm.viewmodel.ResolutionScalingMode
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Fast KVM-accelerated Android Emulator CI smoke suite.
 *
 * Exercises:
 * 1. Cold `MainActivity` launch, workspace switching, and native `libsnapvm_core.so` JNI load.
 * 2. `LiveDisplayInputTunerDialog` VMVGA Vulkan ICD A/B selector + `VmRuntimeTunerStore` persistence.
 * 3. `TouchInputCalibration` 4:3-in-20:9 landscape pillarbox & dynamic guest resize mapping.
 */
@RunWith(AndroidJUnit4::class)
@MediumTest
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class EmulatorCiSmokeTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val suiteName = "EmulatorCiSmokeTest"

    @Test
    fun case01_MainActivityLaunch_WorkspaceSwitchAndNativeJniSmoke() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case01_MainActivityLaunch", "emulator_ci") { notes ->
            assertEquals(BuildConfig.APPLICATION_ID, context.packageName)
            val nativeDir = File(context.applicationInfo.nativeLibraryDir)
            val hasCoreSo = File(nativeDir, "libsnapvm_core.so").isFile ||
                File(nativeDir, "libsnap_display_host.so").isFile
            notes["abi"] = Build.SUPPORTED_ABIS.joinToString(",")
            notes["hasCoreSo"] = hasCoreSo.toString()
            notes["isNativeLoaded"] = NativeDisplayJniBridge.isNativeLoaded.toString()
            if (hasCoreSo) {
                assertTrue(
                    "NativeDisplayJniBridge must load bundled libsnapvm_core/libsnap_display_host",
                    NativeDisplayJniBridge.isNativeLoaded
                )
                val hostPageSize = NativeDisplayJniBridge.nativeGetHostPageSize()
                notes["hostPageSize"] = hostPageSize.toString()
                assertTrue("Host page size must be >= 4096 (got $hostPageSize)", hostPageSize >= 4096)
            }

            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use {
                    assertTrue(
                        "MainActivity splash/welcome must settle cleanly",
                        SnapLabAuditHarness.waitForSplashAndWelcomeDismissed(composeRule)
                    )
                    val visited = mutableListOf<String>()
                    listOf("mode_switch_vm", "mode_switch_wine", "mode_switch_snapos_v2", "mode_switch_vm").forEach { tag ->
                        SnapLabAuditHarness.clickAnyTagIfPresent(composeRule, listOf(tag), timeoutMs = 8_000L)
                            ?.let { visited.add(it) }
                    }
                    notes["visitedWorkspaces"] = visited.joinToString(",")
                    assertEquals("All 4 workspace switches must succeed without crash", 4, visited.size)
                }
            }
        }
    }

    @Test
    fun case02_LiveTuner_VmvgaVulkanIcdSelector_TogglesAndPersists() {
        val testVmId = 987_654
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case02_LiveTunerVmvgaIcd", "emulator_ci") { notes ->
            try {
                VmRuntimeTunerStore.save(
                    context,
                    testVmId,
                    VmRuntimeTunerConfig(vmvgaVulkanIcdMode = VmvgaVulkanIcdMode.SYSTEM_DEFAULT)
                )
                SnapLabAuditHarness.withWelcomeBypassed(context) {
                    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                        scenario.onActivity { activity ->
                            activity.setContent {
                                MaterialTheme {
                                    var cfg by remember {
                                        mutableStateOf(VmRuntimeTunerStore.load(context, testVmId))
                                    }
                                    LiveDisplayInputTunerDialog(
                                        vmName = "Win7 Aero CI Smoke",
                                        config = cfg,
                                        health = LiveVmHealthSnapshot(
                                            activeDisplayPathLabel = "SnapQGE 3D-AHB",
                                            framebufferWidth = 1024,
                                            framebufferHeight = 768,
                                            usbController = "usb-tablet",
                                            activeTbSizeMb = 512,
                                            guestRamMb = 4096,
                                            hostMemAvailableMb = 3072,
                                            hostMemTotalMb = 8192
                                        ),
                                        onSelectDisplayPath = { mode ->
                                            cfg = VmRuntimeTunerStore.save(context, testVmId, cfg.copy(displayPathMode = mode))
                                        },
                                        onSelectRefreshRate = { hz ->
                                            cfg = VmRuntimeTunerStore.save(context, testVmId, cfg.copy(refreshRateHz = hz, refreshHzExplicit = true))
                                        },
                                        onUpdateConfig = { updated ->
                                            cfg = VmRuntimeTunerStore.save(context, testVmId, updated)
                                        },
                                        onResyncGeometryNow = { "1024x768 synced" },
                                        onResetAutoHealAndRetest = {},
                                        showVmvgaVulkanIcdToggle = true,
                                        turnipIcdAvailable = true,
                                        turnipIcdLabel = "freedreno_icd.json",
                                        onDismiss = {}
                                    )
                                }
                            }
                        }

                        composeRule.waitForIdle()
                        composeRule.onNodeWithTag("live_display_input_tuner_dialog", useUnmergedTree = true)
                            .assertIsDisplayed()

                        val turnipTag = "live_tuner_vmvga_icd_${VmvgaVulkanIcdMode.TURNIP_CUSTOM.storageKey}"
                        val systemTag = "live_tuner_vmvga_icd_${VmvgaVulkanIcdMode.SYSTEM_DEFAULT.storageKey}"

                        composeRule.onNodeWithTag(turnipTag, useUnmergedTree = true)
                            .performScrollTo()
                            .assertIsDisplayed()
                            .performClick()
                        composeRule.waitForIdle()
                        assertEquals(
                            "Selecting Turnip ICD chip must persist TURNIP_CUSTOM",
                            VmvgaVulkanIcdMode.TURNIP_CUSTOM,
                            VmRuntimeTunerStore.load(context, testVmId).vmvgaVulkanIcdMode
                        )

                        composeRule.onNodeWithTag(systemTag, useUnmergedTree = true)
                            .performScrollTo()
                            .assertIsDisplayed()
                            .performClick()
                        composeRule.waitForIdle()
                        assertEquals(
                            "Selecting System Vulkan chip must restore SYSTEM_DEFAULT",
                            VmvgaVulkanIcdMode.SYSTEM_DEFAULT,
                            VmRuntimeTunerStore.load(context, testVmId).vmvgaVulkanIcdMode
                        )
                        notes["icdRoundTrip"] = "SYSTEM_DEFAULT->TURNIP_CUSTOM->SYSTEM_DEFAULT"
                    }
                }
            } finally {
                VmRuntimeTunerStore.save(
                    context,
                    testVmId,
                    VmRuntimeTunerConfig(vmvgaVulkanIcdMode = VmvgaVulkanIcdMode.SYSTEM_DEFAULT)
                )
            }
        }
    }

    @Test
    fun case03_TouchInputCalibration_PillarboxLandscapeAndResolutionSwitches() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case03_TouchCalibration", "emulator_ci") { notes ->
            // 20:9 landscape screen (2340x1080) hosting 4:3 guest (1024x768) under FIT_ASPECT:
            // scale = 1080 / 768 = 1.40625 -> rendered 1440x1080 -> pillarbox left = 450px, right = 1890px
            val canvasW = 2340f
            val canvasH = 1080f
            val vp = TouchInputCalibration.computeDisplayViewportRect(
                canvasWidth = canvasW,
                canvasHeight = canvasH,
                fbWidth = 1024,
                fbHeight = 768,
                scalingMode = ResolutionScalingMode.FIT_ASPECT
            )
            assertTrue("Expected pillarbox left ~450f, got ${vp.left}", abs(vp.left - 450f) <= 1.5f)
            assertTrue("Expected rendered width ~1440f, got ${vp.width}", abs(vp.width - 1440f) <= 1.5f)
            assertTrue("Expected rendered height ~1080f, got ${vp.height}", abs(vp.height - 1080f) <= 1.5f)

            val (leftMarginX, _) = TouchInputCalibration.mapCanvasPointToFramebuffer(
                touchX = 100f, touchY = 540f,
                canvasWidth = canvasW, canvasHeight = canvasH,
                fbWidth = 1024, fbHeight = 768,
                scalingMode = ResolutionScalingMode.FIT_ASPECT
            )
            assertEquals("Touch in left pillarbox must clamp to fbX=0", 0, leftMarginX)

            val (rightEdgeX, bottomEdgeY) = TouchInputCalibration.mapCanvasPointToFramebuffer(
                touchX = vp.right, touchY = vp.bottom,
                canvasWidth = canvasW, canvasHeight = canvasH,
                fbWidth = 1024, fbHeight = 768,
                scalingMode = ResolutionScalingMode.FIT_ASPECT
            )
            assertEquals("Touch at rendered right edge must map to fbX=1023", 1023, rightEdgeX)
            assertEquals("Touch at rendered bottom edge must map to fbY=767", 767, bottomEdgeY)

            // Verify dynamic guest resolution switches (BIOS 640x480 -> text/boot 720x400 -> Aero 1024x768)
            val modes = listOf(640 to 480, 720 to 400, 1024 to 768)
            modes.forEach { (fw, fh) ->
                val (cx, cy) = TouchInputCalibration.mapCanvasPointToFramebuffer(
                    touchX = canvasW / 2f,
                    touchY = canvasH / 2f,
                    canvasWidth = canvasW,
                    canvasHeight = canvasH,
                    fbWidth = fw,
                    fbHeight = fh,
                    scalingMode = ResolutionScalingMode.FIT_ASPECT
                )
                assertNotNull(cx)
                assertTrue("Center X for ${fw}x${fh} expected ~${fw / 2}, got $cx", abs(cx - (fw - 1) / 2) <= 1)
                assertTrue("Center Y for ${fw}x${fh} expected ~${fh / 2}, got $cy", abs(cy - (fh - 1) / 2) <= 1)
            }
            notes["pillarboxRect"] = "${vp.left.toInt()},${vp.top.toInt()},${vp.width.toInt()}x${vp.height.toInt()}"
            notes["modesVerified"] = modes.joinToString("->") { "${it.first}x${it.second}" }
        }
    }
}
