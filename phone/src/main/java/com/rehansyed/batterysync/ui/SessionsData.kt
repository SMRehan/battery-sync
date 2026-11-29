package com.rehansyed.batterysync.ui

import android.content.Context
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.data.ChargeSessionEntity
import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.SettingsStore
import com.rehansyed.batterysync.monitor.BatteryReader
import com.rehansyed.batterysync.perapp.AppUsageSource
import com.rehansyed.batterysync.perapp.UsageAccess
import com.rehansyed.batterysync.shared.AppUsageMath
import com.rehansyed.batterysync.shared.AppsTabLogic
import com.rehansyed.batterysync.shared.DrainMath
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.ScreenSplit
import com.rehansyed.batterysync.shared.SessionItem
import com.rehansyed.batterysync.shared.SessionKind
import com.rehansyed.batterysync.shared.SessionPoint
import com.rehansyed.batterysync.shared.SessionRow
import com.rehansyed.batterysync.shared.SessionStats
import com.rehansyed.batterysync.shared.SessionsLogic
import com.rehansyed.batterysync.shared.WearSession
import com.rehansyed.batterysync.shared.WeekSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal const val SESSION_LIST_DAYS = 14
private const val DAY_MS = 24 * 3_600_000L

/** One row of the Sessions list with its text already worked out. */
internal data class SessionRowUi(val item: SessionItem, val title: String, val sub: String, val delta: String, val whenText: String)

internal data class SessionsUi(val nowMs: Long, val rows: List<SessionRowUi>, val week: WeekSummary)

/** An app in a discharge's "Apps in this session" list. */
internal data class SessionAppUi(val name: String, val line: String, val pct: String)

internal data class SessionDetail(
    val item: SessionItem,
    val points: List<ReadingPoint>,
    val split: ScreenSplit,
    val stats: SessionStats,
    val capacityMah: Double?,
    val heatC: Float,
    /** Null for charges and when usage access is missing; see [appsNeedAccess]. */
    val apps: List<SessionAppUi>?,
    val appsNeedAccess: Boolean,
    val capNote: String?,
)

/** Everything the Wear page draws, for all time; the screen filters it by range. */
internal data class WearData(val nowMs: Long, val sessions: List<WearSession>, val designMah: Double?)

internal object SessionsData {
    private val clockFmt = DateTimeFormatter.ofPattern("HH:mm")

    fun clock(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = Instant.ofEpochMilli(ms).atZone(zone).format(clockFmt)

    private fun isCharging(state: String) = state == "CHARGING" || state == "FULL"

    fun readingPoints(rows: List<ReadingEntity>): List<ReadingPoint> =
        rows.map { ReadingPoint(it.timestampMs, it.level, isCharging(it.chargeState), it.screenOn, it.temperatureC) }

    private fun sessionPoints(rows: List<ReadingEntity>): List<SessionPoint> =
        rows.map { SessionPoint(it.timestampMs, it.level, isCharging(it.chargeState), it.screenOn, it.temperatureC, it.currentMa) }

    /** One stored row per session: the phone stores one per measuring method, the charge counter first. */
    private fun storedRows(entities: List<ChargeSessionEntity>): List<SessionRow> =
        entities.groupBy { it.startMs }.map { (_, rows) ->
            val r = rows.firstOrNull { it.method == "CHARGE_COUNTER" } ?: rows.first()
            SessionRow(r.startMs, r.endMs, r.startLevel, r.endLevel, r.chargedMah.takeIf { it > 0 }, false)
        }

    suspend fun capacityMah(ctx: Context): Double? =
        SettingsStore(ctx).current().designCapacityMah.takeIf { it > 0 } ?: BatteryReader(ctx).designCapacityMah()

    private fun rowUi(item: SessionItem, points: List<ReadingPoint>, tempUnit: com.rehansyed.batterysync.shared.TempUnit): SessionRowUi {
        val charge = item.kind == SessionKind.CHARGE
        val split = if (charge) null else SessionsLogic.split(points, item.startMs, item.endMs, false)
        val temp = SessionsLogic.peakTemp(points, item.startMs, item.endMs)
        return SessionRowUi(item, SessionsLogic.title(item), SessionsLogic.subLine(item, split, if (charge) temp else null, tempUnit),
            SessionsLogic.deltaText(item), clock(item.startMs))
    }

    suspend fun loadList(ctx: Context, nowMs: Long): SessionsUi = withContext(Dispatchers.IO) {
        val since = nowMs - SESSION_LIST_DAYS * DAY_MS
        val points = readingPoints(Repository.get(ctx).rawReadings(BatteryReader.PHONE_ID, since))
        val stored = storedRows(BatteryDatabase.get(ctx).dao().sessions(BatteryReader.PHONE_ID, 400).filter { it.endMs >= since })
        val items = SessionsLogic.items(stored, points, nowMs, capacityMah(ctx)).filter { it.startMs >= since }
        val tempUnit = SettingsStore(ctx).current().tempUnit
        SessionsUi(nowMs, items.map { rowUi(it, points, tempUnit) }, SessionsLogic.week(items, nowMs))
    }

    suspend fun loadDetail(ctx: Context, id: String, nowMs: Long): SessionDetail? = withContext(Dispatchers.IO) {
        val startMs = id.drop(1).toLongOrNull() ?: return@withContext null
        val dao = BatteryDatabase.get(ctx).dao()
        val raw = Repository.get(ctx).rawReadings(BatteryReader.PHONE_ID, startMs - 2 * 3_600_000L)
        val points = readingPoints(raw)
        val capacity = capacityMah(ctx)
        val stored = storedRows(dao.sessions(BatteryReader.PHONE_ID, 400).filter { it.endMs >= startMs - 2 * 3_600_000L })
        val item = SessionsLogic.items(stored, points, nowMs, capacity).firstOrNull { it.id == id } ?: return@withContext null
        val charge = item.kind == SessionKind.CHARGE
        val window = points.filter { it.timestampMs in item.startMs..item.endMs }
        val split = SessionsLogic.split(points, item.startMs, item.endMs, charge)
        val stats = SessionsLogic.stats(sessionPoints(raw), item.startMs, item.endMs, charge)
        var apps: List<SessionAppUi>? = null
        var needAccess = false
        if (!charge) {
            if (UsageAccess.isGranted(ctx)) {
                val src = AppUsageSource(ctx)
                val totals = DrainMath.totals(window, SessionsLogic.DISCHARGE_GAP_MS)
                val est = AppUsageMath.estimate(src.foreground(item.startMs, item.endMs), totals, capacity)
                apps = est.apps.take(5).map {
                    SessionAppUi(src.label(it.pkg), "${AppsTabLogic.duration(it.foregroundMs)} on screen", AppsTabLogic.pct1(it.pct))
                }
            } else needAccess = true
        }
        SessionDetail(item, window, split, stats, capacity, SettingsStore(ctx).current().heatAlertC.toFloat(), apps, needAccess, capNote(item, capacity))
    }

    /** The line under a charge: whether it counts toward health, and why not. */
    private fun capNote(item: SessionItem, designMah: Double?): String? {
        if (item.kind != SessionKind.CHARGE) return null
        if (item.pct < MIN_HEALTH_GAIN) return "Too short for a capacity estimate: health uses charges of at least $MIN_HEALTH_GAIN%."
        val mah = item.mah ?: return "No charge amount was measured for this charge, so it does not count toward health."
        val cap = mah / (item.pct / 100.0)
        val share = designMah?.let { " (%.1f%% of %,.0f mAh)".format(java.util.Locale.ENGLISH, cap / it * 100, it) } ?: ""
        return "Counts toward health: this charge implies a capacity of %,.0f mAh$share.".format(java.util.Locale.ENGLISH, cap)
    }

    private const val MIN_HEALTH_GAIN = 60

    suspend fun loadWear(ctx: Context, nowMs: Long): WearData = withContext(Dispatchers.IO) {
        val stored = storedRows(BatteryDatabase.get(ctx).dao().sessions(BatteryReader.PHONE_ID, 400))
        val sessions = DrainMath.tidySessions(stored).filter { !it.ongoing }
            .map { WearSession(it.startMs, it.endMs, it.startLevel, it.endLevel, it.mah) }
        WearData(nowMs, sessions, capacityMah(ctx))
    }
}
