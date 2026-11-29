package com.rehansyed.batterysync.shared

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/** One resolved prediction as scoring sees it. */
data class ResolvedPrediction(val actualAtMs: Long, val errorMin: Int)

/** How well one kind of prediction has done: "off by 14 min on average, 12 days". */
data class TrackRecord(val meanAbsErrorMin: Int, val days: Int) {
    val text: String get() = "off by $meanAbsErrorMin min on average, $days ${if (days == 1) "day" else "days"}"
}

/**
 * Turns resolved predictions into a track record. A prediction is never shown without one;
 * until resolved predictions cover [MIN_DAYS] distinct days the text is "Learning: N more days".
 */
object PredictionScoring {
    const val MIN_DAYS = 3

    /** Mean absolute error in minutes and number of distinct days (of the event), or null with no data. */
    fun trackRecord(resolved: List<ResolvedPrediction>, zone: ZoneId = ZoneId.systemDefault()): TrackRecord? {
        if (resolved.isEmpty()) return null
        val days = resolved.map { Instant.ofEpochMilli(it.actualAtMs).atZone(zone).toLocalDate() }.toSet().size
        val mean = resolved.map { abs(it.errorMin) }.average()
        return TrackRecord(Math.round(mean).toInt(), days)
    }

    /** "Learning: N more days" (singular for 1). */
    fun learning(daysNeeded: Int): String {
        val n = daysNeeded.coerceAtLeast(1)
        return "Learning: $n more ${if (n == 1) "day" else "days"}"
    }

    /** The line shown under a prediction: the track record once it spans [MIN_DAYS] days, else learning text. */
    fun text(resolved: List<ResolvedPrediction>, zone: ZoneId = ZoneId.systemDefault()): String {
        val record = trackRecord(resolved, zone)
        return if (record == null || record.days < MIN_DAYS) learning(MIN_DAYS - (record?.days ?: 0)) else record.text
    }
}
