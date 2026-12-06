package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Round 4 slot allocator, per size and per state (2, 4 and 6 other devices; split earbuds; phone policy; device choice). */
class WidgetSlotsTest {
    private val now = 10_000_000L
    private val min = 60_000L
    private val low = DisplayRules.DEFAULT_LOW_LEVEL

    private fun phone(level: Int = 80, charging: Boolean = false) = BatteryState(
        deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = level,
        chargeState = if (charging) ChargeState.CHARGING else ChargeState.DISCHARGING, timestampMs = now,
    )

    private fun dev(id: String, level: Int, kind: DeviceKind = DeviceKind.CONTROLLER, charging: Boolean = false) = BatteryState(
        deviceId = id, name = id, kind = kind, level = level,
        chargeState = if (charging) ChargeState.CHARGING else ChargeState.DISCHARGING, timestampMs = now,
    )

    private fun buds(
        l: Int? = 60, r: Int? = 55, c: Int? = 90, cc: Boolean? = null, id: String = "buds",
    ) = BatteryState(
        deviceId = id, name = id, kind = DeviceKind.EARBUDS, level = 55, chargeState = ChargeState.DISCHARGING,
        timestampMs = now, leftLevel = l, rightLevel = r, caseLevel = c, caseCharging = cc,
        partsAtMs = now - min,
    )

    private val split = WidgetSettings(earbuds = EarbudsMode.SPLIT)

    private fun plan(
        vararg s: BatteryState, size: WidgetSizeClass, settings: WidgetSettings = WidgetSettings(), rowSlots: Int = WidgetSlots.MAX_ROW_SLOTS,
    ) = WidgetSlots.plan(s.toList(), now, low, size, settings, rowSlots)

    /** Ids drawn, in order; a split group is "id*", the "+N" cell is "+N". */
    private fun WidgetPlan.shape(): List<String> = cells.map {
        when (it) {
            is WidgetCell.Single -> it.row.deviceId + (if (it.row.grouped) "#" + it.row.part.name else "")
            is WidgetCell.Split -> it.deviceId + "*"
            is WidgetCell.More -> "+${it.count}"
        }
    }

    private fun WidgetPlan.rowSizes() = rows.map { r -> r.map { it.span } }

    // ---- geometry ----------------------------------------------------------------------------------------------------

    @Test fun slotsPerSize() {
        assertEquals(1, WidgetSlots.slots(WidgetSizeClass.ONE))
        assertEquals(2, WidgetSlots.slots(WidgetSizeClass.SMALL))
        assertEquals(2, WidgetSlots.slots(WidgetSizeClass.PAIR))
        assertEquals(5, WidgetSlots.slots(WidgetSizeClass.ROW))
        assertEquals(3, WidgetSlots.slots(WidgetSizeClass.ROW, rowSlots = 3))
        assertEquals(1, WidgetSlots.slots(WidgetSizeClass.ROW, rowSlots = 0))
        assertEquals(5, WidgetSlots.slots(WidgetSizeClass.ROW, rowSlots = 9))
        assertEquals(6, WidgetSlots.slots(WidgetSizeClass.WIDE))
        assertEquals(6, WidgetSlots.slots(WidgetSizeClass.TALL))
        assertEquals(4, WidgetSlots.slots(WidgetSizeClass.GRID))
        assertEquals(4, WidgetSlots.slots(WidgetSizeClass.HERO))
    }

    @Test fun theRowSlotCountFollowsTheWidth() {
        assertEquals(5, WidgetSlots.rowSlotsFor(384))
        assertEquals(4, WidgetSlots.rowSlotsFor(250))
        assertEquals(1, WidgetSlots.rowSlotsFor(60))
        assertEquals(5, WidgetSlots.rowSlotsFor(900))
        assertEquals(2, WidgetSlots.rowSlotsFor(132))
    }

    @Test fun rowWidthIsTheInverseOfTheSlotCount() {
        for (n in 1..WidgetSlots.MAX_ROW_SLOTS) {
            assertEquals(n, WidgetSlots.rowSlotsFor(WidgetSlots.rowWidthDp(n)))
            if (n > 1) assertEquals(n - 1, WidgetSlots.rowSlotsFor(WidgetSlots.rowWidthDp(n) - 1))
        }
    }

    // ---- phone first while it fits, then dropped -------------------------------------------------------------------------

    private fun others(n: Int) = (1..n).map { dev("d$it", 10 + it * 10) } // d1 20, d2 30, ... all above the low level

    @Test fun twoOtherDevicesAllFitWithThePhoneLastEverywhereButSmall() {
        val s = arrayOf(phone(), *others(2).toTypedArray())
        for (size in listOf(WidgetSizeClass.ROW, WidgetSizeClass.WIDE, WidgetSizeClass.TALL, WidgetSizeClass.GRID)) {
            val p = plan(*s, size = size)
            assertEquals(size.name, listOf("d1", "d2", "phone"), p.shape())
            assertTrue(p.phoneShown); assertFalse(p.phoneDropped)
        }
    }

    @Test fun fourOtherDevicesFitWithThePhoneLastOnEverySizeWithSixOrFiveSlots() {
        val s = arrayOf(phone(), *others(4).toTypedArray())
        for (size in listOf(WidgetSizeClass.ROW, WidgetSizeClass.WIDE, WidgetSizeClass.TALL)) {
            assertEquals(size.name, listOf("d1", "d2", "d3", "d4", "phone"), plan(*s, size = size).shape())
        }
        // The 2x2 has four slots: the phone would be the fifth, so it is the one to go.
        val grid = plan(*s, size = WidgetSizeClass.GRID)
        assertEquals(listOf("d1", "d2", "d3", "d4"), grid.shape())
        assertTrue(grid.phoneDropped)
    }

    @Test fun theTwoByTwoHasFourSlotsInTwoRowsAndPlusNTakesTheLast() {
        assertEquals(listOf(listOf(1, 1), listOf(1, 1)), plan(phone(), *others(3).toTypedArray(), size = WidgetSizeClass.GRID).rowSizes())
        assertEquals(listOf("d1", "d2", "d3", "phone"), plan(phone(), *others(3).toTypedArray(), size = WidgetSizeClass.GRID).shape())
        val p = plan(phone(), *others(9).toTypedArray(), size = WidgetSizeClass.GRID)
        assertEquals(listOf("d1", "d2", "d3", "+6"), p.shape())
        assertEquals(4, p.cells.size)
        assertEquals(listOf("d4", "d5", "d6", "d7", "d8", "d9"), (p.cells.last() as WidgetCell.More).hidden.map { it.deviceId })
    }

    @Test fun sixOtherDevicesDropThePhoneAndFillTheSlots() {
        val s = arrayOf(phone(), *others(6).toTypedArray())
        // 6-slot sizes: the six devices exactly fill, so the phone goes (its level is in the status bar).
        for (size in listOf(WidgetSizeClass.WIDE, WidgetSizeClass.TALL)) {
            val p = plan(*s, size = size)
            assertEquals(size.name, listOf("d1", "d2", "d3", "d4", "d5", "d6"), p.shape())
            assertTrue(p.phoneDropped); assertFalse(p.phoneShown)
        }
        // The 2x2 has 4: three devices and "+3".
        assertEquals(listOf("d1", "d2", "d3", "+3"), plan(*s, size = WidgetSizeClass.GRID).shape())
        // The 4x1 row has 5: the phone is dropped, four devices and "+2".
        val row = plan(*s, size = WidgetSizeClass.ROW)
        assertEquals(listOf("d1", "d2", "d3", "d4", "+2"), row.shape())
    }

    @Test fun overflowBecomesANeutralPlusNThatNamesWhatItHides() {
        val s = arrayOf(phone(), *others(8).toTypedArray())
        val p = plan(*s, size = WidgetSizeClass.WIDE)
        assertEquals(listOf("d1", "d2", "d3", "d4", "d5", "+3"), p.shape())
        val more = p.cells.last() as WidgetCell.More
        assertEquals(listOf("d6", "d7", "d8"), more.hidden.map { it.deviceId })
        // The +N sits in the sixth slot: three rows of two.
        assertEquals(listOf(listOf(1, 1), listOf(1, 1), listOf(1, 1)), p.rowSizes())
    }

    @Test fun orderIsLowThenChargingThenConnectedLowestFirst() {
        val p = plan(
            dev("hi", 90), dev("mid", 50), dev("watch", 70, DeviceKind.WATCH), dev("chg", 95, charging = true), dev("crit", 8),
            size = WidgetSizeClass.TALL,
        )
        // Low first, then charging, then the rest from the lowest level (the watch is no longer special).
        assertEquals(listOf("crit", "chg", "mid", "watch", "hi"), p.shape())
    }

    // ---- small widgets ----------------------------------------------------------------------------------------------------

    @Test fun smallWidgetsShowOtherDevicesRatherThanThePhone() {
        val s = arrayOf(phone(), dev("watch", 70, DeviceKind.WATCH), dev("a", 40), dev("b", 50))
        // The watch is an ordinary connected device now: lowest level first.
        assertEquals(listOf("a", "b"), plan(*s, size = WidgetSizeClass.SMALL).shape())
        assertEquals(listOf("a"), plan(*s, size = WidgetSizeClass.ONE).shape())
    }

    @Test fun smallWidgetsHaveNoPlusNAndFallBackToThePhoneAlone() {
        assertEquals(listOf("d1", "d2"), plan(phone(), *others(5).toTypedArray(), size = WidgetSizeClass.SMALL).shape())
        assertEquals(listOf("phone"), plan(phone(), size = WidgetSizeClass.SMALL).shape())
        assertEquals(listOf("phone"), plan(phone(), size = WidgetSizeClass.ONE).shape())
    }

    @Test fun thePairStaysPhoneThenWatch() {
        val p = plan(phone(), dev("low", 8), dev("watch", 70, DeviceKind.WATCH), size = WidgetSizeClass.PAIR)
        assertEquals(listOf("phone", "watch"), p.shape())
    }

    // ---- split earbuds ----------------------------------------------------------------------------------------------------

    @Test fun d4sCaseChargingFourDevicesSplitFitsEverywhere() {
        // Phone + watch + pad + buds (case charging).
        val s = arrayOf(phone(), dev("watch", 70, DeviceKind.WATCH), dev("pad", 40), buds(cc = true))
        val wide = plan(*s, size = WidgetSizeClass.WIDE, settings = split)
        // The charging buds lead and span their own row; the pad and the watch share the next; the phone is last.
        assertEquals(listOf("buds*", "pad", "watch", "phone"), wide.shape())
        assertEquals(listOf(listOf(2), listOf(1, 1), listOf(1)), wide.rowSizes())
        val split0 = wide.cells.first { it is WidgetCell.Split } as WidgetCell.Split
        assertEquals(listOf(WidgetPart.LEFT, WidgetPart.CASE, WidgetPart.RIGHT), split0.parts.map { it.part })
        assertTrue("the charging case stripes on its own", split0.parts.first { it.part == WidgetPart.CASE }.stripes)
        assertFalse(split0.parts.first { it.part == WidgetPart.LEFT }.stripes)
        assertFalse(wide.splitFellBack)
        // The tall column keeps the split in one slot.
        val tall = plan(*s, size = WidgetSizeClass.TALL, settings = split)
        assertEquals(listOf("buds*", "pad", "watch", "phone"), tall.shape())
        assertEquals(listOf(listOf(1), listOf(1), listOf(1), listOf(1)), tall.rowSizes())
    }

    // ---- split goes combined when space is low (it must hide no more devices than combined would) -----------------------

    private fun WidgetPlan.devices() = cells.count { it !is WidgetCell.More }

    @Test fun aNarrowRowWithManyDevicesIsCombined() {
        // Four slots: phone + split pair (2) + a + b = 5 would drop the phone; combined shows all five devices in four slots? No: combined
        // is phone + buds + a + b = 4 and shows every device, the split would show one fewer. Combined wins.
        val p = plan(phone(), buds(), dev("a", 40), dev("b", 50), size = WidgetSizeClass.ROW, settings = split, rowSlots = 4)
        assertTrue(p.splitFellBack)
        assertTrue(p.cells.none { it is WidgetCell.Split })
        assertEquals(4, p.devices())
        // Five slots, more devices than fit: combined has "+N"; the split group never pushes devices into it.
        val many = plan(phone(), buds(), dev("a", 40), dev("b", 50), dev("c", 60), dev("d", 70), size = WidgetSizeClass.ROW, settings = split)
        assertTrue(many.cells.none { it is WidgetCell.Split })
        assertTrue(many.splitFellBack)
    }

    @Test fun aWideRowWhereEverythingFitsIsSplit() {
        // Five slots: phone (1) + split trio (2) + a + b = 5; combined shows the same four devices.
        val p = plan(phone(), buds(), dev("a", 40), dev("b", 50), size = WidgetSizeClass.ROW, settings = split)
        assertFalse(p.splitFellBack)
        assertTrue(p.cells.any { it is WidgetCell.Split })
        assertEquals(4, p.devices())
        assertTrue(p.phoneShown)
    }

    @Test fun aTallSizeWithRoomIsSplit() {
        val p = plan(phone(), buds(), dev("a", 40), dev("b", 50), dev("c", 60), size = WidgetSizeClass.TALL, settings = split)
        assertFalse(p.splitFellBack)
        assertTrue(p.cells.any { it is WidgetCell.Split })
        assertEquals(5, p.devices())
    }

    @Test fun theChoiceFollowsTheSize() {
        // The same devices: split where they fit, combined once the row is too narrow (the size map re-plans on every resize).
        val s = arrayOf(phone(), buds(), dev("a", 40), dev("b", 50))
        assertTrue(plan(*s, size = WidgetSizeClass.ROW, settings = split, rowSlots = 5).cells.any { it is WidgetCell.Split })
        assertTrue(plan(*s, size = WidgetSizeClass.ROW, settings = split, rowSlots = 4).cells.none { it is WidgetCell.Split })
    }

    @Test fun aSplitPairTakesTwoSlotsInTheRow() {
        val pair = buds(r = null) // left + case reporting
        // Row of 5: phone (1) + split pair (2) + 2 devices = 5.
        val row = plan(phone(), pair, dev("a", 50), dev("b", 65), size = WidgetSizeClass.ROW, settings = split)
        assertEquals("phone", row.shape().last())
        assertEquals(listOf(1, 1, 2, 1).sum() , row.rowSizes().single().sum())
        assertEquals(2, row.rows.single().first { it.cell is WidgetCell.Split }.span)
        assertTrue(row.phoneShown)
        // One more device would be 6 > 5: dropping the phone for the pair would show fewer devices than combined does, so the buds go combined.
        val more = plan(phone(), pair, dev("a", 50), dev("b", 65), dev("c", 70), size = WidgetSizeClass.ROW, settings = split)
        assertTrue(more.splitFellBack)
        assertTrue(more.phoneShown)
        assertTrue(more.cells.none { it is WidgetCell.Split })
    }

    @Test fun d6sRightBudNotSeenWideFallsBackToCombinedTallKeepsSplit() {
        val s = arrayOf(
            phone(), dev("watch", 70, DeviceKind.WATCH), dev("a", 30), dev("b", 40), dev("c", 50), buds(r = null, id = "buds"),
        )
        // Wide: phone 1 + watch 1 + a b c 3 + split 2 = 7 > 6. Without the phone the split fits, but combined shows all six devices: combined.
        val wide = plan(*s, size = WidgetSizeClass.WIDE, settings = split)
        assertTrue(wide.cells.none { it is WidgetCell.Split })
        assertTrue(wide.splitFellBack)
        assertTrue(wide.phoneShown)
        // Six other devices besides the buds would not fit even without the phone: the buds fall back to combined.
        val crowd = arrayOf(phone(), dev("watch", 70, DeviceKind.WATCH), dev("a", 30), dev("b", 40), dev("c", 50), dev("d", 60), buds(r = null))
        val wide2 = plan(*crowd, size = WidgetSizeClass.WIDE, settings = split)
        assertTrue(wide2.splitFellBack)
        assertTrue(wide2.cells.none { it is WidgetCell.Split })
        // Tall: the pair takes one slot, so phone + watch + a b c + buds = 6 keeps the split and the phone.
        val tall = plan(*s, size = WidgetSizeClass.TALL, settings = split)
        assertFalse(tall.splitFellBack)
        assertTrue(tall.cells.any { it is WidgetCell.Split })
        assertTrue(tall.phoneShown)
        assertEquals(6, tall.cells.size)
    }

    @Test fun aSplitGroupIsNeverCutToTwoPartsItFallsBackWholeFirst() {
        // ROW with 3 slots and no phone: trio (2) + a = 3 fits and hides nothing.
        val p = plan(buds(), dev("a", 20), size = WidgetSizeClass.ROW, settings = split, rowSlots = 3)
        assertTrue(p.cells.any { it is WidgetCell.Split })
        val parts = (p.cells.first { it is WidgetCell.Split } as WidgetCell.Split).parts
        assertEquals(3, parts.size)
        // With a phone too, the trio would hide it: combined.
        val withPhone = plan(phone(), buds(), dev("a", 20), size = WidgetSizeClass.ROW, settings = split, rowSlots = 3)
        assertTrue(withPhone.splitFellBack)
        assertTrue(withPhone.cells.none { it is WidgetCell.Split })
        // With 2 slots: trio (2) alone fits; with a device too it cannot, so combined.
        val q = plan(phone(), buds(), dev("a", 20), size = WidgetSizeClass.ROW, settings = split, rowSlots = 2)
        assertTrue(q.splitFellBack)
        assertTrue(q.cells.none { it is WidgetCell.Split })
        // Never two of three parts in a cell.
        assertTrue(q.cells.all { it !is WidgetCell.Split })
    }

    @Test fun theBudsGoCombinedBeforeThePhoneIsDropped() {
        // WIDE: phone + split (2 slots) + 4 devices = 7 > 6. Dropping the phone would show fewer devices than combined (all six): combined.
        val p = plan(phone(), buds(), *others(4).toTypedArray(), size = WidgetSizeClass.WIDE, settings = split)
        assertTrue(p.splitFellBack)
        assertTrue(p.phoneShown)
        assertEquals(6, p.cells.size)
    }

    @Test fun smallWidgetSplitFillsTheWidgetOrFallsBack() {
        val alone = plan(buds(), size = WidgetSizeClass.SMALL, settings = split)
        assertEquals(listOf("buds*"), alone.shape())
        assertEquals(listOf(2), alone.rows.single().map { it.span })
        // With another device in front of it the pair would need 3 slots: both draw, buds combined.
        val withWatch = plan(dev("watch", 70, DeviceKind.WATCH), buds(), size = WidgetSizeClass.SMALL, settings = split)
        assertEquals(listOf("buds", "watch"), withWatch.shape())
        assertTrue(withWatch.splitFellBack)
        // 1x1 never splits.
        assertEquals(listOf("buds"), plan(buds(), size = WidgetSizeClass.ONE, settings = split).shape())
        // The hero and the pair draw combined too.
        assertTrue(plan(phone(), buds(), size = WidgetSizeClass.HERO, settings = split).cells.none { it is WidgetCell.Split })
    }

    @Test fun aSplitPairPacksAroundSingleCellsInTwoColumns() {
        // 2x2 grid: the pair spans a row of its own, the watch and the phone (last) share the other.
        val p = plan(phone(), buds(), dev("watch", 70, DeviceKind.WATCH), size = WidgetSizeClass.GRID, settings = split)
        assertEquals(2, p.rows.size)
        assertEquals(listOf(2), p.rows[0].map { it.span })
        assertTrue(p.rows[0].single().cell is WidgetCell.Split)
        assertEquals(listOf(1, 1), p.rows[1].map { it.span })
        // On the 4x2 a single moves up into the hole the pair leaves: pad, pair, watch and the phone fill three rows.
        val wide = plan(phone(), buds(), dev("watch", 70, DeviceKind.WATCH), dev("pad", 40), size = WidgetSizeClass.WIDE, settings = split)
        assertEquals(listOf(listOf(1, 1), listOf(2), listOf(1)), wide.rowSizes())
        assertEquals(listOf("pad", "watch", "buds*", "phone"), wide.shape())
    }

    @Test fun aSingleReportingPartIsOneWholeEarbudsCellNotAMiniature() {
        val p = plan(buds(l = 60, r = null, c = null), size = WidgetSizeClass.WIDE, settings = split)
        val cell = p.cells.single() as WidgetCell.Single
        assertEquals(WidgetPart.WHOLE, cell.row.part)
        assertEquals(60, cell.row.level)
    }

    @Test fun combinedModeKeepsOneCellForTheBuds() {
        val p = plan(phone(), buds(), size = WidgetSizeClass.WIDE)
        assertEquals(listOf("buds", "phone"), p.shape())
    }

    // ---- phone policy ------------------------------------------------------------------------------------------------------

    @Test fun phoneAlwaysKeepsThePhoneAndDropsDevicesFirst() {
        val s = arrayOf(phone(), *others(8).toTypedArray())
        val always = WidgetSettings(phone = PhonePolicy.ALWAYS)
        val wide = plan(*s, size = WidgetSizeClass.WIDE, settings = always)
        // The phone keeps its slot (last of the devices); the last slot is "+N" for the four that do not fit.
        assertEquals(listOf("d1", "d2", "d3", "d4", "phone", "+4"), wide.shape())
        assertTrue(wide.phoneShown)
        // Six other devices: WHEN_ROOM would drop the phone; ALWAYS keeps it and hides the last two.
        val six = plan(phone(), *others(6).toTypedArray(), size = WidgetSizeClass.TALL, settings = always)
        assertEquals(listOf("d1", "d2", "d3", "d4", "phone", "+2"), six.shape())
        // Small widgets honour it too.
        assertEquals(listOf("phone", "d1"), plan(phone(), *others(3).toTypedArray(), size = WidgetSizeClass.SMALL, settings = always).shape())
        assertEquals(listOf("phone"), plan(phone(), *others(3).toTypedArray(), size = WidgetSizeClass.ONE, settings = always).shape())
    }

    @Test fun phoneAlwaysWithSplitDropsDevicesNotThePhone() {
        // TALL: phone + split (1) + 5 devices = 7 > 6: no way to drop the phone, so combined, then phone + 4 + "+N".
        val p = plan(phone(), buds(), *others(5).toTypedArray(), size = WidgetSizeClass.TALL, settings = split.copy(phone = PhonePolicy.ALWAYS))
        assertTrue(p.phoneShown)
        assertTrue(p.splitFellBack)
        assertTrue(p.shape().contains("phone"))
    }

    @Test fun phoneNeverRemovesThePhone() {
        val never = WidgetSettings(phone = PhonePolicy.NEVER)
        val p = plan(phone(), dev("a", 40), size = WidgetSizeClass.WIDE, settings = never)
        assertEquals(listOf("a"), p.shape())
        assertFalse(p.phoneShown); assertFalse(p.phoneDropped)
        // Only the phone and Never: nothing to draw.
        for (size in WidgetSizeClass.entries) assertTrue(size.name, plan(phone(), size = size, settings = never).isEmpty)
    }

    @Test fun withNoPhoneStateTheDevicesJustFill() {
        val p = plan(dev("a", 40), size = WidgetSizeClass.TALL)
        assertEquals(listOf("a"), p.shape())
        assertFalse(p.phoneShown); assertFalse(p.phoneDropped)
    }

    // ---- choose devices ----------------------------------------------------------------------------------------------------

    @Test fun chooseDevicesKeepsOnlyTheChosenOnesInPriorityOrderAndTheirPhone() {
        val s = arrayOf(phone(), dev("a", 40), dev("b", 20), dev("c", 60))
        val p = plan(*s, size = WidgetSizeClass.TALL, settings = WidgetSettings(devices = DeviceChoice.Chosen(setOf("c", "b"))))
        assertEquals(listOf("b", "c", "phone"), p.shape())
        // An empty choice: the phone alone (policy permitting).
        val none = plan(*s, size = WidgetSizeClass.TALL, settings = WidgetSettings(devices = DeviceChoice.Chosen(emptySet())))
        assertEquals(listOf("phone"), none.shape())
        // A chosen id that is not there (or not reporting) is ignored.
        val ghost = plan(*s, size = WidgetSizeClass.TALL, settings = WidgetSettings(devices = DeviceChoice.Chosen(setOf("zzz"))))
        assertEquals(listOf("phone"), ghost.shape())
    }

    @Test fun theDeviceFilterBackingTheChecklist() {
        val s = listOf(phone(), dev("a", 40), dev("b", 20))
        assertEquals(listOf("phone", "a", "b"), WidgetDevices.filter(s, DeviceChoice.Automatic).map { it.deviceId })
        assertEquals(listOf("phone", "b"), WidgetDevices.filter(s, DeviceChoice.Chosen(setOf("b"))).map { it.deviceId })
        assertTrue(DeviceChoice.Automatic.allows("anything"))
        assertFalse(DeviceChoice.Chosen(setOf("a")).allows("b"))
    }

    // ---- only what is reporting ----------------------------------------------------------------------------------------------

    @Test fun noDevicesMeansAnEmptyPlanButAStaleOneStillShows() {
        val stale = dev("watch", 71, DeviceKind.WATCH).copy(connected = false, timestampMs = now - 120 * min)
        for (size in WidgetSizeClass.entries) for (mode in EarbudsMode.entries) {
            assertTrue(plan(size = size, settings = WidgetSettings(earbuds = mode)).isEmpty)
            assertFalse(plan(stale, size = size, settings = WidgetSettings(earbuds = mode)).isEmpty)
        }
    }

    @Test fun staleDevicesComeAfterTheConnectedOnesAndTakeTheLastSlots() {
        val stale = dev("old", 10).copy(timestampMs = now - 90 * min)
        val p = plan(phone(), stale, *others(3).toTypedArray(), size = WidgetSizeClass.WIDE)
        assertEquals(listOf("d1", "d2", "d3", "old", "phone"), p.shape())
        // When slots are short the phone (lowest priority) is dropped first, then the stale one gives way to connected devices.
        val full = plan(phone(), stale, *others(5).toTypedArray(), size = WidgetSizeClass.WIDE)
        assertEquals(listOf("d1", "d2", "d3", "d4", "d5", "old"), full.shape())
        val over = plan(phone(), stale, *others(6).toTypedArray(), size = WidgetSizeClass.WIDE)
        assertEquals(listOf("d1", "d2", "d3", "d4", "d5", "+2"), over.shape())
        // Small widgets: a connected device first; only stale ones left, the phone leads and the stale follows.
        assertEquals(listOf("phone", "old"), plan(phone(), stale, size = WidgetSizeClass.SMALL).shape())
        assertEquals(listOf("phone"), plan(phone(), stale, size = WidgetSizeClass.ONE).shape())
        assertEquals(listOf("d1", "old"), plan(phone(), stale, *others(1).toTypedArray(), size = WidgetSizeClass.SMALL).shape())
    }

    @Test fun heroShowsOneEarbudsTileAndAFlatCaseMakesItLow() {
        // L charging 60, R full 100, case critical 8: the hero has ONE buds tile (lower bud, striped), drawn low for the case.
        val b = buds(l = 60, r = 100, c = 8).copy(leftCharging = true, rightCharging = true, caseCharging = false)
        val p = plan(b, size = WidgetSizeClass.HERO)
        val row = (p.cells.single() as WidgetCell.Single).row
        assertEquals(WidgetPart.WHOLE, row.part)
        assertEquals(60, row.level)
        assertEquals(8, row.case)
        assertEquals(DisplayRules.Family.LOW, row.family)
        // A bud on the charger shows the bolt (charging wins over low, as everywhere); with nothing charging the low badge shows.
        assertEquals(StateBadge.BOLT, StateBadges.of(row))
        val idle = (plan(buds(l = 60, r = 70, c = 8), size = WidgetSizeClass.HERO).cells.single() as WidgetCell.Single).row
        assertEquals(StateBadge.LOW, StateBadges.of(idle))
    }

    @Test fun nonReportingBudsPartsAreLeftOutAndTheRestShareTheSlot() {
        val p = plan(buds(l = 60, r = null, c = 90), size = WidgetSizeClass.TALL, settings = split)
        val parts = (p.cells.single() as WidgetCell.Split).parts
        assertEquals(listOf(WidgetPart.LEFT, WidgetPart.CASE), parts.map { it.part })
        assertNull(parts.firstOrNull { it.part == WidgetPart.RIGHT })
    }

    // ---- the hero -----------------------------------------------------------------------------------------------------------

    @Test fun theHeroIsATileAndThreePillsWithPlusNForTheRest() {
        val p = plan(phone(), *others(5).toTypedArray(), size = WidgetSizeClass.HERO)
        // Phone + 5 devices > 4 slots: the phone is dropped, three devices and "+2" in the last slot.
        assertEquals(listOf("d1", "d2", "d3", "+2"), p.shape())
        assertEquals(listOf("phone", "d1", "d2", "d3"), plan(phone(), *others(3).toTypedArray(), size = WidgetSizeClass.HERO).shape())
    }

    // ---- one tap target ----------------------------------------------------------------------------------------------------

    @Test fun everyCellIsPartOfOnePlanSoOneTapTargetCoversThemAll() {
        // The plan has no per-cell action at all: a cell is data only (device rows), the widget root carries the one tap.
        val p = plan(phone(), *others(3).toTypedArray(), size = WidgetSizeClass.WIDE)
        assertTrue(p.cells.all { it is WidgetCell.Single || it is WidgetCell.Split || it is WidgetCell.More })
    }

    // ---- smart priority ------------------------------------------------------------------------------------------------------

    private fun planWith(signals: DevicePriority.Signals, vararg s: BatteryState, size: WidgetSizeClass = WidgetSizeClass.TALL, settings: WidgetSettings = WidgetSettings()) =
        WidgetSlots.plan(s.toList(), now, low, size, settings, WidgetSlots.MAX_ROW_SLOTS, signals)

    @Test fun widgetsFollowTheSharedPriorityWithEveryClassPresent() {
        val fast = dev("fast", 80, DeviceKind.WATCH).copy(drainPctPerHour = -30.0, rateAtMs = now)
        val s = arrayOf(
            dev("plain", 60), dev("chg", 40, charging = true), fast, dev("lowdev", 9),
            dev("fullpad", 100).copy(chargeState = ChargeState.FULL),
        )
        val signals = DevicePriority.Signals(fullSinceMs = mapOf("fullpad" to now - 5 * min))
        assertEquals(listOf("fullpad", "lowdev", "fast", "chg", "plain"), planWith(signals, *s).shape())
        // After the 30 minute window the charged device is an ordinary connected one (level 100, so last).
        val later = DevicePriority.Signals(fullSinceMs = mapOf("fullpad" to now - 30 * min))
        assertEquals(listOf("lowdev", "fast", "chg", "plain", "fullpad"), planWith(later, *s).shape())
        // Without any signals nothing is "just full".
        assertEquals(listOf("lowdev", "fast", "chg", "plain", "fullpad"), planWith(DevicePriority.Signals.NONE, *s).shape())
    }

    @Test fun theHostPhoneIsTheFirstToBeDroppedWhateverItsOwnState() {
        // A phone at 5 % is low, yet it still gives way to six ordinary devices: the host has the lowest priority.
        val p = planWith(DevicePriority.Signals.NONE, phone(5), *others(6).toTypedArray(), size = WidgetSizeClass.WIDE)
        assertEquals(listOf("d1", "d2", "d3", "d4", "d5", "d6"), p.shape())
        assertTrue(p.phoneDropped)
        // Phone: always keeps it on top of that priority.
        val always = planWith(DevicePriority.Signals.NONE, phone(5), *others(6).toTypedArray(), size = WidgetSizeClass.WIDE, settings = WidgetSettings(phone = PhonePolicy.ALWAYS))
        assertTrue(always.shape().contains("phone"))
        assertTrue(always.phoneShown)
    }

    @Test fun aJustFullDeviceKeepsItsSlotWhenSlotsAreShort() {
        val full = dev("fullpad", 100).copy(chargeState = ChargeState.FULL)
        val signals = DevicePriority.Signals(fullSinceMs = mapOf("fullpad" to now - min))
        // Seven ordinary devices and a just-full one on a 2x1: only two slots, and the nudge is first.
        val p = planWith(signals, full, *others(7).toTypedArray(), size = WidgetSizeClass.SMALL)
        assertEquals(listOf("fullpad", "d1"), p.shape())
    }

    @Test fun equalDevicesAreTiedByLevelThenName() {
        val p = plan(dev("b", 50), dev("a", 50), dev("c", 40), size = WidgetSizeClass.TALL)
        assertEquals(listOf("c", "a", "b"), p.shape())
    }
}
