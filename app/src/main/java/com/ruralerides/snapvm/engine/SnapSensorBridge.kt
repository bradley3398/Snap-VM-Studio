package com.ruralerides.snapvm.engine

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.LocationManager

/**
 * Opt-in ambient light (lux), accelerometer, and foreground-only location reader.
 * Strictly respects SnapLinkPrefs toggles and returns null when disabled.
 */
class SnapSensorBridge(
    private val context: Context,
    private val prefs: SnapLinkPrefs
) : SensorEventListener {

    data class SensorSnapshot(
        val lux: Float = -1f,
        val accelX: Float = 0f,
        val accelY: Float = 0f,
        val accelZ: Float = 0f,
        val hasLightSensor: Boolean = false
    )

    data class LocationSnapshot(
        val latitude: Double,
        val longitude: Double,
        val accuracyM: Float,
        val timestampMs: Long
    )

    @Volatile
    private var snapshot = SensorSnapshot()
    private var registered = false

    fun startIfAllowed() {
        if (!prefs.isEnabled(SnapLinkFeature.SENSORS) || registered) return
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val light = sm.getDefaultSensor(Sensor.TYPE_LIGHT)
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (light != null) sm.registerListener(this, light, SensorManager.SENSOR_DELAY_NORMAL)
        if (accel != null) sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_NORMAL)
        snapshot = snapshot.copy(hasLightSensor = light != null)
        registered = true
    }

    fun stop() {
        if (!registered) return
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        runCatching { sm.unregisterListener(this) }
        registered = false
    }

    fun readSensors(): Pair<Int, SensorSnapshot?> {
        if (!prefs.isEnabled(SnapLinkFeature.SENSORS)) return 403 to null
        return 200 to snapshot
    }

    @Suppress("MissingPermission")
    fun readForegroundLocation(): Pair<Int, LocationSnapshot?> {
        if (!prefs.isEnabled(SnapLinkFeature.GPS_LOCATION)) return 403 to null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return 503 to null
        return runCatching {
            val loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            if (loc == null) 404 to null
            else 200 to LocationSnapshot(loc.latitude, loc.longitude, loc.accuracy, loc.time)
        }.getOrElse { 403 to null }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_LIGHT -> {
                snapshot = snapshot.copy(lux = event.values.getOrElse(0) { -1f })
            }
            Sensor.TYPE_ACCELEROMETER -> {
                snapshot = snapshot.copy(
                    accelX = event.values.getOrElse(0) { 0f },
                    accelY = event.values.getOrElse(1) { 0f },
                    accelZ = event.values.getOrElse(2) { 0f }
                )
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
