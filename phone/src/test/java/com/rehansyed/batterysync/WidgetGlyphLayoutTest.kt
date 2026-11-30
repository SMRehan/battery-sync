package com.rehansyed.batterysync

import com.rehansyed.batterysync.shared.SourceGlyph
import com.rehansyed.batterysync.shared.SourceLegend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The source glyph needs a view to land on in every cell layout the renderer binds it to, and a drawable per path
 * (there is no device here, so this reads the sources): the top-end corner on the 4x1 / 2x2 / small cells, the second line's lead on the 4x2 / 2x3 cards.
 */
class WidgetGlyphLayoutTest {
    private val layouts = File("src/main/res/layout")
    private fun layout(name: String) = File(layouts, name).readText()

    @Test fun cornerCellsCarryAnElevenDpCornerGlyph() {
        for (name in listOf("widget_pill.xml", "widget_cell_stack.xml", "widget_cell_two.xml")) {
            val xml = layout(name)
            assertTrue("$name has no @+id/wp_corner", xml.contains("@+id/wp_corner"))
            val corner = xml.substringAfter("@+id/wp_corner")
            assertTrue("$name: the corner glyph is not 11dp", corner.substringBefore("/>").contains("android:layout_width=\"11dp\""))
            assertTrue("$name: the corner glyph is not top-end", corner.substringBefore("/>").contains("top|end"))
        }
    }

    @Test fun theCardsHaveASecondLineWithALeadingGlyph() {
        val xml = layout("widget_pill.xml")
        assertTrue(xml.contains("@+id/wp_line_row"))
        // The glyph comes before the text inside the line.
        assertTrue(xml.indexOf("@+id/wp_line_src") in 1 until xml.indexOf("@+id/wp_line\""))
    }

    @Test fun everyPathHasADrawable() {
        val drawables = File("src/main/res/drawable")
        for (g in SourceGlyph.entries) assertTrue("ic_src_${g.key}.xml missing", File(drawables, "ic_src_${g.key}.xml").exists())
        assertEquals(SourceGlyph.entries.size, SourceLegend.rows.size)
    }

    @Test fun theSettingsScreenShowsTheLegend() {
        val src = File("src/main/java/com/rehansyed/batterysync/widget/WidgetConfigActivity.kt").readText()
        assertTrue(src.contains("SourceLegendCard()") && src.contains("SourceLegend.rows"))
    }
}
