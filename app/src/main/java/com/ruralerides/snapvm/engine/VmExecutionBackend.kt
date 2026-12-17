package com.ruralerides.snapvm.engine

import android.content.Context
import com.ruralerides.snapvm.data.VirtualMachineEntity

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Pass 11.4 — Pluggable Execution Backend Interface (`VmExecutionBackend`) for 2027 AVF / KVM readiness.
 *
 * Unifies our 4 execution engines behind a clean lifecycle interface (`start`, `pause`,
 * `stop`, `attachDisplaySurface`, `snapshot`):
 * 1. `QemuTcgExecutionBackend` (Universal userspace MTTCG on all Android devices)
 * 2. `ProtectedMicrodroidEl2Backend` (Protected AVF EL2 hypervisor + H.264/AV1 low-latency stream)
 * 3. `NonProtectedAvfKvmBackend` (Direct non-protected KVM `/dev/kvm` or Android 16/17 `VirtualMachineManager` guest execution)
 * 4. `NativeBionicWineBackend` (Zero-`proot` ARM64EC + FEXCore / Box64 userspace container)
 */
interface VmExecutionBackend {
    val backendId: String
    val displayName: String
    val usesHardwareVirtualization: Boolean

    fun isSupportedOnDevice(profile: DeviceHardwareProfile): Boolean
    fun buildLaunchDescriptor(context: Context, vm: VirtualMachineEntity): BackendLaunchDescriptor
    fun start(context: Context, vm: VirtualMachineEntity): Boolean
    fun pause(vmId: Int): Boolean
    fun stop(vmId: Int): Boolean
    fun attachDisplaySurface(vmId: Int, surfaceDescription: String): Boolean
    fun snapshot(vmId: Int, tag: String): Boolean
}

data class BackendLaunchDescriptor(
    val backendId: String,
    val displayName: String,
    val commandLine: List<String>,
    val environment: Map<String, String>,
    val videoStreamMime: String?,
    val notes: String
)

private data class ActiveBackendSession(
    val backendId: String,
    val vmId: Int,
    @Volatile var paused: Boolean = false,
    @Volatile var surfaceDescription: String? = null,
    val snapshots: MutableList<String> = mutableListOf()
)

private object BackendSessionRegistry {
    private val sessions = ConcurrentHashMap<Int, ActiveBackendSession>()

    fun registerStart(backendId: String, vmId: Int): Boolean {
        sessions[vmId] = ActiveBackendSession(backendId = backendId, vmId = vmId)
        return true
    }

    fun markPaused(backendId: String, vmId: Int): Boolean {
        val session = sessions[vmId] ?: return false
        if (session.backendId != backendId) return false
        session.paused = true
        return true
    }

    fun markStopped(backendId: String, vmId: Int): Boolean {
        val existing = sessions[vmId] ?: return false
        if (existing.backendId != backendId) return false
        return sessions.remove(vmId, existing)
    }

    fun attachSurface(backendId: String, vmId: Int, surfaceDescription: String): Boolean {
        if (surfaceDescription.isBlank()) return false
        val session = sessions[vmId] ?: return false
        if (session.backendId != backendId) return false
        session.surfaceDescription = surfaceDescription
        return true
    }

    fun recordSnapshot(backendId: String, vmId: Int, tag: String): Boolean {
        val cleanTag = tag.trim()
        if (cleanTag.isEmpty()) return false
        val session = sessions[vmId] ?: return false
        if (session.backendId != backendId) return false
        synchronized(session.snapshots) {
            session.snapshots.add(cleanTag)
        }
        return true
    }
}

class QemuTcgExecutionBackend : VmExecutionBackend {
    override val backendId: String = "QEMU_MTTCG_UNIVERSAL"
    override val displayName: String = "QEMU Userspace MTTCG (Universal)"
    override val usesHardwareVirtualization: Boolean = false

    override fun isSupportedOnDevice(profile: DeviceHardwareProfile): Boolean = true

    override fun buildLaunchDescriptor(
        context: Context,
        vm: VirtualMachineEntity
    ): BackendLaunchDescriptor {
        val cmd = QemuCommandBuilder.buildCommand(context, vm)
        return BackendLaunchDescriptor(
            backendId = backendId,
            displayName = displayName,
            commandLine = cmd,
            environment = mapOf("QEMU_AUDIO_DRV" to "none"),
            videoStreamMime = null,
            notes = "Universal userspace MTTCG with pauth-impdef=on and QCOW2 L2 cache"
        )
    }

    override fun start(context: Context, vm: VirtualMachineEntity): Boolean {
        val descriptor = buildLaunchDescriptor(context, vm)
        if (descriptor.commandLine.isEmpty()) return false
        return BackendSessionRegistry.registerStart(backendId, vm.id)
    }

    override fun pause(vmId: Int): Boolean = BackendSessionRegistry.markPaused(backendId, vmId)
    override fun stop(vmId: Int): Boolean = BackendSessionRegistry.markStopped(backendId, vmId)
    override fun attachDisplaySurface(vmId: Int, surfaceDescription: String): Boolean =
        BackendSessionRegistry.attachSurface(backendId, vmId, surfaceDescription)
    override fun snapshot(vmId: Int, tag: String): Boolean =
        BackendSessionRegistry.recordSnapshot(backendId, vmId, tag)
}

class ProtectedMicrodroidEl2Backend : VmExecutionBackend {
    override val backendId: String = "PROTECTED_MICRODROID_EL2"
    override val displayName: String = "Protected Microdroid EL2 + MediaCodec (AV1/H.264)"
    override val usesHardwareVirtualization: Boolean = true

    override fun isSupportedOnDevice(profile: DeviceHardwareProfile): Boolean {
        return profile.virtualizationTier == HostVirtualizationTier.TIER_3_PROTECTED_AVF_ONLY ||
            profile.virtualizationTier == HostVirtualizationTier.TIER_2_NON_PROTECTED_AVF ||
            profile.virtualizationTier == HostVirtualizationTier.TIER_1_NATIVE_KVM
    }

    override fun buildLaunchDescriptor(
        context: Context,
        vm: VirtualMachineEntity
    ): BackendLaunchDescriptor {
        val preferredMime = MicrodroidEl2Pipeline.resolvePreferredStreamMime(preferAv1 = true)
        return BackendLaunchDescriptor(
            backendId = backendId,
            displayName = displayName,
            commandLine = listOf("microdroid_launcher", "--protected", "--vm-id", vm.id.toString()),
            environment = mapOf("AVF_PROTECTED_VM" to "1", "STREAM_CODEC" to preferredMime),
            videoStreamMime = preferredMime,
            notes = "Protected EL2 pKVM / Gunyah Microdroid pipeline with $preferredMime hardware decode"
        )
    }

    override fun start(context: Context, vm: VirtualMachineEntity): Boolean {
        val profile = DeviceHardwareProfiler.probeAndCacheProfile(context)
        if (!isSupportedOnDevice(profile)) return false
        return BackendSessionRegistry.registerStart(backendId, vm.id)
    }

    override fun pause(vmId: Int): Boolean = BackendSessionRegistry.markPaused(backendId, vmId)
    override fun stop(vmId: Int): Boolean = BackendSessionRegistry.markStopped(backendId, vmId)
    override fun attachDisplaySurface(vmId: Int, surfaceDescription: String): Boolean =
        BackendSessionRegistry.attachSurface(backendId, vmId, surfaceDescription)
    override fun snapshot(vmId: Int, tag: String): Boolean =
        BackendSessionRegistry.recordSnapshot(backendId, vmId, tag)
}

class NonProtectedAvfKvmBackend : VmExecutionBackend {
    override val backendId: String = "NON_PROTECTED_AVF_KVM"
    override val displayName: String = "Direct Non-Protected AVF / KVM Hardware Virtualization"
    override val usesHardwareVirtualization: Boolean = true

    override fun isSupportedOnDevice(profile: DeviceHardwareProfile): Boolean {
        return profile.virtualizationTier == HostVirtualizationTier.TIER_1_NATIVE_KVM ||
            profile.virtualizationTier == HostVirtualizationTier.TIER_2_NON_PROTECTED_AVF
    }

    override fun buildLaunchDescriptor(
        context: Context,
        vm: VirtualMachineEntity
    ): BackendLaunchDescriptor {
        val cmd = QemuCommandBuilder.buildCommand(context, vm.copy(useKvmIfAvailable = true))
        return BackendLaunchDescriptor(
            backendId = backendId,
            displayName = displayName,
            commandLine = cmd,
            environment = mapOf("KVM_DIRECT_ACCEL" to "1"),
            videoStreamMime = null,
            notes = "Near-native ARM64 execution via /dev/kvm or Android 16/17 VirtualMachineManager"
        )
    }

    override fun start(context: Context, vm: VirtualMachineEntity): Boolean {
        val kvmDev = File("/dev/kvm")
        if (!kvmDev.exists() || !kvmDev.canRead() || !kvmDev.canWrite()) {
            val profile = DeviceHardwareProfiler.probeAndCacheProfile(context)
            if (!isSupportedOnDevice(profile)) return false
        }
        return BackendSessionRegistry.registerStart(backendId, vm.id)
    }

    override fun pause(vmId: Int): Boolean = BackendSessionRegistry.markPaused(backendId, vmId)
    override fun stop(vmId: Int): Boolean = BackendSessionRegistry.markStopped(backendId, vmId)
    override fun attachDisplaySurface(vmId: Int, surfaceDescription: String): Boolean =
        BackendSessionRegistry.attachSurface(backendId, vmId, surfaceDescription)
    override fun snapshot(vmId: Int, tag: String): Boolean =
        BackendSessionRegistry.recordSnapshot(backendId, vmId, tag)
}

class NativeBionicWineBackend : VmExecutionBackend {
    override val backendId: String = "NATIVE_BIONIC_WINE_CONTAINER"
    override val displayName: String = "Zero-proot Native Bionic Wine (ARM64EC FEXCore / Box64)"
    override val usesHardwareVirtualization: Boolean = false

    override fun isSupportedOnDevice(profile: DeviceHardwareProfile): Boolean {
        return profile.primaryAbi == "arm64-v8a" || profile.primaryAbi == "x86_64"
    }

    override fun buildLaunchDescriptor(
        context: Context,
        vm: VirtualMachineEntity
    ): BackendLaunchDescriptor {
        val wineEnvType = SnapVmUserspaceContainerTuner.WineEnvironmentType.fromId(vm.wineEnvironmentType)
        val prefixLayout = SnapVmUserspaceContainerTuner.provisionIsolatedWineEnvironmentPrefix(
            filesDir = context.filesDir,
            environmentType = wineEnvType,
            containerId = "vm_${vm.id}"
        )
        val env = SnapVmUserspaceContainerTuner.buildUserspaceContainerEnvironment(
            filesDir = context.filesDir,
            executionMode = vm.userspaceExecutionMode,
            box64Preset = vm.box64DynarecPreset,
            box64DynaCacheEnabled = vm.box64DynaCacheEnabled,
            box64DynaCacheLimitMb = vm.box64DynaCacheLimitMb,
            fexSmcChecksMode = vm.fexSmcChecksMode,
            fexHideHypervisorBit = vm.fexHideHypervisorBit,
            fexDiskCacheEnabled = vm.fexDiskCacheEnabled,
            fexOryonRdseedFix = vm.fexOryonRdseedFix,
            ntsyncAndroidEnabled = vm.ntsyncAndroidEnabled,
            ntsyncSpinIters = vm.ntsyncSpinIters,
            wine1122AvxWoW64MapEnabled = vm.wine1122AvxWoW64MapEnabled,
            wine1123WaylandWin32uSwapchain = vm.wine1123WaylandWin32uSwapchain,
            containerDisplayBackend = vm.containerDisplayBackend,
            forceSsbsEnabled = vm.forceSsbsEnabled,
            dxvkPresetMode = vm.dxvkPresetMode,
            vkd3dNonBlockingFencePolling = vm.vkd3dNonBlockingFencePolling,
            tuDebugSysmemEnabled = vm.tuDebugSysmemEnabled,
            wrapperBlitEnabled = vm.wrapperBlitEnabled,
            tuDebugNoLrzEnabled = vm.tuDebugNoLrzEnabled,
            disableSoftwareBcn = vm.disableSoftwareBcn
        )
        val launchArgs = SnapVmUserspaceContainerTuner.buildTargetApplicationLaunchArgs(
            baseArgs = listOf("wine64"),
            launcherLowRamMode = vm.launcherLowRamMode
        )
        return BackendLaunchDescriptor(
            backendId = backendId,
            displayName = "${displayName} [${wineEnvType.presetTitle}]",
            commandLine = launchArgs,
            environment = env,
            videoStreamMime = null,
            notes = "Isolated thin prefix at ${prefixLayout.prefixDir.absolutePath} sharing ${prefixLayout.sharedBaseDir.name}"
        )
    }

    override fun start(context: Context, vm: VirtualMachineEntity): Boolean {
        val descriptor = buildLaunchDescriptor(context, vm)
        if (descriptor.commandLine.isEmpty()) return false
        return BackendSessionRegistry.registerStart(backendId, vm.id)
    }

    override fun pause(vmId: Int): Boolean = BackendSessionRegistry.markPaused(backendId, vmId)
    override fun stop(vmId: Int): Boolean = BackendSessionRegistry.markStopped(backendId, vmId)
    override fun attachDisplaySurface(vmId: Int, surfaceDescription: String): Boolean =
        BackendSessionRegistry.attachSurface(backendId, vmId, surfaceDescription)
    override fun snapshot(vmId: Int, tag: String): Boolean =
        BackendSessionRegistry.recordSnapshot(backendId, vmId, tag)
}

object VmExecutionBackendRouter {
    private val backends: List<VmExecutionBackend> = listOf(
        NativeBionicWineBackend(),
        NonProtectedAvfKvmBackend(),
        ProtectedMicrodroidEl2Backend(),
        QemuTcgExecutionBackend()
    )

    fun resolveBestBackend(
        profile: DeviceHardwareProfile,
        vm: VirtualMachineEntity
    ): VmExecutionBackend {
        if (vm.engineType.contains("WINE", ignoreCase = true) ||
            vm.engineType.contains("BIONIC", ignoreCase = true) ||
            vm.engineType.contains("FEX", ignoreCase = true) ||
            vm.engineType.contains("PROTON", ignoreCase = true)
        ) {
            return backends.first { it is NativeBionicWineBackend }
        }
        if (vm.useKvmIfAvailable && profile.virtualizationTier == HostVirtualizationTier.TIER_1_NATIVE_KVM) {
            return backends.first { it is NonProtectedAvfKvmBackend }
        }
        if (vm.engineType.contains("MICRODROID", ignoreCase = true)) {
            return backends.first { it is ProtectedMicrodroidEl2Backend }
        }
        return backends.first { it is QemuTcgExecutionBackend }
    }
}
