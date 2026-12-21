package com.bluedeck.automation

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.bluedeck.MainActivity
import com.bluedeck.R
import com.bluedeck.data.demo.DemoVehicleStore
import com.bluedeck.data.insights.InsightsPrefs
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.Result
import com.bluedeck.data.repository.SecureCredentialsManager
import com.bluedeck.data.repository.VehicleRepository
import com.bluedeck.widget.vehicleFromSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * An ongoing notification while the car charges: progress to the charge limit, power, time to target and a
 * Stop charging action. It is refreshed whenever a status read arrives (every 5 minutes while charging), so it
 * is as fresh as Hyundai's copy. It never asks the car for anything.
 *
 * On Android 16 (API 36) this is the place for Notification.ProgressStyle, which gets a live-update chip.
 * compileSdk is 35 and the 36 platform is not installed here, so for now it is a standard ongoing progress
 * notification that asks to be promoted through the documented extra.
 * TODO(api36): when compileSdk moves to 36, build with Notification.ProgressStyle (setStyledByProgress,
 * ProgressStyle.Segment for the 80% limit) and setShortCriticalText("64%").
 */
internal object LiveChargeNotification {
    private const val CHANNEL = "live_charging"
    private const val ID = 7150
    const val ACTION_STOP = "com.bluedeck.action.STOP_CHARGING_FROM_NOTIFICATION"

    fun update(context: Context, status: VehicleStatusData) {
        val ev = status.evStatus ?: return
        val charging = ev.batteryCharge || (ev.chargingPowerKw ?: 0.0) > 0.0
        if (!charging || !InsightsPrefs.liveChargeEnabled(context)) { cancel(context); return }
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return

        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Live charging", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows charging progress while the car is plugged in and charging"
                setShowBadge(false)
            })
        }
        val soc = ev.batteryStatus.coerceIn(0, 100)
        val limit = ((if (ev.batteryPlugin == 1) ev.dcChargeTarget else ev.acChargeTarget) ?: ev.acChargeTarget ?: ev.dcChargeTarget)
            ?.takeIf { it >= soc } ?: 100
        val left = ev.remainChargeTime.firstOrNull()?.time?.takeIf { it.value > 0 }?.let {
            if (it.unit == 1) minutesLabel(it.value) else "${it.value} h"
        }
        val kw = ev.chargingPowerKw?.takeIf { it > 0 }?.let { String.format(java.util.Locale.US, "%.1f kW", it) }
        val text = listOfNotNull(kw, left?.let { "$it to $limit%" }).joinToString(" · ").ifBlank { "Charging to $limit%" }

        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getBroadcast(context, 1,
            Intent(context, ChargeActionReceiver::class.java).setAction(ACTION_STOP).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Charging, $soc% of $limit%")
            .setContentText(text)
            .setProgress(limit, soc, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(open)
            .addAction(0, "Stop charging", stop)
            .addExtras(android.os.Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(ID, n) }
    }

    fun cancel(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(ID) }
    }

    private fun minutesLabel(m: Int) = if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}

/** Handles the Stop charging button. Not exported: only this app's own PendingIntent can reach it. */
class ChargeActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != LiveChargeNotification.ACTION_STOP) return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = PreferencesManager(app)
                val repository = VehicleRepository(prefs, SecureCredentialsManager(app), DemoVehicleStore())
                val vehicle = vehicleFromSnapshot(prefs.widgetVehicleSnapshot.first())
                val result = withTimeoutOrNull(25_000L) {
                    repository.stopCharging(vehicle.vin, vehicle.regId, vehicle.generation, vehicle.brandIndicator, vehicle.vehicleIdentifier)
                }
                when (result) {
                    is Result.Success -> CommandNotifications.notifyResult(app, "Stop charging sent", "The car will confirm shortly. This notification updates on the next check.")
                    is Result.Error -> CommandNotifications.notifyResult(app, "Couldn't stop charging", result.message)
                    null -> CommandNotifications.notifyResult(app, "Stop charging timed out", "Open BlueDeck to check the car.")
                }
            } finally {
                pending.finish()
            }
        }
    }
}
