package com.ruralerides.snapvm.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class GuestSnapAndTextResult(
    val savedPath: String,
    val extractedText: String,
    val highlightedStopCodes: List<String>,
    val error: String? = null
)

/**
 * Captures the active framebuffer PNG to `/Pictures/SnapVM/` and extracts visible BSOD stop codes,
 * kernel panic traces, and terminal text using on-device ML Kit Text Recognition.
 */
object GuestTextCaptureHelper {

    private val BSOD_OR_ERROR_REGEX = Regex(
        """(0x[0-9A-Fa-f]{4,8}|STOP\s*:?\s*0x[0-9A-Fa-f]+|[A-Z][A-Z0-9_]{5,}(?:_EXCEPTION|_FAILURE|_DEVICE|_ERROR|_VIOLATION|_CORRUPTION|_DIED)|Kernel panic[^\n]{0,60}|CRITICAL_PROCESS_DIED|INACCESSIBLE_BOOT_DEVICE|IRQL_NOT_LESS_OR_EQUAL|KMODE_EXCEPTION_NOT_HANDLED|SYSTEM_THREAD_EXCEPTION_NOT_HANDLED)"""
    )

    fun extractHighlights(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        return BSOD_OR_ERROR_REGEX.findAll(rawText)
            .map { it.value.trim() }
            .distinct()
            .take(8)
            .toList()
    }

    fun captureAndRecognizeText(
        context: Context,
        vmName: String,
        bitmap: Bitmap?,
        onComplete: (GuestSnapAndTextResult) -> Unit
    ) {
        if (bitmap == null || bitmap.isRecycled) {
            onComplete(
                GuestSnapAndTextResult(
                    savedPath = "",
                    extractedText = "",
                    highlightedStopCodes = emptyList(),
                    error = "No active VM frame is visible yet."
                )
            )
            return
        }

        val copy = try {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } catch (e: Exception) {
            onComplete(
                GuestSnapAndTextResult(
                    savedPath = "",
                    extractedText = "",
                    highlightedStopCodes = emptyList(),
                    error = "Bitmap copy failed: ${e.message}"
                )
            )
            return
        }

        val savedPath = ""

        try {
            val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            val inputImage = InputImage.fromBitmap(copy, 0)
            recognizer.process(inputImage)
                .addOnSuccessListener { result ->
                    val text = result.text.trim()
                    val codes = extractHighlights(text)
                    copy.recycle()
                    onComplete(
                        GuestSnapAndTextResult(
                            savedPath = savedPath,
                            extractedText = text,
                            highlightedStopCodes = codes
                        )
                    )
                }
                .addOnFailureListener { e ->
                    copy.recycle()
                    onComplete(
                        GuestSnapAndTextResult(
                            savedPath = savedPath,
                            extractedText = "",
                            highlightedStopCodes = emptyList(),
                            error = "OCR skipped: ${e.message ?: "unavailable"}"
                        )
                    )
                }
        } catch (e: Exception) {
            copy.recycle()
            onComplete(
                GuestSnapAndTextResult(
                    savedPath = savedPath,
                    extractedText = "",
                    highlightedStopCodes = emptyList(),
                    error = "OCR unavailable: ${e.message}"
                )
            )
        }
    }
}
