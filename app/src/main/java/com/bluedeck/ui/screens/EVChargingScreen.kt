package com.bluedeck.ui.screens

import com.bluedeck.ui.components.DialogButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.models.CommandHistoryEntry
import com.bluedeck.ui.components.ActionButton
import com.bluedeck.ui.components.AskCarDialog
import com.bluedeck.ui.components.CommandStatusBanner
import com.bluedeck.ui.components.FreshnessLine
import com.bluedeck.ui.components.freshnessLabel
import com.bluedeck.ui.theme.*
import com.bluedeck.viewmodel.CommandStatus
import com.bluedeck.viewmodel.VehicleViewModel
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val ChargeMaxWidth = 560.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EVChargingScreen(
    vehicleViewModel: VehicleViewModel,
    onNavigateBack: () -> Unit
) {
    val status by vehicleViewModel.vehicleStatus.collectAsStateWithLifecycle()
    val evStatus = status?.evStatus
    val commandState by vehicleViewModel.commandState.collectAsStateWithLifecycle()
    val lastRefresh by vehicleViewModel.lastStatusRefresh.collectAsStateWithLifecycle(initialValue = 0L)
    val statusError by vehicleViewModel.statusError.collectAsStateWithLifecycle()
    val isLoading by vehicleViewModel.isStatusLoading.collectAsStateWithLifecycle()
    val vehicle by vehicleViewModel.selectedVehicle.collectAsStateWithLifecycle()
    val commandHistory by vehicleViewModel.commandHistory.collectAsStateWithLifecycle()
    val distanceUnit by vehicleViewModel.distanceUnit.collectAsStateWithLifecycle()
    val demoMode by vehicleViewModel.demoMode.collectAsStateWithLifecycle(initialValue = false)
    val evCommandHistory = commandHistory
        .filter { entry -> entry.title.contains("charge", ignoreCase = true) }
        .take(5)
    var pendingChargeAction by remember { mutableStateOf<String?>(null) }
    var askCar by remember { mutableStateOf(false) }
    if (askCar) AskCarDialog(onConfirm = { vehicleViewModel.refreshStatus(forceFromServer = true) }, onDismiss = { askCar = false })

    val reportedAcTarget = evStatus?.acChargeTarget
    val reportedDcTarget = evStatus?.dcChargeTarget
    val reportedTargets = evStatus?.reservChargeInfos?.targets.orEmpty()

    var acTarget by remember(reportedAcTarget) { mutableIntStateOf(reportedAcTarget ?: 80) }
    var dcTarget by remember(reportedDcTarget) { mutableIntStateOf(reportedDcTarget ?: 80) }
    var pendingTargetConfirm by remember { mutableStateOf(false) }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { vehicleViewModel.refreshCachedQuietly() } // Hyundai's copy; never wakes the car
    LaunchedEffect(Unit) { while (true) { delay(30_000L); now = System.currentTimeMillis() } }
    val age = if (lastRefresh > 0L) freshnessLabel(now - lastRefresh) else null
    val stale = statusError != null && !isLoading

    val charging = evStatus != null && (evStatus.batteryCharge || ((evStatus.chargingPowerKw ?: 0.0) > 0.0))
    val targetsChanged = evStatus != null && (acTarget != (reportedAcTarget ?: -1) || dcTarget != (reportedDcTarget ?: -1))

    pendingChargeAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingChargeAction = null },
            title = { Text(if (action == "start") "Start charging?" else "Stop charging?") },
            text = {
                Text(
                    if (action == "start") "Send the start charging command to the vehicle?"
                    else "Send the stop charging command to the vehicle?"
                )
            },
            confirmButton = {
                DialogButton(onClick = {
                    if (action == "start") vehicleViewModel.startCharging() else vehicleViewModel.stopCharging()
                    pendingChargeAction = null
                }) { Text(if (action == "start") "Start" else "Stop") }
            },
            dismissButton = { TextButton(onClick = { pendingChargeAction = null }) { Text("Cancel") } }
        )
    }

    if (pendingTargetConfirm) {
        AlertDialog(
            onDismissRequest = { pendingTargetConfirm = false },
            title = { Text("Set charge limits?") },
            text = { Text("Set AC charging to $acTarget% and DC fast charging to $dcTarget%?") },
            confirmButton = {
                DialogButton(onClick = {
                    vehicleViewModel.setChargeTarget(acTarget = acTarget, dcTarget = dcTarget)
                    pendingTargetConfirm = false
                }) { Text("Set limits") }
            },
            dismissButton = { TextButton(onClick = { pendingTargetConfirm = false }) { Text("Cancel") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Charging") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedVisibility(
                visible = commandState.status != CommandStatus.IDLE,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) { CommandStatusBanner(commandState = commandState, compact = true) }

            Column(
                modifier = Modifier
                    .widthIn(max = ChargeMaxWidth)
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                if (evStatus == null) {
                    Text("No battery data yet", style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (isLoading) "Checking…" else if (stale) "Couldn't reach Hyundai." else "Pull fresh status to see charging.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!isLoading) {
                        TextButton(onClick = { vehicleViewModel.refreshStatus(forceFromServer = false) }) { Text("Retry") }
                    }
                    return@Column
                }

                val level = evStatus.batteryStatus.coerceIn(0, 100)
                val plugged = evStatus.batteryPlugin != 0
                val remaining = evStatus.remainChargeTime.firstOrNull()?.time?.let { "~${it.value} ${if (it.unit == 1) "min" else "hr"} left" }
                val detail = if (charging) listOfNotNull(
                    evStatus.chargingSpeedLabel.takeUnless { it == "Unavailable from vehicle status" }, remaining
                ).joinToString(" · ") else ""

                // ── The car: the cable draws itself in when you plug in ──
                val ctx = androidx.compose.ui.platform.LocalContext.current
                HeroCar(
                    vehicle = vehicle,
                    plugged = plugged,
                    charging = charging,
                    paintOverride = PaintPrefs.get(ctx, vehicle?.vin),
                    onChoosePaint = null,
                    live3d = true,
                    portView = true,   // the 3D car turns to its port and shows the plug when plugged in
                    status3d = status
                )

                // ── Level and one status icon; words only say what the icon can't ──
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "$level%",
                        style = MaterialTheme.typography.displayMedium,
                        modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        formatDistanceFromMiles(evStatus.rangeMiles, distanceUnit),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                LevelBar(level = level, limit = reportedAcTarget, charging = charging)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val plugDesc = when {
                        charging -> "Charging"
                        plugged -> "Plugged in, not charging"
                        else -> "Not plugged in"
                    }
                    Icon(
                        when { charging -> Icons.Filled.Bolt; plugged -> Icons.Filled.Power; else -> Icons.Filled.PowerOff },
                        contentDescription = plugDesc,
                        tint = if (charging) ChargingGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                    if (detail.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Text(detail, style = MaterialTheme.typography.bodyMedium, color = ChargingGreen)
                    }
                    if (level <= 20 && !charging) {
                        Spacer(Modifier.width(16.dp))
                        Icon(
                            Icons.Filled.Warning,
                            contentDescription = if (level <= 10) "Critical battery" else "Low battery",
                            tint = if (level <= 10) ErrorRed else AttentionColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                FreshnessLine(
                    age = age, stale = stale, loading = isLoading,
                    onRetry = { vehicleViewModel.refreshStatus(forceFromServer = false) }
                )

                Spacer(Modifier.height(24.dp))
                ActionButton(
                    label = if (charging) "Stop charging" else "Start charging",
                    icon = if (charging) Icons.Filled.Stop else Icons.Filled.Bolt,
                    primary = !charging,
                    onClick = { pendingChargeAction = if (charging) "stop" else "start" }
                )
                if (demoMode) {
                    Spacer(Modifier.height(8.dp))
                    ActionButton(
                        label = if (plugged) "Unplug (demo)" else "Plug in (demo)",
                        icon = Icons.Filled.EvStation,
                        primary = false,
                        onClick = { vehicleViewModel.demoSetPlugged(!plugged) }
                    )
                }

                // ── Limits ──
                Spacer(Modifier.height(32.dp))
                SectionHeading("Charge limits")
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp)) {
                        LimitPicker("AC, home and public", acTarget) { acTarget = it }
                        Spacer(Modifier.height(12.dp))
                        LimitPicker("DC fast charging", dcTarget) { dcTarget = it }
                        AnimatedVisibility(visible = targetsChanged, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                            Column {
                                Spacer(Modifier.height(16.dp))
                                ActionButton(
                                    label = "Set AC $acTarget% / DC $dcTarget%",
                                    icon = Icons.Filled.Check,
                                    primary = true,
                                    onClick = { pendingTargetConfirm = true }
                                )
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (reportedAcTarget == null && reportedDcTarget == null)
                            "The car hasn't reported its limits yet."
                        else "Limits as last reported by the car.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { askCar = true }) { Text("Ask the car") }
                }

                // ── Details ──
                Spacer(Modifier.height(24.dp))
                SectionHeading("Details")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DetailRow(Icons.Filled.EvStation, "Plug", evStatus.plugStatusLabel)
                evStatus.chargingSpeedLabel.takeUnless { it == "Unavailable from vehicle status" }?.let {
                    DetailRow(Icons.Filled.Bolt, "Power", it)
                }
                DetailRow(
                    Icons.Filled.MeetingRoom, "Charge port",
                    when (evStatus.chargePortDoorOpen) { 0 -> "Closed"; 1 -> "Open"; else -> "—" }
                )
                if (evStatus.batteryPrecondition) DetailRow(Icons.Filled.DeviceThermostat, "Battery preconditioning", "Active")
                if (evStatus.dischargingLimit > 0) DetailRow(Icons.Filled.Power, "Discharge limit", "${evStatus.dischargingLimit}%")
                reportedTargets.forEach { target ->
                    val label = when (target.plugType) {
                        1 -> "Reported limit, AC"
                        0 -> "Reported limit, DC"
                        else -> "Reported limit, plug ${target.plugType}"
                    }
                    DetailRow(Icons.Filled.Tune, label, "${target.targetSoc}%")
                }

                if (evCommandHistory.isNotEmpty()) {
                    Spacer(Modifier.height(24.dp))
                    SectionHeading("Recent commands")
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    evCommandHistory.forEach { entry -> HistoryRow(entry) }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 8.dp).semantics { heading() }
    )
}

/** One thin bar: the fill is the battery, the tick is the AC limit. */
@Composable
private fun LevelBar(level: Int, limit: Int?, charging: Boolean) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = when {
        charging -> ChargingGreen
        level <= 10 -> ErrorRed
        else -> MaterialTheme.colorScheme.onSurface
    }
    val tick = MaterialTheme.colorScheme.onSurfaceVariant
    val alpha = 1f
    val desc = "Battery $level percent" + (limit?.let { ", AC limit $it percent" } ?: "")
    Canvas(
        Modifier.fillMaxWidth().height(14.dp).semantics { contentDescription = desc }
    ) {
        val r = CornerRadius(size.height / 2f, size.height / 2f)
        drawRoundRect(track, cornerRadius = r)
        val w = size.width * level / 100f
        if (w > 0f) drawRoundRect(fill.copy(alpha = alpha), size = Size(w.coerceAtLeast(size.height), size.height), cornerRadius = r)
        if (limit != null) {
            val x = size.width * limit / 100f
            drawLine(tick, Offset(x, -3.dp.toPx()), Offset(x, size.height + 3.dp.toPx()), strokeWidth = 2.dp.toPx())
        }
    }
}

/** A bar you drag. The car only accepts 50-100 in steps of 10, so it snaps to those as you go. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LimitPicker(label: String, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text("$selected%", style = MaterialTheme.typography.titleLarge)
    }
    val colors = SliderDefaults.colors(
        thumbColor = MaterialTheme.colorScheme.onSurface,
        activeTrackColor = ChargingGreen,
        inactiveTrackColor = ChargingGreen.copy(alpha = 0.28f),
        activeTickColor = Color.Transparent,
        inactiveTickColor = Color.Transparent
    )
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Slider(
        value = selected.toFloat(),
        onValueChange = { onSelect((it / 10f).toInt().coerceIn(5, 10) * 10) },
        valueRange = 50f..100f,
        steps = 4,
        colors = colors,
        interactionSource = interaction,
        modifier = Modifier.semantics { contentDescription = "$label limit" },
        thumb = {
            Box(
                Modifier.size(24.dp)
                    .background(MaterialTheme.colorScheme.onSurface, androidx.compose.foundation.shape.CircleShape)
            )
        },
        track = { state ->
            SliderDefaults.Track(
                sliderState = state, colors = colors,
                modifier = Modifier.height(5.dp),
                thumbTrackGapSize = 0.dp, trackInsideCornerSize = 0.dp,
                drawStopIndicator = null, drawTick = { _, _ -> }
            )
        }
    )
}

@Composable
private fun DetailRow(icon: ImageVector, label: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun HistoryRow(entry: CommandHistoryEntry) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (entry.successful) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
            contentDescription = if (entry.successful) "Succeeded" else "Failed",
            tint = if (entry.successful) ChargingGreen else ErrorRed,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.title, style = MaterialTheme.typography.bodyLarge)
            if (entry.detail.isNotBlank()) {
                Text(entry.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(formatShortTime(entry.timestampMillis), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

private fun formatShortTime(timestampMillis: Long): String {
    if (timestampMillis <= 0L) return "—"
    return SimpleDateFormat("h:mm a", Locale.US).format(Date(timestampMillis))
}
