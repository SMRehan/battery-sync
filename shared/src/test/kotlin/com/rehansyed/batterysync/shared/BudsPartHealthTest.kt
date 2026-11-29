package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BudsPartHealthTest {
    private val m = 60_000L
    private val h = 60 * m
    private val rated = RatedLifeTable.resolve("Pixel Buds Pro 2", null) // 8 h per bud, 22 h case-only

    private fun left(t: Long, l: Int, charging: Boolean? = null) = StoredReading(t, l, left = l, leftCharging = charging)

    /** A linear discharge of the left bud from [from] to [to] over [hours] with a reading every 30 minutes; ends with a charging row. */
    private fun leftStretch(start: Long, from: Int, to: Int, hours: Double, charge: Boolean = true): List<StoredReading> {
        val n = (hours * 2).toInt()
        val rows = (0..n).map { i -> left(start + i * 30 * m, from - ((from - to) * i) / n) }
        return if (charge) rows + left(start + n * 30 * m + 10 * m, to, charging = true) else rows
    }

    private fun three(vararg hours: Double): List<StoredReading> {
        var t = 0L
        val out = ArrayList<StoredReading>()
        for (x in hours) { out += leftStretch(t, 100, 50, x); t += 100 * h }
        return out
    }

    @Test fun leftHealthFromItsOwnStretches() {
        // 50 points in 3 h = 6 h per 100 %, against a rated 8 h = 75 %
        val l = BudsPartHealth.estimate(three(3.0, 3.0, 3.0), rated).single { it.part == BudPart.LEFT }
        assertEquals(3, l.stretches); assertEquals(0, l.moreNeeded)
        assertEquals(6.0, l.measuredHours!!, 0.01)
        assertEquals(75.0, l.healthPct!!, 0.5)
        assertEquals("75%", BudsPartHealth.valueText(l))
        assertTrue(BudsPartHealth.detailText(l).contains("3 cycles"))
    }

    @Test fun medianIgnoresAnOutlier() {
        val l = BudsPartHealth.estimate(three(3.0, 3.0, 3.0, 3.0, 1.0), rated).single()
        assertEquals(6.0, l.measuredHours!!, 0.01)
    }

    @Test fun twoStretchesIsStillLearning() {
        val l = BudsPartHealth.estimate(three(3.0, 3.0), rated).single()
        assertEquals(2, l.stretches)
        assertNull(l.measuredHours); assertNull(l.healthPct)
        assertEquals(1, l.moreNeeded)
        assertEquals("Learning: 1 more cycle", BudsPartHealth.valueText(l))
        assertEquals("Learning: 3 more cycles", BudsPartHealth.valueText(BudsPartHealth.estimate(listOf(left(0, 100)), rated).single()))
    }

    @Test fun chargingStretchesAreExcluded() {
        // a drop whose readings are flagged as charging is not a discharge
        val flagged = (0..6).map { i -> left(i * 30 * m, 100 - i * 8, charging = true) }
        val l = BudsPartHealth.estimate(three(3.0, 3.0) + flagged.map { it.copy(timestampMs = it.timestampMs + 500 * h) }, rated).single()
        assertEquals(2, l.stretches)
        assertNull(l.healthPct)
    }

    @Test fun aRiseWithoutAChargingFlagEndsTheStretch() {
        // 100 -> 70, back up to 90 (unflagged charge), then 90 -> 60: two stretches of 30 points, not one of 40
        val rows = listOf(left(0, 100), left(1 * h, 85), left(2 * h, 70), left(3 * h, 90), left(4 * h, 75), left(5 * h, 60))
        val st = BudsPartHealth.budStretches(rows, BudPart.LEFT, 8.0, BudsPartHealth.MAX_GAP_MS, 10)
        assertEquals(2, st.size)
        assertEquals(6.667, st[0].second, 0.01) // 30 points in 2 h
        assertEquals(6.667, st[1].second, 0.01)
    }

    @Test fun gapsBeyondTheHoleAreNotBridged() {
        val rows = listOf(left(0, 100), left(5 * h, 60))
        assertTrue(BudsPartHealth.budStretches(rows, BudPart.LEFT, 8.0, BudsPartHealth.MAX_GAP_MS, 10).isEmpty())
        // a hole splits a long drop; the halves are each under the minimum
        val split = listOf(left(0, 100), left(1 * h, 95), left(5 * h, 60), left(6 * h, 55))
        assertTrue(BudsPartHealth.budStretches(split, BudPart.LEFT, 8.0, BudsPartHealth.MAX_GAP_MS, 10).isEmpty())
    }

    @Test fun smallDropsDoNotCount() {
        val rows = listOf(left(0, 100), left(1 * h, 96), left(2 * h, 92))
        assertTrue(BudsPartHealth.budStretches(rows, BudPart.LEFT, 8.0, BudsPartHealth.MAX_GAP_MS, 10).isEmpty())
    }

    @Test fun idleTimeAtTheEdgesIsTrimmed() {
        // 2 h sitting at 100, then 100 -> 50 over 3 h, then 1 h sitting at 50: still 6 h per 100 %
        val rows = listOf(left(0, 100), left(1 * h, 100), left(2 * h, 100), left(3 * h, 90), left(4 * h, 70), left(5 * h, 50), left(6 * h, 50))
        val st = BudsPartHealth.budStretches(rows, BudPart.LEFT, 8.0, BudsPartHealth.MAX_GAP_MS, 10)
        assertEquals(1, st.size)
        assertEquals(6.0, st[0].second, 0.01)
    }

    @Test fun aStretchTooSlowToBeListeningIsDropped() {
        // 20 points in 30 hours (an idle bud) would be 150 h per 100 %, far past 2.5 x the rated 8 h
        val rows = (0..30).map { left(it * h, 100 - (it * 20) / 30) }
        assertTrue(BudsPartHealth.budStretches(rows, BudPart.LEFT, 8.0, BudsPartHealth.MAX_GAP_MS, 10).isEmpty())
    }

    @Test fun healthIsCapped() {
        val l = BudsPartHealth.estimate(three(6.0, 6.0, 6.0), rated).single() // 12 h per 100 % vs 8 h
        assertEquals(BudsPartHealth.MAX_HEALTH_PCT, l.healthPct!!, 0.0)
    }

    @Test fun leftAndRightAreIndependent() {
        val rows = three(3.0, 3.0, 3.0).map { it.copy(right = it.left!!.let { v -> (v - 1).coerceAtLeast(0) }, rightCharging = it.leftCharging) }
        val parts = BudsPartHealth.estimate(rows, rated)
        assertEquals(listOf(BudPart.LEFT, BudPart.RIGHT), parts.map { it.part })
        assertEquals(parts[0].stretches, parts[1].stretches)
        // a part that never reported is not listed
        assertFalse(parts.any { it.part == BudPart.CASE })
    }

    @Test fun userRatedLifeChangesTheEarbudsDenominator() {
        val user = RatedLifeTable.resolve("Pixel Buds Pro 2", 12.0)
        val l = BudsPartHealth.estimate(three(3.0, 3.0, 3.0), user).single()
        assertEquals(50.0, l.healthPct!!, 0.5) // 6 h of 12 h
    }

    @Test fun noRatedLifeMeansNoPercentage() {
        val none = RatedLifeTable.resolve("JBL Tune", null)
        val l = BudsPartHealth.estimate(three(3.0, 3.0, 3.0), none).single()
        assertNull(l.healthPct)
        assertEquals("No rated life", BudsPartHealth.valueText(l))
    }

    // ---- case ----

    /** The case drops 36 points while both buds charge 0 -> 100 (a spec-like case: 100 x 8 h / 36 = 22.2 h), then recharges. */
    private fun caseCycle(start: Long): List<StoredReading> = listOf(
        StoredReading(start, 50, 0, 0, 100),
        StoredReading(start + 20 * m, 50, 33, 33, 88),
        StoredReading(start + 40 * m, 50, 66, 66, 76),
        StoredReading(start + 60 * m, 50, 100, 100, 64),
        StoredReading(start + 80 * m, 50, 100, 100, 64, caseCharging = true),
    )

    @Test fun caseHealthFromEarbudChargeItDelivered() {
        val rows = (0 until 3).flatMap { caseCycle(it * 24 * h) }
        val c = BudsPartHealth.estimate(rows, rated).single { it.part == BudPart.CASE }
        assertEquals(22.0, c.ratedHours!!, 0.0)
        assertEquals(3, c.stretches)
        assertEquals(22.2, c.measuredHours!!, 0.1)
        assertEquals(101.0, c.healthPct!!, 1.0)
    }

    @Test fun caseNeedsThreeCyclesToo() {
        val c = BudsPartHealth.estimate((0 until 2).flatMap { caseCycle(it * 24 * h) }, rated).single { it.part == BudPart.CASE }
        assertNull(c.healthPct); assertEquals(1, c.moreNeeded)
    }

    @Test fun caseDrainWithoutEarbudChargeIsNotACycle() {
        val rows = (0 until 4).flatMap { k ->
            val s = k * 24 * h
            listOf(StoredReading(s, 50, 80, 80, 100), StoredReading(s + h, 50, 80, 80, 90), StoredReading(s + 2 * h, 50, 80, 80, 80),
                StoredReading(s + 3 * h, 50, 80, 80, 80, caseCharging = true))
        }
        val c = BudsPartHealth.estimate(rows, rated).single { it.part == BudPart.CASE }
        assertEquals(0, c.stretches)
    }

    @Test fun caseOfAnUnknownModelHasNoRating() {
        val none = RatedLifeTable.resolve("JBL Tune", 6.0)
        val c = BudsPartHealth.estimate((0 until 3).flatMap { caseCycle(it * 24 * h) }, none).single { it.part == BudPart.CASE }
        assertNull(c.ratedHours); assertNull(c.healthPct)
        assertEquals("No rated life", BudsPartHealth.valueText(c))
        assertTrue(BudsPartHealth.detailText(c).contains("spec"))
    }

    @Test fun sourceLines() {
        assertEquals("Rated life: from the model's spec (Pixel Buds Pro 2, 8 h per earbud with noise cancelling on)", BudsPartHealth.sourceText(rated))
        assertEquals("Rated life: your value, 12 h per earbud; case from the model's spec", BudsPartHealth.sourceText(RatedLifeTable.resolve("Pixel Buds Pro 2", 12.0)))
        assertEquals("Rated life: your value, 6 h per earbud", BudsPartHealth.sourceText(RatedLifeTable.resolve("JBL Tune", 6.0)))
        assertTrue(BudsPartHealth.sourceText(RatedLifeTable.resolve("JBL Tune", null)).startsWith("Rated life: none yet"))
    }
}
