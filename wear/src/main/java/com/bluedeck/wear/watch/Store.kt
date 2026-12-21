package com.bluedeck.wear.watch

import android.content.Context
import com.google.android.gms.wearable.DataMap
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.google.android.gms.tasks.Tasks

object Paths {
    const val STATUS = "/bluedeck/status"
    const val CMD_LOCK = "/bluedeck/cmd/lock"
    const val CMD_CLIMATE_ON = "/bluedeck/cmd/climate_on"
    const val CMD_CLIMATE_OFF = "/bluedeck/cmd/climate_off"
}

/** The last status the phone pushed, kept in plain preferences so tiles and complications can read it instantly. */
data class CarState(val name: String, val soc: Int, val rangeMi: Int, val locked: Boolean, val climate: Boolean, val charging: Boolean, val plugged: Boolean, val at: Long) {
    val hasData get() = soc >= 0
}

object Store {
    private fun prefs(c: Context) = c.getSharedPreferences("car_state", Context.MODE_PRIVATE)

    fun save(c: Context, m: DataMap) {
        prefs(c).edit()
            .putString("name", m.getString("name", "Car")).putInt("soc", m.getInt("soc", -1)).putInt("range", m.getInt("range", -1))
            .putBoolean("locked", m.getBoolean("locked")).putBoolean("climate", m.getBoolean("climate"))
            .putBoolean("charging", m.getBoolean("charging")).putBoolean("plugged", m.getBoolean("plugged")).putLong("at", m.getLong("at")).apply()
    }

    fun read(c: Context): CarState = prefs(c).let {
        CarState(it.getString("name", "Car") ?: "Car", it.getInt("soc", -1), it.getInt("range", -1), it.getBoolean("locked", false),
            it.getBoolean("climate", false), it.getBoolean("charging", false), it.getBoolean("plugged", false), it.getLong("at", 0L))
    }

    /** Asks the phone to run a command. Returns false when no phone is connected. */
    suspend fun send(c: Context, path: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val nodes = Tasks.await(Wearable.getNodeClient(c).connectedNodes)
            nodes.forEach { Tasks.await(Wearable.getMessageClient(c).sendMessage(it.id, path, ByteArray(0))) }
            nodes.isNotEmpty()
        }.getOrDefault(false)
    }
}
