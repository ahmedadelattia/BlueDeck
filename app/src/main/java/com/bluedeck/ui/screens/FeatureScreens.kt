package com.bluedeck.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.models.DriverProfile
import com.bluedeck.data.models.VehicleLocation
import com.bluedeck.data.models.SurroundViewSnapshot
import androidx.compose.ui.graphics.asImageBitmap
import com.bluedeck.ui.components.DialogButton
import com.bluedeck.ui.components.ActionButton
import com.bluedeck.ui.components.CommandStatusBanner
import com.bluedeck.ui.components.AskCarDialog
import com.bluedeck.ui.components.FreshnessLine
import com.bluedeck.ui.components.statusFreshness
import com.bluedeck.ui.components.freshnessLabel
import com.bluedeck.ui.components.ControlSection
import com.bluedeck.ui.components.ToggleControlRow
import com.bluedeck.ui.theme.*
import com.bluedeck.viewmodel.CommandStatus
import com.bluedeck.viewmodel.VehicleViewModel
import kotlinx.coroutines.launch

private val LocationMaxWidth = 560.dp

/** "320 ft", "0.4 mi" or "850 m", "2.3 km": by the phone's region. */
private val LocalDistanceUnit = androidx.compose.runtime.staticCompositionLocalOf<String?> { null }

/** The app's distance setting (Settings, Preferences) when it is set; otherwise the phone's region. */
@Composable
private fun distanceLabel(meters: Float): String {
    val unit = LocalDistanceUnit.current
    val imperial = if (unit != null) !unit.equals("KM", ignoreCase = true)
        else java.util.Locale.getDefault().country in setOf("US", "LR", "MM", "GB")
    return if (imperial) {
        val ft = meters * 3.28084f
        if (ft < 528f) "${(ft / 10).toInt() * 10} ft" else "%.1f mi".format(java.util.Locale.US, meters / 1609.344f)
    } else {
        if (meters < 1000f) "${(meters / 10).toInt() * 10} m" else "%.1f km".format(java.util.Locale.US, meters / 1000f)
    }
}

@Composable
fun LocationScreen(
    vehicleViewModel: VehicleViewModel,
    onNavigateBack: () -> Unit
) {
    val distanceUnit by vehicleViewModel.distanceUnit.collectAsStateWithLifecycle()
    androidx.compose.runtime.CompositionLocalProvider(LocalDistanceUnit provides distanceUnit) {
        LocationScreenContent(vehicleViewModel, onNavigateBack)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LocationScreenContent(
    vehicleViewModel: VehicleViewModel,
    onNavigateBack: () -> Unit
) {
    val status by vehicleViewModel.vehicleStatus.collectAsStateWithLifecycle()
    val isLoading by vehicleViewModel.isLocationLoading.collectAsStateWithLifecycle()
    val locationError by vehicleViewModel.locationError.collectAsStateWithLifecycle()
    val commandState by vehicleViewModel.commandState.collectAsStateWithLifecycle()
    val lastFetch by vehicleViewModel.lastLocationFetch.collectAsStateWithLifecycle()
    val lastStatus by vehicleViewModel.lastStatusRefresh.collectAsStateWithLifecycle(initialValue = 0L)
    val vehicle by vehicleViewModel.selectedVehicle.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // side by side in landscape and on wide screens (an unfolded foldable or a tablet)
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val landscape = cfg.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE || cfg.screenWidthDp >= 600
    val location = status?.location
    val coord = location?.coord
    val phone by rememberPhoneLocation()
    val hasFix = coord != null && !(coord.lat == 0.0 && coord.lon == 0.0)

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000L); now = System.currentTimeMillis() } }
    // The time shown is when the car's position was last fetched, not when the rest of the status was.
    val age = if (lastFetch > 0L) freshnessLabel(now - lastFetch) else null
    // Until the car is asked directly, the position is the one that came with the last status update.
    val posFreshness = statusFreshness(status, lastStatus, now)
    val statusAge = posFreshness.age
    var askCar by remember { mutableStateOf(false) }
    if (askCar) AskCarDialog(onConfirm = { vehicleViewModel.refreshLocation() }, onDismiss = { askCar = false })
    val speed = location?.speed?.takeIf { it.value > 0 }
    val moving = speed != null

    val panel: @Composable (Modifier) -> Unit = { mod ->
        Column(mod.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(
                when { !hasFix -> "No location yet"; moving -> "Moving"; else -> "Parked" },
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }
            )
            Spacer(Modifier.height(4.dp))
            val freshness = when {
                isLoading -> "Asking the car…"
                locationError != null -> null
                age != null -> "Asked the car $age"
                hasFix && statusAge != null ->
                    if (posFreshness.verb == "Car reported") "Position reported by the car $statusAge"
                    else "Position from Hyundai's copy, checked $statusAge"
                hasFix -> "Last known position. Ask the car for a fresh one."
                else -> "Ask the car where it is."
            }
            if (locationError != null && !isLoading) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Filled.CloudOff, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 2.dp).size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Couldn't get the position: $locationError" + (age?.let { ". Last asked $it." } ?: ""),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (freshness != null) {
                Text(freshness, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (speed != null) {
                Spacer(Modifier.height(4.dp))
                Text("${speed.value} ${if (speed.unit == 1) "mph" else "km/h"}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val facing = location?.heading?.takeIf { hasFix && it in 1..360 }?.let { compassName(it) }
            if (facing != null) {
                Spacer(Modifier.height(4.dp))
                Text("Facing $facing", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(20.dp))
            val me = phone
            if (hasFix && coord != null && me != null) {
                CarCompass(me, coord.lat, coord.lon)
                Spacer(Modifier.height(12.dp))
            }
            if (hasFix && coord != null) {
                ActionButton(
                    label = "Take me to the car", icon = Icons.Filled.Directions, primary = true,
                    onClick = {
                        // walking directions from where you are, in Google Maps; any maps app or the browser if it is missing
                        val gm = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${coord.lat},${coord.lon}&mode=w"))
                            .setPackage("com.google.android.apps.maps")
                        val web = Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://www.google.com/maps/dir/?api=1&destination=${coord.lat},${coord.lon}&travelmode=walking")
                        )
                        try { context.startActivity(gm) } catch (_: android.content.ActivityNotFoundException) {
                            try { context.startActivity(web) } catch (_: android.content.ActivityNotFoundException) {
                                android.widget.Toast.makeText(context, "No maps app or browser found", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
                Spacer(Modifier.height(8.dp))
                ActionButton(
                    label = "Open in Maps", icon = Icons.Filled.Map, primary = false,
                    onClick = {
                        val label = Uri.encode(vehicle?.displayName ?: "Vehicle")
                        val uri = Uri.parse("geo:${coord.lat},${coord.lon}?q=${coord.lat},${coord.lon}($label)")
                        try { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) } catch (_: android.content.ActivityNotFoundException) {
                            android.widget.Toast.makeText(context, "No maps app found", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                Spacer(Modifier.height(12.dp))
            }
            ActionButton(
                label = if (hasFix) "Ask the car again" else "Ask the car where it is",
                icon = Icons.Filled.MyLocation, primary = !hasFix,
                enabled = !isLoading, loading = isLoading,
                onClick = { askCar = true }
            )
            if (!hasFix) {
                Spacer(Modifier.height(16.dp))
                Text(
                    "Some vehicles and accounts don't return GPS data. If this stays empty after asking the car, Hyundai isn't sending it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Location") },
                navigationIcon = { IconButton(onClick = onNavigateBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            AnimatedVisibility(visible = commandState.status != CommandStatus.IDLE) {
                CommandStatusBanner(commandState = commandState, compact = true)
            }
            // Half-folded like a laptop: map on the upper half, arrow and buttons on the lower half.
            val fold = rememberTabletopFold()
            var top by remember { mutableFloatStateOf(0f) }
            val density = androidx.compose.ui.platform.LocalDensity.current
            when {
                hasFix && coord != null && fold != null -> Column(Modifier.fillMaxSize().onGloballyPositioned { top = it.positionInWindow().y }) {
                    val mapH = with(density) { (fold.first - top).coerceAtLeast(0f).toDp() }
                    val hinge = with(density) { (fold.second - fold.first).coerceAtLeast(0f).toDp() }
                    CarMap(coord.lat, coord.lon, phone, Modifier.fillMaxWidth().height(mapH))
                    Spacer(Modifier.height(hinge))
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
                        panel(Modifier.widthIn(max = LocationMaxWidth).fillMaxWidth())
                    }
                }
                hasFix && coord != null && landscape -> Row(Modifier.fillMaxSize()) {
                    CarMap(coord.lat, coord.lon, phone, Modifier.weight(1f).fillMaxHeight())
                    panel(Modifier.width(360.dp).fillMaxHeight())
                }
                hasFix && coord != null -> Column(Modifier.fillMaxSize()) {
                    CarMap(coord.lat, coord.lon, phone, Modifier.fillMaxWidth().weight(1f))
                    Box(Modifier.fillMaxWidth().heightIn(max = 340.dp), contentAlignment = Alignment.TopCenter) {
                        panel(Modifier.widthIn(max = LocationMaxWidth).fillMaxWidth())
                    }
                }
                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    panel(Modifier.widthIn(max = LocationMaxWidth).fillMaxWidth())
                }
            }
        }
    }
}

/**
 * Where the fold is (top and bottom in window pixels) while the phone is half-open with a horizontal
 * hinge, as when it stands on a table. Null when flat, folded shut, or on a phone that doesn't fold.
 */
@Composable
private fun rememberTabletopFold(): Pair<Float, Float>? {
    val activity = LocalContext.current.let { c ->
        generateSequence(c) { (it as? android.content.ContextWrapper)?.baseContext }.firstOrNull { it is android.app.Activity } as? android.app.Activity
    } ?: return null
    val info by remember(activity) {
        androidx.window.layout.WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity)
    }.collectAsStateWithLifecycle(initialValue = null)
    val f = info?.displayFeatures?.filterIsInstance<androidx.window.layout.FoldingFeature>()?.firstOrNull() ?: return null
    if (f.state != androidx.window.layout.FoldingFeature.State.HALF_OPENED ||
        f.orientation != androidx.window.layout.FoldingFeature.Orientation.HORIZONTAL) return null
    return f.bounds.top.toFloat() to f.bounds.bottom.toFloat()
}

private fun compassName(deg: Int): String {
    val names = listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")
    return names[(((deg % 360) + 22) / 45) % 8]
}

/** True while the device has no validated internet; map tiles can't load then. */
@Composable
private fun rememberOffline(): Boolean {
    val context = LocalContext.current
    var offline by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        val cm = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        fun check() {
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            offline = caps == null || !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        check()
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) { check() }
            override fun onLost(network: android.net.Network) { check() }
        }
        runCatching { cm?.registerDefaultNetworkCallback(cb) }
        onDispose { runCatching { cm?.unregisterNetworkCallback(cb) } }
    }
    return offline
}

/** The phone's own position while the screen is open: asked once, followed live, never sent anywhere. */
@Composable
private fun rememberPhoneLocation(): androidx.compose.runtime.State<android.location.Location?> {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val state = remember { mutableStateOf<android.location.Location?>(null) }
    var phone by state
    fun hasPerm() = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED ||
        androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_COARSE_LOCATION) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
    var permitted by remember { mutableStateOf(hasPerm()) }
    val askPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { granted -> permitted = granted.values.any { it } || hasPerm() }
    // Asked once, when the map opens. If it is declined the map simply shows the car alone.
    LaunchedEffect(Unit) {
        if (!permitted) askPermission.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    // Follows the phone while the screen is open and stops when it closes or goes to the background.
    DisposableEffect(permitted, lifecycleOwner) {
        val lm = context.getSystemService(android.content.Context.LOCATION_SERVICE) as android.location.LocationManager
        val listener = android.location.LocationListener { loc -> phone = loc }
        var on = false
        fun start() {
            if (on || !permitted) return
            val providers = listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER)
                .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            try {
                providers.forEach { lm.requestLocationUpdates(it, 4000L, 5f, listener, android.os.Looper.getMainLooper()) }
                if (phone == null) providers.firstNotNullOfOrNull { lm.getLastKnownLocation(it) }?.let { phone = it }
                on = providers.isNotEmpty()
            } catch (_: SecurityException) { }
        }
        fun stop() { if (on) { lm.removeUpdates(listener); on = false } }
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) start()
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) stop()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        start()
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs); stop() }
    }
    return state
}

/** Compass heading of the phone in degrees from true north (null without a usable sensor). Listens only while the screen is started. */
@Composable
private fun rememberHeading(phone: android.location.Location?): Float? {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var heading by remember { mutableStateOf<Float?>(null) }
    val declination = remember(phone?.latitude?.let { (it * 10).toInt() }, phone?.longitude?.let { (it * 10).toInt() }) {
        phone?.let { android.hardware.GeomagneticField(it.latitude.toFloat(), it.longitude.toFloat(), it.altitude.toFloat(), System.currentTimeMillis()).declination } ?: 0f
    }
    DisposableEffect(context, declination, lifecycleOwner) {
        val sm = context.getSystemService(android.content.Context.SENSOR_SERVICE) as android.hardware.SensorManager
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_ROTATION_VECTOR)
        val r = FloatArray(9); val r2 = FloatArray(9); val o = FloatArray(3)
        var smooth: Float? = null
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                android.hardware.SensorManager.getRotationMatrixFromVector(r, e.values)
                // Held upright (as when looking for a car) the camera axis is the way you face, in portrait or landscape.
                // Held flat, the top edge of the screen is, so the screen's rotation has to be applied.
                val upright = Math.abs(r[8]) < 0.7f
                if (upright) {
                    android.hardware.SensorManager.remapCoordinateSystem(r, android.hardware.SensorManager.AXIS_X, android.hardware.SensorManager.AXIS_Z, r2)
                } else {
                    val rotation = runCatching { androidx.core.content.ContextCompat.getDisplayOrDefault(context).rotation }.getOrDefault(android.view.Surface.ROTATION_0)
                    val (ax, ay) = when (rotation) {
                        android.view.Surface.ROTATION_90 -> android.hardware.SensorManager.AXIS_Y to android.hardware.SensorManager.AXIS_MINUS_X
                        android.view.Surface.ROTATION_180 -> android.hardware.SensorManager.AXIS_MINUS_X to android.hardware.SensorManager.AXIS_MINUS_Y
                        android.view.Surface.ROTATION_270 -> android.hardware.SensorManager.AXIS_MINUS_Y to android.hardware.SensorManager.AXIS_X
                        else -> android.hardware.SensorManager.AXIS_X to android.hardware.SensorManager.AXIS_Y
                    }
                    android.hardware.SensorManager.remapCoordinateSystem(r, ax, ay, r2)
                }
                android.hardware.SensorManager.getOrientation(r2, o)
                val deg = ((Math.toDegrees(o[0].toDouble()).toFloat() + declination) + 360f) % 360f
                val prev = smooth
                // low-pass on the circle so the arrow doesn't jitter
                val next = if (prev == null) deg else {
                    var d = deg - prev; if (d > 180f) d -= 360f; if (d < -180f) d += 360f
                    (prev + d * 0.2f + 360f) % 360f
                }
                smooth = next; heading = next
            }
            override fun onAccuracyChanged(sensor: android.hardware.Sensor?, accuracy: Int) = Unit
        }
        var on = false
        fun start() { if (!on && sensor != null) { sm.registerListener(l, sensor, android.hardware.SensorManager.SENSOR_DELAY_UI); on = true } }
        fun stop() { if (on) { sm.unregisterListener(l); on = false; smooth = null } }
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_START) start()
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) stop()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        start()
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs); stop() }
    }
    return heading
}

/** An arrow that points at the car from where you stand, with how far it is. */
@Composable
private fun CarCompass(phone: android.location.Location, lat: Double, lon: Double) {
    val heading = rememberHeading(phone)
    val res = FloatArray(2)
    android.location.Location.distanceBetween(phone.latitude, phone.longitude, lat, lon, res)
    val dist = res[0]
    val bearing = (res[1] + 360f) % 360f
    val rel = heading?.let { (bearing - it + 360f) % 360f }
    // An unwrapped angle (it may pass 360 or go below 0), so the arrow always turns the short way round.
    var unwrapped by remember { mutableStateOf(rel ?: 0f) }
    LaunchedEffect(rel) {
        val target = rel ?: return@LaunchedEffect
        val current = ((unwrapped % 360f) + 360f) % 360f
        var d = target - current
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        unwrapped += d
    }
    val animRel by androidx.compose.animation.core.animateFloatAsState(
        targetValue = unwrapped, animationSpec = androidx.compose.animation.core.tween(120), label = "arrow"
    )
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                if (dist < 12f) Icon(Icons.Filled.DirectionsCar, null, modifier = Modifier.size(32.dp))
                else Icon(
                    Icons.Filled.Navigation,
                    if (rel != null) "Car is ${compassName(bearing.toInt())} of you" else null,
                    modifier = Modifier.size(40.dp).then(Modifier.graphicsLayer { rotationZ = if (rel != null) animRel else bearing })
                )
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(if (dist < 12f) "You're at the car" else distanceLabel(dist), style = MaterialTheme.typography.titleLarge)
                Text(
                    when {
                        dist < 12f -> "Within a few steps"
                        rel == null -> "Towards ${compassName(bearing.toInt())} (no compass on this phone)"
                        else -> "Turn until the arrow points up"
                    },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (phone.hasAccuracy() && phone.accuracy > 20f) {
                    Text("Your position is rough here (±${distanceLabel(phone.accuracy)})", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * Google map centred on the car, in a grey style that matches the app. The map only ever shows the
 * area being viewed; the car's identity (VIN, account) is never sent to Google.
 */
@Composable
private fun CarMap(lat: Double, lon: Double, phone: android.location.Location?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val markerColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val ring = MaterialTheme.colorScheme.background.toArgb()
    val carPos = com.google.android.gms.maps.model.LatLng(lat, lon)
    val camera = com.google.maps.android.compose.rememberCameraPositionState {
        position = com.google.android.gms.maps.model.CameraPosition.fromLatLngZoom(carPos, 17f)
    }
    val places = remember { com.bluedeck.data.insights.Places.list(context) }
    var mapLoaded by remember { mutableStateOf(false) }
    val offline = rememberOffline()
    // The phone's own position stays on the device: it is drawn on the map and used for the distance.
    val away = phone?.let { me -> FloatArray(1).also { android.location.Location.distanceBetween(me.latitude, me.longitude, lat, lon, it) }[0] }
    // The car stays in the middle, where the 3D car lands. To show you as well, the view is widened evenly
    // around the car (your position and its mirror image on the other side) instead of moving off it.
    // Once when your position first arrives and again if the car moves, so your own panning is left alone.
    LaunchedEffect(lat, lon, phone != null) {
        androidx.compose.runtime.snapshotFlow { mapLoaded }.first { it }
        val me = phone
        val d = away
        camera.animate(
            when {
                me == null || d == null -> com.google.android.gms.maps.CameraUpdateFactory.newLatLng(carPos)
                d < 40f -> com.google.android.gms.maps.CameraUpdateFactory.newLatLngZoom(carPos, 18f)
                else -> com.google.android.gms.maps.CameraUpdateFactory.newLatLngBounds(
                    com.google.android.gms.maps.model.LatLngBounds.builder()
                        .include(com.google.android.gms.maps.model.LatLng(me.latitude, me.longitude))
                        .include(com.google.android.gms.maps.model.LatLng(2 * lat - me.latitude, 2 * lon - me.longitude))
                        .build(),
                    (48 * context.resources.displayMetrics.density).toInt()
                )
            }
        )
    }
    val desc = "Map showing the car's last known position" + (away?.let { ", and you, ${distanceLabel(it)} away" } ?: "")
    val dp = context.resources.displayMetrics.density
    fun dotBitmap(sizeDp: Float, fill: Int, stroke: Int, strokeDp: Float): com.google.android.gms.maps.model.BitmapDescriptor {
        val px = (sizeDp * dp).toInt()
        val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = stroke; cv.drawCircle(px / 2f, px / 2f, px / 2f, paint)
        paint.color = fill; cv.drawCircle(px / 2f, px / 2f, px / 2f - strokeDp * dp, paint)
        return com.google.android.gms.maps.model.BitmapDescriptorFactory.fromBitmap(bmp)
    }
    Box(modifier.clipToBounds().semantics { contentDescription = desc }) {
        com.google.maps.android.compose.GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = camera,
            properties = com.google.maps.android.compose.MapProperties(
                mapStyleOptions = com.google.android.gms.maps.model.MapStyleOptions(if (dark) MAP_STYLE_DARK else MAP_STYLE_LIGHT)
            ),
            uiSettings = com.google.maps.android.compose.MapUiSettings(
                zoomControlsEnabled = false, mapToolbarEnabled = false, myLocationButtonEnabled = false,
                compassEnabled = false, rotationGesturesEnabled = false, tiltGesturesEnabled = false
            ),
            onMapLoaded = { mapLoaded = true }
        ) {
            // saved places (home, work, custom) as thin circles; drawn only when some are set
            places.forEach { pl ->
                com.google.maps.android.compose.Circle(
                    center = com.google.android.gms.maps.model.LatLng(pl.lat, pl.lon),
                    radius = pl.radiusM.toDouble(),
                    strokeColor = androidx.compose.ui.graphics.Color(markerColor).copy(alpha = 0.8f),
                    strokeWidth = 3f,
                    fillColor = androidx.compose.ui.graphics.Color(markerColor).copy(alpha = 0.10f)
                )
            }
            // the car: a filled dot (the 3D car shrinks into it)
            com.google.maps.android.compose.Marker(
                state = com.google.maps.android.compose.MarkerState(carPos),
                icon = remember(markerColor, ring) { dotBitmap(26f, markerColor, ring, 3f) },
                anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f)
            )
            // you: a hollow ring
            phone?.let { me ->
                com.google.maps.android.compose.Marker(
                    state = com.google.maps.android.compose.MarkerState(com.google.android.gms.maps.model.LatLng(me.latitude, me.longitude)),
                    icon = remember(markerColor, ring) { dotBitmap(22f, ring, markerColor, 4f) },
                    anchor = androidx.compose.ui.geometry.Offset(0.5f, 0.5f)
                )
            }
        }
        // Where the car's dot is on screen right now, read from the map itself rather than assumed to be the middle.
        var carAt by remember { mutableStateOf<android.graphics.Point?>(null) }
        LaunchedEffect(lat, lon, mapLoaded) {
            if (!mapLoaded) return@LaunchedEffect
            androidx.compose.runtime.snapshotFlow { camera.isMoving to camera.position }.collect { (moving, _) ->
                if (!moving) carAt = camera.projection?.toScreenLocation(carPos)
            }
        }
        // The 3D car arrives from the previous screen, turns to a bird's-eye view and shrinks into the
        // car's dot, then removes itself so the map gets every touch.
        var landed by remember { mutableStateOf(!com.bluedeck.ui.car3d.Car3DHost.ready) }
        if (!landed) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val w = maxWidth.value
                val h = maxHeight.value
                val ch = 18.5f
                val cw = ch * TOP_W / TOP_H
                com.bluedeck.ui.car3d.Car3DView(
                    com.bluedeck.ui.car3d.Car3DConfig(
                        view = "map",
                        frame = com.bluedeck.ui.car3d.Car3DFrame(
                            ((carAt?.let { it.x / dp } ?: (w / 2f)) - cw / 2f) / w,
                            ((carAt?.let { it.y / dp } ?: (h / 2f)) - ch / 2f) / h,
                            cw / w, ch / h
                        ),
                        photoMode = true
                    ),
                    status = null,
                    modifier = Modifier.fillMaxSize()
                )
            }
            LaunchedEffect(Unit) {
                val host = com.bluedeck.ui.car3d.Car3DHost
                kotlinx.coroutines.withTimeoutOrNull(4000) {
                    androidx.compose.runtime.snapshotFlow { host.photoShown }.first { !it }
                    androidx.compose.runtime.snapshotFlow { host.photoShown }.first { it }
                    kotlinx.coroutines.delay(750)   // let the canvas finish fading onto the dot
                }
                landed = true
            }
        }
        // how far you are from the car
        if (away != null) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
            ) {
                Text(
                    "You're ${distanceLabel(away)} from the car",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
        if (offline) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.align(Alignment.TopCenter).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CloudOff, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Offline. Map tiles can't load.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

private const val MAP_STYLE_DARK = """[
 {"elementType":"geometry","stylers":[{"color":"#17181b"}]},
 {"elementType":"labels.icon","stylers":[{"visibility":"off"}]},
 {"elementType":"labels.text.fill","stylers":[{"color":"#8d9097"}]},
 {"elementType":"labels.text.stroke","stylers":[{"color":"#17181b"}]},
 {"featureType":"administrative","elementType":"geometry","stylers":[{"color":"#2a2c31"}]},
 {"featureType":"poi","elementType":"geometry","stylers":[{"color":"#1c1d21"}]},
 {"featureType":"poi.park","elementType":"geometry","stylers":[{"color":"#1c1e22"}]},
 {"featureType":"road","elementType":"geometry","stylers":[{"color":"#2c2e33"}]},
 {"featureType":"road.highway","elementType":"geometry","stylers":[{"color":"#3a3c42"}]},
 {"featureType":"transit","stylers":[{"visibility":"off"}]},
 {"featureType":"water","elementType":"geometry","stylers":[{"color":"#0f1012"}]}
]"""

private const val MAP_STYLE_LIGHT = """[
 {"stylers":[{"saturation":-85}]},
 {"elementType":"labels.icon","stylers":[{"visibility":"off"}]},
 {"featureType":"transit","stylers":[{"visibility":"off"}]}
]"""

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ValetModeScreen(
    vehicleViewModel: VehicleViewModel,
    onNavigateBack: () -> Unit
) {
    val enabled by vehicleViewModel.valetModeEnabled.collectAsStateWithLifecycle()
    val commandState by vehicleViewModel.commandState.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Valet mode") },
                navigationIcon = { IconButton(onClick = onNavigateBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Spacer(Modifier.height(20.dp))
                Text(
                    if (enabled) "Valet mode is on" else "Valet mode is off",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Saved on this phone only",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(20.dp))
                ControlSection(title = "Valet") {
                    ToggleControlRow(
                        label = if (enabled) "On" else "Off",
                        icon = Icons.Filled.AdminPanelSettings,
                        checked = enabled,
                        onChecked = { vehicleViewModel.setValetMode(it) }
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    "This setting is stored locally. The car-side valet command isn't verified yet, so turning it on does not change the vehicle.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(28.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    "What's left to wire",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() }
                )
                WireStep(Icons.Filled.Code, "Add the captured official-app endpoint, headers and payload to BluelinkApiService.")
                WireStep(Icons.Filled.Sync, "Call that endpoint from VehicleRepository.setValetMode().")
                WireStep(Icons.Filled.CheckCircle, "Replace the local-only note with a success or failure result from Hyundai.")
                Spacer(Modifier.height(32.dp))
            }
            AnimatedVisibility(
                visible = commandState.status != CommandStatus.IDLE,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) { CommandStatusBanner(commandState = commandState) }
        }
    }
}

@Composable
private fun WireStep(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriverProfilesScreen(
    vehicleViewModel: VehicleViewModel,
    onNavigateBack: () -> Unit
) {
    val profiles by vehicleViewModel.driverProfiles.collectAsStateWithLifecycle()
    val commandState by vehicleViewModel.commandState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var photoTargetProfileId by remember { mutableStateOf<String?>(null) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val targetId = photoTargetProfileId
        if (uri != null && targetId != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                // Some providers do not offer persistable permissions. The URI is still saved.
            }
            vehicleViewModel.updateDriverProfilePhoto(targetId, uri.toString())
        }
        photoTargetProfileId = null
    }

    fun choosePhoto(profileId: String) {
        photoTargetProfileId = profileId
        photoPicker.launch(arrayOf("image/*"))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Driver profiles") },
                navigationIcon = { IconButton(onClick = onNavigateBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Spacer(Modifier.height(12.dp))
                profiles.forEachIndexed { index, profile ->
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DriverProfileRow(
                        profile = profile,
                        onSelect = { vehicleViewModel.setActiveDriverProfile(profile.id) },
                        onChangePhoto = { choosePhoto(profile.id) },
                        onRemovePhoto = { vehicleViewModel.updateDriverProfilePhoto(profile.id, null) }
                    )
                }
                Spacer(Modifier.height(32.dp))
            }
            AnimatedVisibility(
                visible = commandState.status != CommandStatus.IDLE,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) { CommandStatusBanner(commandState = commandState) }
        }
    }
}

@Composable
private fun DriverProfileRow(
    profile: DriverProfile,
    onSelect: () -> Unit,
    onChangePhoto: () -> Unit,
    onRemovePhoto: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProfileAvatar(profile = profile, size = 64.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(profile.displayName, style = MaterialTheme.typography.titleMedium)
            Text(
                if (profile.isActive) "Current user · ${profile.role}" else profile.role,
                style = MaterialTheme.typography.bodyMedium,
                color = if (profile.isActive) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onChangePhoto, contentPadding = PaddingValues(horizontal = 0.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Filled.PhotoCamera, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Photo")
                }
                if (!profile.photoUri.isNullOrBlank()) {
                    TextButton(onClick = onRemovePhoto, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Remove")
                    }
                }
            }
        }
        if (profile.isActive) {
            Icon(Icons.Filled.CheckCircle, "Active", tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(28.dp))
        } else {
            OutlinedButton(onClick = onSelect, shape = RoundedCornerShape(8.dp), modifier = Modifier.heightIn(min = 48.dp)) { Text("Use") }
        }
    }
}

@Composable
private fun ProfileAvatar(profile: DriverProfile, size: androidx.compose.ui.unit.Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(if (profile.isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
        contentAlignment = Alignment.Center
    ) {
        if (profile.photoUri.isNullOrBlank()) {
            Text(
                profile.initials,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
                style = if (size > 80.dp) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleMedium
            )
        } else {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                },
                update = { imageView ->
                    imageView.setImageURI(Uri.parse(profile.photoUri))
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/** Surround view (US Hyundai). Shows the four camera views and the top-down view from the last capture. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SurroundViewScreen(
    vehicleViewModel: VehicleViewModel,
    onNavigateBack: () -> Unit
) {
    val snapshot by vehicleViewModel.surroundViewSnapshot.collectAsStateWithLifecycle()
    val history by vehicleViewModel.surroundHistory.collectAsStateWithLifecycle()
    val commandState by vehicleViewModel.commandState.collectAsStateWithLifecycle()
    val vehicle by vehicleViewModel.selectedVehicle.collectAsStateWithLifecycle()
    val got = snapshot?.hasAnyImage == true
    val busy = commandState.status == CommandStatus.LOADING
    // the last snapshots are kept on the phone: opening the screen shows the newest without waking the car
    LaunchedEffect(vehicle?.vin) { vehicleViewModel.loadSurroundCache() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(30_000L); now = System.currentTimeMillis() } }
    val age = snapshot?.capturedAtMillis?.takeIf { it > 0L }?.let { freshnessLabel(now - it) }
    val failed = commandState.status == CommandStatus.ERROR
    var confirm by remember { mutableStateOf(false) }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Take camera snapshot?") },
            text = {
                Text(
                    "This wakes the car and uses its cameras, which can take up to two minutes and uses some 12V battery. " +
                        "Make sure the car is parked and the area around it is clear first."
                )
            },
            confirmButton = { DialogButton(onClick = { confirm = false; vehicleViewModel.requestSurroundView() }) { Text("Take snapshot") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Surround view") },
                navigationIcon = { IconButton(onClick = onNavigateBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding), horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedVisibility(visible = commandState.status != CommandStatus.IDLE) {
                CommandStatusBanner(commandState = commandState, compact = true)
            }
            Column(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text(
                    if (got) "Cameras" else "No snapshot yet",
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }
                )
                Spacer(Modifier.height(4.dp))
                if (got) {
                    FreshnessLine(age = age, stale = false, loading = busy, emptyText = "Snapshot received")
                } else {
                    Text(
                        "Ask the car to take a snapshot with its cameras.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(16.dp))
                if (history.size > 1 || (history.size == 1 && got)) {
                    // earlier snapshots, newest first, by when each was taken
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        history.forEach { at ->
                            FilterChip(
                                selected = snapshot?.capturedAtMillis == at,
                                onClick = { vehicleViewModel.showSurroundSnapshot(at) },
                                label = { Text(snapshotLabel(at)) }
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                val snap = snapshot
                if (snap != null && got) SurroundImages(snap) else SurroundCabin(vehicle = vehicle, live = false)
                Spacer(Modifier.height(16.dp))
                var show360 by remember { mutableStateOf(false) }
                if (got && snap != null) {
                    val ctx = LocalContext.current
                    val paint = remember(vehicle) { resolvePaint(vehicle, PaintPrefs.get(ctx, vehicle?.vin)) }
                    ActionButton(label = "360° view", icon = Icons.Filled.ViewInAr, primary = true, onClick = { show360 = true })
                    Spacer(Modifier.height(8.dp))
                    if (show360) Surround360(snap, paint, onClose = { show360 = false })
                }
                ActionButton(
                    label = if (failed) "Try again" else if (got) "Take a new snapshot" else "Take snapshot",
                    icon = Icons.Filled.CameraAlt, primary = false,
                    enabled = !busy, loading = busy,
                    onClick = { confirm = true }
                )
                snapshot?.capturedAtMillis?.takeIf { got && it in history }?.let { at ->
                    TextButton(onClick = { vehicleViewModel.deleteSurroundSnapshot(at) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Delete this snapshot from the phone")
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

/** Saves a camera image to Pictures/BlueDeck. Returns its uri, or null (Android 9 and older, or a write failure). */
private fun saveSurroundImage(context: android.content.Context, bmp: android.graphics.Bitmap, label: String, takenAt: Long): Uri? {
    if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return null
    val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date(if (takenAt > 0) takenAt else System.currentTimeMillis()))
    val values = android.content.ContentValues().apply {
        put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "BlueDeck_${stamp}_${label.lowercase().replace(' ', '-')}.jpg")
        put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BlueDeck")
        put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
    }
    val cr = context.contentResolver
    val uri = cr.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
    return try {
        // no stream, or a failed compress, is a failed save: never mark a half-written entry as done
        val written = cr.openOutputStream(uri)?.use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) } ?: false
        if (!written) { cr.delete(uri, null, null); return null }
        values.clear(); values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0); cr.update(uri, values, null, null)
        uri
    } catch (e: Exception) { cr.delete(uri, null, null); null }
}

/** "Today 2:14 PM", "Yesterday 9:03 AM", "Dec 18, 9:03 AM". */
private fun snapshotLabel(at: Long): String {
    val cal = java.util.Calendar.getInstance().apply { timeInMillis = at }
    val now = java.util.Calendar.getInstance()
    fun sameDay(a: java.util.Calendar, b: java.util.Calendar) = a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR) && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
    val yesterday = (now.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
    val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(at))
    return when {
        sameDay(cal, now) -> "Today $time"
        sameDay(cal, yesterday) -> "Yesterday $time"
        else -> java.text.SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(java.util.Date(at)) + ", " + time
    }
}

@Composable
private fun SurroundImages(snap: SurroundViewSnapshot) {
    val context = LocalContext.current
    var viewing by remember { mutableStateOf<Pair<String, android.graphics.Bitmap>?>(null) }
    // one saved copy per image, so Save then Open doesn't make two files
    val saved = remember(snap) { mutableMapOf<String, Uri>() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    /** Writes the JPEG off the main thread, then reports the uri (or null) back on it. */
    fun save(label: String, bmp: android.graphics.Bitmap, done: (Uri?) -> Unit) {
        saved[label]?.let { done(it); return }
        scope.launch {
            val uri = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                saveSurroundImage(context, bmp, label, snap.capturedAtMillis)
            }
            if (uri != null) saved[label] = uri
            done(uri)
        }
    }
    fun toast(t: String) = android.widget.Toast.makeText(context, t, android.widget.Toast.LENGTH_SHORT).show()

    @Composable
    fun tile(label: String, bmp: android.graphics.Bitmap?, mod: Modifier = Modifier) {
        if (bmp == null) return
        Column(mod) {
            androidx.compose.foundation.Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "$label camera. Tap to open.",
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height).clip(RoundedCornerShape(12.dp))
                    .clickable { viewing = label to bmp }
            )
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val all = listOf("Top-down" to snap.top, "Front" to snap.front, "Rear" to snap.rear, "Left" to snap.left, "Right" to snap.right)
        .mapNotNull { (l, b) -> b?.let { l to it } }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tile("Top-down", snap.top)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            tile("Front", snap.front, Modifier.weight(1f)); tile("Rear", snap.rear, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            tile("Left", snap.left, Modifier.weight(1f)); tile("Right", snap.right, Modifier.weight(1f))
        }
        ActionButton(
            label = "Save all to Photos", icon = Icons.Filled.Download, primary = false,
            onClick = {
                var n = 0
                var left = all.size
                all.forEach { (l, b) ->
                    save(l, b) { uri ->
                        if (uri != null) n++
                        left--
                        if (left == 0) toast(if (n > 0) "Saved $n photo${if (n == 1) "" else "s"} to Pictures/BlueDeck" else "Couldn't save the photos (Android 10 or newer is needed)")
                    }
                }
            }
        )
    }

    viewing?.let { (label, bmp) ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { viewing = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
        ) {
            var scale by remember { mutableFloatStateOf(1f) }
            var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            val zoom = androidx.compose.foundation.gestures.rememberTransformableState { z, pan, _ ->
                scale = (scale * z).coerceIn(1f, 6f)
                offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
            }
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
                androidx.compose.foundation.Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "$label camera",
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                        .then(Modifier.transformable(zoom))
                        .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }
                )
                Row(
                    Modifier.fillMaxWidth().align(Alignment.TopStart).padding(8.dp).windowInsetsPadding(WindowInsets.safeDrawing),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { viewing = null }) { Icon(Icons.Filled.Close, "Close", tint = androidx.compose.ui.graphics.Color.White) }
                    Text(label, style = MaterialTheme.typography.titleMedium, color = androidx.compose.ui.graphics.Color.White)
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(16.dp).windowInsetsPadding(WindowInsets.safeDrawing),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(onClick = {
                        save(label, bmp) { toast(if (it != null) "Saved to Pictures/BlueDeck" else "Couldn't save the photo (Android 10 or newer is needed)") }
                    }, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                        Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Download, null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Save")
                        }
                    }
                    Surface(onClick = {
                        save(label, bmp) { uri ->
                            if (uri == null) toast("Couldn't open the photo (Android 10 or newer is needed)")
                            else try {
                                context.startActivity(
                                    Intent.createChooser(
                                        Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                                        "Open with"
                                    )
                                )
                            } catch (_: android.content.ActivityNotFoundException) { toast("No app can open photos") }
                        }
                    }, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                        Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.PhotoLibrary, null, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("Open")
                        }
                    }
                }
            }
        }
    }
}

/** The car from above with the four camera positions marked. Lit only when a snapshot exists. */
@Composable
private fun SurroundCabin(vehicle: com.bluedeck.data.models.Vehicle?, live: Boolean) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(380.dp).clipToBounds()) {
        val w = maxWidth.value
        val h = 380f
        val k = minOf(w * 0.62f / TOP_W, h * 0.86f / TOP_H)
        ClimateCar(
            vehicle = vehicle,
            codes = List(4) { 2 },
            wheelOn = false,
            seatSupported = List(4) { false },
            wheelSupported = false,
            editable = false,
            place = CarPlacement(k, (w - TOP_W * k) / 2f, (h - TOP_H * k) / 2f),
            onSeat = {},
            onWheel = {}
        )
        val tint = if (live) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        @Composable
        fun cam(label: String, mod: Modifier) {
            Row(
                mod.semantics { contentDescription = "$label camera, ${if (live) "snapshot available" else "not available"}" },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Videocam, null, tint = tint, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = tint)
            }
        }
        cam("Front", Modifier.align(Alignment.TopCenter))
        cam("Rear", Modifier.align(Alignment.BottomCenter))
        cam("Left", Modifier.align(Alignment.CenterStart))
        cam("Right", Modifier.align(Alignment.CenterEnd))
    }
}

@Composable
private fun EmptyFeatureCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, message: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(54.dp))
            Spacer(Modifier.height(12.dp))
            Text(title, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(message, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodySmall)
        }
    }
}

