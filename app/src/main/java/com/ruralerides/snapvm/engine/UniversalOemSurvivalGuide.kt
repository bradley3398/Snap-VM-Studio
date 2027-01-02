package com.ruralerides.snapvm.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import java.util.Locale

/**
 * Detects Android OEM skins / aggressive background-process killers and provides
 * resolveActivity-guarded deep-links plus Android 12–17 Phantom Process Killer guidance.
 */
object UniversalOemSurvivalGuide {

    enum class OemFamily(val displayName: String) {
        SAMSUNG_ONE_UI("Samsung One UI"),
        XIAOMI_HYPER_OS("Xiaomi MIUI / HyperOS"),
        OPPO_ONEPLUS_REALME("OnePlus / OPPO / Realme (ColorOS / OxygenOS)"),
        VIVO_IQOO("Vivo / iQOO (Funtouch / OriginOS)"),
        HUAWEI_HONOR("Huawei / Honor (EMUI / MagicOS)"),
        MOTOROLA("Motorola"),
        GOOGLE_PIXEL("Google Pixel"),
        ASUS("Asus ROG / Zenfone"),
        SONY("Sony Xperia"),
        GENERIC_AOSP("Generic Android / AOSP")
    }

    data class SurvivalAction(
        val id: String,
        val title: String,
        val subtitle: String,
        val intentCandidates: List<Intent>
    )

    data class SurvivalPlan(
        val oem: OemFamily,
        val headline: String,
        val tips: List<String>,
        val phantomProcessTip: String?,
        val actions: List<SurvivalAction>
    )

    fun detectOem(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty()
    ): OemFamily {
        val m = "$manufacturer $brand".lowercase(Locale.US)
        return when {
            "samsung" in m -> OemFamily.SAMSUNG_ONE_UI
            "xiaomi" in m || "redmi" in m || "poco" in m -> OemFamily.XIAOMI_HYPER_OS
            "oneplus" in m || "oppo" in m || "realme" in m -> OemFamily.OPPO_ONEPLUS_REALME
            "vivo" in m || "iqoo" in m -> OemFamily.VIVO_IQOO
            "huawei" in m || "honor" in m -> OemFamily.HUAWEI_HONOR
            "motorola" in m || "moto" in m -> OemFamily.MOTOROLA
            "google" in m -> OemFamily.GOOGLE_PIXEL
            "asus" in m -> OemFamily.ASUS
            "sony" in m -> OemFamily.SONY
            else -> OemFamily.GENERIC_AOSP
        }
    }

    fun buildPlan(
        packageName: String,
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty(),
        apiLevel: Int = Build.VERSION.SDK_INT
    ): SurvivalPlan {
        val oem = detectOem(manufacturer, brand)
        val appDetailsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            val pkgUri = runCatching { Uri.fromParts("package", packageName, null) }.getOrNull()
            if (pkgUri != null) data = pkgUri
        }
        val batteryOptIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

        val oemExtraIntents = when (oem) {
            OemFamily.SAMSUNG_ONE_UI -> listOf(
                componentIntent("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                componentIntent("com.samsung.android.sm", "com.samsung.android.sm.ui.battery.BatteryActivity")
            )
            OemFamily.XIAOMI_HYPER_OS -> listOf(
                componentIntent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            )
            OemFamily.OPPO_ONEPLUS_REALME -> listOf(
                componentIntent("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                componentIntent("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity")
            )
            OemFamily.VIVO_IQOO -> listOf(
                componentIntent("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
            )
            OemFamily.HUAWEI_HONOR -> listOf(
                componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
            )
            OemFamily.ASUS -> listOf(
                componentIntent("com.asus.mobilemanager", "com.asus.mobilemanager.autostart.AutoStartActivity")
            )
            else -> emptyList()
        }

        val tips = when (oem) {
            OemFamily.SAMSUNG_ONE_UI -> listOf(
                "Set SnapVM Studio Battery to Unrestricted.",
                "Add SnapVM Studio to Never sleeping apps in Device care."
            )
            OemFamily.XIAOMI_HYPER_OS -> listOf(
                "Enable Autostart for SnapVM Studio.",
                "Set Battery saver to No restrictions and lock the app in Recents."
            )
            OemFamily.OPPO_ONEPLUS_REALME -> listOf(
                "Allow Background activity and Auto-launch.",
                "Disable Sleep standby optimization while running long VMs."
            )
            OemFamily.VIVO_IQOO -> listOf(
                "Enable High background power consumption & Autostart."
            )
            OemFamily.HUAWEI_HONOR -> listOf(
                "Switch App launch to Manage manually and keep all 3 toggles ON."
            )
            else -> listOf(
                "Set Battery usage to Unrestricted so Android keeps active VM processes alive."
            )
        }

        val phantomTip = if (apiLevel >= 31) {
            "Android 12+ tip: On Android 14–17 enable 'Disable child process restrictions' in Developer Options if running many Linux/QEMU background workers."
        } else null

        val actions = buildList {
            add(
                SurvivalAction(
                    id = "battery_unrestricted",
                    title = "Battery Unrestricted",
                    subtitle = "Prevent Doze from pausing active VMs",
                    intentCandidates = listOf(batteryOptIntent, appDetailsIntent)
                )
            )
            if (oemExtraIntents.isNotEmpty()) {
                add(
                    SurvivalAction(
                        id = "oem_autostart",
                        title = "${oem.displayName} Autostart / Power",
                        subtitle = "Open vendor background-app controls",
                        intentCandidates = oemExtraIntents + appDetailsIntent
                    )
                )
            }
            add(
                SurvivalAction(
                    id = "app_info",
                    title = "App Info & Permissions",
                    subtitle = "Configure notifications, camera, and audio",
                    intentCandidates = listOf(appDetailsIntent)
                )
            )
        }

        return SurvivalPlan(
            oem = oem,
            headline = "${oem.displayName} Background Survival",
            tips = tips,
            phantomProcessTip = phantomTip,
            actions = actions
        )
    }

    /**
     * Safely resolves and launches the first launchable Intent candidate.
     * Never crashes on OEMs lacking proprietary settings activities.
     */
    fun launchFirstAvailable(context: Context, candidates: List<Intent>): Boolean {
        val pm = context.packageManager
        for (raw in candidates) {
            val intent = Intent(raw).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = runCatching { intent.resolveActivity(pm) }.getOrNull()
            if (resolved != null) {
                val ok = runCatching {
                    context.startActivity(intent)
                    true
                }.getOrDefault(false)
                if (ok) return true
            }
        }
        return false
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
            ?: return false
        return runCatching { pm.isIgnoringBatteryOptimizations(context.packageName) }.getOrDefault(false)
    }

    fun buildDirectBatteryWhitelistIntent(packageName: String): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            val uri = runCatching { Uri.fromParts("package", packageName, null) }.getOrNull()
            if (uri != null) data = uri
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun requestDirectBatteryWhitelist(context: Context): Boolean {
        if (isIgnoringBatteryOptimizations(context)) return true
        val direct = buildDirectBatteryWhitelistIntent(context.packageName)
        val settingsFallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val appDetailsFallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            val uri = runCatching { Uri.fromParts("package", context.packageName, null) }.getOrNull()
            if (uri != null) data = uri
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return launchFirstAvailable(context, listOf(direct, settingsFallback, appDetailsFallback))
    }

    private fun componentIntent(pkg: String, cls: String): Intent =
        Intent().apply {
            runCatching { setComponent(ComponentName(pkg, cls)) }
        }
}
