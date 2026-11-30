package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The merge with several sources (the phone, two Macs, Home Assistant): per value the freshest wins, valueSources says which. */
class MacMergeManyTest {
    private val addr = "02:00:5E:10:00:01"
    private val t0 = 1_800_000_000_000L
    private val mbp = MacMerge.MacId("mbp", "MacBook Pro")
    private val mini = MacMerge.MacId("mini", "Mac mini", desktop = true)

    private fun phone(level: Int = 50, at: Long = t0) = BatteryState(
        deviceId = addr, name = "Keychron K6", kind = DeviceKind.OTHER, level = level, chargeState = ChargeState.UNKNOWN, connected = true, timestampMs = at,
    )
    private fun dev(level: Int?, at: Long, a: String? = addr) = MacDevice(addr = a, name = "Keychron K6", kind = "OTHER", level = level, readingAtMs = at)

    @Test fun phoneThenMacThenOtherMacFreshestPerValue() {
        // The phone's reading is the oldest; MacBook Pro's is newer by a minute and wins; Mac mini's older one does not.
        var s = phone(50, t0)
        s = MacMerge.merge(s, dev(60, t0 + 60_000), t0 + 60_000, mac = mbp)
        assertEquals(60, s.level); assertEquals("mac:mbp", s.valueSources!!["level"]); assertEquals("mbp", s.viaMacId)
        s = MacMerge.merge(s, dev(70, t0 + 10_000), t0 + 10_000, mac = mini)
        assertEquals(60, s.level); assertEquals("mac:mbp", s.valueSources!!["level"]); assertEquals("mbp", s.viaMacId)
        assertEquals(mapOf("mini" to "Mac mini"), s.alsoMacs)
        // Later the mini reads again, newer than the MacBook's by more than 30 s: it takes over, the MacBook becomes "also".
        s = MacMerge.merge(s, dev(65, t0 + 120_000), t0 + 120_000, mac = mini)
        assertEquals(65, s.level); assertEquals("mac:mini", s.valueSources!!["level"]); assertEquals("mini", s.viaMacId); assertEquals("Mac mini", s.viaMacName)
        assertEquals(true, s.viaMacDesktop)
        assertEquals(mapOf("mbp" to "MacBook Pro"), s.alsoMacs)
    }

    @Test fun thePhoneKeepsItsValueInsideTheToleranceAndForTwoMacs() {
        val s0 = phone(50, t0)
        val s1 = MacMerge.merge(s0, dev(55, t0 + 30_000), t0 + 30_000, mac = mbp) // exactly 30 s: the phone
        assertEquals(50, s1.level); assertNull(s1.valueSources); assertNull(s1.viaMacId)
        assertEquals(mapOf("mbp" to "MacBook Pro"), s1.alsoMacs)
        val s2 = MacMerge.merge(s1, dev(58, t0 + 31_000), t0 + 31_000, mac = mini) // 31 s: the mini
        assertEquals(58, s2.level); assertEquals("mini", s2.viaMacId)
        assertEquals(setOf("mbp"), s2.alsoMacs!!.keys)
    }

    @Test fun aMacReplacesItsOwnEarlierValueWhateverItsTime() {
        var s = MacMerge.merge(phone(50, t0), dev(60, t0 + 60_000), t0 + 60_000, mac = mbp)
        s = MacMerge.merge(s, dev(40, t0 + 61_000), t0 + 61_000, mac = mbp)
        assertEquals(40, s.level)
        // A Mac that stops reporting a value drops it; its own level goes back to the phone's.
        s = MacMerge.merge(s, dev(null, t0 + 62_000), t0 + 62_000, mac = mbp)
        assertEquals(40, s.level) // the stored level stays when nothing else supplies one
    }

    @Test fun homeAssistantTakesPartInTheSameRule() {
        var s = MacMerge.merge(phone(50, t0), dev(60, t0 + 60_000), t0 + 60_000, mac = mbp)
        s = MacMerge.merge(s, dev(70, t0 + 200_000), t0 + 200_000, MacMerge.SRC_HOME_ASSISTANT)
        assertEquals(70, s.level); assertEquals("ha", s.valueSources!!["level"])
        // The Mac's older reading does not take it back.
        s = MacMerge.merge(s, dev(61, t0 + 100_000), t0 + 100_000, mac = mbp)
        assertEquals(70, s.level)
    }

    @Test fun aPlainMacLabelFromBeforeMacIdsBelongsToTheMacThatNamesIt() {
        val old = phone(50, t0).copy(level = 60, valueSources = mapOf("level" to "mac"), readingAtMs = t0 + 60_000)
        val s = MacMerge.merge(old, dev(62, t0 + 70_000), t0 + 70_000, mac = mbp)
        assertEquals(62, s.level); assertEquals("mac:mbp", s.valueSources!!["level"])
    }

    @Test fun macOnlyRowsFromTwoMacsKeepTheFreshestAndRecordTheOther() {
        val first = MacMerge.macOnly(dev(40, t0, a = null), t0, "macdev:k|OTHER", mbp)!!
        assertTrue(first.fromMac); assertEquals("mbp", first.viaMacId); assertEquals("mac:mbp", first.valueSources!!["level"])
        // The mini, 10 s older: the MacBook's row stays and the mini is noted.
        val a = MacMerge.mergeMacOnly(first, dev(41, t0 - 10_000, a = null), t0 - 10_000, mini)
        assertEquals(40, a.level); assertEquals("mbp", a.viaMacId); assertEquals(setOf("mini"), a.alsoMacs!!.keys)
        // The MacBook again: replaces its own row, mini stays noted.
        val b = MacMerge.mergeMacOnly(a, dev(39, t0 + 5_000, a = null), t0 + 5_000, mbp)
        assertEquals(39, b.level); assertEquals(setOf("mini"), b.alsoMacs!!.keys)
        // The mini a minute later: takes the row over, the MacBook becomes "also".
        val c = MacMerge.mergeMacOnly(b, dev(38, t0 + 65_000, a = null), t0 + 65_000, mini)
        assertEquals(38, c.level); assertEquals("mini", c.viaMacId); assertEquals(setOf("mbp"), c.alsoMacs!!.keys)
        // The MacBook stops listing it: only noted away from "also", the mini still lists it.
        val (d, seen) = MacMerge.lostBy(c, "mbp")
        assertNull(d.alsoMacs); assertEquals("mini", d.viaMacId); assertTrue(seen)
        // The mini (the supplier) stops while the MacBook still lists it: the MacBook takes over.
        val (e, seenE) = MacMerge.lostBy(c, "mini")
        assertEquals("mbp", e.viaMacId); assertEquals("MacBook Pro", e.viaMacName); assertNull(e.alsoMacs); assertTrue(seenE)
        assertEquals("mac:mbp", e.valueSources!!["level"])
        // The last one standing stops: nobody lists it.
        assertEquals(false, MacMerge.lostBy(d, "mini").second)
    }

    @Test fun aDesktopMacIsOneWithoutABattery() {
        assertTrue(MacMerge.isDesktop(MacInfo(id = "m", model = "Mac14,12")))
        assertTrue(MacMerge.isDesktop(MacInfo(id = "m", model = "Macmini9,1", battery = MacBattery(level = 50))))
        assertEquals(false, MacMerge.isDesktop(MacInfo(id = "m", model = "Mac14,9", battery = MacBattery(level = 50))))
    }

    @Test fun theConnectionSourceUsesTheNamedMacAndItsGlyph() {
        val s = MacMerge.macOnly(dev(40, t0, a = null), t0, "macdev:k|OTHER", mini)!!
        assertEquals(ConnectionSource.ViaMac("Mac mini", true), ConnectionSource.of(s))
        assertEquals(ConnectionSource.Glyph.DESKTOP, ConnectionSource.of(s).glyph)
        val merged = MacMerge.merge(phone(50, t0), dev(60, t0 + 60_000), t0 + 60_000, mac = mbp)
        assertEquals(ConnectionSource.ViaMac("MacBook Pro"), ConnectionSource.of(merged))
        assertEquals(ConnectionSource.Glyph.LAPTOP, ConnectionSource.of(merged).glyph)
    }

    @Test fun theSourceNoteNamesTheMac() {
        val s = MacMerge.macOnly(dev(40, t0, a = null), t0, "macdev:k|OTHER", mini)!!
        assertEquals("From Mac mini.", MacMerge.sourceNote(s)!!.first)
        val merged = MacMerge.merge(phone(50, t0), dev(60, t0 + 60_000), t0 + 60_000, mac = mbp)
        assertEquals("Partly from your Mac.", MacMerge.sourceNote(merged)!!.first)
    }
}
