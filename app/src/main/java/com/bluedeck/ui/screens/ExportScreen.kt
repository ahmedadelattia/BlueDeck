package com.bluedeck.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.insights.AbrpSender
import com.bluedeck.data.obd.ObdCsvExporter
import com.bluedeck.ui.components.ActionButton
import com.bluedeck.viewmodel.InsightsViewModel

/** CSV and JSON export of trips, charging and 12V history, and the opt-in route planner push. */
@Composable
fun ExportScreen(onNavigateBack: () -> Unit, insights: InsightsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val trips by insights.trips.collectAsStateWithLifecycle()
    val charges by insights.charges.collectAsStateWithLifecycle()
    val parked by insights.parked.collectAsStateWithLifecycle()
    val exporter = remember { ObdCsvExporter() }

    fun share(name: String, mime: String, content: String) {
        val file = exporter.writeToCache(context.cacheDir, name, content)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Export"))
    }

    var abrpOn by remember { mutableStateOf(AbrpSender.enabled(context)) }
    var key by remember { mutableStateOf(AbrpSender.apiKey(context)) }
    var token by remember { mutableStateOf(AbrpSender.token(context)) }

    InsightScreen("Export and route planner", onNavigateBack) {
        item { InsightHeader("Take your data with you", "Files are built on this phone and shared through the system sheet. Locations are never included.") }
        item {
            ActionButton("Trips, CSV (${trips.size})", Icons.Filled.Share, primary = false, enabled = trips.isNotEmpty()) { share("bluedeck-trips.csv", "text/csv", exporter.buildTripsCsv(trips)) }
            Spacer(Modifier.height(8.dp))
            ActionButton("Charging sessions, CSV (${charges.size})", Icons.Filled.Share, primary = false, enabled = charges.isNotEmpty()) { share("bluedeck-charging.csv", "text/csv", exporter.buildChargesCsv(charges)) }
            Spacer(Modifier.height(8.dp))
            ActionButton("12V and battery history, CSV (${parked.size})", Icons.Filled.Share, primary = false, enabled = parked.isNotEmpty()) { share("bluedeck-parked.csv", "text/csv", exporter.buildParkedCsv(parked)) }
            Spacer(Modifier.height(8.dp))
            ActionButton("Everything, JSON", Icons.Filled.Share, primary = false, enabled = trips.isNotEmpty() || charges.isNotEmpty() || parked.isNotEmpty()) { share("bluedeck-export.json", "application/json", exporter.buildJson(trips, charges, parked)) }
            Text("OBD session logs export from OBD logs.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
        }
        item {
            InsightSectionTitle("A Better Routeplanner")
            SwitchRow("Send my car's state to ABRP", "Off by default. Sends charge level, charging state, odometer, range and position, using your own token.", abrpOn, { abrpOn = it; AbrpSender.setEnabled(context, it) })
            OutlinedTextField(key, { key = it; AbrpSender.setCredentials(context, key, token) }, label = { Text("ABRP API key") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            OutlinedTextField(token, { token = it; AbrpSender.setCredentials(context, key, token) }, label = { Text("ABRP user token") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            Text(
                "The token comes from ABRP's Live Data setup screen. The API key is issued by Iternio on request. Updates go out whenever BlueDeck reads the car's saved status (every 5 to 60 minutes), so this is for starting a route with the right charge, not live driving. Not tested against the live service." +
                    AbrpSender.lastResult(context).let { if (it.isBlank()) "" else " Last send: $it." },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp)
            )
        }
    }
}
