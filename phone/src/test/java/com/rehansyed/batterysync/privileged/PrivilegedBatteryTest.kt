package com.rehansyed.batterysync.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrivilegedBatteryTest {
    // Trimmed from a real collector payload.
    private val payload = """{"v":1,"battery":{"node":"battery","capacity":29,"charge_full":3950000,"charge_full_design":4550000,"cycle_count":1071,"cycle_counts":"6540 11917 13882 15374 15747 15008 13930 12691 6135 4861","health_indi_cap":85,"manufacturing_date":1687305600,"first_usage_date":1698537600}}"""

    @Test fun parsesCycleFieldsFromRealPayload() {
        val b = PrivilegedBattery.parse(payload)!!
        assertEquals(1071, b.cycleCount)
        assertEquals("6540 11917 13882 15374 15747 15008 13930 12691 6135 4861", b.cycleCountsRaw)
        assertEquals(1687305600L, b.manufacturingDateS)
        assertEquals(1698537600L, b.firstUsageDateS)
        assertEquals(3950000L, b.chargeFullUah)
        assertEquals(4550000L, b.chargeFullDesignUah)
        assertEquals(85, b.healthIndiCap)
    }

    @Test fun missingFieldsAreNull() {
        val b = PrivilegedBattery.parse("""{"v":1,"battery":{"capacity":50}}""")!!
        assertNull(b.cycleCount)
        assertNull(b.cycleCountsRaw)
        assertNull(b.manufacturingDateS)
        assertNull(b.chargeFullUah)
    }
}
