package com.rehansyed.batterysync.shared

/** Which icon the Apps tab draws for a row. */
enum class IconSource { WATCH_FILE, PHONE_APP, GENERIC;
    companion object {
        /** A received watch icon first, then the phone's own icon for the same package, else the generic icon. */
        fun choose(hasWatchFile: Boolean, installedOnPhone: Boolean): IconSource = when {
            hasWatchFile -> WATCH_FILE
            installedOnPhone -> PHONE_APP
            else -> GENERIC
        }
    }
}

/**
 * The watch app icons the phone caches in `files/watch-icons`, and the handshake that fetches them once: the watch
 * reports `package@versionCode` per app, the phone asks only for what its cache lacks, the watch replies with those.
 */
object IconCache {
    /** At most this many icons are asked for, and sent back, at once. */
    const val MAX_PER_REQUEST = 20

    /** At most this many icon files are kept on the phone. */
    const val MAX_FILES = 60

    /** The phone does not ask for the same entry again within this time (a reply may be in flight). */
    const val REASK_MS = 120_000L

    private const val KEY_PREFIX = "icon:"

    /** `package@versionCode`: how apps are listed in a report, a request and a DataMap key. */
    fun entry(pkg: String, versionCode: Long): String = "$pkg@$versionCode"

    /** `(pkg, versionCode)` of an [entry], or null when malformed. */
    fun parseEntry(entry: String): Pair<String, Long>? {
        val i = entry.lastIndexOf('@')
        if (i <= 0) return null
        return entry.substring(0, i) to (entry.substring(i + 1).toLongOrNull() ?: return null)
    }

    /** The file an icon is stored under. */
    fun fileName(pkg: String, versionCode: Long): String = "$pkg-$versionCode.png"

    /** The [entry] a stored file name stands for, or null when it is not one of ours. */
    fun entryOf(fileName: String): String? = parseFile(fileName)?.let { entry(it.first, it.second) }

    /** The package of a stored file name, or null when it is not one of ours. */
    fun pkgOf(fileName: String): String? = parseFile(fileName)?.first

    private fun parseFile(fileName: String): Pair<String, Long>? {
        if (!fileName.endsWith(".png")) return null
        val base = fileName.removeSuffix(".png")
        val i = base.lastIndexOf('-')
        if (i <= 0) return null
        return base.substring(0, i) to (base.substring(i + 1).toLongOrNull() ?: return null)
    }

    /** The DataMap key of an icon in the watch's reply. */
    fun dataKey(pkg: String, versionCode: Long): String = KEY_PREFIX + entry(pkg, versionCode)

    /** `(pkg, versionCode)` of a reply key, or null for any other key. */
    fun parseDataKey(key: String): Pair<String, Long>? =
        if (key.startsWith(KEY_PREFIX)) parseEntry(key.removePrefix(KEY_PREFIX)) else null

    /**
     * The entries to ask the watch for: reported ones that are neither in [have] (cached icons and entries the
     * watch said have none) nor asked for within [REASK_MS] ([askedMs]: entry to when it was asked), at most [cap].
     * Empty means no request at all.
     */
    fun missing(
        reported: List<String>, have: Set<String>, askedMs: Map<String, Long>, now: Long,
        reaskMs: Long = REASK_MS, cap: Int = MAX_PER_REQUEST,
    ): List<String> = reported.distinct()
        .filter { parseEntry(it) != null && it !in have && (askedMs[it]?.let { t -> now - t !in 0 until reaskMs } ?: true) }
        .take(cap)

    /**
     * The files to delete: files of packages not in [keepPkgs], older versions of a package that has a newer file,
     * files not named like icons, and any beyond [max] (lowest version codes first).
     */
    fun stale(existing: List<String>, keepPkgs: Set<String>, max: Int = MAX_FILES): List<String> {
        val parsed = existing.map { it to parseFile(it) }
        val newest = parsed.mapNotNull { (_, p) -> p }.groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
        val drop = mutableSetOf<String>()
        val kept = mutableListOf<Pair<String, Long>>()
        for ((name, p) in parsed) {
            if (p == null || p.first !in keepPkgs || p.second != newest[p.first]) drop += name else kept += name to p.second
        }
        if (kept.size > max) kept.sortedBy { it.second }.take(kept.size - max).forEach { drop += it.first }
        return existing.filter { it in drop }
    }
}
