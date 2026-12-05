package com.rehansyed.batterysync.shared

/** The screen a reading is drawn on. A device's colour depends on how its reading reaches that screen (DESIGN.md "Battery families"). */
enum class Viewer { PHONE, WATCH }

/**
 * How a reading reaches the screen it is drawn on: [SELF] the device itself (blue), [DIRECT] over this device's own Bluetooth
 * (purple), [RELAYED] through another device (teal). Critical (red) and not connected (grey) override the level.
 *
 * The Mac app applies the same rule in Swift (the Mac is [SELF]; its own Bluetooth mouse or keyboard is [DIRECT]; the phone, the
 * devices it reports and other Macs are [RELAYED]).
 */
enum class ConnectionLevel {
    SELF, DIRECT, RELAYED;

    companion object {
        /** The level of [state] on [viewer]'s screen, decided from the state's source alone (see [ConnectionSource.of]). */
        fun of(state: BatteryState, viewer: Viewer = Viewer.PHONE): ConnectionLevel = when (viewer) {
            // Phone: itself; the watch and any device the phone reads over its own Bluetooth are direct; devices a Mac or Home
            // Assistant supplies, other Macs, and devices the watch reports are relayed.
            Viewer.PHONE -> when (ConnectionSource.of(state)) {
                ConnectionSource.PhoneItself -> SELF
                ConnectionSource.DirectBluetooth -> DIRECT
                ConnectionSource.WatchApp -> if (state.deviceId.startsWith(WATCH_BT_PREFIX)) RELAYED else DIRECT
                is ConnectionSource.ViaMac, ConnectionSource.HomeAssistantSource -> RELAYED
            }
            // Watch: itself; devices the watch reads over its own Bluetooth are direct; the phone and everything it reports are relayed.
            Viewer.WATCH -> when {
                state.deviceId == "watch" || state.kind == DeviceKind.WATCH -> SELF
                state.deviceId.startsWith(WATCH_BT_PREFIX) -> DIRECT
                else -> RELAYED
            }
        }

        /** Device ids the watch reports for its own Bluetooth devices. */
        const val WATCH_BT_PREFIX = "watchbt:"
    }
}
