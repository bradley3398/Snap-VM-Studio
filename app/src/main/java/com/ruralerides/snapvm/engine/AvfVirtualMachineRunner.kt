package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import com.ruralerides.snapvm.data.VirtualMachineEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Live runtime capability snapshot for Android Virtualization Framework (AVF / pKVM / Gunyah EL2)
 * combining direct `VirtualMachineManager` Binder reflection and paired Wireless ADB availability.
 */
data class AvfLiveRuntimeCapability(
    val sdkInt: Int,
    val hasManageVmPermission: Boolean,
    val hasCustomVmPermission: Boolean,
    val hasSystemFeatureAvf: Boolean,
    val hasVirtualMachineManagerClass: Boolean,
    val hasCustomImageConfigClass: Boolean,
    val capabilitiesMask: Int?,
    val canRunProtectedVm: Boolean,
    val canRunNonProtectedVm: Boolean,
    val apexVmExists: Boolean,
    val apexCrosvmExists: Boolean,
    val isAdbPairedOrSaved: Boolean,
    val adbConnectEndpoint: String?,
    val hypervisorVersion: String? = null,
    val safeMaxAvfRamMb: Int = 4096
) {
    val hasHardwareOrFramework: Boolean
        get() = hasSystemFeatureAvf || hasVirtualMachineManagerClass || apexCrosvmExists || apexVmExists

    val isPermissionReady: Boolean
        get() = hasManageVmPermission && hasHardwareOrFramework

    val isAdbAvfReady: Boolean
        get() = isAdbPairedOrSaved && (apexVmExists || apexCrosvmExists || hasHardwareOrFramework)

    val isDirectOrAdbReady: Boolean
        get() = isPermissionReady || isAdbAvfReady

    fun statusBadgeLabel(): String = when {
        isPermissionReady && canRunNonProtectedVm ->
            "AVF / pKVM Active (Unprotected + Protected VMs)"
        isPermissionReady && canRunProtectedVm && isAdbPairedOrSaved ->
            "AVF Active + Wireless ADB Ready (Protected EL2)"
        isPermissionReady && canRunProtectedVm ->
            "AVF Permissions Granted (Protected EL2 Only)"
        isPermissionReady ->
            "AVF Permissions Granted (VMM API Ready)"
        isAdbAvfReady ->
            "Wireless ADB AVF Bridge Ready"
        hasHardwareOrFramework ->
            "Permissions Needed (Tap Wireless ADB Bridge)"
        else ->
            "Host ROM Lacks AVF (Using QEMU 11.1.4)"
    }

    fun shortChipBadge(): String = when {
        isPermissionReady && canRunNonProtectedVm -> "AVF Active"
        isPermissionReady && isAdbPairedOrSaved -> "AVF + ADB Ready"
        isPermissionReady -> "AVF Granted"
        isAdbAvfReady -> "ADB Ready"
        else -> "QEMU Bridge"
    }

    fun shortChipBadgeForEngine(engineId: String): String {
        val isMicrodroid = engineId == VirtualizationEngineType.AVF_MICRODROID_EL2
        return when {
            isMicrodroid && isPermissionReady && (canRunProtectedVm || canRunNonProtectedVm) -> "EL2 Ready"
            isMicrodroid && isAdbAvfReady -> "ADB EL2 Ready"
            !isMicrodroid && capabilitiesMask != null && !canRunNonProtectedVm -> "pVM Only → QEMU"
            else -> shortChipBadge()
        }
    }

    fun toDiagnosticSummary(): String = buildString {
        append("SDK=$sdkInt")
        append(" | MANAGE_VM=${if (hasManageVmPermission) "GRANTED" else "DENIED"}")
        append(" | CUSTOM_VM=${if (hasCustomVmPermission) "GRANTED" else "DENIED"}")
        append(" | VMM_CAPS=${capabilitiesMask?.let { "0x${it.toString(16)}" } ?: "N/A"}")
        append(" (pVM=${if (canRunProtectedVm) "YES" else "NO"}, nonPVM=${if (canRunNonProtectedVm) "YES" else "NO"})")
        append(" | CustomImageAPI=${if (hasCustomImageConfigClass) "YES" else "NO"}")
        if (!hypervisorVersion.isNullOrBlank()) {
            append(" | Hypervisor=$hypervisorVersion")
        }
        append(" | SafeMaxAVFRam=${safeMaxAvfRamMb}MB")
        append(" | WirelessADB=${if (isAdbPairedOrSaved) (adbConnectEndpoint ?: "PAIRED") else "UNPAIRED"}")
    }
}

/**
 * Active native AVF / pKVM / Wireless ADB VM session managed by [QemuProcessManager].
 */
interface AvfVirtualMachineSession {
    val mode: String // "AVF_VMM_BINDER" or "AVF_WIRELESS_ADB"
    val engineId: String
    val vmName: String
    val summary: String
    val isRunning: Boolean
    val vsockBridge: MicrodroidVsockBridgeSession?
        get() = null
    val rootfsPlan: MicrodroidEl2RootfsPlan?
        get() = null
    fun sendSerialInput(text: String)
    fun stop()
}

sealed class AvfStartResult {
    data class Started(val session: AvfVirtualMachineSession) : AvfStartResult()
    data class Unavailable(
        val reason: String,
        val diagnosticDetails: List<String> = emptyList()
    ) : AvfStartResult()
}

/**
 * Live Android Virtualization Framework (AVF / pKVM / Gunyah EL2) & Wireless ADB VM Runner.
 *
 * Uses safe reflection for `@SystemApi` `android.system.virtualmachine.VirtualMachineManager`
 * (so standard compileSdk 36 compiles cleanly without hidden-API SDK stubs) and automatically
 * coordinates with [SnapVmAdbBridge] over Wireless ADB TLS 1.3 for `/apex/com.android.virt/bin/vm run`.
 */
object AvfVirtualMachineRunner {

    const val CAPABILITY_PROTECTED_VM = 1 shl 0 // 0x1
    const val CAPABILITY_NON_PROTECTED_VM = 1 shl 1 // 0x2

    private const val CPU_TOPOLOGY_ONE_CPU = 0
    private const val CPU_TOPOLOGY_MATCH_HOST = 1
    private const val DEBUG_LEVEL_NONE = 0
    private const val DEBUG_LEVEL_FULL = 1

    /**
     * Computes a safe, 4 MB-aligned AVF guest RAM size against live Android host available memory
     * to prevent pKVM / LMKD OOM kills on 8–12 GB smartphones.
     */
    fun computeSafeAvfMemoryMb(requestedMb: Int, availHostRamMb: Long?): Int {
        val clampedReq = requestedMb.coerceIn(256, 12288)
        val safeCeiling = if (availHostRamMb != null && availHostRamMb > 512L) {
            (availHostRamMb * 60L / 100L).toInt().coerceIn(512, 12288)
        } else {
            clampedReq
        }
        val raw = minOf(clampedReq, safeCeiling).coerceAtLeast(256)
        return (raw / 4) * 4
    }

    private fun readSystemPropertySafe(prop: String): String? = runCatching {
        val spClass = Class.forName("android.os.SystemProperties")
        val getMethod = spClass.getMethod("get", String::class.java, String::class.java)
        (getMethod.invoke(null, prop, "") as? String)?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun queryAvailableHostRamMb(context: Context): Long? = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        if (am != null) {
            val info = android.app.ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            if (info.availMem > 0L) info.availMem / (1024L * 1024L) else null
        } else {
            null
        }
    }.getOrNull()

    fun parseCapabilitiesMask(mask: Int?): Pair<Boolean, Boolean> {
        if (mask == null || mask < 0) return false to false
        val canProtected = (mask and CAPABILITY_PROTECTED_VM) != 0
        val canNonProtected = (mask and CAPABILITY_NON_PROTECTED_VM) != 0
        return canProtected to canNonProtected
    }

    fun isRawOrIsoAvfCompatibleImage(imagePath: String, declaredFormat: String): Boolean {
        val fmt = declaredFormat.trim().uppercase()
        val low = imagePath.trim().lowercase()
        if (fmt in setOf("QCOW2", "VMDK", "VHDX", "VDI", "VHD", "ROOTFS")) return false
        if (low.endsWith(".qcow2") || low.endsWith(".vmdk") || low.endsWith(".vhdx") || low.endsWith(".vdi") || low.endsWith(".tar.gz") || low.endsWith(".tgz")) {
            return false
        }
        return true
    }

    /**
     * Builds `/apex/com.android.virt/bin/vm run-microdroid` CLI arguments dynamically from the
     * device's live `--help` output so OEM flag differences (e.g. `--storage`, `--os`,
     * `--hugepages`, `--cpu-topology`) are respected cleanly.
     */
    fun buildMicrodroidRunCommandFromHelp(
        helpOutput: String,
        ramLimitMb: Int,
        cpuCores: Int,
        nativeSpeedMode: Boolean,
        isProtected: Boolean,
        stagedStoragePath: String? = null,
        osName: String? = null
    ): String {
        val helpLow = helpOutput.lowercase()
        return buildString {
            append("/apex/com.android.virt/bin/vm run-microdroid")
            if (isProtected && (helpLow.isBlank() || helpLow.contains("--protected"))) {
                append(" --protected")
            }
            if (!osName.isNullOrBlank() && helpLow.contains("--os")) {
                append(" --os ").append(osName)
            }
            if (cpuCores > 1 && (helpLow.isBlank() || helpLow.contains("--cpu-topology") || helpLow.contains("cpu-topology"))) {
                append(" --cpu-topology match_host")
            }
            if (nativeSpeedMode && (helpLow.isBlank() || helpLow.contains("--hugepages"))) {
                append(" --hugepages")
            }
            if (helpLow.isBlank() || helpLow.contains("--mem")) {
                append(" --mem ").append(ramLimitMb.coerceIn(256, 12288))
            }
            if (!stagedStoragePath.isNullOrBlank() && helpLow.contains("--storage")) {
                append(" --storage ").append(stagedStoragePath)
            }
            if (helpLow.isBlank() || helpLow.contains("--debug")) {
                append(" --debug full")
            }
            append(" 2>&1")
        }
    }

    /**
     * Converts a verbose AVF unavailability diagnostic into a concise badge-ready explanation.
     */
    fun shortFallbackReason(rawReason: String): String {
        val low = rawReason.lowercase()
        return when {
            low.contains("qcow2") || low.contains("raw/img/iso") ->
                "QCOW2 disk (convert to RAW for AVF)"
            low.contains("microdroid") || low.contains("non_protected") || low.contains("nonpvm=no") ||
                low.contains("protected vms only") || low.contains("protected microdroid") ->
                "Host EL2 is Microdroid-only (pVM)"
            low.contains("manage_virtual_machine") || low.contains("securityexception") ->
                "AVF permission denied by ROM"
            low.contains("permission denied (os error 13)") || low.contains("os error 13") ->
                "ADB staging permission denied"
            low.contains("unsupportedoperationexception") ->
                "Unsupported custom AVF payload on ROM"
            else ->
                "Host EL2 rejected custom AVF payload"
        }
    }

    fun probeAvfCapabilities(context: Context): AvfLiveRuntimeCapability {
        val sdkInt = Build.VERSION.SDK_INT
        val hasManage = runCatching {
            context.checkSelfPermission(SnapVmAdbBridge.PERMISSION_MANAGE_VM) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val hasCustom = runCatching {
            context.checkSelfPermission(SnapVmAdbBridge.PERMISSION_CUSTOM_VM) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val hasFeature = runCatching {
            context.packageManager?.hasSystemFeature("android.software.virtualization_framework") == true
        }.getOrDefault(false)

        val vmmClass = runCatching {
            Class.forName("android.system.virtualmachine.VirtualMachineManager")
        }.getOrNull()
        val hasCustomImgClass = runCatching {
            Class.forName("android.system.virtualmachine.VirtualMachineCustomImageConfig\$Builder")
            true
        }.getOrDefault(false)

        val capsMask: Int? = if (vmmClass != null) {
            runCatching {
                val svc = context.getSystemService(vmmClass)
                    ?: context.getSystemService("virtualization")
                val method = vmmClass.getMethod("getCapabilities")
                (method.invoke(svc) as? Number)?.toInt()
            }.getOrNull()
        } else {
            null
        }
        val (canProtected, canNonProtected) = parseCapabilitiesMask(capsMask)

        val apexVmExists = File("/apex/com.android.virt/bin/vm").exists()
        val apexCrosvmExists = File("/apex/com.android.virt/bin/crosvm").exists()

        val savedAdb = runCatching { SnapVmAdbBridge.getSavedPairingRecord(context) }.getOrNull()
        val liveConnect = SnapVmAdbBridge.livePairingState.value.discoveredConnect
        val adbEndpoint = liveConnect?.let { "${it.host}:${it.port}" }
            ?: savedAdb?.lastConnectEndpoint?.takeIf { it.isNotBlank() }
        val isAdbPaired = (savedAdb?.isPaired == true) ||
            (savedAdb?.hasSavedRsaKey == true && !adbEndpoint.isNullOrBlank()) ||
            liveConnect != null

        val hypervisorVer = readSystemPropertySafe("ro.boot.hypervisor.version")
            ?: readSystemPropertySafe("ro.boot.hypervisor.vm.supported")?.let { "avf-vm=$it" }
        val availRamMb = queryAvailableHostRamMb(context)
        val safeMaxRamMb = computeSafeAvfMemoryMb(8192, availRamMb)

        return AvfLiveRuntimeCapability(
            sdkInt = sdkInt,
            hasManageVmPermission = hasManage,
            hasCustomVmPermission = hasCustom,
            hasSystemFeatureAvf = hasFeature,
            hasVirtualMachineManagerClass = vmmClass != null,
            hasCustomImageConfigClass = hasCustomImgClass,
            capabilitiesMask = capsMask,
            canRunProtectedVm = canProtected,
            canRunNonProtectedVm = canNonProtected,
            apexVmExists = apexVmExists,
            apexCrosvmExists = apexCrosvmExists,
            isAdbPairedOrSaved = isAdbPaired,
            adbConnectEndpoint = adbEndpoint,
            hypervisorVersion = hypervisorVer,
            safeMaxAvfRamMb = safeMaxRamMb
        )
    }

    /**
     * Attempts to boot an ARM64 guest natively on Android's EL2 hypervisor (pKVM / Gunyah via AVF):
     * 1. Auto-grants AVF permissions over paired Wireless ADB if not yet granted.
     * 2. Tries in-process `android.system.virtualmachine.VirtualMachineManager` + `VirtualMachineCustomImageConfig`.
     * 3. If Binder VMM is unavailable or restricted (or for Ferrochrome `vm run`), tries live Wireless ADB
     *    execution via `/apex/com.android.virt/bin/vm run <config.json>` streaming real console I/O.
     * 4. Returns [AvfStartResult.Unavailable] with real hardware/ADB diagnostics if the host firmware or
     *    image format requires QEMU 11.1.4 bridging instead.
     */
    suspend fun startAvfVm(
        context: Context,
        engineId: String,
        vm: VirtualMachineEntity,
        primaryImagePath: String,
        driverIsoPath: String?,
        uefiBiosPath: String?,
        kernelPath: String?,
        initrdPath: String?,
        onLog: (stream: String, text: String) -> Unit,
        onSerialChunk: (String) -> Unit,
        onVmExited: (reason: String) -> Unit
    ): AvfStartResult = withContext(Dispatchers.IO) {
        val diagnostics = mutableListOf<String>()
        var cap = probeAvfCapabilities(context)
        onLog("PREFLIGHT", "[AVF-PROBE] ${cap.toDiagnosticSummary()}")

        // Step 0: If permissions aren't granted yet but Wireless ADB is paired, try 1-tap auto-grant via ADB!
        if ((!cap.hasManageVmPermission || !cap.hasCustomVmPermission) && cap.isAdbPairedOrSaved) {
            onLog("SYSTEM", "[AVF-ADB] Permissions not granted yet — requesting auto-grant via paired Wireless ADB...")
            val grantRes = SnapVmAdbBridge.executeOneTapGrant(context)
            diagnostics.add("ADB auto-grant: ${grantRes.message}")
            onLog("SYSTEM", "[AVF-ADB] ${grantRes.message}")
            cap = probeAvfCapabilities(context)
            onLog("PREFLIGHT", "[AVF-PROBE] Post-ADB status: ${cap.toDiagnosticSummary()}")
        }

        val isMicrodroidRequest = engineId == VirtualizationEngineType.AVF_MICRODROID_EL2 ||
            vm.osFamily.equals("Microdroid", ignoreCase = true) ||
            vm.name.contains("microdroid", ignoreCase = true) ||
            vm.kernelCmdline.contains("microdroid", ignoreCase = true)

        // Verify disk format compatibility (AVF crosvm attaches raw block disks/ISOs, not QCOW2; Microdroid uses APEX microdroid.img)
        val hasKernel = !kernelPath.isNullOrBlank() && File(kernelPath).exists()
        val primaryIsRawOrIso = isRawOrIsoAvfCompatibleImage(primaryImagePath, vm.primaryImageFormat)
        if (!isMicrodroidRequest && !primaryIsRawOrIso && !hasKernel) {
            val reason = "AVF crosvm requires a RAW/IMG/ISO block image or direct ARM64 kernel (current disk is ${vm.primaryImageFormat}: ${File(primaryImagePath).name})."
            diagnostics.add(reason)
            return@withContext AvfStartResult.Unavailable(reason, diagnostics)
        }

        // Instant clean S25+ / Snapdragon 8 Elite fallback when VMM capabilities explicitly confirm
        // CAPABILITY_NON_PROTECTED_VM == 0 (Protected Microdroid VMs only). If Wireless ADB is paired,
        // verify `/apex/com.android.virt/bin/vm info` once in case shell context allows non-protected VMs.
        var adbAlreadyConfirmedNonProtected = false
        if (cap.capabilitiesMask != null && !cap.canRunNonProtectedVm && !isMicrodroidRequest) {
            if (cap.isAdbPairedOrSaved) {
                val adbCheck = SnapVmAdbBridge.probeAvfViaAdb(context)
                if (adbCheck.adbConnected && adbCheck.supportsNonProtectedVm && adbCheck.apexVmAvailable) {
                    adbAlreadyConfirmedNonProtected = true
                    onLog("PREFLIGHT", "[AVF-ADB] Wireless ADB `vm info` reports non-protected VMs available via shell (${adbCheck.endpoint})!")
                } else {
                    val reason = "Host EL2 supports Protected Microdroid VMs only (CAPABILITY_NON_PROTECTED_VM=0) — instant route to tuned QEMU TCG"
                    diagnostics.add(reason)
                    onLog("PREFLIGHT", "[AVF-ROUTER] VMM capabilities=0x${cap.capabilitiesMask.toString(16)} (Protected Microdroid only) — skipping AVF EL2 launch cleanly for custom OS '${vm.name}'.")
                    return@withContext AvfStartResult.Unavailable(reason, diagnostics)
                }
            } else {
                val reason = "Host EL2 supports Protected Microdroid VMs only (CAPABILITY_NON_PROTECTED_VM=0) — instant route to tuned QEMU TCG"
                diagnostics.add(reason)
                onLog("PREFLIGHT", "[AVF-ROUTER] VMM capabilities=0x${cap.capabilitiesMask.toString(16)} (Protected Microdroid only) — skipping AVF EL2 launch cleanly for custom OS '${vm.name}'.")
                return@withContext AvfStartResult.Unavailable(reason, diagnostics)
            }
        }

        // Step 1: Try native Android VirtualMachineManager Binder API (in-process EL2 pKVM / Gunyah)
        // Skip Binder first only when shell already confirmed non-protected or when Microdroid has active ADB paired.
        val preferAdbFirst = adbAlreadyConfirmedNonProtected ||
            (isMicrodroidRequest && cap.isAdbPairedOrSaved) ||
            (engineId == VirtualizationEngineType.AVF_FERROCHROME && !cap.hasCustomImageConfigClass)
        if (!preferAdbFirst && cap.hasManageVmPermission && cap.hasVirtualMachineManagerClass &&
            (cap.hasCustomImageConfigClass || isMicrodroidRequest)
        ) {
            onLog("SYSTEM", "[AVF-VMM] Launching '${vm.name}' via Android VirtualMachineManager Binder API...")
            val binderAttempt = tryLaunchViaVirtualMachineManager(
                context = context,
                engineId = engineId,
                vm = vm,
                cap = cap,
                primaryImagePath = primaryImagePath,
                driverIsoPath = driverIsoPath,
                uefiBiosPath = uefiBiosPath,
                kernelPath = kernelPath,
                initrdPath = initrdPath,
                onLog = onLog,
                onSerialChunk = onSerialChunk,
                onVmExited = onVmExited
            )
            when (binderAttempt) {
                is AvfStartResult.Started -> return@withContext binderAttempt
                is AvfStartResult.Unavailable -> {
                    diagnostics.add("VirtualMachineManager: ${binderAttempt.reason}")
                    diagnostics.addAll(binderAttempt.diagnosticDetails)
                    onLog("SYSTEM", "[AVF-VMM] Binder launch unavailable: ${binderAttempt.reason}")
                }
            }
        } else if (!cap.hasManageVmPermission && !preferAdbFirst) {
            diagnostics.add("MANAGE_VIRTUAL_MACHINE not granted (pair Wireless ADB Bridge to grant)")
        } else if (!cap.hasCustomImageConfigClass && !isMicrodroidRequest) {
            diagnostics.add("VirtualMachineCustomImageConfig API not present on SDK ${cap.sdkInt}")
        }

        // Step 2: Try live Wireless ADB execution via `/apex/com.android.virt/bin/vm run <config.json>`
        if (cap.isAdbPairedOrSaved) {
            onLog("SYSTEM", "[AVF-ADB] Attempting native AVF launch via Wireless ADB (/apex/com.android.virt/bin/vm)...")
            val adbAttempt = tryLaunchViaWirelessAdb(
                context = context,
                engineId = engineId,
                vm = vm,
                cap = cap,
                primaryImagePath = primaryImagePath,
                driverIsoPath = driverIsoPath,
                uefiBiosPath = uefiBiosPath,
                kernelPath = kernelPath,
                initrdPath = initrdPath,
                onLog = onLog,
                onSerialChunk = onSerialChunk,
                onVmExited = onVmExited
            )
            when (adbAttempt) {
                is AvfStartResult.Started -> return@withContext adbAttempt
                is AvfStartResult.Unavailable -> {
                    diagnostics.add("Wireless ADB AVF: ${adbAttempt.reason}")
                    diagnostics.addAll(adbAttempt.diagnosticDetails)
                    onLog("SYSTEM", "[AVF-ADB] Wireless ADB AVF unavailable: ${adbAttempt.reason}")
                }
            }
        } else {
            diagnostics.add("Wireless ADB not paired — pair SnapVM in Wireless ADB Bridge to enable ADB AVF execution.")
        }

        // Step 3: If Microdroid preferred ADB first and ADB wasn't connected/available, fall back cleanly to Binder pVM
        if (isMicrodroidRequest && preferAdbFirst && cap.hasManageVmPermission && cap.hasVirtualMachineManagerClass) {
            onLog("SYSTEM", "[AVF-VMM] Falling back to in-process Protected Microdroid Binder API...")
            val binderMicrodroid = tryLaunchViaVirtualMachineManager(
                context = context,
                engineId = engineId,
                vm = vm,
                cap = cap,
                primaryImagePath = primaryImagePath,
                driverIsoPath = driverIsoPath,
                uefiBiosPath = uefiBiosPath,
                kernelPath = kernelPath,
                initrdPath = initrdPath,
                onLog = onLog,
                onSerialChunk = onSerialChunk,
                onVmExited = onVmExited
            )
            when (binderMicrodroid) {
                is AvfStartResult.Started -> return@withContext binderMicrodroid
                is AvfStartResult.Unavailable -> {
                    diagnostics.add("VirtualMachineManager Microdroid: ${binderMicrodroid.reason}")
                    diagnostics.addAll(binderMicrodroid.diagnosticDetails)
                }
            }
        }

        val summaryReason = diagnostics.lastOrNull()
            ?: "Host EL2 hypervisor rejected custom AVF VM launch"
        AvfStartResult.Unavailable(summaryReason, diagnostics)
    }

    private fun tryLaunchViaVirtualMachineManager(
        context: Context,
        engineId: String,
        vm: VirtualMachineEntity,
        cap: AvfLiveRuntimeCapability,
        primaryImagePath: String,
        driverIsoPath: String?,
        uefiBiosPath: String?,
        kernelPath: String?,
        initrdPath: String?,
        onLog: (stream: String, text: String) -> Unit,
        onSerialChunk: (String) -> Unit,
        onVmExited: (reason: String) -> Unit
    ): AvfStartResult {
        val details = mutableListOf<String>()
        return try {
            val vmmClass = Class.forName("android.system.virtualmachine.VirtualMachineManager")
            val vmConfigBuilderClass = Class.forName("android.system.virtualmachine.VirtualMachineConfig\$Builder")
            val customBuilderClass = Class.forName("android.system.virtualmachine.VirtualMachineCustomImageConfig\$Builder")
            val diskClass = Class.forName("android.system.virtualmachine.VirtualMachineCustomImageConfig\$Disk")
            val callbackClass = Class.forName("android.system.virtualmachine.VirtualMachineCallback")

            val vmm = context.getSystemService(vmmClass)
                ?: context.getSystemService("virtualization")
                ?: return AvfStartResult.Unavailable("System service 'virtualization' returned null")

            val isMicrodroidRequest = engineId == VirtualizationEngineType.AVF_MICRODROID_EL2 ||
                vm.osFamily.equals("Microdroid", ignoreCase = true) ||
                vm.name.contains("microdroid", ignoreCase = true) ||
                vm.kernelCmdline.contains("microdroid", ignoreCase = true)

            val booleanPrim = Boolean::class.javaPrimitiveType ?: Boolean::class.java
            val longPrim = Long::class.javaPrimitiveType ?: Long::class.java
            val intPrim = Int::class.javaPrimitiveType ?: Int::class.java

            // Check if hardware actually supports non-protected VMs; custom Linux/UEFI images require non-protected
            // unless signed as a Microdroid payload. Still allow attempting if capabilitiesMask wasn't readable.
            val useProtected = isMicrodroidRequest || (!cap.canRunNonProtectedVm && cap.canRunProtectedVm)
            if (useProtected && !cap.canRunNonProtectedVm && cap.capabilitiesMask != null && !isMicrodroidRequest) {
                details.add("Host VMM capabilities=0x${cap.capabilitiesMask.toString(16)} reports Protected VMs only (CAPABILITY_NON_PROTECTED_VM=0).")
            }

            val safeAvfName = "snapvm_${vm.id}_${vm.name.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24)}"
            val hasKernel = !kernelPath.isNullOrBlank() && File(kernelPath).exists()
            val hasBootloader = !uefiBiosPath.isNullOrBlank() && File(uefiBiosPath).exists()

            val vmBuilder = vmConfigBuilderClass.getConstructor(Context::class.java).newInstance(context)
            val availHostRamMb = queryAvailableHostRamMb(context)
            val safeRamMb = computeSafeAvfMemoryMb(vm.ramLimitMb, availHostRamMb)
            if (safeRamMb < vm.ramLimitMb) {
                onLog(
                    "PREFLIGHT",
                    "[AVF-STABILITY] Clamped AVF guest RAM ${vm.ramLimitMb} MB -> $safeRamMb MB (avail host RAM=${availHostRamMb ?: "?"} MB) to prevent pKVM OOM kill."
                )
            }
            val ramBytes = safeRamMb.toLong() * 1024L * 1024L
            invokeIfPresent(vmBuilder, "setMemoryBytes", arrayOf(longPrim), arrayOf(ramBytes))
            val topo = if (vm.cpuCores > 1) CPU_TOPOLOGY_MATCH_HOST else CPU_TOPOLOGY_ONE_CPU
            invokeIfPresent(vmBuilder, "setCpuTopology", arrayOf(intPrim), arrayOf(topo))
            invokeIfPresent(vmBuilder, "setProtectedVm", arrayOf(booleanPrim), arrayOf(useProtected))
            invokeIfPresent(vmBuilder, "setDebugLevel", arrayOf(intPrim), arrayOf(DEBUG_LEVEL_FULL))
            val uclampBoosted = if (vm.nativeSpeedMode || vm.pinPerformanceCores) {
                invokeIfPresent(vmBuilder, "setShouldBoostUclamp", arrayOf(booleanPrim), arrayOf(true))
            } else {
                false
            }
            val hugePagesEnabled = if (vm.nativeSpeedMode) {
                invokeIfPresent(vmBuilder, "setHugePages", arrayOf(booleanPrim), arrayOf(true))
            } else {
                false
            }

            var avfGpuConfigured = false
            val gpuBackendName = if (vm.gpuAccelMode == "RUTABAGA_VULKAN" || vm.vgaCard == "virtio-gpu-rutabaga" || vm.vgaCard == "virtio-gpu-gl-venus") {
                "gfxstream"
            } else {
                "virglrenderer"
            }

            var microdroidRootfsPlan: MicrodroidEl2RootfsPlan? = null
            if (isMicrodroidRequest && !hasKernel && !hasBootloader) {
                // Google/OEM-signed Protected Microdroid payload (works on CAPABILITY_PROTECTED_VM=1 hosts like Samsung S25+)
                val plan = MicrodroidEl2RootfsBridge.prepareLinuxRootfsForMicrodroid(
                    context = context,
                    vm = vm,
                    primaryImagePath = primaryImagePath,
                    onLog = onLog
                )
                microdroidRootfsPlan = plan
                if (plan.hasLinuxRootfs || plan.box64WineEnabled) {
                    invokeIfPresent(
                        vmBuilder,
                        "setEncryptedStorageBytes",
                        arrayOf(longPrim),
                        arrayOf(plan.encryptedStorageBytes)
                    )
                }
                val nativeLibDir = context.applicationInfo.nativeLibraryDir ?: ""
                val hasBundledPayloadSo = nativeLibDir.isNotBlank() &&
                    File(nativeLibDir, "MicrodroidEmptyPayloadApp.so").exists()
                val osSet = invokeIfPresent(
                    vmBuilder,
                    "setOs",
                    arrayOf(String::class.java),
                    arrayOf("microdroid")
                )
                val payloadSet = if (hasBundledPayloadSo) {
                    invokeIfPresent(
                        vmBuilder,
                        "setPayloadBinaryName",
                        arrayOf(String::class.java),
                        arrayOf("MicrodroidEmptyPayloadApp.so")
                    )
                } else {
                    false
                }
                if (!osSet && !payloadSet) {
                    details.add("In-process Binder Microdroid requires an APK payload .so or setOs(\"microdroid\"); Wireless ADB runs APEX microdroid.img directly.")
                }
                onLog(
                    "PREFLIGHT",
                    "[AVF-TUNING] Protected Microdroid EL2 | osSet=$osSet | payloadBound=$payloadSet | rootfs=${if (plan.hasLinuxRootfs) plan.rootfsDisplayName else "microdroid.img"} | box64Wine=${if (plan.box64WineEnabled) "ON (llvmpipe)" else "OFF"} | uclampBoost=${if (uclampBoosted) "ON" else "N/A"} | hugePages=${if (hugePagesEnabled) "ON" else "N/A"}"
                )
            } else {
                val customConfigClass = runCatching {
                    Class.forName("android.system.virtualmachine.VirtualMachineCustomImageConfig")
                }.getOrNull()
                val customBuilder = instantiateReflectionBuilder(customBuilderClass, context, customConfigClass)
                    ?: return AvfStartResult.Unavailable(
                        "VirtualMachineCustomImageConfig.Builder constructor unavailable on SDK ${Build.VERSION.SDK_INT} (${describeConstructors(customBuilderClass)})",
                        details
                    )
                invokeIfPresent(customBuilder, "setName", arrayOf(String::class.java), arrayOf(safeAvfName))

                if (hasKernel && !kernelPath.isNullOrBlank()) {
                    invokeIfPresent(customBuilder, "setKernelPath", arrayOf(String::class.java), arrayOf(kernelPath))
                    if (!initrdPath.isNullOrBlank() && File(initrdPath).exists()) {
                        invokeIfPresent(customBuilder, "setInitrdPath", arrayOf(String::class.java), arrayOf(initrdPath))
                    }
                    val cmdline = vm.kernelCmdline?.takeIf { it.isNotBlank() } ?: "console=hvc0 earlycon=uart8250,mmio,0x3f8"
                    cmdline.split(Regex("\\s+")).filter { it.isNotBlank() }.forEach { param ->
                        invokeIfPresent(customBuilder, "addParam", arrayOf(String::class.java), arrayOf(param))
                    }
                } else if (hasBootloader && !uefiBiosPath.isNullOrBlank()) {
                    invokeIfPresent(customBuilder, "setBootloaderPath", arrayOf(String::class.java), arrayOf(uefiBiosPath))
                } else {
                    // Check bundled ARM64 UEFI firmware in filesDir/firmware
                    val bundledUefi = File(File(context.filesDir, "firmware"), "QEMU_EFI.fd").takeIf { it.exists() }
                        ?: File(File(context.filesDir, "firmware"), "AAVMF_CODE.fd").takeIf { it.exists() }
                    if (bundledUefi != null) {
                        invokeIfPresent(customBuilder, "setBootloaderPath", arrayOf(String::class.java), arrayOf(bundledUefi.absolutePath))
                    }
                }

                // Attach primary disk (RO for ISO, RW for raw/img)
                if (primaryImagePath.isNotBlank() && File(primaryImagePath).exists()) {
                    val isIso = primaryImagePath.lowercase().endsWith(".iso") ||
                        vm.primaryImageFormat.equals("ISO", ignoreCase = true)
                    val diskMethodName = if (isIso) "RODisk" else "RWDisk"
                    val diskFactory = diskClass.methods.firstOrNull {
                        it.name == diskMethodName && it.parameterTypes.size == 1 && it.parameterTypes[0] == String::class.java
                    }
                    if (diskFactory != null) {
                        val diskObj = diskFactory.invoke(null, primaryImagePath)
                        if (diskObj != null) {
                            invokeIfPresent(customBuilder, "addDisk", arrayOf(diskClass), arrayOf(diskObj))
                        }
                    }
                }

                if (!driverIsoPath.isNullOrBlank() && File(driverIsoPath).exists()) {
                    val roFactory = diskClass.methods.firstOrNull {
                        it.name == "RODisk" && it.parameterTypes.size == 1 && it.parameterTypes[0] == String::class.java
                    }
                    if (roFactory != null) {
                        val roDisk = roFactory.invoke(null, driverIsoPath)
                        if (roDisk != null) {
                            invokeIfPresent(customBuilder, "addDisk", arrayOf(diskClass), arrayOf(roDisk))
                        }
                    }
                }

                invokeIfPresent(customBuilder, "useNetwork", arrayOf(booleanPrim), arrayOf(true))
                invokeIfPresent(customBuilder, "useTouch", arrayOf(booleanPrim), arrayOf(true))
                invokeIfPresent(customBuilder, "useKeyboard", arrayOf(booleanPrim), arrayOf(true))
                invokeIfPresent(customBuilder, "useMouse", arrayOf(booleanPrim), arrayOf(true))
                invokeIfPresent(customBuilder, "useTrackpad", arrayOf(booleanPrim), arrayOf(true))
                runCatching {
                    val inputBuilderClass = Class.forName(
                        "android.system.virtualmachine.VirtualMachineCustomImageConfig\$InputConfig\$Builder"
                    )
                    val inputConfigClass = Class.forName(
                        "android.system.virtualmachine.VirtualMachineCustomImageConfig\$InputConfig"
                    )
                    val inputBuilder = instantiateReflectionBuilder(inputBuilderClass, context, inputConfigClass)
                    if (inputBuilder != null) {
                        invokeIfPresent(inputBuilder, "useTouch", arrayOf(booleanPrim), arrayOf(true))
                        invokeIfPresent(inputBuilder, "useKeyboard", arrayOf(booleanPrim), arrayOf(true))
                        invokeIfPresent(inputBuilder, "useMouse", arrayOf(booleanPrim), arrayOf(true))
                        invokeIfPresent(inputBuilder, "useTrackpad", arrayOf(booleanPrim), arrayOf(true))
                        val inputConfig = inputBuilderClass.getMethod("build").invoke(inputBuilder)
                        if (inputConfig != null) {
                            invokeIfPresent(customBuilder, "setInputConfig", arrayOf(inputConfigClass), arrayOf(inputConfig))
                        }
                    }
                }
                invokeIfPresent(customBuilder, "useAutoMemoryBalloon", arrayOf(booleanPrim), arrayOf(vm.virtioBalloonEnabled))
                runCatching {
                    val displayBuilderClass = Class.forName(
                        "android.system.virtualmachine.VirtualMachineCustomImageConfig\$DisplayConfig\$Builder"
                    )
                    val displayConfigClass = Class.forName(
                        "android.system.virtualmachine.VirtualMachineCustomImageConfig\$DisplayConfig"
                    )
                    val dispBuilder = instantiateReflectionBuilder(displayBuilderClass, context, displayConfigClass)
                    if (dispBuilder != null) {
                        invokeIfPresent(dispBuilder, "setWidth", arrayOf(intPrim), arrayOf(1280))
                        invokeIfPresent(dispBuilder, "setHeight", arrayOf(intPrim), arrayOf(720))
                        invokeIfPresent(dispBuilder, "setHorizontalDpi", arrayOf(intPrim), arrayOf(160))
                        invokeIfPresent(dispBuilder, "setVerticalDpi", arrayOf(intPrim), arrayOf(160))
                        invokeIfPresent(dispBuilder, "setRefreshRate", arrayOf(intPrim), arrayOf(if (vm.nativeSpeedMode) 120 else 60))
                        val dispConfig = displayBuilderClass.getMethod("build").invoke(dispBuilder)
                        if (dispConfig != null) {
                            invokeIfPresent(customBuilder, "setDisplayConfig", arrayOf(displayConfigClass), arrayOf(dispConfig))
                        }
                    }
                }
                if (vm.vGpuEnabled || vm.enable3dAcceleration || vm.virglOpenGlEs) {
                    runCatching {
                        val gpuBuilderClass = Class.forName(
                            "android.system.virtualmachine.VirtualMachineCustomImageConfig\$GpuConfig\$Builder"
                        )
                        val gpuConfigClass = Class.forName(
                            "android.system.virtualmachine.VirtualMachineCustomImageConfig\$GpuConfig"
                        )
                        val gpuBuilder = instantiateReflectionBuilder(gpuBuilderClass, context, gpuConfigClass)
                        if (gpuBuilder != null) {
                            invokeIfPresent(gpuBuilder, "setBackend", arrayOf(String::class.java), arrayOf(gpuBackendName))
                            invokeIfPresent(
                                gpuBuilder,
                                "setContextTypes",
                                arrayOf(Array<String>::class.java),
                                arrayOf(arrayOf("virgl2", "gfxstream-vulkan", "cross-domain"))
                            )
                            invokeIfPresent(gpuBuilder, "setEgl", arrayOf(booleanPrim), arrayOf(true))
                            invokeIfPresent(gpuBuilder, "setGles", arrayOf(booleanPrim), arrayOf(true))
                            invokeIfPresent(gpuBuilder, "setVulkan", arrayOf(booleanPrim), arrayOf(true))
                            invokeIfPresent(gpuBuilder, "setSurfaceless", arrayOf(booleanPrim), arrayOf(true))
                            val gpuConfig = gpuBuilderClass.getMethod("build").invoke(gpuBuilder)
                            if (gpuConfig != null) {
                                avfGpuConfigured = invokeIfPresent(customBuilder, "setGpuConfig", arrayOf(gpuConfigClass), arrayOf(gpuConfig))
                            }
                        }
                    }
                }
                val customConfig = customBuilderClass.getMethod("build").invoke(customBuilder)
                    ?: return AvfStartResult.Unavailable("CustomImageConfig.Builder.build() returned null", details)

                onLog(
                    "PREFLIGHT",
                    "[AVF-TUNING] uclampBoost=${if (uclampBoosted) "ON" else "N/A"} | hugePages=${if (hugePagesEnabled) "ON" else "N/A"} | gpu=${if (avfGpuConfigured) gpuBackendName else "2D"} | cpuTopo=${if (topo == CPU_TOPOLOGY_MATCH_HOST) "MATCH_HOST" else "ONE_CPU"}"
                )

                val setCustomMethod = vmConfigBuilderClass.methods.firstOrNull {
                    it.name == "setCustomImageConfig" && it.parameterTypes.size == 1
                } ?: return AvfStartResult.Unavailable(
                    "VirtualMachineConfig.Builder.setCustomImageConfig() is unavailable on this Android build",
                    details
                )
                setCustomMethod.invoke(vmBuilder, customConfig)
            }

            val vmConfig = vmConfigBuilderClass.getMethod("build").invoke(vmBuilder)
                ?: return AvfStartResult.Unavailable("VirtualMachineConfig.Builder.build() returned null", details)

            // Delete previous VM instance with the same name so updated RAM/disks apply cleanly
            runCatching {
                vmmClass.getMethod("delete", String::class.java).invoke(vmm, safeAvfName)
            }

            val createMethod = vmmClass.methods.firstOrNull {
                it.name == "create" && it.parameterTypes.size == 2 && it.parameterTypes[0] == String::class.java
            }
            val getOrCreateMethod = vmmClass.methods.firstOrNull {
                it.name == "getOrCreate" && it.parameterTypes.size == 2 && it.parameterTypes[0] == String::class.java
            }
            if (createMethod == null && getOrCreateMethod == null) {
                return AvfStartResult.Unavailable("VirtualMachineManager.create() not found", details)
            }

            var avfVm = runCatching {
                createMethod?.invoke(vmm, safeAvfName, vmConfig)
            }.getOrNull() ?: runCatching {
                getOrCreateMethod?.invoke(vmm, safeAvfName, vmConfig)
            }.getOrNull()

            // Production OEM stability retry: if DEBUG_LEVEL_FULL / hugePages / MATCH_HOST is rejected by strict pKVM ROMs,
            // fall back cleanly to DEBUG_LEVEL_NONE + ONE_CPU without hugePages!
            if (avfVm == null) {
                onLog("SYSTEM", "[AVF-STABILITY] Primary AVF config rejected — retrying with DEBUG_LEVEL_NONE + safe topology...")
                invokeIfPresent(vmBuilder, "setDebugLevel", arrayOf(intPrim), arrayOf(DEBUG_LEVEL_NONE))
                invokeIfPresent(vmBuilder, "setCpuTopology", arrayOf(intPrim), arrayOf(CPU_TOPOLOGY_ONE_CPU))
                invokeIfPresent(vmBuilder, "setHugePages", arrayOf(booleanPrim), arrayOf(false))
                val safeVmConfig = runCatching { vmConfigBuilderClass.getMethod("build").invoke(vmBuilder) }.getOrNull()
                if (safeVmConfig != null) {
                    runCatching { vmmClass.getMethod("delete", String::class.java).invoke(vmm, safeAvfName) }
                    avfVm = runCatching {
                        createMethod?.invoke(vmm, safeAvfName, safeVmConfig)
                    }.getOrNull() ?: runCatching {
                        getOrCreateMethod?.invoke(vmm, safeAvfName, safeVmConfig)
                    }.getOrNull()
                }
            }
            if (avfVm == null) {
                return AvfStartResult.Unavailable("VirtualMachineManager.create() returned null", details)
            }
            val avfVmClass = avfVm.javaClass

            val runningFlag = AtomicBoolean(true)
            val callbackExecutor = createSafeCallbackExecutor(runningFlag)
            val callbackProxy = Proxy.newProxyInstance(
                callbackClass.classLoader,
                arrayOf(callbackClass)
            ) { _, method, args ->
                runCatching {
                    when (method.name) {
                        "onPayloadStarted" -> onLog("SYSTEM", "[AVF-EL2] Guest payload started in pKVM/Gunyah hypervisor.")
                        "onPayloadReady" -> onLog("SYSTEM", "[AVF-EL2] Guest payload ready.")
                        "onPayloadFinished" -> {
                            val code = args?.getOrNull(1)
                            onLog("SYSTEM", "[AVF-EL2] Guest payload finished (exitCode=$code).")
                        }
                        "onError" -> {
                            val code = args?.getOrNull(1)
                            val msg = args?.getOrNull(2)?.toString() ?: "Unknown AVF error"
                            onLog("STDERR", "[AVF-EL2] VM error (code=$code): $msg")
                        }
                        "onStopped" -> {
                            val reasonCode = args?.getOrNull(1)
                            if (runningFlag.compareAndSet(true, false)) {
                                onLog("SYSTEM", "[AVF-EL2] VirtualMachine stopped (reason=$reasonCode).")
                                onVmExited("AVF VirtualMachine stopped (reason=$reasonCode)")
                            }
                        }
                    }
                }
                null
            }

            val setCallbackMethod = avfVmClass.methods.firstOrNull {
                it.name == "setCallback" && it.parameterTypes.size == 2
            }
            setCallbackMethod?.invoke(avfVm, callbackExecutor, callbackProxy)

            // Launch the real EL2 VM!
            avfVmClass.getMethod("run").invoke(avfVm)

            val consoleIn: OutputStream? = runCatching {
                avfVmClass.getMethod("getConsoleInput").invoke(avfVm) as? OutputStream
            }.getOrNull()
            val consoleOut: InputStream? = runCatching {
                avfVmClass.getMethod("getConsoleOutput").invoke(avfVm) as? InputStream
            }.getOrNull()
            val logOut: InputStream? = runCatching {
                avfVmClass.getMethod("getLogOutput").invoke(avfVm) as? InputStream
            }.getOrNull()

            if (consoleOut != null) {
                startStreamPump("SnapVM-AVF-Console", consoleOut, runningFlag) { chunk ->
                    onSerialChunk(chunk)
                    chunk.lines().filter { it.isNotBlank() }.forEach { line ->
                        onLog("STDOUT", line)
                    }
                }
            }
            if (logOut != null) {
                startStreamPump("SnapVM-AVF-Log", logOut, runningFlag) { chunk ->
                    chunk.lines().filter { it.isNotBlank() }.forEach { line ->
                        onLog("SYSTEM", "[AVF-LOG] $line")
                    }
                }
            }

            val binderVsockBridge = if (isMicrodroidRequest) {
                MicrodroidVsockBridgeSession(
                    vmId = vm.id,
                    avfVmInstance = avfVm,
                    onLog = onLog
                ).also { bridge ->
                    bridge.startHostBridges(context, isWirelessAdbMode = false)
                }
            } else {
                null
            }

            if (consoleOut != null && microdroidRootfsPlan != null &&
                (microdroidRootfsPlan.hasLinuxRootfs || microdroidRootfsPlan.box64WineEnabled)
            ) {
                runCatching {
                    consoleIn?.write((microdroidRootfsPlan.bootstrapScriptContent + "\n").toByteArray(Charsets.UTF_8))
                    consoleIn?.flush()
                }
            }

            val session = object : AvfVirtualMachineSession {
                override val mode: String = "AVF_VMM_BINDER"
                override val engineId: String = engineId
                override val vmName: String = safeAvfName
                override val summary: String = buildString {
                    append("Native Android AVF (${if (useProtected) "Protected EL2" else "Unprotected pKVM"}, ${vm.ramLimitMb} MB RAM, ${vm.cpuCores} vCPU")
                    if (microdroidRootfsPlan?.box64WineEnabled == true) {
                        append(", Box64+Wine llvmpipe")
                    } else if (microdroidRootfsPlan?.hasLinuxRootfs == true) {
                        append(", RootFS: ${microdroidRootfsPlan.rootfsDisplayName}")
                    }
                    append(")")
                }
                override val isRunning: Boolean
                    get() = runningFlag.get()
                override val vsockBridge: MicrodroidVsockBridgeSession? = binderVsockBridge
                override val rootfsPlan: MicrodroidEl2RootfsPlan? = microdroidRootfsPlan

                override fun sendSerialInput(text: String) {
                    if (!runningFlag.get()) return
                    val sentViaVsock = binderVsockBridge?.sendRootfsShellCommand(text) == true
                    if (!sentViaVsock) {
                        runCatching {
                            consoleIn?.write(text.toByteArray(Charsets.UTF_8))
                            consoleIn?.flush()
                        }
                    }
                }

                override fun stop() {
                    if (runningFlag.compareAndSet(true, false)) {
                        runCatching { binderVsockBridge?.stop() }
                        runCatching { avfVmClass.getMethod("stop").invoke(avfVm) }
                        runCatching { consoleIn?.close() }
                        runCatching { consoleOut?.close() }
                        runCatching { logOut?.close() }
                    }
                }
            }
            AvfStartResult.Started(session)
        } catch (t: Throwable) {
            val root = unwrapInvocationException(t)
            val msg = "${root.javaClass.simpleName}: ${root.message ?: "AVF launch failed"}"
            details.add(msg)
            AvfStartResult.Unavailable(msg, details)
        }
    }

    private suspend fun tryLaunchViaWirelessAdb(
        context: Context,
        engineId: String,
        vm: VirtualMachineEntity,
        cap: AvfLiveRuntimeCapability,
        primaryImagePath: String,
        driverIsoPath: String?,
        uefiBiosPath: String?,
        kernelPath: String?,
        initrdPath: String?,
        onLog: (stream: String, text: String) -> Unit,
        onSerialChunk: (String) -> Unit,
        onVmExited: (reason: String) -> Unit
    ): AvfStartResult {
        val details = mutableListOf<String>()

        // Step 2a: Probe `/apex/com.android.virt/bin/vm info` via Wireless ADB to see live EL2 support
        val adbProbe = SnapVmAdbBridge.probeAvfViaAdb(context)
        if (!adbProbe.adbConnected) {
            return AvfStartResult.Unavailable(
                adbProbe.error ?: "Wireless ADB not connected",
                details
            )
        }
        onLog("PREFLIGHT", "[AVF-ADB] Connected to Wireless ADB at ${adbProbe.endpoint} (nonPVM=${adbProbe.supportsNonProtectedVm}, pVM=${adbProbe.supportsProtectedVm}, apexVm=${adbProbe.apexVmAvailable})")
        adbProbe.vmInfoOutput.lines().filter { it.isNotBlank() }.take(8).forEach { line ->
            onLog("PREFLIGHT", "[AVF-ADB-INFO] $line")
            details.add(line)
        }

        if (!adbProbe.apexVmAvailable) {
            return AvfStartResult.Unavailable(
                "Wireless ADB connected (${adbProbe.endpoint}), but /apex/com.android.virt/bin/vm is not present on this device.",
                details
            )
        }

        val isMicrodroidRequest = engineId == VirtualizationEngineType.AVF_MICRODROID_EL2 ||
            vm.osFamily.equals("Microdroid", ignoreCase = true) ||
            vm.name.contains("microdroid", ignoreCase = true) ||
            vm.kernelCmdline.contains("microdroid", ignoreCase = true)
        val supportsMicrodroidOs = adbProbe.vmInfoOutput.contains("microdroid", ignoreCase = true)

        if (!adbProbe.supportsNonProtectedVm && !(isMicrodroidRequest && supportsMicrodroidOs)) {
            val reason = "Host EL2 supports Protected Microdroid VMs only (CAPABILITY_NON_PROTECTED_VM=0) — custom unsigned UEFI/Windows uses QEMU 11.1.4"
            details.add(reason)
            return AvfStartResult.Unavailable(reason, details)
        }

        val vmRunCmd: String
        val isProtected: Boolean
        var adbMicrodroidPlan: MicrodroidEl2RootfsPlan? = null
        var stagedBootstrapRemotePath: String? = null
        if (isMicrodroidRequest && supportsMicrodroidOs) {
            isProtected = !adbProbe.supportsNonProtectedVm && adbProbe.supportsProtectedVm
            val microdroidHelpRes = SnapVmAdbBridge.executeShellCommand(
                context,
                "/apex/com.android.virt/bin/vm run-microdroid --help 2>&1",
                timeoutMs = 4000
            )
            val helpOut = if (microdroidHelpRes.success) microdroidHelpRes.output else ""
            if (helpOut.isNotBlank()) {
                onLog("PREFLIGHT", "[AVF-ADB] Probed `vm run-microdroid --help` flags (${helpOut.lines().size} lines)")
            }

            val rootfsPlan = MicrodroidEl2RootfsBridge.prepareLinuxRootfsForMicrodroid(
                context = context,
                vm = vm,
                primaryImagePath = primaryImagePath,
                onLog = onLog
            )
            adbMicrodroidPlan = rootfsPlan
            stagedBootstrapRemotePath = MicrodroidEl2RootfsBridge.stageBootstrapOverWirelessAdb(
                context = context,
                plan = rootfsPlan,
                onLog = onLog
            )

            // Handle attached pVM tar.gz archive, unpacked rootfs directory, or raw .img/.raw storage disk
            var stagedMicrodroidStorage: String? = null
            if (primaryImagePath.isNotBlank()) {
                val primaryFile = File(primaryImagePath)
                if (primaryFile.exists() && primaryFile.isDirectory) {
                    onLog(
                        "SYSTEM",
                        "[AVF-EL2] Protected Microdroid EL2 booting signed APEX microdroid.img (paired Linux RootFS: ${primaryFile.name}/, vsock:${rootfsPlan.vsockControlPort})."
                    )
                } else if (primaryFile.exists() && VmAssetDownloadManager.isGzipFile(primaryFile)) {
                    val slugDir = File(File(context.filesDir, "pvm_images"), primaryFile.nameWithoutExtension.removeSuffix(".tar"))
                    val extractRes = VmAssetDownloadManager.unpackTarGzToDirectory(primaryFile, slugDir)
                    onLog(
                        "SYSTEM",
                        "[AVF-EL2] Unpacked Protected pVM archive '${primaryFile.name}' (${extractRes.extractedFileCount} files -> ${slugDir.name}/)."
                    )
                } else if (primaryFile.exists() && isRawOrIsoAvfCompatibleImage(primaryImagePath, vm.primaryImageFormat) &&
                    helpOut.lowercase().contains("--storage")
                ) {
                    val remoteStorage = "/data/local/tmp/snapvm_avf/${primaryFile.name}"
                    val pushRes = SnapVmAdbBridge.pushFileViaAdbSync(
                        context = context,
                        localFile = primaryFile,
                        remotePath = remoteStorage,
                        maxBytesAllowed = 2048L * 1024L * 1024L
                    )
                    if (pushRes.success) {
                        stagedMicrodroidStorage = pushRes.remotePath
                        onLog("SYSTEM", "[AVF-ADB] Staged Protected Microdroid storage disk -> $stagedMicrodroidStorage")
                    }
                }
            }

            vmRunCmd = buildMicrodroidRunCommandFromHelp(
                helpOutput = helpOut,
                ramLimitMb = vm.ramLimitMb,
                cpuCores = vm.cpuCores,
                nativeSpeedMode = vm.nativeSpeedMode,
                isProtected = isProtected,
                stagedStoragePath = stagedMicrodroidStorage,
                osName = if (adbProbe.vmInfoOutput.contains("microdroid_16k") && helpOut.lowercase().contains("--os")) {
                    "microdroid_16k"
                } else {
                    null
                }
            )
        } else {
            // Check sibling extracted Ferrochrome/pVM files (kernel / initrd / bootloader) when booting a pvm_images image
            val primaryParentDir = primaryImagePath.takeIf { it.isNotBlank() }?.let { File(it).parentFile }
            val ferrochromeInspect = primaryParentDir?.takeIf { it.exists() }?.let {
                VmAssetDownloadManager.inspectExtractedPvmDirectory(it)
            }

            // Build AOSP `vm run` JSON config with files staged to `/data/local/tmp/snapvm_avf/`
            // so ADB UID 2000 never hits `Permission denied (os error 13)` on `/data/user/0/...`.
            val effectiveBootloader = uefiBiosPath?.takeIf { it.isNotBlank() && File(it).exists() }
                ?: ferrochromeInspect?.bootloaderFile?.takeIf { it.exists() }?.absolutePath
                ?: File(File(context.filesDir, "firmware"), "QEMU_EFI.fd").takeIf { it.exists() }?.absolutePath
                ?: File(File(context.filesDir, "firmware"), "AAVMF_CODE.fd").takeIf { it.exists() }?.absolutePath
            val effectiveKernel = kernelPath?.takeIf { it.isNotBlank() && File(it).exists() }
                ?: ferrochromeInspect?.kernelFile?.takeIf { it.exists() }?.absolutePath
            val effectiveInitrd = initrdPath?.takeIf { it.isNotBlank() && File(it).exists() }
                ?: ferrochromeInspect?.initrdFile?.takeIf { it.exists() }?.absolutePath

            if (effectiveKernel == null && effectiveBootloader == null) {
                val msg = "AVF Wireless ADB `vm run` needs an ARM64 kernel or UEFI bootloader (QEMU_EFI.fd); none attached."
                details.add(msg)
                return AvfStartResult.Unavailable(msg, details)
            }

            suspend fun stagePathForAdb(localPath: String?, label: String, maxMb: Long): String? {
                if (localPath.isNullOrBlank()) return null
                val f = File(localPath)
                if (!f.exists() || f.isDirectory) return null
                if (localPath.startsWith("/data/local/tmp/")) return localPath
                val remotePath = "/data/local/tmp/snapvm_avf/${f.name}"
                val pushRes = SnapVmAdbBridge.pushFileViaAdbSync(
                    context = context,
                    localFile = f,
                    remotePath = remotePath,
                    maxBytesAllowed = maxMb * 1024L * 1024L
                )
                return if (pushRes.success) {
                    val statusTag = if (pushRes.skippedAlreadyPresent) "cached" else "${pushRes.bytesTransferred / 1024} KB pushed"
                    onLog("SYSTEM", "[AVF-ADB] Staged $label -> $remotePath ($statusTag)")
                    pushRes.remotePath
                } else {
                    onLog("SYSTEM", "[AVF-ADB] Staging $label skipped (${pushRes.error})")
                    null
                }
            }

            val stagedKernel = stagePathForAdb(effectiveKernel, "kernel", 256L)
            val stagedInitrd = stagePathForAdb(effectiveInitrd, "initrd", 256L)
            val stagedBootloader = if (stagedKernel == null) stagePathForAdb(effectiveBootloader, "UEFI bootloader", 64L) else null
            val rawPrimary = primaryImagePath.takeIf { it.isNotBlank() && File(it).exists() }
            val stagedPrimary = stagePathForAdb(rawPrimary, "primary disk", 4096L)
            val stagedIso = stagePathForAdb(driverIsoPath?.takeIf { it.isNotBlank() && File(it).exists() }, "ISO", 4096L)

            if (stagedKernel == null && stagedBootloader == null) {
                val msg = "Failed to stage kernel/UEFI bootloader into /data/local/tmp/snapvm_avf/ via Wireless ADB"
                details.add(msg)
                return AvfStartResult.Unavailable(msg, details)
            }
            if (!rawPrimary.isNullOrBlank() && stagedPrimary == null) {
                val sizeMb = File(rawPrimary).length() / (1024L * 1024L)
                val msg = "Disk '${File(rawPrimary).name}' (${sizeMb} MB) exceeds 4096 MB ADB staging budget for unprotected `vm run` — routing via QEMU 11.1.4 direct app FD."
                details.add(msg)
                return AvfStartResult.Unavailable(msg, details)
            }

            isProtected = !adbProbe.supportsNonProtectedVm && adbProbe.supportsProtectedVm
            val configJson = buildAdbVmRunConfigJson(
                vm = vm,
                primaryImagePath = stagedPrimary ?: "",
                driverIsoPath = stagedIso,
                effectiveBootloader = stagedBootloader,
                effectiveKernel = stagedKernel,
                effectiveInitrd = stagedInitrd,
                isProtected = isProtected
            )

            val remoteConfigPath = "/data/local/tmp/snapvm_avf/snapvm_avf_${vm.id}.json"
            val b64Config = Base64.encodeToString(configJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val writeRes = SnapVmAdbBridge.executeShellCommand(
                context,
                "mkdir -p /data/local/tmp/snapvm_avf && chmod 755 /data/local/tmp/snapvm_avf && echo '$b64Config' | base64 -d > $remoteConfigPath && chmod 644 $remoteConfigPath 2>&1"
            )
            if (!writeRes.success) {
                return AvfStartResult.Unavailable(
                    "Failed to stage AVF config via Wireless ADB: ${writeRes.error}",
                    details
                )
            }
            vmRunCmd = "/apex/com.android.virt/bin/vm run $remoteConfigPath 2>&1"
        }

        val earlyOutput = mutableListOf<String>()
        val closedEarly = AtomicBoolean(false)
        val runningFlag = AtomicBoolean(true)

        onLog("CMD", "[AVF-ADB] adb shell $vmRunCmd")

        val shellRes = SnapVmAdbBridge.startInteractiveAdbShell(
            context = context,
            shellCmd = vmRunCmd,
            onOutputChunk = { chunk ->
                synchronized(earlyOutput) {
                    if (earlyOutput.size < 40) {
                        chunk.lines().filter { it.isNotBlank() }.forEach { earlyOutput.add(it) }
                    }
                }
                onSerialChunk(chunk)
                chunk.lines().filter { it.isNotBlank() }.forEach { line ->
                    onLog("STDOUT", "[AVF-ADB] $line")
                }
            },
            onClosed = { closeReason ->
                closedEarly.set(true)
                if (runningFlag.compareAndSet(true, false)) {
                    onVmExited(closeReason ?: "AVF ADB shell exited")
                }
            }
        )

        val adbSession = shellRes.getOrElse { err ->
            return AvfStartResult.Unavailable(
                "Wireless ADB interactive shell failed: ${err.message}",
                details
            )
        }

        // Wait 1.6s to confirm `/apex/com.android.virt/bin/vm run` stayed running instead of rejecting immediately
        delay(1600L)
        if (closedEarly.get() || !adbSession.isOpen) {
            val realErrorTail = synchronized(earlyOutput) { earlyOutput.takeLast(4).joinToString(" | ") }
            val reason = if (realErrorTail.isNotBlank()) {
                "/apex/com.android.virt/bin/vm run rejected launch: $realErrorTail"
            } else {
                "/apex/com.android.virt/bin/vm run exited immediately over Wireless ADB."
            }
            synchronized(earlyOutput) { details.addAll(earlyOutput) }
            return AvfStartResult.Unavailable(reason, details)
        }

        val adbVsockBridge = if (isMicrodroidRequest) {
            MicrodroidVsockBridgeSession(
                vmId = vm.id,
                avfVmInstance = null,
                onLog = onLog
            ).also { bridge ->
                bridge.startHostBridges(context, isWirelessAdbMode = true)
            }
        } else {
            null
        }

        if (adbMicrodroidPlan != null && (adbMicrodroidPlan.hasLinuxRootfs || adbMicrodroidPlan.box64WineEnabled)) {
            val bootstrapCmd = if (!stagedBootstrapRemotePath.isNullOrBlank()) {
                "sh $stagedBootstrapRemotePath\n"
            } else {
                adbMicrodroidPlan.bootstrapScriptContent + "\n"
            }
            adbSession.sendInput(bootstrapCmd)
        }

        val session = object : AvfVirtualMachineSession {
            override val mode: String = "AVF_WIRELESS_ADB"
            override val engineId: String = engineId
            override val vmName: String = "snapvm_adb_${vm.id}"
            override val summary: String = buildString {
                append("AVF via Wireless ADB (${adbSession.endpoint}, ${if (isProtected) "Protected EL2" else "Unprotected pKVM"}")
                if (adbMicrodroidPlan?.box64WineEnabled == true) {
                    append(", Box64+Wine llvmpipe")
                } else if (adbMicrodroidPlan?.hasLinuxRootfs == true) {
                    append(", RootFS: ${adbMicrodroidPlan.rootfsDisplayName}")
                }
                append(")")
            }
            override val isRunning: Boolean
                get() = runningFlag.get() && adbSession.isOpen
            override val vsockBridge: MicrodroidVsockBridgeSession? = adbVsockBridge
            override val rootfsPlan: MicrodroidEl2RootfsPlan? = adbMicrodroidPlan

            override fun sendSerialInput(text: String) {
                if (!runningFlag.get()) return
                val sentViaVsock = adbVsockBridge?.sendRootfsShellCommand(text) == true
                if (!sentViaVsock) {
                    adbSession.sendInput(text)
                }
            }

            override fun stop() {
                if (runningFlag.compareAndSet(true, false)) {
                    runCatching { adbVsockBridge?.stop() }
                    adbSession.stop()
                }
            }
        }
        return AvfStartResult.Started(session)
    }

    private fun startStreamPump(
        threadName: String,
        stream: InputStream,
        runningFlag: AtomicBoolean,
        onChunk: (String) -> Unit
    ) {
        Thread({
            val buf = ByteArray(2048)
            try {
                while (runningFlag.get()) {
                    val read = stream.read(buf)
                    if (read <= 0) break
                    val text = String(buf, 0, read, Charsets.UTF_8)
                    if (text.isNotEmpty()) onChunk(text)
                }
            } catch (_: Throwable) {
            }
        }, threadName).apply {
            isDaemon = true
            start()
        }
    }

    private fun invokeIfPresent(
        target: Any,
        methodName: String,
        paramTypes: Array<Class<*>>,
        args: Array<Any>
    ): Boolean {
        return runCatching {
            val method = target.javaClass.getMethod(methodName, *paramTypes)
            method.invoke(target, *args)
            true
        }.getOrDefault(false)
    }

    private fun instantiateReflectionBuilder(
        builderClass: Class<*>,
        context: Context,
        ownerClass: Class<*>? = null
    ): Any? {
        runCatching {
            return builderClass.getConstructor().newInstance()
        }
        runCatching {
            val ctor = builderClass.getDeclaredConstructor()
            ctor.isAccessible = true
            return ctor.newInstance()
        }
        runCatching {
            val ctor = builderClass.getDeclaredConstructor(Context::class.java)
            ctor.isAccessible = true
            return ctor.newInstance(context)
        }
        for (ctor in builderClass.declaredConstructors) {
            val params = ctor.parameterTypes
            if (params.size == 1 && params[0].isAssignableFrom(context.javaClass)) {
                runCatching {
                    ctor.isAccessible = true
                    return ctor.newInstance(context)
                }
            }
        }
        if (ownerClass != null) {
            for (methodName in listOf("newBuilder", "builder", "createBuilder")) {
                runCatching {
                    val m = ownerClass.getDeclaredMethod(methodName)
                    m.isAccessible = true
                    val b = m.invoke(null)
                    if (b != null) return b
                }
                runCatching {
                    val m = ownerClass.getDeclaredMethod(methodName, Context::class.java)
                    m.isAccessible = true
                    val b = m.invoke(null, context)
                    if (b != null) return b
                }
            }
        }
        return null
    }

    private fun describeConstructors(clazz: Class<*>): String =
        clazz.declaredConstructors.joinToString(", ") { ctor ->
            "(${ctor.parameterTypes.joinToString { it.simpleName }})"
        }.ifBlank { "none" }

    private fun unwrapInvocationException(t: Throwable): Throwable {
        var cur: Throwable = t
        while (cur is java.lang.reflect.InvocationTargetException && cur.targetException != null) {
            cur = cur.targetException
        }
        return cur
    }

    private val sharedAvfCallbackExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "SnapVM-AVF-Callback").apply { isDaemon = true }
    }

    /**
     * Never-rejecting executor for Android Virtualization Framework Binder callbacks.
     * Drops late callbacks once [activeFlag] is cleared without throwing RejectedExecutionException.
     */
    internal fun createSafeCallbackExecutor(activeFlag: AtomicBoolean): Executor = Executor { command ->
        if (!activeFlag.get()) return@Executor
        runCatching {
            sharedAvfCallbackExecutor.execute {
                if (activeFlag.get()) {
                    runCatching { command.run() }
                }
            }
        }
    }

    fun buildAdbVmRunConfigJson(
        vm: VirtualMachineEntity,
        primaryImagePath: String,
        driverIsoPath: String?,
        effectiveBootloader: String?,
        effectiveKernel: String?,
        effectiveInitrd: String?,
        isProtected: Boolean
    ): String {
        return buildString {
            appendLine("{")
            appendLine("  \"name\": \"snapvm_adb_${vm.id}\",")
            if (effectiveKernel != null) {
                appendLine("  \"kernel\": \"${escapeJsonString(effectiveKernel)}\",")
                if (effectiveInitrd != null) {
                    appendLine("  \"initrd\": \"${escapeJsonString(effectiveInitrd)}\",")
                }
                val cmdline = vm.kernelCmdline.takeIf { it.isNotBlank() } ?: "console=hvc0"
                appendLine("  \"params\": \"${escapeJsonString(cmdline)}\",")
            } else if (effectiveBootloader != null) {
                appendLine("  \"bootloader\": \"${escapeJsonString(effectiveBootloader)}\",")
            }
            appendLine("  \"protected\": $isProtected,")
            appendLine("  \"cpu_topology\": \"${if (vm.cpuCores > 1) "match_host" else "one_cpu"}\",")
            appendLine("  \"platform_version\": \"~1.0\",")
            appendLine("  \"memory_mib\": ${vm.ramLimitMb.coerceIn(256, 12288)},")
            if (vm.nativeSpeedMode) {
                appendLine("  \"hugepages\": true,")
            }
            if (vm.nativeSpeedMode || vm.pinPerformanceCores) {
                appendLine("  \"boost_uclamp\": true,")
            }
            appendLine("  \"balloon\": ${vm.virtioBalloonEnabled},")
            appendLine("  \"debuggable\": true,")
            appendLine("  \"console_out\": true,")
            appendLine("  \"connect_console\": true,")
            appendLine("  \"console_input_device\": \"hvc0\",")
            appendLine("  \"network\": true,")
            appendLine("  \"input\": {")
            appendLine("    \"touchscreen\": true,")
            appendLine("    \"keyboard\": true,")
            appendLine("    \"mouse\": true,")
            appendLine("    \"trackpad\": true")
            appendLine("  },")
            if (vm.vGpuEnabled || vm.enable3dAcceleration || vm.virglOpenGlEs) {
                val gpuBackend = if (vm.gpuAccelMode == "RUTABAGA_VULKAN" || vm.vgaCard == "virtio-gpu-rutabaga" || vm.vgaCard == "virtio-gpu-gl-venus") {
                    "gfxstream"
                } else {
                    "virglrenderer"
                }
                appendLine("  \"gpu\": {")
                appendLine("    \"backend\": \"$gpuBackend\",")
                appendLine("    \"context_types\": [\"virgl2\", \"gfxstream-vulkan\", \"cross-domain\"],")
                appendLine("    \"egl\": true,")
                appendLine("    \"gles\": true,")
                appendLine("    \"vulkan\": true,")
                appendLine("    \"surfaceless\": true")
                appendLine("  },")
            }
            appendLine("  \"disks\": [")
            val diskEntries = mutableListOf<String>()
            if (primaryImagePath.isNotBlank()) {
                val writable = !(primaryImagePath.lowercase().endsWith(".iso") || vm.primaryImageFormat.equals("ISO", ignoreCase = true))
                diskEntries.add("    {\"image\": \"${escapeJsonString(primaryImagePath)}\", \"partitions\": [], \"writable\": $writable}")
            }
            if (!driverIsoPath.isNullOrBlank()) {
                diskEntries.add("    {\"image\": \"${escapeJsonString(driverIsoPath)}\", \"partitions\": [], \"writable\": false}")
            }
            appendLine(diskEntries.joinToString(",\n"))
            appendLine("  ]")
            appendLine("}")
        }
    }

    fun evaluateBalloonLmkGuard(
        hostAvailableRamMb: Long,
        hostTotalRamMb: Long,
        currentGuestRamMb: Int,
        trimMemoryLevel: Int = 0
    ): QemuNextGenGpuAndAeroEngine.AvfBalloonLmkDecision =
        QemuNextGenGpuAndAeroEngine.evaluateAvfBalloonLmkGuard(
            hostAvailableRamMb = hostAvailableRamMb,
            hostTotalRamMb = hostTotalRamMb,
            currentGuestRamMb = currentGuestRamMb,
            trimMemoryLevel = trimMemoryLevel
        )

    fun defaultHyprwinBridgeSpec(): QemuNextGenGpuAndAeroEngine.HyprwinShmBridgeSpec =
        QemuNextGenGpuAndAeroEngine.HyprwinShmBridgeSpec()

    private fun escapeJsonString(raw: String): String =
        raw.replace("\\", "\\\\").replace("\"", "\\\"")
}
