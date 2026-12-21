package com.bluedeck.data.insights

import java.util.Random

/** Believable sample data for demo mode, so every insight screen shows something without a car. Never stored. */
object InsightsDemo {
    const val VIN = "DEMO-INSIGHTS"
    private const val DAY = 24 * 3_600_000L
    private const val DEMO_NOW_ANCHOR = 0L

    fun trips(now: Long = System.currentTimeMillis()): List<TripEntity> {
        val r = Random(11)
        val out = ArrayList<TripEntity>()
        var odo = 8_400.0
        for (d in 44 downTo 0) {
            val day = now - d * DAY
            val perDay = if (d % 7 == 0 || d % 7 == 6) r.nextInt(2) + 1 else 2
            for (i in 0 until perDay) {
                val dist = if (i == 0) 8 + r.nextDouble() * 14 else 6 + r.nextDouble() * 10
                val mins = dist / (22 + r.nextDouble() * 20) * 60
                val perMi = 270 + r.nextDouble() * 90
                val drive = dist * perMi
                val clim = 120 + r.nextDouble() * 500
                val acc = 40 + r.nextDouble() * 60
                val care = if (r.nextInt(5) == 0) 100 + r.nextDouble() * 200 else 0.0
                val regen = dist * (40 + r.nextDouble() * 40)
                odo += dist
                val start = day - (if (i == 0) 17 else 8) * 3_600_000L + r.nextInt(40) * 60_000L
                out += TripEntity(
                    vin = VIN, startMs = start, distanceMi = dist, driveSeconds = (mins * 60).toInt(),
                    durationSeconds = (mins * 60 * 1.1).toInt(), avgSpeedMph = dist / (mins / 60), maxSpeedMph = 55 + r.nextDouble() * 20,
                    totalWh = drive + clim + acc + care - regen, drivetrainWh = drive, climateWh = clim, accessoriesWh = acc,
                    batteryCareWh = care, regenWh = regen, odometer = odo
                )
            }
        }
        return out.sortedByDescending { it.startMs }
    }

    fun charges(now: Long = System.currentTimeMillis()): List<ChargeSessionEntity> {
        val r = Random(5)
        val out = ArrayList<ChargeSessionEntity>()
        var odo = 8_400
        for (d in 56 downTo 1 step 2) {
            val start = now - d * DAY + 22L * 3_600_000 % DAY
            val s = 30 + r.nextInt(25); val e = 80
            val kwh = (e - s) / 100.0 * 84
            val hours = kwh / 9.6
            odo += 60 + r.nextInt(30)
            out += ChargeSessionEntity(
                vin = VIN, startMs = start, endMs = start + (hours * 3_600_000).toLong(), startSoc = s, endSoc = e, kwh = kwh,
                peakKw = 10.2, avgKw = 9.6, kind = "AC", isHome = true,
                priceUsd = kwh * 0.14, odometer = odo
            )
            if (d % 14 == 0) {
                val s2 = 12 + r.nextInt(10); val e2 = 80
                val k2 = (e2 - s2) / 100.0 * 84
                out += ChargeSessionEntity(
                    vin = VIN, startMs = start + 9 * 3_600_000L, endMs = start + 9 * 3_600_000L + 24 * 60_000L, startSoc = s2, endSoc = e2, kwh = k2,
                    peakKw = 218.0, avgKw = 142.0, kind = "DC", isHome = false, priceUsd = k2 * 0.48, priceIsManual = true, odometer = odo
                )
            }
        }
        return out.sortedByDescending { it.startMs }
    }

    fun parked(now: Long = System.currentTimeMillis()): List<ParkedSampleEntity> {
        val r = Random(3)
        val out = ArrayList<ParkedSampleEntity>()
        var hv = 82.0
        var twelve = 91.0
        var t = now - 10 * DAY
        while (t < now) {
            val hour = ((t / 3_600_000L) % 24).toInt()
            val driving = hour in 7..8 || hour in 17..18
            val charging = hour in 23..23 || hour in 0..4
            if (driving) hv -= 1.3 else if (charging) hv = minOf(80.0, hv + 4.0) else hv -= 0.04 + r.nextDouble() * 0.04
            twelve = (twelve - 0.02 + (if (driving) 0.25 else 0.0) + r.nextDouble() * 0.05).coerceIn(70.0, 96.0)
            out += ParkedSampleEntity(
                vin = VIN, ts = t, hvSoc = hv.toInt(), twelveVSoc = twelve.toInt(), rangeMi = hv / 100 * 275 * (0.98 + r.nextDouble() * 0.03),
                charging = charging && hv < 80, ignitionOn = driving
            )
            t += 3 * 3_600_000L
        }
        // A year of slow history for the projected range trend.
        val old = ArrayList<ParkedSampleEntity>()
        var d = 360
        while (d > 10) {
            val soc = 60 + r.nextInt(30)
            val full = 282.0 - (360 - d) * 0.0065 - r.nextDouble() * 2
            old += ParkedSampleEntity(vin = VIN, ts = now - d * DAY, hvSoc = soc, twelveVSoc = 90, rangeMi = full * soc / 100.0)
            d -= 6
        }
        return old + out
    }

    fun soh(now: Long = System.currentTimeMillis()): List<SohPointLite> =
        (0..12).map { i -> SohPointLite(now - (12 - i) * 30 * DAY, 100.0 - i * 0.26 - (if (i % 3 == 0) 0.1 else 0.0)) }

    data class SohPointLite(val ts: Long, val soh: Double)

    fun events(now: Long = System.currentTimeMillis()): List<PlaceEventEntity> = listOf(
        PlaceEventEntity(ts = now - 2 * 3_600_000L, type = "arrived", placeName = "Home", lat = 33.7490, lon = -84.3880),
        PlaceEventEntity(ts = now - 9 * 3_600_000L, type = "arrived", placeName = "Work", lat = 33.7600, lon = -84.3900),
        PlaceEventEntity(ts = now - 9 * 3_600_000L - 25 * 60_000L, type = "left", placeName = "Home", lat = 33.7495, lon = -84.3885),
        PlaceEventEntity(ts = now - 27 * 3_600_000L, type = "left", placeName = "Work", lat = 33.7595, lon = -84.3895)
    )
}
