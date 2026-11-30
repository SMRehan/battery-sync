package com.rehansyed.batterysync.shared

import com.rehansyed.batterysync.shared.ChargeDisplay.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One decision for the charging fill and the charging words: they cannot disagree. */
class ChargeDisplayTest {
    private val now = 10_000_000_000L
    private val clock: (Long) -> String = { "19:55" }

    @Test fun everyCombinationOfLevelChargingAndLive() {
        for (level in listOf(0, 50, 99, 100)) for (charging in listOf(true, false)) for (live in listOf(true, false)) {
            val expected = when {
                !charging || !live -> Kind.NOT_CHARGING
                level == 100 -> Kind.FULL_ON_CHARGER
                else -> Kind.CHARGING
            }
            assertEquals("level $level charging $charging live $live", expected, ChargeDisplay.of(level, charging, live))
        }
    }

    @Test fun aFullStatusIsFullAtAnyLevelButOnlyWhenChargingAndLive() {
        assertEquals(Kind.FULL_ON_CHARGER, ChargeDisplay.of(98, charging = true, live = true, fullStatus = true))
        assertEquals(Kind.NOT_CHARGING, ChargeDisplay.of(98, charging = true, live = false, fullStatus = true))
        assertEquals(Kind.NOT_CHARGING, ChargeDisplay.of(100, charging = false, live = true, fullStatus = true))
    }

    @Test fun noLevelIsNotCharging() = assertEquals(Kind.NOT_CHARGING, ChargeDisplay.of(null, true, true))

    @Test fun wordsAndFill() {
        assertEquals("Charging", ChargeDisplay.text(Kind.CHARGING))
        assertEquals("Full · on charger", ChargeDisplay.text(Kind.FULL_ON_CHARGER))
        assertNull(ChargeDisplay.text(Kind.NOT_CHARGING))
        assertEquals("full · on charger", ChargeDisplay.lowerText(Kind.FULL_ON_CHARGER))
        assertEquals(", charging", ChargeDisplay.spoken(Kind.CHARGING))
        assertEquals(", full, on charger", ChargeDisplay.spoken(Kind.FULL_ON_CHARGER))
        assertEquals("", ChargeDisplay.spoken(Kind.NOT_CHARGING))
        assertTrue(ChargeDisplay.stripes(Kind.CHARGING))
        assertFalse(ChargeDisplay.stripes(Kind.FULL_ON_CHARGER))
        assertFalse(ChargeDisplay.stripes(Kind.NOT_CHARGING))
    }

    private fun device(level: Int, charge: ChargeState, kind: DeviceKind = DeviceKind.WATCH, connected: Boolean = true, age: Long = 0) =
        BatteryState(deviceId = "w", name = "Watch", kind = kind, level = level, chargeState = charge, connected = connected, timestampMs = now - age)

    @Test fun theWatchAt100OnTheChargerIsFullWhetherChargingOrFullStatus() {
        // adb dumpsys battery on the watch: status 2 (CHARGING), level 100.
        for (cs in listOf(ChargeState.CHARGING, ChargeState.FULL)) {
            val s = device(100, cs)
            assertEquals(Kind.FULL_ON_CHARGER, ChargeDisplay.of(s, now))
            assertFalse(ChargingFill.shows(s, now))
            assertEquals("Full · on charger", ChargeDisplay.text(ChargeDisplay.of(s, now)))
        }
        assertEquals(Kind.CHARGING, ChargeDisplay.of(device(99, ChargeState.CHARGING), now))
        assertEquals(Kind.NOT_CHARGING, ChargeDisplay.of(device(100, ChargeState.DISCHARGING), now))
        // Not linked or stale: never charging.
        assertEquals(Kind.NOT_CHARGING, ChargeDisplay.of(device(60, ChargeState.CHARGING, connected = false), now))
        assertEquals(Kind.NOT_CHARGING, ChargeDisplay.of(device(60, ChargeState.CHARGING, age = 3_600_000L), now))
    }

    @Test fun homeAssistantStatusFollowsTheSameDecision() {
        val ha = device(100, ChargeState.CHARGING, DeviceKind.OTHER).copy(deviceId = "ha:sensor.x")
        assertEquals("Full · updated just now", DeviceStatusText.homeAssistant(ha, now))
        assertEquals("Charging · updated just now", DeviceStatusText.homeAssistant(ha.copy(level = 60), now))
    }

    @Test fun theDeviceLevelRuleIsUnchangedByBudsParts() {
        // A bud charging in a discharging (unknown) case does not make the device charging.
        val buds = BatteryState(
            deviceId = "b", name = "Buds", kind = DeviceKind.EARBUDS, level = 100, chargeState = ChargeState.UNKNOWN, timestampMs = now,
            leftLevel = 100, rightLevel = 80, leftCharging = true, rightCharging = false,
        )
        assertEquals(Kind.NOT_CHARGING, ChargeDisplay.of(buds, now))
        assertEquals(Kind.FULL_ON_CHARGER, BudsPartFill.display(buds, BudPart.LEFT, now))
        assertEquals(Kind.NOT_CHARGING, BudsPartFill.display(buds, BudPart.RIGHT, now))
    }

    @Test fun budPartFillAndWordsComeFromTheSameDecision() {
        for (level in listOf(0, 50, 99, 100)) for (flag in listOf(true, false, null)) for (live in listOf(true, false)) for (device in listOf(true, false)) {
            val kind = BudsPartFill.display(level, flag, live, device)
            val fill = BudsPartFill.of(level, flag, live, device)
            assertEquals("$level $flag $live $device", ChargeDisplay.stripes(kind), fill == PartFill.CHARGING_STRIPES)
            // A charging part is flat only when it is full, and then the words say so.
            if (fill == PartFill.SOLID && kind != Kind.NOT_CHARGING) assertEquals("Full · on charger", ChargeDisplay.text(kind))
            if (fill == PartFill.CHARGING_STRIPES) assertEquals("Charging", ChargeDisplay.text(kind))
            assertEquals(kind == Kind.NOT_CHARGING, ChargeDisplay.text(kind) == null)
            assertEquals(ChargingFill.shows(flag ?: device, level, live), fill == PartFill.CHARGING_STRIPES)
        }
    }

    @Test fun consistencyOfFillAndTextOnEverySurface() {
        for (level in listOf(0, 50, 99, 100)) for (charging in listOf(true, false)) for (live in listOf(true, false)) {
            val kind = ChargeDisplay.of(level, charging, live)
            val state = device(level, if (charging) ChargeState.CHARGING else ChargeState.DISCHARGING, age = if (live) 0 else 3_600_000L)
            val k = ChargeDisplay.of(state, now)
            assertEquals(kind, k)
            val stripes = ChargingFill.shows(state, now)
            assertEquals(stripes, ChargingFill.shows(charging, level, live))
            val row = NotificationRows.deviceRow(state, now)
            val text = ChargeDisplay.text(k)
            assertEquals(stripes, row.showsStripes)
            assertEquals(k == Kind.FULL_ON_CHARGER, row.full)
            assertEquals(text != null && !live.not(), text != null && live)
            // The row's own words are exactly the shared words (or the age when not live).
            if (live) assertEquals(text.orEmpty(), row.line)
            // Text says charging iff the fill is stripes; full iff flat on the charger.
            assertEquals(stripes, text == "Charging")
            assertEquals(row.full, text == "Full · on charger")
            // Spoken words agree too.
            assertEquals(text != null, ChargeDisplay.spoken(k).isNotEmpty())
        }
    }

    @Test fun phoneNotificationTextAt100() {
        assertEquals("Pixel 8 · 100% · full · on charger", NotificationText.title("Pixel 8", 100, true, null))
        assertEquals("100% · full · on charger", NotificationText.shortTitle("Pixel 8", 100, true, null))
        assertEquals("Pixel 8 · 99% · charging", NotificationText.title("Pixel 8", 99, true, null))
        assertEquals("100% full · on charger", NotificationText.minimizedTitle(100, true, false, null, null, null, null, now, { "19:55" }))
        assertEquals("99% charging", NotificationText.minimizedTitle(99, true, false, null, null, null, null, now, { "19:55" }))
        val b = NotificationText.block(100, true, false, null, null, null, null, now, clock)
        assertEquals("100%", b.num); assertEquals("full · on charger", b.label)
        assertEquals("charging", NotificationText.block(99, true, false, null, null, null, null, now, clock).label)
        val (title, body) = NotificationText.chargingLive(100, null, null, null, null, null, true, now) { "19:55" }
        assertEquals("Full · on charger", title); assertEquals("100%", body)
        assertEquals("Charging · 99%", NotificationText.chargingLive(99, null, null, null, null, null, true, now) { "19:55" }.first)
    }

    @Test fun watchCellAndLeftBudAt100() {
        val watch = device(100, ChargeState.CHARGING)
        val cell = NotificationCells.build(listOf(watch), now, clock).cells.single()
        assertEquals("full · on charger", cell.stat)
        assertFalse(cell.stripes)
        val row = WidgetRows.build(listOf(watch.copy(kind = DeviceKind.OTHER)), now).single()
        assertTrue(row.full); assertFalse(row.stripes); assertEquals(WidgetStatus.CHARGING, row.status)
        val rising = WidgetRows.build(listOf(watch.copy(kind = DeviceKind.OTHER, level = 80)), now).single()
        assertFalse(rising.full); assertTrue(rising.stripes)

        val buds = BatteryState(
            deviceId = "b", name = "Buds", kind = DeviceKind.EARBUDS, level = 60, chargeState = ChargeState.UNKNOWN, timestampMs = now,
            leftLevel = 100, rightLevel = 60, caseLevel = 50, leftCharging = true, rightCharging = false, caseCharging = false,
        )
        val box = BudsRow.model(buds, now).boxes.first { it.part == BudPart.LEFT }
        assertTrue(box.charging); assertTrue(box.full); assertFalse(box.stripes)
        assertEquals("Left, 100%, full, on charger", box.description)
        val rising2 = BudsRow.model(buds.copy(leftLevel = 80), now).boxes.first { it.part == BudPart.LEFT }
        assertTrue(rising2.stripes); assertFalse(rising2.full)
        assertEquals("Left, 80%, charging", rising2.description)
        val split = WidgetRows.build(listOf(buds), now, earbuds = EarbudsMode.SPLIT).first { it.part == WidgetPart.LEFT }
        assertTrue(split.full); assertFalse(split.stripes)
    }
}
