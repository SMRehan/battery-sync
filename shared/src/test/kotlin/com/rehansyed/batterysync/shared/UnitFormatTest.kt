package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Test

class UnitFormatTest {
    @Test fun temperature() {
        assertEquals("31.4 °C", UnitFormat.formatTemp(31.4f, TempUnit.CELSIUS))
        assertEquals("88.5 °F", UnitFormat.formatTemp(31.4f, TempUnit.FAHRENHEIT))
        assertEquals("104 °F", UnitFormat.formatTempWhole(40f, TempUnit.FAHRENHEIT))
        assertEquals("32.0", UnitFormat.tempValue(0f, TempUnit.FAHRENHEIT))
    }

    @Test fun milliamps() {
        assertEquals("+1,612 mA", UnitFormat.formatCurrent(1612, 4200, CurrentUnit.MA))
        assertEquals("−412 mA", UnitFormat.formatCurrent(-412, null, CurrentUnit.MA))
        assertEquals("412 mA", UnitFormat.formatCurrent(-412, null, CurrentUnit.MA, signed = false))
    }

    @Test fun watts() {
        assertEquals("+6.8 W", UnitFormat.formatCurrent(1612, 4200, CurrentUnit.WATT))
        // No voltage: the nominal 3.85 V.
        assertEquals("−1.6 W", UnitFormat.formatCurrent(-412, null, CurrentUnit.WATT))
    }

    @Test fun percentPerHour() {
        assertEquals("+32 %/h", UnitFormat.formatCurrent(1612, 4200, CurrentUnit.PERCENT_PER_HOUR, 5000.0))
        assertEquals("−8.2 %/h", UnitFormat.formatCurrent(-412, 4000, CurrentUnit.PERCENT_PER_HOUR, 5000.0))
    }

    @Test fun percentPerHourWithoutCapacityFallsBackToMilliamps() {
        val t = UnitFormat.current(-412, 4000, null, CurrentUnit.PERCENT_PER_HOUR)
        assertEquals("−412", t.value)
        assertEquals("mA", t.unit)
    }

    @Test fun parsing() {
        assertEquals(TempUnit.CELSIUS, TempUnit.parse(null))
        assertEquals(TempUnit.FAHRENHEIT, TempUnit.parse("FAHRENHEIT"))
        assertEquals(CurrentUnit.WATT, CurrentUnit.parse("WATT"))
        assertEquals(CurrentUnit.MA, CurrentUnit.parse("nonsense"))
    }
}
