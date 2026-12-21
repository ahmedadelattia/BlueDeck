package com.bluedeck.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.bluedeck.MainActivity
import com.bluedeck.R
import com.bluedeck.data.models.CommandHistoryEntry
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.models.WidgetVehicleSnapshot
import com.bluedeck.data.models.hasFuelTelemetryFor
import com.bluedeck.data.models.totalRangeMilesFor
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.Result
import com.bluedeck.data.repository.SecureCredentialsManager
import com.bluedeck.data.repository.VehicleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

open class VehicleWidgetProvider : AppWidgetProvider() {

    protected open val widgetKind: WidgetKind = WidgetKind.FULL

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { appWidgetId ->
            updateWidget(context.applicationContext, appWidgetManager, appWidgetId, widgetKind)
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        refreshAll(context.applicationContext)
    }

    companion object {
        internal const val ACTION_REFRESH = "com.bluedeck.widget.REFRESH"
        internal const val ACTION_LOCK = "com.bluedeck.widget.LOCK"
        internal const val ACTION_UNLOCK = "com.bluedeck.widget.UNLOCK"
        internal const val ACTION_CLIMATE = "com.bluedeck.widget.CLIMATE"
        internal const val EXTRA_FROM_NOTIFICATION = "from_notification"

        /** Sends a lock request when fired, without opening the app. Used by the "left unlocked" notification. */
        fun lockFromNotificationIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 60,
            Intent(context, WidgetActionReceiver::class.java).apply {
                action = ACTION_LOCK
                setPackage(context.packageName)
                putExtra(EXTRA_FROM_NOTIFICATION, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        internal val widgetActions = setOf(ACTION_REFRESH, ACTION_LOCK, ACTION_UNLOCK, ACTION_CLIMATE)

        private val providers = listOf(
            VehicleWidgetProvider::class.java,
            BatteryWidgetProvider::class.java,
            BatteryWideWidgetProvider::class.java,
            LockWidgetProvider::class.java,
            UnlockWidgetProvider::class.java,
            ClimateWidgetProvider::class.java,
            RefreshWidgetProvider::class.java,
            ControlsWidgetProvider::class.java,
            CarWidgetProvider::class.java
        )

        fun refreshAll(context: Context) {
            val appContext = context.applicationContext
            val appWidgetManager = AppWidgetManager.getInstance(appContext)
            providers.forEach { providerClass ->
                val ids = appWidgetManager.getAppWidgetIds(ComponentName(appContext, providerClass))
                val kind = kindForProvider(providerClass)
                ids.forEach { appWidgetId -> updateWidget(appContext, appWidgetManager, appWidgetId, kind) }
            }
        }

        private fun kindForProvider(providerClass: Class<out AppWidgetProvider>): WidgetKind = when (providerClass) {
            BatteryWidgetProvider::class.java -> WidgetKind.BATTERY_COMPACT
            BatteryWideWidgetProvider::class.java -> WidgetKind.BATTERY_WIDE
            LockWidgetProvider::class.java -> WidgetKind.LOCK
            UnlockWidgetProvider::class.java -> WidgetKind.UNLOCK
            ClimateWidgetProvider::class.java -> WidgetKind.CLIMATE
            RefreshWidgetProvider::class.java -> WidgetKind.REFRESH
            ControlsWidgetProvider::class.java -> WidgetKind.CONTROLS
            CarWidgetProvider::class.java -> WidgetKind.CAR
            else -> WidgetKind.FULL
        }

        private fun updateWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, kind: WidgetKind) {
            CoroutineScope(Dispatchers.IO).launch {
                val preferencesManager = PreferencesManager(context.applicationContext)
                val snapshot = preferencesManager.widgetVehicleSnapshot.first()
                val distanceUnit = preferencesManager.distanceUnit.first()
                val carBitmap = if (kind == WidgetKind.CAR) runCatching { renderCarBitmap(context, snapshot.car) }.getOrNull() else null
                val views = buildViews(context, snapshot, kind, distanceUnit, carBitmap)
                appWidgetManager.updateAppWidget(appWidgetId, views)
            }
        }

        internal fun buildViews(
            context: Context,
            snapshot: WidgetVehicleSnapshot,
            kind: WidgetKind,
            distanceUnit: String,
            carBitmap: android.graphics.Bitmap? = null
        ): RemoteViews {
            val views = RemoteViews(context.packageName, kind.layoutRes)
            val openPendingIntent = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            return when (kind) {
                WidgetKind.CAR -> buildCarWidget(context, views, snapshot, openPendingIntent, distanceUnit, carBitmap)
                WidgetKind.FULL -> buildFullWidget(context, views, snapshot, openPendingIntent, distanceUnit)
                WidgetKind.BATTERY_COMPACT -> buildBatteryCompactWidget(context, views, snapshot, openPendingIntent, distanceUnit)
                WidgetKind.BATTERY_WIDE -> buildBatteryWideWidget(context, views, snapshot, openPendingIntent, distanceUnit)
                WidgetKind.LOCK -> buildActionWidget(context, views, snapshot, "Lock", lockStatus(snapshot), ACTION_LOCK, 21, "Lock vehicle doors")
                WidgetKind.UNLOCK -> buildActionWidget(context, views, snapshot, "Unlock", lockStatus(snapshot), ACTION_UNLOCK, 22, "Unlock vehicle doors")
                WidgetKind.CLIMATE -> buildActionWidget(context, views, snapshot, "Climate", climateStateText(snapshot), ACTION_CLIMATE, 23, "Start cabin climate")
                WidgetKind.REFRESH -> buildActionWidget(context, views, snapshot, "Refresh", updatedStatus(snapshot), ACTION_REFRESH, 24, "Refresh vehicle status")
                WidgetKind.CONTROLS -> buildControlsWidget(context, views, snapshot, openPendingIntent)
            }
        }

        // ── Top-down car: the car, the lock, the battery, one action ──

        private fun buildCarWidget(
            context: Context,
            views: RemoteViews,
            snapshot: WidgetVehicleSnapshot,
            openPendingIntent: PendingIntent,
            distanceUnit: String,
            carBitmap: android.graphics.Bitmap?
        ): RemoteViews {
            views.setOnClickPendingIntent(R.id.widget_root, openPendingIntent)
            if (carBitmap != null) {
                views.setImageViewBitmap(R.id.widget_car_image, carBitmap)
                views.setViewVisibility(R.id.widget_car_image, View.VISIBLE)
                views.setContentDescription(R.id.widget_car_image, carDescription(snapshot))
            } else {
                // No top-down art for this car: the widget becomes a plain status card.
                views.setViewVisibility(R.id.widget_car_image, View.GONE)
            }
            val open = openPanelNames(snapshot.car)
            val busy = snapshot.message.takeIf { isWidgetActionMessage(it) }
            val line = when {
                busy != null -> busy
                open.isNotEmpty() -> open.joinToString(", ") + " open"
                else -> listOfNotNull(snapshot.vehicleName.ifBlank { null }, freshness(snapshot)).joinToString(" · ")
            }
            views.setTextViewText(R.id.widget_status_line, line)
            views.setTextColor(R.id.widget_status_line, context.getColor(if (open.isNotEmpty() && busy == null) R.color.widget_attention else R.color.widget_text_secondary))

            val locked = snapshot.doorsLocked
            views.setTextViewText(R.id.widget_lock_status, lockStatus(snapshot))
            views.setImageViewResource(R.id.widget_lock_icon, if (locked == false) R.drawable.ic_widget_lock_open else R.drawable.ic_widget_lock)
            val lockColor = context.getColor(if (locked == false) R.color.widget_attention else R.color.widget_text)
            views.setTextColor(R.id.widget_lock_status, lockColor)
            views.setInt(R.id.widget_lock_icon, "setColorFilter", lockColor)
            val actionLabel = if (locked == true) "Unlock" else "Lock"
            views.setTextViewText(R.id.widget_primary_action, actionLabel)
            views.setOnClickPendingIntent(
                R.id.widget_primary_action,
                widgetPendingIntent(context, if (locked == true) ACTION_UNLOCK else ACTION_LOCK, 50)
            )
            views.setContentDescription(R.id.widget_primary_action, if (locked == true) "Unlock vehicle doors" else "Lock vehicle doors")
            views.setOnClickPendingIntent(R.id.widget_refresh_button, widgetPendingIntent(context, ACTION_REFRESH, 51))
            setBatteryViews(context, views, snapshot, distanceUnit)
            return views
        }

        private fun carDescription(snapshot: WidgetVehicleSnapshot): String {
            val open = openPanelNames(snapshot.car)
            return "Top view of the car. " + lockStatus(snapshot) + ". " +
                if (open.isEmpty()) "Doors, hood and trunk closed." else open.joinToString(", ") + " open."
        }

        // ── The classic widgets, restyled ──

        private fun buildFullWidget(
            context: Context,
            views: RemoteViews,
            snapshot: WidgetVehicleSnapshot,
            openPendingIntent: PendingIntent,
            distanceUnit: String
        ): RemoteViews {
            views.setOnClickPendingIntent(R.id.widget_root, openPendingIntent)
            views.setTextViewText(R.id.widget_vehicle_name, snapshot.vehicleName.ifBlank { "BlueDeck" })
            setLockText(context, views, snapshot)
            setBatteryViews(context, views, snapshot, distanceUnit)
            views.setTextViewText(R.id.widget_status_line, summaryLine(snapshot))
            views.setOnClickPendingIntent(R.id.widget_refresh_button, widgetPendingIntent(context, ACTION_REFRESH, 10))
            views.setOnClickPendingIntent(R.id.widget_lock_button, widgetPendingIntent(context, ACTION_LOCK, 11))
            views.setOnClickPendingIntent(R.id.widget_unlock_button, widgetPendingIntent(context, ACTION_UNLOCK, 12))
            views.setOnClickPendingIntent(R.id.widget_climate_button, widgetPendingIntent(context, ACTION_CLIMATE, 13))
            views.setContentDescription(R.id.widget_refresh_button, "Refresh vehicle status")
            views.setContentDescription(R.id.widget_lock_button, "Lock vehicle doors")
            views.setContentDescription(R.id.widget_unlock_button, "Unlock vehicle doors")
            views.setContentDescription(R.id.widget_climate_button, "Start cabin climate")
            return views
        }

        private fun buildBatteryCompactWidget(
            context: Context,
            views: RemoteViews,
            snapshot: WidgetVehicleSnapshot,
            openPendingIntent: PendingIntent,
            distanceUnit: String
        ): RemoteViews {
            views.setOnClickPendingIntent(R.id.widget_root, openPendingIntent)
            views.setTextViewText(R.id.widget_vehicle_name, snapshot.vehicleName.ifBlank { "BlueDeck" })
            setBatteryViews(context, views, snapshot, distanceUnit)
            views.setOnClickPendingIntent(R.id.widget_refresh_button, widgetPendingIntent(context, ACTION_REFRESH, 30))
            views.setContentDescription(R.id.widget_refresh_button, "Refresh vehicle status")
            return views
        }

        private fun buildBatteryWideWidget(
            context: Context,
            views: RemoteViews,
            snapshot: WidgetVehicleSnapshot,
            openPendingIntent: PendingIntent,
            distanceUnit: String
        ): RemoteViews {
            views.setOnClickPendingIntent(R.id.widget_root, openPendingIntent)
            views.setTextViewText(R.id.widget_vehicle_name, snapshot.vehicleName.ifBlank { "BlueDeck" })
            setLockText(context, views, snapshot)
            setBatteryViews(context, views, snapshot, distanceUnit)
            views.setTextViewText(R.id.widget_status_line, summaryLine(snapshot))
            views.setOnClickPendingIntent(R.id.widget_refresh_button, widgetPendingIntent(context, ACTION_REFRESH, 31))
            views.setContentDescription(R.id.widget_refresh_button, "Refresh vehicle status")
            return views
        }

        private fun buildActionWidget(
            context: Context,
            views: RemoteViews,
            snapshot: WidgetVehicleSnapshot,
            title: String,
            status: String,
            action: String,
            requestCode: Int,
            description: String
        ): RemoteViews {
            views.setOnClickPendingIntent(R.id.widget_root, widgetPendingIntent(context, action, requestCode))
            views.setTextViewText(R.id.widget_action_button, title)
            views.setTextViewText(R.id.widget_action_title, status)
            val attention = snapshot.doorsLocked == false && (action == ACTION_LOCK || action == ACTION_UNLOCK)
            views.setTextColor(R.id.widget_action_title, context.getColor(if (attention) R.color.widget_attention else R.color.widget_text_secondary))
            views.setOnClickPendingIntent(R.id.widget_action_button, widgetPendingIntent(context, action, requestCode + 100))
            views.setContentDescription(R.id.widget_action_button, description)
            return views
        }

        private fun buildControlsWidget(
            context: Context,
            views: RemoteViews,
            snapshot: WidgetVehicleSnapshot,
            openPendingIntent: PendingIntent
        ): RemoteViews {
            views.setOnClickPendingIntent(R.id.widget_root, openPendingIntent)
            setLockText(context, views, snapshot)
            views.setOnClickPendingIntent(R.id.widget_lock_button, widgetPendingIntent(context, ACTION_LOCK, 40))
            views.setOnClickPendingIntent(R.id.widget_unlock_button, widgetPendingIntent(context, ACTION_UNLOCK, 41))
            views.setContentDescription(R.id.widget_lock_button, "Lock vehicle doors")
            views.setContentDescription(R.id.widget_unlock_button, "Unlock vehicle doors")
            return views
        }

        // ── Shared text and state ──

        /** True while a command or refresh is in flight or just failed; shown instead of the usual line. */
        private fun isWidgetActionMessage(value: String): Boolean {
            val text = value.trim()
            return text.endsWith("…") ||
                text.contains("from widget", ignoreCase = true) ||
                text.contains("timed out", ignoreCase = true) ||
                text.contains("Open BlueDeck", ignoreCase = true)
        }

        private fun freshness(snapshot: WidgetVehicleSnapshot): String? =
            snapshot.updatedAtMillis.takeIf { it > 0L }?.let { formatWidgetTime(it) }

        /** "Closed · Climate off · 3:42 PM", or what is open or happening. */
        private fun summaryLine(snapshot: WidgetVehicleSnapshot): String {
            snapshot.message.takeIf { isWidgetActionMessage(it) }?.let { return it }
            val open = openPanelNames(snapshot.car)
            val opening = if (open.isNotEmpty()) open.joinToString(", ") + " open" else when {
                snapshot.detailOne.startsWith("Open:") -> snapshot.detailOne.removePrefix("Open: ") + " open"
                else -> "Closed"
            }
            return listOfNotNull(
                opening,
                snapshot.chargingLabel.takeIf { it.contains("charg", true) || it.contains("plug", true) },
                snapshot.detailTwo.takeIf { it.isNotBlank() && it != "Climate off" },
                freshness(snapshot)
            ).joinToString(" · ")
        }

        private fun climateStateText(snapshot: WidgetVehicleSnapshot): String =
            snapshot.detailTwo.ifBlank { "" }.let { if (it == "Climate off") "Off" else it.removePrefix("Climate ").replaceFirstChar { c -> c.uppercase() } }

        private fun setLockText(context: Context, views: RemoteViews, snapshot: WidgetVehicleSnapshot) {
            views.setTextViewText(R.id.widget_lock_status, lockStatus(snapshot))
            views.setTextColor(
                R.id.widget_lock_status,
                context.getColor(if (snapshot.doorsLocked == false) R.color.widget_attention else R.color.widget_text_secondary)
            )
        }

        /** Battery text, range and bar. Neutral by default; green only while charging, red at 10% or less. */
        private fun setBatteryViews(context: Context, views: RemoteViews, snapshot: WidgetVehicleSnapshot, distanceUnit: String) {
            val percent = snapshot.batteryPercent?.coerceIn(0, 100)
            views.setTextViewText(R.id.widget_battery, percent?.let { "$it%" } ?: "—")
            views.setTextViewText(R.id.widget_range, snapshot.rangeMiles?.let { formatWidgetDistance(it, distanceUnit) } ?: "")
            views.setProgressBar(R.id.widget_battery_progress, 100, percent ?: 0, percent == null)
            val charging = snapshot.car.charging || snapshot.chargingLabel.startsWith("Charging")
            val tint = when {
                percent != null && percent <= 10 -> R.color.widget_error
                charging -> R.color.widget_charging
                else -> R.color.widget_text
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                views.setColorStateList(
                    R.id.widget_battery_progress, "setProgressTintList",
                    android.content.res.ColorStateList.valueOf(context.getColor(tint))
                )
            }
            if (percent != null && percent <= 10) views.setTextColor(R.id.widget_battery, context.getColor(R.color.widget_error))
            else views.setTextColor(R.id.widget_battery, context.getColor(R.color.widget_text))
            views.setContentDescription(
                R.id.widget_battery_progress,
                percent?.let { "Vehicle battery $it percent" } ?: "Vehicle battery level unavailable"
            )
        }

        private fun formatWidgetDistance(miles: Int, distanceUnit: String): String {
            return if (distanceUnit.equals("KM", ignoreCase = true)) {
                "${(miles * 1.609344).roundToInt()} km"
            } else {
                "$miles mi"
            }
        }

        private fun lockStatus(snapshot: WidgetVehicleSnapshot): String = when (snapshot.doorsLocked) {
            true -> "Locked"
            false -> "Unlocked"
            null -> "—"
        }

        private fun updatedStatus(snapshot: WidgetVehicleSnapshot): String {
            return if (snapshot.updatedAtMillis > 0L) formatWidgetTime(snapshot.updatedAtMillis) else snapshot.message
        }

        /**
         * Lock and refresh go to a private receiver. Unlock and climate-start open the invisible
         * QuickActionActivity, which asks for the phone's biometric or screen lock first (same as the tiles).
         */
        private fun widgetPendingIntent(context: Context, action: String, requestCode: Int): PendingIntent {
            val quick = when (action) {
                ACTION_UNLOCK -> com.bluedeck.automation.QuickCommands.UNLOCK
                ACTION_CLIMATE -> com.bluedeck.automation.QuickCommands.CLIMATE_ON
                else -> null
            }
            if (quick != null) {
                val intent = Intent(context, com.bluedeck.tiles.QuickActionActivity::class.java).apply {
                    this.action = action
                    putExtra(com.bluedeck.automation.QuickCommands.EXTRA_ACTION, quick)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            }
            val intent = Intent(context, WidgetActionReceiver::class.java).apply {
                this.action = action
                setPackage(context.packageName)
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }


        private fun acceptedByBrand(vehicle: Vehicle): String = when (vehicle.brandIndicator.trim().uppercase()) {
            "K" -> "Accepted by Kia"
            "G" -> "Accepted by Genesis"
            else -> "Accepted by Hyundai"
        }

        internal suspend fun handleWidgetAction(context: Context, action: String): String? {
            val preferencesManager = PreferencesManager(context.applicationContext)
            val repository = VehicleRepository(
                preferencesManager,
                SecureCredentialsManager(context.applicationContext),
                com.bluedeck.data.demo.DemoVehicleStore()
            )
            val actionLabel = when (action) {
                ACTION_REFRESH -> "Widget refresh"
                ACTION_LOCK -> "Widget lock"
                ACTION_UNLOCK -> "Widget unlock"
                ACTION_CLIMATE -> "Widget climate"
                else -> "Widget action"
            }

            preferencesManager.setWidgetMessage(
                when (action) {
                    ACTION_REFRESH -> "Refreshing…"
                    ACTION_LOCK -> "Sending lock…"
                    ACTION_UNLOCK -> "Sending unlock…"
                    ACTION_CLIMATE -> "Sending climate…"
                    else -> "Working…"
                }
            )
            refreshAll(context)

            val result = withTimeoutOrNull(25_000L) {
                val vehicle = selectedVehicle(repository, preferencesManager)
                    ?: return@withTimeoutOrNull Result.Error("Open BlueDeck to select a vehicle")

                when (action) {
                    ACTION_REFRESH -> refreshVehicleStatus(repository, preferencesManager, context, vehicle, "Refreshed from widget")
                    ACTION_LOCK -> {
                        val command = repository.lockDoors(
                            vin = vehicle.vin,
                            registrationId = vehicle.regId,
                            generation = vehicle.generation,
                            brandIndicator = vehicle.brandIndicator
                        )
                        if (command is Result.Success) {
                            recordWidgetHistory(preferencesManager, vehicle, actionLabel, acceptedByBrand(vehicle), true)
                            refreshVehicleStatus(repository, preferencesManager, context, vehicle, "Lock sent from widget")
                        } else command
                    }
                    ACTION_UNLOCK -> {
                        val command = repository.unlockDoors(
                            vin = vehicle.vin,
                            registrationId = vehicle.regId,
                            generation = vehicle.generation,
                            brandIndicator = vehicle.brandIndicator
                        )
                        if (command is Result.Success) {
                            recordWidgetHistory(preferencesManager, vehicle, actionLabel, acceptedByBrand(vehicle), true)
                            refreshVehicleStatus(repository, preferencesManager, context, vehicle, "Unlock sent from widget")
                        } else command
                    }
                    ACTION_CLIMATE -> {
                        val temp = preferencesManager.defaultClimateTemp.first()
                        val duration = preferencesManager.defaultClimateDurationMinutes.first()
                        val command = repository.startClimate(
                            vin = vehicle.vin,
                            tempF = temp,
                            durationMinutes = duration,
                            isEv = vehicle.isEV,
                            registrationId = vehicle.regId,
                            generation = vehicle.generation,
                            brandIndicator = vehicle.brandIndicator
                        )
                        if (command is Result.Success) {
                            recordWidgetHistory(preferencesManager, vehicle, actionLabel, "Cabin ${temp}°F · ${duration} min", true)
                            refreshVehicleStatus(repository, preferencesManager, context, vehicle, "Climate sent from widget")
                        } else command
                    }
                    else -> Result.Error("Unsupported widget action")
                }
            } ?: Result.Error("Widget action timed out")

            if (result is Result.Error) {
                recordWidgetHistory(preferencesManager, null, actionLabel, result.message, false)
                preferencesManager.setWidgetMessage(result.message.take(42))
                refreshAll(context)
                return result.message
            }
            return null
        }

        private suspend fun selectedVehicle(
            repository: VehicleRepository,
            preferencesManager: PreferencesManager
        ): Vehicle? {
            val selectedVin = preferencesManager.selectedVin.first().orEmpty()
            val snapshot = preferencesManager.widgetVehicleSnapshot.first()

            val vehicles = when (val vehiclesResult = repository.getVehicles()) {
                is Result.Success -> vehiclesResult.data
                else -> emptyList()
            }
            if (vehicles.isNotEmpty()) {
                return vehicles.find { it.vin == selectedVin }
                    ?: vehicles.find { it.vin == snapshot.vehicleVin }
                    ?: vehicles.firstOrNull()
            }

            val cachedVin = snapshot.vehicleVin.ifBlank { selectedVin }
            if (cachedVin.isBlank()) return null

            val cachedRegistrationId = snapshot.registrationId.ifBlank { snapshot.vehicleId }
            return Vehicle(
                vin = cachedVin,
                vehicleIdentifier = snapshot.vehicleId,
                enrollmentId = snapshot.vehicleId,
                regId = cachedRegistrationId,
                generation = snapshot.generation.ifBlank { "3" },
                nickname = snapshot.vehicleName.takeIf { it.isNotBlank() && it != "BlueDeck" }.orEmpty(),
                brandIndicator = snapshot.brandIndicator.ifBlank { "H" },
                modelCode = snapshot.modelCode
            )
        }

        private suspend fun refreshVehicleStatus(
            repository: VehicleRepository,
            preferencesManager: PreferencesManager,
            context: Context,
            vehicle: Vehicle,
            message: String
        ): Result<VehicleStatusData> {
            return when (val result = repository.getVehicleStatus(
                vin = vehicle.vin,
                forceRefresh = false, // Hyundai's copy only; a live pull would wake the car
                registrationId = vehicle.regId,
                generation = vehicle.generation,
                brandIndicator = vehicle.brandIndicator
            )) {
                is Result.Success -> {
                    preferencesManager.cacheWidgetSnapshot(buildWidgetSnapshot(context, vehicle, result.data, message))
                    refreshAll(context)
                    result
                }
                is Result.Error -> {
                    preferencesManager.setWidgetMessage(result.message.take(42))
                    refreshAll(context)
                    result
                }
                else -> result
            }
        }

        private suspend fun recordWidgetHistory(
            preferencesManager: PreferencesManager,
            vehicle: Vehicle?,
            title: String,
            detail: String,
            successful: Boolean
        ) {
            preferencesManager.addCommandHistoryEntry(
                CommandHistoryEntry(
                    timestampMillis = System.currentTimeMillis(),
                    title = title,
                    detail = detail,
                    successful = successful,
                    vehicleName = vehicle?.displayName.orEmpty()
                )
            )
        }

        private fun formatWidgetTime(timestampMillis: Long): String {
            return SimpleDateFormat("h:mm a", Locale.US).format(Date(timestampMillis))
        }
    }
}

enum class WidgetKind(val layoutRes: Int) {
    CAR(R.layout.widget_car),
    FULL(R.layout.widget_vehicle),
    BATTERY_COMPACT(R.layout.widget_battery_compact),
    BATTERY_WIDE(R.layout.widget_battery_wide),
    LOCK(R.layout.widget_action_small),
    UNLOCK(R.layout.widget_action_small),
    CLIMATE(R.layout.widget_action_small),
    REFRESH(R.layout.widget_action_small),
    CONTROLS(R.layout.widget_controls_small)
}

class CarWidgetProvider : VehicleWidgetProvider() {
    override val widgetKind: WidgetKind = WidgetKind.CAR
}

class BatteryWidgetProvider : VehicleWidgetProvider() {
    override val widgetKind: WidgetKind = WidgetKind.BATTERY_COMPACT
}

class BatteryWideWidgetProvider : VehicleWidgetProvider() {
    override val widgetKind: WidgetKind = WidgetKind.BATTERY_WIDE
}

class LockWidgetProvider : VehicleWidgetProvider() {
    override val widgetKind: WidgetKind = WidgetKind.LOCK
}

class UnlockWidgetProvider : VehicleWidgetProvider() {
    override val widgetKind: WidgetKind = WidgetKind.UNLOCK
}

class ClimateWidgetProvider : VehicleWidgetProvider() {
    override val widgetKind: WidgetKind = WidgetKind.CLIMATE
}

class RefreshWidgetProvider : VehicleWidgetProvider() {
    override val widgetKind: WidgetKind = WidgetKind.REFRESH
}

class ControlsWidgetProvider : VehicleWidgetProvider() {
    override val widgetKind: WidgetKind = WidgetKind.CONTROLS
}

class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            VehicleWidgetProvider.refreshAll(context)
            val pending = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val prefs = PreferencesManager(context.applicationContext)
                    val enabled = prefs.walkAwayLockEnabled.first()
                    val selectedDevice = prefs.walkAwayBluetoothAddress.first()
                    if (enabled && !selectedDevice.isNullOrBlank()) {
                        com.bluedeck.automation.WalkAwayBluetoothMonitorService.start(context)
                    }
                } finally {
                    pending.finish()
                }
            }
        }
    }
}

/**
 * Handles widget and notification button presses. Not exported: only this app's own PendingIntents reach it,
 * so no other app can lock, refresh or otherwise drive the car through it. (Unlock and climate go through
 * QuickActionActivity, which asks for biometrics.)
 */
class WidgetActionReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in VehicleWidgetProvider.widgetActions) return
        // Unlock and climate must never run without the biometric gate, even from our own broadcast.
        if (action == VehicleWidgetProvider.ACTION_UNLOCK || action == VehicleWidgetProvider.ACTION_CLIMATE) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val error = VehicleWidgetProvider.handleWidgetAction(context.applicationContext, action)
                if (intent.getBooleanExtra(VehicleWidgetProvider.EXTRA_FROM_NOTIFICATION, false)) {
                    com.bluedeck.automation.CommandNotifications.notifyResult(
                        context.applicationContext,
                        if (error == null) "Lock sent" else "Lock failed",
                        if (error == null) "Hyundai accepted the lock request. It isn't confirmed by the car yet." else error
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
