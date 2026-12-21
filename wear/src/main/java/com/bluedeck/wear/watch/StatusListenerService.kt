package com.bluedeck.wear.watch

import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import android.content.ComponentName
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService

/** Stores each status push, then asks the tile and the complication to redraw. */
class StatusListenerService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        for (e in events) {
            if (e.type == DataEvent.TYPE_CHANGED && e.dataItem.uri.path == Paths.STATUS) {
                Store.save(applicationContext, DataMapItem.fromDataItem(e.dataItem).dataMap)
                runCatching { TileService.getUpdater(applicationContext).requestUpdate(CarTileService::class.java) }
                runCatching {
                    ComplicationDataSourceUpdateRequester.create(applicationContext, ComponentName(applicationContext, BatteryComplicationService::class.java)).requestUpdateAll()
                }
            }
        }
    }
}
