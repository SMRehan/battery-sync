package com.rehansyed.batterysync.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Turning the watch's display while it sits on its charger, for docks and stands that hold the
 * watch sideways or upside down. Wear OS draws its charging screen in the normal orientation and
 * has no setting to turn it (the wrist orientation setting only flips 180°, and for good), so the
 * watch app turns the whole display while the watch is plugged in and puts the user's own rotation
 * back the moment it comes off. Never while the watch is off its charger.
 *
 * The choice lives on the phone (Settings → Watch → Charging screen): [Mode.AUTO] reads the watch's
 * accelerometer on the charger and picks the turn that makes the screen upright; the manual turns
 * override it when Auto gets it wrong.
 *
 * Rotations use Android's Surface values: 0, 1 = 90°, 2 = 180°, 3 = 270°. Each step up turns the
 * content a quarter turn clockwise.
 */
object ChargingRotation {
    /** [label] is the full name ("Left 90°"); [short] fits a five-way segmented button on a phone. */
    enum class Mode(val quarterTurns: Int?, val label: String, val short: String) {
        OFF(null, "Off", "Off"),
        AUTO(null, "Auto", "Auto"),
        LEFT(3, "Left 90°", "Left"),
        HALF(2, "180°", "180°"),
        RIGHT(1, "Right 90°", "Right"),
        ;

        companion object {
            /** Auto unless the phone chose otherwise (nothing turns without the one-time adb grant anyway). */
            val DEFAULT = AUTO

            fun parse(name: String?): Mode = entries.firstOrNull { it.name == name } ?: DEFAULT
        }
    }

    /**
     * One-time grant that lets the watch change its display rotation. The watch app's "Charging screen turns" row opens
     * Wear OS's own "Modify system settings?" screen for it; this adb command is the fallback. Survives updates.
     */
    const val ALLOW_ROTATION_COMMAND = "adb shell appops set ${UpdateRules.PACKAGE} WRITE_SETTINGS allow"

    /**
     * One-time grant for every turn: battery optimisation off for the watch app, so it may start the foreground
     * service that holds it awake while the display is turned. Without that, Android caches the app and holds the
     * unplug broadcast back until the app is next active (deferral policy "until active": 28 s and more on a Pixel
     * Watch 2), so the display would stay turned on the wrist. The same service reads the accelerometer for Auto
     * (a background app gets no motion sensor events). Wear OS has no screen for this grant: adb only.
     */
    const val ALLOW_BACKGROUND_COMMAND = "adb shell dumpsys deviceidle whitelist +${UpdateRules.PACKAGE}"

    /** The adb commands the phone still shows, from the watch's last report (null = an older watch app). */
    fun missingCommands(mode: Mode, allowed: Boolean?, backgroundAllowed: Boolean?): List<String> = buildList {
        if (mode == Mode.OFF) return@buildList
        if (allowed == false) add(ALLOW_ROTATION_COMMAND)
        if (backgroundAllowed == false) add(ALLOW_BACKGROUND_COMMAND)
    }

    /** Phone → watch payload ([Protocol.PATH_WATCH_SETTINGS]). */
    @Serializable
    data class WatchSettings(val chargingRotation: String = Mode.DEFAULT.name)

    fun encodeSettings(s: WatchSettings): ByteArray = Protocol.json.encodeToString(s).encodeToByteArray()

    fun decodeSettings(bytes: ByteArray): WatchSettings? =
        runCatching { Protocol.json.decodeFromString<WatchSettings>(bytes.decodeToString()) }.getOrNull()

    /** The user's own rotation before the app turned the display, restored when charging ends. */
    data class Saved(val rotation: Int, val autoRotate: Boolean)

    sealed interface Step {
        /** Lock the display at [rotation]. [save] is set on the first turn of a charge: remember it. */
        data class Apply(val rotation: Int, val save: Saved?) : Step

        /** Put back the user's own rotation and forget it. */
        data class Restore(val saved: Saved) : Step

        data object None : Step
    }

    /** Below this share of gravity in the screen's plane (about 25° of tilt) the watch counts as lying flat: no turn. */
    const val FLAT_RATIO = 0.42

    /** Auto keeps its current rotation until the watch leans this far past the halfway point, so it never flickers at 45°. */
    const val HYSTERESIS_DEG = 15.0

    /** [base] turned by [quarterTurns] clockwise, wrapped to 0..3. */
    fun target(base: Int, quarterTurns: Int): Int = Math.floorMod(base + quarterTurns, 4)

    /**
     * The rotation that makes the screen upright, from one accelerometer reading in m/s² ([x] right,
     * [y] towards the top of the screen, [z] out of the screen; at rest the reading points up).
     * Null when the watch lies flat (no up in the screen's plane) or the reading is not one of a
     * watch at rest. [current] keeps the present rotation inside its 45° + [HYSTERESIS_DEG] band.
     * Same angle convention as Android's WindowOrientationListener.
     */
    fun rotationFromGravity(x: Float, y: Float, z: Float, current: Int? = null): Int? {
        val g = sqrt(x * x + y * y + z * z)
        if (g < 4f || g > 16f) return null
        if (hypot(x, y) < g * FLAT_RATIO) return null
        var angle = Math.toDegrees(-atan2(-x.toDouble(), y.toDouble()))
        if (angle < 0) angle += 360.0
        if (current != null) {
            val diff = abs(((angle - current * 90.0) % 360.0 + 540.0) % 360.0 - 180.0)
            if (diff < 45.0 + HYSTERESIS_DEG) return current
        }
        return (((angle + 45.0) / 90.0).toInt()) % 4
    }

    /** Quarter turns from the user's own rotation, as the phone shows them ("Turned left 90°"). */
    fun turnText(quarterTurns: Int): String = when (Math.floorMod(quarterTurns, 4)) {
        1 -> "turned right 90°"
        2 -> "turned 180°"
        3 -> "turned left 90°"
        else -> "upright"
    }

    /**
     * What to do now. [plugged] is the watch on power, [canWrite] whether the app may change system
     * settings (the one-time grant), [held] whether the keep-alive service is up (only then does the
     * unplug reach the app at once, so only then may the display turn), [currentRotation]/[autoRotate]
     * the display as it is, [saved] the user's rotation if the app has turned the display and not yet
     * put it back, and [sensed] the upright rotation from [rotationFromGravity] (Auto only; null = flat or unread).
     *
     * Manual turns are measured from the user's own rotation, so a watch set to crown-left (180°)
     * still turns the right way. Auto is absolute: gravity says where up is. Off, unplugging, losing the
     * keep-alive, or an Auto reading that matches the user's own rotation restores it.
     */
    fun next(
        mode: Mode, plugged: Boolean, canWrite: Boolean, held: Boolean,
        currentRotation: Int, autoRotate: Boolean, saved: Saved?, sensed: Int?,
    ): Step {
        if (!canWrite) return Step.None
        val base = saved?.rotation ?: currentRotation
        val want: Int? = when {
            !plugged || mode == Mode.OFF || !held -> null
            mode == Mode.AUTO -> sensed
            else -> target(base, mode.quarterTurns ?: 0)
        }
        if (want == null || want == base) return if (saved != null) Step.Restore(saved) else Step.None
        return when {
            saved == null -> Step.Apply(want, Saved(currentRotation, autoRotate))
            currentRotation != want -> Step.Apply(want, null)
            else -> Step.None
        }
    }

    /** The phone's line under the setting, from the watch's last report. */
    fun statusText(mode: Mode, allowed: Boolean?, backgroundAllowed: Boolean?, appliedTurns: Int?, charging: Boolean): String = when {
        mode == Mode.OFF -> "The charging screen stays as Wear OS draws it"
        allowed == null -> "Needs the latest watch app"
        allowed == false -> "Needs permission: open battery-sync on the watch and tap Allow"
        backgroundAllowed == false -> "Needs one more permission on the watch, so the screen turns back the moment it comes off"
        !charging -> if (mode == Mode.AUTO) "Turns the screen upright while the watch charges on a stand"
        else "Turns the screen ${mode.label.lowercase()} while the watch charges"
        appliedTurns == null || appliedTurns == 0 -> if (mode == Mode.AUTO) "Charging · lying flat or upright, no turn" else "Charging · not turned yet"
        else -> "Charging · ${turnText(appliedTurns)}"
    }
}
