package com.rehansyed.batterysync.shared

/**
 * Which charging glyph a watch complication draws: [INSIDE] (style A, the default) cuts the bolt (or the plug, when full on the
 * charger) out of a solid device silhouette; [LEFT] (style B) draws the device outline with the bolt (or plug) as a separate
 * glyph to its left.
 */
enum class GlyphStyle(val key: String) {
    INSIDE("a"),
    LEFT("b"),
    ;

    companion object {
        /** The style saved under [name] (a stored [key] or the enum name); anything else is the default, [INSIDE]. */
        fun of(name: String?): GlyphStyle = entries.firstOrNull { it.key == name || it.name == name } ?: INSIDE
    }
}

/**
 * How a complication shows one device's state: the five looks, the word that goes in a title slot, and the icon shape.
 * Pure so every state is unit-tested; the watch maps the result to drawables, colours and complication fields.
 *
 * Precedence follows [StateBadges]: charging and full-on-charger win over low (a charging device is not low).
 *
 * Colour: only [State.CHARGING] (green) and [State.CRITICAL] (red) carry a colour of ours ([ownsColour]); every other look,
 * and a stale reading, is drawn in the watch face's own colours, so the shape alone carries the state.
 */
object ComplicationLook {
    /** At or below this (and not charging) the look is [State.CRITICAL]. */
    const val CRITICAL_LEVEL = 5

    enum class State {
        /** Nothing notable: the device's plain icon, in the face's colours. */
        NORMAL,

        /** Level rising on a charger: bolt, green. */
        CHARGING,

        /** On the charger and full, or plugged in and holding at any level: plug, in the face's colours. */
        FULL,

        /** At or below the low threshold: "!" badge, in the face's colours. */
        LOW,

        /** At or below [CRITICAL_LEVEL] and not on power, or plugged in and holding at or below the low threshold: "!" badge, the whole icon red. */
        CRITICAL,
    }

    fun state(display: ChargeDisplay.Kind, level: Int, lowLevel: Int = DisplayRules.DEFAULT_LOW_LEVEL): State = when (display) {
        ChargeDisplay.Kind.CHARGING -> State.CHARGING
        ChargeDisplay.Kind.FULL_ON_CHARGER -> State.FULL
        // Plugged in and holding: the plug in the face's colours, unless the level is critical (at or below the low threshold):
        // then the critical look (red), as on every other surface. Charging stays green.
        ChargeDisplay.Kind.PLUGGED -> if (level <= lowLevel) State.CRITICAL else State.FULL
        ChargeDisplay.Kind.NOT_CHARGING -> when {
            level <= CRITICAL_LEVEL -> State.CRITICAL
            level <= lowLevel -> State.LOW
            else -> State.NORMAL
        }
    }

    /** The state of a device reading (a stale reading is the caller's: it draws the not-connected glyph instead). */
    fun of(s: BatteryState, nowMs: Long): State = state(ChargeDisplay.of(s, nowMs), s.level)

    /** True for the two looks that carry a colour of ours (charging green, critical all red); the rest use the face's colours. */
    fun ownsColour(state: State): Boolean = state == State.CHARGING || state == State.CRITICAL

    /** The word for a title slot ("CHG", "LOW", "LOW!", "FULL", "PLUG" for plugged in below 100 %), or null when nothing is notable. */
    fun title(state: State, level: Int = 100): String? = when (state) {
        State.CHARGING -> "CHG"
        State.FULL -> if (level >= 100) "FULL" else "PLUG"
        State.LOW -> "LOW"
        State.CRITICAL -> "LOW!"
        State.NORMAL -> null
    }

    /** Spoken suffix for a content description: ", charging", ", full, on charger", ", plugged in" (below 100 %), ", low" or ", critically low". */
    fun spoken(state: State, level: Int = 100): String = when (state) {
        State.CHARGING -> ChargeDisplay.spoken(ChargeDisplay.Kind.CHARGING)
        State.FULL -> ChargeDisplay.spoken(if (level >= 100) ChargeDisplay.Kind.FULL_ON_CHARGER else ChargeDisplay.Kind.PLUGGED)
        State.LOW -> ", low"
        State.CRITICAL -> ", critically low"
        State.NORMAL -> ""
    }

    /** The key of the solid (style A) silhouette a device kind draws: its own plain glyph's outline, filled. */
    fun iconKey(kind: DeviceKind): String = when (kind) {
        DeviceKind.PHONE -> "phone"
        DeviceKind.WATCH -> "watch"
        DeviceKind.EARBUDS -> "buds"
        DeviceKind.LAPTOP -> "laptop"
        DeviceKind.HEADPHONES -> "headphones"
        DeviceKind.SPEAKER -> "speaker"
        DeviceKind.CAR -> "car"
        DeviceKind.CONTROLLER -> "controller"
        DeviceKind.STYLUS -> "stylus"
        DeviceKind.KEYBOARD -> "keyboard"
        DeviceKind.MOUSE -> "mouse"
        DeviceKind.OTHER -> "bluetooth"
    }
}
