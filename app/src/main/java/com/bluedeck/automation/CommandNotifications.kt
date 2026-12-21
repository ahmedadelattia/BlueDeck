package com.bluedeck.automation

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.bluedeck.MainActivity
import com.bluedeck.R

/** Tracks whether any BlueDeck screen is on screen. */
object AppVisibility : Application.ActivityLifecycleCallbacks {
    @Volatile private var started = 0
    val inForeground: Boolean get() = started > 0

    override fun onActivityStarted(activity: Activity) { started++ }
    override fun onActivityStopped(activity: Activity) { started = (started - 1).coerceAtLeast(0) }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

/** One quiet notification when a command's outcome is known. Never a persistent "active" notification. */
internal object CommandNotifications {
    private const val CHANNEL_ID = "command_results"
    private const val NOTIFICATION_ID = 7110

    fun notifyResult(context: Context, title: String, text: String) = post(context, CHANNEL_ID, "Command results",
        "Tells you whether the car confirmed a lock, unlock or other command", NOTIFICATION_ID, title, text)

    /** The car has been left unlocked and off. Separate channel so it can be silenced on its own. */
    fun notifyLeftUnlocked(context: Context) = post(context, "car_alerts", "Car alerts",
        "Warns you when the car has been left unlocked", 7111, "Car is unlocked",
        "The car has been off and unlocked for 15 minutes. Tap to lock it.",
        com.bluedeck.widget.VehicleWidgetProvider.lockFromNotificationIntent(context))

    /** Charging started, finished or stopped. One id, so a newer charging alert replaces the last. */
    fun notifyCharging(context: Context, title: String, text: String) = post(context, "charging_alerts", "Charging",
        "Tells you when charging starts, finishes or stops", 7121, title, text)

    /** Generic quiet alert for the insight features (parked monitor, places). Own id per kind so alerts don't stack. */
    fun notifyAlert(context: Context, channelId: String, channelName: String, channelDesc: String, id: Int, title: String, text: String, onTap: PendingIntent? = null) =
        post(context, channelId, channelName, channelDesc, id, title, text, onTap)

    private fun post(context: Context, channelId: String, channelName: String, channelDesc: String, id: Int, title: String, text: String, onTap: PendingIntent? = null) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, channelName, NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = channelDesc
                }
            )
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(onTap ?: open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
    }
}
