package com.bluedeck.wear

import android.content.Context
import android.content.Intent
import android.app.PendingIntent
import com.bluedeck.MainActivity
import com.bluedeck.R
import com.bluedeck.automation.CommandNotifications
import com.bluedeck.automation.QuickCommands
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.tiles.QuickActionActivity
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Paths shared with the watch app (module :wear). Keep in sync with wear/.../Paths.kt. */
object WearPaths {
    const val STATUS = "/bluedeck/status"
    const val CMD_LOCK = "/bluedeck/cmd/lock"
    const val CMD_CLIMATE_ON = "/bluedeck/cmd/climate_on"
    const val CMD_CLIMATE_OFF = "/bluedeck/cmd/climate_off"
}

/**
 * Pushes the cached status to the watch through the Wearable Data Layer. Only battery, range, lock and climate
 * state go over; the watch never sees tokens, the PIN or the VIN, and it never talks to Hyundai itself.
 */
object WearBridge {
    fun publish(context: Context, status: VehicleStatusData, vehicleName: String) {
        val app = context.applicationContext
        runCatching {
            val ev = status.evStatus
            val req = PutDataMapRequest.create(WearPaths.STATUS).apply {
                dataMap.putString("name", vehicleName)
                dataMap.putInt("soc", ev?.batteryStatus ?: -1)
                dataMap.putInt("range", ev?.rangeMiles?.toInt() ?: -1)
                dataMap.putBoolean("locked", status.doorsLocked)
                dataMap.putBoolean("climate", status.airCtrlOn)
                dataMap.putBoolean("charging", ev != null && (ev.batteryCharge || (ev.chargingPowerKw ?: 0.0) > 0.0))
                dataMap.putBoolean("plugged", ev != null && ev.batteryPlugin != 0)
                dataMap.putLong("at", status.reportedAtMillis ?: System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            Tasks.await(Wearable.getDataClient(app).putDataItem(req))
        }
    }
}

/**
 * Receives lock and climate commands from the watch. Lock and climate-off run directly. Climate start does not:
 * a watch can't prove who is holding the phone, so it posts a notification whose tap asks for the phone's
 * biometric or screen lock first. Bound by Google Play services, which only delivers messages from this app's own watch.
 */
class WearCommandService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        val app = applicationContext
        when (event.path) {
            WearPaths.CMD_LOCK -> run(QuickCommands.LOCK)
            WearPaths.CMD_CLIMATE_OFF -> run(QuickCommands.CLIMATE_OFF)
            WearPaths.CMD_CLIMATE_ON -> {
                val intent = Intent(app, QuickActionActivity::class.java).setAction("wear_climate_on").putExtra(QuickCommands.EXTRA_ACTION, QuickCommands.CLIMATE_ON)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val tap = PendingIntent.getActivity(app, 71, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                CommandNotifications.notifyAlert(app, "car_alerts", "Car alerts", "Warns you when the car has been left unlocked", 7170,
                    "Start climate?", "Your watch asked to start the climate. Tap to confirm with your fingerprint or screen lock.", tap)
            }
        }
    }

    private fun run(action: String) {
        val app = applicationContext
        CoroutineScope(Dispatchers.IO).launch { QuickCommands.run(app, action) }
    }
}
