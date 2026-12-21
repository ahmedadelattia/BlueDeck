package com.bluedeck.data.obd

import com.bluedeck.data.obd.db.ObdCellSnapshotEntity
import com.bluedeck.data.obd.db.ObdSampleEntity
import com.bluedeck.data.obd.db.ObdSessionEntity
import com.bluedeck.data.insights.ChargeSessionEntity
import com.bluedeck.data.insights.ParkedSampleEntity
import com.bluedeck.data.insights.TripEntity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ObdCsvExporter @Inject constructor() {

    fun buildSessionCsv(
        session: ObdSessionEntity,
        samples: List<ObdSampleEntity>
    ): String {
        val header = listOf(
            "timestamp",
            "aux_voltage_v", "aux_12v_state", "traction_soc", "traction_soh", "is_charging",
            "battery_temp_min_c", "battery_temp_max_c", "battery_temp_avg_c",
            "battery_heater_state", "battery_fan_mode",
            "cell_voltage_min_v", "cell_voltage_max_v", "cell_voltage_avg_v", "cell_voltage_deviation_v",
            "front_motor_rpm", "rear_motor_rpm",
            "brake_light_on", "headlight_on"
        ).joinToString(",")
        val rows = samples.map { sample ->
            listOf(
                sample.timestamp.toString(),
                sample.auxVoltageV?.toString().orEmpty(),
                sample.aux12vState.orEmpty(),
                sample.tractionSoc?.toString().orEmpty(),
                sample.tractionSoh?.toString().orEmpty(),
                sample.isCharging?.toString().orEmpty(),
                sample.batteryTempMinC?.toString().orEmpty(),
                sample.batteryTempMaxC?.toString().orEmpty(),
                sample.batteryTempAvgC?.toString().orEmpty(),
                sample.batteryHeaterState.orEmpty(),
                sample.batteryFanMode?.toString().orEmpty(),
                sample.cellVoltageMinV?.toString().orEmpty(),
                sample.cellVoltageMaxV?.toString().orEmpty(),
                sample.cellVoltageAvgV?.toString().orEmpty(),
                sample.cellVoltageDeviationV?.toString().orEmpty(),
                sample.frontMotorRpm?.toString().orEmpty(),
                sample.rearMotorRpm?.toString().orEmpty(),
                sample.brakeLightOn?.toString().orEmpty(),
                sample.headlightOn?.toString().orEmpty()
            ).joinToString(",")
        }
        return (listOf(header) + rows).joinToString("\n")
    }

    fun buildCellsCsv(snapshots: List<ObdCellSnapshotEntity>): String {
        val header = "timestamp,cell_index,voltage_v"
        val rows = mutableListOf<String>()
        snapshots.forEach { snapshot ->
            val array = JSONArray(snapshot.cellVoltagesJson)
            for (i in 0 until array.length()) {
                rows += "${snapshot.timestamp},$i,${array.getDouble(i)}"
            }
        }
        return (listOf(header) + rows).joinToString("\n")
    }

    // ── Trips, charging and 12V history (same file conventions as the OBD exports) ─────────────────

    private fun csv(header: List<String>, rows: List<List<Any?>>): String =
        (listOf(header.joinToString(",")) + rows.map { r -> r.joinToString(",") { it?.toString().orEmpty() } }).joinToString("\n")

    fun buildTripsCsv(trips: List<TripEntity>): String = csv(
        listOf("start_utc_ms", "distance_mi", "drive_seconds", "duration_seconds", "avg_speed_mph", "max_speed_mph", "total_wh", "drivetrain_wh", "climate_wh", "accessories_wh", "battery_care_wh", "regen_wh", "odometer"),
        trips.map { listOf(it.startMs, it.distanceMi, it.driveSeconds, it.durationSeconds, it.avgSpeedMph, it.maxSpeedMph, it.totalWh, it.drivetrainWh, it.climateWh, it.accessoriesWh, it.batteryCareWh, it.regenWh, it.odometer) }
    )

    /** Charge sessions leave out coordinates: the export is for spreadsheets, not for location history. */
    fun buildChargesCsv(sessions: List<ChargeSessionEntity>): String = csv(
        listOf("start_utc_ms", "end_utc_ms", "start_soc", "end_soc", "kwh", "peak_kw", "avg_kw", "kind", "home", "price_usd", "price_manual", "odometer"),
        sessions.map { listOf(it.startMs, it.endMs, it.startSoc, it.endSoc, it.kwh, it.peakKw, it.avgKw, it.kind, it.isHome, it.priceUsd, it.priceIsManual, it.odometer) }
    )

    fun buildParkedCsv(samples: List<ParkedSampleEntity>): String = csv(
        listOf("utc_ms", "hv_soc", "twelve_v_soc", "range_mi", "odometer", "charging", "ignition_on"),
        samples.map { listOf(it.ts, it.hvSoc, it.twelveVSoc, it.rangeMi, it.odometer, it.charging, it.ignitionOn) }
    )

    fun buildJson(trips: List<TripEntity>, sessions: List<ChargeSessionEntity>, samples: List<ParkedSampleEntity>): String {
        fun o(vararg p: Pair<String, Any?>) = JSONObject().apply { p.forEach { (k, v) -> if (v != null) put(k, v) } }
        return JSONObject()
            .put("trips", JSONArray(trips.map { o("start_utc_ms" to it.startMs, "distance_mi" to it.distanceMi, "duration_seconds" to it.durationSeconds, "total_wh" to it.totalWh,
                "drivetrain_wh" to it.drivetrainWh, "climate_wh" to it.climateWh, "accessories_wh" to it.accessoriesWh, "battery_care_wh" to it.batteryCareWh, "regen_wh" to it.regenWh, "odometer" to it.odometer) }))
            .put("charges", JSONArray(sessions.map { o("start_utc_ms" to it.startMs, "end_utc_ms" to it.endMs, "start_soc" to it.startSoc, "end_soc" to it.endSoc, "kwh" to it.kwh,
                "peak_kw" to it.peakKw, "kind" to it.kind, "home" to it.isHome, "price_usd" to it.priceUsd) }))
            .put("parked", JSONArray(samples.map { o("utc_ms" to it.ts, "hv_soc" to it.hvSoc, "twelve_v_soc" to it.twelveVSoc, "range_mi" to it.rangeMi) }))
            .toString(2)
    }

    fun sessionFileName(session: ObdSessionEntity): String {
        val date = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(session.startedAt))
        val vin = session.vin?.takeLast(6) ?: "vehicle"
        return "bluedeck-obd-$vin-$date.csv"
    }

    fun cellsFileName(session: ObdSessionEntity): String =
        sessionFileName(session).replace(".csv", "-cells.csv")

    fun writeToCache(cacheDir: File, fileName: String, content: String): File {
        val file = File(cacheDir, fileName)
        file.writeText(content)
        return file
    }
}
