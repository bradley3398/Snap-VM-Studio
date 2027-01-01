package com.ruralerides.snapvm.engine

/**
 * Pure-JVM forensic parser for SnapVM's Win7 / VMVGA / DXVK (D3D9 + D3D11) / SnapQGE telemetry lines.
 *
 * Extracts real key=value diagnostics emitted by `vmware_vga.c`, `vmware_vga_dxvk.c`,
 * `vmware_vga_gmr.c`, and `snapvm_qge.c` with zero fabricated defaults — unreported fields
 * remain `null` and render explicitly as `not reported`.
 */
object Win7VmvgaDiagParser {

    private val KV_REGEX = Regex("""([A-Za-z][A-Za-z0-9_]*)=([^\s]+)""")

    data class D3d9FailureEvent(
        val stage: String,
        val sid: String,
        val hresultHex: String,
        val rawLine: String
    )

    data class VmvgaDiagSnapshot(
        val phase: String? = null,
        val presents: Long? = null,
        val blits: Long? = null,
        val readbackOk: Long? = null,
        val readbackFail: Long? = null,
        val wsiAcquireOk: Long? = null,
        val wsiAcquireErr: Long? = null,
        val ahbSent: Long? = null,
        val vramMb: Int? = null,
        val dxvkReady: Boolean? = null,
        val dxvkD3d11Ready: Boolean? = null,
        val dxCapable: Boolean? = null,
        val screenDef: Boolean? = null,
        val gmrfbBlits: Long? = null,
        val gbUpdates: Long? = null,
        val syncRbOk: Long? = null,
        val syncRbFail: Long? = null,
        val d3d9RbOk: Long? = null,
        val d3d11RbOk: Long? = null,
        val cpuShadowOnly: Long? = null,
        val d3d9Resident: Int? = null,
        val d3d11Resident: Int? = null,
        val d3d9ResTotal: Int? = null,
        val d3d11ResTotal: Int? = null,
        val lastRt0Sid: String? = null,
        val cbErr: Long? = null,
        val stalls: Long? = null,
        val deferred: Boolean? = null,
        val holdFrames: Int? = null,
        val directActive: Boolean? = null,
        val activeSid: String? = null,
        val shadowNonZero: Int? = null,
        val screenNonZero: Int? = null,
        val shadowFirstRgb: String? = null,
        val screenFirstRgb: String? = null,
        val conMatch: Boolean? = null,
        val frontMatch: Boolean? = null,
        val backingValid: Boolean? = null,
        val d3d11Hr: String? = null,
        val d3d11Fl: String? = null,
        val d3d9FailStage: String? = null,
        val d3d9FailHr: String? = null,
        val lastVkResult: Int? = null,
        val lastWsiRc: Int? = null,
        val screenPresents: Long? = null,
        val qgeShmFrames: Long? = null,
        val qgeDpyUpdates: Long? = null,
        val qgeLastNz: Int? = null,
        val qgeLastRgb: String? = null,
        val rawLine: String = ""
    )

    data class VmvgaCmdSummary(
        val phase: String? = null,
        val drawPrim: Long? = null,
        val draw: Long? = null,
        val drawIdx: Long? = null,
        val drawOk: Long? = null,
        val drawStateReject: Long? = null,
        val drawUnavail: Long? = null,
        val drawFail: Long? = null,
        val clear: Long? = null,
        val surfCopy: Long? = null,
        val stretchBlt: Long? = null,
        val surfDma: Long? = null,
        val intraCopy: Long? = null,
        val gbUpImg: Long? = null,
        val gbUpSurf: Long? = null,
        val gbRb: Long? = null,
        val gbZero: Long? = null,
        val gmrfbBlit: Long? = null,
        val cmd2dUpd: Long? = null,
        val rectCopy: Long? = null,
        val discardScreen: Long? = null,
        val stalls: Long? = null,
        val cbErr: Long? = null,
        val d3d9ResTotal: Int? = null,
        val d3d11ResTotal: Int? = null,
        val lastRt0Sid: String? = null,
        val rawLine: String = ""
    )

    data class QgeSampleSnapshot(
        val tag: String,
        val width: Int? = null,
        val height: Int? = null,
        val srcNz: String? = null,
        val dstNz: String? = null,
        val firstSrcRgb: String? = null,
        val firstDstRgb: String? = null,
        val ahbFrames: Long? = null,
        val dpyUpdates: Long? = null,
        val isAhbZeroCopySample: Boolean = false,
        val sampleModeLabel: String = "CPU_READBACK",
        val rawLine: String = ""
    )

    data class Win7VmvgaDiagReport(
        val latestDiag: VmvgaDiagSnapshot? = null,
        val diagPhasesSeen: List<String> = emptyList(),
        val d3d9Failures: List<D3d9FailureEvent> = emptyList(),
        val d3d11InitLine: String? = null,
        val readbackErrors: List<String> = emptyList(),
        val watchdogEvents: List<String> = emptyList(),
        val latestQgeSample: QgeSampleSnapshot? = null,
        val lastDpySwitchLine: String? = null,
        val lastModeEnableLine: String? = null,
        val screenBaseClearEvents: List<String> = emptyList(),
        val sidTransitions: List<String> = emptyList(),
        val zeroSurfaceEvents: List<String> = emptyList(),
        val evictEvents: List<String> = emptyList(),
        val appBuildFingerprint: String? = null,
        val vmvgaBuildFingerprint: String? = null,
        val mobDiagnostics: List<String> = emptyList(),
        val surfaceLifecycleEvents: List<String> = emptyList(),
        val balloonEvents: List<String> = emptyList(),
        val balloonChurnBeforeBlackout: Boolean = false,
        val latestCmdSummary: VmvgaCmdSummary? = null,
        val cmdEvents: List<String> = emptyList(),
        val d3d9ReadbackSamples: List<String> = emptyList(),
        val vkLoaderEvents: List<String> = emptyList(),
        val aaudioEvents: List<String> = emptyList(),
        val drawDivisorEvents: List<String> = emptyList(),
        val recoveryEvents: List<String> = emptyList(),
        val qgeHostEvents: List<String> = emptyList(),
        val hasPostWatchdogRecovery: Boolean = false,
        val cappedTags: Set<String> = emptySet(),
        val matchedRawLines: List<String> = emptyList()
    ) {
        val hasAnySignal: Boolean
            get() = latestDiag != null ||
                d3d9Failures.isNotEmpty() ||
                d3d11InitLine != null ||
                readbackErrors.isNotEmpty() ||
                watchdogEvents.isNotEmpty() ||
                latestQgeSample != null ||
                lastModeEnableLine != null ||
                sidTransitions.isNotEmpty() ||
                zeroSurfaceEvents.isNotEmpty() ||
                evictEvents.isNotEmpty() ||
                appBuildFingerprint != null ||
                vmvgaBuildFingerprint != null ||
                mobDiagnostics.isNotEmpty() ||
                surfaceLifecycleEvents.isNotEmpty() ||
                balloonEvents.isNotEmpty() ||
                latestCmdSummary != null ||
                cmdEvents.isNotEmpty() ||
                d3d9ReadbackSamples.isNotEmpty() ||
                vkLoaderEvents.isNotEmpty() ||
                aaudioEvents.isNotEmpty() ||
                drawDivisorEvents.isNotEmpty() ||
                recoveryEvents.isNotEmpty() ||
                qgeHostEvents.isNotEmpty()

        val firstD3d9FailureSummary: String?
            get() {
                val diagStage = latestDiag?.d3d9FailStage?.takeIf { it.isNotBlank() && it != "none" }
                val diagHr = latestDiag?.d3d9FailHr
                if (diagStage != null) {
                    return "stage=$diagStage hr=${diagHr ?: "unknown"}"
                }
                val first = d3d9Failures.firstOrNull() ?: return null
                return "stage=${first.stage} sid=${first.sid} hr=${first.hresultHex}"
            }

        /**
         * Returns a concise, evidence-based root-cause summary using only observed counters and codes.
         */
        fun buildRootCauseHeadline(): String {
            val diag = latestDiag
            val d3d9Err = firstD3d9FailureSummary
            if (d3d9Err != null) {
                return "D3D9 failure observed: $d3d9Err"
            }
            if (diag?.lastVkResult != null && diag.lastVkResult != 0) {
                return "Vulkan error observed: lastVkResult=${diag.lastVkResult}, lastWsiRc=${diag.lastWsiRc ?: "n/a"}"
            }
            if (diag?.lastWsiRc != null && diag.lastWsiRc != 0) {
                return "WSI/AImageReader error observed: lastWsiRc=${diag.lastWsiRc}"
            }
            if (diag?.conMatch == false) {
                return "Console mismatch: QEMU console != SnapQGE listener (conMatch=0)"
            }
            if (diag?.frontMatch == false) {
                return "Frontbuffer mismatch: DisplaySurface != screen_base (frontMatch=0)"
            }
            if (cmdEvents.isNotEmpty()) {
                return "SVGA command/FIFO failure observed: ${cmdEvents.first().take(120)}"
            }
            val drawStateRej = latestCmdSummary?.drawStateReject ?: 0L
            val drawUnavail = latestCmdSummary?.drawUnavail ?: 0L
            val drawFail = latestCmdSummary?.drawFail ?: 0L
            if (drawStateRej > 0L || drawUnavail > 0L || drawFail > 0L) {
                return "D3D9 draw calls dropped/failed (drawOk=${latestCmdSummary?.drawOk ?: 0}, stateReject=$drawStateRej, unavail=$drawUnavail, fail=$drawFail, lastRt0Sid=${latestCmdSummary?.lastRt0Sid ?: "—"})"
            }
            val cbErr = diag?.cbErr ?: latestCmdSummary?.cbErr ?: 0L
            if (cbErr > 0L) {
                return "SVGA command buffer error observed (cbErr=$cbErr)"
            }
            val stalls = diag?.stalls ?: latestCmdSummary?.stalls ?: 0L
            if (stalls > 0L) {
                return "SVGA 3D FIFO stall observed (stalls=$stalls)"
            }
            if (diag?.d3d9Resident == 0 && (diag.d3d9ResTotal ?: 0) > 0) {
                return "D3D9 surfaces exist offscreen (d3d9ResTotal=${diag.d3d9ResTotal}, lastRt0Sid=${diag.lastRt0Sid ?: "—"}) while active scanout sid=${diag.activeSid ?: "—"} is unresident"
            }
            if (diag?.screenNonZero == 0 && (diag.shadowNonZero ?: 0) > 0) {
                return "Guest shadow has pixels (${diag.shadowNonZero}/256 ${diag.shadowFirstRgb ?: ""}) but screen_base is black (0/256)"
            }
            if (diag?.screenNonZero == 0 && diag.phase == "qge_black") {
                return if (balloonChurnBeforeBlackout) {
                    "screen_base went black (0/256) at qge_black after balloon shrink event (no D3D9/WSI error captured)"
                } else {
                    "screen_base went black (0/256) when qge_black fired (no D3D9/WSI error captured yet)"
                }
            }
            if (d3d11InitLine != null && d3d11InitLine.contains("FAILED", ignoreCase = true)) {
                return "D3D11 init failed — running on D3D9 + 2D-memfd fallback"
            }
            if (hasPostWatchdogRecovery) {
                val rb = diag?.d3d9RbOk ?: diag?.d3d11RbOk
                val nz = diag?.screenNonZero
                val shmF = diag?.qgeShmFrames
                return if (diag != null) {
                    "D3D9 + QGE 2D-memfd active after early watchdog (d3d9RbOk=${rb ?: "—"}, screenNz=${nz ?: "—"}/256, qgeShmFrames=${shmF ?: "—"})"
                } else {
                    "QGE display active with live non-zero frames after early watchdog"
                }
            }
            if (watchdogEvents.isNotEmpty()) {
                return "Display watchdog triggered: ${watchdogEvents.last().take(120)}"
            }
            if (readbackErrors.isNotEmpty()) {
                return "Readback error observed: ${readbackErrors.first().take(120)}"
            }
            if (diag != null) {
                return "Latest DIAG phase=${diag.phase ?: "unknown"} screenNz=${diag.screenNonZero ?: -1}/256 d3d9RbOk=${diag.d3d9RbOk ?: -1} d3d11RbOk=${diag.d3d11RbOk ?: -1}"
            }
            return "No VMVGA/D3D9/QGE diagnostic lines recorded yet"
        }

        /**
         * Formats a human-readable forensic summary block for clipboard copy or diagnostic bundles.
         */
        fun toFormattedSummary(
            vmName: String? = null,
            tunerConfig: VmRuntimeTunerConfig? = null
        ): String = buildString {
            appendLine("--- Win7 / VMVGA / D3D9 / QGE Forensic Summary ---")
            if (!vmName.isNullOrBlank()) {
                appendLine("VM: $vmName")
            }
            appendLine("Assessment: ${buildRootCauseHeadline()}")
            appendLine("App Build FP: ${appBuildFingerprint ?: "not reported"}")
            appendLine("VMVGA Build FP: ${vmvgaBuildFingerprint ?: "not reported"}")
            if (tunerConfig != null) {
                appendLine("Launch Display Mode: ${tunerConfig.effectiveLaunchDisplayPath().label} (saved=${tunerConfig.displayPathMode.storageKey}, refresh=${tunerConfig.refreshRateHz}Hz)")
                appendLine("Auto-Heal AHB Quirk: ${if (tunerConfig.autoHealAhbFallback) "ACTIVE (${tunerConfig.autoHealAhbReason ?: "no reason stored"})" else "clear"}")
                appendLine("Auto-Heal VNC Quirk: ${if (tunerConfig.autoHealVncFallback) "ACTIVE (${tunerConfig.autoHealVncReason ?: "no reason stored"})" else "clear"}")
            }
            appendLine("D3D11 Init: ${d3d11InitLine ?: "not reported"}")
            appendLine("Last Mode Enable: ${lastModeEnableLine ?: "not reported"}")
            appendLine("Last dpy_switch: ${lastDpySwitchLine ?: "not reported"}")
            if (diagPhasesSeen.isNotEmpty()) {
                appendLine("DIAG Phases Seen: ${diagPhasesSeen.joinToString(" -> ")}")
            }
            latestDiag?.let { d ->
                appendLine("Latest DIAG Counters:")
                appendLine("  phase=${d.phase ?: "—"} presents=${d.presents ?: "—"} blits=${d.blits ?: "—"} gbUpdates=${d.gbUpdates ?: "—"} gmrfbBlits=${d.gmrfbBlits ?: "—"} cpuShadowOnly=${d.cpuShadowOnly ?: "—"}")
                appendLine("  readbackOk=${d.readbackOk ?: "—"} readbackFail=${d.readbackFail ?: "—"} syncRbOk=${d.syncRbOk ?: "—"} syncRbFail=${d.syncRbFail ?: "—"} d3d9RbOk=${d.d3d9RbOk ?: "—"} d3d11RbOk=${d.d3d11RbOk ?: "—"}")
                appendLine("  wsiAcquireOk=${d.wsiAcquireOk ?: "—"} wsiAcquireErr=${d.wsiAcquireErr ?: "—"} ahbSent=${d.ahbSent ?: "—"} lastVkResult=${d.lastVkResult ?: "—"} lastWsiRc=${d.lastWsiRc ?: "—"}")
                appendLine("  d3d11Hr=${d.d3d11Hr ?: "—"} d3d11Fl=${d.d3d11Fl ?: "—"} d3d9FailStage=${d.d3d9FailStage ?: "—"} d3d9FailHr=${d.d3d9FailHr ?: "—"}")
                appendLine("  shadowNz=${d.shadowNonZero ?: "—"}/256 (${d.shadowFirstRgb ?: "—"}) screenNz=${d.screenNonZero ?: "—"}/256 (${d.screenFirstRgb ?: "—"})")
                appendLine("  conMatch=${d.conMatch?.toFlag() ?: "—"} frontMatch=${d.frontMatch?.toFlag() ?: "—"} backingValid=${d.backingValid?.toFlag() ?: "—"} directActive=${d.directActive?.toFlag() ?: "—"} deferred=${d.deferred?.toFlag() ?: "—"} holdFrames=${d.holdFrames ?: "—"} activeSid=${d.activeSid ?: "—"}")
                if (d.d3d9ResTotal != null || d.d3d11ResTotal != null || d.lastRt0Sid != null || d.cbErr != null || d.stalls != null) {
                    appendLine("  d3d9ResTotal=${d.d3d9ResTotal ?: "—"} d3d11ResTotal=${d.d3d11ResTotal ?: "—"} lastRt0Sid=${d.lastRt0Sid ?: "—"} cbErr=${d.cbErr ?: "—"} stalls=${d.stalls ?: "—"}")
                }
                if (d.screenPresents != null || d.qgeShmFrames != null || d.qgeDpyUpdates != null || d.qgeLastNz != null) {
                    appendLine("  screenPresents=${d.screenPresents ?: "—"} qgeShmFrames=${d.qgeShmFrames ?: "—"} qgeDpyUpdates=${d.qgeDpyUpdates ?: "—"} qgeLastNz=${d.qgeLastNz ?: "—"}/256 (${d.qgeLastRgb ?: "—"})")
                }
            } ?: appendLine("Latest DIAG Counters: not reported")
            latestCmdSummary?.let { c ->
                appendLine("Latest CMD Summary (${c.phase ?: "—"}):")
                appendLine("  drawPrim=${c.drawPrim ?: "—"} draw=${c.draw ?: "—"} drawIdx=${c.drawIdx ?: "—"} drawOk=${c.drawOk ?: "—"} drawStateReject=${c.drawStateReject ?: "—"} drawUnavail=${c.drawUnavail ?: "—"} drawFail=${c.drawFail ?: "—"} clear=${c.clear ?: "—"}")
                appendLine("  surfCopy=${c.surfCopy ?: "—"} stretchBlt=${c.stretchBlt ?: "—"} surfDma=${c.surfDma ?: "—"} intraCopy=${c.intraCopy ?: "—"}")
                appendLine("  gbUpImg=${c.gbUpImg ?: "—"} gbUpSurf=${c.gbUpSurf ?: "—"} gbRb=${c.gbRb ?: "—"} gbZero=${c.gbZero ?: "—"} gmrfbBlit=${c.gmrfbBlit ?: "—"} cmd2dUpd=${c.cmd2dUpd ?: "—"} rectCopy=${c.rectCopy ?: "—"} discardScreen=${c.discardScreen ?: "—"}")
                appendLine("  stalls=${c.stalls ?: "—"} cbErr=${c.cbErr ?: "—"} d3d9ResTotal=${c.d3d9ResTotal ?: "—"} d3d11ResTotal=${c.d3d11ResTotal ?: "—"} lastRt0Sid=${c.lastRt0Sid ?: "—"}")
            }
            latestQgeSample?.let { q ->
                val modeSuffix = if (q.isAhbZeroCopySample) " [mode=3D_AHB_ZERO_COPY: CPU readback skipped]" else ""
                appendLine("Latest QGE Sample (${q.tag}): ${q.width ?: "—"}x${q.height ?: "—"} srcNz=${q.srcNz ?: "—"} dstNz=${q.dstNz ?: "—"} firstSrcRgb=${q.firstSrcRgb ?: "—"} firstDstRgb=${q.firstDstRgb ?: "—"} ahbFrames=${q.ahbFrames ?: "—"} dpyUpdates=${q.dpyUpdates ?: "—"}$modeSuffix")
            }
            if (cmdEvents.isNotEmpty()) {
                appendLine("Command / FIFO Events (${cmdEvents.size}):")
                cmdEvents.takeLast(12).forEach { appendLine("  - $it") }
            }
            if (d3d9Failures.isNotEmpty()) {
                val grouped = d3d9Failures.groupBy { "${it.stage}|${it.hresultHex}" }
                appendLine("D3D9 Failure Events (${d3d9Failures.size} total, ${grouped.size} unique stage/HR):")
                grouped.entries.take(16).forEach { (_, list) ->
                    val first = list.first()
                    appendLine("  - stage=${first.stage} hr=${first.hresultHex} sid=${first.sid} count=${list.size}")
                }
            } else {
                appendLine("D3D9 Failure Events: none reported")
            }
            if (readbackErrors.isNotEmpty()) {
                appendLine("Readback Errors (${readbackErrors.size}):")
                readbackErrors.takeLast(8).forEach { appendLine("  - $it") }
            }
            if (watchdogEvents.isNotEmpty()) {
                appendLine("Watchdog Events (${watchdogEvents.size}):")
                watchdogEvents.takeLast(8).forEach { appendLine("  - $it") }
            }
            if (screenBaseClearEvents.isNotEmpty()) {
                appendLine("screen_base Clear Events (${screenBaseClearEvents.size}):")
                screenBaseClearEvents.takeLast(5).forEach { appendLine("  - $it") }
            }
            if (sidTransitions.isNotEmpty()) {
                appendLine("SID / GB-Update / Overwrite Events (${sidTransitions.size}):")
                sidTransitions.takeLast(12).forEach { appendLine("  - $it") }
            }
            if (zeroSurfaceEvents.isNotEmpty()) {
                appendLine("Zero-Surface Events (${zeroSurfaceEvents.size}):")
                zeroSurfaceEvents.takeLast(8).forEach { appendLine("  - $it") }
            }
            if (evictEvents.isNotEmpty()) {
                appendLine("Surface Evict Events (${evictEvents.size}):")
                evictEvents.takeLast(8).forEach { appendLine("  - $it") }
            }
            if (mobDiagnostics.isNotEmpty()) {
                appendLine("MOB Diagnostics (${mobDiagnostics.size}):")
                mobDiagnostics.takeLast(12).forEach { appendLine("  - $it") }
            }
            if (surfaceLifecycleEvents.isNotEmpty()) {
                appendLine("Surface Lifecycle Events (${surfaceLifecycleEvents.size}):")
                surfaceLifecycleEvents.takeLast(12).forEach { appendLine("  - $it") }
            }
            if (d3d9ReadbackSamples.isNotEmpty()) {
                appendLine("D3D9 Readback Samples (${d3d9ReadbackSamples.size}):")
                d3d9ReadbackSamples.takeLast(12).forEach { appendLine("  - $it") }
            }
            if (vkLoaderEvents.isNotEmpty()) {
                appendLine("Vulkan Loader / GPU Events (${vkLoaderEvents.size}):")
                vkLoaderEvents.takeLast(8).forEach { appendLine("  - $it") }
            }
            if (aaudioEvents.isNotEmpty()) {
                appendLine("AAudio Events (${aaudioEvents.size}):")
                aaudioEvents.takeLast(8).forEach { appendLine("  - $it") }
            }
            if (drawDivisorEvents.isNotEmpty()) {
                appendLine("Draw Divisor Expansion Events (${drawDivisorEvents.size}):")
                drawDivisorEvents.takeLast(8).forEach { appendLine("  - $it") }
            }
            if (recoveryEvents.isNotEmpty()) {
                appendLine("Display Recovery Events (${recoveryEvents.size}):")
                recoveryEvents.takeLast(8).forEach { appendLine("  - $it") }
            }
            if (qgeHostEvents.isNotEmpty()) {
                appendLine("SnapQGE Host Presentation Events (${qgeHostEvents.size}):")
                qgeHostEvents.takeLast(8).forEach { appendLine("  - $it") }
            }
            if (cappedTags.isNotEmpty()) {
                appendLine("Capped Diagnostic Streams (cap_reached=1): ${cappedTags.sorted().joinToString(", ")}")
            }
            if (balloonEvents.isNotEmpty()) {
                val correlation = if (balloonChurnBeforeBlackout) " [CORRELATED before qge_black/watchdog]" else ""
                appendLine("Balloon Events (${balloonEvents.size})$correlation:")
                balloonEvents.takeLast(8).forEach { appendLine("  - $it") }
            }
            if (matchedRawLines.isNotEmpty()) {
                appendLine()
                appendLine("Matched Raw Diagnostic Lines (${matchedRawLines.size}, newest last):")
                matchedRawLines.takeLast(100).forEach { appendLine(it) }
            }
        }
    }

    private fun Boolean.toFlag(): String = if (this) "1" else "0"

    private fun parseKv(line: String): Map<String, String> =
        KV_REGEX.findAll(line).associate { it.groupValues[1] to it.groupValues[2] }

    private fun Map<String, String>.flag(key: String): Boolean? = when (this[key]) {
        "1", "true" -> true
        "0", "false" -> false
        else -> null
    }

    fun parse(logLines: List<String>): Win7VmvgaDiagReport {
        var latestDiag: VmvgaDiagSnapshot? = null
        val diagPhases = mutableListOf<String>()
        val d3d9Failures = mutableListOf<D3d9FailureEvent>()
        var d3d11InitLine: String? = null
        val readbackErrors = mutableListOf<String>()
        val watchdogEvents = mutableListOf<String>()
        var latestQgeSample: QgeSampleSnapshot? = null
        var lastDpySwitchLine: String? = null
        var lastModeEnableLine: String? = null
        val screenBaseClearEvents = mutableListOf<String>()
        val sidTransitions = mutableListOf<String>()
        val zeroSurfaceEvents = mutableListOf<String>()
        val evictEvents = mutableListOf<String>()
        var appBuildFingerprint: String? = null
        var vmvgaBuildFingerprint: String? = null
        val mobDiagnostics = mutableListOf<String>()
        val surfaceLifecycleEvents = mutableListOf<String>()
        val balloonEvents = mutableListOf<String>()
        var firstBalloonShrinkIndex: Int? = null
        var lastBlackoutOrWatchdogIndex: Int? = null
        var lastRecoveryIndex: Int? = null
        var lastHealthyAhbHostIndex: Int? = null
        var latestCmdSummary: VmvgaCmdSummary? = null
        val cmdEvents = mutableListOf<String>()
        val d3d9ReadbackSamples = mutableListOf<String>()
        val vkLoaderEvents = mutableListOf<String>()
        val aaudioEvents = mutableListOf<String>()
        val drawDivisorEvents = mutableListOf<String>()
        val recoveryEvents = mutableListOf<String>()
        val qgeHostEvents = mutableListOf<String>()
        val cappedTags = linkedSetOf<String>()
        val matchedRaw = mutableListOf<String>()
        val tagRegex = Regex("""\[(SNAPVM-[A-Z0-9-]+)\]""")

        for ((lineIndex, raw) in logLines.withIndex()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            var matched = false

            if (line.contains("[SNAPVM-VMVGA-DIAG]")) {
                matched = true
                val kv = parseKv(line)
                val phase = kv["phase"]
                if (phase != null) {
                    diagPhases.add(phase)
                    if (phase == "qge_black") {
                        lastBlackoutOrWatchdogIndex = lineIndex
                    }
                }
                latestDiag = VmvgaDiagSnapshot(
                    phase = phase,
                    presents = kv["presents"]?.toLongOrNull(),
                    blits = kv["blits"]?.toLongOrNull(),
                    readbackOk = kv["readbackOk"]?.toLongOrNull(),
                    readbackFail = kv["readbackFail"]?.toLongOrNull(),
                    wsiAcquireOk = kv["wsiAcquireOk"]?.toLongOrNull(),
                    wsiAcquireErr = kv["wsiAcquireErr"]?.toLongOrNull(),
                    ahbSent = kv["ahbSent"]?.toLongOrNull(),
                    vramMb = kv["vramMb"]?.toIntOrNull(),
                    dxvkReady = kv.flag("dxvkReady"),
                    dxvkD3d11Ready = kv.flag("dxvkD3d11Ready") ?: kv.flag("d3d11Ready"),
                    dxCapable = kv.flag("dxCapable"),
                    screenDef = kv.flag("screenDef"),
                    gmrfbBlits = kv["gmrfbBlits"]?.toLongOrNull(),
                    gbUpdates = kv["gbUpdates"]?.toLongOrNull(),
                    syncRbOk = kv["syncRbOk"]?.toLongOrNull(),
                    syncRbFail = kv["syncRbFail"]?.toLongOrNull(),
                    d3d9RbOk = kv["d3d9RbOk"]?.toLongOrNull(),
                    d3d11RbOk = kv["d3d11RbOk"]?.toLongOrNull(),
                    cpuShadowOnly = kv["cpuShadowOnly"]?.toLongOrNull(),
                    d3d9Resident = kv["d3d9Resident"]?.toIntOrNull(),
                    d3d11Resident = kv["d3d11Resident"]?.toIntOrNull(),
                    d3d9ResTotal = kv["d3d9ResTotal"]?.toIntOrNull(),
                    d3d11ResTotal = kv["d3d11ResTotal"]?.toIntOrNull(),
                    lastRt0Sid = kv["lastRt0Sid"],
                    cbErr = kv["cbErr"]?.toLongOrNull(),
                    stalls = kv["stalls"]?.toLongOrNull(),
                    deferred = kv.flag("deferred"),
                    holdFrames = kv["holdFrames"]?.toIntOrNull(),
                    directActive = kv.flag("directActive"),
                    activeSid = kv["activeSid"],
                    shadowNonZero = kv["shadowNonZero"]?.toIntOrNull(),
                    screenNonZero = kv["screenNonZero"]?.toIntOrNull(),
                    shadowFirstRgb = kv["shadowFirstRgb"],
                    screenFirstRgb = kv["screenFirstRgb"],
                    conMatch = kv.flag("conMatch"),
                    frontMatch = kv.flag("frontMatch"),
                    backingValid = kv.flag("backingValid"),
                    d3d11Hr = kv["d3d11Hr"],
                    d3d11Fl = kv["d3d11Fl"],
                    d3d9FailStage = kv["d3d9FailStage"],
                    d3d9FailHr = kv["d3d9FailHr"],
                    lastVkResult = kv["lastVkResult"]?.toIntOrNull(),
                    lastWsiRc = kv["lastWsiRc"]?.toIntOrNull(),
                    screenPresents = kv["screenPresents"]?.toLongOrNull(),
                    qgeShmFrames = kv["qgeShmFrames"]?.toLongOrNull(),
                    qgeDpyUpdates = kv["qgeDpyUpdates"]?.toLongOrNull(),
                    qgeLastNz = kv["qgeLastNz"]?.toIntOrNull(),
                    qgeLastRgb = kv["qgeLastRgb"],
                    rawLine = line
                )
                val diagLiveOk = ((latestDiag.d3d9RbOk ?: 0L) > 0L || (latestDiag.d3d11RbOk ?: 0L) > 0L) &&
                    (latestDiag.screenNonZero ?: 0) > 0 &&
                    (latestDiag.d3d9FailStage == null || latestDiag.d3d9FailStage == "none") &&
                    (latestDiag.lastVkResult ?: 0) == 0 &&
                    (latestDiag.lastWsiRc ?: 0) == 0
                if (diagLiveOk) {
                    lastRecoveryIndex = lineIndex
                }
            }
            if (line.contains("[SNAPVM-VMVGA-D3D9]")) {
                matched = true
                val kv = parseKv(line)
                d3d9Failures.add(
                    D3d9FailureEvent(
                        stage = kv["stage"] ?: "unknown",
                        sid = kv["sid"] ?: "?",
                        hresultHex = kv["hr"] ?: "unknown",
                        rawLine = line
                    )
                )
            }
            if (line.contains("[SNAPVM-VMVGA-D3D11]")) {
                matched = true
                d3d11InitLine = line
            }
            if (line.contains("[SNAPVM-VMVGA-READBACK]")) {
                matched = true
                if (line.contains("d3d9_rb ")) {
                    d3d9ReadbackSamples.add(line)
                    val kv = parseKv(line)
                    val scrNz = kv["screenNz"]?.toIntOrNull() ?: 0
                    if (scrNz > 0) {
                        lastRecoveryIndex = lineIndex
                    }
                } else {
                    readbackErrors.add(line)
                }
            }
            if (line.contains("[SNAPVM-VMVGA-WATCHDOG] recovered") || line.contains("[SNAPVM-QGE] blackscreen_recovered")) {
                matched = true
                recoveryEvents.add(line)
                lastRecoveryIndex = lineIndex
            } else if (line.contains("[SNAPVM-VMVGA-WATCHDOG]") || line.contains("[SNAPVM-QGE-WATCHDOG]")) {
                matched = true
                watchdogEvents.add(line)
                lastBlackoutOrWatchdogIndex = lineIndex
            }
            if (line.contains("[SNAPVM-QGE-HOST]")) {
                matched = true
                qgeHostEvents.add(line)
                val kv = parseKv(line)
                val shmNzVal = kv["shmNz"]?.substringBefore("/")?.toIntOrNull() ?: 0
                val presentedVal = kv["presented"]?.toIntOrNull() ?: 0
                val ahbRecvVal = kv["ahbRecv"]?.toIntOrNull() ?: 0
                val modeVal = kv["mode"].orEmpty()
                val errVal = kv["err"]?.toIntOrNull() ?: -1
                val healthy2dFrame = shmNzVal > 0 && presentedVal > 0
                val healthy3dAhbFrame = (modeVal == "3D_SC_AHB" || ahbRecvVal > 0) && presentedVal > 0 && errVal == 0
                if (healthy2dFrame || healthy3dAhbFrame) {
                    lastRecoveryIndex = lineIndex
                }
                if (healthy3dAhbFrame) {
                    lastHealthyAhbHostIndex = lineIndex
                }
            }
            if (line.contains("[SNAPVM-VMVGA-GMR]") && line.contains("screen_base_clear")) {
                matched = true
                screenBaseClearEvents.add(line)
            }
            if (line.contains("[SNAPVM-VMVGA-SID]")) {
                matched = true
                sidTransitions.add(line)
            }
            if (line.contains("[SNAPVM-VMVGA-ZERO]")) {
                matched = true
                zeroSurfaceEvents.add(line)
            }
            if (line.contains("[SNAPVM-VMVGA-EVICT]")) {
                matched = true
                evictEvents.add(line)
            }
            if (line.contains("[SNAPVM-BUILD-FP]")) {
                matched = true
                appBuildFingerprint = line
            }
            if (line.contains("[SNAPVM-VMVGA-BUILD]")) {
                matched = true
                vmvgaBuildFingerprint = line
            }
            if (line.contains("[SNAPVM-VMVGA-MOB]")) {
                matched = true
                mobDiagnostics.add(line)
            }
            if (line.contains("[SNAPVM-VMVGA-SURF]")) {
                matched = true
                surfaceLifecycleEvents.add(line)
            }
            if (line.contains("[SNAPVM-VMVGA-CMDS]")) {
                matched = true
                val kv = parseKv(line)
                latestCmdSummary = VmvgaCmdSummary(
                    phase = kv["phase"],
                    drawPrim = kv["drawPrim"]?.toLongOrNull(),
                    draw = kv["draw"]?.toLongOrNull(),
                    drawIdx = kv["drawIdx"]?.toLongOrNull(),
                    drawOk = kv["drawOk"]?.toLongOrNull(),
                    drawStateReject = kv["drawStateReject"]?.toLongOrNull(),
                    drawUnavail = kv["drawUnavail"]?.toLongOrNull(),
                    drawFail = kv["drawFail"]?.toLongOrNull(),
                    clear = kv["clear"]?.toLongOrNull(),
                    surfCopy = kv["surfCopy"]?.toLongOrNull(),
                    stretchBlt = kv["stretchBlt"]?.toLongOrNull(),
                    surfDma = kv["surfDma"]?.toLongOrNull(),
                    intraCopy = kv["intraCopy"]?.toLongOrNull(),
                    gbUpImg = kv["gbUpImg"]?.toLongOrNull(),
                    gbUpSurf = kv["gbUpSurf"]?.toLongOrNull(),
                    gbRb = kv["gbRb"]?.toLongOrNull(),
                    gbZero = kv["gbZero"]?.toLongOrNull(),
                    gmrfbBlit = kv["gmrfbBlit"]?.toLongOrNull(),
                    cmd2dUpd = kv["cmd2dUpd"]?.toLongOrNull(),
                    rectCopy = kv["rectCopy"]?.toLongOrNull(),
                    discardScreen = kv["discardScreen"]?.toLongOrNull(),
                    stalls = kv["stalls"]?.toLongOrNull(),
                    cbErr = kv["cbErr"]?.toLongOrNull(),
                    d3d9ResTotal = kv["d3d9ResTotal"]?.toIntOrNull(),
                    d3d11ResTotal = kv["d3d11ResTotal"]?.toIntOrNull(),
                    lastRt0Sid = kv["lastRt0Sid"],
                    rawLine = line
                )
            }
            if (line.contains("[SNAPVM-VMVGA-CMD]")) {
                matched = true
                cmdEvents.add(line)
            }
            if (line.contains("[SNAPVM-VMVGA-VK]") || line.contains("[VMVGA-VULKAN]") || line.contains("SnapVM Vulkan Filter:")) {
                matched = true
                vkLoaderEvents.add(line)
            }
            if (line.contains("[SNAPVM-AAUDIO]")) {
                matched = true
                aaudioEvents.add(line)
            }
            if (line.contains("[SNAPVM-VMVGA-DRAW-DIV]")) {
                matched = true
                drawDivisorEvents.add(line)
            }
            if (line.contains("cap_reached=1")) {
                val tagName = tagRegex.find(line)?.groupValues?.get(1) ?: "DIAG"
                cappedTags.add(tagName)
            }
            if (line.contains("[BALLOON]") || line.contains("[SNAPGOVERNOR-BALLOON]")) {
                matched = true
                balloonEvents.add(line)
                val isShrink = line.contains("[SNAPGOVERNOR-BALLOON]") ||
                    (line.contains("App backgrounded") && !line.contains("skipped", ignoreCase = true))
                if (isShrink && firstBalloonShrinkIndex == null) {
                    firstBalloonShrinkIndex = lineIndex
                }
            }
            if (line.contains("[SNAPVM-VMVGA] SVGA_REG_ENABLE=")) {
                matched = true
                lastModeEnableLine = line
            }
            if (line.contains("[SNAPVM-QGE-DIAG]") || line.contains("[SNAPVM-QGE] surface_sample")) {
                matched = true
                val kv = parseKv(line)
                val isWddmDiag = line.contains("[SNAPVM-QGE-DIAG]")
                val nonZeroVal = kv["dstNz"] ?: kv["nonZero"] ?: kv["nonZeroPixels"]
                val ahbFramesVal = kv["ahbFrames"]?.toLongOrNull()
                val isAhbZeroCopy = isWddmDiag && (nonZeroVal == "-1/0" || (nonZeroVal?.startsWith("-1/") == true))
                val tag = if (isWddmDiag) "wddm_sample" else "surface_sample"
                latestQgeSample = QgeSampleSnapshot(
                    tag = tag,
                    width = kv["w"]?.toIntOrNull(),
                    height = kv["h"]?.toIntOrNull(),
                    srcNz = kv["srcNz"],
                    dstNz = nonZeroVal,
                    firstSrcRgb = kv["firstSrcRgb"],
                    firstDstRgb = kv["firstDstRgb"],
                    ahbFrames = ahbFramesVal,
                    dpyUpdates = kv["dpyUpdates"]?.toLongOrNull(),
                    isAhbZeroCopySample = isAhbZeroCopy,
                    sampleModeLabel = if (isAhbZeroCopy) "3D_AHB_ZERO_COPY" else "CPU_READBACK",
                    rawLine = line
                )
            }
            if (line.contains("[SNAPVM-QGE] dpy_switch")) {
                matched = true
                lastDpySwitchLine = line
            }
            if (matched) {
                matchedRaw.add(line)
            }
        }

        val balloonChurnBeforeBlackout =
            firstBalloonShrinkIndex != null &&
                lastBlackoutOrWatchdogIndex != null &&
                firstBalloonShrinkIndex <= lastBlackoutOrWatchdogIndex
        val recoveredByAhbHost =
            lastBlackoutOrWatchdogIndex != null &&
                lastHealthyAhbHostIndex != null &&
                lastHealthyAhbHostIndex > lastBlackoutOrWatchdogIndex
        val hasPostWatchdogRecovery =
            lastBlackoutOrWatchdogIndex != null &&
                lastRecoveryIndex != null &&
                lastRecoveryIndex > lastBlackoutOrWatchdogIndex &&
                (latestDiag?.screenNonZero != 0 || recoveredByAhbHost)

        return Win7VmvgaDiagReport(
            latestDiag = latestDiag,
            diagPhasesSeen = diagPhases,
            d3d9Failures = d3d9Failures,
            d3d11InitLine = d3d11InitLine,
            readbackErrors = readbackErrors,
            watchdogEvents = watchdogEvents,
            latestQgeSample = latestQgeSample,
            lastDpySwitchLine = lastDpySwitchLine,
            lastModeEnableLine = lastModeEnableLine,
            screenBaseClearEvents = screenBaseClearEvents,
            sidTransitions = sidTransitions,
            zeroSurfaceEvents = zeroSurfaceEvents,
            evictEvents = evictEvents,
            appBuildFingerprint = appBuildFingerprint,
            vmvgaBuildFingerprint = vmvgaBuildFingerprint,
            mobDiagnostics = mobDiagnostics,
            surfaceLifecycleEvents = surfaceLifecycleEvents,
            balloonEvents = balloonEvents,
            balloonChurnBeforeBlackout = balloonChurnBeforeBlackout,
            latestCmdSummary = latestCmdSummary,
            cmdEvents = cmdEvents,
            d3d9ReadbackSamples = d3d9ReadbackSamples,
            vkLoaderEvents = vkLoaderEvents,
            aaudioEvents = aaudioEvents,
            drawDivisorEvents = drawDivisorEvents,
            recoveryEvents = recoveryEvents,
            qgeHostEvents = qgeHostEvents,
            hasPostWatchdogRecovery = hasPostWatchdogRecovery,
            cappedTags = cappedTags,
            matchedRawLines = matchedRaw
        )
    }

    /**
     * Suppresses non-blocking transient Welcome -> DWM watchdog banners once healthy frames
     * (either 2D post-watchdog recovery or live 3D-AHB frames with seq > 0) are flowing.
     * Genuine QGE->VNC fallback events (`qgeFallbackEvent != null`) always remain visible.
     */
    fun shouldSuppressTransientWatchdogBanner(
        qgeFallbackEvent: String?,
        hasPostWatchdogRecovery: Boolean,
        qgeLiveHealthyAhb: Boolean,
        qgeLiveFrameSeq: Int = 0
    ): Boolean {
        if (qgeFallbackEvent != null) return false
        return hasPostWatchdogRecovery || (qgeLiveHealthyAhb && qgeLiveFrameSeq > 0)
    }
}
