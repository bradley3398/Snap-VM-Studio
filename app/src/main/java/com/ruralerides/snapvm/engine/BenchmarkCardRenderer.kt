package com.ruralerides.snapvm.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import com.ruralerides.snapvm.data.VirtualMachineEntity
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class BenchmarkFlexCardResult(
    val file: File,
    val shareUri: Uri,
    val summaryText: String
)

/**
 * Generates a high-contrast 1080x640 PNG shareable Benchmark & Boot-Time Flex Card
 * saved into `filesDir/benchmarks/` and exposed via `FileProvider`.
 */
object BenchmarkCardRenderer {

    fun renderAndSaveCard(
        context: Context,
        vm: VirtualMachineEntity,
        bootDurationSec: Float?,
        vncFps: Int,
        gpuRendererLabel: String,
        hostBenchmark: HostBenchmarkResult?
    ): BenchmarkFlexCardResult {
        val width = 1080
        val height = 640
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(0xFF0A0F14.toInt(), 0xFF102030.toInt(), 0xFF0B1924.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val cardRect = RectF(36f, 36f, width - 36f, height - 36f)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            color = 0xFF00B4D8.toInt()
        }
        canvas.drawRoundRect(cardRect, 28f, 28f, borderPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF00B4D8.toInt()
            textSize = 28f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText("SNAPVM STUDIO • v2.0 BENCHMARK FLEX CARD", 72f, 98f, titlePaint)

        val vmNamePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 48f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        canvas.drawText(vm.name.take(28), 72f, 162f, vmNamePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF94A3B8.toInt()
            textSize = 24f
        }
        val subtitle = "${vm.osFamily} (${vm.architecture}) • ${vm.cpuCores} vCPU • ${vm.ramLimitMb} MB RAM • ${vm.gpuAccelMode}"
        canvas.drawText(subtitle, 72f, 206f, subPaint)

        fun drawStatBox(left: Float, top: Float, right: Float, bottom: Float, label: String, value: String, accent: Int) {
            val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF132232.toInt() }
            val r = RectF(left, top, right, bottom)
            canvas.drawRoundRect(r, 18f, 18f, boxPaint)
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = accent
            }
            canvas.drawRoundRect(r, 18f, 18f, stroke)

            val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFF94A3B8.toInt()
                textSize = 22f
            }
            val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 38f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            canvas.drawText(label, left + 24f, top + 46f, lblPaint)
            canvas.drawText(value, left + 24f, top + 104f, valPaint)
        }

        val bootStr = if (bootDurationSec != null && bootDurationSec > 0f) {
            String.format(Locale.US, "%.1fs", bootDurationSec)
        } else {
            "Ready"
        }
        drawStatBox(72f, 245f, 380f, 385f, "DESKTOP BOOT", bootStr, 0xFF10B981.toInt())
        drawStatBox(400f, 245f, 708f, 385f, "LIVE RENDER FPS", "$vncFps FPS", 0xFF00B4D8.toInt())
        val cpuMopsStr = if (hostBenchmark != null) {
            String.format(Locale.US, "%.0f MOPS", hostBenchmark.cpuScoreMops)
        } else {
            "${Runtime.getRuntime().availableProcessors()} Cores"
        }
        drawStatBox(728f, 245f, 1008f, 385f, "SILICON SPEED", cpuMopsStr, 0xFF60CDFF.toInt())

        val devInfoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFE2E8F0.toInt()
            textSize = 24f
        }
        canvas.drawText("Device: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.HARDWARE})", 72f, 452f, devInfoPaint)
        canvas.drawText("GPU Pipeline: ${gpuRendererLabel.take(56)}", 72f, 494f, devInfoPaint)
        canvas.drawText(
            "QEMU 11.1.4 • TB ${vm.tcgTbSizeMb}M • Controller ${vm.storageController.uppercase()}",
            72f,
            536f,
            subPaint
        )

        val dir = File(context.filesDir, "benchmarks").apply { mkdirs() }
        val file = File(dir, "snapvm_bench_${vm.id}_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { fos ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        bmp.recycle()

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return BenchmarkFlexCardResult(
            file = file,
            shareUri = uri,
            summaryText = "SnapVM Studio: ${vm.name} (${vm.osFamily} ${vm.architecture}) • Boot: $bootStr • $vncFps FPS"
        )
    }
}
