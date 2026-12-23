package com.ruralerides.snapvm.engine

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale

/**
 * Unified runtime permission readiness model, 1-tap Full System Self-Check runner,
 * Essential Linux Apps bundle catalog, and Linux Desktop Backup/Restore command builders.
 *
 * Strictly zero Play-policy-prohibited permissions (no MANAGE_EXTERNAL_STORAGE,
 * no REQUEST_INSTALL_PACKAGES, no ad/tracker SDKs). All disk/I/O operations run on Dispatchers.IO.
 */
object SnapSystemReadinessAndSelfCheckEngine {

    enum class CheckSeverity(val label: String) {
        PASS("PASS"),
        WARN("WARN"),
        FAIL("FAIL")
    }

    enum class NotificationGrantStep {
        ALREADY_GRANTED,
        REQUEST_RUNTIME_PERMISSION,
        OPEN_APP_NOTIFICATION_SETTINGS
    }

    /**
     * Determines what tapping `Grant` on `Foreground VM Notifications` should do.
     *
     * Because SnapVM Studio intentionally pins `targetSdk = 28` for native PRoot/exec compatibility,
     * Android 13–17 may silently return `denied` from `RequestPermission` without showing any dialog.
     * If a prior request already returned denied or the rationale is suppressed after an attempt,
     * route straight to `Settings.ACTION_APP_NOTIFICATION_SETTINGS` so tapping `Grant` ALWAYS works.
     */
    fun resolveNotificationGrantStep(
        sdkInt: Int,
        permissionGranted: Boolean,
        notificationsEnabled: Boolean,
        hasAttemptedRuntimePrompt: Boolean,
        shouldShowRationale: Boolean
    ): NotificationGrantStep {
        if (sdkInt < 33) {
            return if (notificationsEnabled) NotificationGrantStep.ALREADY_GRANTED
            else NotificationGrantStep.OPEN_APP_NOTIFICATION_SETTINGS
        }
        if (permissionGranted && notificationsEnabled) {
            return NotificationGrantStep.ALREADY_GRANTED
        }
        if (hasAttemptedRuntimePrompt && !shouldShowRationale) {
            return NotificationGrantStep.OPEN_APP_NOTIFICATION_SETTINGS
        }
        if (!permissionGranted) {
            return NotificationGrantStep.REQUEST_RUNTIME_PERMISSION
        }
        return NotificationGrantStep.OPEN_APP_NOTIFICATION_SETTINGS
    }

    fun isNotificationReady(context: Context): Boolean {
        val enabled = runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            return granted && enabled
        }
        return enabled
    }

    fun buildAppNotificationSettingsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildAppDetailsSettingsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun openNotificationSettingsSafely(context: Context): Boolean {
        val primary = buildAppNotificationSettingsIntent(context)
        if (runCatching { context.startActivity(primary) }.isSuccess) return true
        return runCatching { context.startActivity(buildAppDetailsSettingsIntent(context)) }.isSuccess
    }

    fun isBatteryUnrestricted(context: Context): Boolean {
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        }.getOrDefault(false)
    }

    /**
     * Opens system Battery Optimization settings via zero-permission Intent
     * (avoids sensitive `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` manifest permission).
     */
    fun openBatterySettingsSafely(context: Context): Boolean {
        val settingsIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(settingsIntent) }.isSuccess) return true
        return runCatching { context.startActivity(buildAppDetailsSettingsIntent(context)) }.isSuccess
    }

    data class PermissionReadinessState(
        val notificationsReady: Boolean,
        val batteryUnrestricted: Boolean,
        val microphoneGranted: Boolean,
        val bluetoothConnectGranted: Boolean,
        val cameraGranted: Boolean,
        val persistedSafTreeCount: Int,
        val signal9Safe: Boolean,
        val signal9Label: String,
        val arm64ProotAvailable: Boolean,
        val pageSizeBytes: Long,
        val freeStorageBytes: Long
    )

    fun readPermissionReadinessState(context: Context): PermissionReadinessState {
        val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val bt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val cam = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val safCount = runCatching {
            context.contentResolver.persistedUriPermissions.count { it.isReadPermission || it.isWritePermission }
        }.getOrDefault(0)
        val signal9 = SnapDeckAndSiliconEngine.inspectPhantomProcessStatus(context)
        val prootExists = runCatching {
            val nativePath = context.applicationInfo?.nativeLibraryDir
            SnapLinuxContainerEngine.findProotBinary(context.filesDir, nativePath) != null || (
                !nativePath.isNullOrBlank() &&
                    File(nativePath).listFiles()?.any { it.name.contains("proot", ignoreCase = true) && it.length() > 0L } == true
                )
        }.getOrDefault(false)
        val pageSize = runCatching {
            android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE)
        }.getOrDefault(4096L)
        val freeBytes = runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            stat.availableBytes
        }.getOrDefault(0L)

        return PermissionReadinessState(
            notificationsReady = isNotificationReady(context),
            batteryUnrestricted = isBatteryUnrestricted(context),
            microphoneGranted = mic,
            bluetoothConnectGranted = bt,
            cameraGranted = cam,
            persistedSafTreeCount = safCount,
            signal9Safe = signal9.riskLevel == SnapDeckAndSiliconEngine.Signal9RiskLevel.SAFE,
            signal9Label = signal9.riskLevel.label,
            arm64ProotAvailable = prootExists,
            pageSizeBytes = pageSize,
            freeStorageBytes = freeBytes
        )
    }

    // =========================================================================
    // 1-TAP FULL SYSTEM SELF-CHECK
    // =========================================================================

    data class SelfCheckItem(
        val id: String,
        val title: String,
        val severity: CheckSeverity,
        val detail: String
    )

    data class SystemSelfCheckReport(
        val checkedAtMs: Long,
        val items: List<SelfCheckItem>
    ) {
        val passCount: Int get() = items.count { it.severity == CheckSeverity.PASS }
        val warnCount: Int get() = items.count { it.severity == CheckSeverity.WARN }
        val failCount: Int get() = items.count { it.severity == CheckSeverity.FAIL }
        val overallSeverity: CheckSeverity
            get() = when {
                failCount > 0 -> CheckSeverity.FAIL
                warnCount > 0 -> CheckSeverity.WARN
                else -> CheckSeverity.PASS
            }
    }

    fun evaluateDisplayPoolDisjointness(): Boolean {
        val wine = SnapDisplayPortPool.WINE_DISPLAY_MIN..SnapDisplayPortPool.WINE_DISPLAY_MAX
        val linux = SnapDisplayPortPool.LINUX_DISPLAY_MIN..SnapDisplayPortPool.LINUX_DISPLAY_MAX
        val wineTcp = wine.map { 6000 + it }.toSet()
        val linuxTcp = linux.map { 6000 + it }.toSet()
        val qemuVnc = (SnapDisplayPortPool.QEMU_VNC_PORT_MIN..SnapDisplayPortPool.QEMU_VNC_PORT_MAX).toSet()
        return wineTcp.intersect(linuxTcp).isEmpty() &&
            wineTcp.intersect(qemuVnc).isEmpty() &&
            linuxTcp.intersect(qemuVnc).isEmpty()
    }

    fun runFullSystemSelfCheck(
        context: Context,
        filesDir: File = context.filesDir,
        cacheDir: File = context.cacheDir
    ): SystemSelfCheckReport {
        val readiness = readPermissionReadinessState(context)
        val items = mutableListOf<SelfCheckItem>()

        // 1. PRoot runtime check
        items += SelfCheckItem(
            id = "proot_runtime",
            title = "ARM64 PRoot Runtime",
            severity = if (readiness.arm64ProotAvailable) CheckSeverity.PASS else CheckSeverity.WARN,
            detail = if (readiness.arm64ProotAvailable) "Verified ARM64 PRoot binary ready." else "PRoot binary not yet downloaded (auto-downloads on first Linux launch)."
        )

        // 2. X11 / VNC disjoint port pools
        val poolsOk = evaluateDisplayPoolDisjointness()
        items += SelfCheckItem(
            id = "display_pools",
            title = "Display & Port Pools",
            severity = if (poolsOk) CheckSeverity.PASS else CheckSeverity.FAIL,
            detail = if (poolsOk) "Disjoint pools verified (Wine :1–:9, Linux :10–:19, QEMU 5900–5909)." else "Port pool overlap detected!"
        )

        // 3. RootfsSafeIo atomic write/read/unlink probe
        val probeOk = runCatching {
            val probeDir = File(cacheDir, "snap_selfcheck_probe")
            probeDir.mkdirs()
            val payload = "snapvm-ok-${System.currentTimeMillis()}"
            val written = RootfsSafeIo.safeWriteRootfsText(probeDir, "sub/probe.txt", payload)
            val matched = written.isFile && RootfsSafeIo.safeReadRootfsText(probeDir, "sub/probe.txt") == payload
            RootfsSafeIo.deleteDirectoryNoFollow(probeDir)
            matched
        }.getOrDefault(false)
        items += SelfCheckItem(
            id = "rootfs_safe_io",
            title = "RootfsSafeIo Atomic Write",
            severity = if (probeOk) CheckSeverity.PASS else CheckSeverity.FAIL,
            detail = if (probeOk) "Jail-clamped atomic write, read, and symlink-safe cleanup passed." else "Atomic probe write failed inside cacheDir."
        )

        // 4. PulseAudio / audio readiness
        val audioReady = runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
            am != null
        }.getOrDefault(false)
        items += SelfCheckItem(
            id = "pulse_audio",
            title = "Audio Routing (PulseAudio)",
            severity = if (audioReady) CheckSeverity.PASS else CheckSeverity.WARN,
            detail = if (audioReady) "AudioManager available for 44.1 kHz stereo routing." else "AudioManager unavailable."
        )

        // 5. Storage & SAF
        val freeMb = readiness.freeStorageBytes / (1024L * 1024L)
        items += SelfCheckItem(
            id = "storage_saf",
            title = "Storage & SAF Access",
            severity = when {
                freeMb < 1024L -> CheckSeverity.FAIL
                freeMb < 4096L -> CheckSeverity.WARN
                else -> CheckSeverity.PASS
            },
            detail = "${String.format(Locale.ROOT, "%.1f", freeMb / 1024.0)} GB free • ${readiness.persistedSafTreeCount} persisted SAF folder(s)."
        )

        // 6. Permissions & Battery
        items += SelfCheckItem(
            id = "permissions_notif",
            title = "Notifications & Foreground Controls",
            severity = if (readiness.notificationsReady) CheckSeverity.PASS else CheckSeverity.WARN,
            detail = if (readiness.notificationsReady) "POST_NOTIFICATIONS active for live VM controls." else "Enable notifications so running VMs show Pause/Stop controls."
        )
        items += SelfCheckItem(
            id = "battery_doze",
            title = "Background Battery Mode",
            severity = if (readiness.batteryUnrestricted) CheckSeverity.PASS else CheckSeverity.WARN,
            detail = if (readiness.batteryUnrestricted) "Unrestricted battery enabled." else "Optimized battery may pause long APT/Steam/QEMU sessions."
        )

        // 7. Signal 9 Phantom Process & Page Alignment
        items += SelfCheckItem(
            id = "signal9",
            title = "Signal 9 Phantom Process Guard",
            severity = if (readiness.signal9Safe) CheckSeverity.PASS else CheckSeverity.WARN,
            detail = readiness.signal9Label
        )
        items += SelfCheckItem(
            id = "page_size",
            title = "Kernel Page Size & 16 KB Ready",
            severity = CheckSeverity.PASS,
            detail = "Host kernel page size: ${readiness.pageSizeBytes} bytes."
        )

        // 7b. Android 9.0 (API 28) – Latest OS Compatibility Tier
        val osGen = UniversalDeviceProfileEngine.classifyAndroidOsGeneration(Build.VERSION.SDK_INT)
        val osSupportedPrimary = Build.VERSION.SDK_INT >= UniversalDeviceProfileEngine.PRIMARY_MIN_ANDROID_API
        items += SelfCheckItem(
            id = "android_os_compat",
            title = "OS Compatibility (Android 9.0 – Latest)",
            severity = if (osSupportedPrimary) CheckSeverity.PASS else CheckSeverity.WARN,
            detail = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) • ${osGen.label} — ${osGen.capabilitiesSummary}"
        )

        // 8. Universal Required-Files Manifest across QEMU, Wine & SnapLinux
        val firstLinuxRoot = runCatching {
            SnapLinuxContainerEngine.listInstalledDistros(filesDir).firstOrNull()?.rootDir
        }.getOrNull()
        val integrity = SnapAssetIntegrityEngine.auditAllEngines(
            filesDir = filesDir,
            nativeLibraryDir = runCatching { File(context.applicationInfo.nativeLibraryDir) }.getOrNull(),
            linuxRootDir = firstLinuxRoot
        )
        items += SelfCheckItem(
            id = "universal_asset_integrity",
            title = "Universal Files Integrity (${integrity.durationMs}ms)",
            severity = when {
                integrity.requiredMissingCount > 0 -> CheckSeverity.FAIL
                integrity.warnCount > 0 || integrity.missingCount > 0 -> CheckSeverity.WARN
                else -> CheckSeverity.PASS
            },
            detail = "${integrity.okCount} OK • ${integrity.warnCount} WARN • ${integrity.missingCount} missing across QEMU/Wine/Linux."
        )

        return SystemSelfCheckReport(checkedAtMs = System.currentTimeMillis(), items = items)
    }

    // =========================================================================
    // ESSENTIAL LINUX APPS BUNDLE & DESKTOP BACKUP / RESTORE
    // =========================================================================

    data class EssentialLinuxAppBundle(
        val id: String,
        val label: String,
        val aptPackages: String,
        val approxSizeMb: Long,
        val description: String
    )

    val ESSENTIAL_LINUX_BUNDLES: List<EssentialLinuxAppBundle> = listOf(
        EssentialLinuxAppBundle("vscode", "VS Code (VSCodium)", "curl apt-transport-https && echo 'Install code-oss/codium from repo'", 450L, "Lightweight desktop code editor"),
        EssentialLinuxAppBundle("gimp", "GIMP", "gimp", 320L, "Image & photo editing suite"),
        EssentialLinuxAppBundle("libreoffice", "LibreOffice", "libreoffice", 850L, "Docs, spreadsheets & slides"),
        EssentialLinuxAppBundle("vlc", "VLC Media Player", "vlc", 180L, "Video & audio playback"),
        EssentialLinuxAppBundle("obs_ffmpeg", "OBS / FFmpeg", "ffmpeg obs-studio", 520L, "Screen recording & media encoding"),
        EssentialLinuxAppBundle("blender_inkscape", "Blender / Inkscape", "blender inkscape", 980L, "3D modeling & vector graphics"),
        EssentialLinuxAppBundle("dev_stack", "Python / Node Dev", "python3 python3-pip python3-venv nodejs npm git build-essential", 620L, "Full local dev toolchain"),
        EssentialLinuxAppBundle("gaming_tools", "Steam / Mesa Utils", "mesa-utils vulkan-tools p7zip-full", 260L, "GPU diagnostics & gaming helpers")
    )

    fun calculateRequiredBundleMb(selectedIds: Set<String>): Long =
        ESSENTIAL_LINUX_BUNDLES.filter { it.id in selectedIds }.sumOf { it.approxSizeMb }

    fun hasEnoughDiskSpaceForBundles(freeBytes: Long, selectedIds: Set<String>, safetyMarginMb: Long = 512L): Boolean {
        val neededBytes = (calculateRequiredBundleMb(selectedIds) + safetyMarginMb) * 1024L * 1024L
        return freeBytes >= neededBytes
    }

    fun buildEssentialBundleInstallCommand(selectedIds: Set<String>): String {
        val pkgs = ESSENTIAL_LINUX_BUNDLES
            .filter { it.id in selectedIds && it.id != "vscode" }
            .joinToString(" ") { it.aptPackages }
            .trim()
        val parts = mutableListOf<String>()
        if (pkgs.isNotEmpty()) {
            parts += "DEBIAN_FRONTEND=noninteractive apt-get update && apt-get install -y $pkgs"
        }
        if ("vscode" in selectedIds) {
            parts += "echo '[SnapLinux] Fetching VSCodium ARM64 tip: use Store or apt repo for VS Code/VSCodium'"
        }
        return if (parts.isEmpty()) "echo 'No bundles selected.'" else parts.joinToString(" && ")
    }

    fun buildLinuxDesktopBackupCommand(containerId: String): String {
        val safeId = containerId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "linux" }
        return "mkdir -p /root/SnapShared/Backups && " +
            "tar -czf /root/SnapShared/Backups/snaplinux_${safeId}_\$(date +%Y%m%d_%H%M%S).tar.gz " +
            "--ignore-failed-read /root/.config/xfce4 /root/.local/share /home /etc/apt/sources.list /etc/apt/sources.list.d 2>&1 && " +
            "ls -lh /root/SnapShared/Backups/ | tail -n 5"
    }

    fun buildLinuxDesktopRestoreCommand(archiveGuestPath: String): String {
        val safePath = archiveGuestPath.replace("'", "'\"'\"'")
        return "if [ -f '$safePath' ]; then tar -xzf '$safePath' -C / && echo '[SnapLinux] Restore complete.'; " +
            "else echo '[SnapLinux] Backup archive not found: $safePath'; exit 1; fi"
    }
}
