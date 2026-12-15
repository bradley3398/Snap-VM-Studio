package com.ruralerides.snapvm.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Zero-SPOF (Single Point of Failure) Redundancy Manager for SnapVM Studio.
 *
 * Ensures every critical subsystem has an automatic verified fallback:
 * 1. Dual-Runtime Failover (Proton Bionic <-> Vanilla Wine WoW64)
 * 2. Dual-Translator Failover (ARM64EC/FEX -> Box64 -> Bundled Userspace x86_64)
 * 3. Triple-Tier Graphics Failover (Vulkan DXVK+Zink -> DXVK-Sarek -> WineD3D OpenGL)
 * 4. Rolling Registry Shadow Backups (`.reg_backups/latest_healthy/` guarded by `hasHealthyWin64SystemReg`)
 * 5. Multi-Mirror Package Failover (delegated to `SnappyAutoDownloader`)
 * 6. 3-Key Spark Plan Cloud AI Failover -> Deterministic Offline Snappy Co-Pilot
 */
object ZeroSpofRedundancyManager {

    data class RedundancyStatus(
        val activeRuntimeLabel: String,
        val backupRuntimeAvailable: Boolean,
        val activeTranslator: String,
        val graphicsCircuitBreakerTripped: Boolean,
        val healthyRegBackupCount: Int,
        val aiCloudKeysConfigured: Int,
        val allLayersRedundant: Boolean,
        val summary: String
    )

    fun evaluateRedundancy(
        context: Context,
        containerId: Int,
        prefixDir: File
    ): RedundancyStatus {
        val activeWineRoot = Box64WineRootfsHelper.findReadyWineRootfs(context)
        val activeLabel = ProtonRuntimeAuditor.resolveTrueRuntimeDisplayLabel(activeWineRoot)

        val runtimesDir = File(context.filesDir, "wine_runtimes")
        val installedRuntimes = runtimesDir.listFiles()
            ?.filter { it.isDirectory && WineEngineFutureGuard.resolveWineBinary(it) != null }
            .orEmpty()
        val hasBackupRuntime = installedRuntimes.size >= 2

        val hodll = WineEngineFutureGuard.detectTranslatorModules(activeWineRoot, prefixDir)
        val gpuTripped = GpuCircuitBreaker.isTripped(context, containerId)
        val backupsDir = File(prefixDir, ".reg_backups")
        val healthyBackups = backupsDir.listFiles()
            ?.count { snapDir ->
                snapDir.isDirectory && WineEngineFutureGuard.hasHealthyWin64SystemReg(snapDir)
            } ?: 0

        val keys = SnappyCloudClient.resolveCandidateKeys(
            SnappyContextPacker.settings.value.userApiKeyOverride
        ).size

        val allGood = activeWineRoot != null && !gpuTripped && healthyBackups > 0
        val summary = buildString {
            append("Runtime: $activeLabel")
            if (hasBackupRuntime) append(" (+backup ready)")
            append(" | Translator: ${hodll.activeTranslatorLabel}")
            append(" | GPU Breaker: ${if (gpuTripped) "Tripped (WineD3D Safe)" else "Armed"}")
            append(" | Reg Backups: $healthyBackups")
            append(" | AI Keys: $keys + Offline Fallback")
        }

        return RedundancyStatus(
            activeRuntimeLabel = activeLabel,
            backupRuntimeAvailable = hasBackupRuntime,
            activeTranslator = hodll.activeTranslatorLabel,
            graphicsCircuitBreakerTripped = gpuTripped,
            healthyRegBackupCount = healthyBackups,
            aiCloudKeysConfigured = keys,
            allLayersRedundant = allGood,
            summary = summary
        )
    }

    /**
     * Atomically snapshots `system.reg`, `user.reg`, and `userdef.reg` into
     * `<prefixDir>/.reg_backups/snap_<timestamp>/` ONLY when `hasHealthyWin64SystemReg(prefixDir)` passes.
     * Retains the newest 5 healthy snapshots.
     */
    suspend fun captureHealthyRegistryBackup(
        containerId: Int,
        prefixDir: File
    ): File? = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)) {
                return@withContainerLock null
            }
            val backupsRoot = File(prefixDir, ".reg_backups").apply { mkdirs() }
            val snapDir = File(backupsRoot, "snap_${System.currentTimeMillis()}").apply { mkdirs() }
            listOf("system.reg", "user.reg", "userdef.reg").forEach { name ->
                val src = File(prefixDir, name)
                if (src.isFile && src.length() > 0L) {
                    ContainerLockManager.atomicCopy(src, File(snapDir, name))
                }
            }
            if (!WineEngineFutureGuard.hasHealthyWin64SystemReg(snapDir)) {
                snapDir.deleteRecursively()
                return@withContainerLock null
            }
            // Keep newest 5 healthy snapshots
            val allSnaps = backupsRoot.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("snap_") }
                ?.sortedByDescending { it.name }
                .orEmpty()
            allSnaps.drop(5).forEach { old -> old.deleteRecursively() }
            snapDir
        }
    }

    /**
     * Restores the newest verified healthy win64 registry snapshot into [prefixDir].
     */
    suspend fun restoreLatestHealthyRegistryBackup(
        containerId: Int,
        prefixDir: File
    ): Boolean = withContext(Dispatchers.IO) {
        ContainerLockManager.withContainerLock(containerId) {
            val backupsRoot = File(prefixDir, ".reg_backups")
            val candidate = backupsRoot.listFiles()
                ?.filter { it.isDirectory && WineEngineFutureGuard.hasHealthyWin64SystemReg(it) }
                ?.maxByOrNull { it.lastModified() }
                ?: return@withContainerLock false

            var restoredAny = false
            listOf("system.reg", "user.reg", "userdef.reg").forEach { name ->
                val src = File(candidate, name)
                if (src.isFile && src.length() > 0L) {
                    val dest = File(prefixDir, name)
                    ContainerLockManager.unlinkBeforeWrite(dest)
                    if (ContainerLockManager.atomicCopy(src, dest)) {
                        restoredAny = true
                    }
                }
            }
            restoredAny && WineEngineFutureGuard.hasHealthyWin64SystemReg(prefixDir)
        }
    }
}
