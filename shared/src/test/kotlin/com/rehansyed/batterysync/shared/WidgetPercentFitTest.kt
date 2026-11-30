package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetPercentFitTest {
    @Test fun roomyCellKeepsTheNormalSizeAndTheIcon() {
        assertEquals(WidgetPercentFit.Fit(14f, false), WidgetPercentFit.fit(100, roomDp = 60f, iconDp = 28f, fontScale = 1f))
        assertEquals(WidgetPercentFit.Fit(14f, false), WidgetPercentFit.fit(82, roomDp = 45f, iconDp = 28f, fontScale = 1f))
    }

    @Test fun theEmulatorGridWatchCellShrinksTheTextAndKeepsTheIcon() {
        // 2x2 at 184 dp: a card is (184 - 12) / 2 - 4 = 82 dp; padding 10 + 12, icon 28: 32 dp for "100%".
        val fit = WidgetPercentFit.fit(100, roomDp = 32f, iconDp = 28f, fontScale = 1f)
        assertFalse(fit.dropIcon)
        assertTrue(fit.sizeSp < 14f && fit.sizeSp >= WidgetPercentFit.MIN_SP)
        assertTrue(WidgetPercentFit.textWidthDp(100, fit.sizeSp, 1f) <= 32f)
    }

    @Test fun whenMinimumSizeStillDoesNotFitTheIconGoesFirst() {
        val fit = WidgetPercentFit.fit(100, roomDp = 20f, iconDp = 28f, fontScale = 1f)
        assertTrue(fit.dropIcon)
        assertTrue(WidgetPercentFit.textWidthDp(100, fit.sizeSp, 1f) <= 48f)
    }

    @Test fun theSignIsNeverDroppedAndTheSizeStaysInRange() {
        for (level in listOf(0, 5, 9, 10, 99, 100)) for (scale in listOf(0.85f, 1f, 1.3f, 2f)) for (room in 0..80 step 4) {
            val fit = WidgetPercentFit.fit(level, room.toFloat(), 28f, scale)
            assertTrue(fit.sizeSp in WidgetPercentFit.FLOOR_SP..WidgetPercentFit.NORMAL_SP)
            if (!fit.dropIcon) assertTrue(fit.sizeSp >= WidgetPercentFit.MIN_SP)
            // Whenever the floor fits, the chosen size fits too.
            val room2 = room + if (fit.dropIcon) 28 else 0
            if (WidgetPercentFit.textWidthDp(level, WidgetPercentFit.FLOOR_SP, scale) <= room2) {
                assertTrue("$level $scale $room", WidgetPercentFit.textWidthDp(level, fit.sizeSp, scale) <= room2)
            }
        }
    }

    @Test fun largerTextShrinksMore() {
        val a = WidgetPercentFit.fit(100, 40f, 28f, 1f)
        val b = WidgetPercentFit.fit(100, 40f, 28f, 1.5f)
        assertTrue(b.sizeSp <= a.sizeSp || b.dropIcon)
    }

    @Test fun aCellWithNoIconOnlyShrinksFromItsOwnNormalSize() {
        assertEquals(13f, WidgetPercentFit.fit(100, 60f, 0f, 1f, normalSp = 13f).sizeSp, 0.001f)
        val narrow = WidgetPercentFit.fit(100, 30f, 0f, 1f, normalSp = 13f)
        assertTrue(narrow.sizeSp < 13f && narrow.sizeSp >= WidgetPercentFit.FLOOR_SP)
    }
}
