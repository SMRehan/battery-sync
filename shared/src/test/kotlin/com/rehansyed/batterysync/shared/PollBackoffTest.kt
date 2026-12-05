package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PollBackoffTest {
    private val min = 60_000L

    @Test fun firstFailureRetriesOnNextTick() {
        assertEquals(0L, PollBackoff.waitMs(0))
        assertEquals(0L, PollBackoff.waitMs(1))
        assertFalse(PollBackoff.inWait(1, 1_000, 1_000 + 15 * min))
    }

    @Test fun waitGrowsAndCaps() {
        assertEquals(30 * min, PollBackoff.waitMs(2))
        assertEquals(60 * min, PollBackoff.waitMs(3))
        assertEquals(120 * min, PollBackoff.waitMs(4))
        assertEquals(120 * min, PollBackoff.waitMs(40))
    }

    @Test fun skipsTicksInsideTheWaitThenTries() {
        val last = 10_000_000L
        assertTrue(PollBackoff.inWait(2, last, last + 15 * min))
        assertFalse(PollBackoff.inWait(2, last, last + 29 * min + 59_000 + 1_000))
        assertFalse(PollBackoff.inWait(2, last, last + 30 * min))
    }

    @Test fun clockGoingBackwardsDoesNotHoldOff() {
        assertFalse(PollBackoff.inWait(4, 10_000_000L, 9_000_000L))
    }

    @Test fun haRunsWhileScreenOn() {
        assertTrue(PollBackoff.haDue(true, 1_000_000L, 1_000_000L + min))
    }

    @Test fun haScreenOffWaitsForTheIdleGap() {
        val ok = 50_000_000L
        assertFalse(PollBackoff.haDue(false, ok, ok + 15 * min))
        assertFalse(PollBackoff.haDue(false, ok, ok + 30 * min))
        assertTrue(PollBackoff.haDue(false, ok, ok + 45 * min))
    }

    @Test fun haNeverSyncedOrClockBackAlwaysRuns() {
        assertTrue(PollBackoff.haDue(false, 0L, 1_000L))
        assertTrue(PollBackoff.haDue(false, 5_000L, 1_000L))
    }

    @Test fun bleReadGapGrowsToTwoHours() {
        assertEquals(15 * min, PollBackoff.bleReadGapMs(0))
        assertEquals(30 * min, PollBackoff.bleReadGapMs(1))
        assertEquals(60 * min, PollBackoff.bleReadGapMs(2))
        assertEquals(120 * min, PollBackoff.bleReadGapMs(3))
        assertEquals(120 * min, PollBackoff.bleReadGapMs(99))
    }
}
