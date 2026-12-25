package com.bluedeck.automation

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.PowerManager
import android.util.Log
import com.bluedeck.data.models.CommandHistoryEntry
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.Result as ApiResult
import com.bluedeck.data.repository.SecureCredentialsManager
import com.bluedeck.data.repository.VehicleRepository
import com.bluedeck.widget.VehicleWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Locks the car after the owner walks away. Runs here and now, in this process, under a wake lock and next to
 * [WalkAwayBluetoothMonitorService]. It used to be handed to WorkManager, which on the owner's phone accepted the
 * job and never ran it. When the lock is due is also written down, with an alarm behind it, so a process that is
 * killed in between picks it up again.
 */
object WalkAwayLockRunner {
    private const val TAG = "WalkAwayLock"
    private const val REQUEST_CODE = 7101
    private const val DUE = "due_at"
    /** True when the pending lock waits for walking rather than for its time. */
    private const val BY_WALK = "due_by_walk"
    private const val WALK_WAIT_MS = 20 * 60_000L
    private const val MIN_WAIT_MS = 8_000L
    /** Past this the owner may be back or have locked it; a late lock would only surprise them. */
    private const val GIVE_UP_MS = 10 * 60_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    private fun dueAt(context: Context) = WalkAwayStatus.prefs(context).getLong(DUE, 0L)
    private fun setDue(context: Context, at: Long) = WalkAwayStatus.prefs(context).edit().putLong(DUE, at).apply()

    /** A lock is waiting to be sent. */
    fun isPending(context: Context) = dueAt(context) > 0L

    private fun byWalk(context: Context) = WalkAwayStatus.prefs(context).getBoolean(BY_WALK, false)

    /**
     * The car's link dropped: lock once the owner has walked off, or after [delaySeconds] if this phone can't
     * tell. A second report of the same drop is ignored.
     */
    fun departed(context: Context, delaySeconds: Int) {
        val app = context.applicationContext
        synchronized(this) {
            if (isPending(app) && job?.isActive == true) return
            val walk = WalkTrigger.available(app)
            WalkAwayStatus.prefs(app).edit().putBoolean(BY_WALK, walk).apply()
            if (walk) {
                WalkTrigger.reset(app)
                WalkAwayStatus.disconnect(app, "Car Bluetooth dropped; locking after ${WalkTrigger.steps(app)} steps")
                launchLocked(app, System.currentTimeMillis())
                return
            }
            val wait = maxOf(delaySeconds.coerceIn(0, 600) * 1000L, MIN_WAIT_MS)
            WalkAwayStatus.disconnect(app, "Car Bluetooth dropped; can't count steps, so locking in ${wait / 1000}s")
            launchLocked(app, System.currentTimeMillis() + wait)
        }
    }

    /** Picks up a lock that was due when the process died. */
    fun resumeIfDue(context: Context, why: String) {
        val app = context.applicationContext
        synchronized(this) {
            val due = dueAt(app)
            if (due <= 0L) return
            if (job?.isActive == true) {
                setAlarm(app, System.currentTimeMillis() + 2 * 60_000L)
                return
            }
            if (System.currentTimeMillis() - due > (if (byWalk(app)) WALK_WAIT_MS else GIVE_UP_MS)) {
                setDue(app, 0L)
                WalkAwayStatus.error(app, "Lock skipped: too late to be sure you just left")
                return
            }
            WalkAwayStatus.action(app, "Picking up the waiting lock ($why)")
            launchLocked(app, due)
        }
    }

    private fun launchLocked(app: Context, due: Long) {
        setDue(app, due)
        setAlarm(app, maxOf(due, System.currentTimeMillis()) + 30_000L)
        WalkAwayBluetoothMonitorService.start(app)
        job?.cancel()
        job = scope.launch { awake(app) { waitThenLock(app, due) } }
    }

    /** Sends a real lock straight away, without the Bluetooth trigger or the "is the car gone" check. */
    fun test(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            clear(app)
            job?.cancel()
            WalkAwayStatus.action(app, "Test started")
            job = scope.launch { awake(app) { send(app, System.currentTimeMillis() + 60_000L) } }
        }
    }

    fun cancel(context: Context) {
        val app = context.applicationContext
        synchronized(this) {
            // Once the command is out there is nothing to cancel; leave the job reading back the result.
            if (isPending(app)) job?.cancel()
            clear(app)
        }
    }

    private fun clear(app: Context) {
        setDue(app, 0L)
        app.getSystemService(AlarmManager::class.java)?.cancel(alarm(app))
    }

    private suspend fun waitThenLock(app: Context, due: Long) {
        delay((due - System.currentTimeMillis()).coerceAtLeast(0L))
        val prefs = PreferencesManager(app)
        if (!prefs.walkAwayLockEnabled.first()) {
            clear(app)
            WalkAwayStatus.action(app, "Skipped: walk-away lock is off")
            return
        }
        if (byWalk(app)) {
            val how = WalkTrigger.await(app, (due + WALK_WAIT_MS - System.currentTimeMillis()).coerceAtLeast(1_000L))
            if (how == null) {
                clear(app)
                WalkAwayStatus.action(app, "Not locked: you didn't walk away within 20 minutes")
                WalkAwayNotifications.notifyEvent(app, "Car not locked", "You stayed near the car for 20 minutes, so BlueDeck stopped waiting to lock it.")
                return
            }
            WalkAwayStatus.action(app, "You left: $how")
        }
        // One channel can linger a while after the other drops, so look more than once before giving up.
        val address = prefs.walkAwayBluetoothAddress.first()
        var tries = 0
        while (!address.isNullOrBlank() && CarLinkCheck.isConnected(app, address) == true) {
            if (++tries > 3) {
                clear(app)
                WalkAwayStatus.action(app, "Skipped: the car is still connected to the phone")
                return
            }
            delay(10_000L)
        }
        send(app, System.currentTimeMillis() + GIVE_UP_MS)
    }

    /** Sends the lock, waiting for signal and retrying connection problems until [deadline]. */
    private suspend fun send(app: Context, deadline: Long) {
        val prefs = PreferencesManager(app)
        val deviceName = prefs.walkAwayBluetoothName.first() ?: "vehicle"
        val repository = VehicleRepository(prefs, SecureCredentialsManager(app), com.bluedeck.data.demo.DemoVehicleStore())
        var vehicle: Vehicle? = null
        var outcome: ApiResult<Unit>
        while (true) {
            if (!waitForSignal(app, deadline)) {
                outcome = ApiResult.Error("No phone signal for 10 minutes")
                break
            }
            WalkAwayStatus.action(app, "Sending the lock command")
            outcome = withTimeoutOrNull(30_000L) {
                val v = selectedVehicle(repository, prefs)
                    ?: return@withTimeoutOrNull ApiResult.Error("Open BlueDeck and select a vehicle first")
                vehicle = v
                repository.lockDoors(v.vin, v.regId, v.generation, v.brandIndicator)
            } ?: ApiResult.Error("Hyundai didn't answer in 30 seconds")
            val message = (outcome as? ApiResult.Error)?.message ?: break
            if (!isConnectionProblem(message) || System.currentTimeMillis() + 20_000L > deadline) break
            WalkAwayStatus.error(app, "$message; trying again")
            delay(15_000L)
        }
        clear(app)

        val name = vehicle?.nickname?.ifBlank { null } ?: deviceName
        val failure = (outcome as? ApiResult.Error)?.message
        prefs.addCommandHistoryEntry(
            CommandHistoryEntry(
                timestampMillis = System.currentTimeMillis(), title = "Walk-away lock",
                detail = failure ?: vehicle?.let { acceptedByBrand(it) } ?: "Accepted",
                successful = failure == null, vehicleName = name
            )
        )
        prefs.setWidgetMessage(failure?.take(42) ?: "Locked after walk-away")
        VehicleWidgetProvider.refreshAll(app)
        if (failure != null) {
            WalkAwayStatus.error(app, "Lock failed: $failure")
            WalkAwayNotifications.notifyEvent(app, "Walk-away lock failed", failure)
            return
        }
        WalkAwayStatus.action(app, "Hyundai accepted the lock")
        WalkAwayNotifications.notifyEvent(app, "Walk-away lock sent", "Lock command accepted for $name.")
        val receipt = repository.lastCommandTransactionId
        val v = vehicle
        if (receipt == null || v == null) {
            WalkAwayStatus.action(app, "Hyundai gave no receipt, so the car's result can't be checked")
            return
        }
        confirm(app, repository, v, receipt)
    }

    /** Accepted is not the same as done: ask Hyundai what the car did with it. Reading this doesn't wake the car. */
    private suspend fun confirm(app: Context, repository: VehicleRepository, v: Vehicle, receipt: String) {
        repeat(6) {
            delay(10_000L)
            when (repository.checkCommandStatus(v.vin, v.regId, v.generation, v.brandIndicator, receipt)) {
                VehicleRepository.CommandProgress.SUCCESS -> {
                    WalkAwayStatus.action(app, "The car confirmed it locked")
                    return
                }
                VehicleRepository.CommandProgress.FAILED -> {
                    WalkAwayStatus.error(app, "Hyundai accepted the lock but the car did not carry it out")
                    WalkAwayNotifications.notifyEvent(app, "Car did not lock", "Hyundai accepted the request but the car didn't carry it out.")
                    return
                }
                else -> Unit
            }
        }
        WalkAwayStatus.action(app, "No answer from the car after 60 seconds")
    }

    private suspend fun waitForSignal(app: Context, deadline: Long): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return true
        var said = false
        while (cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true) {
            if (System.currentTimeMillis() > deadline) return false
            if (!said) { WalkAwayStatus.action(app, "Waiting for phone signal"); said = true }
            delay(3_000L)
        }
        return true
    }

    private fun isConnectionProblem(message: String) =
        listOf("resolve host", "failed to connect", "timeout", "timed out", "didn't answer", "connection", "network", "ssl")
            .any { message.contains(it, ignoreCase = true) }

    /** Keeps the processor on for the wait and the request; without it a pocketed phone sleeps through both. */
    private suspend fun awake(app: Context, block: suspend () -> Unit) {
        val lock = app.getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bluedeck:walkaway")?.apply { setReferenceCounted(false) }
        try {
            lock?.acquire(32 * 60_000L)
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Walk-away lock failed", e)
            clear(app)
            WalkAwayStatus.error(app, "Lock failed: ${e.javaClass.simpleName} ${e.message.orEmpty()}")
        } finally {
            if (lock?.isHeld == true) lock.release()
        }
    }

    /** Only a backstop for a killed process, so it doesn't need to be exact. */
    private fun setAlarm(app: Context, at: Long) {
        runCatching {
            app.getSystemService(AlarmManager::class.java)?.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarm(app))
        }
    }

    private fun alarm(app: Context): PendingIntent = PendingIntent.getBroadcast(
        app, REQUEST_CODE, Intent(app, WalkAwayLockAlarmReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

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
}
