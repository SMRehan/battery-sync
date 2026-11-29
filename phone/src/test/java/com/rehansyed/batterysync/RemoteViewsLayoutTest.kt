package com.rehansyed.batterysync

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * RemoteViews (widgets, widget picker previews, notification layouts) inflate only classes
 * annotated @RemoteView. A plain `<View>` or a Compose/custom class makes the picker show
 * "Couldn't add widget". This fails when any such layout uses an unsupported element.
 */
class RemoteViewsLayoutTest {
    private val allowed = setOf(
        "FrameLayout", "LinearLayout", "RelativeLayout", "GridLayout", "TextView", "ImageView", "ImageButton",
        "Button", "ProgressBar", "Chronometer", "AnalogClock", "TextClock", "ViewFlipper", "AdapterViewFlipper",
        "ListView", "GridView", "StackView", "ViewStub",
        "include", "merge", // handled by LayoutInflater itself
    )

    @Test fun remoteViewsLayoutsUseOnlySupportedClasses() {
        val dir = File("src/main/res/layout")
        val files = dir.listFiles { f -> f.name.startsWith("widget_") || f.name.startsWith("notif_") }.orEmpty()
        assertTrue("no RemoteViews layouts found under ${dir.absolutePath}", files.isNotEmpty())
        val bad = files.flatMap { f ->
            Regex("<([A-Za-z.]+)[\\s/>]").findAll(f.readText()).map { it.groupValues[1] }
                .filter { it !in allowed && !it.startsWith("!") }.map { "${f.name}: <$it>" }.toList()
        }
        assertTrue("Unsupported RemoteViews elements: $bad", bad.isEmpty())
    }
}
