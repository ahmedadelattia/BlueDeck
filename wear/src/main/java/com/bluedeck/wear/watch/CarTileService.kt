package com.bluedeck.wear.watch

import androidx.concurrent.futures.CallbackToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Tile: charge, range, lock state, plus Lock and Climate buttons that send the request to the phone. */
class CarTileService : TileService() {
    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> {
        // A tap arrives as a request carrying the id of the clickable that was pressed.
        when (requestParams.currentState.lastClickableId) {
            "lock" -> send(Paths.CMD_LOCK)
            "climate" -> send(if (Store.read(this).climate) Paths.CMD_CLIMATE_OFF else Paths.CMD_CLIMATE_ON)
        }
        val s = Store.read(this)
        val layout = LayoutElementBuilders.Column.Builder()
            .setWidth(expand())
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .addContent(text(if (s.hasData) "${s.soc}%" else "--", 34f))
            .addContent(text(listOfNotNull(if (s.rangeMi >= 0) "${s.rangeMi} mi" else null, if (s.locked) "Locked" else "Unlocked").joinToString("  "), 14f))
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(8f)).build())
            .addContent(
                LayoutElementBuilders.Row.Builder()
                    .addContent(button("Lock", "lock"))
                    .addContent(LayoutElementBuilders.Spacer.Builder().setWidth(dp(8f)).build())
                    .addContent(button(if (s.climate) "Climate off" else "Climate", "climate"))
                    .build()
            ).build()
        val tile = TileBuilders.Tile.Builder()
            .setResourcesVersion("1")
            .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout))
            .setFreshnessIntervalMillis(0)
            .build()
        return done(tile)
    }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        done(ResourceBuilders.Resources.Builder().setVersion("1").build())

    private fun send(path: String) { CoroutineScope(Dispatchers.IO).launch { Store.send(applicationContext, path) } }

    private fun text(t: String, size: Float) = LayoutElementBuilders.Text.Builder()
        .setText(t)
        .setFontStyle(LayoutElementBuilders.FontStyle.Builder().setSize(androidx.wear.protolayout.DimensionBuilders.sp(size)).setColor(argb(0xFFF2F3F5.toInt())).build())
        .build()

    private fun button(label: String, id: String): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Box.Builder()
            .setWidth(dp(64f)).setHeight(dp(48f))
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .setModifiers(
                ModifiersBuilders.Modifiers.Builder()
                    .setBackground(ModifiersBuilders.Background.Builder().setColor(argb(0xFF1F2023.toInt())).setCorner(ModifiersBuilders.Corner.Builder().setRadius(dp(24f)).build()).build())
                    .setClickable(ModifiersBuilders.Clickable.Builder().setId(id).setOnClick(ActionBuilders.LoadAction.Builder().build()).build())
                    .build()
            )
            .addContent(text(label, 12f))
            .build()

    private fun <T> done(value: T): ListenableFuture<T> = CallbackToFutureAdapter.getFuture { it.set(value); "done" }
}
