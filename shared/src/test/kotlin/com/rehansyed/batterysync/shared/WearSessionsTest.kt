package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two charges that looked wrong in History: 90 to 93 % read 0.13 cycles, 73 to 82 % read 0.06. */
class WearSessionsTest {
    @Test fun threePointsNearFullCostAboutAsMuchAsNinePointsMidLevel() {
        val nearFull = WearModel.wear(90, 93)
        val mid = WearModel.wear(73, 82)
        // Near full the per-point stress is steeper, so three points can cost about nine mid-level points,
        // about equal, not twice as much (the old model compared a weight, not a sum of weights).
        assertTrue("90→93 = $nearFull vs 73→82 = $mid", nearFull in mid * 0.8..mid * 1.25)
    }

    @Test fun perPointStressRisesTowardFull() {
        val perPointNearFull = WearModel.wear(90, 93) / 3
        val perPointMid = WearModel.wear(73, 82) / 9
        assertTrue(perPointNearFull > perPointMid)
    }

    @Test fun wearIsAdditiveAcrossSplitCharges() {
        assertEquals(WearModel.wear(40, 90), WearModel.wear(40, 70) + WearModel.wear(70, 90), 1e-12)
    }

    @Test fun lastTenPointsAreMostButNotAllOfACycle() {
        val last10 = WearModel.wear(90, 100)
        assertTrue("90→100 = $last10", last10 in 0.2..0.6)
    }
}
