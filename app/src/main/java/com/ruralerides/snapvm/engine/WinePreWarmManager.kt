package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Background Wine Prefix & Shader Cache Pre-Warm Manager.
 *
 * Pre-validates prefix registry health, warms `.shader_cache/` directory handles,
 * refreshes `dosdevices/` and `SnapVM_Apps/`, and primes Wine runtime path lookups
 * on `Dispatchers.IO` so tapping Play launches noticeably faster.
 */
object WinePreWarmManager {

    data class PreWarmReport(
        val containerId: Int,
        val ready: Boolean,
        val runtimeLabel: String,
        val vaModeBadge: String,
        val systemRegHealthy: Boolean,
        val durationMs: Long
    )

    private val _lastPreWarm = MutableStateFlow<PreWarmReport?>(null)
    val lastPreWarm: StateFlow<PreWarmReport?> = _lastPreWarm.asStateFlow()

    suspend fun preWarmContainer(
        context: Context,
        containerId: Int,
        prefixDir: File
    ): PreWarmReport = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        prefixDir.mkdirs()
        File(prefixDir, "drive_c/SnapVM_Apps").mkdirs()
        VulkanCapabilityProber.getShaderCacheDir(prefixDir)

        val wineRoot = Box64WineRootfsHelper.findReadyWineRootfs(context)
        val rtLabel = ProtonRuntimeAuditor.resolveTrueRuntimeDisplayLabel(wineRoot)
        val vaProbe = VirtualAddressSpaceProber.probe()
        val regHealthy = WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)

        val report = PreWarmReport(
            containerId = containerId,
            ready = wineRoot != null,
            runtimeLabel = rtLabel,
            vaModeBadge = vaProbe.statusBadge,
            systemRegHealthy = regHealthy,
            durationMs = System.currentTimeMillis() - start
        )
        _lastPreWarm.value = report
        report
    }
}
