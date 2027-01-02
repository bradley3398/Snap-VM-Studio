package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.Intent
import java.util.Locale

/**
 * Opt-in Android App Launcher bridge powered by QUERY_ALL_PACKAGES on GitHub-Release builds.
 * Strictly gated by SnapLinkFeature.ANDROID_APP_LAUNCHER (default FALSE -> HTTP 403 disabled_by_user).
 */
class SnapAndroidAppLauncherBridge(
    private val context: Context? = null,
    private val prefs: SnapLinkPrefs = SnapLinkPrefs()
) {
    data class LaunchableApp(
        val label: String,
        val packageName: String
    )

    fun listLaunchableApps(query: String = "", limit: Int = MAX_APPS): Pair<Int, List<LaunchableApp>> {
        if (!prefs.isEnabled(SnapLinkFeature.ANDROID_APP_LAUNCHER)) return 403 to emptyList()
        val ctx = context ?: return 200 to emptyList()
        val safeLimit = limit.coerceIn(1, MAX_APPS)
        val q = query.trim().lowercase(Locale.US)
        return runCatching {
            val pm = ctx.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(intent, 0)
            val seen = LinkedHashMap<String, LaunchableApp>()
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (pkg == ctx.packageName || seen.containsKey(pkg)) continue
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg).trim()
                if (q.isNotEmpty() &&
                    !label.lowercase(Locale.US).contains(q) &&
                    !pkg.lowercase(Locale.US).contains(q)
                ) continue
                seen[pkg] = LaunchableApp(label = label.ifBlank { pkg }, packageName = pkg)
            }
            200 to seen.values.sortedBy { it.label.lowercase(Locale.US) }.take(safeLimit)
        }.getOrElse { 500 to emptyList() }
    }

    fun launchApp(packageName: String): Pair<Int, String> {
        if (!prefs.isEnabled(SnapLinkFeature.ANDROID_APP_LAUNCHER)) return 403 to "disabled_by_user"
        val cleanPkg = packageName.trim()
        if (!isValidPackageName(cleanPkg)) return 400 to "invalid_package_name"
        val ctx = context ?: return 200 to "launch_noop"
        return runCatching {
            val launchIntent = ctx.packageManager.getLaunchIntentForPackage(cleanPkg)
                ?: return@runCatching 404 to "app_not_launchable"
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(launchIntent)
            200 to "launched"
        }.getOrElse { 500 to (it.javaClass.simpleName ?: "launch_failed") }
    }

    companion object {
        const val MAX_APPS = 60
        private val PKG_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")

        fun isValidPackageName(raw: String): Boolean =
            raw.length in 3..160 && PKG_REGEX.matches(raw)
    }
}
