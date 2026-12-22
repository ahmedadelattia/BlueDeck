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

    /** Any Bluetooth connect/disconnect the app was woken for, matching the chosen car or not. */
    fun event(context: Context, text: String) {
        val p = prefs(context)
        val now = System.currentTimeMillis()
        val line = java.text.SimpleDateFormat("h:mm:ss a", java.util.Locale.US).format(java.util.Date(now)) + "  " + text
        val recent = (listOf(line) + (p.getString("recent", "") ?: "").split("\n").filter { it.isNotBlank() }).take(12)
        p.edit().putLong("event_at", now).putString("event_text", text).putString("recent", recent.joinToString("\n")).apply()
    }

    /** The chosen car's link dropped. [text] says what was done about it (scheduled, locking now, skipped and why). */
    fun disconnect(context: Context, text: String) = prefs(context).edit()
        .putLong("disc_at", System.currentTimeMillis()).putString("disc_text", text).apply()

    fun action(context: Context, text: String) = prefs(context).edit()
        .putLong("action_at", System.currentTimeMillis()).putString("action_text", text).apply()

    fun error(context: Context, text: String) = prefs(context).edit()
        .putLong("error_at", System.currentTimeMillis()).putString("error_text", text.take(160)).apply()

    fun monitor(context: Context, text: String) = prefs(context).edit().putString("monitor", text).apply()
}
