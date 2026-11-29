package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupManifestTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(sources: List<Pair<String, ByteArray>>, schema: Int = 2, watch: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        BackupZip.write(out, sources.map { (p, b) -> BackupZip.Source(p) { ByteArrayInputStream(b) } }, 7, "1.2.3", schema, 1_700_000_000_000L, watch)
        return out.toByteArray()
    }

    private fun problem(block: () -> Unit): BackupProblem {
        try { block() } catch (e: BackupException) { return e.problem }
        fail("expected a BackupException"); throw IllegalStateException()
    }

    @Test fun manifestRoundTripsThroughJson() {
        val m = BackupManifest(1, 7, "1.2.3", 2, 123L, true, listOf(BackupFile("shared_prefs/a.xml", 3, "ab")))
        assertEquals(m, BackupLogic.parseManifest(BackupLogic.toJson(m)))
    }

    @Test fun garbageManifestIsRefused() {
        assertEquals(BackupProblem.BAD_MANIFEST, problem { BackupLogic.parseManifest("not json") })
    }

    @Test fun zipRoundTripKeepsEveryFileAndHash() {
        val files = listOf("databases/battery-sync.db" to ByteArray(100_000) { (it % 251).toByte() }, "shared_prefs/privileged.xml" to "token".toByteArray(), "files/datastore/settings.preferences_pb" to ByteArray(0))
        val staged = BackupZip.read(ByteArrayInputStream(zip(files)), File(tmp.root, "stage"), 2)
        assertEquals(files.map { it.first }.toSet(), staged.files.keys)
        files.forEach { (p, b) -> assertTrue(b.contentEquals(staged.files.getValue(p).readBytes())) }
        assertEquals(7, staged.manifest.appVersionCode)
        assertEquals(2, staged.manifest.dbSchemaVersion)
        assertEquals(files.size, staged.manifest.files.size)
    }

    @Test fun aChangedByteFailsTheHashCheckAndClearsStaging() {
        val good = zip(listOf("shared_prefs/a.xml" to "hello world".toByteArray()))
        // Re-zip with the same manifest but different file bytes.
        val manifest = BackupZip.read(ByteArrayInputStream(good), File(tmp.root, "s1"), 2).manifest
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("shared_prefs/a.xml")); z.write("hello w0rld".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry(BackupLogic.MANIFEST_NAME)); z.write(BackupLogic.toJson(manifest).toByteArray()); z.closeEntry()
        }
        val staging = File(tmp.root, "s2")
        assertEquals(BackupProblem.HASH_MISMATCH, problem { BackupZip.read(ByteArrayInputStream(out.toByteArray()), staging, 2) })
        assertFalse(staging.exists())
    }

    @Test fun aListedFileThatIsMissingIsRefused() {
        val manifest = BackupManifest(1, 1, "x", 2, 1L, false, listOf(BackupFile("shared_prefs/a.xml", 1, "00")))
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry(BackupLogic.MANIFEST_NAME)); z.write(BackupLogic.toJson(manifest).toByteArray()); z.closeEntry() }
        assertEquals(BackupProblem.MISSING_FILE, problem { BackupZip.read(ByteArrayInputStream(out.toByteArray()), File(tmp.root, "s"), 2) })
    }

    @Test fun aNewerDatabaseSchemaIsRefusedAnOlderOneIsNot() {
        val newer = zip(listOf("shared_prefs/a.xml" to "x".toByteArray()), schema = 3)
        assertEquals(BackupProblem.NEWER_SCHEMA, problem { BackupZip.read(ByteArrayInputStream(newer), File(tmp.root, "n"), 2) })
        val older = zip(listOf("shared_prefs/a.xml" to "x".toByteArray()), schema = 1)
        assertEquals(1, BackupZip.read(ByteArrayInputStream(older), File(tmp.root, "o"), 2).manifest.dbSchemaVersion)
    }

    private fun manifestAt(schema: Int) = BackupManifest(appVersionCode = 1, appVersionName = "x", dbSchemaVersion = schema, createdMs = 1L, watchIncluded = false, files = emptyList())

    @Test fun aSchemaTwoBackupIsAcceptedByTheSchemaThreeApp() {
        BackupLogic.checkCompatible(manifestAt(2), 3)
        BackupLogic.checkCompatible(manifestAt(3), 3)
    }

    @Test fun aSchemaFourBackupIsRefusedBySchemaThree() {
        assertEquals(BackupProblem.NEWER_SCHEMA, problem { BackupLogic.checkCompatible(manifestAt(4), 3) })
    }

    @Test fun aSchemaTwoZipReadsWithTheSchemaThreeApp() {
        val staged = BackupZip.read(ByteArrayInputStream(zip(listOf(BackupLogic.DB_PATH to byteArrayOf(1, 2, 3)), schema = 2)), File(tmp.root, "s2"), 3)
        assertEquals(2, staged.manifest.dbSchemaVersion)
        assertEquals(BackupProblem.NEWER_SCHEMA, problem { BackupZip.read(ByteArrayInputStream(zip(listOf(BackupLogic.DB_PATH to byteArrayOf(1)), schema = 4)), File(tmp.root, "s4"), 3) })
    }

    @Test fun aNewerManifestFormatIsRefused() {
        val m = BackupManifest(format = 99, appVersionCode = 1, appVersionName = "x", dbSchemaVersion = 1, createdMs = 1L, watchIncluded = false, files = emptyList())
        assertEquals(BackupProblem.NEWER_FORMAT, problem { BackupLogic.checkCompatible(m, 2) })
    }

    @Test fun aZipWithoutAManifestIsNotABackup() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("shared_prefs/a.xml")); z.write(1); z.closeEntry() }
        assertEquals(BackupProblem.NOT_A_BACKUP, problem { BackupZip.read(ByteArrayInputStream(out.toByteArray()), File(tmp.root, "m"), 2) })
        assertEquals(BackupProblem.NOT_A_BACKUP, problem { BackupZip.read(ByteArrayInputStream("plain text".toByteArray()), File(tmp.root, "t"), 2) })
    }

    @Test fun zipSlipAndForeignPathsAreRefused() {
        for (bad in listOf("../evil.xml", "shared_prefs/../../evil", "/etc/passwd", "cache/x", "databases/other.db")) {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry(bad)); z.write(1); z.closeEntry() }
            assertEquals(bad, BackupProblem.UNSAFE_PATH, problem { BackupZip.read(ByteArrayInputStream(out.toByteArray()), File(tmp.root, "z"), 2) })
        }
    }

    @Test fun enumerationTakesTheDatabaseAndEveryStoreFileButNotTransientOnes() {
        val listing = listOf(
            "databases/battery-sync.db", "databases/battery-sync.db-wal", "databases/battery-sync.db-shm", "databases/androidx.work.workdb",
            "shared_prefs/privileged.xml", "shared_prefs/last_health.xml", "shared_prefs/shizuku.xml", "shared_prefs/update.xml", "shared_prefs/future_store.xml",
            "shared_prefs/androidx.work.util.preferences.xml", "shared_prefs/x.xml.bak",
            "files/datastore/settings.preferences_pb", "files/datastore/notification.preferences_pb", "files/datastore/onboarding.preferences_pb", "files/datastore/settings.preferences_pb.tmp",
            "cache/junk", "files/pending.zip", "code_cache/x",
        )
        val picked = BackupLogic.select(listing)
        assertEquals(
            listOf(
                "databases/battery-sync.db", "files/datastore/notification.preferences_pb", "files/datastore/onboarding.preferences_pb", "files/datastore/settings.preferences_pb",
                "shared_prefs/future_store.xml", "shared_prefs/last_health.xml", "shared_prefs/privileged.xml", "shared_prefs/shizuku.xml", "shared_prefs/update.xml",
            ),
            picked,
        )
        assertFalse("databases/battery-sync.db" in BackupLogic.select(listing, includeDatabase = false))
    }

    @Test fun watchEntriesAreNamespacedAndOnlyCarryStores() {
        assertEquals("watch/shared_prefs/a.xml", BackupLogic.watchEntry("shared_prefs/a.xml"))
        assertTrue(BackupLogic.isWatchEntry("watch/files/datastore/x"))
        assertEquals("files/datastore/x", BackupLogic.unwatch("watch/files/datastore/x"))
        assertTrue(BackupLogic.isSafeTarget("watch/shared_prefs/a.xml"))
        assertFalse(BackupLogic.isSafeTarget("watch/databases/battery-sync.db"))
        assertFalse(BackupLogic.isSafeTarget("watch/../x"))
        assertFalse(BackupLogic.isSafeTarget("databases/battery-sync.db", allowDatabase = false))
    }

    @Test fun aPhoneZipWithWatchEntriesRoundTripsAndSplits() {
        val bytes = zip(listOf("databases/battery-sync.db" to byteArrayOf(1), "shared_prefs/a.xml" to byteArrayOf(2), "watch/shared_prefs/w.xml" to byteArrayOf(3)), watch = true)
        val staged = BackupZip.read(ByteArrayInputStream(bytes), File(tmp.root, "w"), 2)
        assertTrue(staged.manifest.watchIncluded)
        val (watch, phone) = staged.files.keys.partition(BackupLogic::isWatchEntry)
        assertEquals(listOf("watch/shared_prefs/w.xml"), watch)
        assertEquals(2, phone.size)
        assertEquals(3, staged.files.getValue("watch/shared_prefs/w.xml").readBytes()[0].toInt())
    }
}
