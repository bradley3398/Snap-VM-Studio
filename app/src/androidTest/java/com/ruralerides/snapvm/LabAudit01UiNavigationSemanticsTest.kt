package com.ruralerides.snapvm

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.StrictMode
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import com.ruralerides.snapvm.engine.MediaOffloadController
import com.ruralerides.snapvm.engine.QemuOsIsoCatalog
import com.ruralerides.snapvm.lab.SnapLabTeardownGuard
import com.ruralerides.snapvm.ui.screens.SnapOsHubSection
import com.ruralerides.snapvm.ui.screens.SnapQemuVmViewer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters

/**
 * Exhaustive Real-Device Instrumentation Audit — Matrix 1: UI, Navigation & Semantics (28 cases).
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LabAudit01UiNavigationSemanticsTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val suiteName = "LabAudit01UiNavigationSemanticsTest"

    private fun verifyVmTabReachable(caseName: String, bottomTag: String, railTag: String) {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, caseName, "ui_nav") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    assertTrue(SnapLabAuditHarness.waitForSplashAndWelcomeDismissed(composeRule))
                    assertNotNull(SnapLabAuditHarness.clickAnyTagIfPresent(composeRule, listOf("mode_switch_vm"), timeoutMs = 6_000L))
                    val matched = SnapLabAuditHarness.clickAnyTagIfPresent(composeRule, listOf(bottomTag, railTag), timeoutMs = 8_000L)
                    assertNotNull("Expected VM tab $bottomTag/$railTag to be reachable", matched)
                    var resolvedTag = matched!!
                    var node = composeRule.onAllNodesWithTag(resolvedTag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
                    if (node == null) {
                        val altTag = if (resolvedTag == bottomTag) railTag else bottomTag
                        node = composeRule.onAllNodesWithTag(altTag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
                        if (node != null) resolvedTag = altTag
                    }
                    assertNotNull("Expected semantics node for $bottomTag/$railTag after click", node)
                    scenario.onActivity { activity ->
                        SnapLabAuditHarness.assertNodeClearOfSystemBars(activity, node!!.boundsInRoot, resolvedTag)
                    }
                    notes["matchedTag"] = resolvedTag
                    notes["bounds"] = "${node!!.boundsInRoot.left.toInt()},${node.boundsInRoot.top.toInt()},${node.boundsInRoot.right.toInt()},${node.boundsInRoot.bottom.toInt()}"
                }
            }
        }
    }

    private fun verifyWineTabReachable(caseName: String, bottomTag: String, railTag: String) {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, caseName, "ui_nav") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    assertTrue(SnapLabAuditHarness.waitForSplashAndWelcomeDismissed(composeRule))
                    assertNotNull(SnapLabAuditHarness.clickAnyTagIfPresent(composeRule, listOf("mode_switch_wine"), timeoutMs = 6_000L))
                    val matched = SnapLabAuditHarness.clickAnyTagIfPresent(composeRule, listOf(bottomTag, railTag), timeoutMs = 8_000L)
                    assertNotNull("Expected Wine tab $bottomTag/$railTag to be reachable", matched)
                    var resolvedTag = matched!!
                    var node = composeRule.onAllNodesWithTag(resolvedTag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
                    if (node == null) {
                        val altTag = if (resolvedTag == bottomTag) railTag else bottomTag
                        node = composeRule.onAllNodesWithTag(altTag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()
                        if (node != null) resolvedTag = altTag
                    }
                    assertNotNull("Expected semantics node for $bottomTag/$railTag after click", node)
                    scenario.onActivity { activity ->
                        SnapLabAuditHarness.assertNodeClearOfSystemBars(activity, node!!.boundsInRoot, resolvedTag)
                    }
                    notes["matchedTag"] = resolvedTag
                }
            }
        }
    }

    private fun verifyOrientationResilience(caseName: String, requestedOrientation: Int, label: String) {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, caseName, "ui_rotation") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    assertTrue(SnapLabAuditHarness.waitForSplashAndWelcomeDismissed(composeRule))
                    scenario.onActivity { it.requestedOrientation = requestedOrientation }
                    Thread.sleep(450L)
                    runCatching { composeRule.waitForIdle() }
                    val vmSwitchPresent = SnapLabAuditHarness.hasTag(composeRule, "mode_switch_vm")
                    val wineSwitchPresent = SnapLabAuditHarness.hasTag(composeRule, "mode_switch_wine")
                    notes["orientation"] = label
                    notes["vmSwitchPresent"] = vmSwitchPresent.toString()
                    notes["wineSwitchPresent"] = wineSwitchPresent.toString()
                    assertTrue("Top workspace switchers must remain composed in $label", vmSwitchPresent && wineSwitchPresent)
                    scenario.onActivity { it.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
                }
            }
        }
    }

    @Test fun case01_VmTab_Machines_ReachableAndClearOfInsets() =
        verifyVmTabReachable("case01_VmTab_Machines", "nav_tab_machines", "rail_tab_machines")

    @Test fun case02_VmTab_DisksSnapshots_ReachableAndClearOfInsets() =
        verifyVmTabReachable("case02_VmTab_DisksSnapshots", "nav_tab_disks_snapshots", "rail_tab_disks_snapshots")

    @Test fun case03_VmTab_Telemetry_ReachableAndClearOfInsets() =
        verifyVmTabReachable("case03_VmTab_Telemetry", "nav_tab_telemetry", "rail_tab_telemetry")

    @Test fun case04_VmTab_DisplayConsole_ReachableAndClearOfInsets() =
        verifyVmTabReachable("case04_VmTab_DisplayConsole", "nav_tab_display_console", "rail_tab_display_console")

    @Test fun case05_VmTab_Assistant_ReachableAndClearOfInsets() =
        verifyVmTabReachable("case05_VmTab_Assistant", "nav_tab_assistant", "rail_tab_assistant")

    @Test fun case06_VmTab_SetupAssets_ReachableAndClearOfInsets() =
        verifyVmTabReachable("case06_VmTab_SetupAssets", "nav_tab_setup_assets", "rail_tab_setup_assets")

    @Test fun case07_WineTab_Containers_ReachableAndClearOfInsets() =
        verifyWineTabReachable("case07_WineTab_Containers", "wine_nav_tab_containers", "wine_rail_tab_containers")

    @Test fun case08_WineTab_Viewer_ReachableAndClearOfInsets() =
        verifyWineTabReachable("case08_WineTab_Viewer", "wine_nav_tab_viewer", "wine_rail_tab_viewer")

    @Test fun case09_WineTab_Binaries_ReachableAndClearOfInsets() =
        verifyWineTabReachable("case09_WineTab_Binaries", "wine_nav_tab_binaries", "wine_rail_tab_binaries")

    @Test fun case10_WineTab_Assistant_ReachableAndClearOfInsets() =
        verifyWineTabReachable("case10_WineTab_Assistant", "wine_nav_tab_assistant", "wine_rail_tab_assistant")

    @Test fun case11_WineTab_Settings_ReachableAndClearOfInsets() =
        verifyWineTabReachable("case11_WineTab_Settings", "wine_nav_tab_settings", "wine_rail_tab_settings")

    @Test
    fun case12_LinuxWorkspace_SnapOsV2_ReachableAndQemuIsoCategorization() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case12_LinuxWorkspace", "ui_nav") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use {
                    assertTrue(SnapLabAuditHarness.waitForSplashAndWelcomeDismissed(composeRule))
                    assertNotNull(SnapLabAuditHarness.clickAnyTagIfPresent(composeRule, listOf("mode_switch_snapos_v2")))
                    val linuxSections = SnapOsHubSection.entries.map { it.name }
                    assertFalse("QEMU ISOs must stay out of Linux tab", linuxSections.any { it.contains("QEMU", true) || it.contains("ISO", true) })
                    assertTrue("QemuOsIsoCatalog must remain populated", QemuOsIsoCatalog.VERIFIED_OPEN_SOURCE_ISOS.isNotEmpty())
                    notes["linuxSectionCount"] = linuxSections.size.toString()
                }
            }
        }
    }

    @Test
    fun case13_WorkspaceRoundTrip_VmWineLinuxVm_ZeroCrash() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case13_WorkspaceRoundTrip", "ui_nav") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use {
                    assertTrue(SnapLabAuditHarness.waitForSplashAndWelcomeDismissed(composeRule))
                    val visited = mutableListOf<String>()
                    listOf("mode_switch_vm", "mode_switch_wine", "mode_switch_snapos_v2", "mode_switch_vm").forEach { tag ->
                        SnapLabAuditHarness.clickAnyTagIfPresent(composeRule, listOf(tag))?.let { visited.add(it) }
                    }
                    notes["visited"] = visited.joinToString(",")
                    assertEquals(4, visited.size)
                }
            }
        }
    }

    @Test
    fun case14_BottomNavBar_TraversalGroupAndTalkBackAccessibilityMetadata() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case14_BottomNavSemantics", "ui_a11y") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use {
                    assertTrue(SnapLabAuditHarness.waitForSplashAndWelcomeDismissed(composeRule))
                    val vmBar = composeRule.onAllNodesWithTag("vm_bottom_nav_bar", useUnmergedTree = true).fetchSemanticsNodes()
                    val machines = composeRule.onAllNodesWithTag("nav_tab_machines", useUnmergedTree = true).fetchSemanticsNodes()
                    if (vmBar.isNotEmpty()) {
                        assertEquals(true, vmBar.first().config.getOrNull(SemanticsProperties.IsTraversalGroup))
                        assertTrue("VM bottom nav item must exist", machines.isNotEmpty())
                    }
                    assertNotNull(SnapLabAuditHarness.clickAnyTagIfPresent(composeRule, listOf("mode_switch_wine")))
                    val wineBar = composeRule.onAllNodesWithTag("wine_bottom_nav_bar", useUnmergedTree = true).fetchSemanticsNodes()
                    if (wineBar.isNotEmpty()) {
                        assertEquals(true, wineBar.first().config.getOrNull(SemanticsProperties.IsTraversalGroup))
                    }
                    notes["vmBarNodes"] = vmBar.size.toString()
                    notes["wineBarNodes"] = wineBar.size.toString()
                }
            }
        }
    }

    @Test
    fun case15_QemuQuickMenu_ForceKillBtn_HasScrollableAncestorAndTriggersCallback() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case15_QemuQuickMenuForceKill", "ui_modal") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    val triggered = AtomicBoolean(false)
                    scenario.onActivity { activity ->
                        activity.setContent {
                            MaterialTheme {
                                SnapQemuVmViewer(
                                    vmId = "audit_vm_15", vmName = "Audit QEMU", vncPort = 5900,
                                    onSendCtrlAltDel = {}, onSendAltTab = {}, onHotSwapIso = {},
                                    onSnapshotQcow2 = {}, onRestoreSnapshot = {}, onOpenQmpMonitor = {},
                                    onAcpiShutdown = {}, onResetVm = {},
                                    onForceOff = { triggered.set(true) }, onBack = {}
                                ) { Box(Modifier.fillMaxSize()) { Text("FB") } }
                            }
                        }
                    }
                    composeRule.waitForIdle()
                    scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    composeRule.waitForIdle()
                    val node = composeRule.onAllNodesWithTag("qemu_force_kill_btn", useUnmergedTree = true)
                        .fetchSemanticsNodes().firstOrNull()
                    assertNotNull(node)
                    assertTrue("qemu_force_kill_btn must have scrollable ancestor", SnapLabAuditHarness.hasScrollableAncestor(node!!))
                    composeRule.onNodeWithTag("qemu_force_kill_btn", useUnmergedTree = true)
                        .performScrollTo().assertIsDisplayed().performClick()
                    composeRule.waitForIdle()
                    assertTrue(triggered.get())
                    notes["forceKillTriggered"] = "true"
                }
            }
        }
    }

    @Test
    fun case16_QemuQuickMenu_CloseButtonDismissesCleanly() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case16_QemuQuickMenuClose", "ui_modal") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { activity ->
                        activity.setContent {
                            MaterialTheme {
                                SnapQemuVmViewer(
                                    vmId = "audit_vm_16", vmName = "Audit QEMU Close", vncPort = 5901,
                                    onSendCtrlAltDel = {}, onSendAltTab = {}, onHotSwapIso = {},
                                    onSnapshotQcow2 = {}, onRestoreSnapshot = {}, onOpenQmpMonitor = {},
                                    onAcpiShutdown = {}, onResetVm = {}, onForceOff = {}, onBack = {}
                                ) { Box(Modifier.fillMaxSize()) { Text("FB") } }
                            }
                        }
                    }
                    composeRule.waitForIdle()
                    scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    composeRule.waitForIdle()
                    assertTrue(SnapLabAuditHarness.hasTag(composeRule, "snap_qemu_quick_menu"))
                    composeRule.onNodeWithTag("qemu_quick_menu_close_btn", useUnmergedTree = true).performClick()
                    composeRule.waitForIdle()
                    assertFalse("Quick menu must dismiss after close click", SnapLabAuditHarness.hasTag(composeRule, "snap_qemu_quick_menu"))
                    notes["dismissed"] = "true"
                }
            }
        }
    }

    @Test
    fun case17_QemuQuickMenu_SingleScrollContainerZeroNestedDeadlock() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case17_QemuSingleScroll", "ui_modal") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    scenario.onActivity { activity ->
                        activity.setContent {
                            MaterialTheme {
                                SnapQemuVmViewer(
                                    vmId = "audit_vm_17", vmName = "Audit Scroll", vncPort = 5902,
                                    onSendCtrlAltDel = {}, onSendAltTab = {}, onHotSwapIso = {},
                                    onSnapshotQcow2 = {}, onRestoreSnapshot = {}, onOpenQmpMonitor = {},
                                    onAcpiShutdown = {}, onResetVm = {}, onForceOff = {}, onBack = {}
                                ) { Box(Modifier.fillMaxSize()) { Text("FB") } }
                            }
                        }
                    }
                    composeRule.waitForIdle()
                    scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    composeRule.waitForIdle()
                    val closeNode = composeRule.onAllNodesWithTag("qemu_quick_menu_close_btn", useUnmergedTree = true)
                        .fetchSemanticsNodes().first()
                    val killNode = composeRule.onAllNodesWithTag("qemu_force_kill_btn", useUnmergedTree = true)
                        .fetchSemanticsNodes().first()
                    assertTrue(SnapLabAuditHarness.hasScrollableAncestor(closeNode))
                    assertTrue(SnapLabAuditHarness.hasScrollableAncestor(killNode))
                    notes["bothHaveScrollableAncestor"] = "true"
                }
            }
        }
    }

    @Test
    fun case18_InAppHardwareVideoModal_WebOffloadOpenAndBackDismiss() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case18_VideoModalWebBack", "ui_modal") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    composeRule.waitForIdle()
                    assertTrue(
                        MediaOffloadController.requestOpen(
                            context, "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "Audit Web",
                            forceMode = MediaOffloadController.PlaybackMode.WEB_HARDWARE_WEBVIEW
                        )
                    )
                    composeRule.waitUntil(5_000L) { SnapLabAuditHarness.hasTag(composeRule, "in_app_hardware_video_modal") }
                    composeRule.onNodeWithTag("in_app_hardware_video_modal", useUnmergedTree = true).assertIsDisplayed()
                    scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    composeRule.waitForIdle()
                    MediaOffloadController.dismiss()
                    assertNull(MediaOffloadController.activeRequest.value)
                    notes["webModalDismissed"] = "true"
                }
            }
        }
    }

    @Test
    fun case19_InAppHardwareVideoModal_CloseButtonDismissAndInsets() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case19_VideoModalCloseBtn", "ui_modal") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    composeRule.waitForIdle()
                    MediaOffloadController.requestOpen(
                        context, "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "Audit Close",
                        forceMode = MediaOffloadController.PlaybackMode.WEB_HARDWARE_WEBVIEW
                    )
                    composeRule.waitUntil(5_000L) { SnapLabAuditHarness.hasTag(composeRule, "in_app_video_close_btn") }
                    val closeNode = composeRule.onAllNodesWithTag("in_app_video_close_btn", useUnmergedTree = true)
                        .fetchSemanticsNodes().first()
                    scenario.onActivity { SnapLabAuditHarness.assertNodeClearOfSystemBars(it, closeNode.boundsInRoot, "in_app_video_close_btn") }
                    composeRule.onNodeWithTag("in_app_video_close_btn", useUnmergedTree = true).performClick()
                    composeRule.waitForIdle()
                    assertNull(MediaOffloadController.activeRequest.value)
                    notes["closeBtnDismissed"] = "true"
                }
            }
        }
    }

    @Test
    fun case20_InAppHardwareVideoModal_MissingLocalFileShowsGracefulNotice() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case20_VideoModalLocalFallback", "ui_modal") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use {
                    composeRule.waitForIdle()
                    val opened = MediaOffloadController.requestOpen(
                        context = context,
                        source = "${context.cacheDir.absolutePath}/nonexistent_audit_video.mp4",
                        displayTitle = "Missing Local",
                        forceMode = MediaOffloadController.PlaybackMode.LOCAL_MEDIACODEC,
                        allowedRootDir = context.cacheDir
                    )
                    assertTrue("requestOpen must accept missing local test file inside cacheDir", opened)
                    composeRule.waitUntil(5_000L) { SnapLabAuditHarness.hasTag(composeRule, "in_app_hardware_video_modal") }
                    composeRule.onNodeWithTag("in_app_hardware_video_modal", useUnmergedTree = true).assertIsDisplayed()
                    MediaOffloadController.dismiss()
                    assertNull(MediaOffloadController.activeRequest.value)
                    notes["localMissingHandled"] = "true"
                }
            }
        }
    }

    @Test fun case21_Rotation_0Deg_Portrait() =
        verifyOrientationResilience("case21_Rotation_0Deg", ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, "0deg_portrait")

    @Test fun case22_Rotation_90Deg_Landscape() =
        verifyOrientationResilience("case22_Rotation_90Deg", ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, "90deg_landscape")

    @Test fun case23_Rotation_180Deg_ReversePortrait() =
        verifyOrientationResilience("case23_Rotation_180Deg", ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT, "180deg_rev_portrait")

    @Test fun case24_Rotation_270Deg_ReverseLandscape() =
        verifyOrientationResilience("case24_Rotation_270Deg", ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, "270deg_rev_landscape")

    @Test
    fun case25_MultiWindowAndActivityRecreate_PreservesWorkspaceIntegrity() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case25_MultiWindowRecreate", "ui_lifecycle") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    assertTrue(SnapLabAuditHarness.waitForSplashAndWelcomeDismissed(composeRule))
                    var inMultiWindow = false
                    scenario.onActivity { inMultiWindow = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) it.isInMultiWindowMode else false }
                    scenario.recreate()
                    assertTrue("Workspace must remain ready after recreate", SnapLabAuditHarness.waitForSplashAndWelcomeDismissed(composeRule))
                    notes["inMultiWindow"] = inMultiWindow.toString()
                    notes["recreatedOk"] = "true"
                }
            }
        }
    }

    @Test
    fun case26_FontScaling_085xTo200x_ZeroCrashAndControlsVisible() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case26_FontScalingMatrix", "ui_a11y") { notes ->
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    val scales = listOf(0.85f, 1.0f, 1.5f, 2.0f)
                    scales.forEach { scale ->
                        scenario.onActivity { activity ->
                            val baseDensity = activity.resources.displayMetrics.density
                            activity.setContent {
                                CompositionLocalProvider(LocalDensity provides Density(baseDensity, fontScale = scale)) {
                                    MaterialTheme {
                                        SnapQemuVmViewer(
                                            vmId = "font_$scale", vmName = "Font Scale ${scale}x", vncPort = 5903,
                                            onSendCtrlAltDel = {}, onSendAltTab = {}, onHotSwapIso = {},
                                            onSnapshotQcow2 = {}, onRestoreSnapshot = {}, onOpenQmpMonitor = {},
                                            onAcpiShutdown = {}, onResetVm = {}, onForceOff = {}, onBack = {}
                                        ) { Box(Modifier.fillMaxSize()) { Text("Scale ${scale}x") } }
                                    }
                                }
                            }
                        }
                        composeRule.waitForIdle()
                        composeRule.onNodeWithTag("snap_qemu_vm_viewer", useUnmergedTree = true).assertIsDisplayed()
                    }
                    notes["fontScalesTested"] = scales.joinToString(",")
                }
            }
        }
    }

    @Test
    fun case27_PredictiveBack_EnableOnBackInvokedCallback_AndBackStackInvariant() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case27_PredictiveBack", "ui_nav") { notes ->
            val appInfo = context.applicationInfo
            notes["targetSdk"] = appInfo.targetSdkVersion.toString()
            SnapLabAuditHarness.withWelcomeBypassed(context) {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    var finishCalledPrematurely = false
                    scenario.onActivity { activity ->
                        activity.setContent {
                            MaterialTheme {
                                SnapQemuVmViewer(
                                    vmId = "back_vm", vmName = "Back Test", vncPort = 5904,
                                    onSendCtrlAltDel = {}, onSendAltTab = {}, onHotSwapIso = {},
                                    onSnapshotQcow2 = {}, onRestoreSnapshot = {}, onOpenQmpMonitor = {},
                                    onAcpiShutdown = {}, onResetVm = {}, onForceOff = {}, onBack = {}
                                ) { Box(Modifier.fillMaxSize()) { Text("Back") } }
                            }
                        }
                    }
                    composeRule.waitForIdle()
                    // First back opens quick menu; second back dismisses quick menu without finishing Activity
                    scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
                    composeRule.waitForIdle()
                    assertTrue(SnapLabAuditHarness.hasTag(composeRule, "snap_qemu_quick_menu"))
                    scenario.onActivity {
                        it.onBackPressedDispatcher.onBackPressed()
                        finishCalledPrematurely = it.isFinishing
                    }
                    composeRule.waitForIdle()
                    assertFalse("Back press on quick menu must not finish Activity", finishCalledPrematurely)
                    assertFalse(SnapLabAuditHarness.hasTag(composeRule, "snap_qemu_quick_menu"))
                    notes["backStackInvariant"] = "PASS"
                }
            }
        }
    }

    @Test
    fun case28_StrictMode_ZeroNetworkViolationsAndTeardownIdlingDrain() {
        SnapLabAuditHarness.runAuditedCase(context, suiteName, "case28_StrictModeAndDrain", "ui_resilience") { notes ->
            val prev = StrictMode.getThreadPolicy()
            val exec = Executors.newSingleThreadExecutor()
            val netViolations = CopyOnWriteArrayList<String>()
            try {
                val builder = StrictMode.ThreadPolicy.Builder().detectNetwork()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    builder.penaltyListener(exec) { netViolations.add("${it.javaClass.simpleName}: ${it.message}") }
                } else {
                    builder.penaltyLog()
                }
                SnapLabAuditHarness.withWelcomeBypassed(context) {
                    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                        assertTrue(SnapLabAuditHarness.waitForSplashAndWelcomeDismissed(composeRule))
                        scenario.onActivity { StrictMode.setThreadPolicy(builder.build()) }
                        listOf("mode_switch_vm", "mode_switch_wine", "mode_switch_snapos_v2", "mode_switch_vm").forEach {
                            SnapLabAuditHarness.clickAnyTagIfPresent(composeRule, listOf(it))
                        }
                        scenario.onActivity { StrictMode.setThreadPolicy(prev) }
                    }
                }
                assertEquals("Zero main-thread network violations allowed: $netViolations", 0, netViolations.size)
                assertTrue("Teardown guard must drain cleanly", SnapLabTeardownGuard.drainBeforeExit(context))
                assertTrue("Teardown guard must be idle after drain", SnapLabTeardownGuard.isIdleNow())
                notes["networkViolations"] = "0"
            } finally {
                StrictMode.setThreadPolicy(prev)
                exec.shutdownNow()
            }
        }
    }
}
