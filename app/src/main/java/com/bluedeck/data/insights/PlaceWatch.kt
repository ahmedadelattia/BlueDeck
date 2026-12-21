package com.bluedeck.data.insights

import android.content.Context
import com.bluedeck.automation.CommandNotifications
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import org.json.JSONObject

/**
 * Compares the car's cached position between polls: geofence enter and leave alerts, and an opt-in
 * "moved while you were away" alert. History stays on this phone and can be purged from the Places screen.
 */
object PlaceWatch {
    private const val MOVE_THRESHOLD_M = 150.0
    private const val POINT_MIN_M = 60.0

    suspend fun onStatus(context: Context, vehicle: Vehicle, status: VehicleStatusData) {
        val coord = status.location?.coord ?: return
        if (coord.lat == 0.0 && coord.lon == 0.0) return
        val now = status.reportedAtMillis ?: System.currentTimeMillis()
        val dao = InsightsDb.get(context).places()

        val last = dao.lastPoint()
        if (last == null || Places.distanceM(last.lat, last.lon, coord.lat, coord.lon) > POINT_MIN_M) {
            dao.insertPoint(LocationPointEntity(ts = now, lat = coord.lat, lon = coord.lon))
            dao.trimPoints(now - 90L * 24 * 3_600_000)
        }

        val prefs = InsightsPrefs.of(context)
        val inside = runCatching { JSONObject(prefs.getString("place_inside", "{}") ?: "{}") }.getOrDefault(JSONObject())
        val alerts = Places.alertsEnabled(context)
        for (p in Places.list(context)) {
            val isIn = Places.isInside(p, coord.lat, coord.lon)
            val was = if (inside.has(p.id)) inside.getBoolean(p.id) else null
            if (was != null && was != isIn) {
                val type = if (isIn) "arrived" else "left"
                dao.insertEvent(PlaceEventEntity(ts = now, type = type, placeName = p.name, lat = coord.lat, lon = coord.lon))
                if (alerts) {
                    CommandNotifications.notifyAlert(context, "place_alerts", "Places",
                        "Tells you when the car arrives at or leaves a place you saved", 7140 + (p.id.hashCode() and 0xff),
                        if (isIn) "Car arrived at ${p.name}" else "Car left ${p.name}",
                        if (isIn) "${vehicle.displayName} is now at ${p.name}." else "${vehicle.displayName} has left ${p.name}.")
                }
            }
            inside.put(p.id, isIn)
        }
        prefs.edit().putString("place_inside", inside.toString()).apply()

        if (Places.moveWatchArmed(context)) {
            val (alat, alon) = Places.moveAnchor(context)
            if (Places.distanceM(alat, alon, coord.lat, coord.lon) > MOVE_THRESHOLD_M) {
                Places.disarmMoveWatch(context)
                dao.insertEvent(PlaceEventEntity(ts = now, type = "moved", placeName = "Moved while you were away", lat = coord.lat, lon = coord.lon))
                CommandNotifications.notifyAlert(context, "place_alerts", "Places",
                    "Tells you when the car arrives at or leaves a place you saved", 7139,
                    "Car moved", "${vehicle.displayName} is more than ${MOVE_THRESHOLD_M.toInt()} m from where you left it. Open Places to see where.")
            }
        }
    }
}
