package com.bluedeck.data.poll

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.VehicleRepository
import com.bluedeck.widget.VehicleWidgetProvider
import com.bluedeck.widget.buildWidgetSnapshot
import com.bluedeck.widget.vehicleFromSnapshot
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Reads Hyundai's cached status (never wakes the car), keeps the widgets fresh, and records when the
 * car reported so the next check can be scheduled to match. Chains itself; stops if the session ends.
 */
@HiltWorker
class StatusPollWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: VehicleRepository,
    private val preferences: PreferencesManager
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val snapshot = preferences.widgetVehicleSnapshot.first()
        if (snapshot.vehicleVin.isBlank() || preferences.isDemoMode()) return Result.success() // nothing to poll yet

        var stop = false
        var alertInMinutes: Long? = null
        // While charging, checks come every 5 minutes, so "recent" has to be shorter than that.
        val recentMs = if (preferences.chargeState.first() == "charging") 4 * 60_000L else RECENT_MS
        val recentlyFetched = System.currentTimeMillis() - preferences.lastStatusRefresh.first() < recentMs
        if (!recentlyFetched) {
            val vehicle = vehicleFromSnapshot(snapshot)
            when (val result = repository.getVehicleStatus(
                vin = vehicle.vin,
                forceRefresh = false, // Hyundai's copy only. A live pull would wake the car.
                registrationId = vehicle.regId,
                generation = vehicle.generation,
                brandIndicator = vehicle.brandIndicator
            )) {
                is com.bluedeck.data.repository.Result.Success -> {
                    result.data.reportedAtMillis?.let { preferences.recordCarReport(it) }
                    preferences.cacheWidgetSnapshot(buildWidgetSnapshot(applicationContext, vehicle, result.data, "Tap to open app"))
                    VehicleWidgetProvider.refreshAll(applicationContext)
                    com.bluedeck.data.insights.StatusHub.onStatus(applicationContext, preferences, repository, vehicle, result.data)
                    alertInMinutes = UnlockWatch.onStatus(applicationContext, preferences, result.data)
                    ChargeWatch.onStatus(applicationContext, preferences, result.data)?.let { c ->
                        alertInMinutes = minOf(alertInMinutes ?: c, c)
                    }
                }
                is com.bluedeck.data.repository.Result.Error ->
                    if (result.message.contains("sign in", ignoreCase = true) || result.message.contains("session", ignoreCase = true)) stop = true
                else -> Unit
            }
        }
        if (!stop) {
            val newest = preferences.carReportLog.first().maxOrNull()
            val normal = PollSchedule.nextDelayMinutes(newest?.let { System.currentTimeMillis() - it })
            // If an "unlocked for 15 minutes" alert is due sooner than the usual check, check then.
            // While charging, keep the 5-minute pace even when this run skipped its read.
            if (alertInMinutes == null && preferences.chargeState.first() == "charging") alertInMinutes = ChargeWatch.CHARGING_POLL_MINUTES
            // 12V-friendly mode stretches the background pace as the day's request budget runs low.
            val factor = com.bluedeck.data.budget.RequestBudget.pollDelayFactor(applicationContext)
            val stretched = (normal * factor).toLong().coerceAtLeast(normal)
            schedule(applicationContext, minOf(stretched, alertInMinutes?.coerceAtLeast(1) ?: stretched), replace = true)
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "status_poll"
        private const val RECENT_MS = 10 * 60_000L

        /** Call at app start: queues the first check if none is queued. Does nothing if one already is. */
        fun ensureScheduled(context: Context) = schedule(context, 15, replace = false)

        /** Pull the next check forward (used when the app sees the car unlocked and off). */
        fun checkIn(context: Context, minutes: Long) = schedule(context, minutes.coerceAtLeast(1), replace = true)

        private fun schedule(context: Context, minutes: Long, replace: Boolean) {
            val request = OneTimeWorkRequestBuilder<StatusPollWorker>()
                .setInitialDelay(minutes, TimeUnit.MINUTES)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                NAME,
                if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request
            )
        }
    }
}
