package com.rehansyed.batterysync.ui

import com.rehansyed.batterysync.shared.SourceGlyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The legend of the "Where readings come from" sheet lists every data-path glyph once, in the HANDOVER order. */
class SourceLegendTest {
    @Test fun everyGlyphHasOneRowWithATitleAndText() {
        val rows = SourceLegend.rows
        assertEquals(listOf(SourceGlyph.SYNC, SourceGlyph.BLUETOOTH, SourceGlyph.LAPTOP, SourceGlyph.DESKTOP, SourceGlyph.HOME, SourceGlyph.PHONE), rows.map { it.first })
        assertEquals(SourceGlyph.values().toSet(), rows.map { it.first }.toSet())
        assertTrue(rows.all { it.second.isNotBlank() && it.third.isNotBlank() })
    }
}
