package com.rehansyed.batterysync.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.DeviceLinks
import com.rehansyed.batterysync.shared.Protocol
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * Linked devices in Room: the 3 to 4 migration (the schema Room expects after it is validated by opening the migrated file), the link,
 * icon and dismissal tables, a link that follows a row's id, and one history line for a linked group.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceLinkDatabaseTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val now = 1_800_000_000_000L
    // Documentation-style addresses.
    private val a = "00:00:5E:00:53:AB"
    private val b = "00:00:5E:00:53:AC"
    private var db: BatteryDatabase? = null

    @Before fun reset() { BatteryDatabase.closeForRestore(); ctx.deleteDatabase("migrate-test.db") }
    @After fun close() { db?.close(); ctx.deleteDatabase("migrate-test.db") }

    private fun memory(): BatteryDatabase =
        Room.inMemoryDatabaseBuilder(ctx, BatteryDatabase::class.java).allowMainThreadQueries().build().also { db = it }

    private fun state(id: String, level: Int, ago: Long = 0, connected: Boolean = true) = BatteryState(
        deviceId = id, name = "MX Master 3", kind = DeviceKind.OTHER, level = level, chargeState = ChargeState.DISCHARGING,
        connected = connected, timestampMs = now - ago, readingAtMs = now - ago,
    )

    private fun entity(s: BatteryState) = DeviceEntity(s.deviceId, s.name, s.kind.name, Protocol.json.encodeToString(s), s.timestampMs)

    /** The committed schema 3 created in a plain SQLite file, with one device and one reading in it, as a user who updates has. */
    private fun createVersion3(file: File) {
        val json = JSONObject(File("schemas/com.rehansyed.batterysync.data.BatteryDatabase/3.json").readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { sql ->
            val entities = json.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                val table = e.getString("tableName")
                sql.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
                val idx = e.optJSONArray("indices") ?: org.json.JSONArray()
                for (j in 0 until idx.length()) sql.execSQL(idx.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
            sql.execSQL("INSERT INTO device (id, name, kind, lastStateJson, lastSeenMs, ratedHours, designCapacityMah, hidden, showOnWidgets, alertEnabled, alertLevel) VALUES ('$a', 'MX Master 3', 'OTHER', '{}', 1, 500.0, NULL, 0, 1, 1, NULL)")
            sql.execSQL("INSERT INTO reading (deviceId, timestampMs, level, chargeState, source) VALUES ('$a', 5, 77, 'DISCHARGING', 'OWN')")
            sql.version = 3
        }
    }

    @Test fun migrationThreeToFourKeepsEveryRowAndAddsTheNewTables() = runBlocking {
        val file = ctx.getDatabasePath("migrate-test.db").also { it.parentFile?.mkdirs() }
        createVersion3(file)
        // Opening validates the migrated schema against the entities: a column or table that differs fails here.
        val room = Room.databaseBuilder(ctx, BatteryDatabase::class.java, "migrate-test.db").addMigrations(*BatteryDatabase.MIGRATIONS.toTypedArray())
            .allowMainThreadQueries().build().also { db = it }
        val dao = room.dao()
        val old = dao.device(a)!!
        assertEquals("MX Master 3", old.name); assertEquals(500.0, old.ratedHours!!, 0.0)
        assertEquals(77, dao.readingsSince(a, 0).single().level)
        assertTrue(dao.links().isEmpty()); assertTrue(dao.icons().isEmpty())
        dao.replaceLinks(listOf(DeviceLinkEntity(b, a)))
        dao.setIcon(DeviceIconEntity(a, "doorbell"))
        dao.dismiss(LinkDismissedEntity("x|y"))
        assertEquals(mapOf(b to a), dao.links().associate { it.deviceId to it.leadId })
        assertEquals("doorbell", dao.icon(a)?.icon)
        assertEquals(listOf("x|y"), dao.observeDismissed().first())
    }

    @Test fun theSchemaVersionAndMigrationListAgree() {
        assertEquals(4, BatteryDatabase.SCHEMA_VERSION)
        assertTrue(BatteryDatabase.MIGRATIONS.any { it.startVersion == 3 && it.endVersion == 4 })
    }

    @Test fun aLinkAndAnIconFollowARowWhoseIdUpdates() = runBlocking {
        val dao = memory().dao()
        dao.replaceLinks(listOf(DeviceLinkEntity(b, a)))
        dao.setIcon(DeviceIconEntity(a, "camera"))
        dao.renameLinkedId(a, "00:00:5E:00:53:AD") // the lead's id updated
        assertEquals(mapOf(b to "00:00:5E:00:53:AD"), dao.links().associate { it.deviceId to it.leadId })
        assertNull(dao.icon(a)); assertEquals("camera", dao.icon("00:00:5E:00:53:AD")?.icon)
        dao.renameLinkedId(b, "00:00:5E:00:53:AE") // a member's
        assertEquals(mapOf("00:00:5E:00:53:AE" to "00:00:5E:00:53:AD"), dao.links().associate { it.deviceId to it.leadId })
    }

    @Test fun replacingLinksIsTheWholeSetAndSurvivesTheRowsBeingRewritten() = runBlocking {
        val dao = memory().dao()
        dao.upsertDevice(entity(state(a, 40))); dao.upsertDevice(entity(state(b, 70)))
        dao.replaceLinks(listOf(DeviceLinkEntity(b, a)))
        // The device rows are rewritten and one is deleted and made again (a sensor unticked and ticked): the link stays.
        dao.upsertDevice(entity(state(a, 41))); dao.deleteDevice(b); dao.upsertDevice(entity(state(b, 71)))
        assertEquals(1, dao.links().size)
        dao.replaceLinks(emptyList())
        assertTrue(dao.links().isEmpty())
    }

    @Test fun oneHistoryLineForTheWholeGroupOnlyForItsRows() = runBlocking {
        val dao = memory().dao()
        fun r(id: String, t: Long, level: Int) = ReadingEntity(deviceId = id, timestampMs = t, level = level, chargeState = "DISCHARGING")
        dao.insertReadings(listOf(r(a, 10, 80), r(b, 20, 78), r(a, 30, 75), r("other", 25, 10)))
        val ids = DeviceLinks.membersOf(a, mapOf(b to a))
        assertEquals(listOf(80, 78, 75), dao.readingsSinceOf(ids, 0).map { it.level })
        assertEquals(listOf(80, 78, 75), dao.observeReadingsSinceOf(ids, 0).first().map { it.level })
        assertEquals(listOf(78), dao.readingsSinceOf(listOf(b), 0).map { it.level })
    }

    @Test fun theDeviceListShowsOneDeviceAndTheFreshestReading() = runBlocking {
        val dao = memory().dao()
        dao.upsertDevice(entity(state(a, 40, ago = 26 * 3_600_000L, connected = false)))
        dao.upsertDevice(entity(state(b, 70, ago = 60_000L)))
        dao.replaceLinks(listOf(DeviceLinkEntity(b, a)))
        dao.setIcon(DeviceIconEntity(a, "doorbell"))
        val states = dao.devices().map { Protocol.json.decodeFromString<BatteryState>(it.lastStateJson) }
        val shown = DeviceLinks.apply(states, dao.links().associate { it.deviceId to it.leadId }, dao.icons().associate { it.deviceId to it.icon })
        assertEquals(1, shown.size)
        assertEquals(a, shown.single().deviceId); assertEquals(70, shown.single().level); assertTrue(shown.single().connected)
        assertEquals("doorbell", shown.single().icon)
        assertFalse(states.any { it.icon != null })
    }
}
