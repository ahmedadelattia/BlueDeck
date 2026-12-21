package com.bluedeck.data.budget

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Counts the requests that wake the car or ask it for live data (forced refresh, find my car, surround
 * capture, remote commands). Cached status reads are free and are not counted. The count resets each local day.
 *
 * The budget is a soft limit: commands the user starts always go through. What it drives is the
 * "12V-friendly" mode, which slows background work and holds back automatic wake-ups as the budget runs low.
 */
object RequestBudget {
    const val DEFAULT_BUDGET = 20

    enum class Level { NORMAL, LOW, EXHAUSTED }

    data class Snapshot(
        val count: Int = 0,
        val budget: Int = DEFAULT_BUDGET,
        val twelveVoltFriendly: Boolean = true,
        val byKind: Map<String, Int> = emptyMap()
    ) {
        val remaining: Int get() = (budget - count).coerceAtLeast(0)
        val level: Level
            get() = when {
                count >= budget -> Level.EXHAUSTED
                remaining * 4 <= budget -> Level.LOW
                else -> Level.NORMAL
            }
    }

    private const val FILE = "bluedeck_request_budget"
    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()
    private var prefs: SharedPreferences? = null

    private fun prefs(context: Context): SharedPreferences =
        prefs ?: synchronized(this) {
            prefs ?: context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).also {
                prefs = it
                _state.value = read(it)
            }
        }

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun read(p: SharedPreferences): Snapshot {
        val sameDay = p.getString("day", null) == today()
        val kinds = if (sameDay) runCatching {
            val o = JSONObject(p.getString("kinds", "{}") ?: "{}")
            o.keys().asSequence().associateWith { o.optInt(it) }
        }.getOrDefault(emptyMap()) else emptyMap()
        return Snapshot(
            count = if (sameDay) p.getInt("count", 0) else 0,
            budget = p.getInt("budget", DEFAULT_BUDGET).coerceIn(1, 200),
            twelveVoltFriendly = p.getBoolean("friendly", true),
            byKind = kinds
        )
    }

    /** Refreshes the flow from disk (also rolls the day over). Call before reading in a new process. */
    fun load(context: Context): Snapshot {
        val s = read(prefs(context))
        _state.value = s
        return s
    }

    /** Record one car-waking or live request. [kind] is a short plain label such as "Lock" or "Live refresh". */
    @Synchronized
    fun record(context: Context, kind: String) {
        val p = prefs(context)
        val current = read(p)
        val kinds = current.byKind.toMutableMap()
        kinds[kind] = (kinds[kind] ?: 0) + 1
        p.edit()
            .putString("day", today())
            .putInt("count", current.count + 1)
            .putString("kinds", JSONObject(kinds as Map<*, *>).toString())
            .apply()
        _state.value = current.copy(count = current.count + 1, byKind = kinds)
    }

    fun setBudget(context: Context, value: Int) {
        prefs(context).edit().putInt("budget", value.coerceIn(1, 200)).apply()
        load(context)
    }

    fun setTwelveVoltFriendly(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("friendly", enabled).apply()
        load(context)
    }

    /** True when an automatic (not user-started) request that wakes the car may go ahead. */
    fun allowAutomaticWake(context: Context): Boolean {
        val s = load(context)
        return !(s.twelveVoltFriendly && s.level != Level.NORMAL) && s.level != Level.EXHAUSTED
    }

    /** Multiplier for background polling delays: 12V-friendly mode stretches them as the budget runs low. */
    fun pollDelayFactor(context: Context): Double {
        val s = load(context)
        if (!s.twelveVoltFriendly) return 1.0
        return when (s.level) {
            Level.NORMAL -> 1.0
            Level.LOW -> 1.5
            Level.EXHAUSTED -> 2.0
        }
    }
}
