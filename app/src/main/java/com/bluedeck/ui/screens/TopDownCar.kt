package com.bluedeck.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.alpha
import com.bluedeck.ui.car3d.Car3DConfig
import com.bluedeck.ui.car3d.Car3DFrame
import com.bluedeck.ui.car3d.Car3DHost
import com.bluedeck.ui.car3d.Car3DView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.ui.theme.*


/** Frame = the 384 x 794 photo plus side margins that hold the tire readings and the cable. */
private const val PAD = 88f
private const val FW = TOP_W + 2 * PAD
private const val FH = TOP_H

// Bird's-eye photo coordinates (front at top, driver on the left).
internal val HOOD = TopRegion(0f, 0f, 384f, 185f)
internal val TRUNK = TopRegion(0f, 600f, 384f, 794f, matte = com.bluedeck.R.drawable.ioniq5_top_tailgate)
internal val DOOR_FL = TopRegion(0f, 205f, 192f, 420f)
internal val DOOR_FR = TopRegion(192f, 205f, 384f, 420f)
internal val DOOR_RL = TopRegion(0f, 420f, 192f, 612f)
internal val DOOR_RR = TopRegion(192f, 420f, 384f, 612f)
private val WHEEL = Offset(133f, 299f)
private val PORT = Offset(330f, 604f)
private const val FRONT_AXLE_Y = 149f
private const val REAR_AXLE_Y = 645f

private data class SeatSpot(val label: String, val center: Offset)
private val SEATS = listOf(
    SeatSpot("Driver", Offset(136f, 368f)),
    SeatSpot("Passenger", Offset(251f, 368f)),
    SeatSpot("Rear left", Offset(139f, 516f)),
    SeatSpot("Rear right", Offset(247f, 516f))
)

private fun seatMode(code: Int): Pair<String, Color>? = when (code) {
    6, 7, 8 -> "Heat" to HeatDark
    3, 4, 5 -> "Vent" to VentDark
    else -> null
}

private fun seatLevel(code: Int) = when (code) { 6, 3 -> 1; 7, 4 -> 2; 8, 5 -> 3; else -> 0 }

/**
 * Bird's-eye view with the roof off. The car stays clean when everything is normal; only
 * exceptions mark it: an open door, hood or trunk lights that panel (clipped to the real paint
 * edge), active seat heat/vent glows on the seat, a low tire turns its reading red, and the cable
 * appears when plugged in. A summary line above says the same in words.
 */
@Composable
fun TopDownCar(
    vehicle: Vehicle?,
    status: VehicleStatusData,
    temperatureUnit: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    // compact: the car alone, no summary lines or tire readings (used as a hero on Controls)
    val pad = if (compact) 0f else PAD
    val fw = TOP_W + 2 * pad
    val context = LocalContext.current
    val paint = remember(vehicle) { resolvePaint(vehicle, PaintPrefs.get(context, vehicle?.vin)) ?: 0xFF254A9E.toInt() }
    val interior = remember(vehicle) { interiorFor(vehicle, InteriorPrefs.get(context, vehicle?.vin)) }
    val photo by produceState<ImageBitmap?>(initialValue = null, interior, paint) {
        value = ioniq5TopRender(context, interior, paint)
    }

    val locked = status.doorsLocked
    val doors = status.doorOpenStatus
    val windows = status.windowOpenStatus
    val tiresLow = status.tirePressureLamp
    val psi = status.tirePressureStatus
    val ev = status.evStatus
    val plugged = ev != null && ev.batteryPlugin != 0
    val charging = ev != null && (ev.batteryCharge || (ev.chargingPowerKw ?: 0.0) > 0.0)
    val climateOn = status.airCtrlOn
    val live = status.seatHeaterVentInfo
    val seatCodes = if (climateOn && live != null)
        listOf(live.driverSeatHeatState, live.passengerSeatHeatState, live.rearLeftSeatHeatState, live.rearRightSeatHeatState)
    else listOf(0, 0, 0, 0)
    val wheelHeat = climateOn && status.steerWheelHeat > 0
    val temp = status.airTemp?.let { apiTemperatureToPreferredValue(it.value, it.unit, temperatureUnit) }

    // what is open, in panel terms and in words
    val openPanels = buildList {
        if (status.hoodOpenStatus) add(HOOD to "Hood open")
        if (status.trunkOpenStatus) add(TRUNK to "Trunk open")
        if (doors?.frontLeft == 1) add(DOOR_FL to "Driver door open")
        if (doors?.frontRight == 1) add(DOOR_FR to "Passenger door open")
        if (doors?.backLeft == 1) add(DOOR_RL to "Rear left door open")
        if (doors?.backRight == 1) add(DOOR_RR to "Rear right door open")
    }
    val openWindows = buildList {
        windows?.let {
            if (it.frontLeft == 1 || it.frontLeftLevel > 0) add("Driver window open")
            if (it.frontRight == 1 || it.frontRightLevel > 0) add("Passenger window open")
            if (it.backLeft == 1 || it.rearLeftLevel > 0) add("Rear left window open")
            if (it.backRight == 1 || it.rearRightLevel > 0) add("Rear right window open")
        }
    }
    val highlight by produceState<ImageBitmap?>(initialValue = null, openPanels.map { it.second }) {
        value = ioniq5TopHighlight(context, openPanels.map { it.first }, 0xFFFFFFFF.toInt(), strength = 0.55f)
    }

    val details = buildList {
        addAll(openPanels.map { it.second })
        addAll(openWindows)
        if (plugged) add(if (charging) "Charging" else "Plugged in")
        if (climateOn) add("Climate on" + (temp?.let { " · $it°" } ?: ""))
    }.ifEmpty { listOf("Doors, windows, hood and trunk closed") }
    val needsAttention = openPanels.isNotEmpty() || openWindows.isNotEmpty() || !locked

    Column(modifier.fillMaxWidth()) {
        // summary: one line for the lock state, one for everything else
        if (!compact) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
            Icon(
                if (locked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                contentDescription = null,
                tint = if (locked) MaterialTheme.colorScheme.onSurface else AttentionColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(if (locked) "Locked" else "Unlocked", style = MaterialTheme.typography.titleMedium)
        }
        if (!compact) Text(
            details.joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = if (needsAttention) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!compact) Spacer(Modifier.height(16.dp))

        BoxWithConstraints(
            Modifier.fillMaxWidth().aspectRatio(fw / FH)
                .semantics { contentDescription = "Top-down view of the car. ${if (locked) "Locked" else "Unlocked"}. ${details.joinToString(". ")}" }
        ) {
            val w = maxWidth
            val h = maxHeight
            fun px(x: Float) = w * (x / fw)
            fun py(y: Float) = h * (y / FH)
            val carMod = Modifier.offset(px(pad), 0.dp).width(px(TOP_W)).fillMaxHeight()

            // The shared 3D car glides here from the Home view and drops its roof. Once it settles
            // with everything closed, the page fades its canvas and this photo (same footprint)
            // shows through; while anything is open, the 3D car shows it instead.
            // the photo itself lives inside the 3D scene now; this copy only covers the moment before it loads
            val photoAlpha = if (Car3DHost.ready) 0f else 1f
            LaunchedEffect(photo) { Car3DHost.setPhoto(photo) }
            // Open doors and the trunk reach past the photo's footprint, so the car's drawing area is
            // larger than the photo: margin on every side, with the photo's frame placed inside it.
            val ex = w * 0.3f
            val ey = h * 0.1f
            val bw = (w + ex * 2).value
            val bh = (h + ey * 2).value
            Box(Modifier.fillMaxSize().wrapContentSize(Alignment.TopStart, unbounded = true)) {
                Car3DView(
                    Car3DConfig(
                        view = "top",
                        frame = Car3DFrame((ex + px(pad)).value / bw, ey.value / bh, px(TOP_W).value / bw, h.value / bh),
                        photoMode = true,
                        paint = paint
                    ),
                    status,
                    Modifier.offset(-ex, -ey).size(w + ex * 2, h + ey * 2)
                )
            }

            Canvas(Modifier.fillMaxSize()) {
                val s = size.width / fw
                fun o(p: Offset) = Offset((pad + p.x) * s, p.y * s)

                // seat heat / vent: a soft pool of warm or cool light on the cushion
                SEATS.forEachIndexed { i, seat ->
                    val (_, color) = seatMode(seatCodes[i]) ?: return@forEachIndexed
                    val strength = 0.30f + 0.12f * seatLevel(seatCodes[i])
                    drawCircle(
                        Brush.radialGradient(
                            listOf(color.copy(alpha = strength), color.copy(alpha = 0f)),
                            center = o(seat.center), radius = 62f * s
                        ),
                        radius = 62f * s, center = o(seat.center)
                    )
                }
                if (wheelHeat) {
                    drawCircle(
                        Brush.radialGradient(listOf(HeatDark.copy(alpha = 0.55f), HeatDark.copy(alpha = 0f)), center = o(WHEEL), radius = 40f * s),
                        radius = 40f * s, center = o(WHEEL)
                    )
                }

                // charge cable: same curve language as the Home hero, fading as it leaves the car
                // the 3D car draws its own plug and cable, so this one only rides along with the photo
                if (plugged && (!Car3DHost.ready || Car3DHost.photoShown)) {
                    val a = if (charging) 1f else 0.55f
                    val p0 = o(PORT)
                    val path = Path().apply {
                        moveTo(p0.x, p0.y)
                        cubicTo(p0.x + 30f * s, p0.y + 4f * s, p0.x + 52f * s, p0.y + 40f * s, p0.x + 64f * s, p0.y + 86f * s)
                        cubicTo(p0.x + 74f * s, p0.y + 124f * s, p0.x + 96f * s, p0.y + 156f * s, p0.x + 128f * s, p0.y + 176f * s)
                    }
                    val brush = Brush.verticalGradient(
                        listOf(ChargingDark.copy(alpha = a), ChargingDark.copy(alpha = 0f)),
                        startY = p0.y, endY = p0.y + 176f * s
                    )
                    drawPath(path, brush, style = Stroke(width = 7f * s, cap = StrokeCap.Round))
                    drawCircle(ChargingDark.copy(alpha = 0.35f * a), 13f * s, p0)
                    drawCircle(ChargingDark.copy(alpha = a), 5f * s, p0)
                }
            }

            // seat labels only where something is on
            SEATS.forEachIndexed { i, seat ->
                val (word, color) = seatMode(seatCodes[i]) ?: return@forEachIndexed
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    modifier = Modifier.offset(px(pad + seat.center.x) - 28.dp, py(seat.center.y + 34f))
                ) {
                    Text(
                        "$word ${seatLevel(seatCodes[i])}",
                        style = MaterialTheme.typography.labelSmall,
                        color = color,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(56.dp).padding(vertical = 2.dp)
                    )
                }
            }

            // tire readings beside each wheel
            val low = listOf(tiresLow?.frontLeft, tiresLow?.frontRight, tiresLow?.rearLeft, tiresLow?.rearRight)
                .map { it == 1 || tiresLow?.allLow == 1 }
            val readings = if (compact) emptyList() else listOf(psi?.frontLeftPsi, psi?.frontRightPsi, psi?.rearLeftPsi, psi?.rearRightPsi)
            readings.forEachIndexed { i, v ->
                val left = i % 2 == 0
                val y = if (i < 2) FRONT_AXLE_Y else REAR_AXLE_Y
                if ((v == null || v <= 0) && !low[i]) return@forEachIndexed
                Column(
                    horizontalAlignment = if (left) Alignment.End else Alignment.Start,
                    modifier = Modifier
                        .offset(if (left) 0.dp else px(pad + TOP_W + 10f), py(y) - 16.dp)
                        .width(px(pad - 10f))
                ) {
                    Text(
                        if (v != null && v > 0) "$v" else "—",
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Medium,
                        color = if (low[i]) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        if (low[i]) "psi · Low" else "psi",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (low[i]) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private fun Color.toArgbInt(): Int =
    ((alpha * 255f + 0.5f).toInt() shl 24) or ((red * 255f + 0.5f).toInt() shl 16) or
        ((green * 255f + 0.5f).toInt() shl 8) or (blue * 255f + 0.5f).toInt()
