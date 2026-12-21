package com.bluedeck.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bluedeck.data.insights.*
import com.bluedeck.data.obd.db.ObdSampleDao
import com.bluedeck.data.repository.PreferencesManager
import com.bluedeck.data.repository.VehicleRepository
import com.bluedeck.data.models.Vehicle
import com.bluedeck.data.models.VehicleStatusData
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Feeds the trips, charging, parked battery, battery health and places screens. Demo mode swaps in sample data. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class InsightsViewModel @Inject constructor(
    @ApplicationContext private val app: Context,
    private val preferences: PreferencesManager,
    private val repository: VehicleRepository,
    private val obdSamples: ObdSampleDao
) : ViewModel() {
    private val db = InsightsDb.get(app)

    val demo: StateFlow<Boolean> = preferences.demoMode.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val distanceUnit: StateFlow<String> = preferences.distanceUnit.stateIn(viewModelScope, SharingStarted.Eagerly, "MI")
    private val vin: Flow<String> = preferences.selectedVin.map { it.orEmpty() }

    private val source = combine(demo, vin) { d, v -> d to v }

    val trips: StateFlow<List<TripEntity>> = source.flatMapLatest { (d, v) ->
        if (d) flowOf(InsightsDemo.trips()) else db.trips().observe(v)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val charges: StateFlow<List<ChargeSessionEntity>> = source.flatMapLatest { (d, v) ->
        if (d) flowOf(InsightsDemo.charges()) else db.charges().observe(v)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val parked: StateFlow<List<ParkedSampleEntity>> = source.flatMapLatest { (d, v) ->
        if (d) flowOf(InsightsDemo.parked()) else db.parked().observeSince(v, System.currentTimeMillis() - 400L * 24 * 3_600_000)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val placeEvents: StateFlow<List<PlaceEventEntity>> = demo.flatMapLatest { d ->
        if (d) flowOf(InsightsDemo.events()) else db.places().observeEvents()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _soh = MutableStateFlow<List<Pair<Long, Double>>>(emptyList())
    /** OBD state-of-health readings over time (oldest first). Empty until the OBD logger has recorded some. */
    val soh: StateFlow<List<Pair<Long, Double>>> = _soh.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init { loadSoh() }

    fun loadSoh() {
        viewModelScope.launch {
            _soh.value = if (preferences.isDemoMode()) InsightsDemo.soh().map { it.ts to it.soh }
            else runCatching { obdSamples.sohSeries().map { it.ts to it.soh } }.getOrDefault(emptyList())
        }
    }

    fun clearMessage() { _message.value = null }

    /** Fetches the trip log now. Counts as one request. */
    fun syncTrips(vehicle: Vehicle?, status: VehicleStatusData?) {
        if (vehicle == null || _syncing.value) return
        viewModelScope.launch {
            _syncing.value = true
            val added = TripSync.sync(app, repository, vehicle, status?.totalMileage ?: 0)
            _message.value = if (added > 0) "$added new trip${if (added == 1) "" else "s"}" else "No new trips from Hyundai"
            _syncing.value = false
        }
    }

    fun setChargePrice(id: Long, price: Double?) = viewModelScope.launch { db.charges().setPrice(id, price, price != null) }
    fun deleteCharge(id: Long) = viewModelScope.launch { db.charges().delete(id) }

    /** Re-prices sessions that have no manual price, after the owner changes a rate. */
    fun repriceAutomatic() {
        viewModelScope.launch {
            val v = preferences.selectedVin.first().orEmpty()
            db.charges().all(v).filter { !it.priceIsManual }.forEach { s ->
                val p = when {
                    s.isHome && InsightsPrefs.homeRate(app) > 0 -> ChargeLogger.homeCost(app, s.startMs, s.endMs, s.kwh)
                    !s.isHome && InsightsPrefs.publicRate(app) > 0 -> s.kwh * InsightsPrefs.publicRate(app)
                    else -> null
                }
                db.charges().setPrice(s.id, p, false)
            }
        }
    }

    fun purgePlaces() = viewModelScope.launch { Places.purgeHistory(app); _message.value = "Location history deleted" }
}
