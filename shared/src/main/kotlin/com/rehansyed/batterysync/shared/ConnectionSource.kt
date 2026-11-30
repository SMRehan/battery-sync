package com.rehansyed.batterysync.shared

/**
 * Where a device's reading reaches the phone from, drawn as a small glyph on a widget cell and spoken in its description
 * ("via MacBook Pro"). Decided by [of] from the state alone.
 */
sealed interface ConnectionSource {
    /** The glyph for this source, null when none is drawn (the phone's own row). */
    val glyph: Glyph?

    /** "via MacBook Pro", "via Bluetooth"...; null for the phone itself. */
    val label: String?

    enum class Glyph { BLUETOOTH, WATCH, LAPTOP, HOME, DESKTOP }

    /** The phone's own Bluetooth link to the device (the default). */
    data object DirectBluetooth : ConnectionSource {
        override val glyph get() = Glyph.BLUETOOTH
        override val label get() = "via Bluetooth"
    }

    /** The battery-sync app on the watch: the watch itself and the devices it reports. */
    data object WatchApp : ConnectionSource {
        override val glyph get() = Glyph.WATCH
        override val label get() = "via watch app"
    }

    /** The Mac companion: the Mac itself, devices only it sees, and values it supplied. [name] is the Mac's own name. */
    data class ViaMac(val name: String, val desktop: Boolean = false) : ConnectionSource {
        /** A Mac without a battery (Mac mini, Mac Studio) draws the desktop glyph, a laptop the laptop one. */
        override val glyph get() = if (desktop) Glyph.DESKTOP else Glyph.LAPTOP
        override val label get() = "via $name"
    }

    /** A battery sensor from Home Assistant (device id `ha:<entity_id>`). */
    data object HomeAssistantSource : ConnectionSource {
        override val glyph get() = Glyph.HOME
        override val label get() = "via Home Assistant"
    }

    /** The phone the app runs on: no glyph. */
    data object PhoneItself : ConnectionSource {
        override val glyph: Glyph? get() = null
        override val label: String? get() = null
    }

    companion object {
        /** Name to use for the Mac when no state carries one. */
        const val DEFAULT_MAC_NAME = "Mac"

        /**
         * The source of [state]. [macName] is the Mac's own name (the `mac:` device's name, see [macNameOf]); the Mac's own row
         * uses its own name. Order: the phone itself, the watch and what it reports (`watchbt:`), the Mac (its rows, devices only
         * it sees, or a level it supplied), Home Assistant, else a direct Bluetooth link.
         */
        fun of(state: BatteryState, macName: String? = null): ConnectionSource {
            val id = state.deviceId
            val levelFrom = state.valueSources?.get("level")
            return when {
                state.kind == DeviceKind.PHONE && id == "phone" -> PhoneItself
                state.kind == DeviceKind.WATCH || id == "watch" || id.startsWith("watchbt:") -> WatchApp
                id.startsWith(MacMerge.MAC_PREFIX) -> ViaMac(state.name.ifBlank { macName ?: DEFAULT_MAC_NAME })
                state.fromMac || id.startsWith(MacMerge.NO_ADDRESS_PREFIX) || state.kind == DeviceKind.LAPTOP || MacMerge.isMacSource(levelFrom) ->
                    ViaMac(state.viaMacName?.takeIf { it.isNotBlank() } ?: macName?.takeIf { it.isNotBlank() } ?: DEFAULT_MAC_NAME, state.viaMacDesktop == true)
                HomeAssistant.isHaDevice(id) || levelFrom == MacMerge.SRC_HOME_ASSISTANT -> HomeAssistantSource
                else -> DirectBluetooth
            }
        }

        /** The Mac's own name from among [states] (its `mac:` device), null when the Mac is not one of them. */
        fun macNameOf(states: List<BatteryState>): String? =
            states.firstOrNull { it.deviceId.startsWith(MacMerge.MAC_PREFIX) }?.name?.takeIf { it.isNotBlank() }
    }
}

/** The source of [state]; see [ConnectionSource.of]. */
fun sourceOf(state: BatteryState, macName: String? = null): ConnectionSource = ConnectionSource.of(state, macName)
