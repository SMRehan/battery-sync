package com.rehansyed.batterysync.data

import android.content.Context
import com.rehansyed.batterysync.mac.MacHistoryResult
import com.rehansyed.batterysync.mac.MacRecordResult
import com.rehansyed.batterysync.mac.MacStore
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.MacSnapshot
import com.rehansyed.batterysync.shared.BudParts
import com.rehansyed.batterysync.shared.BudsText
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DeviceLinks
import com.rehansyed.batterysync.shared.DeviceNaming
import com.rehansyed.batterysync.shared.FreshestReading
import com.rehansyed.batterysync.shared.HaFill
import com.rehansyed.batterysync.shared.ChargeSessionMeasurement
import com.rehansyed.batterysync.shared.HealthMethod
import com.rehansyed.batterysync.shared.HomeAssistant
import com.rehansyed.batterysync.shared.MacDevice
import com.rehansyed.batterysync.shared.MacHealth
import com.rehansyed.batterysync.shared.MacHistoryRecord
import com.rehansyed.batterysync.shared.MacMerge
import com.rehansyed.batterysync.shared.LevelPoint
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.RateEstimator
import com.rehansyed.batterysync.shared.RatePoint
import com.rehansyed.batterysync.shared.ReadingPoint
import com.rehansyed.batterysync.shared.ReadingStoreRule
import com.rehansyed.batterysync.shared.WatchBacklog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.encodeToString

/** Single entry point for storing and reading battery data. */
class Repository private constructor(context: Context) {
    private val dao = BatteryDatabase.get(context).dao()
    private val macHealth = MacHealthStore.get(context)

    /** Every visible row's latest state as stored: linked rows are still separate here ([devices] collapses them). */
    val rawDevices: Flow<List<BatteryState>> = dao.observeDevices().map { list ->
        list.mapNotNull { runCatching { Protocol.json.decodeFromString<BatteryState>(it.lastStateJson) }.getOrNull() }
    }

    /** Stored links, member id to lead id ([DeviceLinks]). */
    val links: Flow<Map<String, String>> = dao.observeLinks().map { l -> l.associate { it.deviceId to it.leadId } }

    /** The icons the user picked, by device id ([DeviceIcon]). */
    val icons: Flow<Map<String, String>> = dao.observeIcons().map { l -> l.associate { it.deviceId to it.icon } }

    /**
     * The device list the whole app shows (the Devices list, the notification, the watch, the Mac, history pickers): linked rows are one device,
     * the freshest reading wins, and each device carries its picked icon ([DeviceLinks.apply]).
     */
    val devices: Flow<List<BatteryState>> = combine(rawDevices, links, icons) { rows, l, i -> DeviceLinks.apply(rows, l, i) }

    /** "Looks like the same device": pairs of unlinked rows to offer to link, minus the ones the user turned down. */
    val suggestions: Flow<List<DeviceLinks.Suggestion>> =
        combine(rawDevices, links, dao.observeDismissed()) { rows, l, no -> DeviceLinks.suggestions(rows, l, no.toSet()) }

    /** The ids of the group [id] belongs to (the lead first): every row whose readings make up that device's history. */
    suspend fun groupIds(id: String): List<String> = DeviceLinks.membersOf(id, linkMap())

    private suspend fun linkMap(): Map<String, String> = dao.links().associate { it.deviceId to it.leadId }

    /** Links [id] to [target]: from now on they are one device (target's id, name and settings), with the freshest reading shown. */
    suspend fun linkDevices(id: String, target: String) {
        dao.replaceLinks(DeviceLinks.link(linkMap(), id, target).map { (m, lead) -> DeviceLinkEntity(m, lead) })
    }

    /** Takes [id] out of its group: it is a device of its own again. */
    suspend fun unlinkDevice(id: String) {
        dao.replaceLinks(DeviceLinks.unlink(linkMap(), id).map { (m, lead) -> DeviceLinkEntity(m, lead) })
    }

    /** "Not the same device": the pair is not suggested again. */
    suspend fun dismissSuggestion(s: DeviceLinks.Suggestion) = dao.dismiss(LinkDismissedEntity(s.pairKey))

    /** A row's id updated from [old] to [new]: its link and its picked icon follow it. */
    suspend fun renameDeviceId(old: String, new: String) = dao.renameLinkedId(old, new)

    /** The icon [id] shows: [icon] (null = the icon of its kind again). */
    suspend fun setIcon(id: String, icon: String?) {
        // A linked device is one: its icon is the lead's, so a pick on an older member row cannot linger under it.
        val ids = groupIds(id)
        ids.drop(1).forEach { dao.deleteIcon(it) }
        if (icon == null) dao.deleteIcon(ids.first()) else dao.setIcon(DeviceIconEntity(ids.first(), icon))
    }

    /** What widgets draw from: the stored devices allowed on widgets (a group follows its lead's switch), linked rows as one. */
    suspend fun widgetStates(): List<BatteryState> {
        val rows = dao.devices()
        val states = rows.mapNotNull(::decodeState)
        val allowed = rows.associate { it.id to it.showOnWidgets }
        return DeviceLinks.apply(states, linkMap(), dao.icons().associate { it.deviceId to it.icon }).filter { allowed[it.deviceId] != false }
    }

    suspend fun deviceSettings(id: String): DeviceEntity? = dao.device(id)

    /** Every visible device's latest state, once (the targets a Home Assistant sensor can be linked to). */
    suspend fun currentDevices(): List<BatteryState> = devices.first()

    /** Every stored visible row, linked or not, once. */
    suspend fun currentRawDevices(): List<BatteryState> = rawDevices.first()

    /** Stores [state] as the device's latest state and, if [storeReading], as a history row. */
    suspend fun record(
        state: BatteryState,
        source: Source,
        chargeCounterUah: Long? = null,
        screenOn: Boolean? = null,
        storeReading: Boolean = true,
        carryBuds: Boolean = false,
        /** Earbuds' per-part levels for the history row (Fast Pair readings); null for plain device-level rows. */
        parts: BudParts? = null,
        /** Timestamp of the history row when it is not the state's own (a collector reading taken now). */
        readingAtMs: Long? = null,
    ) {
        val existing = dao.device(state.deviceId)
        val incoming = state
        // The watch has two writers (Data Layer and Bluetooth): the freshest reading wins, never an older one over a newer one.
        val merged = if (state.deviceId == WATCH_ID) FreshestReading.merge(existing?.let(::decodeState), state)
        // Bluetooth readings never carry per-bud levels: keep the collector's while the buds stay connected.
        else if (carryBuds) existing?.let(::decodeState).let { old -> BudsText.carryOver(old, state).let { merged -> if (merged.leftLevel != null || merged.rightLevel != null || merged.caseLevel != null) merged.copy(partsAtMs = merged.partsAtMs ?: old?.partsAtMs) else merged } } else state
        // Writers that only know their own reading (the Bluetooth tracker) must not erase the newest linkless one.
        val stored = existing?.let(::decodeState)
        val readingAt = listOfNotNull(merged.readingAtMs, stored?.readingAtMs).maxOrNull()
        // The name follows the Bluetooth alias and is never replaced by a source that cannot read it (the watch row did its own above).
        val named = if (state.deviceId == WATCH_ID) merged else DeviceNaming.applyNames(stored, merged)
        val timed = if (readingAt != named.readingAtMs) named.copy(readingAtMs = readingAt) else named
        val rowAt = readingAtMs ?: incoming.timestampMs
        val state = withRate(timed, stored, listOf(RateEstimator.pointOf(rowAt, incoming.level, incoming.chargeState.name)))
        dao.upsertDevice(
            DeviceEntity(
                id = state.deviceId,
                name = state.name,
                kind = state.kind.name,
                lastStateJson = Protocol.json.encodeToString(state),
                lastSeenMs = if (state.connected) state.timestampMs else existing?.lastSeenMs ?: state.timestampMs,
                ratedHours = existing?.ratedHours,
                designCapacityMah = existing?.designCapacityMah,
                hidden = existing?.hidden ?: false,
                showOnWidgets = existing?.showOnWidgets ?: true,
                alertEnabled = existing?.alertEnabled ?: true,
                alertLevel = existing?.alertLevel,
            ),
        )
        // The watch reports a steady level every 15 minutes: keep one row per ReadingStoreRule (changes at once, otherwise
        // at most one identical row per 15 minutes), so the chart has no hole while the level stands still.
        val rowAtMs = readingAtMs ?: incoming.timestampMs
        if (storeReading && (source != Source.WATCH || watchRowDue(incoming, rowAtMs))) {
            dao.insertReading(
                ReadingEntity(
                    deviceId = incoming.deviceId,
                    timestampMs = rowAtMs,
                    level = incoming.level,
                    chargeState = incoming.chargeState.name,
                    currentMa = incoming.currentMa,
                    chargeCounterUah = chargeCounterUah,
                    voltageMv = incoming.voltageMv,
                    temperatureC = incoming.temperatureC,
                    screenOn = screenOn,
                    source = source.name,
                    leftLevel = parts?.left, rightLevel = parts?.right, caseLevel = parts?.case,
                    leftCharging = parts?.leftCharging, rightCharging = parts?.rightCharging, caseCharging = parts?.caseCharging,
                ),
            )
        }
    }

    /** When each device's rate was last computed (at most once a minute per device; in memory, so a restart recomputes). */
    private val rateComputedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * [state] with its estimated rate ([RateEstimator]) from the device's stored readings of the last hours plus [extra] (the reading being
     * recorded, not stored yet). Only for devices whose current nobody measures: not the phone or the watch, and not a state that carries a
     * real current. Between computations the stored estimate is carried over, since the writers (Bluetooth tracker, collector) know nothing of it.
     */
    private suspend fun withRate(state: BatteryState, stored: BatteryState?, extra: List<RatePoint>, nowMs: Long = System.currentTimeMillis()): BatteryState {
        if (state.deviceId == PHONE_ID || state.deviceId == WATCH_ID) return state
        if (state.currentMa != null && state.currentMa != 0) return state.copy(drainPctPerHour = null, rateAtMs = null)
        val last = rateComputedAt[state.deviceId]
        if (last != null && nowMs - last < RATE_EVERY_MS) {
            return if (state.drainPctPerHour != null || stored?.drainPctPerHour == null) state
            else state.copy(drainPctPerHour = stored.drainPctPerHour, rateEstimated = stored.rateEstimated, rateAtMs = stored.rateAtMs)
        }
        rateComputedAt[state.deviceId] = nowMs
        val points = dao.readingsSince(state.deviceId, nowMs - RateEstimator.LOOKBACK_MS).map { RateEstimator.pointOf(it.timestampMs, it.level, it.chargeState) } + extra
        val estimate = RateEstimator.estimate(points, nowMs)
        return state.copy(drainPctPerHour = estimate?.pctPerHour, rateEstimated = true, rateAtMs = estimate?.atMs)
    }

    /**
     * Refreshes the stored name of device [id] from the phone's Bluetooth view of it ([DeviceNaming]): the alias as the title and the
     * system name as the model, without a battery reading, so a bonded device that is not connected right now (or a rename in Android
     * settings) still shows its alias. [fromAlias] is whether an alias was readable. Never creates a row; the level, time and
     * connection of the stored state are left as they are.
     */
    suspend fun refreshBluetoothName(id: String, names: DeviceNaming.Names, fromAlias: Boolean) {
        val row = dao.device(id) ?: return
        val old = decodeState(row) ?: return
        val probe = old.copy(name = names.name, model = names.model, aliasFromBluetooth = if (fromAlias) true else null)
        val next = DeviceNaming.applyNames(old, probe)
        if (next.name == old.name && next.model == old.model && next.aliasFromBluetooth == old.aliasFromBluetooth) return
        dao.upsertDevice(row.copy(name = next.name, lastStateJson = Protocol.json.encodeToString(next)))
    }

    /** Whether a watch row for [state] at [atMs] should be stored: see [ReadingStoreRule] (the newest row within the window is the last one). */
    private suspend fun watchRowDue(state: BatteryState, atMs: Long): Boolean {
        val last = dao.readingsSince(state.deviceId, atMs - ReadingStoreRule.REPEAT_MS).lastOrNull()
        return ReadingStoreRule.shouldStore(last?.timestampMs, last?.level, last?.chargeState, state.level, state.chargeState.name, atMs)
    }

    /**
     * Stores readings the watch recorded while the phone was away ([WatchBacklog]) as watch history rows under their ORIGINAL
     * timestamps, in one transaction, skipping any timestamp already stored (a replayed batch, or a row the live report
     * stored). Backfilled points are history: this never touches the device's latest-state row and does not apply
     * [ReadingStoreRule]. Returns how many rows were inserted.
     */
    suspend fun backfillWatchReadings(points: List<ReadingPoint>, nowMs: Long = System.currentTimeMillis()): Int {
        val valid = WatchBacklog.valid(points, nowMs)
        if (valid.isEmpty()) return 0
        val existing = dao.readingTimesBetween(WATCH_ID, valid.first().timestampMs, valid.last().timestampMs).toSet()
        val rows = WatchBacklog.fresh(valid, existing, nowMs).map { p ->
            ReadingEntity(
                deviceId = WATCH_ID, timestampMs = p.timestampMs, level = p.level, chargeState = WatchBacklog.chargeStateName(p),
                temperatureC = p.temperatureC, screenOn = p.screenOn, source = Source.WATCH.name,
            )
        }
        if (rows.isNotEmpty()) dao.insertReadings(rows)
        return rows.size
    }

    /**
     * Applies a verified snapshot from the Mac companion ([MacStore]): the Mac itself as `mac:<id>`, devices both the phone and the Mac see
     * merged per value by [com.rehansyed.batterysync.shared.MacMerge], devices only the Mac sees added as accessories; history rows carry
     * source [Source.MAC]. [sentAtMs] is the frame's sentAtMs (the Mac's clock); readings are clamped to [nowMs].
     */
    suspend fun recordMacSnapshot(
        snapshot: MacSnapshot,
        sentAtMs: Long = System.currentTimeMillis(),
        nowMs: Long = System.currentTimeMillis(),
    ): MacRecordResult {
        val store = MacStore(dao)
        val r = store.record(snapshot, sentAtMs, nowMs)
        // A Mac that now sends a device with its address leaves the old address-less row behind: fold it into the addressed one.
        store.foldAddressless()
        // The Mac's cycles and health as of today, for its daily series (its history adds the days the phone was away).
        snapshot.mac?.let { MacMerge.macState(it, sentAtMs, nowMs) }?.let { s -> MacHealth.pointOf(s)?.let { macHealth.add(s.deviceId, listOf(it)) } }
        return r
    }

    /** Folds old address-less Mac rows into their addressed twins ([MacStore.foldAddressless]); a startup pass for rows made before the Mac fixed its list. */
    suspend fun foldAddresslessMacRows(): Int = MacStore(dao).foldAddressless()

    /**
     * Stores one page of the Mac's own history ([MacStore.recordHistory]): rows under their original times and the daily health
     * points. Throws when Room fails, so the caller keeps its cursor and fetches the page again next time.
     */
    suspend fun recordMacHistory(macId: String?, records: List<MacHistoryRecord>, nowMs: Long = System.currentTimeMillis()): MacHistoryResult {
        val r = MacStore(dao).recordHistory(macId, records, nowMs)
        if (macId != null) macHealth.add(MacMerge.macDeviceId(macId), r.health)
        return r
    }

    /**
     * Stores one Home Assistant sensor's poll: its current state on the device row [id] and its history [rows] under
     * their original times, skipping times already stored for that device. [id] is `ha:<entity_id>` (the sensor's own row), or the
     * id of a device battery-sync already has that the sensor is linked to (`phone`, `watch`, a Bluetooth address, `mac:<id>`): then
     * Home Assistant is a secondary source ([HaFill]). Its level is used only when the device's own reading is older than Home Assistant's by
     * more than 15 minutes, and only history points with no reading of the device's own within 15 minutes are stored. Per-device
     * settings are kept. [checkedAtMs] is when Home Assistant was read (for "checked" against "unchanged since"). Returns how many rows were inserted.
     */
    suspend fun recordHomeAssistant(
        id: String, name: String, level: HomeAssistant.HaState, charging: HomeAssistant.HaState?, rows: List<HomeAssistant.Row>,
        checkedAtMs: Long = System.currentTimeMillis(),
        /** The registry device's model of the sensor (its own row only): what the built-in spec lookup finds the rated figures by. */
        model: String? = null,
    ): Int {
        val existing = dao.device(id)
        val old = existing?.let(::decodeState)
        val linked = !HomeAssistant.isHaDevice(id)
        if (linked) {
            if (existing == null || old == null) return 0 // the linked device's row is gone: nothing to fill in
            val lv = HomeAssistant.level(level.state).takeIf { level.available }
            val at = level.readingAtMs
            if (lv != null && at != null) {
                HaFill.fill(old, lv, HomeAssistant.chargeState(charging), at, checkedAtMs)
                    ?.let { merged -> dao.upsertDevice(existing.copy(lastStateJson = Protocol.json.encodeToString(merged))) }
            }
        } else {
            // TODO(ha-power): when a power or current sensor of the same Home Assistant device is mapped (see HomeAssistant.chargingFor for the
            // way the charging sensor is matched), put its value in currentMa/voltageMv here: RateText then shows it as a real rate and
            // withRate below stands down. Nothing maps a power entity yet, so every Home Assistant rate is an estimate from level rows.
            val next = HomeAssistant.toState(id, name, level, charging, old, checkedAtMs, model)?.let { n ->
                withRate(n, old, rows.map { RatePoint(it.atMs, it.level, it.chargeState == ChargeState.CHARGING || it.chargeState == ChargeState.FULL) } +
                    RateEstimator.pointOf(n.timestampMs, n.level, n.chargeState.name))
            }
            // A reply older than what is stored (two syncs crossing) never overwrites the newer one.
            val state = if (next != null && old != null && next.connected && next.timestampMs < old.timestampMs) old else next
            if (state != null) {
                dao.upsertDevice(
                    DeviceEntity(
                        id = id, name = state.name, kind = state.kind.name,
                        lastStateJson = Protocol.json.encodeToString(state),
                        lastSeenMs = if (state.connected) state.timestampMs else existing?.lastSeenMs ?: state.timestampMs,
                        ratedHours = existing?.ratedHours, designCapacityMah = existing?.designCapacityMah,
                        // Widgets show at most four rows, for what is with you: a new Home Assistant device starts off them.
                        hidden = existing?.hidden ?: false, showOnWidgets = existing?.showOnWidgets ?: false,
                        alertEnabled = existing?.alertEnabled ?: true, alertLevel = existing?.alertLevel,
                    ),
                )
            }
        }
        // A linked device keeps its own readings: Home Assistant only adds points where the device has none within 15 minutes.
        val wanted = if (linked && rows.isNotEmpty()) {
            HaFill.gapRows(rows, dao.readingTimesExcludingSource(id, Source.HOME_ASSISTANT.name, rows.minOf { it.atMs } - HaFill.GAP_MS, rows.maxOf { it.atMs } + HaFill.GAP_MS))
        } else rows
        if (wanted.isEmpty()) return 0
        val stored = dao.readingTimesBetween(id, wanted.minOf { it.atMs }, wanted.maxOf { it.atMs }).toSet()
        val fresh = HomeAssistant.fresh(wanted, stored).map {
            ReadingEntity(deviceId = id, timestampMs = it.atMs, level = it.level, chargeState = it.chargeState.name, source = Source.HOME_ASSISTANT.name)
        }
        if (fresh.isNotEmpty()) dao.insertReadings(fresh)
        return fresh.size
    }

    /** The device's newest stored row, for [HomeAssistant.currentRows]. */
    suspend fun lastReading(deviceId: String): ReadingEntity? = dao.lastReading(deviceId)

    /**
     * A Home Assistant sensor was unticked or relinked: its `ha:` device row and history go; on a device battery-sync has itself,
     * only the rows Home Assistant added go (and the level Home Assistant supplied stays until the device's own next reading).
     */
    suspend fun forgetHomeAssistant(id: String) {
        dao.deleteReadingsFrom(id, Source.HOME_ASSISTANT.name)
        if (HomeAssistant.isHaDevice(id)) dao.deleteDevice(id)
    }

    /** The device's newest stored row that carries part levels, for the earbuds history dedupe. */
    suspend fun lastPartsReading(deviceId: String): ReadingEntity? = dao.lastPartsReading(deviceId)

    /** Marks a device as not connected, keeping its last level (DESIGN.md: stale family). */
    suspend fun markDisconnected(id: String, nowMs: Long) {
        val d = dao.device(id) ?: return
        val state = runCatching { Protocol.json.decodeFromString<BatteryState>(d.lastStateJson) }.getOrNull() ?: return
        if (!state.connected) return
        dao.upsertDevice(d.copy(lastStateJson = Protocol.json.encodeToString(state.copy(connected = false)), lastSeenMs = nowMs))
    }

    /** Earbuds connected again: per-bud levels from before are stale, so clear them until the next collector payload. */
    suspend fun budsReconnected(id: String) {
        val d = dao.device(id) ?: return
        val state = decodeState(d) ?: return
        if (state.kind != DeviceKind.EARBUDS || state.connected) return
        dao.upsertDevice(d.copy(lastStateJson = Protocol.json.encodeToString(BudsText.reconnected(state))))
    }

    private fun decodeState(d: DeviceEntity): BatteryState? =
        runCatching { Protocol.json.decodeFromString<BatteryState>(d.lastStateJson) }.getOrNull()

    suspend fun saveSession(session: ChargeSessionEntity) = dao.insertSession(session)

    suspend fun sessions(deviceId: String): List<ChargeSessionMeasurement> = dao.sessions(deviceId).map {
        ChargeSessionMeasurement(HealthMethod.valueOf(it.method), it.startLevel, it.endLevel, it.chargedMah, it.deepSleepFraction, it.endMs)
    }

    /** A device's readings from [sinceMs]; for a linked device the readings of every row of the group on one line. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeReadings(deviceId: String, sinceMs: Long): Flow<List<ReadingEntity>> =
        dao.observeLinks().map { l -> DeviceLinks.membersOf(deviceId, l.associate { it.deviceId to it.leadId }) }
            .distinctUntilChanged().flatMapLatest { ids -> if (ids.size == 1) dao.observeReadingsSince(ids.single(), sinceMs) else dao.observeReadingsSinceOf(ids, sinceMs) }

    /** Level history as prediction input (every row of a linked group, one line). */
    suspend fun levelPoints(deviceId: String, sinceMs: Long): List<LevelPoint> =
        readingsOf(deviceId, sinceMs).map { it.toLevelPoint() }

    private suspend fun readingsOf(deviceId: String, sinceMs: Long): List<ReadingEntity> {
        val ids = groupIds(deviceId)
        return if (ids.size == 1) dao.readingsSince(deviceId, sinceMs) else dao.readingsSinceOf(ids, sinceMs)
    }

    /** Alerts and tips that were shown, newest first (Alerts screen). */
    fun observeAlerts(limit: Int = 100): Flow<List<AlertEntity>> = dao.observeAlerts(limit)

    /** Keeps an alert or tip for the Alerts screen. [type]: low, alarm, heat, drain, silent or tip. */
    suspend fun addAlert(type: String, title: String, text: String, deviceId: String? = null, timeMs: Long = System.currentTimeMillis()) {
        dao.insertAlert(AlertEntity(timeMs = timeMs, type = type, title = title, text = text, deviceId = deviceId))
    }

    suspend fun lastAlert(type: String): AlertEntity? = dao.lastAlertOfType(type)

    suspend fun observeAlertsOnce(limit: Int = 200): List<AlertEntity> = dao.observeAlerts(limit).first()

    /** Stored readings of a device from [sinceMs], oldest first. */
    suspend fun rawReadings(deviceId: String, sinceMs: Long): List<ReadingEntity> = readingsOf(deviceId, sinceMs)

    /** Finished charge sessions, one per start (the two measurement methods share a start). */
    suspend fun chargeSessions(deviceId: String): List<ChargeSessionEntity> =
        dao.sessions(deviceId, 400).distinctBy { it.startMs }

    /** Deletes readings older than [keepDays] days; null keeps everything. */
    suspend fun prune(keepDays: Int? = 365, nowMs: Long = System.currentTimeMillis()) {
        if (keepDays != null) dao.pruneReadings(nowMs - keepDays * 24 * 3_600_000L)
    }

    /** Readings in pages of [pageSize], oldest first, for the CSV export. */
    suspend fun readingPage(afterId: Long, pageSize: Int = 2000): List<ReadingEntity> = dao.readingsAfter(afterId, pageSize)

    suspend fun allSessions(): List<ChargeSessionEntity> = dao.allSessions()

    /** "Delete all data": readings, charge sessions, predictions, alerts and per-device settings. App settings stay. */
    suspend fun deleteAllData() {
        dao.deleteAllReadings()
        dao.deleteAllSessions()
        dao.deleteAllPredictions()
        dao.deleteAllAlerts()
        dao.resetDeviceSettings()
        dao.deleteAllLinks()
        dao.deleteAllIcons()
        dao.deleteAllDismissed()
    }

    companion object {
        /** The watch's device row: written by the Data Layer listener and by the Bluetooth tracker. */
        const val WATCH_ID = "watch"
        private const val PHONE_ID = "phone"

        /** A device's estimated rate is recomputed at most this often. */
        private const val RATE_EVERY_MS = 60_000L

        @Volatile private var instance: Repository? = null
        fun get(context: Context): Repository = instance ?: synchronized(this) {
            instance ?: Repository(context.applicationContext).also { instance = it }
        }
    }
}

/** Hour of week, Monday 00:00 local = 0. */
fun hourOfWeek(timestampMs: Long, zone: ZoneId = ZoneId.systemDefault()): Int {
    val t = Instant.ofEpochMilli(timestampMs).atZone(zone)
    return (t.dayOfWeek.value - 1) * 24 + t.hour
}

fun ReadingEntity.toLevelPoint() = LevelPoint(
    timestampMs = timestampMs,
    level = level,
    charging = chargeState == "CHARGING" || chargeState == "FULL",
    hourOfWeek = hourOfWeek(timestampMs),
)
