package com.bluedeck.ui.screens

import com.bluedeck.ui.components.ActionButton
import com.bluedeck.ui.components.DialogButton
import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.BuildConfig
import com.bluedeck.automation.WalkAwayBluetoothMonitorService
import com.bluedeck.automation.WalkAwayLockRunner
import com.bluedeck.data.api.Region
import com.bluedeck.ui.components.QuietSlider
import com.bluedeck.ui.components.SettingsSection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.bluedeck.ui.theme.AttentionColor
import com.bluedeck.ui.theme.ThemeMode
import com.bluedeck.viewmodel.SettingsViewModel
import com.bluedeck.widget.VehicleWidgetProvider

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onLogout: () -> Unit,
    onNavigateToObd: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val region by viewModel.region.collectAsStateWithLifecycle()
    val tempUnit by viewModel.temperatureUnit.collectAsStateWithLifecycle()
    val distanceUnit by viewModel.distanceUnit.collectAsStateWithLifecycle()
    val carReports by viewModel.carReportLog.collectAsStateWithLifecycle()
    val timeZoneMode by viewModel.timeZoneMode.collectAsStateWithLifecycle()
    val timeFormat by viewModel.timeFormat.collectAsStateWithLifecycle()
    val biometricEnabled by viewModel.biometricEnabled.collectAsStateWithLifecycle()
    val biometricUnlockMode by viewModel.biometricUnlockMode.collectAsStateWithLifecycle()
    val walkAwayLockEnabled by viewModel.walkAwayLockEnabled.collectAsStateWithLifecycle()
    val walkAwayLockDelaySeconds by viewModel.walkAwayLockDelaySeconds.collectAsStateWithLifecycle()
    val walkAwayBluetoothName by viewModel.walkAwayBluetoothName.collectAsStateWithLifecycle()
    val walkAwayBluetoothAddress by viewModel.walkAwayBluetoothAddress.collectAsStateWithLifecycle()
    val themeModeKey by viewModel.themeMode.collectAsStateWithLifecycle()
    val useDynamicColor by viewModel.useDynamicColor.collectAsStateWithLifecycle()
    val showRecentCommands by viewModel.showRecentCommands.collectAsStateWithLifecycle()
    val chargeAlertStart by viewModel.chargeAlertStart.collectAsStateWithLifecycle()
    val chargeAlertDone by viewModel.chargeAlertDone.collectAsStateWithLifecycle()
    val chargeAlertIdle by viewModel.chargeAlertIdle.collectAsStateWithLifecycle()
    val defaultClimateDurationMinutes by viewModel.defaultClimateDurationMinutes.collectAsStateWithLifecycle()
    val themeMode = ThemeMode.fromKey(themeModeKey)
    val servicePin by viewModel.servicePin.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val supportsDynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    LaunchedEffect(distanceUnit) {
        VehicleWidgetProvider.refreshAll(context)
    }

    var page by rememberSaveable { mutableStateOf("") }
    androidx.activity.compose.BackHandler(enabled = page.isNotEmpty()) { page = "" }
    val pageTitle = when (page) {
        "account" -> "Account"; "appearance" -> "Appearance"; "preferences" -> "Preferences"
        "automation" -> "Automation"; "requests" -> "Car requests"; "diagnostics" -> "Diagnostics"; "about" -> "About"; "updates" -> "App updates"; else -> "Settings"
    }
    var showRegionPicker by remember { mutableStateOf(false) }
    var showThemeModePicker by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var showTimeZonePicker by remember { mutableStateOf(false) }
    var showBiometricPicker by remember { mutableStateOf(false) }
    var showBluetoothPicker by remember { mutableStateOf(false) }
    var bluetoothPermissionMessage by remember { mutableStateOf<String?>(null) }
    var walkAwayDelayInput by remember(walkAwayLockDelaySeconds) {
        mutableStateOf(walkAwayLockDelaySeconds.coerceIn(0, 600).toString())
    }
    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val bluetoothGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            grants[Manifest.permission.BLUETOOTH_CONNECT] == true ||
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (bluetoothGranted) {
            bluetoothPermissionMessage = null
            showBluetoothPicker = true
        } else {
            bluetoothPermissionMessage = "Bluetooth Nearby Devices permission is required for walk-away lock detection."
        }
    }

    // Notifications: alerts (charging, left unlocked, walk-away result) are silently dropped when they're off.
    var notificationsOn by remember { mutableStateOf(com.bluedeck.automation.NotificationAccess.isEnabled(context)) }
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                notificationsOn = com.bluedeck.automation.NotificationAccess.isEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notificationsOn = com.bluedeck.automation.NotificationAccess.isEnabled(context)
        // Denied for good (or blocked in system settings): the dialog won't show again, so open the settings page.
        if (!granted && !notificationsOn) com.bluedeck.automation.NotificationAccess.openAppSettings(context)
    }
    /** Called when an alert is switched on: asks right away so the alert can actually be delivered. */
    fun ensureNotifications() {
        if (com.bluedeck.automation.NotificationAccess.canAsk(context)) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun openBluetoothPicker() {
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (permissions.isNotEmpty()) {
            bluetoothPermissionLauncher.launch(permissions.toTypedArray())
        } else {
            bluetoothPermissionMessage = null
            showBluetoothPicker = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(pageTitle) },
                navigationIcon = {
                    IconButton(onClick = { if (page.isNotEmpty()) page = "" else onNavigateBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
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

            if (page.isEmpty()) {
                val hubRows = listOf(
                    Triple("account", "Account", Region.valueOf(region).label),
                    Triple("appearance", "Appearance", themeMode.label),
                    Triple("preferences", "Preferences", "Units, time, security"),
                    Triple("automation", "Automation", if (walkAwayLockEnabled) "Walk-away lock on" else "Walk-away lock off"),
                    Triple("requests", "Car requests", com.bluedeck.data.budget.RequestBudget.load(context).let { "${it.count} of ${it.budget} today" }),
                    Triple("diagnostics", "Diagnostics", ""),
                    Triple("updates", "App updates", com.bluedeck.data.update.AppUpdater.repo(context).ifBlank { "Not set up" }),
                    Triple("about", "About", "Version " + BuildConfig.VERSION_NAME)
                )
                hubRows.forEachIndexed { i, (key, label, summary) ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingsRow(label = label, value = summary, onClick = { page = key })
                }
            }

            if (page == "account") {
            // ── Account ───────────────────────────────────────────────────────
            SettingsSection(title = "") {
                SettingsRow(
                    label = "Region and brand",
                    value = Region.valueOf(region).label,
                    onClick = { showRegionPicker = true }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsRow(
                    label = "Bluelink PIN",
                    value = if (servicePin.isNullOrBlank()) "Not set" else "••••",
                    onClick = { showPinDialog = true }
                )
            }

            }

            if (page == "requests") CarRequestsSection()

            if (page == "updates") AppUpdateSection()

            if (page == "appearance") {
            // ── Appearance ────────────────────────────────────────────────────
            SettingsSection(title = "") {
                SettingsRow(label = "Theme", value = themeMode.label, onClick = { showThemeModePicker = true })
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    label = "Dynamic color",
                    hint = if (supportsDynamicColor) "Use Material You colors from your wallpaper" else "Requires Android 12 or newer",
                    checked = useDynamicColor,
                    enabled = supportsDynamicColor,
                    onChecked = { viewModel.setUseDynamicColor(it) }
                )
            }

            }

            if (page == "preferences") {
            // ── Preferences ───────────────────────────────────────────────────
            SettingsSection(title = "") {
                ChoiceRow(
                    label = "Temperature unit",
                    options = listOf("F" to "°F", "C" to "°C"),
                    selected = tempUnit,
                    onSelect = { viewModel.setTemperatureUnit(it) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ChoiceRow(
                    label = "Distance unit",
                    options = listOf("MI" to "mi", "KM" to "km"),
                    selected = distanceUnit,
                    onSelect = {
                        viewModel.setDistanceUnit(it)
                        VehicleWidgetProvider.refreshAll(context)
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsRow(
                    label = "Time zone",
                    hint = "Used for vehicle-reported timestamps such as tire readings",
                    value = timeZoneOptions.firstOrNull { it.first == timeZoneMode }?.second ?: "Device",
                    onClick = { showTimeZonePicker = true }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ChoiceRow(
                    label = "Time format",
                    hint = "Used for vehicle-reported timestamps such as tire and odometer readings",
                    options = listOf("12_HOUR" to "12-hour", "24_HOUR" to "24-hour"),
                    selected = timeFormat,
                    onSelect = { viewModel.setTimeFormat(it) },
                    stacked = true
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Default climate duration", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Used by quick actions and the home-screen widget",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "$defaultClimateDurationMinutes min",
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
                        )
                    }
                    QuietSlider(
                        value = defaultClimateDurationMinutes.toFloat(),
                        onValueChange = { viewModel.setDefaultClimateDurationMinutes(it.toInt()) },
                        valueRange = 5f..30f,
                        steps = 4,
                        description = "Default climate duration",
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    label = "Recent commands",
                    hint = "Show Recent commands in the More list on Home",
                    checked = showRecentCommands,
                    onChecked = { viewModel.setShowRecentCommands(it) }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    label = "Biometric lock",
                    hint = "Control when BlueDeck asks for fingerprint while your account session is valid",
                    checked = biometricEnabled,
                    onChecked = { viewModel.setBiometricEnabled(it) }
                )
                AnimatedVisibility(visible = biometricEnabled) {
                    Column {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        SettingsRow(
                            label = "Ask for fingerprint",
                            value = biometricFrequencyOptions.firstOrNull { it.first == biometricUnlockMode }?.second ?: "App open",
                            onClick = { showBiometricPicker = true }
                        )
                        Text(
                            when (biometricUnlockMode) {
                                "DAILY" -> "BlueDeck will suppress app-open fingerprint prompts for 24 hours after a successful unlock, as long as the account session is still valid."
                                "COMMANDS_ONLY" -> "BlueDeck will not prompt when opening the app. Use this with the 30-day account session for fewer interruptions."
                                "NEVER" -> "BlueDeck will not ask for fingerprint while the account session remains valid."
                                else -> "BlueDeck will ask again after it has been in the background for about 5 minutes."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                }
            }

            }

            if (page == "diagnostics") {
            // ── OBD Scanner ────────────────────────────────────────────────────
            SettingsSection(title = "") {
                Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                    Text("How often the car reports", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        com.bluedeck.data.poll.PollSchedule.describe(carReports),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "From the car's own report times. BlueDeck reads Hyundai's copy, never the car, every 15 to 60 minutes.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            ObdScannerSettingsSection()
            SettingsSection(title = "") {
                SettingsRow(label = "OBD diagnostics", value = "", onClick = onNavigateToObd)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }

            }

            if (page == "automation") {
            // ── Automation ─────────────────────────────────────────────────────
            if (!notificationsOn) {
                NotificationsOffRow(onFix = {
                    if (com.bluedeck.automation.NotificationAccess.canAsk(context)) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        com.bluedeck.automation.NotificationAccess.openAppSettings(context)
                    }
                })
                Spacer(Modifier.height(12.dp))
            }
            SettingsSection(title = "") {
                SwitchRow(
                    label = "Walk-away lock",
                    hint = if (walkAwayBluetoothAddress.isNullOrBlank()) "Select vehicle Bluetooth first" else "Locks once you leave the car and walk off",
                    checked = walkAwayLockEnabled,
                    onChecked = { enabled ->
                        if (enabled && (walkAwayBluetoothAddress.isNullOrBlank() ||
                                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                    context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
                            )) {
                            openBluetoothPicker()
                        } else {
                            viewModel.setWalkAwayLockEnabled(enabled)
                            if (enabled) {
                                ensureNotifications()
                                WalkAwayBluetoothMonitorService.start(context)
                            } else {
                                WalkAwayBluetoothMonitorService.stop(context)
                                WalkAwayLockRunner.cancel(context)
                            }
                        }
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsRow(
                    label = "Vehicle Bluetooth",
                    value = walkAwayBluetoothName ?: "Choose device",
                    onClick = { openBluetoothPicker() }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsRow(
                    label = "Status notification",
                    value = "",
                    hint = "Opens Android settings, where you can hide the walk-away lock notification",
                    onClick = {
                        val intent = android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, "walk_away_monitor")
                        runCatching { context.startActivity(intent) }
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                WalkAwayTriggerRows(metric = distanceUnit.equals("KM", ignoreCase = true)) {
                Row(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Lock delay", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Extra seconds to wait before locking",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    OutlinedTextField(
                        value = walkAwayDelayInput,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(3)
                            val bounded = digits.toIntOrNull()?.coerceIn(0, 600)
                            walkAwayDelayInput = bounded?.toString() ?: digits
                            bounded?.let { viewModel.setWalkAwayLockDelaySeconds(it) }
                        },
                        label = { Text("Seconds") },
                        singleLine = true,
                        shape = RoundedCornerShape(8.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(128.dp)
                    )
                }
                Text(
                    "Allowed range: 0-600 seconds. The app/vehicle already has a short built-in delay; this value adds extra time on top of that.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                }
                bluetoothPermissionMessage?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                ) {
                    Text(
                        "Walk-away lock is inactive until Android's Nearby Devices permission is granted.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                Text(
                    "Experimental: Android background limits, phone battery optimization, network connectivity, or Hyundai/Kia API availability can prevent automatic locking. Always verify the vehicle is locked.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            WalkAwayStatusSection()

            SettingsSection(title = "Charging alerts") {
                SwitchRow(
                    label = "Charging started",
                    hint = "With the battery level and time left",
                    checked = chargeAlertStart,
                    onChecked = { viewModel.setChargeAlertStart(it); if (it) ensureNotifications() }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    label = "Charging done or stopped",
                    hint = "Done at your limit, or stopped or unplugged before it",
                    checked = chargeAlertDone,
                    onChecked = { viewModel.setChargeAlertDone(it); if (it) ensureNotifications() }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    label = "Plugged in, not charging",
                    hint = "Usually scheduled charging waiting to start",
                    checked = chargeAlertIdle,
                    onChecked = { viewModel.setChargeAlertIdle(it); if (it) ensureNotifications() }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                var liveCharge by remember { mutableStateOf(com.bluedeck.data.insights.InsightsPrefs.liveChargeEnabled(context)) }
                SwitchRow(
                    label = "Live charging notification",
                    hint = "Progress, power and time to your limit, with a Stop charging button",
                    checked = liveCharge,
                    onChecked = {
                        liveCharge = it
                        com.bluedeck.data.insights.InsightsPrefs.setLiveChargeEnabled(context, it)
                        if (it) ensureNotifications()
                        if (!it) com.bluedeck.automation.LiveChargeNotification.cancel(context)
                    }
                )
                Text(
                    "BlueDeck reads Hyundai's copy of the car's status every 5 minutes while charging, so alerts can lag by a few minutes. It never wakes the car to check.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
                )
            }

            }

            if (page == "about") {
            // ── About ─────────────────────────────────────────────────────────
            SettingsSection(title = "") {
                Column {
                    SettingsInfoRow("Version", BuildConfig.VERSION_NAME)
                    SettingsInfoRow("API", "Hyundai Bluelink / Kia Connect")
                    SettingsInfoRow("Original project", "BlueBridge by Nelwyn99")
                    SettingsInfoRow("Repository", "github.com/tracer99/BlueDeck")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "BlueDeck is a fork maintained independently from BlueBridge. It is an unofficial third-party app and is not affiliated with Hyundai or Kia. Use at your own risk.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            SettingsSection(title = "3D car") {
                Column {
                    Text(
                        "\"Hyundai Ioniq 5 lowpoly\" by andikapratamaw (sketchfab.com/andikapratamaw), licensed CC BY 4.0 (creativecommons.org/licenses/by/4.0). Changed: cut into doors, tailgate and handles, recolored. The mock wall charger is a Tripo-generated model, simplified for the app. Rendered with three.js (MIT License, Copyright 2010-2024 three.js authors).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            }

            if (page.isEmpty()) {
            // ── Sign out ──────────────────────────────────────────────────────
            Spacer(Modifier.height(32.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                ActionButton(
                    label = "Sign out",
                    icon = Icons.AutoMirrored.Filled.Logout,
                    primary = false,
                    modifier = Modifier.widthIn(min = 200.dp)
                ) { showLogoutDialog = true }
            }
            }
            Spacer(Modifier.height(32.dp))
        }
        }
    }

    // ── Walk-away Bluetooth picker ───────────────────────────────────────────
    if (showBluetoothPicker) {
        val pairedDevices = remember(showBluetoothPicker) { pairedBluetoothDevices(context) }
        AlertDialog(
            onDismissRequest = { showBluetoothPicker = false },
            title = { Text("Choose vehicle Bluetooth") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    if (pairedDevices.isEmpty()) {
                        Text(
                            "No paired Bluetooth devices were found. Pair the phone with the vehicle first, then return here.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    } else {
                        pairedDevices.forEach { device ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .semantics(mergeDescendants = true) {}
                                    .clickable(role = androidx.compose.ui.semantics.Role.RadioButton) {
                                        viewModel.setWalkAwayBluetoothDevice(device.name, device.address)
                                        viewModel.setWalkAwayLockEnabled(true)
                                        WalkAwayBluetoothMonitorService.start(context)
                                        showBluetoothPicker = false
                                    }
                                    .padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = device.address.equals(walkAwayBluetoothAddress, ignoreCase = true),
                                    onClick = {
                                        viewModel.setWalkAwayBluetoothDevice(device.name, device.address)
                                        viewModel.setWalkAwayLockEnabled(true)
                                        WalkAwayBluetoothMonitorService.start(context)
                                        showBluetoothPicker = false
                                    }
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(device.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                    Text(device.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showBluetoothPicker = false }) { Text("Done") } },
            dismissButton = {
                if (!walkAwayBluetoothAddress.isNullOrBlank()) {
                    TextButton(onClick = {
                        viewModel.clearWalkAwayBluetoothDevice()
                        WalkAwayBluetoothMonitorService.stop(context)
                        WalkAwayLockRunner.cancel(context)
                        showBluetoothPicker = false
                    }) { Text("Clear") }
                }
            }
        )
    }

    // ── Bluelink PIN dialog ──────────────────────────────────────────────────
    if (showPinDialog) {
        var pinInput by remember(servicePin) { mutableStateOf(servicePin.orEmpty()) }
        AlertDialog(
            onDismissRequest = { showPinDialog = false },
            title = { Text("Bluelink PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Your 4-digit Bluelink PIN is required for unlock, remote start, horn, and lights.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it.filter { ch -> ch.isDigit() }.take(4) },
                        label = { Text("PIN") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                DialogButton(onClick = {
                    viewModel.setServicePin(pinInput)
                    showPinDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showPinDialog = false }) { Text("Cancel") }
            }
        )
    }

    // ── Region picker dialog ──────────────────────────────────────────────────
    if (showRegionPicker) {
        AlertDialog(
            onDismissRequest = { showRegionPicker = false },
            title = { Text("Select region and brand") },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Region.entries.filter { it != Region.AU }.forEach { r ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = true) {}
                                    .clickable(role = androidx.compose.ui.semantics.Role.RadioButton) {
                                    viewModel.setRegion(r.name)
                                    showRegionPicker = false
                                }
                                .heightIn(min = 64.dp)
                                .padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = r.name == region, onClick = {
                                viewModel.setRegion(r.name)
                                showRegionPicker = false
                            })
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = r.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Visible,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (r != Region.entries.filter { it != Region.AU }.last()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showRegionPicker = false }) { Text("Cancel") } }
        )
    }

    if (showThemeModePicker) {
        AlertDialog(
            onDismissRequest = { showThemeModePicker = false },
            title = { Text("Theme") },
            text = {
                Column {
                    ThemeMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics(mergeDescendants = true) {}
                                    .clickable(role = androidx.compose.ui.semantics.Role.RadioButton) {
                                    viewModel.setThemeMode(mode.storageKey)
                                    showThemeModePicker = false
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = mode == themeMode,
                                onClick = {
                                    viewModel.setThemeMode(mode.storageKey)
                                    showThemeModePicker = false
                                }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(mode.label, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showThemeModePicker = false }) { Text("Cancel") } }
        )
    }

    if (showTimeZonePicker) {
        ChoiceDialog(
            title = "Time zone",
            options = timeZoneOptions,
            selected = timeZoneMode,
            onSelect = { viewModel.setTimeZoneMode(it); showTimeZonePicker = false },
            onDismiss = { showTimeZonePicker = false }
        )
    }
    if (showBiometricPicker) {
        ChoiceDialog(
            title = "Ask for fingerprint",
            options = biometricFrequencyOptions,
            selected = biometricUnlockMode,
            onSelect = { viewModel.setBiometricUnlockMode(it); showBiometricPicker = false },
            onDismiss = { showBiometricPicker = false }
        )
    }

    // ── Logout confirm dialog ─────────────────────────────────────────────────
    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("Sign out?") },
            text = { Text("You'll need to sign in again to control your vehicle.") },
            confirmButton = {
                DialogButton(onClick = { showLogoutDialog = false; onLogout() }) {
                    Icon(Icons.AutoMirrored.Filled.Logout, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Sign out")
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("Cancel") }
            }
        )
    }
}


/** Text row with an optional value and chevron: opens a picker or a sub-screen. No decorative icon. */
@Composable
fun SettingsRow(label: String, value: String, onClick: () -> Unit, hint: String? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (value.isNotBlank()) {
            Spacer(Modifier.width(12.dp))
            Text(
                value,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 160.dp)
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** Whole row toggles; the switch is only the indicator. */
@Composable
internal fun SwitchRow(label: String, hint: String?, checked: Boolean, onChecked: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .toggleable(value = checked, enabled = enabled, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onChecked)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(16.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/** Two or three exclusive options as a segmented control. `stacked` puts it under the label (long hint). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceRow(
    label: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    hint: String? = null,
    stacked: Boolean = false
) {
    val control: @Composable (Modifier) -> Unit = { mod ->
        SingleChoiceSegmentedButtonRow(modifier = mod) {
            options.forEachIndexed { i, (key, text) ->
                SegmentedButton(
                    selected = key == selected,
                    onClick = { onSelect(key) },
                    shape = SegmentedButtonDefaults.itemShape(i, options.size, baseShape = RoundedCornerShape(8.dp)),
                    icon = {},
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MaterialTheme.colorScheme.onSurface,
                        activeContentColor = MaterialTheme.colorScheme.background,
                        activeBorderColor = MaterialTheme.colorScheme.onSurface,
                        inactiveContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                        inactiveContentColor = MaterialTheme.colorScheme.onSurface,
                        inactiveBorderColor = MaterialTheme.colorScheme.outline
                    ),
                    label = { Text(text) }
                )
            }
        }
    }
    if (stacked) {
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            control(Modifier.padding(top = 12.dp).fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            control(Modifier.width(140.dp))
        }
    }
}

@Composable
private fun ChoiceDialog(
    title: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (key, text) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .selectable(selected = key == selected, role = androidx.compose.ui.semantics.Role.RadioButton) { onSelect(key) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = key == selected, onClick = null)
                        Spacer(Modifier.width(14.dp))
                        Text(text, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

private val timeZoneOptions = listOf(
    "DEVICE" to "Device",
    "UTC" to "UTC",
    "AMERICA_NEW_YORK" to "Eastern",
    "AMERICA_CHICAGO" to "Central",
    "AMERICA_DENVER" to "Mountain",
    "AMERICA_LOS_ANGELES" to "Pacific",
    "AMERICA_HALIFAX" to "Atlantic"
)

private val biometricFrequencyOptions = listOf(
    "APP_OPEN" to "App open",
    "DAILY" to "Once per day",
    "COMMANDS_ONLY" to "Commands only",
    "NEVER" to "Never"
)

@Composable
fun SettingsInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

private data class PairedBluetoothDevice(
    val name: String,
    val address: String
)

@Suppress("MissingPermission")
private fun pairedBluetoothDevices(context: Context): List<PairedBluetoothDevice> {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
    ) {
        return emptyList()
    }
    val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    val adapter = bluetoothManager?.adapter ?: return emptyList()
    return adapter.bondedDevices
        .mapNotNull { device ->
            val address = device.address ?: return@mapNotNull null
            PairedBluetoothDevice(
                name = device.name?.takeIf { it.isNotBlank() } ?: "Bluetooth device",
                address = address
            )
        }
        .distinctBy { it.address }
        .sortedBy { it.name.lowercase() }
}

