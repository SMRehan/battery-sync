package com.rehansyed.batterysync.shared

import kotlin.math.abs

/** A stored reading as the drain and tip logic sees it. */
data class ReadingPoint(
    val timestampMs: Long,
    val level: Int,
    val charging: Boolean,
    val screenOn: Boolean?,
    val temperatureC: Float? = null,
)

/** Discharge rate over one stretch with the screen in one state. */
data class DrainSample(val screenOn: Boolean, val ratePctPerHour: Double, val dropPoints: Int, val endMs: Long)

/** Median and median absolute deviation of %/h for one screen state. */
data class DrainStat(val median: Double, val mad: Double, val samples: Int)

/** The user's normal drain per screen state. A null stat has fewer than [DrainRates.MIN_SAMPLES] samples. */
data class DrainBaseline(val screenOn: DrainStat?, val screenOff: DrainStat?) {
    fun stat(on: Boolean): DrainStat? = if (on) screenOn else screenOff
}

/** A drain rate that is above what is normal for the user. */
data class HighDrain(
    val ratePctPerHour: Double,
    val thresholdPctPerHour: Double,
    val usualPctPerHour: Double?,
    val screenOn: Boolean,
    val learned: Boolean,
) {
    val text: String
        get() = "%.0f%% an hour with the screen %s".format(ratePctPerHour, if (screenOn) "on" else "off") +
            (if (usualPctPerHour != null) ", usually %.0f%%".format(usualPctPerHour) else "")
}

/**
 * Drain baseline per screen state, learned from the phone's own discharge readings, and the
 * high-drain check: alert when the current rate over at least 20 minutes exceeds
 * median + 3 × MAD, or a fixed 12 %/h until there are 8 samples for that state.
 */
object DrainRates {
    const val MIN_WINDOW_MS = 20 * 60_000L
    const val LONG_WINDOW_MS = 90 * 60_000L
    const val MAX_GAP_MS = 30 * 60_000L
    const val MIN_SAMPLES = 8
    const val FIXED_PCT_PER_HOUR = 12.0

    /** Battery levels move in whole points, so thresholds never sit closer than this to the median. */
    const val MIN_MARGIN_PCT_PER_HOUR = 3.0

    /** An alert needs at least this many points lost in the window. */
    const val MIN_DROP_POINTS = 3

    private fun median(values: List<Double>): Double {
        val s = values.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }

    private fun sample(first: ReadingPoint, last: ReadingPoint): DrainSample {
        val hours = (last.timestampMs - first.timestampMs) / 3_600_000.0
        val drop = (first.level - last.level).coerceAtLeast(0)
        return DrainSample(first.screenOn == true, drop / hours, drop, last.timestampMs)
    }

    /**
     * Cuts [points] into discharging stretches with one screen state and returns one sample per
     * stretch of at least 20 minutes that lost 2 points, or lasted 90 minutes.
     */
    fun samples(points: List<ReadingPoint>): List<DrainSample> {
        val out = mutableListOf<DrainSample>()
        var start: ReadingPoint? = null
        var prev: ReadingPoint? = null
        for (p in points.sortedBy { it.timestampMs }) {
            val usable = !p.charging && p.screenOn != null
            val s = start
            val q = prev
            val continues = usable && s != null && q != null &&
                p.screenOn == s.screenOn && p.timestampMs - q.timestampMs <= MAX_GAP_MS && p.level <= q.level
            if (!continues) {
                start = if (usable) p else null
                prev = start
                continue
            }
            prev = p
            val span = p.timestampMs - s!!.timestampMs
            if (span >= MIN_WINDOW_MS && (s.level - p.level >= 2 || span >= LONG_WINDOW_MS)) {
                out += sample(s, p)
                start = p
            }
        }
        return out
    }

    /** The drain over the stretch of discharge ending at the newest point, or null if it is under 20 minutes or stale. */
    fun currentRate(points: List<ReadingPoint>, nowMs: Long): DrainSample? {
        val sorted = points.filter { it.timestampMs <= nowMs }.sortedBy { it.timestampMs }
        val last = sorted.lastOrNull() ?: return null
        if (last.charging || last.screenOn == null || nowMs - last.timestampMs > MAX_GAP_MS / 3) return null
        var first = last
        for (p in sorted.dropLast(1).asReversed()) {
            if (p.charging || p.screenOn != last.screenOn || first.timestampMs - p.timestampMs > MAX_GAP_MS || p.level < first.level) break
            if (last.timestampMs - p.timestampMs > LONG_WINDOW_MS) break
            first = p
        }
        if (last.timestampMs - first.timestampMs < MIN_WINDOW_MS) return null
        return sample(first, last)
    }

    fun baseline(samples: List<DrainSample>): DrainBaseline {
        fun stat(on: Boolean): DrainStat? {
            val rates = samples.filter { it.screenOn == on }.map { it.ratePctPerHour }
            if (rates.size < MIN_SAMPLES) return null
            val med = median(rates)
            return DrainStat(med, median(rates.map { abs(it - med) }), rates.size)
        }
        return DrainBaseline(stat(true), stat(false))
    }

    /** Rate above which [screenOn] drain counts as high, and whether it was learned. */
    fun threshold(baseline: DrainBaseline, screenOn: Boolean): Pair<Double, Boolean> {
        val s = baseline.stat(screenOn) ?: return FIXED_PCT_PER_HOUR to false
        return maxOf(s.median + 3 * s.mad, s.median + MIN_MARGIN_PCT_PER_HOUR) to true
    }

    /** A [HighDrain] when [current] is above the threshold for its screen state, else null. */
    fun evaluate(current: DrainSample?, baseline: DrainBaseline): HighDrain? {
        if (current == null || current.dropPoints < MIN_DROP_POINTS) return null
        val (threshold, learned) = threshold(baseline, current.screenOn)
        if (current.ratePctPerHour <= threshold) return null
        return HighDrain(current.ratePctPerHour, threshold, baseline.stat(current.screenOn)?.median, current.screenOn, learned)
    }
}
