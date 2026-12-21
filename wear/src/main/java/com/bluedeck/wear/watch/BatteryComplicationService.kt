package com.bluedeck.wear.watch

import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService

/** Battery percentage as a ring or short text, from the last status the phone pushed. */
class BatteryComplicationService : SuspendingComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? = build(type, 78)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val s = Store.read(applicationContext)
        return build(request.complicationType, if (s.hasData) s.soc else null)
    }

    private fun build(type: ComplicationType, soc: Int?): ComplicationData? {
        val text = PlainComplicationText.Builder(soc?.let { "$it%" } ?: "--").build()
        val desc = PlainComplicationText.Builder("Car battery").build()
        return when (type) {
            ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder((soc ?: 0).toFloat(), 0f, 100f, desc).setText(text).build()
            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(text, desc).build()
            else -> null
        }
    }
}
