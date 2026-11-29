package com.rehansyed.batterysync.perapp

import android.content.Context
import android.util.Base64
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.rehansyed.batterysync.shared.IconCache
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.WatchAppsSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import java.io.File

/**
 * The latest per-app summaries received from the watch ([Protocol.PATH_WATCH_APPS]): the 24 h and 7 d lists,
 * each with its own status. Kept in SharedPreferences (the payload bytes, base64) so it survives a restart.
 * Empty until the watch has sent something.
 *
 * The watch's app icons ([Protocol.PATH_WATCH_ICONS]) are saved as PNGs in `filesDir/watch-icons`
 * (see [IconCache]); [icons] maps each package to its newest file. Files of apps that left the latest summary are pruned.
 */
class WatchAppsStore private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _latest = MutableStateFlow(load())

    /** The newest summaries from the watch (24 h first, then 7 d); empty when none arrived yet. */
    val latest: StateFlow<List<WatchAppsSummary>> = _latest.asStateFlow()

    private val iconDir = File(app.filesDir, "watch-icons")
    private val _icons = MutableStateFlow(scanIcons())

    /** Package to its newest icon file received from the watch. */
    val icons: StateFlow<Map<String, File>> = _icons.asStateFlow()

    /** Entries (`package@versionCode`) the watch said it has no icon for; never asked about again. */
    private val noIcon = prefs.getStringSet(KEY_NONE, emptySet()).orEmpty().toMutableSet()

    /** The `package@versionCode` list of the newest report. */
    @Volatile private var reported: List<String> = prefs.getStringSet(KEY_VERSIONS, emptySet()).orEmpty().toList()

    /** When each entry was last asked for, in this process only: a re-sent report does not ask again while a reply is in flight. */
    private val askedMs = HashMap<String, Long>()

    /**
     * Stores a payload received from the watch (corrupt payloads are ignored), prunes icons of apps that left the
     * summaries, and remembers the report's `package@versionCode` list ([versions]) for [askMissing].
     */
    fun save(bytes: ByteArray, versions: List<String>? = null) {
        val list = Protocol.decodeWatchApps(bytes).takeIf { it.isNotEmpty() } ?: return
        prefs.edit().putString(KEY, Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
        _latest.value = list
        if (versions != null) {
            reported = versions
            synchronized(noIcon) { noIcon.retainAll(versions.toSet()) }
            prefs.edit().putStringSet(KEY_VERSIONS, versions.toSet()).putStringSet(KEY_NONE, synchronized(noIcon) { noIcon.toSet() }).apply()
        }
        prune(list.flatMap { s -> s.apps.map { it.pkg } }.toSet())
    }

    /**
     * Asks the watch for the icons the cache lacks: reported entries that have no file, were not answered "none",
     * and were not asked for in the last two minutes. Sends nothing when nothing is missing.
     */
    suspend fun askMissing() {
        val have = iconDir.list().orEmpty().mapNotNull(IconCache::entryOf).toSet() + synchronized(noIcon) { noIcon.toSet() }
        val now = System.currentTimeMillis()
        val wanted = synchronized(askedMs) {
            IconCache.missing(reported, have, askedMs, now).also { w -> w.forEach { askedMs[it] = now } }
        }
        if (wanted.isEmpty()) return
        runCatching {
            val nodes = Wearable.getCapabilityClient(app)
                .getCapability(Protocol.CAPABILITY_WEAR, CapabilityClient.FILTER_REACHABLE).await().nodes
            val body = wanted.joinToString("\n").encodeToByteArray()
            nodes.forEach { Wearable.getMessageClient(app).sendMessage(it.id, Protocol.PATH_ICONS_REQUEST, body).await() }
        }
    }

    /** Saves the icons of a [Protocol.PATH_WATCH_ICONS] reply as PNG files, notes the entries with no icon. Returns how many files were written. */
    suspend fun saveIcons(item: DataItem): Int {
        val map = DataMapItem.fromDataItem(item).dataMap
        iconDir.mkdirs()
        var n = 0
        for (key in map.keySet()) {
            val (pkg, code) = IconCache.parseDataKey(key) ?: continue
            val asset = map.getAsset(key) ?: continue
            val bytes = runCatching {
                Wearable.getDataClient(app).getFdForAsset(asset).await().let { r -> r.inputStream.use { it.readBytes() } }
            }.getOrNull() ?: continue
            val file = File(iconDir, IconCache.fileName(pkg, code))
            val tmp = File(iconDir, file.name + ".tmp")
            if (runCatching { tmp.writeBytes(bytes); tmp.renameTo(file) }.getOrDefault(false)) n++ else tmp.delete()
        }
        map.getStringArray(Protocol.KEY_ICONS_NONE)?.let { none ->
            if (none.isNotEmpty()) {
                synchronized(noIcon) { noIcon.addAll(none); prefs.edit().putStringSet(KEY_NONE, noIcon.toSet()).apply() }
            }
        }
        if (n > 0) {
            // Older versions of the same packages go; other packages stay until the next summary prunes them.
            val names = iconDir.list().orEmpty().filter { it.endsWith(".png") }
            IconCache.stale(names, names.mapNotNull(IconCache::pkgOf).toSet()).forEach { File(iconDir, it).delete() }
            _icons.value = scanIcons()
        }
        return n
    }

    private fun prune(keepPkgs: Set<String>) {
        val names = iconDir.list().orEmpty().toList()
        IconCache.stale(names, keepPkgs).forEach { File(iconDir, it).delete() }
        _icons.value = scanIcons()
    }

    private fun scanIcons(): Map<String, File> {
        val newest = mutableMapOf<String, Pair<Long, File>>()
        iconDir.listFiles().orEmpty().forEach { f ->
            val pkg = IconCache.pkgOf(f.name) ?: return@forEach
            val code = f.name.removeSuffix(".png").substringAfterLast('-').toLongOrNull() ?: return@forEach
            if ((newest[pkg]?.first ?: Long.MIN_VALUE) < code) newest[pkg] = code to f
        }
        return newest.mapValues { it.value.second }
    }

    private fun load(): List<WatchAppsSummary> =
        prefs.getString(KEY, null)?.let { runCatching { Protocol.decodeWatchApps(Base64.decode(it, Base64.NO_WRAP)) }.getOrNull() }.orEmpty()

    /** Asks the watch to send fresh numbers now. Returns false when no watch app is reachable. */
    suspend fun requestFromWatch(): Boolean = runCatching {
        val nodes = Wearable.getCapabilityClient(app)
            .getCapability(Protocol.CAPABILITY_WEAR, CapabilityClient.FILTER_REACHABLE).await().nodes
        nodes.forEach { Wearable.getMessageClient(app).sendMessage(it.id, Protocol.PATH_REQUEST_WATCH_APPS, ByteArray(0)).await() }
        nodes.isNotEmpty()
    }.getOrDefault(false)

    companion object {
        private const val PREFS = "watch-apps"
        private const val KEY = "latest"
        private const val KEY_VERSIONS = "versions"
        private const val KEY_NONE = "no_icon"

        @Volatile private var instance: WatchAppsStore? = null

        fun get(context: Context): WatchAppsStore =
            instance ?: synchronized(this) { instance ?: WatchAppsStore(context).also { instance = it } }

        /** Asks the watch for fresh numbers; see [WatchAppsStore.requestFromWatch]. */
        suspend fun requestFromWatch(context: Context): Boolean = get(context).requestFromWatch()
    }
}
