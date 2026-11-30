package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCellsTest {
    private val now = 10_000_000_000L
    private val min = 60_000L
    private val hour = 60 * min
    private val clock: (Long) -> String = { "19:55" }

    private fun dev(
        id: String, level: Int, kind: DeviceKind = DeviceKind.OTHER, connected: Boolean = true, ageMs: Long = 0,
        charge: ChargeState = ChargeState.DISCHARGING, l: Int? = null, r: Int? = null, c: Int? = null,
        minutes: Int? = null, ma: Int? = null, temp: Float? = null, cap: Double? = null, name: String = id,
        model: String? = null,
    ) = BatteryState(
        deviceId = id, name = name, kind = kind, level = level, chargeState = charge, connected = connected,
        timestampMs = now - ageMs, leftLevel = l, rightLevel = r, caseLevel = c, minutesToTarget = minutes,
        currentMa = ma, temperatureC = temp, capacityMah = cap, model = model,
    )

    private fun set(vararg d: BatteryState) = NotificationCells.build(d.toList(), now, clock)
    private fun plan(n: Int, scale: Float = 1.0f, noLevel: Int = 0): CellPlan {
        val devices = (1..n).map { dev("d$it", 10 + it * 5) } + (1..noLevel).map { dev("n$it", -1) }
        return NotificationCells.plan(NotificationCells.build(devices, now, clock), NotifLayout.forFontScale(scale))
    }

    // ---- how many fit, and in how many columns ----

    @Test fun noDevicesIsAnEmptyPlan() {
        val p = plan(0)
        assertTrue(p.isEmpty)
        assertEquals(0, p.slots)
        assertEquals(1, p.columns)
        assertNull(p.more)
    }

    @Test fun oneToThreeDevicesAreOneFullWidthColumn() {
        for (n in 1..3) {
            val p = plan(n)
            assertEquals(n, p.cells.size); assertNull(p.more); assertEquals(1, p.columns); assertEquals(n, p.rows)
        }
    }

    @Test fun fourToSixDevicesAreTwoColumnsOfThreeRowsAtMost() {
        assertEquals(2, plan(4).columns); assertEquals(2, plan(4).rows)
        assertEquals(2, plan(5).columns); assertEquals(3, plan(5).rows)
        val six = plan(6)
        assertEquals(6, six.cells.size); assertNull(six.more); assertEquals(2, six.columns); assertEquals(3, six.rows)
    }

    @Test fun sevenOrMoreDevicesKeepFiveCellsAndAPlusNMoreCell() {
        val seven = plan(7)
        assertEquals(5, seven.cells.size)
        assertEquals("+2 more", seven.more?.text)
        assertEquals(6, seven.slots); assertEquals(2, seven.columns); assertEquals(3, seven.rows)
        val eight = plan(8)
        assertEquals(5, eight.cells.size)
        assertEquals("+3 more", eight.more?.text)
        assertEquals("3 more devices: d6, d7, d8", eight.more?.description)
    }

    @Test fun devicesWithNoLevelAreCountedInTheNeutralCell() {
        // Six with a level plus two without: five cells and "+1 more · 2 with no level".
        val p = plan(6, noLevel = 2)
        assertEquals(5, p.cells.size)
        assertEquals("+1 more · 2 with no level", p.more?.text)
        assertEquals(listOf("d6"), p.more?.moreNames)
        assertEquals(listOf("n1", "n2"), p.more?.noLevelNames)
        assertEquals("1 more device: d6. 2 report no level: n1, n2", p.more?.description)
        // Five with a level and one without still fit: the sixth cell is the neutral one.
        val q = plan(5, noLevel = 1)
        assertEquals(5, q.cells.size)
        assertEquals("1 with no level", q.more?.text)
        assertEquals("1 reports no level: n1", q.more?.description)
        assertEquals(2, q.columns)
        // Only devices with no level: no cells, one neutral cell.
        val only = plan(0, noLevel = 3)
        assertTrue(only.cells.isEmpty())
        assertEquals("3 with no level", only.more?.text)
        assertEquals(1, only.slots); assertEquals(1, only.columns)
        // Three cells plus a neutral one are four slots: two columns.
        assertEquals(2, plan(3, noLevel = 1).columns)
    }

    @Test fun aNoLevelDeviceIsNotACell() {
        val s = set(dev("a", 50), dev("b", -1), dev("c", 101))
        assertEquals(listOf("a"), s.cells.map { it.deviceId })
        assertEquals(listOf("b", "c"), s.noLevelNames)
    }

    @Test fun fontScaleStepsDropColumnsAndCells() {
        // 1.15 to 1.3: same count rule as 100%, cells one line, two columns.
        val mid = plan(6, 1.29f)
        assertEquals(2, mid.columns); assertEquals(6, mid.slots)
        // 1.3 to 1.7: one full-width column of three rows (2 cells and "+N more") at 1.3, four rows at 1.69.
        val one = plan(6, 1.3f)
        assertEquals(1, one.columns); assertEquals(2, one.cells.size); assertEquals("+4 more", one.more?.text); assertEquals(3, one.rows)
        assertEquals(1, plan(4, 1.3f).columns)
        assertEquals(4, plan(4, 1.69f).slots); assertNull(plan(4, 1.69f).more)
        // 1.7 and up: one column of at most three, so two cells and "+N more".
        val big = plan(4, 2.0f)
        assertEquals(1, big.columns)
        assertEquals(2, big.cells.size)
        assertEquals("+2 more", big.more?.text)
        assertEquals(3, big.rows)
        val three = plan(3, 2.0f)
        assertEquals(3, three.cells.size); assertNull(three.more)
        assertEquals("+5 more", plan(7, 2.0f).more?.text)
        // The no-level devices take the neutral cell there too.
        assertEquals("+1 more · 1 with no level", plan(3, 2.0f, noLevel = 1).more?.text)
    }

    // ---- priority ----

    @Test fun priorityIsLowThenChargingThenConnectedLowestFirstThenNotConnectedNewestFirst() {
        val order = set(
            dev("stale3h", 47, connected = false, ageMs = 3 * hour),
            dev("o90", 90),
            dev("watch", 70, DeviceKind.WATCH),
            dev("o30", 30),
            dev("stale1h", 20, connected = false, ageMs = 1 * hour),
            dev("chg50", 50, charge = ChargeState.CHARGING),
            dev("low12", 12),
        ).cells.map { it.deviceId }
        assertEquals(listOf("low12", "chg50", "o30", "watch", "o90", "stale1h", "stale3h"), order)
    }

    @Test fun aFullDeviceOnItsChargerDoesNotJumpTheQueueUnlessItJustGotThere() {
        val full = dev("watch", 100, DeviceKind.WATCH, charge = ChargeState.FULL)
        val order = set(full, dev("o30", 30), dev("o10", 10, charge = ChargeState.CHARGING)).cells.map { it.deviceId }
        assertEquals(listOf("o10", "o30", "watch"), order)
        // The same list with the watch known to have hit 100 % ten minutes ago: the unplug nudge puts it first.
        val signals = DevicePriority.Signals(fullSinceMs = mapOf("watch" to now - 10 * 60_000L))
        val nudged = NotificationCells.build(listOf(full, dev("o30", 30), dev("o10", 10, charge = ChargeState.CHARGING)), now, clock, signals = signals)
        assertEquals(listOf("watch", "o10", "o30"), nudged.cells.map { it.deviceId })
        assertEquals(DevicePriority.Rank.JUST_FULL, nudged.cells.first().rank)
    }

    @Test fun theNotificationAndTheWidgetsShareOneOrderFunction() {
        val a = dev("a", 40)
        val low = dev("low", 9)
        val fast = dev("fast", 60).copy(drainPctPerHour = -20.0, rateAtMs = now)
        val chg = dev("chg", 30, charge = ChargeState.CHARGING)
        val states = listOf(a, low, fast, chg)
        val cells = set(*states.toTypedArray()).cells.map { it.deviceId }
        assertEquals(DevicePriority.orderStates(states, now).map { it.deviceId }, cells)
        assertEquals(listOf("low", "fast", "chg", "a"), cells)
    }

    @Test fun aChargingWatchIsInTheFirstGroupAndALowStaleDeviceIsNot() {
        val order = set(dev("o20", 20), dev("watch", 60, DeviceKind.WATCH, charge = ChargeState.CHARGING), dev("oldlow", 5, connected = false, ageMs = hour))
            .cells.map { it.deviceId }
        assertEquals(listOf("watch", "o20", "oldlow"), order)
    }

    @Test fun overflowDropsFromTheEnd() {
        val devices = (1..8).map { dev("d$it", it * 10) } + dev("gone", 5, connected = false, ageMs = hour)
        val p = NotificationCells.plan(NotificationCells.build(devices, now, clock), NotifLayout.forFontScale(1f))
        assertEquals(listOf("d1", "d2", "d3", "d4", "d5"), p.cells.map { it.deviceId })
        // The device that left is last, so it is among the "+N more".
        assertTrue("gone" in p.more!!.moreNames)
        assertEquals("+4 more", p.more.text)
    }

    // ---- what a cell says ----

    @Test fun theNameIsTheAliasOnly() {
        val c = set(dev("buds", 80, DeviceKind.EARBUDS, name = "SMR's Pixel Buds Pro 2", model = "Pixel Buds Pro 2", l = 80, r = 80)).cells.single()
        assertEquals("SMR's Pixel Buds Pro 2", c.name)
        assertFalse(c.description.contains("Google"))
    }

    @Test fun watchStats() {
        val charging = set(dev("watch", 60, DeviceKind.WATCH, charge = ChargeState.CHARGING, minutes = 75, ma = 200, cap = 300.0, temp = 29f)).cells.single()
        // The real current first ("rate first in the line"); the sign says charging, so the half-width line keeps its room for the full time.
        assertEquals("+200 mA · full 19:55", charging.stat)
        assertEquals("+200 mA · charging · full 19:55 · 29 °C", charging.statWide)
        assertEquals(charging.statWide, charging.statFor(1))
        assertEquals(charging.stat, charging.statFor(2))
        assertTrue(charging.charging && charging.stripes)
        // Under an hour to full the text says so; no rate, capacity or temperature leaves those parts out.
        val soon = set(dev("watch", 90, DeviceKind.WATCH, charge = ChargeState.CHARGING, minutes = 20)).cells.single()
        assertEquals("charging · full in 20 min", soon.stat)
        assertEquals("charging · full in 20 min", soon.statWide)
        // Another unit setting: watts, or % per hour of the watch's own measured capacity.
        val w = NotificationCells.build(listOf(dev("watch", 60, DeviceKind.WATCH, charge = ChargeState.CHARGING, minutes = 75, ma = 400, cap = 300.0).copy(voltageMv = 4000)), now, clock, units = DisplayUnits(current = CurrentUnit.WATT)).cells.single()
        assertEquals("+1.6 W · full 19:55", w.stat)
        val pct = NotificationCells.build(listOf(dev("watch", 60, DeviceKind.WATCH, charge = ChargeState.CHARGING, minutes = 75, ma = 150, cap = 300.0)), now, clock, units = DisplayUnits(current = CurrentUnit.PERCENT_PER_HOUR)).cells.single()
        assertEquals("+50 %/h · full 19:55", pct.stat)
        assertEquals("charging", set(dev("watch", 60, DeviceKind.WATCH, charge = ChargeState.CHARGING)).cells.single().stat)
        val full = set(dev("watch", 100, DeviceKind.WATCH, charge = ChargeState.FULL, temp = 29f)).cells.single()
        assertEquals("full · on charger", full.stat)
        assertEquals("full · on charger · 29 °C", full.statWide)
        assertFalse(full.stripes)
        // A discharging watch: its measured drain, then the time left.
        val draining = set(dev("watch", 50, DeviceKind.WATCH, ma = -150, minutes = 300)).cells.single()
        assertEquals("−150 mA · ~5 h left", draining.stat)
    }

    // ---- rates in the cells ----

    private fun cellOf(state: BatteryState, units: DisplayUnits = DisplayUnits(), signals: DevicePriority.Signals = DevicePriority.Signals.NONE, vararg others: BatteryState): NotifCell =
        NotificationCells.build(listOf(state) + others, now, clock, units = units, signals = signals).cells.first { it.deviceId == state.deviceId }

    @Test fun budsPutTheEstimateBeforeTheParts() {
        val c = cellOf(dev("buds", 58, DeviceKind.EARBUDS, l = 64, r = 58, c = 41).copy(drainPctPerHour = -4.0, rateAtMs = now, rateEstimated = true))
        assertEquals("≈ −4 %/h · L 64% · case 41%", c.stat)
        assertEquals(c.stat, c.statWide)
        assertEquals("buds, 58%, about minus 4 percent per hour, L 64%, case 41%", c.description)
        // No estimate yet (under two readings): the parts alone.
        assertEquals("L 64% · case 41%", cellOf(dev("buds", 58, DeviceKind.EARBUDS, l = 64, r = 58, c = 41)).stat)
    }

    @Test fun aControllerDrainingFasterThanUsualSaysFastAfterTheRate() {
        val pad = dev("pad", 60, DeviceKind.CONTROLLER, minutes = 105).copy(drainPctPerHour = -15.0, rateAtMs = now, rateEstimated = true)
        // No baseline of its own: the default fast rate (above 12 %/h) applies.
        val fast = cellOf(pad)
        assertEquals("≈ −15 %/h · fast · ~1 h 45 min left", fast.stat)
        assertEquals(DevicePriority.Rank.DRAINING_FAST, fast.rank)
        // A baseline of 12 %/h makes 15 %/h ordinary: the rate stays, "fast" goes.
        val usual = cellOf(pad, signals = DevicePriority.Signals(baselinePctPerHour = mapOf("pad" to 12.0)))
        assertEquals("≈ −15 %/h · ~1 h 45 min left", usual.stat)
        // A slow drain: no "fast".
        assertEquals("≈ −9 %/h · ~1 h 45 min left", cellOf(pad.copy(drainPctPerHour = -9.0)).stat)
        // A rate that is too old to trust is not shown.
        assertEquals("~1 h 45 min left", cellOf(pad.copy(rateAtMs = now - 3 * hour)).stat)
        assertEquals("Wireless, 60%, about minus 15 percent per hour, fast, about 1 h 45 min left", cellOf(pad.copy(name = "Wireless")).description)
    }

    @Test fun aChargingKeyboardKeepsItsRateAndSaysCharging() {
        val kb = dev("kb", 64, DeviceKind.OTHER, charge = ChargeState.CHARGING).copy(drainPctPerHour = 18.0, rateAtMs = now, rateEstimated = true)
        assertEquals("≈ +18 %/h · charging", cellOf(kb).stat)
    }

    @Test fun theMacSaysItsBatteryRateInWattsAndItsDevicesSayViaTheMac() {
        val mac = dev("mac:abc", 76, DeviceKind.LAPTOP, name = "MacBook Pro", minutes = 370, ma = -700).copy(voltageMv = 12_000, fromMac = true)
        // −700 mA at 12 V is 8.4 W, in watts whatever the units setting says.
        val m = cellOf(mac, DisplayUnits(current = CurrentUnit.MA))
        assertEquals("−8.4 W · ~6 h 10 min", m.stat)
        assertEquals("−8.4 W · on battery · ~6 h 10 min left", m.statWide)
        assertEquals("MacBook Pro, 76%, minus 8.4 W, on battery, about 6 h 10 min left", m.description)
        // Charging from the adapter: +38 W, the full time.
        val chg = cellOf(mac.copy(chargeState = ChargeState.CHARGING, currentMa = 3_167, minutesToTarget = 75))
        assertEquals("+38.0 W · full 19:55", chg.stat)
        assertEquals("+38.0 W · charging · full 19:55", chg.statWide)
        // Plugged in and full: the plug text.
        assertEquals("full · on charger", cellOf(mac.copy(level = 100, chargeState = ChargeState.FULL, currentMa = 0)).stat)
        // A device only the Mac sees: its rate, then "via MacBook Pro"; the Mac's own name comes from its row.
        val mx = dev("aa:bb", 38, DeviceKind.OTHER, name = "MX Master 3S", minutes = 7200).copy(fromMac = true, drainPctPerHour = -15.0, rateAtMs = now, rateEstimated = true)
        val c = cellOf(mx, others = arrayOf(mac))
        assertEquals("≈ −15 %/h · fast · via MacBook Pro", c.stat)
        assertEquals("≈ −15 %/h · fast · via MacBook Pro · ~5 d 0 h left", c.statWide)
        val k6 = dev("cc:dd", 64, DeviceKind.OTHER, charge = ChargeState.CHARGING, name = "Keychron K6").copy(fromMac = true, drainPctPerHour = 18.0, rateAtMs = now, rateEstimated = true)
        assertEquals("≈ +18 %/h · via MacBook Pro", cellOf(k6, others = arrayOf(mac)).stat)
        assertEquals("≈ +18 %/h · charging · via MacBook Pro", cellOf(k6, others = arrayOf(mac)).statWide)
        // Without a rate the state word stays in front of the source.
        assertEquals("charging · via MacBook Pro", cellOf(k6.copy(drainPctPerHour = null), others = arrayOf(mac)).stat)
        // A device the phone reaches itself has no source text.
        assertFalse(cellOf(dev("ee:ff", 50, DeviceKind.OTHER, minutes = 60)).stat.contains("via"))
    }

    @Test fun aNotConnectedDeviceShowsOnlyItsAge() {
        val gone = dev("pad", 47, DeviceKind.CONTROLLER, connected = false, ageMs = 2 * hour).copy(drainPctPerHour = -9.0, rateAtMs = now - 2 * hour)
        assertEquals("2 h ago", cellOf(gone).stat)
    }

    @Test fun aFullDeviceOnItsChargerDrawsThePlugAndSaysUnplugFirst() {
        val full = dev("watch", 100, DeviceKind.WATCH, charge = ChargeState.FULL)
        val c = cellOf(full)
        assertTrue(c.charging && c.full && !c.stripes)
        // The cell's badge is the plug, never the bolt, and a stale or low rule does not replace it.
        assertEquals(StateBadge.FULL, StateBadges.of(c.charging, c.full, c.low))
        assertEquals("full · on charger", c.stat)
        // In its first 30 minutes on the charger (the smart priority's nudge) the line asks to unplug it.
        val nudged = cellOf(full, signals = DevicePriority.Signals(fullSinceMs = mapOf("watch" to now - 10 * min)))
        assertEquals("full · unplug", nudged.stat)
        assertEquals("full · unplug · 29 °C", cellOf(full.copy(temperatureC = 29f), signals = DevicePriority.Signals(fullSinceMs = mapOf("watch" to now - 10 * min))).statWide)
        assertEquals("full · unplug", cellOf(dev("pen", 100, DeviceKind.STYLUS, charge = ChargeState.FULL), signals = DevicePriority.Signals(fullSinceMs = mapOf("pen" to now - 10 * min))).stat)
    }

    @Test fun budsStatListsTheOtherPartsAndTheRowLevelIsTheLowerBud() {
        val c = set(dev("buds", 58, DeviceKind.EARBUDS, l = 64, r = 58, c = 41)).cells.single()
        assertEquals(58, c.level)
        assertEquals("L 64% · case 41%", c.stat)
        assertEquals(c.stat, c.statWide)
        // Far-apart buds are still one cell (the table split them into rows).
        val far = set(dev("buds", 20, DeviceKind.EARBUDS, l = 90, r = 20, c = 55)).cells.single()
        assertEquals(20, far.level)
        assertEquals("L 90% · case 55%", far.stat)
    }

    @Test fun controllerAndKeyboardSayTimeLeft() {
        assertEquals("~1 h 45 min left", set(dev("pad", 60, DeviceKind.CONTROLLER, minutes = 105)).cells.single().stat)
        // The phone side's own prediction wins; without "~" once it has a track record.
        val known = NotificationCells.build(listOf(dev("pad", 60, DeviceKind.CONTROLLER, minutes = 105)), now, clock, extras = mapOf("pad" to CellExtra(130, approx = false)))
        assertEquals("2 h 10 min left", known.cells.single().stat)
        // A countdown that has run out, or none, leaves line 2 empty.
        assertEquals("", set(dev("pad", 60, DeviceKind.CONTROLLER, minutes = 10, ageMs = 20 * min)).cells.single().stat)
        assertEquals("", set(dev("pad", 60, DeviceKind.CONTROLLER)).cells.single().stat)
        assertEquals("about 1 h 45 min left", set(dev("pad", 60, DeviceKind.CONTROLLER, minutes = 105)).cells.single().description.substringAfter("60%, "))
    }

    @Test fun fullChargingAndLowAndStale() {
        assertEquals("full", set(dev("a", 100)).cells.single().stat)
        assertEquals("charging", set(dev("a", 60, charge = ChargeState.CHARGING)).cells.single().stat)
        assertEquals("full · on charger", set(dev("a", 100, charge = ChargeState.FULL)).cells.single().stat)
        val low = set(dev("a", 9)).cells.single()
        assertEquals("low", low.stat)
        assertTrue(low.low && low.family == DisplayRules.Family.LOW)
        assertEquals("low · ~12 min left", set(dev("a", 9, minutes = 12)).cells.single().stat)
        val stale = set(dev("a", 47, connected = false, ageMs = 2 * hour)).cells.single()
        assertEquals("2 h ago", stale.stat)
        assertEquals("2 h ago", stale.statWide)
        assertTrue(stale.stale && !stale.low && stale.family == DisplayRules.Family.STALE)
        // Never charging stripes for a stale reading.
        assertFalse(set(dev("a", 50, connected = false, ageMs = 40 * min, charge = ChargeState.CHARGING)).cells.single().stripes)
    }

    @Test fun descriptionReadsAsOneSentence() {
        val c = set(dev("Wireless controller", 12, DeviceKind.CONTROLLER, minutes = 105)).cells.single()
        assertEquals("Wireless controller, 12%, low, about 1 h 45 min left", c.description)
        assertEquals("Watch, 60%, charging, full 19:55", set(dev("Watch", 60, DeviceKind.WATCH, charge = ChargeState.CHARGING, minutes = 75)).cells.single().description)
    }

    @Test fun homeAssistantDevicesAreNotCells() {
        val ha = dev("${HomeAssistant.ID_PREFIX}door", 50)
        assertTrue(set(ha, dev("a", 40)).cells.map { it.deviceId } == listOf("a"))
    }

    // ---- the height budget ----

    private val scales = listOf(0.85f, 1.0f, 1.05f, 1.07f, 1.1f, 1.14f, 1.15f, 1.3f, 1.5f, 1.55f, 1.6f, 1.69f, 1.7f, 2.0f)

    @Test fun everyFontScaleAndCellCountStaysInside248dp() {
        for (scale in scales) for (slots in 0..8) {
            val h = NotifBudget.expandedDp(scale, slots)
            assertTrue("scale $scale, $slots slots: $h dp", h <= NotifBudget.LIMIT_DP)
        }
    }

    @Test fun theBudgetAtOneHundredPercentMatchesTheBoard() {
        // head 52 + strip 45 + marks 18.1 + cells 6 + 3 x 40 + 2 x 3 = 247.1 (the board measured 249 with a 40 dp strip and 42 dp cells).
        val h = NotifBudget.expandedDp(1.0f, 6)
        assertEquals(247.1, h, 0.5)
        assertTrue(h <= NotifBudget.LIMIT_DP)
        assertEquals(h, NotifBudget.expandedDp(1.0f, 3), 0.001)
        assertEquals(52.0, NotifBudget.headDp(1.0f), 0.001)
        assertEquals(40.0, NotifBudget.cellDp(1.0f, stat = true), 0.1)
        // Two columns cut the rows: 4 slots are 2 rows, 5 and 6 are 3.
        assertTrue(NotifBudget.expandedDp(1.0f, 4) < NotifBudget.expandedDp(1.0f, 5))
    }

    @Test fun theStripIsTallUnder115AndFortyDpFromThere() {
        // The plot is 18 dp (a 45 dp strip less 4 above and 23 for the two strips): nearly twice the old 13 dp.
        assertEquals(45.0, NotifBudget.STRIP_DP, 0.0)
        assertEquals(40.0, NotifBudget.STRIP_COMPACT_DP, 0.0)
        for (scale in listOf(0.85f, 1.0f, 1.05f, 1.1f, 1.14f)) {
            assertEquals("scale $scale", 45.0, NotifBudget.stripDp(scale), 0.0)
            assertTrue(NotifLayout.forFontScale(scale).tallStrip)
            assertEquals(45.0, NotifLayout.forFontScale(scale).stripDp, 0.0)
        }
        // From 1.15 on the strip must not grow while the text does.
        for (scale in listOf(1.15f, 1.3f, 1.5f, 1.69f)) {
            assertEquals("scale $scale", 40.0, NotifBudget.stripDp(scale), 0.0)
            assertFalse(NotifLayout.forFontScale(scale).tallStrip)
            assertEquals(40.0, NotifLayout.forFontScale(scale).stripDp, 0.0)
        }
        // The stat line drops before the strip shrinks: past about 1.01 three rows of two-line cells no longer fit 248 dp with 45 dp, so the
        // cells go one line and the strip stays 45 dp.
        assertTrue(NotifLayout.forFontScale(1.0f).cellStat)
        for (scale in listOf(1.05f, 1.1f, 1.14f)) {
            val l = NotifLayout.forFontScale(scale)
            assertFalse("scale $scale", l.cellStat)
            assertTrue(l.strip && l.tallStrip)
        }
    }

    @Test fun worstCaseThreeRowsOfTwoLineCellsFitsAtEveryScaleUnder115() {
        for (scale in listOf(0.85f, 0.9f, 1.0f)) {
            val l = NotifLayout.forFontScale(scale)
            assertTrue("scale $scale", l.cellStat && l.tallStrip)
            val h = NotifBudget.headDp(scale) + l.stripDp + NotifBudget.marksDp(scale) + NotifBudget.cellsDp(scale, stat = true, rows = 3)
            assertTrue("scale $scale: $h dp", h <= NotifBudget.LIMIT_DP)
        }
    }

    @Test fun fewerPartsAtLargerTextKeepTheViewInside() {
        // 130%: one-line cells and the strip; 200%: no strip or marks, one column of three.
        assertEquals(224.2, NotifBudget.expandedDp(1.3f, 6), 1.5)
        assertEquals(224.2, NotifBudget.expandedDp(2.0f, 3), 4.0)
        // Without the steps the view would not fit: 200% text with the strip and three two-line cells.
        val without = NotifBudget.headDp(2.0f) + NotifBudget.STRIP_COMPACT_DP + NotifBudget.marksDp(2.0f) + NotifBudget.cellsDp(2.0f, stat = true, rows = 3)
        assertTrue(without > NotifBudget.LIMIT_DP)
    }

    @Test fun oneColumnHoldsAsManyThirtyDpCellsAsTheBudgetAllows() {
        // The cell count at 1.3 to 1.7 is what NotifBudget computes (3 to 6), never above 256 dp, and one more row would not fit.
        for (scale in listOf(1.3f, 1.4f, 1.5f, 1.55f, 1.6f, 1.69f)) {
            val layout = NotifLayout.forFontScale(scale)
            assertTrue("scale $scale", !layout.twoColumns && !layout.cellStat)
            assertTrue("scale $scale: ${layout.maxSlots} slots", layout.maxSlots in 3..NotificationCells.MAX_SLOTS)
            assertTrue(NotifBudget.expandedDp(scale, layout.maxSlots) <= NotifBudget.LIMIT_DP)
            if (layout.maxSlots < NotificationCells.MAX_SLOTS) {
                val next = NotifBudget.headDp(scale) + (if (layout.strip) layout.stripDp + NotifBudget.marksDp(scale) else 0.0) +
                    NotifBudget.cellsDp(scale, stat = false, rows = layout.maxSlots + 1)
                assertTrue("scale $scale: one more row fits", next > NotifBudget.LIMIT_DP)
            }
        }
        assertEquals(3, NotifLayout.forFontScale(1.3f).maxSlots)
        assertEquals(4, NotifLayout.forFontScale(1.69f).maxSlots)
    }

    @Test fun sixDevicesAtLargeTextSitInOneColumnWithMoreLast() {
        val devices = (1..6).map { dev("d$it", 10 * it) }
        val p = NotificationCells.plan(NotificationCells.build(devices, now, clock), NotifLayout.forFontScale(1.3f))
        assertEquals(1, p.columns)
        assertEquals(2, p.cells.size)
        assertEquals(4, p.more?.moreNames?.size)
        // Below 1.3 the same devices take two columns.
        assertEquals(2, NotificationCells.plan(NotificationCells.build(devices, now, clock), NotifLayout.forFontScale(1.29f)).columns)
    }
}
