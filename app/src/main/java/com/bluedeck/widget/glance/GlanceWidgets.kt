package com.bluedeck.widget.glance

import android.content.Context
import android.content.ComponentName
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.bluedeck.EXTRA_ROUTE
import com.bluedeck.MainActivity
import com.bluedeck.automation.QuickCommands
import com.bluedeck.data.SurroundCache
import com.bluedeck.data.insights.ChargeLive
import com.bluedeck.data.models.WidgetVehicleSnapshot
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.tiles.QuickActionActivity
import kotlinx.coroutines.flow.first

// Material You widgets built with Glance. The older RemoteViews widgets in widget/ keep working beside them.
// All of them read only what the app already cached (the widget snapshot, charge state, last surround capture).

private val SMALL = DpSize(110.dp, 110.dp)
private val MEDIUM = DpSize(250.dp, 110.dp)   // Fold cover screen and wide slots
private val LARGE = DpSize(250.dp, 220.dp)

private fun open(context: Context, route: String? = null): androidx.glance.action.Action =
    if (route == null) actionStartActivity(ComponentName(context, MainActivity::class.java))
    else actionStartActivity(ComponentName(context, MainActivity::class.java), actionParametersOf(ActionParameters.Key<String>(EXTRA_ROUTE) to route))

private fun quick(context: Context, command: String): androidx.glance.action.Action =
    actionStartActivity(ComponentName(context, QuickActionActivity::class.java), actionParametersOf(ActionParameters.Key<String>(QuickCommands.EXTRA_ACTION) to command))

object GlanceWidgets {
    /** Redraw every Glance widget after a status read. */
    suspend fun updateAll(context: Context) {
        runCatching { StatusGlanceWidget().updateAll(context) }
        runCatching { ChargingGlanceWidget().updateAll(context) }
        runCatching { SnapshotGlanceWidget().updateAll(context) }
    }
}

@Composable
private fun Frame(onClick: androidx.glance.action.Action, content: @Composable () -> Unit) {
    Box(
        GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(24.dp).padding(14.dp).clickable(onClick),
        contentAlignment = Alignment.TopStart
    ) { content() }
}

@Composable private fun Big(text: String) = Text(text, style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 34.sp, fontWeight = FontWeight.Bold))
@Composable private fun Body(text: String) = Text(text, style = TextStyle(color = GlanceTheme.colors.onSurface, fontSize = 15.sp), maxLines = 1)
@Composable private fun Quiet(text: String) = Text(text, style = TextStyle(color = GlanceTheme.colors.onSurfaceVariant, fontSize = 13.sp), maxLines = 1)

// ── Status: charge, range, lock; buttons when there is room ───────────────────────────────────────

class StatusGlanceWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, MEDIUM, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snap = PreferencesManager(context).widgetVehicleSnapshot.first()
        provideContent { GlanceTheme { StatusContent(context, snap) } }
    }

    @Composable
    private fun StatusContent(context: Context, s: WidgetVehicleSnapshot) {
        val size = LocalSize.current
        val wide = size.width >= MEDIUM.width
        val tall = size.height >= LARGE.height
        val lock = when (s.doorsLocked) { true -> "Locked"; false -> "Unlocked"; null -> "Lock unknown" }
        Frame(open(context)) {
            Column(GlanceModifier.fillMaxSize()) {
                if (wide) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(GlanceModifier.defaultWeight()) {
                            Quiet(s.vehicleName)
                            Big(s.batteryPercent?.let { "$it%" } ?: "--")
                            Body(listOfNotNull(s.rangeMiles?.let { "$it mi" }, lock).joinToString("  "))
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Quiet(s.chargingLabel)
                            if (tall) { Quiet(s.detailOne); Quiet(s.detailTwo); Quiet(s.detailThree) }
                        }
                    }
                    Spacer(GlanceModifier.height(10.dp))
                    Row(GlanceModifier.fillMaxWidth()) {
                        androidx.glance.Button("Lock", quick(context, QuickCommands.LOCK), GlanceModifier.defaultWeight())
                        Spacer(GlanceModifier.width(8.dp))
                        androidx.glance.Button(if (s.car.climateOn) "Climate off" else "Climate on",
                            quick(context, if (s.car.climateOn) QuickCommands.CLIMATE_OFF else QuickCommands.CLIMATE_ON), GlanceModifier.defaultWeight())
                    }
                } else {
                    Quiet(s.vehicleName)
                    Big(s.batteryPercent?.let { "$it%" } ?: "--")
                    Body(s.rangeMiles?.let { "$it mi" } ?: "")
                    Quiet(lock)
                }
            }
        }
    }
}
class StatusGlanceReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = StatusGlanceWidget() }

// ── Charging: progress to the limit and time left ─────────────────────────────────────────────────

class ChargingGlanceWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, MEDIUM))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val live = ChargeLive.read(context)
        provideContent { GlanceTheme { ChargingContent(context, live) } }
    }

    @Composable
    private fun ChargingContent(context: Context, c: com.bluedeck.data.insights.ChargeLiveState?) {
        val wide = LocalSize.current.width >= MEDIUM.width
        Frame(open(context, "ev_charging")) {
            Column(GlanceModifier.fillMaxSize()) {
                when {
                    c == null -> { Quiet("Charging"); Body("No reading yet") }
                    !c.plugged -> { Quiet("Charging"); Big("${c.soc}%"); Body("Not plugged in") }
                    else -> {
                        Quiet(if (c.charging) "Charging to ${c.limit}%" else "Plugged in, not charging")
                        Big("${c.soc}%")
                        Spacer(GlanceModifier.height(6.dp))
                        LinearProgressIndicator(progress = (c.soc.toFloat() / c.limit.coerceAtLeast(1)).coerceIn(0f, 1f), modifier = GlanceModifier.fillMaxWidth())
                        Spacer(GlanceModifier.height(6.dp))
                        Body(listOfNotNull(c.minutesLeft?.let { if (it < 60) "$it min left" else "${it / 60} h ${it % 60} min left" }, c.kw?.let { String.format(java.util.Locale.US, "%.1f kW", it) }).joinToString("  ").ifBlank { "Waiting for the car" })
                        if (wide) Quiet("From Hyundai's copy, ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(c.at))}")
                    }
                }
            }
        }
    }
}
class ChargingGlanceReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = ChargingGlanceWidget() }

// ── Last surround snapshot ────────────────────────────────────────────────────────────────────────

class SnapshotGlanceWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(SMALL, MEDIUM, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snap = PreferencesManager(context).widgetVehicleSnapshot.first()
        val cache = SurroundCache(context)
        val at = cache.list(snap.vehicleVin).firstOrNull()
        val loaded = at?.let { cache.load(snap.vehicleVin, it) }
        // Widgets pass bitmaps through a size-limited binder, so keep it small.
        val image: Bitmap? = (loaded?.front ?: loaded?.top)?.let { b ->
            val scale = 480f / b.width.coerceAtLeast(1)
            if (scale < 1f) Bitmap.createScaledBitmap(b, 480, (b.height * scale).toInt().coerceAtLeast(1), true) else b
        }
        provideContent { GlanceTheme { SnapshotContent(context, image, at) } }
    }

    @Composable
    private fun SnapshotContent(context: Context, image: Bitmap?, at: Long?) {
        Frame(open(context, "surround_view")) {
            if (image == null) {
                Column(GlanceModifier.fillMaxSize()) { Quiet("Surround view"); Body("No snapshot yet") ; Quiet("Take one in Views") }
            } else {
                Column(GlanceModifier.fillMaxSize()) {
                    Image(ImageProvider(image), "Last surround view snapshot of the car", GlanceModifier.fillMaxWidth().defaultWeight().cornerRadius(12.dp))
                    Spacer(GlanceModifier.height(6.dp))
                    Quiet(at?.let { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(it)) } ?: "")
                }
            }
        }
    }
}
class SnapshotGlanceReceiver : GlanceAppWidgetReceiver() { override val glanceAppWidget: GlanceAppWidget = SnapshotGlanceWidget() }
