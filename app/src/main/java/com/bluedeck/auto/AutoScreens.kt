package com.bluedeck.auto

import android.graphics.Bitmap
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarColor
import androidx.car.app.model.CarIcon
import androidx.car.app.model.GridItem
import androidx.car.app.model.GridTemplate
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Pane
import androidx.car.app.model.PaneTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Tab
import androidx.car.app.model.TabContents
import androidx.car.app.model.TabTemplate
import androidx.car.app.model.Template
import androidx.car.app.versioning.CarAppApiLevels
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.bluedeck.R
import com.bluedeck.data.insights.InsightsPrefs
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.budget.RequestBudget
import kotlinx.coroutines.launch
import java.util.Locale

internal enum class AutoPage(val id: String, val label: String, val icon: Int) {
    CAR("car", "Car", R.drawable.ic_auto_car),
    CHARGING("charging", "Charging", R.drawable.ic_auto_charge),
    TRIPS("trips", "Trips", R.drawable.ic_auto_trips),
    HEALTH("health", "Health", R.drawable.ic_auto_health)
}

/** Re-draws a screen whenever the shared model changes, and stops listening when the screen goes away. */
private fun Screen.follow(model: AutoModel) {
    var off: (() -> Unit)? = null
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            if (off == null) off = model.listen { invalidate() }
            invalidate()
        }
        override fun onStop(owner: LifecycleOwner) { off?.invoke(); off = null }
    })
}

private fun CarContext.icon(res: Int): CarIcon =
    CarIcon.Builder(IconCompat.createWithResource(this, res)).setTint(CarColor.DEFAULT).build()

private fun bitmapIcon(bitmap: Bitmap): CarIcon = CarIcon.Builder(IconCompat.createWithBitmap(bitmap)).build()

private fun row(title: String, text: String? = null): Row =
    Row.Builder().setTitle(title).apply { if (!text.isNullOrBlank()) addText(text) }.build()

private fun CarContext.limit(type: Int, fallback: Int): Int =
    runCatching { getCarService(ConstraintManager::class.java).getContentLimit(type) }.getOrDefault(fallback)

/**
 * Builds the four pages. The tab shell and the older-host home grid both use these, so a page looks the
 * same either way; only the title and back arrow differ (a tab has neither).
 */
internal class AutoPages(private val model: AutoModel, private val screen: Screen) {
    private val ctx: CarContext get() = screen.carContext
    private val barCache = HashMap<String, Bitmap>()

    fun build(page: AutoPage, inTab: Boolean): Template = when (page) {
        AutoPage.CAR -> car(inTab)
        AutoPage.CHARGING -> charging(inTab)
        AutoPage.TRIPS -> trips(inTab)
        AutoPage.HEALTH -> health(inTab)
    }

    private fun refreshStrip(): ActionStrip = ActionStrip.Builder().addAction(
        Action.Builder()
            .setTitle("Refresh")
            .setIcon(ctx.icon(R.drawable.ic_widget_refresh))
            .setOnClickListener {
                CarToast.makeText(ctx, "Asking your car for fresh data", CarToast.LENGTH_SHORT).show()
                model.load(force = true)
            }
            .build()
    ).build()

    private fun PaneTemplate.Builder.chrome(page: AutoPage, inTab: Boolean) = apply {
        setActionStrip(refreshStrip())
        if (!inTab) { setTitle(page.label); setHeaderAction(Action.BACK) }
    }

    private fun canShowImage() = ctx.carAppApiLevel >= CarAppApiLevels.LEVEL_4

    // ── Car ────────────────────────────────────────────────────────────────

    private fun car(inTab: Boolean): Template {
        val st = model.state
        val status = st.status ?: return PaneTemplate.Builder(Pane.Builder().setLoading(true).build()).chrome(AutoPage.CAR, inTab).build()
        val ev = status.evStatus
        val pane = Pane.Builder()
        st.render?.let { if (canShowImage()) pane.setImage(bitmapIcon(it)) }

        val range = ev?.rangeMiles?.takeIf { it > 0 }?.formatAutoDistance(st.distanceUnit) ?: "--"
        val soc = ev?.let { "${it.batteryStatus}%" } ?: "--"
        pane.addRow(row("$range · $soc", ev?.activeLimit()?.let { "Charge limit $it%" }))

        pane.addRow(row(if (st.locked) "Locked" else "Unlocked", "Updated ${st.statusTime.relativeAgo()}"))

        val temp = status.airTemp?.let { temperatureLabel(it.value, it.unit, st.tempUnit) }
        pane.addRow(row(if (st.climateOn) "Climate on" + (temp?.let { " · $it" } ?: "") else "Climate off"))

        if (ev != null && ev.isPlugged()) {
            val parts = ArrayList<String>()
            parts += if (ev.batteryCharge) "Charging" else "Plugged in"
            if (ev.batteryCharge) {
                ev.chargingPowerKw?.takeIf { it > 0 }?.let { parts += "${powerLabel(it)} kW" }
                ev.minutesLeft()?.let { m -> parts += durationLabel(m) + (ev.activeLimit()?.let { " to $it%" } ?: "") }
            }
            pane.addRow(row(parts.joinToString(" · ")))
        }

        val lock = if (st.locked) AutoCommand.UNLOCK else AutoCommand.LOCK
        val climate = if (st.climateOn) AutoCommand.CLIMATE_OFF else AutoCommand.CLIMATE_ON
        pane.addAction(
            Action.Builder().setTitle(if (st.locked) "Unlock" else "Lock")
                .setOnClickListener { screen.screenManager.push(CommandScreen(model, lock)) }.build()
        )
        pane.addAction(
            Action.Builder().setTitle(if (st.climateOn) "Stop climate" else "Start climate")
                .setOnClickListener { screen.screenManager.push(CommandScreen(model, climate)) }.build()
        )
        return PaneTemplate.Builder(pane.build()).chrome(AutoPage.CAR, inTab).build()
    }

    // ── Charging ───────────────────────────────────────────────────────────

    private fun charging(inTab: Boolean): Template {
        val st = model.state
        val status = st.status ?: return PaneTemplate.Builder(Pane.Builder().setLoading(true).build()).chrome(AutoPage.CHARGING, inTab).build()
        val ev = status.evStatus
        val pane = Pane.Builder()
        if (ev == null) {
            pane.addRow(row("No battery data", "Open BlueDeck on your phone to refresh"))
            return PaneTemplate.Builder(pane.build()).chrome(AutoPage.CHARGING, inTab).build()
        }
        val limit = ev.activeLimit()
        if (canShowImage()) {
            val rangeText = ev.rangeMiles.takeIf { it > 0 }?.formatAutoDistance(st.distanceUnit) ?: "-- ${distanceUnitName(st.distanceUnit)}"
            val key = "${ev.batteryStatus}|$limit|$rangeText"
            val bar = barCache.getOrPut(key) {
                if (barCache.size > 6) barCache.clear()
                AutoBitmaps.chargeBar(ev.batteryStatus, limit, rangeText, ev.batteryCharge)
            }
            pane.setImage(bitmapIcon(bar))
        }
        val limits = listOfNotNull(ev.acChargeTarget?.let { "AC $it%" }, ev.dcChargeTarget?.let { "DC $it%" }).joinToString(" · ")

        if (ev.isPlugged()) {
            val kind = if (ev.isDc()) "DC" else "AC"
            val kw = ev.chargingPowerKw?.takeIf { it > 0 }
            if (ev.batteryCharge) {
                pane.addRow(row(if (kw != null) "${powerLabel(kw)} kW · $kind" else "Charging · $kind", "Charging"))
            } else {
                pane.addRow(row("Plugged in", "Not charging"))
            }
            ev.minutesLeft()?.let { m ->
                pane.addRow(row(durationLabel(m) + (limit?.let { " to $it%" } ?: " left"), "Time to target"))
            }
            if (limits.isNotEmpty()) pane.addRow(row("Charge limit", limits))
            sessionRow(st, ev.batteryStatus, ev.isDc())?.let { pane.addRow(it) }
        } else {
            pane.addRow(row("Not plugged in", limits.takeIf { it.isNotEmpty() }?.let { "Charge limit $it" }))
            val last = st.charges.maxByOrNull { it.startMs }
            if (last != null) pane.addRow(row("Last charge · ${last.summaryTitle()}", last.summaryText().ifBlank { null }))
            else pane.addRow(row("No charges yet", "Sessions appear once BlueDeck reads your status while charging"))
        }
        return PaneTemplate.Builder(pane.build()).chrome(AutoPage.CHARGING, inTab).build()
    }

    /** This session so far: energy from the charge gained times the usable pack, plus a cost when a rate is set. */
    private fun sessionRow(st: AutoState, soc: Int, dc: Boolean): Row? {
        val start = st.activeCharge?.startSoc ?: return null
        val gained = soc - start
        if (gained < 1) return null
        val app = ctx.applicationContext
        val kwh = gained / 100.0 * InsightsPrefs.usableKwh(app)
        val rate = if (dc) InsightsPrefs.publicRate(app) else InsightsPrefs.homeRate(app)
        val cost = rate.takeIf { it > 0 }?.let { "${money(kwh * it)} at ${String.format(Locale.US, "$%.3f", it)}/kWh" }
        return row("This session +$gained% · ${kwhLabel(kwh)}", cost)
    }

    private fun powerLabel(kw: Double) = if (kw >= 100) String.format(Locale.US, "%.0f", kw) else String.format(Locale.US, "%.1f", kw).removeSuffix(".0")

    // ── Trips ──────────────────────────────────────────────────────────────

    private fun trips(inTab: Boolean): Template {
        val st = model.state
        val list = ItemList.Builder()
        val all = st.trips.sortedByDescending { it.startMs }
        if (all.isEmpty()) {
            list.setNoItemsMessage("Trips appear after BlueDeck syncs with Hyundai (about twice a day)")
        } else {
            val today = all.filter { isToday(it.startMs) }
            if (today.isEmpty()) {
                list.addItem(row("No trips yet today"))
            } else {
                val miles = today.sumOf { it.distanceMi ?: 0.0 }
                val kwh = today.sumOf { it.kwh() ?: 0.0 }
                val dist = miles.formatAutoDistance(st.distanceUnit)
                val title = "Today · $dist"
                val detail = listOfNotNull(efficiencyLabel(miles, kwh, st.distanceUnit), kwh.takeIf { it > 0 }?.let { kwhLabel(it) })
                    .joinToString(" · ").ifBlank { null }
                list.addItem(row(title, detail))
            }
            val max = (ctx.limit(ConstraintManager.CONTENT_LIMIT_TYPE_LIST, 6) - 1).coerceAtLeast(1)
            val tripIcon = ctx.icon(R.drawable.ic_auto_car)
            for (t in all.take(max)) {
                val title = listOfNotNull(tripTime(ctx, t.startMs), t.distanceLabel(st.distanceUnit)).joinToString(" · ")
                val mins = (t.durationSeconds ?: t.driveSeconds)?.let { (it / 60).coerceAtLeast(1) }
                val text = listOfNotNull(t.kwh()?.let { kwhLabel(it) }, efficiencyLabel(t.distanceMi, t.kwh(), st.distanceUnit), mins?.let { durationLabel(it) })
                    .joinToString(" · ").ifBlank { null }
                list.addItem(
                    Row.Builder().setTitle(title).apply { if (text != null) addText(text) }
                        .setImage(tripIcon, Row.IMAGE_TYPE_ICON).build()
                )
            }
        }
        return ListTemplate.Builder().setSingleList(list.build()).setActionStrip(refreshStrip()).apply {
            if (!inTab) { setTitle(AutoPage.TRIPS.label); setHeaderAction(Action.BACK) }
        }.build()
    }

    // ── Health ─────────────────────────────────────────────────────────────

    private fun health(inTab: Boolean): Template {
        val st = model.state
        val status = st.status
        val tiles = ArrayList<GridItem>()
        if (status != null) {
            val tires = status.tirePressureStatus
            val lamp = status.tirePressureLamp
            if (tires != null) {
                val all = lamp?.allLow == 1
                val data = listOf(
                    Triple("Front left", tires.frontLeftPsi, all || lamp?.frontLeft == 1),
                    Triple("Front right", tires.frontRightPsi, all || lamp?.frontRight == 1),
                    Triple("Rear left", tires.rearLeftPsi, all || lamp?.rearLeft == 1),
                    Triple("Rear right", tires.rearRightPsi, all || lamp?.rearRight == 1)
                )
                data.forEachIndexed { i, (name, psi, low) ->
                    val value = if (psi > 0) psi.toString() else "--"
                    tiles += tile("$value psi".takeIf { psi > 0 } ?: "-- psi", name, AutoBitmaps.tile(value, "psi", low, wheel = i))
                }
            }
            val twelve = status.battery?.batteryLevel
            tiles += tile(twelve?.let { "$it%" } ?: "--", "12V battery",
                AutoBitmaps.tile(twelve?.let { "$it%" } ?: "--", "12V", twelve != null && twelve < 50))
            val odo = status.totalMileage
            val odoShort = String.format(Locale.getDefault(), "%,d", if (isKm(st.distanceUnit)) (odo * 1.609344).toInt() else odo)
            tiles += tile(odo.formatOdometer(st.distanceUnit), "Odometer", AutoBitmaps.tile(odoShort, distanceUnitName(st.distanceUnit), false))
            st.sohPercent?.let { soh ->
                val v = String.format(Locale.US, "%.0f%%", soh)
                tiles += tile(v, "Battery health", AutoBitmaps.tile(v, "health", soh < 80))
            }
        }
        val limit = ctx.limit(ConstraintManager.CONTENT_LIMIT_TYPE_GRID, 6)
        val list = ItemList.Builder().apply { tiles.take(limit).forEach { addItem(it) } }
        if (tiles.isEmpty()) list.setNoItemsMessage("No car health data yet")
        return GridTemplate.Builder().setSingleList(list.build()).setActionStrip(refreshStrip()).apply {
            if (ctx.carAppApiLevel >= CarAppApiLevels.LEVEL_6) setItemSize(GridTemplate.ITEM_SIZE_LARGE)
            if (!inTab) { setTitle(AutoPage.HEALTH.label); setHeaderAction(Action.BACK) }
        }.build()
    }

    /** A tile is information only: it has no click action. */
    private fun tile(title: String, text: String, image: Bitmap): GridItem =
        GridItem.Builder().setTitle(title).setText(text).setImage(bitmapIcon(image), GridItem.IMAGE_TYPE_LARGE).build()
}

/** The root screen: four tabs on hosts that have them (car API 6), otherwise a grid of the same four pages. */
internal class BlueDeckAutoScreen(carContext: CarContext, private val model: AutoModel) : Screen(carContext) {
    private val pages = AutoPages(model, this)
    private var active = AutoPage.CAR

    init { follow(model) }

    override fun onGetTemplate(): Template {
        val st = model.state
        if (st.error != null && st.status == null) return errorTemplate(st.error)
        return if (carContext.carAppApiLevel >= CarAppApiLevels.LEVEL_6) tabs(st) else home(st)
    }

    private fun errorTemplate(message: String): Template =
        MessageTemplate.Builder(message)
            .setTitle("Can't read your car")
            .setIcon(CarIcon.ERROR)
            .setHeaderAction(Action.APP_ICON)
            .addAction(Action.Builder().setTitle("Retry").setOnClickListener { model.load(force = false) }.build())
            .build()

    private fun tabs(st: AutoState): Template {
        val builder = TabTemplate.Builder(object : TabTemplate.TabCallback {
            override fun onTabSelected(tabContentId: String) {
                AutoPage.values().firstOrNull { it.id == tabContentId }?.let { active = it }
                invalidate()
            }
        }).setHeaderAction(Action.APP_ICON)
        if (st.loading && st.status == null) return builder.setLoading(true).build()
        AutoPage.values().forEach {
            builder.addTab(Tab.Builder().setTitle(it.label).setIcon(carContext.icon(it.icon)).setContentId(it.id).build())
        }
        return builder.setTabContents(TabContents.Builder(pages.build(active, inTab = true)).build())
            .setActiveTabContentId(active.id)
            .build()
    }

    private fun home(st: AutoState): Template {
        val grid = GridTemplate.Builder().setTitle("BlueDeck").setHeaderAction(Action.APP_ICON)
        if (st.loading && st.status == null) return grid.setLoading(true).build()
        val list = ItemList.Builder()
        AutoPage.values().forEach { page ->
            list.addItem(
                GridItem.Builder().setTitle(page.label)
                    .setImage(carContext.icon(page.icon), GridItem.IMAGE_TYPE_ICON)
                    .setOnClickListener { screenManager.push(PageScreen(carContext, model, page)) }
                    .build()
            )
        }
        return grid.setSingleList(list.build()).build()
    }
}

/** One page pushed from the older-host grid. */
internal class PageScreen(carContext: CarContext, private val model: AutoModel, private val page: AutoPage) : Screen(carContext) {
    private val pages = AutoPages(model, this)
    init { follow(model) }
    override fun onGetTemplate(): Template = pages.build(page, inTab = false)
}

/**
 * Confirm, send, report. Nothing is sent until the owner taps Confirm. If today's request budget is used up the
 * screen says so, and the owner can still go ahead.
 */
internal class CommandScreen(private val model: AutoModel, private val command: AutoCommand) : Screen(model.carContext) {
    private enum class Phase { CONFIRM, SENDING, FAILED }
    private var phase = Phase.CONFIRM
    private var failure = ""

    init { follow(model) }

    private fun icon(): CarIcon = carContext.icon(when (command) {
        AutoCommand.LOCK -> R.drawable.ic_widget_lock
        AutoCommand.UNLOCK -> R.drawable.ic_widget_lock_open
        else -> R.drawable.ic_tile_climate
    })

    override fun onGetTemplate(): Template = when (phase) {
        Phase.CONFIRM -> confirm()
        Phase.SENDING -> MessageTemplate.Builder("Sending…").setTitle(command.confirmTitle.removeSuffix("?")).setLoading(true).build()
        Phase.FAILED -> MessageTemplate.Builder(failure)
            .setTitle("Didn't go through")
            .setIcon(carContext.icon(R.drawable.ic_auto_alert))
            .setHeaderAction(Action.BACK)
            .addAction(Action.Builder().setTitle("Try again").setOnClickListener { send() }.build())
            .addAction(Action.Builder().setTitle("Close").setOnClickListener { screenManager.pop() }.build())
            .build()
    }

    private fun confirm(): Template {
        val name = model.state.vehicle?.displayName?.trim().orEmpty().ifBlank { "your car" }
        var body = when (command) {
            AutoCommand.CLIMATE_ON -> {
                val t = com.bluedeck.ui.theme.climateDisplayValueFromF(model.state.climateTempF, model.state.tempUnit)
                "Starts $name at $t° for ${model.state.climateMinutes} min."
            }
            AutoCommand.CLIMATE_OFF -> "Stops the climate on $name."
            AutoCommand.LOCK -> "Locks $name."
            AutoCommand.UNLOCK -> "Unlocks $name."
        }
        val budget = RequestBudget.load(carContext.applicationContext)
        body += when (budget.level) {
            RequestBudget.Level.EXHAUSTED -> " You've used all ${budget.budget} requests for today. This one still goes through."
            RequestBudget.Level.LOW -> " ${budget.remaining} of ${budget.budget} requests left today."
            else -> ""
        }
        return MessageTemplate.Builder(body)
            .setTitle(command.confirmTitle)
            .setIcon(icon())
            .setHeaderAction(Action.BACK)
            .addAction(Action.Builder().setTitle("Confirm").setFlags(Action.FLAG_PRIMARY).setOnClickListener { send() }.build())
            .addAction(Action.Builder().setTitle("Cancel").setOnClickListener { screenManager.pop() }.build())
            .build()
    }

    private fun send() {
        if (phase == Phase.SENDING) return
        phase = Phase.SENDING
        invalidate()
        lifecycleScope.launch {
            val error = model.run(command)
            if (error == null) {
                CarToast.makeText(carContext, command.sentLabel, CarToast.LENGTH_LONG).show()
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)) screenManager.pop()
            } else {
                failure = error
                phase = Phase.FAILED
                invalidate()
            }
        }
    }
}
