package com.rehansyed.batterysync.shared

/**
 * Which earbuds parts a widget may draw: only those being reported right now. A part with no level
 * (null, -1, never seen), or whose parts reading is older than the stale window, is not drawn at all:
 * no dash, no placeholder, no greyed cell. The app's own pages keep "not seen · 6 h" ([BudsText]).
 */
object WidgetParts {
    /** When the current per-part values were read: the collector stamp, else the part's own sighting, else the newest reading. */
    fun readAtMs(s: BatteryState, part: BudPart): Long =
        s.partsAtMs ?: BudsText.seenMs(s, part) ?: DisplayRules.readingMs(s)

    /** The current level of [part], or null when it is not being reported (no level, or stale beyond [DisplayRules.STALE_AFTER_MS]). */
    fun level(s: BatteryState, part: BudPart, nowMs: Long): Int? {
        val level = BudsText.level(s, part) ?: return null
        return level.takeIf { nowMs - readAtMs(s, part) <= DisplayRules.STALE_AFTER_MS }
    }
}
