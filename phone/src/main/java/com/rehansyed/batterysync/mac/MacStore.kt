package com.rehansyed.batterysync.mac

import com.rehansyed.batterysync.data.BatteryDao
import com.rehansyed.batterysync.data.DeviceEntity
import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.MacDevice
import com.rehansyed.batterysync.shared.MacMerge
import com.rehansyed.batterysync.shared.MacSnapshot
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.ReadingStoreRule
import kotlinx.serialization.encodeToString

/** What one snapshot changed, for logs and tests. */
data class MacRecordResult(val macStored: Boolean, val merged: Int, val added: Int, val markedAway: Int)

/**
 * Applies a verified Mac snapshot to the device list and history (docs/mac-companion.md section 5): the Mac itself as `mac:<id>`,
 * devices both see merged into the phone's row by [MacMerge], devices only the Mac sees added as accessories. No schema change:
 * rows are the usual [DeviceEntity] and [ReadingEntity] with source [Source.MAC].
 */
class MacStore(private val dao: BatteryDao) {
    suspend fun record(snapshot: MacSnapshot, sentAtMs: Long, nowMs: Long): MacRecordResult {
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
                val state = MacMerge.macOnly(d, macAt) ?: continue
                seen += state.deviceId
                upsert(dao.device(state.deviceId), state)
                storeReading(state, macAt)
                added++
            } else {
                seen += row.deviceId
                val next = if (row.fromMac) MacMerge.macOnly(d, macAt, row.deviceId) ?: continue else MacMerge.merge(row, d, macAt)
                if (next == row) continue
                upsert(dao.device(row.deviceId), next, lastSeenMs = if (next.fromMac) next.timestampMs else null)
                if (next.fromMac) added++ else merged++
                if (MacMerge.shownChanged(row, next)) storeReading(next, macAt)
            }
        }

        // A device only the Mac saw and the Mac no longer lists is not connected any more (the last level stays, DESIGN.md stale family).
        for (s in known) {
            if (s.fromMac && !s.deviceId.startsWith(MacMerge.MAC_PREFIX) && s.deviceId !in seen && s.connected) {
                upsert(dao.device(s.deviceId), s.copy(connected = false), lastSeenMs = null)
                away++
            }
        }
        return MacRecordResult(macStored, merged, added, away)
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
