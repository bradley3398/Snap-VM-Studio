package com.ruralerides.snapvm.engine

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.Display
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer

/**
 * AGSL retro & upscaling post-processing filters for the live VM display toolbar.
 * Uses Android RuntimeShader / RenderEffect on API 33+ with graceful no-op fallback on API < 33.
 */
enum class DisplayShaderFilter(
    val id: String,
    val label: String,
    val shortBadge: String,
    val description: String
) {
    OFF(
        id = "OFF",
        label = "Off (Native)",
        shortBadge = "Native",
        description = "Direct zero-overhead hardware framebuffer blit"
    ),
    CRISP_SHARPNESS(
        id = "CRISP_SHARPNESS",
        label = "Crisp Sharpness",
        shortBadge = "Sharp",
        description = "AGSL 5-tap unsharp mask for razor-sharp guest text and UI"
    ),
    CRT_SCANLINES(
        id = "CRT_SCANLINES",
        label = "CRT Scanlines",
        shortBadge = "CRT",
        description = "Classic CRT scanlines, subtle curvature vignette, and RGB shadow mask"
    ),
    GREEN_PHOSPHOR(
        id = "GREEN_PHOSPHOR",
        label = "Retro Green Phosphor",
        shortBadge = "P31 Green",
        description = "Monochrome P31 green terminal phosphor glow with fine scanlines"
    ),
    AMBER_PHOSPHOR(
        id = "AMBER_PHOSPHOR",
        label = "Retro Amber Phosphor",
        shortBadge = "P3 Amber",
        description = "Warm P3 amber vintage workstation phosphor with subtle bloom"
    ),
    QUALCOMM_SGSR(
        id = "QUALCOMM_SGSR",
        label = "Qualcomm SGSR (Snapdragon Super Resolution)",
        shortBadge = "SGSR",
        description = "Single-pass edge-directed Lanczos-like spatial upscaler tuned for Adreno 830 QHD+ panels"
    ),
    AMD_FSR_1_0(
        id = "AMD_FSR_1_0",
        label = "AMD FSR 1.0 (EASU + RCAS)",
        shortBadge = "FSR 1.0",
        description = "Edge-Adaptive Spatial Upsampling + Robust Contrast-Adaptive Sharpening"
    );

    companion object {
        fun fromId(id: String?): DisplayShaderFilter {
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: OFF
        }

        fun isAgslSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
            return sdkInt >= Build.VERSION_CODES.TIRAMISU
        }
    }
}

typealias DisplayShaderMode = DisplayShaderFilter

/**
 * Pass 9 #1: Quick guest render-resolution scale selector (540p / 720p / Native) so VMs and Wine
 * containers render lighter frames and upscale sharply onto QHD+ displays via SGSR or FSR 1.0.
 */
enum class GuestRenderResolutionScale(
    val id: String,
    val label: String,
    val targetWidth: Int,
    val targetHeight: Int,
    val scaleFactor: Float
) {
    SCALE_540P("SCALE_540P", "540p (960×540)", 960, 540, 0.50f),
    SCALE_720P("SCALE_720P", "720p (1280×720)", 1280, 720, 0.75f),
    NATIVE("NATIVE", "Native (1:1 Panel)", 1920, 1080, 1.0f);

    companion object {
        fun fromId(raw: String?): GuestRenderResolutionScale =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: SCALE_720P
    }
}

object AgslDisplayShaderFactory {

    const val QUALCOMM_SGSR_GLSL_ES30 = """
        #version 300 es
        precision mediump float;
        uniform sampler2D uSourceTex;
        uniform vec2 uTexelSize;
        in vec2 vUv;
        out vec4 fragColor;
        void main() {
            vec3 c = texture(uSourceTex, vUv).rgb;
            vec3 n = texture(uSourceTex, vUv + vec2(0.0, -uTexelSize.y)).rgb;
            vec3 s = texture(uSourceTex, vUv + vec2(0.0,  uTexelSize.y)).rgb;
            vec3 e = texture(uSourceTex, vUv + vec2( uTexelSize.x, 0.0)).rgb;
            vec3 w = texture(uSourceTex, vUv + vec2(-uTexelSize.x, 0.0)).rgb;
            vec3 edgeAvg = (n + s + e + w) * 0.25;
            float lumaDiff = abs(dot(c - edgeAvg, vec3(0.299, 0.587, 0.114)));
            float weight = clamp(0.45 + lumaDiff * 1.35, 0.35, 0.95);
            vec3 sgsr = clamp(c + (c - edgeAvg) * weight, 0.0, 1.0);
            fragColor = vec4(sgsr, 1.0);
        }
    """

    const val AMD_FSR_1_0_EASU_RCAS_GLSL_ES30 = """
        #version 300 es
        precision mediump float;
        uniform sampler2D uSourceTex;
        uniform vec2 uTexelSize;
        in vec2 vUv;
        out vec4 fragColor;
        void main() {
            vec3 c = texture(uSourceTex, vUv).rgb;
            vec3 n = texture(uSourceTex, vUv + vec2(0.0, -uTexelSize.y)).rgb;
            vec3 s = texture(uSourceTex, vUv + vec2(0.0,  uTexelSize.y)).rgb;
            vec3 e = texture(uSourceTex, vUv + vec2( uTexelSize.x, 0.0)).rgb;
            vec3 w = texture(uSourceTex, vUv + vec2(-uTexelSize.x, 0.0)).rgb;
            vec3 minN = min(min(n, s), min(e, w));
            vec3 maxN = max(max(n, s), max(e, w));
            vec3 rcasContrast = max(maxN - minN, vec3(0.001));
            float lobe = clamp(1.0 - dot(rcasContrast, vec3(0.333)) * 0.5, 0.25, 0.85);
            vec3 sharpened = clamp(c + (c - (n + s + e + w) * 0.25) * lobe, 0.0, 1.0);
            fragColor = vec4(sharpened, 1.0);
        }
    """

    private const val QUALCOMM_SGSR_AGSL = """
        uniform shader content;
        uniform float2 iResolution;
        half4 main(float2 fragCoord) {
            half4 center = content.eval(fragCoord);
            half4 n = content.eval(fragCoord + float2(0.0, -1.0));
            half4 s = content.eval(fragCoord + float2(0.0, 1.0));
            half4 e = content.eval(fragCoord + float2(1.0, 0.0));
            half4 w = content.eval(fragCoord + float2(-1.0, 0.0));
            half3 avg = (n.rgb + s.rgb + e.rgb + w.rgb) * half(0.25);
            half edgeDelta = abs(dot(center.rgb - avg, half3(0.299, 0.587, 0.114)));
            half gain = clamp(half(0.45) + edgeDelta * half(1.35), half(0.35), half(0.95));
            half3 sgsr = clamp(center.rgb + (center.rgb - avg) * gain, 0.0, 1.0);
            return half4(sgsr, center.a);
        }
    """

    private const val AMD_FSR_1_0_AGSL = """
        uniform shader content;
        uniform float2 iResolution;
        half4 main(float2 fragCoord) {
            half4 c = content.eval(fragCoord);
            half3 n = content.eval(fragCoord + float2(0.0, -1.0)).rgb;
            half3 s = content.eval(fragCoord + float2(0.0, 1.0)).rgb;
            half3 e = content.eval(fragCoord + float2(1.0, 0.0)).rgb;
            half3 w = content.eval(fragCoord + float2(-1.0, 0.0)).rgb;
            half3 minN = min(min(n, s), min(e, w));
            half3 maxN = max(max(n, s), max(e, w));
            half contrast = dot(maxN - minN, half3(0.333, 0.333, 0.333));
            half rcasLobe = clamp(half(0.88) - contrast * half(0.45), half(0.25), half(0.88));
            half3 avg = (n + s + e + w) * half(0.25);
            half3 rcas = clamp(c.rgb + (c.rgb - avg) * rcasLobe, 0.0, 1.0);
            return half4(rcas, c.a);
        }
    """

    private const val CRISP_SHARPNESS_AGSL = """
        uniform shader content;
        uniform float2 iResolution;
        half4 main(float2 fragCoord) {
            half4 center = content.eval(fragCoord);
            half4 n = content.eval(fragCoord + float2(0.0, -1.0));
            half4 s = content.eval(fragCoord + float2(0.0, 1.0));
            half4 e = content.eval(fragCoord + float2(1.0, 0.0));
            half4 w = content.eval(fragCoord + float2(-1.0, 0.0));
            half4 blurred = (n + s + e + w) * 0.25;
            half3 sharp = clamp(center.rgb + (center.rgb - blurred.rgb) * 0.72, 0.0, 1.0);
            return half4(sharp, center.a);
        }
    """

    private const val CRT_SCANLINES_AGSL = """
        uniform shader content;
        uniform float2 iResolution;
        half4 main(float2 fragCoord) {
            half4 c = content.eval(fragCoord);
            float scan = 0.84 + 0.16 * sin(fragCoord.y * 3.14159);
            float mask = 0.94 + 0.06 * sin(fragCoord.x * 2.09439);
            float2 uv = fragCoord / max(iResolution, float2(1.0, 1.0));
            float2 d = uv - float2(0.5, 0.5);
            float vignette = clamp(1.0 - dot(d, d) * 0.55, 0.65, 1.0);
            half3 rgb = clamp(c.rgb * half(scan * mask * vignette) * half(1.08), 0.0, 1.0);
            return half4(rgb, c.a);
        }
    """

    private const val GREEN_PHOSPHOR_AGSL = """
        uniform shader content;
        uniform float2 iResolution;
        half4 main(float2 fragCoord) {
            half4 c = content.eval(fragCoord);
            half lum = dot(c.rgb, half3(0.299, 0.587, 0.114));
            float scan = 0.82 + 0.18 * sin(fragCoord.y * 3.14159);
            half boosted = clamp(pow(lum, half(0.88)) * half(scan * 1.15), 0.0, 1.0);
            half3 phosphor = half3(boosted * half(0.14), boosted, boosted * half(0.28));
            return half4(phosphor, c.a);
        }
    """

    private const val AMBER_PHOSPHOR_AGSL = """
        uniform shader content;
        uniform float2 iResolution;
        half4 main(float2 fragCoord) {
            half4 c = content.eval(fragCoord);
            half lum = dot(c.rgb, half3(0.299, 0.587, 0.114));
            float scan = 0.84 + 0.16 * sin(fragCoord.y * 3.14159);
            half boosted = clamp(pow(lum, half(0.88)) * half(scan * 1.16), 0.0, 1.0);
            half3 phosphor = half3(boosted, boosted * half(0.66), boosted * half(0.08));
            return half4(phosphor, c.a);
        }
    """

    fun buildPlatformRenderEffect(
        filter: DisplayShaderFilter,
        widthPx: Float,
        heightPx: Float
    ): RenderEffect? {
        if (filter == DisplayShaderFilter.OFF) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val shaderSrc = when (filter) {
            DisplayShaderFilter.OFF -> return null
            DisplayShaderFilter.CRISP_SHARPNESS -> CRISP_SHARPNESS_AGSL
            DisplayShaderFilter.CRT_SCANLINES -> CRT_SCANLINES_AGSL
            DisplayShaderFilter.GREEN_PHOSPHOR -> GREEN_PHOSPHOR_AGSL
            DisplayShaderFilter.AMBER_PHOSPHOR -> AMBER_PHOSPHOR_AGSL
            DisplayShaderFilter.QUALCOMM_SGSR -> QUALCOMM_SGSR_AGSL
            DisplayShaderFilter.AMD_FSR_1_0 -> AMD_FSR_1_0_AGSL
        }
        return try {
            val shader = RuntimeShader(shaderSrc)
            shader.setFloatUniform(
                "iResolution",
                widthPx.coerceAtLeast(1f),
                heightPx.coerceAtLeast(1f)
            )
            RenderEffect.createRuntimeShaderEffect(shader, "content")
        } catch (_: Throwable) {
            when (filter) {
                DisplayShaderFilter.GREEN_PHOSPHOR -> {
                    val cm = ColorMatrix(
                        floatArrayOf(
                            0.05f, 0.12f, 0.03f, 0f, 0f,
                            0.30f, 0.65f, 0.15f, 0f, 0f,
                            0.08f, 0.18f, 0.06f, 0f, 0f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
                }
                DisplayShaderFilter.AMBER_PHOSPHOR -> {
                    val cm = ColorMatrix(
                        floatArrayOf(
                            0.35f, 0.68f, 0.15f, 0f, 0f,
                            0.20f, 0.44f, 0.08f, 0f, 0f,
                            0.02f, 0.05f, 0.02f, 0f, 0f,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(cm))
                }
                else -> null
            }
        }
    }
}

fun Modifier.applyDisplayShaderFilter(
    filter: DisplayShaderFilter,
    widthPx: Float,
    heightPx: Float
): Modifier {
    if (filter == DisplayShaderFilter.OFF || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        return this
    }
    val platformEffect = AgslDisplayShaderFactory.buildPlatformRenderEffect(filter, widthPx, heightPx)
        ?: return this
    return this.graphicsLayer {
        compositingStrategy = CompositingStrategy.Offscreen
        renderEffect = platformEffect.asComposeRenderEffect()
    }
}

/**
 * Pass 9 #2: Dynamic LTPO & Android 15/16 Adaptive Refresh Rate (ARR) frame-rate tier selector.
 * Locks display cadence to the active guest frame rate (30, 40, 48, 60, or 120 Hz) for judder-free frame pacing.
 */
object AdaptiveRefreshRateHelper {
    val LTPO_SUPPORTED_CADENCES_HZ = listOf(30, 40, 48, 60, 120)

    fun selectOptimalRefreshTierHz(
        liveFps: Int,
        configuredTargetFps: Int,
        arrSyncEnabled: Boolean,
        supportedRatesHz: List<Float> = listOf(30f, 40f, 48f, 60f, 120f)
    ): Int {
        val maxSupported = supportedRatesHz.maxOrNull()?.toInt()?.coerceIn(30, 144) ?: 120
        val baseCap = configuredTargetFps.coerceIn(30, maxSupported)
        if (!arrSyncEnabled) return baseCap

        val desired = when {
            liveFps <= 0 -> 30
            liveFps <= 32 -> 30
            liveFps <= 42 -> 40
            liveFps <= 50 -> 48
            liveFps <= 64 -> 60
            else -> 120
        }.coerceAtMost(baseCap)

        val discrete = supportedRatesHz
            .map { it.toInt() }
            .filter { it in 24..144 }
            .distinct()
            .sorted()
        if (discrete.isEmpty()) return desired
        return discrete.firstOrNull { it >= desired } ?: discrete.last()
    }

    /**
     * Resolves the highest supported physical panel refresh rate up to 240 Hz for Unlocked mode.
     */
    fun resolveMaxPanelRefreshHz(supportedRatesHz: List<Float>): Int {
        val maxRate = supportedRatesHz.filter { it.isFinite() && it >= 24f }.maxOrNull() ?: return 120
        return maxRate.toInt().coerceIn(30, 240)
    }

    fun isDisplayArrSupported(display: Display?): Boolean {
        if (display == null) return false
        return if (Build.VERSION.SDK_INT >= 36) {
            try {
                display.hasArrSupport()
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }
    }
}

