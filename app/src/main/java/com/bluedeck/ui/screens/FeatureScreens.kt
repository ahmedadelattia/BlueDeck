package com.bluedeck.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.background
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

private val LocationMaxWidth = 560.dp

/** "320 ft", "0.4 mi" or "850 m", "2.3 km": by the phone's region. */
private fun distanceLabel(meters: Float): String {
    val imperial = java.util.Locale.getDefault().country in setOf("US", "LR", "MM", "GB")
    return if (imperial) {
        val ft = meters * 3.28084f
        if (ft < 528f) "${(ft / 10).toInt() * 10} ft" else "%.1f mi".format(java.util.Locale.US, meters / 1609.344f)
    } else {
        if (meters < 1000f) "${(meters / 10).toInt() * 10} m" else "%.1f km".format(java.util.Locale.US, meters / 1000f)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocationScreen(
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
    val landscape = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val location = status?.location
    val coord = location?.coord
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
            if (hasFix && coord != null) {
                ActionButton(
                    label = "Directions", icon = Icons.Filled.Directions, primary = true,
                    onClick = {
                        val label = Uri.encode(vehicle?.displayName ?: "Vehicle")
                        val uri = Uri.parse("geo:${coord.lat},${coord.lon}?q=${coord.lat},${coord.lon}($label)")
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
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
            when {
                hasFix && coord != null && landscape -> Row(Modifier.fillMaxSize()) {
                    CarMap(coord.lat, coord.lon, Modifier.weight(1f).fillMaxHeight())
                    panel(Modifier.width(360.dp).fillMaxHeight())
                }
                hasFix && coord != null -> Column(Modifier.fillMaxSize()) {
                    CarMap(coord.lat, coord.lon, Modifier.fillMaxWidth().weight(1f))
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

/**
 * OpenStreetMap view centred on the car. Tiles come from tile.openstreetmap.org, which sees the map
 * area being viewed (not an account or VIN). The tiles are flattened to one grey ramp and inverted
 * for the dark theme so the map reads as part of the app instead of a second colour scheme.
 */
@Composable
private fun CarMap(lat: Double, lon: Double, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    val markerColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val ring = MaterialTheme.colorScheme.background.toArgb()
    val mapView = remember {
        val cfg = org.osmdroid.config.Configuration.getInstance()
        cfg.userAgentValue = context.packageName
        val base = java.io.File(context.cacheDir, "osmdroid").apply { mkdirs() }
        cfg.osmdroidBasePath = base
        cfg.osmdroidTileCache = java.io.File(base, "tiles").apply { mkdirs() }
        org.osmdroid.views.MapView(context).apply {
            setTileSource(org.osmdroid.tileprovider.tilesource.TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(org.osmdroid.views.CustomZoomButtonsController.Visibility.NEVER)
            controller.setZoom(17.0)
        }
    }
    DisposableEffect(lifecycleOwner, mapView) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> mapView.onResume()
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs); mapView.onDetach() }
    }
    val offline = rememberOffline()
    // The phone's own position, fetched only when the button is tapped. It stays on the device: it is
    // drawn on the map and used for the distance, and is never sent anywhere.
    var phone by remember { mutableStateOf<android.location.Location?>(null) }
    var locating by remember { mutableStateOf(false) }
    fun locate() {
        val lm = context.getSystemService(android.content.Context.LOCATION_SERVICE) as android.location.LocationManager
        val provider = listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER)
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (provider == null) {
            android.widget.Toast.makeText(context, "Turn on location on your phone to see where you are.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        locating = true
        try {
            androidx.core.location.LocationManagerCompat.getCurrentLocation(
                lm, provider, null as android.os.CancellationSignal?, androidx.core.content.ContextCompat.getMainExecutor(context),
                androidx.core.util.Consumer<android.location.Location?> { loc ->
                locating = false
                if (loc != null) phone = loc
                else android.widget.Toast.makeText(context, "Couldn't get your position. Try again outside.", android.widget.Toast.LENGTH_SHORT).show()
            })
        } catch (_: SecurityException) { locating = false }
    }
    val askPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { granted -> if (granted.values.any { it }) locate() }
    fun onMyLocation() {
        val ok = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED ||
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_COARSE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (ok) locate() else askPermission.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    val away = phone?.let { me -> FloatArray(1).also { android.location.Location.distanceBetween(me.latitude, me.longitude, lat, lon, it) }[0] }
    // Show both: once the phone's position is known, zoom to fit the two of them.
    LaunchedEffect(phone) {
        val me = phone ?: return@LaunchedEffect
        val d = away ?: return@LaunchedEffect
        mapView.post {
            if (d < 40f) { mapView.controller.setZoom(18.0); mapView.controller.setCenter(org.osmdroid.util.GeoPoint(lat, lon)) }
            else mapView.zoomToBoundingBox(
                org.osmdroid.util.BoundingBox.fromGeoPoints(listOf(org.osmdroid.util.GeoPoint(lat, lon), org.osmdroid.util.GeoPoint(me.latitude, me.longitude))),
                true, (72 * context.resources.displayMetrics.density).toInt()
            )
        }
    }
    val desc = "Map showing the car's last known position" + (away?.let { ", and you, ${distanceLabel(it)} away" } ?: "")
    var centered by remember { mutableStateOf<org.osmdroid.util.GeoPoint?>(null) }
    Box(modifier.clipToBounds().semantics { contentDescription = desc }) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { mapView },
            update = { mv ->
                mv.overlayManager.tilesOverlay.setColorFilter(mapTileFilter(dark))
                val p = org.osmdroid.util.GeoPoint(lat, lon)
                mv.overlays.removeAll { it is org.osmdroid.views.overlay.Marker }
                val dp = context.resources.displayMetrics.density
                val dot = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(markerColor)
                    setStroke((3 * dp).toInt(), ring)
                    setSize((26 * dp).toInt(), (26 * dp).toInt())
                }
                mv.overlays.add(org.osmdroid.views.overlay.Marker(mv).apply {
                    position = p
                    icon = dot
                    setAnchor(org.osmdroid.views.overlay.Marker.ANCHOR_CENTER, org.osmdroid.views.overlay.Marker.ANCHOR_CENTER)
                    setInfoWindow(null)
                })
                // you: a hollow ring, so the filled dot stays the car
                phone?.let { me ->
                    val ringDot = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(ring)
                        setStroke((4 * dp).toInt(), markerColor)
                        setSize((22 * dp).toInt(), (22 * dp).toInt())
                    }
                    mv.overlays.add(org.osmdroid.views.overlay.Marker(mv).apply {
                        position = org.osmdroid.util.GeoPoint(me.latitude, me.longitude)
                        icon = ringDot
                        setAnchor(org.osmdroid.views.overlay.Marker.ANCHOR_CENTER, org.osmdroid.views.overlay.Marker.ANCHOR_CENTER)
                        setInfoWindow(null)
                    })
                }
                // only re-centre when the car moves, not every time something else changes
                if (centered != p) { centered = p; mv.controller.setCenter(p) }
                mv.invalidate()
            }
        )
        // The 3D car arrives from the previous screen, turns to a bird's-eye view and shrinks into the
        // dot at the map's centre, then removes itself so the map gets every touch.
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
                        frame = com.bluedeck.ui.car3d.Car3DFrame((w - cw) / 2f / w, (h - ch) / 2f / h, cw / w, ch / h),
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
        // where you are: one button, one line of distance
        Row(
            Modifier.align(Alignment.BottomCenter).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (away != null) {
                Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                    Text(
                        "You're ${distanceLabel(away)} from the car",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
            Surface(
                onClick = { if (!locating) onMyLocation() },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (locating) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSurface)
                    else Icon(Icons.Filled.MyLocation, "Show where I am", modifier = Modifier.size(22.dp))
                }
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

/**
 * Greyscale the tiles; in dark theme also invert and stretch contrast so land sits near the app
 * background and roads and water read as lighter greys. Plain inversion of the colour tiles gave
 * orange fields and purple parks.
 */
private fun mapTileFilter(dark: Boolean): android.graphics.ColorMatrixColorFilter {
    val m = android.graphics.ColorMatrix()
    m.setSaturation(if (dark) 0f else 0.25f)
    if (dark) {
        val k = 1.4f
        val inv = android.graphics.ColorMatrix(floatArrayOf(
            -k, 0f, 0f, 0f, 255f * k - 8f,
            0f, -k, 0f, 0f, 255f * k - 8f,
            0f, 0f, -k, 0f, 255f * k - 8f,
            0f, 0f, 0f, 1f, 0f
        ))
        m.postConcat(inv)
    }
    return android.graphics.ColorMatrixColorFilter(m)
}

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
    val commandState by vehicleViewModel.commandState.collectAsStateWithLifecycle()
    val vehicle by vehicleViewModel.selectedVehicle.collectAsStateWithLifecycle()
    val got = snapshot?.hasAnyImage == true
    val busy = commandState.status == CommandStatus.LOADING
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
                val snap = snapshot
                if (snap != null && got) SurroundImages(snap) else SurroundCabin(vehicle = vehicle, live = false)
                Spacer(Modifier.height(16.dp))
                ActionButton(
                    label = if (failed) "Try again" else if (got) "Take a new snapshot" else "Take snapshot",
                    icon = Icons.Filled.CameraAlt, primary = false,
                    enabled = !busy, loading = busy,
                    onClick = { confirm = true }
                )
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

@Composable
private fun SurroundImages(snap: SurroundViewSnapshot) {
    @Composable
    fun tile(label: String, bmp: android.graphics.Bitmap?, mod: Modifier = Modifier) {
        if (bmp == null) return
        Column(mod) {
            androidx.compose.foundation.Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "$label camera",
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height).clip(RoundedCornerShape(12.dp))
            )
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        tile("Top-down", snap.top)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            tile("Front", snap.front, Modifier.weight(1f)); tile("Rear", snap.rear, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            tile("Left", snap.left, Modifier.weight(1f)); tile("Right", snap.right, Modifier.weight(1f))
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

