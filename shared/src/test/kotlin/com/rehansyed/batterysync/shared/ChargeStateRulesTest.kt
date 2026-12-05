package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Test

/** Charging shows as soon as Android says so: a negative current right after plug-in must not hold it back for minutes. */
class ChargeStateRulesTest {
    private val negative = -400_000L
    private val positive = 900_000L

    @Test fun chargingWithNegativeCurrentRightAfterPlugInIsStillCharging() {
        assertEquals(ChargeState.CHARGING, ChargeStateRules.shown(ChargeState.CHARGING, true, negative, 0))
        assertEquals(ChargeState.CHARGING, ChargeStateRules.shown(ChargeState.CHARGING, true, negative, ChargeStateRules.PLUG_GRACE_MS - 1))
    }

    @Test fun afterTheGraceANegativeCurrentWhilePluggedIsNotCharging() {
        assertEquals(ChargeState.NOT_CHARGING, ChargeStateRules.shown(ChargeState.CHARGING, true, negative, ChargeStateRules.PLUG_GRACE_MS))
        // Plug time unknown (app started while plugged in): the old rule applies.
        assertEquals(ChargeState.NOT_CHARGING, ChargeStateRules.shown(ChargeState.CHARGING, true, negative, null))
    }

    @Test fun everyOtherCaseIsUnchanged() {
        assertEquals(ChargeState.CHARGING, ChargeStateRules.shown(ChargeState.CHARGING, true, positive, 0))
        assertEquals(ChargeState.CHARGING, ChargeStateRules.shown(ChargeState.CHARGING, true, null, null))
        assertEquals(ChargeState.CHARGING, ChargeStateRules.shown(ChargeState.CHARGING, true, -10_000L, null))
        assertEquals(ChargeState.DISCHARGING, ChargeStateRules.shown(ChargeState.DISCHARGING, false, negative, null))
        assertEquals(ChargeState.NOT_CHARGING, ChargeStateRules.shown(ChargeState.NOT_CHARGING, true, negative, 0))
        assertEquals(ChargeState.FULL, ChargeStateRules.shown(ChargeState.FULL, true, negative, null))
    }
}
