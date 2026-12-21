package com.bluedeck.data.insights

import android.content.Context
import android.content.SharedPreferences

/**
 * Small settings and bookkeeping for the insight features (trips, charging, parked monitor, places).
 * Plain SharedPreferences so workers, receivers and widgets can read it without Hilt.
 * Nothing here is a credential. Location lives only in the Room database and the place list, on this phone.
 */
object InsightsPrefs {
    private const val FILE = "bluedeck_insights"
    fun of(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // Usable battery size for kWh estimates. Ioniq 5 (2026, 84 kWh pack) is the default.
    const val DEFAULT_USABLE_KWH = 84.0
    fun usableKwh(c: Context) = of(c).getFloat("usable_kwh", DEFAULT_USABLE_KWH.toFloat()).toDouble()
    fun setUsableKwh(c: Context, v: Double) = of(c).edit().putFloat("usable_kwh", v.toFloat()).apply()

    // ── Electricity rates ($ per kWh). 0 means "not set".
    fun homeRate(c: Context) = of(c).getFloat("rate_home", 0f).toDouble()
    fun setHomeRate(c: Context, v: Double) = of(c).edit().putFloat("rate_home", v.toFloat()).apply()
    fun touEnabled(c: Context) = of(c).getBoolean("tou_on", false)
    fun setTouEnabled(c: Context, v: Boolean) = of(c).edit().putBoolean("tou_on", v).apply()
    fun offPeakRate(c: Context) = of(c).getFloat("rate_offpeak", 0f).toDouble()
    fun setOffPeakRate(c: Context, v: Double) = of(c).edit().putFloat("rate_offpeak", v.toFloat()).apply()
    /** Off-peak window, local hours 0..23. The default 23 to 7 wraps past midnight. */
    fun offPeakStartHour(c: Context) = of(c).getInt("offpeak_start", 23)
    fun offPeakEndHour(c: Context) = of(c).getInt("offpeak_end", 7)
    fun setOffPeakHours(c: Context, start: Int, end: Int) = of(c).edit().putInt("offpeak_start", start).putInt("offpeak_end", end).apply()
    fun publicRate(c: Context) = of(c).getFloat("rate_public", 0f).toDouble()
    fun setPublicRate(c: Context, v: Double) = of(c).edit().putFloat("rate_public", v.toFloat()).apply()

    // ── Trip log bookkeeping
    fun tripsLastFetch(c: Context) = of(c).getLong("trips_last_fetch", 0L)
    fun tripsLastOdometer(c: Context) = of(c).getInt("trips_last_odo", -1)
    fun setTripsFetched(c: Context, ts: Long, odometer: Int) =
        of(c).edit().putLong("trips_last_fetch", ts).putInt("trips_last_odo", odometer).apply()

    // ── Parked monitor
    fun twelveVoltAlertPercent(c: Context) = of(c).getInt("alert_12v", 60)
    fun setTwelveVoltAlertPercent(c: Context, v: Int) = of(c).edit().putInt("alert_12v", v).apply()
    /** Alert when the high-voltage battery loses more than this many percent per day while parked and unplugged. */
    fun drainAlertPercentPerDay(c: Context) = of(c).getFloat("alert_drain", 3f).toDouble()
    fun setDrainAlertPercentPerDay(c: Context, v: Double) = of(c).edit().putFloat("alert_drain", v.toFloat()).apply()
    fun parkedAlertsEnabled(c: Context) = of(c).getBoolean("parked_alerts", true)
    fun setParkedAlertsEnabled(c: Context, v: Boolean) = of(c).edit().putBoolean("parked_alerts", v).apply()

    // ── Live charging notification
    fun liveChargeEnabled(c: Context) = of(c).getBoolean("live_charge", true)
    fun setLiveChargeEnabled(c: Context, v: Boolean) = of(c).edit().putBoolean("live_charge", v).apply()
}
