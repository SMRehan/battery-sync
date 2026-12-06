package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Test

/** The owner's name is left off widget labels. */
class WidgetLabelTest {
    @Test fun aLeadingPossessiveIsDropped() {
        assertEquals("Buds", WidgetLabel.of("Alex's Buds"))
        assertEquals("Pixel Buds Pro 2", WidgetLabel.of("Alex's Pixel Buds Pro 2"))
        assertEquals("Watch", WidgetLabel.of("Alex's Watch"))
    }

    @Test fun aTwoWordOwnerIsDropped() {
        assertEquals("Pixel 8", WidgetLabel.of("Alex Kim's Pixel 8"))
    }

    @Test fun theCurlyApostropheAndThePluralOwnerWork() {
        assertEquals("Buds", WidgetLabel.of("Alex’s Buds"))
        assertEquals("Headphones", WidgetLabel.of("James' Headphones"))
    }

    @Test fun otherNamesStayAsTheyAre() {
        assertEquals("Pixel Buds Pro 2", WidgetLabel.of("Pixel Buds Pro 2"))
        assertEquals("WH-1000XM5", WidgetLabel.of("WH-1000XM5"))
        assertEquals("Controller", WidgetLabel.of("Controller"))
        // The possessive is only dropped at the start, and only with something after it.
        assertEquals("Buds of Alex's", WidgetLabel.of("Buds of Alex's"))
        assertEquals("Alex's", WidgetLabel.of("Alex's"))
    }

    @Test fun surroundingSpaceIsTrimmed() {
        assertEquals("Buds", WidgetLabel.of("  Alex's Buds "))
    }

    @Test fun widgetRowsCarryTheLabelButTheStateKeepsTheName() {
        val now = 10_000_000L
        val state = BatteryState(
            deviceId = "buds", name = "Alex's Buds", kind = DeviceKind.EARBUDS, level = 55, chargeState = ChargeState.DISCHARGING,
            timestampMs = now, leftLevel = 60, rightLevel = 55, partsAtMs = now,
        )
        val rows = WidgetRows.build(listOf(state), now, DisplayRules.DEFAULT_LOW_LEVEL, EarbudsMode.COMBINED) +
            WidgetRows.build(listOf(state), now, DisplayRules.DEFAULT_LOW_LEVEL, EarbudsMode.SPLIT)
        assertEquals(setOf("Buds"), rows.map { it.name }.toSet())
        assertEquals("Alex's Buds", state.name)
    }
}
