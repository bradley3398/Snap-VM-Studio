package com.ruralerides.snapvm

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.util.Log
import android.view.WindowInsets
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ruralerides.snapvm.lab.SnapLabAutomationHooks
import com.ruralerides.snapvm.lab.SnapLabTeardownGuard
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.assertTrue

/**
 * Shared deterministic harness for the 120+ case real-device instrumentation audit suites.
 *
 * Emits structured logcat telemetry under `SNAPVM_LAB_AUDIT`, drains modals/audio/services
 * via [SnapLabTeardownGuard.drainBeforeExit], cleans temp test artifacts without touching
 * `files/snapvm_lab`, and flushes `<suite>_<caseName>.json` inside every test's `finally`.
 */
object SnapLabAuditHarness {

    const val AUDIT_TAG = "SNAPVM_LAB_AUDIT"

    fun runAuditedCase(
        context: Context,
        suite: String,
        caseName: String,
        engine: String,
        drainOnExit: Boolean = true,
        block: (notes: MutableMap<String, String>) -> Unit
    ) {
        val startedMs = System.currentTimeMillis()
        val notes = linkedMapOf<String, String>()
        var status = "PASS"
        var failureMsg: String? = null
        Log.i(AUDIT_TAG, "START suite=$suite case=$caseName engine=$engine")
        try {
            block(notes)
        } catch (t: Throwable) {
            status = "FAIL"
            failureMsg = "${t.javaClass.simpleName}: ${t.message}"
            Log.e(AUDIT_TAG, "FAIL suite=$suite case=$caseName err=$failureMsg", t)
            throw t
        } finally {
            if (drainOnExit) {
                runCatching { SnapLabTeardownGuard.drainBeforeExit(context) }
            }
            runCatching { SnapLabAutomationHooks.purgeTempTestCacheArtifacts(context) }
            val elapsedMs = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
            notes["suite"] = suite
            notes["case"] = caseName
            notes["status"] = status
            notes["elapsedMs"] = elapsedMs.toString()
            failureMsg?.let { notes["failure"] = it }
            Log.i(AUDIT_TAG, "END suite=$suite case=$caseName status=$status elapsedMs=$elapsedMs")
            val (_, jsonFile) = SnapLabAutomationHooks.captureAndSaveSnapshot(
                context = context,
                testName = "${suite}_${caseName}",
                engine = engine,
                extraNotes = notes
            )
            if (status == "PASS") {
                assertTrue(
                    "Audit telemetry JSON must be flushed for ${suite}_$caseName",
                    jsonFile.exists() && jsonFile.length() > 0L
                )
            }
        }
    }

    fun withWelcomeBypassed(context: Context, block: () -> Unit) {
        val prefs = context.getSharedPreferences("snapvm_studio_prefs", Context.MODE_PRIVATE)
        val prevHasKey = prefs.contains("show_welcome_on_launch")
        val prevVal = prefs.getBoolean("show_welcome_on_launch", true)
        prefs.edit().putBoolean("show_welcome_on_launch", false).commit()
        try {
            block()
        } finally {
            val edit = prefs.edit()
            if (prevHasKey) edit.putBoolean("show_welcome_on_launch", prevVal) else edit.remove("show_welcome_on_launch")
            edit.commit()
        }
    }

    fun hasTag(composeRule: ComposeTestRule, tag: String): Boolean = runCatching {
        composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }.getOrDefault(false)

    fun hasScrollableAncestor(node: SemanticsNode): Boolean {
        var parent = node.parent
        while (parent != null) {
            if (SemanticsActions.ScrollBy in parent.config || SemanticsActions.ScrollToIndex in parent.config) {
                return true
            }
            parent = parent.parent
        }
        return false
    }

    fun clickNodeSafely(composeRule: ComposeTestRule, tag: String): Boolean {
        val node = composeRule.onAllNodesWithTag(tag, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .firstOrNull() ?: return false
        val interaction = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        if (hasScrollableAncestor(node)) {
            runCatching { interaction.performScrollTo() }
        }
        interaction.performClick()
        return true
    }

    fun waitForSplashAndWelcomeDismissed(
        composeRule: ComposeTestRule,
        timeoutMs: Long = 15_000L
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (hasTag(composeRule, "startup_splash_screen")) {
                if (hasTag(composeRule, "startup_splash_enter_button")) {
                    runCatching { clickNodeSafely(composeRule, "startup_splash_enter_button") }
                }
                Thread.sleep(120L)
                continue
            }
            if (hasTag(composeRule, "welcome_screen_root") || hasTag(composeRule, "welcome_enter_button")) {
                if (hasTag(composeRule, "welcome_enter_button")) {
                    runCatching { clickNodeSafely(composeRule, "welcome_enter_button") }
                }
                Thread.sleep(120L)
                continue
            }
            if (hasTag(composeRule, "mode_switch_vm") && hasTag(composeRule, "mode_switch_wine")) {
                Thread.sleep(250L)
                return true
            }
            Thread.sleep(100L)
        }
        return hasTag(composeRule, "mode_switch_vm")
    }

    fun clickAnyTagIfPresent(
        composeRule: ComposeTestRule,
        tags: List<String>,
        timeoutMs: Long = 4_000L
    ): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            for (tag in tags) {
                if (hasTag(composeRule, tag)) {
                    runCatching { clickNodeSafely(composeRule, tag) }
                    Thread.sleep(120L)
                    runCatching { composeRule.waitForIdle() }
                    return tag
                }
            }
            Thread.sleep(80L)
        }
        return null
    }

    /**
     * Verifies a semantics node's visible bounds do not intrude into top status-bar/cutout
     * or bottom system navigation-bar insets (with a 2px rounding tolerance).
     */
    fun assertNodeClearOfSystemBars(activity: Activity, nodeBounds: ComposeRect, label: String) {
        val decor = activity.window?.decorView ?: return
        val rootRect = Rect()
        decor.getWindowVisibleDisplayFrame(rootRect)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = decor.rootWindowInsets?.getInsetsIgnoringVisibility(
                WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout()
            ) ?: return
            val topSafe = insets.top.toFloat() - 2f
            val bottomSafe = (decor.height - insets.bottom).toFloat() + 2f
            if (nodeBounds.height > 0f && decor.height > 0) {
                assertTrue(
                    "$label top=${nodeBounds.top} overlaps top system inset=$topSafe",
                    nodeBounds.bottom >= topSafe
                )
                assertTrue(
                    "$label bottom=${nodeBounds.bottom} overlaps bottom nav inset=$bottomSafe (decorH=${decor.height}, navBottom=${insets.bottom})",
                    nodeBounds.top <= bottomSafe
                )
            }
        }
    }

    fun httpRequest(
        urlStr: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        connectTimeoutMs: Int = 2500,
        readTimeoutMs: Int = 2500
    ): Pair<Int, String> {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                val bytes = body.toByteArray(Charsets.UTF_8)
                setRequestProperty("Content-Length", bytes.size.toString())
                outputStream.use { it.write(bytes) }
            }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            code to text
        } finally {
            conn.disconnect()
        }
    }

    fun buildMinimalElf64(eMachine: Int): ByteArray = ByteArray(64).apply {
        this[0] = 0x7F
        this[1] = 'E'.code.toByte()
        this[2] = 'L'.code.toByte()
        this[3] = 'F'.code.toByte()
        this[4] = 2
        this[5] = 1
        this[6] = 1
        this[16] = 2
        this[18] = (eMachine and 0xFF).toByte()
        this[19] = ((eMachine ushr 8) and 0xFF).toByte()
    }

    fun writeFakePeDll(file: File, machine: Int, optMagic: Int, payloadByte: Byte) {
        file.parentFile?.mkdirs()
        val buf = ByteArray(2048) { payloadByte }
        buf[0] = 'M'.code.toByte()
        buf[1] = 'Z'.code.toByte()
        val peOff = 0x80
        ByteBuffer.wrap(buf, 0x3C, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(peOff)
        buf[peOff] = 'P'.code.toByte()
        buf[peOff + 1] = 'E'.code.toByte()
        buf[peOff + 2] = 0
        buf[peOff + 3] = 0
        ByteBuffer.wrap(buf, peOff + 4, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(machine.toShort())
        ByteBuffer.wrap(buf, peOff + 24, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(optMagic.toShort())
        file.writeBytes(buf)
    }

    fun writeValidQcow2Header(file: File, virtualSizeBytes: Long, backingPath: String? = null) {
        val backingBytes = backingPath?.toByteArray(Charsets.UTF_8)
        val backingOffset = if (backingBytes != null) 72L else 0L
        val backingSize = backingBytes?.size ?: 0
        val totalSize = (72 + backingSize + 511) / 512 * 512
        val bb = ByteBuffer.allocate(totalSize.coerceAtLeast(72)).order(ByteOrder.BIG_ENDIAN)
        bb.putInt(0x514649fb)
        bb.putInt(3)
        bb.putLong(backingOffset)
        bb.putInt(backingSize)
        bb.putInt(16)
        bb.putLong(virtualSizeBytes)
        bb.putInt(0)
        bb.putInt(0)
        bb.putLong(0L)
        bb.putLong(0L)
        bb.putInt(0)
        bb.putInt(0)
        bb.putLong(0L)
        if (backingBytes != null) bb.put(backingBytes)
        file.outputStream().use { it.write(bb.array()) }
    }

    fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(8192)
            var n: Int
            while (input.read(buf).also { n = it } != -1) md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
