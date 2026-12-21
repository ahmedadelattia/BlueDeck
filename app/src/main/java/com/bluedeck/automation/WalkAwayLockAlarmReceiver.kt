package com.bluedeck.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The delay timer went off: hand the lock to [WalkAwayLockWorker]. Not exported. */
class WalkAwayLockAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        WalkAwayStatus.disconnect(context, "Timer fired; locking now")
        WalkAwayLockWorker.enqueue(context)
    }
}
