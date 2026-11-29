package com.rehansyed.batterysync.shared

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Where a cycle count comes from. Order here is the display order: the device's own counts first. */
enum class CycleSource(val label: String) {
    ANDROID("Android"),
    KERNEL("Kernel"),
    ESTIMATE("Estimate"),
}

/**
 * Our own count from the stored charge history: [fullCycles] = total percent charged / 100,
 * [weightedCycles] = the same charges run through [WearModel] (charging near full counts for more).
 * [sinceMs] is the first stored reading (or first charge when that is older), null when unknown.
 */
data class OwnCycleEstimate(val fullCycles: Double, val weightedCycles: Double, val sinceMs: Long?)

/** One line of the Cycles section: "Android", "312 cycles", a note (nullable). */
data class CycleRow(val source: CycleSource, val label: String, val count: String, val note: String?)

/** The single count used as a headline, and where it came from. */
data class BestCycleCount(val text: String, val sourceName: String) {
    /** "312 cycles · Android" or "~240 cycles · estimate". */
    val headline: String get() = "$text · $sourceName"
}

/** One bar of the per-band cycle histogram. [share] is 0..1 of the tallest band. */
data class CycleBand(val label: String, val count: Int, val share: Float)

object CycleCounts {
    private val dateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    /** Own estimate from finished charges; null when nothing was charged yet. */
    fun ownEstimate(sessions: List<WearSession>, firstReadingMs: Long?): OwnCycleEstimate? {
        val charged = sessions.sumOf { (it.endLevel - it.startLevel).coerceAtLeast(0) }
        if (charged <= 0) return null
        val firstCharge = sessions.minOfOrNull { it.startMs }
        val since = listOfNotNull(firstReadingMs, firstCharge).minOrNull()
        return OwnCycleEstimate(charged / 100.0, sessions.sumOf { it.wear }, since)
    }

    /** "312 cycles" / "1 cycle". */
    fun countText(n: Int): String = if (n == 1) "1 cycle" else "$n cycles"

    /** "240" or "0.4": whole numbers from 10 up, one decimal below. */
    fun plainCycles(cycles: Double): String =
        if (cycles >= 10) Math.round(cycles).toString() else String.format(Locale.ENGLISH, "%.1f", Math.round(cycles * 10) / 10.0)

    /** "~240 cycles", "~0.4 cycles", "~1.0 cycle". */
    fun estimateText(cycles: Double): String {
        val n = plainCycles(cycles)
        return "~$n " + if (n == "1.0") "cycle" else "cycles"
    }

    fun dateText(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(ms).atZone(zone).format(dateFmt)

    /** Ordered rows (Android, kernel, own estimate); a source with no data has no row. */
    fun rows(android: Int?, kernel: Int?, own: OwnCycleEstimate?, zone: ZoneId = ZoneId.systemDefault()): List<CycleRow> = buildList {
        android?.takeIf { it >= 0 }?.let { add(CycleRow(CycleSource.ANDROID, "Android", countText(it), "Reported by the system battery service")) }
        kernel?.takeIf { it >= 0 }?.let { add(CycleRow(CycleSource.KERNEL, "Kernel", countText(it), "Battery driver count, read through Automate or Shizuku")) }
        own?.let {
            val since = it.sinceMs?.let { ms -> "since ${dateText(ms, zone)}" } ?: "since the first stored reading"
            add(CycleRow(
                CycleSource.ESTIMATE, "Estimate", estimateText(it.fullCycles),
                "Estimate from stored charging $since. Weighted wear ${plainCycles(it.weightedCycles)} (charging near full counts for more)",
            ))
        }
    }

    /** Device count (Android, then kernel) when known, our own estimate otherwise; null when nothing is known. */
    fun best(android: Int?, kernel: Int?, own: OwnCycleEstimate?): BestCycleCount? = when {
        android != null && android >= 0 -> BestCycleCount(countText(android), "Android")
        kernel != null && kernel >= 0 -> BestCycleCount(countText(kernel), "kernel")
        own != null -> BestCycleCount(estimateText(own.fullCycles), "estimate")
        else -> null
    }

    /** Parses a kernel `cycle_counts` string ("6540 11917 ..."): 2 to 20 non-negative integers, not all zero. */
    fun parseHistogram(raw: String?): List<Int>? {
        val parts = raw?.trim()?.split(Regex("[\\s,]+"))?.filter { it.isNotEmpty() } ?: return null
        if (parts.size !in 2..20) return null
        val nums = parts.map { it.toIntOrNull()?.takeIf { n -> n >= 0 } ?: return null }
        return nums.takeIf { n -> n.any { it > 0 } }
    }

    /** Band labels for [n] equal bands of the 0 to 100% range: "0-10%", "10-20%", ... */
    fun bandLabels(n: Int): List<String> {
        if (n <= 0) return emptyList()
        return (0 until n).map { i ->
            val lo = Math.round(i * 100.0 / n).toInt()
            val hi = Math.round((i + 1) * 100.0 / n).toInt()
            "$lo-$hi%"
        }
    }

    /** Bars for the histogram, one per band; null when the raw string is missing or not a histogram. */
    fun bands(raw: String?): List<CycleBand>? {
        val counts = parseHistogram(raw) ?: return null
        val max = counts.max().toFloat()
        val labels = bandLabels(counts.size)
        return counts.mapIndexed { i, c -> CycleBand(labels[i], c, c / max) }
    }
}
