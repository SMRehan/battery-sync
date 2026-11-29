package com.rehansyed.batterysync.shared

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingStoreRuleTest {
    private val m = 60_000L
    private fun store(minLater: Long, level: Int = 100, charge: String = "CHARGING", lastLevel: Int? = 100, lastCharge: String? = "CHARGING") =
        ReadingStoreRule.shouldStore(if (lastLevel == null) null else 0L, lastLevel, lastCharge, level, charge, minLater * m)

    @Test fun theFirstRowIsStored() = assertTrue(store(0, lastLevel = null, lastCharge = null))
    @Test fun aChangedLevelIsStoredAtOnce() = assertTrue(store(1, level = 99))
    @Test fun aChangedChargeStateIsStoredAtOnce() = assertTrue(store(1, charge = "FULL"))
    @Test fun anIdenticalRowWithinTheWindowIsDropped() {
        assertFalse(store(0)); assertFalse(store(5)); assertFalse(store(13))
    }
    @Test fun anIdenticalRowIsStoredWhenFifteenMinutesHavePassed() {
        assertTrue(store(15)); assertTrue(store(16)); assertTrue(store(180))
    }
    @Test fun aWorkerThatFiresASecondsEarlyStillCounts() {
        assertTrue(ReadingStoreRule.shouldStore(0L, 100, "CHARGING", 100, "CHARGING", 15 * m - 20_000L))
        assertFalse(ReadingStoreRule.shouldStore(0L, 100, "CHARGING", 100, "CHARGING", 13 * m))
    }
    @Test fun aClockGoingBackwardsDoesNotStoreAnIdenticalRow() =
        assertFalse(ReadingStoreRule.shouldStore(10 * m, 100, "FULL", 100, "FULL", 5 * m))
    @Test fun repeatDueWithoutAnyLastRow() = assertTrue(ReadingStoreRule.repeatDue(null, 0L))
}
