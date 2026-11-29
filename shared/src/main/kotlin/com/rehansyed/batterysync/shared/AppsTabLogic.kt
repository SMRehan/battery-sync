package com.rehansyed.batterysync.shared

import java.util.Locale

/** What the Apps list shows, from the state of the numbers behind it. */
enum class AppsListState {
    /** Phone: usage access is off. */
    NO_ACCESS,

    /** Phone: fewer than an hour of readings, so no honest numbers yet. */
    NOT_ENOUGH_DATA,

    /** Watch: the watch app has no usage access (or never reported). */
    WATCH_NOT_SET_UP,

    /** Watch: it reported but has nothing to list yet. */
    WATCH_EMPTY,

    /** Rows to show. */
    DATA,
}

/** Pure text and numbers behind the Apps tab (phone) and the watch's "Top apps today". */
object AppsTabLogic {
    /** Rows shown before "Show all N apps". */
    const val FIRST_ROWS = 8

    /** Phone numbers need this much battery history. */
    const val MIN_HISTORY_MS = 3_600_000L

    /** From this font scale the app icons are hidden and rows top-align. */
    const val HIDE_ICONS_FONT_SCALE = 1.7f

    /** The one-time grant for the watch; `<watch>` is for the user's serial. */
    fun watchGrantCommand(pkg: String = "com.rehansyed.batterysync", serial: String = "<watch>") =
        "adb -s $serial shell appops set $pkg GET_USAGE_STATS allow"

    fun hideIcons(fontScale: Float): Boolean = fontScale >= HIDE_ICONS_FONT_SCALE

    /** Phone side: which view to show. [sinceMs] is where the stretch the numbers cover starts. */
    fun phoneState(accessGranted: Boolean, measured: Boolean, rowCount: Int, sinceMs: Long?, nowMs: Long): AppsListState = when {
        measured -> if (rowCount > 0) AppsListState.DATA else AppsListState.NOT_ENOUGH_DATA
        !accessGranted -> AppsListState.NO_ACCESS
        sinceMs == null || nowMs - sinceMs < MIN_HISTORY_MS || rowCount == 0 -> AppsListState.NOT_ENOUGH_DATA
        else -> AppsListState.DATA
    }

    /** The summary for a period (24 or 168 hours), or null when the watch sent none. */
    fun watchSummary(all: List<WatchAppsSummary>, periodHours: Int): WatchAppsSummary? = all.firstOrNull { it.periodHours == periodHours }

    /** Watch side: any NOT_GRANTED, or nothing received yet, means the one-time setup is still to do. */
    fun watchState(all: List<WatchAppsSummary>, periodHours: Int): AppsListState {
        val s = watchSummary(all, periodHours)
        return when {
            all.isEmpty() || s == null || all.any { it.status == WatchAppsStatus.NOT_GRANTED } -> AppsListState.WATCH_NOT_SET_UP
            s.apps.isEmpty() -> AppsListState.WATCH_EMPTY
            else -> AppsListState.DATA
        }
    }

    /** Share of everything used, whole percent: "15%" (the row says "of screen time"). */
    fun shareOfUse(pct: Double, totalPct: Double): Int =
        if (totalPct > 0) Math.round((pct / totalPct).coerceIn(0.0, 1.0) * 100).toInt() else 0

    /** "26 min on screen · 15% of screen time"; without screen time just "in the background" (no screen time to share). */
    fun rowLine(foregroundMs: Long, pct: Double, totalPct: Double): String =
        if (foregroundMs > 0) "${duration(foregroundMs)} on screen · ${shareOfUse(pct, totalPct)}% of screen time"
        else "in the background"

    /** Bar width 0..1 relative to the top app, never thinner than a sliver so every row shows a bar. */
    fun barFraction(pct: Double, topPct: Double): Float =
        if (topPct <= 0.0) 0f else (pct / topPct).coerceIn(0.0, 1.0).toFloat().coerceAtLeast(MIN_BAR)

    private const val MIN_BAR = 0.02f

    /** "26 min", "1 h 5 min". */
    fun duration(ms: Long): String {
        val min = ms / 60_000
        return when {
            min >= 60 -> "${min / 60} h ${min % 60} min"
            min < 1 -> "under 1 min"
            else -> "$min min"
        }
    }

    /** "3.7%" under 10, "23%" from 10. */
    fun pct(p: Double): String = if (p < 10) "%.1f%%".format(Locale.ENGLISH, p) else "%.0f%%".format(Locale.ENGLISH, p)

    /** One decimal, for the apps / other split: "15.1%". */
    fun pct1(p: Double): String = "%.1f%%".format(Locale.ENGLISH, p)

    /** "apps 15.1% · screen off and system 7.9%". */
    fun splitLine(appsPct: Double, otherPct: Double, splitKnown: Boolean = true) =
        if (splitKnown) "apps ${pct1(appsPct)} · screen off and system ${pct1(otherPct)}" else "Split between apps and system not available yet"

    /** "Show all 31 apps". */
    fun showAllLabel(total: Int) = "Show all $total apps"

    /** The rows to draw: the first [FIRST_ROWS], or all when [showAll]. */
    fun <T> visible(rows: List<T>, showAll: Boolean): List<T> = if (showAll) rows else rows.take(FIRST_ROWS)

    /** Whether "Show all N apps" is offered. */
    fun canShowMore(total: Int, showAll: Boolean) = !showAll && total > FIRST_ROWS
}
