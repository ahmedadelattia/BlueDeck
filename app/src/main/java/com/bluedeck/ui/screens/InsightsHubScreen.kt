package com.bluedeck.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable

/** One list that leads to every history and monitoring screen. */
@Composable
fun InsightsHubScreen(onBack: () -> Unit, onOpen: (String) -> Unit) {
    InsightScreen("Insights", onBack) {
        item {
            InsightHeader("Your car over time", "Built from the status BlueDeck already reads. Everything stays on this phone.")
        }
        item {
            Column {
                val rows = listOf(
                    Triple(Icons.Filled.Route, "Trips" to "Energy and efficiency per drive", "trips"),
                    Triple(Icons.Filled.EvStation, "Charging history" to "Sessions, cost and efficiency", "charge_history"),
                    Triple(Icons.Filled.BatteryAlert, "Parked battery" to "12V level and drain while parked", "parked"),
                    Triple(Icons.Filled.MonitorHeart, "Battery health" to "State of health and projected range", "battery_health"),
                    Triple(Icons.Filled.Place, "Places" to "Home, work and movement alerts", "places"),
                    Triple(Icons.Filled.Schedule, "Departure" to "Warm the car before you leave", "departure"),
                    Triple(Icons.Filled.IosShare, "Export and route planner" to "CSV, JSON and optional ABRP", "export")
                )
                rows.forEachIndexed { i, (icon, text, route) ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    NavLine(icon, text.first, text.second) { onOpen(route) }
                }
            }
        }
    }
}
