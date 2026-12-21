package com.bluedeck.data.insights

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.UUID

/** "I leave at 7:40 on weekdays": start the climate [leadMinutes] earlier. */
data class DepartureRule(
    val id: String = UUID.randomUUID().toString(),
    val hour: Int = 7,
    val minute: Int = 40,
    /** Bit 0 = Monday ... bit 6 = Sunday. */
    val days: Int = 0b0011111,
    val leadMinutes: Int = 15,
    val enabled: Boolean = true
) {
    fun runsOn(calendarDayOfWeek: Int): Boolean {
        val bit = (calendarDayOfWeek + 5) % 7 // Calendar.MONDAY (2) -> 0 ... Calendar.SUNDAY (1) -> 6
        return days and (1 shl bit) != 0
    }
}

/** What the next planned warm-up is, and why. */
data class DepartureTarget(val departureMs: Long, val leadMinutes: Int, val fromCalendar: Boolean, val eventTitle: String? = null)

object Departure {
    private const val KEY = "departure_rules"

    fun rules(context: Context): List<DepartureRule> = runCatching {
        val arr = JSONArray(InsightsPrefs.of(context).getString(KEY, "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            DepartureRule(o.getString("id"), o.getInt("h"), o.getInt("m"), o.getInt("d"), o.optInt("l", 15), o.optBoolean("e", true))
        }
    }.getOrDefault(emptyList())

    fun saveRules(context: Context, rules: List<DepartureRule>) {
        val arr = JSONArray()
        rules.forEach { arr.put(JSONObject().put("id", it.id).put("h", it.hour).put("m", it.minute).put("d", it.days).put("l", it.leadMinutes).put("e", it.enabled)) }
        InsightsPrefs.of(context).edit().putString(KEY, arr.toString()).apply()
    }

    // ── Options
    fun onlyAtHome(c: Context) = InsightsPrefs.of(c).getBoolean("dep_home_only", true)
    fun setOnlyAtHome(c: Context, v: Boolean) = InsightsPrefs.of(c).edit().putBoolean("dep_home_only", v).apply()
    fun useCalendar(c: Context) = InsightsPrefs.of(c).getBoolean("dep_calendar", false) && hasCalendarPermission(c)
    fun setUseCalendar(c: Context, v: Boolean) = InsightsPrefs.of(c).edit().putBoolean("dep_calendar", v).apply()
    /** Minutes between leaving and the event's start, used for calendar-based departures. */
    fun travelMinutes(c: Context) = InsightsPrefs.of(c).getInt("dep_travel", 30)
    fun setTravelMinutes(c: Context, v: Int) = InsightsPrefs.of(c).edit().putInt("dep_travel", v).apply()
    fun lastResult(c: Context): String = InsightsPrefs.of(c).getString("dep_last_result", "") ?: ""
    fun setLastResult(c: Context, text: String) = InsightsPrefs.of(c).edit().putString("dep_last_result", text).apply()

    fun hasCalendarPermission(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    /**
     * The next warm-up after [after]: the earliest of each enabled rule's next time, with the calendar overriding
     * the rule on a day that has an event with a location (when that option is on and permission was granted).
     */
    fun next(context: Context, after: Long = System.currentTimeMillis()): DepartureTarget? {
        val rules = rules(context).filter { it.enabled }
        if (rules.isEmpty()) return null
        var best: DepartureTarget? = null
        val cal = Calendar.getInstance()
        for (dayOffset in 0..7) {
            cal.timeInMillis = after
            cal.add(Calendar.DAY_OF_YEAR, dayOffset)
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            val todays = rules.filter { it.runsOn(dow) }
            if (todays.isEmpty()) continue
            val dayStart = (cal.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
            val candidates = todays.map { r ->
                val departure = dayStart + (r.hour * 60L + r.minute) * 60_000L
                DepartureTarget(departure, r.leadMinutes, false)
            }.toMutableList()
            if (useCalendar(context)) {
                firstLocatedEvent(context, dayStart, dayStart + 24 * 3_600_000L)?.let { (start, title) ->
                    val lead = todays.first().leadMinutes
                    val dep = start - travelMinutes(context) * 60_000L
                    // The event replaces the fixed times for that day.
                    candidates.clear(); candidates.add(DepartureTarget(dep, lead, true, title))
                }
            }
            val upcoming = candidates.filter { it.departureMs - it.leadMinutes * 60_000L > after }.minByOrNull { it.departureMs }
            if (upcoming != null) { best = upcoming; break }
        }
        return best
    }

    /** Start time and title of the first event that day with a non-empty location. Reads the calendar; sends nothing anywhere. */
    private fun firstLocatedEvent(context: Context, from: Long, to: Long): Pair<Long, String>? {
        if (!hasCalendarPermission(context)) return null
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            android.content.ContentUris.appendId(it, from); android.content.ContentUris.appendId(it, to)
        }.build()
        return runCatching {
            context.contentResolver.query(
                uri, arrayOf(CalendarContract.Instances.BEGIN, CalendarContract.Instances.TITLE, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.ALL_DAY),
                null, null, "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val loc = c.getString(2)
                    if (!loc.isNullOrBlank() && c.getInt(3) == 0) return@runCatching c.getLong(0) to (c.getString(1) ?: "Event")
                }
                null
            }
        }.getOrNull()
    }
}
