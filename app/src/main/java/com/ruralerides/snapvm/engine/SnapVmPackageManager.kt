package com.ruralerides.snapvm.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.ruralerides.snapvm.data.VirtualMachineEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class SnapVmExportResult(
    val success: Boolean,
    val fileName: String,
    val displayPath: String,
    val includedNvram: Boolean,
    val includedDisk: Boolean = false,
    val localShareFile: File? = null,
    val mediaStoreUri: Uri? = null,
    val error: String? = null
)

data class SnapVmImportResult(
    val success: Boolean,
    val vm: VirtualMachineEntity? = null,
    val restoredNvramTempFile: File? = null,
    val restoredDiskFile: File? = null,
    val error: String? = null
)

/**
 * Exports and imports portable `.snapvm` VM configuration archives containing:
 * - `vm_config.json`: Complete [VirtualMachineEntity] hardware/boot/display/audio/gamepad/schedule profile
 * - `vars.fd` (optional): Per-VM UEFI NVRAM variable store from `filesDir/nvram/`
 * - `disk.qcow2` (optional): Full virtual disk image when "Include Virtual Disk" is checked
 *
 * Exports are written to `/Download/SnapVM_Exports/` or a user-chosen SAF destination URI.
 */
object SnapVmPackageManager {

    const val FORMAT_VERSION = 2
    const val ENTRY_CONFIG_JSON = "vm_config.json"
    const val ENTRY_NVRAM_VARS = "vars.fd"
    const val ENTRY_DISK_IMAGE = "disk.qcow2"
    const val EXPORTS_SUBDIR = "SnapVM_Exports"

    fun sanitizeExportFileName(vmName: String): String {
        val cleaned = vmName
            .trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
            .take(48)
            .ifBlank { "snapvm_profile" }
        return "$cleaned.snapvm"
    }

    fun serializeVmToJson(vm: VirtualMachineEntity): String {
        val obj = JSONObject()
        obj.put("snapvmFormatVersion", FORMAT_VERSION)
        obj.put("exportedAt", System.currentTimeMillis())
        obj.put("name", vm.name)
        obj.put("osFamily", vm.osFamily)
        obj.put("engineType", vm.engineType)
        obj.put("architecture", vm.architecture)
        obj.put("cpuCores", vm.cpuCores)
        obj.put("ramLimitMb", vm.ramLimitMb)
        obj.put("primaryImageUri", vm.primaryImageUri)
        obj.put("primaryImageName", vm.primaryImageName)
        obj.put("primaryImageFormat", vm.primaryImageFormat)
        obj.put("primaryImageSizeBytes", vm.primaryImageSizeBytes)
        obj.put("driverIsoUri", vm.driverIsoUri ?: JSONObject.NULL)
        obj.put("driverIsoName", vm.driverIsoName ?: JSONObject.NULL)
        obj.put("uefiBiosUri", vm.uefiBiosUri ?: JSONObject.NULL)
        obj.put("uefiBiosName", vm.uefiBiosName ?: JSONObject.NULL)
        obj.put("useKvmIfAvailable", vm.useKvmIfAvailable)
        obj.put("displayBackend", vm.displayBackend)
        obj.put("displayPort", vm.displayPort)
        obj.put("virglOpenGlEs", vm.virglOpenGlEs)
        obj.put("turnipZinkEnabled", vm.turnipZinkEnabled)
        obj.put("vGpuEnabled", vm.vGpuEnabled)
        obj.put("gpuAccelMode", vm.gpuAccelMode)
        obj.put("vulkanIcdMode", vm.vulkanIcdMode)
        obj.put("displayResolution", vm.displayResolution)
        obj.put("audioBackend", vm.audioBackend)
        obj.put("audioDevice", vm.audioDevice)
        obj.put("ethernetEnabled", vm.ethernetEnabled)
        obj.put("portForwardRules", vm.portForwardRules)
        obj.put("sharedFolderUri", vm.sharedFolderUri ?: JSONObject.NULL)
        obj.put("sharedFolderName", vm.sharedFolderName ?: JSONObject.NULL)
        obj.put("sharedFolderMode", vm.sharedFolderMode)
        obj.put("bootloaderMode", vm.bootloaderMode)
        obj.put("bootOrder", vm.bootOrder)
        obj.put("bootMenuEnabled", vm.bootMenuEnabled)
        obj.put("biosFirmwareOption", vm.biosFirmwareOption)
        obj.put("kernelUri", vm.kernelUri ?: JSONObject.NULL)
        obj.put("kernelName", vm.kernelName ?: JSONObject.NULL)
        obj.put("initrdUri", vm.initrdUri ?: JSONObject.NULL)
        obj.put("initrdName", vm.initrdName ?: JSONObject.NULL)
        obj.put("dtbUri", vm.dtbUri ?: JSONObject.NULL)
        obj.put("dtbName", vm.dtbName ?: JSONObject.NULL)
        obj.put("kernelCmdline", vm.kernelCmdline)
        obj.put("performancePreset", vm.performancePreset)
        obj.put("tcgTbSizeMb", vm.tcgTbSizeMb)
        obj.put("diskCacheMode", vm.diskCacheMode)
        obj.put("diskAioMode", vm.diskAioMode)
        obj.put("ioThreadEnabled", vm.ioThreadEnabled)
        obj.put("virtioMultiQueue", vm.virtioMultiQueue)
        obj.put("virtioRngEnabled", vm.virtioRngEnabled)
        obj.put("virtioBalloonEnabled", vm.virtioBalloonEnabled)
        obj.put("usbXhciEnabled", vm.usbXhciEnabled)
        obj.put("guestAgentEnabled", vm.guestAgentEnabled)
        obj.put("virtioInputEnabled", vm.virtioInputEnabled)
        obj.put("gicVersion", vm.gicVersion)
        obj.put("rtcHostClock", vm.rtcHostClock)
        obj.put("pinPerformanceCores", vm.pinPerformanceCores)
        obj.put("fastTrimDiscard", vm.fastTrimDiscard)
        obj.put("ramPreallocEnabled", vm.ramPreallocEnabled)
        obj.put("noHpetOnX86", vm.noHpetOnX86)
        obj.put("hyperVEnlightenments", vm.hyperVEnlightenments)
        obj.put("vgaCard", vm.vgaCard)
        obj.put("enable3dAcceleration", vm.enable3dAcceleration)
        obj.put("nicModel", vm.nicModel)
        obj.put("storageController", vm.storageController)
        obj.put("usbController", vm.usbController)
        obj.put("hidDeviceMode", vm.hidDeviceMode)
        obj.put("cpuModel", vm.cpuModel)
        obj.put("nativeSpeedMode", vm.nativeSpeedMode)
        obj.put("tpm2Enabled", vm.tpm2Enabled)
        obj.put("cpuExtraFlags", vm.cpuExtraFlags)
        obj.put("customCliFlags", vm.customCliFlags)
        // Extended fields (Warm-boot, L2, Turnip, Titan & Omega)
        obj.put("warmBootSnapshotTag", vm.warmBootSnapshotTag)
        obj.put("autoWarmResumeEnabled", vm.autoWarmResumeEnabled)
        obj.put("l2CacheSizeMb", vm.l2CacheSizeMb)
        obj.put("displayRenderScale", vm.displayRenderScale.toDouble())
        obj.put("useUnixSocketVnc", vm.useUnixSocketVnc)
        obj.put("micPassthroughEnabled", vm.micPassthroughEnabled)
        obj.put("gamepadLayoutJson", vm.gamepadLayoutJson ?: JSONObject.NULL)
        obj.put("useCustomTurnipDriver", vm.useCustomTurnipDriver)
        obj.put("useMemfdBackend", vm.useMemfdBackend)
        obj.put("arm64Aarch64Off", vm.arm64Aarch64Off)
        obj.put("virtualDisplayCount", vm.virtualDisplayCount)
        obj.put("ufsWriteBoosterEnabled", vm.ufsWriteBoosterEnabled)
        obj.put("nativeContextGpuEnabled", vm.nativeContextGpuEnabled)
        obj.put("autoCheckpointOnBoot", vm.autoCheckpointOnBoot)
        obj.put("unattendedIsoPath", vm.unattendedIsoPath ?: JSONObject.NULL)
        obj.put("cloudInitIsoPath", vm.cloudInitIsoPath ?: JSONObject.NULL)
        obj.put("luksEncrypted", vm.luksEncrypted)
        obj.put("scheduleEnabled", vm.scheduleEnabled)
        obj.put("scheduledBootHour", vm.scheduledBootHour)
        obj.put("scheduledBootMinute", vm.scheduledBootMinute)
        obj.put("scheduledStopHour", vm.scheduledStopHour)
        obj.put("scheduledStopMinute", vm.scheduledStopMinute)
        obj.put("chargerOnlyMode", vm.chargerOnlyMode)
        obj.put("remoteIsoUrl", vm.remoteIsoUrl ?: JSONObject.NULL)
        obj.put("arm64ShimPath", vm.arm64ShimPath ?: JSONObject.NULL)
        obj.put("audioLatencyMode", vm.audioLatencyMode)
        obj.put("arm64VectorMode", vm.arm64VectorMode)
        obj.put("experimentalGicV5", vm.experimentalGicV5)
        obj.put("ufsHidEnabled", vm.ufsHidEnabled)
        obj.put("rtcDriftfixSlew", vm.rtcDriftfixSlew)
        obj.put("dynamicMonitorQmpObject", vm.dynamicMonitorQmpObject)
        obj.put("nfsDiskUrl", vm.nfsDiskUrl ?: JSONObject.NULL)
        obj.put("bootSplashImagePath", vm.bootSplashImagePath ?: JSONObject.NULL)
        obj.put("networkProfile", vm.networkProfile)
        obj.put("adBlockDnsEnabled", vm.adBlockDnsEnabled)
        obj.put("pcapCaptureEnabled", vm.pcapCaptureEnabled)
        obj.put("vmcoreinfoEnabled", vm.vmcoreinfoEnabled)
        obj.put("vmFolderTag", vm.vmFolderTag)
        obj.put("startupChimeId", vm.startupChimeId)
        obj.put("biometricLocked", vm.biometricLocked)
        return obj.toString(2)
    }

    fun deserializeVmFromJson(jsonText: String): VirtualMachineEntity {
        val obj = JSONObject(jsonText)
        fun optNullableString(key: String): String? {
            if (!obj.has(key) || obj.isNull(key)) return null
            return obj.optString(key, "").takeIf { it.isNotBlank() }
        }
        val arch = obj.optString("architecture", QemuCommandBuilder.ARCH_AARCH64)
        val defaultVga = QemuCommandBuilder.vgaCardOptionsForArch(arch).firstOrNull()?.first ?: "virtio-gpu-pci"
        return VirtualMachineEntity(
            id = 0,
            name = obj.optString("name", "Imported SnapVM").ifBlank { "Imported SnapVM" },
            osFamily = obj.optString("osFamily", "Linux"),
            engineType = obj.optString("engineType", VirtualizationEngineType.QEMU),
            architecture = arch,
            cpuCores = obj.optInt("cpuCores", 4).coerceIn(1, 16),
            ramLimitMb = obj.optInt("ramLimitMb", 2048).coerceIn(256, 16384),
            primaryImageUri = obj.optString("primaryImageUri", ""),
            primaryImageName = obj.optString("primaryImageName", "disk.qcow2"),
            primaryImageFormat = obj.optString("primaryImageFormat", "QCOW2"),
            primaryImageSizeBytes = obj.optLong("primaryImageSizeBytes", 0L),
            driverIsoUri = optNullableString("driverIsoUri"),
            driverIsoName = optNullableString("driverIsoName"),
            uefiBiosUri = optNullableString("uefiBiosUri"),
            uefiBiosName = optNullableString("uefiBiosName"),
            useKvmIfAvailable = obj.optBoolean("useKvmIfAvailable", true),
            displayBackend = obj.optString("displayBackend", QemuCommandBuilder.DISPLAY_SDL2),
            displayPort = obj.optInt("displayPort", 5900),
            virglOpenGlEs = obj.optBoolean("virglOpenGlEs", false),
            turnipZinkEnabled = obj.optBoolean("turnipZinkEnabled", true),
            vGpuEnabled = obj.optBoolean("vGpuEnabled", true),
            gpuAccelMode = obj.optString("gpuAccelMode", "VIRTIO_2D"),
            vulkanIcdMode = obj.optString("vulkanIcdMode", "AUTO"),
            displayResolution = obj.optString("displayResolution", "1280x720"),
            audioBackend = obj.optString("audioBackend", "android_live"),
            audioDevice = obj.optString("audioDevice", "ich9-intel-hda"),
            ethernetEnabled = obj.optBoolean("ethernetEnabled", true),
            portForwardRules = obj.optString("portForwardRules", "tcp::2222-:22,tcp::8080-:80"),
            sharedFolderUri = optNullableString("sharedFolderUri"),
            sharedFolderName = optNullableString("sharedFolderName"),
            sharedFolderMode = obj.optString("sharedFolderMode", "virtio-9p"),
            bootloaderMode = obj.optString("bootloaderMode", "UEFI_EDK2"),
            bootOrder = obj.optString("bootOrder", "dc"),
            bootMenuEnabled = obj.optBoolean("bootMenuEnabled", true),
            biosFirmwareOption = obj.optString("biosFirmwareOption", "AUTO"),
            kernelUri = optNullableString("kernelUri"),
            kernelName = optNullableString("kernelName"),
            initrdUri = optNullableString("initrdUri"),
            initrdName = optNullableString("initrdName"),
            dtbUri = optNullableString("dtbUri"),
            dtbName = optNullableString("dtbName"),
            kernelCmdline = obj.optString("kernelCmdline", "console=ttyAMA0 root=/dev/vda1 rw"),
            performancePreset = obj.optString("performancePreset", "BALANCED"),
            tcgTbSizeMb = obj.optInt("tcgTbSizeMb", 256).coerceIn(128, 2048),
            diskCacheMode = obj.optString("diskCacheMode", "writeback"),
            diskAioMode = obj.optString("diskAioMode", "threads"),
            ioThreadEnabled = obj.optBoolean("ioThreadEnabled", true),
            virtioMultiQueue = obj.optBoolean("virtioMultiQueue", true),
            virtioRngEnabled = obj.optBoolean("virtioRngEnabled", true),
            virtioBalloonEnabled = obj.optBoolean("virtioBalloonEnabled", true),
            usbXhciEnabled = obj.optBoolean("usbXhciEnabled", true),
            guestAgentEnabled = obj.optBoolean("guestAgentEnabled", true),
            virtioInputEnabled = obj.optBoolean("virtioInputEnabled", true),
            gicVersion = obj.optInt("gicVersion", 3),
            rtcHostClock = obj.optBoolean("rtcHostClock", true),
            pinPerformanceCores = obj.optBoolean("pinPerformanceCores", true),
            fastTrimDiscard = obj.optBoolean("fastTrimDiscard", true),
            ramPreallocEnabled = obj.optBoolean("ramPreallocEnabled", false),
            noHpetOnX86 = obj.optBoolean("noHpetOnX86", true),
            hyperVEnlightenments = obj.optBoolean("hyperVEnlightenments", true),
            vgaCard = obj.optString("vgaCard", defaultVga),
            enable3dAcceleration = obj.optBoolean("enable3dAcceleration", false),
            nicModel = obj.optString("nicModel", "virtio-net-pci"),
            storageController = obj.optString("storageController", "virtio-blk"),
            usbController = obj.optString("usbController", "qemu-xhci"),
            hidDeviceMode = obj.optString("hidDeviceMode", "VIRTIO_AND_USB"),
            cpuModel = obj.optString("cpuModel", "AUTO_FAST"),
            nativeSpeedMode = obj.optBoolean("nativeSpeedMode", true),
            tpm2Enabled = obj.optBoolean("tpm2Enabled", false),
            cpuExtraFlags = obj.optString("cpuExtraFlags", "pmu=off"),
            customCliFlags = obj.optString("customCliFlags", ""),
            warmBootSnapshotTag = obj.optString("warmBootSnapshotTag", ""),
            autoWarmResumeEnabled = obj.optBoolean("autoWarmResumeEnabled", false),
            l2CacheSizeMb = obj.optInt("l2CacheSizeMb", 0),
            displayRenderScale = obj.optDouble("displayRenderScale", 1.0).toFloat().coerceIn(0.5f, 1.0f),
            useUnixSocketVnc = obj.optBoolean("useUnixSocketVnc", true),
            micPassthroughEnabled = obj.optBoolean("micPassthroughEnabled", false),
            gamepadLayoutJson = optNullableString("gamepadLayoutJson"),
            useCustomTurnipDriver = obj.optBoolean("useCustomTurnipDriver", false),
            useMemfdBackend = obj.optBoolean("useMemfdBackend", false),
            arm64Aarch64Off = obj.optBoolean("arm64Aarch64Off", false),
            virtualDisplayCount = obj.optInt("virtualDisplayCount", 1).coerceIn(1, 2),
            ufsWriteBoosterEnabled = obj.optBoolean("ufsWriteBoosterEnabled", false),
            nativeContextGpuEnabled = obj.optBoolean("nativeContextGpuEnabled", false),
            autoCheckpointOnBoot = obj.optBoolean("autoCheckpointOnBoot", false),
            unattendedIsoPath = optNullableString("unattendedIsoPath"),
            cloudInitIsoPath = optNullableString("cloudInitIsoPath"),
            luksEncrypted = obj.optBoolean("luksEncrypted", false),
            scheduleEnabled = obj.optBoolean("scheduleEnabled", false),
            scheduledBootHour = obj.optInt("scheduledBootHour", 8).coerceIn(0, 23),
            scheduledBootMinute = obj.optInt("scheduledBootMinute", 0).coerceIn(0, 59),
            scheduledStopHour = obj.optInt("scheduledStopHour", 22).coerceIn(0, 23),
            scheduledStopMinute = obj.optInt("scheduledStopMinute", 0).coerceIn(0, 59),
            chargerOnlyMode = obj.optBoolean("chargerOnlyMode", false),
            remoteIsoUrl = optNullableString("remoteIsoUrl"),
            arm64ShimPath = optNullableString("arm64ShimPath"),
            audioLatencyMode = obj.optString("audioLatencyMode", AudioLatencyMode.LOW_LATENCY.id),
            arm64VectorMode = obj.optString("arm64VectorMode", "OFF"),
            experimentalGicV5 = obj.optBoolean("experimentalGicV5", false),
            ufsHidEnabled = obj.optBoolean("ufsHidEnabled", false),
            rtcDriftfixSlew = obj.optBoolean("rtcDriftfixSlew", false),
            dynamicMonitorQmpObject = obj.optBoolean("dynamicMonitorQmpObject", false),
            nfsDiskUrl = optNullableString("nfsDiskUrl"),
            bootSplashImagePath = optNullableString("bootSplashImagePath"),
            networkProfile = obj.optString("networkProfile", "SLIRP_NAT"),
            adBlockDnsEnabled = obj.optBoolean("adBlockDnsEnabled", false),
            pcapCaptureEnabled = obj.optBoolean("pcapCaptureEnabled", false),
            vmcoreinfoEnabled = obj.optBoolean("vmcoreinfoEnabled", false),
            vmFolderTag = obj.optString("vmFolderTag", ""),
            startupChimeId = obj.optString("startupChimeId", "NONE"),
            biometricLocked = obj.optBoolean("biometricLocked", false),
            createdAt = System.currentTimeMillis()
        )
    }

    fun exportAllVmsConfigBackupJson(vms: List<VirtualMachineEntity>): String {
        val root = JSONObject()
        root.put("backupFormatVersion", FORMAT_VERSION)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("vmCount", vms.size)
        val arr = JSONArray()
        for (vm in vms) {
            arr.put(JSONObject(serializeVmToJson(vm)))
        }
        root.put("vms", arr)
        return root.toString(2)
    }

    fun importAllVmsConfigBackupJson(jsonText: String): List<VirtualMachineEntity> {
        val root = JSONObject(jsonText)
        val arr = root.optJSONArray("vms") ?: return emptyList()
        val list = mutableListOf<VirtualMachineEntity>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            list.add(deserializeVmFromJson(obj.toString()))
        }
        return list
    }

    fun writeSnapVmZip(
        outputStream: OutputStream,
        vm: VirtualMachineEntity,
        nvramVarsFile: File?,
        diskInputStream: InputStream? = null,
        diskEntryName: String = ENTRY_DISK_IMAGE,
        diskTotalBytes: Long = 0L,
        onProgress: ((Int, String) -> Unit)? = null,
        cancelFlag: AtomicBoolean? = null
    ): Boolean {
        var includedNvram = false
        ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
            onProgress?.invoke(5, "Writing VM configuration...")
            val jsonBytes = serializeVmToJson(vm).toByteArray(Charsets.UTF_8)
            zos.putNextEntry(ZipEntry(ENTRY_CONFIG_JSON))
            zos.write(jsonBytes)
            zos.closeEntry()

            if (nvramVarsFile != null && nvramVarsFile.exists() && nvramVarsFile.isFile && nvramVarsFile.length() > 0L) {
                onProgress?.invoke(15, "Packing UEFI NVRAM...")
                zos.putNextEntry(ZipEntry(ENTRY_NVRAM_VARS))
                FileInputStream(nvramVarsFile).use { fis ->
                    fis.copyTo(zos, bufferSize = 64 * 1024)
                }
                zos.closeEntry()
                includedNvram = true
            }

            if (diskInputStream != null) {
                zos.putNextEntry(ZipEntry(diskEntryName))
                val buf = ByteArray(128 * 1024)
                var copied = 0L
                var lastPct = 15
                var read: Int
                while (diskInputStream.read(buf).also { read = it } != -1) {
                    if (cancelFlag?.get() == true) {
                        throw InterruptedException("Export cancelled by user")
                    }
                    if (read > 0) {
                        zos.write(buf, 0, read)
                        copied += read
                        val pct = if (diskTotalBytes > 0L) {
                            (15 + (copied * 80L / diskTotalBytes)).toInt().coerceIn(15, 95)
                        } else {
                            ((15 + (copied / (4L * 1024L * 1024L))).toInt()).coerceIn(15, 95)
                        }
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress?.invoke(pct, "Archiving disk ($pct%)")
                        }
                    }
                }
                zos.closeEntry()
            }
            zos.finish()
            onProgress?.invoke(100, "Archive ready")
        }
        return includedNvram
    }

    fun readSnapVmZip(
        inputStream: InputStream,
        tempNvramOutFile: File,
        restoredDiskOutDir: File? = null
    ): SnapVmImportResult {
        var configJson: String? = null
        var extractedNvram: File? = null
        var extractedDisk: File? = null
        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val safeName = entry.name.substringAfterLast('/')
                when {
                    !entry.isDirectory && safeName.equals(ENTRY_CONFIG_JSON, ignoreCase = true) -> {
                        val baos = ByteArrayOutputStream()
                        zis.copyTo(baos)
                        configJson = baos.toString(Charsets.UTF_8.name())
                    }
                    !entry.isDirectory && (safeName.equals(ENTRY_NVRAM_VARS, ignoreCase = true) || safeName.endsWith("_vars.fd", ignoreCase = true)) -> {
                        tempNvramOutFile.parentFile?.mkdirs()
                        FileOutputStream(tempNvramOutFile).use { fos ->
                            zis.copyTo(fos, bufferSize = 64 * 1024)
                        }
                        if (tempNvramOutFile.exists() && tempNvramOutFile.length() > 0L) {
                            extractedNvram = tempNvramOutFile
                        }
                    }
                    !entry.isDirectory && restoredDiskOutDir != null && (safeName.equals(ENTRY_DISK_IMAGE, ignoreCase = true) || safeName.endsWith(".qcow2", ignoreCase = true)) -> {
                        restoredDiskOutDir.mkdirs()
                        val diskOut = File(restoredDiskOutDir, "imported_${System.currentTimeMillis()}_$safeName")
                        FileOutputStream(diskOut).use { fos ->
                            zis.copyTo(fos, bufferSize = 128 * 1024)
                        }
                        if (diskOut.exists() && diskOut.length() > 0L) {
                            extractedDisk = diskOut
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        val json = configJson ?: return SnapVmImportResult(
            success = false,
            error = "Invalid .snapvm archive: missing $ENTRY_CONFIG_JSON"
        )
        return try {
            var vm = deserializeVmFromJson(json)
            extractedDisk?.let { diskFile ->
                val diskUri = Uri.fromFile(diskFile).toString()
                vm = vm.copy(
                    primaryImageUri = diskUri,
                    primaryImageName = diskFile.name,
                    primaryImageSizeBytes = diskFile.length()
                )
            }
            SnapVmImportResult(
                success = true,
                vm = vm,
                restoredNvramTempFile = extractedNvram,
                restoredDiskFile = extractedDisk
            )
        } catch (e: Exception) {
            SnapVmImportResult(
                success = false,
                error = "Failed to parse $ENTRY_CONFIG_JSON: ${e.message ?: e.javaClass.simpleName}"
            )
        }
    }

    fun findPerVmNvramFile(context: Context, vm: VirtualMachineEntity): File? {
        val nvramDir = File(context.filesDir, "nvram")
        val suffix = when (vm.architecture) {
            QemuCommandBuilder.ARCH_AARCH64 -> "aarch64"
            QemuCommandBuilder.ARCH_X86_64 -> "x86_64"
            QemuCommandBuilder.ARCH_I386 -> "i386"
            else -> vm.architecture
        }
        val exact = File(nvramDir, "vm_${vm.id}_${suffix}_vars.fd")
        if (exact.exists() && exact.length() > 0L) return exact
        // Fallback: resolve/locate any matching per-VM vars.fd
        return nvramDir.listFiles { f ->
            f.isFile && f.name.startsWith("vm_${vm.id}_") && f.name.endsWith("_vars.fd") && f.length() > 0L
        }?.firstOrNull()
    }

    fun restoreNvramFileForVm(
        context: Context,
        newVmId: Int,
        architecture: String,
        tempNvramFile: File?
    ): File? {
        if (tempNvramFile == null || !tempNvramFile.exists() || tempNvramFile.length() <= 0L) return null
        val suffix = when (architecture) {
            QemuCommandBuilder.ARCH_AARCH64 -> "aarch64"
            QemuCommandBuilder.ARCH_X86_64 -> "x86_64"
            QemuCommandBuilder.ARCH_I386 -> "i386"
            else -> architecture
        }
        val nvramDir = File(context.filesDir, "nvram").apply { mkdirs() }
        val target = File(nvramDir, "vm_${newVmId}_${suffix}_vars.fd")
        return try {
            tempNvramFile.copyTo(target, overwrite = true)
            tempNvramFile.delete()
            target
        } catch (_: Exception) {
            null
        }
    }

    fun resetPerVmNvramFile(context: Context, vm: VirtualMachineEntity): Boolean {
        val nvramDir = File(context.filesDir, "nvram")
        val suffix = when (vm.architecture) {
            QemuCommandBuilder.ARCH_AARCH64 -> "aarch64"
            QemuCommandBuilder.ARCH_X86_64 -> "x86_64"
            QemuCommandBuilder.ARCH_I386 -> "i386"
            else -> vm.architecture
        }
        var deletedAny = false
        val exact = File(nvramDir, "vm_${vm.id}_${suffix}_vars.fd")
        if (exact.exists() && exact.delete()) deletedAny = true
        nvramDir.listFiles { f ->
            f.isFile && f.name.startsWith("vm_${vm.id}_") && f.name.endsWith("_vars.fd")
        }?.forEach {
            if (it.delete()) deletedAny = true
        }
        return deletedAny
    }

    fun exportVmPackage(
        context: Context,
        vm: VirtualMachineEntity,
        includeDiskImage: Boolean = false,
        safDestinationUri: Uri? = null,
        onProgress: ((Int, String) -> Unit)? = null,
        cancelFlag: AtomicBoolean? = null
    ): SnapVmExportResult {
        val fileName = sanitizeExportFileName(vm.name)
        val nvramFile = findPerVmNvramFile(context, vm)
        val localDir = File(context.filesDir, "exports").apply { mkdirs() }
        val localZip = File(localDir, fileName)

        return try {
            var includedDisk = false
            var diskTotalBytes = vm.primaryImageSizeBytes
            val diskStream: InputStream? = if (includeDiskImage && vm.primaryImageUri.isNotBlank()) {
                try {
                    val uri = Uri.parse(vm.primaryImageUri)
                    if (uri.scheme == "file" || vm.primaryImageUri.startsWith("/")) {
                        val f = File(uri.path ?: vm.primaryImageUri)
                        if (f.exists() && f.isFile) {
                            diskTotalBytes = f.length()
                            FileInputStream(f)
                        } else null
                    } else {
                        context.contentResolver.openInputStream(uri)
                    }
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            if (diskStream != null) includedDisk = true
            val entryDiskName = vm.primaryImageName.takeIf { it.isNotBlank() } ?: ENTRY_DISK_IMAGE

            if (safDestinationUri != null) {
                val includedNvram = diskStream.use { dStream ->
                    context.contentResolver.openOutputStream(safDestinationUri)?.use { out ->
                        writeSnapVmZip(
                            outputStream = out,
                            vm = vm,
                            nvramVarsFile = nvramFile,
                            diskInputStream = dStream,
                            diskEntryName = entryDiskName,
                            diskTotalBytes = diskTotalBytes,
                            onProgress = onProgress,
                            cancelFlag = cancelFlag
                        )
                    } ?: false
                }
                return SnapVmExportResult(
                    success = true,
                    fileName = fileName,
                    displayPath = safDestinationUri.toString(),
                    includedNvram = includedNvram,
                    includedDisk = includedDisk,
                    localShareFile = null,
                    mediaStoreUri = safDestinationUri
                )
            }

            val includedNvram = diskStream.use { dStream ->
                FileOutputStream(localZip).use { fos ->
                    writeSnapVmZip(
                        outputStream = fos,
                        vm = vm,
                        nvramVarsFile = nvramFile,
                        diskInputStream = dStream,
                        diskEntryName = entryDiskName,
                        diskTotalBytes = diskTotalBytes,
                        onProgress = onProgress,
                        cancelFlag = cancelFlag
                    )
                }
            }

            var exportedUri: Uri? = null
            var displayPath = "Download/$EXPORTS_SUBDIR/$fileName"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    val values = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                        put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$EXPORTS_SUBDIR")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                    val resolver = context.contentResolver
                    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (uri != null) {
                        resolver.openOutputStream(uri)?.use { out ->
                            FileInputStream(localZip).use { it.copyTo(out, 64 * 1024) }
                        }
                        values.clear()
                        values.put(MediaStore.Downloads.IS_PENDING, 0)
                        resolver.update(uri, values, null, null)
                        exportedUri = uri
                    } else {
                        displayPath = localZip.absolutePath
                    }
                } catch (_: Exception) {
                    displayPath = localZip.absolutePath
                }
            } else {
                try {
                    @Suppress("DEPRECATION")
                    val downloadsDir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        EXPORTS_SUBDIR
                    ).apply { mkdirs() }
                    val outFile = File(downloadsDir, fileName)
                    localZip.copyTo(outFile, overwrite = true)
                    displayPath = outFile.absolutePath
                } catch (_: Exception) {
                    displayPath = localZip.absolutePath
                }
            }

            SnapVmExportResult(
                success = true,
                fileName = fileName,
                displayPath = displayPath,
                includedNvram = includedNvram,
                includedDisk = includedDisk,
                localShareFile = localZip,
                mediaStoreUri = exportedUri
            )
        } catch (e: Exception) {
            SnapVmExportResult(
                success = false,
                fileName = fileName,
                displayPath = "",
                includedNvram = false,
                error = "Export failed: ${e.message ?: e.javaClass.simpleName}"
            )
        }
    }

    fun importVmPackageFromUri(context: Context, uri: Uri): SnapVmImportResult {
        return try {
            val tempNvram = File(context.cacheDir, "import_nvram_${System.currentTimeMillis()}.fd")
            val disksDir = File(context.filesDir, "disks").apply { mkdirs() }
            context.contentResolver.openInputStream(uri)?.use { input ->
                readSnapVmZip(input, tempNvram, restoredDiskOutDir = disksDir)
            } ?: SnapVmImportResult(success = false, error = "Unable to open selected .snapvm archive")
        } catch (e: Exception) {
            SnapVmImportResult(
                success = false,
                error = "Import failed: ${e.message ?: e.javaClass.simpleName}"
            )
        }
    }
}
