package com.bluedeck.ui.screens

import com.bluedeck.ui.components.DialogButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.models.resolveCapabilities
import com.bluedeck.ui.components.CommandStatusBanner
import com.bluedeck.ui.components.FreshnessLine
import com.bluedeck.ui.components.ToggleControlRow
import com.bluedeck.ui.components.statusFreshness
import com.bluedeck.ui.theme.*
import com.bluedeck.viewmodel.CommandStatus
import com.bluedeck.viewmodel.VehicleViewModel
import kotlinx.coroutines.delay

private val DeckMaxWidth = 560.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlsScreen(
    vehicleViewModel: VehicleViewModel,
    onNavigateBack: () -> Unit
) {
    val status by vehicleViewModel.vehicleStatus.collectAsStateWithLifecycle()
    val vehicle by vehicleViewModel.selectedVehicle.collectAsStateWithLifecycle()
    val commandState by vehicleViewModel.commandState.collectAsStateWithLifecycle()
    val statusError by vehicleViewModel.statusError.collectAsStateWithLifecycle()
    val isLoading by vehicleViewModel.isStatusLoading.collectAsStateWithLifecycle()
    val lastRefresh by vehicleViewModel.lastStatusRefresh.collectAsStateWithLifecycle(initialValue = 0L)
    val temperatureUnit by vehicleViewModel.temperatureUnit.collectAsStateWithLifecycle()
    val demoMode by vehicleViewModel.demoMode.collectAsStateWithLifecycle(initialValue = false)
    val isEV = vehicle?.isEV == true
    val caps = vehicle?.resolveCapabilities()
    val name = vehicle?.displayName ?: "this vehicle"
    var pendingConfirmation by remember { mutableStateOf<ControlsConfirmationRequest?>(null) }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000L); now = System.currentTimeMillis() } }
    val freshness = statusFreshness(status, lastRefresh, now)
    val age = freshness.age
    val stale = statusError != null && !isLoading

    val locked = status?.doorsLocked
    val climateOn = status?.airCtrlOn == true
    val engineOn = status?.engineStatus == true

    val statusDisplayTemp = status?.airTemp?.let { apiTemperatureToPreferredValue(it.value, it.unit, temperatureUnit) }
    var defrost by remember(climateOn) { mutableStateOf(if (climateOn) status?.defrost == true else false) }
    var heatedSteering by remember(climateOn) { mutableStateOf(if (climateOn) (status?.steerWheelHeat ?: 0) > 0 else false) }
    var displayTemp by remember(temperatureUnit) {
        mutableFloatStateOf((statusDisplayTemp ?: climateDisplayValueFromF("72", temperatureUnit)).toFloat())
    }
    LaunchedEffect(climateOn, statusDisplayTemp, temperatureUnit) {
        if (climateOn && statusDisplayTemp != null) displayTemp = statusDisplayTemp.toFloat()
    }
    val tRange = climateSliderRange(temperatureUnit)
    val tempLabel = "${displayTemp.toInt()}°$temperatureUnit"

    val lockAction = {
        pendingConfirmation = ControlsConfirmationRequest("Lock doors?", "Lock all doors on $name?", "Lock") { vehicleViewModel.lockDoors() }
    }
    val unlockAction = {
        pendingConfirmation = ControlsConfirmationRequest("Unlock doors?", "Unlock $name?", "Unlock", caution = true) { vehicleViewModel.unlockDoors() }
    }
    val climateAction = {
        pendingConfirmation = if (climateOn) {
            ControlsConfirmationRequest("Stop climate?", "Stop the current climate preconditioning session?", "Stop") { vehicleViewModel.stopClimate() }
        } else {
            val tempF = climateFahrenheitFromDisplay(displayTemp.toInt(), temperatureUnit).toString()
            val d = defrost
            val h = heatedSteering
            if (locked == false) {
                ControlsConfirmationRequest(
                    "Lock vehicle first?",
                    "Climate start requires the doors to be locked. Lock $name first, then start climate automatically.",
                    "Lock & start"
                ) { vehicleViewModel.lockThenStartClimate(tempF, d, h) }
            } else {
                ControlsConfirmationRequest(
                    "Start climate?",
                    buildString {
                        append("Start cabin climate at $tempLabel")
                        if (d) append(" with defrost")
                        if (h) append(" and heated steering wheel")
                        append("?")
                    },
                    "Start"
                ) { vehicleViewModel.startClimate(tempF, d, h) }
            }
        }
    }
    val engineAction = {
        pendingConfirmation = when {
            engineOn -> ControlsConfirmationRequest("Stop engine?", "Stop the remote-start session?", "Stop") { vehicleViewModel.stopEngine() }
            locked == false -> ControlsConfirmationRequest(
                "Lock vehicle first?",
                "Remote start requires the doors to be locked. Lock $name first, then start automatically.",
                "Lock & start"
            ) { vehicleViewModel.lockThenStartEngine() }
            else -> ControlsConfirmationRequest("Remote start?", "Remote start $name?", "Start") { vehicleViewModel.startEngine() }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Controls") },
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

            PullToRefreshBox(
                isRefreshing = isLoading,
                onRefresh = { vehicleViewModel.refreshStatus(forceFromServer = false) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.TopCenter
            ) {
            Column(
                modifier = Modifier
                    .widthIn(max = DeckMaxWidth)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                // ── State: what the car is doing, and how old that knowledge is ──
                val headline = when {
                    locked == null -> "Controls ready"
                    locked && climateOn -> "Locked, climate on"
                    locked -> "Locked"
                    else -> "Unlocked"
                }
                Text(
                    headline,
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }
                )
                Spacer(Modifier.height(4.dp))
                FreshnessLine(
                    age = age, verb = freshness.verb, stale = stale, loading = isLoading,
                    emptyText = "No data yet",
                    onRetry = { vehicleViewModel.refreshStatus(forceFromServer = false) }
                )

                Spacer(Modifier.height(24.dp))

                // ── The car, from above: it shows what the commands below act on ──
                status?.let { st -> if (isIoniq5Render(vehicle)) {
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        TopDownCar(
                            vehicle = vehicle, status = st, temperatureUnit = temperatureUnit,
                            compact = true, modifier = Modifier.width((236f * TOP_W / TOP_H).dp)
                        )
                    }
                } }
                // What is open or unlocked: the same list, in the same words, as Status.
                val open = status?.let { openingsAttention(it, carShown = isIoniq5Render(vehicle)) }.orEmpty()
                if (open.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    open.forEach { (icon, text) ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(icon, null, tint = AttentionColor, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(text, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // ── Commands: one row each; the right-hand word is what a tap will do ──
                CommandRow(
                    icon = if (locked == false) Icons.Filled.LockOpen else Icons.Filled.Lock,
                    title = "Doors",
                    detail = when (locked) { true -> "Locked"; false -> "Unlocked"; null -> "Unknown" },
                    action = if (locked == true) "Unlock" else "Lock",
                    onClick = if (locked == true) unlockAction else lockAction
                )
                CommandRow(
                    icon = Icons.Filled.AcUnit,
                    title = "Climate",
                    detail = if (climateOn) "On" + (statusDisplayTemp?.let { " · $it°$temperatureUnit" } ?: "") else "Off",
                    action = if (climateOn) "Stop" else "Start",
                    onClick = climateAction
                )
                if (!isEV) {
                    CommandRow(
                        icon = if (engineOn) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        title = "Engine",
                        detail = if (engineOn) "Running" else "Off",
                        action = if (engineOn) "Stop" else "Start",
                        onClick = engineAction
                    )
                }

                // ── Cabin settings: what the next climate start will use ──
                Spacer(Modifier.height(32.dp))
                Text(
                    if (climateOn) "Cabin" else "Next climate start",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { heading() }
                )
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        tempLabel,
                        style = MaterialTheme.typography.displayMedium,
                        modifier = Modifier.weight(1f).semantics { stateDescription = "Set to $tempLabel" }
                    )
                    IconButton(
                        onClick = { displayTemp = (displayTemp - 1f).coerceAtLeast(tRange.start) },
                        modifier = Modifier.size(56.dp)
                    ) { Icon(Icons.Filled.Remove, "Lower temperature", modifier = Modifier.size(28.dp)) }
                    IconButton(
                        onClick = { displayTemp = (displayTemp + 1f).coerceAtMost(tRange.endInclusive) },
                        modifier = Modifier.size(56.dp)
                    ) { Icon(Icons.Filled.Add, "Raise temperature", modifier = Modifier.size(28.dp)) }
                }
                Spacer(Modifier.height(12.dp))
                ToggleControlRow("Defrost", Icons.Filled.AcUnit, defrost) { defrost = it }
                if (caps?.showHeatedSteering != false) {
                    ToggleControlRow("Heated steering wheel", SteeringWheelIcon, heatedSteering) { heatedSteering = it }
                }
                if (demoMode) {
                    // Demo only: open things on the virtual car to see the Home screen react.
                    val dd = status?.doorOpenStatus
                    val driverOpen = dd?.frontLeft == 1 || dd?.backLeft == 1
                    val passOpen = dd?.frontRight == 1 || dd?.backRight == 1
                    val trunkOpen = status?.trunkOpenStatus == true
                    Spacer(Modifier.height(32.dp))
                    Text(
                        "Demo",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { heading() }
                    )
                    CommandRow(Icons.Filled.DoorFront, "Driver doors", if (driverOpen) "Open" else "Closed", if (driverOpen) "Close" else "Open") {
                        vehicleViewModel.demoSetOpenings(driver = !driverOpen)
                    }
                    CommandRow(Icons.Filled.DoorFront, "Passenger doors", if (passOpen) "Open" else "Closed", if (passOpen) "Close" else "Open") {
                        vehicleViewModel.demoSetOpenings(passenger = !passOpen)
                    }
                    CommandRow(Icons.Filled.Inventory2, "Trunk", if (trunkOpen) "Open" else "Closed", if (trunkOpen) "Close" else "Open") {
                        vehicleViewModel.demoSetOpenings(trunk = !trunkOpen)
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
            }
        }
    }

    pendingConfirmation?.let { request ->
        ControlsCommandConfirmationDialog(
            request = request,
            onDismiss = { pendingConfirmation = null },
            onConfirm = {
                pendingConfirmation = null
                request.action()
            }
        )
    }
}

/** One command: icon, name and state on the left, the verb a tap will perform on the right. */
@Composable
private fun CommandRow(
    icon: ImageVector,
    title: String,
    detail: String,
    action: String,
    warn: Boolean = false,
    onClick: () -> Unit
) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .clickable(role = Role.Button, onClickLabel = action, onClick = onClick)
                .semantics(mergeDescendants = true) { contentDescription = "$title, $detail. $action" },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, modifier = Modifier.size(24.dp), tint = if (warn) AttentionColor else MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    detail, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    color = if (warn) AttentionColor else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(action, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

private data class ControlsConfirmationRequest(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val caution: Boolean = false,
    val action: () -> Unit
)

@Composable
private fun ControlsCommandConfirmationDialog(
    request: ControlsConfirmationRequest,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = if (request.caution) ({ Icon(Icons.Filled.Warning, contentDescription = null, tint = AttentionColor) }) else null,
        title = { Text(request.title) },
        text = { Text(request.message) },
        confirmButton = {
            DialogButton(onClick = onConfirm) { Text(request.confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
