package com.rehansyed.batterysync.mac

import com.rehansyed.batterysync.data.BatteryDao
import com.rehansyed.batterysync.data.DeviceEntity
import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.MacBattery
import com.rehansyed.batterysync.shared.MacDevice
import com.rehansyed.batterysync.shared.MacInfo
import com.rehansyed.batterysync.shared.MacSnapshot
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** MacStore against an in-memory stand-in for the DAO methods it uses (no Room here). */
class MacStoreTest {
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

    private fun state(id: String): BatteryState = Protocol.json.decodeFromString(devices.getValue(id).lastStateJson)
    private fun put(s: BatteryState, hidden: Boolean = false) {
        devices[s.deviceId] = DeviceEntity(s.deviceId, s.name, s.kind.name, Protocol.json.encodeToString(s), s.timestampMs, ratedHours = 5.0, hidden = hidden)
    }
    private fun snap(battery: MacBattery? = MacBattery(level = 81, charging = false, external = false), vararg d: MacDevice) =
        MacSnapshot(1, MacInfo(id = "m1", name = "MacBook Pro", battery = battery), d.toList())
    private fun run(s: MacSnapshot, at: Long) = runBlocking { store.record(s, at, at) }

    @Test fun theMacItselfIsStoredWithHistory() {
        val r = run(snap(), t0)
        assertTrue(r.macStored)
        val s = state("mac:m1")
        assertEquals(DeviceKind.LAPTOP, s.kind); assertEquals(81, s.level); assertEquals(ChargeState.DISCHARGING, s.chargeState)
        assertEquals(1, readings.size); assertEquals(Source.MAC.name, readings[0].source)
        // The same reading a minute later is not stored again; a changed level is; the identical one after 15 minutes is.
        run(snap(), t0 + 60_000); assertEquals(1, readings.size)
        run(snap(MacBattery(level = 80, charging = false, external = false)), t0 + 120_000); assertEquals(2, readings.size)
        run(snap(MacBattery(level = 80, charging = false, external = false)), t0 + 120_000 + 15 * 60_000); assertEquals(3, readings.size)
    }

    @Test fun macSettingsSurviveAnUpdate() {
        run(snap(), t0)
        devices["mac:m1"] = devices.getValue("mac:m1").copy(ratedHours = 12.0, alertLevel = 9)
        run(snap(MacBattery(level = 70)), t0 + 60_000)
        assertEquals(12.0, devices.getValue("mac:m1").ratedHours!!, 0.0); assertEquals(9, devices.getValue("mac:m1").alertLevel)
    }

    @Test fun aDeviceOnlyTheMacSeesIsAddedAsAnAccessory() {
        val r = run(snap(null, MacDevice(addr = "02-00-5e-10-00-01", name = "Buds", kind = "EARBUDS", level = 60, left = 60, case = 90)), t0)
        assertEquals(1, r.added)
        val s = state(addr)
        assertTrue(s.fromMac); assertEquals(DeviceKind.EARBUDS, s.kind); assertEquals(60, s.level); assertEquals(90, s.caseLevel); assertTrue(s.connected)
        assertEquals(1, readings.size); assertEquals(addr, readings[0].deviceId); assertEquals(90, readings[0].caseLevel); assertEquals(Source.MAC.name, readings[0].source)
        // Unchanged values: the row is refreshed but no new history row.
        run(snap(null, MacDevice(addr = addr, name = "Buds", kind = "EARBUDS", level = 60, left = 60, case = 90)), t0 + 60_000)
        assertEquals(1, readings.size)
        // The Mac stops listing it: not connected any more, last level kept.
        val r2 = run(snap(null), t0 + 120_000)
        assertEquals(1, r2.markedAway)
        assertFalse(state(addr).connected); assertEquals(60, state(addr).level)
    }

    @Test fun aDeviceBothSeeKeepsThePhonesRowAndSettings() {
        put(BatteryState(deviceId = addr, name = "Pixel Buds", kind = DeviceKind.EARBUDS, level = 80, chargeState = ChargeState.UNKNOWN,
            connected = true, timestampMs = t0, leftLevel = 80, rightLevel = 82, partsAtMs = t0, leftSeenMs = t0, rightSeenMs = t0))
        val r = run(snap(null, MacDevice(addr = addr, name = "Pixel Buds Pro 2", kind = "EARBUDS", left = 70, right = 70, case = 88, readingAtMs = t0 + 5_000)), t0 + 5_000)
        assertEquals(1, r.merged)
        val s = state(addr)
        assertEquals("Pixel Buds", s.name); assertFalse(s.fromMac)
        assertEquals(80, s.leftLevel); assertEquals(82, s.rightLevel) // Mac only 5 s newer
        assertEquals(88, s.caseLevel); assertEquals("mac", s.valueSources!!["case"])
        assertEquals(5.0, devices.getValue(addr).ratedHours!!, 0.0)
        assertEquals(1, readings.size) // the case changed a shown value
        assertEquals(88, readings[0].caseLevel); assertEquals(Source.MAC.name, readings[0].source); assertEquals(t0 + 5_000, readings[0].timestampMs)
        // Same snapshot content again: nothing changed, nothing stored.
        run(snap(null, MacDevice(addr = addr, name = "Pixel Buds Pro 2", kind = "EARBUDS", left = 70, right = 70, case = 88, readingAtMs = t0 + 5_000)), t0 + 6_000)
        assertEquals(1, readings.size)
    }

    @Test fun aMergeThatChangesNothingShownStoresNothing() {
        put(BatteryState(deviceId = addr, name = "Buds", kind = DeviceKind.EARBUDS, level = 80, chargeState = ChargeState.UNKNOWN, connected = true, timestampMs = t0))
        run(snap(null, MacDevice(addr = addr, name = "Buds", kind = "EARBUDS", level = 50, readingAtMs = t0 - 60_000)), t0)
        assertEquals(80, state(addr).level); assertEquals(0, readings.size)
    }

    @Test fun aHiddenDeviceStillAbsorbsTheMacInsteadOfBeingAddedTwice() {
        put(BatteryState(deviceId = addr, name = "Buds", kind = DeviceKind.EARBUDS, level = 80, chargeState = ChargeState.UNKNOWN, connected = false, timestampMs = t0), hidden = true)
        run(snap(null, MacDevice(addr = addr, name = "Buds", kind = "EARBUDS", level = 50, readingAtMs = t0 + 10 * 60_000)), t0 + 10 * 60_000)
        assertEquals(50, state(addr).level); assertTrue(devices.getValue(addr).hidden)
        assertEquals(1, devices.size)
    }

    @Test fun aMacDeviceWithoutAnAddressMatchesByNameAndKindElseGetsItsOwnRow() {
        put(BatteryState(deviceId = "11:22:33:44:55:66", name = "Magic Mouse", kind = DeviceKind.OTHER, level = 70, chargeState = ChargeState.UNKNOWN, connected = true, timestampMs = t0))
        run(snap(null,
            MacDevice(name = "magic mouse", kind = "OTHER", level = 20, readingAtMs = t0 + 5 * 60_000),
            MacDevice(name = "Magic Keyboard", kind = "OTHER", level = 40, readingAtMs = t0 + 5 * 60_000)), t0 + 5 * 60_000)
        assertEquals(20, state("11:22:33:44:55:66").level)
        assertNotNull(devices["macdev:magic keyboard|OTHER"])
        assertEquals(40, state("macdev:magic keyboard|OTHER").level)
    }

    @Test fun phoneAndMacRowsAreNeverTreatedAsAccessories() {
        put(BatteryState(deviceId = "phone", name = "Pixel", kind = DeviceKind.PHONE, level = 50, chargeState = ChargeState.DISCHARGING, timestampMs = t0))
        run(snap(null, MacDevice(name = "Pixel", kind = "OTHER", level = 20)), t0 + 60_000)
        assertEquals(50, state("phone").level)
    }
}
