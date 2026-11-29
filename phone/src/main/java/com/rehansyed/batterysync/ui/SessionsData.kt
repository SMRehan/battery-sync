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
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeTotals
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DeviceSessions
import com.rehansyed.batterysync.shared.HistoryChartMath
import com.rehansyed.batterysync.shared.SessionReading
import com.rehansyed.batterysync.shared.SessionSubject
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal const val SESSION_LIST_DAYS = 14
private const val DAY_MS = 24 * 3_600_000L

/** One row of the Sessions list with its text already worked out. */
internal data class SessionRowUi(
    val item: SessionItem, val title: String, val sub: String, val delta: String, val whenText: String,
    /** Navigation id for the session page: the phone's "c<start>", or "c<start>@<subject key>" for another device or earbuds part. */
    val openId: String = item.id,
)

/** The charges of one device (or one earbuds part) with the totals over the list window, for the Sessions page and the device pages. */
internal data class SubjectCharges(val subject: SessionSubject, val label: String, val rows: List<SessionRowUi>, val totals: ChargeTotals, val nowMs: Long)

/** How far back the charge lists of watches and Bluetooth devices look. */
internal const val DEVICE_SESSION_DAYS = 30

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
    /** Name of the device or part for a session that is not the phone's; null for the phone. */
    val subjectName: String? = null,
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

    fun sessionReadings(rows: List<ReadingEntity>): List<SessionReading> = rows.map {
        SessionReading(it.timestampMs, it.level, isCharging(it.chargeState), it.leftLevel, it.rightLevel, it.caseLevel,
            it.leftCharging, it.rightCharging, it.caseCharging)
    }

    private fun subjectLabel(subject: SessionSubject, deviceName: String): String =
        subject.part?.let { "$deviceName ${it.label.lowercase()}" } ?: deviceName

    private fun deviceRowUi(item: SessionItem, subject: SessionSubject, nowMs: Long, longWhen: Boolean) = SessionRowUi(
        item, SessionsLogic.title(item), DeviceSessions.subLine(item), SessionsLogic.deltaText(item),
        if (longWhen) sessionWhen(item.startMs, nowMs) else clock(item.startMs), item.id + "@" + subject.key,
    )

    private suspend fun deviceReadings(ctx: Context, deviceId: String, sinceMs: Long): List<SessionReading> =
        sessionReadings(Repository.get(ctx).rawReadings(deviceId, sinceMs))

    /**
     * Charge sessions of one device, built from its stored readings (so rows backfilled from the watch's offline backlog
     * count): one entry for a whole device, or one per earbuds part that has levels. Newest first in each.
     */
    suspend fun loadDeviceCharges(ctx: Context, deviceId: String, name: String, kind: DeviceKind, nowMs: Long, longWhen: Boolean): List<SubjectCharges> =
        withContext(Dispatchers.IO) {
            val since = nowMs - DEVICE_SESSION_DAYS * DAY_MS
            val readings = deviceReadings(ctx, deviceId, since - DeviceSessions.HOLE_MS)
            DeviceSessions.subjects(deviceId, HistoryChartMath.isBluetooth(kind), readings).map { subject ->
                val items = DeviceSessions.charges(subject, readings, nowMs).filter { it.endMs >= since }
                SubjectCharges(subject, subjectLabel(subject, name), items.map { deviceRowUi(it, subject, nowMs, longWhen) }, DeviceSessions.totals(items, since), nowMs)
            }
        }

    /** Charges of every device but the phone for the Sessions page; a subject with no charges is kept only for the watch. */
    suspend fun loadOtherCharges(ctx: Context, devices: List<BatteryState>, nowMs: Long): List<SubjectCharges> =
        devices.filter { it.deviceId != BatteryReader.PHONE_ID }.flatMap { d ->
            loadDeviceCharges(ctx, d.deviceId, d.name, d.kind, nowMs, longWhen = false)
                .filter { it.rows.isNotEmpty() || d.kind == DeviceKind.WATCH }
        }

    private suspend fun loadDeviceDetail(ctx: Context, head: String, startMs: Long, subject: SessionSubject, nowMs: Long): SessionDetail? {
        val readings = deviceReadings(ctx, subject.deviceId, startMs - 2 * DeviceSessions.HOLE_MS)
        val item = DeviceSessions.charges(subject, readings, nowMs).firstOrNull { it.id == head } ?: return null
        val window = DeviceSessions.points(subject, readings).filter { it.timestampMs in item.startMs..item.endMs }
        val name = Repository.get(ctx).devices.first().firstOrNull { it.deviceId == subject.deviceId }?.name ?: subject.deviceId
        return SessionDetail(
            item, window, ScreenSplit(0, 0, 0.0, 0.0, false), SessionStats(null, null, null, null),
            capacityMah = null, heatC = 0f, apps = null, appsNeedAccess = false, capNote = null, subjectName = subjectLabel(subject, name),
        )
    }

    suspend fun loadDetail(ctx: Context, id: String, nowMs: Long): SessionDetail? = withContext(Dispatchers.IO) {
        val head = id.substringBefore('@')
        val startMs = head.drop(1).toLongOrNull() ?: return@withContext null
        id.substringAfter('@', "").takeIf { it.isNotEmpty() }?.let {
            return@withContext loadDeviceDetail(ctx, head, startMs, SessionSubject.parse(it), nowMs)
        }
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
