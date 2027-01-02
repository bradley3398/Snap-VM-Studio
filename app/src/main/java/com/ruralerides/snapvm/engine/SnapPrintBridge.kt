package com.ruralerides.snapvm.engine

import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Locale

/**
 * Validated guest-to-phone print bridge supporting PDF, PNG, BMP, and TXT up to 15 MiB.
 * Dispatches strictly via standard Android PrintManager.
 */
object SnapPrintBridge {

    const val MAX_PRINT_BYTES = 15 * 1024 * 1024
    val ALLOWED_EXTENSIONS = setOf("pdf", "png", "bmp", "txt")

    data class ValidationResult(val ok: Boolean, val httpCode: Int, val reason: String)

    fun validateJob(fileName: String, byteSize: Int): ValidationResult {
        if (byteSize <= 0) return ValidationResult(false, 400, "empty_document")
        if (byteSize > MAX_PRINT_BYTES) return ValidationResult(false, 413, "document_exceeds_15mb")
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext !in ALLOWED_EXTENSIONS) {
            return ValidationResult(false, 415, "unsupported_print_format")
        }
        return ValidationResult(true, 200, "ok")
    }

    fun submitPrintJob(
        context: Context,
        jobName: String,
        bytes: ByteArray
    ): ValidationResult {
        val check = validateJob(jobName, bytes.size)
        if (!check.ok) return check
        val pm = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            ?: return ValidationResult(false, 503, "print_service_unavailable")

        val safeName = UniversalExternalStorageBridge.sanitizeFileName(jobName) ?: "SnapVM_Print.pdf"
        val tempFile = File(context.cacheDir, "snapvm_print_$safeName")
        FileOutputStream(tempFile).use { it.write(bytes) }

        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback,
                extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled()
                    return
                }
                val info = PrintDocumentInfo.Builder(safeName)
                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .build()
                callback.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback
            ) {
                runCatching {
                    FileInputStream(tempFile).use { input ->
                        FileOutputStream(destination.fileDescriptor).use { output ->
                            input.copyTo(output)
                        }
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                }.onFailure {
                    callback.onWriteFailed(it.message)
                }
            }
        }
        pm.print("SnapVM: $safeName", adapter, PrintAttributes.Builder().build())
        return ValidationResult(true, 200, "print_dialog_opened")
    }
}
