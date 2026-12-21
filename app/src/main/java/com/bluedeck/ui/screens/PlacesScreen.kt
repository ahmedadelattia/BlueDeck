package com.bluedeck.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Work
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.insights.Place
import com.bluedeck.data.insights.Places
import com.bluedeck.ui.components.ActionButton
import com.bluedeck.ui.components.DialogButton
import com.bluedeck.ui.components.QuietSlider
import com.bluedeck.viewmodel.InsightsViewModel
import com.bluedeck.viewmodel.VehicleViewModel

/** Home, work and custom places for arrival and leave alerts, plus the opt-in "moved while you were away" watch. */
@Composable
fun PlacesScreen(vehicleViewModel: VehicleViewModel, onNavigateBack: () -> Unit, insights: InsightsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val status by vehicleViewModel.vehicleStatus.collectAsStateWithLifecycle()
    val events by insights.placeEvents.collectAsStateWithLifecycle()
    val message by insights.message.collectAsStateWithLifecycle()
    val demo by insights.demo.collectAsStateWithLifecycle()
    var rev by remember { mutableIntStateOf(0) }
    val places = remember(rev) { Places.list(context) }
    val coord = status?.location?.coord?.takeIf { !(it.lat == 0.0 && it.lon == 0.0) }
    var alerts by remember { mutableStateOf(Places.alertsEnabled(context)) }
    var armed by remember(rev) { mutableStateOf(Places.moveWatchArmed(context)) }
    var naming by remember { mutableStateOf<String?>(null) }      // "custom" while naming a new place
    var editing by remember { mutableStateOf<Place?>(null) }
    var confirmPurge by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); insights.clearMessage() } }

    fun saveHere(kind: String, name: String) {
        coord ?: return
        Places.upsert(context, Place(name = name, lat = coord.lat, lon = coord.lon, kind = kind, radiusM = if (kind == "custom") 120 else 150))
        rev++
    }

    InsightScreen("Places", onNavigateBack) {
        item {
            InsightHeader(
                if (places.isEmpty()) "No places yet" else "${places.size} place${if (places.size == 1) "" else "s"}",
                "Alerts when the car arrives or leaves. Based on Hyundai's saved position, so they can lag by up to an hour."
            )
        }
        items(places, key = { it.id }) { p ->
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = { editing = p }).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(when (p.kind) { "home" -> Icons.Filled.Home; "work" -> Icons.Filled.Work; else -> Icons.Filled.AddLocationAlt }, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium)
                    Text("${p.radiusM} m radius", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        item {
            Spacer(Modifier.height(16.dp))
            if (coord == null) {
                Text("The car's position isn't known yet. Open the Location screen once, then come back to save a place.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text("Uses where the car is parked right now.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                ActionButton(if (places.any { it.kind == "home" }) "Move home here" else "Set home here", Icons.Filled.Home, primary = places.none { it.kind == "home" }) { saveHere("home", "Home") }
                Spacer(Modifier.height(8.dp))
                ActionButton(if (places.any { it.kind == "work" }) "Move work here" else "Set work here", Icons.Filled.Work, primary = false) { saveHere("work", "Work") }
                Spacer(Modifier.height(8.dp))
                ActionButton("Add another place here", Icons.Filled.AddLocationAlt, primary = false) { naming = "custom" }
            }
            Text("Places are drawn as circles on the Location map.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
        }
        item {
            InsightSectionTitle("Alerts")
            SwitchRow("Arrived and left", "A notification each time the car crosses a place's edge", alerts, { alerts = it; Places.setAlertsEnabled(context, it) })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SwitchRow(
                "Watch for movement", if (armed) "On. One alert if the car moves more than 150 m, then it turns off." else "Turn on when you leave the car somewhere and don't plan to drive it.",
                armed, { on ->
                    if (on) { coord?.let { Places.armMoveWatch(context, it.lat, it.lon); armed = true } } else { Places.disarmMoveWatch(context); armed = false }
                },
                enabled = coord != null || armed
            )
        }
        item { InsightSectionTitle("Recent") }
        if (events.isEmpty()) item {
            Text("Nothing yet. Events appear as the car's position changes between status reads.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(events.take(30), key = { it.id.toString() + it.ts }) { e ->
            StatLine(
                when (e.type) { "arrived" -> "Arrived at ${e.placeName}"; "left" -> "Left ${e.placeName}"; else -> e.placeName },
                fmtDateTime(e.ts)
            )
        }
        item {
            Spacer(Modifier.height(24.dp))
            Text("Positions and events are kept only on this phone and are never uploaded.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            ActionButton("Delete location history", Icons.Filled.DeleteSweep, primary = false, enabled = !demo) { confirmPurge = true }
            SnackbarHost(snackbar)
        }
    }

    naming?.let {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = null }, title = { Text("Name this place") },
            text = { OutlinedTextField(name, { name = it.take(30) }, singleLine = true, label = { Text("Name") }) },
            confirmButton = { DialogButton(onClick = { if (name.isNotBlank()) saveHere("custom", name.trim()); naming = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { naming = null }) { Text("Cancel") } }
        )
    }
    editing?.let { p ->
        var radius by remember(p.id) { mutableFloatStateOf(p.radiusM.toFloat()) }
        AlertDialog(
            onDismissRequest = { editing = null }, title = { Text(p.name) },
            text = {
                Column {
                    Text("Radius ${radius.toInt()} m", style = MaterialTheme.typography.bodyLarge)
                    QuietSlider(radius, { radius = it }, 50f..500f, 8, "Radius, ${radius.toInt()} metres", Modifier.fillMaxWidth())
                }
            },
            confirmButton = { DialogButton(onClick = { Places.upsert(context, p.copy(radiusM = radius.toInt())); rev++; editing = null }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { Places.remove(context, p.id); rev++; editing = null }) { Text("Delete place") } }
        )
    }
    if (confirmPurge) AlertDialog(
        onDismissRequest = { confirmPurge = false }, title = { Text("Delete location history?") },
        text = { Text("This removes every saved position and arrival or leave event from this phone. Your places stay.") },
        confirmButton = { DialogButton(onClick = { insights.purgePlaces(); confirmPurge = false }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmPurge = false }) { Text("Cancel") } }
    )
}
