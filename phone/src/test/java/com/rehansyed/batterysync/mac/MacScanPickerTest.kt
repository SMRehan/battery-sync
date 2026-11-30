package com.rehansyed.batterysync.mac

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which advertising Mac the scan connects to when several are paired. */
class MacScanPickerTest {
    private val a = MacScanPicker.Candidate("AA:AA:AA:AA:AA:01", -50)
    private val b = MacScanPicker.Candidate("BB:BB:BB:BB:BB:02", -70)

    @Test fun thePreferredAddressWinsAtOnce() {
        assertEquals(b, MacScanPicker.pick(listOf(a, b), "bb:bb:bb:bb:bb:02", 0))
    }

    @Test fun withoutAPreferenceTheStrongestAfterTheGrace() {
        assertNull(MacScanPicker.pick(listOf(a, b), null, 100))
        assertEquals(a, MacScanPicker.pick(listOf(a, b), null, MacScanPicker.GRACE_MS))
    }

    @Test fun anotherPairedMacsAddressIsPassedOver() {
        assertEquals(b, MacScanPicker.pick(listOf(a, b), null, MacScanPicker.GRACE_MS, avoid = setOf("aa:aa:aa:aa:aa:01")))
        // A sync never settles for it; pairing does, but only after waiting for another one.
        assertNull(MacScanPicker.pick(listOf(a), null, 20_000, avoid = setOf(a.address)))
        assertNull(MacScanPicker.pick(listOf(a), null, MacScanPicker.AVOID_GRACE_MS - 1, avoid = setOf(a.address), allowAvoided = true))
        assertEquals(a, MacScanPicker.pick(listOf(a), null, MacScanPicker.AVOID_GRACE_MS, avoid = setOf(a.address), allowAvoided = true))
    }
}
