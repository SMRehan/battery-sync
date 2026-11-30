package com.rehansyed.batterysync.mac

import com.rehansyed.batterysync.data.BatteryDao
import com.rehansyed.batterysync.data.DeviceEntity
import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.MacBattery
import com.rehansyed.batterysync.shared.MacDevice
import com.rehansyed.batterysync.shared.MacInfo
import com.rehansyed.batterysync.shared.MacSnapshot
import com.rehansyed.batterysync.shared.PhoneSnapshot
import com.rehansyed.batterysync.shared.Protocol
import com.rehansyed.batterysync.shared.SourceGroups
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** Two Macs recording into one device list: attribution on the rows, the freshest per value, "also seen by", and the grouping on top. */
class MacStoreManyTest {
    private val devices = LinkedHashMap<String, DeviceEntity>()
    private val readings = ArrayList<ReadingEntity>()
    private val dao: BatteryDao = Proxy.newProxyInstance(BatteryDao::class.java.classLoader, arrayOf(BatteryDao::class.java)) { _, m, a ->
        when (m.name) {
            "device" -> devices[a[0] as String]
            "devices" -> devices.values.filter { !it.hidden }
            "upsertDevice" -> { val d = a[0] as DeviceEntity; devices[d.id] = d; Unit }
            "insertReading" -> { readings += a[0] as ReadingEntity; Unit }
            "readingsSince" -> readings.filter { it.deviceId == a[0] && it.timestampMs >= (a[1] as Long) }.sortedBy { it.timestampMs }
            else -> error("unexpected dao call ${m.name}")
        }
    } as BatteryDao
    private val store = MacStore(dao)
    private val t0 = 1_800_000_000_000L
    private val addr = "02:00:5E:10:00:01"
    private val kb = "02:00:5E:10:00:0A"

    private fun state(id: String): BatteryState = Protocol.json.decodeFromString(devices.getValue(id).lastStateJson)
    private fun put(s: BatteryState) { devices[s.deviceId] = DeviceEntity(s.deviceId, s.name, s.kind.name, Protocol.json.encodeToString(s), s.timestampMs) }
    private val mbp = MacInfo(id = "mbp", name = "MacBook Pro", model = "Mac14,9", battery = MacBattery(level = 76, charging = false, external = false))
    private val mini = MacInfo(id = "mini", name = "Mac mini", model = "Macmini9,1")
    private fun dev(a: String, name: String, level: Int, at: Long) = MacDevice(addr = a, name = name, kind = "OTHER", level = level, readingAtMs = at)
    private fun rec(info: MacInfo, at: Long, vararg d: MacDevice) = runBlocking { store.record(MacSnapshot(1, info, d.toList()), at, at) }
    private fun all(): List<BatteryState> = devices.values.map { Protocol.json.decodeFromString(it.lastStateJson) }

    @Test fun eachMacRowAndDeviceNamesItsMac() {
        rec(mbp, t0, dev(kb, "Keychron K6", 64, t0))
        rec(mini, t0, dev("02:00:5E:10:00:0B", "Magic Trackpad", 71, t0))
        assertEquals("mbp", state("mac:mbp").viaMacId); assertEquals("MacBook Pro", state("mac:mbp").viaMacName)
        assertNull(devices["mac:mini"]) // a Mac without a battery has no row of its own
        assertEquals("mbp", state(kb).viaMacId)
        val t = state("02:00:5E:10:00:0B")
        assertEquals("mini", t.viaMacId); assertEquals(true, t.viaMacDesktop); assertEquals("mac:mini", t.valueSources!!["level"])
    }

    @Test fun aDeviceBothMacsSeeKeepsTheFreshestAndNotesTheOther() {
        rec(mbp, t0, dev(kb, "Keychron K6", 64, t0))
        rec(mini, t0 + 10_000, dev(kb, "Keychron K6", 60, t0 + 10_000))
        var s = state(kb)
        assertEquals(64, s.level); assertEquals("mbp", s.viaMacId); assertEquals(mapOf("mini" to "Mac mini"), s.alsoMacs)
        rec(mini, t0 + 120_000, dev(kb, "Keychron K6", 58, t0 + 120_000))
        s = state(kb)
        assertEquals(58, s.level); assertEquals("mini", s.viaMacId); assertEquals(mapOf("mbp" to "MacBook Pro"), s.alsoMacs)
        // The MacBook stops listing it: it is no longer "also".
        rec(mbp, t0 + 130_000)
        s = state(kb)
        assertEquals("mini", s.viaMacId); assertNull(s.alsoMacs)
        assertTrue(s.connected)
    }

    @Test fun aDeviceOnlyOneMacSawIsNotMarkedAwayWhileAnotherStillSeesIt() {
        rec(mbp, t0, dev(kb, "Keychron K6", 64, t0))
        rec(mini, t0 + 5_000, dev(kb, "Keychron K6", 60, t0 + 5_000))
        rec(mbp, t0 + 60_000) // the supplier stops listing it, the mini still does
        assertTrue(state(kb).connected)
        rec(mini, t0 + 120_000) // nobody lists it now
        assertFalse(state(kb).connected)
    }

    @Test fun aPhoneDeviceBothMacsSeeIsGroupedUnderTheFreshestSourceWithTheOthersNoted() {
        put(BatteryState(deviceId = addr, name = "Buds", kind = DeviceKind.EARBUDS, level = 50, chargeState = ChargeState.UNKNOWN, connected = true, timestampMs = t0))
        rec(mbp, t0 + 5_000, dev(addr, "Buds", 52, t0 + 5_000))
        rec(mini, t0 + 6_000, dev(addr, "Buds", 53, t0 + 6_000))
        val s = state(addr)
        assertEquals(50, s.level) // the phone's own reading is within 30 s of both Macs
        assertEquals(setOf("mbp", "mini"), s.alsoMacs!!.keys)
        val groups = SourceGroups.group(
            all(), t0 + 10_000,
            listOf(SourceGroups.MacHead("mbp", "MacBook Pro", lastSyncMs = t0 + 5_000), SourceGroups.MacHead("mini", "Mac mini", desktop = true, lastSyncMs = t0 + 6_000)),
        )
        assertEquals(listOf("phone", "mac:mbp", "mac:mini"), groups.map { it.id })
        assertEquals("also seen by MacBook Pro and Mac mini", groups[0].rows.single { it.id == addr }.note)
        assertEquals("No battery · reports 1 device", groups[2].rows.single().emptyText)
    }

    @Test fun theSnapshotForEachMacLeavesOutItsOwnRows() {
        rec(mbp, t0, dev(kb, "Keychron K6", 64, t0))
        rec(mini, t0, dev("02:00:5E:10:00:0B", "Magic Trackpad", 71, t0))
        val states = all() + BatteryState(deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = 80, chargeState = ChargeState.DISCHARGING, timestampMs = t0)
        fun macOf(s: BatteryState) = s.viaMacId?.let { PhoneSnapshot.MacRef(it, s.viaMacName ?: "Mac") }
        val toMbp = PhoneSnapshot.build(states, t0, recipientMacId = "mbp", macOf = ::macOf).devices.map { it.id }.toSet()
        val toMini = PhoneSnapshot.build(states, t0, recipientMacId = "mini", macOf = ::macOf).devices.map { it.id }.toSet()
        assertEquals(setOf("02:00:5E:10:00:0B"), toMbp)
        assertEquals(setOf("mac:mbp", kb), toMini)
    }
}
