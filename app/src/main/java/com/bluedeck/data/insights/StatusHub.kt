package com.bluedeck.data.insights

import android.content.Context
import com.bluedeck.automation.LiveChargeNotification
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.VehicleRepository

/**
 * One place that fans each cached status read out to the insight features: charge log, parked monitor,
 * place alerts, trip log, live charging notification. Called wherever the app already reads status, so none
 * of these add a request of their own (the trip log is the one exception and is budgeted separately).
 * A failure in one feature never affects the others or the caller.
 */
object StatusHub {
    suspend fun onStatus(context: Context, preferences: PreferencesManager, repository: VehicleRepository, vehicle: Vehicle, status: VehicleStatusData) {
        val app = context.applicationContext
        runCatching { ChargeLive.record(app, status) }
        runCatching { com.bluedeck.widget.glance.GlanceWidgets.updateAll(app) }
        runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.bluedeck.wear.WearBridge.publish(app, status, vehicle.displayName) } }
        if (preferences.isDemoMode()) return
        runCatching { ChargeLogger.onStatus(app, vehicle, status) }
        runCatching { ParkedMonitor.onStatus(app, vehicle, status) }
        runCatching { PlaceWatch.onStatus(app, vehicle, status) }
        runCatching { LiveChargeNotification.update(app, status) }
        runCatching { TripSync.maybeSync(app, repository, vehicle, status) }
        runCatching { com.bluedeck.tiles.ChargeTileService.requestRefresh(app) }
        runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { AbrpSender.send(app, status) } }
    }
}
