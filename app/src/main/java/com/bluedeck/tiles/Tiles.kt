package com.bluedeck.tiles

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.bluedeck.MainActivity
import com.bluedeck.R
import com.bluedeck.automation.QuickCommands
import com.bluedeck.data.models.WidgetVehicleSnapshot
import com.bluedeck.data.repository.PreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Quick Settings tiles. The state shown comes from the cached widget snapshot (Hyundai's copy, refreshed by the
 * background poll), so drawing a tile never calls the car. Taps run through [QuickActionActivity].
 */
abstract class BaseTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    abstract fun render(tile: Tile, s: WidgetVehicleSnapshot)
    /** The action to send on tap, or null to just open the app. */
    abstract fun actionFor(s: WidgetVehicleSnapshot): String?

    override fun onStartListening() { refresh() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun refresh() {
        scope.launch {
            val snap = PreferencesManager(applicationContext).widgetVehicleSnapshot.first()
            val tile = qsTile ?: return@launch
            if (snap.vehicleVin.isBlank()) {
                tile.state = Tile.STATE_UNAVAILABLE
                if (Build.VERSION.SDK_INT >= 29) tile.subtitle = "Open BlueDeck"
            } else render(tile, snap)
            tile.updateTile()
        }
    }

    override fun onClick() {
        scope.launch {
            val snap = PreferencesManager(applicationContext).widgetVehicleSnapshot.first()
            val action = actionFor(snap)
            val intent = if (action == null) Intent(this@BaseTile, MainActivity::class.java)
            else Intent(this@BaseTile, QuickActionActivity::class.java).putExtra(QuickCommands.EXTRA_ACTION, action)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this@BaseTile, action.hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            } else {
                @Suppress("DEPRECATION") startActivityAndCollapse(intent)
            }
        }
    }

    protected fun Tile.set(label: String, sub: String?, active: Boolean, iconRes: Int) {
        this.label = label
        this.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) this.subtitle = sub
        this.icon = Icon.createWithResource(applicationContext, iconRes)
    }
}

class LockTileService : BaseTile() {
    override fun render(tile: Tile, s: WidgetVehicleSnapshot) =
        tile.set("Lock", when (s.doorsLocked) { true -> "Locked"; false -> "Unlocked"; null -> "Unknown" }, s.doorsLocked == true, R.drawable.ic_widget_lock)
    override fun actionFor(s: WidgetVehicleSnapshot) = QuickCommands.LOCK
}

class UnlockTileService : BaseTile() {
    override fun render(tile: Tile, s: WidgetVehicleSnapshot) =
        tile.set("Unlock", if (s.doorsLocked == false) "Unlocked" else "Asks for your lock", s.doorsLocked == false, R.drawable.ic_widget_lock_open)
    override fun actionFor(s: WidgetVehicleSnapshot) = QuickCommands.UNLOCK
}

class ClimateTileService : BaseTile() {
    override fun render(tile: Tile, s: WidgetVehicleSnapshot) =
        tile.set("Climate", if (s.car.climateOn) "On" else "Off", s.car.climateOn, R.drawable.ic_tile_climate)
    override fun actionFor(s: WidgetVehicleSnapshot) = if (s.car.climateOn) QuickCommands.CLIMATE_OFF else QuickCommands.CLIMATE_ON
}

/** Read-only: shows charge level and charging state; tapping opens the app. */
class ChargeTileService : BaseTile() {
    override fun render(tile: Tile, s: WidgetVehicleSnapshot) {
        val soc = s.batteryPercent?.let { "$it%" } ?: "--"
        val sub = when {
            s.car.charging -> "$soc, charging"
            s.car.plugged -> "$soc, plugged in"
            else -> soc + (s.rangeMiles?.let { ", $it mi" } ?: "")
        }
        tile.set("Battery", sub, s.car.charging, R.drawable.ic_tile_charge)
    }
    override fun actionFor(s: WidgetVehicleSnapshot): String? = null

    companion object {
        /** Asks the system to redraw all four tiles (after a command or a new status read). */
        fun requestRefresh(context: Context) {
            listOf(LockTileService::class.java, UnlockTileService::class.java, ClimateTileService::class.java, ChargeTileService::class.java).forEach {
                runCatching { TileService.requestListeningState(context, ComponentName(context, it)) }
            }
        }
    }
}
