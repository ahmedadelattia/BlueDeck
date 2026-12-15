package com.bluedeck.data.poll

/**
 * How often to read Hyundai's cached status. The car pushes to Hyundai's server on its own schedule,
 * so we poll the server (never the car) and look at the car's own report time: while reports are
 * arriving, check often; once the car has been quiet for hours, back off.
 */
object PollSchedule {
    private const val HOUR = 3_600_000L

    /** Minutes until the next cached read, given how long ago the car last reported (null = unknown). */
    fun nextDelayMinutes(newestReportAgeMs: Long?): Long = when {
        newestReportAgeMs == null -> 30
        newestReportAgeMs < 3 * HOUR -> 15
        newestReportAgeMs < 12 * HOUR -> 30
        else -> 60
    }

    /** Median gap between consecutive distinct report times, ignoring gaps over a day (car asleep, phone off). */
    fun typicalIntervalMs(reports: List<Long>): Long? {
        val gaps = reports.sorted().zipWithNext { a, b -> b - a }.filter { it in 1..(24 * HOUR) }.sorted()
        if (gaps.size < 3) return null
        return gaps[gaps.size / 2]
    }

    fun describe(reports: List<Long>): String {
        if (reports.isEmpty()) return "Collecting reports"
        val median = typicalIntervalMs(reports) ?: return "Collecting reports (${reports.size} so far)"
        val minutes = median / 60_000L
        val every = if (minutes < 90) "$minutes min" else String.format(java.util.Locale.US, "%.1f h", minutes / 60.0)
        return "About every $every (${reports.size} reports)"
    }
}
