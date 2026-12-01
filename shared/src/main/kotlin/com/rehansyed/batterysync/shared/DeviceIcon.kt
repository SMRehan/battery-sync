package com.rehansyed.batterysync.shared

/**
 * The icons a user can give a device ("set a doorbell icon for a camera"), by a stable key. The key is what the database and the wire
 * ([BatteryState.icon]) carry; an older build that does not know a key ignores the field, and a build that gets a key it does not know
 * falls back to the icon of the device's kind ([resolve]).
 *
 * Every entry has an icon of the house style (`ic_bs_<drawable>` in the phone and watch resources, Material Symbols Rounded look).
 * [kind] is the [DeviceKind] whose own icon this is (null for the icons that no kind uses); it lets "the kind's icon" be one of the
 * choices, so picking it again clears an override.
 */
enum class DeviceIcon(val key: String, val label: String, val kind: DeviceKind? = null) {
    EARBUDS("earbuds", "Earbuds", DeviceKind.EARBUDS),
    HEADPHONES("headphones", "Headphones", DeviceKind.HEADPHONES),
    SPEAKER("speaker", "Speaker", DeviceKind.SPEAKER),
    CONTROLLER("controller", "Game controller", DeviceKind.CONTROLLER),
    KEYBOARD("keyboard", "Keyboard", DeviceKind.KEYBOARD),
    MOUSE("mouse", "Mouse", DeviceKind.MOUSE),
    TRACKPAD("trackpad", "Trackpad"),
    STYLUS("stylus", "Stylus", DeviceKind.STYLUS),
    PHONE("phone", "Phone", DeviceKind.PHONE),
    TABLET("tablet", "Tablet"),
    WATCH("watch", "Watch", DeviceKind.WATCH),
    LAPTOP("laptop", "Laptop", DeviceKind.LAPTOP),
    DESKTOP("desktop", "Desktop"),
    CAR("car", "Car", DeviceKind.CAR),
    DOORBELL("doorbell", "Doorbell"),
    CAMERA("camera", "Camera"),
    LOCK("lock", "Lock"),
    THERMOSTAT("thermostat", "Thermostat"),
    SENSOR("sensor", "Sensor"),
    LIGHT("light", "Light"),
    HOME("home", "Home"),
    BLUETOOTH("bluetooth", "Other", DeviceKind.OTHER);

    /** The drawable name stem in the phone and watch resources: `ic_bs_<drawable>` (the earbuds drawable is `buds`). */
    val drawable: String get() = if (this == EARBUDS) "buds" else key

    companion object {
        private val byKey = entries.associateBy { it.key }

        /** Every icon the picker offers, in the order it shows them. */
        val choices: List<DeviceIcon> get() = entries

        /** The icon for a stored or received [key]; null for null, blank or a key this build does not know. */
        fun fromKey(key: String?): DeviceIcon? = key?.trim()?.lowercase()?.let(byKey::get)

        /** The icon a [kind] draws when nothing overrides it. */
        fun ofKind(kind: DeviceKind): DeviceIcon = when (kind) {
            DeviceKind.PHONE -> PHONE
            DeviceKind.WATCH -> WATCH
            DeviceKind.EARBUDS -> EARBUDS
            DeviceKind.HEADPHONES -> HEADPHONES
            DeviceKind.SPEAKER -> SPEAKER
            DeviceKind.CAR -> CAR
            DeviceKind.CONTROLLER -> CONTROLLER
            DeviceKind.STYLUS -> STYLUS
            DeviceKind.OTHER -> BLUETOOTH
            DeviceKind.LAPTOP -> LAPTOP
            DeviceKind.KEYBOARD -> KEYBOARD
            DeviceKind.MOUSE -> MOUSE
        }

        /** The icon [state] draws everywhere: its own [BatteryState.icon] when this build knows it, else its kind's. */
        fun resolve(state: BatteryState): DeviceIcon = fromKey(state.icon) ?: ofKind(state.kind)

        /** The key to store for a pick: null when [pick] is just what [kind] draws anyway (the override is cleared). */
        fun keyToStore(pick: DeviceIcon, kind: DeviceKind): String? = pick.key.takeIf { pick != ofKind(kind) }

        /**
         * True when [icon] replaces what the kind draws. The surfaces that draw a state variant per kind (the watch's complication
         * looks, the charging and low badges) use this to switch to the per-icon variants.
         */
        fun overrides(state: BatteryState): DeviceIcon? = fromKey(state.icon)?.takeIf { it != ofKind(state.kind) }

    }
}
