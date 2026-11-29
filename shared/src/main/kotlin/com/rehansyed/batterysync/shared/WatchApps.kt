package com.rehansyed.batterysync.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

/** How the numbers in a [WatchAppsSummary] were obtained on the watch. */
@Serializable
enum class WatchAppsStatus {
    /** Usage access is not granted on the watch: no apps are listed. */
    NOT_GRANTED,

    /** Foreground time from UsageStats times the watch's own drain rate. */
    ESTIMATE,

    /** The system's own per-uid accounting (`dumpsys batterystats --checkin`, BATTERY_STATS + DUMP granted). */
    MEASURED,
}

/** One app on the watch. [estimatedPct] is points of the watch battery; [measured] says whether it is real or estimated. */
@Serializable
data class WatchAppUsage(
    val pkg: String,
    val label: String,
    val foregroundMs: Long,
    val estimatedPct: Double,
    val measured: Boolean = false,
)

/** Per-app usage on the watch for one period ([periodHours] is 24 or 168), sent to the phone on [Protocol.PATH_WATCH_APPS]. */
@Serializable
data class WatchAppsSummary(
    val version: Int = Protocol.VERSION,
    val status: WatchAppsStatus,
    val periodHours: Int,
    val generatedAtMs: Long,
    val apps: List<WatchAppUsage> = emptyList(),
    /** Points of the watch battery used over the period (apps and everything else); 0 when the watch did not say. */
    val totalPct: Double = 0.0,
)

@Serializable
internal data class WatchAppsPayload(val summaries: List<WatchAppsSummary>)

/** Pure logic behind the watch's per-app report: size limits, the level-history ring buffer and attribution. */
object WatchAppsLogic {
    const val PERIOD_DAY_H = 24
    const val PERIOD_WEEK_H = 168
    const val MAX_APPS = 20
    const val MAX_BYTES = 100_000
    private const val MAX_LABEL = 60
    private const val MAX_PKG = 200

    /** The [maxApps] biggest apps (by battery, then foreground time) with over-long strings cut. */
    fun truncate(s: WatchAppsSummary, maxApps: Int = MAX_APPS): WatchAppsSummary = s.copy(
        apps = s.apps.sortedWith(compareByDescending<WatchAppUsage> { it.estimatedPct }.thenByDescending { it.foregroundMs })
            .take(maxApps)
            .map { it.copy(pkg = it.pkg.take(MAX_PKG), label = it.label.take(MAX_LABEL)) },
    )

    /** Truncates every summary, then drops the smallest app of the longest list until the encoding fits [maxBytes]. */
    fun fit(summaries: List<WatchAppsSummary>, maxBytes: Int = MAX_BYTES): List<WatchAppsSummary> {
        var out = summaries.map { truncate(it) }
        while (encodedSize(out) > maxBytes) {
            val longest = out.maxByOrNull { it.apps.size }?.takeIf { it.apps.isNotEmpty() } ?: break
            out = out.map { if (it === longest) it.copy(apps = it.apps.dropLast(1)) else it }
        }
        return out
    }

    internal fun encodedSize(summaries: List<WatchAppsSummary>): Int =
        Protocol.json.encodeToString(WatchAppsPayload(summaries)).encodeToByteArray().size

    private val PREFIXES = listOf("com.google.android.apps.", "com.google.android.", "com.android.", "com.")

    /** "com.google.android.apps.nexuslauncher" becomes "Nexuslauncher"; only for apps whose label does not resolve. */
    fun prettyPackage(pkg: String): String {
        val trimmed = PREFIXES.firstOrNull { pkg.startsWith(it) }?.let { pkg.removePrefix(it) } ?: pkg
        return trimmed.substringAfterLast('.').replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    // Level history ----------------------------------------------------------------------------

    /** How long the watch keeps its own readings. */
    const val HISTORY_MS = 48 * 3_600_000L
    /** A new reading closer than this to the last one, at the same level and state, is not stored. */
    const val MIN_POINT_GAP_MS = 5 * 60_000L
    private const val MAX_POINTS = 600

    /**
     * Adds [p] to [points] (oldest first) unless it repeats the last reading within [MIN_POINT_GAP_MS],
     * and drops anything older than [HISTORY_MS] or beyond the newest [MAX_POINTS].
     */
    fun appendPoint(points: List<ReadingPoint>, p: ReadingPoint): List<ReadingPoint> {
        val last = points.lastOrNull()
        val repeat = last != null && p.timestampMs - last.timestampMs < MIN_POINT_GAP_MS &&
            last.level == p.level && last.charging == p.charging && last.screenOn == p.screenOn
        val all = if (repeat || (last != null && p.timestampMs < last.timestampMs)) points else points + p
        return all.filter { it.timestampMs >= p.timestampMs - HISTORY_MS }.takeLast(MAX_POINTS)
    }

    fun encodePoints(points: List<ReadingPoint>): String =
        points.joinToString(";") { "${it.timestampMs}|${it.level}|${if (it.charging) 1 else 0}|${when (it.screenOn) { true -> 1; false -> 0; null -> 2 }}" }

    fun decodePoints(text: String?): List<ReadingPoint> = text?.split(';').orEmpty().mapNotNull { row ->
        val v = row.split('|').mapNotNull { it.toLongOrNull() }
        if (v.size != 4) return@mapNotNull null
        ReadingPoint(v[0], v[1].toInt(), v[2] == 1L, when (v[3]) { 1L -> true; 0L -> false; else -> null })
    }

    // Attribution -------------------------------------------------------------------------------

    /**
     * Drain totals over the last [periodHours] from the watch's own readings. The history is shorter than a
     * week, so when it covers at least [MIN_COVERAGE_MS] but less than the window the totals are scaled up to the
     * whole window (the rates per screen-on minute, which the estimate is built on, are unchanged by this).
     */
    fun totalsFor(points: List<ReadingPoint>, nowMs: Long, periodHours: Int): DrainTotals {
        val windowMs = periodHours * 3_600_000L
        val inWindow = points.filter { it.timestampMs in (nowMs - windowMs)..nowMs }
        val totals = DrainMath.totals(inWindow)
        val coverage = if (inWindow.size >= 2) inWindow.last().timestampMs - inWindow.first().timestampMs else 0L
        if (coverage < MIN_COVERAGE_MS || coverage >= windowMs) return totals
        val f = windowMs.toDouble() / coverage
        return totals.copy(
            totalPct = totals.totalPct * f, screenOnPct = totals.screenOnPct * f, screenOffPct = totals.screenOffPct * f,
            dischargeMs = (totals.dischargeMs * f).toLong(), screenOnDischargeMs = (totals.screenOnDischargeMs * f).toLong(),
            screenOnMs = (totals.screenOnMs * f).toLong(),
        )
    }

    const val MIN_COVERAGE_MS = 2 * 3_600_000L

    /** Estimated rows for one period: foreground time × the watch's own drain per screen-on minute. */
    fun estimated(foreground: Map<String, Long>, points: List<ReadingPoint>, nowMs: Long, periodHours: Int, label: (String) -> String): List<WatchAppUsage> {
        val est = AppUsageMath.estimate(foreground, totalsFor(points, nowMs, periodHours), capacityMah = null)
        return est.apps.map { WatchAppUsage(it.pkg, label(it.pkg), it.foregroundMs, it.pct, measured = false) }
    }

    /** Measured rows (since the last full charge); foreground time for the period is added where the app has some. */
    fun measuredRows(stats: MeasuredStats, foreground: Map<String, Long>, label: (String) -> String): List<WatchAppUsage> =
        AppUsageMath.measured(stats).apps.map { WatchAppUsage(it.pkg, label(it.pkg), foreground[it.pkg] ?: 0L, it.pct, measured = true) }

    /**
     * The summaries for both periods. Without usage access nothing can be listed ([WatchAppsStatus.NOT_GRANTED]).
     * Measured stats cover the time since the last charge, so they stand in for the 24 h list only; the week is always an estimate.
     */
    fun summaries(
        granted: Boolean,
        foregroundByPeriod: Map<Int, Map<String, Long>>,
        points: List<ReadingPoint>,
        measured: MeasuredStats?,
        nowMs: Long,
        label: (String) -> String,
    ): List<WatchAppsSummary> = listOf(PERIOD_DAY_H, PERIOD_WEEK_H).map { hours ->
        if (!granted) return@map WatchAppsSummary(status = WatchAppsStatus.NOT_GRANTED, periodHours = hours, generatedAtMs = nowMs)
        val fg = foregroundByPeriod[hours].orEmpty()
        if (hours == PERIOD_DAY_H && measured != null) {
            WatchAppsSummary(status = WatchAppsStatus.MEASURED, periodHours = hours, generatedAtMs = nowMs, apps = measuredRows(measured, fg, label),
                totalPct = AppUsageMath.measured(measured).totalPct)
        } else {
            WatchAppsSummary(status = WatchAppsStatus.ESTIMATE, periodHours = hours, generatedAtMs = nowMs, apps = estimated(fg, points, nowMs, hours, label),
                totalPct = totalsFor(points, nowMs, hours).totalPct)
        }
    }
}
