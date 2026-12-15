package com.bluedeck.data.poll

import android.content.Context
import com.bluedeck.automation.CommandNotifications
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.repository.PreferencesManager

/** Sends one notification when the car has been off and unlocked for 15 minutes. */
object UnlockWatch {
    private const val THRESHOLD_MS = 15 * 60_000L

    /** Returns minutes until the alert is due (so the next poll can land on time), or null if none is pending. */
    suspend fun onStatus(context: Context, preferences: PreferencesManager, status: VehicleStatusData): Long? {
        val now = System.currentTimeMillis()
        val unlockedAndOff = !status.doorsLocked && !status.ignitionOn && !status.engineStatus
        val left = preferences.trackUnlockedWhileOff(unlockedAndOff, status.reportedAtMillis ?: now, now, THRESHOLD_MS) ?: return null
        if (left == 0L) {
            CommandNotifications.notifyLeftUnlocked(context)
            return null
        }
        return (left + 59_999L) / 60_000L
    }
}
