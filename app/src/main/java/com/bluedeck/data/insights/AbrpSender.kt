package com.bluedeck.data.insights

import android.content.Context
import com.bluedeck.data.models.VehicleStatusData
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Optional, off by default: pushes the car's cached state to A Better Routeplanner with the owner's own token.
 * It sends battery level, charging state, odometer, range and position, and nothing else, only while switched on.
 *
 * Unverified: the endpoint and field names follow the public Iternio telemetry docs as seen in community examples
 * (https://api.iternio.com/1/tlm/send with api_key, token and a tlm JSON). Iternio issues the api_key on request,
 * so the owner has to supply one. Not tested against the live service. BlueDeck reads status every 5 to 60 minutes,
 * far slower than the 10 s ABRP prefers, so this suits "start the route with the right charge", not live driving.
 */
object AbrpSender {
    private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()

    fun enabled(c: Context) = InsightsPrefs.of(c).getBoolean("abrp_on", false)
    fun setEnabled(c: Context, v: Boolean) = InsightsPrefs.of(c).edit().putBoolean("abrp_on", v).apply()
    fun token(c: Context) = InsightsPrefs.of(c).getString("abrp_token", "").orEmpty()
    fun apiKey(c: Context) = InsightsPrefs.of(c).getString("abrp_key", "").orEmpty()
    fun setCredentials(c: Context, apiKey: String, token: String) =
        InsightsPrefs.of(c).edit().putString("abrp_key", apiKey.trim()).putString("abrp_token", token.trim()).apply()
    fun lastResult(c: Context) = InsightsPrefs.of(c).getString("abrp_last", "").orEmpty()

    /** Blocking network call; run it off the main thread. */
    fun send(context: Context, status: VehicleStatusData) {
        if (!enabled(context) || token(context).isBlank() || apiKey(context).isBlank()) return
        val ev = status.evStatus ?: return
        val kw = ev.chargingPowerKw ?: 0.0
        val charging = ev.batteryCharge || kw > 0
        val tlm = JSONObject()
            .put("utc", (status.reportedAtMillis ?: System.currentTimeMillis()) / 1000)
            .put("soc", ev.batteryStatus)
            .put("power", if (charging) -kw else 0.0) // ABRP: negative while charging
            .put("is_charging", if (charging) 1 else 0)
            .put("is_dcfc", if (charging && ev.batteryPlugin == 1) 1 else 0)
            .put("is_parked", if (status.ignitionOn) 0 else 1)
        if (status.totalMileage > 0) tlm.put("odometer", status.totalMileage * 1.609344)
        ev.rangeKm.takeIf { it > 0 }?.let { tlm.put("est_battery_range", it) }
        status.location?.coord?.takeIf { !(it.lat == 0.0 && it.lon == 0.0) }?.let { tlm.put("lat", it.lat).put("lon", it.lon) }
        val url = "https://api.iternio.com/1/tlm/send".toHttpUrl().newBuilder()
            .addQueryParameter("api_key", apiKey(context))
            .addQueryParameter("token", token(context))
            .addQueryParameter("tlm", tlm.toString())
            .build()
        val result = runCatching { client.newCall(Request.Builder().url(url).build()).execute().use { "HTTP ${it.code}" } }
            .getOrElse { "Failed: ${it.javaClass.simpleName}" }
        InsightsPrefs.of(context).edit().putString("abrp_last", "$result at ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date())}").apply()
    }
}
