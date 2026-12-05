package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoBackupLogicTest {
    private val mb = 1024L * 1024

    @Test fun databaseUnderBudgetIsIncluded() {
        assertTrue(AutoBackupLogic.includeDatabase(0, deviceTransfer = false))
        assertTrue(AutoBackupLogic.includeDatabase(AutoBackupLogic.DB_BUDGET_BYTES, deviceTransfer = false))
    }

    @Test fun cloudBackupSkipsAnOversizeDatabase() {
        assertFalse(AutoBackupLogic.includeDatabase(AutoBackupLogic.DB_BUDGET_BYTES + 1, deviceTransfer = false))
    }

    @Test fun deviceTransferHasNoQuota() {
        assertTrue(AutoBackupLogic.includeDatabase(200 * mb, deviceTransfer = true))
    }

    @Test fun stateRoundTrips() {
        val s = AutoBackupLogic.State(lastRunMs = 5, dbBytes = 7, dbSkipped = true, quotaExceeded = true, restoredMs = 9, needsLock = true)
        assertEquals(s, AutoBackupLogic.State.decode(s.encode()))
    }

    @Test fun garbageStateIsEmptyState() {
        assertEquals(AutoBackupLogic.State(), AutoBackupLogic.State.decode(null))
        assertEquals(AutoBackupLogic.State(), AutoBackupLogic.State.decode("nonsense\n=\nlastRunMs=abc"))
    }

    @Test fun statusLineBeforeAnyBackup() {
        assertTrue(AutoBackupLogic.statusLine(AutoBackupLogic.State(), 1_000).startsWith("No backup has run"))
    }

    @Test fun statusLineAfterABackupAndARestore() {
        val now = 10 * 24 * 3_600_000L
        val line = AutoBackupLogic.statusLine(AutoBackupLogic.State(lastRunMs = now - 2 * 3_600_000L, restoredMs = now - 3 * 24 * 3_600_000L), now)
        assertTrue(line, line.contains("Last backup 2 h ago."))
        assertTrue(line, line.contains("restored from a Google backup 3 days ago"))
    }

    @Test fun statusLineExplainsAnOmittedDatabase() {
        val line = AutoBackupLogic.statusLine(AutoBackupLogic.State(lastRunMs = 1, dbBytes = 25 * mb, dbSkipped = true), 60_000)
        assertTrue(line, line.contains("25 MB"))
        assertTrue(line, line.contains("left out"))
    }

    @Test fun statusLineReportsTheQuota() {
        assertTrue(AutoBackupLogic.statusLine(AutoBackupLogic.State(lastRunMs = 1, quotaExceeded = true), 60_000).contains("25 MB limit"))
    }

    @Test fun statusLineExplainsAMissingScreenLock() {
        val line = AutoBackupLogic.statusLine(AutoBackupLogic.State(needsLock = true), 60_000)
        assertTrue(line, line.contains("needs a screen lock"))
    }
}
