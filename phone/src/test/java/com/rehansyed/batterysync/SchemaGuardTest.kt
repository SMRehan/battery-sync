package com.rehansyed.batterysync

import com.rehansyed.batterysync.data.BatteryDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the data of people who update the app: the Room schema may only change together with a
 * version bump and a migration, and a destructive fallback must never be used.
 * Room rewrites phone/schemas/.../<version>.json on every build, so a changed entity shows up here as a
 * changed identityHash for the current version.
 */
class SchemaGuardTest {
    private val dir = File("schemas/com.rehansyed.batterysync.data.BatteryDatabase")

    /** version -> identityHash of every committed schema file. */
    private fun schemas(): Map<Int, String> = (dir.listFiles { f -> f.name.matches(Regex("\\d+\\.json")) }.orEmpty())
        .associate { f ->
            val text = f.readText()
            f.nameWithoutExtension.toInt() to Regex("\"identityHash\"\\s*:\\s*\"([0-9a-f]+)\"").find(text)!!.groupValues[1]
        }

    /**
     * The hash of each released schema version. A version that shipped never changes: change an entity and
     * this fails until the version is bumped (add the new version and its hash here, with a migration).
     */
    private val pinned = mapOf(
        1 to "2866457cec91c50695c94574428e42d4",
        2 to "c4bb7b4f5cf7dcf6114e898f009e08b6",
        3 to "f029026d0be166d2c716d4ec511c1d3a",
        4 to "88eabd46f1089c7adab49b7af77f531a",
    )

    @Test fun databaseVersionIsTheNewestCommittedSchema() {
        val s = schemas()
        assertTrue("no schema JSON under ${dir.absolutePath}", s.isNotEmpty())
        assertEquals("BatteryDatabase.SCHEMA_VERSION must equal the newest phone/schemas/.../N.json", s.keys.max(), BatteryDatabase.SCHEMA_VERSION)
        assertEquals("every version 1..N needs its schema JSON committed", (1..BatteryDatabase.SCHEMA_VERSION).toList(), s.keys.sorted())
    }

    @Test fun everyVersionHasAMigrationToTheNext() {
        for (n in 1 until BatteryDatabase.SCHEMA_VERSION) {
            assertTrue("no migration $n -> ${n + 1}", BatteryDatabase.MIGRATIONS.any { it.startVersion == n && it.endVersion == n + 1 })
        }
    }

    @Test fun anEntityChangeNeedsAVersionBump() {
        val s = schemas()
        pinned.forEach { (v, hash) -> assertEquals("schema $v changed without a version bump and migration", hash, s[v]) }
        assertEquals("add the hash of version ${BatteryDatabase.SCHEMA_VERSION} to pinned", BatteryDatabase.SCHEMA_VERSION, pinned.keys.max())
    }

    @Test fun versionThreeAddsTheNullablePartColumnsToReading() {
        val text = File(dir, "3.json").readText()
        val create = Regex("\"createSql\": \"([^\"]*)\"").find(text.substringAfter("\"tableName\": \"reading\""))!!.groupValues[1]
        for (c in listOf("leftLevel", "rightLevel", "caseLevel", "leftCharging", "rightCharging", "caseCharging")) {
            assertTrue("reading.$c must be a nullable INTEGER in 3.json", Regex("`$c` INTEGER(,|\\))").containsMatchIn(create))
        }
    }

    @Test fun neverFallsBackToDestroyingTheDatabase() {
        val offenders = File("src/main").walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { it.readText().contains("fallbackToDestructiveMigration") }.map { it.path }.toList()
        assertTrue("destructive migration fallback found in $offenders", offenders.isEmpty())
    }

    @Test fun versionFourAddsTheLinkIconAndDismissedTablesAndTouchesNothingElse() {
        val v3 = File(dir, "3.json").readText()
        val v4 = File(dir, "4.json").readText()
        for (t in listOf("device_link", "device_icon", "link_dismissed")) {
            assertTrue("$t must be new in 4.json", "\"tableName\": \"$t\"" in v4 && "\"tableName\": \"$t\"" !in v3)
        }
        // The tables that held data before are exactly as they were: same createSql for each.
        for (t in listOf("reading", "device", "charge_session", "prediction", "alert")) {
            fun create(text: String) = Regex("\"createSql\": \"([^\"]*)\"").find(text.substringAfter("\"tableName\": \"$t\""))!!.groupValues[1]
            assertEquals("table $t changed in 4.json", create(v3), create(v4))
        }
    }
}
