package com.bluedeck.auto

import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.bluedeck.data.obd.db.ObdSampleDao
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.VehicleRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Android Auto app for BlueDeck: Car, Charging, Trips and Health tabs (a grid of the same four pages on hosts
 * older than car API 6). Status comes from the cached read, so opening it never wakes the car; the Refresh
 * action asks the car and counts as one request. Lock, unlock and climate start/stop are available on the Car
 * tab, each behind a confirmation screen. Charge, seat and other controls stay on the phone.
 */
@AndroidEntryPoint(CarAppService::class)
class BlueDeckCarAppService : Hilt_BlueDeckCarAppService() {
    @Inject lateinit var vehicleRepository: VehicleRepository
    @Inject lateinit var preferencesManager: PreferencesManager
    @Inject lateinit var obdSamples: ObdSampleDao

    override fun createHostValidator(): HostValidator {
        // Debug builds accept any host so the Desktop Head Unit works. A release only talks to Google's
        // Android Auto and Android Automotive hosts (the allowlist ships with the car-app library).
        if (com.bluedeck.BuildConfig.DEBUG) return HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        return HostValidator.Builder(applicationContext)
            .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
            .build()
    }

    override fun onCreateSession(): Session {
        return object : Session() {
            override fun onCreateScreen(intent: android.content.Intent): Screen {
                val model = AutoModel(carContext, vehicleRepository, preferencesManager, obdSamples)
                lifecycle.addObserver(object : DefaultLifecycleObserver {
                    override fun onDestroy(owner: LifecycleOwner) = model.destroy()
                })
                model.load(force = false)
                return BlueDeckAutoScreen(carContext, model)
            }
        }
    }
}
