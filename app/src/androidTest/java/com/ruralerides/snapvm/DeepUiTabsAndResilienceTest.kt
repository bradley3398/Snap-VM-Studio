package com.ruralerides.snapvm

import android.content.Context
import android.os.Build
import android.os.StrictMode
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import androidx.test.platform.app.InstrumentationRegistry
import com.ruralerides.snapvm.core.gpu.GpuDriverManager
import com.ruralerides.snapvm.core.gpu.VerifiedGpuDriverCatalog
import com.ruralerides.snapvm.core.runtime.OptionalRuntimePacksRegistry
import com.ruralerides.snapvm.core.wine.WcpComponentManager
import com.ruralerides.snapvm.core.wine.WineProfileEngine
import com.ruralerides.snapvm.data.AppDatabase
import com.ruralerides.snapvm.data.VirtualMachineEntity
import com.ruralerides.snapvm.data.VmSnapshotEntity
import com.ruralerides.snapvm.engine.MediaOffloadController
import com.ruralerides.snapvm.engine.QemuOsIsoCatalog
import com.ruralerides.snapvm.engine.RootfsSafeIo
import com.ruralerides.snapvm.engine.SnapLinuxContainerConfigStore
import com.ruralerides.snapvm.engine.SnapLinuxContainerEngine
import com.ruralerides.snapvm.engine.SnapLinuxPowerOsSuiteEngine
import com.ruralerides.snapvm.engine.SnapLinuxSteamAndGamingEngine
import com.ruralerides.snapvm.engine.SnapStoreAndAppHubEngine
import com.ruralerides.snapvm.lab.SnapLabAutomationHooks
import com.ruralerides.snapvm.lab.SnapLabTeardownGuard
import com.ruralerides.snapvm.ui.screens.SnapOsHubSection
import com.ruralerides.snapvm.ui.screens.SnapQemuVmViewer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-Device Instrumentation Suite — Deep UI Tabs, Quick Menus, Play-Safe Media Offload & Resilience:
 *
 * 1. Top-level workspace & tab crawl under `StrictMode` verifying zero crashes, zero main-thread
 *    network violations, proper categorization (QEMU ISOs under VMs/QEMU — NOT Linux), Steam &
 *    SnapStore, `.wcp` component manager, Verified GPU Driver Catalog, Optional Runtime Packs
 *    (DOSBox-X / 86Box / `llama.cpp` / LiteRT / opt-in Wireless-ADB & Shizuku with PRoot fallback),
 *    and Play-safe `MediaOffloadController` (zero `yt-dlp`).
 * 2. Live UI contract check for QEMU Quick Menu (`qemu_force_kill_btn` -> `onForceOff`) and
 *    `InAppHardwareVideoModal` (`in_app_hardware_video_modal`) rendered inside `MainActivity`.
 * 3. Room DB (`snapvm_local_db`) CRUD integrity, malformed/truncated JSON recovery, `.wcp` zip-slip
 *    & bad-archive rejection, rootfs jail clamping, and zero temporary test-file leaks.
 *
 * Every test flushes `DeepUiTabsAndResilienceTest_<testName>.json` inside `finally` to
 * `targetContext.getExternalFilesDir("snapvm_lab")` and never deletes `snapvm_lab` on teardown.
 */
@RunWith(AndroidJUnit4::class)
@LargeTest
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class DeepUiTabsAndResilienceTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun flushLabTelemetry(
        testName: String,
        passed: Boolean,
        notes: List<String>,
        error: Throwable? = null
    ) {
        val fullName = "${javaClass.simpleName}_$testName"
        val combinedNotes = linkedMapOf<String, String>().apply {
            put("suite", javaClass.simpleName)
            put("status", if (passed) "PASS" else "FAIL")
            notes.forEachIndexed { idx, entry ->
                val eq = entry.indexOf('=')
                if (eq > 0) {
                    put(entry.substring(0, eq), entry.substring(eq + 1))
                } else {
                    put("note_$idx", entry)
                }
            }
            if (error != null) {
                put("error", "${error.javaClass.simpleName}: ${error.message}")
            }
        }
        runCatching {
            SnapLabAutomationHooks.captureAndSaveSnapshot(
                context = context,
                testName = fullName,
                engine = "ui_resilience",
                extraNotes = combinedNotes
            )
        }
    }

    private fun withWelcomeBypassed(block: () -> Unit) {
        val prefs = context.getSharedPreferences("snapvm_studio_prefs", Context.MODE_PRIVATE)
        val prevHasKey = prefs.contains("show_welcome_on_launch")
        val prevVal = prefs.getBoolean("show_welcome_on_launch", true)
        prefs.edit().putBoolean("show_welcome_on_launch", false).commit()
        try {
            block()
        } finally {
            val edit = prefs.edit()
            if (prevHasKey) {
                edit.putBoolean("show_welcome_on_launch", prevVal)
            } else {
                edit.remove("show_welcome_on_launch")
            }
            edit.commit()
        }
    }

    private fun hasTag(tag: String): Boolean = runCatching {
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }.getOrDefault(false)

    private fun hasScrollableAncestor(node: SemanticsNode): Boolean {
        var parent = node.parent
        while (parent != null) {
            if (SemanticsActions.ScrollBy in parent.config || SemanticsActions.ScrollToIndex in parent.config) {
                return true
            }
            parent = parent.parent
        }
        return false
    }

    private fun clickNodeSafely(tag: String) {
        val node = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .firstOrNull() ?: return
        val interaction = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        if (hasScrollableAncestor(node)) {
            runCatching { interaction.performScrollTo() }
        }
        interaction.performClick()
    }

    private fun waitForSplashAndWelcomeDismissed(
        notes: MutableList<String>,
        timeoutMs: Long = 15_000L
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val splashVisible = hasTag("startup_splash_screen")
            if (splashVisible) {
                if (hasTag("startup_splash_enter_button")) {
                    runCatching { clickNodeSafely("startup_splash_enter_button") }
                    notes.add("splashEnterClicked=true")
                }
                Thread.sleep(150L)
                continue
            }
            val welcomeVisible = hasTag("welcome_screen_root") || hasTag("welcome_enter_button")
            if (welcomeVisible) {
                if (hasTag("welcome_enter_button")) {
                    runCatching { clickNodeSafely("welcome_enter_button") }
                    notes.add("welcomeScreenDismissed=true")
                }
                Thread.sleep(150L)
                continue
            }
            if (hasTag("mode_switch_vm") && hasTag("mode_switch_wine")) {
                // Allow any exit animation of the splash/welcome overlay to settle completely
                Thread.sleep(350L)
                return
            }
            Thread.sleep(120L)
        }
    }

    private fun clickTagIfPresent(tag: String, timeoutMs: Long = 5_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (hasTag(tag)) {
                runCatching { clickNodeSafely(tag) }
                Thread.sleep(150L)
                runCatching { composeRule.waitForIdle() }
                return true
            }
            Thread.sleep(100L)
        }
        return false
    }

    private fun clickAnyTagIfPresent(tags: List<String>, timeoutMs: Long = 4_000L): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            for (tag in tags) {
                if (hasTag(tag)) {
                    runCatching { clickNodeSafely(tag) }
                    Thread.sleep(150L)
                    runCatching { composeRule.waitForIdle() }
                    return tag
                }
            }
            Thread.sleep(100L)
        }
        return null
    }

    @Test
    fun test01_TopLevelTabs_QuickMenus_AndFeatureCategorization_StrictModeClean() {
        val notes = mutableListOf<String>()
        var passed = false
        var caught: Throwable? = null

        val prevPolicy = StrictMode.getThreadPolicy()
        val strictExecutor = Executors.newSingleThreadExecutor()
        val networkViolations = CopyOnWriteArrayList<String>()
        val diskViolations = CopyOnWriteArrayList<String>()

        try {
            val policyBuilder = StrictMode.ThreadPolicy.Builder()
                .detectNetwork()
                .detectDiskReads()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                policyBuilder.penaltyListener(strictExecutor) { violation ->
                    val name = violation.javaClass.simpleName
                    if (name.contains("Network", ignoreCase = true)) {
                        networkViolations.add("$name: ${violation.message}")
                    } else {
                        diskViolations.add("$name: ${violation.message}")
                    }
                }
            } else {
                policyBuilder.penaltyLog()
            }

            withWelcomeBypassed {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    // Wait until BOTH startup splash overlay and welcome screen are completely gone
                    waitForSplashAndWelcomeDismissed(notes)
                    runCatching { composeRule.waitForIdle() }

                    // Activate StrictMode during live UI tab & workspace crawling
                    scenario.onActivity {
                        StrictMode.setThreadPolicy(policyBuilder.build())
                    }

                    // 1. Crawl top-level workspace switchers & bottom/rail navigation tabs
                    assertTrue(
                        "VM workspace switcher (mode_switch_vm) must be reachable",
                        clickTagIfPresent("mode_switch_vm")
                    )
                    val vmTabGroups = listOf(
                        listOf("nav_tab_machines", "rail_tab_machines"),
                        listOf("nav_tab_disks_snapshots", "rail_tab_disks_snapshots"),
                        listOf("nav_tab_telemetry", "rail_tab_telemetry"),
                        listOf("nav_tab_display_console", "rail_tab_display_console"),
                        listOf("nav_tab_assistant", "rail_tab_assistant"),
                        listOf("nav_tab_setup_assets", "rail_tab_setup_assets")
                    )
                    val visitedVmTabs = vmTabGroups.mapNotNull { clickAnyTagIfPresent(it, timeoutMs = 4_000L) }
                    notes.add("vmTabsVisited=${visitedVmTabs.size}/${vmTabGroups.size}")
                    assertTrue(
                        "Expected VM navigation tabs to be reachable (visited=$visitedVmTabs)",
                        visitedVmTabs.size >= 4
                    )

                    // Switch to Wine workspace and wait until Wine bottom/rail tabs are actually composed
                    assertTrue(
                        "Wine workspace switcher (mode_switch_wine) must be reachable",
                        clickTagIfPresent("mode_switch_wine")
                    )
                    val wineAnchorTags = listOf(
                        "wine_nav_tab_containers",
                        "wine_rail_tab_containers",
                        "wine_nav_tab_binaries",
                        "wine_rail_tab_binaries",
                        "wine_nav_tab_settings",
                        "wine_rail_tab_settings"
                    )
                    val wineSwitchDeadline = System.currentTimeMillis() + 6_000L
                    var wineReady = false
                    var retriedWineClick = false
                    while (System.currentTimeMillis() < wineSwitchDeadline) {
                        if (wineAnchorTags.any { hasTag(it) }) {
                            wineReady = true
                            break
                        }
                        if (!retriedWineClick && System.currentTimeMillis() > wineSwitchDeadline - 4_000L) {
                            retriedWineClick = true
                            clickTagIfPresent("mode_switch_wine", timeoutMs = 2_000L)
                        }
                        Thread.sleep(120L)
                    }
                    notes.add("wineWorkspaceSwitched=$wineReady")

                    val wineTabGroups = listOf(
                        listOf("wine_nav_tab_containers", "wine_rail_tab_containers"),
                        listOf("wine_nav_tab_binaries", "wine_rail_tab_binaries"),
                        listOf("wine_nav_tab_settings", "wine_rail_tab_settings")
                    )
                    val visitedWineTabs = wineTabGroups.mapNotNull { clickAnyTagIfPresent(it, timeoutMs = 4_000L) }
                    notes.add("wineTabsVisited=${visitedWineTabs.size}/${wineTabGroups.size}")
                    assertTrue(
                        "Expected Wine tabs to be reachable (visited=$visitedWineTabs, wineReady=$wineReady)",
                        visitedWineTabs.isNotEmpty()
                    )

                    // Switch to Linux (SnapOS v2) workspace
                    assertTrue(
                        "Linux workspace switcher (mode_switch_snapos_v2) must be reachable",
                        clickTagIfPresent("mode_switch_snapos_v2")
                    )
                    Thread.sleep(250L)
                    runCatching { composeRule.waitForIdle() }
                    // Return to VM workspace cleanly
                    clickTagIfPresent("mode_switch_vm", timeoutMs = 3_000L)

                    scenario.onActivity {
                        StrictMode.setThreadPolicy(prevPolicy)
                    }
                }
            }

            // 2. Assert StrictMode zero main-thread network calls during UI crawl
            notes.add("strictModeNetworkViolations=${networkViolations.size}")
            notes.add("strictModeDiskReadNotes=${diskViolations.size}")
            assertEquals(
                "Main thread must never perform network calls during tab/workspace navigation: $networkViolations",
                0,
                networkViolations.size
            )

            // 3. Assert feature categorization: QEMU ISOs live under VMs/QEMU, NEVER Linux hub
            val linuxSections = SnapOsHubSection.entries.map { it.name }
            assertFalse(
                "QEMU ISOs must NOT appear in SnapOsHubSection (Linux tab); sections=$linuxSections",
                linuxSections.any { it.contains("QEMU", ignoreCase = true) || it.contains("ISO", ignoreCase = true) }
            )
            assertTrue(
                "SnapLinux & Linux Store must be present in SnapOsHubSection",
                SnapOsHubSection.entries.containsAll(
                    listOf(SnapOsHubSection.SNAPLINUX, SnapOsHubSection.SNAPSTORE, SnapOsHubSection.SNAPSHELL)
                )
            )
            assertTrue(
                "QemuOsIsoCatalog (VM Setup & Assets) must expose verified open-source QEMU ISOs",
                QemuOsIsoCatalog.VERIFIED_OPEN_SOURCE_ISOS.isNotEmpty()
            )

            // 4. Verify Steam & SnapStore reachability and distro compatibility rules
            val tempAlpine = File(context.cacheDir, "test_lab_alpine_steam").apply {
                deleteRecursively()
                File(this, "etc").mkdirs()
                File(this, "etc/alpine-release").writeText("3.21.0\n")
            }
            val tempDebian = File(context.cacheDir, "test_lab_debian_steam").apply {
                deleteRecursively()
                mkdirs()
            }
            try {
                val alpineCompat = SnapLinuxSteamAndGamingEngine.checkDistroSteamCompatibility(
                    tempAlpine,
                    SnapLinuxContainerEngine.PackageManagerKind.APK
                )
                assertFalse("Alpine musl must not claim native glibc Steam support", alpineCompat.supportedNatively)
                assertTrue("Alpine musl must offer Debian or Proton bridge", alpineCompat.offerDebianContainerSwitch && alpineCompat.offerWineProtonSteamBridge)

                val debianCompat = SnapLinuxSteamAndGamingEngine.checkDistroSteamCompatibility(
                    tempDebian,
                    SnapLinuxContainerEngine.PackageManagerKind.APT
                )
                assertTrue("Debian APT must support native glibc Steam", debianCompat.supportedNatively)
                assertTrue("SnapStore dev stacks must be populated", SnapStoreAndAppHubEngine.SNAPDEV_STACKS.isNotEmpty())
            } finally {
                tempAlpine.deleteRecursively()
                tempDebian.deleteRecursively()
            }

            // 5. Verify .wcp component manager, Verified GPU Driver Catalog & Optional Packs
            val parsedWcp = WcpComponentManager.parseProfileJson(
                """{"type":"Wine","versionName":"Proton-11-ARM64EC","versionCode":11,"arch":"arm64ec","description":"Flagship"}"""
            )
            assertTrue("Valid WCP profile.json must parse cleanly", parsedWcp.isSuccess)
            assertTrue("ARM64EC WCP profile must detect isArm64Ec=true", parsedWcp.getOrThrow().isArm64Ec)

            val gpuTargets = VerifiedGpuDriverCatalog.PACKS.map { it.target }.toSet()
            assertTrue(
                "VerifiedGpuDriverCatalog must cover Adreno, Mali, Xclipse, PowerVR & Universal",
                gpuTargets.containsAll(
                    listOf(
                        VerifiedGpuDriverCatalog.GpuPackTarget.ADRENO_TURNIP,
                        VerifiedGpuDriverCatalog.GpuPackTarget.MALI_VORTEK_PANVK,
                        VerifiedGpuDriverCatalog.GpuPackTarget.XCLIPSE_RADV,
                        VerifiedGpuDriverCatalog.GpuPackTarget.POWERVR_VIRGL_ANGLE,
                        VerifiedGpuDriverCatalog.GpuPackTarget.UNIVERSAL_FALLBACK
                    )
                )
            )
            assertEquals(
                VerifiedGpuDriverCatalog.GpuPackTarget.ADRENO_TURNIP,
                VerifiedGpuDriverCatalog.mapArchitectureToTarget(GpuDriverManager.GpuArchitecture.ADRENO_8XX)
            )

            val packIds = OptionalRuntimePacksRegistry.OPTIONAL_PACKS.map { it.id }.toSet()
            assertTrue(
                "OptionalRuntimePacksRegistry must include DOSBox-X, 86Box, llama.cpp & LiteRT",
                packIds.containsAll(setOf("dosbox_x_retro", "box86_retro_pc", "llama_cpp_arm64", "litert_npu_runner"))
            )
            assertTrue(
                "All optional packs must require zero special permissions and be opt-in",
                OptionalRuntimePacksRegistry.OPTIONAL_PACKS.all { !it.requiresSpecialPermission && it.optInOnly }
            )
            val adbFallback = OptionalRuntimePacksRegistry.resolveAcceleratorMode(
                requestedMode = OptionalRuntimePacksRegistry.NonProotAcceleratorMode.WIRELESS_ADB_OPT_IN,
                userOptedIn = true,
                wirelessAdbPairedAndAlive = false,
                shizukuBinderReady = false
            )
            assertTrue("Unavailable Wireless-ADB must fall back cleanly to PRoot", adbFallback.fallbackToProot)
            assertEquals(OptionalRuntimePacksRegistry.NonProotAcceleratorMode.PROOT_DEFAULT, adbFallback.activeMode)

            val shizukuFallback = OptionalRuntimePacksRegistry.resolveAcceleratorMode(
                requestedMode = OptionalRuntimePacksRegistry.NonProotAcceleratorMode.SHIZUKU_OPT_IN,
                userOptedIn = true,
                wirelessAdbPairedAndAlive = false,
                shizukuBinderReady = false
            )
            assertTrue("Unavailable Shizuku must fall back cleanly to PRoot", shizukuFallback.fallbackToProot)
            assertEquals(OptionalRuntimePacksRegistry.NonProotAcceleratorMode.PROOT_DEFAULT, shizukuFallback.activeMode)

            // 6. Verify Play Creator Track compliance: zero yt-dlp anywhere in media offload / Linux scripts
            assertEquals(
                MediaOffloadController.PlaybackMode.LOCAL_MEDIACODEC,
                MediaOffloadController.resolvePlaybackMode("/data/local/demo.mp4", webOffloadToggleOn = true)
            )
            assertEquals(
                MediaOffloadController.PlaybackMode.WEB_HARDWARE_WEBVIEW,
                MediaOffloadController.resolvePlaybackMode("https://www.youtube.com/watch?v=dQw4w9WgXcQ", webOffloadToggleOn = true)
            )
            val powerScriptDir = File(context.cacheDir, "test_lab_media_audit").apply {
                deleteRecursively()
                mkdirs()
            }
            try {
                SnapLinuxPowerOsSuiteEngine.writeProotServiceManagerAndPowerScripts(
                    distroRoot = powerScriptDir,
                    apiToken = "lab-media-audit-token"
                )
                val generatedFiles = powerScriptDir.walkTopDown().filter { it.isFile }.toList()
                val ytDlpMatches = generatedFiles.filter { f ->
                    val text = runCatching { f.readText() }.getOrDefault("")
                    text.contains("yt-dlp", ignoreCase = true) && !text.contains("no yt-dlp", ignoreCase = true) &&
                        !text.contains("zero yt-dlp", ignoreCase = true)
                }
                assertTrue(
                    "Zero yt-dlp invocation allowed (Play Creator Track policy), found in: ${ytDlpMatches.map { it.name }}",
                    ytDlpMatches.isEmpty()
                )
                notes.add("powerOsScriptsAudited=${generatedFiles.size}")
            } finally {
                powerScriptDir.deleteRecursively()
            }

            notes.add("categorizationAndCatalogsVerified=true")
            passed = true
        } catch (t: Throwable) {
            caught = t
            throw t
        } finally {
            StrictMode.setThreadPolicy(prevPolicy)
            strictExecutor.shutdownNow()
            SnapLabTeardownGuard.drainBeforeExit(context)
            SnapLabAutomationHooks.purgeTempTestCacheArtifacts(context)
            flushLabTelemetry(
                testName = "test01_TopLevelTabs_QuickMenus_AndFeatureCategorization_StrictModeClean",
                passed = passed,
                notes = notes,
                error = caught
            )
        }
    }

    @Test
    fun test02_QemuQuickMenu_ForceKillVm_AndInAppHardwareVideoModal_UiContract() {
        val notes = mutableListOf<String>()
        var passed = false
        var caught: Throwable? = null

        try {
            // Part A: Verify live InAppHardwareVideoModal opens and dismisses cleanly inside MainActivity
            withWelcomeBypassed {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    composeRule.waitForIdle()
                    val queued = MediaOffloadController.requestOpen(
                        context = context,
                        source = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                        displayTitle = "Lab Hardware Video Check",
                        forceMode = MediaOffloadController.PlaybackMode.WEB_HARDWARE_WEBVIEW
                    )
                    assertTrue("MediaOffloadController.requestOpen must enqueue web video request", queued)
                    composeRule.waitForIdle()

                    composeRule.waitUntil(timeoutMillis = 5_000L) {
                        runCatching {
                            composeRule.onAllNodesWithTag("in_app_hardware_video_modal", useUnmergedTree = true)
                                .fetchSemanticsNodes().isNotEmpty()
                        }.getOrDefault(false)
                    }
                    composeRule.onNodeWithTag("in_app_hardware_video_modal", useUnmergedTree = true)
                        .assertIsDisplayed()
                    notes.add("inAppHardwareVideoModalDisplayed=true")

                    MediaOffloadController.dismiss()
                    composeRule.waitForIdle()
                    assertNull("MediaOffloadController.activeRequest must be null after dismiss", MediaOffloadController.activeRequest.value)

                    // Part B: Mount SnapQemuVmViewer inside MainActivity, open QEMU Quick Menu via BackHandler,
                    // and verify Force Kill VM (`qemu_force_kill_btn`) triggers `onForceOff`
                    val forceOffTriggered = AtomicBoolean(false)
                    scenario.onActivity { activity ->
                        activity.setContent {
                            MaterialTheme {
                                SnapQemuVmViewer(
                                    vmId = "lab_qemu_vm_1",
                                    vmName = "Lab QEMU VM",
                                    vncPort = 5900,
                                    onSendCtrlAltDel = {},
                                    onSendAltTab = {},
                                    onHotSwapIso = {},
                                    onSnapshotQcow2 = {},
                                    onRestoreSnapshot = {},
                                    onOpenQmpMonitor = {},
                                    onAcpiShutdown = {},
                                    onResetVm = {},
                                    onForceOff = { forceOffTriggered.set(true) },
                                    onBack = {}
                                ) {
                                    Box(modifier = Modifier.fillMaxSize()) {
                                        Text("QEMU Framebuffer Surface")
                                    }
                                }
                            }
                        }
                    }
                    composeRule.waitForIdle()
                    composeRule.onNodeWithTag("snap_qemu_vm_viewer", useUnmergedTree = true)
                        .assertIsDisplayed()

                    // Trigger BackHandler inside SnapQemuVmViewer to open the QEMU Quick Menu
                    scenario.onActivity { activity ->
                        activity.onBackPressedDispatcher.onBackPressed()
                    }
                    composeRule.waitForIdle()

                    composeRule.waitUntil(timeoutMillis = 5_000L) {
                        runCatching {
                            composeRule.onAllNodesWithTag("snap_qemu_quick_menu", useUnmergedTree = true)
                                .fetchSemanticsNodes().isNotEmpty()
                        }.getOrDefault(false)
                    }
                    composeRule.onNodeWithTag("snap_qemu_quick_menu", useUnmergedTree = true)
                        .assertIsDisplayed()

                    val forceKillNode = composeRule
                        .onAllNodesWithTag("qemu_force_kill_btn", useUnmergedTree = true)
                        .fetchSemanticsNodes()
                        .firstOrNull()
                    assertNotNull("qemu_force_kill_btn must exist inside snap_qemu_quick_menu", forceKillNode)
                    assertTrue(
                        "qemu_force_kill_btn must have an attached scrollable parent container",
                        hasScrollableAncestor(forceKillNode!!)
                    )
                    composeRule.onNodeWithTag("qemu_force_kill_btn", useUnmergedTree = true)
                        .performScrollTo()
                        .assertIsDisplayed()
                        .performClick()
                    composeRule.waitForIdle()

                    assertTrue(
                        "Clicking qemu_force_kill_btn in QEMU Quick Menu must invoke onForceOff()",
                        forceOffTriggered.get()
                    )
                    notes.add("qemuQuickMenuOpened=true")
                    notes.add("qemuForceKillScrollableAncestor=true")
                    notes.add("qemuForceKillWired=true")
                }
            }

            passed = true
        } catch (t: Throwable) {
            caught = t
            throw t
        } finally {
            SnapLabTeardownGuard.drainBeforeExit(context)
            SnapLabAutomationHooks.purgeTempTestCacheArtifacts(context)
            flushLabTelemetry(
                testName = "test02_QemuQuickMenu_ForceKillVm_AndInAppHardwareVideoModal_UiContract",
                passed = passed,
                notes = notes,
                error = caught
            )
        }
    }

    @Test
    fun test03_RoomDatabaseIntegrity_CorruptConfigRecovery_WcpZipSlip_AndZeroTempLeaks() {
        val notes = mutableListOf<String>()
        var passed = false
        var caught: Throwable? = null

        val testTempRoot = File(context.cacheDir, "test_lab_resilience_${System.nanoTime()}").apply {
            deleteRecursively()
            mkdirs()
        }
        var insertedVmId = -1

        try {
            // 1. Room DB (`snapvm_local_db`) real CRUD + snapshot integrity check (with clean teardown)
            val dao = AppDatabase.getDatabase(context).virtualMachineDao()
            runBlocking {
                val labVm = VirtualMachineEntity(
                    name = "__LabResilienceTestVM__",
                    osFamily = "Linux",
                    engineType = "QEMU",
                    architecture = "aarch64",
                    cpuCores = 4,
                    ramLimitMb = 2048,
                    primaryImageUri = "file:///data/local/tmp/lab_test.qcow2",
                    primaryImageName = "lab_test.qcow2",
                    primaryImageFormat = "QCOW2",
                    primaryImageSizeBytes = 1024L * 1024L
                )
                insertedVmId = dao.insertVm(labVm).toInt()
                assertTrue("Room insertVm must return positive row ID", insertedVmId > 0)

                val loaded = dao.getVmById(insertedVmId)
                assertNotNull("Room getVmById must find inserted VM", loaded)
                assertEquals("__LabResilienceTestVM__", loaded!!.name)
                assertEquals(2048, loaded.ramLimitMb)

                dao.updateVm(loaded.copy(ramLimitMb = 4096, name = "__LabResilienceUpdated__"))
                val updated = dao.getVmById(insertedVmId)
                assertEquals(4096, updated?.ramLimitMb)
                assertEquals("__LabResilienceUpdated__", updated?.name)

                val snapId = dao.insertSnapshot(
                    VmSnapshotEntity(
                        vmId = insertedVmId,
                        tag = "lab_snap_01",
                        description = "Integrity checkpoint"
                    )
                )
                assertTrue("Room insertSnapshot must return positive row ID", snapId > 0L)
                val snaps = dao.getSnapshotsForVm(insertedVmId).first()
                assertEquals("Expected exactly 1 snapshot for test VM", 1, snaps.size)
                assertEquals("lab_snap_01", snaps.first().tag)

                dao.deleteSnapshotsForVm(insertedVmId)
                dao.deleteVmById(insertedVmId)
                assertNull("Deleted test VM must not remain in Room DB", dao.getVmById(insertedVmId))
                assertTrue("Deleted test VM snapshots must be empty", dao.getSnapshotsForVm(insertedVmId).first().isEmpty())
                insertedVmId = -1
            }
            notes.add("roomDbCrudIntegrity=PASS")

            // 2. Malformed & truncated JSON config recovery (SnapLinux + Wine + WCP)
            val linuxContainerDir = File(testTempRoot, "linux_corrupt").apply { mkdirs() }
            val validLinuxCfg = SnapLinuxContainerConfigStore.SnapLinuxContainerConfig(
                containerId = "linux_corrupt",
                name = "Resilience Container",
                distroId = "debian_13_trixie"
            )
            // Write valid backup, then corrupt/truncate primary config.json -> must recover from .bak!
            File(linuxContainerDir, "${SnapLinuxContainerConfigStore.CONFIG_FILE_NAME}.bak")
                .writeText(SnapLinuxContainerConfigStore.serializeJson(validLinuxCfg))
            File(linuxContainerDir, SnapLinuxContainerConfigStore.CONFIG_FILE_NAME)
                .writeText("{\"containerId\":\"linux_corrupt\", \"truncated\": ")
            val recoveredCfg = SnapLinuxContainerConfigStore.loadConfig(linuxContainerDir)
            assertNotNull("Truncated primary config.json must recover cleanly from .bak", recoveredCfg)
            assertEquals("Resilience Container", recoveredCfg!!.name)

            // Corrupt BOTH primary and .bak -> must return null cleanly without throwing
            File(linuxContainerDir, SnapLinuxContainerConfigStore.CONFIG_FILE_NAME).writeText("{BROKEN_JSON!!!")
            File(linuxContainerDir, "${SnapLinuxContainerConfigStore.CONFIG_FILE_NAME}.bak").writeText("")
            val doubleCorrupt = SnapLinuxContainerConfigStore.loadConfig(linuxContainerDir)
            assertNull("Double-corrupt config.json + .bak must return null cleanly", doubleCorrupt)

            // Corrupt WineProfileEngine settings JSON -> must fall back safely to default settings
            val wineProfileRoot = File(testTempRoot, "wine_profiles").apply { mkdirs() }
            val wineEngine = WineProfileEngine(wineProfileRoot)
            val wineSettingsDir = File(wineProfileRoot, "wine_profiles/corrupt_c1").apply { mkdirs() }
            File(wineSettingsDir, "container_settings.json").writeText("{\"displayDriverMode\": [BROKEN")
            val wineFallback = wineEngine.loadContainerSettings("corrupt_c1")
            assertEquals("corrupt_c1", wineFallback.containerId)
            notes.add("corruptJsonRecovery=PASS")

            // 3. Malformed WCP profile.json, corrupt archive & zip-slip path traversal rejection
            val badProfiles = listOf("", "{", "{\"type\":\"Wine\"}", "not-json-at-all", "{\"versionName\":\"\"}")
            badProfiles.forEach { bad ->
                val res = WcpComponentManager.parseProfileJson(bad)
                assertTrue("Malformed WCP profile '$bad' must fail cleanly", res.isFailure)
            }

            val hostileZipPaths = listOf(
                "../../etc/passwd",
                "../evil.so",
                "/etc/shadow",
                "\\windows\\system32\\ntdll.dll",
                "bin/../../escape.txt",
                "lib/null\u0000byte.so",
                ""
            )
            hostileZipPaths.forEach { path ->
                assertFalse(
                    "WcpComponentManager.isSafeArchiveEntryPath must reject hostile path '$path'",
                    WcpComponentManager.isSafeArchiveEntryPath(path)
                )
            }
            assertTrue(
                "Valid relative archive path must be accepted",
                WcpComponentManager.isSafeArchiveEntryPath("bin/wine64")
            )

            // Corrupt/unrecognized WCP archive rejection
            val fakeWcp = File(testTempRoot, "corrupt_pack.wcp").apply {
                writeBytes(ByteArray(64) { 0x42 })
            }
            val badArchiveRes = WcpComponentManager.validateArchive(fakeWcp)
            assertFalse("Corrupt .wcp with invalid magic bytes must be rejected", badArchiveRes.valid)

            // Rootfs jail containment check (`RootfsSafeIo.resolveInsideRootfs` clamps `../../`)
            val rootfsJail = File(testTempRoot, "rootfs_jail").apply { mkdirs() }
            val resolved = RootfsSafeIo.resolveInsideRootfs(rootfsJail, "../../../../etc/passwd")
            assertTrue(
                "RootfsSafeIo must clamp traversal strictly inside rootfs jail (resolved=${resolved.canonicalPath})",
                resolved.canonicalPath.startsWith(rootfsJail.canonicalPath)
            )
            notes.add("wcpZipSlipAndJailAudit=PASS")

            // 4. Clean up test temp artifacts and assert zero temp-file leaks
            testTempRoot.deleteRecursively()
            SnapLabAutomationHooks.purgeTempTestCacheArtifacts(context)
            val leakedTempFiles = context.cacheDir.listFiles()
                ?.filter { it.name.startsWith("test_lab_") || it.name.startsWith("test_cow_") }
                .orEmpty()
            assertTrue(
                "Zero test_lab_* / test_cow_* temp files may leak after cleanup: ${leakedTempFiles.map { it.name }}",
                leakedTempFiles.isEmpty()
            )
            notes.add("zeroTempLeaks=PASS")
            passed = true
        } catch (t: Throwable) {
            caught = t
            throw t
        } finally {
            if (insertedVmId > 0) {
                runCatching {
                    runBlocking {
                        val dao = AppDatabase.getDatabase(context).virtualMachineDao()
                        dao.deleteSnapshotsForVm(insertedVmId)
                        dao.deleteVmById(insertedVmId)
                    }
                }
            }
            testTempRoot.deleteRecursively()
            SnapLabTeardownGuard.drainBeforeExit(context)
            SnapLabAutomationHooks.purgeTempTestCacheArtifacts(context)
            flushLabTelemetry(
                testName = "test03_RoomDatabaseIntegrity_CorruptConfigRecovery_WcpZipSlip_AndZeroTempLeaks",
                passed = passed,
                notes = notes,
                error = caught
            )
        }
    }
}
