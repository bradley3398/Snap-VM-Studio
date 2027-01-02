package com.ruralerides.snapvm.engine

import android.content.Context
import android.content.SharedPreferences

/**
 * Per-feature opt-in privacy preferences for SnapLink & Hardware Bridges.
 * Every single bridge defaults strictly to FALSE (OFF) and returns HTTP 403
 * {"error":"disabled_by_user"} from SnapGuestRelayServer when disabled.
 */
data class SnapLinkSettings(
    val callsEnabled: Boolean = false,
    val smsContactsEnabled: Boolean = false,
    val notificationsOtpEnabled: Boolean = false,
    val mediaRemoteEnabled: Boolean = false,
    val photosCameraEnabled: Boolean = false,
    val printBridgeEnabled: Boolean = false,
    val biometricUnlockEnabled: Boolean = false,
    val imageClipboardEnabled: Boolean = false,
    val sensorsEnabled: Boolean = false,
    val gpsLocationEnabled: Boolean = false,
    val androidAppLauncherEnabled: Boolean = false,
    val systemKeyCaptureEnabled: Boolean = false,
    val floatingHudEnabled: Boolean = false
)

enum class SnapLinkFeature(val prefKey: String, val label: String) {
    CALLS("sl_calls", "Calls, Dialer & Auto-Audio-Duck"),
    SMS_CONTACTS("sl_sms_contacts", "SMS / MMS & Contacts"),
    NOTIFICATIONS_OTP("sl_notifications_otp", "Notifications & 2FA OTP Helper"),
    MEDIA_REMOTE("sl_media_remote", "Media Remote & Phone HUD"),
    PHOTOS_CAMERA("sl_photos_camera", "Photos, Scanner & Local Camera"),
    PRINT_BRIDGE("sl_print", "Phone Print Bridge (PrintManager)"),
    BIOMETRIC_UNLOCK("sl_biometric", "Biometric Windows Unlock"),
    IMAGE_CLIPBOARD("sl_image_clip", "Bidirectional Image Clipboard"),
    SENSORS("sl_sensors", "Ambient Light & Motion Sensors"),
    GPS_LOCATION("sl_gps", "Opt-In Foreground Location"),
    ANDROID_APP_LAUNCHER("sl_app_launcher", "Android App Launcher Bridge"),
    SYSTEM_KEY_CAPTURE("sl_key_capture", "Hardware Alt+Tab / Win Key Capture"),
    FLOATING_HUD("sl_floating_hud", "Always-On-Top Floating Mini-HUD")
}

class SnapLinkPrefs(private val prefs: SharedPreferences? = null) {

    @Volatile
    private var inMemory: SnapLinkSettings = loadFromPrefs()

    private fun loadFromPrefs(): SnapLinkSettings {
        val p = prefs ?: return SnapLinkSettings()
        return SnapLinkSettings(
            callsEnabled = p.getBoolean(SnapLinkFeature.CALLS.prefKey, false),
            smsContactsEnabled = p.getBoolean(SnapLinkFeature.SMS_CONTACTS.prefKey, false),
            notificationsOtpEnabled = p.getBoolean(SnapLinkFeature.NOTIFICATIONS_OTP.prefKey, false),
            mediaRemoteEnabled = p.getBoolean(SnapLinkFeature.MEDIA_REMOTE.prefKey, false),
            photosCameraEnabled = p.getBoolean(SnapLinkFeature.PHOTOS_CAMERA.prefKey, false),
            printBridgeEnabled = p.getBoolean(SnapLinkFeature.PRINT_BRIDGE.prefKey, false),
            biometricUnlockEnabled = p.getBoolean(SnapLinkFeature.BIOMETRIC_UNLOCK.prefKey, false),
            imageClipboardEnabled = p.getBoolean(SnapLinkFeature.IMAGE_CLIPBOARD.prefKey, false),
            sensorsEnabled = p.getBoolean(SnapLinkFeature.SENSORS.prefKey, false),
            gpsLocationEnabled = p.getBoolean(SnapLinkFeature.GPS_LOCATION.prefKey, false),
            androidAppLauncherEnabled = p.getBoolean(SnapLinkFeature.ANDROID_APP_LAUNCHER.prefKey, false),
            systemKeyCaptureEnabled = p.getBoolean(SnapLinkFeature.SYSTEM_KEY_CAPTURE.prefKey, false),
            floatingHudEnabled = p.getBoolean(SnapLinkFeature.FLOATING_HUD.prefKey, false)
        )
    }

    fun snapshot(): SnapLinkSettings = inMemory

    fun isEnabled(feature: SnapLinkFeature): Boolean {
        val s = inMemory
        return when (feature) {
            SnapLinkFeature.CALLS -> s.callsEnabled
            SnapLinkFeature.SMS_CONTACTS -> s.smsContactsEnabled
            SnapLinkFeature.NOTIFICATIONS_OTP -> s.notificationsOtpEnabled
            SnapLinkFeature.MEDIA_REMOTE -> s.mediaRemoteEnabled
            SnapLinkFeature.PHOTOS_CAMERA -> s.photosCameraEnabled
            SnapLinkFeature.PRINT_BRIDGE -> s.printBridgeEnabled
            SnapLinkFeature.BIOMETRIC_UNLOCK -> s.biometricUnlockEnabled
            SnapLinkFeature.IMAGE_CLIPBOARD -> s.imageClipboardEnabled
            SnapLinkFeature.SENSORS -> s.sensorsEnabled
            SnapLinkFeature.GPS_LOCATION -> s.gpsLocationEnabled
            SnapLinkFeature.ANDROID_APP_LAUNCHER -> s.androidAppLauncherEnabled
            SnapLinkFeature.SYSTEM_KEY_CAPTURE -> s.systemKeyCaptureEnabled
            SnapLinkFeature.FLOATING_HUD -> s.floatingHudEnabled
        }
    }

    fun setEnabled(feature: SnapLinkFeature, enabled: Boolean) {
        prefs?.edit()?.putBoolean(feature.prefKey, enabled)?.apply()
        val s = inMemory
        inMemory = when (feature) {
            SnapLinkFeature.CALLS -> s.copy(callsEnabled = enabled)
            SnapLinkFeature.SMS_CONTACTS -> s.copy(smsContactsEnabled = enabled)
            SnapLinkFeature.NOTIFICATIONS_OTP -> s.copy(notificationsOtpEnabled = enabled)
            SnapLinkFeature.MEDIA_REMOTE -> s.copy(mediaRemoteEnabled = enabled)
            SnapLinkFeature.PHOTOS_CAMERA -> s.copy(photosCameraEnabled = enabled)
            SnapLinkFeature.PRINT_BRIDGE -> s.copy(printBridgeEnabled = enabled)
            SnapLinkFeature.BIOMETRIC_UNLOCK -> s.copy(biometricUnlockEnabled = enabled)
            SnapLinkFeature.IMAGE_CLIPBOARD -> s.copy(imageClipboardEnabled = enabled)
            SnapLinkFeature.SENSORS -> s.copy(sensorsEnabled = enabled)
            SnapLinkFeature.GPS_LOCATION -> s.copy(gpsLocationEnabled = enabled)
            SnapLinkFeature.ANDROID_APP_LAUNCHER -> s.copy(androidAppLauncherEnabled = enabled)
            SnapLinkFeature.SYSTEM_KEY_CAPTURE -> s.copy(systemKeyCaptureEnabled = enabled)
            SnapLinkFeature.FLOATING_HUD -> s.copy(floatingHudEnabled = enabled)
        }
    }

    companion object {
        private const val PREFS_NAME = "snapvm_snaplink_prefs"
        const val CALLING_PRIVACY_HONEST_NOTE =
            "GitHub-Release Full Native SnapLink: every toggle defaults OFF (relay returns HTTP 403 when disabled), " +
                "and SMS/MMS/Call/OTP/Notification content stays strictly in volatile memory — never logged or saved to disk. " +
                "On unrooted Android, raw cellular voice-stream capture is blocked by Android; VoIP uses AAudio."

        fun create(context: Context): SnapLinkPrefs =
            SnapLinkPrefs(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))
    }
}
