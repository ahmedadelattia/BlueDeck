package com.bluedeck.automation

import android.content.Context
import android.content.SharedPreferences

/**
 * What the walk-away lock last saw and did, kept so Settings can show what happened on the phone.
 * Plain timestamps and short text only: no VIN, token or location.
 */
object WalkAwayStatus {
    private const val FILE = "bluedeck_walk_away_status"

    data class Snapshot(
        val lastEventAt: Long = 0L,
        val lastEventText: String = "",
        val lastDisconnectAt: Long = 0L,
        val lastDisconnectText: String = "",
        val lastActionAt: Long = 0L,
        val lastActionText: String = "",
        val lastErrorAt: Long = 0L,
        val lastErrorText: String = "",
        val monitorState: String = "",
        /** Newest first: "3:59:02 PM  IONIQ 5 media connected → off". */
        val recent: String = ""
    )

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun read(context: Context): Snapshot {
        val p = prefs(context)
        return Snapshot(
            p.getLong("event_at", 0L), p.getString("event_text", "") ?: "",
            p.getLong("disc_at", 0L), p.getString("disc_text", "") ?: "",
            p.getLong("action_at", 0L), p.getString("action_text", "") ?: "",
            p.getLong("error_at", 0L), p.getString("error_text", "") ?: "",
            p.getString("monitor", "") ?: "",
            p.getString("recent", "") ?: ""
        )
    }

    /** One line in the log, newest first. Device names and Hyundai's messages only: never a VIN, token or place. */
    private fun log(context: Context, text: String) {
        val p = prefs(context)
        synchronized(this) {
            val line = java.text.SimpleDateFormat("MMM d h:mm:ss a", java.util.Locale.US).format(java.util.Date()) + "  " + text
            val recent = (listOf(line) + (p.getString("recent", "") ?: "").split("\n").filter { it.isNotBlank() }).take(60)
            p.edit().putString("recent", recent.joinToString("\n")).apply()
        }
    }

    private fun put(context: Context, key: String, text: String) = prefs(context).edit()
        .putLong("${key}_at", System.currentTimeMillis()).putString("${key}_text", text).apply()

    /** Any Bluetooth connect/disconnect the app was woken for, matching the chosen car or not. */
    fun event(context: Context, text: String) { put(context, "event", text); log(context, text) }

    /** The chosen car's link dropped. [text] says what was done about it (scheduled, locking now, skipped and why). */
    fun disconnect(context: Context, text: String) { put(context, "disc", text); log(context, text) }

    fun action(context: Context, text: String) { put(context, "action", text); log(context, text) }

    fun error(context: Context, text: String) { put(context, "error", text.take(160)); log(context, "ERROR: " + text.take(160)) }

    fun monitor(context: Context, text: String) {
        val before = prefs(context).getString("monitor", "")
        prefs(context).edit().putString("monitor", text).apply()
        if (before != text) log(context, "Monitor: $text")
    }
}
