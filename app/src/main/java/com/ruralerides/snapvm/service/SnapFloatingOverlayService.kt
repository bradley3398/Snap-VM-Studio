package com.ruralerides.snapvm.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.ruralerides.snapvm.MainActivity
import com.ruralerides.snapvm.R
import com.ruralerides.snapvm.engine.SnapGuestRelayServer
import com.ruralerides.snapvm.engine.SnapLinkFeature
import com.ruralerides.snapvm.engine.SnapLinkPrefs
import java.util.Locale

/**
 * Opt-in draggable always-on-top Floating Mini-HUD & Quick Macro overlay.
 *
 * Strictly gated on Settings.canDrawOverlays(context) AND SnapLinkFeature.FLOATING_HUD
 * (defaults to FALSE). Cleanly tears itself down on stop or dismiss.
 */
class SnapFloatingOverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var rootView: LinearLayout? = null
    private var statusText: TextView? = null
    private var expandedPanel: LinearLayout? = null
    private var isExpanded = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val refreshRunnable = object : Runnable {
        override fun run() {
            updateHudText()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val enabled = runCatching {
            SnapLinkPrefs.create(applicationContext).isEnabled(SnapLinkFeature.FLOATING_HUD)
        }.getOrDefault(false)
        if (!enabled || !canDrawOverlays(applicationContext)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundSafely()
        if (rootView == null) {
            attachOverlay()
        }
        mainHandler.removeCallbacks(refreshRunnable)
        mainHandler.post(refreshRunnable)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(refreshRunnable)
        detachOverlay()
        super.onDestroy()
    }

    private fun startForegroundSafely() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "SnapVM Floating Mini-HUD",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, SnapFloatingOverlayService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notif = builder
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("SnapVM Mini-HUD active")
            .setContentText("Tap to return to VM or stop overlay.")
            .setContentIntent(pi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dismiss", stopPi)
            .setOngoing(true)
            .build()
        runCatching { startForeground(NOTIF_ID, notif) }
    }

    private fun attachOverlay() {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        windowManager = wm
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(96)
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.argb(228, 16, 22, 34))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.argb(180, 56, 189, 248))
            }
        }

        val pillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val label = TextView(this).apply {
            text = "SnapVM | -- Hz | --°C"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 0, dp(8), 0)
        }
        statusText = label
        val expandBtn = makeMiniButton("▾") {
            isExpanded = !isExpanded
            expandedPanel?.visibility = if (isExpanded) View.VISIBLE else View.GONE
            (it as? Button)?.text = if (isExpanded) "▴" else "▾"
        }
        val closeBtn = makeMiniButton("✕") { stopSelf() }

        pillRow.addView(label)
        pillRow.addView(expandBtn)
        pillRow.addView(closeBtn)
        container.addView(pillRow)

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        panel.addView(makeMiniButton("VM") {
            runCatching {
                startActivity(Intent(this@SnapFloatingOverlayService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                })
            }
        })
        panel.addView(makeMiniButton("Snap") {
            onQuickAction?.invoke("snapshot")
        })
        panel.addView(makeMiniButton("Mute") {
            onQuickAction?.invoke("mute_toggle")
        })
        panel.addView(makeMiniButton("Alt+Tab") {
            onQuickAction?.invoke("macro_alt_tab")
        })
        panel.addView(makeMiniButton("CAD") {
            onQuickAction?.invoke("macro_cad")
        })
        expandedPanel = panel
        container.addView(panel)

        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        label.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (event.rawX - touchX).toInt()
                    params.y = startY + (event.rawY - touchY).toInt()
                    runCatching { wm.updateViewLayout(container, params) }
                    true
                }
                else -> false
            }
        }

        rootView = container
        runCatching { wm.addView(container, params) }
    }

    private fun detachOverlay() {
        val v = rootView ?: return
        rootView = null
        runCatching { windowManager?.removeView(v) }
    }

    private fun updateHudText() {
        val hz = SnapGuestRelayServer.liveTargetHz
        val hzText = if (hz == 0) "Unlocked" else "${hz}Hz"
        val temp = String.format(Locale.US, "%.0f°C", SnapGuestRelayServer.liveSocTempC)
        val vm = activeVmLabel.ifBlank { "VM" }.take(14)
        statusText?.text = "$vm • $hzText • $temp"
    }

    private fun makeMiniButton(label: String, onClick: (View) -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            minimumWidth = 0
            minimumHeight = dp(32)
            background = GradientDrawable().apply {
                setColor(Color.argb(190, 30, 41, 59))
                cornerRadius = dp(8).toFloat()
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(32)
            ).apply {
                marginEnd = dp(4)
            }
            layoutParams = lp
            setOnClickListener(onClick)
        }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    companion object {
        private const val CHANNEL_ID = "snapvm_floating_hud"
        private const val NOTIF_ID = 7908
        const val ACTION_START = "com.ruralerides.snapvm.ACTION_FLOATING_HUD_START"
        const val ACTION_STOP = "com.ruralerides.snapvm.ACTION_FLOATING_HUD_STOP"

        @Volatile
        var activeVmLabel: String = ""

        @Volatile
        var onQuickAction: ((String) -> Unit)? = null

        fun canDrawOverlays(context: Context): Boolean =
            runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false)

        fun buildOverlayPermissionIntent(packageName: String): Intent =
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                val uri = runCatching { Uri.fromParts("package", packageName, null) }.getOrNull()
                if (uri != null) data = uri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        fun start(context: Context): Boolean {
            if (!canDrawOverlays(context)) return false
            val intent = Intent(context, SnapFloatingOverlayService::class.java).setAction(ACTION_START)
            return runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
                true
            }.getOrDefault(false)
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, SnapFloatingOverlayService::class.java))
            }
        }
    }
}
