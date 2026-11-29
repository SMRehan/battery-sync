package com.rehansyed.batterysync.wear.tile

import androidx.wear.protolayout.DimensionBuilders
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material3.CircularProgressIndicatorDefaults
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

/**
 * "Batteries" tile: phone, watch, then the two lowest accessories as rings with the state icon
 * inside and the level and type beside them (HANDOVER §8, DESIGN.md "Tile").
 */
class BatteriesTileService : TileService() {
    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        futureOf("batteries-tile") {
            val snap = TileSnapshot.read(this)
            val cells = snap.cells()
            val layout = materialScope(this, requestParams.deviceConfiguration, allowDynamicTheme = false, defaultColorScheme = TileColors.scheme) {
                primaryLayout(
                    titleSlot = {
                        LayoutElementBuilders.Column.Builder()
                            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                            .addContent(text(LayoutString("Batteries"), typography = Typography.TITLE_SMALL, maxLines = 1))
                            .apply {
                                snap.subline()?.let {
                                    addContent(
                                        text(
                                            LayoutString(it),
                                            typography = if (snap.phoneAway) Typography.BODY_EXTRA_SMALL else Typography.LABEL_SMALL,
                                            color = colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        ),
                                    )
                                }
                            }
                            .build()
                    },
                    mainSlot = {
                        val rows = cells.chunked(2)
                        LayoutElementBuilders.Column.Builder()
                            .setWidth(DimensionBuilders.expand())
                            .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
                            .apply {
                                rows.forEachIndexed { i, pair ->
                                    if (i > 0) addContent(LayoutElementBuilders.Spacer.Builder().setHeight(DimensionBuilders.dp(6f)).build())
                                    addContent(
                                        LayoutElementBuilders.Row.Builder()
                                            .setWidth(DimensionBuilders.expand())
                                            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
                                            .apply {
                                                (0 until 2).forEach { j ->
                                                    addContent(pair.getOrNull(j)?.let { deviceCell(it) } ?: emptyCell())
                                                }
                                            }
                                            .build(),
                                    )
                                }
                            }
                            .build()
                    },
                    bottomSlot = {
                        textEdgeButton(onClick = openAppClickable(this@BatteriesTileService)) {
                            text(LayoutString("Open"))
                        }
                    },
                )
            }
            val icons = cells.map { it.iconRes to it.color }
            TileBuilders.Tile.Builder()
                .setResourcesVersion(TileIcons.version(icons))
                .setFreshnessIntervalMillis(60_000)
                .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(layout))
                .build()
        }

    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        futureOf("batteries-resources") { TileIcons.resources(this, requestParams.version) }

    private fun androidx.wear.protolayout.material3.MaterialScope.deviceCell(cell: TileCell): LayoutElementBuilders.LayoutElement {
        val ring = LayoutElementBuilders.Box.Builder()
            .setWidth(DimensionBuilders.dp(RING_DP))
            .setHeight(DimensionBuilders.dp(RING_DP))
            .addContent(
                circularProgressIndicator(
                    staticProgress = cell.level / 100f,
                    colors = ProgressIndicatorColors(TileColors.of(cell.color), TileColors.track, TileColors.track),
                    strokeWidth = CircularProgressIndicatorDefaults.SMALL_STROKE_WIDTH,
                    size = DimensionBuilders.dp(RING_DP),
                ),
            )
            .addContent(TileIcons.image(cell.iconRes, cell.color, ICON_DP))
            .build()
        val labels = LayoutElementBuilders.Column.Builder()
            .setWidth(DimensionBuilders.expand())
            .addContent(text(LayoutString("${cell.level}%"), typography = Typography.LABEL_MEDIUM, maxLines = 1))
            .addContent(
                text(
                    LayoutString(cell.label),
                    typography = Typography.LABEL_SMALL,
                    color = colorScheme.onSurfaceVariant,
                    maxLines = 1,
                ),
            )
            .build()
        return LayoutElementBuilders.Row.Builder()
            .setWidth(DimensionBuilders.expand())
            .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
            .addContent(ring)
            .addContent(LayoutElementBuilders.Spacer.Builder().setWidth(DimensionBuilders.dp(4f)).build())
            .addContent(labels)
            .build()
    }

    private fun emptyCell(): LayoutElementBuilders.LayoutElement =
        LayoutElementBuilders.Spacer.Builder().setWidth(DimensionBuilders.expand()).build()

    private companion object {
        /** 72 px at 2 px per dp. */
        const val RING_DP = 36f
        const val ICON_DP = 16f
    }
}
