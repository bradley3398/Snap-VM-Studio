package com.ruralerides.snapvm.engine

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.provider.Settings
import com.ruralerides.snapvm.core.display.NativeDisplayJniBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Result of the OS-safe pre-launch Android RAM reclaim step that runs immediately BEFORE
 * `[RAM-ALIGN]` reads `/proc/meminfo` (`MemAvailable`) to size guest `-m` and `tb-size`.
 */
data class PreLaunchRamReclaimResult(
    val enabled: Boolean,
    val beforeMb: Long,
    val afterMb: Long,
    val freedMb: Long,
    val uiHeapPurged: Boolean,
    val uiThumbnailFilesCleared: Int,
    val apiBackgroundKilledCount: Int,
    val adbTrimmedCount: Int,
    val usedAdb: Boolean,
    val adbTimedOut: Boolean = false,
    val adbDetail: String? = null
) {
    fun formatLogLine(): String =
        "[RAM-RECLAIM] MemAvailable ${beforeMb}MB -> ${afterMb}MB (+${freedMb}MB reclaimed | adb=$usedAdb)"
}

/**
 * Safe Pre-Launch Android RAM Reclaim Engine.
 *
 * Maximizes free host RAM before QEMU allocates guest memory & TCG cache while guaranteeing
 * Android OS stability:
 * - Step A (always runs): clears SnapVM's own non-essential thumbnail caches, runs `System.gc()`,
 *   and calls `mallopt(M_PURGE, 0)` via JNI to return unused UI heap pages to the kernel.
 * - Step B (always runs): calls `ActivityManager.killBackgroundProcesses(...)` ONLY for cached
 *   non-system background packages outside the hard safety allowlist.
 * - Step C (when Wireless ADB is paired/ready, hard timeout <= 1500 ms): executes Android's
 *   built-in safe reclaim (`am kill-all` + `am send-trim-memory <pkg> COMPLETE` on non-system
 *   cached packages only). NEVER disables `lmkd`, NEVER calls `am force-stop` on system packages,
 *   and NEVER blocks VM launch if ADB is absent or slow.
 */
object PreLaunchRamReclaimEngine {

    const val DEFAULT_ADB_TIMEOUT_MS: Long = 1400L
    const val HARD_MAX_ADB_TIMEOUT_MS: Long = 1500L
    const val DEFAULT_SETTLE_DELAY_MS: Long = 350L

    /**
     * Exact package names that must NEVER be touched, trimmed, killed, or force-stopped.
     */
    val HARD_PROTECTED_PACKAGES: Set<String> = setOf(
        "android",
        "system",
        "adbd",
        "com.android.shell",
        "com.android.systemui",
        "com.android.phone",
        "com.android.settings",
        "com.android.bluetooth",
        "com.android.networkstack",
        "com.android.networkstack.tethering",
        "com.android.networkstack.inprocess",
        "com.android.vpndialogs",
        "com.android.inputmethod.latin",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.inputmethod.latin",
        "com.sec.android.app.launcher",
        "com.samsung.android.honeyboard",
        "com.samsung.android.incallui",
        "com.samsung.android.messaging",
        "com.samsung.android.dialer",
        "com.samsung.android.biometrics.app.setting",
        "com.ruralerides.snapvm",
        "com.aistudio.snapvmstudio.kxmpzq"
    )

    /**
     * Package prefixes that must NEVER be targeted (system providers, network stack, ADB/system daemons).
     */
    val HARD_PROTECTED_PREFIXES: List<String> = listOf(
        "com.android.networkstack",
        "com.android.providers.",
        "com.android.server.",
        "com.android.internal.",
        "com.android.adb",
        "com.google.android.networkstack",
        "com.google.android.providers.",
        "com.samsung.android.providers.",
        "com.samsung.android.networkstack",
        "com.aistudio.snapvmstudio"
    )

    /**
     * Parses colon-separated Android component strings (e.g. `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES`
     * or `DEFAULT_INPUT_METHOD`) into their owning package names.
     */
    fun extractComponentPackages(rawSetting: String?): Set<String> {
        if (rawSetting.isNullOrBlank()) return emptySet()
        return rawSetting.split(':')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { entry -> entry.substringBefore('/').trim() }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    /**
     * Single source of truth for OS-safety package filtering.
     * Returns `true` if [packageName] is protected and MUST NEVER be killed or trimmed.
     */
    fun isPackageProtected(
        packageName: String?,
        selfPackageName: String? = null,
        activeImePackages: Set<String> = emptySet(),
        activeAccessibilityPackages: Set<String> = emptySet(),
        activeVpnPackages: Set<String> = emptySet(),
        isSystemOrUpdatedSystemApp: Boolean = false
    ): Boolean {
        val pkg = packageName?.trim()?.lowercase() ?: return true
        if (pkg.isEmpty()) return true
        if (isSystemOrUpdatedSystemApp) return true
        if (!selfPackageName.isNullOrBlank() && pkg == selfPackageName.trim().lowercase()) return true
        if (pkg in HARD_PROTECTED_PACKAGES) return true
        if (HARD_PROTECTED_PREFIXES.any { pkg.startsWith(it) }) return true
        if (pkg.contains("adbd") || pkg.contains("systemui") || pkg.contains("launcher") || pkg.contains("inputmethod") || pkg.contains("keyboard")) {
            return true
        }
        if (activeImePackages.any { it.equals(pkg, ignoreCase = true) }) return true
        if (activeAccessibilityPackages.any { it.equals(pkg, ignoreCase = true) }) return true
        if (activeVpnPackages.any { it.equals(pkg, ignoreCase = true) }) return true
        return false
    }

    /**
     * Filters a candidate list of running/cached background packages down to strictly safe
     * non-system user packages.
     */
    fun filterSafeBackgroundCandidates(
        candidates: Iterable<String>,
        selfPackageName: String?,
        activeImePackages: Set<String> = emptySet(),
        activeAccessibilityPackages: Set<String> = emptySet(),
        activeVpnPackages: Set<String> = emptySet(),
        isSystemAppLookup: (String) -> Boolean = { false }
    ): List<String> {
        return candidates
            .asSequence()
            .map { it.trim() }
            .filter { pkg ->
                pkg.isNotEmpty() && !isPackageProtected(
                    packageName = pkg,
                    selfPackageName = selfPackageName,
                    activeImePackages = activeImePackages,
                    activeAccessibilityPackages = activeAccessibilityPackages,
                    activeVpnPackages = activeVpnPackages,
                    isSystemOrUpdatedSystemApp = isSystemAppLookup(pkg)
                )
            }
            .distinct()
            .toList()
    }

    /**
     * Executes the full 3-step OS-safe pre-launch RAM reclaim pipeline.
     *
     * Injectable lambdas allow deterministic JVM unit testing without needing an Android device
     * or real ADB daemon.
     */
    suspend fun reclaimBeforeLaunch(
        context: Context?,
        enabled: Boolean = true,
        readMemAvailableMb: () -> Long = { SnapResourceFocusEngine.readHostMemoryHeadroom().memAvailableMb.toLong() },
        purgeUiHeap: () -> Boolean = {
            if (NativeDisplayJniBridge.isNativeLoaded) {
                runCatching { NativeDisplayJniBridge.nativePurgeUiHeapPages() }.getOrDefault(false)
            } else {
                false
            }
        },
        runAdbTrim: (suspend (List<String>, Set<String>, Long) -> SnapVmAdbBridge.AdbRamReclaimResult)? = null,
        adbTimeoutMs: Long = DEFAULT_ADB_TIMEOUT_MS,
        settleDelayMs: Long = DEFAULT_SETTLE_DELAY_MS
    ): PreLaunchRamReclaimResult = withContext(Dispatchers.IO) {
        val beforeMb = readMemAvailableMb().coerceAtLeast(0L)
        if (!enabled) {
            return@withContext PreLaunchRamReclaimResult(
                enabled = false,
                beforeMb = beforeMb,
                afterMb = beforeMb,
                freedMb = 0L,
                uiHeapPurged = false,
                uiThumbnailFilesCleared = 0,
                apiBackgroundKilledCount = 0,
                adbTrimmedCount = 0,
                usedAdb = false
            )
        }

        // Step A: SnapVM UI Process Diet (always runs)
        var thumbsCleared = 0
        if (context != null) {
            runCatching {
                val thumbDir = File(context.cacheDir, "vm_thumbnails")
                if (thumbDir.isDirectory) {
                    thumbDir.listFiles()?.forEach { f ->
                        if (f.isFile && f.delete()) thumbsCleared++
                    }
                }
            }
        }
        runCatching { System.gc() }
        val heapPurged = runCatching { purgeUiHeap() }.getOrDefault(false)

        // Collect dynamic protected sets (active IME + active Accessibility services)
        val selfPkg = context?.packageName
        val activeImes = if (context != null) {
            runCatching {
                val defIme = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                val enabledImes = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_INPUT_METHODS)
                extractComponentPackages(defIme) + extractComponentPackages(enabledImes)
            }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val activeAccessibility = if (context != null) {
            runCatching {
                val enabledAcc = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
                extractComponentPackages(enabledAcc)
            }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val activeVpnPkgs = if (context != null) {
            runCatching {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val alwaysOnVpn = runCatching {
                    Settings.Secure.getString(context.contentResolver, "always_on_vpn_app")
                }.getOrNull()
                @Suppress("DEPRECATION")
                val serviceVpnPkgs = am?.getRunningServices(128)
                    ?.asSequence()
                    ?.filter { svc ->
                        val cls = svc.service?.className.orEmpty().lowercase()
                        val pkg = svc.service?.packageName.orEmpty().lowercase()
                        cls.contains("vpn") || pkg.contains("vpn") || pkg.contains("wireguard") || pkg.contains("tailscale")
                    }
                    ?.mapNotNull { it.service?.packageName }
                    ?.toSet()
                    .orEmpty()
                (serviceVpnPkgs + listOfNotNull(alwaysOnVpn?.takeIf { it.isNotBlank() })).toSet()
            }.getOrDefault(emptySet())
        } else {
            emptySet()
        }
        val allProtected = HARD_PROTECTED_PACKAGES + activeImes + activeAccessibility + activeVpnPkgs + listOfNotNull(selfPkg)

        // Step B: Standard Android API — killBackgroundProcesses on cached non-system packages ONLY
        var apiKilledCount = 0
        val safeCandidates = mutableListOf<String>()
        if (context != null) {
            runCatching {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val pm = context.packageManager
                if (am != null) {
                    val rawBgPackages = mutableSetOf<String>()
                    // Inspect running app processes that are strictly in CACHED / BACKGROUND importance
                    am.runningAppProcesses?.forEach { proc ->
                        if (proc.importance >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED) {
                            proc.pkgList?.forEach { p -> rawBgPackages.add(p) }
                        }
                    }
                    val filtered = filterSafeBackgroundCandidates(
                        candidates = rawBgPackages,
                        selfPackageName = selfPkg,
                        activeImePackages = activeImes,
                        activeAccessibilityPackages = activeAccessibility,
                        activeVpnPackages = activeVpnPkgs,
                        isSystemAppLookup = { pkg ->
                            runCatching {
                                val appInfo = pm.getApplicationInfo(pkg, 0)
                                (appInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                            }.getOrDefault(true) // Fail-safe: treat unknown packages as system (protected)
                        }
                    )
                    safeCandidates.addAll(filtered)
                    for (pkg in filtered) {
                        runCatching {
                            am.killBackgroundProcesses(pkg)
                            apiKilledCount++
                        }
                    }
                }
            }
        }

        // Step C: Wireless/Local ADB Safe Trim (always attempts resolved ADB endpoints like [ADB-BOOST], hard timeout <= 1500 ms)
        val clampedAdbTimeout = adbTimeoutMs.coerceIn(200L, HARD_MAX_ADB_TIMEOUT_MS)
        var usedAdb = false
        var adbTrimmed = 0
        var adbTimedOut = false
        var adbDetail: String? = null
        val adbExecutor: (suspend (List<String>, Set<String>, Long) -> SnapVmAdbBridge.AdbRamReclaimResult)? =
            when {
                runAdbTrim != null -> runAdbTrim
                context != null -> {
                    { pkgs, prot, timeout ->
                        SnapVmAdbBridge.reclaimBackgroundRamSafely(
                            context = context,
                            candidateNonSystemPackages = pkgs,
                            protectedPackages = prot,
                            timeoutMs = timeout
                        )
                    }
                }
                else -> null
            }

        if (adbExecutor != null) {
            var adbFailureMsg: String? = null
            val adbResult = withTimeoutOrNull(clampedAdbTimeout) {
                try {
                    adbExecutor(safeCandidates, allProtected, clampedAdbTimeout)
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    adbFailureMsg = t.message ?: t.javaClass.simpleName
                    null
                }
            }
            when {
                adbFailureMsg != null -> {
                    adbDetail = "Wireless ADB offline/skipped ($adbFailureMsg)"
                }
                adbResult == null -> {
                    adbTimedOut = true
                    adbDetail = "Wireless ADB offline/skipped (timeout after ${clampedAdbTimeout}ms)"
                }
                adbResult.adbExecuted -> {
                    usedAdb = true
                    adbTrimmed = adbResult.trimmedPackages
                    adbDetail = "endpoint=${adbResult.endpoint ?: "adb"} (${adbResult.summary})"
                }
                else -> {
                    val reason = adbResult.summary.ifBlank { "no local wireless ADB endpoint" }
                    adbDetail = "Wireless ADB offline/skipped ($reason)"
                }
            }
        }

        // Allow kernel page reclaim to settle before re-reading /proc/meminfo
        if (settleDelayMs > 0L) {
            delay(settleDelayMs)
        }

        val afterMb = readMemAvailableMb().coerceAtLeast(0L)
        val freedMb = (afterMb - beforeMb).coerceAtLeast(0L)

        PreLaunchRamReclaimResult(
            enabled = true,
            beforeMb = beforeMb,
            afterMb = afterMb,
            freedMb = freedMb,
            uiHeapPurged = heapPurged,
            uiThumbnailFilesCleared = thumbsCleared,
            apiBackgroundKilledCount = apiKilledCount,
            adbTrimmedCount = adbTrimmed,
            usedAdb = usedAdb,
            adbTimedOut = adbTimedOut,
            adbDetail = adbDetail
        )
    }
}
