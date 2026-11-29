package com.rehansyed.batterysync.shared

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A tip with the user's own numbers in its text. */
data class Tip(val key: String, val title: String, val text: String)

/** A tip that was shown earlier. */
data class TipRecord(val key: String, val timeMs: Long)

/** The numbers tips are built from. */
data class TipStats(
    /** Nights in the last 30 days spent at 100 % above [Tips.HOT_C]. */
    val hotFullNights: Int,
    /** Days (of the last [daysConsidered]) on which the phone was charged to 100 %. */
    val fullChargeDays: Int,
    /** Days of history considered for [fullChargeDays], at most 14. */
    val daysConsidered: Int,
)

/** Rare tips, each backed by the user's own numbers. At most one every 7 days. */
object Tips {
    const val MIN_GAP_MS = 7 * 24 * 3_600_000L
    const val REPEAT_GAP_MS = 28 * 24 * 3_600_000L
    const val HOT_C = 35f
    const val KEY_HOT = "hot_full_nights"
    const val KEY_FULL = "full_charges"
    const val TITLE_HOT = "Hot nights at 100%"
    const val TITLE_FULL = "Charging to 100% often"

    /** Tip key for a stored alert title, or null if it is not a tip title. */
    fun keyForTitle(title: String): String? = when (title) {
        TITLE_HOT -> KEY_HOT
        TITLE_FULL -> KEY_FULL
        else -> null
    }

    /**
     * Nights in the 30 days before [nowMs] on which the phone sat at 100 % above [HOT_C] for at
     * least 30 minutes between 22:00 and 06:00 (night = the date it started on).
     */
    fun hotFullNights(points: List<ReadingPoint>, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Int {
        val since = nowMs - 30 * 24 * 3_600_000L
        val byNight = HashMap<LocalDate, MutableList<Long>>()
        for (p in points) {
            if (p.timestampMs < since || p.level < 100 || (p.temperatureC ?: 0f) <= HOT_C) continue
            val t = Instant.ofEpochMilli(p.timestampMs).atZone(zone)
            val night = when {
                t.hour >= 22 -> t.toLocalDate()
                t.hour < 6 -> t.toLocalDate().minusDays(1)
                else -> continue
            }
            byNight.getOrPut(night) { mutableListOf() }.add(p.timestampMs)
        }
        return byNight.values.count { it.max() - it.min() >= 30 * 60_000L }
    }

    /** Distinct days in the 14 before [nowMs] on which a charge ended at 100 %. */
    fun fullChargeDays(endsMs: List<Long>, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Int =
        endsMs.filter { it >= nowMs - 14 * 24 * 3_600_000L }.map { UsualTimes.localDate(it, zone) }.toSet().size

    /** Cycles saved per charge by stopping at 80 % instead of 100 %. */
    val savedPerCharge: Double get() = WearModel.wear(80, 100)

    /**
     * The tip to show now, or null. Nothing within 7 days of the last tip; a tip is not repeated
     * within 28 days; when two apply, the one not shown last wins.
     */
    fun next(stats: TipStats, nowMs: Long, history: List<TipRecord>): Tip? {
        val last = history.maxByOrNull { it.timeMs }
        if (last != null && nowMs - last.timeMs < MIN_GAP_MS) return null
        val candidates = buildList {
            if (stats.hotFullNights >= 3) add(
                Tip(
                    KEY_HOT, TITLE_HOT,
                    "${stats.hotFullNights} nights in the last 30 days were spent at 100% while above ${HOT_C.toInt()} °C. " +
                        "A full, warm battery wears fastest. Charge in a cooler spot or stop at 80%.",
                ),
            )
            if (stats.daysConsidered >= 7 && stats.fullChargeDays * 2 >= stats.daysConsidered) {
                val saved = Math.round(stats.fullChargeDays * savedPerCharge).toInt().coerceAtLeast(1)
                add(
                    Tip(
                        KEY_FULL, TITLE_FULL,
                        "Charged to 100% on ${stats.fullChargeDays} of the last ${stats.daysConsidered} days. " +
                            "Stopping at 80% would save about $saved ${if (saved == 1) "cycle" else "cycles"} of wear.",
                    ),
                )
            }
        }.filter { c -> history.none { it.key == c.key && nowMs - it.timeMs < REPEAT_GAP_MS } }
        return candidates.firstOrNull { it.key != last?.key } ?: candidates.firstOrNull()
    }
}
