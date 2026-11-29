package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RatedLifeTableTest {
    @Test fun exactNames() {
        val pbp2 = RatedLifeTable.lookup("Pixel Buds Pro 2")!!
        assertEquals("Pixel Buds Pro 2", pbp2.model)
        assertEquals(8.0, pbp2.earbudHours, 0.0)
        assertEquals(30.0, pbp2.caseTotalHours, 0.0)
        assertEquals(12.0, pbp2.earbudHoursAncOff!!, 0.0)
        assertEquals(48.0, pbp2.caseTotalHoursAncOff!!, 0.0)
        val pbp = RatedLifeTable.lookup("Pixel Buds Pro")!!
        assertEquals(7.0, pbp.earbudHours, 0.0); assertEquals(20.0, pbp.caseTotalHours, 0.0)
        assertEquals(11.0, pbp.earbudHoursAncOff!!, 0.0); assertEquals(31.0, pbp.caseTotalHoursAncOff!!, 0.0)
        assertEquals(5.0, RatedLifeTable.lookup("Pixel Buds A-Series")!!.earbudHours, 0.0)
        assertEquals(24.0, RatedLifeTable.lookup("Pixel Buds A-Series")!!.caseTotalHours, 0.0)
        assertEquals(5.0, RatedLifeTable.lookup("Galaxy Buds2")!!.earbudHours, 0.0)
        assertEquals(7.5, RatedLifeTable.lookup("Galaxy Buds2")!!.earbudHoursAncOff!!, 0.0)
        assertEquals(18.0, RatedLifeTable.lookup("Galaxy Buds2 Pro")!!.caseTotalHours, 0.0)
        val b3 = RatedLifeTable.lookup("Galaxy Buds3 Pro")!!
        assertEquals(6.0, b3.earbudHours, 0.0); assertEquals(7.0, b3.earbudHoursAncOff!!, 0.0)
        assertEquals(26.0, b3.caseTotalHours, 0.0); assertEquals(30.0, b3.caseTotalHoursAncOff!!, 0.0)
        val ap = RatedLifeTable.lookup("AirPods Pro 2")!!
        assertEquals(6.0, ap.earbudHours, 0.0); assertEquals(30.0, ap.caseTotalHours, 0.0)
    }

    @Test fun ownerPrefixCaseAndSpacingDoNotMatter() {
        assertEquals("Pixel Buds Pro 2", RatedLifeTable.lookup("SMR's Pixel Buds Pro 2")!!.model)
        assertEquals("Pixel Buds Pro 2", RatedLifeTable.lookup("SMR’s Pixel Buds Pro 2")!!.model)
        assertEquals("Pixel Buds Pro 2", RatedLifeTable.lookup("pixel-buds  PRO2")!!.model)
        assertEquals("Galaxy Buds2 Pro", RatedLifeTable.lookup("Galaxy Buds2 Pro (A1B2)")!!.model)
        assertEquals("AirPods Pro 2", RatedLifeTable.lookup("Rehan's AirPods Pro (2nd generation)")!!.model)
        assertEquals("Pixel Buds A-Series", RatedLifeTable.lookup("Pixel Buds A")!!.model)
    }

    @Test fun theLongerModelNameWins() {
        assertEquals("Pixel Buds Pro", RatedLifeTable.lookup("Alex's Pixel Buds Pro")!!.model)
        assertEquals("Pixel Buds Pro 2", RatedLifeTable.lookup("Pixel Buds Pro 2")!!.model)
        assertEquals("Galaxy Buds2", RatedLifeTable.lookup("Galaxy Buds2 (F00D)")!!.model)
        assertEquals("Galaxy Buds2 Pro", RatedLifeTable.lookup("Galaxy Buds2 Pro")!!.model)
    }

    @Test fun unknownModelsAreNull() {
        assertNull(RatedLifeTable.lookup(null))
        assertNull(RatedLifeTable.lookup(""))
        assertNull(RatedLifeTable.lookup("JBL Tune 230NC"))
        assertNull(RatedLifeTable.lookup("Galaxy Buds3"))
        assertNull(RatedLifeTable.lookup("Galaxy Buds Pro"))
        // the name does not say which generation, so no guess
        assertNull(RatedLifeTable.lookup("AirPods Pro"))
        assertNull(RatedLifeTable.lookup("Pixel Watch 3"))
    }

    @Test fun everySpecIsSelfConsistent() {
        for (n in listOf("Pixel Buds Pro 2", "Pixel Buds Pro", "Pixel Buds A-Series", "Galaxy Buds2", "Galaxy Buds2 Pro", "Galaxy Buds3 Pro", "AirPods Pro 2")) {
            val s = RatedLifeTable.lookup(n)!!
            assertTrue(n, s.caseTotalHours > s.earbudHours)
            assertNotNull(n, s.caseOnlyHours)
            // the conservative default is never above the ANC-off figure
            s.earbudHoursAncOff?.let { assertTrue(n, it >= s.earbudHours) }
            s.caseTotalHoursAncOff?.let { assertTrue(n, it >= s.caseTotalHours) }
        }
    }

    @Test fun caseOnlyIsTotalMinusOneEarbudCharge() {
        assertEquals(22.0, RatedLifeTable.lookup("Pixel Buds Pro 2")!!.caseOnlyHours!!, 0.0)
        assertEquals(13.0, RatedLifeTable.lookup("Pixel Buds Pro")!!.caseOnlyHours!!, 0.0)
        assertNull(RatedLifeSpec("x", 10.0, 10.0).caseOnlyHours)
    }

    @Test fun ratedLifeDefaultFlows() {
        val spec = RatedLifeTable.resolve("SMR's Pixel Buds Pro 2", null)
        assertEquals(RatedSource.SPEC, spec.source)
        assertEquals(8.0, spec.earbudHours!!, 0.0)
        assertEquals(8.0, spec.specEarbudHours!!, 0.0)
        assertEquals(22.0, spec.caseOnlyHours!!, 0.0)

        val user = RatedLifeTable.resolve("Pixel Buds Pro 2", 10.0)
        assertEquals(RatedSource.USER, user.source)
        assertEquals(10.0, user.earbudHours!!, 0.0)
        assertEquals(8.0, user.specEarbudHours!!, 0.0)
        assertEquals(22.0, user.caseOnlyHours!!, 0.0)

        val zero = RatedLifeTable.resolve("Pixel Buds Pro 2", 0.0)
        assertEquals(RatedSource.SPEC, zero.source)

        val unknownUser = RatedLifeTable.resolve("JBL Tune", 6.0)
        assertEquals(RatedSource.USER, unknownUser.source)
        assertEquals(6.0, unknownUser.earbudHours!!, 0.0)
        assertNull(unknownUser.caseOnlyHours)
        assertNull(unknownUser.specEarbudHours)

        val none = RatedLifeTable.resolve("JBL Tune", null)
        assertEquals(RatedSource.NONE, none.source)
        assertNull(none.earbudHours)
    }

    @Test fun hoursText() {
        assertEquals("8", RatedLifeTable.hoursText(8.0))
        assertEquals("7.5", RatedLifeTable.hoursText(7.5))
    }
}
