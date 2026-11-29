package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BudsReadingDedupeTest {
    private val m = 60_000L
    private val base = BudParts.of(80, 78, 60, false, false, true)

    @Test fun theFirstRowIsStored() = assertTrue(BudsReadingDedupe.shouldStore(base, null, null, 1_000L))

    @Test fun aChangedLevelIsStored() {
        assertTrue(BudsReadingDedupe.shouldStore(base.copy(left = 79), base, 0L, 1 * m))
        assertTrue(BudsReadingDedupe.shouldStore(base.copy(case = null, caseCharging = null), base, 0L, 1 * m))
    }

    @Test fun aChangedChargingFlagIsStored() = assertTrue(BudsReadingDedupe.shouldStore(base.copy(leftCharging = true), base, 0L, 1 * m))

    @Test fun anIdenticalReadingUnderFifteenMinutesIsNotStored() {
        assertFalse(BudsReadingDedupe.shouldStore(base, base, 0L, 14 * m + 59_000L))
    }

    @Test fun anIdenticalReadingAtFifteenMinutesIsStored() {
        assertTrue(BudsReadingDedupe.shouldStore(base, base, 0L, 15 * m))
        assertTrue(BudsReadingDedupe.shouldStore(base, base, 0L, 3 * 60 * m))
    }

    @Test fun noPartLevelIsNeverStored() {
        val none = BudParts.of(-1, -1, -1, true, true, true)
        assertFalse(none.hasLevel)
        assertFalse(BudsReadingDedupe.shouldStore(none, null, null, 0L))
        assertFalse(BudsReadingDedupe.shouldStore(none, base, 0L, 99 * 60 * m))
    }

    @Test fun absentAndOutOfRangePartsStayNullAndTheirFlagsAreDropped() {
        val p = BudParts.of(-1, 55, 101, true, true, true)
        assertNull(p.left); assertNull(p.case)
        assertEquals(55, p.right)
        assertNull(p.leftCharging); assertNull(p.caseCharging)
        assertEquals(true, p.rightCharging)
    }

    @Test fun aRowWithoutPartsCountsAsChanged() {
        assertTrue(BudsReadingDedupe.shouldStore(base, BudParts(), 0L, 1 * m))
    }
}
