package com.bluedeck.auto

import android.content.Context
import android.graphics.Bitmap
import androidx.car.app.CarContext
import androidx.car.app.versioning.CarAppApiLevels
import androidx.compose.ui.graphics.asAndroidBitmap
import com.bluedeck.data.insights.ChargeSessionEntity
import com.bluedeck.data.insights.InsightsDb
import com.bluedeck.data.insights.InsightsDemo
import com.bluedeck.data.insights.InsightsPrefs
import com.bluedeck.data.insights.TripEntity
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.obd.db.ObdSampleDao
import com.bluedeck.data.poll.StatusPollWorker
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.Result
import com.bluedeck.data.repository.VehicleRepository
import com.bluedeck.ui.screens.PaintPrefs
import com.bluedeck.ui.screens.ioniq5Render
import com.bluedeck.ui.screens.isIoniq5Render
import com.bluedeck.ui.screens.resolvePaint
import com.bluedeck.widget.VehicleWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** The commands the car screen can send. Each one is confirmed on a message screen first. */
internal enum class AutoCommand(val confirmTitle: String, val sentLabel: String) {
    LOCK("Lock the car?", "Lock sent"),
    UNLOCK("Unlock the car?", "Unlock sent"),
    CLIMATE_ON("Start climate?", "Climate started"),
    CLIMATE_OFF("Stop climate?", "Climate stopped")
}

/** A charge in progress, as the charge logger keeps it. */
internal class ActiveCharge(val startSoc: Int, val startMs: Long)

internal data class AutoState(
    val vehicle: Vehicle? = null,
    val status: VehicleStatusData? = null,
    /** When the app last read status for this screen. The car's own report time wins when it has one. */
    val readAt: Long = 0L,
    val distanceUnit: String = "MI",
    val tempUnit: String = "F",
    val climateTempF: String = "72",
    val climateMinutes: Int = 10,
    val trips: List<TripEntity> = emptyList(),
    val charges: List<ChargeSessionEntity> = emptyList(),
    val activeCharge: ActiveCharge? = null,
    val sohPercent: Double? = null,
    val render: Bitmap? = null,
    val error: String? = null,
    val loading: Boolean = false,
    /** Lock and climate as just commanded; Hyundai's cached copy lags by a minute or two. */
    val lockedOverride: Boolean? = null,
    val climateOverride: Boolean? = null,
    val overrideAt: Long = 0L
) {
    private val overrideLive get() = System.currentTimeMillis() - overrideAt < OVERRIDE_MS
    val locked: Boolean get() = (if (overrideLive) lockedOverride else null) ?: status?.doorsLocked ?: false
    val climateOn: Boolean get() = (if (overrideLive) climateOverride else null) ?: status?.airCtrlOn ?: false
    val statusTime: Long get() = status?.reportedAtMillis ?: readAt

    companion object { const val OVERRIDE_MS = 2 * 60_000L }
}

/**
 * Everything the Android Auto screens show, loaded once per session and shared by every tab.
 * Reads come from the cached status (free); only [load] with force = true and the commands count
 * against the request budget, and the repository does that counting.
 */
internal class AutoModel(
    val carContext: CarContext,
    private val repository: VehicleRepository,
    private val preferences: PreferencesManager,
    private val obdSamples: ObdSampleDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val listeners = LinkedHashSet<() -> Unit>()
    var state: AutoState = AutoState(loading = true)
        private set
    private var renderKey: Int? = null
    private var renderBitmap: Bitmap? = null
    private var loadSeq = 0

    fun listen(l: () -> Unit): () -> Unit {
        listeners += l
        return { listeners -= l }
    }

    fun destroy() = scope.cancel()

    private fun publish(next: AutoState) {
        state = next
        listeners.toList().forEach { it() }
    }

    /** Reads status (and the on-device history). [force] asks the car for fresh data and counts as one request. */
    fun load(force: Boolean = false) {
        val seq = ++loadSeq
        publish(state.copy(loading = state.status == null, error = null))
        scope.launch {
            val next = withContext(Dispatchers.IO) { runCatching { read(force) }.getOrElse { AutoState(error = it.message ?: it.javaClass.simpleName) } }
            if (seq == loadSeq) {
                // A refresh that fails keeps what is on screen; the toast says why.
                if (next.error != null && state.status != null) {
                    publish(state.copy(loading = false, error = null))
                    runCatching { androidx.car.app.CarToast.makeText(carContext, next.error, androidx.car.app.CarToast.LENGTH_LONG).show() }
                } else publish(next)
            }
        }
    }

    private suspend fun read(force: Boolean): AutoState {
        val app = carContext.applicationContext
        val next = readAutoState(app, repository, preferences, obdSamples, force)
        if (next.error != null) return next
        return next.copy(
            render = next.vehicle?.let { renderFor(it) },
            // Keep a command's expected result until Hyundai's copy catches up or the window ends.
            lockedOverride = state.lockedOverride, climateOverride = state.climateOverride, overrideAt = state.overrideAt
        )
    }

    /** The owner's car render in their paint, sized for a pane. Only the Ioniq 5 has one. */
    private suspend fun renderFor(vehicle: Vehicle): Bitmap? {
        if (carContext.carAppApiLevel < CarAppApiLevels.LEVEL_4) return null
        val app = carContext.applicationContext
        val key = resolvePaint(vehicle, PaintPrefs.get(app, vehicle.vin)) ?: 0
        if (renderKey == key) renderBitmap?.let { return it }
        return autoCarRender(app, vehicle, RENDER_W)?.also { renderKey = key; renderBitmap = it }
    }

    /**
     * Sends a command from the cached vehicle selection, then reads status again (cached, no wake-up).
     * Returns null on success or the message to show: Hyundai's own error text when it gave one.
     */
    suspend fun run(command: AutoCommand): String? {
        val error = sendAutoCommand(carContext.applicationContext, repository, state, command)
        if (error != null) return error
        val s = state
        publish(s.copy(
            lockedOverride = when (command) { AutoCommand.LOCK -> true; AutoCommand.UNLOCK -> false; else -> s.lockedOverride },
            climateOverride = when (command) { AutoCommand.CLIMATE_ON -> true; AutoCommand.CLIMATE_OFF -> false; else -> s.climateOverride },
            overrideAt = System.currentTimeMillis()
        ))
        load(force = false)
        return null
    }

    companion object { const val RENDER_W = 480 }
}

/**
 * Status plus the on-device history, for both Android Auto surfaces. The status read is the cached one
 * unless [force]; the repository counts forced reads against the request budget.
 */
internal suspend fun readAutoState(
    app: Context,
    repository: VehicleRepository,
    preferences: PreferencesManager,
    obdSamples: ObdSampleDao,
    force: Boolean
): AutoState {
    fun failed(message: String) = AutoState(error = message)
    val vehicles = when (val r = repository.getVehicles()) {
        is Result.Success -> r.data
        is Result.Error -> return failed(r.message)
        else -> emptyList()
    }
    val selectedVin = preferences.selectedVin.first()
    val vehicle = vehicles.firstOrNull { it.vin == selectedVin } ?: vehicles.firstOrNull()
        ?: return failed("No vehicle found. Open BlueDeck on the phone first.")
    val status = when (val r = repository.getVehicleStatus(
        vin = vehicle.vin, forceRefresh = force, registrationId = vehicle.regId,
        generation = vehicle.generation, brandIndicator = vehicle.brandIndicator
    )) {
        is Result.Success -> r.data
        is Result.Error -> return failed(r.message)
        else -> return failed("No status yet")
    }
    val demo = preferences.isDemoMode()
    val trips = if (demo) InsightsDemo.trips() else runCatching { InsightsDb.get(app).trips().all(vehicle.vin) }.getOrDefault(emptyList())
    val charges = if (demo) InsightsDemo.charges() else runCatching { InsightsDb.get(app).charges().all(vehicle.vin) }.getOrDefault(emptyList())
    val soh = if (demo) InsightsDemo.soh().lastOrNull()?.soh
    else runCatching { obdSamples.sohSeries().lastOrNull()?.soh }.getOrNull()
    val active = if (demo) null else runCatching {
        JSONObject(InsightsPrefs.of(app).getString("active_charge", null) ?: return@runCatching null)
            .takeIf { it.optString("vin") == vehicle.vin }
            ?.let { ActiveCharge(it.getInt("startSoc"), it.getLong("startMs")) }
    }.getOrNull()
    return AutoState(
        vehicle = vehicle, status = status, readAt = System.currentTimeMillis(),
        distanceUnit = preferences.distanceUnit.first(), tempUnit = preferences.temperatureUnit.first(),
        climateTempF = preferences.defaultClimateTemp.first(), climateMinutes = preferences.defaultClimateDurationMinutes.first(),
        trips = trips, charges = charges, activeCharge = active, sohPercent = soh
    )
}

/** The owner's car in their paint, [width] pixels wide. Only the Ioniq 5 has one. */
internal suspend fun autoCarRender(app: Context, vehicle: Vehicle, width: Int): Bitmap? {
    if (!isIoniq5Render(vehicle)) return null
    val paint = resolvePaint(vehicle, PaintPrefs.get(app, vehicle.vin))
    return runCatching {
        val full = ioniq5Render(app, paint).asAndroidBitmap()
        Bitmap.createScaledBitmap(full, width, (width * full.height.toFloat() / full.width).toInt(), true)
    }.getOrNull()
}

/** Sends one confirmed command. Returns null on success, else the message to show. */
internal suspend fun sendAutoCommand(app: Context, repository: VehicleRepository, state: AutoState, command: AutoCommand): String? {
    val vehicle = state.vehicle ?: return "Open BlueDeck on the phone first."
    val result = withTimeoutOrNull(25_000L) {
        withContext(Dispatchers.IO) {
            when (command) {
                AutoCommand.LOCK -> repository.lockDoors(vehicle.vin, vehicle.regId, vehicle.generation, vehicle.brandIndicator)
                AutoCommand.UNLOCK -> repository.unlockDoors(vehicle.vin, vehicle.regId, vehicle.generation, vehicle.brandIndicator)
                AutoCommand.CLIMATE_ON -> repository.startClimate(
                    vin = vehicle.vin, tempF = state.climateTempF, durationMinutes = state.climateMinutes,
                    isEv = true, registrationId = vehicle.regId, generation = vehicle.generation, brandIndicator = vehicle.brandIndicator
                )
                AutoCommand.CLIMATE_OFF -> repository.stopClimate(vehicle.vin, true, vehicle.regId, vehicle.generation, vehicle.brandIndicator)
            }
        }
    }
    return when (result) {
        is Result.Success -> {
            // Hyundai's copy catches up in a minute or two; the poll reads it then (cached read, no wake-up).
            StatusPollWorker.checkIn(app, 1)
            VehicleWidgetProvider.refreshAll(app)
            null
        }
        is Result.Error -> result.message
        null -> "The car didn't answer in time"
    }
}
