package com.ruralerides.snapvm.engine

import java.util.Locale

enum class TraceCategory(val label: String) {
    ALL("All"),
    ERRORS("Errors"),
    X11_DISPLAY("X11 / Display"),
    VULKAN_GPU("Vulkan / GPU"),
    QMP_WATCHDOG("QMP / Watchdog"),
    AUDIO_DISK("Audio / Disk")
}

enum class HealthSeverity {
    HEALTHY,
    WARNING,
    ISSUE
}

data class HealthCheckItem(
    val label: String,
    val passed: Boolean,
    val detail: String
)

data class DiagnosticHealthReport(
    val severity: HealthSeverity,
    val title: String,
    val summary: String,
    val checks: List<HealthCheckItem>
)

/**
 * Pure-Kotlin diagnostic log filter and runtime health analyzer shared across QEMU VM and Wine consoles.
 */
object ConsoleTraceFilter {

    fun isHarmlessNoise(entry: ConsoleLogLine): Boolean {
        val low = entry.text.lowercase(Locale.ROOT)
        return low.contains("map_fixed_area") ||
            low.contains("try_map_free_area") ||
            low.contains("sh: lscpu") ||
            low.contains("convertpages: failed to find range") ||
            low.contains("vd_interface_removing unsupported") ||
            low.contains("spice_server_remove_interface")
    }

    fun matchesCategory(
        entry: ConsoleLogLine,
        category: TraceCategory,
        query: String = ""
    ): Boolean {
        if (query.isNotBlank()) {
            val q = query.trim().lowercase(Locale.ROOT)
            if (!entry.text.lowercase(Locale.ROOT).contains(q) &&
                !entry.stream.lowercase(Locale.ROOT).contains(q)
            ) {
                return false
            }
        }
        val low = entry.text.lowercase(Locale.ROOT)
        val streamUp = entry.stream.uppercase(Locale.ROOT)
        return when (category) {
            TraceCategory.ALL -> true
            TraceCategory.ERRORS -> {
                streamUp == "STDERR" ||
                    streamUp == "EGL_ERR" ||
                    streamUp == "ERROR" ||
                    low.contains("err:") ||
                    low.contains("error") ||
                    low.contains("failed") ||
                    low.contains("aborted") ||
                    low.contains("fatal") ||
                    low.contains("panic") ||
                    low.contains("crash") ||
                    low.contains("warn:")
            }
            TraceCategory.X11_DISPLAY -> {
                low.contains("x11") ||
                    low.contains("winex11") ||
                    low.contains("display") ||
                    low.contains("wm_nccreate") ||
                    low.contains("nodrv_createwindow") ||
                    low.contains("vnc") ||
                    low.contains("surface") ||
                    low.contains("resolution")
            }
            TraceCategory.VULKAN_GPU -> {
                streamUp == "VIRGL" ||
                    streamUp == "EGL_ERR" ||
                    low.contains("vulkan") ||
                    low.contains("turnip") ||
                    low.contains("freedreno") ||
                    low.contains("adreno") ||
                    low.contains("gpu-guard") ||
                    low.contains("virgl") ||
                    low.contains("egl") ||
                    low.contains("wined3d") ||
                    low.contains("vk_")
            }
            TraceCategory.QMP_WATCHDOG -> {
                streamUp == "QMP" ||
                    streamUp == "PREFLIGHT" ||
                    low.contains("[watchdog]") ||
                    low.contains("[warm-boot]") ||
                    low.contains("savevm") ||
                    low.contains("loadvm") ||
                    low.contains("[avf") ||
                    low.contains("recovery")
            }
            TraceCategory.AUDIO_DISK -> {
                low.contains("[audio]") ||
                    low.contains("audiotrack") ||
                    low.contains(".wav") ||
                    low.contains("qcow2") ||
                    low.contains("virtio") ||
                    low.contains("nvram") ||
                    low.contains("vars.fd") ||
                    low.contains("autounattend") ||
                    low.contains("shared_drop")
            }
        }
    }

    fun filterLogs(
        logs: List<ConsoleLogLine>,
        category: TraceCategory,
        hideNoise: Boolean = true,
        query: String = ""
    ): List<ConsoleLogLine> {
        return logs.filter { entry ->
            if (hideNoise && isHarmlessNoise(entry)) {
                return@filter false
            }
            matchesCategory(entry, category, query)
        }
    }

    fun extractBootMilestones(logs: List<ConsoleLogLine>, maxItems: Int = 4): List<ConsoleLogLine> {
        if (logs.isEmpty() || maxItems <= 0) return emptyList()
        val matched = logs.filter { entry ->
            val low = entry.text.lowercase(Locale.ROOT)
            low.contains("[wine-display-config-diag]") ||
                low.contains("[watchdog]") ||
                low.contains("[gpu-guard]") ||
                low.contains("[preflight") ||
                low.contains("lock_display_devices") ||
                low.contains("wm_nccreate") ||
                low.contains("nodrv_createwindow") ||
                low.contains("x11 client") ||
                low.contains("[audio] connected") ||
                low.contains("[avf")
        }
        return matched.takeLast(maxItems)
    }

    fun computeVmHealthReport(
        logs: List<ConsoleLogLine>,
        lastError: String? = null,
        hasActiveQmp: Boolean = false
    ): DiagnosticHealthReport {
        val hasCrashOrError = !lastError.isNullOrBlank() || logs.any {
            val s = it.stream.uppercase(Locale.ROOT)
            val l = it.text.lowercase(Locale.ROOT)
            (s == "EGL_ERR" || s == "ERROR") ||
                (l.contains("[watchdog]") && (l.contains("crash") || l.contains("stalled") || l.contains("recovery")))
        }
        val watchdogHealthy = logs.any { it.text.contains("Clean boot milestone reached", ignoreCase = true) } ||
            !logs.any { it.text.contains("boot-hang", ignoreCase = true) || it.text.contains("safe-mode", ignoreCase = true) }
        val gpuClean = logs.none {
            it.stream.equals("EGL_ERR", ignoreCase = true) ||
                it.text.contains("Failed to initialize VirGL", ignoreCase = true)
        }
        val diskAndNvramClean = logs.none {
            val l = it.text.lowercase(Locale.ROOT)
            l.contains("qcow2") && (l.contains("corrupt") || l.contains("dirty") || l.contains("error"))
        }

        val checks = listOf(
            HealthCheckItem(
                label = "Watchdog / Boot",
                passed = watchdogHealthy,
                detail = if (watchdogHealthy) "No boot hangs or safe-mode fallbacks" else "Recovery/safe-mode triggered"
            ),
            HealthCheckItem(
                label = "QMP Control",
                passed = hasActiveQmp || logs.none { it.text.contains("QMP socket unreachable", ignoreCase = true) },
                detail = if (hasActiveQmp) "Live QMP socket connected" else "Standby / offline"
            ),
            HealthCheckItem(
                label = "Display / 3D",
                passed = gpuClean,
                detail = if (gpuClean) "No EGL/VirGL faults reported" else "EGL/VirGL fallback detected"
            ),
            HealthCheckItem(
                label = "Disk / NVRAM",
                passed = diskAndNvramClean,
                detail = if (diskAndNvramClean) "No QCOW2/NVRAM corruption logged" else "Storage check recommended"
            )
        )

        val failedCount = checks.count { !it.passed }
        val severity = when {
            !lastError.isNullOrBlank() || failedCount >= 2 -> HealthSeverity.ISSUE
            hasCrashOrError || failedCount == 1 -> HealthSeverity.WARNING
            else -> HealthSeverity.HEALTHY
        }
        val title = when (severity) {
            HealthSeverity.HEALTHY -> "VM Runtime Health: OK"
            HealthSeverity.WARNING -> "VM Runtime Health: Attention"
            HealthSeverity.ISSUE -> "VM Runtime Health: Fault Detected"
        }
        val summary = when {
            !lastError.isNullOrBlank() -> lastError.take(120)
            failedCount == 0 -> "${checks.size}/${checks.size} subsystem checks passing"
            else -> "${checks.size - failedCount}/${checks.size} checks passing"
        }
        return DiagnosticHealthReport(severity = severity, title = title, summary = summary, checks = checks)
    }

    fun computeWineHealthReport(
        logs: List<ConsoleLogLine>,
        lastError: String? = null
    ): DiagnosticHealthReport {
        val hasVulkanGpuFail = logs.any {
            it.text.contains("Failed to find any vulkan GPU", ignoreCase = true) ||
                it.text.contains("Failed to read display config", ignoreCase = true)
        }
        val hasWinex11Load = logs.any {
            val l = it.text.lowercase(Locale.ROOT)
            l.contains("winex11") && (l.contains("process_attach") || l.contains("loaded") || l.contains("x11"))
        }
        val hasNcCreateAbort = logs.any {
            it.text.contains("aborted by WM_NCCREATE", ignoreCase = true) ||
                it.text.contains("nodrv_CreateWindow", ignoreCase = true)
        }
        val gpuVerified = logs.any {
            it.text.contains("[GPU-GUARD]", ignoreCase = true) && !it.text.contains("rejected", ignoreCase = true)
        } || !hasVulkanGpuFail

        val checks = listOf(
            HealthCheckItem(
                label = "Vulkan GPU ICD",
                passed = !hasVulkanGpuFail && gpuVerified,
                detail = if (hasVulkanGpuFail) "lock_display_devices reported no Vulkan GPU" else "Vulkan / Turnip ICD check clear"
            ),
            HealthCheckItem(
                label = "winex11.drv / X11",
                passed = !hasNcCreateAbort && (hasWinex11Load || logs.isEmpty()),
                detail = when {
                    hasNcCreateAbort -> "WM_NCCREATE / nodrv_CreateWindow aborted window creation"
                    hasWinex11Load -> "winex11 display driver trace observed"
                    else -> "Awaiting winex11 trace lines"
                }
            ),
            HealthCheckItem(
                label = "Prefix Display Config",
                passed = logs.none { it.text.contains("Failed to read display config", ignoreCase = true) },
                detail = if (logs.any { it.text.contains("Failed to read display config", ignoreCase = true) }) {
                    "Registry Control\\Video / GraphicsDrivers error"
                } else {
                    "Control\\Video display registry intact"
                }
            )
        )

        val failedCount = checks.count { !it.passed }
        val severity = when {
            !lastError.isNullOrBlank() || hasNcCreateAbort || failedCount >= 2 -> HealthSeverity.ISSUE
            failedCount == 1 -> HealthSeverity.WARNING
            else -> HealthSeverity.HEALTHY
        }
        val title = when (severity) {
            HealthSeverity.HEALTHY -> "Wine / Proton Health: OK"
            HealthSeverity.WARNING -> "Wine / Proton Health: Degraded"
            HealthSeverity.ISSUE -> "Wine / Proton Health: Display/Init Fault"
        }
        val summary = when {
            !lastError.isNullOrBlank() -> lastError.take(120)
            failedCount == 0 -> "${checks.size}/${checks.size} Wine display & GPU checks clear"
            else -> "${checks.size - failedCount}/${checks.size} Wine checks clear"
        }
        return DiagnosticHealthReport(severity = severity, title = title, summary = summary, checks = checks)
    }
}
