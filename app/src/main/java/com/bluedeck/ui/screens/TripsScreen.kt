package com.bluedeck.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.insights.TripEntity
import com.bluedeck.ui.components.ActionButton
import com.bluedeck.viewmodel.InsightsViewModel
import com.bluedeck.viewmodel.VehicleViewModel
import java.util.Calendar
import java.util.Locale

private enum class TripPeriod { TRIPS, DAYS, MONTHS }

private fun TripEntity.netKwh(): Double? = totalWh?.let { it / 1000.0 }

private data class Bucket(val label: String, val startMs: Long, val trips: List<TripEntity>) {
    val miles get() = trips.sumOf { it.distanceMi ?: 0.0 }
    val kwh get() = trips.sumOf { (it.totalWh ?: 0.0) / 1000.0 }
}

private fun bucket(trips: List<TripEntity>, monthly: Boolean): List<Bucket> {
    val cal = Calendar.getInstance()
    return trips.groupBy {
        cal.timeInMillis = it.startMs
        if (monthly) cal.get(Calendar.YEAR) * 100 + cal.get(Calendar.MONTH) else cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
    }.values.map { list ->
        val first = list.maxOf { it.startMs }
        Bucket(if (monthly) fmtMonth(first) else fmtDay(first), first, list)
    }.sortedByDescending { it.startMs }
}

@Composable
fun TripsScreen(vehicleViewModel: VehicleViewModel, onNavigateBack: () -> Unit, insights: InsightsViewModel = hiltViewModel()) {
    val trips by insights.trips.collectAsStateWithLifecycle()
    val unit by insights.distanceUnit.collectAsStateWithLifecycle()
    val demo by insights.demo.collectAsStateWithLifecycle()
    val syncing by insights.syncing.collectAsStateWithLifecycle()
    val message by insights.message.collectAsStateWithLifecycle()
    val vehicle by vehicleViewModel.selectedVehicle.collectAsStateWithLifecycle()
    val status by vehicleViewModel.vehicleStatus.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); insights.clearMessage() } }

    var period by rememberSaveable { mutableStateOf(TripPeriod.TRIPS) }
    var expanded by rememberSaveable { mutableStateOf<Long?>(null) }

    val monthStart = remember {
        Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
    }
    val thisMonth = trips.filter { it.startMs >= monthStart }

    InsightScreen("Trips", onNavigateBack) {
        item {
            InsightHeader(
                if (trips.isEmpty()) "No trips yet" else "${trips.size} trips logged",
                if (trips.isEmpty()) "Trips appear after the car's trip log is read from Hyundai."
                else "Last trip ${fmtDateTime(trips.first().startMs)}"
            )
        }
        if (trips.isNotEmpty()) {
            item {
                val miles = thisMonth.sumOf { it.distanceMi ?: 0.0 }
                val kwh = thisMonth.sumOf { (it.totalWh ?: 0.0) / 1000.0 }
                val regen = thisMonth.sumOf { (it.regenWh ?: 0.0) / 1000.0 }
                InsightSectionTitle("This month")
                StatLine("Distance", fmtDistShort(miles, unit))
                StatLine("Energy used", String.format(Locale.US, "%.1f kWh", kwh))
                fmtEfficiency(miles, kwh, unit)?.let { StatLine("Efficiency", it) }
                if (regen > 0) StatLine("Regenerated", String.format(Locale.US, "%.1f kWh", regen))
            }
            item {
                val byDay = bucket(trips, false).take(30).reversed()
                if (byDay.size >= 2) {
                    InsightSectionTitle("Energy per day")
                    BarChart(
                        values = byDay.map { it.kwh.coerceAtLeast(0.0) },
                        description = "Energy used per day over the last ${byDay.size} days with trips",
                        firstLabel = byDay.first().label, lastLabel = byDay.last().label
                    )
                }
            }
            item {
                Spacer(Modifier.height(20.dp))
                ChoiceChips(
                    listOf(TripPeriod.TRIPS to "Trips", TripPeriod.DAYS to "Days", TripPeriod.MONTHS to "Months"),
                    period
                ) { period = it }
                Spacer(Modifier.height(8.dp))
            }
            when (period) {
                TripPeriod.TRIPS -> items(trips.take(200), key = { it.id.toString() + it.startMs }) { t ->
                    TripRow(t, unit, expanded == t.startMs) { expanded = if (expanded == t.startMs) null else t.startMs }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                else -> items(bucket(trips, period == TripPeriod.MONTHS), key = { it.startMs }) { b ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(b.label, style = MaterialTheme.typography.titleMedium)
                            Text(
                                listOfNotNull("${b.trips.size} trip${if (b.trips.size == 1) "" else "s"}", fmtDistShort(b.miles, unit), fmtEfficiency(b.miles, b.kwh, unit)).joinToString(", "),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(String.format(Locale.US, "%.1f kWh", b.kwh), style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"))
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
        item {
            Spacer(Modifier.height(24.dp))
            ActionButton(
                label = if (demo) "Demo data" else "Fetch trips from Hyundai",
                icon = Icons.Filled.Refresh, primary = false, loading = syncing, enabled = !demo && vehicle != null,
                onClick = { insights.syncTrips(vehicle, status) }
            )
            Text(
                "BlueDeck reads Hyundai's trip log at most twice a day, or when the odometer changes. Each read counts as one request in Settings, Car requests. Energy per trip is Hyundai's own figure, so it can differ from what the charger meter shows.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp)
            )
        }
    }
}

@Composable
private fun TripRow(t: TripEntity, unit: String, open: Boolean, onToggle: () -> Unit) {
    val kwh = t.netKwh()
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (open) "Hide energy breakdown" else "Show energy breakdown", onClick = onToggle).padding(vertical = 8.dp).heightIn(min = 56.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(fmtDateTime(t.startMs), style = MaterialTheme.typography.titleMedium)
                val sub = listOfNotNull(
                    t.distanceMi?.let { fmtDist(it, unit) },
                    t.durationSeconds?.let { fmtDuration(it.toLong()) },
                    if (t.distanceMi != null && kwh != null) fmtEfficiency(t.distanceMi, kwh, unit) else null
                ).joinToString(", ")
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            kwh?.let { Text(String.format(Locale.US, "%.1f kWh", it), style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum")) }
        }
        if (open) {
            Spacer(Modifier.height(8.dp))
            val parts = listOf(
                "Drivetrain" to t.drivetrainWh, "Climate" to t.climateWh, "Accessories" to t.accessoriesWh,
                "Battery care" to t.batteryCareWh
            ).filter { (it.second ?: 0.0) > 0.0 }
            val total = parts.sumOf { it.second ?: 0.0 }.coerceAtLeast(1.0)
            parts.forEach { (name, wh) ->
                StatLine(name, String.format(Locale.US, "%.2f kWh", (wh ?: 0.0) / 1000.0))
                ShareBar(((wh ?: 0.0) / total).toFloat())
            }
            t.regenWh?.takeIf { it > 0 }?.let { StatLine("Regenerated", String.format(Locale.US, "%.2f kWh", it / 1000.0)) }
            t.avgSpeedMph?.let { StatLine("Average speed", if (unit == "KM") String.format(Locale.US, "%.0f km/h", it * 1.609344) else String.format(Locale.US, "%.0f mph", it)) }
            t.maxSpeedMph?.let { StatLine("Top speed", if (unit == "KM") String.format(Locale.US, "%.0f km/h", it * 1.609344) else String.format(Locale.US, "%.0f mph", it)) }
            if (parts.isEmpty() && t.regenWh == null && t.avgSpeedMph == null) {
                Text("Hyundai sent no energy breakdown for this trip.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
