package com.rehansyed.batterysync.shared

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream

class UpdateProgressTest {
    @Test fun percentMaths() {
        assertEquals(0, UpdateProgress.percent(0, 200))
        assertEquals(45, UpdateProgress.percent(90, 200))
        assertEquals(99, UpdateProgress.percent(199, 200))
        assertEquals(100, UpdateProgress.percent(200, 200))
    }

    @Test fun percentNeverAbove100OrBelow0() {
        assertEquals(100, UpdateProgress.percent(500, 200))
        assertEquals(0, UpdateProgress.percent(-5, 200))
    }

    @Test fun unknownTotalIsIndeterminate() {
        assertNull(UpdateProgress.percent(10, 0))
        assertNull(UpdateProgress.percent(10, -1))
    }

    @Test fun largeSizesDoNotOverflow() {
        assertEquals(50, UpdateProgress.percent(Long.MAX_VALUE / 200, Long.MAX_VALUE / 100))
    }

    @Test fun trackerIsMonotonicAndPublishesOnlyRises() {
        val t = UpdateProgress.Tracker(100)
        assertEquals(10, t.update(10))
        assertNull(t.update(10))
        assertNull(t.update(5)) // goes backwards: nothing
        assertEquals(60, t.update(60))
        assertEquals(100, t.update(400))
        assertNull(t.update(400))
    }

    @Test fun trackerWithUnknownTotalNeverPublishes() = assertNull(UpdateProgress.Tracker(0).update(50))

    private class Fake : OutputStream() {
        val sizes = mutableListOf<Int>()
        val data = ByteArrayOutputStream()
        var closed = false
        var flushed = false
        var failAfter = Int.MAX_VALUE
        override fun write(b: Int) = throw UnsupportedOperationException()
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (sizes.size >= failAfter) throw java.io.IOException("broken")
            sizes += len
            data.write(b, off, len)
        }
        override fun flush() { flushed = true }
        override fun close() { closed = true }
    }

    @Test fun copiesInChunksCountsAndCloses() {
        val src = ByteArray(UpdateProgress.CHUNK_BYTES * 2 + 100) { it.toByte() }
        val out = Fake()
        val seen = mutableListOf<Long>()
        val n = UpdateProgress.copy(ByteArrayInputStream(src), out, onBytes = { seen += it })
        assertEquals(src.size.toLong(), n)
        assertArrayEquals(src, out.data.toByteArray())
        assertEquals(65536, UpdateProgress.CHUNK_BYTES)
        assertTrue(out.sizes.all { it <= UpdateProgress.CHUNK_BYTES })
        assertEquals(listOf(65536, 65536, 100), out.sizes)
        assertEquals(listOf(65536L, 131072L, src.size.toLong()), seen)
        assertTrue(out.flushed)
        assertTrue(out.closed)
    }

    @Test fun emptyInputClosesAndReportsNothing() {
        val out = Fake()
        assertEquals(0L, UpdateProgress.copy(ByteArrayInputStream(ByteArray(0)), out))
        assertTrue(out.closed)
        assertTrue(out.sizes.isEmpty())
    }

    @Test fun failureDoesNotCloseTheStream() {
        val out = Fake().apply { failAfter = 1 }
        try {
            UpdateProgress.copy(ByteArrayInputStream(ByteArray(300_000)), out)
            fail()
        } catch (e: java.io.IOException) {
            assertEquals("broken", e.message)
        }
        assertFalse(out.closed)
    }

    @Test fun cancelStopsBeforeTheNextChunkAndDoesNotClose() {
        val out = Fake()
        var calls = 0
        try {
            UpdateProgress.copy(ByteArrayInputStream(ByteArray(300_000)), out, isCancelled = { ++calls > 2 })
            fail()
        } catch (e: UpdateProgress.Cancelled) {
            // expected
        }
        assertEquals(2, out.sizes.size)
        assertFalse(out.closed)
    }
}
