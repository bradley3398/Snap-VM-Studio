package com.ruralerides.snapvm.core.gpu

import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Silicon-Aware Vulkan / Mesa Turnip Driver Manager (`GpuDriverManager`).
 *
 * Features:
 * 1. Runtime GPU architecture detection (Vulkan physical device properties + `ro.hardware.vulkan`
 *    + KGSL sysfs) classifying Adreno 6xx, Adreno 7xx (710/720/740/750), Adreno 8xx
 *    (A825/A829/A830/A840), Mali, and Xclipse GPUs.
 * 2. Three strictly isolated `.zip` driver package slots:
 *    - [DriverSlot.ADRENOTOOLS_X11_WSI]: Android X11 surface presentation
 *    - [DriverSlot.BIONIC_WAYLAND_KGSL]: Zero-copy Wayland Wine containers
 *    - [DriverSlot.GLIBC_LINUX_ICD]: glibc Linux runtime (`libvulkan_freedreno.so` + ICD JSON)
 * 3. Automatic **Zink / Vortek** fallback for non-Adreno GPUs.
 * 4. Silicon Quirk Auto-Mitigation Matrix (hardware BCn decode, A7xx `tu_enable_ssbo_emulation`,
 *    A8xx/A710/A720 `TU_DEBUG`, Samsung One UI `FD_DEV_FEATURES=enable_tp_ubwc_flag_hint=1`,
 *    and expanded persistent `MESA_SHADER_CACHE_MAX_SIZE`).
 */
class GpuDriverManager(
    private val filesDir: File
) {
    companion object {
        private const val SSBO_128_MIB_BYTES = 134_217_728L
        private val ELF_MAGIC = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())
    }

    enum class GpuArchitecture(val displayName: String, val supportsTurnip: Boolean) {
        ADRENO_6XX("Qualcomm Adreno 6xx", true),
        ADRENO_7XX("Qualcomm Adreno 7xx", true),
        ADRENO_8XX("Qualcomm Adreno 8xx", true),
        MALI("ARM Mali / Immortalis", false),
        XCLIPSE("Samsung Xclipse (RDNA)", false),
        POWERVR("Imagination PowerVR", false),
        MALEOON("Huawei Maleoon", false),
        INTEL_AMD("Intel / AMD Graphics", false),
        TEGRA("NVIDIA Tegra", false),
        OTHER("Other / Generic Vulkan", false)
    }

    enum class DriverSlot(
        val dirName: String,
        val displayName: String,
        val description: String
    ) {
        ADRENOTOOLS_X11_WSI(
            dirName = "adrenotools_x11_wsi",
            displayName = "Slot 1 • AdrenoTools / X11 WSI",
            description = "Android surface presentation driver ZIP (meta.json + libvulkan_freedreno.so)"
        ),
        BIONIC_WAYLAND_KGSL(
            dirName = "bionic_wayland_kgsl",
            displayName = "Slot 2 • Bionic Wayland KGSL",
            description = "Zero-copy Wayland Wine container Turnip KGSL ZIP"
        ),
        GLIBC_LINUX_ICD(
            dirName = "glibc_linux_icd",
            displayName = "Slot 3 • glibc Linux Runtime ICD",
            description = "Linux container glibc libvulkan_freedreno.so + Vulkan ICD JSON manifest"
        )
    }

    enum class NonAdrenoFallbackMode(val id: String, val label: String) {
        VORTEK("vortek", "Vortek Host Vulkan Passthrough"),
        VENUS("venus", "VirtIO-GPU Venus Vulkan Passthrough"),
        ZINK("zink", "Mesa Zink (OpenGL-over-Vulkan)"),
        VIRGL("virgl", "VirGL Host GLES Sidecar")
    }

    enum class TargetRuntime {
        WINE_WAYLAND,
        WINE_X11,
        LINUX_GLIBC,
        QEMU_VENUS
    }

    data class HostVulkanPassthroughPlan(
        val architecture: GpuArchitecture,
        val activeBackendId: String,
        val displayLabel: String,
        val usesHostVulkanPassthrough: Boolean,
        val usesVenus3d: Boolean,
        val usesVirglFallback: Boolean,
        val recommendedQemuGpuMode: String,
        val reason: String,
        val env: Map<String, String>
    )

    data class GpuHardwareInfo(
        val deviceName: String = "Unknown GPU",
        val vendorId: Int = 0,
        val deviceId: Int = 0,
        val vulkanApiVersion: String = "Unknown",
        val roHardwareVulkan: String = "",
        val maxStorageBufferRangeBytes: Long = 0L,
        val architecture: String = GpuArchitecture.OTHER.name,
        val adrenoModelNumber: Int = 0,
        val supportsHardwareBufferExt: Boolean = false,
        val supportsGraphicsPipelineLibrary: Boolean = false,
        val isSamsungOneUi: Boolean = false,
        val probedViaNativeVulkan: Boolean = false,
        val vortekReady: Boolean = false,
        val venusReady: Boolean = false,
        val supportsExternalMemoryFd: Boolean = false,
        val supportsExternalSemaphoreFd: Boolean = false,
        val supportsTimelineSemaphore: Boolean = false
    ) {
        fun archEnum(): GpuArchitecture =
            runCatching { GpuArchitecture.valueOf(architecture) }.getOrDefault(GpuArchitecture.OTHER)
    }

    data class InstalledSlotPackage(
        val slot: String,
        val packageName: String,
        val version: String,
        val libraryFileName: String,
        val libraryAbsolutePath: String,
        val icdJsonAbsolutePath: String? = null,
        val sha256: String,
        val totalBytes: Long,
        val installedAtEpochMs: Long
    )

    data class GpuQuirkProfile(
        val disableSoftwareBcnEmulation: Boolean = true,
        val tuEnableSsboEmulation: Boolean = false,
        val tuDebugSysmem: Boolean = false,
        val tuDebugGmem: Boolean = false,
        val tuDebugDeckEmu: Boolean = false,
        val enableOneUiUbwcHint: Boolean = false,
        val mesaShaderCacheMaxSize: String = "4G",
        val nonAdrenoFallback: String = NonAdrenoFallbackMode.VORTEK.name
    ) {
        fun fallbackEnum(): NonAdrenoFallbackMode =
            runCatching { NonAdrenoFallbackMode.valueOf(nonAdrenoFallback) }
                .getOrDefault(NonAdrenoFallbackMode.VORTEK)
    }

    data class GpuManagerState(
        val hardware: GpuHardwareInfo = GpuHardwareInfo(),
        val slots: Map<DriverSlot, InstalledSlotPackage?> = DriverSlot.entries.associateWith { null },
        val quirks: GpuQuirkProfile = GpuQuirkProfile(),
        val shaderCacheDirPath: String = "",
        val lastStatusMessage: String? = null
    )

    data class SlotImportResult(
        val success: Boolean,
        val installed: InstalledSlotPackage? = null,
        val error: String? = null
    )

    private val rootDir: File = File(filesDir, "gpu_drivers")
    private val slotsRootDir: File = File(rootDir, "slots")
    private val shaderCacheDir: File = File(filesDir, "mesa_shader_cache")
    private val quirksConfigFile: File = File(rootDir, "quirk_profile.json")
    private val configLock = Any()

    private val _state = MutableStateFlow(
        GpuManagerState(shaderCacheDirPath = shaderCacheDir.absolutePath)
    )
    val state: StateFlow<GpuManagerState> = _state.asStateFlow()

    init {
        rootDir.mkdirs()
        slotsRootDir.mkdirs()
        shaderCacheDir.mkdirs()
        refreshAll()
    }

    fun refreshAll(): GpuManagerState {
        val hw = probeHardware()
        val loadedSlots = DriverSlot.entries.associateWith { readInstalledSlot(it) }
        val loadedQuirks = loadOrAutoComputeQuirks(hw)
        val next = GpuManagerState(
            hardware = hw,
            slots = loadedSlots,
            quirks = loadedQuirks,
            shaderCacheDirPath = shaderCacheDir.absolutePath
        )
        _state.value = next
        return next
    }

    fun probeHardware(): GpuHardwareInfo {
        val rawVulkan = GpuVulkanJniProbe.probeRawJsonOrNull()
        val roVulkan = readSystemProperty("ro.hardware.vulkan")
        val kgslModel = readFirstExistingText(
            "/sys/class/kgsl/kgsl-3d0/gpu_model",
            "/sys/devices/platform/soc/3d00000.qcom,kgsl-3d0/kgsl/kgsl-3d0/gpu_model"
        )
        val manufacturer = runCatching { Build.MANUFACTURER.orEmpty() }.getOrDefault("")
        val isSamsung = manufacturer.equals("samsung", ignoreCase = true) ||
            readSystemProperty("ro.build.version.oneui").isNotEmpty()

        var deviceName = kgslModel.ifBlank { roVulkan.ifBlank { "Unknown Vulkan GPU" } }
        var vendorId = 0
        var deviceId = 0
        var apiVersion = "Unknown"
        var maxSsbo = 0L
        var hasAhb = false
        var hasGpl = false
        var hasExtMemFd = false
        var hasExtSemFd = false
        var hasTimelineSem = false
        var vortekReady = false
        var venusReady = false
        var nativeOk = false

        if (!rawVulkan.isNullOrBlank()) {
            runCatching {
                val obj = JSONObject(rawVulkan)
                if (obj.optBoolean("available", false)) {
                    nativeOk = true
                    deviceName = obj.optString("deviceName", deviceName).ifBlank { deviceName }
                    vendorId = obj.optInt("vendorId", 0)
                    deviceId = obj.optInt("deviceId", 0)
                    apiVersion = obj.optString("apiVersion", "1.1.0")
                    maxSsbo = obj.optLong("maxStorageBufferRange", 0L)
                    vortekReady = obj.optBoolean("vortekReady", false)
                    venusReady = obj.optBoolean("venusReady", false)
                    val exts = obj.optJSONArray("extensions")
                    if (exts != null) {
                        for (i in 0 until exts.length()) {
                            when (exts.optString(i)) {
                                "VK_ANDROID_external_memory_android_hardware_buffer" -> hasAhb = true
                                "VK_EXT_graphics_pipeline_library" -> hasGpl = true
                                "VK_KHR_external_memory_fd" -> hasExtMemFd = true
                                "VK_KHR_external_semaphore_fd" -> hasExtSemFd = true
                                "VK_KHR_timeline_semaphore" -> hasTimelineSem = true
                            }
                        }
                    }
                    if (!vortekReady) {
                        vortekReady = isVulkanAtLeast(apiVersion, 1, 1) && (hasAhb || hasExtMemFd)
                    }
                    if (!venusReady) {
                        venusReady = isVulkanAtLeast(apiVersion, 1, 2) && hasExtMemFd && (hasExtSemFd || hasTimelineSem)
                    }
                }
            }
        }

        val (arch, adrenoModel) = classifyGpuArchitecture(deviceName, roVulkan, vendorId)
        return GpuHardwareInfo(
            deviceName = deviceName,
            vendorId = vendorId,
            deviceId = deviceId,
            vulkanApiVersion = apiVersion,
            roHardwareVulkan = roVulkan,
            maxStorageBufferRangeBytes = maxSsbo,
            architecture = arch.name,
            adrenoModelNumber = adrenoModel,
            supportsHardwareBufferExt = hasAhb,
            supportsGraphicsPipelineLibrary = hasGpl,
            isSamsungOneUi = isSamsung,
            probedViaNativeVulkan = nativeOk,
            vortekReady = vortekReady,
            venusReady = venusReady,
            supportsExternalMemoryFd = hasExtMemFd,
            supportsExternalSemaphoreFd = hasExtSemFd,
            supportsTimelineSemaphore = hasTimelineSem
        )
    }

    private fun isVulkanAtLeast(apiVersion: String, reqMajor: Int, reqMinor: Int): Boolean {
        val parts = apiVersion.split('.')
        val major = parts.getOrNull(0)?.toIntOrNull() ?: return false
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return major > reqMajor || (major == reqMajor && minor >= reqMinor)
    }

    /**
     * Classifies Adreno 6xx, 7xx (710/720/740/750), 8xx (A825/A829/A830/A840), Mali, and Xclipse.
     */
    fun classifyGpuArchitecture(
        deviceName: String,
        roHardwareVulkan: String = "",
        vendorId: Int = 0
    ): Pair<GpuArchitecture, Int> {
        val combined = "$deviceName $roHardwareVulkan".lowercase(Locale.US)
        if (combined.contains("xclipse") || vendorId == 0x1002 && combined.contains("xclipse")) {
            return GpuArchitecture.XCLIPSE to 0
        }
        if (combined.contains("powervr") || combined.contains("rogue") ||
            combined.contains("pvr") || combined.contains("img") && combined.contains("bxs") ||
            vendorId == 0x1010
        ) {
            return GpuArchitecture.POWERVR to 0
        }
        if (combined.contains("maleoon")) {
            return GpuArchitecture.MALEOON to 0
        }
        if (combined.contains("tegra") || combined.contains("nvidia") || vendorId == 0x10DE) {
            return GpuArchitecture.TEGRA to 0
        }
        if (combined.contains("intel") || combined.contains("amd") || combined.contains("radeon") ||
            vendorId == 0x8086 || vendorId == 0x1002
        ) {
            return GpuArchitecture.INTEL_AMD to 0
        }
        if (combined.contains("mali") || combined.contains("immortalis") || vendorId == 0x13B5) {
            return GpuArchitecture.MALI to 0
        }

        val adrenoMatch = Regex("""(?:adreno[^0-9]*|\ba)([678]\d{2})\b""").find(combined)
        if (adrenoMatch != null) {
            val model = adrenoMatch.groupValues[1].toIntOrNull() ?: 0
            return when (model / 100) {
                6 -> GpuArchitecture.ADRENO_6XX to model
                7 -> GpuArchitecture.ADRENO_7XX to model
                8 -> GpuArchitecture.ADRENO_8XX to model
                else -> GpuArchitecture.OTHER to model
            }
        }
        if (combined.contains("adreno") || combined.contains("freedreno") || vendorId == 0x5143) {
            return GpuArchitecture.ADRENO_7XX to 740
        }
        return GpuArchitecture.OTHER to 0
    }

    /**
     * Computes optimal Silicon Quirk Auto-Mitigation Matrix defaults for the probed GPU.
     */
    fun computeRecommendedQuirks(hw: GpuHardwareInfo): GpuQuirkProfile {
        val arch = hw.archEnum()
        val isAdreno = arch.supportsTurnip
        val isA7xx128MbLimit = arch == GpuArchitecture.ADRENO_7XX &&
            (hw.maxStorageBufferRangeBytes in 1L..SSBO_128_MIB_BYTES ||
                hw.adrenoModelNumber in setOf(710, 720, 730, 735, 740, 750))
        val isA710Or720 = hw.adrenoModelNumber == 710 || hw.adrenoModelNumber == 720
        val isA8xx = arch == GpuArchitecture.ADRENO_8XX

        val nonAdrenoMode = when (arch) {
            GpuArchitecture.XCLIPSE -> NonAdrenoFallbackMode.ZINK
            GpuArchitecture.POWERVR -> when {
                hw.venusReady -> NonAdrenoFallbackMode.VENUS
                hw.vortekReady -> NonAdrenoFallbackMode.VORTEK
                else -> NonAdrenoFallbackMode.VIRGL
            }
            GpuArchitecture.MALI, GpuArchitecture.MALEOON -> when {
                hw.venusReady -> NonAdrenoFallbackMode.VENUS
                hw.vortekReady -> NonAdrenoFallbackMode.VORTEK
                else -> NonAdrenoFallbackMode.VORTEK
            }
            GpuArchitecture.INTEL_AMD -> if (hw.venusReady) NonAdrenoFallbackMode.VENUS else NonAdrenoFallbackMode.ZINK
            GpuArchitecture.TEGRA -> NonAdrenoFallbackMode.VORTEK
            else -> if (hw.vortekReady) NonAdrenoFallbackMode.VORTEK else NonAdrenoFallbackMode.VIRGL
        }

        return GpuQuirkProfile(
            // Modern Turnip on Adreno decodes BCn in hardware — disable redundant software emulation
            disableSoftwareBcnEmulation = isAdreno,
            // Adreno 7xx 128 MiB storage-buffer limit mitigation
            tuEnableSsboEmulation = isA7xx128MbLimit,
            // Adreno 8xx (A825/A829/A830/A840) and A710/A720 sysmem stability preset
            tuDebugSysmem = isA8xx || isA710Or720,
            tuDebugGmem = false,
            tuDebugDeckEmu = false,
            // Samsung One UI UBWC flicker mitigation
            enableOneUiUbwcHint = hw.isSamsungOneUi && isAdreno,
            mesaShaderCacheMaxSize = "4G",
            nonAdrenoFallback = nonAdrenoMode.name
        )
    }

    /**
     * Builds a concrete, hardware-verified Host Vulkan Passthrough plan (Turnip / Vortek / Venus /
     * Zink / VirGL) across every phone and tablet GPU family.
     */
    fun buildHostVulkanPassthroughPlan(
        hw: GpuHardwareInfo,
        quirks: GpuQuirkProfile = computeRecommendedQuirks(hw),
        virglBundled: Boolean = true,
        target: TargetRuntime = TargetRuntime.LINUX_GLIBC
    ): HostVulkanPassthroughPlan {
        val arch = hw.archEnum()
        val env = buildRuntimeEnvironment(
            target = target,
            hardwareOverride = hw,
            quirksOverride = quirks
        )
        return when {
            arch.supportsTurnip -> HostVulkanPassthroughPlan(
                architecture = arch,
                activeBackendId = if (target == TargetRuntime.QEMU_VENUS) "venus_turnip" else "turnip",
                displayLabel = if (target == TargetRuntime.QEMU_VENUS) "Turnip + Venus Vulkan 3D" else "Mesa Turnip + Zink",
                usesHostVulkanPassthrough = true,
                usesVenus3d = (target == TargetRuntime.QEMU_VENUS || hw.venusReady),
                usesVirglFallback = false,
                recommendedQemuGpuMode = if (hw.venusReady) "VULKAN_VENUS" else "VIRGL_OPENGL_ES",
                reason = "${arch.displayName} supports direct Turnip KGSL Vulkan (BCn HW=${quirks.disableSoftwareBcnEmulation}).",
                env = env
            )
            quirks.fallbackEnum() == NonAdrenoFallbackMode.VENUS && (hw.venusReady || target == TargetRuntime.QEMU_VENUS) -> HostVulkanPassthroughPlan(
                architecture = arch,
                activeBackendId = "venus",
                displayLabel = "Host Vulkan Venus (${arch.displayName})",
                usesHostVulkanPassthrough = true,
                usesVenus3d = true,
                usesVirglFallback = false,
                recommendedQemuGpuMode = "VULKAN_VENUS",
                reason = "Host Vulkan supports external memory/sync extensions for Venus 3D passthrough on ${hw.deviceName}.",
                env = env
            )
            quirks.fallbackEnum() == NonAdrenoFallbackMode.ZINK -> HostVulkanPassthroughPlan(
                architecture = arch,
                activeBackendId = "zink",
                displayLabel = "System Vulkan + Zink (${arch.displayName})",
                usesHostVulkanPassthrough = true,
                usesVenus3d = hw.venusReady,
                usesVirglFallback = false,
                recommendedQemuGpuMode = if (hw.venusReady) "VULKAN_VENUS" else "VIRGL_OPENGL_ES",
                reason = "${arch.displayName} pairs cleanly with system Vulkan + Mesa Zink lazy descriptors.",
                env = env
            )
            quirks.fallbackEnum() == NonAdrenoFallbackMode.VORTEK && (hw.vortekReady || !hw.probedViaNativeVulkan || !virglBundled) -> HostVulkanPassthroughPlan(
                architecture = arch,
                activeBackendId = "vortek",
                displayLabel = "Vortek Host Vulkan (${arch.displayName})",
                usesHostVulkanPassthrough = true,
                usesVenus3d = hw.venusReady,
                usesVirglFallback = false,
                recommendedQemuGpuMode = if (hw.venusReady) "VULKAN_VENUS" else "VIRGL_OPENGL_ES",
                reason = "Forwards host Android libvulkan.so (${hw.vulkanApiVersion}) directly to guest on ${hw.deviceName}.",
                env = env
            )
            virglBundled -> HostVulkanPassthroughPlan(
                architecture = arch,
                activeBackendId = "virgl",
                displayLabel = "VirGL Host GLES (${arch.displayName})",
                usesHostVulkanPassthrough = false,
                usesVenus3d = false,
                usesVirglFallback = true,
                recommendedQemuGpuMode = "VIRGL_OPENGL_ES",
                reason = "${hw.deviceName} lacks full Vulkan passthrough extensions — using bundled VirGL OpenGL ES sidecar.",
                env = env
            )
            else -> HostVulkanPassthroughPlan(
                architecture = arch,
                activeBackendId = "llvmpipe",
                displayLabel = "LLVMpipe Software (Safe Mode)",
                usesHostVulkanPassthrough = false,
                usesVenus3d = false,
                usesVirglFallback = false,
                recommendedQemuGpuMode = "VIRTIO_2D",
                reason = "No host Vulkan passthrough or VirGL binary detected for ${hw.deviceName}.",
                env = env
            )
        }
    }

    fun updateQuirks(updated: GpuQuirkProfile) {
        // Enforce mutual exclusion: sysmem and gmem cannot both be active in TU_DEBUG
        val sanitized = if (updated.tuDebugSysmem && updated.tuDebugGmem) {
            updated.copy(tuDebugGmem = false)
        } else {
            updated
        }
        synchronized(configLock) {
            writeTextAtomically(quirksConfigFile, serializeQuirks(sanitized))
        }
        _state.update { it.copy(quirks = sanitized, lastStatusMessage = "Updated GPU quirk matrix") }
    }

    fun resetQuirksToAutoDetected(): GpuQuirkProfile {
        val recommended = computeRecommendedQuirks(_state.value.hardware)
        updateQuirks(recommended)
        return recommended
    }

    fun importDriverZip(
        context: Context,
        slot: DriverSlot,
        uri: Uri,
        displayName: String? = null
    ): SlotImportResult {
        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            ?: return SlotImportResult(false, error = "Unable to open selected ZIP URI")
        return stream.use { importDriverZipStream(slot, it, displayName ?: "driver.zip") }
    }

    fun importDriverZipFile(slot: DriverSlot, zipFile: File): SlotImportResult {
        if (!zipFile.isFile) {
            return SlotImportResult(false, error = "ZIP file does not exist: ${zipFile.absolutePath}")
        }
        return FileInputStream(zipFile).use { importDriverZipStream(slot, it, zipFile.name) }
    }

    /**
     * Extracts and validates an isolated driver `.zip` into its dedicated slot directory.
     * - Zip-slip path traversal protection
     * - ELF header magic verification (`\x7FELF`) on extracted `.so` libraries
     * - Automatic Vulkan ICD JSON manifest generation for [DriverSlot.GLIBC_LINUX_ICD]
     */
    fun importDriverZipStream(
        slot: DriverSlot,
        inputStream: InputStream,
        sourceName: String
    ): SlotImportResult {
        val slotDir = File(slotsRootDir, slot.dirName)
        val stagingDir = File(slotsRootDir, "${slot.dirName}.staging")
        stagingDir.deleteRecursively()
        stagingDir.mkdirs()

        val digest = MessageDigest.getInstance("SHA-256")
        var totalBytes = 0L
        var metaName = sourceName.removeSuffix(".zip")
        var metaVersion = "custom"
        var metaLibraryName: String? = null
        val extractedSoFiles = mutableListOf<File>()
        var extractedIcdJson: File? = null

        val canonicalStaging = stagingDir.canonicalFile

        val extractOutcome = runCatching {
            ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
                val buffer = ByteArray(16384)
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val normalizedEntry = entry.name.replace('\\', '/')
                        if (normalizedEntry.startsWith("/") || normalizedEntry.split('/').any { it == ".." }) {
                            throw SecurityException("Blocked Zip-Slip entry: ${entry.name}")
                        }
                        val outFile = File(stagingDir, normalizedEntry).canonicalFile
                        if (!outFile.path.startsWith(canonicalStaging.path + File.separator)) {
                            throw SecurityException("Blocked Zip-Slip destination escape: ${entry.name}")
                        }
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                fos.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                totalBytes += read
                            }
                        }
                        val lower = outFile.name.lowercase(Locale.US)
                        when {
                            lower == "meta.json" -> {
                                runCatching {
                                    val meta = JSONObject(outFile.readText())
                                    metaName = meta.optString("name", metaName).ifBlank { metaName }
                                    metaVersion = meta.optString("driverVersion", metaVersion).ifBlank { metaVersion }
                                    metaLibraryName = meta.optString("libraryName", "").ifBlank { null }
                                }
                            }
                            lower.endsWith(".so") -> {
                                if (!isValidArm64ElfBinary(outFile)) {
                                    throw IllegalArgumentException(
                                        "Rejected non-ARM64 (expected ELF64 EM_AARCH64) shared library: ${outFile.name}"
                                    )
                                }
                                outFile.setReadable(true, false)
                                outFile.setExecutable(true, false)
                                extractedSoFiles += outFile
                            }
                            lower.endsWith(".json") && lower.contains("icd") -> {
                                extractedIcdJson = outFile
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        if (extractOutcome.isFailure) {
            stagingDir.deleteRecursively()
            return SlotImportResult(false, error = extractOutcome.exceptionOrNull()?.message ?: "ZIP extraction failed")
        }

        val primarySo = selectPrimaryDriverLibrary(extractedSoFiles, metaLibraryName)
        if (primarySo == null) {
            stagingDir.deleteRecursively()
            return SlotImportResult(false, error = "No valid Vulkan .so driver found inside $sourceName")
        }

        // Atomically promote staging into slot directory
        slotDir.deleteRecursively()
        if (!stagingDir.renameTo(slotDir)) {
            stagingDir.copyRecursively(slotDir, overwrite = true)
            stagingDir.deleteRecursively()
        }

        val relSoPath = primarySo.relativeTo(stagingDir).path
        val finalSoFile = File(slotDir, relSoPath)
        finalSoFile.setReadable(true, false)
        finalSoFile.setExecutable(true, false)

        // Ensure glibc Linux slot always has a valid Vulkan ICD JSON manifest pointing to the extracted .so
        val finalIcdFile: File? = if (slot == DriverSlot.GLIBC_LINUX_ICD) {
            val icdTarget = File(slotDir, "freedreno_icd.aarch64.json")
            val icdPayload = """
                {
                  "file_format_version": "1.0.0",
                  "ICD": {
                    "library_path": "${finalSoFile.absolutePath}",
                    "api_version": "1.3.296"
                  }
                }
            """.trimIndent()
            icdTarget.writeText(icdPayload)
            icdTarget.setReadable(true, false)
            icdTarget
        } else {
            extractedIcdJson?.let { File(slotDir, it.relativeTo(stagingDir).path) }
        }

        val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
        val installed = InstalledSlotPackage(
            slot = slot.name,
            packageName = metaName,
            version = metaVersion,
            libraryFileName = finalSoFile.name,
            libraryAbsolutePath = finalSoFile.absolutePath,
            icdJsonAbsolutePath = finalIcdFile?.absolutePath,
            sha256 = shaHex,
            totalBytes = totalBytes,
            installedAtEpochMs = System.currentTimeMillis()
        )
        synchronized(configLock) {
            writeTextAtomically(File(slotDir, "slot_manifest.json"), serializeSlotPackage(installed))
        }

        _state.update { current ->
            val updatedMap = current.slots.toMutableMap().apply { put(slot, installed) }
            current.copy(
                slots = updatedMap,
                lastStatusMessage = "Installed ${installed.packageName} (${installed.version}) into ${slot.displayName}"
            )
        }
        return SlotImportResult(true, installed = installed)
    }

    fun clearDriverSlot(slot: DriverSlot) {
        File(slotsRootDir, slot.dirName).deleteRecursively()
        _state.update { current ->
            val updatedMap = current.slots.toMutableMap().apply { put(slot, null) }
            current.copy(
                slots = updatedMap,
                lastStatusMessage = "Cleared ${slot.displayName}"
            )
        }
    }

    /**
     * Builds runtime environment variables applying the selected driver slot, Zink/Vortek
     * automatic fallback for non-Adreno GPUs, and the Silicon Quirk Auto-Mitigation Matrix.
     */
    fun buildRuntimeEnvironment(
        target: TargetRuntime,
        hardwareOverride: GpuHardwareInfo? = null,
        quirksOverride: GpuQuirkProfile? = null
    ): Map<String, String> {
        val hw = hardwareOverride ?: _state.value.hardware
        val q = quirksOverride ?: _state.value.quirks
        val arch = hw.archEnum()
        val slots = _state.value.slots
        shaderCacheDir.mkdirs()

        val env = linkedMapOf<String, String>()
        env["MESA_SHADER_CACHE_DIR"] = shaderCacheDir.absolutePath
        env["MESA_SHADER_CACHE_MAX_SIZE"] = q.mesaShaderCacheMaxSize.ifBlank { "4G" }
        env["MESA_SHADER_CACHE_DISABLE"] = "false"

        if (!arch.supportsTurnip) {
            // Automatic non-Adreno host Vulkan / GLES acceleration across Mali, Immortalis, Xclipse, PowerVR, Maleoon, Intel/AMD
            env["SNAPVM_GPU_ARCH"] = arch.name
            env["SNAPVM_VORTEK_READY"] = if (hw.vortekReady) "1" else "0"
            env["SNAPVM_VENUS_READY"] = if (hw.venusReady) "1" else "0"
            when (q.fallbackEnum()) {
                NonAdrenoFallbackMode.ZINK -> {
                    env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                    env["GALLIUM_DRIVER"] = "zink"
                    env["ZINK_DESCRIPTORS"] = "lazy"
                    env["ZINK_CONTEXT_THREADED"] = "1"
                    env["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
                    env["SNAPVM_GPU_BACKEND"] = "zink"
                }
                NonAdrenoFallbackMode.VENUS -> {
                    env["SNAPVM_GPU_BACKEND"] = "venus"
                    env["VN_DEBUG"] = "no_abort"
                    env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"
                    env["GALLIUM_DRIVER"] = "zink"
                    env["ZINK_DESCRIPTORS"] = "lazy"
                    env["VORTEK_ENABLE_PASSTHROUGH"] = "1"
                    env["VORTEK_HOST_VULKAN_LIB"] = "libvulkan.so"
                    env["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
                }
                NonAdrenoFallbackMode.VORTEK -> {
                    env["SNAPVM_GPU_BACKEND"] = "vortek"
                    env["VORTEK_ENABLE_PASSTHROUGH"] = "1"
                    env["VORTEK_HOST_VULKAN_LIB"] = "libvulkan.so"
                    env["MESA_VK_WSI_PRESENT_MODE"] = "mailbox"
                    if (arch == GpuArchitecture.MALI || arch == GpuArchitecture.MALEOON) {
                        env["PAN_MESA_DEBUG"] = "nofp16"
                    }
                }
                NonAdrenoFallbackMode.VIRGL -> {
                    env["SNAPVM_GPU_BACKEND"] = "virgl"
                    env["GALLIUM_DRIVER"] = "virpipe"
                    env["VIRGL_GLES"] = "1"
                }
            }
            return env
        }

        // Adreno Turnip active path
        env["SNAPVM_GPU_BACKEND"] = "turnip"
        env["SNAPVM_GPU_ARCH"] = arch.name

        // Automatically disable redundant software BCn texture emulation when Turnip runs on Adreno
        if (q.disableSoftwareBcnEmulation) {
            env["SNAPVM_DISABLE_SW_BCN_EMULATION"] = "1"
            env["DXVK_CONFIG_BCN_SW_EMULATION"] = "0"
        }

        if (q.tuEnableSsboEmulation) {
            env["tu_enable_ssbo_emulation"] = "true"
        }

        val tuDebugParts = buildList {
            // Mutually exclusive: sysmem overrides gmem so contradictory flags are never emitted
            if (q.tuDebugSysmem) {
                add("sysmem")
            } else if (q.tuDebugGmem) {
                add("gmem")
            }
            if (q.tuDebugDeckEmu) add("deck_emu")
        }
        if (tuDebugParts.isNotEmpty()) {
            env["TU_DEBUG"] = tuDebugParts.joinToString(",")
        }

        if (q.enableOneUiUbwcHint) {
            env["FD_DEV_FEATURES"] = "enable_tp_ubwc_flag_hint=1"
        }

        when (target) {
            TargetRuntime.WINE_WAYLAND -> {
                val pkg = slots[DriverSlot.BIONIC_WAYLAND_KGSL] ?: slots[DriverSlot.ADRENOTOOLS_X11_WSI]
                if (pkg != null) {
                    env["SNAPVM_TURNIP_LIB_PATH"] = pkg.libraryAbsolutePath
                    env["SNAPVM_DRIVER_SLOT"] = pkg.slot
                    pkg.icdJsonAbsolutePath?.let { env["VK_ICD_FILENAMES"] = it }
                }
            }
            TargetRuntime.WINE_X11 -> {
                val pkg = slots[DriverSlot.ADRENOTOOLS_X11_WSI]
                if (pkg != null) {
                    env["SNAPVM_TURNIP_LIB_PATH"] = pkg.libraryAbsolutePath
                    env["SNAPVM_DRIVER_SLOT"] = pkg.slot
                }
            }
            TargetRuntime.LINUX_GLIBC -> {
                val pkg = slots[DriverSlot.GLIBC_LINUX_ICD]
                if (pkg != null) {
                    env["SNAPVM_TURNIP_LIB_PATH"] = pkg.libraryAbsolutePath
                    env["SNAPVM_DRIVER_SLOT"] = pkg.slot
                    pkg.icdJsonAbsolutePath?.let {
                        env["VK_ICD_FILENAMES"] = it
                        env["VK_DRIVER_FILES"] = it
                    }
                }
            }
            TargetRuntime.QEMU_VENUS -> {
                val pkg = slots[DriverSlot.BIONIC_WAYLAND_KGSL] ?: slots[DriverSlot.ADRENOTOOLS_X11_WSI]
                if (pkg != null) {
                    env["SNAPVM_TURNIP_LIB_PATH"] = pkg.libraryAbsolutePath
                }
            }
        }
        return env
    }

    private fun readInstalledSlot(slot: DriverSlot): InstalledSlotPackage? {
        val manifestFile = File(File(slotsRootDir, slot.dirName), "slot_manifest.json")
        if (!manifestFile.isFile) return null
        return runCatching {
            val parsed = parseSlotPackage(manifestFile.readText())
            if (File(parsed.libraryAbsolutePath).isFile) parsed else null
        }.getOrNull()
    }

    private fun loadOrAutoComputeQuirks(hw: GpuHardwareInfo): GpuQuirkProfile {
        if (quirksConfigFile.isFile) {
            val loaded = runCatching {
                parseQuirks(quirksConfigFile.readText())
            }.getOrNull()
            if (loaded != null) return loaded
        }
        val auto = computeRecommendedQuirks(hw)
        synchronized(configLock) {
            writeTextAtomically(quirksConfigFile, serializeQuirks(auto))
        }
        return auto
    }

    private fun serializeQuirks(q: GpuQuirkProfile): String = JSONObject().apply {
        put("disableSoftwareBcnEmulation", q.disableSoftwareBcnEmulation)
        put("tuEnableSsboEmulation", q.tuEnableSsboEmulation)
        put("tuDebugSysmem", q.tuDebugSysmem)
        put("tuDebugGmem", q.tuDebugGmem)
        put("tuDebugDeckEmu", q.tuDebugDeckEmu)
        put("enableOneUiUbwcHint", q.enableOneUiUbwcHint)
        put("mesaShaderCacheMaxSize", q.mesaShaderCacheMaxSize)
        put("nonAdrenoFallback", q.nonAdrenoFallback)
    }.toString(2)

    private fun parseQuirks(raw: String): GpuQuirkProfile {
        val o = JSONObject(raw)
        return GpuQuirkProfile(
            disableSoftwareBcnEmulation = o.optBoolean("disableSoftwareBcnEmulation", true),
            tuEnableSsboEmulation = o.optBoolean("tuEnableSsboEmulation", false),
            tuDebugSysmem = o.optBoolean("tuDebugSysmem", false),
            tuDebugGmem = o.optBoolean("tuDebugGmem", false),
            tuDebugDeckEmu = o.optBoolean("tuDebugDeckEmu", false),
            enableOneUiUbwcHint = o.optBoolean("enableOneUiUbwcHint", false),
            mesaShaderCacheMaxSize = o.optString("mesaShaderCacheMaxSize", "4G").ifBlank { "4G" },
            nonAdrenoFallback = o.optString("nonAdrenoFallback", NonAdrenoFallbackMode.VORTEK.name)
        )
    }

    private fun serializeSlotPackage(p: InstalledSlotPackage): String = JSONObject().apply {
        put("slot", p.slot)
        put("packageName", p.packageName)
        put("version", p.version)
        put("libraryFileName", p.libraryFileName)
        put("libraryAbsolutePath", p.libraryAbsolutePath)
        put("icdJsonAbsolutePath", p.icdJsonAbsolutePath ?: JSONObject.NULL)
        put("sha256", p.sha256)
        put("totalBytes", p.totalBytes)
        put("installedAtEpochMs", p.installedAtEpochMs)
    }.toString(2)

    private fun parseSlotPackage(raw: String): InstalledSlotPackage {
        val o = JSONObject(raw)
        val icd = if (o.isNull("icdJsonAbsolutePath")) null else o.optString("icdJsonAbsolutePath").ifBlank { null }
        return InstalledSlotPackage(
            slot = o.getString("slot"),
            packageName = o.optString("packageName", "Turnip"),
            version = o.optString("version", "custom"),
            libraryFileName = o.getString("libraryFileName"),
            libraryAbsolutePath = o.getString("libraryAbsolutePath"),
            icdJsonAbsolutePath = icd,
            sha256 = o.optString("sha256", ""),
            totalBytes = o.optLong("totalBytes", 0L),
            installedAtEpochMs = o.optLong("installedAtEpochMs", 0L)
        )
    }

    private fun selectPrimaryDriverLibrary(files: List<File>, metaLibraryName: String?): File? {
        if (files.isEmpty()) return null
        if (!metaLibraryName.isNullOrBlank()) {
            files.firstOrNull { it.name.equals(metaLibraryName, ignoreCase = true) }?.let { return it }
        }
        return files.firstOrNull { it.name.contains("vulkan", ignoreCase = true) }
            ?: files.firstOrNull { it.name.contains("freedreno", ignoreCase = true) }
            ?: files.firstOrNull { it.name.contains("turnip", ignoreCase = true) }
            ?: files.first()
    }

    /**
     * Strictly verifies 64-bit little-endian ARM64 ELF header (`\x7FELF`, `EI_CLASS=2`,
     * `EI_DATA=1`, `e_machine=0x00B7 / EM_AARCH64`) so x86_64 or 32-bit ARM `.so` payloads
     * can never be installed into an arm64-v8a driver slot.
     */
    fun isValidArm64ElfBinary(file: File): Boolean {
        if (!file.isFile || file.length() < 20L) return false
        return runCatching {
            FileInputStream(file).use { fis ->
                val hdr = ByteArray(20)
                if (fis.read(hdr) != 20) return@use false
                val magicOk = hdr[0] == ELF_MAGIC[0] && hdr[1] == ELF_MAGIC[1] &&
                    hdr[2] == ELF_MAGIC[2] && hdr[3] == ELF_MAGIC[3]
                val isElf64 = hdr[4].toInt() == 2
                val isLittleEndian = hdr[5].toInt() == 1
                val eMachine = (hdr[18].toInt() and 0xFF) or ((hdr[19].toInt() and 0xFF) shl 8)
                magicOk && isElf64 && isLittleEndian && eMachine == 0xB7
            }
        }.getOrDefault(false)
    }

    private fun writeTextAtomically(target: File, content: String) {
        runCatching {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${target.name}.tmp.${Thread.currentThread().id}")
            FileOutputStream(tmp).use { fos ->
                fos.write(content.toByteArray(Charsets.UTF_8))
                fos.fd.sync()
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun readSystemProperty(key: String): String {
        return runCatching {
            val clazz = Class.forName("android.os.SystemProperties")
            val get = clazz.getMethod("get", String::class.java, String::class.java)
            (get.invoke(null, key, "") as? String).orEmpty().trim()
        }.getOrDefault("")
    }

    private fun readFirstExistingText(vararg paths: String): String {
        for (p in paths) {
            val f = File(p)
            if (f.isFile && f.canRead()) {
                val txt = runCatching { f.readText().trim() }.getOrDefault("")
                if (txt.isNotEmpty()) return txt
            }
        }
        return ""
    }
}
