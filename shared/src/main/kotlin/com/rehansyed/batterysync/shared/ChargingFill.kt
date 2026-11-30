package com.rehansyed.batterysync.shared

/**
 * The charging fill (design/HANDOVER.md §3, "Charging fill"): while the level is rising the fill
 * draws 45° stripes of two deeper tones of its own family. Pure rules and tile geometry shared by
 * the app, widgets, notification and watch.
 */
object ChargingFill {
    /** Tile edge, and the period of the stripes, in dp. */
    const val TILE_DP = 12

    /** Each band (fill tone, then stripe tone) is this wide, in dp. */
    const val BAND_DP = 6

    /** Optional drift in the app, in dp per second (none with reduced motion). */
    const val DRIFT_DP_PER_SEC = 1

    /** Stripes show only while the level is rising: charging, below 100 %, and a live reading ([ChargeDisplay]). */
    fun shows(charging: Boolean, level: Int, live: Boolean = true): Boolean =
        ChargeDisplay.stripes(ChargeDisplay.of(level, charging, live))

    /** The same rule for a state ([DisplayRules.displayCharging] already requires a live reading). */
    fun shows(state: BatteryState, nowMs: Long): Boolean =
        ChargeDisplay.stripes(ChargeDisplay.of(state, nowMs))

    /**
     * Whether the tile pixel at ([x], [y]) takes the stripe tone (true) or the fill tone (false),
     * for a tile [tilePx] pixels wide. The bands run along x - y, so they lean at 45°, and the
     * pattern repeats seamlessly every [tilePx].
     */
    fun isStripe(x: Int, y: Int, tilePx: Int): Boolean {
        require(tilePx > 0 && tilePx % 2 == 0) { "tile must be an even number of pixels" }
        return Math.floorMod(x - y, tilePx) >= tilePx / 2
    }

    /** Pixels in one tile at [density] (px per dp). */
    fun tilePx(density: Float): Int = (TILE_DP * density).toInt().coerceAtLeast(2).let { if (it % 2 == 0) it else it + 1 }

    /** How far the stripes have drifted after [elapsedMs] of visible time, in dp within one tile. */
    fun driftDp(elapsedMs: Long): Float =
        ((elapsedMs.coerceAtLeast(0) * DRIFT_DP_PER_SEC / 1000f) % TILE_DP)
}
