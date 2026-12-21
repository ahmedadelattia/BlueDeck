package com.bluedeck.data.insights

import android.content.Context
import com.bluedeck.automation.CommandNotifications
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData

/**
 * Records HV and 12V levels from cached status reads, and warns when the 12V battery is low or the
 * high-voltage battery drains faster than normal while parked. Reads only; never asks the car for anything.
 */
object ParkedMonitor {
    private const val SAMPLE_GAP_MS = 20 * 60_000L
    private const val DAY_MS = 24 * 60 * 60_000L

    suspend fun onStatus(context: Context, vehicle: Vehicle, status: VehicleStatusData) {
        val ev = status.evStatus ?: return
        val dao = InsightsDb.get(context).parked()
        val now = status.reportedAtMillis ?: System.currentTimeMillis()
        val twelve = status.battery?.batteryLevel?.takeIf { it in 1..100 }
        val charging = ev.batteryCharge || (ev.chargingPowerKw ?: 0.0) > 0.0
        val range = ev.rangeMiles.takeIf { it > 0.0 }
        val last = dao.latest(vehicle.vin)
        if (last != null && now - last.ts < SAMPLE_GAP_MS && last.hvSoc == ev.batteryStatus && last.twelveVSoc == twelve) return
        if (last != null && now <= last.ts) return // the same report seen twice
        dao.insert(
            ParkedSampleEntity(
                vin = vehicle.vin, ts = now, hvSoc = ev.batteryStatus, twelveVSoc = twelve, rangeMi = range,
                odometer = status.totalMileage.takeIf { it > 0 }, charging = charging, ignitionOn = status.ignitionOn || status.engineStatus
            )
        )
        dao.deleteBefore(now - 400 * DAY_MS)
        if (InsightsPrefs.parkedAlertsEnabled(context)) checkAlerts(context, vehicle, twelve)
    }

    private suspend fun checkAlerts(context: Context, vehicle: Vehicle, twelve: Int?) {
        val prefs = InsightsPrefs.of(context)
        val now = System.currentTimeMillis()
        val threshold = InsightsPrefs.twelveVoltAlertPercent(context)
        if (twelve != null && twelve < threshold && now - prefs.getLong("last_12v_alert", 0L) > DAY_MS) {
            prefs.edit().putLong("last_12v_alert", now).apply()
            CommandNotifications.notifyAlert(context, "car_health", "Car health",
                "Warns about a low 12V battery or unusual battery drain while parked", 7131,
                "12V battery is low", "The 12V battery reads $twelve%. If the car won't wake, use the car's jump-start terminals or start a drive to recharge it.")
        }
        val drain = drainWhileParked(context, vehicle.vin) ?: return
        if (drain.percentPerDay > InsightsPrefs.drainAlertPercentPerDay(context) && now - prefs.getLong("last_drain_alert", 0L) > DAY_MS) {
            prefs.edit().putLong("last_drain_alert", now).apply()
            CommandNotifications.notifyAlert(context, "car_health", "Car health",
                "Warns about a low 12V battery or unusual battery drain while parked", 7132,
                "Battery draining while parked",
                "Down ${"%.1f".format(drain.droppedPercent)}% over ${drain.hours.toInt()} hours unplugged. That is more than the usual 1 to 2% a day.")
        }
    }

    data class Drain(val droppedPercent: Double, val hours: Double, val percentPerDay: Double)

    /** HV drain over the latest unbroken parked, unplugged stretch of at least 8 hours, or null. */
    suspend fun drainWhileParked(context: Context, vin: String): Drain? {
        val samples = InsightsDb.get(context).parked().since(vin, System.currentTimeMillis() - 4 * DAY_MS)
        return drainOf(samples)
    }

    fun drainOf(samples: List<ParkedSampleEntity>): Drain? {
        val run = ArrayList<ParkedSampleEntity>()
        for (s in samples.asReversed()) {
            if (s.charging || s.ignitionOn) break
            run.add(s)
        }
        if (run.size < 2) return null
        val newest = run.first(); val oldest = run.last()
        val hours = (newest.ts - oldest.ts) / 3_600_000.0
        if (hours < 8) return null
        val dropped = (oldest.hvSoc - newest.hvSoc).toDouble()
        if (dropped <= 0) return Drain(0.0, hours, 0.0)
        return Drain(dropped, hours, dropped / (hours / 24.0))
    }
}
