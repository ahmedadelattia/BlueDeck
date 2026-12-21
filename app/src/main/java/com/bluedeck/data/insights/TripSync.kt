package com.bluedeck.data.insights

import android.content.Context
import com.bluedeck.data.budget.RequestBudget
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.repository.Result
import com.bluedeck.data.repository.VehicleRepository
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Pulls Hyundai's EV trip log (`ts/alerts/maintenance/evTripDetails`) into Room, so history grows past
 * whatever window Hyundai keeps. The US response shape is unverified, so every field is optional.
 * This is a server-side data call (it does not wake the car) but still counts against the request budget,
 * and runs at most twice a day, or when the odometer has moved (and at least an hour has passed).
 */
object TripSync {
    private val mutex = Mutex()
    private const val TWICE_A_DAY_MS = 12 * 60 * 60 * 1000L
    private const val MIN_GAP_MS = 60 * 60 * 1000L

    suspend fun maybeSync(context: Context, repository: VehicleRepository, vehicle: Vehicle, status: VehicleStatusData) {
        if (!repository.supportsTripLog() || status.evStatus == null) return
        val now = System.currentTimeMillis()
        val last = InsightsPrefs.tripsLastFetch(context)
        val odoChanged = status.totalMileage > 0 && status.totalMileage != InsightsPrefs.tripsLastOdometer(context)
        val due = now - last >= TWICE_A_DAY_MS || (odoChanged && now - last >= MIN_GAP_MS)
        if (!due) return
        val budget = RequestBudget.load(context)
        if (budget.twelveVoltFriendly && budget.level == RequestBudget.Level.EXHAUSTED) return
        sync(context, repository, vehicle, status.totalMileage)
    }

    suspend fun sync(context: Context, repository: VehicleRepository, vehicle: Vehicle, odometer: Int): Int = mutex.withLock {
        when (val r = repository.getEvTripDetails(vehicle.vin, vehicle.regId, vehicle.generation, vehicle.brandIndicator)) {
            is Result.Success -> {
                InsightsPrefs.setTripsFetched(context, System.currentTimeMillis(), odometer)
                val trips = parseTrips(vehicle.vin, r.data)
                if (trips.isEmpty()) 0 else InsightsDb.get(context).trips().insertAll(trips).count { it != -1L }
            }
            is Result.Error -> {
                // Remember the attempt so a failing endpoint is not retried every poll.
                InsightsPrefs.setTripsFetched(context, System.currentTimeMillis(), odometer)
                0
            }
        }
    }

    // ── Parsing (defensive: any field may be missing or shaped differently) ───────────────────────────

    fun parseTrips(vin: String, raw: String): List<TripEntity> {
        val root = runCatching { JsonParser.parseString(raw) }.getOrNull() ?: return emptyList()
        val array = findArray(root, "tripdetails") ?: return emptyList()
        return array.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val start = parseStart(o.get("startdate")) ?: return@mapNotNull null
            TripEntity(
                vin = vin,
                startMs = start,
                distanceMi = num(o.get("distance")),
                driveSeconds = num(o.get("mileagetime"))?.toInt(),
                durationSeconds = num(o.get("duration"))?.toInt(),
                avgSpeedMph = num(o.get("avgspeed")),
                maxSpeedMph = num(o.get("maxspeed")),
                totalWh = num(o.get("totalused")),
                drivetrainWh = num(o.get("drivetrain")),
                climateWh = num(o.get("climate")),
                accessoriesWh = num(o.get("accessories")),
                batteryCareWh = num(o.get("batterycare")),
                regenWh = num(o.get("regen")),
                odometer = num(o.get("odometer")),
                rawJson = o.toString()
            )
        }
    }

    private fun findArray(el: JsonElement, name: String, depth: Int = 0): JsonArray? {
        if (depth > 4) return null
        if (el.isJsonObject) {
            for ((k, v) in el.asJsonObject.entrySet()) {
                if (k.equals(name, ignoreCase = true) && v.isJsonArray) return v.asJsonArray
            }
            for ((_, v) in el.asJsonObject.entrySet()) findArray(v, name, depth + 1)?.let { return it }
        }
        return null
    }

    /** A plain number, a numeric string, or an object like {"value": 12.3, "unit": 1}. */
    private fun num(el: JsonElement?): Double? {
        if (el == null || el.isJsonNull) return null
        return when {
            el.isJsonPrimitive -> runCatching { el.asDouble }.getOrNull()
            el.isJsonObject -> num(el.asJsonObject.get("value"))
            else -> null
        }
    }

    private fun parseStart(el: JsonElement?): Long? {
        val text = (el as? com.google.gson.JsonPrimitive)?.asString?.trim() ?: return null
        text.toLongOrNull()?.let { return if (it < 10_000_000_000L) it * 1000 else it }
        val head = text.take(19).replace('T', ' ')
        return runCatching { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(head)?.time }.getOrNull()
    }
}
