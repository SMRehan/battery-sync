package com.rehansyed.batterysync.shared

/** A time span, e.g. "charging 18:02 to 19:05". */
data class Span(val startMs: Long, val endMs: Long) {
    val durationMs: Long get() = endMs - startMs
}

/** Totals over a window of readings, used by the History summary and the per-app estimate. */
data class DrainTotals(
    /** Battery points lost while discharging. */
    val totalPct: Double,
    /** Points lost while the screen was on, and off. */
    val screenOnPct: Double,
    val screenOffPct: Double,
    /** Time covered by discharging pairs. */
    val dischargeMs: Long,
    /** Discharging time with the screen on. */
    val screenOnDischargeMs: Long,
    /** Screen-on time whether charging or not. */
    val screenOnMs: Long,
    /** True when any reading says whether the screen was on. */
    val hasScreenData: Boolean,
)

/** A charge session as listed under the History chart. */
data class SessionRow(
    val startMs: Long,
    val endMs: Long,
    val startLevel: Int,
    val endLevel: Int,
    val mah: Double?,
    val ongoing: Boolean,
)

object DrainMath {
    /** Readings further apart than this are treated as a hole: nothing is inferred across it. */
    const val MAX_GAP_MS = 20 * 60_000L

    fun totals(samples: List<ReadingPoint>, maxGapMs: Long = MAX_GAP_MS): DrainTotals {
        var total = 0.0; var on = 0.0; var off = 0.0
        var dischargeMs = 0L; var onDischargeMs = 0L; var onMs = 0L
        val hasScreen = samples.any { it.screenOn != null }
        for ((a, b) in samples.zipWithNext()) {
            val dt = b.timestampMs - a.timestampMs
            if (dt <= 0 || dt > maxGapMs) continue
            if (a.screenOn == true) onMs += dt
            if (a.charging || b.charging) continue
            val drop = (a.level - b.level).coerceAtLeast(0).toDouble()
            total += drop
            dischargeMs += dt
            when (a.screenOn) {
                true -> { on += drop; onDischargeMs += dt }
                false -> off += drop
                null -> Unit
            }
        }
        return DrainTotals(total, on, off, dischargeMs, onDischargeMs, onMs, hasScreen)
    }

    /** Spans where [flag] holds between consecutive samples; a hole longer than [maxGapMs] ends the span. */
    fun spans(samples: List<ReadingPoint>, maxGapMs: Long = MAX_GAP_MS, flag: (ReadingPoint) -> Boolean): List<Span> {
        val out = mutableListOf<Span>()
        var start = -1L
        var last = -1L
        fun close() { if (start >= 0 && last > start) out += Span(start, last); start = -1; last = -1 }
        for ((i, s) in samples.withIndex()) {
            if (flag(s)) {
                if (start >= 0 && s.timestampMs - last > maxGapMs) close()
                if (start < 0) start = s.timestampMs
                last = s.timestampMs
                // Extend a flagged sample up to the next one so a single sample still shows.
                val next = samples.getOrNull(i + 1)
                if (next != null && next.timestampMs - s.timestampMs <= maxGapMs) last = next.timestampMs
            } else if (start >= 0) {
                close()
            }
        }
        close()
        return out
    }

    /** Keeps at most [max] samples by taking the last sample in each equal time bucket; always keeps the final sample. */
    fun downsample(samples: List<ReadingPoint>, max: Int): List<ReadingPoint> {
        if (samples.size <= max || max < 2) return samples
        val from = samples.first().timestampMs
        val width = ((samples.last().timestampMs - from) / (max - 1)).coerceAtLeast(1)
        val out = LinkedHashMap<Long, ReadingPoint>()
        for (s in samples) out[(s.timestampMs - from) / width] = s
        return out.values.toList()
    }

    /**
     * Stored sessions plus sessions found in the readings that no stored session covers (accessories and the
     * session in progress). Newest first.
     */
    fun mergeSessions(stored: List<SessionRow>, samples: List<ReadingPoint>, nowMs: Long, maxGapMs: Long = MAX_GAP_MS): List<SessionRow> {
        val derived = mutableListOf<SessionRow>()
        for (sp in spans(samples, maxGapMs) { it.charging }) {
            if (stored.any { it.startMs < sp.endMs && sp.startMs < it.endMs }) continue
            val first = samples.firstOrNull { it.timestampMs == sp.startMs } ?: continue
            val last = samples.firstOrNull { it.timestampMs == sp.endMs } ?: continue
            val ongoing = last.charging && nowMs - last.timestampMs < 10 * 60_000L
            // A plug that flickers for a few minutes without adding charge is not a session.
            if (!ongoing && sp.durationMs < 5 * 60_000L && last.level - first.level < 2) continue
            derived += SessionRow(sp.startMs, sp.endMs, first.level, last.level, null, ongoing)
        }
        return (stored + derived).sortedByDescending { it.startMs }
    }
    /** Charger reconnects closer together than this, without a real discharge in between, are one charging session. */
    const val SESSION_MERGE_GAP_MS = 5 * 60_000L

    /** The level may fall at most this far between two parts of one session (a dock wobble, not a discharge). */
    const val SESSION_MERGE_MAX_FALL = 2

    /**
     * Joins charging sessions whose gap is under [mergeGapMs] and during which the level fell by at most
     * [maxFall] points (a charger or dock that reconnects; also joins an open session to the one before it),
     * and drops finished sessions that gained under [minGainPct] points. Newest first.
     */
    fun tidySessions(
        rows: List<SessionRow>,
        mergeGapMs: Long = SESSION_MERGE_GAP_MS,
        minGainPct: Int = 1,
        maxFall: Int = SESSION_MERGE_MAX_FALL,
    ): List<SessionRow> {
        val merged = mutableListOf<SessionRow>()
        for (r in rows.sortedBy { it.startMs }) {
            val prev = merged.lastOrNull()
            if (prev != null && r.startMs - prev.endMs < mergeGapMs && prev.endLevel - r.startLevel <= maxFall) {
                merged[merged.size - 1] = SessionRow(
                    startMs = prev.startMs,
                    endMs = maxOf(prev.endMs, r.endMs),
                    startLevel = prev.startLevel,
                    endLevel = if (r.endMs >= prev.endMs) r.endLevel else prev.endLevel,
                    mah = if (prev.mah == null && r.mah == null) null else (prev.mah ?: 0.0) + (r.mah ?: 0.0),
                    ongoing = prev.ongoing || r.ongoing,
                )
            } else merged += r
        }
        return merged.filter { it.ongoing || it.endLevel - it.startLevel >= minGainPct }.sortedByDescending { it.startMs }
    }
}
