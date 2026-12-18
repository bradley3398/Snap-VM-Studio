package com.ruralerides.snapvm.engine

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Checkpoint 3 / Section 6:
 * - Adrenotools-style Open-Source GPU Driver Bypass Manager (Turnip / RADV / PanVK)
 * - Silicon-Aware Driver Advisor + Native BCn Auto-Optimizer
 * - Dual Translator & Dynarec Studio (FEXCore + Box64) + WinComponents Toggle Matrix
 * - Per-App / Per-Game `.snaprecipe.json` Hub with full round-trip serialization
 */
object SnapGpuDriverManager {

    enum class OpenSourceDriverFamily(val label: String, val targetVendor: String) {
        MESA_TURNIP("Mesa Turnip", "Qualcomm Adreno 6xx/7xx/8xx"),
        MESA_RADV("Mesa RADV", "Samsung Exynos Xclipse RDNA"),
        MESA_PANVK("Mesa PanVK", "ARM Mali / MediaTek"),
        STOCK_VENDOR("Stock Vendor", "OEM System Vulkan Driver")
    }

    data class InstalledGpuDriver(
        val id: String,
        val name: String,
        val version: String,
        val family: OpenSourceDriverFamily,
        val libraryName: String,
        val driverDir: File,
        val supportsNativeBcn: Boolean
    )

    data class SiliconAdvice(
        val recommendedFamily: OpenSourceDriverFamily,
        val disableSoftwareBcn: Boolean,
        val reason: String,
        val recommendedSpoofGpu: String
    )

    data class DriverComparisonScore(
        val driverLabel: String,
        val isOpenSource: Boolean,
        val avgFps: Float,
        val recordedAtMs: Long
    )

    private fun driverScoresFile(filesDir: File): File = File(filesDir, "gpu_driver_scores.json")

    fun loadDriverComparisonScores(filesDir: File): List<DriverComparisonScore> {
        val f = driverScoresFile(filesDir)
        if (!f.isFile) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(f.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        DriverComparisonScore(
                            driverLabel = o.optString("driverLabel", "Driver"),
                            isOpenSource = o.optBoolean("isOpenSource", false),
                            avgFps = o.optDouble("avgFps", 0.0).toFloat(),
                            recordedAtMs = o.optLong("recordedAtMs", 0L)
                        )
                    )
                }
            }.sortedByDescending { it.recordedAtMs }
        }.getOrDefault(emptyList())
    }

    fun saveDriverComparisonScore(filesDir: File, score: DriverComparisonScore) {
        val updated = (listOf(score) + loadDriverComparisonScores(filesDir)).take(20)
        val arr = org.json.JSONArray()
        updated.forEach { s ->
            arr.put(
                JSONObject()
                    .put("driverLabel", s.driverLabel)
                    .put("isOpenSource", s.isOpenSource)
                    .put("avgFps", s.avgFps.toDouble())
                    .put("recordedAtMs", s.recordedAtMs)
            )
        }
        RootfsSafeIo.safeWriteFileAtomic(driverScoresFile(filesDir), arr.toString(2))
    }

    // =========================================================================
    // 1. OPEN-SOURCE VULKAN DRIVER .ZIP IMPORTER (ELF64 ARM64 VALIDATED)
    // =========================================================================

    fun customDriversRoot(filesDir: File): File =
        File(filesDir, "custom_gpu_drivers").apply { mkdirs() }

    /**
     * Imports a community Adrenotools-style Vulkan driver `.zip` (`meta.json` + ARM64 `.so`)
     * into `filesDir/custom_gpu_drivers/<driverId>/` — strictly rejecting `../` traversal and
     * validating ELF64 AArch64 (`e_machine == 183`) WITHOUT touching `app/src/main/jniLibs/`.
     */
    fun importDriverZip(filesDir: File, zipStream: InputStream, fallbackId: String): Result<InstalledGpuDriver> =
        runCatching {
            val safeFallback = fallbackId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "custom_drv" }
            val stageDir = File(customDriversRoot(filesDir), ".stage_${System.currentTimeMillis()}").apply { mkdirs() }
            try {
                val normStage = stageDir.toPath().toAbsolutePath().normalize()
                var metaJsonText: String? = null
                val soFiles = mutableListOf<File>()

                ZipInputStream(zipStream).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val rawName = entry.name.replace('\\', '/').trimStart('/')
                        if (rawName.split('/').any { it == ".." }) {
                            throw SecurityException("Rejected unsafe path traversal entry in driver zip: ${entry.name}")
                        }
                        if (entry.isDirectory || rawName.isBlank()) {
                            zis.closeEntry()
                            continue
                        }
                        val outFile = File(stageDir, rawName)
                        if (!outFile.toPath().toAbsolutePath().normalize().startsWith(normStage)) {
                            throw SecurityException("Driver zip entry escaped staging dir: ${entry.name}")
                        }
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                        if (outFile.name.equals("meta.json", ignoreCase = true)) {
                            metaJsonText = outFile.readText(Charsets.UTF_8)
                        } else if (outFile.name.endsWith(".so", ignoreCase = true)) {
                            soFiles += outFile
                        }
                        zis.closeEntry()
                    }
                }

                require(soFiles.isNotEmpty()) { "Driver package contains no .so ICD library." }
                val meta = metaJsonText?.let { runCatching { JSONObject(it) }.getOrNull() }
                val libName = meta?.optString("libraryName")?.ifBlank { null } ?: soFiles.first().name
                val mainSo = soFiles.firstOrNull { it.name == libName } ?: soFiles.first()

                require(isElf64Arm64Binary(mainSo)) {
                    "Driver library '${mainSo.name}' is not a valid ELF64 ARM64 (EM_AARCH64) binary."
                }

                val name = meta?.optString("name")?.ifBlank { null } ?: safeFallback
                val version = meta?.optString("driverVersion")?.ifBlank { null } ?: "custom"
                val driverId = name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_").take(36).ifBlank { safeFallback }
                val family = detectDriverFamily("$name $libName")
                val destDir = File(customDriversRoot(filesDir), driverId)
                RootfsSafeIo.deleteDirectoryNoFollow(destDir)
                if (!stageDir.renameTo(destDir)) {
                    RootfsSafeIo.copyDirectoryPreservingSymlinksNoFollow(stageDir, destDir)
                }

                // Write normalized ICD manifest JSON
                val icdJson = JSONObject()
                    .put("file_format_version", "1.0.0")
                    .put(
                        "ICD",
                        JSONObject()
                            .put("library_path", File(destDir, mainSo.relativeTo(stageDir).path).absolutePath)
                            .put("api_version", "1.3.0")
                    )
                RootfsSafeIo.safeWriteFileAtomic(File(destDir, "snap_icd.json"), icdJson.toString(2))

                InstalledGpuDriver(
                    id = driverId,
                    name = name,
                    version = version,
                    family = family,
                    libraryName = mainSo.name,
                    driverDir = destDir,
                    supportsNativeBcn = family != OpenSourceDriverFamily.STOCK_VENDOR
                )
            } finally {
                RootfsSafeIo.deleteDirectoryNoFollow(stageDir)
            }
        }

    fun isElf64Arm64Binary(file: File): Boolean {
        if (!file.isFile || file.length() < 20L) return false
        val hdr = ByteArray(20)
        file.inputStream().use { inp ->
            if (inp.read(hdr) < 20) return false
        }
        val isElf = hdr[0] == 0x7F.toByte() && hdr[1] == 'E'.code.toByte() && hdr[2] == 'L'.code.toByte() && hdr[3] == 'F'.code.toByte()
        val isClass64 = hdr[4].toInt() == 2
        val eMachine = (hdr[18].toInt() and 0xFF) or ((hdr[19].toInt() and 0xFF) shl 8)
        return isElf && isClass64 && eMachine == 183 // EM_AARCH64
    }

    private fun detectDriverFamily(hint: String): OpenSourceDriverFamily {
        val low = hint.lowercase(Locale.ROOT)
        return when {
            low.contains("turnip") || low.contains("freedreno") || low.contains("adreno") -> OpenSourceDriverFamily.MESA_TURNIP
            low.contains("radv") || low.contains("xclipse") || low.contains("rdna") -> OpenSourceDriverFamily.MESA_RADV
            low.contains("panvk") || low.contains("mali") -> OpenSourceDriverFamily.MESA_PANVK
            else -> OpenSourceDriverFamily.MESA_TURNIP
        }
    }

    fun listInstalledDrivers(filesDir: File): List<InstalledGpuDriver> =
        customDriversRoot(filesDir).listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull { dir ->
                val meta = File(dir, "meta.json").takeIf { it.isFile }?.let {
                    runCatching { JSONObject(it.readText(Charsets.UTF_8)) }.getOrNull()
                }
                val so = dir.listFiles().orEmpty().firstOrNull { it.name.endsWith(".so", true) } ?: return@mapNotNull null
                val name = meta?.optString("name")?.ifBlank { null } ?: dir.name
                val family = detectDriverFamily("$name ${so.name}")
                InstalledGpuDriver(
                    id = dir.name,
                    name = name,
                    version = meta?.optString("driverVersion").orEmpty().ifBlank { "custom" },
                    family = family,
                    libraryName = so.name,
                    driverDir = dir,
                    supportsNativeBcn = family != OpenSourceDriverFamily.STOCK_VENDOR
                )
            }
            .sortedBy { it.name.lowercase(Locale.ROOT) }

    // =========================================================================
    // 2. SILICON-AWARE DRIVER ADVISOR & NATIVE BCn AUTO-OPTIMIZER
    // =========================================================================

    fun adviseForGpuRenderer(gpuRendererName: String): SiliconAdvice {
        val low = gpuRendererName.lowercase(Locale.ROOT)
        return when {
            low.contains("adreno") -> SiliconAdvice(
                recommendedFamily = OpenSourceDriverFamily.MESA_TURNIP,
                disableSoftwareBcn = true,
                reason = "Qualcomm Adreno detected — Mesa Turnip unlocks native BCn textures, Vulkan 1.3/1.4 & faster Zink/DXVK.",
                recommendedSpoofGpu = "Adreno (TM) 750"
            )
            low.contains("xclipse") || low.contains("samsung") || low.contains("rdna") -> SiliconAdvice(
                recommendedFamily = OpenSourceDriverFamily.MESA_RADV,
                disableSoftwareBcn = true,
                reason = "Samsung Exynos Xclipse RDNA detected — Mesa RADV bypasses stock driver stalls with native BCn.",
                recommendedSpoofGpu = "AMD Radeon Xclipse 940"
            )
            low.contains("mali") || low.contains("immortalis") -> SiliconAdvice(
                recommendedFamily = OpenSourceDriverFamily.MESA_PANVK,
                disableSoftwareBcn = true,
                reason = "ARM Mali/Immortalis detected — Mesa PanVK improves Vulkan shader compilation over stock blobs.",
                recommendedSpoofGpu = "Mali-G720"
            )
            else -> SiliconAdvice(
                recommendedFamily = OpenSourceDriverFamily.STOCK_VENDOR,
                disableSoftwareBcn = false,
                reason = "Unknown GPU vendor — using stock system Vulkan driver with software BCn fallback.",
                recommendedSpoofGpu = "Auto"
            )
        }
    }

    fun buildVulkanBypassEnv(
        driver: InstalledGpuDriver?,
        nativeBcnEnabled: Boolean
    ): Map<String, String> = buildMap {
        if (driver != null && driver.family != OpenSourceDriverFamily.STOCK_VENDOR) {
            val icd = File(driver.driverDir, "snap_icd.json")
            if (icd.isFile) {
                put("VK_ICD_FILENAMES", icd.absolutePath)
                put("VK_DRIVER_FILES", icd.absolutePath)
            }
            if (driver.family == OpenSourceDriverFamily.MESA_TURNIP) {
                put("TU_DEBUG", "noconform")
            }
        }
        // Automatically disable software BCn texture emulation when driver handles BCn natively
        put("VKD3D_CONFIG", if (nativeBcnEnabled) "no_upload_hvv" else "dxr11")
        put("DXVK_STATE_CACHE", "1")
        put("MESA_GL_VERSION_OVERRIDE", "4.6")
        if (nativeBcnEnabled) {
            put("SNAPVM_NATIVE_BCN", "1")
            put("SNAPVM_SW_BCN_EMULATION", "0")
        } else {
            put("SNAPVM_NATIVE_BCN", "0")
            put("SNAPVM_SW_BCN_EMULATION", "1")
        }
    }

    // =========================================================================
    // 3. DUAL TRANSLATOR & DYNAREC STUDIO (FEXCore + Box64) + WINCOMPONENTS
    // =========================================================================

    enum class TranslatorBackend(val label: String) {
        FEXCORE_ARM64EC("ARM64EC (FEXCore)"),
        BOX64_X86_64("x86_64 (Box64)")
    }

    enum class TranslatorPreset(
        val label: String,
        val strongMem: Int,
        val bigBlock: Int,
        val safeFlags: Int,
        val fastNan: Boolean,
        val fastRound: Boolean,
        val diskCache: Boolean,
        val tsoEnabled: Boolean
    ) {
        MAX_FPS("Max FPS", 0, 3, 0, true, true, true, false),
        MODDED_STABILITY("Modded Stability", 1, 2, 1, false, false, true, true),
        ANTI_CRASH_SAFE("Anti-Crash Safe", 2, 0, 2, false, false, false, true),
        BATTERY_COOL("Battery Cool", 1, 1, 1, true, true, true, false)
    }

    data class WinComponentsMatrix(
        val cncDdraw: Boolean = false,
        val xaudioNative: Boolean = false,
        val wmfMode: String = "builtin", // "builtin" or "native"
        val openglZink: Boolean = true,
        val alsaConfigFix: Boolean = true,
        val wineBrowserBridge: Boolean = true
    ) {
        fun toDllOverridesString(): String = buildList {
            if (cncDdraw) add("ddraw=n,b")
            if (xaudioNative) {
                add("xaudio2_7=n,b")
                add("xaudio2_8=n,b")
                add("xaudio2_9=n,b")
            }
            add(if (wmfMode == "native") "mfplat=n,b;winegstreamer=b" else "mfplat=b;winegstreamer=d")
        }.joinToString(";")
    }

    /**
     * Removes stale `FEXServer` socket files from [tmpDir] so ARM64EC restarts never hang.
     */
    fun cleanupStaleFexSockets(tmpDir: File): Int {
        if (!tmpDir.isDirectory) return 0
        var removed = 0
        tmpDir.listFiles().orEmpty().forEach { f ->
            val low = f.name.lowercase(Locale.ROOT)
            if ((low.contains("fexserver") || low.endsWith(".fex.sock")) && f.delete()) {
                removed++
            }
        }
        return removed
    }

    fun buildTranslatorEnv(backend: TranslatorBackend, preset: TranslatorPreset): Map<String, String> =
        when (backend) {
            TranslatorBackend.BOX64_X86_64 -> mapOf(
                "BOX64_DYNAREC_STRONGMEM" to preset.strongMem.toString(),
                "BOX64_DYNAREC_BIGBLOCK" to preset.bigBlock.toString(),
                "BOX64_DYNAREC_SAFEFLAGS" to preset.safeFlags.toString(),
                "BOX64_DYNAREC_FASTNAN" to if (preset.fastNan) "1" else "0",
                "BOX64_DYNAREC_FASTROUND" to if (preset.fastRound) "1" else "0"
            )
            TranslatorBackend.FEXCORE_ARM64EC -> mapOf(
                "FEX_TSOENABLED" to if (preset.tsoEnabled) "1" else "0",
                "FEX_MULTIBLOCK" to if (preset.bigBlock >= 2) "1" else "0",
                "FEX_X87REDUCEDPRECISION" to if (preset.fastRound) "1" else "0",
                "FEX_ENABLECODE_CACHE" to if (preset.diskCache) "1" else "0"
            )
        }

    // =========================================================================
    // 4. `.snaprecipe.json` PER-APP / PER-GAME OVERRIDE HUB
    // =========================================================================

    data class SnapRecipe(
        val id: String,
        val title: String,
        val resolutionWidth: Int = 1280,
        val resolutionHeight: Int = 720,
        val gpuDriverId: String = "auto",
        val nativeBcn: Boolean = true,
        val dxWrapper: String = "DXVK",
        val translatorBackend: TranslatorBackend = TranslatorBackend.FEXCORE_ARM64EC,
        val translatorPreset: TranslatorPreset = TranslatorPreset.MAX_FPS,
        val winComponents: WinComponentsMatrix = WinComponentsMatrix(),
        val fpsCap: Int = 60,
        val upscalerMode: SnapInputAndDisplayShaderEngine.UpscalerMode = SnapInputAndDisplayShaderEngine.UpscalerMode.CAS_SHARP,
        val cpuAffinityTier: String = "balanced",
        val gyroEnabled: Boolean = false,
        val envVars: Map<String, String> = emptyMap()
    ) {
        fun toJsonString(): String {
            val envObj = JSONObject()
            envVars.forEach { (k, v) -> envObj.put(k, v) }
            val wcObj = JSONObject()
                .put("cncDdraw", winComponents.cncDdraw)
                .put("xaudioNative", winComponents.xaudioNative)
                .put("wmfMode", winComponents.wmfMode)
                .put("openglZink", winComponents.openglZink)
                .put("alsaConfigFix", winComponents.alsaConfigFix)
                .put("wineBrowserBridge", winComponents.wineBrowserBridge)
            return JSONObject()
                .put("schema", "snaprecipe.v1")
                .put("id", id)
                .put("title", title)
                .put("resolutionWidth", resolutionWidth)
                .put("resolutionHeight", resolutionHeight)
                .put("gpuDriverId", gpuDriverId)
                .put("nativeBcn", nativeBcn)
                .put("dxWrapper", dxWrapper)
                .put("translatorBackend", translatorBackend.name)
                .put("translatorPreset", translatorPreset.name)
                .put("winComponents", wcObj)
                .put("fpsCap", fpsCap)
                .put("upscalerMode", upscalerMode.name)
                .put("cpuAffinityTier", cpuAffinityTier)
                .put("gyroEnabled", gyroEnabled)
                .put("envVars", envObj)
                .toString(2)
        }

        companion object {
            fun fromJsonString(jsonText: String): SnapRecipe {
                val o = JSONObject(jsonText)
                val wc = o.optJSONObject("winComponents")
                val envObj = o.optJSONObject("envVars")
                val envMap = linkedMapOf<String, String>()
                if (envObj != null) {
                    envObj.keys().forEach { k -> envMap[k] = envObj.optString(k) }
                }
                return SnapRecipe(
                    id = o.optString("id", "recipe_default"),
                    title = o.optString("title", "Untitled Recipe"),
                    resolutionWidth = o.optInt("resolutionWidth", 1280).coerceIn(640, 3840),
                    resolutionHeight = o.optInt("resolutionHeight", 720).coerceIn(480, 2160),
                    gpuDriverId = o.optString("gpuDriverId", "auto"),
                    nativeBcn = o.optBoolean("nativeBcn", true),
                    dxWrapper = o.optString("dxWrapper", "DXVK"),
                    translatorBackend = TranslatorBackend.entries.firstOrNull {
                        it.name == o.optString("translatorBackend")
                    } ?: TranslatorBackend.FEXCORE_ARM64EC,
                    translatorPreset = TranslatorPreset.entries.firstOrNull {
                        it.name == o.optString("translatorPreset")
                    } ?: TranslatorPreset.MAX_FPS,
                    winComponents = WinComponentsMatrix(
                        cncDdraw = wc?.optBoolean("cncDdraw", false) ?: false,
                        xaudioNative = wc?.optBoolean("xaudioNative", false) ?: false,
                        wmfMode = wc?.optString("wmfMode", "builtin") ?: "builtin",
                        openglZink = wc?.optBoolean("openglZink", true) ?: true,
                        alsaConfigFix = wc?.optBoolean("alsaConfigFix", true) ?: true,
                        wineBrowserBridge = wc?.optBoolean("wineBrowserBridge", true) ?: true
                    ),
                    fpsCap = o.optInt("fpsCap", 60),
                    upscalerMode = SnapInputAndDisplayShaderEngine.UpscalerMode.entries.firstOrNull {
                        it.name == o.optString("upscalerMode")
                    } ?: SnapInputAndDisplayShaderEngine.UpscalerMode.CAS_SHARP,
                    cpuAffinityTier = o.optString("cpuAffinityTier", "balanced"),
                    gyroEnabled = o.optBoolean("gyroEnabled", false),
                    envVars = envMap
                )
            }
        }
    }
}
