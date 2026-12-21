package com.bluedeck.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.insights.ChargeSessionEntity
import com.bluedeck.data.insights.InsightsPrefs
import com.bluedeck.data.insights.Places
import com.bluedeck.ui.components.DialogButton
import com.bluedeck.viewmodel.InsightsViewModel
import java.util.Calendar
import java.util.Locale

private fun monthStart(offset: Int): Long = Calendar.getInstance().apply {
    add(Calendar.MONTH, -offset); set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

@Composable
fun ChargeHistoryScreen(onNavigateBack: () -> Unit, onNavigateToPlaces: () -> Unit, insights: InsightsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val sessions by insights.charges.collectAsStateWithLifecycle()
    val trips by insights.trips.collectAsStateWithLifecycle()
    val unit by insights.distanceUnit.collectAsStateWithLifecycle()
    val demo by insights.demo.collectAsStateWithLifecycle()

    // Rates live in plain preferences; bump a counter to recompose after an edit.
    var rev by remember { mutableIntStateOf(0) }
    var rateDialog by remember { mutableStateOf<String?>(null) }
    var priceFor by remember { mutableStateOf<ChargeSessionEntity?>(null) }
    val homeRate = remember(rev) { InsightsPrefs.homeRate(context) }
    val offPeak = remember(rev) { InsightsPrefs.offPeakRate(context) }
    val tou = remember(rev) { InsightsPrefs.touEnabled(context) }
    val publicRate = remember(rev) { InsightsPrefs.publicRate(context) }
    val hasHome = remember(rev) { demo || Places.home(context) != null }

    val thisStart = remember { monthStart(0) }
    val lastStart = remember { monthStart(1) }
    fun inMonth(s: ChargeSessionEntity, from: Long, to: Long) = s.startMs in from until to
    val cur = sessions.filter { inMonth(it, thisStart, Long.MAX_VALUE) }
    val prev = sessions.filter { inMonth(it, lastStart, thisStart) }

    fun miles(list: List<ChargeSessionEntity>, from: Long, to: Long): Double {
        val t = trips.filter { it.startMs in from until to }.sumOf { it.distanceMi ?: 0.0 }
        if (t > 0) return t
        val odo = list.mapNotNull { it.odometer }
        return if (odo.size >= 2) (odo.max() - odo.min()).toDouble() else 0.0
    }

    InsightScreen("Charging history", onNavigateBack) {
        item {
            val cost = cur.sumOf { it.priceUsd ?: 0.0 }
            InsightHeader(
                if (sessions.isEmpty()) "No charges yet" else "${fmtMoney(cost)} this month",
                if (sessions.isEmpty()) "Sessions are recorded from the car's status while it charges." else "${cur.size} session${if (cur.size == 1) "" else "s"} this month"
            )
        }
        if (!hasHome) item {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onNavigateToPlaces).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Set your home", style = MaterialTheme.typography.titleMedium)
                    Text("Without a home place, every charge counts as public.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        item {
            InsightSectionTitle("Months")
            listOf("This month" to (cur to (thisStart to Long.MAX_VALUE)), "Last month" to (prev to (lastStart to thisStart))).forEach { (title, pair) ->
                val (list, range) = pair
                if (list.isEmpty()) return@forEach
                val kwh = list.sumOf { it.kwh }
                val cost = list.sumOf { it.priceUsd ?: 0.0 }
                val mi = miles(list, range.first, range.second)
                Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 12.dp))
                StatLine("Energy added", String.format(Locale.US, "%.0f kWh", kwh))
                StatLine("Cost", if (cost > 0) fmtMoney(cost) else "No rate set")
                if (cost > 0 && mi > 0) StatLine(if (unit == "KM") "Cost per km" else "Cost per mile", fmtMoney(cost / (if (unit == "KM") mi * 1.609344 else mi)))
                fmtEfficiency(mi, kwh, unit)?.let { StatLine("Efficiency", it) }
                StatLine("Home share", "${(list.filter { it.isHome }.sumOf { it.kwh } / kwh * 100).toInt()}% of energy")
            }
        }
        item {
            InsightSectionTitle("Electricity rates")
            SettingsRow("Home rate", if (homeRate > 0) String.format(Locale.US, "$%.3f/kWh", homeRate) else "Not set", { rateDialog = "home" })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SwitchRow("Time-of-use pricing", "Cheaper rate overnight, set below", tou, { InsightsPrefs.setTouEnabled(context, it); rev++; insights.repriceAutomatic() })
            if (tou) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsRow("Off-peak rate", if (offPeak > 0) String.format(Locale.US, "$%.3f/kWh", offPeak) else "Not set", { rateDialog = "offpeak" })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsRow("Off-peak hours", "${InsightsPrefs.offPeakStartHour(context)}:00 to ${InsightsPrefs.offPeakEndHour(context)}:00", { rateDialog = "hours" })
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SettingsRow("Typical public rate", if (publicRate > 0) String.format(Locale.US, "$%.3f/kWh", publicRate) else "Not set", { rateDialog = "public" },
                hint = "Used until you enter the real price of a public session")
        }
        if (sessions.isNotEmpty()) {
            item { InsightSectionTitle("Sessions") }
            items(sessions.take(300), key = { it.id.toString() + it.startMs }) { s ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = "Edit price", onClick = { priceFor = s }).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(fmtDateTime(s.startMs), style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOfNotNull(
                                "${s.startSoc}% to ${s.endSoc}%", String.format(Locale.US, "%.1f kWh", s.kwh), s.kind,
                                if (s.isHome) "Home" else "Public",
                                s.peakKw?.let { String.format(Locale.US, "peak %.0f kW", it) },
                                fmtDuration((s.endMs - s.startMs) / 1000)
                            ).joinToString(", "),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(s.priceUsd?.let { fmtMoney(it) } ?: "Add price", style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                        color = if (s.priceUsd == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            item {
                Text(
                    "Energy is the battery percentage gained times the usable pack size (${String.format(Locale.US, "%.0f", InsightsPrefs.usableKwh(context))} kWh), so it is what went into the battery, not what the charger metered. Charging is checked every 5 minutes while the car charges, so start and end times can be a few minutes off.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp)
                )
            }
        }
    }

    rateDialog?.let { which ->
        when (which) {
            "hours" -> HoursDialog(
                InsightsPrefs.offPeakStartHour(context), InsightsPrefs.offPeakEndHour(context),
                onDismiss = { rateDialog = null },
                onSave = { s, e -> InsightsPrefs.setOffPeakHours(context, s, e); rev++; rateDialog = null; insights.repriceAutomatic() }
            )
            else -> {
                val current = when (which) { "home" -> homeRate; "offpeak" -> offPeak; else -> publicRate }
                NumberDialog(
                    title = when (which) { "home" -> "Home rate"; "offpeak" -> "Off-peak rate"; else -> "Typical public rate" },
                    label = "Dollars per kWh", initial = if (current > 0) current.toString() else "",
                    onDismiss = { rateDialog = null },
                    onSave = { v ->
                        when (which) { "home" -> InsightsPrefs.setHomeRate(context, v ?: 0.0); "offpeak" -> InsightsPrefs.setOffPeakRate(context, v ?: 0.0); else -> InsightsPrefs.setPublicRate(context, v ?: 0.0) }
                        rev++; rateDialog = null; insights.repriceAutomatic()
                    }
                )
            }
        }
    }
    priceFor?.let { s ->
        NumberDialog(
            title = "Price of this session", label = "Total in dollars", initial = s.priceUsd?.let { String.format(Locale.US, "%.2f", it) } ?: "",
            helper = "Leave empty to use your rates.",
            onDismiss = { priceFor = null },
            onSave = { v -> insights.setChargePrice(s.id, v); if (v == null) insights.repriceAutomatic(); priceFor = null }
        )
    }
}

@Composable
private fun NumberDialog(title: String, label: String, initial: String, helper: String? = null, onDismiss: () -> Unit, onSave: (Double?) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text, onValueChange = { text = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text(label) }, singleLine = true,
                supportingText = helper?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
            )
        },
        confirmButton = { DialogButton(onClick = { onSave(text.toDoubleOrNull()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun HoursDialog(start: Int, end: Int, onDismiss: () -> Unit, onSave: (Int, Int) -> Unit) {
    var s by remember { mutableStateOf(start.toString()) }
    var e by remember { mutableStateOf(end.toString()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Off-peak hours") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(s, { s = it.filter(Char::isDigit).take(2) }, label = { Text("Starts at hour (0 to 23)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(e, { e = it.filter(Char::isDigit).take(2) }, label = { Text("Ends at hour (0 to 23)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        },
        confirmButton = { DialogButton(onClick = { onSave((s.toIntOrNull() ?: start).coerceIn(0, 23), (e.toIntOrNull() ?: end).coerceIn(0, 23)) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
