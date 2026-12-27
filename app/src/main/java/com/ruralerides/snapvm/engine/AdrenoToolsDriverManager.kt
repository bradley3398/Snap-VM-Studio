package com.ruralerides.snapvm.engine

import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * AdrenoTools `.zip` custom GPU driver manager with Adreno generation compatibility gating.
 *
 * Ensures legacy Adreno 6xx/7xx Mesa Turnip builds NEVER crash a Snapdragon 8 Elite (Adreno 830)
 * device, validates `meta.json` + ELF magic on the extracted `.so`, and writes an atomic
 * `freedreno_icd.json` for Khronos Vulkan ICD loading.
 */
object AdrenoToolsDriverManager {

    enum class DriverTargetGeneration(val label: String) {
        ADRENO_8XX("Adreno 8xx (8 Elite / A830)"),
        ADRENO_7XX("Adreno 7xx"),
        ADRENO_6XX("Adreno 6xx"),
        UNIFIED_ADRENO("Unified Adreno (6xx/7xx/8xx)"),
        NON_ADRENO("Non-Adreno / Unknown")
    }

    data class CompatibilityCheck(
        val isCompatible: Boolean,
        val driverGeneration: DriverTargetGeneration,
        val hostGpuFamily: VulkanCapabilityProber.GpuFamily,
        val reason: String
    )

    data class ImportedDriverResult(
        val success: Boolean,
        val driverId: String?,
        val name: String,
        val targetGeneration: DriverTargetGeneration,
        val icdJsonFile: File?,
        val soFile: File?,
        val errorMessage: String? = null
    )

    private val REGEX_GEN_8XX = Regex("""(?<![0-9])(a8xx|8xx|830|8\s*elite|gen\s*8|gen\s*4|v2[6-9]|mesa\s*2[6-9]|2[6-9]\.[0-9])(?![0-9])""")
    private val REGEX_GEN_7XX = Regex("""(?<![0-9])(a7xx|7xx|740|750)(?![0-9])""")
    private val REGEX_GEN_6XX = Regex("""(?<![0-9])(a6xx|6xx|650|660)(?![0-9])""")

    fun classifyDriverGeneration(name: String, driverVersion: String, soFileName: String): DriverTargetGeneration {
        val text = "$name $driverVersion $soFileName".lowercase(Locale.ROOT)
        val mentions8xx = REGEX_GEN_8XX.containsMatchIn(text)
        val mentions7xx = REGEX_GEN_7XX.containsMatchIn(text)
        val mentions6xx = REGEX_GEN_6XX.containsMatchIn(text)

        return when {
            text.contains("unified") || (mentions8xx && (mentions7xx || mentions6xx)) ->
                DriverTargetGeneration.UNIFIED_ADRENO
            mentions8xx -> DriverTargetGeneration.ADRENO_8XX
            mentions7xx -> DriverTargetGeneration.ADRENO_7XX
            mentions6xx -> DriverTargetGeneration.ADRENO_6XX
            text.contains("turnip") || text.contains("freedreno") || text.contains("adreno") ->
                DriverTargetGeneration.ADRENO_7XX
            else -> DriverTargetGeneration.NON_ADRENO
        }
    }

    fun checkCompatibility(
        driverGen: DriverTargetGeneration,
        hostFamily: VulkanCapabilityProber.GpuFamily
    ): CompatibilityCheck {
        if (!hostFamily.isAdreno) {
            return CompatibilityCheck(
                isCompatible = false,
                driverGeneration = driverGen,
                hostGpuFamily = hostFamily,
                reason = "Turnip AdrenoTools drivers require a Qualcomm Adreno GPU (detected ${hostFamily.label}). Using System Vulkan Wrapper instead."
            )
        }
        return when (hostFamily) {
            VulkanCapabilityProber.GpuFamily.ADRENO_8XX -> {
                val ok = driverGen == DriverTargetGeneration.ADRENO_8XX ||
                    driverGen == DriverTargetGeneration.UNIFIED_ADRENO
                CompatibilityCheck(
                    isCompatible = ok,
                    driverGeneration = driverGen,
                    hostGpuFamily = hostFamily,
                    reason = if (ok) {
                        "Verified A8XX / Unified Turnip build for Snapdragon 8 Elite (Adreno 830)."
                    } else {
                        "Blocked legacy ${driverGen.label} driver on Adreno 830 to prevent GPU fault. Import an A8XX / Turnip v26+ build or use System Vulkan Wrapper."
                    }
                )
            }
            VulkanCapabilityProber.GpuFamily.ADRENO_710_720 -> {
                val ok = driverGen == DriverTargetGeneration.UNIFIED_ADRENO ||
                    driverGen == DriverTargetGeneration.ADRENO_8XX
                CompatibilityCheck(
                    isCompatible = ok,
                    driverGeneration = driverGen,
                    hostGpuFamily = hostFamily,
                    reason = if (ok) {
                        "Verified Mesa 26.1+ / Unified Turnip build for Adreno 710/720 opt-in."
                    } else {
                        "Adreno 710/720 defaults to System Vulkan; Turnip requires Mesa 26.1+ / Unified build."
                    }
                )
            }
            VulkanCapabilityProber.GpuFamily.ADRENO_7XX -> {
                val ok = driverGen == DriverTargetGeneration.ADRENO_7XX ||
                    driverGen == DriverTargetGeneration.UNIFIED_ADRENO ||
                    driverGen == DriverTargetGeneration.ADRENO_6XX
                CompatibilityCheck(
                    isCompatible = ok,
                    driverGeneration = driverGen,
                    hostGpuFamily = hostFamily,
                    reason = if (ok) {
                        "Compatible Turnip driver for Adreno 7xx."
                    } else {
                        "A8XX-only driver is not targeted for Adreno 7xx."
                    }
                )
            }
            VulkanCapabilityProber.GpuFamily.ADRENO_6XX -> {
                val ok = driverGen == DriverTargetGeneration.ADRENO_6XX ||
                    driverGen == DriverTargetGeneration.UNIFIED_ADRENO ||
                    driverGen == DriverTargetGeneration.ADRENO_7XX
                CompatibilityCheck(
                    isCompatible = ok,
                    driverGeneration = driverGen,
                    hostGpuFamily = hostFamily,
                    reason = if (ok) {
                        "Compatible Turnip driver for Adreno 6xx."
                    } else {
                        "Driver (${driverGen.label}) is not compatible with Adreno 6xx."
                    }
                )
            }
            else -> CompatibilityCheck(false, driverGen, hostFamily, "Non-Adreno host GPU (${hostFamily.label}).")
        }
    }

    fun importAdrenoToolsZip(
        filesDir: File,
        zipFile: File,
        hostFamily: VulkanCapabilityProber.GpuFamily
    ): ImportedDriverResult {
        if (!zipFile.isFile || zipFile.length() == 0L) {
            return ImportedDriverResult(
                success = false,
                driverId = null,
                name = zipFile.name,
                targetGeneration = DriverTargetGeneration.NON_ADRENO,
                icdJsonFile = null,
                soFile = null,
                errorMessage = "Driver archive does not exist or is empty."
            )
        }

        val stageDir = File(filesDir, "adreno_import_tmp_${System.currentTimeMillis()}").apply { mkdirs() }
        try {
            var metaJsonText: String? = null
            var extractedSo: File? = null

            val zipOk = runCatching {
                ZipInputStream(FileInputStream(zipFile)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val rawEntry = entry.name.replace('\\', '/')
                        if (rawEntry.split('/').any { it == ".." }) {
                            throw SecurityException("Blocked unsafe path traversal entry: ${entry.name}")
                        }
                        if (!entry.isDirectory) {
                            val safeName = File(rawEntry).name
                            if (safeName.equals("meta.json", ignoreCase = true)) {
                                metaJsonText = zis.readBytes().toString(StandardCharsets.UTF_8)
                            } else if (safeName.endsWith(".so", ignoreCase = true)) {
                                val outFile = File(stageDir, safeName)
                                outFile.outputStream().use { fos -> zis.copyTo(fos) }
                                if (extractedSo == null || safeName.contains("freedreno", ignoreCase = true) || safeName.startsWith("vulkan.")) {
                                    extractedSo = outFile
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }
            if (zipOk.isFailure) {
                return ImportedDriverResult(
                    success = false,
                    driverId = null,
                    name = zipFile.name,
                    targetGeneration = DriverTargetGeneration.NON_ADRENO,
                    icdJsonFile = null,
                    soFile = null,
                    errorMessage = "Corrupt or unsafe driver ZIP: ${zipOk.exceptionOrNull()?.message ?: "unreadable archive"}"
                )
            }

            val soFile = extractedSo
                ?: return ImportedDriverResult(
                    success = false,
                    driverId = null,
                    name = zipFile.name,
                    targetGeneration = DriverTargetGeneration.NON_ADRENO,
                    icdJsonFile = null,
                    soFile = null,
                    errorMessage = "No Vulkan .so library found inside AdrenoTools zip."
                )

            val soAudit = QemuElf16KbInspector.validateAndroidVulkanDriverSo(soFile)
            if (!soAudit.isValid) {
                return ImportedDriverResult(
                    success = false,
                    driverId = null,
                    name = zipFile.name,
                    targetGeneration = DriverTargetGeneration.NON_ADRENO,
                    icdJsonFile = null,
                    soFile = null,
                    errorMessage = soAudit.reason
                )
            }

            val metaObj = runCatching { JSONObject(metaJsonText ?: "{}") }.getOrDefault(JSONObject())
            val driverName = metaObj.optString("name", zipFile.nameWithoutExtension).ifBlank { zipFile.nameWithoutExtension }
            val driverVersion = metaObj.optString("driverVersion", "Mesa Turnip")
            val author = metaObj.optString("author", "AdrenoTools")
            val targetGen = classifyDriverGeneration(driverName, driverVersion, soFile.name)

            val compat = checkCompatibility(targetGen, hostFamily)
            if (!compat.isCompatible) {
                return ImportedDriverResult(
                    success = false,
                    driverId = null,
                    name = driverName,
                    targetGeneration = targetGen,
                    icdJsonFile = null,
                    soFile = null,
                    errorMessage = compat.reason
                )
            }

            val driverId = driverName.lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .ifBlank { "turnip_${System.currentTimeMillis()}" }
            val destDir = File(TurnipDriverManager.gpuDriversRootDir(filesDir), driverId).apply { mkdirs() }
            val destSo = File(destDir, soFile.name)
            ContainerLockManager.atomicCopy(soFile, destSo)
            runCatching { destSo.setExecutable(true, false) }

            val normalizedMeta = JSONObject().apply {
                put("name", driverName)
                put("author", author)
                put("driverVersion", driverVersion)
                put("libraryName", destSo.name)
                put("targetGeneration", targetGen.name)
            }
            ContainerLockManager.atomicWriteText(File(destDir, "meta.json"), normalizedMeta.toString(2))

            val icdJson = JSONObject().apply {
                put("file_format_version", "1.0.0")
                put("ICD", JSONObject().apply {
                    put("library_path", destSo.absolutePath)
                    put("api_version", "1.3.296")
                })
            }
            val icdFile = File(destDir, TurnipDriverManager.ICD_FILE_NAME)
            ContainerLockManager.atomicWriteText(icdFile, icdJson.toString(2))

            return ImportedDriverResult(
                success = true,
                driverId = driverId,
                name = driverName,
                targetGeneration = targetGen,
                icdJsonFile = icdFile,
                soFile = destSo
            )
        } finally {
            runCatching { stageDir.deleteRecursively() }
        }
    }
}
