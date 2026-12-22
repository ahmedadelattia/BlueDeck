package com.bluedeck.auto

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat
import com.bluedeck.R
import com.bluedeck.data.budget.RequestBudget
import com.bluedeck.data.models.VehicleStatusData
import com.bluedeck.data.obd.db.ObdSampleDao
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.VehicleRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

/**
 * What Android Auto actually shows for a sideloaded BlueDeck. The templated car app ([BlueDeckCarAppService])
 * only appears on a real car when installed from Google Play, so this media-style listing carries the same
 * four tabs (Car, Charging, Trips, Health) as picture tiles.
 *
 * Lock and climate are folders that open a confirm tile. Commands run only from a tap on that tile
 * ([MediaSessionCompat.Callback.onPlayFromMediaId]), never from loading a list, and each confirm id works
 * once and expires, so a replayed or cached id cannot send anything.
 */
@AndroidEntryPoint
class BlueDeckMediaBrowserService : MediaBrowserServiceCompat() {

    @Inject lateinit var vehicleRepository: VehicleRepository
    @Inject lateinit var preferencesManager: PreferencesManager
    @Inject lateinit var obdSamples: ObdSampleDao

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var mediaSession: MediaSessionCompat
    private val stateLock = Mutex()
    private var cached: AutoState? = null
    private var carArt: Bitmap? = null
    /** Confirm ids handed to the car screen that are still good, with when they stop being good. */
    private val tickets = HashMap<String, Long>()
    /** What each information tile says, so tapping one shows it instead of a blank player. */
    private val shown = HashMap<String, Pair<String, String>>()

    override fun onCreate() {
        super.onCreate()
        mediaSession = MediaSessionCompat(this, "BlueDeckMediaBrowser").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) = onTap(mediaId.orEmpty())
            })
            isActive = true
        }
        publishPlayback(PlaybackStateCompat.STATE_NONE, "BlueDeck", "Car status")
        sessionToken = mediaSession.sessionToken
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? {
        // Vehicle status is private: only Android Auto and the system may browse it, not any app on the phone.
        if (!isTrustedBrowser(clientPackageName, clientUid)) {
            android.util.Log.w("BlueDeckAuto", "Refused media browser client $clientPackageName")
            return null
        }
        return BrowserRoot(ROOT_ID, Bundle().apply {
            putBoolean("android.media.browse.CONTENT_STYLE_SUPPORTED", true)
            putInt(STYLE_BROWSABLE, STYLE_LIST)
            putInt(STYLE_PLAYABLE, STYLE_GRID)
        })
    }

    private fun isTrustedBrowser(pkg: String, uid: Int): Boolean {
        if (com.bluedeck.BuildConfig.DEBUG) return true
        if (uid == android.os.Process.SYSTEM_UID || uid == android.os.Process.myUid()) return true
        val pm = packageManager
        // the caller must really be the package it claims to be
        if (pm.getPackagesForUid(uid)?.contains(pkg) != true) return false
        if (pkg !in TRUSTED_PACKAGES) return false
        val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return false
        val isSystem = info.flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        if (isSystem) return true
        // A user-installed Android Auto must come from the Play Store.
        val installer = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName
            else @Suppress("DEPRECATION") pm.getInstallerPackageName(pkg)
        }.getOrNull()
        return installer == "com.android.vending"
    }

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        result.detach()
        serviceScope.launch {
            val items = runCatching { children(parentId) }
                .getOrElse { mutableListOf(tile("error", "Couldn't load", it.message ?: it.javaClass.simpleName)) }
            result.sendResult(items)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        if (::mediaSession.isInitialized) mediaSession.release()
        super.onDestroy()
    }

    /** One read shared by every tab; [force] asks the car and counts as one request. */
    private suspend fun state(force: Boolean = false): AutoState = stateLock.withLock {
        val last = cached
        if (!force && last != null && System.currentTimeMillis() - last.readAt < CACHE_MS) return@withLock last
        val next = withContext(Dispatchers.IO) {
            readAutoState(applicationContext, vehicleRepository, preferencesManager, obdSamples, force)
        }
        if (next.error != null) return@withLock next
        val merged = next.copy(
            lockedOverride = last?.lockedOverride, climateOverride = last?.climateOverride, overrideAt = last?.overrideAt ?: 0L
        )
        cached = merged
        carArt = next.vehicle?.let { autoCarRender(applicationContext, it, 480) }?.let { AutoBitmaps.carCard(it) }
        merged
    }

    private suspend fun children(parentId: String): MutableList<MediaBrowserCompat.MediaItem> {
        if (parentId == ROOT_ID) return mutableListOf(
            tab(CAR_ID, "Car", R.drawable.ic_auto_car),
            tab(CHARGING_ID, "Charging", R.drawable.ic_auto_charge),
            tab(TRIPS_ID, "Trips", R.drawable.ic_auto_trips),
            tab(HEALTH_ID, "Health", R.drawable.ic_auto_health)
        )
        val s = state()
        val status = s.status
        if (s.error != null || status == null) return mutableListOf(
            tile(ticket(REFRESH), "Try again", s.error ?: "No status yet", AutoBitmaps.card("Retry", "Tap to try again"))
        )
        return when (parentId) {
            CAR_ID -> carItems(s, status)
            CHARGING_ID -> chargingItems(s, status)
            TRIPS_ID -> tripItems(s)
            HEALTH_ID -> healthItems(s, status)
            LOCK_ID -> confirmItems(s, if (s.locked) AutoCommand.UNLOCK else AutoCommand.LOCK)
            CLIMATE_ID -> confirmItems(s, if (s.climateOn) AutoCommand.CLIMATE_OFF else AutoCommand.CLIMATE_ON)
            else -> mutableListOf()
        }
    }

    private fun carItems(s: AutoState, status: VehicleStatusData): MutableList<MediaBrowserCompat.MediaItem> {
        val ev = status.evStatus
        val soc = ev?.batteryStatus ?: 0
        val range = (ev?.rangeMiles ?: status.dte?.value ?: 0.0).formatAutoDistance(s.distanceUnit)
        val items = mutableListOf(
            tile("car", "$range · $soc%", s.vehicle?.displayName.orEmpty().ifBlank { "Your car" },
                carArt ?: AutoBitmaps.card("$soc%", range, soc = soc, limit = ev?.activeLimit())),
            folder(LOCK_ID, if (s.locked) "Locked" else "Unlocked", if (s.locked) "Tap to unlock" else "Tap to lock",
                AutoBitmaps.card(if (s.locked) "Locked" else "Open", "Doors", if (s.locked) Color.WHITE else AutoBitmaps.RED)),
            folder(CLIMATE_ID, if (s.climateOn) "Climate on" else "Climate off", if (s.climateOn) "Tap to stop" else "Tap to start",
                AutoBitmaps.card(if (s.climateOn) "On" else "Off", "Climate", if (s.climateOn) AutoBitmaps.GREEN else Color.WHITE)),
            tile(ticket(REFRESH), "Refresh", "Updated ${s.statusTime.relativeAgo()}", AutoBitmaps.card("Refresh", "Asks the car"))
        )
        return items
    }

    private fun chargingItems(s: AutoState, status: VehicleStatusData): MutableList<MediaBrowserCompat.MediaItem> {
        val ev = status.evStatus ?: return mutableListOf(tile("noev", "No charging data", "This car reports none"))
        val soc = ev.batteryStatus
        val limit = ev.activeLimit()
        val range = (ev.rangeMiles).formatAutoDistance(s.distanceUnit)
        val items = mutableListOf(
            tile("soc", "$soc% · $range", limit?.let { "Limit $it%" } ?: "Battery",
                AutoBitmaps.card("$soc%", range, soc = soc, limit = limit))
        )
        if (ev.isPlugged()) {
            val kw = ev.chargingPowerKw?.takeIf { it > 0 }
            val left = ev.minutesLeft()
            items += tile("power", kw?.let { String.format(Locale.US, "%.0f kW", it) } ?: if (ev.batteryCharge) "Charging" else "Plugged in",
                if (ev.isDc()) "DC fast" else "AC",
                AutoBitmaps.card(kw?.let { String.format(Locale.US, "%.0f", it) } ?: "On", if (kw != null) "kW now" else "Plugged in", AutoBitmaps.GREEN))
            if (left != null) items += tile("left", durationLabel(left), limit?.let { "until $it%" } ?: "left",
                AutoBitmaps.card(durationLabel(left), limit?.let { "to $it%" } ?: "left"))
            s.activeCharge?.let {
                val added = (soc - it.startSoc).coerceAtLeast(0)
                items += tile("session", "+$added%", "This session", AutoBitmaps.card("+$added%", "This session"))
            }
        } else {
            items += tile("unplugged", "Not plugged in", "AC ${ev.acChargeTarget ?: "--"}% · DC ${ev.dcChargeTarget ?: "--"}%",
                AutoBitmaps.card("Off", "Not plugged in"))
            s.charges.firstOrNull()?.let {
                items += tile("last", "Last charge", "${it.summaryTitle()} · ${it.summaryText()}",
                    AutoBitmaps.card("+${(it.endSoc - it.startSoc).coerceAtLeast(0)}%", "Last charge"))
            }
        }
        return items
    }

    private fun tripItems(s: AutoState): MutableList<MediaBrowserCompat.MediaItem> {
        val trips = s.trips.sortedByDescending { it.startMs }
        if (trips.isEmpty()) return mutableListOf(
            tile("notrips", "No trips yet", "Trips appear after BlueDeck syncs with Hyundai", style = STYLE_LIST)
        )
        val today = trips.filter { isToday(it.startMs) }
        val miles = today.sumOf { it.distanceMi ?: 0.0 }
        val kwh = today.sumOf { it.kwh() ?: 0.0 }
        val summary = if (today.isEmpty()) tile("today", "No trips yet today", "", style = STYLE_LIST)
        else tile(
            "today", "Today · ${miles.formatAutoDistance(s.distanceUnit)}",
            listOfNotNull(efficiencyLabel(miles, kwh, s.distanceUnit), kwh.takeIf { it > 0 }?.let { kwhLabel(it) }).joinToString(" · "),
            style = STYLE_LIST
        )
        return (listOf(summary) + trips.take(8).mapIndexed { i, t ->
            tile(
                "trip$i",
                listOfNotNull(tripTime(this, t.startMs), t.distanceLabel(s.distanceUnit)).joinToString(" · "),
                listOfNotNull(
                    t.kwh()?.let { kwhLabel(it) }, efficiencyLabel(t.distanceMi, t.kwh(), s.distanceUnit),
                    t.durationSeconds?.let { durationLabel((it / 60).coerceAtLeast(1)) }
                ).joinToString(" · "),
                style = STYLE_LIST
            )
        }).toMutableList()
    }

    private fun healthItems(s: AutoState, status: VehicleStatusData): MutableList<MediaBrowserCompat.MediaItem> {
        val tire = status.tirePressureStatus
        val low = status.tirePressureLamp
        fun wheel(i: Int, name: String, psi: Int?, warn: Boolean) = tile(
            "tire$i", name, psi?.takeIf { it > 0 }?.let { "$it psi" } ?: "No reading",
            AutoBitmaps.tile(psi?.takeIf { it > 0 }?.toString() ?: "--", "psi", warn, wheel = i)
        )
        val items = mutableListOf(
            wheel(0, "Front left", tire?.frontLeftPsi, low?.allLow == 1 || low?.frontLeft == 1),
            wheel(1, "Front right", tire?.frontRightPsi, low?.allLow == 1 || low?.frontRight == 1),
            wheel(2, "Rear left", tire?.rearLeftPsi, low?.allLow == 1 || low?.rearLeft == 1),
            wheel(3, "Rear right", tire?.rearRightPsi, low?.allLow == 1 || low?.rearRight == 1)
        )
        val v12 = status.battery?.batteryLevel
        items += tile("12v", "12V battery", v12?.let { "$it%" } ?: "No reading",
            AutoBitmaps.tile(v12?.toString() ?: "--", "% 12V", v12 != null && v12 < 50))
        val odo = status.totalMileage.takeIf { it > 0 } ?: s.vehicle?.odometer ?: 0
        items += tile("odo", "Odometer", odo.formatOdometer(s.distanceUnit),
            AutoBitmaps.card(odo.formatOdometer(s.distanceUnit).substringBefore(' '), "Odometer"))
        s.sohPercent?.let {
            val v = String.format(Locale.US, "%.0f", it)
            items += tile("soh", "Battery health", "$v%", AutoBitmaps.tile(v, "% health", false))
        }
        return items
    }

    private fun confirmItems(s: AutoState, command: AutoCommand): MutableList<MediaBrowserCompat.MediaItem> {
        val budget = RequestBudget.load(applicationContext)
        val note = when (budget.level) {
            RequestBudget.Level.EXHAUSTED -> "All ${budget.budget} requests used today; still sends"
            RequestBudget.Level.LOW -> "${budget.remaining} requests left today"
            else -> if (command == AutoCommand.CLIMATE_ON) "${s.climateTempF}°F for ${s.climateMinutes} min" else "Back to cancel"
        }
        val verb = when (command) {
            AutoCommand.LOCK -> "Lock"
            AutoCommand.UNLOCK -> "Unlock"
            AutoCommand.CLIMATE_ON -> "Start"
            AutoCommand.CLIMATE_OFF -> "Stop"
        }
        return mutableListOf(
            tile(ticket("cmd:${command.name}"), command.confirmTitle, note,
                AutoBitmaps.card(verb, "Tap to confirm", if (command == AutoCommand.UNLOCK) AutoBitmaps.RED else Color.WHITE))
        )
    }

    private fun ticket(action: String): String {
        val now = System.currentTimeMillis()
        tickets.entries.removeAll { it.value < now }
        val id = "$action#${UUID.randomUUID()}"
        tickets[id] = now + TICKET_MS
        return id
    }

    private fun onTap(mediaId: String) {
        val expires = tickets.remove(mediaId)
        if (expires == null) {
            shown[mediaId]?.let { publishPlayback(PlaybackStateCompat.STATE_PAUSED, it.first, it.second) }
            return
        }
        if (expires < System.currentTimeMillis()) return
        val action = mediaId.substringBefore('#')
        serviceScope.launch {
            if (action == REFRESH) {
                publishPlayback(PlaybackStateCompat.STATE_BUFFERING, "Refreshing", "Asking the car")
                val s = state(force = true)
                publishPlayback(PlaybackStateCompat.STATE_PAUSED, if (s.error == null) "Updated" else "Refresh failed", s.error ?: "Press back")
            } else {
                val command = AutoCommand.entries.firstOrNull { "cmd:${it.name}" == action } ?: return@launch
                publishPlayback(PlaybackStateCompat.STATE_BUFFERING, "Sending…", command.confirmTitle)
                val error = sendAutoCommand(applicationContext, vehicleRepository, state(), command)
                if (error == null) cached = cached?.let { s ->
                    s.copy(
                        lockedOverride = when (command) { AutoCommand.LOCK -> true; AutoCommand.UNLOCK -> false; else -> s.lockedOverride },
                        climateOverride = when (command) { AutoCommand.CLIMATE_ON -> true; AutoCommand.CLIMATE_OFF -> false; else -> s.climateOverride },
                        overrideAt = System.currentTimeMillis()
                    )
                }
                publishPlayback(PlaybackStateCompat.STATE_PAUSED, if (error == null) command.sentLabel else "Not sent", error ?: "Press back")
            }
            listOf(CAR_ID, CHARGING_ID, HEALTH_ID, LOCK_ID, CLIMATE_ID).forEach { notifyChildrenChanged(it) }
        }
    }

    /** The result of a tap shows on the car's now-playing card; nothing is ever played. */
    private fun publishPlayback(state: Int, title: String, subtitle: String) {
        mediaSession.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, subtitle)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
                .apply { carArt?.let { putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it) } }
                .build()
        )
        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setState(state, 0L, 0f)
                .setActions(PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID)
                .build()
        )
    }

    private fun tab(id: String, title: String, icon: Int) = MediaBrowserCompat.MediaItem(
        MediaDescriptionCompat.Builder()
            .setMediaId(id)
            .setTitle(title)
            .setIconUri(Uri.parse("android.resource://$packageName/$icon"))
            .build(),
        MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
    )

    private fun folder(id: String, title: String, subtitle: String, art: Bitmap) =
        item(id, title, subtitle, art, STYLE_GRID, MediaBrowserCompat.MediaItem.FLAG_BROWSABLE)

    private fun tile(id: String, title: String, subtitle: String, art: Bitmap? = null, style: Int = STYLE_GRID) =
        item(id, title, subtitle, art, style, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE)
            .also { shown[id] = title to subtitle }

    private fun item(id: String, title: String, subtitle: String, art: Bitmap?, style: Int, flag: Int) =
        MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder()
                .setMediaId(id)
                .setTitle(title)
                .setSubtitle(subtitle)
                .apply { art?.let { setIconBitmap(it) } }
                .setExtras(Bundle().apply { putInt(STYLE_SINGLE_ITEM, style) })
                .build(),
            flag
        )

    companion object {
        /** Android Auto and Google's own car and Assistant clients. */
        private val TRUSTED_PACKAGES = setOf(
            "com.google.android.projection.gearhead",
            "com.google.android.autosimulator",
            "com.google.android.mediasimulator",
            "com.google.android.carassistant",
            "com.google.android.googlequicksearchbox",
            "com.google.android.apps.automotive.templates.host",
            "com.android.car.media"
        )

        private const val ROOT_ID = "BlueDeck_root"
        private const val CAR_ID = "BlueDeck_car"
        private const val CHARGING_ID = "BlueDeck_charging"
        private const val TRIPS_ID = "BlueDeck_trips"
        private const val HEALTH_ID = "BlueDeck_health"
        private const val LOCK_ID = "BlueDeck_lock"
        private const val CLIMATE_ID = "BlueDeck_climate"
        private const val REFRESH = "refresh"
        private const val CACHE_MS = 30_000L
        private const val TICKET_MS = 60_000L

        private const val STYLE_BROWSABLE = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
        private const val STYLE_PLAYABLE = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        private const val STYLE_SINGLE_ITEM = "android.media.browse.CONTENT_STYLE_SINGLE_ITEM_HINT"
        private const val STYLE_LIST = 1
        private const val STYLE_GRID = 2
    }
}
