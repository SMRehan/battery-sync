package com.rehansyed.batterysync.shared

/** An activity coming to or leaving the foreground, as read from UsageStatsManager events. */
data class AppEvent(val pkg: String, val activity: String, val type: Int, val timeMs: Long) {
    companion object {
        const val START = 1
        const val STOP = 2
    }
}

/** One app in the per-app list. [measured] rows come from the system's own accounting. */
data class AppBattery(
    val pkg: String,
    val foregroundMs: Long,
    val pct: Double,
    val mah: Double?,
    val measured: Boolean,
)

/** The estimated list, plus what was left over for the system, screen and idle. */
data class AppEstimate(
    val apps: List<AppBattery>,
    /** Points of battery that no app's foreground time accounts for. */
    val otherPct: Double,
    val totalPct: Double,
    val totalMah: Double?,
    /** False when the readings had no screen-on/off split, so the apps/system split is a guess and must not be shown as fact. */
    val splitKnown: Boolean = true,
)

/** Real numbers from `dumpsys batterystats --checkin` (needs BATTERY_STATS and DUMP). */
data class MeasuredStats(
    val mahByUid: Map<Int, Double>,
    val packagesByUid: Map<Int, String>,
    val totalMah: Double,
    val capacityMah: Double,
    val sinceMs: Long?,
)

object AppUsageMath {
    /** Foreground time per package inside [startMs, endMs] from resume/pause events. */
    fun foregroundMs(events: List<AppEvent>, startMs: Long, endMs: Long): Map<String, Long> {
        val resumed = HashMap<String, MutableSet<String>>()
        val since = HashMap<String, Long>()
        val total = HashMap<String, Long>()
        fun close(pkg: String, t: Long) {
            val from = since.remove(pkg) ?: return
            total[pkg] = (total[pkg] ?: 0L) + (t - from).coerceAtLeast(0)
        }
        val seen = HashSet<String>()
        for (e in events.sortedBy { it.timeMs }) {
            if (e.timeMs < startMs || e.timeMs > endMs) continue
            val set = resumed.getOrPut(e.pkg) { mutableSetOf() }
            // First event of a package is a stop: it was already open when the window began.
            if (seen.add(e.pkg) && e.type == AppEvent.STOP) { since[e.pkg] = startMs; set += e.activity }
            when (e.type) {
                AppEvent.START -> { if (set.isEmpty()) since[e.pkg] = e.timeMs; set += e.activity }
                AppEvent.STOP -> { if (set.remove(e.activity) && set.isEmpty()) close(e.pkg, e.timeMs) }
            }
        }
        // Still in the foreground at the end of the window.
        for (pkg in since.keys.toList()) close(pkg, endMs)
        return total
    }

    /**
     * Estimate: foreground time × the battery points lost per screen-on minute, taken from the
     * stored readings (screen-on discharge when known, else all discharge). Foreground time is
     * scaled by the share of screen-on time that was spent on battery, then capped at the total drained.
     */
    fun estimate(
        foreground: Map<String, Long>,
        totals: DrainTotals,
        capacityMah: Double?,
        minForegroundMs: Long = 30_000,
    ): AppEstimate {
        val fg = foreground.filterValues { it >= minForegroundMs }
        val ratePerMs = when {
            totals.hasScreenData && totals.screenOnDischargeMs > 0 -> totals.screenOnPct / totals.screenOnDischargeMs
            totals.dischargeMs > 0 -> totals.totalPct / totals.dischargeMs
            else -> 0.0
        }
        val onBattery = if (totals.hasScreenData && totals.screenOnMs > 0) totals.screenOnDischargeMs.toDouble() / totals.screenOnMs else 1.0
        var raw = fg.mapValues { it.value * onBattery * ratePerMs }
        val sum = raw.values.sum()
        if (sum > totals.totalPct && sum > 0) raw = raw.mapValues { it.value * totals.totalPct / sum }
        val apps = fg.map { (pkg, ms) ->
            val pct = raw.getValue(pkg)
            AppBattery(pkg, ms, pct, capacityMah?.let { pct / 100 * it }, measured = false)
        }.sortedByDescending { it.pct }
        val used = apps.sumOf { it.pct }
        return AppEstimate(
            apps, (totals.totalPct - used).coerceAtLeast(0.0), totals.totalPct, capacityMah?.let { totals.totalPct / 100 * it },
            splitKnown = totals.hasScreenData && totals.screenOnDischargeMs > 0,
        )
    }

    /** Parses the `l` (since last charge) records of `dumpsys batterystats --checkin`. */
    fun parseCheckin(text: String): MeasuredStats? {
        val mah = HashMap<Int, Double>()
        val pkgs = HashMap<Int, String>()
        var total = 0.0
        var capacity = 0.0
        var since: Long? = null
        for (line in text.lineSequence()) {
            val p = line.split(',')
            if (p.size < 5 || p[0] != "9") continue
            val uid = p[1].toIntOrNull() ?: continue
            when {
                p[2] == "i" && p[3] == "uid" && p.size >= 6 -> {
                    val u = p[4].toIntOrNull() ?: continue
                    // A uid shared by several packages keeps the first real one (system "android" last).
                    if (u !in pkgs || pkgs[u] == "android") pkgs[u] = p[5]
                }
                uid == 0 && p[2] == "l" && p[3] == "pws" && p.size >= 6 -> {
                    capacity = p[4].toDoubleOrNull() ?: capacity
                    total = p[5].toDoubleOrNull() ?: total
                }
                uid == 0 && p[2] == "l" && p[3] == "bt" && p.size >= 10 -> since = p[9].toLongOrNull()
                p[2] == "l" && p[3] == "pwi" && p[4] == "uid" && p.size >= 6 -> {
                    val v = p[5].toDoubleOrNull() ?: continue
                    mah[uid] = (mah[uid] ?: 0.0) + v
                }
            }
        }
        if (mah.isEmpty() || total <= 0.0 || capacity <= 0.0) return null
        return MeasuredStats(mah, pkgs, total, capacity, since)
    }

    /** Measured list: each package's mAh as points of the whole battery. Packages sharing a uid are summed; system uids are left out. */
    fun measured(stats: MeasuredStats, minMah: Double = 0.5): AppEstimate {
        val byPkg = HashMap<String, Double>()
        for ((uid, v) in stats.mahByUid) {
            val pkg = stats.packagesByUid[uid] ?: continue
            if (uid < 10_000) continue
            byPkg[pkg] = (byPkg[pkg] ?: 0.0) + v
        }
        val toPct = 100.0 / stats.capacityMah
        val apps = byPkg.filterValues { it >= minMah }.map { (pkg, v) ->
            AppBattery(pkg, 0, v * toPct, v, measured = true)
        }.sortedByDescending { it.pct }
        val total = stats.totalMah * toPct
        return AppEstimate(apps, (total - apps.sumOf { it.pct }).coerceAtLeast(0.0), total, stats.totalMah)
    }
}
