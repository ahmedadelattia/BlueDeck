package com.bluedeck.ui.navigation

import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import com.bluedeck.ui.car3d.carComposable
import com.bluedeck.ui.screens.*
import com.bluedeck.viewmodel.VehicleViewModel

/** Routes for the insight screens (trips, charging, parked battery, battery health, places, departure, export). */
fun NavGraphBuilder.insightsGraph(nav: NavController, vehicleViewModel: VehicleViewModel) {
    val back = { nav.popBackStack(); Unit }
    carComposable("insights") { InsightsHubScreen(onBack = back, onOpen = { nav.navigate(it) }) }
    carComposable("trips") { TripsScreen(vehicleViewModel, back) }
    carComposable("departure") { DepartureScreen(back) }
    carComposable("export") { ExportScreen(back) }
    carComposable("parked") { ParkedBatteryScreen(back) }
    carComposable("battery_health") { BatteryHealthScreen(back) }
    carComposable("places") { PlacesScreen(vehicleViewModel, back) }
    carComposable("charge_history") { ChargeHistoryScreen(back, onNavigateToPlaces = { nav.navigate("places") }) }
}
