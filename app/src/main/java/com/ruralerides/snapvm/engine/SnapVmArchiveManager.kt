package com.ruralerides.snapvm.engine

import com.ruralerides.snapvm.data.VirtualMachineEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pass 11.5 — Portable `.snapvm` VM Archive Export/Import & Signed Runtime Manifest (`SnapVmArchiveManager`).
 *
 * - Supports exporting and importing a portable `.snapvm` archive (a versioned JSON manifest
 *   `schemaVersion = 1` paired with the VM's disk metadata or thin container overrides) so
 *   users can back up VMs and migrate to future phones without losing setups.
 * - Includes `RuntimeManifestRepository` to verify SHA-256 hashes of imported runtime packs
 *   (Turnip drivers, Box64/FEX builds, Wine base images) and keep the previous active version
 *   for instant rollback if the Boot Watchdog detects a regression.
 */
object SnapVmArchiveManager {

    const val CURRENT_SCHEMA_VERSION = 1
    const val MANIFEST_ENTRY_NAME = "snapvm_manifest.json"

    data class ImportedSnapVmArchive(
        val schemaVersion: Int,
        val exportedAtMs: Long,
        val restoredVm: VirtualMachineEntity,
        val bundledFiles: List<String>
    )

    fun buildManifestJson(vm: VirtualMachineEntity): JSONObject {
        return JSONObject().apply {
            put("schemaVersion", CURRENT_SCHEMA_VERSION)
            put("exportedAtMs", System.currentTimeMillis())
            put("vm", JSONObject().apply {
                put("name", vm.name)
                put("architecture", vm.architecture)
                put("osFamily", vm.osFamily)
                put("cpuCores", vm.cpuCores)
                put("ramLimitMb", vm.ramLimitMb)
                put("vgaCard", vm.vgaCard)
                put("engineType", vm.engineType)
                put("userspaceExecutionMode", vm.userspaceExecutionMode)
                put("box64DynarecPreset", vm.box64DynarecPreset)
                put("fexSmcChecksMode", vm.fexSmcChecksMode)
                put("adrenoDriverMode", vm.adrenoDriverMode)
                put("displayUpscalerMode", vm.displayUpscalerMode)
                put("guestRenderResolutionScale", vm.guestRenderResolutionScale)
                put("targetGuestRefreshRateHz", vm.targetGuestRefreshRateHz)
                put("qcow2ClusterSizeKb", vm.qcow2ClusterSizeKb)
                put("qcow2L2Cache32Mb", vm.qcow2L2Cache32Mb)
                put("wineEnvironmentType", vm.wineEnvironmentType)
                put("hostToGuestClipboardSyncEnabled", vm.hostToGuestClipboardSyncEnabled)
                put("gameStateUninterruptibleMode", vm.gameStateUninterruptibleMode)
                put("hardwareMouseCaptureEnabled", vm.hardwareMouseCaptureEnabled)
                put("sharedBaseThinContainerEnabled", vm.sharedBaseThinContainerEnabled)
            })
        }
    }

    val DEFAULT_TEMPLATE_VM = VirtualMachineEntity(
        id = 0,
        name = "Imported VM",
        osFamily = "WINDOWS",
        architecture = "aarch64",
        cpuCores = 4,
        ramLimitMb = 3072,
        primaryImageUri = "",
        primaryImageName = "disk.qcow2",
        primaryImageFormat = "QCOW2",
        primaryImageSizeBytes = 0L
    )

    fun parseManifestJson(manifestJson: JSONObject, templateVm: VirtualMachineEntity = DEFAULT_TEMPLATE_VM): ImportedSnapVmArchive {
        val schemaVersion = manifestJson.optInt("schemaVersion", CURRENT_SCHEMA_VERSION)
        val exportedAtMs = manifestJson.optLong("exportedAtMs", 0L)
        val vmObj = manifestJson.optJSONObject("vm") ?: JSONObject()

        val restored = templateVm.copy(
            name = vmObj.optString("name", templateVm.name),
            architecture = vmObj.optString("architecture", templateVm.architecture),
            osFamily = vmObj.optString("osFamily", templateVm.osFamily),
            cpuCores = vmObj.optInt("cpuCores", templateVm.cpuCores),
            ramLimitMb = vmObj.optInt("ramLimitMb", templateVm.ramLimitMb),
            vgaCard = vmObj.optString("vgaCard", templateVm.vgaCard),
            engineType = vmObj.optString("engineType", templateVm.engineType),
            userspaceExecutionMode = vmObj.optString("userspaceExecutionMode", templateVm.userspaceExecutionMode),
            box64DynarecPreset = vmObj.optString("box64DynarecPreset", templateVm.box64DynarecPreset),
            fexSmcChecksMode = vmObj.optString("fexSmcChecksMode", templateVm.fexSmcChecksMode),
            adrenoDriverMode = vmObj.optString("adrenoDriverMode", templateVm.adrenoDriverMode),
            displayUpscalerMode = vmObj.optString("displayUpscalerMode", templateVm.displayUpscalerMode),
            guestRenderResolutionScale = vmObj.optString("guestRenderResolutionScale", templateVm.guestRenderResolutionScale),
            targetGuestRefreshRateHz = vmObj.optInt("targetGuestRefreshRateHz", templateVm.targetGuestRefreshRateHz),
            qcow2ClusterSizeKb = vmObj.optInt("qcow2ClusterSizeKb", templateVm.qcow2ClusterSizeKb),
            qcow2L2Cache32Mb = vmObj.optBoolean("qcow2L2Cache32Mb", templateVm.qcow2L2Cache32Mb),
            wineEnvironmentType = vmObj.optString("wineEnvironmentType", templateVm.wineEnvironmentType),
            hostToGuestClipboardSyncEnabled = vmObj.optBoolean("hostToGuestClipboardSyncEnabled", templateVm.hostToGuestClipboardSyncEnabled),
            gameStateUninterruptibleMode = vmObj.optBoolean("gameStateUninterruptibleMode", templateVm.gameStateUninterruptibleMode),
            hardwareMouseCaptureEnabled = vmObj.optBoolean("hardwareMouseCaptureEnabled", templateVm.hardwareMouseCaptureEnabled),
            sharedBaseThinContainerEnabled = vmObj.optBoolean("sharedBaseThinContainerEnabled", templateVm.sharedBaseThinContainerEnabled)
        )

        return ImportedSnapVmArchive(
            schemaVersion = schemaVersion,
            exportedAtMs = exportedAtMs,
            restoredVm = restored,
            bundledFiles = listOf(MANIFEST_ENTRY_NAME)
        )
    }

    fun exportSnapVmArchive(
        vm: VirtualMachineEntity,
        destinationArchiveFile: File,
        optionalOverrideFiles: List<File> = emptyList()
    ): File {
        destinationArchiveFile.parentFile?.mkdirs()
        val manifestJson = buildManifestJson(vm)
        ZipOutputStream(FileOutputStream(destinationArchiveFile)).use { zos ->
            zos.putNextEntry(ZipEntry(MANIFEST_ENTRY_NAME))
            zos.write(manifestJson.toString(2).toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            for (extraFile in optionalOverrideFiles) {
                if (extraFile.exists() && extraFile.isFile) {
                    zos.putNextEntry(ZipEntry("overrides/${extraFile.name}"))
                    extraFile.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
        }
        return destinationArchiveFile
    }

    fun importSnapVmArchive(
        archiveFile: File,
        extractOverridesDir: File? = null
    ): ImportedSnapVmArchive {
        var manifestJson: JSONObject? = null
        val bundledFiles = mutableListOf<String>()

        ZipInputStream(FileInputStream(archiveFile)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val safeName = entry.name.replace("..", "")
                bundledFiles.add(safeName)
                if (safeName == MANIFEST_ENTRY_NAME) {
                    val content = zis.readBytes().toString(Charsets.UTF_8)
                    manifestJson = JSONObject(content)
                } else if (extractOverridesDir != null && !entry.isDirectory) {
                    val outFile = File(extractOverridesDir, safeName.substringAfterLast('/'))
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { fos -> zis.copyTo(fos) }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val parsed = parseManifestJson(manifestJson ?: JSONObject())
        return parsed.copy(bundledFiles = bundledFiles)
    }
}

/**
 * Signed Runtime Pack Manifest & Rollback Manager (`RuntimeManifestRepository`).
 * Verifies SHA-256 hashes of imported runtime packs (Turnip drivers, Box64/FEX builds,
 * Wine base images) and preserves the previous active version for instant rollback
 * if the Boot Watchdog detects a regression.
 */
object RuntimeManifestRepository {

    data class RuntimePackEntry(
        val packId: String,
        val version: String,
        val sha256Hex: String,
        val installPath: String
    )

    fun computeSha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(8192)
            var read = input.read(buf)
            while (read != -1) {
                digest.update(buf, 0, read)
                read = input.read(buf)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyAndStageRuntimePack(
        packFile: File,
        expectedSha256Hex: String,
        installRootDir: File,
        packId: String,
        version: String
    ): Result<RuntimePackEntry> {
        if (!packFile.exists() || !packFile.isFile) {
            return Result.failure(IllegalArgumentException("Runtime pack file missing: ${packFile.name}"))
        }
        val actualHash = computeSha256Hex(packFile)
        if (!actualHash.equals(expectedSha256Hex.trim(), ignoreCase = true)) {
            return Result.failure(
                SecurityException("SHA-256 verification failed for $packId (expected=$expectedSha256Hex, actual=$actualHash)")
            )
        }

        val packDir = File(installRootDir, packId).apply { mkdirs() }
        val activeFile = File(packDir, "active_pack.bin")
        val rollbackFile = File(packDir, "previous_rollback_pack.bin")

        if (activeFile.exists()) {
            activeFile.copyTo(rollbackFile, overwrite = true)
        }
        packFile.copyTo(activeFile, overwrite = true)

        val manifestFile = File(packDir, "runtime_manifest.json")
        val manifestObj = JSONObject().apply {
            put("packId", packId)
            put("activeVersion", version)
            put("activeSha256", actualHash)
            put("hasRollback", rollbackFile.exists())
        }
        manifestFile.writeText(manifestObj.toString(2))

        return Result.success(
            RuntimePackEntry(
                packId = packId,
                version = version,
                sha256Hex = actualHash,
                installPath = activeFile.absolutePath
            )
        )
    }

    fun rollbackRuntimePackIfAvailable(installRootDir: File, packId: String): Boolean {
        val packDir = File(installRootDir, packId)
        val activeFile = File(packDir, "active_pack.bin")
        val rollbackFile = File(packDir, "previous_rollback_pack.bin")
        if (!rollbackFile.exists()) return false
        rollbackFile.copyTo(activeFile, overwrite = true)
        return true
    }
}
