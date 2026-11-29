package com.rehansyed.batterysync.wear.tile

import android.content.Context
import androidx.wear.tiles.TileService

/** Asks the system to re-request both tiles (called whenever new data arrives). */
object BatteryTiles {
    fun requestUpdate(c: Context) {
        runCatching {
            val updater = TileService.getUpdater(c)
            updater.requestUpdate(BatteriesTileService::class.java)
            updater.requestUpdate(PhoneTileService::class.java)
        }
    }
}
