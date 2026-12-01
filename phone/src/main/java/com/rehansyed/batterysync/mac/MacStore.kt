package com.rehansyed.batterysync.mac

import com.rehansyed.batterysync.data.BatteryDao
import com.rehansyed.batterysync.data.DeviceEntity
import com.rehansyed.batterysync.data.DeviceLinkEntity
import com.rehansyed.batterysync.shared.DeviceLinks
import com.rehansyed.batterysync.shared.MacFold
import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.MacDevice
import com.rehansyed.batterysync.shared.MacHealth
import com.rehansyed.batterysync.shared.MacHealthPoint
import com.rehansyed.batterysync.shared.MacHistory
import com.rehansyed.batterysync.shared.MacHistoryRecord
import com.rehansyed.batterysync.shared.MacMerge
import com.rehansyed.batterysync.shared.MacSnapshot
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.ReadingStoreRule
import kotlinx.serialization.encodeToString

/** What one snapshot changed, for logs and tests. */
data class MacRecordResult(val macStored: Boolean, val merged: Int, val added: Int, val markedAway: Int)

/** What one history page added: rows for the Mac itself and for its devices, and its daily health points (kept outside Room). */
data class MacHistoryResult(val macRows: Int, val deviceRows: Int, val health: List<MacHealthPoint>)

/**
 * Applies a verified Mac snapshot to the device list and history (docs/mac-companion.md section 5): the Mac itself as `mac:<id>`,
 * devices both see merged into the phone's row by [MacMerge], devices only the Mac sees added as accessories. No schema change:
 * rows are the usual [DeviceEntity] and [ReadingEntity] with source [Source.MAC].
 */
class MacStore(private val dao: BatteryDao) {
    suspend fun record(snapshot: MacSnapshot, sentAtMs: Long, nowMs: Long): MacRecordResult {
        // The Mac this snapshot came from, so several Macs can take part in one row (docs/mac-companion.md "Several Macs").
        val mac = snapshot.mac?.let { info ->
            info.id?.takeIf { it.isNotBlank() }?.let { id -> MacMerge.MacId(id, info.name?.takeIf { it.isNotBlank() } ?: info.model ?: "Mac", MacMerge.isDesktop(info)) }
        }
        var macStored = false
        var merged = 0
        var added = 0
        var away = 0

        snapshot.mac?.let { info ->
            MacMerge.macState(info, sentAtMs, nowMs)?.let { state ->
                val existing = dao.device(state.deviceId)
                upsert(existing, state)
                val last = dao.readingsSince(state.deviceId, state.timestampMs - ReadingStoreRule.REPEAT_MS).lastOrNull()
                if (ReadingStoreRule.shouldStore(last?.timestampMs, last?.level, last?.chargeState, state.level, state.chargeState.name, state.timestampMs)) {
                    dao.insertReading(
                        ReadingEntity(
                            deviceId = state.deviceId, timestampMs = state.timestampMs, level = state.level, chargeState = state.chargeState.name,
                            currentMa = state.currentMa, voltageMv = state.voltageMv, temperatureC = state.temperatureC, source = Source.MAC.name,
                        ),
                    )
                }
                macStored = true
            }
        }

        val known = dao.devices().mapNotNull(::decode)
        val seen = HashSet<String>()
        for (d in snapshot.devices) {
            if (!MacMerge.hasValues(d)) continue
            val macAt = MacMerge.readingAt(d, sentAtMs, nowMs)
            val row = MacMerge.match(d, known) ?: hiddenRow(d)
            if (row == null) {
                val state = MacMerge.macOnly(d, macAt, mac = mac) ?: continue
                seen += state.deviceId
                upsert(dao.device(state.deviceId), state)
                storeReading(state, macAt)
                added++
            } else {
                seen += row.deviceId
                val next = when {
                    !row.fromMac -> MacMerge.merge(row, d, macAt, mac = mac)
                    mac != null -> MacMerge.mergeMacOnly(row, d, macAt, mac)
                    else -> MacMerge.macOnly(d, macAt, row.deviceId) ?: continue
                }
                if (next == row) continue
                upsert(dao.device(row.deviceId), next, lastSeenMs = if (next.fromMac) next.timestampMs else null)
                if (next.fromMac) added++ else merged++
                if (MacMerge.shownChanged(row, next)) storeReading(next, macAt)
            }
        }

        // A device only the Mac saw and the Mac no longer lists is not connected any more (the last level stays, DESIGN.md stale family).
        // With several Macs only the last one that listed it can say so: another Mac that still lists it takes the row over.
        for (s in known) {
            if (s.deviceId in seen || s.deviceId.startsWith(MacMerge.MAC_PREFIX)) continue
            if (mac == null) {
                if (s.fromMac && s.connected) { upsert(dao.device(s.deviceId), s.copy(connected = false), lastSeenMs = null); away++ }
                continue
            }
            if (s.fromMac && s.viaMacId != null && s.viaMacId != mac.id && s.alsoMacs?.containsKey(mac.id) != true) continue // another Mac's
            if (!s.fromMac && s.alsoMacs?.containsKey(mac.id) != true) continue
            val (next, stillSeen) = MacMerge.lostBy(s, mac.id)
            val gone = s.fromMac && !stillSeen && s.connected
            val final = if (gone) next.copy(connected = false) else next
            if (final != s) upsert(dao.device(s.deviceId), final, lastSeenMs = null)
            if (gone) away++
        }
        return MacRecordResult(macStored, merged, added, away)
    }

    /**
     * Stores one page of the Mac's history (docs/mac-companion.md section 4b) under the records' own times, source [Source.MAC]:
     * - the Mac's battery as rows of `mac:<macId>`, skipping a record that repeats a row already there (the same reading stored from a
     *   snapshot a moment later, [MacHistory.sameReading]);
     * - a device's levels on its row (matched like a snapshot device; a device with no row is skipped, nothing is added to the list):
     *   on a device only the Mac sees, every record not already there; on one the phone keeps itself, only where the phone has no
     *   reading of its own nearby ([MacHistory.fillsGap]), so the Mac fills gaps and never doubles the phone's line;
     * - health records are returned as points for the daily series.
     * The Mac's rows need its device row (made by the first snapshot); without [macId] they are skipped.
     */
    suspend fun recordHistory(macId: String?, records: List<MacHistoryRecord>, nowMs: Long): MacHistoryResult {
        val valid = MacHistory.valid(records, nowMs)
        if (valid.isEmpty()) return MacHistoryResult(0, 0, emptyList())
        val rows = ArrayList<ReadingEntity>()

        val macRecs = valid.filter { it.k == MacHistory.KIND_MAC }
        val macId2 = macId?.takeIf { it.isNotBlank() }?.let(MacMerge::macDeviceId)
        if (macId2 != null && macRecs.isNotEmpty() && dao.device(macId2) != null) {
            val near = dao.readingsBetween(macId2, macRecs.first().t - MacHistory.SAME_READING_MS, macRecs.last().t + MacHistory.SAME_READING_MS)
            for (r in macRecs) {
                val level = r.level ?: continue
                val cs = MacHistory.chargeStateName(r)
                if (near.any { MacHistory.sameReading(r.t, level, cs, it.timestampMs, it.level, it.chargeState) }) continue
                rows += ReadingEntity(
                    deviceId = macId2, timestampMs = r.t, level = level, chargeState = cs, temperatureC = r.tempC,
                    currentMa = r.currentMa, voltageMv = r.voltageMv, source = Source.MAC.name,
                )
            }
        }
        val macRows = rows.size

        val devRecs = valid.filter { it.k == MacHistory.KIND_DEVICE }
        if (devRecs.isNotEmpty()) {
            val known = dao.devices().mapNotNull(::decode)
            val groups = LinkedHashMap<String, Pair<BatteryState, MutableList<MacHistoryRecord>>>()
            for (r in devRecs) {
                val d = MacHistory.asDevice(r)
                val row = MacMerge.match(d, known) ?: hiddenRow(d) ?: known.firstOrNull { it.fromMac && it.deviceId == MacMerge.accessoryId(d) } ?: continue
                groups.getOrPut(row.deviceId) { row to ArrayList() }.second += r
            }
            for ((id, pair) in groups) {
                val (row, recs) = pair
                val near = dao.readingsBetween(id, recs.first().t - MacHistory.GAP_MS, recs.last().t + MacHistory.GAP_MS)
                val own = near.filter { it.source != Source.MAC.name }.map { it.timestampMs }
                for (r in recs) {
                    val level = MacHistory.levelOf(r) ?: continue
                    if (near.any { MacHistory.sameReading(r.t, level, ChargeState.UNKNOWN.name, it.timestampMs, it.level, it.chargeState) }) continue
                    if (!row.fromMac && !MacHistory.fillsGap(r.t, own)) continue
                    rows += ReadingEntity(
                        deviceId = id, timestampMs = r.t, level = level, chargeState = ChargeState.UNKNOWN.name, source = Source.MAC.name,
                        leftLevel = r.left?.coerceIn(0, 100), rightLevel = r.right?.coerceIn(0, 100), caseLevel = r.case?.coerceIn(0, 100),
                    )
                }
            }
        }
        if (rows.isNotEmpty()) dao.insertReadings(rows)
        return MacHistoryResult(macRows, rows.size - macRows, valid.mapNotNull(MacHealth::pointOf))
    }

    /**
     * Folds the address-less rows an older Mac build left behind (`macdev:<name>|<KIND>`) into the addressed row the same Mac sends now
     * ([MacFold]): the readings move onto the addressed row, which keeps its own state and takes the old row's settings where it has none,
     * a link the user made follows, and the old row is deleted. Runs at start and after every Mac snapshot; a pass with nothing to fold
     * changes nothing. Returns how many rows folded.
     */
    suspend fun foldAddressless(): Int {
        val states = dao.devices().mapNotNull(::decode)
        var links = dao.links().associate { it.deviceId to it.leadId }
        var folded = 0
        for (f in MacFold.plan(states)) {
            val from = dao.device(f.fromId) ?: continue
            val to = dao.device(f.intoId) ?: continue
            links = DeviceLinks.replaceRow(links, f.fromId, f.intoId)
            val target = to.copy(
                ratedHours = to.ratedHours ?: from.ratedHours, designCapacityMah = to.designCapacityMah ?: from.designCapacityMah,
                alertLevel = to.alertLevel ?: from.alertLevel, alertEnabled = to.alertEnabled && from.alertEnabled,
            )
            dao.foldRow(f.fromId, f.intoId, target, links.map { (m, lead) -> DeviceLinkEntity(m, lead) })
            folded++
        }
        return folded
    }

    /** A row the user hid is not in the visible list but must still absorb the Mac's reading instead of being added a second time. */
    private suspend fun hiddenRow(d: MacDevice): BatteryState? {
        val id = MacMerge.normalizeAddress(d.addr) ?: return null
        return dao.device(id)?.let(::decode)?.takeIf(MacMerge::isMergeCandidate)
    }

    private suspend fun storeReading(state: BatteryState, atMs: Long) {
        dao.insertReading(
            ReadingEntity(
                deviceId = state.deviceId, timestampMs = atMs, level = state.level, chargeState = state.chargeState.name, source = Source.MAC.name,
                leftLevel = state.leftLevel, rightLevel = state.rightLevel, caseLevel = state.caseLevel,
                leftCharging = state.leftCharging, rightCharging = state.rightCharging, caseCharging = state.caseCharging,
            ),
        )
    }

    private suspend fun upsert(existing: DeviceEntity?, state: BatteryState, lastSeenMs: Long? = state.timestampMs) {
        dao.upsertDevice(
            DeviceEntity(
                id = state.deviceId, name = state.name, kind = state.kind.name,
                lastStateJson = Protocol.json.encodeToString(state),
                lastSeenMs = lastSeenMs ?: existing?.lastSeenMs ?: state.timestampMs,
                ratedHours = existing?.ratedHours, designCapacityMah = existing?.designCapacityMah,
                hidden = existing?.hidden ?: false, showOnWidgets = existing?.showOnWidgets ?: true,
                alertEnabled = existing?.alertEnabled ?: true, alertLevel = existing?.alertLevel,
            ),
        )
    }

    private fun decode(d: DeviceEntity): BatteryState? =
        runCatching { Protocol.json.decodeFromString<BatteryState>(d.lastStateJson) }.getOrNull()
}
