package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.R

/**
 * Pins any Windows `.exe` inside a SnapVM Wine/Proton container directly to the
 * Android home screen launcher via [ShortcutManager.requestPinShortcut].
 */
object WindowsShortcutPinner {

    const val ACTION_LAUNCH_WINDOWS_SHORTCUT = "com.ruralerides.snapvm.ACTION_LAUNCH_WINDOWS_SHORTCUT"
    const val EXTRA_CONTAINER_ID = "extra_windows_shortcut_container_id"
    const val EXTRA_GUEST_EXE_PATH = "extra_windows_shortcut_exe_path"
    const val EXTRA_SHORTCUT_LABEL = "extra_windows_shortcut_label"

    fun buildLaunchIntent(
        context: Context,
        containerId: Int,
        guestExePath: String,
        label: String
    ): Intent {
        val cleanPath = guestExePath.trim()
        return Intent(context, MainActivity::class.java).apply {
            action = ACTION_LAUNCH_WINDOWS_SHORTCUT
            putExtra(EXTRA_CONTAINER_ID, containerId)
            putExtra(EXTRA_GUEST_EXE_PATH, cleanPath)
            putExtra(EXTRA_SHORTCUT_LABEL, label)
            putExtra(MainActivity.EXTRA_LAUNCH_VM_ID, containerId)
            putExtra(MainActivity.EXTRA_LAUNCH_GUEST_CMD, cleanPath)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
    }

    fun requestPinWindowsShortcut(
        context: Context,
        containerId: Int,
        guestExePath: String,
        shortLabel: String
    ): Pair<Boolean, String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return false to "Pinned home-screen shortcuts require Android 8.0+."
        }
        val sm = context.getSystemService(ShortcutManager::class.java)
            ?: return false to "Android ShortcutManager is unavailable."
        if (!sm.isRequestPinShortcutSupported) {
            return false to "Your home launcher does not support pinned app shortcuts."
        }
        val cleanLabel = shortLabel.trim().ifBlank {
            guestExePath.replace('\\', '/').substringAfterLast('/').removeSuffix(".exe")
        }.take(24)
        val shortcutId = "snapvm_win_${containerId}_${guestExePath.hashCode().toUInt()}"
        val intent = buildLaunchIntent(context, containerId, guestExePath, cleanLabel)
        val info = ShortcutInfo.Builder(context, shortcutId)
            .setShortLabel(cleanLabel)
            .setLongLabel("$cleanLabel (SnapVM)")
            .setIcon(Icon.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        val ok = runCatching { sm.requestPinShortcut(info, null) }.getOrDefault(false)
        return if (ok) {
            true to "Requested home-screen shortcut for $cleanLabel."
        } else {
            false to "Launcher declined shortcut request for $cleanLabel."
        }
    }
}
