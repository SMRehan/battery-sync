package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BudsMergeTest {
    private val base = BatteryState(deviceId = "b", name = "Buds", kind = DeviceKind.EARBUDS, level = 95,
        chargeState = ChargeState.UNKNOWN, timestampMs = 0)

    @Test fun readingsAreStoredWithTheirTime() {
        val s = BudsMerge.apply(base, 100, null, 95, false, true, false, nowMs = 1_000)
        assertEquals(100, s.leftLevel); assertNull(s.rightLevel); assertEquals(95, s.caseLevel)
        assertNull(s.rightCharging); assertEquals(1_000L, s.partsAtMs)
        assertEquals(false, s.leftCharging)
    }

    @Test fun unknownLevelIgnoresItsChargingFlag() {
        // The Pixel Buds Pro 2 payload: right -1 but right_charging true, left 100 charging, case 91.
        val s = BudsMerge.apply(base, 100, null, 91, true, true, false, nowMs = 1_000)
        assertNull(s.rightLevel); assertNull(s.rightCharging)
        assertEquals(true, s.leftCharging); assertEquals(91, s.caseLevel)
        // Only a flag and no level anywhere: nothing is live.
        val flagOnly = BudsMerge.apply(base, null, null, null, null, true, null, nowMs = 1_000)
        assertNull(flagOnly.rightCharging); assertNull(flagOnly.partsAtMs)
    }

    @Test fun lastKnownLevelAndTimeSurviveAnUnknownPart() {
        val seen = BudsMerge.apply(base, 100, 64, 95, false, false, false, nowMs = 1_000)
        assertEquals(64, seen.lastRightLevel); assertEquals(1_000L, seen.rightSeenMs)
        val lost = BudsMerge.apply(seen, 100, null, 91, true, true, false, nowMs = 2 * 3_600_000L)
        assertNull(lost.rightLevel)
        assertEquals(64, lost.lastRightLevel); assertEquals(1_000L, lost.rightSeenMs)
        assertEquals(100, lost.lastLeftLevel); assertEquals(2 * 3_600_000L, lost.leftSeenMs)
        assertEquals(91, lost.lastCaseLevel)
    }

    @Test fun lastKnownIsNotExpiredByTheThirtyMinuteRule() {
        val seen = BudsMerge.apply(base, 100, 64, 95, false, false, false, nowMs = 0)
        val late = BudsMerge.apply(seen, null, null, null, null, null, null, nowMs = 5 * 3_600_000L)
        assertNull(late.rightLevel); assertNull(late.partsAtMs)
        assertEquals(64, late.lastRightLevel); assertEquals(0L, late.rightSeenMs)
        // Within 30 minutes an all-unknown reading keeps everything as it was.
        val soon = BudsMerge.apply(seen, null, null, null, null, null, null, nowMs = 10 * 60_000L)
        assertEquals(seen, soon)
    }

    @Test fun lastKnownRoundTripsThroughJson() {
        val s = BudsMerge.apply(base, 100, 64, 95, false, false, false, nowMs = 1_000)
        assertEquals(s, Protocol.decodeState(Protocol.encode(s)))
        // A state written before these fields existed still decodes.
        val old = Protocol.json.encodeToString(BatteryState.serializer(), base).replace(Regex(""",?"last\w+Level":null|,?"\w+SeenMs":null"""), "")
        assertEquals(base, Protocol.decodeState(old.encodeToByteArray()))
    }

    @Test fun allUnknownKeepsRecentPartsAndClearsOldOnes() {
        val known = BudsMerge.apply(base, 100, null, 95, false, null, false, nowMs = 0)
        val soon = BudsMerge.apply(known, null, null, null, false, false, false, nowMs = 10 * 60_000L)
        assertEquals(100, soon.leftLevel); assertEquals(95, soon.caseLevel)
        val late = BudsMerge.apply(known, null, null, null, false, false, false, nowMs = 31 * 60_000L)
        assertNull(late.leftLevel); assertNull(late.caseLevel); assertNull(late.partsAtMs)
    }

    @Test fun anUnknownPartIsClearedWhenAnotherIsReported() {
        val known = BudsMerge.apply(base, 100, 90, 95, false, false, false, nowMs = 0)
        val next = BudsMerge.apply(known, 98, null, null, false, false, false, nowMs = 60_000)
        assertEquals(98, next.leftLevel); assertNull(next.rightLevel); assertNull(next.caseLevel)
    }
}
