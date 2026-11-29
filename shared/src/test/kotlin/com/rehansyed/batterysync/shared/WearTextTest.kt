package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class WearTextTest {
    private fun cycles(v: Double) = "%.2f".format(Locale.ENGLISH, v)

    @Test fun namesTheStartLevelAndUsesWearModel() {
        val text = WearText.chargeCost(30)
        assertEquals("From 30%: to 80% costs ${cycles(WearModel.wear(30, 80))} cycles, to 100% costs ${cycles(WearModel.wear(30, 100))} cycles", text)
    }

    @Test fun fullFigureIsNeverBelowTheEightyFigure() {
        val a = WearModel.wear(30, 80); val b = WearModel.wear(30, 100)
        assert(b > a)
    }

    @Test fun fromEightyOnlyTheFullFigureIsLeft() {
        assertEquals("From 85%: to 100% costs ${cycles(WearModel.wear(85, 100))} cycles", WearText.chargeCost(85))
        assertEquals("From 80%: to 100% costs ${cycles(WearModel.wear(80, 100))} cycles", WearText.chargeCost(80))
    }

    @Test fun nothingAtFull() {
        assertNull(WearText.chargeCost(100))
    }
}
