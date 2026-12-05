package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Test

/** Colour is the connection level relative to the screen: self (blue), direct (purple), relayed (teal); critical and stale override. */
class ConnectionLevelTest {
    private val now = 10_000_000_000L

    private fun state(
        id: String, kind: DeviceKind = DeviceKind.OTHER, level: Int = 60, fromMac: Boolean = false,
        levelSource: String? = null, connected: Boolean = true, ageMs: Long = 0,
    ) = BatteryState(
        deviceId = id, name = "Device", kind = kind, level = level, chargeState = ChargeState.DISCHARGING, connected = connected, timestampMs = now - ageMs,
        fromMac = fromMac, valueSources = levelSource?.let { mapOf("level" to it) },
    )

    @Test fun phoneScreen() {
        assertEquals(ConnectionLevel.SELF, ConnectionLevel.of(state("phone", DeviceKind.PHONE)))
        assertEquals(ConnectionLevel.DIRECT, ConnectionLevel.of(state("AA:BB", DeviceKind.EARBUDS)))
        assertEquals(ConnectionLevel.DIRECT, ConnectionLevel.of(state("watch", DeviceKind.WATCH)))
        assertEquals(ConnectionLevel.DIRECT, ConnectionLevel.of(state("02:00:5E:00:53:01", DeviceKind.HEADPHONES)))
    }

    @Test fun phoneScreenRelayedThroughAnotherDevice() {
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("watchbt:02:00:5E:00:53:02", DeviceKind.EARBUDS)))
        // A device a Mac relays, and a peer Mac it reports (no `mac:` id of its own on this phone): relayed.
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("macdev:Other Mac|LAPTOP", DeviceKind.LAPTOP, fromMac = true)))
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("macdev:Keyboard|KEYBOARD", DeviceKind.KEYBOARD, fromMac = true)))
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("AA:BB", DeviceKind.MOUSE, levelSource = MacMerge.SRC_MAC)))
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("ha:sensor.x", DeviceKind.OTHER)))
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("AA:BB", DeviceKind.OTHER, levelSource = MacMerge.SRC_HOME_ASSISTANT)))
    }

    @Test fun phoneScreenTheMacItselfIsDirectButWhatItRelaysIsNot() {
        assertEquals(ConnectionLevel.DIRECT, ConnectionLevel.of(state("mac:abc", DeviceKind.LAPTOP)))
        assertEquals(ConnectionLevel.DIRECT, ConnectionLevel.of(state("mac:def", DeviceKind.OTHER)))
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("02:00:5E:00:53:09", DeviceKind.MOUSE, fromMac = true)))
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("macdev:Keyboard|KEYBOARD", DeviceKind.KEYBOARD)))
    }

    @Test fun watchScreen() {
        assertEquals(ConnectionLevel.SELF, ConnectionLevel.of(state("watch", DeviceKind.WATCH), Viewer.WATCH))
        assertEquals(ConnectionLevel.DIRECT, ConnectionLevel.of(state("watchbt:02:00:5E:00:53:02", DeviceKind.EARBUDS), Viewer.WATCH))
        assertEquals(ConnectionLevel.DIRECT, ConnectionLevel.of(state("phone", DeviceKind.PHONE), Viewer.WATCH))
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("AA:BB", DeviceKind.EARBUDS), Viewer.WATCH))
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("mac:abc", DeviceKind.LAPTOP), Viewer.WATCH))
        assertEquals(ConnectionLevel.RELAYED, ConnectionLevel.of(state("macdev:Keyboard|KEYBOARD", DeviceKind.KEYBOARD, fromMac = true), Viewer.WATCH))
    }

    @Test fun criticalIsRedAtAnyLevelAndNotConnectedIsGrey() {
        for (id in listOf("phone" to DeviceKind.PHONE, "AA:BB" to DeviceKind.EARBUDS, "mac:abc" to DeviceKind.LAPTOP, "watchbt:AA" to DeviceKind.MOUSE)) {
            assertEquals(id.first, DisplayRules.Family.LOW, DisplayRules.family(state(id.first, id.second, level = 8), now))
            assertEquals(id.first, DisplayRules.Family.STALE, DisplayRules.family(state(id.first, id.second, level = 8, connected = false), now))
        }
    }

    @Test fun familyFollowsTheLevelAboveTheLowThreshold() {
        assertEquals(DisplayRules.Family.SELF, DisplayRules.family(state("phone", DeviceKind.PHONE), now))
        assertEquals(DisplayRules.Family.DIRECT, DisplayRules.family(state("AA:BB", DeviceKind.EARBUDS), now))
        assertEquals(DisplayRules.Family.DIRECT, DisplayRules.family(state("mac:abc", DeviceKind.LAPTOP), now))
        assertEquals(DisplayRules.Family.RELAYED, DisplayRules.family(state("macdev:K|KEYBOARD", DeviceKind.KEYBOARD, fromMac = true), now))
        assertEquals(DisplayRules.Family.DIRECT, DisplayRules.family(state("phone", DeviceKind.PHONE), now, viewer = Viewer.WATCH))
    }
}
