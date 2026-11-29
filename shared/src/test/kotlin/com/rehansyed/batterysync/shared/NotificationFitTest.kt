package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFitTest {
    /** One width unit per character, so widths in the tests are character counts. */
    private val measure: (String) -> Float = { it.length.toFloat() }
    private val nb = NotificationFit.NBSP
    private val sep = NotificationFit.SEPARATOR

    private fun item(name: String, level: Int, age: String? = null) = NotificationFit.deviceItem(name, level, age)

    @Test fun deviceItemIsOneUnbreakableUnit() {
        assertEquals("Pixel${nb}Buds${nb}Pro${nb}2${nb}58%", item("Pixel Buds Pro 2", 58))
        assertEquals("WH-1000XM5${nb}47%${nb}2${nb}h${nb}ago", item("WH-1000XM5", 47, "2 h ago"))
        assertFalse(item("Pixel Buds Pro 2", 58).contains(' '))
    }

    @Test fun lineCountBreaksOnlyAtPlainSpaces() {
        assertEquals(1, NotificationFit.lineCount("aaa bbb", measure, 7f))
        assertEquals(2, NotificationFit.lineCount("aaa bbb", measure, 6f))
        assertEquals(1, NotificationFit.lineCount("aaa${nb}bbb", measure, 7f))
        // A word wider than a line breaks by characters.
        assertEquals(3, NotificationFit.lineCount("abcdefghij", measure, 4f))
    }

    @Test fun separatorEndsALineAndNeverStartsOne() {
        val devices = listOf(item("Alpha", 10), item("Bravo", 20), item("Charlie", 30))
        val text = NotificationFit.headText(devices, measure, 18f, 3)
        // Break at the plain space after "·": no line starts with the dot.
        val lines = mutableListOf<String>()
        var cur = ""
        for (w in text.split(' ')) {
            val c = if (cur.isEmpty()) w else "$cur $w"
            if (c.length <= 18) cur = c else { lines += cur; cur = w }
        }
        lines += cur
        assertTrue(lines.none { it.startsWith("·") })
        assertTrue(lines.drop(1).isNotEmpty() && lines.dropLast(1).all { it.endsWith("·") || it.endsWith("·$nb") || it.contains("·") })
    }

    @Test fun everythingFitsWithoutPlusN() {
        val devices = listOf(item("Alpha", 10), item("Bravo", 20))
        assertEquals(devices.joinToString(sep), NotificationFit.headText(devices, measure, 40f, 2))
    }

    @Test fun restBecomePlusNWhenTheyDoNotFit() {
        val devices = listOf(item("Wireless controller", 12), item("Pixel Buds Pro 2", 58), item("Pixel Watch 2", 100), item("Speaker", 7))
        // 28 wide, 1 line: "Wireless controller 12% · +3" is 28 characters.
        val one = NotificationFit.headText(devices, measure, 28f, 1)
        assertEquals(item("Wireless controller", 12) + sep + "+3", one)
        // 2 lines of 28: first line holds the first device; the second the next one and "+2".
        val two = NotificationFit.headText(devices, measure, 28f, 2)
        assertEquals(devices.take(2).joinToString(sep) + sep + "+2", two)
        assertTrue(NotificationFit.lineCount(two, measure, 28f) <= 2)
    }

    @Test fun onlyAFirstDeviceThatIsTooLongIsLeftToTheEllipsis() {
        val devices = listOf(item("A very long device name indeed", 10), item("B", 5))
        assertEquals(devices[0] + sep + "+1", NotificationFit.headText(devices, measure, 10f, 1))
        assertEquals("", NotificationFit.headText(emptyList(), measure, 10f, 1))
    }

    private val steps = NotificationFit.MarkSteps(
        fullStart = "unplugged 19:05", shortStart = "since 19:05",
        fullEnd = "30% at 23:40 · 10% at 01:05 · ±14 m", shortEnd = "30% at 23:40 · ±14 m",
    )

    @Test fun marksStepDownEndWins() {
        val gap = 2f
        fun pick(w: Float, short: Boolean = false) = NotificationFit.marks(steps, measure, w, gap, short)
        val total = steps.fullStart.length + gap + steps.fullEnd.length
        assertEquals(steps.fullStart to steps.fullEnd, pick(total))
        // (b) short start + full end
        assertEquals(steps.shortStart to steps.fullEnd, pick(total - 1))
        assertEquals(steps.shortStart to steps.fullEnd, pick(steps.shortStart.length + gap + steps.fullEnd.length))
        // (c) short start + short end
        assertEquals(steps.shortStart to steps.shortEnd, pick(steps.shortStart.length + gap + steps.shortEnd.length))
        // (d) end only: full when it fits, else short
        val wide = steps.copy(shortStart = "since 19:05 on the long road")
        assertEquals("" to wide.fullEnd, NotificationFit.marks(wide, measure, wide.fullEnd.length.toFloat(), gap))
        assertEquals("" to steps.shortEnd, pick(steps.shortEnd.length.toFloat()))
        // Never truncated, even when nothing fits.
        assertEquals("" to steps.shortEnd, pick(3f))
    }

    @Test fun marksStartAtShortFormForLargerText() {
        val w = (steps.fullStart.length + 2 + steps.fullEnd.length).toFloat()
        assertEquals(steps.shortStart to steps.shortEnd, NotificationFit.marks(steps, measure, w, 2f, fromShort = true))
    }

    @Test fun marksWithoutAStartUseTheEndAlone() {
        val s = steps.copy(fullStart = "", shortStart = "")
        assertEquals("" to s.fullEnd, NotificationFit.marks(s, measure, s.fullEnd.length.toFloat(), 2f))
    }
}
