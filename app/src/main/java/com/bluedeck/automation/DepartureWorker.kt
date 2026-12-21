package com.bluedeck.automation

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bluedeck.data.budget.RequestBudget
import com.bluedeck.data.demo.DemoVehicleStore
import com.bluedeck.data.insights.Departure
import com.bluedeck.data.insights.Places
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.SecureCredentialsManager
import com.bluedeck.data.repository.VehicleRepository
import com.bluedeck.widget.vehicleFromSnapshot
import kotlinx.coroutines.flow.first
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Starts the climate shortly before a planned departure. Runs on WorkManager, so it can be a few minutes late
 * when the phone is dozing. Before starting it checks, from Hyundai's cached status only, that the car is at home
 * (if that option is on), is not already running its climate, and that the daily request budget allows it.
 * The start counts as one request. Either way a notification says what happened.
 */
class DepartureWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext
        val departureMs = inputData.getLong(KEY_DEPARTURE, 0L)
        try {
            run(app, departureMs)
        } finally {
            schedule(app) // always plan the next one
        }
        return Result.success()
    }

    private suspend fun run(app: Context, departureMs: Long) {
        val whenText = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(departureMs))
        fun note(title: String, text: String) {
            Departure.setLastResult(app, "$title. $text")
            CommandNotifications.notifyAlert(app, "departure", "Departure", "Tells you when the car was warmed up for your departure, or why it wasn't", 7160, title, text)
        }
        val prefs = PreferencesManager(app)
        if (prefs.isDemoMode()) return
        // A plan that fired much later than intended (phone off) would warm the car after you left.
        if (System.currentTimeMillis() > departureMs + 5 * 60_000L) { note("Warm-up skipped", "The phone was asleep past $whenText."); return }
        if (!RequestBudget.allowAutomaticWake(app)) { note("Warm-up skipped", "The daily request budget is used up or running low. See Settings, Car requests."); return }

        val repository = VehicleRepository(prefs, SecureCredentialsManager(app), DemoVehicleStore())
        val vehicle = vehicleFromSnapshot(prefs.widgetVehicleSnapshot.first())
        if (vehicle.vin.isBlank()) { note("Warm-up skipped", "Open BlueDeck and pick a vehicle."); return }

        // Cached read only (forceRefresh = false): Hyundai's copy, never the car.
        val status = (repository.getVehicleStatus(vehicle.vin, false, vehicle.regId, vehicle.generation, vehicle.brandIndicator) as? com.bluedeck.data.repository.Result.Success)?.data
        if (status != null) {
            if (status.airCtrlOn) { note("Warm-up not needed", "The climate is already on."); return }
            if (Departure.onlyAtHome(app)) {
                val home = Places.home(app)
                val c = status.location?.coord
                if (home == null) { note("Warm-up skipped", "Set your home in Places so BlueDeck knows the car is there."); return }
                if (c == null || (c.lat == 0.0 && c.lon == 0.0) || !Places.isInside(home, c.lat, c.lon)) { note("Warm-up skipped", "The car isn't at home."); return }
            }
            val soc = status.evStatus?.batteryStatus
            if (soc != null && soc < 15 && status.evStatus?.batteryPlugin == 0) { note("Warm-up skipped", "Battery is at $soc% and not plugged in."); return }
        } else if (Departure.onlyAtHome(app)) {
            note("Warm-up skipped", "Couldn't read the car's status to check it is at home."); return
        }

        val temp = prefs.defaultClimateTemp.first()
        val duration = prefs.defaultClimateDurationMinutes.first()
        when (val r = repository.startClimate(
            vin = vehicle.vin, tempF = temp, durationMinutes = duration, isEv = true,
            registrationId = vehicle.regId, generation = vehicle.generation, brandIndicator = vehicle.brandIndicator
        )) {
            is com.bluedeck.data.repository.Result.Success -> note("Warming up for $whenText", "Climate started at $temp°F for $duration minutes.")
            is com.bluedeck.data.repository.Result.Error -> note("Warm-up failed", r.message)
        }
    }

    companion object {
        private const val NAME = "departure_plan"
        private const val KEY_DEPARTURE = "departure_ms"

        /** Plans the next warm-up (or clears the plan when no rule applies). Safe to call often. */
        fun schedule(context: Context) {
            val app = context.applicationContext
            val wm = WorkManager.getInstance(app)
            val target = Departure.next(app)
            if (target == null) { wm.cancelUniqueWork(NAME); return }
            val startAt = target.departureMs - target.leadMinutes * 60_000L
            val delay = (startAt - System.currentTimeMillis()).coerceAtLeast(0)
            val req = OneTimeWorkRequestBuilder<DepartureWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(androidx.work.workDataOf(KEY_DEPARTURE to target.departureMs))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, req)
        }
    }
}
