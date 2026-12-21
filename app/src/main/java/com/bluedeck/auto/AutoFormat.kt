package com.bluedeck.auto

import android.content.Context
import com.bluedeck.data.insights.ChargeSessionEntity
import com.bluedeck.data.insights.TripEntity
import com.bluedeck.data.models.EVStatus
import com.bluedeck.ui.theme.apiTemperatureToPreferredValue
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val KM_PER_MI = 1.609344

internal fun isKm(unit: String) = unit.equals("KM", ignoreCase = true)

internal fun distanceUnitName(unit: String) = if (isKm(unit)) "km" else "mi"

/** Miles as the owner's distance unit, no decimals: "241 mi". */
internal fun Double.formatAutoDistance(distanceUnit: String): String {
    val value = if (isKm(distanceUnit)) this * KM_PER_MI else this
    return String.format(Locale.US, "%.0f %s", value, distanceUnitName(distanceUnit))
}

internal fun Int.formatAutoDistance(distanceUnit: String): String = toDouble().formatAutoDistance(distanceUnit)

/** "12,340 mi" for the odometer. */
internal fun Int.formatOdometer(distanceUnit: String): String {
    val value = if (isKm(distanceUnit)) (this * KM_PER_MI).toInt() else this
    return String.format(Locale.getDefault(), "%,d %s", value, distanceUnitName(distanceUnit))
}

/** "Updated 2 min ago" text from an epoch time. */
internal fun Long.relativeAgo(now: Long = System.currentTimeMillis()): String {
    if (this <= 0L) return "--"
    val minutes = ((now - this) / 60_000L).coerceAtLeast(0)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 24 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} d ago"
    }
}

/** "5 h 10 min" or "35 min". */
internal fun durationLabel(minutes: Int): String =
    if (minutes < 60) "$minutes min" else if (minutes % 60 == 0) "${minutes / 60} h" else "${minutes / 60} h ${minutes % 60} min"

internal fun EVStatus.isPlugged() = batteryPlugin != 0 || batteryCharge

internal fun EVStatus.isDc() = batteryPlugin == 1

/** The limit for the plug that is in, or the AC limit (then DC) when nothing is plugged. */
internal fun EVStatus.activeLimit(): Int? =
    (if (batteryPlugin == 1) dcChargeTarget else acChargeTarget) ?: acChargeTarget ?: dcChargeTarget

/** Minutes until the charge limit, only while charging. */
internal fun EVStatus.minutesLeft(): Int? {
    if (!batteryCharge) return null
    val t = remainChargeTime.firstOrNull()?.time?.takeIf { it.value > 0 } ?: return null
    return if (t.unit == 1) t.value else t.value * 60
}

internal fun temperatureLabel(value: String, apiUnit: Int, preferredUnit: String): String =
    "${apiTemperatureToPreferredValue(value, apiUnit, preferredUnit)}°"

private fun sameDay(a: Long, b: Long): Boolean {
    val ca = Calendar.getInstance().apply { timeInMillis = a }
    val cb = Calendar.getInstance().apply { timeInMillis = b }
    return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
}

internal fun isToday(ms: Long) = sameDay(ms, System.currentTimeMillis())

internal fun clockTime(context: Context, ms: Long): String =
    android.text.format.DateFormat.getTimeFormat(context).format(Date(ms))

/** Time today, or "Tue 8:12 AM" for an earlier day. */
internal fun tripTime(context: Context, ms: Long): String =
    if (isToday(ms)) clockTime(context, ms)
    else "${SimpleDateFormat("EEE", Locale.getDefault()).format(Date(ms))} ${clockTime(context, ms)}"

internal fun TripEntity.kwh(): Double? = totalWh?.takeIf { it > 0 }?.let { it / 1000.0 }

/** Distance per kWh in the owner's unit: "3.9 mi/kWh". */
internal fun efficiencyLabel(miles: Double?, kwh: Double?, distanceUnit: String): String? {
    if (miles == null || kwh == null || kwh <= 0.0 || miles <= 0.0) return null
    val d = if (isKm(distanceUnit)) miles * KM_PER_MI else miles
    return String.format(Locale.US, "%.1f %s/kWh", d / kwh, distanceUnitName(distanceUnit))
}

internal fun TripEntity.distanceLabel(distanceUnit: String): String? =
    distanceMi?.let {
        val d = if (isKm(distanceUnit)) it * KM_PER_MI else it
        String.format(Locale.US, "%.1f %s", d, distanceUnitName(distanceUnit))
    }

internal fun kwhLabel(kwh: Double) = String.format(Locale.US, "%.1f kWh", kwh)

internal fun money(v: Double) = String.format(Locale.US, "$%.2f", v)

/** "Tue · +38% in 5 h 10 min" for the last finished charge. */
internal fun ChargeSessionEntity.summaryTitle(): String {
    val day = SimpleDateFormat("EEE", Locale.getDefault()).format(Date(startMs))
    val minutes = ((endMs - startMs) / 60_000L).toInt().coerceAtLeast(1)
    return "$day · +${(endSoc - startSoc).coerceAtLeast(0)}% in ${durationLabel(minutes)}"
}

internal fun ChargeSessionEntity.summaryText(): String =
    listOfNotNull(kwhLabel(kwh), priceUsd?.let { money(it) }).joinToString(" · ")
