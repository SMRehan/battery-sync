package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TidySessionsTest {
    private val min = 60_000L

    private fun row(start: Long, end: Long, from: Int, to: Int, mah: Double? = null, ongoing: Boolean = false) =
        SessionRow(start * min, end * min, from, to, mah, ongoing)

    @Test
    fun `reconnects under five minutes merge into one session`() {
        val out = DrainMath.tidySessions(listOf(row(0, 30, 40, 55, 300.0), row(31, 60, 55, 80, 500.0)))
        assertEquals(1, out.size)
        assertEquals(40, out[0].startLevel)
        assertEquals(80, out[0].endLevel)
        assertEquals(60 * min, out[0].endMs)
        assertEquals(800.0, out[0].mah!!, 0.001)
    }

    @Test
    fun `a gap of five minutes or more keeps sessions apart`() {
        val out = DrainMath.tidySessions(listOf(row(0, 30, 40, 55), row(36, 60, 55, 80)))
        assertEquals(2, out.size)
        assertEquals(36 * min, out[0].startMs)
    }

    @Test
    fun `sessions with under one percent gain are hidden unless ongoing`() {
        val out = DrainMath.tidySessions(listOf(row(0, 10, 50, 50), row(100, 110, 60, 60, ongoing = true), row(200, 230, 20, 50)))
        assertEquals(listOf(200L * min, 100L * min), out.map { it.startMs })
    }
}

class DockWobbleMergeTest {
    private val min = 60_000L
    private fun row(start: Long, end: Long, from: Int, to: Int, ongoing: Boolean = false) =
        SessionRow(start * min, end * min, from, to, null, ongoing)

    @Test
    fun `a three minute gap with no discharge merges`() {
        val out = DrainMath.tidySessions(listOf(row(0, 30, 40, 55), row(33, 60, 55, 80)))
        assertEquals(1, out.size)
        assertEquals(40, out[0].startLevel)
        assertEquals(80, out[0].endLevel)
    }

    @Test
    fun `the watch case 3 to 5 then 4 so far is one open charge`() {
        val out = DrainMath.tidySessions(listOf(row(0, 1, 3, 5), row(3, 20, 4, 17, ongoing = true)))
        assertEquals(1, out.size)
        assertEquals(3, out[0].startLevel)
        assertEquals(17, out[0].endLevel)
        assertTrue(out[0].ongoing)
    }

    @Test
    fun `a gap of five minutes or more keeps sessions apart`() {
        assertEquals(2, DrainMath.tidySessions(listOf(row(0, 30, 40, 55), row(35, 60, 55, 80))).size)
    }

    @Test
    fun `a real discharge in the gap keeps sessions apart`() {
        assertEquals(2, DrainMath.tidySessions(listOf(row(0, 30, 40, 55), row(33, 60, 50, 80))).size)
    }

    @Test
    fun `a fall of two points still merges`() {
        assertEquals(1, DrainMath.tidySessions(listOf(row(0, 30, 40, 55), row(33, 60, 53, 80))).size)
    }
}
