package com.bluedeck.data.poll

import android.content.Context
import com.bluedeck.automation.CommandNotifications
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.repository.PreferencesManager
import kotlinx.coroutines.flow.first

/**
 * Compares each status with the last one and posts a charging alert on a change:
 * started, reached the limit, stopped early (or unplugged) below the limit, plugged in but idle.
 * Only reads Hyundai's copy of the status; never wakes the car.
 */
object ChargeWatch {
    /** How often to read Hyundai's copy while the car is charging. */
    const val CHARGING_POLL_MINUTES = 5L

    /** Returns minutes until the next check should run, or null when the normal schedule is fine. */
    suspend fun onStatus(context: Context, preferences: PreferencesManager, status: VehicleStatusData): Long? {
        if (preferences.isDemoMode()) return null
        val ev = status.evStatus ?: return null
        val plugged = ev.batteryPlugin != 0
        val charging = ev.batteryCharge || (ev.chargingPowerKw ?: 0.0) > 0.0
        val state = when { charging -> "charging"; plugged -> "plugged"; else -> "none" }
        // Note the limit while charging, so a later "unplugged before the limit" alert uses the right one.
        if (charging) {
            (if (ev.batteryPlugin == 1) ev.dcChargeTarget else ev.acChargeTarget)?.let { rememberLimit(context, it) }
        }
        val previous = preferences.swapChargeState(state)
        if (previous != null && previous != state) {
            val soc = ev.batteryStatus
            val limitNow = (if (ev.batteryPlugin == 1) ev.dcChargeTarget else ev.acChargeTarget) ?: ev.acChargeTarget ?: ev.dcChargeTarget
            // After unplugging, the plug type reads 0 and would pick the AC target even if it was a DC session:
            // use the limit that was in force while it charged.
            val limit = if (previous == "charging" && !plugged) rememberedLimit(context) ?: limitNow else limitNow
            when {
                state == "charging" && preferences.chargeAlertStart.first() -> {
                    val left = ev.remainChargeTime.firstOrNull()?.time?.takeIf { it.value > 0 }
                        ?.let { if (it.unit == 1) minutesLabel(it.value) else "${it.value} h" }
                    val text = listOfNotNull(
                        limit?.let { "$soc% now, charging to $it%." } ?: "$soc% now.",
                        left?.let { "About $it left." }
                    ).joinToString(" ")
                    CommandNotifications.notifyCharging(context, "Charging started", text)
                }
                previous == "charging" && preferences.chargeAlertDone.first() -> {
                    val reached = limit == null || soc >= limit - 1
                    when {
                        reached -> CommandNotifications.notifyCharging(context, "Charged to $soc%",
                            if (plugged) "Charging is done. The car is still plugged in." else "Charging is done.")
                        plugged -> CommandNotifications.notifyCharging(context, "Charging stopped at $soc%",
                            "The car is still plugged in but stopped below its $limit% limit. Check the charger.")
                        else -> CommandNotifications.notifyCharging(context, "Unplugged at $soc%",
                            "The car was unplugged before reaching its $limit% limit.")
                    }
                }
                state == "plugged" && previous == "none" && preferences.chargeAlertIdle.first() ->
                    CommandNotifications.notifyCharging(context, "Plugged in, not charging",
                        "Battery at ${ev.batteryStatus}%. Likely waiting for scheduled charging.")
            }
        }
        return if (charging) CHARGING_POLL_MINUTES else null
    }

    private fun limitPrefs(context: Context) = context.applicationContext.getSharedPreferences("bluedeck_chargewatch", Context.MODE_PRIVATE)
    private fun rememberLimit(context: Context, limit: Int) = limitPrefs(context).edit().putInt("limit", limit).apply()
    private fun rememberedLimit(context: Context): Int? = limitPrefs(context).getInt("limit", -1).takeIf { it > 0 }

    private fun minutesLabel(m: Int) = if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}
