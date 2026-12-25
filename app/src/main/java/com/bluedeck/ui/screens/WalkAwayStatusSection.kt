package com.bluedeck.ui.screens

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.bluedeck.automation.WalkAwayStatus
import com.bluedeck.ui.components.SettingsSection

/** Shown when Android is blocking BlueDeck's notifications, so alerts and lock results would be silently lost. */
@Composable
internal fun NotificationsOffRow(onFix: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.NotificationsOff, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Notifications are off", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Charging alerts, the left-unlocked warning and walk-away lock results can't reach you.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(12.dp))
            OutlinedButton(onClick = onFix, modifier = Modifier.heightIn(min = 48.dp)) { Text("Turn on") }
        }
    }
}

private fun whenText(context: Context, at: Long): String =
    if (at <= 0L) "Never"
    else DateUtils.formatDateTime(context, at, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL) +
        " (" + DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS) + ")"

/** What the walk-away lock last saw and did on this phone, plus the Android switches that can stop it. */
@Composable
internal fun WalkAwayStatusSection() {
    val context = LocalContext.current
    var status by remember { mutableStateOf(WalkAwayStatus.read(context)) }
    var tick by remember { mutableStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val prefs = WalkAwayStatus.prefs(context)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> status = WalkAwayStatus.read(context) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) { status = WalkAwayStatus.read(context); tick++ } }
        owner.lifecycle.addObserver(observer)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener); owner.lifecycle.removeObserver(observer) }
    }

    val btOk = Build.VERSION.SDK_INT < 31 || context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    val exactOk = Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true
    val batteryOk = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
    @Suppress("UNUSED_EXPRESSION") tick

    SettingsSection(title = "Walk-away lock status") {
        StatusLine("Last Bluetooth event", whenText(context, status.lastEventAt), status.lastEventText)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        StatusLine("Car link last dropped", whenText(context, status.lastDisconnectAt), status.lastDisconnectText)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        StatusLine("Last lock attempt", whenText(context, status.lastActionAt), status.lastActionText)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        StatusLine(
            "Last error", if (status.lastErrorAt > 0L) whenText(context, status.lastErrorAt) else "None",
            status.lastErrorText, isError = status.lastErrorText.isNotBlank()
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        StatusLine("Background monitor", status.monitorState.ifBlank { "Not started yet" }, "")
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingsRow(
            label = "Test lock now", value = "",
            hint = "Sends a real lock command the same way walk-away does, without waiting for Bluetooth.",
            onClick = { com.bluedeck.automation.WalkAwayLockWorker.enqueue(context, test = true) }
        )
        val crash = remember(tick) { com.bluedeck.data.CrashLog.last(context) }
        if (crash.isNotBlank()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsRow(
                label = "Share last crash", value = "",
                hint = crash.lineSequence().take(3).joinToString("\n").take(220),
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, crash)
                    open(context, Intent.createChooser(send, "Share crash"))
                }
            )
        }
        if (status.recent.isNotBlank()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsRow(
                label = "Share log", value = "",
                hint = "Every Bluetooth event and lock step, with times.",
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, status.recent)
                    open(context, Intent.createChooser(send, "Share walk-away log"))
                }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            StatusLine("Log", "Newest first", status.recent)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        SettingsInfoRow("Nearby devices permission", if (btOk) "Allowed" else "Off")
        if (!exactOk) {
            SettingsRow(
                label = "Exact alarms", value = "Off",
                hint = "Needed only if you set a lock delay. Without it Android may run the lock a few minutes late.",
                onClick = { open(context, Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))) }
            )
        }
        if (!batteryOk) {
            SettingsRow(
                label = "Battery", value = "Optimized",
                hint = "Set BlueDeck to Unrestricted so the phone doesn't put it to sleep and miss the Bluetooth drop.",
                onClick = {
                    open(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
                }
            )
        }
    }
}

@Composable
private fun StatusLine(label: String, whenLine: String, detail: String, isError: Boolean = false) {
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(whenLine, style = MaterialTheme.typography.bodyLarge)
        if (detail.isNotBlank()) {
            Text(
                detail, style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun open(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}
