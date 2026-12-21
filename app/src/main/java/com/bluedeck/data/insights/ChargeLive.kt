package com.bluedeck.data.insights

import android.content.Context
import com.bluedeck.data.models.VehicleStatusData
import org.json.JSONObject

/** The charging details the charging widget needs, kept from the last status read. Local only. */
data class ChargeLiveState(val soc: Int, val limit: Int, val kw: Double?, val minutesLeft: Int?, val charging: Boolean, val plugged: Boolean, val at: Long)

object ChargeLive {
    private const val KEY = "charge_live"

    fun record(context: Context, status: VehicleStatusData) {
        val ev = status.evStatus ?: return
        val limit = ((if (ev.batteryPlugin == 1) ev.dcChargeTarget else ev.acChargeTarget) ?: ev.acChargeTarget ?: ev.dcChargeTarget)?.takeIf { it >= ev.batteryStatus } ?: 100
        val t = ev.remainChargeTime.firstOrNull()?.time?.takeIf { it.value > 0 }
        val minutes = t?.let { if (it.unit == 1) it.value else it.value * 60 }
        val charging = ev.batteryCharge || (ev.chargingPowerKw ?: 0.0) > 0.0
        val o = JSONObject().put("soc", ev.batteryStatus).put("limit", limit).put("charging", charging).put("plugged", ev.batteryPlugin != 0)
            .put("at", status.reportedAtMillis ?: System.currentTimeMillis())
        ev.chargingPowerKw?.takeIf { it > 0 }?.let { o.put("kw", it) }
        if (charging) minutes?.let { o.put("min", it) }
        InsightsPrefs.of(context).edit().putString(KEY, o.toString()).apply()
    }

    fun read(context: Context): ChargeLiveState? = runCatching {
        val o = JSONObject(InsightsPrefs.of(context).getString(KEY, null) ?: return null)
        ChargeLiveState(o.getInt("soc"), o.getInt("limit"), if (o.has("kw")) o.getDouble("kw") else null, if (o.has("min")) o.getInt("min") else null,
            o.getBoolean("charging"), o.getBoolean("plugged"), o.getLong("at"))
    }.getOrNull()
}
