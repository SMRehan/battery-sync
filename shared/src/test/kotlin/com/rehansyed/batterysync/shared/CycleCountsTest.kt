package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class CycleCountsTest {
    private val utc = ZoneOffset.UTC
    private val day = 86_400_000L

    // Trimmed from the real privileged payload (battery object).
    private val payload = """{"v":1,"battery":{"cycle_count":1071,"cycle_counts":"6540 11917 13882 15374 15747 15008 13930 12691 6135 4861","charge_full":3950000,"charge_full_design":4550000}}"""

    private fun sessions() = listOf(
        WearSession(0, 1, 0, 100, null),
        WearSession(day, day + 1, 20, 80, null),
        WearSession(2 * day, 2 * day + 1, 50, 50, null), // no gain, ignored
    )

    @Test fun ownEstimateIsTotalPercentChargedOverHundred() {
        val own = CycleCounts.ownEstimate(sessions(), firstReadingMs = 5 * day)!!
        assertEquals(1.6, own.fullCycles, 1e-9)
        assertEquals(WearModel.wear(0, 100) + WearModel.wear(20, 80), own.weightedCycles, 1e-9)
        assertTrue(own.weightedCycles < own.fullCycles + 1e-9)
        // The first charge started before the first stored reading: the earlier one is the start.
        assertEquals(0L, own.sinceMs)
    }

    @Test fun ownEstimateStartsAtFirstReadingWhenOlder() {
        val own = CycleCounts.ownEstimate(listOf(WearSession(10 * day, 10 * day + 1, 0, 50, null)), firstReadingMs = 3 * day)!!
        assertEquals(3 * day, own.sinceMs)
        assertEquals(0.5, own.fullCycles, 1e-9)
    }

    @Test fun ownEstimateNullWithoutCharges() {
        assertNull(CycleCounts.ownEstimate(emptyList(), 1L))
        assertNull(CycleCounts.ownEstimate(listOf(WearSession(0, 1, 40, 40, null)), 1L))
    }

    @Test fun rowsAreOrderedDeviceFirst() {
        val own = OwnCycleEstimate(240.4, 190.0, 1_700_000_000_000L)
        val rows = CycleCounts.rows(312, 1071, own, utc)
        assertEquals(listOf(CycleSource.ANDROID, CycleSource.KERNEL, CycleSource.ESTIMATE), rows.map { it.source })
        assertEquals("312 cycles", rows[0].count)
        assertEquals("1071 cycles", rows[1].count)
        assertEquals("~240 cycles", rows[2].count)
        assertTrue(rows[2].note!!.contains("14 Nov 2023"))
        assertTrue(rows[2].note!!.contains("Weighted wear 190"))
    }

    @Test fun missingSourcesHaveNoRow() {
        assertTrue(CycleCounts.rows(null, null, null).isEmpty())
        val rows = CycleCounts.rows(null, 1071, null)
        assertEquals(listOf(CycleSource.KERNEL), rows.map { it.source })
        assertEquals(listOf(CycleSource.ANDROID), CycleCounts.rows(5, null, null).map { it.source })
        assertEquals("1 cycle", CycleCounts.rows(1, null, null)[0].count)
    }

    @Test fun bestPrefersDeviceCountThenEstimate() {
        val own = OwnCycleEstimate(240.4, 190.0, null)
        assertEquals("312 cycles · Android", CycleCounts.best(312, 1071, own)!!.headline)
        assertEquals("1071 cycles · kernel", CycleCounts.best(null, 1071, own)!!.headline)
        assertEquals("~240 cycles · estimate", CycleCounts.best(null, null, own)!!.headline)
        assertNull(CycleCounts.best(null, null, null))
        // Android reports 0 on a new battery: still a device count.
        assertEquals("0 cycles · Android", CycleCounts.best(0, null, own)!!.headline)
    }

    @Test fun estimateText() {
        assertEquals("~0.4 cycles", CycleCounts.estimateText(0.42))
        assertEquals("~1.0 cycle", CycleCounts.estimateText(1.04))
        assertEquals("~12 cycles", CycleCounts.estimateText(11.6))
    }

    @Test fun histogramFromRealPayload() {
        val raw = Protocol.json.parseToJsonElement(payload).let {
            (it as kotlinx.serialization.json.JsonObject)["battery"].let { b ->
                ((b as kotlinx.serialization.json.JsonObject)["cycle_counts"] as kotlinx.serialization.json.JsonPrimitive).content
            }
        }
        val bands = CycleCounts.bands(raw)!!
        assertEquals(10, bands.size)
        assertEquals("0-10%", bands.first().label)
        assertEquals("90-100%", bands.last().label)
        assertEquals(6540, bands.first().count)
        assertEquals(1f, bands.maxOf { it.share }, 0f)
        assertEquals(15747, bands.maxBy { it.count }.count)
        assertEquals(6540 / 15747f, bands.first().share, 1e-6f)
    }

    @Test fun histogramRejectsBadInput() {
        assertNull(CycleCounts.parseHistogram(null))
        assertNull(CycleCounts.parseHistogram(""))
        assertNull(CycleCounts.parseHistogram("5"))
        assertNull(CycleCounts.parseHistogram("1 2 x 4"))
        assertNull(CycleCounts.parseHistogram("1 -2 3"))
        assertNull(CycleCounts.parseHistogram("0 0 0 0"))
        assertNull(CycleCounts.parseHistogram(List(25) { "1" }.joinToString(" ")))
        assertEquals(listOf(1, 2, 3), CycleCounts.parseHistogram(" 1,2  3 "))
        assertNull(CycleCounts.bands("nope"))
    }

    @Test fun bandLabelsForOtherSizes() {
        assertEquals(listOf("0-50%", "50-100%"), CycleCounts.bandLabels(2))
        assertEquals(listOf("0-25%", "25-50%", "50-75%", "75-100%"), CycleCounts.bandLabels(4))
        assertTrue(CycleCounts.bandLabels(0).isEmpty())
        assertNotNull(CycleCounts.bandLabels(3))
    }
}
