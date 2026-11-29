package com.rehansyed.batterysync.debug

import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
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
}
