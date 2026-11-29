package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Test

class TipTargetsTest {
    private val all = setOf(TipTarget.CHARGING, TipTarget.BATTERY_SAVER, TipTarget.APP)

    @Test fun chargingTipsPreferChargingPage() {
        assertEquals(TipTarget.CHARGING, TipTargets.choose(Tips.KEY_FULL) { it in all })
        assertEquals(TipTarget.CHARGING, TipTargets.choose(Tips.KEY_HOT) { it in all })
    }

    @Test fun fallsBackToBatterySaver() {
        assertEquals(TipTarget.BATTERY_SAVER, TipTargets.choose(Tips.KEY_FULL) { it == TipTarget.BATTERY_SAVER })
    }

    @Test fun fallsBackToAppSettings() {
        assertEquals(TipTarget.APP, TipTargets.choose(Tips.KEY_FULL) { false })
        assertEquals(TipTarget.APP, TipTargets.choose(null) { false })
    }

    @Test fun unknownTipSkipsChargingPage() {
        assertEquals(TipTarget.BATTERY_SAVER, TipTargets.choose("other") { true })
        assertEquals(listOf(TipTarget.BATTERY_SAVER, TipTarget.APP), TipTargets.candidates(null))
    }

    @Test fun labelsMatchTargets() {
        assertEquals("Charging settings", TipTarget.CHARGING.label)
        assertEquals("Battery saver", TipTarget.BATTERY_SAVER.label)
        assertEquals("App settings", TipTarget.APP.label)
    }
}
