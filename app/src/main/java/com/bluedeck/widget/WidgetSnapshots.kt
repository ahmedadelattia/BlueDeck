package com.bluedeck.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.asAndroidBitmap
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.models.WidgetCarState
import com.bluedeck.data.models.WidgetVehicleSnapshot
import com.bluedeck.data.models.hasFuelTelemetryFor
import com.bluedeck.data.models.totalRangeMilesFor
import com.bluedeck.ui.screens.DOOR_FL
import com.bluedeck.ui.screens.DOOR_FR
import com.bluedeck.ui.screens.DOOR_RL
import com.bluedeck.ui.screens.DOOR_RR
import com.bluedeck.ui.screens.HOOD
import com.bluedeck.ui.screens.InteriorPrefs
import com.bluedeck.ui.screens.PaintPrefs
import com.bluedeck.ui.screens.TOP_H
import com.bluedeck.ui.screens.TOP_W
import com.bluedeck.ui.screens.TRUNK
import com.bluedeck.ui.screens.TopRegion
import com.bluedeck.ui.screens.interiorFor
import com.bluedeck.ui.screens.ioniq5TopHighlight
import com.bluedeck.ui.screens.ioniq5TopRender
import com.bluedeck.ui.screens.isIoniq5Render
import com.bluedeck.ui.screens.resolvePaint
import kotlin.math.roundToInt

/** The one place a status becomes widget data, so the app and the widget's own refresh agree. */
internal fun buildWidgetSnapshot(context: Context, vehicle: Vehicle, status: VehicleStatusData, message: String): WidgetVehicleSnapshot {
    val ev = status.evStatus
    val batteryPercent = ev?.batteryStatus?.takeIf { it > 0 }
    val rangeMiles = status.totalRangeMilesFor(vehicle).takeIf { it > 0.0 }?.roundToInt()
    val chargingLabel = when {
        ev?.batteryCharge == true -> ev.chargingSpeedLabel.takeIf { it != "Unavailable from vehicle status" }
            ?.let { "Charging · $it" } ?: "Charging"
        ev != null && ev.batteryPlugin != 0 -> ev.plugStatusLabel
        status.hasFuelTelemetryFor(vehicle) -> status.normalizedFuelLevelPercent?.let { "Fuel $it%" } ?: "Fuel range"
        status.airCtrlOn -> "Climate on"
        else -> "All Systems Normal"
    }
    val doors = status.doorOpenStatus
    var mask = 0
    if (status.hoodOpenStatus) mask = mask or WidgetCarState.HOOD
    if (status.trunkOpenStatus) mask = mask or WidgetCarState.TRUNK
    if (doors?.frontLeft == 1) mask = mask or WidgetCarState.DOOR_FL
    if (doors?.frontRight == 1) mask = mask or WidgetCarState.DOOR_FR
    if (doors?.backLeft == 1) mask = mask or WidgetCarState.DOOR_RL
    if (doors?.backRight == 1) mask = mask or WidgetCarState.DOOR_RR
    val ioniq5 = isIoniq5Render(vehicle)
    val car = WidgetCarState(
        openMask = mask,
        windowOpen = status.windowOpenStatus?.anyOpen == true,
        tireLow = status.tirePressureLamp?.anyLow == true,
        plugged = ev != null && ev.batteryPlugin != 0,
        charging = ev != null && (ev.batteryCharge || (ev.chargingPowerKw ?: 0.0) > 0.0),
        climateOn = status.airCtrlOn,
        ioniq5 = ioniq5,
        paint = if (ioniq5) (resolvePaint(vehicle, PaintPrefs.get(context, vehicle.vin)) ?: 0xFF254A9E.toInt()) else 0,
        interior = if (ioniq5) interiorFor(vehicle, InteriorPrefs.get(context, vehicle.vin)).key else ""
    )
    return WidgetVehicleSnapshot(
        vehicleName = vehicle.displayName,
        vehicleVin = vehicle.vin,
        vehicleId = vehicle.vehicleIdentifier.ifBlank { vehicle.enrollmentId.ifBlank { vehicle.regId } },
        registrationId = vehicle.regId.ifBlank { vehicle.enrollmentId.ifBlank { vehicle.vehicleIdentifier } },
        generation = vehicle.generation,
        brandIndicator = vehicle.brandIndicator,
        modelCode = vehicle.modelCode,
        doorsLocked = status.doorsLocked,
        batteryPercent = batteryPercent,
        rangeMiles = rangeMiles,
        chargingLabel = chargingLabel,
        message = message,
        detailOne = openingsLabel(status),
        detailTwo = climateLabel(status),
        detailThree = tireOrPlugLabel(status),
        updatedAtMillis = System.currentTimeMillis(),
        car = car
    )
}

private fun openingsLabel(status: VehicleStatusData): String {
    val openItems = buildList {
        if (status.doorOpenStatus?.anyOpen == true) add("Door")
        if (status.trunkOpenStatus) add("Trunk")
        if (status.hoodOpenStatus) add("Hood")
        if (status.windowOpenStatus?.anyOpen == true) add("Window")
    }
    return if (openItems.isEmpty()) "Closed" else "Open: ${openItems.joinToString(", ")}"
}

private fun climateLabel(status: VehicleStatusData): String = when {
    status.airCtrlOn -> "Climate on"
    status.ignitionOn || status.engineStatus -> "Vehicle on"
    else -> "Climate off"
}

private fun tireOrPlugLabel(status: VehicleStatusData): String = when {
    status.tirePressureLamp?.anyLow == true -> "Tire alert"
    status.evStatus?.batteryPlugin != null && status.evStatus.batteryPlugin != 0 -> status.evStatus.plugStatusLabel
    status.evStatus != null -> "Unplugged"
    status.smartKeyBatteryWarning -> "Key battery low"
    else -> "No alerts"
}

/** Names of what is open, for the status line and the screen reader ("Driver door", "Trunk"). */
internal fun openPanelNames(car: WidgetCarState): List<String> = buildList {
    if (car.openMask and WidgetCarState.DOOR_FL != 0) add("Driver door")
    if (car.openMask and WidgetCarState.DOOR_FR != 0) add("Passenger door")
    if (car.openMask and WidgetCarState.DOOR_RL != 0) add("Rear left door")
    if (car.openMask and WidgetCarState.DOOR_RR != 0) add("Rear right door")
    if (car.openMask and WidgetCarState.HOOD != 0) add("Hood")
    if (car.openMask and WidgetCarState.TRUNK != 0) add("Trunk")
    if (car.windowOpen) add("Window")
}

private val ATTENTION_ARGB = 0xFFFFFFFF.toInt()

/**
 * The roof-off top view, tinted where something is open, scaled to fit a RemoteViews bitmap.
 * Null for cars we have no top-down art for.
 */
internal suspend fun renderCarBitmap(context: Context, car: WidgetCarState, heightPx: Int = 620): Bitmap? {
    if (!car.ioniq5 || car.interior.isBlank()) return null
    val interior = com.bluedeck.ui.screens.IONIQ5_INTERIORS.firstOrNull { it.key == car.interior } ?: return null
    val base = ioniq5TopRender(context, interior, car.paint).asAndroidBitmap()
    val regions = buildList<TopRegion> {
        if (car.openMask and WidgetCarState.HOOD != 0) add(HOOD)
        if (car.openMask and WidgetCarState.TRUNK != 0) add(TRUNK)
        if (car.openMask and WidgetCarState.DOOR_FL != 0) add(DOOR_FL)
        if (car.openMask and WidgetCarState.DOOR_FR != 0) add(DOOR_FR)
        if (car.openMask and WidgetCarState.DOOR_RL != 0) add(DOOR_RL)
        if (car.openMask and WidgetCarState.DOOR_RR != 0) add(DOOR_RR)
    }
    val highlight = ioniq5TopHighlight(context, regions, ATTENTION_ARGB, strength = 0.55f)?.asAndroidBitmap()
    val w = (heightPx * TOP_W / TOP_H).roundToInt()
    val out = Bitmap.createBitmap(w, heightPx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val dst = RectF(0f, 0f, w.toFloat(), heightPx.toFloat())
    canvas.drawBitmap(base, null, dst, paint)
    highlight?.let { canvas.drawBitmap(it, null, dst, paint) }
    return out
}

/** Rebuilds the vehicle identity the widget actions and background polling need from the cached snapshot. */
internal fun vehicleFromSnapshot(snapshot: WidgetVehicleSnapshot): Vehicle {
    val registration = snapshot.registrationId.ifBlank { snapshot.vehicleId }
    return Vehicle(
        vin = snapshot.vehicleVin,
        vehicleIdentifier = snapshot.vehicleId,
        enrollmentId = snapshot.vehicleId,
        regId = registration,
        generation = snapshot.generation.ifBlank { "3" },
        nickname = snapshot.vehicleName.takeIf { it.isNotBlank() && it != "BlueDeck" }.orEmpty(),
        brandIndicator = snapshot.brandIndicator.ifBlank { "H" },
        modelCode = snapshot.modelCode
    )
}
