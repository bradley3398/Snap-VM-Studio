package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.BatteryManager
import android.os.StatFs
import com.ruralerides.snapvm.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Privacy-sanitized live telemetry packer, persistent Snappy preferences,
 * local memory (`.snappy_memory.json`), Session Stability Scorecards (`.snappy_scorecards.json`),
 * and Snappy Vision JPEG compressor (<= 720px, ~60-100 KB).
 */
object SnappyContextPacker {

    const val MEMORY_FILE_NAME = ".snappy_memory.json"
    const val SCORECARDS_FILE_NAME = ".snappy_scorecards.json"
    private const val PREFS_NAME = "snapvm_snappy_copilot_prefs"

    enum class ExplanationStyle(val id: String, val label: String) {
        AUTO("auto", "Auto"),
        SIMPLE("simple", "Simple"),
        PRO_ENGINEER("pro", "Pro Engineer");

        companion object {
            fun fromId(id: String?): ExplanationStyle =
                entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
        }
    }

    data class SnappySettings(
        val onlineModeEnabled: Boolean = true,
        val visionEnabled: Boolean = true,
        val twoWayVoiceEnabled: Boolean = false,
        val floatingBubbleEnabled: Boolean = true,
        val autoDownloadRuntimesSilently: Boolean = false,
        val crashLoopBreakerEnabled: Boolean = true,
        val explanationStyle: ExplanationStyle = ExplanationStyle.AUTO,
        val userApiKeyOverride: String = "",
        val preferredModel: String = "auto",
        val reasoningDepth: SnappyCloudClient.ReasoningDepth = SnappyCloudClient.ReasoningDepth.BALANCED,
        val deepMemoryContextEnabled: Boolean = true,
        val autoCheckApiOnOpen: Boolean = true,
        val startupAutoCheckupEnabled: Boolean = false,
        val quickPillDockEnabled: Boolean = true,
        val autoHideQuickPillEnabled: Boolean = true
    ) {
        fun hasAnyOnlineKey(): Boolean =
            userApiKeyOverride.isNotBlank() ||
                BuildConfig.SNAPPY_API_KEY.isNotBlank() ||
                BuildConfig.SNAPPY_API_KEY_BACKUP.isNotBlank() ||
                BuildConfig.SNAPPY_API_KEY_TERTIARY.isNotBlank()

        fun isOnlineReady(): Boolean = onlineModeEnabled && hasAnyOnlineKey()

        fun statusBadgeLabel(): String =
            if (isOnlineReady()) "Snappy Online Ready" else "Snappy Offline Mode"
    }

    data class SessionScorecard(
        val appKey: String,
        val profileLabel: String,
        val avgFps: Float,
        val onePercentLowFps: Float,
        val peakTempC: Float,
        val peakRamMb: Int,
        val crashFreeMinutes: Int,
        val audioUnderruns: Int,
        val updatedAtMs: Long = System.currentTimeMillis()
    ) {
        fun toJson(): JSONObject = JSONObject().apply {
            put("appKey", appKey)
            put("profileLabel", profileLabel)
            put("avgFps", avgFps.toDouble())
            put("onePercentLowFps", onePercentLowFps.toDouble())
            put("peakTempC", peakTempC.toDouble())
            put("peakRamMb", peakRamMb)
            put("crashFreeMinutes", crashFreeMinutes)
            put("audioUnderruns", audioUnderruns)
            put("updatedAtMs", updatedAtMs)
        }

        companion object {
            fun fromJson(obj: JSONObject): SessionScorecard = SessionScorecard(
                appKey = obj.optString("appKey", "session"),
                profileLabel = obj.optString("profileLabel", "Default"),
                avgFps = obj.optDouble("avgFps", 0.0).toFloat(),
                onePercentLowFps = obj.optDouble("onePercentLowFps", 0.0).toFloat(),
                peakTempC = obj.optDouble("peakTempC", 0.0).toFloat(),
                peakRamMb = obj.optInt("peakRamMb", 0),
                crashFreeMinutes = obj.optInt("crashFreeMinutes", 0),
                audioUnderruns = obj.optInt("audioUnderruns", 0),
                updatedAtMs = obj.optLong("updatedAtMs", 0L)
            )
        }
    }

    data class BatteryDrainSnapshot(
        val batteryPercent: Int,
        val currentMa: Int,
        val tempC: Float,
        val isCharging: Boolean,
        val estimatedRuntimeMinutes: Int
    )

    data class StorageBreakdown(
        val freeStorageMb: Long,
        val dxTempMb: Long,
        val staleInstallersMb: Long,
        val oldRegBackupsMb: Long,
        val shaderCacheMb: Long
    )

    data class TelemetryInput(
        val containerId: Int = 1,
        val containerName: String = "Default Container",
        val runtimeLabel: String = "Vanilla Wine",
        val windowsEraTheme: String = "win10_dark",
        val hodllMode: String = "box64_native",
        val cpuTopology: String = "",
        val syncMode: String = "auto",
        val governorState: String = "Balanced",
        val gpuTier: String = "WineD3D OpenGL",
        val adrenoDriverLabel: String = "System",
        val bcnGate: String = "auto",
        val dxvkConfPresent: Boolean = false,
        val liveFps: Float = 0f,
        val onePercentLowFps: Float = 0f,
        val frameTimeMs: Float = 0f,
        val audioUnderruns: Int = 0,
        val battery: BatteryDrainSnapshot = BatteryDrainSnapshot(80, 450, 35.0f, false, 240),
        val freeRamMb: Int = 2048,
        val thermalStatus: String = "Nominal",
        val targetExePath: String? = null,
        val targetPeArch: String = "Unknown",
        val missingDlls: List<String> = emptyList(),
        val frameworkFingerprint: String = "Unknown",
        val lastExitCode: Int? = null,
        val detectedHexErrorCodes: List<String> = emptyList(),
        val wineLogLines: List<String> = emptyList(),
        val runningWinePidCount: Int = 0,
        val hibernatedPidCount: Int = 0,
        val x11WindowBoundsSummary: String = "none",
        val systemRegHealthy: Boolean = true,
        val brokenShortcutCount: Int = 0,
        val storage: StorageBreakdown = StorageBreakdown(2048L, 0L, 0L, 0L, 0L),
        val memoryPreferences: Map<String, String> = emptyMap(),
        val recentScorecards: List<SessionScorecard> = emptyList(),
        val isAdvancedMode: Boolean = false,
        val isVmMode: Boolean = false,
        val vmArchitecture: String = "",
        val vmOsFamily: String = "",
        val vmEngineType: String = "",
        val vmCpuCores: Int = 0,
        val vmRamLimitMb: Int = 0,
        val vmGpuAccelMode: String = "",
        val vmVgaCard: String = "",
        val vmBootloaderMode: String = "",
        val vmStorageController: String = "",
        val vmNicModel: String = "",
        val vmPortForwards: String = "",
        val vmVncConnected: Boolean = false,
        val vmSerialTail: List<String> = emptyList(),
        val vmHealthFindings: List<String> = emptyList()
    )

    private val _settings = MutableStateFlow(SnappySettings())
    val settings: StateFlow<SnappySettings> = _settings.asStateFlow()

    fun loadSettings(context: Context): SnappySettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawModel = prefs.getString("preferred_model", "auto").orEmpty().ifBlank { "auto" }
        val normalizedModel = SnappyCloudClient.normalizePreferredModel(rawModel)
        if (!rawModel.equals(normalizedModel, ignoreCase = true)) {
            prefs.edit().putString("preferred_model", normalizedModel).apply()
        }
        val loaded = SnappySettings(
            onlineModeEnabled = prefs.getBoolean("online_mode", true),
            visionEnabled = prefs.getBoolean("vision_enabled", true),
            twoWayVoiceEnabled = prefs.getBoolean("two_way_voice", false),
            floatingBubbleEnabled = prefs.getBoolean("floating_bubble", true),
            autoDownloadRuntimesSilently = prefs.getBoolean("auto_download_silent", false),
            crashLoopBreakerEnabled = prefs.getBoolean("crash_loop_breaker", true),
            explanationStyle = ExplanationStyle.fromId(prefs.getString("explanation_style", "auto")),
            userApiKeyOverride = prefs.getString("user_api_key_override", "").orEmpty().trim(),
            preferredModel = normalizedModel,
            reasoningDepth = SnappyCloudClient.ReasoningDepth.fromId(prefs.getString("reasoning_depth", "balanced")),
            deepMemoryContextEnabled = prefs.getBoolean("deep_memory_context", true),
            autoCheckApiOnOpen = prefs.getBoolean("auto_check_api_on_open", true),
            startupAutoCheckupEnabled = prefs.getBoolean("startup_auto_checkup", false),
            quickPillDockEnabled = prefs.getBoolean("quick_pill_dock_enabled", true),
            autoHideQuickPillEnabled = prefs.getBoolean("auto_hide_quick_pill_enabled", true)
        )
        _settings.value = loaded
        return loaded
    }

    fun updateSettings(context: Context, transform: (SnappySettings) -> SnappySettings): SnappySettings {
        val current = loadSettings(context)
        val rawUpdated = transform(current)
        val updated = rawUpdated.copy(
            preferredModel = SnappyCloudClient.normalizePreferredModel(rawUpdated.preferredModel)
        )
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("online_mode", updated.onlineModeEnabled)
            .putBoolean("vision_enabled", updated.visionEnabled)
            .putBoolean("two_way_voice", updated.twoWayVoiceEnabled)
            .putBoolean("floating_bubble", updated.floatingBubbleEnabled)
            .putBoolean("auto_download_silent", updated.autoDownloadRuntimesSilently)
            .putBoolean("crash_loop_breaker", updated.crashLoopBreakerEnabled)
            .putString("explanation_style", updated.explanationStyle.id)
            .putString("user_api_key_override", updated.userApiKeyOverride.trim())
            .putString("preferred_model", updated.preferredModel)
            .putString("reasoning_depth", updated.reasoningDepth.id)
            .putBoolean("deep_memory_context", updated.deepMemoryContextEnabled)
            .putBoolean("auto_check_api_on_open", updated.autoCheckApiOnOpen)
            .putBoolean("startup_auto_checkup", updated.startupAutoCheckupEnabled)
            .putBoolean("quick_pill_dock_enabled", updated.quickPillDockEnabled)
            .putBoolean("auto_hide_quick_pill_enabled", updated.autoHideQuickPillEnabled)
            .apply()
        _settings.value = updated
        return updated
    }

    // -------------------------------------------------------------------------
    // Privacy Sanitizer — redacts personal paths, usernames, emails & API keys
    // -------------------------------------------------------------------------

    private val apiKeyRegex = Regex("""(AIza[0-9A-Za-z_\-]{16,}|AQ\.[0-9A-Za-z._\-]{16,}|AQ[0-9A-Za-z._\-]{16,}|sk-[0-9A-Za-z]{16,}|Bearer\s+[0-9A-Za-z._\-]{12,})""")
    private val emailRegex = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val androidUserPathRegex = Regex("""/(?:storage/emulated/\d+|sdcard|data/user/\d+/[^/\s]+|data/data/[^/\s]+)""")
    private val windowsUserPathRegex = Regex("""(?i)([A-Z]:\\users\\)([^\\/\s"']+)""")
    private val unixHomePathRegex = Regex("""/home/([^/\s]+)""")

    fun sanitizeText(raw: String): String {
        if (raw.isEmpty()) return raw
        var out = raw
        out = apiKeyRegex.replace(out, "[REDACTED_KEY]")
        out = emailRegex.replace(out, "[REDACTED_EMAIL]")
        out = androidUserPathRegex.replace(out, "<ANDROID_STORAGE>")
        out = windowsUserPathRegex.replace(out) { m -> "${m.groupValues[1]}<USER>" }
        out = unixHomePathRegex.replace(out, "/home/<USER>")
        return out
    }

    fun extractHexErrorCodes(lines: List<String>): List<String> {
        val hexRegex = Regex("""(?i)\b0x(?:c000[0-9a-f]{4}|8007[0-9a-f]{4}|8000[0-9a-f]{4})\b""")
        val found = linkedSetOf<String>()
        lines.forEach { line ->
            hexRegex.findAll(line).forEach { m ->
                found += m.value.lowercase(Locale.ROOT)
            }
        }
        return found.toList()
    }

    fun buildSanitizedContextJson(input: TelemetryInput): JSONObject {
        val filteredLogs = input.wineLogLines
            .filter { l ->
                !WineContainerProcessManager.isBenignWineDiagnosticLine(l) && (
                    l.contains("err:", true) ||
                        l.contains("error", true) ||
                        l.contains("fail", true) ||
                        l.contains("fixme:", true) ||
                        l.contains("exit", true) ||
                        l.contains("0x", true) ||
                        l.contains("not found", true) ||
                        l.contains("map_fixed_area", true) ||
                        l.contains("try_map_free_area", true) ||
                        l.contains("vulkan", true) ||
                        l.contains("qemu", true) ||
                        l.contains("kvm", true) ||
                        l.contains("virgl", true) ||
                        l.contains("panic", true)
                    )
            }
            .takeLast(40)
            .map { sanitizeText(it).take(220) }

        val detectedHex = (input.detectedHexErrorCodes + extractHexErrorCodes(input.wineLogLines))
            .map { it.lowercase(Locale.ROOT) }
            .distinct()

        val diagnosticTags = mutableListOf<String>()
        when (input.lastExitCode) {
            137 -> diagnosticTags += "EXIT_137_ANDROID_39BIT_OOM_OR_SIGKILL"
            53 -> diagnosticTags += "EXIT_53_MISSING_DLL_OR_WORKING_DIR"
            84 -> diagnosticTags += "EXIT_84_WRONG_ARCH_OR_EXEC_FORMAT"
            193 -> diagnosticTags += "EXIT_193_BAD_EXE_FORMAT_OR_ARM64_PE"
        }
        if ("0xc000007b" in detectedHex) diagnosticTags += "HEX_0xC000007B_BITNESS_OR_VCPP_MISMATCH"
        if ("0xc0000135" in detectedHex) diagnosticTags += "HEX_0xC0000135_MISSING_DLL_OR_DOTNET"
        if ("0x80070005" in detectedHex) diagnosticTags += "HEX_0x80070005_ACCESS_DENIED_OR_SYMLINK"
        if (!input.systemRegHealthy && !input.isVmMode) diagnosticTags += "SYSTEM_REG_UNHEALTHY"
        if (input.targetPeArch.contains("ARM64", true)) diagnosticTags += "BLOCKED_ARM64_WINDOWS_PE"
        if (input.isVmMode) {
            diagnosticTags += "WORKSPACE_VM_HYPERVISOR"
            if (input.vmRamLimitMb > input.freeRamMb && input.freeRamMb > 0) {
                diagnosticTags += "VM_RAM_OVER_FREE_HOST_RAM"
            }
        }

        return JSONObject().apply {
            put("schema", "snappy_context_v2")
            put("workspaceType", if (input.isVmMode) "VIRTUAL_MACHINE" else "WINE_CONTAINER")
            put("container", JSONObject().apply {
                put("id", input.containerId)
                put("name", sanitizeText(input.containerName))
                put("runtime", input.runtimeLabel)
                put("windowsEraTheme", input.windowsEraTheme)
                put("hodll", input.hodllMode)
                put("cpuTopology", input.cpuTopology)
                put("syncMode", input.syncMode)
                put("governorState", input.governorState)
                put("systemRegHealthy", input.systemRegHealthy)
                put("brokenShortcutCount", input.brokenShortcutCount)
                put("advancedMode", input.isAdvancedMode)
            })
            if (input.isVmMode) {
                put("vmHypervisor", JSONObject().apply {
                    put("engine", input.vmEngineType)
                    put("arch", input.vmArchitecture)
                    put("osFamily", input.vmOsFamily)
                    put("cpuCores", input.vmCpuCores)
                    put("ramLimitMb", input.vmRamLimitMb)
                    put("gpuAccelMode", input.vmGpuAccelMode)
                    put("vgaCard", input.vmVgaCard)
                    put("bootloaderMode", input.vmBootloaderMode)
                    put("storageController", input.vmStorageController)
                    put("nicModel", input.vmNicModel)
                    put("portForwards", sanitizeText(input.vmPortForwards))
                    put("vncConnected", input.vmVncConnected)
                    put("healthFindings", JSONArray(input.vmHealthFindings.map { sanitizeText(it).take(180) }))
                    put("serialTail", JSONArray(input.vmSerialTail.takeLast(16).map { sanitizeText(it).take(180) }))
                })
            }
            put("gpuAndPerformance", JSONObject().apply {
                put("verifiedGpuTier", input.gpuTier)
                put("adrenoDriver", input.adrenoDriverLabel)
                put("bcnGate", input.bcnGate)
                put("dxvkConfPresent", input.dxvkConfPresent)
                put("liveFps", input.liveFps.toDouble())
                put("onePercentLowFps", input.onePercentLowFps.toDouble())
                put("frameTimeMs", input.frameTimeMs.toDouble())
                put("audioUnderruns", input.audioUnderruns)
            })
            put("deviceHealth", JSONObject().apply {
                put("freeRamMb", input.freeRamMb)
                put("thermalStatus", input.thermalStatus)
                put("batteryPercent", input.battery.batteryPercent)
                put("batteryDrainMa", input.battery.currentMa)
                put("batteryTempC", input.battery.tempC.toDouble())
                put("isCharging", input.battery.isCharging)
                put("estimatedRuntimeMinutes", input.battery.estimatedRuntimeMinutes)
                put("storage", JSONObject().apply {
                    put("freeMb", input.storage.freeStorageMb)
                    put("dxTempMb", input.storage.dxTempMb)
                    put("staleInstallersMb", input.storage.staleInstallersMb)
                    put("oldRegBackupsMb", input.storage.oldRegBackupsMb)
                    put("shaderCacheMb", input.storage.shaderCacheMb)
                })
            })
            put("targetApp", JSONObject().apply {
                put("exeName", input.targetExePath?.let { File(it).name } ?: "none")
                put("peArch", input.targetPeArch)
                put("framework", input.frameworkFingerprint)
                put("missingDlls", JSONArray(input.missingDlls.take(16)))
                put("lastExitCode", input.lastExitCode ?: JSONObject.NULL)
                put("hexErrorCodes", JSONArray(detectedHex))
                put("diagnosticTags", JSONArray(diagnosticTags))
            })
            put("liveProcesses", JSONObject().apply {
                put("runningWinePids", input.runningWinePidCount)
                put("hibernatedPids", input.hibernatedPidCount)
                put("x11WindowBounds", sanitizeText(input.x11WindowBoundsSummary))
            })
            put("recentWineLogs", JSONArray(filteredLogs))
            put("savedMemory", JSONObject().apply {
                input.memoryPreferences.forEach { (k, v) -> put(k, sanitizeText(v)) }
            })
            put("scorecards", JSONArray().apply {
                input.recentScorecards.takeLast(8).forEach { put(it.toJson()) }
            })
        }
    }

    /**
     * Collects live device/container/VM telemetry on Dispatchers.IO for both the
     * Privacy Viewer ("Inspect What Snappy Sees") and Snappy Online / Offline reasoning.
     */
    suspend fun collectLiveTelemetry(
        context: Context,
        containerId: Int,
        containerName: String,
        prefixDir: File,
        config: WineContainerConfig?,
        gpuTier: WineEngineFutureGuard.VerifiedGpuTier?,
        recentLogs: List<String>,
        targetExe: File? = null,
        lastExitCode: Int? = null,
        liveFps: Float = 0f,
        onePercentLowFps: Float = 0f,
        audioUnderruns: Int = 0,
        vmEntity: com.ruralerides.snapvm.data.VirtualMachineEntity? = null,
        vncConnected: Boolean = false,
        serialLines: List<String> = emptyList(),
        hostSpecs: HostSystemSpecs? = null
    ): TelemetryInput = withContext(Dispatchers.IO) {
        val isVm = vmEntity != null && vmEntity.engineType != VirtualizationEngineType.FEX_WINE_DXVK &&
            !WineContainerConfigStore.isWineEnvironment(vmEntity)
        val wineRoot = Box64WineRootfsHelper.findReadyWineRootfs(context)
        val runtimeLabel = if (isVm) {
            "${vmEntity?.engineType ?: "QEMU"} (${vmEntity?.architecture ?: "aarch64"})"
        } else {
            ProtonRuntimeAuditor.resolveTrueRuntimeDisplayLabel(wineRoot)
        }
        val cpuTopo = WineSyncAndTopologyEngine.probeCpuTopology()
        val syncProbe = WineSyncAndTopologyEngine.probeKernelSync(config?.syncPrimitive ?: WineSyncPrimitiveOption.AUTO)
        val hodll = WineEngineFutureGuard.detectTranslatorModules(wineRoot, prefixDir)
        val vkCaps = VulkanCapabilityProber.probeHostCapabilities(context)
        val battery = readBatterySnapshot(context)
        val storage = inspectStorageBreakdown(context.filesDir, prefixDir)
        val brokenShortcuts = if (isVm) 0 else countBrokenShortcuts(prefixDir)

        val memInfo = android.app.ActivityManager.MemoryInfo()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        am?.getMemoryInfo(memInfo)
        val freeRamMb = (memInfo.availMem / (1024L * 1024L)).toInt()

        val peArch = targetExe?.takeIf { it.isFile }?.let {
            when (WineEngineFutureGuard.inspectPeMachine(it)) {
                WineEngineFutureGuard.PE_MACHINE_AMD64 -> "x64"
                WineEngineFutureGuard.PE_MACHINE_I386 -> "x86"
                WineEngineFutureGuard.PE_MACHINE_ARM64 -> "ARM64 (Unsupported)"
                else -> "Unknown"
            }
        } ?: "Unknown"
        val recipe = targetExe?.takeIf { it.isFile }?.let {
            runCatching { AutoRecipeSynthesizer.synthesizeForExecutable(it, prefixDir, vkCaps) }.getOrNull()
        }

        val thermalLabel = when {
            battery.tempC >= 43f -> "Severe (${"%.1f".format(battery.tempC)}°C)"
            battery.tempC >= 39f -> "Warm (${"%.1f".format(battery.tempC)}°C)"
            else -> "Nominal (${"%.1f".format(battery.tempC)}°C)"
        }

        val vmFindings = if (isVm && vmEntity != null) {
            val specs = hostSpecs ?: ProcTelemetryReader(context).readHostSpecs()
            runCatching {
                VmBootHealthAdvisor.auditVm(vmEntity, specs).findings.map { "[${it.severity}] ${it.title}: ${it.detail}" }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        TelemetryInput(
            containerId = containerId,
            containerName = containerName,
            runtimeLabel = runtimeLabel,
            windowsEraTheme = SnapVmWindowDecorator.loadSelectedEra(context).id,
            hodllMode = hodll.activeTranslatorLabel,
            cpuTopology = cpuTopo.wineCpuTopology,
            syncMode = syncProbe.activeMode.label,
            governorState = SnapVmAdaptiveGovernor.currentDecision.value.state.label,
            gpuTier = if (isVm) (vmEntity?.gpuAccelMode ?: "VIRTIO_2D") else (gpuTier?.chipLabel ?: "WineD3D OpenGL"),
            adrenoDriverLabel = config?.gpuDriverSource?.label ?: "System",
            bcnGate = if (vkCaps.gpuFamily.isAdreno) "DISABLE_BCN=all (Native Adreno)" else "Software BCn Emulation",
            dxvkConfPresent = File(prefixDir, "dxvk.conf").isFile,
            liveFps = liveFps,
            onePercentLowFps = onePercentLowFps,
            frameTimeMs = if (liveFps > 0.5f) 1000f / liveFps else 0f,
            audioUnderruns = audioUnderruns,
            battery = battery,
            freeRamMb = freeRamMb,
            thermalStatus = thermalLabel,
            targetExePath = targetExe?.absolutePath,
            targetPeArch = peArch,
            missingDlls = recipe?.missingImportedDlls.orEmpty(),
            frameworkFingerprint = recipe?.detectedEngine ?: detectInstallerFingerprint(targetExe),
            lastExitCode = lastExitCode,
            detectedHexErrorCodes = extractHexErrorCodes(recentLogs),
            wineLogLines = recentLogs,
            runningWinePidCount = if (isVm) 0 else WineProcessHibernator.scanLiveWineGuestProcesses().size,
            hibernatedPidCount = if (isVm) 0 else WineProcessHibernator.hibernatedProcesses.value.size,
            x11WindowBoundsSummary = if (isVm) {
                "VM Display (${vmEntity?.displayResolution ?: "1280x720"}, VNC=${if (vncConnected) "Connected" else "Waiting"})"
            } else {
                "Managed X11 desktop (${config?.screenSize ?: "1280x720"})"
            },
            systemRegHealthy = if (isVm) true else WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir),
            brokenShortcutCount = brokenShortcuts,
            storage = storage,
            memoryPreferences = loadMemory(context.filesDir),
            recentScorecards = loadScorecards(prefixDir),
            isAdvancedMode = SmartWindowContextEngine.isAdvancedMode(context),
            isVmMode = isVm,
            vmArchitecture = vmEntity?.architecture.orEmpty(),
            vmOsFamily = vmEntity?.osFamily.orEmpty(),
            vmEngineType = vmEntity?.engineType.orEmpty(),
            vmCpuCores = vmEntity?.cpuCores ?: 0,
            vmRamLimitMb = vmEntity?.ramLimitMb ?: 0,
            vmGpuAccelMode = vmEntity?.gpuAccelMode.orEmpty(),
            vmVgaCard = vmEntity?.vgaCard.orEmpty(),
            vmBootloaderMode = vmEntity?.bootloaderMode.orEmpty(),
            vmStorageController = vmEntity?.storageController.orEmpty(),
            vmNicModel = vmEntity?.nicModel.orEmpty(),
            vmPortForwards = vmEntity?.portForwardRules.orEmpty(),
            vmVncConnected = vncConnected,
            vmSerialTail = serialLines.takeLast(16),
            vmHealthFindings = vmFindings
        )
    }

    fun detectInstallerFingerprint(file: File?): String {
        if (file == null || !file.isFile) return "Unknown"
        val low = file.name.lowercase(Locale.ROOT)
        if (low.endsWith(".msi")) return "MSI Windows Installer"
        return runCatching {
            val bytes = ByteArray(minOf(file.length(), 131_072L).toInt())
            file.inputStream().use { it.read(bytes) }
            val ascii = String(bytes, StandardCharsets.ISO_8859_1)
            when {
                ascii.contains("NullsoftInst") || ascii.contains("NSIS") -> "NSIS Installer"
                ascii.contains("Inno Setup") -> "Inno Setup Installer"
                ascii.contains("InstallShield") -> "InstallShield Installer"
                low.contains("setup") || low.contains("install") -> "Windows Setup Installer"
                else -> "Standard Win32"
            }
        }.getOrDefault("Standard Win32")
    }

    fun readBatterySnapshot(context: Context): BatteryDrainSnapshot {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 80) ?: 80
        val scale = (intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100).coerceAtLeast(1)
        val pct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
        val tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 340) ?: 340) / 10f
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val rawMicroAmps = runCatching { bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0 }.getOrDefault(0)
        val drainMa = kotlin.math.abs(rawMicroAmps / 1000).coerceIn(120, 4500)
        val estCapacityMah = 4500f * (pct / 100f)
        val estMins = if (charging) 999 else ((estCapacityMah / drainMa.coerceAtLeast(150)) * 60f).toInt().coerceIn(10, 999)
        return BatteryDrainSnapshot(pct, drainMa, tempC, charging, estMins)
    }

    fun inspectStorageBreakdown(filesDir: File, prefixDir: File): StorageBreakdown {
        val freeMb = runCatching {
            val st = StatFs(filesDir.absolutePath)
            st.availableBytes / (1024L * 1024L)
        }.getOrDefault(1024L)
        fun dirMb(f: File): Long {
            if (!f.exists()) return 0L
            val bytes = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            return bytes / (1024L * 1024L)
        }
        return StorageBreakdown(
            freeStorageMb = freeMb,
            dxTempMb = dirMb(File(prefixDir, "drive_c/windows/temp")) + dirMb(File(prefixDir, "dxtemp")),
            staleInstallersMb = dirMb(File(filesDir, "staged_imports")),
            oldRegBackupsMb = dirMb(File(prefixDir, ".reg_backups")),
            shaderCacheMb = dirMb(File(prefixDir, ".shader_cache"))
        )
    }

    fun countBrokenShortcuts(prefixDir: File): Int {
        val dirs = listOf(
            File(prefixDir, "drive_c/users/root/Desktop"),
            File(prefixDir, "drive_c/users/Public/Desktop")
        )
        var broken = 0
        dirs.filter { it.isDirectory }.forEach { dir ->
            dir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".desktop", true) || f.name.endsWith(".snapshortcut", true)) {
                    val text = runCatching { f.readText() }.getOrDefault("")
                    val execLine = text.lines().firstOrNull { it.startsWith("Exec=") || it.startsWith("Target=") }
                    val targetPath = execLine?.substringAfter('=')?.trim()?.trim('"')
                    if (!targetPath.isNullOrBlank() && targetPath.startsWith("/") && !File(targetPath).exists()) {
                        broken++
                    }
                }
            }
        }
        return broken
    }

    // -------------------------------------------------------------------------
    // Local Snappy Memory (.snappy_memory.json) & Scorecards (.snappy_scorecards.json)
    // -------------------------------------------------------------------------

    fun loadMemory(filesDir: File): Map<String, String> {
        val f = File(filesDir, MEMORY_FILE_NAME)
        if (!f.isFile) return emptyMap()
        return runCatching {
            val obj = JSONObject(f.readText(StandardCharsets.UTF_8))
            val map = linkedMapOf<String, String>()
            obj.keys().forEach { k -> map[k] = obj.optString(k, "") }
            map
        }.getOrDefault(emptyMap())
    }

    fun saveMemoryPreference(filesDir: File, key: String, value: String): Boolean {
        val current = LinkedHashMap(loadMemory(filesDir))
        current[key.trim()] = sanitizeText(value.trim())
        val obj = JSONObject()
        current.forEach { (k, v) -> obj.put(k, v) }
        return ContainerLockManager.atomicWriteText(File(filesDir, MEMORY_FILE_NAME), obj.toString(2))
    }

    fun clearMemory(filesDir: File): Boolean {
        val f = File(filesDir, MEMORY_FILE_NAME)
        return !f.exists() || f.delete()
    }

    fun loadScorecards(prefixDir: File): List<SessionScorecard> {
        val f = File(prefixDir, SCORECARDS_FILE_NAME)
        if (!f.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText(StandardCharsets.UTF_8))
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let { SessionScorecard.fromJson(it) }
            }
        }.getOrDefault(emptyList())
    }

    fun recordScorecard(prefixDir: File, scorecard: SessionScorecard): Boolean {
        val existing = loadScorecards(prefixDir).toMutableList()
        existing.removeAll { it.appKey.equals(scorecard.appKey, ignoreCase = true) && it.profileLabel == scorecard.profileLabel }
        existing.add(scorecard)
        val trimmed = existing.takeLast(30)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it.toJson()) }
        return ContainerLockManager.atomicWriteText(File(prefixDir, SCORECARDS_FILE_NAME), arr.toString(2))
    }

    /**
     * Scales an X11 Viewer screenshot down to <= 720px max dimension and compresses
     * to JPEG (~60-100 KB) strictly on Dispatchers.IO for Snappy Vision.
     */
    suspend fun compressVisionBitmap(bitmap: Bitmap, maxDimensionPx: Int = 720): ByteArray = withContext(Dispatchers.IO) {
        val w = bitmap.width.coerceAtLeast(1)
        val h = bitmap.height.coerceAtLeast(1)
        val scale = minOf(1f, maxDimensionPx.toFloat() / maxOf(w, h).toFloat())
        val scaled = if (scale < 0.99f) {
            Bitmap.createScaledBitmap(bitmap, (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), true)
        } else {
            bitmap
        }
        try {
            var quality = 78
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            while (baos.size() > 110_000 && quality > 40) {
                baos.reset()
                quality -= 12
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            }
            baos.toByteArray()
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    fun getLastAcknowledgedLogOffset(context: Context?, containerId: Int): Int {
        if (context == null) return 0
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt("log_offset_$containerId", 0)
    }

    fun setLastAcknowledgedLogOffset(
        context: Context?,
        containerId: Int,
        offset: Int,
        lastAcknowledgedLine: String? = null
    ) {
        if (context == null) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().apply {
            putInt("log_offset_$containerId", offset.coerceAtLeast(0))
            if (lastAcknowledgedLine != null) {
                putString("log_anchor_$containerId", lastAcknowledgedLine.take(512))
            } else {
                remove("log_anchor_$containerId")
            }
        }.apply()
    }

    fun filterActiveLogLines(context: Context?, containerId: Int, allLines: List<String>): List<String> {
        if (allLines.isEmpty()) return emptyList()
        if (context == null) return allLines
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val offset = prefs.getInt("log_offset_$containerId", 0)
        val anchor = prefs.getString("log_anchor_$containerId", null)
        if (offset <= 0 && anchor.isNullOrEmpty()) return allLines

        if (!anchor.isNullOrEmpty()) {
            val anchorIndex = allLines.indexOfLast { it.take(512) == anchor }
            if (anchorIndex >= 0) {
                val start = anchorIndex + 1
                return if (start >= allLines.size) emptyList() else allLines.subList(start, allLines.size)
            }
            // Ring buffer wrapped completely past the acknowledged line or log buffer was reset:
            // clear stale anchor/offset and treat current lines as active.
            prefs.edit()
                .putInt("log_offset_$containerId", 0)
                .remove("log_anchor_$containerId")
                .apply()
            return allLines
        }

        if (offset > allLines.size) {
            // Log buffer shrunk (container restarted / cleared); reset stale offset.
            prefs.edit().putInt("log_offset_$containerId", 0).apply()
            return allLines
        }
        if (offset == allLines.size) return emptyList()
        return allLines.subList(offset, allLines.size)
    }
}
