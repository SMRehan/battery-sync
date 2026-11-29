package com.rehansyed.batterysync.wear

import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Process
import android.util.Base64
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.rehansyed.batterysync.shared.AppEvent
import com.rehansyed.batterysync.shared.AppUsageMath
import com.rehansyed.batterysync.shared.IconCache
import com.rehansyed.batterysync.shared.MeasuredStats
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.WatchAppsLogic
import com.rehansyed.batterysync.shared.WatchAppsSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * Per-app usage on the watch, sent to the phone as a non-urgent DataItem on [Protocol.PATH_WATCH_APPS].
 *
 * - Foreground time per app for 24 h and 7 d comes from UsageStatsManager events and needs usage access
 *   (PACKAGE_USAGE_STATS). Wear OS has no Usage access screen, so grant it once from a computer:
 *   `adb shell appops set com.rehansyed.batterysync GET_USAGE_STATS allow`.
 *   Until then the summaries say NOT_GRANTED and list no apps.
 * - Battery is attributed with the same estimator as the phone ([AppUsageMath.estimate]) from the watch's own
 *   level history ([WatchLevelHistory]): ESTIMATE.
 * - With BATTERY_STATS and DUMP granted the 24 h list uses Android's own per-uid accounting instead (MEASURED;
 *   it covers the time since the last charge): `adb shell pm grant com.rehansyed.batterysync android.permission.BATTERY_STATS`
 *   and `adb shell pm grant com.rehansyed.batterysync android.permission.DUMP`.
 *
 * Sent at most once an hour (from the periodic worker) and whenever the phone asks ([Protocol.PATH_REQUEST_WATCH_APPS]).
 *
 * The report also lists `package@versionCode` per app (no images). The phone asks, with [Protocol.PATH_ICONS_REQUEST],
 * only for the icons it lacks, and [sendIcons] answers once with those as 96 px PNG Assets. The watch keeps no record of it.
 */
object WatchAppsReporter {
    private const val PREFS = "watch-apps"
    private const val KEY_LAST_MS = "last_ms"
    private const val MIN_INTERVAL_MS = 3_600_000L

    /** Whether usage access (the GET_USAGE_STATS app op) is allowed for this app. */
    fun usageGranted(c: Context): Boolean {
        val ops = c.getSystemService(AppOpsManager::class.java) ?: return false
        return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    }

    private fun measuredAvailable(c: Context) =
        granted(c, Manifest.permission.BATTERY_STATS) && granted(c, Manifest.permission.DUMP)

    private fun granted(c: Context, permission: String) =
        ContextCompat.checkSelfPermission(c, permission) == PackageManager.PERMISSION_GRANTED

    /** Sends the summaries (and the `package@versionCode` list for the phone's icon cache) when the last send is over an hour old, or [force]. Returns whether it sent. */
    suspend fun report(c: Context, force: Boolean = false): Boolean {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - p.getLong(KEY_LAST_MS, 0) < MIN_INTERVAL_MS) return false
        val summaries = withContext(Dispatchers.Default) { collect(c, now) }
        val payload = withContext(Dispatchers.Default) { Protocol.encodeWatchApps(summaries) }
        cacheLocal(c, payload, now)
        val versions = withContext(Dispatchers.Default) { appVersions(c, summaries) }
        val req = PutDataMapRequest.create(Protocol.PATH_WATCH_APPS).apply {
            dataMap.putByteArray(Protocol.KEY_PAYLOAD, payload)
            dataMap.putStringArray(Protocol.KEY_APP_VERSIONS, versions.toTypedArray())
        }.asPutDataRequest()
        return runCatching { Wearable.getDataClient(c).putDataItem(req).await() }.onSuccess {
            p.edit().putLong(KEY_LAST_MS, now).apply()
        }.isSuccess
    }

    private const val ICON_PX = 96

    /** `package@versionCode` of the apps in [summaries] (24 h list first, biggest first) that are installed. */
    private fun appVersions(c: Context, summaries: List<WatchAppsSummary>): List<String> {
        val pm = c.packageManager
        return summaries.flatMap { s -> s.apps.sortedByDescending { it.estimatedPct }.map { it.pkg } }.distinct().mapNotNull { pkg ->
            runCatching { IconCache.entry(pkg, pm.getPackageInfo(pkg, 0).longVersionCode) }.getOrNull()
        }
    }

    /**
     * The phone asked for these icons ([request]: one `package@versionCode` per line): reply once with a DataItem of
     * 96 px PNG Assets, plus the entries that have no icon (or another version installed) so the phone stops asking.
     */
    suspend fun sendIcons(c: Context, request: String) {
        val pm = c.packageManager
        val wanted = request.lineSequence().mapNotNull(IconCache::parseEntry).distinct().take(IconCache.MAX_PER_REQUEST).toList()
        if (wanted.isEmpty()) return
        val results = withContext(Dispatchers.Default) {
            wanted.map { (pkg, code) ->
                val installed = runCatching { pm.getPackageInfo(pkg, 0).longVersionCode }.getOrNull()
                Triple(pkg, code, if (installed == code) iconPng(pm, pkg) else null)
            }
        }
        val reply = PutDataMapRequest.create(Protocol.PATH_WATCH_ICONS).apply {
            results.forEach { (pkg, code, png) -> if (png != null) dataMap.putAsset(IconCache.dataKey(pkg, code), Asset.createFromBytes(png)) }
            dataMap.putStringArray(Protocol.KEY_ICONS_NONE, results.filter { it.third == null }.map { IconCache.entry(it.first, it.second) }.toTypedArray())
            dataMap.putLong("t", System.currentTimeMillis()) // identical replies are not delivered twice
        }.asPutDataRequest().setUrgent()
        runCatching { Wearable.getDataClient(c).putDataItem(reply).await() }
    }

    /** The app's launcher icon (adaptive or legacy) as a 96 px PNG with a transparent background, or null. */
    private fun iconPng(pm: PackageManager, pkg: String): ByteArray? = runCatching {
        val d = pm.getApplicationIcon(pkg)
        val bmp = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, ICON_PX, ICON_PX)
        d.draw(Canvas(bmp))
        val out = java.io.ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        out.toByteArray()
    }.getOrNull()

    private const val KEY_LOCAL = "local"
    private const val KEY_LOCAL_MS = "local_ms"
    private const val LOCAL_MAX_AGE_MS = 10 * 60_000L

    private fun cacheLocal(c: Context, payload: ByteArray, now: Long) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LOCAL, Base64.encodeToString(payload, Base64.NO_WRAP)).putLong(KEY_LOCAL_MS, now).apply()
    }

    /**
     * The summaries for the watch's own "Top apps today" screen: the copy from the last computation when it is under
     * ten minutes old, else computed now (and cached, so the screen and the hourly send share the work).
     */
    suspend fun localSummaries(c: Context): List<WatchAppsSummary> = withContext(Dispatchers.Default) {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val cached = p.getString(KEY_LOCAL, null)
        if (cached != null && now - p.getLong(KEY_LOCAL_MS, 0) in 0 until LOCAL_MAX_AGE_MS) {
            runCatching { Protocol.decodeWatchApps(Base64.decode(cached, Base64.NO_WRAP)) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
        }
        val payload = Protocol.encodeWatchApps(collect(c, now))
        cacheLocal(c, payload, now)
        Protocol.decodeWatchApps(payload)
    }

    private fun collect(c: Context, now: Long) = runCatching {
        val granted = usageGranted(c)
        val events = if (granted) foregroundEvents(c, now - WatchAppsLogic.PERIOD_WEEK_H * 3_600_000L, now) else emptyList()
        val fg = listOf(WatchAppsLogic.PERIOD_DAY_H, WatchAppsLogic.PERIOD_WEEK_H).associateWith { hours ->
            AppUsageMath.foregroundMs(events, now - hours * 3_600_000L, now)
        }
        val pm = c.packageManager
        val label = { pkg: String ->
            runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
                ?.takeIf { it.isNotBlank() } ?: WatchAppsLogic.prettyPackage(pkg)
        }
        WatchAppsLogic.summaries(granted, fg, WatchLevelHistory.points(c), if (granted) measured(c) else null, now, label)
    }.getOrElse { WatchAppsLogic.summaries(false, emptyMap(), emptyList(), null, now) { it } }

    private fun foregroundEvents(c: Context, fromMs: Long, toMs: Long): List<AppEvent> {
        val usm = c.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val out = mutableListOf<AppEvent>()
        runCatching {
            val e = usm.queryEvents(fromMs, toMs)
            val ev = UsageEvents.Event()
            while (e.hasNextEvent()) {
                e.getNextEvent(ev)
                val type = when (ev.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> AppEvent.START
                    UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> AppEvent.STOP
                    else -> continue
                }
                out += AppEvent(ev.packageName, ev.className ?: "", type, ev.timeStamp)
            }
        }
        return out
    }

    /** `dumpsys batterystats --checkin` parsed by the shared parser, like the phone's MeasuredSource. */
    private fun measured(c: Context): MeasuredStats? {
        if (!measuredAvailable(c)) return null
        return runCatching {
            val proc = ProcessBuilder("dumpsys", "batterystats", "--checkin").redirectErrorStream(true).start()
            val text = proc.inputStream.bufferedReader().use { it.readText() }
            proc.waitFor()
            AppUsageMath.parseCheckin(text)
        }.getOrNull()
    }
}
