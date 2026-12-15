package com.ruralerides.snapvm.engine

/**
 * Recommends safest high-performance VM hardware defaults based on the phone's detected RAM
 * (capped at ~50% of host RAM), big/prime core count, KVM/AVF availability, and detected GPU
 * (Adreno Turnip/VirGL vs Standard VGA on non-Adreno GPUs).
 */
data class RecommendedVmHardware(
    val ramLimitMb: Int,
    val cpuCores: Int,
    val tcgTbSizeMb: Int,
    val useKvmIfAvailable: Boolean,
    val gpuAccelMode: String,
    val virglOpenGlEs: Boolean,
    val enable3dAcceleration: Boolean,
    val useCustomTurnipDriver: Boolean,
    val vulkanIcdMode: String,
    val vgaCard: String,
    val storageController: String,
    val fastTrimDiscard: Boolean,
    val summaryLine: String
)

object HardwareAutoRecommender {

    fun recommendDefaults(
        hostSpecs: HostSystemSpecs,
        preFlight: QemuPreFlightStatus,
        gpuProbe: HostGpuProbeResult = VulkanDriverManager.probeHostGpu(),
        osFamily: String = "Windows",
        architecture: String = QemuCommandBuilder.ARCH_AARCH64
    ): RecommendedVmHardware {
        val totalRamMb = if (hostSpecs.totalRamMb > 0) hostSpecs.totalRamMb else 4096
        // Cap at ~50% of host RAM snapped to clean 512 MB increments
        val fiftyPercent = (totalRamMb * 0.50).toInt()
        val snappedRam = ((fiftyPercent / 512) * 512).coerceIn(1024, 8192)

        val coreCount = if (hostSpecs.cpuCoreCount > 0) hostSpecs.cpuCoreCount else Runtime.getRuntime().availableProcessors()
        val bigCoreCount = hostSpecs.cpuMaxFreqMhzByCore.count { (_, freq) ->
            val maxFreq = hostSpecs.cpuMaxFreqMhzByCore.maxOfOrNull { it.second } ?: 0
            maxFreq > 0 && freq >= (maxFreq * 0.72).toInt()
        }
        val recCores = when {
            preFlight.kvmAccessible -> coreCount.coerceIn(2, 6)
            bigCoreCount in 2..6 -> bigCoreCount
            coreCount >= 8 -> 4
            coreCount >= 4 -> 3
            else -> 2
        }

        val recTbMb = when {
            totalRamMb >= 10240 -> 1024
            totalRamMb >= 6144 -> 512
            else -> 256
        }

        val isAdreno = gpuProbe.family.supportsTurnip
        val isArm64 = architecture.equals(QemuCommandBuilder.ARCH_AARCH64, ignoreCase = true)
        val isI386 = architecture.equals(QemuCommandBuilder.ARCH_I386, ignoreCase = true)
        val isWindows = osFamily.equals("Windows", ignoreCase = true)

        val (gpuMode, virglOn, accel3dOn, useTurnip, icdMode, vgaCard) = when {
            isArm64 && isWindows -> {
                // Windows 11 ARM64 requires linear framebuffer `ramfb` for bootmgfw / BasicDisplay safety
                GpuTuple("VIRTIO_2D", false, false, false, "ANDROID_SYSTEM", "ramfb")
            }
            isWindows -> {
                // Windows x64/x86 installers lack inbox VirtIO-GL 3D WDDM drivers; start with inbox-safe std VGA
                GpuTuple("VIRTIO_2D", false, false, false, "ANDROID_SYSTEM", "std")
            }
            isAdreno -> {
                val card = if (isArm64) "virtio-gpu-gl-pci" else "virtio-vga-gl"
                GpuTuple("VIRGL_OPENGL_ES", true, true, true, "ADRENO_TURNIP", card)
            }
            else -> {
                val card = if (isArm64) "virtio-gpu-pci" else "std"
                GpuTuple("VIRTIO_2D", false, false, false, "ANDROID_SYSTEM", card)
            }
        }

        val storageCtrl = when {
            isWindows && isArm64 -> "nvme"
            isWindows && isI386 -> "ide"
            isWindows -> "nvme"
            else -> "virtio-blk"
        }

        val summary = buildString {
            append("${snappedRam} MB RAM (50% of ${totalRamMb} MB) • $recCores vCPU")
            if (preFlight.kvmAccessible) append(" • KVM Ready")
            append(" • ")
            if (isAdreno && !isWindows) {
                append("${gpuProbe.family.label.substringBefore(' ')} Turnip+VirGL")
            } else if (isArm64 && isWindows) {
                append("Win11 ARM64 ramfb + NVMe + PAuth")
            } else if (isWindows) {
                append("Win ${if (isI386) "x86" else "x64"} Inbox StdVGA + ${storageCtrl.uppercase()}")
            } else {
                append("Standard VGA (${gpuProbe.family.label.substringBefore(' ')})")
            }
        }

        return RecommendedVmHardware(
            ramLimitMb = snappedRam,
            cpuCores = recCores,
            tcgTbSizeMb = recTbMb,
            useKvmIfAvailable = preFlight.kvmAccessible,
            gpuAccelMode = gpuMode,
            virglOpenGlEs = virglOn,
            enable3dAcceleration = accel3dOn,
            useCustomTurnipDriver = useTurnip,
            vulkanIcdMode = icdMode,
            vgaCard = vgaCard,
            storageController = storageCtrl,
            fastTrimDiscard = true,
            summaryLine = summary
        )
    }

    private data class GpuTuple(
        val mode: String,
        val virgl: Boolean,
        val accel3d: Boolean,
        val customTurnip: Boolean,
        val icdMode: String,
        val vgaCard: String
    )
}
