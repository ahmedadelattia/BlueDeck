package com.bluedeck.data.insights

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A named circle on the map: home, work or any custom spot. Stored on this phone only. */
data class Place(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val lat: Double,
    val lon: Double,
    val radiusM: Int = 150,
    /** "home", "work" or "custom". */
    val kind: String = "custom"
)

object Places {
    private const val KEY = "places_json"

    fun list(context: Context): List<Place> = runCatching {
        val arr = JSONArray(InsightsPrefs.of(context).getString(KEY, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Place(o.getString("id"), o.getString("name"), o.getDouble("lat"), o.getDouble("lon"), o.optInt("r", 150), o.optString("kind", "custom"))
        }
    }.getOrDefault(emptyList())

    fun save(context: Context, places: List<Place>) {
        val arr = JSONArray()
        places.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("lat", it.lat).put("lon", it.lon).put("r", it.radiusM).put("kind", it.kind))
        }
        InsightsPrefs.of(context).edit().putString(KEY, arr.toString()).apply()
    }

    /** Adds a place; a second "home" or "work" replaces the first. */
    fun upsert(context: Context, place: Place) {
        val rest = list(context).filter { it.id != place.id && !(place.kind != "custom" && it.kind == place.kind) }
        save(context, rest + place)
    }

    fun remove(context: Context, id: String) = save(context, list(context).filter { it.id != id })

    fun home(context: Context): Place? = list(context).firstOrNull { it.kind == "home" }

    fun isInside(place: Place, lat: Double, lon: Double) = distanceM(place.lat, place.lon, lat, lon) <= place.radiusM

    /** Great-circle distance in metres. */
    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }

    // Movement watch: armed by the owner when leaving the car somewhere. Fires once, then disarms.
    fun moveWatchArmed(c: Context) = InsightsPrefs.of(c).getBoolean("move_armed", false)
    fun armMoveWatch(c: Context, lat: Double, lon: Double) =
        InsightsPrefs.of(c).edit().putBoolean("move_armed", true).putFloat("move_lat", lat.toFloat()).putFloat("move_lon", lon.toFloat()).apply()
    fun disarmMoveWatch(c: Context) = InsightsPrefs.of(c).edit().putBoolean("move_armed", false).apply()
    fun moveAnchor(c: Context): Pair<Double, Double> =
        InsightsPrefs.of(c).let { it.getFloat("move_lat", 0f).toDouble() to it.getFloat("move_lon", 0f).toDouble() }

    fun alertsEnabled(c: Context) = InsightsPrefs.of(c).getBoolean("place_alerts", true)
    fun setAlertsEnabled(c: Context, v: Boolean) = InsightsPrefs.of(c).edit().putBoolean("place_alerts", v).apply()

    /** Clears every stored position and place event. The place circles themselves are kept. */
    suspend fun purgeHistory(context: Context) {
        val dao = InsightsDb.get(context).places()
        dao.clearPoints(); dao.clearEvents()
        InsightsPrefs.of(context).edit().remove("place_inside").apply()
    }
}
