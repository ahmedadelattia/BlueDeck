package com.bluedeck.data.insights

import android.content.Context
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import org.json.JSONObject
import java.util.Calendar

/**
 * Builds charging sessions out of the status reads the app already makes (foreground refreshes and the
 * background poll). No extra requests. Session energy is estimated from the battery percentage change times
 * the usable pack size, so it is the energy that went into the battery, not what the wall meter saw.
 */
object ChargeLogger {
    private const val ACTIVE = "active_charge"

    suspend fun onStatus(context: Context, vehicle: Vehicle, status: VehicleStatusData) {
        val ev = status.evStatus ?: return
        val prefs = InsightsPrefs.of(context)
        val now = status.reportedAtMillis ?: System.currentTimeMillis()
        val soc = ev.batteryStatus
        val kw = ev.chargingPowerKw?.takeIf { it > 0.0 }
        val charging = ev.batteryCharge || kw != null
        val active = prefs.getString(ACTIVE, null)?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?.takeIf { it.optString("vin") == vehicle.vin }

        if (charging) {
            val o = active ?: JSONObject()
                .put("vin", vehicle.vin).put("startMs", now).put("startSoc", soc).put("lastMs", now).put("lastSoc", soc)
                .put("peak", 0.0).put("kwMs", 0.0).put("sampleMs", 0L)
                .put("dc", ev.batteryPlugin == 1)
            val c = status.location?.coord?.takeIf { !(it.lat == 0.0 && it.lon == 0.0) }
            if (c != null) o.put("lat", c.lat).put("lon", c.lon)
            val dt = (now - o.optLong("lastMs", now)).coerceIn(0, 60 * 60_000L)
            if (kw != null) {
                o.put("peak", maxOf(o.optDouble("peak", 0.0), kw))
                o.put("kwMs", o.optDouble("kwMs", 0.0) + kw * dt)
                o.put("sampleMs", o.optLong("sampleMs", 0L) + dt)
            }
            if (ev.batteryPlugin == 1) o.put("dc", true)
            o.put("lastMs", now).put("lastSoc", soc)
            prefs.edit().putString(ACTIVE, o.toString()).apply()
        } else if (active != null) {
            finish(context, active)
            prefs.edit().remove(ACTIVE).apply()
        }
    }

    private suspend fun finish(context: Context, o: JSONObject) {
        val startSoc = o.getInt("startSoc")
        // The last level seen while it was charging; the car may have been driven since the final read.
        val endSoc = o.getInt("lastSoc")
        if (endSoc - startSoc < 1) return
        val startMs = o.getLong("startMs")
        val endMs = maxOf(o.getLong("lastMs"), startMs)
        val kwh = (endSoc - startSoc) / 100.0 * InsightsPrefs.usableKwh(context)
        val sampleMs = o.optLong("sampleMs", 0L)
        val lat = if (o.has("lat")) o.getDouble("lat") else null
        val lon = if (o.has("lon")) o.getDouble("lon") else null
        val home = Places.home(context)
        val isHome = home != null && lat != null && lon != null && Places.isInside(home, lat, lon)
        val price = when {
            isHome && InsightsPrefs.homeRate(context) > 0 -> homeCost(context, startMs, endMs, kwh)
            !isHome && InsightsPrefs.publicRate(context) > 0 -> kwh * InsightsPrefs.publicRate(context)
            else -> null
        }
        InsightsDb.get(context).charges().insert(
            ChargeSessionEntity(
                vin = o.getString("vin"), startMs = startMs, endMs = endMs, startSoc = startSoc, endSoc = endSoc, kwh = kwh,
                peakKw = o.optDouble("peak", 0.0).takeIf { it > 0 },
                avgKw = if (sampleMs > 0) o.optDouble("kwMs", 0.0) / sampleMs else null,
                kind = if (o.optBoolean("dc")) "DC" else "AC",
                lat = lat, lon = lon, isHome = isHome, priceUsd = price
            )
        )
    }

    /** Home cost: a flat rate, or the off-peak rate for the part of the session inside the off-peak window. */
    fun homeCost(context: Context, startMs: Long, endMs: Long, kwh: Double): Double {
        val flat = InsightsPrefs.homeRate(context)
        if (!InsightsPrefs.touEnabled(context) || endMs <= startMs) return kwh * flat
        val off = InsightsPrefs.offPeakRate(context).takeIf { it > 0 } ?: flat
        val s = InsightsPrefs.offPeakStartHour(context)
        val e = InsightsPrefs.offPeakEndHour(context)
        val slice = 5 * 60_000L
        var t = startMs
        var offMs = 0L
        val cal = Calendar.getInstance()
        while (t < endMs) {
            cal.timeInMillis = t
            val h = cal.get(Calendar.HOUR_OF_DAY)
            val isOff = if (s <= e) h in s until e else (h >= s || h < e)
            val step = minOf(slice, endMs - t)
            if (isOff) offMs += step
            t += step
        }
        val share = offMs.toDouble() / (endMs - startMs)
        return kwh * (share * off + (1 - share) * flat)
    }
}
