package com.bluedeck.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import com.bluedeck.ui.car3d.carComposable
import androidx.navigation.compose.rememberNavController
import com.bluedeck.ui.components.ServicePinPromptDialog
import com.bluedeck.ui.screens.*
import com.bluedeck.viewmodel.AuthViewModel
import com.bluedeck.viewmodel.VehicleViewModel

sealed class Screen(val route: String) {
    object Login : Screen("login")
    object Dashboard : Screen("dashboard")
    object Controls : Screen("controls")
    object Status : Screen("status")
    object RecentCommands : Screen("recent_commands")
    object Settings : Screen("settings")
    object RemoteStart : Screen("remote_start")
    object EVCharging : Screen("ev_charging")
    object Location : Screen("location")
    object ValetMode : Screen("valet_mode")
    object DriverProfiles : Screen("driver_profiles")
    object SurroundView : Screen("surround_view")
    object ClimatePresets : Screen("climate_presets")
    object ClimateV2 : Screen("climate_v2")
    object DigitalKey : Screen("digital_key")
    object ObdDiagnostics : Screen("obd_diagnostics")
}

@Composable
fun BlueDeckNavHost(
    startDestination: String,
    authViewModel: AuthViewModel
) {
    val navController = rememberNavController()
    val vehicleViewModel: VehicleViewModel = hiltViewModel()
    val servicePinPrompt by vehicleViewModel.servicePinPrompt.collectAsStateWithLifecycle()

    androidx.compose.runtime.CompositionLocalProvider(com.bluedeck.ui.car3d.LocalCarNav provides navController) {
    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        carComposable(Screen.Login.route) {
            LoginScreen(
                authViewModel = authViewModel,
                onLoginSuccess = {
                    navController.navigate(Screen.Dashboard.route) {
                        popUpTo(Screen.Login.route) { inclusive = true }
                    }
                }
            )
        }

        carComposable(Screen.Dashboard.route) {
            HomeV2Screen(
                vehicleViewModel = vehicleViewModel,
                onNavigateToControls = { navController.navigate(Screen.Controls.route) },
                onNavigateToClimate = { navController.navigate(Screen.ClimateV2.route) },
                onNavigateToStatus = { navController.navigate(Screen.Status.route) },
                onNavigateToSettings = { navController.navigate(Screen.Settings.route) },
                onNavigateToEVCharging = { navController.navigate(Screen.EVCharging.route) },
                onNavigateToLocation = { navController.navigate(Screen.Location.route) },
                onNavigateToValetMode = { navController.navigate(Screen.ValetMode.route) },
                onNavigateToDriverProfiles = { navController.navigate(Screen.DriverProfiles.route) },
                onNavigateToSurroundView = { navController.navigate(Screen.SurroundView.route) },
                onNavigateToDigitalKey = { navController.navigate(Screen.DigitalKey.route) },
                onNavigateToObd = { navController.navigate(Screen.ObdDiagnostics.route) },
                onNavigateToRecentCommands = { navController.navigate(Screen.RecentCommands.route) },
                onNavigateToRemoteStart = { navController.navigate(Screen.RemoteStart.route) }
            )
        }

        carComposable(Screen.ClimateV2.route) {
            ClimateV2Screen(
                vehicleViewModel = vehicleViewModel,
                onBack = { navController.popBackStack() },
                onNavigateToSeatPresets = { navController.navigate(Screen.ClimatePresets.route) }
            )
        }

        carComposable(Screen.Controls.route) {
            ControlsScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.Status.route) {
            StatusScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.RecentCommands.route) {
            RecentCommandsScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.Settings.route) {
            SettingsScreen(
                onNavigateBack = { navController.popBackStack() },
                onNavigateToObd = { navController.navigate(Screen.ObdDiagnostics.route) },
                onLogout = {
                    authViewModel.logout()
                    navController.navigate(Screen.Login.route) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }

        carComposable(Screen.RemoteStart.route) {
            RemoteStartScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.EVCharging.route) {
            EVChargingScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.Location.route) {
            LocationScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.ValetMode.route) {
            ValetModeScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.DriverProfiles.route) {
            DriverProfilesScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.SurroundView.route) {
            SurroundViewScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.ClimatePresets.route) {
            ClimatePresetsScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.DigitalKey.route) {
            DigitalKeyScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }

        carComposable(Screen.ObdDiagnostics.route) {
            ObdDiagnosticsScreen(
                vehicleViewModel = vehicleViewModel,
                onNavigateBack = { navController.popBackStack() }
            )
        }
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
