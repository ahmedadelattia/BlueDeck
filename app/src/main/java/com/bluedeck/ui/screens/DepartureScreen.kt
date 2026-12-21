package com.bluedeck.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.bluedeck.automation.DepartureWorker
import com.bluedeck.data.insights.Departure
import com.bluedeck.data.insights.DepartureRule
import com.bluedeck.data.insights.Places
import com.bluedeck.ui.components.ActionButton
import com.bluedeck.ui.components.DialogButton
import com.bluedeck.ui.components.QuietSlider
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

private val DAY_LABELS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

private fun daysLabel(mask: Int): String = when (mask) {
    0b0011111 -> "Weekdays"; 0b1100000 -> "Weekends"; 0b1111111 -> "Every day"
    else -> DAY_LABELS.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.joinToString(", ").ifBlank { "No days" }
}

private fun timeLabel(h: Int, m: Int): String {
    val c = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m) }
    return DateFormat.getTimeInstance(DateFormat.SHORT).format(c.time)
}

/** "I leave at 7:40" rules: the climate starts shortly before, if the car is home and the daily budget allows. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DepartureScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    var rev by remember { mutableIntStateOf(0) }
    val rules = remember(rev) { Departure.rules(context) }
    var editing by remember { mutableStateOf<DepartureRule?>(null) }
    var adding by remember { mutableStateOf(false) }
    val homeOnly = remember(rev) { Departure.onlyAtHome(context) }
    val calendarOn = remember(rev) { Departure.useCalendar(context) }
    val travel = remember(rev) { Departure.travelMinutes(context) }
    val hasHome = remember(rev) { Places.home(context) != null }
    val next = remember(rev) { Departure.next(context) }
    val lastResult = remember(rev) { Departure.lastResult(context) }

    fun save(list: List<DepartureRule>) { Departure.saveRules(context, list); DepartureWorker.schedule(context); rev++ }

    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Departure.setUseCalendar(context, granted); DepartureWorker.schedule(context); rev++
    }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    InsightScreen("Departure", onNavigateBack) {
        item {
            InsightHeader(
                if (rules.none { it.enabled }) "No departure set" else next?.let { "Warm-up at ${timeLabel(Calendar.getInstance().apply { timeInMillis = it.departureMs - it.leadMinutes * 60_000L }.get(Calendar.HOUR_OF_DAY), Calendar.getInstance().apply { timeInMillis = it.departureMs - it.leadMinutes * 60_000L }.get(Calendar.MINUTE))}" } ?: "Nothing planned",
                next?.let { "For ${fmtDateTime(it.departureMs)}" + (it.eventTitle?.let { t -> ", before $t" } ?: "") } ?: "Add the time you leave and BlueDeck starts the climate ahead of it."
            )
        }
        items(rules, key = { it.id }) { r ->
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = { editing = r }).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Leave at ${timeLabel(r.hour, r.minute)}", style = MaterialTheme.typography.titleMedium)
                    Text("${daysLabel(r.days)}, starts ${r.leadMinutes} min before", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = r.enabled, onCheckedChange = { on -> save(rules.map { if (it.id == r.id) it.copy(enabled = on) else it }) },
                    modifier = Modifier.semantics { contentDescription = "Rule at ${timeLabel(r.hour, r.minute)}" })
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        item {
            Spacer(Modifier.height(16.dp))
            ActionButton("Add a departure time", Icons.Filled.Add, primary = rules.isEmpty()) { adding = true }
        }
        item {
            InsightSectionTitle("Conditions")
            SwitchRow(
                "Only when the car is at home",
                if (hasHome) "Skips the warm-up if the car is parked somewhere else" else "Set your home in Places first, or the warm-up will always be skipped",
                homeOnly, { Departure.setOnlyAtHome(context, it); rev++ }
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SwitchRow(
                "Use my calendar", "On days with an event that has a location, leave before the event instead. Asks for calendar access.",
                calendarOn, { on ->
                    if (on) calendarPermission.launch(Manifest.permission.READ_CALENDAR) else { Departure.setUseCalendar(context, false); DepartureWorker.schedule(context); rev++ }
                }
            )
            if (calendarOn) {
                var t by remember(travel) { mutableFloatStateOf(travel.toFloat()) }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Travel time", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text("${t.toInt()} min", style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                QuietSlider(t, { t = (it / 5).toInt() * 5f }, 5f..90f, 16, "Travel time to the event, ${t.toInt()} minutes", Modifier.fillMaxWidth())
                LaunchedEffect(t) { if (t.toInt() != travel) { kotlinx.coroutines.delay(400); Departure.setTravelMinutes(context, t.toInt()); DepartureWorker.schedule(context) } }
            }
        }
        item {
            InsightSectionTitle("How it works")
            Text(
                "At the start time BlueDeck reads Hyundai's saved status (no wake-up), checks the conditions, then sends one climate start with your default temperature and duration from Climate start settings. That start counts as one request in Settings, Car requests, and is skipped if the daily budget is low in 12V-friendly mode. Timing can drift a few minutes when the phone is dozing. The outside temperature isn't part of the status Hyundai shares, so the lead time is the one you set per rule.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (lastResult.isNotBlank()) {
                Text("Last run: $lastResult", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
            }
            if (android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Spacer(Modifier.height(12.dp))
                ActionButton("Allow confirmation notifications", null, primary = false) { notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
            }
        }
    }

    if (adding || editing != null) {
        val base = editing ?: DepartureRule()
        RuleDialog(
            rule = base, isNew = editing == null,
            onDismiss = { adding = false; editing = null },
            onSave = { r -> save(if (editing == null) rules + r else rules.map { if (it.id == r.id) r else it }); adding = false; editing = null },
            onDelete = { save(rules.filter { it.id != base.id }); adding = false; editing = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RuleDialog(rule: DepartureRule, isNew: Boolean, onDismiss: () -> Unit, onSave: (DepartureRule) -> Unit, onDelete: () -> Unit) {
    val time = rememberTimePickerState(rule.hour, rule.minute, is24Hour = android.text.format.DateFormat.is24HourFormat(LocalContext.current))
    var days by remember { mutableIntStateOf(rule.days) }
    var lead by remember { mutableFloatStateOf(rule.leadMinutes.toFloat()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "New departure" else "Edit departure") },
        text = {
            Column(Modifier.verticalScrollCompat(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TimePicker(time)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DAY_LABELS.forEachIndexed { i, d ->
                        FilterChip(selected = days and (1 shl i) != 0, onClick = { days = days xor (1 shl i) }, label = { Text(d) }, modifier = Modifier.heightIn(min = 48.dp))
                    }
                }
                Text("Start ${lead.toInt()} minutes before", style = MaterialTheme.typography.bodyLarge)
                QuietSlider(lead, { lead = (it / 5).toInt() * 5f }, 5f..40f, 6, "Start ${lead.toInt()} minutes before leaving", Modifier.fillMaxWidth())
            }
        },
        confirmButton = { DialogButton(onClick = { onSave(rule.copy(hour = time.hour, minute = time.minute, days = days, leadMinutes = lead.toInt().coerceAtLeast(5))) }, enabled = days != 0) { Text("Save") } },
        dismissButton = { Row { if (!isNew) TextButton(onClick = onDelete) { Text("Delete") }; TextButton(onClick = onDismiss) { Text("Cancel") } } }
    )
}

@Composable
private fun Modifier.verticalScrollCompat(): Modifier = this.then(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()))
