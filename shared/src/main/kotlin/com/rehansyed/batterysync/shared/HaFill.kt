package com.rehansyed.batterysync.shared

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Home Assistant as a SECONDARY source for a device battery-sync already has (the phone, the watch, a Bluetooth device, a Mac;
 * see [HaLinks]): the device's own source wins, Home Assistant only fills what the device did not report.
 *
 *  - Live value: [fill] takes Home Assistant's level only when the device's own newest reading is older than Home Assistant's by more
 *    than [GAP_MS] (the same per-value "freshest wins" rule as [MacMerge], with a longer tolerance, since Home Assistant is polled).
 *  - History: [gapRows] keeps a Home Assistant point only where the device has no reading of its own within [GAP_MS] either side, so
 *    the chart is continuous without two lines; [visible] and [filledSpans] apply the same rule to what is already stored, so a
 *    point stored before the device's own history arrived (a watch backlog) never doubles the line.
 *  - Freshness wording: [text] tells "checked" (the last good read of Home Assistant) from "changed" (Home Assistant's reading time).
 */
object HaFill {
    /** A device's own reading this close to a Home Assistant one makes the Home Assistant one redundant. */
    const val GAP_MS = 15 * 60_000L

    /** The value-source label Home Assistant uses on a device's [BatteryState.valueSources]. */
    const val SOURCE = MacMerge.SRC_HOME_ASSISTANT

    /**
     * [existing] with Home Assistant's level and charging state, or null while the device's own reading wins (it is not older than
     * Home Assistant's by more than [GAP_MS]). A level Home Assistant supplied earlier counts as Home Assistant's, not the device's, so a
     * newer Home Assistant reading replaces it. [checkedAtMs] is when Home Assistant was read; [haAtMs] is Home Assistant's own reading time.
     */
    fun fill(existing: BatteryState, level: Int, charge: ChargeState, haAtMs: Long, checkedAtMs: Long): BatteryState? {
        val fromHa = existing.valueSources?.get("level") == SOURCE
        if (!fromHa && haAtMs - DisplayRules.ownReadingMs(existing) <= GAP_MS) return null
        return existing.copy(
            level = level.coerceIn(0, 100),
            chargeState = if (charge == ChargeState.UNKNOWN) existing.chargeState else charge,
            haCheckedAtMs = checkedAtMs,
            readingAtMs = maxOf(existing.readingAtMs ?: 0L, haAtMs),
            valueSources = existing.valueSources.orEmpty() + ("level" to SOURCE),
        )
    }

    /** [rows] without the points the device has its own reading near ([ownTimes], any order). Oldest first. */
    fun gapRows(rows: List<HomeAssistant.Row>, ownTimes: Collection<Long>): List<HomeAssistant.Row> {
        if (ownTimes.isEmpty()) return rows.sortedBy { it.atMs }
        val own = ownTimes.sorted()
        return rows.filter { !near(own, it.atMs) }.sortedBy { it.atMs }
    }

    private fun near(sorted: List<Long>, atMs: Long): Boolean {
        var i = sorted.binarySearch(atMs)
        if (i >= 0) return true
        i = -i - 1
        return (i < sorted.size && sorted[i] - atMs <= GAP_MS) || (i > 0 && atMs - sorted[i - 1] <= GAP_MS)
    }

    /**
     * What a chart draws from [items] (oldest first): every device-own item, and a Home Assistant item only when no device-own
     * item is within [GAP_MS]. Items are any reading row; [atMs] and [isHa] read them.
     */
    fun <T> visible(items: List<T>, atMs: (T) -> Long, isHa: (T) -> Boolean): List<T> {
        val own = items.filterNot(isHa).map(atMs).sorted()
        return items.filter { !isHa(it) || !near(own, atMs(it)) }
    }

    /**
     * The stretches of the chart that Home Assistant filled: from the item before a run of visible Home Assistant items to the item
     * after it (the line leading into and out of the filled stretch), for the chart's dashed styling.
     */
    fun <T> filledSpans(visibleItems: List<T>, atMs: (T) -> Long, isHa: (T) -> Boolean): List<Span> {
        val out = mutableListOf<Span>()
        var i = 0
        while (i < visibleItems.size) {
            if (!isHa(visibleItems[i])) { i++; continue }
            var j = i
            while (j + 1 < visibleItems.size && isHa(visibleItems[j + 1])) j++
            val from = atMs(visibleItems[(i - 1).coerceAtLeast(0)])
            val to = atMs(visibleItems[(j + 1).coerceAtMost(visibleItems.size - 1)])
            out += Span(from, to)
            i = j + 1
        }
        return out
    }

    // ---- Freshness wording -----------------------------------------------------------------------------------

    /** A reading older than its sync by more than this reads as "unchanged since" instead of "updated". */
    const val UNCHANGED_AFTER_MS = 10 * 60_000L

    /** The last good sync older than this is stale (greyed, "Last checked"): the same window as [DisplayRules.STALE_AFTER_MS]. */
    const val STALE_AFTER_MS = DisplayRules.STALE_AFTER_MS

    private val dayClock = DateTimeFormatter.ofPattern("EEE HH:mm", Locale.ENGLISH)
    private val clockFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    /** "14:20" today, "Mon 14:20" on another day. */
    fun clock(atMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val t = Instant.ofEpochMilli(atMs).atZone(zone)
        val sameDay = t.toLocalDate() == Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return t.format(if (sameDay) clockFmt else dayClock)
    }

    /**
     * The age text of a Home Assistant value, never the word "stale": "Updated 4 min ago" while Home Assistant's reading is recent or
     * there is no sync time, "Checked 6 min ago · unchanged since 14:20" when the sync was recent but Home Assistant's reading is old
     * (the sensor did not change, or Home Assistant is older than 2024.3 and does not report repeats), "Last checked 40 min ago ·
     * unchanged since 14:20" when the sync itself is old. [readingAtMs] is Home Assistant's reading time, [checkedAtMs] the last good sync.
     */
    fun text(readingAtMs: Long, checkedAtMs: Long?, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val readingAge = (nowMs - readingAtMs).coerceAtLeast(0)
        if (checkedAtMs == null || checkedAtMs - readingAtMs <= UNCHANGED_AFTER_MS) {
            return if (readingAge < 60_000) "Updated just now" else "Updated ${BudsRow.ago(readingAge)}"
        }
        val checkedAge = (nowMs - checkedAtMs).coerceAtLeast(0)
        val head = if (checkedAge > STALE_AFTER_MS) "Last checked" else "Checked"
        return "$head ${BudsRow.ago(checkedAge)} · unchanged since ${clock(readingAtMs, nowMs, zone)}"
    }
}
