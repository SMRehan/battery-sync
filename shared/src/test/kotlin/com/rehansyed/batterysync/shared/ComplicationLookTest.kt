package com.rehansyed.batterysync.shared

import com.rehansyed.batterysync.shared.ChargeDisplay.Kind
import com.rehansyed.batterysync.shared.ComplicationLook.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComplicationLookTest {
    @Test fun chargingAndFullWinOverLowAndCritical() {
        for (level in listOf(1, 5, 10, 15, 50, 99)) assertEquals(State.CHARGING, ComplicationLook.state(Kind.CHARGING, level))
        for (level in listOf(1, 50, 100)) assertEquals(State.FULL, ComplicationLook.state(Kind.FULL_ON_CHARGER, level))
    }

    @Test fun dischargingThresholds() {
        assertEquals(State.CRITICAL, ComplicationLook.state(Kind.NOT_CHARGING, 0))
        assertEquals(State.CRITICAL, ComplicationLook.state(Kind.NOT_CHARGING, 5))
        assertEquals(State.LOW, ComplicationLook.state(Kind.NOT_CHARGING, 6))
        assertEquals(State.LOW, ComplicationLook.state(Kind.NOT_CHARGING, 15))
        assertEquals(State.NORMAL, ComplicationLook.state(Kind.NOT_CHARGING, 16))
        assertEquals(State.NORMAL, ComplicationLook.state(Kind.NOT_CHARGING, 100))
    }

    @Test fun titleWords() {
        assertEquals("CHG", ComplicationLook.title(State.CHARGING))
        assertEquals("FULL", ComplicationLook.title(State.FULL))
        assertEquals("LOW", ComplicationLook.title(State.LOW))
        assertEquals("LOW!", ComplicationLook.title(State.CRITICAL))
        assertNull(ComplicationLook.title(State.NORMAL))
    }

    @Test fun onlyChargingAndCriticalOwnAColour() {
        assertEquals(setOf(State.CHARGING, State.CRITICAL), State.entries.filter { ComplicationLook.ownsColour(it) }.toSet())
    }

    @Test fun styleParsing() {
        assertEquals(GlyphStyle.INSIDE, GlyphStyle.of(null))
        assertEquals(GlyphStyle.INSIDE, GlyphStyle.of("junk"))
        assertEquals(GlyphStyle.INSIDE, GlyphStyle.of("a"))
        assertEquals(GlyphStyle.LEFT, GlyphStyle.of("b"))
        assertEquals(GlyphStyle.LEFT, GlyphStyle.of("LEFT"))
    }

    @Test fun everyKindHasAnIconKey() {
        assertEquals(setOf("phone", "watch", "buds", "laptop", "generic"), DeviceKind.entries.map { ComplicationLook.iconKey(it) }.toSet())
    }
}
