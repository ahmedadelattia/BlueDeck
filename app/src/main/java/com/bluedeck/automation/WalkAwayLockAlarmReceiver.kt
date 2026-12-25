package com.bluedeck.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Backstop: if the process was killed while a lock was waiting, pick it up. Not exported. */
class WalkAwayLockAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        WalkAwayLockRunner.resumeIfDue(context, "backup alarm")
    }
}
