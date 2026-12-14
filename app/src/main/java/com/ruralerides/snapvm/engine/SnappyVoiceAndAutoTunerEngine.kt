package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

enum class VoiceListenStatus {
    IDLE,
    LISTENING,
    PROCESSING,
    ERROR
}

data class VoiceCopilotState(
    val isSupported: Boolean = false,
    val status: VoiceListenStatus = VoiceListenStatus.IDLE,
    val partialTranscript: String = "",
    val finalTranscript: String = "",
    val rmsDbLevel: Float = 0f,
    val ttsReady: Boolean = false,
    val isSpeaking: Boolean = false,
    val lastError: String? = null
)

data class LiveAutoTuneProposal(
    val headline: String,
    val rationale: String,
    val targetMode: String,
    val steps: List<SnappyAiOrchestrator.PlaybookStep>,
    val expectedGainSummary: String
)

class SnappyVoiceAndAutoTunerEngine(
    private val context: Context? = null
) {
    private val _voiceState = MutableStateFlow(
        VoiceCopilotState(
            isSupported = context?.let { runCatching { SpeechRecognizer.isRecognitionAvailable(it) }.getOrDefault(false) } ?: false
        )
    )
    val voiceState: StateFlow<VoiceCopilotState> = _voiceState.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null

    fun ensureTtsInitialized() {
        val ctx = context ?: return
        if (textToSpeech != null) return
        runCatching {
            textToSpeech = TextToSpeech(ctx.applicationContext) { status ->
                val ready = status == TextToSpeech.SUCCESS
                if (ready) {
                    runCatching { textToSpeech?.language = Locale.getDefault() }
                }
                _voiceState.value = _voiceState.value.copy(ttsReady = ready)
            }
        }
    }

    fun speakSummary(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        ensureTtsInitialized()
        val tts = textToSpeech ?: return
        if (!_voiceState.value.ttsReady) return
        _voiceState.value = _voiceState.value.copy(isSpeaking = true)
        tts.speak(clean.take(400), TextToSpeech.QUEUE_FLUSH, null, "snappy_voice_${System.currentTimeMillis()}")
    }

    fun stopSpeaking() {
        runCatching { textToSpeech?.stop() }
        _voiceState.value = _voiceState.value.copy(isSpeaking = false)
    }

    fun startListening(onFinalResult: (String) -> Unit) {
        val ctx = context ?: run {
            _voiceState.value = _voiceState.value.copy(
                status = VoiceListenStatus.ERROR,
                lastError = "Speech context unavailable"
            )
            return
        }
        val available = runCatching { SpeechRecognizer.isRecognitionAvailable(ctx) }.getOrDefault(false)
        if (!available) {
            _voiceState.value = _voiceState.value.copy(
                isSupported = false,
                status = VoiceListenStatus.ERROR,
                lastError = "On-device or system speech recognition service unavailable"
            )
            return
        }

        stopListening()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(ctx)
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                _voiceState.value = _voiceState.value.copy(
                    isSupported = true,
                    status = VoiceListenStatus.LISTENING,
                    lastError = null
                )
            }

            override fun onBeginningOfSpeech() = Unit

            override fun onRmsChanged(rmsdB: Float) {
                _voiceState.value = _voiceState.value.copy(rmsDbLevel = rmsdB.coerceIn(0f, 12f))
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                _voiceState.value = _voiceState.value.copy(status = VoiceListenStatus.PROCESSING)
            }

            override fun onError(error: Int) {
                _voiceState.value = _voiceState.value.copy(
                    status = VoiceListenStatus.ERROR,
                    rmsDbLevel = 0f,
                    lastError = mapSpeechError(error)
                )
            }

            override fun onResults(results: Bundle?) {
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                _voiceState.value = _voiceState.value.copy(
                    status = VoiceListenStatus.IDLE,
                    partialTranscript = spoken,
                    finalTranscript = spoken,
                    rmsDbLevel = 0f,
                    lastError = if (spoken.isBlank()) "No speech detected" else null
                )
                if (spoken.isNotBlank()) {
                    onFinalResult(spoken)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (partial.isNotEmpty()) {
                    _voiceState.value = _voiceState.value.copy(partialTranscript = partial)
                }
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        recognizer.startListening(intent)
    }

    fun stopListening() {
        runCatching { speechRecognizer?.stopListening() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        if (_voiceState.value.status == VoiceListenStatus.LISTENING ||
            _voiceState.value.status == VoiceListenStatus.PROCESSING
        ) {
            _voiceState.value = _voiceState.value.copy(status = VoiceListenStatus.IDLE, rmsDbLevel = 0f)
        }
    }

    fun release() {
        stopListening()
        runCatching {
            textToSpeech?.stop()
            textToSpeech?.shutdown()
        }
        textToSpeech = null
    }

    companion object {
        private fun mapSpeechError(code: Int): String = when (code) {
            SpeechRecognizer.ERROR_AUDIO -> "Audio capture failed"
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission needed"
            SpeechRecognizer.ERROR_NETWORK -> "Network unavailable for cloud speech"
            SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized — try speaking clearly"
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out"
            else -> "Speech recognizer error ($code)"
        }

        fun evaluateLiveAutoTuneProposal(
            telemetry: SnappyContextPacker.TelemetryInput
        ): LiveAutoTuneProposal {
            val steps = mutableListOf<SnappyAiOrchestrator.PlaybookStep>()
            val reasons = mutableListOf<String>()

            if (telemetry.isVmMode) {
                if (telemetry.vmRamLimitMb > telemetry.freeRamMb && telemetry.freeRamMb > 0) {
                    reasons += "Guest RAM (${telemetry.vmRamLimitMb}MB) exceeds free host RAM (${telemetry.freeRamMb}MB)"
                    steps += SnappyAiOrchestrator.PlaybookStep(
                        SnappyAiOrchestrator.SnappyActionId.VM_LOWER_RAM_SAFE,
                        "Trim VM RAM 25% to prevent LMK kill"
                    )
                    steps += SnappyAiOrchestrator.PlaybookStep(
                        SnappyAiOrchestrator.SnappyActionId.VM_QMP_BALLOON_RECLAIM,
                        "Reclaim guest RAM via QMP VirtIO-Balloon"
                    )
                }
                if (telemetry.battery.tempC >= 43f || telemetry.thermalStatus.contains("Severe", true)) {
                    reasons += "Device thermals elevated (${telemetry.battery.tempC.toInt()}°C)"
                    steps += SnappyAiOrchestrator.PlaybookStep(
                        SnappyAiOrchestrator.SnappyActionId.STRETCH_BATTERY_ECO_MODE,
                        "Engage thermal/battery balance"
                    )
                }
                if (telemetry.lastExitCode != null && telemetry.lastExitCode != 0) {
                    reasons += "Last QEMU session exited with code ${telemetry.lastExitCode}"
                    steps += SnappyAiOrchestrator.PlaybookStep(
                        SnappyAiOrchestrator.SnappyActionId.VM_FIX_LAST_CRASH,
                        "Auto-repair last QEMU failure"
                    )
                }
                if (!telemetry.vmVncConnected && telemetry.vmGpuAccelMode != "VIRTIO_2D") {
                    reasons += "Display acceleration (${telemetry.vmGpuAccelMode}) may stall before VNC attach"
                    steps += SnappyAiOrchestrator.PlaybookStep(
                        SnappyAiOrchestrator.SnappyActionId.VM_FALLBACK_SAFE_VGA,
                        "Switch display to arch-safe 2D VGA"
                    )
                }
                if (steps.isEmpty()) {
                    reasons += "Enable VirtIO IOThread, writeback cache, and boot advisor tuning"
                    steps += SnappyAiOrchestrator.PlaybookStep(
                        SnappyAiOrchestrator.SnappyActionId.VM_ENABLE_FAST_IO,
                        "Enable VirtIO IOThread + writeback + RNG"
                    )
                    steps += SnappyAiOrchestrator.PlaybookStep(
                        SnappyAiOrchestrator.SnappyActionId.VM_AUTO_OPTIMIZE,
                        "Apply full VM hardware optimizer"
                    )
                }
                return LiveAutoTuneProposal(
                    headline = "VM Live Auto-Tuner (${telemetry.containerName})",
                    rationale = reasons.joinToString("; "),
                    targetMode = "VM",
                    steps = steps.distinctBy { it.actionId },
                    expectedGainSummary = "Lower OOM risk, faster disk I/O, and smoother guest display responsiveness (Undoable)"
                )
            }

            // Wine container branch
            if (telemetry.lastExitCode == 137 || (telemetry.freeRamMb in 1..1536)) {
                reasons += "Low memory / 39-bit address limit pressure"
                steps += SnappyAiOrchestrator.PlaybookStep(
                    SnappyAiOrchestrator.SnappyActionId.FIX_39BIT_BROWSER_OOM,
                    "Enable BOX64_MMAP32 & low-RAM safeguards"
                )
            }
            if (telemetry.battery.tempC >= 43f || telemetry.thermalStatus.contains("Severe", true)) {
                reasons += "Thermal throttling risk (${telemetry.battery.tempC.toInt()}°C)"
                steps += SnappyAiOrchestrator.PlaybookStep(
                    SnappyAiOrchestrator.SnappyActionId.STRETCH_BATTERY_ECO_MODE,
                    "Drop GPU thermal pressure & cap FPS"
                )
            }
            if (telemetry.liveFps in 0.1f..24f) {
                reasons += "Measured FPS is ${telemetry.liveFps.toInt()} fps (frame time ${telemetry.frameTimeMs.toInt()} ms)"
                steps += SnappyAiOrchestrator.PlaybookStep(
                    SnappyAiOrchestrator.SnappyActionId.TUNE_PERFORMANCE_MACRO,
                    "Switch Box64/DXVK macro to High Performance",
                    mapOf("macro" to "performance")
                )
                steps += SnappyAiOrchestrator.PlaybookStep(
                    SnappyAiOrchestrator.SnappyActionId.MATCH_OPTIMAL_RESOLUTION_AND_DPI,
                    "Match optimal 720p render scale & DPI"
                )
            }
            if (telemetry.audioUnderruns > 0) {
                reasons += "${telemetry.audioUnderruns} audio buffer underrun(s) detected"
                steps += SnappyAiOrchestrator.PlaybookStep(
                    SnappyAiOrchestrator.SnappyActionId.REBIND_AUDIO_48KHZ,
                    "Rebind 48 kHz low-latency audio bridge"
                )
            }
            if (telemetry.brokenShortcutCount > 0) {
                reasons += "${telemetry.brokenShortcutCount} stale shortcut(s)"
                steps += SnappyAiOrchestrator.PlaybookStep(
                    SnappyAiOrchestrator.SnappyActionId.HEAL_BROKEN_SHORTCUTS,
                    "Repair container desktop/start shortcuts"
                )
            }
            if (steps.isEmpty()) {
                reasons += "Syncing optimal GPU renderer tier & screen DPI"
                steps += SnappyAiOrchestrator.PlaybookStep(
                    SnappyAiOrchestrator.SnappyActionId.SYNTHESIZE_AND_APPLY_RECIPE,
                    "Synthesize PE/GPU recipe for active container"
                )
                steps += SnappyAiOrchestrator.PlaybookStep(
                    SnappyAiOrchestrator.SnappyActionId.MATCH_OPTIMAL_RESOLUTION_AND_DPI,
                    "Align resolution & DPI with viewport"
                )
            }

            return LiveAutoTuneProposal(
                headline = "Wine Live Auto-Tuner (${telemetry.containerName})",
                rationale = reasons.joinToString("; "),
                targetMode = "Wine",
                steps = steps.distinctBy { it.actionId },
                expectedGainSummary = "Higher frame pacing, lower memory pressure & clean revert checkpoint"
            )
        }

        suspend fun runLiveVisionScreenInspection(
            bitmap: Bitmap?,
            promptQuestion: String,
            telemetry: SnappyContextPacker.TelemetryInput,
            settings: SnappyContextPacker.SnappySettings
        ): SnappyAiOrchestrator.SnappyResponse = withContext(Dispatchers.IO) {
            val jpegBytes = if (bitmap != null && !bitmap.isRecycled) {
                SnappyContextPacker.compressVisionBitmap(bitmap)
            } else {
                null
            }
            val effectiveQuestion = promptQuestion.trim().ifBlank {
                "Inspect this live ${if (telemetry.isVmMode) "VM" else "Wine"} framebuffer, identify any UI/boot/rendering issues, and propose reversible optimization steps."
            }
            SnappyAiOrchestrator.askSnappy(
                userMessage = effectiveQuestion,
                telemetry = telemetry,
                settings = settings,
                visionJpegBytes = jpegBytes
            )
        }
    }
}
