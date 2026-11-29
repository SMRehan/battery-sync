package com.rehansyed.batterysync.shared

import kotlin.math.roundToInt

/** One batch of the watch's backlog: every point is newer than [afterMs], the cursor the watch built it from. */
data class BacklogBatch(val afterMs: Long, val points: List<ReadingPoint>)

/**
 * The watch's offline backlog, shared by the watch (which keeps and sends it) and the phone (which stores and acknowledges it).
 *
 * The watch records its own reading every time it would report, whether or not the phone is reachable, in a list kept
 * oldest first ([append]). Records are `timestampMs|level|charging|screen|temperature` text joined by `;`: charging is 0 or 1,
 * screen is 1 on, 0 off or 2 unknown, temperature is tenths of a degree Celsius (empty when unknown). The first four fields are
 * the format the watch has always written (see [WatchAppsLogic.encodePoints]); [decode] reads four or five fields, so old
 * records still load, and ignores any extra field a later version adds.
 *
 * Sync is stop-and-wait. The watch holds a cursor `ack` (what the phone last acknowledged). [nextBatch] gives the oldest
 * [MAX_BATCH] points newer than `ack`, tagged with `afterMs = ack`. The phone stores the points under their original times
 * ([fresh] drops the ones it already has, so a replay stores nothing twice), then answers with its own cursor ([newCursor]):
 *
 * - the batch starts at or before the phone's cursor (`afterMs <= cursor`): there is no gap, so the cursor moves to the newest
 *   valid timestamp of the batch (never backwards);
 * - the batch starts after the phone's cursor (`afterMs > cursor`, e.g. a later batch overtook an earlier one, or the phone lost
 *   its data): the points are stored, but the cursor stays, and the watch, which takes the phone's cursor as it is, resends
 *   from there. A point is therefore never dropped from the watch before the phone holds everything up to it.
 *
 * The watch keeps every point newer than `ack` for [KEEP_MS] (and at most [MAX_POINTS], oldest dropped first) and keeps
 * acknowledged points only for its own local history window [ACKED_KEEP_MS] ([prune]).
 */
object WatchBacklog {
    /** The most readings in one batch. */
    const val MAX_BATCH = 500

    /** Unacknowledged readings are kept this long (30 days). */
    const val KEEP_MS = 30 * 24 * 3_600_000L

    /** Acknowledged readings are kept for the watch's own screens and per-app estimate only this long. */
    const val ACKED_KEEP_MS = WatchAppsLogic.HISTORY_MS

    /** Size limit: the newest this many readings are kept (about 150 KB of text), oldest dropped first. */
    const val MAX_POINTS = 5000

    /** A reading identical to the last one within this time is not stored again (as in [WatchAppsLogic.appendPoint]). */
    const val MIN_POINT_GAP_MS = WatchAppsLogic.MIN_POINT_GAP_MS

    /**
     * A routine (not forced) sync sends only when the oldest unacknowledged reading is this old: the live 15-minute report
     * covers anything newer, so a connected watch does not exchange a batch and an ack on every report.
     */
    const val SEND_AFTER_MS = 40 * 60_000L

    /** The phone ignores readings stamped further than this into its future. */
    const val MAX_FUTURE_MS = 24 * 3_600_000L

    // Records ---------------------------------------------------------------------------------------

    fun encode(points: List<ReadingPoint>): String = points.joinToString(";") { p ->
        val screen = when (p.screenOn) { true -> 1; false -> 0; null -> 2 }
        val temp = p.temperatureC?.let { (it * 10f).roundToInt().toString() }.orEmpty()
        "${p.timestampMs}|${p.level}|${if (p.charging) 1 else 0}|$screen|$temp"
    }

    /** Parses [encode] output or the old four-field records; malformed records are skipped; the result is oldest first with one point per timestamp. */
    fun decode(text: String?): List<ReadingPoint> {
        if (text.isNullOrBlank()) return emptyList()
        return text.split(';').mapNotNull(::decodeRecord).sortedBy { it.timestampMs }.distinctBy { it.timestampMs }
    }

    private fun decodeRecord(row: String): ReadingPoint? {
        val f = row.trim().split('|')
        if (f.size < 4) return null
        val ts = f[0].toLongOrNull() ?: return null
        val level = f[1].toIntOrNull() ?: return null
        val charging = f[2].toIntOrNull() ?: return null
        val screen = f[3].toIntOrNull() ?: return null
        val temp = f.getOrNull(4)?.toIntOrNull()?.let { it / 10f }
        return ReadingPoint(ts, level, charging == 1, when (screen) { 1 -> true; 0 -> false; else -> null }, temp)
    }

    // Watch side ------------------------------------------------------------------------------------

    /**
     * Adds [p] to [points] (oldest first) unless it is older than the last one or repeats it (same level, charge state and
     * screen) within [MIN_POINT_GAP_MS]; then [prune]s with [p]'s time as now.
     */
    fun append(points: List<ReadingPoint>, p: ReadingPoint, ackMs: Long): List<ReadingPoint> {
        val last = points.lastOrNull()
        val skip = last != null && (p.timestampMs < last.timestampMs ||
            (p.timestampMs - last.timestampMs < MIN_POINT_GAP_MS && last.level == p.level && last.charging == p.charging && last.screenOn == p.screenOn))
        return prune(if (skip) points else points + p, ackMs, p.timestampMs)
    }

    /**
     * Drops unacknowledged readings older than [KEEP_MS], acknowledged ones (time <= [ackMs]) older than [ACKED_KEEP_MS],
     * and then the oldest beyond [MAX_POINTS].
     */
    fun prune(points: List<ReadingPoint>, ackMs: Long, nowMs: Long): List<ReadingPoint> =
        points.filter { if (it.timestampMs <= ackMs) it.timestampMs >= nowMs - ACKED_KEEP_MS else it.timestampMs >= nowMs - KEEP_MS }
            .takeLast(MAX_POINTS)

    /** The readings the phone has not acknowledged. */
    fun pending(points: List<ReadingPoint>, ackMs: Long): List<ReadingPoint> = points.filter { it.timestampMs > ackMs }

    /** The next batch: the oldest [max] readings newer than [ackMs]; null when there are none. */
    fun nextBatch(points: List<ReadingPoint>, ackMs: Long, max: Int = MAX_BATCH): BacklogBatch? =
        pending(points, ackMs).take(max).takeIf { it.isNotEmpty() }?.let { BacklogBatch(ackMs, it) }

    /** Whether to send now: something is pending and either [force] (reconnect, app start, an ack that moved) or the oldest pending is [SEND_AFTER_MS] old. */
    fun shouldSend(points: List<ReadingPoint>, ackMs: Long, nowMs: Long, force: Boolean): Boolean {
        val oldest = pending(points, ackMs).firstOrNull() ?: return false
        return force || nowMs - oldest.timestampMs >= SEND_AFTER_MS
    }

    // Phone side ------------------------------------------------------------------------------------

    /** What the phone accepts of a received batch: valid readings only, oldest first, one per timestamp, at most [MAX_BATCH]. */
    fun valid(batch: List<ReadingPoint>, nowMs: Long): List<ReadingPoint> =
        batch.filter { it.timestampMs > 0 && it.timestampMs <= nowMs + MAX_FUTURE_MS && it.level in 0..100 }
            .sortedBy { it.timestampMs }.distinctBy { it.timestampMs }.take(MAX_BATCH)

    /** The readings of [batch] to insert: [valid] ones whose timestamp is not in [existingMs] (the phone's stored watch rows), so replays store nothing twice. */
    fun fresh(batch: List<ReadingPoint>, existingMs: Set<Long>, nowMs: Long): List<ReadingPoint> =
        valid(batch, nowMs).filter { it.timestampMs !in existingMs }

    /** The phone's cursor after a batch built from [afterMs]: see the class comment. Never lower than [cursorMs]. */
    fun newCursor(cursorMs: Long, afterMs: Long, batch: List<ReadingPoint>, nowMs: Long): Long {
        val newest = valid(batch, nowMs).lastOrNull()?.timestampMs ?: return cursorMs
        return if (afterMs <= cursorMs) maxOf(cursorMs, newest) else cursorMs
    }

    /** The charge state name stored for a backlog reading: the point only knows charging or not, and a charging reading at 100 % is [ChargeState.FULL]. */
    fun chargeStateName(p: ReadingPoint): String = when {
        !p.charging -> ChargeState.DISCHARGING.name
        p.level >= 100 -> ChargeState.FULL.name
        else -> ChargeState.CHARGING.name
    }
}
