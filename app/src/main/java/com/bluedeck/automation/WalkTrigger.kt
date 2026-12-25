package com.bluedeck.automation

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/**
 * Decides that the owner has walked away from the car: so many steps since its Bluetooth dropped or, if they
 * allowed it, that far by location. Nothing about where they are is stored or logged, only how far they moved.
 */
object WalkTrigger {
    val CHOICES = listOf(10, 20, 40, 80)
    const val METERS_PER_STEP = 0.75f
    private const val STEPS = "trigger_steps"
    private const val USE_LOCATION = "trigger_location"
    private const val BASE = "step_base"
    private const val MAX_ACCURACY_M = 25f

    fun steps(c: Context) = WalkAwayStatus.prefs(c).getInt(STEPS, 20)
    fun setSteps(c: Context, n: Int) = WalkAwayStatus.prefs(c).edit().putInt(STEPS, n).apply()
    fun useLocation(c: Context) = WalkAwayStatus.prefs(c).getBoolean(USE_LOCATION, false)
    fun setUseLocation(c: Context, on: Boolean) = WalkAwayStatus.prefs(c).edit().putBoolean(USE_LOCATION, on).apply()

    /** Forget the last walk's starting count. Call when the car's link drops. */
    fun reset(c: Context) = WalkAwayStatus.prefs(c).edit().remove(BASE).apply()

    private fun granted(c: Context, permission: String) = c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun counter(c: Context): Sensor? =
        c.getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)

    fun hasStepSensor(c: Context) = counter(c) != null
    fun stepsAllowed(c: Context) = Build.VERSION.SDK_INT < 29 || granted(c, Manifest.permission.ACTIVITY_RECOGNITION)

    /** The phone is in a pocket when this matters, so "only while using the app" is not enough. */
    fun locationAllowed(c: Context) = granted(c, Manifest.permission.ACCESS_FINE_LOCATION) &&
        (Build.VERSION.SDK_INT < 29 || granted(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    private fun canCount(c: Context) = hasStepSensor(c) && stepsAllowed(c)
    private fun canLocate(c: Context) = useLocation(c) && locationAllowed(c)

    /** False when neither can be measured; the lock then falls back to its timer. */
    fun available(c: Context) = canCount(c) || canLocate(c)

    /** Waits until the owner has gone far enough and says how it knows, or null after [timeoutMs]. */
    suspend fun await(c: Context, timeoutMs: Long): String? {
        val target = steps(c)
        val done = CompletableDeferred<String>()
        val stops = mutableListOf<() -> Unit>()
        try {
            if (canCount(c)) runCatching { countSteps(c, target, done) }.onSuccess { stops += it }
                .onFailure { WalkAwayStatus.error(c, "Step counter failed: ${it.javaClass.simpleName}") }
            if (canLocate(c)) runCatching { followLocation(c, target * METERS_PER_STEP, done) }.onSuccess { stops += it }
                .onFailure { WalkAwayStatus.error(c, "Location failed: ${it.javaClass.simpleName}") }
            return withTimeoutOrNull(timeoutMs) { done.await() }
        } finally {
            stops.forEach { stop -> runCatching { stop() }.onFailure { Log.w("WalkAwayLock", "Could not stop a sensor", it) } }
        }
    }

    /** The counter runs from boot, so the starting value is written down and survives the app being killed. */
    private fun countSteps(c: Context, target: Int, done: CompletableDeferred<String>): () -> Unit {
        val sensors = c.getSystemService(SensorManager::class.java)
        val prefs = WalkAwayStatus.prefs(c)
        var base = prefs.getFloat(BASE, -1f)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val total = event.values[0]
                if (base < 0f || total < base) {
                    base = total
                    prefs.edit().putFloat(BASE, total).apply()
                }
                val walked = (total - base).toInt()
                if (walked >= target) done.complete("walked $walked steps")
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val ok = sensors.registerListener(listener, counter(c), SensorManager.SENSOR_DELAY_NORMAL, 0, android.os.Handler(Looper.getMainLooper()))
        if (!ok) WalkAwayStatus.error(c, "Android refused the step counter")
        return { sensors.unregisterListener(listener) }
    }

    @SuppressLint("MissingPermission") // canLocate() checked it
    private fun followLocation(c: Context, meters: Float, done: CompletableDeferred<String>): () -> Unit {
        val manager = c.getSystemService(LocationManager::class.java)
        var start: Location? = null
        val listener = object : LocationListener {
            override fun onLocationChanged(here: Location) {
                if (!here.hasAccuracy() || here.accuracy > MAX_ACCURACY_M) return
                val from = start ?: run { start = here; return }
                // Only count what the error of both fixes can't explain.
                val sure = from.distanceTo(here) - maxOf(from.accuracy, here.accuracy)
                if (sure >= meters) done.complete("moved about ${from.distanceTo(here).roundToInt()} m")
            }
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
            @Deprecated("Called by old Android versions")
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) = Unit
        }
        val provider = if (Build.VERSION.SDK_INT >= 31 && manager.hasProvider(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER
        else LocationManager.GPS_PROVIDER
        manager.requestLocationUpdates(provider, 3_000L, 0f, listener, Looper.getMainLooper())
        return { manager.removeUpdates(listener) }
    }
}
