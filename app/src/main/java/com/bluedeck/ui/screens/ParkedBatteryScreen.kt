package com.bluedeck.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.insights.InsightsPrefs
import com.bluedeck.data.insights.ParkedMonitor
import com.bluedeck.ui.components.QuietSlider
import com.bluedeck.ui.theme.ErrorRed
import com.bluedeck.viewmodel.InsightsViewModel
import java.util.Locale

private enum class Span(val label: String, val ms: Long) { DAY("24 h", 24L * 3_600_000), WEEK("7 days", 7L * 24 * 3_600_000), MONTH("30 days", 30L * 24 * 3_600_000) }

/** 12V and high-voltage battery levels while parked, from the status BlueDeck already reads. */
@Composable
fun ParkedBatteryScreen(onNavigateBack: () -> Unit, insights: InsightsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val all by insights.parked.collectAsStateWithLifecycle()
    var span by rememberSaveable { mutableStateOf(Span.WEEK) }
    var alertsOn by remember { mutableStateOf(InsightsPrefs.parkedAlertsEnabled(context)) }
    var threshold by remember { mutableFloatStateOf(InsightsPrefs.twelveVoltAlertPercent(context).toFloat()) }
    var drain by remember { mutableFloatStateOf(InsightsPrefs.drainAlertPercentPerDay(context).toFloat()) }

    val now = remember(all) { System.currentTimeMillis() }
    val shown = all.filter { it.ts >= now - span.ms }
    val twelve = shown.filter { it.twelveVSoc != null }.map { it.ts to it.twelveVSoc!!.toDouble() }
    val hv = shown.map { it.ts to it.hvSoc.toDouble() }
    val latest12 = all.lastOrNull { it.twelveVSoc != null }?.twelveVSoc
    val d = remember(all) { ParkedMonitor.drainOf(all.filter { it.ts >= now - 4L * 24 * 3_600_000 }) }
    val low = latest12 != null && latest12 < threshold
    val drainHigh = d != null && d.percentPerDay > drain

    InsightScreen("Parked battery", onNavigateBack) {
        item {
            InsightHeader(
                when {
                    all.isEmpty() -> "Nothing recorded yet"
                    latest12 == null -> "12V level not reported"
                    low -> "12V is low, $latest12%"
                    else -> "12V at $latest12%"
                },
                if (all.isEmpty()) "Readings are saved each time BlueDeck reads the car's status." else "Last reading ${fmtDateTime(all.last().ts)}"
            )
        }
        item {
            ChoiceChips(Span.entries.map { it to it.label }, span) { span = it }
            Spacer(Modifier.height(16.dp))
            Text("12V battery", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (twelve.size >= 2) TimeLineChart(twelve, "12V battery level over the last ${span.label}", yMin = 0.0, yMax = 100.0, unit = "%", threshold = threshold.toDouble())
            else Text("Not enough 12V readings in this period. The car does not always report it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(20.dp))
            Text("High-voltage battery", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (hv.size >= 2) TimeLineChart(hv, "High-voltage battery level over the last ${span.label}", yMin = 0.0, yMax = 100.0, unit = "%")
            else Text("Not enough readings in this period.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            InsightSectionTitle("While parked")
            if (d == null) {
                StatLine("Drain", "Not enough parked time yet")
            } else {
                StatLine("Drain", String.format(Locale.US, "%.1f%% per day", d.percentPerDay), if (drainHigh) ErrorRed else MaterialTheme.colorScheme.onSurface)
                StatLine("Over", "${d.hours.toInt()} hours, down ${String.format(Locale.US, "%.1f", d.droppedPercent)}%")
                StatLine("Verdict", if (drainHigh) "Higher than your limit" else "Normal")
            }
            Text("A parked, unplugged Ioniq 5 usually loses 1 to 2% a day. Only stretches with no driving or charging are measured.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
        item {
            InsightSectionTitle("Alerts")
            SwitchRow("Warn me", "A notification when the 12V is low or drain is unusual", alertsOn, { alertsOn = it; InsightsPrefs.setParkedAlertsEnabled(context, it) })
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("12V warning below", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text("${threshold.toInt()}%", style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            QuietSlider(threshold, { threshold = it }, 30f..90f, 11, "12V warning threshold, ${threshold.toInt()} percent", Modifier.fillMaxWidth())
            LaunchedEffect(threshold) { InsightsPrefs.setTwelveVoltAlertPercent(context, threshold.toInt()) }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(top = 8.dp)) {
                Text("Drain warning above", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(String.format(Locale.US, "%.1f%% per day", drain), style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            QuietSlider(drain, { drain = (it * 2).toInt() / 2f }, 1f..8f, 13, "Drain warning threshold, ${drain} percent per day", Modifier.fillMaxWidth())
            LaunchedEffect(drain) { InsightsPrefs.setDrainAlertPercentPerDay(context, drain.toDouble()) }
            Text("Everything here comes from Hyundai's saved copy of the status. Nothing on this screen wakes the car.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
        }
    }
}
