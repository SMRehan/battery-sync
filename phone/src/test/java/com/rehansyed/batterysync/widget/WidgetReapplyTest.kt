package com.rehansyed.batterysync.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.WidgetSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * A launcher re-applies an update's actions to the view tree it already inflated when the layout id is unchanged, so
 * an `addView` without a `removeAllViews` stacked a second (third, fourth) set of rows on the real 4x1 widget. These
 * apply each widget's RemoteViews, then reapply it several times to the same view, and check the rows did not multiply.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetReapplyTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val now = 1_700_000_000_000L

    private fun state(id: String, kind: DeviceKind, level: Int) =
        BatteryState(deviceId = id, name = id, kind = kind, level = level, chargeState = ChargeState.DISCHARGING, timestampMs = now)

    private val states = listOf(
        state("phone", DeviceKind.PHONE, 45),
        state("watch", DeviceKind.WATCH, 72),
        state("buds", DeviceKind.EARBUDS, 60),
        state("band", DeviceKind.WATCH, 88),
    )

    private fun render(kind: WidgetKind, forceRowPills: Int? = null) =
        WidgetRenderer.render(ctx, kind, states, now = now, widthDp = 300, forceRowPills = forceRowPills)

    private fun rowsOf(rv: RemoteViews, kind: WidgetKind, rowSlots: Int = WidgetSlots.MAX_ROW_SLOTS): Int =
        WidgetSlots.plan(states, now, 20, kind.sizeClass, rowSlots = rowSlots).rows.size

    private fun texts(v: View, id: Int, out: MutableList<String> = mutableListOf()): List<String> {
        if (v.id == id && v is TextView) out += v.text.toString()
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), id, out)
        return out
    }

    /** Applies [rv], reapplies it [times] more, and returns the inflated view. */
    private fun applyRepeatedly(rv: RemoteViews, times: Int = 3): View {
        val host = FrameLayout(ctx)
        val view = rv.apply(ctx, host)
        repeat(times) { rv.reapply(ctx, view) }
        return view
    }

    @Test fun theRowWidgetKeepsOneSetOfRowsAcrossRefreshes() {
        for (n in 1..WidgetSlots.MAX_ROW_SLOTS) {
            val view = applyRepeatedly(render(WidgetKind.ROW, forceRowPills = n))
            val rows = view.findViewById<ViewGroup>(R.id.widget_rows)
            assertEquals("row widget at $n slots", rowsOf(render(WidgetKind.ROW), WidgetKind.ROW, n), rows.childCount)
        }
    }

    @Test fun theRowWidgetKeepsItsPercentageAfterRefreshes() {
        val view = applyRepeatedly(render(WidgetKind.ROW, forceRowPills = 4))
        val pcts = texts(view, R.id.wp_pct)
        assertEquals(4, pcts.size)
        assertTrue("45% missing from $pcts", "45%" in pcts)
    }

    @Test fun theResponsiveRowWidgetKeepsOneSetOfRowsAcrossRefreshes() {
        // On Android 12+ the row widget is a map of sizes to the flow builds; the host applies the one that fits.
        val view = applyRepeatedly(render(WidgetKind.ROW))
        assertEquals(1, view.findViewById<ViewGroup>(R.id.widget_rows).childCount)
        // Which size the host picks is its call; whichever it is, every cell still has its percentage once.
        val pcts = texts(view, R.id.wp_pct)
        assertTrue("no percentages: $pcts", pcts.isNotEmpty() && pcts.all { it.endsWith("%") })
        assertTrue("cells stacked: $pcts", pcts.size <= WidgetSlots.MAX_ROW_SLOTS)
    }

    @Test fun theFlowSizesKeepOneSetOfRowsAcrossRefreshes() {
        for (kind in listOf(WidgetKind.SMALL, WidgetKind.ONE, WidgetKind.PAIR, WidgetKind.GRID, WidgetKind.WIDE, WidgetKind.TALL)) {
            val view = applyRepeatedly(render(kind))
            val rows = view.findViewById<ViewGroup>(R.id.widget_rows)
            assertEquals("$kind", rowsOf(render(kind), kind), rows.childCount)
        }
    }

    @Test fun theGridKeepsItsPercentageAfterRefreshes() {
        val view = applyRepeatedly(render(WidgetKind.GRID))
        assertTrue("45%" in texts(view, R.id.wp_pct))
    }

    @Test fun theHeroFillsEachSlotOnceAcrossRefreshes() {
        val view = applyRepeatedly(render(WidgetKind.HERO))
        for (id in listOf(R.id.slot0, R.id.slot1, R.id.slot2, R.id.slot3)) {
            val slot = view.findViewById<ViewGroup>(id)
            assertEquals("hero slot $id", 1, slot.childCount)
        }
    }

    @Test fun aRenderedWidgetHasNoMoreRowsThanItsPlan() {
        val rv = render(WidgetKind.ROW, forceRowPills = 3)
        val view = applyRepeatedly(rv, times = 5)
        assertEquals(1, view.findViewById<ViewGroup>(R.id.widget_rows).childCount)
    }
}
