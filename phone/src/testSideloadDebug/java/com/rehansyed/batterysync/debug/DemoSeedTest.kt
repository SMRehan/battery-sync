package com.rehansyed.batterysync.debug

import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.MacMerge
import com.rehansyed.batterysync.shared.SourceGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoSeedTest {
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L

    private fun plan(scenario: DemoSeed.Scenario = DemoSeed.Scenario.NOTIFICATION, count: Int = 6, charging: Boolean = false, level: Int? = null) =
        DemoSeed.plan(scenario, count, charging, level, now, 15, "0.1.7")

    @Test fun countPicksAPrefixOfThePriorityList() {
        for (n in listOf(1, 3, 6)) {
            assertEquals(DemoSeed.DEVICE_IDS.take(n), plan(count = n).devices.map { it.state.deviceId })
        }
        assertEquals(6, plan(count = 99).devices.size)
        assertEquals(1, plan(count = 0).devices.size)
    }

    @Test fun namesModelsAndKinds() {
        val d = plan().devices.associateBy { it.state.deviceId }
        assertEquals(listOf("SMR's Watch", "SMR's Pixel Buds Pro 2", "Wireless controller", "MacBook Pro", "Doorbell", "Old speaker"), plan().devices.map { it.state.name })
        assertEquals("Google Pixel Watch 2", d.getValue(DemoSeed.WATCH_ID).state.model)
        assertEquals("Pixel Buds Pro 2", d.getValue(DemoSeed.BUDS_ID).state.model)
        assertEquals(DeviceKind.WATCH, d.getValue(DemoSeed.WATCH_ID).state.kind)
        assertEquals(DeviceKind.EARBUDS, d.getValue(DemoSeed.BUDS_ID).state.kind)
        assertEquals(DeviceKind.CONTROLLER, d.getValue(DemoSeed.CONTROLLER_ID).state.kind)
        assertEquals(DeviceKind.LAPTOP, d.getValue(DemoSeed.MAC_ID).state.kind)
        assertEquals(DeviceKind.SPEAKER, d.getValue(DemoSeed.SPEAKER_ID).state.kind)
    }

    @Test fun sourcesAndIdsFollowTheRealWriters() {
        val d = plan().devices.associateBy { it.state.deviceId }
        assertEquals(Source.WATCH, d.getValue(DemoSeed.WATCH_ID).source)
        assertEquals(Source.BLUETOOTH, d.getValue(DemoSeed.BUDS_ID).source)
        assertEquals(Source.MAC, d.getValue(DemoSeed.MAC_ID).source)
        assertEquals(Source.HOME_ASSISTANT, d.getValue(DemoSeed.DOORBELL_ID).source)
        assertTrue(d.getValue(DemoSeed.MAC_ID).state.fromMac)
        assertTrue(DemoSeed.MAC_ID.startsWith("mac:"))
        assertTrue(DemoSeed.DOORBELL_ID.startsWith("ha:"))
        assertEquals(DemoSeed.DEVICE_IDS.size, DemoSeed.DEVICE_IDS.toSet().size)
    }

    @Test fun notificationScenarioValues() {
        val d = plan().devices.associateBy { it.state.deviceId }
        val watch = d.getValue(DemoSeed.WATCH_ID).state
        assertEquals(72, watch.level)
        assertEquals(ChargeState.CHARGING, watch.chargeState)
        val buds = d.getValue(DemoSeed.BUDS_ID).state
        assertEquals(64, buds.leftLevel)
        assertEquals(41, buds.caseLevel)
        assertNull(buds.rightLevel)
        assertNull(buds.rightCharging)
        assertEquals(62, buds.lastRightLevel)
        assertEquals(now - 2 * hour, buds.rightSeenMs)
        assertTrue(buds.connected)
        assertEquals(64, buds.level)
        val controller = d.getValue(DemoSeed.CONTROLLER_ID).state
        assertEquals(12, controller.level)
        assertEquals(ChargeState.DISCHARGING, controller.chargeState)
        assertEquals(80, d.getValue(DemoSeed.MAC_ID).state.level)
        assertEquals(45, d.getValue(DemoSeed.DOORBELL_ID).state.level)
    }

    @Test fun staleAges() {
        val d = plan().devices.associateBy { it.state.deviceId }
        // The Home Assistant reading is two hours old, and still "connected" the way Home Assistant states are.
        assertEquals(now - 2 * hour, d.getValue(DemoSeed.DOORBELL_ID).state.timestampMs)
        assertTrue(d.getValue(DemoSeed.DOORBELL_ID).state.connected)
        // The old speaker was last seen yesterday and is not connected.
        val speaker = d.getValue(DemoSeed.SPEAKER_ID).state
        assertFalse(speaker.connected)
        assertEquals(now - 26 * hour, speaker.timestampMs)
        assertTrue(speaker.timestampMs < now - 24 * hour)
        assertTrue(d.getValue(DemoSeed.SPEAKER_ID).history.all { it.timestampMs <= speaker.timestampMs })
    }

    @Test fun fullScenarioSeedsTheWatchAndBudsFull() {
        val p = plan(DemoSeed.Scenario.FULL, count = 1)
        assertEquals(listOf(DemoSeed.WATCH_ID, DemoSeed.BUDS_ID), p.devices.map { it.state.deviceId })
        val watch = p.devices[0].state
        assertEquals(100, watch.level)
        assertEquals(ChargeState.FULL, watch.chargeState)
        val buds = p.devices[1].state
        assertEquals(100, buds.leftLevel)
        assertEquals(true, buds.leftCharging)
        assertNull(buds.rightLevel)
        assertEquals(DemoSeed.DEVICE_IDS, plan(DemoSeed.Scenario.FULL, count = 6).devices.map { it.state.deviceId })
        assertEquals(100, p.devices[0].history.last().level)
        assertEquals(100, p.devices[1].history.last().leftLevel)
    }

    @Test fun everyHistoryRowIsTaggedAndEndsAtTheState() {
        val p = plan()
        assertTrue(p.phoneHistory.all { it.source == DemoSeed.SOURCE_DEMO && it.deviceId == DemoSeed.PHONE_ID })
        for (d in p.devices) {
            assertTrue(d.state.deviceId, d.history.isNotEmpty())
            assertTrue(d.history.all { it.source == DemoSeed.SOURCE_DEMO && it.deviceId == d.state.deviceId })
            assertEquals(d.state.deviceId, d.state.timestampMs, d.history.last().timestampMs)
            assertEquals(d.state.deviceId, d.state.level, d.history.last().level.takeIf { d.state.kind != DeviceKind.EARBUDS } ?: d.state.level)
            assertEquals(d.history.sortedBy { it.timestampMs }, d.history)
        }
    }

    @Test fun phoneHistoryDrainsWithOneChargeAndEndsAtTheLevel() {
        val rows = plan(level = 38).phoneHistory
        assertEquals(now, rows.last().timestampMs)
        assertEquals(38, rows.last().level)
        assertEquals(ChargeState.DISCHARGING.name, rows.last().chargeState)
        assertTrue(rows.first().timestampMs <= now - 6 * hour + 5 * 60_000L)
        assertTrue(rows.all { it.level in 0..100 })
        assertEquals(rows.sortedBy { it.timestampMs }, rows)
        // One charge: the charging rows are one contiguous run and the level rises through it.
        val charging = rows.map { it.chargeState != ChargeState.DISCHARGING.name }
        val starts = charging.zipWithNext().count { (a, b) -> !a && b }
        assertEquals(1, starts)
        val run = rows.filter { it.chargeState != ChargeState.DISCHARGING.name }.map { it.level }
        assertEquals(run.sorted(), run)
        assertTrue(run.last() > run.first())
        // Draining stretches never rise.
        val drain = rows.filter { it.chargeState == ChargeState.DISCHARGING.name && it.timestampMs > now - 150 * 60_000L }.map { it.level }
        assertEquals(drain.sortedDescending(), drain)
    }

    @Test fun chargingPhoneEndsOnTheCharger() {
        val rows = plan(charging = true, level = 71).phoneHistory
        assertEquals(71, rows.last().level)
        assertEquals(ChargeState.CHARGING.name, rows.last().chargeState)
        val full = plan(charging = true, level = 100).phoneHistory
        assertEquals(ChargeState.FULL.name, full.last().chargeState)
    }

    @Test fun buddsHistoryCarriesPartLevelsAndTheLostRightBud() {
        val rows = plan().devices.first { it.state.deviceId == DemoSeed.BUDS_ID }.history
        assertTrue(rows.all { it.leftLevel != null && it.caseLevel != null })
        val before = rows.filter { it.timestampMs <= now - 2 * hour }
        val after = rows.filter { it.timestampMs > now - 2 * hour }
        assertTrue(before.all { it.rightLevel != null })
        assertTrue(after.all { it.rightLevel == null && it.rightCharging == null })
        assertEquals(64, rows.last().leftLevel)
        assertEquals(41, rows.last().caseLevel)
    }

    @Test fun scenarioParsing() {
        assertEquals(DemoSeed.Scenario.NOTIFICATION, DemoSeed.Scenario.parse(null))
        assertEquals(DemoSeed.Scenario.NOTIFICATION, DemoSeed.Scenario.parse("Notification"))
        assertEquals(DemoSeed.Scenario.FULL, DemoSeed.Scenario.parse("full"))
        assertEquals(DemoSeed.Scenario.CLEAR, DemoSeed.Scenario.parse(" CLEAR "))
        assertNull(DemoSeed.Scenario.parse("nope"))
    }

    @Test fun clearCoversEverySeededIdAndThePhone() {
        assertTrue(DemoSeed.CLEAR_IDS.containsAll(DemoSeed.DEVICE_IDS))
        assertTrue(DemoSeed.PHONE_ID in DemoSeed.CLEAR_IDS)
    }

    // ---- sources scenario --------------------------------------------------------------------------------------------

    private fun sources(count: Int = 10) = plan(DemoSeed.Scenario.SOURCES, count)
    private fun sourceStates(count: Int = 10) = sources(count).devices.associateBy { it.state.deviceId }

    @Test fun sourcesParsingAndCount() {
        assertEquals(DemoSeed.Scenario.SOURCES, DemoSeed.Scenario.parse("Sources"))
        assertEquals(DemoSeed.SOURCES_IDS, sources().devices.map { it.state.deviceId })
        assertEquals(10, sources(count = 99).devices.size)
        assertEquals(DemoSeed.SOURCES_IDS.take(4), sources(count = 4).devices.map { it.state.deviceId })
        assertEquals(DemoSeed.SOURCES_IDS.size, DemoSeed.SOURCES_IDS.toSet().size)
    }

    @Test fun sourcesWatchIsJustFullWithARealCurrent() {
        val p = sources()
        val watch = p.devices[0].state
        assertEquals(100, watch.level)
        assertEquals(ChargeState.FULL, watch.chargeState)
        assertEquals(410, watch.currentMa)
        assertEquals("Google Pixel Watch 2", watch.model)
        assertEquals(mapOf(DemoSeed.WATCH_ID to now - 10 * 60_000L), p.fullSince)
        // The full time follows the watch's history: it reached 100 % ten minutes ago and stayed.
        val atFull = p.devices[0].history.first { it.level == 100 }
        assertEquals(now - 10 * 60_000L, atFull.timestampMs)
        assertTrue(sources(count = 2).fullSince.isNotEmpty())
    }

    @Test fun sourcesBudsCaseFromAMacAndBothMacsAlsoSeeThem() {
        val buds = sourceStates().getValue(DemoSeed.BUDS_ID).state
        assertEquals(64, buds.leftLevel)
        assertEquals(41, buds.caseLevel)
        assertNull(buds.rightLevel)
        assertEquals(-4.0, buds.drainPctPerHour!!, 0.0)
        assertTrue(buds.rateEstimated)
        assertEquals(mapOf(DemoSeed.MAC_SHORT_ID to "MacBook Pro", DemoSeed.MINI_SHORT_ID to "Mac mini"), buds.alsoMacs)
        assertEquals(MacMerge.macSource(DemoSeed.MINI_SHORT_ID), buds.valueSources!!["case"])
        assertEquals(MacMerge.SRC_PHONE, buds.valueSources!!["level"])
    }

    @Test fun sourcesControllerIsLowAndDrainingAboveItsBaseline() {
        val c = sourceStates().getValue(DemoSeed.CONTROLLER_ID)
        assertEquals(12, c.state.level)
        assertEquals(-9.0, c.state.drainPctPerHour!!, 0.0)
        // The seeded 7-hour history gives a baseline well under the fast threshold.
        val pts = c.history.map { com.rehansyed.batterysync.shared.ReadingPoint(it.timestampMs, it.level, false, null) }
        val baseline = com.rehansyed.batterysync.shared.DevicePriority.baselinePctPerHour(pts, now)!!
        assertTrue(baseline in 3.0..5.0)
        assertTrue(9.0 > com.rehansyed.batterysync.shared.DevicePriority.fastThreshold(baseline))
    }

    @Test fun sourcesMacCarriesTheMacFields() {
        val mac = sourceStates().getValue(DemoSeed.MAC_ID).state
        assertEquals("MacBook Pro", mac.name)
        assertEquals(DeviceKind.LAPTOP, mac.kind)
        assertTrue(mac.fromMac)
        assertEquals(76, mac.level)
        assertEquals(ChargeState.DISCHARGING, mac.chargeState)
        assertEquals(370, mac.minutesToTarget)
        assertEquals(8.4f, mac.systemPowerW!!, 0.0f)
        assertEquals(312, mac.cycleCount)
        assertEquals(91f, mac.healthPct!!, 0.0f)
        assertEquals(DemoSeed.MAC_SHORT_ID, mac.viaMacId)
        assertEquals(MacMerge.macDeviceId(DemoSeed.MAC_SHORT_ID), DemoSeed.MAC_ID)
        assertEquals(Source.MAC, sourceStates().getValue(DemoSeed.MAC_ID).source)
    }

    @Test fun sourcesKeyboardAndMiceHaveTheirOwnKinds() {
        val d = sourceStates()
        assertEquals(DeviceKind.MOUSE, d.getValue(DemoSeed.MOUSE_ID).state.kind)
        assertEquals(DeviceKind.KEYBOARD, d.getValue(DemoSeed.KEYBOARD_ID).state.kind)
        assertEquals(DeviceKind.MOUSE, d.getValue(DemoSeed.TRACKPAD_ID).state.kind)
    }

    @Test fun sourcesMacOnlyDevicesAreNestedUnderTheirMac() {
        val d = sourceStates()
        for ((id, name, level) in listOf(Triple(DemoSeed.MOUSE_ID, "Travel mouse", 58), Triple(DemoSeed.KEYBOARD_ID, "Desk keyboard", 91))) {
            val s = d.getValue(id).state
            assertEquals(name, s.name); assertEquals(level, s.level)
            assertTrue(s.fromMac)
            assertEquals(DemoSeed.MAC_SHORT_ID, s.viaMacId); assertEquals("MacBook Pro", s.viaMacName); assertNull(s.viaMacDesktop)
        }
        for ((id, name, level) in listOf(Triple(DemoSeed.DISPLAY_SPEAKER_ID, "Studio Display speaker", 70), Triple(DemoSeed.TRACKPAD_ID, "Desk trackpad", 45))) {
            val s = d.getValue(id).state
            assertEquals(name, s.name); assertEquals(level, s.level)
            assertTrue(s.fromMac)
            assertEquals(DemoSeed.MINI_SHORT_ID, s.viaMacId); assertEquals("Mac mini", s.viaMacName); assertEquals(true, s.viaMacDesktop)
        }
        // The Mac mini has no battery: no `mac:` row of its own.
        assertTrue(d.keys.none { it == MacMerge.macDeviceId(DemoSeed.MINI_SHORT_ID) })
    }

    @Test fun sourcesHomeAssistantDevicesAndSyncTime() {
        val p = sources()
        val d = p.devices.associateBy { it.state.deviceId }
        assertEquals(45, d.getValue(DemoSeed.DOORBELL_ID).state.level)
        assertEquals(now - 2 * hour, d.getValue(DemoSeed.DOORBELL_ID).state.timestampMs)
        assertEquals(88, d.getValue(DemoSeed.GARAGE_ID).state.level)
        assertEquals(Source.HOME_ASSISTANT, d.getValue(DemoSeed.GARAGE_ID).source)
        val ha = p.ha!!
        assertEquals(now - 4 * 60_000L, ha.lastOkMs)
        assertEquals(listOf("sensor.demo_doorbell_battery", "sensor.demo_garage_battery"), ha.selections.map { it.entityId })
        assertNull(sources(count = 3).ha)
    }

    @Test fun sourcesGroupIntoThePhoneTwoMacsAndHomeAssistant() {
        val p = sources()
        val groups = SourceGroups.group(p.devices.map { it.state }, now, ha = SourceGroups.HaHead(true, p.ha!!.lastOkMs))
        assertEquals(listOf("This phone", "MacBook Pro", "Mac mini", "Home Assistant"), groups.map { it.title })
        val book = groups[1]
        assertEquals(listOf(SourceGroups.RowRole.MAC, SourceGroups.RowRole.NESTED, SourceGroups.RowRole.NESTED), book.rows.map { it.role })
        assertEquals(listOf("Travel mouse", "Desk keyboard"), book.rows.drop(1).map { it.state!!.name })
        assertTrue(book.rows.drop(1).all { it.sourceLine == "via MacBook Pro" })
        val mini = groups[2]
        assertEquals(SourceGroups.RowRole.MAC_NO_BATTERY, mini.rows.first().role)
        assertEquals(listOf("Studio Display speaker", "Desk trackpad"), mini.rows.drop(1).map { it.state!!.name })
        val buds = groups[0].rows.first { it.id == DemoSeed.BUDS_ID }
        assertEquals("also seen by MacBook Pro and Mac mini", buds.note)
        assertEquals("synced 4 min ago", groups[3].detail)
    }

    @Test fun sourcesPlanKeepsEveryRowTaggedAndClearable() {
        val p = sources()
        assertTrue(p.devices.all { it.history.isNotEmpty() && it.history.all { r -> r.source == DemoSeed.SOURCE_DEMO } })
        assertTrue(DemoSeed.CLEAR_IDS.containsAll(DemoSeed.SOURCES_IDS))
        assertTrue(DemoSeed.CLEAR_IDS.containsAll(p.fullSince.keys))
        // 6 hours of history each (the controller 7, for its baseline).
        assertTrue(p.devices.all { d -> d.history.last().timestampMs - d.history.first().timestampMs >= 6 * hour })
    }

    @Test fun haScenarioHasLinkedSensorsAndOneStandaloneDevice() {
        val p = plan(DemoSeed.Scenario.HA)
        val ha = p.ha!!
        assertEquals(listOf(DemoSeed.PHONE_ID, DemoSeed.WATCH_ID, null), ha.selections.map { it.linkedDeviceId })
        // No row of its own for a linked sensor: only the watch and the standalone doorbell are seeded.
        assertEquals(listOf(DemoSeed.WATCH_ID, DemoSeed.DOORBELL_ID), p.devices.map { it.state.deviceId })
        val watch = p.devices.first().state
        assertEquals("ha", watch.valueSources?.get("level"))
        assertTrue(watch.haCheckedAtMs!! > now - hour)
        val bell = p.devices.last().state
        assertTrue(bell.haCheckedAtMs!! > bell.timestampMs + 60 * 60_000L)
        // The phone's own history has a hole that Home Assistant's rows fill.
        val own = p.phoneHistory.filter { it.source != Source.HOME_ASSISTANT.name }
        val filled = p.phoneHistory.filter { it.source == Source.HOME_ASSISTANT.name }
        assertTrue(filled.isNotEmpty())
        assertTrue(own.none { it.timestampMs in (now - 4 * hour)..(now - 2 * hour) })
    }

    @Test fun theLinksScenarioSeedsTwoPairsTheAppSuggestsToLinkAndNothingLinked() {
        val p = plan(DemoSeed.Scenario.LINKS)
        val states = p.devices.map { it.state }
        assertEquals(DemoSeed.Scenario.LINKS, DemoSeed.Scenario.parse("links"))
        assertTrue(DemoSeed.LINKS_IDS.all { it in DemoSeed.CLEAR_IDS })
        val old = states.first { it.deviceId == DemoSeed.MX_OLD_ID }
        assertFalse(old.connected); assertEquals(DemoSeed.MINI_SHORT_ID, old.viaMacId)
        assertTrue(states.first { it.deviceId == DemoSeed.MX_LIVE_ID }.connected)
        val found = com.rehansyed.batterysync.shared.DeviceLinks.suggestions(states).map { setOf(it.a, it.b) }.toSet()
        assertEquals(setOf(setOf(DemoSeed.MX_OLD_ID, DemoSeed.MX_LIVE_ID), setOf(DemoSeed.KB_ADDR_ID, DemoSeed.KB_NOADDR_ID)), found)
    }
}
