package com.rehansyed.batterysync.wear.tile

import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material3.MaterialScope
import androidx.wear.protolayout.material3.ProgressIndicatorColors
import androidx.wear.protolayout.material3.Typography
import androidx.wear.protolayout.material3.circularProgressIndicator
import androidx.wear.protolayout.material3.materialScope
import androidx.wear.protolayout.material3.primaryLayout
import androidx.wear.protolayout.material3.text
import androidx.wear.protolayout.material3.textEdgeButton
import androidx.wear.protolayout.types.LayoutString
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.rehansyed.batterysync.shared.DisplayRules

/**
 * "Phone" tile: one large ring (open at the bottom), the level, the next prediction and the
 * watch's level. At the largest font size the sub-lines and the icon drop.
 */
class PhoneTileService : TileService() {
    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        futureOf("phone-tile") {
            val snap = TileSnapshot.read(this)
            val phone = snap.phone
            val cell = snap.cells().first()
            val largeFont = requestParams.deviceConfiguration.fontScale >= LARGE_FONT_SCALE
            val now = snap.now

            // Lines under the ring: the prediction (or why there is none), then the watch.
            val line1: String?
            val line2: String?
            when {
                phone == null -> {
                    line1 = if (snap.phoneAway) "Phone not connected" else "Waiting for the phone"
                    line2 = null
                }
                DisplayRules.isStale(phone, now) -> {
                    line1 = "Phone not connected"
                    line2 = "Last update ${TileSnapshot.clock(phone.timestampMs)}"
                }
                else -> {
                    line1 = phone.nextPrediction
                    line2 = snap.watch?.let { "watch ${it.level}%" }
                }
            }

            val layout = materialScope(this, requestParams.deviceConfiguration, allowDynamicTheme = false, defaultColorScheme = TileColors.scheme) {
                primaryLayout(
                    titleSlot = { text(LayoutString(phone?.name ?: "Phone"), typography = Typography.TITLE_SMALL, maxLines = 1) },
                    mainSlot = {
                        val ring = LayoutElementBuilders.Box.Builder()
                            .setWidth(DimensionBuilders.dp(RING_DP))
                            .setHeight(DimensionBuilders.dp(RING_DP))
                            .addContent(
                                circularProgressIndicator(
                                    staticProgress = cell.level / 100f,
                                    startAngleDegrees = START_ANGLE,
                                    endAngleDegrees = END_ANGLE,
                                    strokeWidth = 5f,
                                    colors = ProgressIndicatorColors(TileColors.of(cell.color), TileColors.track, TileColors.track),
                                    size = DimensionBuilders.dp(RING_DP),
                                ),
                            )
                            .addContent(ringCentre(cell, largeFont))
                            .build()
                        LayoutElementBuilders.Column.Builder()
                            .setWidth(DimensionBuilders.expand())
                            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                            .addContent(ring)
                            .apply {
                                line1?.let {
                                    addContent(text(LayoutString(it), typography = Typography.LABEL_MEDIUM, maxLines = 1))
                                }
                                if (!largeFont) line2?.let {
                                    addContent(
                                        text(LayoutString(it), typography = Typography.LABEL_SMALL, color = colorScheme.onSurfaceVariant, maxLines = 1),
                                    )
                                }
                            }
                            .build()
                    },
                    bottomSlot = {
                        textEdgeButton(onClick = openAppClickable(this@PhoneTileService)) { text(LayoutString("Open")) }
                    },
                )
            }
            val icons = if (largeFont) emptyList() else listOf(cell.iconRes to cell.color)
            TileBuilders.Tile.Builder()
                .setResourcesVersion(TileIcons.version(icons))
                .setFreshnessIntervalMillis(60_000)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout))
                .build()
        }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        futureOf("phone-resources") { TileIcons.resources(this, requestParams.version) }

    private fun MaterialScope.ringCentre(cell: TileCell, largeFont: Boolean): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Column.Builder()
            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
            .apply {
                if (!largeFont) addContent(TileIcons.image(cell.iconRes, cell.color, 14f))
                addContent(text(LayoutString("${cell.level}%"), typography = Typography.TITLE_LARGE, maxLines = 1))
            }
            .build()

    private companion object {
        /** Smaller than the board's 148 px: the M3 primaryLayout keeps room for its title and icon. */
        const val RING_DP = 54f
        const val LARGE_FONT_SCALE = 1.15f

        /** Open at the bottom: 300 degrees, from 7 o'clock round the top to 5 o'clock. */
        const val START_ANGLE = 210f
        const val END_ANGLE = 510f
    }
}
