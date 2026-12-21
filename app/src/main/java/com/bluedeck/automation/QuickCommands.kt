package com.bluedeck.automation

import android.content.Context
import com.bluedeck.data.demo.DemoVehicleStore
import com.bluedeck.data.poll.StatusPollWorker
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.Result
import com.bluedeck.data.repository.SecureCredentialsManager
import com.bluedeck.data.repository.VehicleRepository
import com.bluedeck.widget.VehicleWidgetProvider
import com.bluedeck.widget.vehicleFromSnapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The few commands that tiles and shortcuts can send. Lock and climate-off are safe; unlock and climate-on are gated by [AuthGate]. */
object QuickCommands {
    const val LOCK = "lock"
    const val UNLOCK = "unlock"
    const val CLIMATE_ON = "climate_on"
    const val CLIMATE_OFF = "climate_off"
    const val EXTRA_ACTION = "com.bluedeck.extra.QUICK_ACTION"

    fun needsAuth(action: String) = action == UNLOCK || action == CLIMATE_ON

    fun title(action: String) = when (action) {
        LOCK -> "Lock the car"; UNLOCK -> "Unlock the car"; CLIMATE_ON -> "Start climate"; CLIMATE_OFF -> "Stop climate"; else -> "BlueDeck"
    }

    /** Sends the command from the cached vehicle selection. Returns a short message for a toast. */
    suspend fun run(context: Context, action: String): String {
        val app = context.applicationContext
        val prefs = PreferencesManager(app)
        val repository = VehicleRepository(prefs, SecureCredentialsManager(app), DemoVehicleStore())
        val vehicle = vehicleFromSnapshot(prefs.widgetVehicleSnapshot.first())
        if (vehicle.vin.isBlank()) return "Open BlueDeck and pick a vehicle first"
        val result = withTimeoutOrNull(25_000L) {
            when (action) {
                LOCK -> repository.lockDoors(vehicle.vin, vehicle.regId, vehicle.generation, vehicle.brandIndicator)
                UNLOCK -> repository.unlockDoors(vehicle.vin, vehicle.regId, vehicle.generation, vehicle.brandIndicator)
                CLIMATE_ON -> repository.startClimate(
                    vin = vehicle.vin, tempF = prefs.defaultClimateTemp.first(), durationMinutes = prefs.defaultClimateDurationMinutes.first(),
                    isEv = true, registrationId = vehicle.regId, generation = vehicle.generation, brandIndicator = vehicle.brandIndicator
                )
                CLIMATE_OFF -> repository.stopClimate(vehicle.vin, true, vehicle.regId, vehicle.generation, vehicle.brandIndicator)
                else -> Result.Error("Unknown action")
            }
        }
        return when (result) {
            is Result.Success -> {
                // Hyundai's copy catches up in a minute or two; read it then (cached read, no wake-up).
                StatusPollWorker.checkIn(app, 1)
                VehicleWidgetProvider.refreshAll(app)
                when (action) { LOCK -> "Lock sent"; UNLOCK -> "Unlock sent"; CLIMATE_ON -> "Climate started"; else -> "Climate stopped" }
            }
            is Result.Error -> result.message
            null -> "The car didn't answer in time"
        }
    }
}
