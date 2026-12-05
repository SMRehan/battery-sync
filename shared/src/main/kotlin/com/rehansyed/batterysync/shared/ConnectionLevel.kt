package com.rehansyed.batterysync.shared

/** The screen a reading is drawn on. A device's colour depends on how its reading reaches that screen (DESIGN.md "Battery families"). */
enum class Viewer { PHONE, WATCH }

/**
 * How a reading reaches the screen it is drawn on: [SELF] the device itself (blue), [DIRECT] anything this device has its own
 * link to (Bluetooth or the Wear data layer; purple), [RELAYED] anything that reaches it one hop further, through another device
 * (teal). The device type does not decide it. Critical (red) and not connected (grey) override the level.
 *
 * Phone: the Mac itself and the watch are direct; devices a Mac relays (its mouse, keyboard, peer Macs), devices the watch reads and
 * Home Assistant are relayed. Watch: the phone itself and the watch's own Bluetooth devices are direct; the phone's devices, Macs
 * and their devices are relayed. The Mac app applies the same rule in Swift (the Mac is [SELF]; its own Bluetooth devices and the
 * phone it is linked to are [DIRECT]; the phone's devices, other Macs and theirs are [RELAYED]).
 */
enum class ConnectionLevel {
    SELF, DIRECT, RELAYED;

    companion object {
        /** The level of [state] on [viewer]'s screen, decided from the state's source alone (see [ConnectionSource.of]). */
        fun of(state: BatteryState, viewer: Viewer = Viewer.PHONE): ConnectionLevel = when (viewer) {
            // Phone: itself; the watch, the Mac itself (its own battery row, `mac:<id>`) and any device the phone reads over its own
            // Bluetooth are direct; devices a Mac relays, other Macs it reports, Home Assistant and devices the watch reads are relayed.
            Viewer.PHONE -> when (ConnectionSource.of(state)) {
                ConnectionSource.PhoneItself -> SELF
                ConnectionSource.DirectBluetooth -> DIRECT
                ConnectionSource.WatchApp -> if (state.deviceId.startsWith(WATCH_BT_PREFIX)) RELAYED else DIRECT
                is ConnectionSource.ViaMac -> if (state.deviceId.startsWith(MacMerge.MAC_PREFIX)) DIRECT else RELAYED
                ConnectionSource.HomeAssistantSource -> RELAYED
            }
            // Watch: itself; the phone itself and the devices the watch reads over its own Bluetooth are direct; the phone's devices,
            // Macs and their devices are relayed.
            Viewer.WATCH -> when {
                state.deviceId == "watch" || state.kind == DeviceKind.WATCH -> SELF
                state.deviceId == "phone" && state.kind == DeviceKind.PHONE -> DIRECT
                state.deviceId.startsWith(WATCH_BT_PREFIX) -> DIRECT
                else -> RELAYED
            }
        }

        /** Device ids the watch reports for its own Bluetooth devices. */
        const val WATCH_BT_PREFIX = "watchbt:"
    }
}
