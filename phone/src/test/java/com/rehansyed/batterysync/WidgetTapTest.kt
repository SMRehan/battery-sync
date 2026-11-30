package com.rehansyed.batterysync

import com.rehansyed.batterysync.widget.WidgetIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A widget is one tap target (HANDOVER.md section 7, review item 32): slots are too small for 48dp targets, so no cell
 * carries a click of its own and the one tap on the widget root opens the Devices tab. There is no device to launch a
 * widget on in a unit test, so this reads the sources.
 */
class WidgetTapTest {
    private val renderer = File("src/main/java/com/rehansyed/batterysync/widget/WidgetRenderer.kt").readText()

    @Test fun onlyTheWidgetRootHasAClickIntent() {
        val calls = Regex("setOnClickPendingIntent\\(([^,]+),").findAll(renderer).map { it.groupValues[1].trim() }.toList()
        assertTrue("expected the empty state and the finished widget, got $calls", calls.size == 2)
        assertTrue("a cell has its own tap target: $calls", calls.all { it == "R.id.widget_root" })
        assertTrue("setOnClickPendingIntent on a pending template or cell: ${renderer.contains("setPendingIntentTemplate")}", !renderer.contains("setPendingIntentTemplate"))
    }

    @Test fun everyWidgetRootLayoutHasTheTapTarget() {
        val layouts = File("src/main/res/layout")
        for (name in listOf("widget_flow_root.xml", "widget_hero_root.xml", "widget_empty.xml")) {
            assertTrue("$name has no @+id/widget_root", File(layouts, name).readText().contains("@+id/widget_root"))
        }
    }

    @Test fun noCellLayoutIsClickable() {
        val cells = File("src/main/res/layout").listFiles { f -> f.name.startsWith("widget_cell_") || f.name.startsWith("widget_mini") || f.name in setOf("widget_pill.xml", "widget_square.xml", "widget_hero_tile.xml") }.orEmpty()
        assertTrue(cells.size >= 8)
        for (f in cells) assertTrue("${f.name} is clickable", !f.readText().contains("android:clickable") && !f.readText().contains("android:focusable=\"true\""))
    }

    @Test fun theTapOpensTheDevicesTab() {
        // The extra MainActivity turns into "show the Devices tab" (the same one the update notification sends).
        assertEquals("open_updates", WidgetIntents.EXTRA_OPEN_DEVICES)
    }
}
