package com.rehansyed.batterysync.mac

import android.content.Context
import androidx.room.Room
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.data.DeviceEntity
import com.rehansyed.batterysync.data.DeviceIconEntity
import com.rehansyed.batterysync.data.DeviceLinkEntity
import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The fold of old address-less Mac rows into their addressed twins, against a real (in-memory) Room database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MacFoldDatabaseTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val now = 1_800_000_000_000L
    // Documentation-style addresses.
    private val addr = "00:00:5E:00:53:0A"
    private val addr2 = "00:00:5E:00:53:0B"
    private val old = "macdev:keychron k6|OTHER"
    private var db: BatteryDatabase? = null

    @After fun close() { db?.close() }

    private fun dao() = Room.inMemoryDatabaseBuilder(ctx, BatteryDatabase::class.java).allowMainThreadQueries().build().also { db = it }.dao()

    private fun state(id: String, level: Int, connected: Boolean, kind: DeviceKind = DeviceKind.OTHER, ago: Long = 60_000L) = BatteryState(
        deviceId = id, name = "Keychron K6", kind = kind, level = level, chargeState = ChargeState.UNKNOWN, connected = connected,
        timestampMs = now - ago, readingAtMs = now - ago, fromMac = true, viaMacId = "m2", viaMacName = "MacBook Pro", vendorId = 0x05AC, productId = 0x024F,
    )

    private fun entity(s: BatteryState, rated: Double? = null) =
        DeviceEntity(s.deviceId, s.name, s.kind.name, Protocol.json.encodeToString(s), s.timestampMs, ratedHours = rated)

    private fun r(id: String, t: Long, level: Int) = ReadingEntity(deviceId = id, timestampMs = t, level = level, chargeState = "UNKNOWN", source = "MAC")

    @Test fun theOldRowFoldsIntoTheAddressedOneWithItsHistoryLinksIconAndSettings() = runBlocking {
        val dao = dao()
        dao.upsertDevice(entity(state(old, 40, false, ago = 26 * 3_600_000L), rated = 72.0))
        dao.upsertDevice(entity(state(addr, 83, true, DeviceKind.KEYBOARD)))
        dao.insertReadings(listOf(r(old, 100, 60), r(old, 200, 55), r(old, 300, 50), r(addr, 200, 54), r(addr, 400, 83)))
        dao.replaceLinks(listOf(DeviceLinkEntity(old, "z")))
        dao.setIcon(DeviceIconEntity(old, "keyboard"))

        assertEquals(1, MacStore(dao).foldAddressless())

        assertNull(dao.device(old))
        val kept = dao.device(addr)!!
        assertEquals(72.0, kept.ratedHours!!, 0.0)                       // the old row's setting, the new row had none
        assertEquals(83, Protocol.json.decodeFromString<BatteryState>(kept.lastStateJson).level) // the addressed row's own state
        // Readings moved; the time both had (200) is not doubled.
        assertEquals(listOf(100L, 200L, 300L, 400L), dao.readingsSince(addr, 0).map { it.timestampMs })
        assertTrue(dao.readingsSince(old, 0).isEmpty())
        assertEquals(mapOf(addr to "z", old to "z"), dao.links().associate { it.deviceId to it.leadId }) // the old id stays as an alias
        assertNull(dao.icon(old)); assertEquals("keyboard", dao.icon(addr)?.icon)
        // Once is enough: the next pass finds nothing.
        assertEquals(0, MacStore(dao).foldAddressless())
    }

    @Test fun anIconAlreadyOnTheAddressedRowStaysAndTwoCandidatesFoldNothing() = runBlocking {
        val dao = dao()
        dao.upsertDevice(entity(state(old, 40, false)))
        dao.upsertDevice(entity(state(addr, 83, true, DeviceKind.KEYBOARD)))
        dao.setIcon(DeviceIconEntity(old, "lock")); dao.setIcon(DeviceIconEntity(addr, "camera"))
        assertEquals(1, MacStore(dao).foldAddressless())
        assertEquals("camera", dao.icon(addr)?.icon); assertNull(dao.icon(old))

        val two = dao()
        two.upsertDevice(entity(state(old, 40, false)))
        two.upsertDevice(entity(state(addr, 83, true)))
        two.upsertDevice(entity(state(addr2, 80, true)))
        assertEquals(0, MacStore(two).foldAddressless())
        assertNotNull(two.device(old)); assertNotNull(two.device(addr)); assertNotNull(two.device(addr2))
    }
}
