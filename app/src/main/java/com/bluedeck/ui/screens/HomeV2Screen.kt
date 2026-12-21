package com.bluedeck.ui.screens

import com.bluedeck.ui.components.DialogButton
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.bluedeck.data.models.EVStatus
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.models.resolveCapabilities
import com.bluedeck.ui.components.CommandStatusBanner
import com.bluedeck.ui.components.statusFreshness
import com.bluedeck.ui.theme.*
import com.bluedeck.viewmodel.CommandStatus
import com.bluedeck.viewmodel.VehicleViewModel
import kotlinx.coroutines.delay

private const val HOME_REFRESH_MS = 60_000L

private data class HomeConfirm(
    val title: String,
    val message: String,
    val confirmLabel: String,
    val action: () -> Unit
)

/**
 * Home v2: the car is the hero, state sits on it, the common actions are one tap, and every
 * destination is a row with live state in its subtitle. It refreshes from Hyundai's cached copy
 * once a minute (no car wake-up); "Ask the car" in the menu (confirmed) forces a live pull.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeV2Screen(
    vehicleViewModel: VehicleViewModel,
    onNavigateToControls: () -> Unit,
    onNavigateToClimate: () -> Unit,
    onNavigateToStatus: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToEVCharging: () -> Unit,
    onNavigateToLocation: () -> Unit,
    onNavigateToValetMode: () -> Unit,
    onNavigateToDriverProfiles: () -> Unit,
    onNavigateToSurroundView: () -> Unit,
    onNavigateToDigitalKey: () -> Unit,
    onNavigateToObd: () -> Unit,
    onNavigateToRecentCommands: () -> Unit,
    onNavigateToRemoteStart: () -> Unit,
    /** Unfolded layout: this is the left pane and Climate sits beside it, so its row is left out and the hero is sized for a narrow column. */
    twoPane: Boolean = false
) {
    androidx.compose.runtime.CompositionLocalProvider(LocalTwoPane provides twoPane) { HomeV2Body(
    vehicleViewModel, onNavigateToControls, onNavigateToClimate, onNavigateToStatus, onNavigateToSettings, onNavigateToEVCharging,
    onNavigateToLocation, onNavigateToValetMode, onNavigateToDriverProfiles, onNavigateToSurroundView, onNavigateToDigitalKey,
    onNavigateToObd, onNavigateToRecentCommands, onNavigateToRemoteStart, twoPane) }
}

internal val LocalTwoPane = androidx.compose.runtime.compositionLocalOf { false }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeV2Body(
    vehicleViewModel: VehicleViewModel,
    onNavigateToControls: () -> Unit,
    onNavigateToClimate: () -> Unit,
    onNavigateToStatus: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToEVCharging: () -> Unit,
    onNavigateToLocation: () -> Unit,
    onNavigateToValetMode: () -> Unit,
    onNavigateToDriverProfiles: () -> Unit,
    onNavigateToSurroundView: () -> Unit,
    onNavigateToDigitalKey: () -> Unit,
    onNavigateToObd: () -> Unit,
    onNavigateToRecentCommands: () -> Unit,
    onNavigateToRemoteStart: () -> Unit,
    twoPane: Boolean
) {
    val vehicles by vehicleViewModel.vehicles.collectAsStateWithLifecycle()
    val selectedVehicle by vehicleViewModel.selectedVehicle.collectAsStateWithLifecycle()
    val status by vehicleViewModel.vehicleStatus.collectAsStateWithLifecycle()
    val isLoading by vehicleViewModel.isStatusLoading.collectAsStateWithLifecycle()
    val commandState by vehicleViewModel.commandState.collectAsStateWithLifecycle()
    val temperatureUnit by vehicleViewModel.temperatureUnit.collectAsStateWithLifecycle()
    val distanceUnit by vehicleViewModel.distanceUnit.collectAsStateWithLifecycle()
    val region by vehicleViewModel.region.collectAsStateWithLifecycle()
    val demoMode by vehicleViewModel.demoMode.collectAsStateWithLifecycle()
    val featureCaps = remember(selectedVehicle, region) { selectedVehicle?.resolveCapabilities(region) }
    val context = LocalContext.current
    val vin = selectedVehicle?.vin
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current

    val lastRefresh by vehicleViewModel.lastStatusRefresh.collectAsStateWithLifecycle(initialValue = 0L)
    val statusError by vehicleViewModel.statusError.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000L); now = System.currentTimeMillis() } }
    val freshness = statusFreshness(status, lastRefresh, now)
    val age = freshness.age

    var pendingConfirmation by remember { mutableStateOf<HomeConfirm?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var showPaint by remember { mutableStateOf(false) }
    val customImageUri by vehicleViewModel.customDashboardImageUri.collectAsStateWithLifecycle()
    val commandHistory by vehicleViewModel.commandHistory.collectAsStateWithLifecycle()
    val showRecentCommands by vehicleViewModel.showRecentCommands.collectAsStateWithLifecycle()
    val imagePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: SecurityException) {
                // Some providers don't offer persistable access; the URI still works for this provider's permission window.
            }
            vehicleViewModel.setCustomDashboardImage(uri.toString())
        }
    }
    var paintOverride by remember(vin) { mutableStateOf(PaintPrefs.get(context, vin)) }

    LaunchedEffect(Unit) { vehicleViewModel.loadVehicles() }
    LaunchedEffect(vin) {
        if (vin == null) return@LaunchedEffect
        vehicleViewModel.refreshStatus(forceFromServer = false)
        // Keep reading Hyundai's copy only while the app is on screen, and slow down as the daily request budget runs low.
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                delay((HOME_REFRESH_MS * com.bluedeck.data.budget.RequestBudget.pollDelayFactor(context)).toLong())
                vehicleViewModel.refreshStatus(forceFromServer = false)
            }
        }
    }

    val vehicle = selectedVehicle
    val ev = status?.evStatus
    // A car that reports high-voltage battery data is an EV for Home, even if the model name or the
    // "energy console" capability flag says otherwise.
    val isEV = vehicle?.isEV == true || (ev != null && vehicle?.isPlugInHybrid != true)
    // Known from the vehicle record, so the charge icon and row are there from the first frame.
    // Hyundai's "energy console" capability flag is ignored here: a battery-electric car always charges.
    val showCharging = isEV
    val locked = status?.doorsLocked == true
    val climateOn = if (isEV) status?.airCtrlOn == true else status?.engineStatus == true
    val plugged = isEV && ev != null && ev.batteryPlugin != 0
    val charging = isEV && ev != null && (ev.batteryCharge || (ev.chargingPowerKw ?: 0.0) > 0.0)
    val vehicleName = vehicle?.displayName ?: "your vehicle"

    fun confirm(title: String, message: String, label: String, action: () -> Unit) {
        pendingConfirmation = HomeConfirm(title, message, label, action)
    }

    fun onLockTap() {
        if (locked) {
            confirm("Unlock doors?", "Unlock $vehicleName?", "Unlock") { vehicleViewModel.unlockDoors() }
        } else {
            confirm("Lock doors?", "Lock all doors on $vehicleName?", "Lock") { vehicleViewModel.lockDoors() }
        }
    }

    fun onClimateTap() {
        if (climateOn) {
            confirm(
                if (isEV) "Stop climate?" else "Stop engine?",
                if (isEV) "Stop cabin climate preconditioning for $vehicleName?" else "Stop the remote-start session for $vehicleName?",
                if (isEV) "Stop Climate" else "Stop"
            ) { vehicleViewModel.stopEngine() }
        } else if (status?.doorsLocked == false) {
            confirm(
                "Lock vehicle first?",
                "Climate/remote start requires the doors to be locked. Lock $vehicleName first, then start automatically.",
                "Lock & Start"
            ) { vehicleViewModel.lockThenStartEngine() }
        } else {
            confirm(
                if (isEV) "Start climate?" else "Remote start?",
                if (isEV) "Start cabin climate preconditioning for $vehicleName with your saved settings? Open Climate to change them." else "Remote start $vehicleName?",
                if (isEV) "Start Climate" else "Start"
            ) { vehicleViewModel.startEngine() }
        }
    }

    fun onChargeTap() {
        when {
            charging -> confirm("Stop charging?", "Ask $vehicleName to stop charging?", "Stop Charging") { vehicleViewModel.stopCharging() }
            plugged -> confirm(
                "Start charging?",
                "Ask $vehicleName to start charging? This only works if it is plugged in and able to accept charge.",
                "Start Charging"
            ) { vehicleViewModel.startCharging() }
            else -> onNavigateToEVCharging()
        }
    }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            AnimatedVisibility(visible = demoMode, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        "Demo mode — not connected to a vehicle",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
            AnimatedVisibility(
                visible = commandState.status != CommandStatus.IDLE,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                CommandStatusBanner(commandState = commandState, compact = true)
            }

            PullToRefreshBox(
                isRefreshing = isLoading,
                onRefresh = { vehicleViewModel.refreshStatus(forceFromServer = false) },
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter
            ) {
            LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxHeight(), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (statusError != null && !isLoading) {
                    item {
                        StaleBanner(
                            text = if (age != null) "Couldn't reach Hyundai. Showing data from $age." else "Couldn't reach Hyundai.",
                            onRetry = { vehicleViewModel.refreshStatus(forceFromServer = false) }
                        )
                    }
                }
                item {
                    HomeHeader(
                        vehicle = vehicle,
                        status = status,
                        ev = ev,
                        isLoading = isLoading,
                        locked = locked,
                        plugged = plugged,
                        charging = charging,
                        distanceUnit = distanceUnit,
                        menuOpen = menuOpen,
                        onMenuOpen = { menuOpen = it },
                        multipleVehicles = vehicles.size > 1,
                        age = age,
                        ageVerb = freshness.verb,
                        onRefreshLive = {
                            confirm(
                                "Ask the car?",
                                "This wakes the car to get its state right now and uses a little of the 12V battery. BlueDeck already checks Hyundai's copy in the background, so only do this when you need it.",
                                "Ask the car"
                            ) { vehicleViewModel.refreshStatus(forceFromServer = true) }
                        },
                        onSwitchVehicle = { showPicker = true },
                        onPaint = { showPaint = true },
                        hasCustomImage = !customImageUri.isNullOrBlank(),
                        onCustomImage = { imagePicker.launch(arrayOf("image/*")) },
                        onResetImage = { vehicleViewModel.setCustomDashboardImage(null) },
                        onSettings = onNavigateToSettings
                    )
                }
                item {
                    HeroCar(
                        vehicle = vehicle,
                        plugged = plugged,
                        charging = charging,
                        paintOverride = paintOverride,
                        customImageUri = customImageUri,
                        onChoosePaint = { showPaint = true },
                        live3d = true,
                        status3d = status
                    )
                }
                item {
                    // The car turns toward whatever is open; this says what it is.
                    val msg = if (plugged) null else status?.let { openCarMessage(it, carShown = isIoniq5Render(vehicle) && customImageUri.isNullOrBlank()) }
                    Column(Modifier.fillMaxWidth()) { AnimatedVisibility(visible = msg != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                        var shown by remember { mutableStateOf(msg) }
                        if (msg != null) shown = msg
                        shown?.let { (icon, text) ->
                            Box(Modifier.fillMaxWidth().padding(bottom = 12.dp), contentAlignment = Alignment.Center) {
                                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                                    Row(
                                        Modifier.height(36.dp).padding(horizontal = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                }
                            }
                        }
                    } }
                }
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        QuickAction(
                            Modifier.weight(1f),
                            icon = if (locked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                            label = if (locked) "Locked" else "Unlocked",
                            tint = if (locked) MaterialTheme.colorScheme.onSurface else AttentionColor,
                            glow = false,
                            stateText = if (locked) "Doors locked, tap to unlock" else "Doors unlocked, tap to lock",
                            onClick = ::onLockTap
                        )
                        QuickAction(
                            Modifier.weight(1f),
                            icon = if (isEV) Icons.Filled.Thermostat else Icons.Filled.PowerSettingsNew,
                            label = when {
                                climateOn && isEV -> "Climate on"
                                climateOn -> "Engine on"
                                isEV -> "Climate"
                                else -> "Start"
                            },
                            tint = if (climateOn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            glow = climateOn,
                            stateText = if (climateOn) "On, tap to stop" else "Off, tap to start",
                            onClick = ::onClimateTap
                        )
                        if (showCharging) {
                            QuickAction(
                                Modifier.weight(1f),
                                icon = Icons.Filled.EvStation,
                                label = when {
                                    charging -> "Charging"
                                    plugged -> "Plugged in"
                                    else -> "Charge"
                                },
                                tint = if (charging) ChargingGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                glow = charging,
                                stateText = when {
                                    charging -> "Charging, tap to stop"
                                    plugged -> "Plugged in, tap to start charging"
                                    else -> "Not plugged in"
                                },
                                onClick = ::onChargeTap
                            )
                        }
                        if (featureCaps?.showLocation != false) {
                            QuickAction(
                                Modifier.weight(1f),
                                icon = Icons.Filled.LocationOn,
                                label = "Find car",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                glow = false,
                                stateText = "Find car",
                                onClick = onNavigateToLocation
                            )
                        }
                    }
                }
                if (plugged && ev != null) {
                    item {
                        ChargeLimitCard(
                            ev = ev,
                            charging = charging,
                            onSetLimit = { limit ->
                                confirm(
                                    "Set charge limit?",
                                    "Set the AC charge limit on $vehicleName to $limit%? The DC limit stays at ${ev.dcChargeTarget ?: 80}%.",
                                    "Set Limit"
                                ) { vehicleViewModel.setChargeTarget(limit, ev.dcChargeTarget ?: 80) }
                            }
                        )
                    }
                }
                item {
                    Column(Modifier.padding(top = 8.dp)) {
                        HomeRow(
                            Icons.Filled.DirectionsCar, "Controls",
                            if (status == null) null else if (locked) "Locked" else "Unlocked",
                            onNavigateToControls
                        )
                        if (!twoPane) HomeRow(
                            Icons.Filled.Thermostat, "Climate",
                            climateSubtitle(status, climateOn, temperatureUnit),
                            onNavigateToClimate
                        )
                        if (showCharging) {
                            HomeRow(
                                Icons.Filled.EvStation, "Charging",
                                chargeSubtitle(ev, plugged, charging, distanceUnit),
                                onNavigateToEVCharging
                            )
                        }
                        if (featureCaps?.showLocation != false) {
                            HomeRow(Icons.Filled.LocationOn, "Location", "Find your car", onNavigateToLocation)
                        }
                        HomeRow(Icons.Filled.PhotoCamera, "Views", "Surround view snapshots", onNavigateToSurroundView)
                        HomeRow(Icons.Filled.FactCheck, "Vehicle status", "Doors, tires, battery and more", onNavigateToStatus)
                    }
                }
                item {
                    Text(
                        "More",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 4.dp)
                    )
                    if (featureCaps?.showValetMode == true) {
                        HomeRow(Icons.Filled.Security, "Valet mode", null, onNavigateToValetMode)
                    }
                    HomeRow(Icons.Filled.People, "Driver profiles", null, onNavigateToDriverProfiles)
                    if (featureCaps?.showDigitalKey != false) {
                        HomeRow(Icons.Filled.Key, "Digital key", null, onNavigateToDigitalKey)
                    }
                    val insightsNav = com.bluedeck.ui.car3d.LocalCarNav.current
                    if (isEV) HomeRow(Icons.Filled.Insights, "Insights", "Trips, charging, battery and places") { insightsNav?.navigate("insights") }
                    HomeRow(Icons.Filled.Speed, "OBD logs", null, onNavigateToObd)
                    HomeRow(
                        Icons.Filled.PlayCircle,
                        if (isEV) "Climate start settings" else "Remote start settings",
                        null, onNavigateToRemoteStart
                    )
                    if (showRecentCommands) {
                        HomeRow(
                            Icons.Filled.History, "Recent commands",
                            commandHistory.firstOrNull()?.let { "${it.title} · ${formatCommandTime(it.timestampMillis)}" } ?: "No commands yet",
                            onNavigateToRecentCommands
                        )
                    }
                }
            }
            }
        }

        if (showPicker) {
            VehiclePickerDialog(
                vehicles = vehicles,
                selectedVin = vehicle?.vin,
                onSelect = {
                    vehicleViewModel.selectVehicle(it)
                    showPicker = false
                },
                onDismiss = { showPicker = false }
            )
        }
        if (showPaint) {
            PaintDialog(
                vehicle = vehicle,
                current = paintOverride,
                onPick = { choice ->
                    PaintPrefs.set(context, vin, choice)
                    paintOverride = choice
                    showPaint = false
                },
                onDismiss = { showPaint = false }
            )
        }
        pendingConfirmation?.let { request ->
            AlertDialog(
                onDismissRequest = { pendingConfirmation = null },
                title = { Text(request.title) },
                text = { Text(request.message) },
                confirmButton = {
                    DialogButton(onClick = {
                        pendingConfirmation = null
                        request.action()
                    }) { Text(request.confirmLabel) }
                },
                dismissButton = { TextButton(onClick = { pendingConfirmation = null }) { Text("Cancel") } }
            )
        }
    }
}

private fun climateSubtitle(status: VehicleStatusData?, climateOn: Boolean, unit: String): String? {
    if (status == null) return null
    if (!climateOn) return "Off · tap to set up"
    val temp = status.airTemp?.let { apiTemperatureToPreferredValue(it.value, it.unit, unit) }
    return listOfNotNull(
        "On",
        temp?.let { "$it°$unit" },
        if (status.steerWheelHeat > 0) "Wheel heat" else null
    ).joinToString(" · ")
}

private fun chargeSubtitle(ev: EVStatus?, plugged: Boolean, charging: Boolean, distanceUnit: String): String? {
    if (ev == null) return null
    val power = ev.chargingPowerKw?.takeIf { it > 0.0 }?.let { String.format(java.util.Locale.US, "%.1f kW", it) }
    val remaining = ev.remainChargeTime.firstOrNull()?.time?.takeIf { it.value > 0 }?.let {
        "~${it.value} ${if (it.unit == 1) "min" else "hr"} left"
    }
    return when {
        charging -> listOfNotNull("Charging", power, remaining).joinToString(" · ")
        ev.batteryPlugin == 4 -> "Paused"
        plugged -> "Plugged in · not charging"
        else -> "Not plugged in · ${formatDistanceFromMiles(ev.rangeMiles, distanceUnit)}"
    }
}

@Composable
private fun HomeHeader(
    vehicle: Vehicle?,
    status: VehicleStatusData?,
    ev: EVStatus?,
    isLoading: Boolean,
    locked: Boolean,
    plugged: Boolean,
    charging: Boolean,
    distanceUnit: String,
    menuOpen: Boolean,
    onMenuOpen: (Boolean) -> Unit,
    multipleVehicles: Boolean,
    age: String?,
    ageVerb: String,
    onRefreshLive: () -> Unit,
    onSwitchVehicle: () -> Unit,
    onPaint: () -> Unit,
    hasCustomImage: Boolean,
    onCustomImage: () -> Unit,
    onResetImage: () -> Unit,
    onSettings: () -> Unit
) {
    val level = ev?.batteryStatus ?: status?.normalizedFuelLevelPercent
    val rangeMiles = ev?.rangeMiles?.takeIf { it > 0.0 } ?: status?.fuelRangeMiles?.takeIf { it > 0.0 }
    val stateLine = if (status == null) null else listOfNotNull(
        if (locked) "Locked" else "Unlocked",
        when {
            charging -> "Charging"
            ev?.batteryPlugin == 4 -> "Charging paused"
            plugged -> "Plugged in"
            else -> null
        },
        age?.let { "${ageVerb.replaceFirstChar { c -> c.lowercase() }} $it" }
    ).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                vehicle?.displayName ?: "No vehicle",
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onBackground
            )
            if (status == null) {
                SkeletonBar(Modifier.padding(top = 10.dp).width(140.dp).height(18.dp))
            }
            if (level != null || rangeMiles != null) {
                Row(
                    Modifier.padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (level != null) {
                        BatteryGlyph(level)
                        Text("$level%", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (level != null && rangeMiles != null) {
                        Text("·", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (rangeMiles != null) {
                        Text(
                            formatDistanceFromMiles(rangeMiles, distanceUnit),
                            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            if (stateLine != null) {
                Text(
                    stateLine, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                SkeletonBar(Modifier.padding(top = 8.dp).width(100.dp).height(14.dp))
            }
        }
        if (isLoading) {
            CircularProgressIndicator(Modifier.padding(14.dp).size(20.dp), strokeWidth = 2.dp)
        }
        Box {
            IconButton(onClick = { onMenuOpen(true) }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More options")
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenuOpen(false) }) {
                DropdownMenuItem(
                    text = { Text("Ask the car") },
                    leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                    onClick = { onMenuOpen(false); onRefreshLive() }
                )
                if (multipleVehicles) {
                    DropdownMenuItem(
                        text = { Text("Switch vehicle") },
                        leadingIcon = { Icon(Icons.Filled.SwapHoriz, null) },
                        onClick = { onMenuOpen(false); onSwitchVehicle() }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Vehicle paint") },
                    leadingIcon = { Icon(Icons.Filled.Palette, null) },
                    onClick = { onMenuOpen(false); onPaint() }
                )
                DropdownMenuItem(
                    text = { Text(if (hasCustomImage) "Change custom image" else "Custom image") },
                    leadingIcon = { Icon(Icons.Filled.PhotoCamera, null) },
                    onClick = { onMenuOpen(false); onCustomImage() }
                )
                if (hasCustomImage) {
                    DropdownMenuItem(
                        text = { Text("Reset to vehicle image") },
                        leadingIcon = { Icon(Icons.Filled.Restore, null) },
                        onClick = { onMenuOpen(false); onResetImage() }
                    )
                }
                DropdownMenuItem(
                    text = { Text("Settings") },
                    leadingIcon = { Icon(Icons.Filled.Settings, null) },
                    onClick = { onMenuOpen(false); onSettings() }
                )
            }
        }
    }
}

@Composable
private fun BatteryGlyph(level: Int) {
    val fill = if (level <= 15) ErrorRed else ChargingGreen
    val outline = MaterialTheme.colorScheme.onSurfaceVariant
    Box(
        Modifier.size(width = 26.dp, height = 12.dp)
            .border(1.5.dp, outline, RoundedCornerShape(3.dp))
            .padding(1.5.dp)
    ) {
        Box(
            Modifier.fillMaxHeight().fillMaxWidth(level.coerceIn(0, 100) / 100f)
                .clip(RoundedCornerShape(1.dp)).background(fill)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HeroCar(
    vehicle: Vehicle?,
    plugged: Boolean,
    charging: Boolean,
    paintOverride: String?,
    onChoosePaint: (() -> Unit)?,
    customImageUri: String? = null,
    // when given (Home), the Ioniq 5 is the live 3D car: handles, doors and trunk follow it
    live3d: Boolean = false,
    // always show the port side with the mock charger (the Charging screen)
    portView: Boolean = false,
    status3d: com.bluedeck.data.models.VehicleStatusData? = null
) {
    val context = LocalContext.current
    val ioniq5 = isIoniq5Render(vehicle)
    val photo = photoPaintFor(vehicle, paintOverride)
    val target = resolvePaint(vehicle, paintOverride)
    val bitmap by produceState<ImageBitmap?>(initialValue = null, ioniq5, photo, target) {
        value = if (ioniq5 && photo == null) ioniq5Render(context, target) else null
    }
    val animationsOn = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
    // Only run the infinite pulse while actually charging; otherwise it recomposes every frame for nothing.
    val glow = if (charging && animationsOn) {
        val pulse by rememberInfiniteTransition(label = "cable").animateFloat(
            initialValue = 0.55f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Reverse),
            label = "pulse"
        )
        pulse
    } else 1f
    val cableAlpha = if (charging) 1f else 0.45f
    // The cable draws itself in when the car is plugged in (and retracts when unplugged).
    val plugProgress by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (plugged) 1f else 0f,
        animationSpec = if (animationsOn) tween(1100, easing = androidx.compose.animation.core.FastOutSlowInEasing) else tween(0),
        label = "plugIn"
    )
    // A photo the user picked replaces the vehicle image. If it can't be read (permission revoked, file
    // moved) this stays null and the normal vehicle image is shown instead.
    val customBitmap by produceState<ImageBitmap?>(initialValue = null, customImageUri) {
        value = if (customImageUri.isNullOrBlank()) null else withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { decodeSampledImage(context, android.net.Uri.parse(customImageUri), 1600) }.getOrNull()
        }
    }
    val description = "${vehicle?.displayName ?: "Vehicle"} image." + if (onChoosePaint != null) " Long press to change paint." else ""

    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxWidth().height(if (!LocalTwoPane.current && androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600) 280.dp else 236.dp)
            .then(if (onChoosePaint != null) Modifier.combinedClickable(onClick = {}, onLongClick = onChoosePaint) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        val use3d = ioniq5 && live3d && customImageUri.isNullOrBlank() && !com.bluedeck.ui.car3d.Car3DHost.gaveUp
        // The 3D car is one shared overlay; this is only its marker. Until the page is ready (or if it never is),
        // the photo/render below shows instead, so the car area is never blank.
        if (use3d) {
            com.bluedeck.ui.car3d.Car3DView(
                com.bluedeck.ui.car3d.Car3DConfig(view = if (portView) "charge" else "hero", paint = target ?: 0xFF254A9E.toInt()),
                status3d,
                Modifier.fillMaxSize().semantics { contentDescription = description }
            )
        }
        when {
            use3d && com.bluedeck.ui.car3d.Car3DHost.ready -> Unit
            customBitmap != null -> Image(
                bitmap = customBitmap!!,
                contentDescription = description,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth(0.86f).fillMaxHeight().padding(vertical = 8.dp)
            )
            photo != null -> Image(
                painter = painterResource(id = photo.res),
                contentDescription = description,
                contentScale = ContentScale.Fit,
                modifier = Modifier.width(minOf(maxWidth * 0.86f, 212.dp * (PHOTO_W / PHOTO_H))).aspectRatio(PHOTO_W / PHOTO_H)
                    .drawWithContent {
                        drawContent()
                        if (plugProgress > 0f) {
                            val sc = size.width / PHOTO_W
                            drawChargeCable(sc, Offset(PHOTO_PORT_X * sc, PHOTO_PORT_Y * sc), cableAlpha, glow, plugProgress)
                        }
                    }
            )
            ioniq5 -> if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = description,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.width(minOf(maxWidth * 0.86f, 212.dp * (RENDER_W / RENDER_H))).aspectRatio(RENDER_W / RENDER_H)
                        .drawWithContent {
                            drawContent()
                            if (plugProgress > 0f) {
                                val sc = size.width / RENDER_W
                                drawChargeCable(sc, Offset(50f * sc, 164f * sc), cableAlpha, glow, plugProgress)
                            }
                        }
                )
            }
            // Vehicle not loaded yet: show nothing rather than the stock picture, which would
            // flash and then be swapped for the real render.
            vehicle == null -> Unit
            else -> Image(
                painter = painterResource(id = vehicleImageResource(vehicle)),
                contentDescription = vehicle?.let { "${it.displayName} image" } ?: "Vehicle image",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth(0.86f).fillMaxHeight(0.8f)
            )
        }
    }
}

/** Charge cable hanging from the rear-passenger-side port; shape is in render pixels relative to the port. */
private fun DrawScope.drawChargeCable(s: Float, port: Offset, alpha: Float, glow: Float, progress: Float = 1f) {
    fun p(dx: Float, dy: Float) = Offset(port.x + dx * s, port.y + dy * s)
    val full = Path().apply {
        moveTo(port.x, port.y)
        p(-16f, 14f).let { a -> p(-38f, 58f).let { b -> p(-42f, 110f).let { c -> cubicTo(a.x, a.y, b.x, b.y, c.x, c.y) } } }
        p(-46f, 162f).let { a -> p(-68f, 198f).let { b -> p(-114f, 230f).let { c -> cubicTo(a.x, a.y, b.x, b.y, c.x, c.y) } } }
        p(-160f, 262f).let { a -> p(-162f, 260f).let { b -> p(-196f, 270f).let { c -> cubicTo(a.x, a.y, b.x, b.y, c.x, c.y) } } }
    }
    val path = if (progress >= 1f) full else {
        val m = androidx.compose.ui.graphics.PathMeasure().apply { setPath(full, false) }
        Path().also { m.getSegment(0f, m.length * progress, it, true) }
    }
    val start = Offset(port.x, 0f)
    val end = Offset(port.x - 196f * s, 0f)
    drawPath(
        path,
        Brush.linearGradient(listOf(ChargingDark.copy(alpha = 0.35f * alpha * glow), Color.Transparent), start, end),
        style = Stroke(width = 16f * s, cap = StrokeCap.Round)
    )
    drawPath(
        path,
        Brush.linearGradient(listOf(ChargingDark.copy(alpha = alpha), ChargingDark.copy(alpha = 0f)), start, end),
        style = Stroke(width = 7f * s, cap = StrokeCap.Round)
    )
    drawCircle(ChargingDark.copy(alpha = 0.45f * alpha * glow * progress), radius = 16f * s, center = port)
    drawCircle(ChargingDark.copy(alpha = alpha), radius = 5f * s, center = port)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuickAction(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    tint: Color,
    glow: Boolean,
    stateText: String,
    onClick: () -> Unit
) {
    // The outer Box takes the Row weight; the tooltip fills it. Passing the weight straight to
    // TooltipBox left the first icon at full width and squeezed the others to zero.
    Box(modifier) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).semantics {
                contentDescription = label
                stateDescription = stateText
            },
            shape = RoundedCornerShape(16.dp),
            color = if (glow) tint.copy(alpha = 0.14f) else Color.Transparent
        ) {
            Box(Modifier.padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(28.dp))
            }
        }
    }
    }
}

/** One quiet line at the top of the list when the last refresh failed; the last known data stays visible. */
@Composable
private fun StaleBanner(text: String, onRetry: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
            Text(
                text, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 12.dp)
            )
            TextButton(onClick = onRetry) { Text("Retry") }
        }
    }
}

@Composable
private fun SkeletonBar(modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest))
}

@Composable
private fun ChargeLimitCard(ev: EVStatus, charging: Boolean, onSetLimit: (Int) -> Unit) {
    val reported = ev.acChargeTarget ?: ev.dcChargeTarget
    var draft by remember(reported) { mutableFloatStateOf((reported ?: 80).toFloat()) }
    val power = ev.chargingPowerKw?.takeIf { it > 0.0 }?.let { String.format(java.util.Locale.US, "%.1f kW", it) }
    val remaining = ev.remainChargeTime.firstOrNull()?.time?.takeIf { it.value > 0 }?.let {
        "~${it.value} ${if (it.unit == 1) "min" else "hr"} left"
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Charge limit", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    if (reported != null) "${draft.toInt()}%" else "Not reported",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium)
                )
            }
            Slider(
                value = draft,
                onValueChange = { raw -> draft = ((raw / 10f).toInt().coerceIn(5, 10) * 10f) },
                onValueChangeFinished = { if (reported != null && draft.toInt() != reported) onSetLimit(draft.toInt()) },
                valueRange = 50f..100f,
                steps = 4,
                enabled = reported != null,
                colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.onSurface, activeTrackColor = ChargingGreen)
            )
            Text(
                listOfNotNull("${ev.batteryStatus}%", if (charging) power else null, if (charging) remaining else null)
                    .joinToString(" · "),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HomeRow(icon: ImageVector, title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.outline, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun PaintDialog(
    vehicle: Vehicle?,
    current: String?,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    val reported = vehicle?.colorName?.takeIf { it.isNotBlank() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Vehicle paint") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Your car reports: ${reported ?: "no color"}." +
                        if (isIoniq5Render(vehicle)) "" else " Paint choices only apply to the Ioniq 5 picture.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                val matched = photoPaintFor(vehicle, null)
                PaintOption(
                    "Match my car" + (matched?.let { " (${it.name})" } ?: ""),
                    null, current == null
                ) { onPick(null) }
                if (isIoniq5Render(vehicle)) {
                    IONIQ5_PHOTOS.forEach { photo ->
                        val value = PHOTO_PREFIX + photo.key
                        PaintOption(photo.name, Color(photo.argb), current == value) { onPick(value) }
                    }
                }
                PaintOption("Original app picture", Color(0xFF254A9E), current == PaintPrefs.STOCK) { onPick(PaintPrefs.STOCK) }
                if (isIoniq5Render(vehicle)) {
                    val context = LocalContext.current
                    var interior by remember { mutableStateOf(InteriorPrefs.get(context, vehicle?.vin)) }
                    val reportedInterior = vehicle?.interiorColor?.takeIf { it.isNotBlank() }
                    Spacer(Modifier.height(12.dp))
                    Text("Interior (top-down view)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Your car reports: ${reportedInterior ?: "no interior color"}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    PaintOption(
                        "Match my car (${interiorFor(vehicle, null).name})", null, interior == null
                    ) { InteriorPrefs.set(context, vehicle?.vin, null); interior = null }
                    IONIQ5_INTERIORS.forEach { opt ->
                        val swatch = when (opt.key) { "green" -> Color(0xFF2F4A3E); "gray" -> Color(0xFFBDBDBD); else -> Color(0xFF1A1A1A) }
                        PaintOption(opt.name, swatch, interior == opt.key) {
                            InteriorPrefs.set(context, vehicle?.vin, opt.key); interior = opt.key
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
private fun PaintOption(label: String, color: Color?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier.size(24.dp).clip(CircleShape)
                .background(color ?: MaterialTheme.colorScheme.surfaceVariant)
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (color == null) Icon(Icons.Filled.AutoAwesome, null, modifier = Modifier.size(14.dp))
        }
        Text(label, Modifier.weight(1f))
        if (selected) Icon(Icons.Filled.Check, contentDescription = "Selected", modifier = Modifier.size(20.dp))
    }
}

/** Decodes an image from [uri], sampled down so its longest side is at most [maxSide] px. */
private fun decodeSampledImage(context: android.content.Context, uri: android.net.Uri, maxSide: Int): ImageBitmap? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
    val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    return context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }?.asImageBitmap()
}
