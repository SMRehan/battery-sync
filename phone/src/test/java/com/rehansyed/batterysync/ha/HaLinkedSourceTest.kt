package com.rehansyed.batterysync.ha

import android.content.Context
import com.rehansyed.batterysync.data.BatteryDatabase
import com.rehansyed.batterysync.data.Repository
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.HaLinks
import com.rehansyed.batterysync.shared.HomeAssistant
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Home Assistant as a secondary source, against the real repository on an in-memory database, and the upgrade of stored selections. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HaLinkedSourceTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val min = 60_000L
    private val now = 1_800_000_000_000L
    private lateinit var repo: Repository

    @Before fun setUp() {
        repo = Repository.get(context)
        // The repository is a singleton: start every test from an empty database.
        val dao = BatteryDatabase.get(context).dao()
        runBlocking {
            dao.deleteAllReadings()
            listOf("phone", "ha:sensor.door").forEach { dao.deleteDevice(it) }
        }
        context.getSharedPreferences("home_assistant", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After fun tearDown() {
        context.getSharedPreferences("home_assistant", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun phoneAt(at: Long, level: Int = 80) =
        BatteryState(deviceId = "phone", name = "Pixel", kind = DeviceKind.PHONE, level = level, chargeState = ChargeState.DISCHARGING, timestampMs = at)

    private fun sensor(level: Int, atMs: Long) = HomeAssistant.HaState(
        "sensor.pixel_8_battery_level", level.toString(), "Pixel 8 battery level", "battery", "%", atMs, atMs, atMs,
    )

    private fun stateOf(id: String): BatteryState = runBlocking { repo.currentDevices().first { it.deviceId == id } }

    private fun readings(id: String) = runBlocking { repo.rawReadings(id, 0) }

    @Test fun theDevicesOwnLevelWinsAndHomeAssistantAddsNoRow() = runBlocking {
        repo.record(phoneAt(now - 2 * min, 80), Source.OWN)
        val ha = sensor(71, now - min)
        val rows = listOf(HomeAssistant.Row(now - min, 71, ChargeState.DISCHARGING))
        // Home Assistant is only 1 min newer: the phone's own value stays, and the point near the phone's own reading is not stored.
        repo.recordHomeAssistant("phone", "Pixel 8", ha, null, rows, now)
        assertEquals(80, stateOf("phone").level)
        assertNull(stateOf("phone").valueSources)
        assertEquals(listOf(Source.OWN.name), readings("phone").map { it.source })
        assertTrue(repo.currentDevices().none { HomeAssistant.isHaDevice(it.deviceId) })
    }

    @Test fun homeAssistantFillsTheGapWhenThePhoneWentQuiet() = runBlocking {
        repo.record(phoneAt(now - 3 * 3_600_000L, 80), Source.OWN)
        val rows = listOf(
            HomeAssistant.Row(now - 2 * 3_600_000L, 74, ChargeState.DISCHARGING),
            HomeAssistant.Row(now - 3_600_000L, 68, ChargeState.DISCHARGING),
            HomeAssistant.Row(now - 3 * 3_600_000L + 5 * min, 79, ChargeState.DISCHARGING), // near the phone's own reading: dropped
        )
        val stored = repo.recordHomeAssistant("phone", "Pixel 8", sensor(68, now - 3_600_000L), null, rows, now)
        assertEquals(2, stored)
        val s = stateOf("phone")
        assertEquals(68, s.level)
        assertEquals("ha", s.valueSources?.get("level"))
        assertEquals(now, s.haCheckedAtMs)
        assertEquals(setOf(Source.OWN.name, Source.HOME_ASSISTANT.name), readings("phone").map { it.source }.toSet())
        // Same history again: nothing is stored twice.
        assertEquals(0, repo.recordHomeAssistant("phone", "Pixel 8", sensor(68, now - 3_600_000L), null, rows, now + min))
        // Unticking forgets Home Assistant's rows and leaves the phone's own.
        repo.forgetHomeAssistant("phone")
        assertEquals(listOf(Source.OWN.name), readings("phone").map { it.source })
    }

    @Test fun aSensorWithoutALinkKeepsItsOwnRow() = runBlocking {
        val ha = sensor(55, now - 6 * 3_600_000L)
        repo.recordHomeAssistant("ha:sensor.door", "Door", ha.copy(entityId = "sensor.door"), null, emptyList(), now - 2 * min)
        val s = stateOf("ha:sensor.door")
        assertEquals(55, s.level)
        assertEquals(now - 2 * min, s.haCheckedAtMs)
        assertEquals(now - 6 * 3_600_000L, s.timestampMs)
    }

    // ---- Stored configuration across the upgrade ----

    private val legacyJson = """[{"entityId":"sensor.pixel_8_battery_level","name":"Pixel 8","btAddress":null,"backfilled":true},""" +
        """{"entityId":"sensor.buds_battery","name":"Buds","btAddress":"AA:BB:CC:DD:EE:01","backfilled":true}]"""

    @Test fun selectionsStoredByTheOldVersionSurviveWithNoLink() {
        context.getSharedPreferences("home_assistant", Context.MODE_PRIVATE).edit()
            .putString("base_url", "http://ha.local:8123").putString("selections", legacyJson).putLong("last_ok_ms", 5L).commit()
        val store = HaStore.get(context)
        store.update { it } // re-reads what is stored
        val c = store.current()
        assertEquals("http://ha.local:8123", c.baseUrl)
        assertEquals(listOf("sensor.pixel_8_battery_level", "sensor.buds_battery"), c.selections.map { it.entityId })
        assertTrue(c.selections.all { it.linkedDeviceId == null && it.backfilled })
        assertEquals(0, c.linksVersion)
        assertEquals(5L, c.lastOkMs)
        // Until the match has run, the Bluetooth device it already filled in stays its link.
        assertEquals("AA:BB:CC:DD:EE:01", HaSync.effectiveLink(c.selections[1], c))
        assertNull(HaSync.effectiveLink(c.selections[0], c))
    }

    @Test fun migratedLinksAreStoredAndTheBluetoothLegacyStopsAfterTheMatch() {
        val store = HaStore.get(context)
        store.update { it.copy(baseUrl = "http://ha.local:8123", selections = listOf(HomeAssistant.Selection("sensor.a", "A", btAddress = "AA:BB:CC:DD:EE:01"))) }
        store.update { c -> c.copy(selections = c.selections.map { it.copy(linkedDeviceId = "phone") }, linksVersion = HaStore.LINKS_VERSION) }
        val reread = HaStore.get(context).current()
        assertEquals("phone", reread.selections.single().linkedDeviceId)
        assertEquals(HaStore.LINKS_VERSION, reread.linksVersion)
        // After the match a link set to nothing is a real choice: the sensor keeps its own row, whatever its old address.
        val own = reread.copy(selections = listOf(reread.selections.single().copy(linkedDeviceId = null)))
        assertNull(HaSync.effectiveLink(own.selections.single(), own))
        assertFalse(HaLinks.changed(own.selections, own.selections).isNotEmpty())
        assertNotNull(own)
    }

    @Test fun theRegistryModelOfAnOwnRowIsStoredAndFindsTheMakersFigures() = runBlocking {
        val ha = sensor(52, now - 2 * min).copy(entityId = "sensor.door")
        repo.recordHomeAssistant("ha:sensor.door", "Front door", ha, null, emptyList(), now, model = "Reolink Video Doorbell Battery")
        val s = stateOf("ha:sensor.door")
        assertEquals("Reolink Video Doorbell Battery", s.model)
        val spec = com.rehansyed.batterysync.shared.DeviceSpecTable.DEFAULT.resolve(com.rehansyed.batterysync.shared.SpecQuery.of(s))
        assertEquals(3650.0, spec.hours.value); assertEquals(7000.0, spec.mah.value)
        // A later poll that has no model keeps it.
        repo.recordHomeAssistant("ha:sensor.door", "Front door", sensor(51, now - min).copy(entityId = "sensor.door"), null, emptyList(), now + min)
        assertEquals("Reolink Video Doorbell Battery", stateOf("ha:sensor.door").model)
    }
}
