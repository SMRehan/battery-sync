package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

private val UTC: ZoneId = ZoneOffset.UTC
private const val MIN = 60_000L
private const val HOUR = 3_600_000L
private const val DAY = 24 * HOUR

private fun at(date: String, hh: Int, mm: Int = 0): Long =
    LocalDate.parse(date).atStartOfDay(UTC).plusHours(hh.toLong()).plusMinutes(mm.toLong()).toInstant().toEpochMilli()

class PredictionScoringTest {
    @Test fun meanAbsoluteErrorAndDays() {
        val r = listOf(
            ResolvedPrediction(at("2026-11-01", 20), 10),
            ResolvedPrediction(at("2026-11-02", 20), -20),
            ResolvedPrediction(at("2026-11-02", 22), 3),
            ResolvedPrediction(at("2026-11-04", 20), 15),
        )
        val t = PredictionScoring.trackRecord(r, UTC)!!
        assertEquals(12, t.meanAbsErrorMin) // (10+20+3+15)/4 = 12
        assertEquals(3, t.days)
        assertEquals("off by 12 min on average, 3 days", PredictionScoring.text(r, UTC))
    }

    @Test fun timeOnAnotherDayCarriesTheDayName() {
        val zone = ZoneOffset.UTC
        val now = java.time.LocalDateTime.of(2026, 11, 28, 13, 26).toInstant(ZoneOffset.UTC).toEpochMilli()
        val sameDay = java.time.LocalDateTime.of(2026, 11, 28, 23, 40).toInstant(ZoneOffset.UTC).toEpochMilli()
        val tomorrow = java.time.LocalDateTime.of(2026, 11, 29, 13, 8).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals("23:40", UsualTimes.clockOnDay(sameDay, now, zone))
        assertEquals("Sun 13:08", UsualTimes.clockOnDay(tomorrow, now, zone))
    }

    @Test fun stalePredictionsAreNotShown() {
        val now = 1_000_000_000L
        assertFalse(PredictionRules.showable(PredictionKind.CHARGE_AGAIN, now - 4 * 60_000L, now))
        assertTrue(PredictionRules.showable(PredictionKind.CHARGE_AGAIN, now + 60_000L, now))
        assertTrue(PredictionRules.showable(PredictionKind.HEALTH_80, now - 1, now))
    }

    @Test fun learningTextUntilThreeDays() {
        assertEquals("Learning: 3 more days", PredictionScoring.text(emptyList(), UTC))
        val one = listOf(ResolvedPrediction(at("2026-11-01", 20), 5), ResolvedPrediction(at("2026-11-01", 21), 7))
        assertEquals("Learning: 2 more days", PredictionScoring.text(one, UTC))
        val two = one + ResolvedPrediction(at("2026-11-02", 21), 7)
        assertEquals("Learning: 1 more day", PredictionScoring.text(two, UTC))
        assertEquals("Learning: 1 more day", PredictionScoring.learning(0))
    }

    @Test fun singleDayWordingWhenScored() {
        assertEquals("off by 14 min on average, 1 day", TrackRecord(14, 1).text)
    }
}

class PredictionRulesTest {
    private val k = PredictionKind.CHARGE_AGAIN

    @Test fun levelCrossingResolves() {
        val open = PredictionRules.resolve(k, 30, 0, 0, Observation(1, 31, false))
        assertEquals(PredictionStatus.OPEN, open)
        assertEquals(PredictionStatus.RESOLVED, PredictionRules.resolve(k, 30, 0, 0, Observation(1, 30, false)))
    }

    @Test fun pluggedInExpiresDischargePrediction() {
        assertEquals(PredictionStatus.EXPIRED, PredictionRules.resolve(k, 30, 0, 0, Observation(1, 50, true)))
    }

    @Test fun olderThan36hExpires() {
        assertEquals(PredictionStatus.EXPIRED, PredictionRules.resolve(k, 30, 0, 0, Observation(36 * HOUR + 1, 50, false)))
        assertEquals(PredictionStatus.OPEN, PredictionRules.resolve(k, 30, 0, 0, Observation(36 * HOUR - 1, 50, false)))
    }

    @Test fun chargeAlarmResolvesWhenReachedAndExpiresOnUnplug() {
        val a = PredictionKind.TARGET_CHARGE_ALARM
        assertEquals(PredictionStatus.RESOLVED, PredictionRules.resolve(a, 80, 0, 0, Observation(1, 80, true)))
        assertEquals(PredictionStatus.OPEN, PredictionRules.resolve(a, 80, 0, 0, Observation(1, 60, true)))
        assertEquals(PredictionStatus.EXPIRED, PredictionRules.resolve(a, 80, 0, 0, Observation(1, 60, false)))
    }

    @Test fun usualChargeResolvesOnPlugIn() {
        val u = PredictionKind.LEVEL_AT_USUAL_CHARGE
        assertEquals(PredictionStatus.OPEN, PredictionRules.resolve(u, 20, 0, HOUR, Observation(1, 50, false)))
        assertEquals(PredictionStatus.RESOLVED, PredictionRules.resolve(u, 20, 0, HOUR, Observation(2, 50, true)))
    }

    @Test fun earbudsResolveOnlyOnConnectNearTheUse() {
        val e = PredictionKind.EARBUDS_BEFORE_USE
        val predicted = 10 * HOUR
        assertEquals(PredictionStatus.OPEN, PredictionRules.resolve(e, null, 0, predicted, Observation(2 * HOUR, 40, false, connectEvent = true)))
        assertEquals(PredictionStatus.RESOLVED, PredictionRules.resolve(e, null, 0, predicted, Observation(8 * HOUR, 40, false, connectEvent = true)))
        assertEquals(PredictionStatus.EXPIRED, PredictionRules.resolve(e, null, 0, predicted, Observation(23 * HOUR, 40, false)))
    }

    @Test fun healthPredictionNeverExpires() {
        assertEquals(PredictionStatus.OPEN, PredictionRules.resolve(PredictionKind.HEALTH_80, 80, 0, 400 * DAY, Observation(300 * DAY, 100, false)))
    }

    @Test fun remakeOnlyWhenMovedMoreThan15MinutesOrTargetChanged() {
        val now = 1_000 * MIN
        fun remake(newAt: Long, newTarget: Int = 30) =
            PredictionRules.shouldRemake(k, now + 100 * MIN, 30, newAt, newTarget, now)
        assertFalse(remake(now + 114 * MIN))
        assertTrue(remake(now + 116 * MIN))
        assertTrue(remake(now + 100 * MIN, newTarget = 20))
        // a level prediction whose time has passed still follows the rate
        assertTrue(PredictionRules.shouldRemake(k, now - 60 * MIN, 30, now + 30 * MIN, 30, now))
        // a plug-in prediction whose time has passed stays put until it happens
        assertFalse(PredictionRules.shouldRemake(PredictionKind.LEVEL_AT_USUAL_CHARGE, now - 60 * MIN, 20, now + 20 * HOUR, 18, now))
    }

    @Test fun errorIsActualMinusPredicted() {
        assertEquals(-14, PredictionRules.errorMin(100 * MIN, 114 * MIN))
        assertEquals(14, PredictionRules.errorMin(114 * MIN, 100 * MIN))
    }
}

class UsualTimesTest {
    @Test fun usualChargeIsMedianPlugInMinute() {
        val starts = listOf(at("2026-11-01", 22, 30), at("2026-11-02", 23, 0), at("2026-11-03", 22, 0))
        assertEquals(22 * 60 + 30, UsualTimes.usualChargeMinute(starts, null, UTC))
    }

    @Test fun needsThreeDays() {
        val starts = listOf(at("2026-11-01", 22), at("2026-11-01", 23), at("2026-11-02", 22))
        assertNull(UsualTimes.usualChargeMinute(starts, null, UTC))
        assertEquals(1, UsualTimes.learningDays(starts, UTC))
    }

    @Test fun overnightMedianDoesNotWrapWrongly() {
        // 23:30, 00:10, 00:30 are all around midnight; the median is 00:10, not 12:00-ish.
        val starts = listOf(at("2026-11-01", 23, 30), at("2026-11-03", 0, 10), at("2026-11-04", 0, 30))
        assertEquals(10, UsualTimes.usualChargeMinute(starts, null, UTC))
    }

    @Test fun weekdayWeekendSplitFromEightSessions() {
        // 2026-11-02 is a Monday. Five weekday sessions at 22:00, three weekend ones at 01:00.
        val weekdays = listOf("2026-11-02", "2026-11-03", "2026-11-04", "2026-11-05", "2026-11-06").map { at(it, 22) }
        val weekends = listOf("2026-11-07", "2026-11-08", "2026-11-14").map { at(it, 1) }
        val all = weekdays + weekends
        assertEquals(22 * 60, UsualTimes.usualChargeMinute(all, false, UTC))
        assertEquals(60, UsualTimes.usualChargeMinute(all, true, UTC))
        // fewer than 8 sessions: one answer for all days
        val few = weekdays.take(3) + weekends.take(2)
        assertEquals(UsualTimes.usualChargeMinute(few, false, UTC), UsualTimes.usualChargeMinute(few, true, UTC))
    }

    @Test fun nextUsualChargeIsInTheFuture() {
        val starts = listOf(at("2026-11-01", 22), at("2026-11-02", 22), at("2026-11-03", 22))
        assertEquals(at("2026-11-05", 22), UsualTimes.nextUsualCharge(starts, at("2026-11-05", 9), UTC))
        assertEquals(at("2026-11-06", 22), UsualTimes.nextUsualCharge(starts, at("2026-11-05", 23), UTC))
        assertNull(UsualTimes.nextUsualCharge(starts.take(2), at("2026-11-05", 9), UTC))
    }

    @Test fun batteryAtUsualChargeUsesTheRate() {
        val level = UsualTimes.batteryAtUsualCharge(Predictor(), 80, 0, 5 * HOUR, 0, 6.0, emptyMap())!!
        // recent-only 6 %/h for 5 h: 80 - 30 = 50
        assertEquals(50, level)
        assertNull(UsualTimes.batteryAtUsualCharge(Predictor(), 80, 0, 5 * HOUR, 0, null, emptyMap()))
        assertNull(UsualTimes.batteryAtUsualCharge(Predictor(), 80, 5 * HOUR, 0, 0, 6.0, emptyMap()))
    }

    @Test fun earbudsUsualUseIsMedianFirstConnectionPerWeekday() {
        // Mondays 2026-11-02, 09, 16 first connect 08:10, 08:00, 08:20 (plus later connections same days).
        val mondays = listOf("2026-11-02" to 10, "2026-11-09" to 0, "2026-11-16" to 20)
        val times = mondays.flatMap { (d, m) -> listOf(at(d, 8, m), at(d, 13, 0)) } + at("2026-11-03", 19)
        assertEquals(8 * 60 + 10, UsualTimes.usualFirstUseMinute(times, java.time.DayOfWeek.MONDAY, UTC))
        // Tuesday has one first use only: falls back to all days' median (08:10 among 08:00 08:10 08:20 19:00 -> 08:15)
        assertEquals(8 * 60 + 15, UsualTimes.usualFirstUseMinute(times, java.time.DayOfWeek.TUESDAY, UTC))
        assertNull(UsualTimes.usualFirstUseMinute(times.take(2), java.time.DayOfWeek.MONDAY, UTC))
    }

    @Test fun nextUsualUseAndAdvice() {
        val mondays = listOf("2026-11-02", "2026-11-09", "2026-11-16").map { at(it, 8, 10) }
        val now = at("2026-11-22", 21) // Sunday evening
        val use = UsualTimes.nextUsualUse(mondays, now, UTC)!!
        assertEquals(at("2026-11-23", 8, 10), use)
        val advice = EarbudsAdvisor.decide(level = 22, charging = false, nowMs = now, useAtMs = use, drainPctPerHour = 0.2, zone = UTC)!!
        assertEquals("Charge before your usual 08:10 use", advice.text)
        assertNull(EarbudsAdvisor.decide(60, false, now, use, 0.2, UTC))
        assertNull(EarbudsAdvisor.decide(22, true, now, use, 0.2, UTC)) // already charging
        // Drain matters: 40 % now, 1.5 %/h for 11 h leaves 23 %.
        assertNotNull(EarbudsAdvisor.decide(40, false, now, use, 1.5, UTC))
    }
}

class DrainBaselineTest {
    private fun pt(min: Int, level: Int, screen: Boolean?, charging: Boolean = false) =
        ReadingPoint(min * MIN, level, charging, screen)

    /** One reading every 10 minutes losing [pctPerHour]. */
    private fun run(startMin: Int, startLevel: Int, minutes: Int, pctPerHour: Double, screen: Boolean) =
        (0..minutes step 10).map { pt(startMin + it, (startLevel - pctPerHour * it / 60).toInt(), screen) }

    @Test fun samplesAreCutByScreenState() {
        val points = run(0, 90, 60, 6.0, true) + run(70, 80, 100, 1.0, false)
        val s = DrainRates.samples(points)
        assertTrue(s.any { it.screenOn && it.ratePctPerHour in 5.0..7.0 })
        assertTrue(s.any { !it.screenOn && it.ratePctPerHour < 2.5 })
    }

    @Test fun chargingBreaksSamples() {
        val points = listOf(pt(0, 50, true), pt(30, 48, true), pt(40, 60, true, charging = true), pt(50, 62, true, charging = true))
        assertTrue(DrainRates.samples(points).none { it.endMs >= 40 * MIN })
    }

    private fun sampleList(on: List<Double>, off: List<Double>) =
        on.map { DrainSample(true, it, 3, 0) } + off.map { DrainSample(false, it, 3, 0) }

    @Test fun baselineMedianAndMadPerState() {
        val b = DrainRates.baseline(sampleList(listOf(4.0, 5.0, 6.0, 5.0, 4.0, 6.0, 5.0, 7.0, 3.0), emptyList()))
        assertEquals(5.0, b.screenOn!!.median, 1e-9)
        assertEquals(1.0, b.screenOn!!.mad, 1e-9) // |x-5| = 1,0,1,0,1,1,0,2,2 -> sorted 0,0,0,1,1,1,1,2,2 -> 1
        assertNull(b.screenOff) // no samples
    }

    @Test fun fewerThanEightSamplesFallBackToFixed12() {
        val b = DrainRates.baseline(sampleList(listOf(4.0, 5.0, 6.0), emptyList()))
        assertNull(b.screenOn)
        val (threshold, learned) = DrainRates.threshold(b, true)
        assertEquals(12.0, threshold, 1e-9)
        assertFalse(learned)
        assertNotNull(DrainRates.evaluate(DrainSample(true, 13.0, 5, 0), b))
        assertNull(DrainRates.evaluate(DrainSample(true, 11.0, 5, 0), b))
    }

    @Test fun learnedThresholdIsMedianPlus3Mad() {
        val b = DrainRates.baseline(sampleList(listOf(4.0, 5.0, 6.0, 5.0, 4.0, 6.0, 5.0, 7.0, 3.0), emptyList()))
        val (threshold, learned) = DrainRates.threshold(b, true)
        assertTrue(learned)
        assertEquals(8.0, threshold, 1e-9) // 5 + 3*1
        assertNull(DrainRates.evaluate(DrainSample(true, 7.9, 5, 0), b))
        val high = DrainRates.evaluate(DrainSample(true, 9.0, 5, 0), b)!!
        assertEquals(5.0, high.usualPctPerHour!!, 1e-9)
        assertTrue(high.text.contains("usually 5%"))
    }

    @Test fun screenStatesAreSeparate() {
        // Screen off is normally ~1 %/h: 5 %/h is high there, though normal with the screen on.
        val b = DrainRates.baseline(sampleList(List(8) { 5.0 }, List(8) { 1.0 }))
        assertNull(DrainRates.evaluate(DrainSample(true, 5.5, 4, 0), b))
        assertNotNull(DrainRates.evaluate(DrainSample(false, 5.0, 4, 0), b))
    }

    @Test fun smallDropsNeverAlert() {
        assertNull(DrainRates.evaluate(DrainSample(true, 50.0, 2, 0), DrainBaseline(null, null)))
    }

    @Test fun currentRateNeedsTwentyMinutesOfOneScreenState() {
        val short = run(0, 90, 10, 30.0, true)
        assertNull(DrainRates.currentRate(short, 10 * MIN))
        val ok = run(0, 90, 30, 24.0, true)
        val s = DrainRates.currentRate(ok, 30 * MIN)!!
        assertTrue(s.screenOn)
        assertEquals(24.0, s.ratePctPerHour, 3.0)
        // screen changed 10 minutes ago: only the last 10 minutes count -> too short
        val mixed = run(0, 90, 20, 6.0, true) + run(30, 86, 10, 6.0, false)
        assertNull(DrainRates.currentRate(mixed, 40 * MIN))
        // stale readings do not count as current
        assertNull(DrainRates.currentRate(ok, 120 * MIN))
    }
}

class HealthTrendTest {
    private fun pts(vararg dayAndPct: Pair<Int, Double>) = dayAndPct.map { HealthPoint(it.first * DAY, it.second) }

    @Test fun linearFitMonths() {
        // 90 % at day 0, 89 % at day 30, 88 % at day 60: 1 pt / 30 days. At day 60 it is 88: 8 pts to go = 240 days.
        val m = HealthTrend.monthsUntil(pts(0 to 90.0, 30 to 89.0, 60 to 88.0), 60 * DAY)!!
        assertEquals(240 / 30.4375, m, 0.01)
        assertEquals("About 8 months to 80% health", HealthTrend.text(m))
    }

    @Test fun needsThreePointsOverThirtyDays() {
        assertNull(HealthTrend.monthsUntil(pts(0 to 90.0, 40 to 89.0), 40 * DAY))
        assertNull(HealthTrend.monthsUntil(pts(0 to 90.0, 10 to 89.5, 20 to 89.0), 20 * DAY))
        assertNotNull(HealthTrend.monthsUntil(pts(0 to 90.0, 15 to 89.5, 31 to 89.0), 31 * DAY))
    }

    @Test fun flatOrRisingTrendIsNull() {
        assertNull(HealthTrend.monthsUntil(pts(0 to 88.0, 30 to 88.0, 60 to 88.0), 60 * DAY))
        assertNull(HealthTrend.monthsUntil(pts(0 to 86.0, 30 to 88.0, 60 to 90.0), 60 * DAY))
    }

    @Test fun alreadyBelowTargetIsZeroAndNearlyFlatIsTooFar() {
        assertEquals(0.0, HealthTrend.monthsUntil(pts(0 to 82.0, 30 to 80.5, 60 to 79.0), 60 * DAY)!!, 1e-9)
        assertNull(HealthTrend.monthsUntil(pts(0 to 90.0, 30 to 89.99, 60 to 89.98), 60 * DAY))
    }
}

class TipsTest {
    private fun hot(date: String, hours: IntRange, temp: Float = 37f) =
        hours.flatMap { h -> listOf(0, 20, 40).map { m -> ReadingPoint(at(date, h, m), 100, true, false, temp) } }

    @Test fun countsNightsAtFullAboveThreshold() {
        val now = at("2026-11-28", 12)
        val points = hot("2026-11-20", 23..23) + hot("2026-11-21", 22..23) + hot("2026-11-22", 23..23, 30f) +
            hot("2026-11-24", 1..3) + // after midnight: counts for the night of the 23rd
            hot("2026-10-01", 23..23) // older than 30 days
        assertEquals(3, Tips.hotFullNights(points, now, UTC))
    }

    @Test fun shortFullStayDoesNotCount() {
        val p = listOf(ReadingPoint(at("2026-11-20", 23, 0), 100, true, false, 38f), ReadingPoint(at("2026-11-20", 23, 10), 100, true, false, 38f))
        assertEquals(0, Tips.hotFullNights(p, at("2026-11-28", 12), UTC))
    }

    @Test fun fullChargeDaysAreDistinctDaysInTheLastFourteen() {
        val now = at("2026-11-28", 12)
        val ends = listOf(at("2026-11-27", 7), at("2026-11-27", 23), at("2026-11-20", 7), at("2026-11-01", 7))
        assertEquals(2, Tips.fullChargeDays(ends, now, UTC))
    }

    @Test fun tipsUseTheUsersNumbers() {
        val now = at("2026-11-28", 12)
        val full = Tips.next(TipStats(0, 10, 14), now, emptyList())!!
        assertEquals(Tips.KEY_FULL, full.key)
        assertTrue(full.text.contains("10 of the last 14 days"))
        assertTrue(full.text.contains("about 6 cycles")) // 10 * ~0.63 (80 to 100 % is 0.63 of a full cycle)
        val hot = Tips.next(TipStats(5, 0, 14), now, emptyList())!!
        assertTrue(hot.text.startsWith("5 nights"))
    }

    @Test fun noTipWithoutEvidence() {
        val now = at("2026-11-28", 12)
        assertNull(Tips.next(TipStats(2, 3, 14), now, emptyList()))
        assertNull(Tips.next(TipStats(0, 4, 5), now, emptyList())) // too little history
    }

    @Test fun atMostOneTipPerSevenDays() {
        val stats = TipStats(5, 10, 14)
        val shown = at("2026-11-21", 12)
        val history = listOf(TipRecord(Tips.KEY_HOT, shown))
        assertNull(Tips.next(stats, shown + 7 * DAY - 1, history))
        val next = Tips.next(stats, shown + 7 * DAY, history)!!
        assertEquals(Tips.KEY_FULL, next.key) // not the one shown last
    }

    @Test fun sameTipNotRepeatedWithinFourWeeks() {
        val stats = TipStats(5, 0, 14)
        val shown = at("2026-11-01", 12)
        val history = listOf(TipRecord(Tips.KEY_HOT, shown))
        assertNull(Tips.next(stats, shown + 10 * DAY, history))
        assertNotNull(Tips.next(stats, shown + 29 * DAY, history))
    }

    @Test fun titlesMapBackToKeys() {
        assertEquals(Tips.KEY_HOT, Tips.keyForTitle(Tips.TITLE_HOT))
        assertNull(Tips.keyForTitle("Charged to 80%"))
    }
}

class PredictorLevelAfterTest {
    @Test fun usesProfileWhenNoRecentRate() {
        val profile = (0 until 168).associateWith { 4.0 }
        assertEquals(60, Predictor().levelAfter(80, 300, 10, null, profile))
    }
}
