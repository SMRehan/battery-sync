package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BudsRowTest {
    private val now = 10_000_000_000L
    private fun buds(
        l: Int? = null, r: Int? = null, c: Int? = null, rc: Boolean? = null, lc: Boolean? = null,
        rightSeen: Long? = null, lastRight: Int? = null, age: Long = 0,
    ) = BatteryState(
        deviceId = "aa", name = "Pixel Buds Pro 2", kind = DeviceKind.EARBUDS, level = 50, chargeState = ChargeState.UNKNOWN,
        timestampMs = now - age, leftLevel = l, rightLevel = r, caseLevel = c, rightCharging = rc, leftCharging = lc,
        rightSeenMs = rightSeen, lastRightLevel = lastRight,
    )

    @Test fun physicalOrderAndLabels() {
        val m = BudsRow.model(buds(64, 58, 41), now)
        assertEquals(listOf("Left", "Case", "Right"), m.boxes.map { it.label })
        assertEquals(listOf("64%", "41%", "58%"), m.boxes.map { it.valueText })
    }

    @Test fun missingPartSaysWhen() {
        val m = BudsRow.model(buds(l = 64, c = 41, rightSeen = now - 2 * 3_600_000L, lastRight = 70), now)
        val right = m.boxes[2]
        assertEquals("not seen · 2h", right.valueText)
        assertEquals(DisplayRules.Family.STALE, right.family)
        assertEquals("Pixel Buds Pro 2: Left, 64%; Case, 41%; Right, not seen · 2h", m.contentDescription)
    }

    @Test fun notSeenAgeUsesShortAge() {
        assertEquals("not seen · 6h", BudsRow.notSeenText(buds(l = 64, rightSeen = now - 6 * 3_600_000L), BudPart.RIGHT, now))
        assertEquals("not seen · 12m", BudsRow.notSeenText(buds(l = 64, rightSeen = now - 12 * 60_000L), BudPart.RIGHT, now))
        assertEquals("not seen · 3d", BudsRow.notSeenText(buds(l = 64, rightSeen = now - 3 * 24 * 3_600_000L), BudPart.RIGHT, now))
        assertEquals("not seen · now", BudsRow.notSeenText(buds(l = 64, rightSeen = now - 5_000L), BudPart.RIGHT, now))
    }

    @Test fun neverSeenHasNoAge() = assertEquals("not seen", BudsRow.notSeenText(buds(l = 64), BudPart.RIGHT, now))

    @Test fun chargingFlagNeedsALevel() {
        val m = BudsRow.model(buds(l = 64, rc = true), now)
        assertFalse(m.boxes[2].charging)
        assertTrue(BudsRow.model(buds(64, 58, rc = true), now).boxes[2].charging)
    }

    @Test fun staleReadingNeverCharges() {
        val m = BudsRow.model(buds(64, 58, rc = true, age = 3 * 3_600_000L), now)
        assertFalse(m.boxes[2].charging)
        assertEquals(DisplayRules.Family.STALE, m.boxes[2].family)
    }

    @Test fun lowLevelUsesLowFamily() {
        val b = BudsRow.model(buds(l = 10, r = 50), now).boxes
        assertEquals(DisplayRules.Family.LOW, b[0].family)
        assertTrue(b[0].low)
        assertEquals(DisplayRules.Family.ACCESSORY, b[2].family)
    }

    @Test fun agoText() {
        assertEquals("just now", BudsRow.ago(10_000))
        assertEquals("5 min ago", BudsRow.ago(5 * 60_000L))
        assertEquals("3 d ago", BudsRow.ago(3 * 24 * 3_600_000L))
    }

    @Test fun hasPartData() {
        assertFalse(BudsRow.hasPartData(buds()))
        assertTrue(BudsRow.hasPartData(buds(c = 40)))
        assertTrue(BudsRow.hasPartData(buds(lastRight = 60)))
    }

    @Test fun sourceMark() {
        assertEquals(ReadingSource.SYNC, ReadingSource.of(DeviceKind.WATCH))
        assertEquals(ReadingSource.SYNC, ReadingSource.of(DeviceKind.PHONE))
        assertEquals(ReadingSource.BLUETOOTH, ReadingSource.of(DeviceKind.EARBUDS))
        assertEquals(ReadingSource.BLUETOOTH, ReadingSource.of(DeviceKind.CONTROLLER))
    }
}
