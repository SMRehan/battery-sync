package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchBacklogTest {
    private val m = 60_000L
    private val now = 1_000_000L * m
    private fun p(min: Long, level: Int = 80, charging: Boolean = false, screen: Boolean? = false, temp: Float? = null) =
        ReadingPoint(now + min * m, level, charging, screen, temp)

    // Records
    @Test fun roundTripKeepsEverythingIncludingTemperature() {
        val pts = listOf(p(0, 80, false, true, 31.2f), p(15, 79, true, null, null), p(30, 100, true, false, -3.5f))
        assertEquals(pts, WatchBacklog.decode(WatchBacklog.encode(pts)))
    }
    @Test fun oldFourFieldRecordsStillParse() =
        assertEquals(listOf(ReadingPoint(5, 90, true, true, null), ReadingPoint(9, 80, false, null, null)), WatchBacklog.decode("5|90|1|1;9|80|0|2"))
    @Test fun anExtraFutureFieldIsIgnoredAndMalformedRecordsAreSkipped() =
        assertEquals(listOf(ReadingPoint(5, 90, false, false, 25.0f)), WatchBacklog.decode("5|90|0|0|250|zzz;garbage;1|2|3;x|1|1|1;;"))
    @Test fun anEmptyOrBadTemperatureIsNull() =
        assertEquals(listOf(null, null), WatchBacklog.decode("1|50|0|0|;2|50|0|0|abc").map { it.temperatureC })
    @Test fun decodeSortsAndKeepsOnePerTimestamp() =
        assertEquals(listOf(1L, 2L, 3L), WatchBacklog.decode("3|1|0|0;1|1|0|0;2|1|0|0;2|9|0|0").map { it.timestampMs })
    @Test fun nullAndBlankTextAreEmpty() { assertTrue(WatchBacklog.decode(null).isEmpty()); assertTrue(WatchBacklog.decode(" ").isEmpty()) }
    @Test fun theBackupUnionRuleStillWorksOnTheFirstField() {
        // A merge that unions records by the text before the first '|' and treats the rest as opaque keeps both formats.
        val a = "1|50|0|0;2|51|0|0|300"; val b = "2|51|0|0|300;3|52|1|1"
        val union = (a.split(';') + b.split(';')).associateBy { it.substringBefore('|') }.toSortedMap().values.joinToString(";")
        assertEquals(listOf(1L, 2L, 3L), WatchBacklog.decode(union).map { it.timestampMs })
        assertEquals(30.0f, WatchBacklog.decode(union)[1].temperatureC)
    }

    // Local list: append, cap, prune
    @Test fun anIdenticalReadingWithinFiveMinutesIsNotAddedButALaterOneIs() {
        var l = WatchBacklog.append(emptyList(), p(0), 0)
        l = WatchBacklog.append(l, p(2), 0); assertEquals(1, l.size)
        l = WatchBacklog.append(l, p(6), 0); assertEquals(2, l.size)
        l = WatchBacklog.append(l, p(7, level = 79), 0); assertEquals(3, l.size)
    }
    @Test fun anOlderReadingIsNotAdded() =
        assertEquals(1, WatchBacklog.append(listOf(p(10)), p(0, level = 50), 0).size)
    @Test fun unacknowledgedReadingsAreKeptThirtyDaysThenDropped() {
        val old = ReadingPoint(now - WatchBacklog.KEEP_MS - 1, 50, false, null)
        val edge = ReadingPoint(now - WatchBacklog.KEEP_MS, 50, false, null)
        assertEquals(listOf(edge, p(0)), WatchBacklog.prune(listOf(old, edge, p(0)), 0, now + 0))
    }
    @Test fun acknowledgedReadingsOnlyStayForTheLocalWindowButUnacknowledgedOnesStay() {
        val x1 = ReadingPoint(now - WatchBacklog.ACKED_KEEP_MS - 10, 50, false, null)
        val x2 = ReadingPoint(now - WatchBacklog.ACKED_KEEP_MS - 5, 50, false, null)
        val x3 = ReadingPoint(now - 1000, 50, false, null)
        assertEquals(listOf(x2, x3), WatchBacklog.prune(listOf(x1, x2, x3), x1.timestampMs, now))
        assertEquals(listOf(x3), WatchBacklog.prune(listOf(x1, x2, x3), x2.timestampMs, now))
        assertEquals(listOf(x3), WatchBacklog.prune(listOf(x1, x2, x3), x3.timestampMs, now))
        assertEquals(listOf(x1, x2, x3), WatchBacklog.prune(listOf(x1, x2, x3), 0, now))
    }
    @Test fun theSizeCapDropsTheOldestFirst() {
        val pts = (0 until WatchBacklog.MAX_POINTS + 10).map { ReadingPoint(now + it * m, 50, false, null) }
        val out = WatchBacklog.prune(pts, 0, now + pts.size * m)
        assertEquals(WatchBacklog.MAX_POINTS, out.size)
        assertEquals(pts[10], out.first()); assertEquals(pts.last(), out.last())
    }

    // Batching
    @Test fun nextBatchIsTheOldestFiveHundredAfterTheAck() {
        val pts = (1..1200).map { ReadingPoint(it * 10L, 50, false, null) }
        val b = WatchBacklog.nextBatch(pts, 100)!!
        assertEquals(100L, b.afterMs); assertEquals(500, b.points.size)
        assertEquals(110L, b.points.first().timestampMs); assertEquals(5100L, b.points.last().timestampMs)
        assertTrue(b.points.all { it.timestampMs > 100 })
    }
    @Test fun nothingPendingGivesNoBatch() {
        assertNull(WatchBacklog.nextBatch(emptyList(), 0))
        assertNull(WatchBacklog.nextBatch(listOf(p(0)), p(0).timestampMs))
    }
    @Test fun aRoutineSyncWaitsUntilTheOldestPendingIsOldButAForcedOneDoesNot() {
        val pts = listOf(p(0), p(15))
        assertTrue(!WatchBacklog.shouldSend(pts, 0, p(15).timestampMs, force = false))
        assertTrue(WatchBacklog.shouldSend(pts, 0, p(0).timestampMs + WatchBacklog.SEND_AFTER_MS, force = false))
        assertTrue(WatchBacklog.shouldSend(pts, 0, p(15).timestampMs, force = true))
        assertTrue(!WatchBacklog.shouldSend(pts, p(15).timestampMs, now + 99999 * m, force = true))
    }

    // Phone side: dedupe, ack
    @Test fun replayingABatchStoresItOnce() {
        val batch = listOf(p(0), p(15), p(30))
        val firstRun = WatchBacklog.fresh(batch, emptySet(), now + 60 * m)
        assertEquals(3, firstRun.size)
        val stored = firstRun.map { it.timestampMs }.toSet()
        assertTrue(WatchBacklog.fresh(batch, stored, now + 60 * m).isEmpty())
    }
    @Test fun aRowTheLivePathAlreadyStoredIsNotInsertedAgain() =
        assertEquals(listOf(p(15)), WatchBacklog.fresh(listOf(p(0), p(15)), setOf(p(0).timestampMs), now + 60 * m))
    @Test fun invalidAndFutureReadingsAreRejectedAndDuplicatesInABatchCollapse() {
        val batch = listOf(p(0), p(0), ReadingPoint(now + 2 * WatchBacklog.MAX_FUTURE_MS, 50, false, null), ReadingPoint(now + m, 101, false, null),
            ReadingPoint(now + 2 * m, -1, false, null), ReadingPoint(0, 50, false, null), p(5))
        assertEquals(listOf(p(0), p(5)), WatchBacklog.fresh(batch, emptySet(), now + 60 * m))
    }
    @Test fun anOversizedBatchOnlyTakesItsOldestFiveHundred() {
        val pts = (1..700).map { ReadingPoint(now + it * m, 50, false, null) }
        val v = WatchBacklog.valid(pts, now + 800 * m)
        assertEquals(500, v.size); assertEquals(pts[499], v.last())
        assertEquals(pts[499].timestampMs, WatchBacklog.newCursor(0, 0, pts, now + 800 * m))
    }
    @Test fun theCursorAdvancesToTheNewestStoredTimestampWhenTheBatchStartsAtTheCursor() {
        val batch = listOf(p(0), p(15), p(30))
        assertEquals(p(30).timestampMs, WatchBacklog.newCursor(0, 0, batch, now + 99 * m))
        assertEquals(p(30).timestampMs, WatchBacklog.newCursor(p(0).timestampMs - 1, p(0).timestampMs - 1, batch, now + 99 * m))
    }
    @Test fun theCursorNeverMovesBackwardsOnAnOldBatch() =
        assertEquals(p(100).timestampMs, WatchBacklog.newCursor(p(100).timestampMs, 0, listOf(p(0), p(15)), now + 200 * m))
    @Test fun aLaterBatchArrivingBeforeAnEarlierOneIsStoredButDoesNotAdvanceTheCursor() {
        val early = listOf(p(0), p(15)); val late = listOf(p(30), p(45))
        var cursor = 0L; val stored = mutableSetOf<Long>()
        // The later batch was built from after = p(15) (the watch thought the early one was acknowledged).
        WatchBacklog.fresh(late, stored, now + 99 * m).forEach { stored += it.timestampMs }
        cursor = WatchBacklog.newCursor(cursor, p(15).timestampMs, late, now + 99 * m)
        assertEquals(0L, cursor); assertEquals(2, stored.size)
        // Then the early one arrives (built from 0): stored too, the cursor moves to its newest only, the watch resends the later one.
        WatchBacklog.fresh(early, stored, now + 99 * m).forEach { stored += it.timestampMs }
        cursor = WatchBacklog.newCursor(cursor, 0, early, now + 99 * m)
        assertEquals(p(15).timestampMs, cursor)
        // The resend of the later batch (built from the cursor) stores nothing new and moves the cursor to the end.
        assertTrue(WatchBacklog.fresh(late, stored, now + 99 * m).isEmpty())
        assertEquals(p(45).timestampMs, WatchBacklog.newCursor(cursor, p(15).timestampMs, late, now + 99 * m))
    }
    @Test fun aBatchWithNothingValidKeepsTheCursor() =
        assertEquals(7L, WatchBacklog.newCursor(7, 7, listOf(ReadingPoint(now + 9 * WatchBacklog.MAX_FUTURE_MS, 50, false, null)), now))

    @Test fun fullSyncWithTheWatchTakingThePhonesCursorConverges() {
        // 1,200 pending readings, the phone empty.
        var watch = (1..1200).map { ReadingPoint(now + it * m, 50 + it % 10, false, null) }
        var ack = 0L; var cursor = 0L; val stored = mutableSetOf<Long>(); var rounds = 0
        while (true) {
            val b = WatchBacklog.nextBatch(watch, ack) ?: break
            WatchBacklog.fresh(b.points, stored, now + 2000 * m).forEach { stored += it.timestampMs }
            cursor = WatchBacklog.newCursor(cursor, b.afterMs, b.points, now + 2000 * m)
            ack = cursor
            watch = WatchBacklog.prune(watch, ack, now + 2000 * m)
            assertTrue(++rounds < 10)
        }
        assertEquals(3, rounds); assertEquals(1200, stored.size)
    }
    @Test fun aPhoneThatLostItsDataRewindsTheWatch() {
        val batch = listOf(p(30), p(45))
        // The watch built it from p(15), the phone's cursor is back at 0: not advanced, the ack reply is 0 and the watch resends everything.
        assertEquals(0L, WatchBacklog.newCursor(0, p(15).timestampMs, batch, now + 99 * m))
    }

    @Test fun chargeStateNames() {
        assertEquals("DISCHARGING", WatchBacklog.chargeStateName(p(0)))
        assertEquals("CHARGING", WatchBacklog.chargeStateName(p(0, level = 99, charging = true)))
        assertEquals("FULL", WatchBacklog.chargeStateName(p(0, level = 100, charging = true)))
    }
}
