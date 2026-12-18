package com.ruralerides.snapvm.engine

/**
 * Section 10: SnapPerf Power Profiles & Thermal Guard Engine.
 *
 * Maps Eco/Cool, Balanced Daily, and Performance Turbo power profiles directly onto
 * the live [UniversalDeviceProfiler.CpuClusterTopology] (never hardcoded CPU core indices!)
 * and automatically downshifts under elevated SoC/battery thermals.
 */
object SnapPerfPowerEngine {

    enum class PowerProfile(
        val id: String,
        val label: String,
        val targetFpsCap: Int,
        val description: String
    ) {
        ECO_COOL(
            id = "eco_cool",
            label = "Eco / Cool",
            targetFpsCap = 30,
            description = "Pins workloads to Efficiency cores, caps 30 FPS, maximizes battery & cool thermals."
        ),
        BALANCED_DAILY(
            id = "balanced_daily",
            label = "Balanced Daily",
            targetFpsCap = 60,
            description = "Dynamic P+E cluster scheduling with smooth 60 FPS VSync for everyday desktop & apps."
        ),
        PERFORMANCE_TURBO(
            id = "performance_turbo",
            label = "Performance Turbo",
            targetFpsCap = 120,
            description = "Prioritizes Prime + Performance clusters up to 120 Hz with active thermal safety guard."
        )
    }

    data class ResolvedPerfTuning(
        val requestedProfile: PowerProfile,
        val effectiveProfile: PowerProfile,
        val cpuAffinityMask: String,
        val recommendedThreads: Int,
        val fpsCap: Int,
        val thermallyDownshifted: Boolean,
        val notificationSummary: String
    )

    fun resolveTuning(
        requested: PowerProfile,
        topology: UniversalDeviceProfiler.CpuClusterTopology,
        batteryTempC: Float = 32f
    ): ResolvedPerfTuning {
        // Automatic thermal protection if battery >= 43.5 C
        val effective = when {
            batteryTempC >= 45.0f -> PowerProfile.ECO_COOL
            batteryTempC >= 42.5f && requested == PowerProfile.PERFORMANCE_TURBO -> PowerProfile.BALANCED_DAILY
            else -> requested
        }
        val downshifted = effective != requested

        val mask = when (effective) {
            PowerProfile.ECO_COOL -> topology.efficiencyMask
            PowerProfile.BALANCED_DAILY -> topology.allCoresMask
            PowerProfile.PERFORMANCE_TURBO -> topology.performanceAndPrimeMask
        }

        val threads = when (effective) {
            PowerProfile.ECO_COOL -> topology.efficiencyCores.size.coerceAtLeast(2).coerceAtMost(topology.totalCores)
            PowerProfile.BALANCED_DAILY -> (topology.totalCores * 3 / 4).coerceAtLeast(2)
            PowerProfile.PERFORMANCE_TURBO -> topology.totalCores.coerceAtLeast(2)
        }

        val thermalSuffix = if (downshifted) " [Thermal Guard -> ${effective.label}]" else ""
        val summary = "${effective.label} • CPU[$mask] • ${threads}T • ${effective.targetFpsCap}Hz • ${String.format(java.util.Locale.US, "%.1f", batteryTempC)}°C$thermalSuffix"

        return ResolvedPerfTuning(
            requestedProfile = requested,
            effectiveProfile = effective,
            cpuAffinityMask = mask,
            recommendedThreads = threads,
            fpsCap = effective.targetFpsCap,
            thermallyDownshifted = downshifted,
            notificationSummary = summary
        )
    }
}
