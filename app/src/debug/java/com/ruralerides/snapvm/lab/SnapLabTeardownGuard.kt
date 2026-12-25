package com.ruralerides.snapvm.lab

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.ruralerides.snapvm.core.audio.SnapAudioRuntimeHost
import com.ruralerides.snapvm.core.memory.SnapMemoryHygieneBridge
import com.ruralerides.snapvm.engine.MediaOffloadController
import com.ruralerides.snapvm.service.SnapVmSessionService
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Debug-only deterministic test teardown guard (`app/src/debug/`).
 *
 * Tracks live Activities via `ActivityLifecycleCallbacks`, exposes an `IdlingResource`-compatible
 * `isIdleNow()` / `registerIdleTransitionCallback()` contract, and deterministically dismisses
 * pending modals/WebViews (`MediaOffloadController`), stops audio (`SnapAudioRuntimeHost`),
 * cancels orphaned FGS notifications, and flushes the main looper *before* `am instrument` exits
 * so post-test teardown never races with the launcher or underlying apps.
 */
object SnapLabTeardownGuard {

    private const val TAG = "SNAPVM-TEARDOWN-GUARD"

    private val installed = AtomicBoolean(false)
    private val draining = AtomicBoolean(false)
    private val trackedActivities = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
    )

    @Volatile
    private var idleCallback: (() -> Unit)? = null

    fun isIdleNow(): Boolean = !draining.get() && MediaOffloadController.activeRequest.value == null

    fun registerIdleTransitionCallback(callback: (() -> Unit)?) {
        idleCallback = callback
    }

    fun activeActivityCount(): Int = synchronized(trackedActivities) { trackedActivities.size }

    @JvmStatic
    fun install(application: Application) {
        if (!installed.compareAndSet(false, true)) return
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                trackedActivities.add(activity)
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) {
                trackedActivities.remove(activity)
            }
        })
    }

    /**
     * Deterministically drains pending modals, WebViews, audio streams, foreground service
     * notifications, and main-thread frames before an instrumentation test or Activity finishes.
     */
    fun drainBeforeExit(context: Context, timeoutMs: Long = 2_000L): Boolean {
        val appCtx = context.applicationContext ?: context
        draining.set(true)
        return try {
            // 1. Dismiss any open hardware video modal / WebView
            runCatching { MediaOffloadController.dismiss() }

            // 2. Stop audio & abandon focus under hard timeout
            val audioStopped = runCatching {
                SnapAudioRuntimeHost.stopWithTimeout(timeoutMs.coerceAtMost(1_500L))
            }.getOrDefault(false)

            // 3. Stop session service and explicitly clear any lingering FGS notification
            runCatching { SnapVmSessionService.stop(appCtx) }
            runCatching {
                val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.cancel(SnapVmSessionService.NOTIFICATION_ID)
            }

            // 4. Flush native memory hygiene shutdown hook safely
            runCatching { SnapMemoryHygieneBridge.onSessionShutdown() }

            // 5. Barrier on main looper so queued Compose/WebView disposal callbacks complete
            if (Looper.myLooper() != Looper.getMainLooper()) {
                val latch = CountDownLatch(1)
                Handler(Looper.getMainLooper()).post { latch.countDown() }
                runCatching { latch.await(timeoutMs.coerceIn(100L, 2_000L), TimeUnit.MILLISECONDS) }
            }

            runCatching {
                Log.i(TAG, "drainBeforeExit complete (audioStopped=$audioStopped, trackedActivities=${activeActivityCount()})")
            }
            audioStopped
        } finally {
            draining.set(false)
            runCatching { idleCallback?.invoke() }
        }
    }
}
