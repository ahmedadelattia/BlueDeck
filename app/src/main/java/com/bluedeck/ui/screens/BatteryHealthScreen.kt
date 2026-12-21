package com.bluedeck.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.viewmodel.InsightsViewModel
import java.util.Locale

/** State of health from the OBD logger, and the full-charge range implied by cached range and charge level. */
@Composable
fun BatteryHealthScreen(onNavigateBack: () -> Unit, insights: InsightsViewModel = hiltViewModel()) {
    val soh by insights.soh.collectAsStateWithLifecycle()
    val parked by insights.parked.collectAsStateWithLifecycle()
    val unit by insights.distanceUnit.collectAsStateWithLifecycle()
    val k = if (unit == "KM") 1.609344 else 1.0
    val u = if (unit == "KM") "km" else "mi"

    // Range at 100%: cached range divided by charge fraction. Only readings above 30% are used (the range
    // estimate is noisy when low), and each week is reduced to its median so a cold day doesn't swing the line.
    val projected = remember(parked) {
        parked.filter { it.rangeMi != null && it.rangeMi > 0 && it.hvSoc >= 30 && !it.ignitionOn }
            .groupBy { it.ts / (7L * 24 * 3_600_000) }
            .toSortedMap().values.map { week ->
                val vals = week.map { it.rangeMi!! / (it.hvSoc / 100.0) }.sorted()
                week.last().ts to vals[vals.size / 2]
            }
    }

    InsightScreen("Battery health", onNavigateBack) {
        item {
            InsightHeader(
                soh.lastOrNull()?.let { String.format(Locale.US, "%.1f%% health", it.second) } ?: "No health readings yet",
                soh.lastOrNull()?.let { "Last OBD reading ${fmtDay(it.first)}" } ?: "Connect the OBD scanner and log a drive to record state of health."
            )
        }
        item {
            Text("State of health", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            if (soh.size >= 2) {
                val thinned = soh.groupBy { it.first / (24L * 3_600_000) }.values.map { it.last() }
                TimeLineChart(thinned, "Battery state of health over time, latest ${String.format(Locale.US, "%.1f", soh.last().second)} percent", unit = "%", decimals = 1)
                val drop = soh.first().second - soh.last().second
                val days = (soh.last().first - soh.first().first) / 86_400_000.0
                if (days >= 30 && drop >= 0) StatLine("Change", String.format(Locale.US, "%.1f points over %d months", drop, (days / 30).toInt()))
            } else {
                Text("A trend needs at least two readings on different days. Each OBD logging session adds one.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            InsightSectionTitle("Projected range at 100%")
            if (projected.size >= 2) {
                val pts = projected.map { it.first to it.second * k }
                Text(String.format(Locale.US, "%,.0f %s", pts.last().second, u), style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"))
                Spacer(Modifier.height(8.dp))
                TimeLineChart(pts, "Projected range at full charge over time, latest ${pts.last().second.toInt()} $u", unit = "")
            } else {
                Text("Needs a few weeks of readings at 30% charge or more.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Range is the car's own estimate, which moves with temperature, speed and recent driving. Read the trend over months, not single points. State of health comes from the OBD scanner and is the battery's own figure.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
        }
    }
}
