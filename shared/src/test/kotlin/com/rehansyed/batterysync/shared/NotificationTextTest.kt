package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationTextTest {
    private val now = 10_000_000_000L
    private val min = 60_000L
    private val clock: (Long) -> String = { ms -> "t${(ms - now) / min}" }

    private fun row(
        name: String, level: Int, line: String = "", charging: Boolean = false, stale: Boolean = false,
        family: DisplayRules.Family = DisplayRules.Family.ACCESSORY, full: Boolean = false,
    ) = NotifRow(name, name, DeviceKind.OTHER, level, line, charging, stale, family, full)

    @Test fun durationsAreCompactForTheBlockAndSpacedElsewhere() {
        assertEquals("9 m", NotificationText.duration(9))
        assertEquals("4h 16m", NotificationText.duration(256, compact = true))
        assertEquals("2 h 31 m", NotificationText.duration(151))
        assertEquals("9h 59m", NotificationText.duration(599, compact = true))
        assertEquals("10h", NotificationText.duration(600, compact = true))
        assertEquals("23h", NotificationText.duration(23 * 60 + 41, compact = true))
        assertEquals("2 days", NotificationText.duration(48 * 60, compact = true))
        assertEquals("3 days", NotificationText.duration(72 * 60, compact = true))
        assertTrue(NotificationText.duration(60 * 24 * 40, compact = true).length <= 7)
        assertEquals("2 d 3 h", NotificationText.duration(51 * 60))
        assertEquals("4 hours 16 minutes", NotificationText.durationWords(256))
        assertEquals("1 hour", NotificationText.durationWords(60))
        assertEquals("1 minute", NotificationText.durationWords(1))
    }

    @Test fun titleStatesChargingAndHeat() {
        assertEquals("Pixel 8 · 82%", NotificationText.title("Pixel 8", 82, false, 31.4f))
        assertEquals("Pixel 8 · 64% · charging", NotificationText.title("Pixel 8", 64, true, 33f))
        assertEquals("Pixel 8 · 3% · hot", NotificationText.title("Pixel 8", 3, false, 44.8f))
        assertEquals("Pixel 8 · 9% · low", NotificationText.title("Pixel 8", 9, false, 31f, low = true))
        assertEquals("Pixel 8 · 9% · low · hot", NotificationText.title("Pixel 8", 9, false, 41f, low = true))
        assertEquals("battery-sync", NotificationText.title("battery-sync", null, false, null))
    }

    @Test fun headTextListsDevicesWithNoBreakSpacesAndAgesStaleOnes() {
        val rows = listOf(
            row("Wireless controller", 12), row("Pixel Buds Pro 2 (Pixel)", 58), row("Pixel Watch 2", 100),
            row("WH-1000XM5", 47, "2h ago", stale = true, family = DisplayRules.Family.STALE),
        )
        val nb = "\u00A0"
        assertEquals(
            "Wireless${nb}controller${nb}12%${nb}· Pixel${nb}Buds${nb}Pro${nb}2${nb}58%${nb}· Pixel${nb}Watch${nb}2${nb}100%${nb}· WH-1000XM5${nb}47%${nb}2${nb}h${nb}ago",
            NotificationText.headText(rows),
        )
        assertEquals("No other devices yet", NotificationText.headText(emptyList()))
    }

    @Test fun blockDischarging() {
        val b = NotificationText.block(82, false, false, 256, 30, null, null, now, clock)
        assertEquals("4h 16m", b.num)
        assertEquals("to 30%", b.label)
        assertEquals("4 hours 16 minutes to 30%", b.description)
        assertEquals(false, b.low)
    }

    @Test fun blockLowSaysOffOnlyForNearZeroTargets() {
        val low = NotificationText.block(9, false, true, 9, 3, null, null, now, clock)
        assertEquals("9 m", low.num)
        assertEquals("to off", low.label)
        assertTrue(low.low)
        assertEquals("to 10%", NotificationText.block(14, false, true, 20, 10, null, null, now, clock).label)
    }

    @Test fun blockWithoutPredictionShowsTheLevel() {
        val b = NotificationText.block(82, false, false, null, null, null, null, now, clock)
        assertEquals("82%", b.num)
    }

    @Test fun blockCharging() {
        val alarm = NotificationText.block(64, true, false, 28, 80, 80, now + 71 * min, now, clock)
        assertEquals("t28", alarm.num)
        assertEquals("80% at", alarm.label)
        val full = NotificationText.block(64, true, false, null, null, null, now + 71 * min, now, clock)
        assertEquals("t71", full.num)
        assertEquals("full at", full.label)
        assertEquals("64%", NotificationText.block(64, true, false, null, null, null, null, now, clock).num)
    }

    @Test fun statsLine() {
        assertEquals(
            listOf("31.4 °C", "−412 mA", "health 87%", "screen 2 h 31 min"),
            NotificationText.stats(31.4f, -412, 87f, 151 * min, false),
        )
        assertEquals(listOf("44.8 °C hot"), NotificationText.stats(44.8f, null, null, null, false))
        assertEquals(listOf("33.0 °C", "+1,612 mA", "health 87%"), NotificationText.stats(33f, 1612, 87f, 99 * min, true))
    }

    private fun s(minAgo: Int, level: Int, charging: Boolean = false, screen: Boolean? = null) =
        HistorySample(now - minAgo * min, level, charging, screen)

    @Test fun summaryFindsTheRunAndCountsScreenTime() {
        val samples = listOf(
            s(300, 60, charging = true), s(240, 90, charging = true), s(180, 85, screen = true), s(179, 84, screen = false),
            s(120, 80, screen = true), s(119, 79, screen = true), s(60, 70, screen = false),
        )
        val h = NotificationText.summarise(samples, now)
        assertEquals(now - 180 * min, h.runStartMs)
        assertTrue(h.runComplete)
        // 180->179 (1 min), 120->119 (1 min), 119->60 capped at 5 min
        assertEquals(7 * min, h.screenOnMs)
    }

    @Test fun summaryOfARunThatReachesTheOldestSampleIsIncomplete() {
        val h = NotificationText.summarise(listOf(s(100, 50), s(50, 45)), now)
        assertEquals(false, h.runComplete)
        assertNull(h.screenOnMs)
        assertNull(NotificationText.summarise(emptyList(), now).runStartMs)
    }

    @Test fun marksDischargingAndCharging() {
        val h = HistorySummary(now - 60 * min, true, now - 400 * min, null)
        assertEquals("unplugged t-60" to "30% at 23:40", NotificationText.marks(false, h, -400, "30% at 23:40", null, 200, null, now, clock))
        val c = NotificationText.marks(true, h, 1612, "80% at 19:52", 80, 28, now + 71 * min, now, clock)
        assertEquals("plugged t-60 · +1,612 mA", c.first)
        assertEquals("80% at t28 · full t71", c.second)
        val rec = HistorySummary(now - 100 * min, false, now - 100 * min, null)
        assertEquals("recording since t-100", NotificationText.marks(false, rec, null, null, null, null, null, now, clock).first)
        val old = HistorySummary(now - 1500 * min, false, now - 1500 * min, null)
        assertEquals("unplugged 24 h+ ago", NotificationText.marks(false, old, null, null, null, null, null, now, clock).first)
    }

    @Test fun targetOfPrediction() {
        assertEquals(30, NotificationText.targetOf("30% at 23:40"))
        assertNull(NotificationText.targetOf("Learning"))
        assertNull(NotificationText.targetOf(null))
    }

    @Test fun downsampleKeepsEndsAndChargingChanges() {
        val samples = (0 until 360).map { s(360 - it, 100 - it / 4, charging = it in 100..140) }
        val out = NotificationText.downsample(samples, 60)
        assertTrue(out.size < 130)
        assertEquals(samples.first(), out.first())
        assertEquals(samples.last(), out.last())
        assertEquals(NotificationText.chargingSpans(samples, now), NotificationText.chargingSpans(out, now))
        assertEquals(samples.size, NotificationText.downsample(samples, 1000).size)
    }

    @Test fun chargingSpansCloseAtTheNextDischargingSample() {
        val spans = NotificationText.chargingSpans(listOf(s(50, 10), s(40, 12, true), s(30, 14, true), s(20, 14), s(10, 13, true)), now)
        assertEquals(listOf((now - 40 * min)..(now - 20 * min), (now - 10 * min)..now), spans)
    }

    @Test fun windowDropsOldSamples() {
        val w = NotificationText.inWindow(listOf(s(400, 90), s(300, 80), s(10, 70)), now)
        assertEquals(2, w.size)
    }

    @Test fun fontScaleSelectsTheLayout() {
        val full = NotifLayout.forFontScale(1.0f)
        assertEquals(2, full.textLines)
        assertTrue(full.strip && full.cellStat && full.twoColumns && !full.shortTitle)
        assertEquals(6, full.maxSlots)
        assertEquals(StatsFacts.FOUR, full.stats)
        assertEquals(full, NotifLayout.forFontScale(0.85f))
        // The strip is the tall one (45 dp) under 1.15. Between about 1.01 and 1.15 three two-line rows no longer fit 248dp with it,
        // so the stat line drops early, before the strip shrinks.
        val between = NotifLayout.forFontScale(1.14f)
        assertTrue(!between.cellStat && between.strip && between.tallStrip && between.stats == StatsFacts.FOUR && between.textLines == 2)
        assertTrue(!NotifLayout.forFontScale(1.05f).cellStat && NotifLayout.forFontScale(1.05f).tallStrip)

        // 1.15 to 1.3: the stat line and the screen time drop; cells are one line; strip and marks stay; still two columns.
        val mid = NotifLayout.forFontScale(1.15f)
        assertEquals(1, mid.textLines)
        assertTrue(mid.strip && !mid.cellStat && mid.twoColumns && !mid.shortTitle)
        assertEquals(6, mid.maxSlots)
        assertEquals(StatsFacts.THREE, mid.stats)
        assertEquals(mid, NotifLayout.forFontScale(1.29f))

        // 1.3 to 1.7: one full-width column (half-width names truncate), 30 dp cells, as many rows as 256 dp holds (3 to 6).
        val one = NotifLayout.forFontScale(1.3f)
        assertTrue(!one.twoColumns && !one.cellStat && one.strip && !one.shortTitle)
        assertEquals(3, one.maxSlots)
        assertEquals(StatsFacts.THREE, one.stats)
        assertEquals(one, NotifLayout.forFontScale(1.5f))
        // Between about 1.55 and 1.7 the strip and marks no longer fit 256dp, so they drop early; the freed height buys rows.
        val late = NotifLayout.forFontScale(1.69f)
        assertTrue(!late.strip && !late.twoColumns && !late.cellStat && !late.shortTitle)
        assertEquals(4, late.maxSlots)

        // 1.7 and up: no strip or marks, one column of up to three cells (2 + "+N more"), temperature and health only.
        val big = NotifLayout.forFontScale(1.7f)
        assertTrue(big.shortTitle && !big.strip && !big.cellStat && !big.twoColumns && big.collapsedCompact)
        assertEquals(3, big.maxSlots)
        assertEquals(StatsFacts.TWO, big.stats)
        assertEquals(96, full.blockMaxDp); assertEquals(136, big.blockMaxDp)
        assertTrue(!full.marksFromShort && mid.marksFromShort && one.marksFromShort && big.marksFromShort)
        assertEquals(big, NotifLayout.forFontScale(2.0f))
    }

    @Test fun columnsPerFontScale() {
        for (scale in listOf(0.85f, 1.0f, 1.14f, 1.15f, 1.29f)) assertTrue("scale $scale", NotifLayout.forFontScale(scale).twoColumns)
        for (scale in listOf(1.3f, 1.5f, 1.69f, 1.7f, 2.0f)) assertTrue("scale $scale", !NotifLayout.forFontScale(scale).twoColumns)
    }

    @Test fun minutesTextSaysMin() {
        assertEquals("45 min", NotificationText.minutesText(45))
        assertEquals("1 h 45 min", NotificationText.minutesText(105))
        assertEquals("2 h", NotificationText.minutesText(120))
        assertEquals("2 h 31 min", NotificationText.minutesText(151))
        assertEquals("2 d 3 h", NotificationText.minutesText(51 * 60))
    }

    @Test fun shortTitleDropsThePhoneName() {
        assertEquals("82%", NotificationText.shortTitle("Pixel 8", 82, false, 31f))
        assertEquals("9% · low", NotificationText.shortTitle("Pixel 8", 9, false, 31f, low = true))
        assertEquals("3% · hot", NotificationText.shortTitle("Pixel 8", 3, false, 44.8f))
        assertEquals("64% · charging", NotificationText.shortTitle("Pixel 8", 64, true, 33f))
    }

    @Test fun statsFactsTrimWithTextSize() {
        assertEquals(4, NotificationText.stats(31.4f, -412, 87f, 151 * min, false, StatsFacts.FOUR).size)
        assertEquals(3, NotificationText.stats(31.4f, -412, 87f, 151 * min, false, StatsFacts.THREE).size)
        assertEquals(listOf("31.4 °C", "health 87%"), NotificationText.stats(31.4f, -412, 87f, 151 * min, false, StatsFacts.TWO))
    }

    private val learning = Certainty.of(false, 3, null)
    private val known = Certainty.of(true, 0, 14)

    @Test fun certaintyDecision() {
        assertEquals(Certainty(true, "learning: 3 more days", ", still learning, 3 more days"), learning)
        assertEquals(Certainty(false, "\u00B114 m", ", usually within 14 minutes"), known)
        assertEquals("learning: 1 more day", Certainty.of(false, 1, null).marksSuffix)
        assertEquals("learning: 1 more day", Certainty.of(false, 0, null).marksSuffix)
        assertEquals(Certainty.NONE, Certainty.of(true, 0, null))
        // From a track record: needs MIN_DAYS distinct days, like the PredictionRow.
        assertEquals(learning, Certainty.of(null))
        assertEquals("learning: 1 more day", Certainty.of(TrackRecord(10, 2)).marksSuffix)
        assertEquals("\u00B110 m", Certainty.of(TrackRecord(10, 3)).marksSuffix)
        assertEquals("~", learning.prefix)
        assertEquals("", known.prefix)
    }

    @Test fun blockCarriesTildeAndDescriptionWhileLearning() {
        val l = NotificationText.block(82, false, false, 256, 30, null, null, now, clock, learning)
        assertEquals("~4h 16m", l.num)
        assertEquals("About 4 hours 16 minutes to 30%, still learning, 3 more days", l.description)
        val k = NotificationText.block(82, false, false, 256, 30, null, null, now, clock, known)
        assertEquals("4h 16m", k.num)
        assertEquals("4 hours 16 minutes to 30%, usually within 14 minutes", k.description)
        assertEquals("~t28", NotificationText.block(64, true, false, 28, 80, 80, null, now, clock, learning).num)
        assertEquals("80% at t28, usually within 14 minutes", NotificationText.block(64, true, false, 28, 80, 80, null, now, clock, known).description)
        assertEquals("~t71", NotificationText.block(64, true, false, null, null, null, now + 71 * min, now, clock, learning).num)
        // Without a prediction there is nothing to hedge.
        assertEquals("82%", NotificationText.block(82, false, false, null, null, null, null, now, clock, learning).num)
        assertEquals("~9 m", NotificationText.block(9, false, true, 9, 3, null, null, now, clock, learning).num)
    }

    @Test fun marksCarryLearningNoteOrAverageError() {
        val h = HistorySummary(now - 60 * min, true, now - 400 * min, null)
        assertEquals("30% at ~23:40 · learning: 3 more days", NotificationText.marks(false, h, null, "30% at 23:40", null, 200, null, now, clock, learning).second)
        assertEquals("30% at 23:40 · \u00B114 m", NotificationText.marks(false, h, null, "30% at 23:40", null, 200, null, now, clock, known).second)
        // Charging: the second time is dropped while learning, kept with a record.
        assertEquals("80% at ~t28 · learning: 3 more days", NotificationText.marks(true, h, null, null, 80, 28, now + 71 * min, now, clock, learning).second)
        assertEquals("80% at t28 · full t71 · \u00B114 m", NotificationText.marks(true, h, null, null, 80, 28, now + 71 * min, now, clock, known).second)
        // Nothing predicted: no note.
        assertEquals("", NotificationText.marks(false, h, null, null, null, null, null, now, clock, learning).second)
        // Near-zero target reads "off".
        assertEquals("off 19:33 · \u00B14 m", NotificationText.marks(false, h, null, "3% at 19:33", null, 9, null, now, clock, Certainty.of(true, 0, 4)).second)
        assertEquals("off ~19:33 · learning: 3 more days", NotificationText.marks(false, h, null, "3% at 19:33", null, 9, null, now, clock, learning).second)
    }

    @Test fun minimizedTitleIsLevelFirstAndShort() {
        fun t(level: Int, charging: Boolean, low: Boolean, minutes: Int?, target: Int?, alarm: Int?, c: Certainty = Certainty.NONE) =
            NotificationText.minimizedTitle(level, charging, low, minutes, target, alarm, null, now, clock, c)
        assertEquals("82% · 30% at t200", t(82, false, false, 200, 30, null))
        assertEquals("82% · 30% at ~t200", t(82, false, false, 200, 30, null, learning))
        assertEquals("64% charging · 80% at t28", t(64, true, false, 28, 80, 80))
        assertEquals("3% · 9 m left", t(3, false, true, 9, 1, null))
        assertEquals("3% · ~9 m left", t(3, false, true, 9, 1, null, learning))
        assertEquals("82%", t(82, false, false, null, null, null))
        assertEquals("64% charging", t(64, true, false, null, null, null))
        assertEquals("battery-sync", NotificationText.minimizedTitle(null, false, false, null, null, null, null, now, clock))
        // The real clock gives 5 characters; the title stays within the limit.
        val real = NotificationText.minimizedTitle(64, true, false, 28, 80, 80, null, now, { "19:52" }, learning)
        assertEquals("64% charging · 80% at ~19:52", real)
        assertTrue(real.length <= NotificationText.MINIMIZED_TITLE_MAX)
        // Too long to fit: only the level (and state) survives.
        assertEquals("97% charging", NotificationText.minimizedTitle(97, true, false, 28, 100, 100, null, now, { "19:52" }, learning))
        // Full on the charger: the words say so, with no time to reach it.
        assertEquals("100% full · on charger", NotificationText.minimizedTitle(100, true, false, 28, 100, 100, null, now, { "19:52" }, learning))
    }

    @Test fun collapsedTextCountsConnectedDevicesInsteadOfNamingTheFirst() {
        val away = row("Away", 40, "3h ago", stale = true, family = DisplayRules.Family.STALE)
        assertEquals("No other devices yet", NotificationText.connectedText(emptyList()))
        assertEquals("1 device", NotificationText.connectedText(listOf(row("Pixel Watch 2", 70))))
        assertEquals("2 devices", NotificationText.connectedText(listOf(row("Pixel Watch 2", 70), row("Pixel Buds Pro 2", 100))))
        assertEquals("7 devices", NotificationText.connectedText((1..7).map { row("d$it", 50) }))
        // Devices that left are not connected; with none left the line says so.
        assertEquals("1 device", NotificationText.connectedText(listOf(row("Pixel Watch 2", 70), away)))
        assertEquals("No devices connected", NotificationText.connectedText(listOf(away)))
        // Earbuds shown as left, right and case rows count once.
        val buds = listOf("left", "right", "case").map { NotifRow("buds", "Buds $it", DeviceKind.EARBUDS, 80, "", false, false, DisplayRules.Family.ACCESSORY) }
        assertEquals("2 devices", NotificationText.connectedText(buds + row("Pixel Watch 2", 70)))
        assertEquals(2, NotificationText.connectedCount(buds + row("Pixel Watch 2", 70)))
        // No device name leaks into the collapsed line.
        assertTrue(!NotificationText.connectedText(listOf(row("Pixel Watch 2", 70))).contains("Pixel"))
    }

    @Test fun theLockScreenCountIsANumberOnly() {
        val away = row("Away", 40, "3h ago", stale = true, family = DisplayRules.Family.STALE)
        assertNull(NotificationText.deviceCountText(emptyList()))
        assertNull(NotificationText.deviceCountText(listOf(away)))
        assertEquals("+1 device", NotificationText.deviceCountText(listOf(row("Orbit Watch 5", 70), away)))
        assertEquals("+3 devices", NotificationText.deviceCountText(listOf(row("Orbit Watch 5", 70), row("Studio Desk Mac", 61), row("Clacky Keys K2", 69))))
        // The charging line built with the count carries no name.
        val (title, text) = NotificationText.chargingLive(37, 462, "+3 devices", null, null, null, true, now, { "17:35" })
        assertEquals("Charging · 37%", title)
        assertEquals("+462 mA · +3 devices", text)
    }

    @Test fun headerSubTextIsTheConnectedCountNeverADeviceName() {
        val low = row("Wireless controller", 12, family = DisplayRules.Family.LOW)
        val lower = row("Stylus", 5, family = DisplayRules.Family.LOW)
        val ok = row("Pixel Watch 2", 100)
        assertEquals("3 devices", NotificationText.minimizedSubText(listOf(ok, low, lower)))
        assertEquals("4 devices", NotificationText.minimizedSubText((1..4).map { row("d$it", 50) }))
        assertEquals("1 device", NotificationText.minimizedSubText(listOf(ok)))
        assertEquals("no other devices", NotificationText.minimizedSubText(emptyList()))
        val away1 = row("A", 40, "3h ago", stale = true, family = DisplayRules.Family.STALE)
        val away2 = row("B", 40, "1h ago", stale = true, family = DisplayRules.Family.STALE)
        // Away devices are not connected: they are not counted.
        assertEquals("1 device", NotificationText.minimizedSubText(listOf(ok, away1, away2)))
        assertEquals("no devices connected", NotificationText.minimizedSubText(listOf(away1, away2)))
        // A low accessory no longer puts its name in the header.
        assertEquals("1 device", NotificationText.minimizedSubText(listOf(away1, low)))
    }

    @Test fun shortCriticalTextOnlyWhileCharging() {
        assertNull(NotificationText.shortCriticalText(false, 28, 80, null, now, clock))
        assertEquals("t28", NotificationText.shortCriticalText(true, 28, 80, now + 71 * min, now, clock))
        assertEquals("t71", NotificationText.shortCriticalText(true, null, null, now + 71 * min, now, clock))
        assertNull(NotificationText.shortCriticalText(true, null, null, null, now, clock))
    }

    @Test fun markStepsHaveShortFormsAndOneTime() {
        val h = HistorySummary(now - 60 * min, true, now - 400 * min, null)
        val c = NotificationText.markSteps(true, h, 1612, null, 80, 28, now + 71 * min, now, clock, known)
        assertEquals("plugged t-60 · +1,612 mA", c.fullStart)
        assertEquals("since t-60", c.shortStart)
        assertEquals("80% at t28 · full t71 · \u00B114 m", c.fullEnd)
        assertEquals("80% at t28 · \u00B114 m", c.shortEnd)
        val d = NotificationText.markSteps(false, h, null, "30% at 23:40", null, 200, null, now, clock, known)
        assertEquals("30% at 23:40 · \u00B114 m", d.fullEnd)
        assertEquals(d.fullEnd, d.shortEnd)
        val none = NotificationText.markSteps(false, HistorySummary(null, false, null, null), null, null, null, null, null, now, clock)
        assertEquals("", none.fullStart + none.shortStart + none.fullEnd + none.shortEnd)
        val old = HistorySummary(now - 1500 * min, false, now - 1500 * min, null)
        assertEquals("24 h+ ago", NotificationText.markSteps(false, old, null, null, null, null, null, now, clock).shortStart)
    }

    @Test fun clockLabelAddsTheWeekdayAtADayOrMore() {
        val day: (Long) -> String = { "Sun" }
        val c: (Long) -> String = { "13:08" }
        assertEquals("13:08", NotificationText.clockLabel(now + 23 * 60 * min, now, c, day))
        assertEquals("Sun 13:08", NotificationText.clockLabel(now + 24 * 60 * min, now, c, day))
    }

    private fun live(alarm: Int?, alarmAt: String?, fullInMin: Int?, approx: Boolean = true, ma: Int? = 450, devices: String? = "Pixel Watch 2 34%") =
        NotificationText.chargingLive(77, ma, devices, alarm, alarmAt, fullInMin?.let { now + it * min }, approx, now, clock)

    @Test fun chargingLiveWithAlarmKeepsTheAlarmTitleAndStartsTheBodyWithFull() {
        val (title, body) = live(80, "16:40", 125)
        assertEquals("Charging to 80% \u00B7 16:40", title)
        assertEquals("Full ~t125 \u00B7 77% \u00B7 +450 mA \u00B7 Pixel Watch 2 34%", body)
    }

    @Test fun chargingLiveWithoutAlarmPutsFullInTheTitle() {
        val (title, body) = live(null, null, 125)
        assertEquals("Charging \u00B7 full ~t125", title)
        assertEquals("77% \u00B7 +450 mA \u00B7 Pixel Watch 2 34%", body)
    }

    @Test fun chargingLiveUnderAnHourSaysInMinutes() {
        assertEquals("Charging \u00B7 full in ~40 min", live(null, null, 40).first)
        assertEquals("Full in ~40 min \u00B7 77% \u00B7 +450 mA \u00B7 Pixel Watch 2 34%", live(80, "16:40", 40).second)
        assertEquals("Full ~t60 \u00B7 77%", live(80, "16:40", 60, ma = null, devices = null).second)
        assertEquals("Charging \u00B7 full in ~1 min", live(null, null, 0).first)
    }

    @Test fun chargingLiveDropsTheTildeOnceTheModelHasThreeFullCharges() {
        assertEquals("Charging \u00B7 full t125", live(null, null, 125, approx = false).first)
        assertEquals("Full in 40 min \u00B7 77% \u00B7 +450 mA \u00B7 Pixel Watch 2 34%", live(80, "16:40", 40, approx = false).second)
    }

    @Test fun chargingLiveWithoutAnEstimateShowsNoFullTime() {
        // First minutes after plugging in, holding and 100% all reach here with no full time.
        assertEquals("Charging to 80% \u00B7 16:40", live(80, "16:40", null).first)
        assertEquals("77% \u00B7 +450 mA \u00B7 Pixel Watch 2 34%", live(80, "16:40", null).second)
        val (title, body) = live(null, null, null)
        assertEquals("Charging \u00B7 77%", title)
        assertEquals("+450 mA \u00B7 Pixel Watch 2 34%", body)
    }

    @Test fun chipKeepsTheAlarmTimeElseFull() {
        assertEquals("t28", NotificationText.shortCriticalText(true, 28, 80, now + 71 * min, now, clock))
        assertEquals("t71", NotificationText.shortCriticalText(true, null, null, now + 71 * min, now, clock))
        assertEquals("40 min", NotificationText.shortCriticalText(true, null, null, now + 40 * min, now, clock))
    }

    @Test fun chargingSubTextLeadsWithFull() {
        val rows = listOf(row("Pixel Buds Pro 2", 58))
        assertEquals("Full ~t125 \u00B7 1 device", NotificationText.chargingSubText(rows, now + 125 * min, true, now, clock))
        assertEquals("1 device", NotificationText.chargingSubText(rows, null, true, now, clock))
        assertEquals("Full ~t125", NotificationText.chargingSubText(emptyList(), now + 125 * min, true, now, clock))
    }

    @Test fun blockUnderAnHourCountsDown() {
        val b = NotificationText.block(90, true, false, null, null, null, now + 40 * min, now, clock, Certainty.NONE, fullApprox = true)
        assertEquals("~40 m", b.num)
        assertEquals("full in", b.label)
        val late = NotificationText.block(64, true, false, null, null, null, now + 71 * min, now, clock, Certainty.NONE, fullApprox = false)
        assertEquals("t71", late.num)
    }

    @Test fun minimizedTitleStatesFullWithTheSameRule() {
        assertEquals("64% charging \u00B7 full ~t71", NotificationText.minimizedTitle(64, true, false, null, null, null, now + 71 * min, now, clock, Certainty.NONE, true))
        assertEquals("64% charging \u00B7 full t71", NotificationText.minimizedTitle(64, true, false, null, null, null, now + 71 * min, now, clock, Certainty.NONE, false))
        assertEquals("90% charging \u00B7 full in 9 min", NotificationText.minimizedTitle(90, true, false, null, null, null, now + 9 * min, now, clock, Certainty.NONE, false))
    }
}
