package com.bluedeck

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import com.bluedeck.ui.car3d.carComposable
import com.bluedeck.ui.car3d.LocalCarNav
import androidx.navigation.compose.rememberNavController
import com.bluedeck.ui.navigation.insightsGraph
import com.bluedeck.ui.screens.BiometricUnlockScreen
import com.bluedeck.ui.screens.ControlsScreen
import com.bluedeck.ui.screens.HomeV2Screen
import com.bluedeck.ui.screens.ClimateV2Screen
import com.bluedeck.ui.screens.RecentCommandsScreen
import com.bluedeck.ui.screens.DigitalKeyScreen
import com.bluedeck.ui.screens.DriverProfilesScreen
import com.bluedeck.ui.screens.EVChargingScreen
import com.bluedeck.ui.screens.LocationScreen
import com.bluedeck.ui.screens.ObdDiagnosticsScreen
import com.bluedeck.ui.screens.LoginScreen
import com.bluedeck.ui.screens.RemoteStartScreen
import com.bluedeck.ui.screens.ClimatePresetsScreen
import com.bluedeck.ui.screens.SettingsScreen
import com.bluedeck.ui.screens.StatusScreen
import com.bluedeck.ui.screens.SurroundViewScreen
import com.bluedeck.ui.screens.ValetModeScreen
import com.bluedeck.ui.components.ServicePinPromptDialog
import com.bluedeck.ui.theme.BlueDeckTheme
import com.bluedeck.ui.theme.ThemeMode
import com.bluedeck.viewmodel.AuthViewModel
import com.bluedeck.viewmodel.SettingsViewModel
import com.bluedeck.viewmodel.VehicleViewModel
import dagger.hilt.android.AndroidEntryPoint

private const val BIOMETRIC_REAUTH_GRACE_PERIOD_MS = 5 * 60 * 1000L
private const val BIOMETRIC_DAILY_GRACE_PERIOD_MS = 24 * 60 * 60 * 1000L

private fun biometricPromptWindowMs(mode: String): Long = when (mode) {
    "DAILY" -> BIOMETRIC_DAILY_GRACE_PERIOD_MS
    "APP_OPEN" -> BIOMETRIC_REAUTH_GRACE_PERIOD_MS
    else -> Long.MAX_VALUE
}

private fun biometricPromptsOnAppOpen(mode: String): Boolean = mode == "APP_OPEN" || mode == "DAILY"

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    /** A screen a launcher shortcut asked for. Opened once the app is unlocked and the graph exists. */
    private val pendingRoute = mutableStateOf<String?>(null)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_ROUTE)?.let { pendingRoute.value = it }
    }

    override fun onPause() {
        com.bluedeck.ui.car3d.Car3DHost.setActive(false)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        com.bluedeck.ui.car3d.Car3DHost.setActive(true)
        // Android only lets the walk-away monitor start while the app is on screen. If the process first came up
        // in the background (an update, a widget) that start was refused, so start it again here.
        lifecycleScope.launch {
            val prefs = com.bluedeck.data.repository.PreferencesManager(applicationContext)
            if (prefs.walkAwayLockEnabled.first() && !prefs.walkAwayBluetoothAddress.first().isNullOrBlank()) {
                com.bluedeck.automation.WalkAwayBluetoothMonitorService.start(applicationContext)
            }
        }
    }

    override fun onDestroy() {
        // The shared 3D WebView sits in this activity's window: take it out so the destroyed activity isn't kept alive.
        com.bluedeck.ui.car3d.Car3DHost.onActivityDestroyed(this, isFinishing)
        super.onDestroy()
    }

    private val notificationPermission = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { }

    /** Asks once, the first time the signed-in app is open, so alerts and lock results can be delivered. */
    private fun askForNotificationsOnce() {
        if (!com.bluedeck.automation.NotificationAccess.canAsk(this)) return
        val prefs = getSharedPreferences("bluedeck_prompts", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notifications", false)) return
        prefs.edit().putBoolean("asked_notifications", true).apply()
        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        intent?.getStringExtra(EXTRA_ROUTE)?.let { pendingRoute.value = it }
        enableEdgeToEdge()

        setContent {
            val authViewModel: AuthViewModel = hiltViewModel()
            val vehicleViewModel: VehicleViewModel = hiltViewModel()
            val settingsViewModel: SettingsViewModel = hiltViewModel()

            val isLoggedIn by authViewModel.isLoggedIn.collectAsStateWithLifecycle()
            val loginUiState by authViewModel.loginUiState.collectAsStateWithLifecycle()
            val otpPending by authViewModel.otpPending.collectAsStateWithLifecycle()
            val passwordRequired by authViewModel.passwordRequired.collectAsStateWithLifecycle()
            val biometricSessionRecoveryAvailable by authViewModel.biometricSessionRecoveryAvailable.collectAsStateWithLifecycle()
            val servicePinPrompt by vehicleViewModel.servicePinPrompt.collectAsStateWithLifecycle()
            val themeModeKey by settingsViewModel.themeMode.collectAsStateWithLifecycle()
            val useDynamicColor by settingsViewModel.useDynamicColor.collectAsStateWithLifecycle()
            val themeMode = ThemeMode.fromKey(themeModeKey)
            val biometricEnabled by settingsViewModel.biometricEnabled.collectAsStateWithLifecycle()
            val biometricUnlockMode by settingsViewModel.biometricUnlockMode.collectAsStateWithLifecycle()
            val persistedLastBiometricUnlockAt by settingsViewModel.lastBiometricUnlockAt.collectAsStateWithLifecycle()
            val shouldPromptOnAppOpen = biometricEnabled && biometricPromptsOnAppOpen(biometricUnlockMode)
            val biometricWindowMs = biometricPromptWindowMs(biometricUnlockMode)
            val biometricGateReady = !biometricEnabled || persistedLastBiometricUnlockAt >= 0L
            val persistedBiometricSessionActive = shouldPromptOnAppOpen && persistedLastBiometricUnlockAt > 0L &&
                System.currentTimeMillis() - persistedLastBiometricUnlockAt <= biometricWindowMs

            var biometricUnlocked by rememberSaveable { mutableStateOf(false) }
            var biometricReauthInProgress by rememberSaveable { mutableStateOf(false) }
            var lastBiometricUnlockAt by rememberSaveable { mutableStateOf(0L) }
            var backgroundedAt by rememberSaveable { mutableStateOf(0L) }
            val navController = rememberNavController()
            val shortcutRoute = pendingRoute.value
            LaunchedEffect(shortcutRoute, isLoggedIn, biometricUnlocked) {
                val unlocked = !shouldPromptOnAppOpen || biometricUnlocked || persistedBiometricSessionActive
                if (shortcutRoute != null && isLoggedIn == true && unlocked) {
                    kotlinx.coroutines.delay(500) // let the start destination appear first
                    runCatching { navController.navigate(shortcutRoute) }
                    pendingRoute.value = null
                }
            }

            LaunchedEffect(isLoggedIn, biometricUnlocked) {
                val unlocked = !shouldPromptOnAppOpen || biometricUnlocked || persistedBiometricSessionActive
                if (isLoggedIn == true && unlocked) askForNotificationsOnce()
            }

            splashScreen.setKeepOnScreenCondition {
                isLoggedIn == null || (isLoggedIn == true && shouldPromptOnAppOpen && !biometricGateReady)
            }

            LaunchedEffect(biometricEnabled, biometricUnlockMode, persistedLastBiometricUnlockAt) {
                if (!shouldPromptOnAppOpen) {
                    biometricUnlocked = false
                    lastBiometricUnlockAt = 0L
                    return@LaunchedEffect
                }

                if (persistedBiometricSessionActive) {
                    biometricUnlocked = true
                    lastBiometricUnlockAt = persistedLastBiometricUnlockAt
                }
            }

            // One observer for the activity's whole life. Re-registering it when a value changes would replay ON_START
            // and refresh again, so it reads the latest values through these instead.
            val isLoggedInNow by androidx.compose.runtime.rememberUpdatedState(isLoggedIn)
            val shouldPromptOnAppOpenNow by androidx.compose.runtime.rememberUpdatedState(shouldPromptOnAppOpen)
            val persistedBiometricSessionActiveNow by androidx.compose.runtime.rememberUpdatedState(persistedBiometricSessionActive)
            val biometricWindowMsNow by androidx.compose.runtime.rememberUpdatedState(biometricWindowMs)
            val biometricEnabledNow by androidx.compose.runtime.rememberUpdatedState(biometricEnabled)
            DisposableEffect(Unit) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_STOP -> {
                            backgroundedAt = System.currentTimeMillis()
                        }

                        Lifecycle.Event.ON_START -> {
                            val now = System.currentTimeMillis()
                            val timeAway = if (backgroundedAt > 0L) now - backgroundedAt else 0L
                            val unlockAge = if (lastBiometricUnlockAt > 0L) now - lastBiometricUnlockAt else 0L

                            if (
                                biometricEnabledNow &&
                                biometricUnlocked &&
                                backgroundedAt > 0L &&
                                shouldPromptOnAppOpenNow &&
                                timeAway > biometricWindowMsNow &&
                                unlockAge > biometricWindowMsNow
                            ) {
                                biometricUnlocked = false
                            }

                            val appUnlockedForRefresh = !shouldPromptOnAppOpenNow || biometricUnlocked || persistedBiometricSessionActiveNow
                            if (isLoggedInNow == true && appUnlockedForRefresh) {
                                vehicleViewModel.refreshSessionSnapshotOnAppOpen()
                            }
                        }

                        else -> Unit
                    }
                }

                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }

            LaunchedEffect(
                isLoggedIn,
                biometricEnabled,
                biometricUnlockMode,
                biometricUnlocked,
                biometricSessionRecoveryAvailable,
                biometricReauthInProgress,
                loginUiState.isLoading,
                biometricGateReady,
                persistedLastBiometricUnlockAt
            ) {
                fun navigateRoot(route: String) {
                    if (navController.currentBackStackEntry?.destination?.route == route) return
                    navController.navigate(route) {
                        popUpTo(0) { inclusive = true }
                    }
                }

                when (isLoggedIn) {
                    true -> {
                        biometricReauthInProgress = false
                        if (shouldPromptOnAppOpen && !biometricGateReady) {
                            return@LaunchedEffect
                        }

                        if (shouldPromptOnAppOpen && !biometricUnlocked && !persistedBiometricSessionActive) {
                            navigateRoot("biometric_unlock")
                        } else {
                            navigateRoot("dashboard")
                        }
                    }

                    false -> {
                        if ((biometricSessionRecoveryAvailable || biometricReauthInProgress) && !otpPending) {
                            navigateRoot("biometric_unlock")
                        } else {
                            biometricUnlocked = false
                            biometricReauthInProgress = false
                            navigateRoot("login")
                            if (otpPending) {
                                authViewModel.resumePendingOtp()
                            }
                        }
                    }

                    null -> Unit
                }
            }

            BlueDeckTheme(themeMode = themeMode, useDynamicColor = useDynamicColor) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // Offer a newer release once the owner is past sign-in and any unlock prompt.
                    if (isLoggedIn == true && (!shouldPromptOnAppOpen || biometricUnlocked || persistedBiometricSessionActive)) {
                        com.bluedeck.ui.screens.AppUpdatePrompt()
                    }
                    if (isLoggedIn != null) {
                        androidx.compose.runtime.CompositionLocalProvider(LocalCarNav provides navController) {
                        NavHost(
                            navController = navController,
                            startDestination = when {
                                otpPending && passwordRequired -> "login"
                                isLoggedIn == true && shouldPromptOnAppOpen && !biometricUnlocked && !persistedBiometricSessionActive -> "biometric_unlock"
                                isLoggedIn == true -> "dashboard"
                                biometricSessionRecoveryAvailable && !otpPending -> "biometric_unlock"
                                else -> "login"
                            }
                        ) {
                            carComposable("login") {
                                LoginScreen(
                                    authViewModel = authViewModel,
                                    onLoginSuccess = {}
                                )
                            }

                            carComposable("biometric_unlock") {
                                BackHandler(enabled = true) {}
                                BiometricUnlockScreen(
                                    isReauthenticating = isLoggedIn == false,
                                    isLoading = loginUiState.isLoading,
                                    errorMessage = loginUiState.error,
                                    onUnlocked = {
                                        val now = System.currentTimeMillis()
                                        if (isLoggedIn == true) {
                                            biometricUnlocked = true
                                            lastBiometricUnlockAt = now
                                            settingsViewModel.setLastBiometricUnlockAt(now)
                                        } else {
                                            biometricUnlocked = true
                                            lastBiometricUnlockAt = now
                                            settingsViewModel.setLastBiometricUnlockAt(now)
                                            biometricReauthInProgress = true
                                            authViewModel.loginWithSavedCredentials()
                                        }
                                    },
                                    onUsePassword = {
                                        biometricUnlocked = false
                                        lastBiometricUnlockAt = 0L
                                        settingsViewModel.setLastBiometricUnlockAt(0L)
                                        biometricReauthInProgress = false
                                        authViewModel.requirePasswordLogin()
                                    }
                                )
                            }

                            carComposable("dashboard") {
                                // One Home call site for every width, so folding or unfolding keeps its state.
                                // Unfolded (or any wide window): Climate sits beside it.
                                val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
                                androidx.compose.foundation.layout.Row(androidx.compose.ui.Modifier.fillMaxSize()) {
                                    androidx.compose.foundation.layout.Box(
                                        androidx.compose.ui.Modifier.weight(if (wide) 0.42f else 1f).fillMaxHeight()
                                    ) {
                                        HomeV2Screen(
                                            vehicleViewModel = vehicleViewModel,
                                            onNavigateToControls = { navController.navigate("controls") },
                                            onNavigateToClimate = { navController.navigate("climate_v2") },
                                            onNavigateToStatus = { navController.navigate("status") },
                                            onNavigateToSettings = { navController.navigate("settings") },
                                            onNavigateToEVCharging = { navController.navigate("ev_charging") },
                                            onNavigateToLocation = { navController.navigate("location") },
                                            onNavigateToValetMode = { navController.navigate("valet_mode") },
                                            onNavigateToDriverProfiles = { navController.navigate("driver_profiles") },
                                            onNavigateToSurroundView = { navController.navigate("surround_view") },
                                            onNavigateToDigitalKey = { navController.navigate("digital_key") },
                                            onNavigateToObd = { navController.navigate("obd_diagnostics") },
                                            onNavigateToRecentCommands = { navController.navigate("recent_commands") },
                                            onNavigateToRemoteStart = { navController.navigate("remote_start") },
                                            twoPane = wide
                                        )
                                    }
                                    if (wide) {
                                        androidx.compose.material3.VerticalDivider()
                                        androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(0.58f).fillMaxHeight()) {
                                            ClimateV2Screen(
                                                vehicleViewModel = vehicleViewModel,
                                                onBack = {},
                                                onNavigateToSeatPresets = { navController.navigate("climate_presets") },
                                                embedded = true
                                            )
                                        }
                                    }
                                }
                            }

                            carComposable("recent_commands") {
                                RecentCommandsScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("climate_v2") {
                                ClimateV2Screen(
                                    vehicleViewModel = vehicleViewModel,
                                    onBack = { navController.popBackStack() },
                                    onNavigateToSeatPresets = { navController.navigate("climate_presets") }
                                )
                            }

                            carComposable("controls") {
                                ControlsScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("status") {
                                StatusScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("settings") {
                                SettingsScreen(
                                    onNavigateBack = { navController.popBackStack() },
                                    onLogout = { authViewModel.logout() },
                                    onNavigateToObd = { navController.navigate("obd_diagnostics") }
                                )
                            }

                            carComposable("remote_start") {
                                RemoteStartScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("ev_charging") {
                                EVChargingScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("location") {
                                LocationScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("valet_mode") {
                                ValetModeScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("driver_profiles") {
                                DriverProfilesScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("surround_view") {
                                SurroundViewScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("climate_presets") {
                                ClimatePresetsScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("digital_key") {
                                DigitalKeyScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            carComposable("obd_diagnostics") {
                                ObdDiagnosticsScreen(
                                    vehicleViewModel = vehicleViewModel,
                                    onNavigateBack = { navController.popBackStack() }
                                )
                            }

                            insightsGraph(navController, vehicleViewModel)
                        }
                        }

                        servicePinPrompt?.let { prompt ->
                            ServicePinPromptDialog(
                                prompt = prompt,
                                onDismiss = { vehicleViewModel.dismissServicePinPrompt() },
                                onConfirm = { pin, savePin ->
                                    vehicleViewModel.submitServicePinPrompt(pin, savePin)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Intent extra naming a screen to open, used by launcher shortcuts. */
const val EXTRA_ROUTE = "com.bluedeck.extra.ROUTE"
