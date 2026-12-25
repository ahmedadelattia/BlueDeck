package com.bluedeck.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bluedeck.automation.WalkTrigger
import kotlin.math.roundToInt

private fun label(steps: Int, metric: Boolean): String {
    val meters = steps * WalkTrigger.METERS_PER_STEP
    val far = if (metric) "${meters.roundToInt()} m" else "${(meters * 3.281f / 10).roundToInt() * 10} ft"
    return "$steps steps, about $far"
}

private fun openAppPermissions(context: Context) {
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

/** How far to walk before the car locks. [timer] is the old delay, shown only when the phone can't measure walking. */
@Composable
internal fun WalkAwayTriggerRows(metric: Boolean, timer: @Composable () -> Unit) {
    val context = LocalContext.current
    var steps by remember { mutableIntStateOf(WalkTrigger.steps(context)) }
    var stepsAllowed by remember { mutableStateOf(WalkTrigger.stepsAllowed(context)) }
    var locationAllowed by remember { mutableStateOf(WalkTrigger.locationAllowed(context)) }
    var useLocation by remember { mutableStateOf(WalkTrigger.useLocation(context)) }
    var picking by remember { mutableStateOf(false) }
    val hasSensor = remember { WalkTrigger.hasStepSensor(context) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                stepsAllowed = WalkTrigger.stepsAllowed(context)
                locationAllowed = WalkTrigger.locationAllowed(context)
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val askSteps = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        stepsAllowed = WalkTrigger.stepsAllowed(context)
        // Refused for good: Android won't show the question again, so open the page where it can be changed.
        if (!ok) openAppPermissions(context)
    }
    val askBackground = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        locationAllowed = WalkTrigger.locationAllowed(context)
    }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] != true) openAppPermissions(context)
        else if (android.os.Build.VERSION.SDK_INT >= 29) askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }

    val measured = (hasSensor && stepsAllowed) || (useLocation && locationAllowed)
    if (hasSensor && !stepsAllowed) {
        SettingsRow(
            label = "Physical activity", value = "Allow",
            hint = "Needed to count your steps as you walk away. Until then the car locks on a timer.",
            onClick = { askSteps.launch(Manifest.permission.ACTIVITY_RECOGNITION) }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    if (measured) {
        SettingsRow(
            label = "Lock after walking", value = "$steps steps",
            hint = "Counted from when the car's Bluetooth drops: " + label(steps, metric),
            onClick = { picking = true }
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
    SwitchRow(
        label = "Also use location",
        hint = if (useLocation && !locationAllowed) "Not working yet: allow location \"All the time\". Tap to fix."
        else "Catches leaving without steps, such as pushing a cart. Used only after you leave the car, never saved.",
        checked = useLocation && locationAllowed,
        onChecked = { on ->
            useLocation = on
            WalkTrigger.setUseLocation(context, on)
            if (on && !locationAllowed) {
                askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }
    )
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    if (!measured) timer()

    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Lock after walking") },
            text = {
                Column {
                    WalkTrigger.CHOICES.forEach { choice ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected = choice == steps, role = Role.RadioButton,
                                onClick = { steps = choice; WalkTrigger.setSteps(context, choice); picking = false }
                            ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = choice == steps, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label(choice, metric), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } }
        )
    }
}
