package com.bluedeck.ui.screens

import com.bluedeck.ui.components.DialogButton
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import kotlin.math.abs
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.bluedeck.data.models.Vehicle
import kotlin.math.roundToInt
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.models.ClimateSeatSettings
import com.bluedeck.data.models.MAX_CLIMATE_DURATION_MINUTES
import com.bluedeck.data.models.MIN_CLIMATE_DURATION_MINUTES
import com.bluedeck.data.models.SeatClimateCapabilities
import com.bluedeck.data.models.clampClimateSeatSettings
import com.bluedeck.data.models.coerceClimateDurationMinutes
import com.bluedeck.data.models.resolveCapabilities
import com.bluedeck.ui.theme.*
import com.bluedeck.viewmodel.VehicleViewModel


private enum class SeatMode { OFF, HEAT, VENT }

private fun seatMode(code: Int) = when (code) {
    6, 7, 8 -> SeatMode.HEAT
    3, 4, 5 -> SeatMode.VENT
    else -> SeatMode.OFF
}

private fun seatLevel(code: Int) = when (code) {
    6, 3 -> 1
    7, 4 -> 2
    8, 5 -> 3
    else -> 0
}

private class Confirm(val title: String, val message: String, val label: String, val action: () -> Unit)

/** Climate v2: a seat map shows what is heating or venting; tapping a seat cycles its level. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClimateV2Screen(
    vehicleViewModel: VehicleViewModel,
    onBack: () -> Unit,
    onNavigateToSeatPresets: () -> Unit,
    /** Shown beside Home on an unfolded phone: no back arrow, and the flat top-down photo instead of the shared 3D car (Home owns that). */
    embedded: Boolean = false
) {
    val vehicle by vehicleViewModel.selectedVehicle.collectAsStateWithLifecycle()
    val status by vehicleViewModel.vehicleStatus.collectAsStateWithLifecycle()
    val unit by vehicleViewModel.temperatureUnit.collectAsStateWithLifecycle()
    val region by vehicleViewModel.region.collectAsStateWithLifecycle()
    val settings by vehicleViewModel.remoteStartSettings.collectAsStateWithLifecycle()
    val caps = remember(vehicle, region) { vehicle?.resolveCapabilities(region) }

    val climateOn = status?.airCtrlOn == true
    val statusTemp = status?.airTemp?.let { apiTemperatureToPreferredValue(it.value, it.unit, unit) }
    val range = climateSliderRange(unit)

    var temp by remember(unit, settings.tempF) {
        mutableIntStateOf(
            if (climateOn && statusTemp != null) statusTemp
            else climateDisplayValueFromF(settings.tempF, unit)
        )
    }
    LaunchedEffect(climateOn, statusTemp) { if (climateOn && statusTemp != null) temp = statusTemp }
    var defrost by remember { mutableStateOf(false) }
    var wheel by remember { mutableStateOf(false) }
    var minutes by remember(settings.durationMinutes) { mutableIntStateOf(settings.durationMinutes) }
    var driver by remember { mutableIntStateOf(2) }
    var passenger by remember { mutableIntStateOf(2) }
    var rearL by remember { mutableIntStateOf(2) }
    var rearR by remember { mutableIntStateOf(2) }
    var pending by remember { mutableStateOf<Confirm?>(null) }

    // While a session is running, show what the car reports. Otherwise show what will be sent.
    val live = status?.seatHeaterVentInfo
    val shownDriver = if (climateOn && live != null) live.driverSeatHeatState else driver
    val shownPassenger = if (climateOn && live != null) live.passengerSeatHeatState else passenger
    val shownRearL = if (climateOn && live != null) live.rearLeftSeatHeatState else rearL
    val shownRearR = if (climateOn && live != null) live.rearRightSeatHeatState else rearR
    val shownWheel = if (climateOn) (status?.steerWheelHeat ?: 0) > 0 else wheel

    fun next(code: Int, c: SeatClimateCapabilities?): Int = nextSeatClimateLevel(code, c?.ventCapableForSelector == true)

    fun start() {
        val clamped = vehicle?.clampClimateSeatSettings(ClimateSeatSettings(wheel, driver, passenger, rearL, rearR))
        val d = clamped?.driverSeat ?: driver
        val p = clamped?.passengerSeat ?: passenger
        val rl = clamped?.rearLeftSeat ?: rearL
        val rr = clamped?.rearRightSeat ?: rearR
        val steer = (clamped?.heatedSteering ?: wheel) && caps?.showHeatedSteering != false
        val tempF = climateFahrenheitFromDisplay(temp, unit)
        val name = vehicle?.displayName ?: "this vehicle"
        if (status?.doorsLocked == false) {
            pending = Confirm(
                "Lock vehicle first?",
                "Climate start requires the doors to be locked. Lock $name first, then start climate automatically.",
                "Lock & Start Climate"
            ) {
                vehicleViewModel.lockThenStartClimate(tempF.toString(), defrost, steer, d, p, rl, rr, minutes)
            }
        } else {
            val seats = listOf("Driver" to d, "Passenger" to p, "Rear L" to rl, "Rear R" to rr)
                .filter { (_, v) -> v != 0 && v != 2 }
            pending = Confirm(
                "Start climate?",
                buildString {
                    append("Start cabin climate at ${climateTemperatureLabelFromF(tempF.toString(), unit)} for $minutes min")
                    if (defrost) append(" with defrost")
                    if (steer) append(" with heated steering wheel")
                    if (seats.isNotEmpty()) {
                        append("\n\nSeats: ")
                        append(seats.joinToString { (s, v) -> "$s ${dashboardSeatClimateLabel(v)}" })
                    }
                    append("?")
                },
                "Start Climate"
            ) { vehicleViewModel.startClimate(tempF.toString(), defrost, steer, d, p, rl, rr, minutes) }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Climate") },
                navigationIcon = {
                    if (!embedded) IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        val editable = !climateOn
        val stateLineText = when {
            climateOn && statusTemp != null -> "Running · set to $statusTemp°$unit"
            climateOn -> "Running"
            else -> "Off · tap a seat to set it, then start"
        }
        val primaryRow: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                SheetAction(
                    icon = Icons.Filled.PowerSettingsNew,
                    label = if (climateOn) "Stop" else "Start",
                    active = climateOn,
                    enabled = true,
                    onClick = {
                        if (climateOn) pending = Confirm("Stop climate?", "Stop the current climate preconditioning session?", "Stop Climate") {
                            vehicleViewModel.stopClimate()
                        } else start()
                    }
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { temp = (temp - 1).coerceAtLeast(range.start.toInt()) },
                        enabled = !climateOn, modifier = Modifier.size(40.dp)
                    ) { Icon(Icons.Filled.ChevronLeft, "Lower temperature") }
                    Text("$temp°", style = MaterialTheme.typography.displayMedium)
                    IconButton(
                        onClick = { temp = (temp + 1).coerceAtMost(range.endInclusive.toInt()) },
                        enabled = !climateOn, modifier = Modifier.size(40.dp)
                    ) { Icon(Icons.Filled.ChevronRight, "Raise temperature") }
                }
                SheetAction(
                    icon = Icons.Filled.AcUnit, label = "Defrost", active = defrost, enabled = !climateOn,
                    onClick = { defrost = !defrost }
                )
            }
        }
        val settingsList: @Composable ColumnScope.() -> Unit = {
            if (caps?.showHeatedSteering != false) {
                OutlinedAction(
                    label = "Steering wheel heat", value = if (shownWheel) "On" else "Off",
                    icon = SteeringWheelIcon, enabled = !climateOn,
                    onClick = { wheel = !wheel }
                )
            }
            RunTimeRow(minutes, !climateOn,
                onLess = { minutes = coerceClimateDurationMinutes(minutes - 5) },
                onMore = { minutes = coerceClimateDurationMinutes(minutes + 5) })
            if (caps?.showSeatClimatePresets != false) {
                OutlinedAction(label = "Seat presets", value = null, icon = Icons.Filled.EventSeat, enabled = true, onClick = onNavigateToSeatPresets)
            }
        }

        if (isIoniq5Render(vehicle)) {
            // The whole car is always drawn. Pull the sheet up and it covers the car; pull it down and
            // the full car shows. In between, the zoomed cabin sits above a short strip of controls.
            var mode by remember { mutableStateOf(SheetMode.PEEK) }
            var drag by remember { mutableFloatStateOf(0f) }
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
                val target = carPlacement(mode, maxWidth.value, maxHeight.value)
                val k by animateFloatAsState(target.k, label = "carScale")
                val cx by animateFloatAsState(target.x, label = "carX")
                val cy by animateFloatAsState(target.y, label = "carY")
                val sheetHeight by animateDpAsState(
                    when (mode) {
                        SheetMode.MENU -> maxHeight * 0.86f
                        SheetMode.PEEK -> PEEK_DP.dp
                        SheetMode.CAR -> PEEK_CAR_DP.dp
                    },
                    label = "sheetHeight"
                )
                ClimateCar(
                    vehicle = vehicle,
                    codes = listOf(shownDriver, shownPassenger, shownRearL, shownRearR),
                    wheelOn = shownWheel,
                    seatSupported = listOf(
                        caps?.driver?.let { it.showHeat || it.showVent } != false,
                        caps?.passenger?.let { it.showHeat || it.showVent } != false,
                        caps?.rearLeft?.let { it.showHeat || it.showVent } != false,
                        caps?.rearRight?.let { it.showHeat || it.showVent } != false
                    ),
                    wheelSupported = caps?.showHeatedSteering != false,
                    editable = editable,
                    place = CarPlacement(k, cx, cy),
                    sheetHeight = sheetHeight,
                    show3d = !embedded,
                    onSeat = { i ->
                        when (i) {
                            0 -> driver = next(driver, caps?.driver)
                            1 -> passenger = next(passenger, caps?.passenger)
                            2 -> rearL = next(rearL, caps?.rearLeft)
                            else -> rearR = next(rearR, caps?.rearRight)
                        }
                    },
                    onWheel = { wheel = !wheel }
                )
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = 640.dp).fillMaxWidth().height(sheetHeight),
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(Modifier.padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            Modifier.fillMaxWidth().height(40.dp)
                                .draggable(
                                    orientation = Orientation.Vertical,
                                    state = rememberDraggableState { drag += it },
                                    onDragStopped = { velocity ->
                                        val up = drag < -24f || velocity < -300f
                                        val down = drag > 24f || velocity > 300f
                                        mode = when {
                                            up -> if (mode == SheetMode.CAR) SheetMode.PEEK else SheetMode.MENU
                                            down -> if (mode == SheetMode.MENU) SheetMode.PEEK else SheetMode.CAR
                                            else -> mode
                                        }
                                        drag = 0f
                                    }
                                )
                                .clickable(
                                    onClickLabel = if (mode == SheetMode.MENU) "Show car" else "Show settings",
                                    role = Role.Button
                                ) { mode = if (mode == SheetMode.PEEK) SheetMode.MENU else SheetMode.PEEK }
                                .semantics {
                                    contentDescription = when (mode) {
                                        SheetMode.MENU -> "Settings open. Drag down to show the car"
                                        SheetMode.PEEK -> "Drag up for settings, down for the full car"
                                        SheetMode.CAR -> "Full car shown. Drag up for controls"
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(Modifier.width(40.dp).height(4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outlineVariant))
                        }
                        Text(stateLineText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(12.dp))
                        primaryRow()
                        Spacer(Modifier.height(16.dp))
                        Column(
                            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            content = settingsList
                        )
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SeatTile("Driver", shownDriver, caps?.driver?.let { it.showHeat || it.showVent } != false, editable, Modifier.weight(1f)) {
                            driver = next(driver, caps?.driver)
                        }
                        WheelTile(shownWheel, caps?.showHeatedSteering != false, editable, Modifier.weight(1f)) { wheel = !wheel }
                        SeatTile("Passenger", shownPassenger, caps?.passenger?.let { it.showHeat || it.showVent } != false, editable, Modifier.weight(1f)) {
                            passenger = next(passenger, caps?.passenger)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SeatTile("Rear left", shownRearL, caps?.rearLeft?.let { it.showHeat || it.showVent } != false, editable, Modifier.weight(1f)) {
                            rearL = next(rearL, caps?.rearLeft)
                        }
                        Spacer(Modifier.weight(1f))
                        SeatTile("Rear right", shownRearR, caps?.rearRight?.let { it.showHeat || it.showVent } != false, editable, Modifier.weight(1f)) {
                            rearR = next(rearR, caps?.rearRight)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        Modifier.padding(horizontal = 20.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(stateLineText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        primaryRow()
                        settingsList()
                    }
                }
            }
        }
    }

    pending?.let { c ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(c.title) },
            text = { Text(c.message) },
            confirmButton = { DialogButton(onClick = { pending = null; c.action() }) { Text(c.label) } },
            dismissButton = { TextButton(onClick = { pending = null }) { Text("Cancel") } }
        )
    }
}

private const val CABIN_TOP = 130f      // cabin band of the 384 x 794 photo, used to frame the zoomed view
private const val CABIN_BOTTOM = 650f
private val SEAT_POINTS = listOf(Offset(136f, 368f), Offset(251f, 368f), Offset(139f, 516f), Offset(247f, 516f))
private val SEAT_NAMES = listOf("Driver", "Passenger", "Rear left", "Rear right")
private val WHEEL_POINT = Offset(133f, 299f)

/** Where the whole top-down car sits: dp per photo pixel and the dp position of its top-left corner. */
internal data class CarPlacement(val k: Float, val x: Float, val y: Float)

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

/**
 * The whole car is always drawn. Zoomed, the cabin fills the width and the hood and tail run off
 * screen; fitted, the full car sits above the minimized sheet.
 */
private fun carPlacement(mode: SheetMode, widthDp: Float, heightDp: Float): CarPlacement {
    return when (mode) {
        SheetMode.CAR -> {
            val avail = heightDp - PEEK_CAR_DP
            val k = minOf(widthDp * 0.86f / TOP_W, avail / TOP_H)
            CarPlacement(k, (widthDp - TOP_W * k) / 2f, (avail - TOP_H * k) / 2f)
        }
        else -> {
            val avail = heightDp - PEEK_DP
            val k = minOf(widthDp * 1.04f / TOP_W, avail / (CABIN_BOTTOM - CABIN_TOP))
            CarPlacement(k, (widthDp - TOP_W * k) / 2f, (avail - (CABIN_BOTTOM - CABIN_TOP) * k) / 2f - CABIN_TOP * k)
        }
    }
}

private enum class SheetMode { CAR, PEEK, MENU }
private const val PEEK_DP = 180f
private const val PEEK_CAR_DP = 72f

/** Top-down car with glows on active seats; each seat and the wheel is a tap target. */
@Composable
internal fun ClimateCar(
    vehicle: Vehicle?,
    codes: List<Int>,
    wheelOn: Boolean,
    seatSupported: List<Boolean>,
    wheelSupported: Boolean,
    editable: Boolean,
    place: CarPlacement,
    sheetHeight: androidx.compose.ui.unit.Dp = 0.dp,
    show3d: Boolean = true,
    onSeat: (Int) -> Unit,
    onWheel: () -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val paint = remember(vehicle) { resolvePaint(vehicle, PaintPrefs.get(context, vehicle?.vin)) ?: 0xFF254A9E.toInt() }
    val interior = remember(vehicle) { interiorFor(vehicle, InteriorPrefs.get(context, vehicle?.vin)) }
    val photo by produceState<ImageBitmap?>(initialValue = null, interior, paint) {
        value = ioniq5TopRender(context, interior, paint)
    }
    // Same shared 3D car as Home and Status: it glides in, drops its roof and settles on this photo's
    // footprint, then the photo takes over. Seat glows and tap targets stay on top either way.
    val photoAlpha = if (show3d && com.bluedeck.ui.car3d.Car3DHost.ready) 0f else 1f
    LaunchedEffect(photo) { if (show3d) com.bluedeck.ui.car3d.Car3DHost.setPhoto(photo) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bw = maxWidth.value
        val bh = maxHeight.value
        Canvas(Modifier.fillMaxSize()) {
            photo?.let {
                drawImage(
                    it,
                    dstOffset = IntOffset((place.x * density).roundToInt(), (place.y * density).roundToInt()),
                    dstSize = IntSize((TOP_W * place.k * density).roundToInt(), (TOP_H * place.k * density).roundToInt()),
                    alpha = photoAlpha,
                    filterQuality = FilterQuality.High
                )
            }
        }
        if (show3d && bw > 0f && bh > 0f) com.bluedeck.ui.car3d.Car3DView(
            com.bluedeck.ui.car3d.Car3DConfig(
                view = "top",
                frame = com.bluedeck.ui.car3d.Car3DFrame(place.x / bw, place.y / bh, TOP_W * place.k / bw, TOP_H * place.k / bh),
                photoMode = true,
                paint = paint
            ),
            status = null,
            modifier = Modifier.fillMaxSize(),
            coverBottom = sheetHeight
        )
        Canvas(Modifier.fillMaxSize()) {
            val kp = place.k * density
            fun o(p: Offset) = Offset(place.x * density + p.x * kp, place.y * density + p.y * kp)
            SEAT_POINTS.forEachIndexed { i, c ->
                val code = codes[i]
                val color = when (code) { 6, 7, 8 -> HeatDark; 3, 4, 5 -> VentDark; else -> return@forEachIndexed }
                val level = when (code) { 6, 3 -> 1; 7, 4 -> 2; else -> 3 }
                drawCircle(
                    Brush.radialGradient(listOf(color.copy(alpha = 0.30f + 0.12f * level), color.copy(alpha = 0f)), center = o(c), radius = 62f * kp),
                    radius = 62f * kp, center = o(c)
                )
            }
            if (wheelOn) {
                drawCircle(
                    Brush.radialGradient(listOf(HeatDark.copy(alpha = 0.55f), HeatDark.copy(alpha = 0f)), center = o(WHEEL_POINT), radius = 40f * kp),
                    radius = 40f * kp, center = o(WHEEL_POINT)
                )
            }
        }
        val k = place.k
        SEAT_POINTS.forEachIndexed { i, c ->
            val code = codes[i]
            val mode = when (code) { 6, 7, 8 -> "Heat"; 3, 4, 5 -> "Vent"; else -> null }
            val level = when (code) { 6, 3 -> 1; 7, 4 -> 2; 8, 5 -> 3; else -> 0 }
            val label = mode?.let { "$it $level" }
            Box(
                Modifier
                    .offset(x = (place.x + (c.x - 52f) * k).dp, y = (place.y + (c.y - 58f) * k).dp)
                    .size(width = (104f * k).dp, height = (116f * k).dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = editable && seatSupported[i], role = Role.Button, onClick = { onSeat(i) })
                    .semantics { contentDescription = "${SEAT_NAMES[i]} seat, " + (label?.lowercase() ?: "off") + " of 3" },
                contentAlignment = Alignment.BottomCenter
            ) {
                if (label != null) {
                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
                        Text(label, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
        Box(
            Modifier
                .offset(x = (place.x + WHEEL_POINT.x * k).dp - 26.dp, y = (place.y + WHEEL_POINT.y * k).dp - 26.dp)
                .size(52.dp)
                .clip(CircleShape)
                .clickable(enabled = editable && wheelSupported, role = Role.Button, onClick = onWheel)
                .semantics { contentDescription = "Steering wheel heat, ${if (wheelOn) "on" else "off"}" }
        )
    }
}

@Composable
private fun SheetAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.widthIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            icon, contentDescription = null, modifier = Modifier.size(28.dp),
            tint = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(4.dp))
        Text(
            label, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false,
            color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun OutlinedAction(label: String, value: String?, icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)
    ) {
        Icon(icon, null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(14.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (value != null) Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RunTimeRow(minutes: Int, enabled: Boolean, onLess: () -> Unit, onMore: () -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        colors = CardDefaults.outlinedCardColors(containerColor = Color.Transparent)
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Timer, null, modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(14.dp))
            Text("Run time", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            IconButton(onClick = onLess, enabled = enabled && minutes > MIN_CLIMATE_DURATION_MINUTES) { Icon(Icons.Filled.Remove, "Shorter") }
            Text("$minutes min", style = MaterialTheme.typography.bodyLarge)
            IconButton(onClick = onMore, enabled = enabled && minutes < MAX_CLIMATE_DURATION_MINUTES) { Icon(Icons.Filled.Add, "Longer") }
        }
    }
}

@Composable
private fun SheetRow(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, trailing: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        trailing()
    }
}

@Composable
private fun SeatTile(label: String, code: Int, supported: Boolean, editable: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val mode = seatMode(code)
    val level = seatLevel(code)
    val tint = when (mode) {
        SeatMode.HEAT -> HeatColor
        SeatMode.VENT -> VentColor
        SeatMode.OFF -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    }
    val desc = "$label seat, " + when (mode) {
        SeatMode.OFF -> "off"
        SeatMode.HEAT -> "heat $level of 3"
        SeatMode.VENT -> "vent $level of 3"
    }
    Surface(
        onClick = onClick,
        enabled = editable && supported,
        modifier = modifier.heightIn(min = 96.dp).semantics { contentDescription = desc },
        shape = RoundedCornerShape(16.dp),
        color = if (mode == SeatMode.OFF) MaterialTheme.colorScheme.surface else tint.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, if (mode == SeatMode.OFF) MaterialTheme.colorScheme.outlineVariant else tint.copy(alpha = 0.6f))
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Filled.EventSeat, null, tint = if (supported) tint else tint.copy(alpha = 0.2f), modifier = Modifier.size(32.dp))
            LevelDots(level, tint)
            Text(
                label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun WheelTile(on: Boolean, supported: Boolean, editable: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tint = if (on) HeatColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    Surface(
        onClick = onClick,
        enabled = editable && supported,
        modifier = modifier.heightIn(min = 96.dp).semantics { contentDescription = "Steering wheel heat, ${if (on) "on" else "off"}" },
        shape = RoundedCornerShape(16.dp),
        color = if (on) tint.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (on) tint.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(SteeringWheelIcon, null, tint = if (supported) tint else tint.copy(alpha = 0.2f), modifier = Modifier.size(32.dp))
            LevelDots(if (on) 1 else 0, tint, count = 1)
            Text("Wheel", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LevelDots(level: Int, tint: Color, count: Int = 3) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(count) { i ->
            Box(
                Modifier.size(6.dp).clip(CircleShape)
                    .background(if (i < level) tint else tint.copy(alpha = 0.25f))
            )
        }
    }
}
