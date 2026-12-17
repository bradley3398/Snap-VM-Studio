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
                put("osFamily", vm.osFamily)
                put("engineType", vm.engineType)
                put("architecture", vm.architecture)
                put("cpuCores", vm.cpuCores)
                put("ramLimitMb", vm.ramLimitMb)
                put("primaryImageUri", vm.primaryImageUri)
                put("primaryImageName", vm.primaryImageName)
                put("primaryImageFormat", vm.primaryImageFormat)
                put("primaryImageSizeBytes", vm.primaryImageSizeBytes)
                put("driverIsoUri", vm.driverIsoUri ?: JSONObject.NULL)
                put("driverIsoName", vm.driverIsoName ?: JSONObject.NULL)
                put("uefiBiosUri", vm.uefiBiosUri ?: JSONObject.NULL)
                put("uefiBiosName", vm.uefiBiosName ?: JSONObject.NULL)
                put("useKvmIfAvailable", vm.useKvmIfAvailable)
                put("displayBackend", vm.displayBackend)
                put("displayPort", vm.displayPort)
                put("virglOpenGlEs", vm.virglOpenGlEs)
                put("turnipZinkEnabled", vm.turnipZinkEnabled)
                put("vGpuEnabled", vm.vGpuEnabled)
                put("gpuAccelMode", vm.gpuAccelMode)
                put("vulkanIcdMode", vm.vulkanIcdMode)
                put("displayResolution", vm.displayResolution)
                put("audioBackend", vm.audioBackend)
                put("audioDevice", vm.audioDevice)
                put("ethernetEnabled", vm.ethernetEnabled)
                put("portForwardRules", vm.portForwardRules)
                put("sharedFolderUri", vm.sharedFolderUri ?: JSONObject.NULL)
                put("sharedFolderName", vm.sharedFolderName ?: JSONObject.NULL)
                put("sharedFolderMode", vm.sharedFolderMode)
                put("bootloaderMode", vm.bootloaderMode)
                put("bootOrder", vm.bootOrder)
                put("bootMenuEnabled", vm.bootMenuEnabled)
                put("biosFirmwareOption", vm.biosFirmwareOption)
                put("kernelUri", vm.kernelUri ?: JSONObject.NULL)
                put("kernelName", vm.kernelName ?: JSONObject.NULL)
                put("initrdUri", vm.initrdUri ?: JSONObject.NULL)
                put("initrdName", vm.initrdName ?: JSONObject.NULL)
                put("dtbUri", vm.dtbUri ?: JSONObject.NULL)
                put("dtbName", vm.dtbName ?: JSONObject.NULL)
                put("kernelCmdline", vm.kernelCmdline)
                put("performancePreset", vm.performancePreset)
                put("tcgTbSizeMb", vm.tcgTbSizeMb)
                put("diskCacheMode", vm.diskCacheMode)
                put("diskAioMode", vm.diskAioMode)
                put("ioThreadEnabled", vm.ioThreadEnabled)
                put("virtioMultiQueue", vm.virtioMultiQueue)
                put("virtioRngEnabled", vm.virtioRngEnabled)
                put("virtioBalloonEnabled", vm.virtioBalloonEnabled)
                put("usbXhciEnabled", vm.usbXhciEnabled)
                put("guestAgentEnabled", vm.guestAgentEnabled)
                put("virtioInputEnabled", vm.virtioInputEnabled)
                put("gicVersion", vm.gicVersion)
                put("rtcHostClock", vm.rtcHostClock)
                put("pinPerformanceCores", vm.pinPerformanceCores)
                put("fastTrimDiscard", vm.fastTrimDiscard)
                put("ramPreallocEnabled", vm.ramPreallocEnabled)
                put("noHpetOnX86", vm.noHpetOnX86)
                put("hyperVEnlightenments", vm.hyperVEnlightenments)
                put("vgaCard", vm.vgaCard)
                put("enable3dAcceleration", vm.enable3dAcceleration)
                put("nicModel", vm.nicModel)
                put("storageController", vm.storageController)
                put("usbController", vm.usbController)
                put("hidDeviceMode", vm.hidDeviceMode)
                put("cpuModel", vm.cpuModel)
                put("nativeSpeedMode", vm.nativeSpeedMode)
                put("tpm2Enabled", vm.tpm2Enabled)
                put("cpuExtraFlags", vm.cpuExtraFlags)
                put("customCliFlags", vm.customCliFlags)
                put("warmBootSnapshotTag", vm.warmBootSnapshotTag)
                put("autoWarmResumeEnabled", vm.autoWarmResumeEnabled)
                put("l2CacheSizeMb", vm.l2CacheSizeMb)
                put("displayRenderScale", vm.displayRenderScale.toDouble())
                put("useUnixSocketVnc", vm.useUnixSocketVnc)
                put("micPassthroughEnabled", vm.micPassthroughEnabled)
                put("gamepadLayoutJson", vm.gamepadLayoutJson ?: JSONObject.NULL)
                put("useCustomTurnipDriver", vm.useCustomTurnipDriver)
                put("useMemfdBackend", vm.useMemfdBackend)
                put("arm64Aarch64Off", vm.arm64Aarch64Off)
                put("virtualDisplayCount", vm.virtualDisplayCount)
                put("ufsWriteBoosterEnabled", vm.ufsWriteBoosterEnabled)
                put("nativeContextGpuEnabled", vm.nativeContextGpuEnabled)
                put("autoCheckpointOnBoot", vm.autoCheckpointOnBoot)
                put("unattendedIsoPath", vm.unattendedIsoPath ?: JSONObject.NULL)
                put("cloudInitIsoPath", vm.cloudInitIsoPath ?: JSONObject.NULL)
                put("luksEncrypted", vm.luksEncrypted)
                put("scheduleEnabled", vm.scheduleEnabled)
                put("scheduledBootHour", vm.scheduledBootHour)
                put("scheduledBootMinute", vm.scheduledBootMinute)
                put("scheduledStopHour", vm.scheduledStopHour)
                put("scheduledStopMinute", vm.scheduledStopMinute)
                put("chargerOnlyMode", vm.chargerOnlyMode)
                put("remoteIsoUrl", vm.remoteIsoUrl ?: JSONObject.NULL)
                put("arm64ShimPath", vm.arm64ShimPath ?: JSONObject.NULL)
                put("audioLatencyMode", vm.audioLatencyMode)
                put("pinnedForWidget", vm.pinnedForWidget)
                put("arm64VectorMode", vm.arm64VectorMode)
                put("experimentalGicV5", vm.experimentalGicV5)
                put("ufsHidEnabled", vm.ufsHidEnabled)
                put("rtcDriftfixSlew", vm.rtcDriftfixSlew)
                put("dynamicMonitorQmpObject", vm.dynamicMonitorQmpObject)
                put("nfsDiskUrl", vm.nfsDiskUrl ?: JSONObject.NULL)
                put("bootSplashImagePath", vm.bootSplashImagePath ?: JSONObject.NULL)
                put("networkProfile", vm.networkProfile)
                put("adBlockDnsEnabled", vm.adBlockDnsEnabled)
                put("pcapCaptureEnabled", vm.pcapCaptureEnabled)
                put("vmcoreinfoEnabled", vm.vmcoreinfoEnabled)
                put("vmFolderTag", vm.vmFolderTag)
                put("startupChimeId", vm.startupChimeId)
                put("biometricLocked", vm.biometricLocked)
                put("dxvkHudEnabled", vm.dxvkHudEnabled)
                put("fexTsoMode", vm.fexTsoMode)
                put("wineEsyncEnabled", vm.wineEsyncEnabled)
                put("lastQuickSnapshotTag", vm.lastQuickSnapshotTag)
                put("dexDisplayWidth", vm.dexDisplayWidth)
                put("dexDisplayHeight", vm.dexDisplayHeight)
                put("externalControllerMode", vm.externalControllerMode)
                put("fastRdpMode", vm.fastRdpMode)
                put("headlessNoVnc", vm.headlessNoVnc)
                put("qcow2ClusterSizeKb", vm.qcow2ClusterSizeKb)
                put("qcow2L2Cache32Mb", vm.qcow2L2Cache32Mb)
                put("madvHugepageEnabled", vm.madvHugepageEnabled)
                put("userspaceExecutionMode", vm.userspaceExecutionMode)
                put("box64DynarecPreset", vm.box64DynarecPreset)
                put("box64DynaCacheEnabled", vm.box64DynaCacheEnabled)
                put("box64DynaCacheLimitMb", vm.box64DynaCacheLimitMb)
                put("fexSmcChecksMode", vm.fexSmcChecksMode)
                put("fexHideHypervisorBit", vm.fexHideHypervisorBit)
                put("fexDiskCacheEnabled", vm.fexDiskCacheEnabled)
                put("fexOryonRdseedFix", vm.fexOryonRdseedFix)
                put("ntsyncAndroidEnabled", vm.ntsyncAndroidEnabled)
                put("ntsyncSpinIters", vm.ntsyncSpinIters)
                put("wine1122AvxWoW64MapEnabled", vm.wine1122AvxWoW64MapEnabled)
                put("wine1123WaylandWin32uSwapchain", vm.wine1123WaylandWin32uSwapchain)
                put("containerDisplayBackend", vm.containerDisplayBackend)
                put("forceSsbsEnabled", vm.forceSsbsEnabled)
                put("dxvkPresetMode", vm.dxvkPresetMode)
                put("dxvkLatencySleepEnabled", vm.dxvkLatencySleepEnabled)
                put("dxvkMinSwapchainLatencyEnabled", vm.dxvkMinSwapchainLatencyEnabled)
                put("vkd3dNonBlockingFencePolling", vm.vkd3dNonBlockingFencePolling)
                put("adrenoDriverMode", vm.adrenoDriverMode)
                put("tuDebugSysmemEnabled", vm.tuDebugSysmemEnabled)
                put("wrapperBlitEnabled", vm.wrapperBlitEnabled)
                put("tuDebugNoLrzEnabled", vm.tuDebugNoLrzEnabled)
                put("disableSoftwareBcn", vm.disableSoftwareBcn)
                put("displayUpscalerMode", vm.displayUpscalerMode)
                put("guestRenderResolutionScale", vm.guestRenderResolutionScale)
                put("targetGuestRefreshRateHz", vm.targetGuestRefreshRateHz)
                put("aaudioMmapExclusive", vm.aaudioMmapExclusive)
                put("launcherLowRamMode", vm.launcherLowRamMode)
                put("sharedBaseThinContainerEnabled", vm.sharedBaseThinContainerEnabled)
                put("hardwareMouseCaptureEnabled", vm.hardwareMouseCaptureEnabled)
                put("wineEnvironmentType", vm.wineEnvironmentType)
                put("hostToGuestClipboardSyncEnabled", vm.hostToGuestClipboardSyncEnabled)
                put("gameStateUninterruptibleMode", vm.gameStateUninterruptibleMode)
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

    private fun JSONObject.optNullableString(key: String, fallback: String?): String? {
        if (!has(key) || isNull(key)) return fallback
        return optString(key).takeIf { it.isNotEmpty() }
    }

    fun parseManifestJson(manifestJson: JSONObject, templateVm: VirtualMachineEntity = DEFAULT_TEMPLATE_VM): ImportedSnapVmArchive {
        val schemaVersion = manifestJson.optInt("schemaVersion", CURRENT_SCHEMA_VERSION)
        val exportedAtMs = manifestJson.optLong("exportedAtMs", 0L)
        val vmObj = manifestJson.optJSONObject("vm") ?: JSONObject()

        val restored = templateVm.copy(
            name = vmObj.optString("name", templateVm.name),
            osFamily = vmObj.optString("osFamily", templateVm.osFamily),
            engineType = vmObj.optString("engineType", templateVm.engineType),
            architecture = vmObj.optString("architecture", templateVm.architecture),
            cpuCores = vmObj.optInt("cpuCores", templateVm.cpuCores),
            ramLimitMb = vmObj.optInt("ramLimitMb", templateVm.ramLimitMb),
            primaryImageUri = vmObj.optString("primaryImageUri", templateVm.primaryImageUri),
            primaryImageName = vmObj.optString("primaryImageName", templateVm.primaryImageName),
            primaryImageFormat = vmObj.optString("primaryImageFormat", templateVm.primaryImageFormat),
            primaryImageSizeBytes = vmObj.optLong("primaryImageSizeBytes", templateVm.primaryImageSizeBytes),
            driverIsoUri = vmObj.optNullableString("driverIsoUri", templateVm.driverIsoUri),
            driverIsoName = vmObj.optNullableString("driverIsoName", templateVm.driverIsoName),
            uefiBiosUri = vmObj.optNullableString("uefiBiosUri", templateVm.uefiBiosUri),
            uefiBiosName = vmObj.optNullableString("uefiBiosName", templateVm.uefiBiosName),
            useKvmIfAvailable = vmObj.optBoolean("useKvmIfAvailable", templateVm.useKvmIfAvailable),
            displayBackend = vmObj.optString("displayBackend", templateVm.displayBackend),
            displayPort = vmObj.optInt("displayPort", templateVm.displayPort),
            virglOpenGlEs = vmObj.optBoolean("virglOpenGlEs", templateVm.virglOpenGlEs),
            turnipZinkEnabled = vmObj.optBoolean("turnipZinkEnabled", templateVm.turnipZinkEnabled),
            vGpuEnabled = vmObj.optBoolean("vGpuEnabled", templateVm.vGpuEnabled),
            gpuAccelMode = vmObj.optString("gpuAccelMode", templateVm.gpuAccelMode),
            vulkanIcdMode = vmObj.optString("vulkanIcdMode", templateVm.vulkanIcdMode),
            displayResolution = vmObj.optString("displayResolution", templateVm.displayResolution),
            audioBackend = vmObj.optString("audioBackend", templateVm.audioBackend),
            audioDevice = vmObj.optString("audioDevice", templateVm.audioDevice),
            ethernetEnabled = vmObj.optBoolean("ethernetEnabled", templateVm.ethernetEnabled),
            portForwardRules = vmObj.optString("portForwardRules", templateVm.portForwardRules),
            sharedFolderUri = vmObj.optNullableString("sharedFolderUri", templateVm.sharedFolderUri),
            sharedFolderName = vmObj.optNullableString("sharedFolderName", templateVm.sharedFolderName),
            sharedFolderMode = vmObj.optString("sharedFolderMode", templateVm.sharedFolderMode),
            bootloaderMode = vmObj.optString("bootloaderMode", templateVm.bootloaderMode),
            bootOrder = vmObj.optString("bootOrder", templateVm.bootOrder),
            bootMenuEnabled = vmObj.optBoolean("bootMenuEnabled", templateVm.bootMenuEnabled),
            biosFirmwareOption = vmObj.optString("biosFirmwareOption", templateVm.biosFirmwareOption),
            kernelUri = vmObj.optNullableString("kernelUri", templateVm.kernelUri),
            kernelName = vmObj.optNullableString("kernelName", templateVm.kernelName),
            initrdUri = vmObj.optNullableString("initrdUri", templateVm.initrdUri),
            initrdName = vmObj.optNullableString("initrdName", templateVm.initrdName),
            dtbUri = vmObj.optNullableString("dtbUri", templateVm.dtbUri),
            dtbName = vmObj.optNullableString("dtbName", templateVm.dtbName),
            kernelCmdline = vmObj.optString("kernelCmdline", templateVm.kernelCmdline),
            performancePreset = vmObj.optString("performancePreset", templateVm.performancePreset),
            tcgTbSizeMb = vmObj.optInt("tcgTbSizeMb", templateVm.tcgTbSizeMb),
            diskCacheMode = vmObj.optString("diskCacheMode", templateVm.diskCacheMode),
            diskAioMode = vmObj.optString("diskAioMode", templateVm.diskAioMode),
            ioThreadEnabled = vmObj.optBoolean("ioThreadEnabled", templateVm.ioThreadEnabled),
            virtioMultiQueue = vmObj.optBoolean("virtioMultiQueue", templateVm.virtioMultiQueue),
            virtioRngEnabled = vmObj.optBoolean("virtioRngEnabled", templateVm.virtioRngEnabled),
            virtioBalloonEnabled = vmObj.optBoolean("virtioBalloonEnabled", templateVm.virtioBalloonEnabled),
            usbXhciEnabled = vmObj.optBoolean("usbXhciEnabled", templateVm.usbXhciEnabled),
            guestAgentEnabled = vmObj.optBoolean("guestAgentEnabled", templateVm.guestAgentEnabled),
            virtioInputEnabled = vmObj.optBoolean("virtioInputEnabled", templateVm.virtioInputEnabled),
            gicVersion = vmObj.optInt("gicVersion", templateVm.gicVersion),
            rtcHostClock = vmObj.optBoolean("rtcHostClock", templateVm.rtcHostClock),
            pinPerformanceCores = vmObj.optBoolean("pinPerformanceCores", templateVm.pinPerformanceCores),
            fastTrimDiscard = vmObj.optBoolean("fastTrimDiscard", templateVm.fastTrimDiscard),
            ramPreallocEnabled = vmObj.optBoolean("ramPreallocEnabled", templateVm.ramPreallocEnabled),
            noHpetOnX86 = vmObj.optBoolean("noHpetOnX86", templateVm.noHpetOnX86),
            hyperVEnlightenments = vmObj.optBoolean("hyperVEnlightenments", templateVm.hyperVEnlightenments),
            vgaCard = vmObj.optString("vgaCard", templateVm.vgaCard),
            enable3dAcceleration = vmObj.optBoolean("enable3dAcceleration", templateVm.enable3dAcceleration),
            nicModel = vmObj.optString("nicModel", templateVm.nicModel),
            storageController = vmObj.optString("storageController", templateVm.storageController),
            usbController = vmObj.optString("usbController", templateVm.usbController),
            hidDeviceMode = vmObj.optString("hidDeviceMode", templateVm.hidDeviceMode),
            cpuModel = vmObj.optString("cpuModel", templateVm.cpuModel),
            nativeSpeedMode = vmObj.optBoolean("nativeSpeedMode", templateVm.nativeSpeedMode),
            tpm2Enabled = vmObj.optBoolean("tpm2Enabled", templateVm.tpm2Enabled),
            cpuExtraFlags = vmObj.optString("cpuExtraFlags", templateVm.cpuExtraFlags),
            customCliFlags = vmObj.optString("customCliFlags", templateVm.customCliFlags),
            warmBootSnapshotTag = vmObj.optString("warmBootSnapshotTag", templateVm.warmBootSnapshotTag),
            autoWarmResumeEnabled = vmObj.optBoolean("autoWarmResumeEnabled", templateVm.autoWarmResumeEnabled),
            l2CacheSizeMb = vmObj.optInt("l2CacheSizeMb", templateVm.l2CacheSizeMb),
            displayRenderScale = vmObj.optDouble("displayRenderScale", templateVm.displayRenderScale.toDouble()).toFloat(),
            useUnixSocketVnc = vmObj.optBoolean("useUnixSocketVnc", templateVm.useUnixSocketVnc),
            micPassthroughEnabled = vmObj.optBoolean("micPassthroughEnabled", templateVm.micPassthroughEnabled),
            gamepadLayoutJson = vmObj.optNullableString("gamepadLayoutJson", templateVm.gamepadLayoutJson),
            useCustomTurnipDriver = vmObj.optBoolean("useCustomTurnipDriver", templateVm.useCustomTurnipDriver),
            useMemfdBackend = vmObj.optBoolean("useMemfdBackend", templateVm.useMemfdBackend),
            arm64Aarch64Off = vmObj.optBoolean("arm64Aarch64Off", templateVm.arm64Aarch64Off),
            virtualDisplayCount = vmObj.optInt("virtualDisplayCount", templateVm.virtualDisplayCount),
            ufsWriteBoosterEnabled = vmObj.optBoolean("ufsWriteBoosterEnabled", templateVm.ufsWriteBoosterEnabled),
            nativeContextGpuEnabled = vmObj.optBoolean("nativeContextGpuEnabled", templateVm.nativeContextGpuEnabled),
            autoCheckpointOnBoot = vmObj.optBoolean("autoCheckpointOnBoot", templateVm.autoCheckpointOnBoot),
            unattendedIsoPath = vmObj.optNullableString("unattendedIsoPath", templateVm.unattendedIsoPath),
            cloudInitIsoPath = vmObj.optNullableString("cloudInitIsoPath", templateVm.cloudInitIsoPath),
            luksEncrypted = vmObj.optBoolean("luksEncrypted", templateVm.luksEncrypted),
            scheduleEnabled = vmObj.optBoolean("scheduleEnabled", templateVm.scheduleEnabled),
            scheduledBootHour = vmObj.optInt("scheduledBootHour", templateVm.scheduledBootHour),
            scheduledBootMinute = vmObj.optInt("scheduledBootMinute", templateVm.scheduledBootMinute),
            scheduledStopHour = vmObj.optInt("scheduledStopHour", templateVm.scheduledStopHour),
            scheduledStopMinute = vmObj.optInt("scheduledStopMinute", templateVm.scheduledStopMinute),
            chargerOnlyMode = vmObj.optBoolean("chargerOnlyMode", templateVm.chargerOnlyMode),
            remoteIsoUrl = vmObj.optNullableString("remoteIsoUrl", templateVm.remoteIsoUrl),
            arm64ShimPath = vmObj.optNullableString("arm64ShimPath", templateVm.arm64ShimPath),
            audioLatencyMode = vmObj.optString("audioLatencyMode", templateVm.audioLatencyMode),
            pinnedForWidget = vmObj.optBoolean("pinnedForWidget", templateVm.pinnedForWidget),
            arm64VectorMode = vmObj.optString("arm64VectorMode", templateVm.arm64VectorMode),
            experimentalGicV5 = vmObj.optBoolean("experimentalGicV5", templateVm.experimentalGicV5),
            ufsHidEnabled = vmObj.optBoolean("ufsHidEnabled", templateVm.ufsHidEnabled),
            rtcDriftfixSlew = vmObj.optBoolean("rtcDriftfixSlew", templateVm.rtcDriftfixSlew),
            dynamicMonitorQmpObject = vmObj.optBoolean("dynamicMonitorQmpObject", templateVm.dynamicMonitorQmpObject),
            nfsDiskUrl = vmObj.optNullableString("nfsDiskUrl", templateVm.nfsDiskUrl),
            bootSplashImagePath = vmObj.optNullableString("bootSplashImagePath", templateVm.bootSplashImagePath),
            networkProfile = vmObj.optString("networkProfile", templateVm.networkProfile),
            adBlockDnsEnabled = vmObj.optBoolean("adBlockDnsEnabled", templateVm.adBlockDnsEnabled),
            pcapCaptureEnabled = vmObj.optBoolean("pcapCaptureEnabled", templateVm.pcapCaptureEnabled),
            vmcoreinfoEnabled = vmObj.optBoolean("vmcoreinfoEnabled", templateVm.vmcoreinfoEnabled),
            vmFolderTag = vmObj.optString("vmFolderTag", templateVm.vmFolderTag),
            startupChimeId = vmObj.optString("startupChimeId", templateVm.startupChimeId),
            biometricLocked = vmObj.optBoolean("biometricLocked", templateVm.biometricLocked),
            dxvkHudEnabled = vmObj.optBoolean("dxvkHudEnabled", templateVm.dxvkHudEnabled),
            fexTsoMode = vmObj.optString("fexTsoMode", templateVm.fexTsoMode),
            wineEsyncEnabled = vmObj.optBoolean("wineEsyncEnabled", templateVm.wineEsyncEnabled),
            lastQuickSnapshotTag = vmObj.optString("lastQuickSnapshotTag", templateVm.lastQuickSnapshotTag),
            dexDisplayWidth = vmObj.optInt("dexDisplayWidth", templateVm.dexDisplayWidth),
            dexDisplayHeight = vmObj.optInt("dexDisplayHeight", templateVm.dexDisplayHeight),
            externalControllerMode = vmObj.optBoolean("externalControllerMode", templateVm.externalControllerMode),
            fastRdpMode = vmObj.optBoolean("fastRdpMode", templateVm.fastRdpMode),
            headlessNoVnc = vmObj.optBoolean("headlessNoVnc", templateVm.headlessNoVnc),
            qcow2ClusterSizeKb = vmObj.optInt("qcow2ClusterSizeKb", templateVm.qcow2ClusterSizeKb),
            qcow2L2Cache32Mb = vmObj.optBoolean("qcow2L2Cache32Mb", templateVm.qcow2L2Cache32Mb),
            madvHugepageEnabled = vmObj.optBoolean("madvHugepageEnabled", templateVm.madvHugepageEnabled),
            userspaceExecutionMode = vmObj.optString("userspaceExecutionMode", templateVm.userspaceExecutionMode),
            box64DynarecPreset = vmObj.optString("box64DynarecPreset", templateVm.box64DynarecPreset),
            box64DynaCacheEnabled = vmObj.optBoolean("box64DynaCacheEnabled", templateVm.box64DynaCacheEnabled),
            box64DynaCacheLimitMb = vmObj.optInt("box64DynaCacheLimitMb", templateVm.box64DynaCacheLimitMb),
            fexSmcChecksMode = vmObj.optString("fexSmcChecksMode", templateVm.fexSmcChecksMode),
            fexHideHypervisorBit = vmObj.optBoolean("fexHideHypervisorBit", templateVm.fexHideHypervisorBit),
            fexDiskCacheEnabled = vmObj.optBoolean("fexDiskCacheEnabled", templateVm.fexDiskCacheEnabled),
            fexOryonRdseedFix = vmObj.optBoolean("fexOryonRdseedFix", templateVm.fexOryonRdseedFix),
            ntsyncAndroidEnabled = vmObj.optBoolean("ntsyncAndroidEnabled", templateVm.ntsyncAndroidEnabled),
            ntsyncSpinIters = vmObj.optInt("ntsyncSpinIters", templateVm.ntsyncSpinIters),
            wine1122AvxWoW64MapEnabled = vmObj.optBoolean("wine1122AvxWoW64MapEnabled", templateVm.wine1122AvxWoW64MapEnabled),
            wine1123WaylandWin32uSwapchain = vmObj.optBoolean("wine1123WaylandWin32uSwapchain", templateVm.wine1123WaylandWin32uSwapchain),
            containerDisplayBackend = vmObj.optString("containerDisplayBackend", templateVm.containerDisplayBackend),
            forceSsbsEnabled = vmObj.optBoolean("forceSsbsEnabled", templateVm.forceSsbsEnabled),
            dxvkPresetMode = vmObj.optString("dxvkPresetMode", templateVm.dxvkPresetMode),
            dxvkLatencySleepEnabled = vmObj.optBoolean("dxvkLatencySleepEnabled", templateVm.dxvkLatencySleepEnabled),
            dxvkMinSwapchainLatencyEnabled = vmObj.optBoolean("dxvkMinSwapchainLatencyEnabled", templateVm.dxvkMinSwapchainLatencyEnabled),
            vkd3dNonBlockingFencePolling = vmObj.optBoolean("vkd3dNonBlockingFencePolling", templateVm.vkd3dNonBlockingFencePolling),
            adrenoDriverMode = vmObj.optString("adrenoDriverMode", templateVm.adrenoDriverMode),
            tuDebugSysmemEnabled = vmObj.optBoolean("tuDebugSysmemEnabled", templateVm.tuDebugSysmemEnabled),
            wrapperBlitEnabled = vmObj.optBoolean("wrapperBlitEnabled", templateVm.wrapperBlitEnabled),
            tuDebugNoLrzEnabled = vmObj.optBoolean("tuDebugNoLrzEnabled", templateVm.tuDebugNoLrzEnabled),
            disableSoftwareBcn = vmObj.optBoolean("disableSoftwareBcn", templateVm.disableSoftwareBcn),
            displayUpscalerMode = vmObj.optString("displayUpscalerMode", templateVm.displayUpscalerMode),
            guestRenderResolutionScale = vmObj.optString("guestRenderResolutionScale", templateVm.guestRenderResolutionScale),
            targetGuestRefreshRateHz = vmObj.optInt("targetGuestRefreshRateHz", templateVm.targetGuestRefreshRateHz),
            aaudioMmapExclusive = vmObj.optBoolean("aaudioMmapExclusive", templateVm.aaudioMmapExclusive),
            launcherLowRamMode = vmObj.optBoolean("launcherLowRamMode", templateVm.launcherLowRamMode),
            sharedBaseThinContainerEnabled = vmObj.optBoolean("sharedBaseThinContainerEnabled", templateVm.sharedBaseThinContainerEnabled),
            hardwareMouseCaptureEnabled = vmObj.optBoolean("hardwareMouseCaptureEnabled", templateVm.hardwareMouseCaptureEnabled),
            wineEnvironmentType = vmObj.optString("wineEnvironmentType", templateVm.wineEnvironmentType),
            hostToGuestClipboardSyncEnabled = vmObj.optBoolean("hostToGuestClipboardSyncEnabled", templateVm.hostToGuestClipboardSyncEnabled),
            gameStateUninterruptibleMode = vmObj.optBoolean("gameStateUninterruptibleMode", templateVm.gameStateUninterruptibleMode)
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
        val canonicalExtractRoot = extractOverridesDir?.apply { mkdirs() }?.canonicalFile

        ZipInputStream(FileInputStream(archiveFile)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val normalized = entry.name.replace('\\', '/').trimStart('/')
                if (normalized.isBlank() || normalized.split('/').any { it == ".." }) {
                    throw SecurityException("Blocked Zip-Slip archive entry: ${entry.name}")
                }
                bundledFiles.add(normalized)
                if (normalized == MANIFEST_ENTRY_NAME) {
                    val content = zis.readBytes().toString(Charsets.UTF_8)
                    manifestJson = JSONObject(content)
                } else if (canonicalExtractRoot != null && !entry.isDirectory) {
                    val leafName = normalized.substringAfterLast('/')
                    if (leafName.isBlank() || leafName == "." || leafName == "..") {
                        throw SecurityException("Blocked invalid archive file name: ${entry.name}")
                    }
                    val outFile = File(canonicalExtractRoot, leafName)
                    val canonicalOut = outFile.canonicalFile
                    if (canonicalOut != canonicalExtractRoot &&
                        !canonicalOut.path.startsWith(canonicalExtractRoot.path + File.separator)
                    ) {
                        throw SecurityException("Blocked Zip-Slip destination escape: ${entry.name}")
                    }
                    outFile.parentFile?.mkdirs()
                    ContainerLockManager.unlinkBeforeWrite(outFile)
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
