package com.bluedeck.automation

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import android.content.pm.ServiceInfo
import android.os.Build
import com.bluedeck.R
import android.util.Log
import com.bluedeck.data.models.CommandHistoryEntry
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.Result as ApiResult
import com.bluedeck.data.repository.SecureCredentialsManager
import com.bluedeck.data.repository.VehicleRepository
import com.bluedeck.widget.VehicleWidgetProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull


/**
 * Sends the walk-away lock. Runs as expedited work so Android keeps the process alive for the whole network call
 * (a broadcast receiver only gets seconds), and waits for a connection instead of failing when the phone has none yet.
 */
class WalkAwayLockWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext
        val queuedAt = inputData.getLong(KEY_QUEUED_AT, 0L)
        val test = inputData.getBoolean(KEY_TEST, false)
        WalkAwayStatus.action(app, if (test) "Test started" else "Lock job started")
        try {
            if (queuedAt > 0L && System.currentTimeMillis() - queuedAt > STALE_MS) {
                WalkAwayStatus.error(app, "Lock skipped: waited too long for a connection")
                return Result.success()
            }
            // Give the phone a moment to settle, then only lock if the car really is gone.
            // One channel can linger a while after the other drops, so look more than once before giving up.
            val address = PreferencesManager(app).walkAwayBluetoothAddress.first()
            var connected = false
            for (wait in if (test) longArrayOf() else SETTLE_WAITS_MS) {
                delay(wait)
                connected = !address.isNullOrBlank() && CarLinkCheck.isConnected(app, address) == true
                if (!connected) break
            }
            if (connected) {
                WalkAwayStatus.action(app, "Skipped: the car was still connected after 40 seconds")
                return Result.success()
            }
            executeLock(app, test)
        } finally {
            WalkAwayLockScheduler.markNotPending()
        }
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        WalkAwayNotifications.ensureChannels(applicationContext)
        val n = NotificationCompat.Builder(applicationContext, WalkAwayNotifications.MONITOR_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Locking the car")
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(NOTIFICATION_ID, n)
    }

    suspend fun executeLock(context: Context, test: Boolean = false) {
        val preferencesManager = PreferencesManager(context)
        var accepted: Accepted? = null
        if (!test && !preferencesManager.walkAwayLockEnabled.first()) {
            Log.i(TAG, "Walk-away lock disabled; skipping")
            WalkAwayStatus.action(context, "Skipped: walk-away lock is off")
            return
        }

        val deviceName = preferencesManager.walkAwayBluetoothName.first() ?: "vehicle"
        WalkAwayStatus.action(context, "Sending the lock command…")
        preferencesManager.setWidgetMessage("Walk-away locking…")
        VehicleWidgetProvider.refreshAll(context)

        val result = withTimeoutOrNull(30_000L) {
            val repository = VehicleRepository(
                preferencesManager,
                SecureCredentialsManager(context),
                com.bluedeck.data.demo.DemoVehicleStore()
            )
            val vehicle = selectedVehicle(repository, preferencesManager)
                ?: return@withTimeoutOrNull ApiResult.Error(
                    "Open BlueDeck and select a vehicle first"
                )

            when (
                val command = repository.lockDoors(
                    vin = vehicle.vin,
                    registrationId = vehicle.regId,
                    generation = vehicle.generation,
                    brandIndicator = vehicle.brandIndicator
                )
            ) {
                is ApiResult.Success -> {
                    accepted = repository.lastCommandTransactionId?.let { Accepted(repository, vehicle, it) }
                    if (accepted == null) WalkAwayStatus.action(context, "Hyundai gave no receipt, so the car's result can't be checked")
                    preferencesManager.addCommandHistoryEntry(
                        CommandHistoryEntry(
                            timestampMillis = System.currentTimeMillis(),
                            title = "Walk-away lock",
                            detail = acceptedByBrand(vehicle),
                            successful = true,
                            vehicleName = vehicle.nickname.ifBlank { deviceName }
                        )
                    )
                    preferencesManager.setWidgetMessage("Locked after walk-away")
                    VehicleWidgetProvider.refreshAll(context)
                    WalkAwayNotifications.notifyEvent(
                        context,
                        "Walk-away lock sent",
                        "Lock command accepted for ${vehicle.nickname.ifBlank { deviceName }}."
                    )
                    Log.i(TAG, "Walk-away lock succeeded")
                    WalkAwayStatus.action(context, "Lock sent and accepted")
                    command
                }
                is ApiResult.Error -> {
                    preferencesManager.addCommandHistoryEntry(
                        CommandHistoryEntry(
                            timestampMillis = System.currentTimeMillis(),
                            title = "Walk-away lock",
                            detail = command.message,
                            successful = false,
                            vehicleName = vehicle.nickname.ifBlank { deviceName }
                        )
                    )
                    preferencesManager.setWidgetMessage(command.message.take(42))
                    VehicleWidgetProvider.refreshAll(context)
                    WalkAwayNotifications.notifyEvent(
                        context,
                        "Walk-away lock failed",
                        command.message
                    )
                    Log.w(TAG, "Walk-away lock failed: ${command.message}")
                    WalkAwayStatus.error(context, "Lock failed: ${command.message}")
                    command
                }
            }
        } ?: ApiResult.Error("Walk-away lock timed out")

        accepted?.let { confirm(context, it) }

        if (result is ApiResult.Error && result.message == "Walk-away lock timed out") {
            preferencesManager.addCommandHistoryEntry(
                CommandHistoryEntry(
                    timestampMillis = System.currentTimeMillis(),
                    title = "Walk-away lock",
                    detail = result.message,
                    successful = false,
                    vehicleName = deviceName
                )
            )
            preferencesManager.setWidgetMessage(result.message.take(42))
            VehicleWidgetProvider.refreshAll(context)
            WalkAwayNotifications.notifyEvent(context, "Walk-away lock failed", result.message)
            Log.w(TAG, result.message)
            WalkAwayStatus.error(context, result.message)
        }
    }

    private class Accepted(val repository: VehicleRepository, val vehicle: Vehicle, val transactionId: String)

    /** Accepted is not the same as done: ask Hyundai what the car did with it. Reading this doesn't wake the car. */
    private suspend fun confirm(context: Context, sent: Accepted) {
        repeat(6) {
            delay(10_000L)
            val v = sent.vehicle
            when (runCatching {
                sent.repository.checkCommandStatus(v.vin, v.regId, v.generation, v.brandIndicator, sent.transactionId)
            }.getOrNull()) {
                VehicleRepository.CommandProgress.SUCCESS -> {
                    WalkAwayStatus.action(context, "The car confirmed it locked")
                    return
                }
                VehicleRepository.CommandProgress.FAILED -> {
                    WalkAwayStatus.error(context, "Hyundai accepted the lock but the car did not carry it out")
                    WalkAwayNotifications.notifyEvent(context, "Car did not lock", "Hyundai accepted the request but the car didn't carry it out.")
                    return
                }
                else -> Unit
            }
        }
        WalkAwayStatus.action(context, "No answer from the car after 60 seconds")
    }

    private suspend fun selectedVehicle(
        repository: VehicleRepository,
        preferencesManager: PreferencesManager
    ): Vehicle? {
        val selectedVin = preferencesManager.selectedVin.first().orEmpty()
        val snapshot = preferencesManager.widgetVehicleSnapshot.first()

        val vehicles = when (val vehiclesResult = repository.getVehicles()) {
            is ApiResult.Success -> vehiclesResult.data
            else -> emptyList()
        }
        if (vehicles.isNotEmpty()) {
            return vehicles.find { it.vin == selectedVin }
                ?: vehicles.find { it.vin == snapshot.vehicleVin }
                ?: vehicles.firstOrNull()
        }

        val cachedVin = snapshot.vehicleVin.ifBlank { selectedVin }
        if (cachedVin.isBlank()) return null

        val cachedRegistrationId = snapshot.registrationId.ifBlank { snapshot.vehicleId }
        return Vehicle(
            vin = cachedVin,
            vehicleIdentifier = snapshot.vehicleId,
            enrollmentId = snapshot.vehicleId,
            regId = cachedRegistrationId,
            generation = snapshot.generation.ifBlank { "3" },
            nickname = snapshot.vehicleName.takeIf { it.isNotBlank() && it != "BlueDeck" }.orEmpty(),
            brandIndicator = snapshot.brandIndicator.ifBlank { "H" },
            modelCode = snapshot.modelCode
        )
    }

    private fun acceptedByBrand(vehicle: Vehicle): String = when (vehicle.brandIndicator.trim().uppercase()) {
        "K" -> "Accepted by Kia"
        "G" -> "Accepted by Genesis"
        else -> "Accepted by Hyundai"
    }

    companion object {
        private const val TAG = "WalkAwayLock"
        private const val UNIQUE = "walk_away_lock"
        private const val KEY_QUEUED_AT = "queued_at"
        private const val KEY_TEST = "test"
        private const val NOTIFICATION_ID = 7104
        private const val STALE_MS = 10 * 60_000L
        private val SETTLE_WAITS_MS = longArrayOf(8_000L, 12_000L, 20_000L)

        /** [test] sends the lock straight away, without the Bluetooth trigger or the "is the car gone" check. */
        fun enqueue(context: Context, test: Boolean = false) {
            val app = context.applicationContext
            val request = OneTimeWorkRequestBuilder<WalkAwayLockWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(KEY_QUEUED_AT to System.currentTimeMillis(), KEY_TEST to test))
                .build()
            try {
                WorkManager.getInstance(app).enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.REPLACE, request)
                WalkAwayStatus.action(app, "Queued: checking the car is gone, then locking")
            } catch (e: Exception) {
                Log.w(TAG, "Could not queue the lock", e)
                WalkAwayStatus.error(app, "Could not queue the lock: ${e.javaClass.simpleName}")
                WalkAwayLockScheduler.markNotPending()
            }
        }

        fun cancel(context: Context) {
            runCatching { WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE) }
        }
    }
}
