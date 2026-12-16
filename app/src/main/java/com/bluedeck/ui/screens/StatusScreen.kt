package com.bluedeck.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.obd.ObdConnectionState
import com.bluedeck.data.models.*
import com.bluedeck.data.models.heatSupportState
import com.bluedeck.data.models.seatConfigFor
import com.bluedeck.data.models.toSupportState
import com.bluedeck.data.models.ventSupportState
import com.bluedeck.data.models.SupportState
import com.bluedeck.ui.theme.*
import com.bluedeck.viewmodel.ObdViewModel
import com.bluedeck.viewmodel.VehicleViewModel
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.bluedeck.ui.components.ActionButton
import com.bluedeck.ui.components.CommandStatusBanner
import com.bluedeck.ui.components.AskCarDialog
import com.bluedeck.ui.components.FreshnessLine
import com.bluedeck.ui.components.statusFreshness
import com.bluedeck.viewmodel.CommandStatus
import kotlinx.coroutines.delay

private data class AttentionItem(val icon: ImageVector, val text: String, val severe: Boolean = false)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusScreen(
    vehicleViewModel: VehicleViewModel,
    onNavigateBack: () -> Unit,
    obdViewModel: ObdViewModel = hiltViewModel()
) {
    val status by vehicleViewModel.vehicleStatus.collectAsStateWithLifecycle()
    val obdConnection by obdViewModel.connectionState.collectAsStateWithLifecycle()
    val obdSnapshot by obdViewModel.latestSnapshot.collectAsStateWithLifecycle()
    val selectedVehicle by vehicleViewModel.selectedVehicle.collectAsStateWithLifecycle()
    val commandState by vehicleViewModel.commandState.collectAsStateWithLifecycle()
    val statusError by vehicleViewModel.statusError.collectAsStateWithLifecycle()
    val isLoading by vehicleViewModel.isStatusLoading.collectAsStateWithLifecycle()
    val lastRefresh by vehicleViewModel.lastStatusRefresh.collectAsStateWithLifecycle(initialValue = 0L)
    val temperatureUnit by vehicleViewModel.temperatureUnit.collectAsStateWithLifecycle()
    val distanceUnit by vehicleViewModel.distanceUnit.collectAsStateWithLifecycle()
    val timeZoneMode by vehicleViewModel.timeZoneMode.collectAsStateWithLifecycle()
    val timeFormat by vehicleViewModel.timeFormat.collectAsStateWithLifecycle()

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000L); now = System.currentTimeMillis() } }
    val freshness = statusFreshness(status, lastRefresh, now)
    val age = freshness.age
    val stale = statusError != null && !isLoading
    var askCar by remember { mutableStateOf(false) }
    if (askCar) AskCarDialog(onConfirm = { vehicleViewModel.refreshStatus(true) }, onDismiss = { askCar = false })

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Status") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    IconButton(onClick = { askCar = true }) {
                        if (isLoading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Filled.Refresh, "Ask the car")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedVisibility(
                visible = commandState.status != CommandStatus.IDLE,
                enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()
            ) { CommandStatusBanner(commandState = commandState, compact = true) }

            val s = status
            if (s == null) {
                Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                ) {
                    Text("No status yet", style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.height(4.dp))
                    FreshnessLine(
                        age = age, verb = freshness.verb, stale = stale, loading = isLoading,
                        emptyText = "Ask the car for its current state.",
                        onRetry = { vehicleViewModel.refreshStatus(forceFromServer = false) }
                    )
                    Spacer(Modifier.height(20.dp))
                    ActionButton(
                        label = "Ask the car", icon = Icons.Filled.Refresh, primary = true,
                        enabled = !isLoading, loading = isLoading,
                        onClick = { askCar = true }
                    )
                }
                return@Column
            }
            val vehicle = selectedVehicle
            val ev = s.evStatus

            // ── What needs attention, computed once from the same fields the groups show ──
            val attention = buildList {
                openingsAttention(s, carShown = isIoniq5Render(selectedVehicle)).forEach { (icon, text) -> add(AttentionItem(icon, text)) }
                s.tirePressureLamp?.let { t ->
                    if (t.frontLeft == 1) add(AttentionItem(Icons.Filled.TireRepair, "Front left tire pressure low", true))
                    if (t.frontRight == 1) add(AttentionItem(Icons.Filled.TireRepair, "Front right tire pressure low", true))
                    if (t.rearLeft == 1) add(AttentionItem(Icons.Filled.TireRepair, "Rear left tire pressure low", true))
                    if (t.rearRight == 1) add(AttentionItem(Icons.Filled.TireRepair, "Rear right tire pressure low", true))
                }
                s.battery?.let { b ->
                    val th = b.batSignalReferenceValue?.warningThreshold ?: 0
                    if (th > 0 && b.batteryLevel <= th) add(AttentionItem(Icons.Filled.BatteryAlert, "12V battery low (${b.batteryLevel}%)", true))
                }
                if (ev != null && ev.batteryStatus <= 20 && !ev.batteryCharge) {
                    add(AttentionItem(Icons.Filled.BatteryAlert, "Battery at ${ev.batteryStatus}%", ev.batteryStatus <= 10))
                }
                if (s.lowFuelLight) add(AttentionItem(Icons.Filled.LocalGasStation, "Low fuel", true))
                if (s.washerFluidStatus) add(AttentionItem(Icons.Filled.WaterDrop, "Washer fluid low"))
                if (s.smartKeyBatteryWarning) add(AttentionItem(Icons.Filled.VpnKey, "Smart key battery low"))
            }

            PullToRefreshBox(
                isRefreshing = isLoading,
                onRefresh = { vehicleViewModel.refreshStatus(forceFromServer = false) },
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.TopCenter
            ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Spacer(Modifier.height(20.dp))
                Text(
                    when (attention.size) {
                        0 -> "All good"
                        1 -> "1 thing needs attention"
                        else -> "${attention.size} things need attention"
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }
                )
                Spacer(Modifier.height(4.dp))
                FreshnessLine(
                    age = age, verb = freshness.verb, stale = stale, loading = isLoading,
                    onRetry = { vehicleViewModel.refreshStatus(forceFromServer = false) }
                )

                if (attention.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    attention.forEach { item ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                item.icon, null,
                                tint = if (item.severe) ErrorRed else AttentionColor,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            Text(item.text, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }

                if (isIoniq5Render(vehicle)) {
                    Spacer(Modifier.height(24.dp))
                    TopDownCar(vehicle = vehicle, status = s, temperatureUnit = temperatureUnit)
                }
                Spacer(Modifier.height(if (isIoniq5Render(vehicle)) 24.dp else 28.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // ── Doors & windows ──
                val openCount = listOfNotNull(
                    s.doorOpenStatus?.let { d -> listOf(d.frontLeft, d.frontRight, d.backLeft, d.backRight).count { it == 1 } },
                    if (s.trunkOpenStatus) 1 else 0, if (s.hoodOpenStatus) 1 else 0,
                    if (s.windowOpenStatus?.anyOpen == true) 1 else 0
                ).sum()
                StatusGroup(
                    id = "doors", title = "Doors & windows",
                    summary = (if (s.doorsLocked) "Locked" else "Unlocked") + " · " + if (openCount == 0) "all closed" else "$openCount open",
                    startExpanded = openCount > 0,
                    tone = if (openCount > 0 || !s.doorsLocked) 1 else 0
                ) {
                    StatusRow(Icons.Filled.Lock, "Door locks", if (s.doorsLocked) "Locked" else "Unlocked", if (s.doorsLocked) MaterialTheme.colorScheme.onSurfaceVariant else AttentionColor)
                    s.doorOpenStatus?.let { d ->
                        StatusRow(Icons.Filled.DoorFront, "Front left door", openClosed(d.frontLeft == 1), openClosedColor(d.frontLeft == 1))
                        StatusRow(Icons.Filled.DoorFront, "Front right door", openClosed(d.frontRight == 1), openClosedColor(d.frontRight == 1))
                        StatusRow(Icons.Filled.DoorBack, "Rear left door", openClosed(d.backLeft == 1), openClosedColor(d.backLeft == 1))
                        StatusRow(Icons.Filled.DoorBack, "Rear right door", openClosed(d.backRight == 1), openClosedColor(d.backRight == 1))
                    }
                    StatusRow(Icons.Filled.Inventory2, "Trunk", openClosed(s.trunkOpenStatus), openClosedColor(s.trunkOpenStatus))
                    StatusRow(Icons.Filled.DirectionsCar, "Hood", openClosed(s.hoodOpenStatus), openClosedColor(s.hoodOpenStatus))
                    s.windowOpenStatus?.let { w ->
                        StatusRow(
                            Icons.Filled.Window, "Window levels",
                            if (w.anyOpen) "FL ${w.frontLeftLevel}% · FR ${w.frontRightLevel}% · RL ${w.rearLeftLevel}% · RR ${w.rearRightLevel}%" else "Closed",
                            openClosedColor(w.anyOpen)
                        )
                    }
                }

                // ── Tires ──
                if (s.tirePressureLamp != null || s.tirePressureStatus != null) {
                    val warn = s.tirePressureLamp
                    val psi = s.tirePressureStatus
                    val lowCount = listOf(warn?.frontLeft, warn?.frontRight, warn?.rearLeft, warn?.rearRight).count { it == 1 }
                    val psiValues = listOfNotNull(psi?.frontLeftPsi, psi?.frontRightPsi, psi?.rearLeftPsi, psi?.rearRightPsi).filter { it > 0 }
                    StatusGroup(
                        id = "tires", title = "Tires",
                        summary = (if (lowCount == 0) "OK" else "$lowCount low") +
                            (if (psiValues.isNotEmpty()) " · ${psiValues.min()}–${psiValues.max()} PSI" else ""),
                        startExpanded = lowCount > 0,
                        tone = if (lowCount > 0) 2 else 0
                    ) {
                        latestTireReadingTime(psi)?.let { StatusRow(Icons.Filled.Schedule, "Last read", formatHyundaiTimestamp(it, timeZoneMode, timeFormat), MaterialTheme.colorScheme.onSurfaceVariant) }
                        tireRow("Front left", warn?.frontLeft, psi?.frontLeftPsi)
                        tireRow("Front right", warn?.frontRight, psi?.frontRightPsi)
                        tireRow("Rear left", warn?.rearLeft, psi?.rearLeftPsi)
                        tireRow("Rear right", warn?.rearRight, psi?.rearRightPsi)
                    }
                }

                // ── Battery & charging ──
                if (ev != null) {
                    StatusGroup(
                        id = "battery", title = "Battery & charging",
                        summary = "${ev.batteryStatus}%" + (if (ev.rangeKm > 0) " · ${formatDistanceFromMiles(ev.rangeMiles, distanceUnit)}" else "") +
                            " · " + if (ev.batteryCharge) "Charging" else "Not charging",
                        tone = if (ev.batteryStatus <= 10 && !ev.batteryCharge) 2 else if (ev.batteryStatus <= 20 && !ev.batteryCharge) 1 else 0
                    ) {
                        StatusRow(Icons.Filled.BatteryFull, "Battery level", "${ev.batteryStatus}%", MaterialTheme.colorScheme.onSurfaceVariant)
                        StatusRow(Icons.Filled.EvStation, "Charging", if (ev.batteryCharge) "Yes" else "No", if (ev.batteryCharge) ChargingGreen else MaterialTheme.colorScheme.onSurfaceVariant)
                        StatusRow(Icons.Filled.Power, "Plug status", ev.plugStatusLabel, MaterialTheme.colorScheme.onSurfaceVariant)
                        if (ev.rangeKm > 0) StatusRow(Icons.Filled.Route, "EV range", formatDistanceFromMiles(ev.rangeMiles, distanceUnit), MaterialTheme.colorScheme.onSurfaceVariant)
                        StatusRow(Icons.Filled.MeetingRoom, "Charge port door", chargePortDoorLabel(ev.chargePortDoorOpen), MaterialTheme.colorScheme.onSurfaceVariant)
                        StatusRow(Icons.Filled.DeviceThermostat, "Battery preconditioning", if (ev.batteryPrecondition) "Active" else "Inactive", MaterialTheme.colorScheme.onSurfaceVariant)
                        val v2l = ev.batteryDisCharge || ev.batteryDisChargePlugin > 0
                        StatusRow(Icons.Filled.PowerInput, "V2L / discharge", if (v2l) "Active" else "Inactive", MaterialTheme.colorScheme.onSurfaceVariant)
                        if (ev.dischargingLimit > 0) StatusRow(Icons.Filled.Tune, "Discharge limit", "${ev.dischargingLimit}%", MaterialTheme.colorScheme.onSurfaceVariant)
                        val scheduledWindow = ev.reservChargeInfos?.chargeWindow
                        val offPeakWindow = ev.reservChargeInfos?.offPeakPowerInfo?.offPeakPowerTime1
                        scheduledWindow?.let { w -> StatusRow(Icons.Filled.Schedule, "Scheduled charge", "${formatScheduleTime(w.start?.time)} → ${formatScheduleTime(w.end?.time)}", MaterialTheme.colorScheme.onSurfaceVariant) }
                        offPeakWindow?.let { o -> StatusRow(Icons.Filled.Schedule, "Off-peak window", "${formatScheduleTime(o.startTime)} → ${formatScheduleTime(o.endTime)}", MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }

                // ── Fuel ──
                if (s.hasFuelTelemetryFor(vehicle)) {
                    StatusGroup(
                        id = "fuel", title = if (s.isPlugInHybridStatusFor(vehicle)) "Fuel (plug-in hybrid)" else "Fuel",
                        summary = listOfNotNull(
                            s.normalizedFuelLevelPercent?.let { "$it%" },
                            s.fuelRangeMiles.takeIf { it > 0.0 }?.let { formatDistanceFromMiles(it, distanceUnit) }
                        ).joinToString(" · ").ifBlank { "Reported" },
                        startExpanded = s.lowFuelLight,
                        tone = if (s.lowFuelLight) 2 else 0
                    ) {
                        s.normalizedFuelLevelPercent?.let { f ->
                            StatusRow(Icons.Filled.LocalGasStation, "Fuel level", "$f%", if (f <= 10 || s.lowFuelLight) ErrorRed else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (s.fuelRangeMiles > 0.0) StatusRow(Icons.Filled.Route, "Fuel range", formatDistanceFromMiles(s.fuelRangeMiles, distanceUnit), MaterialTheme.colorScheme.onSurfaceVariant)
                        if (s.lowFuelLight) StatusRow(Icons.Filled.Warning, "Low fuel warning", "On", ErrorRed)
                    }
                }

                // ── Climate & seats ──
                StatusGroup(
                    id = "climate", title = "Climate & seats",
                    summary = if (s.airCtrlOn) "On" + (s.airTemp?.let { " · " + apiTemperatureToPreferredLabel(it.value, it.unit, temperatureUnit) } ?: "") else "Off"
                ) {
                    StatusRow(Icons.Filled.AcUnit, "Climate control", onOff(s.airCtrlOn), onOffColor(s.airCtrlOn))
                    s.airTemp?.let { t -> StatusRow(Icons.Filled.Thermostat, "Set temperature", apiTemperatureToPreferredLabel(t.value, t.unit, temperatureUnit), MaterialTheme.colorScheme.onSurfaceVariant) }
                    StatusRow(Icons.Filled.AcUnit, "Defrost", onOff(s.defrost), onOffColor(s.defrost))
                    StatusRow(Icons.Filled.Waves, "Rear defroster", onOff(s.sideBackWindowHeat == 1), onOffColor(s.sideBackWindowHeat == 1))
                    StatusRow(SteeringWheelIcon, "Steering wheel heat", onOff(s.steerWheelHeat == 1), if (s.steerWheelHeat == 1) HeatColor else MaterialTheme.colorScheme.onSurfaceVariant)
                    val seats = s.seatHeaterVentInfo
                    val configs = vehicle?.seatConfigurations?.seatConfigs.orEmpty()
                    val seatList = listOf(
                        Triple("Driver", seats?.driverSeatHeatState, configs.seatConfigFor("1", "D", "DRIVER", "FRONT_LEFT", "FRONTLEFT", "FL")),
                        Triple("Passenger", seats?.passengerSeatHeatState, configs.seatConfigFor("2", "P", "PASSENGER", "FRONT_RIGHT", "FRONTRIGHT", "FR", "ASSISTANT")),
                        Triple("Rear left", seats?.rearLeftSeatHeatState, configs.seatConfigFor("3", "RL", "REAR_LEFT", "REARLEFT", "BACK_LEFT", "BACKLEFT", "LEFT_REAR", "LEFTREAR")),
                        Triple("Rear right", seats?.rearRightSeatHeatState, configs.seatConfigFor("4", "RR", "REAR_RIGHT", "REARRIGHT", "BACK_RIGHT", "BACKRIGHT", "RIGHT_REAR", "RIGHTREAR"))
                    )
                    if (seats == null) StatusRow(Icons.Filled.AirlineSeatReclineNormal, "Seat state", "Not reported", MaterialTheme.colorScheme.onSurfaceVariant)
                    seatList.forEach { (name, level, cfg) ->
                        if (level != null) StatusRow(Icons.Filled.AirlineSeatReclineNormal, "$name seat", seatLevelLabel(level), seatLevelColor(level))
                        StatusRow(Icons.Filled.AirlineSeatReclineNormal, "$name seat supports", seatSupportLabel(cfg), MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    s.evStatus?.reservChargeInfos?.let { reserv ->
                        val fatc = reserv.reservChargeInfo?.detail?.reservFatcSet ?: reserv.reserveChargeInfo2?.detail?.reservFatcSet
                        if (fatc != null) {
                            StatusRow(Icons.Filled.Schedule, "Scheduled climate", onOff(fatc.airCtrl > 0), onOffColor(fatc.airCtrl > 0))
                            StatusRow(Icons.Filled.AcUnit, "Scheduled defrost", onOff(fatc.defrost), onOffColor(fatc.defrost))
                            fatc.airTemp?.let { t -> StatusRow(Icons.Filled.Thermostat, "Scheduled temperature", t.value.ifBlank { "OFF" }, MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }

                // ── The vehicle itself ──
                StatusGroup(
                    id = "vehicle", title = "Vehicle",
                    summary = (if (s.engineStatus) "Engine running" else "Engine off") +
                        if (s.totalMileage > 0) " · ${formatOdometerFromMiles(s.totalMileage, distanceUnit)}" else "",
                    tone = if (s.washerFluidStatus || s.smartKeyBatteryWarning || (s.battery?.let { b -> (b.batSignalReferenceValue?.warningThreshold ?: 0).let { th -> th > 0 && b.batteryLevel <= th } } == true)) 1 else 0
                ) {
                    StatusRow(Icons.Filled.PowerSettingsNew, "Engine", if (s.engineStatus) "Running" else "Off", MaterialTheme.colorScheme.onSurfaceVariant)
                    StatusRow(Icons.Filled.Key, "Ignition", onOff(s.ignitionOn), onOffColor(s.ignitionOn))
                    if (s.totalMileage > 0) {
                        StatusRow(Icons.Filled.Speed, "Odometer", formatOdometerFromMiles(s.totalMileage, distanceUnit), MaterialTheme.colorScheme.onSurfaceVariant)
                        vehicle?.odometerUpdateDate?.takeIf { it.isNotBlank() }?.let { StatusRow(Icons.Filled.Schedule, "Odometer last read", formatOdometerTimestamp(it, timeZoneMode, timeFormat), MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (obdConnection == ObdConnectionState.LOGGING || obdConnection == ObdConnectionState.CONNECTED) {
                        obdSnapshot.auxVoltageV?.let { StatusRow(Icons.Filled.BatteryStd, "12V aux (OBD live)", String.format(Locale.US, "%.1f V", it), MaterialTheme.colorScheme.onSurface) }
                        obdSnapshot.tractionSohPercent?.let { StatusRow(Icons.Filled.HealthAndSafety, "Traction SOH (OBD live)", String.format(Locale.US, "%.1f%%", it), MaterialTheme.colorScheme.onSurface) }
                    }
                    s.battery?.let { b ->
                        StatusRow(Icons.Filled.BatteryStd, "12V battery", "${b.batteryLevel}%", MaterialTheme.colorScheme.onSurfaceVariant)
                        b.batSignalReferenceValue?.let { r -> if (r.warningThreshold > 0) StatusRow(Icons.Filled.BatteryAlert, "12V warning threshold", "${r.warningThreshold}%", MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    StatusRow(Icons.Filled.WaterDrop, "Washer fluid", if (s.washerFluidStatus) "Low" else "OK", if (s.washerFluidStatus) AttentionColor else MaterialTheme.colorScheme.onSurfaceVariant)
                    StatusRow(Icons.Filled.VpnKey, "Smart key battery", if (s.smartKeyBatteryWarning) "Low" else "OK", if (s.smartKeyBatteryWarning) AttentionColor else MaterialTheme.colorScheme.onSurfaceVariant)
                    s.lampWireStatus?.let { l ->
                        StatusRow(Icons.Filled.Highlight, "Head lamps", onOff(l.headLamp?.active == true), MaterialTheme.colorScheme.onSurfaceVariant)
                        StatusRow(Icons.Filled.StopCircle, "Brake lamps", onOff(l.stopLamp?.active == true), MaterialTheme.colorScheme.onSurfaceVariant)
                        StatusRow(Icons.Filled.SwapHoriz, "Turn signals", onOff(l.turnSignalLamp?.active == true), MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                // ── About this car ──
                vehicle?.let { v ->
                    val dim = MaterialTheme.colorScheme.onSurfaceVariant
                    StatusGroup(
                        id = "about", title = "About this car",
                        summary = listOf(v.modelYear, v.modelName.ifBlank { v.modelCode }).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Model, features, subscriptions" }
                    ) {
                        StatusRow(Icons.Filled.DirectionsCar, "Model", listOf(v.modelYear, v.modelName.ifBlank { v.modelCode }, v.hmaModel).filter { it.isNotBlank() }.joinToString(" ").ifBlank { "Not reported" }, dim)
                        StatusRow(Icons.Filled.Palette, "Exterior", listOf(v.colorName, v.sapColorCode).filter { it.isNotBlank() }.joinToString(" / ").ifBlank { "Not reported" }, dim)
                        StatusRow(Icons.Filled.EventSeat, "Interior", v.interiorColor.ifBlank { "Not reported" }, dim)
                        StatusRow(Icons.Filled.Dashboard, "Head unit", v.accessoryCode.ifBlank { "Not reported" }, dim)
                        StatusRow(Icons.Filled.Map, "Map provider", v.mapProvider.ifBlank { "Not reported" }, dim)
                        StatusRow(Icons.Filled.Tag, "Generation", v.generation.ifBlank { "Not reported" }, dim)
                        StatusRow(Icons.Filled.VerifiedUser, "Enrollment", v.bluelinkEnrollmentStatus.ifBlank { v.enrollmentStatus.ifBlank { "Not reported" } }, dim)
                        v.additionalDetails?.vehicleModemType?.takeIf { it.isNotBlank() }?.let { StatusRow(Icons.Filled.SettingsInputAntenna, "Modem", it, dim) }
                        v.additionalDetails?.let { d ->
                            StatusRow(Icons.Filled.Key, "Digital key", "Capable ${yesNoShort(d.digitalKeyCapable)} · Enrolled ${yesNoShort(d.digitalKeyEnrolled)}", dim)
                            StatusRow(Icons.Filled.PowerInput, "V2L", yesNo(d.v2lOption), capabilityColor(d.v2lOption))
                            StatusRow(Icons.Filled.Wifi, "Wi-Fi hotspot", yesNo(d.wifiHotspotCapable), capabilityColor(d.wifiHotspotCapable))
                            StatusRow(Icons.Filled.DeviceThermostat, "Battery preconditioning", capabilityOption(d.batteryPreconditioningOption), capabilityColor(d.batteryPreconditioningOption))
                            StatusRow(Icons.Filled.MeetingRoom, "Charge port door", yesNo(d.chargePortDoorOption), capabilityColor(d.chargePortDoorOption))
                            StatusRow(Icons.Filled.Inventory2, "Frunk", yesNo(d.frunkOption), capabilityColor(d.frunkOption))
                            StatusRow(Icons.Filled.EvStation, "NACS eligible", yesNo(d.nacsEligible), capabilityColor(d.nacsEligible))
                            StatusRow(Icons.Filled.Person, "Valet activation", yesNo(d.valetActivateCapable), capabilityColor(d.valetActivateCapable))
                            StatusRow(Icons.Filled.SystemUpdate, "Map OTA", yesNo(d.mapOtaPackage), capabilityColor(d.mapOtaPackage))
                            StatusRow(Icons.Filled.Route, "EV trip", yesNo(d.evTripCapable), capabilityColor(d.evTripCapable))
                            if (d.targetSocLevelMax > 0) StatusRow(Icons.Filled.BatteryChargingFull, "Max charge target", "${d.targetSocLevelMax}%", dim)
                        }
                        v.packageDetails.forEach { pkg ->
                            val name = pkg.displayCategory.substringBefore("||").ifBlank { pkg.packageType.ifBlank { "Package" } }
                            val st = listOf(pkg.subscriptionType, formatHyundaiDate(pkg.renewalDate).takeIf { it.isNotBlank() }?.let { "until $it" }.orEmpty())
                                .filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "Not reported" }
                            StatusRow(Icons.Filled.CardMembership, name, st, dim)
                        }
                    }
                }

                // ── Diagnostics: what the app and the API last said ──
                StatusGroup(
                    id = "diag", title = "Diagnostics",
                    summary = if (statusError != null) "Last refresh failed" else "Last refresh ok",
                    tone = if (statusError != null) 2 else 0
                ) {
                    val dim = MaterialTheme.colorScheme.onSurfaceVariant
                    StatusRow(Icons.Filled.Sync, "Status refresh", if (isLoading) "Refreshing" else "Loaded", dim)
                    statusError?.let { StatusRow(Icons.Filled.ErrorOutline, "Last status error", it, ErrorRed) }
                    StatusRow(Icons.Filled.History, "Last command", commandState.status.name.lowercase().replaceFirstChar { it.uppercase() }, commandStatusColor(commandState.status.name))
                    if (commandState.message.isNotBlank()) StatusRow(Icons.Filled.ChatBubbleOutline, "Command message", commandState.message, dim)
                    s.battery?.let { b ->
                        StatusRow(Icons.Filled.Tag, "12V battery state code", b.batteryState.toString(), dim)
                        StatusRow(Icons.Filled.Tune, "12V auto cut mode", b.powerAutoCutMode.toString(), dim)
                    }
                    s.location?.coord?.let { c ->
                        if (c.lat != 0.0 || c.lon != 0.0) {
                            StatusRow(Icons.Filled.Place, "Latitude", c.lat.toString(), dim)
                            StatusRow(Icons.Filled.Place, "Longitude", c.lon.toString(), dim)
                            if (s.location.heading != 0) StatusRow(Icons.Filled.Explore, "Heading", "${s.location.heading}°", dim)
                        }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
            }
        }
    }
}

private fun openClosed(open: Boolean) = if (open) "Open" else "Closed"

@Composable
private fun openClosedColor(open: Boolean): Color = if (open) AttentionColor else MaterialTheme.colorScheme.onSurfaceVariant

@Composable
private fun onOffColor(on: Boolean): Color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant

private fun seatSupportLabel(cfg: SeatConfig?): String {
    val heat = cfg.heatSupportState()
    val vent = cfg.ventSupportState()
    return when {
        heat == SupportState.SUPPORTED && vent == SupportState.SUPPORTED -> "Heat · Vent"
        heat == SupportState.SUPPORTED -> "Heat"
        vent == SupportState.SUPPORTED -> "Vent"
        heat == SupportState.NOT_REPORTED && vent == SupportState.NOT_REPORTED -> "Not reported"
        else -> "Neither"
    }
}

@Composable
private fun ColumnScope.tireRow(label: String, warningCode: Int?, psi: Int?) {
    val low = warningCode == 1
    val pressure = psi?.takeIf { it > 0 }?.let { "$it PSI" } ?: "No pressure reading"
    StatusRow(Icons.Filled.TireRepair, "$label tire", (if (low) "Low · " else "") + pressure, if (low) ErrorRed else MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A collapsible flat list: title and a one-line summary always visible, rows on demand. */
@Composable
private fun StatusGroup(
    id: String,
    title: String,
    summary: String,
    startExpanded: Boolean = false,
    tone: Int = 0, // 0 fine, 1 needs attention, 2 fault
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by rememberSaveable(id) { mutableStateOf(startExpanded) }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .clickable(role = Role.Button, onClickLabel = if (expanded) "Collapse $title" else "Expand $title") { expanded = !expanded }
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                val toneColor = when (tone) { 2 -> ErrorRed; 1 -> AttentionColor; else -> MaterialTheme.colorScheme.onSurfaceVariant }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (tone > 0) {
                        Icon(Icons.Filled.Warning, null, tint = toneColor, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(summary, style = MaterialTheme.typography.bodyMedium, color = toneColor)
                }
            }
            Icon(
                Icons.Filled.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.rotate(if (expanded) 180f else 0f)
            )
        }
        if (expanded) {
            Column(Modifier.padding(bottom = 8.dp), content = content)
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
fun StatusRow(icon: ImageVector, label: String, value: String, valueColor: Color) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
        val signal = valueColor == AttentionColor || valueColor == ErrorRed || valueColor == ChargingGreen || valueColor == HeatColor || valueColor == VentColor
        Icon(icon, null, tint = if (signal) valueColor else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp).size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodyLarge, color = valueColor, textAlign = TextAlign.End, modifier = Modifier.weight(1.2f))
    }
}

private fun onOff(value: Boolean): String = if (value) "On" else "Off"

private fun chargePortDoorLabel(code: Int): String = when (code) {
    0 -> "Closed / inactive (code 0)"
    1 -> "Open (code 1)"
    2 -> "Closed (code 2)"
    3 -> "Opening / closing (code 3)"
    -1 -> "Not reported"
    else -> "Code $code"
}

private fun formatHyundaiTimestamp(raw: String, timeZoneMode: String = "DEVICE", timeFormat: String = "12_HOUR"): String {
    if (raw.isBlank()) return raw
    val displayZone = resolveDisplayZone(timeZoneMode)
    val trimmed = raw.trim()
    return parseVehicleTimestamp(
        raw = trimmed,
        displayZone = displayZone,
        timeFormat = timeFormat,
        treatNaiveTimestampAsUtc = true
    ) ?: trimmed.removeSuffix("Z").replace('T', ' ').trim()
}

private fun formatOdometerTimestamp(raw: String, timeZoneMode: String = "DEVICE", timeFormat: String = "12_HOUR"): String {
    if (raw.isBlank()) return raw
    val displayZone = resolveDisplayZone(timeZoneMode)
    val trimmed = raw.trim()
    return parseVehicleTimestamp(
        raw = trimmed,
        displayZone = displayZone,
        timeFormat = timeFormat,
        treatNaiveTimestampAsUtc = false
    ) ?: trimmed.removeSuffix("Z").replace('T', ' ').trim()
}

private fun parseVehicleTimestamp(
    raw: String,
    displayZone: ZoneId,
    timeFormat: String,
    treatNaiveTimestampAsUtc: Boolean
): String? {
    val output = DateTimeFormatter.ofPattern(timestampPattern(timeFormat), Locale.US)
    val normalizedIso = raw.replace(' ', 'T')
    return runCatching {
        when {
            normalizedIso.endsWith("Z", ignoreCase = true) -> Instant.parse(normalizedIso.uppercase(Locale.US))
                .atZone(displayZone)
                .format(output)
            raw.contains(Regex("[+-]\\d{2}:?\\d{2}$")) -> ZonedDateTime.parse(normalizedIso)
                .withZoneSameInstant(displayZone)
                .format(output)
            else -> {
                val digits = raw.filter { it.isDigit() }
                if (digits.length < 12) return@runCatching null
                val padded = digits.padEnd(14, '0')
                val local = LocalDateTime.of(
                    padded.substring(0, 4).toInt(),
                    padded.substring(4, 6).toInt(),
                    padded.substring(6, 8).toInt(),
                    padded.substring(8, 10).toInt(),
                    padded.substring(10, 12).toInt(),
                    padded.substring(12, 14).toInt()
                )
                if (treatNaiveTimestampAsUtc) {
                    local.atZone(ZoneId.of("UTC")).withZoneSameInstant(displayZone).format(output)
                } else {
                    local.atZone(displayZone).format(output)
                }
            }
        }
    }.getOrNull()
}

private fun timestampPattern(timeFormat: String): String =
    if (timeFormat == "24_HOUR") "MMM d, yyyy HH:mm z" else "MMM d, yyyy h:mm a z"

private fun resolveDisplayZone(timeZoneMode: String): ZoneId = when (timeZoneMode) {
    "UTC" -> ZoneId.of("UTC")
    "AMERICA_NEW_YORK" -> ZoneId.of("America/New_York")
    "AMERICA_CHICAGO" -> ZoneId.of("America/Chicago")
    "AMERICA_DENVER" -> ZoneId.of("America/Denver")
    "AMERICA_LOS_ANGELES" -> ZoneId.of("America/Los_Angeles")
    "AMERICA_HALIFAX" -> ZoneId.of("America/Halifax")
    else -> ZoneId.systemDefault()
}

private fun formatScheduleTime(time: com.bluedeck.data.models.ScheduleTime?): String {
    val raw = time?.time.orEmpty().filter { it.isDigit() }
    if (raw.isBlank() || raw == "0000") return "Not set"
    val padded = raw.padStart(4, '0').takeLast(4)
    val hour = padded.take(2).toIntOrNull() ?: return raw
    val minute = padded.takeLast(2).toIntOrNull() ?: 0
    val suffix = if (hour >= 12) "PM" else "AM"
    val displayHour = when (val h = hour % 12) { 0 -> 12 else -> h }
    return String.format(java.util.Locale.US, "%d:%02d %s", displayHour, minute, suffix)
}

private fun String?.isSupportedFlag(): Boolean = toSupportState() == SupportState.SUPPORTED

private fun yesNo(raw: String): String = when (raw.trim().uppercase()) {
    "Y", "YES", "TRUE", "1" -> "Supported"
    "N", "NO", "FALSE", "0" -> "Not supported"
    "" -> "Not reported"
    else -> raw
}

private fun yesNoShort(raw: String): String = when (raw.trim().uppercase()) {
    "Y", "YES", "TRUE", "1" -> "Yes"
    "N", "NO", "FALSE", "0" -> "No"
    "" -> "—"
    else -> raw
}

private fun capabilityOption(raw: String): String = raw.ifBlank { "Not reported" }

@Composable
private fun capabilityColor(raw: String): Color = when (raw.trim().uppercase()) {
    "Y", "YES", "TRUE", "1", "2" -> MaterialTheme.colorScheme.onSurface
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}
private fun seatName(id: String): String = when (id) {
    "1" -> "Driver"
    "2" -> "Passenger"
    "3" -> "Rear Left"
    "4" -> "Rear Right"
    else -> "Seat $id"
}

private fun seatLevelLabel(level: Int): String = when (level) {
    0, 2 -> "Off"
    6 -> "Heat Low"
    7 -> "Heat Medium"
    8 -> "Heat High"
    3 -> "Vent Low"
    4 -> "Vent Medium"
    5 -> "Vent High"
    else -> "Unknown ($level)"
}

@Composable
private fun seatLevelColor(level: Int): Color = when (level) {
    0, 2 -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    6, 7, 8 -> HeatColor
    3, 4, 5 -> VentColor
    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
}

private fun supportedSeatLevelsLabel(raw: String): String {
    if (raw.isBlank()) return "Not reported"
    return raw.split(",")
        .mapNotNull { it.trim().toIntOrNull() }
        .distinct()
        .sortedWith(compareBy<Int> {
            when (it) {
                2, 0 -> 0
                6 -> 1
                7 -> 2
                8 -> 3
                3 -> 4
                4 -> 5
                5 -> 6
                else -> 99
            }
        }.thenBy { it })
        .joinToString(" · ") { seatLevelLabel(it) }
        .ifBlank { "Not reported" }
}

private fun latestTireReadingTime(pressure: TirePressureStatus?): String? = pressure?.let { tire ->
    listOf(tire.frontLeftTime, tire.frontRightTime, tire.rearLeftTime, tire.rearRightTime)
        .filter { it.isNotBlank() }
        .maxOrNull()
}

@Composable
private fun commandStatusColor(name: String): Color = when (name.uppercase()) {
    "SUCCESS" -> MaterialTheme.colorScheme.onSurface
    "ERROR" -> ErrorRed
    "LOADING" -> MaterialTheme.colorScheme.onSurface
    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
}

private fun formatHyundaiDate(raw: String): String {
    val digits = raw.filter { it.isDigit() }
    if (digits.length < 8) return raw
    val date = "${digits.substring(0, 4)}-${digits.substring(4, 6)}-${digits.substring(6, 8)}"
    if (digits.length < 12) return date
    val hour = digits.substring(8, 10)
    val minute = digits.substring(10, 12)
    return "$date $hour:$minute"
}


/**
 * Locks and openings that need a look: unlocked doors, open doors, trunk, hood and windows. Status and
 * Controls both read this, so the two screens always say the same thing about the same car.
 */
/**
 * The one line Home shows under the car: what is open (doors, trunk, hood), or that the car is unlocked.
 * Null when everything is shut and locked. Open panels come before "unlocked" since they say more.
 */
internal fun openCarMessage(s: VehicleStatusData, carShown: Boolean = false): Pair<ImageVector, String>? {
    if (carShown) {
        // the car itself shows doors, trunk and the unlocked padlock; only what it cannot show is said
        return when {
            s.hoodOpenStatus -> Icons.Filled.DirectionsCar to "Hood open"
            s.windowOpenStatus?.anyOpen == true -> Icons.Filled.Window to "A window is open"
            else -> null
        }
    }
    val d = s.doorOpenStatus
    val driver = (d?.frontLeft == 1) to (d?.backLeft == 1)
    val pass = (d?.frontRight == 1) to (d?.backRight == 1)
    val driverAny = driver.first || driver.second
    val passAny = pass.first || pass.second
    val items = buildList {
        if (driverAny && passAny) add("Doors") else {
            if (driverAny) add(if (driver.first && driver.second) "Driver-side doors" else if (driver.first) "Driver door" else "Rear driver door")
            if (passAny) add(if (pass.first && pass.second) "Passenger-side doors" else if (pass.first) "Passenger door" else "Rear passenger door")
        }
        if (s.trunkOpenStatus) add("Trunk")
        if (s.hoodOpenStatus) add("Hood")
    }
    val icon = when {
        driverAny || passAny -> Icons.Filled.DoorFront
        s.trunkOpenStatus -> Icons.Filled.Inventory2
        s.hoodOpenStatus -> Icons.Filled.DirectionsCar
        else -> Icons.Filled.LockOpen
    }
    return when {
        items.size == 1 -> icon to "${items[0]} open"
        items.size == 2 -> icon to "${items[0]} and ${items[1].lowercase()} open"
        items.size >= 3 -> icon to "${items.size} things open"
        s.windowOpenStatus?.anyOpen == true -> Icons.Filled.Window to "A window is open"
        !s.doorsLocked -> Icons.Filled.LockOpen to "Car is unlocked"
        else -> null
    }
}

internal fun openingsAttention(s: VehicleStatusData, carShown: Boolean = false): List<Pair<ImageVector, String>> = buildList {
    // With the 3D car on screen, the unlocked padlock, open doors and open trunk are drawn on it, so they are not repeated in words.
    if (!s.doorsLocked && !carShown) add(Icons.Filled.LockOpen to "Doors unlocked")
    s.doorOpenStatus?.takeIf { !carShown }?.let { d ->
        if (d.frontLeft == 1) add(Icons.Filled.DoorFront to "Front left door open")
        if (d.frontRight == 1) add(Icons.Filled.DoorFront to "Front right door open")
        if (d.backLeft == 1) add(Icons.Filled.DoorBack to "Rear left door open")
        if (d.backRight == 1) add(Icons.Filled.DoorBack to "Rear right door open")
    }
    if (s.trunkOpenStatus && !carShown) add(Icons.Filled.Inventory2 to "Trunk open")
    if (s.hoodOpenStatus) add(Icons.Filled.DirectionsCar to "Hood open")
    if (s.windowOpenStatus?.anyOpen == true) add(Icons.Filled.Window to "A window is open")
}
