package com.rehansyed.batterysync.shared

import com.rehansyed.batterysync.shared.ChargingRotation.Mode
import com.rehansyed.batterysync.shared.ChargingRotation.Saved
import com.rehansyed.batterysync.shared.ChargingRotation.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChargingRotationTest {
    private val g = 9.81f

    private fun next(
        mode: Mode, plugged: Boolean = true, canWrite: Boolean = true, held: Boolean = true, current: Int = 0,
        auto: Boolean = false, saved: Saved? = null, sensed: Int? = null,
    ) = ChargingRotation.next(mode, plugged, canWrite, held, current, auto, saved, sensed)

    // Gravity → rotation (the reading points up at rest).

    @Test
    fun `upright watch needs no turn`() {
        assertEquals(0, ChargingRotation.rotationFromGravity(0f, g, 0f))
    }

    @Test
    fun `screen top pointing right on the stand needs 270`() {
        // The case that started this: watch turned 90° clockwise, so its left edge points up (x = -g).
        assertEquals(3, ChargingRotation.rotationFromGravity(-g, 0f, 0f))
    }

    @Test
    fun `screen top pointing left needs 90 and upside down needs 180`() {
        assertEquals(1, ChargingRotation.rotationFromGravity(g, 0f, 0f))
        assertEquals(2, ChargingRotation.rotationFromGravity(0f, -g, 0f))
    }

    @Test
    fun `a stand that leans the watch back still reads its turn`() {
        // 50° back from vertical: most of gravity is out of the screen, enough stays in its plane.
        assertEquals(3, ChargingRotation.rotationFromGravity(-6.3f, 0.4f, 7.5f))
    }

    @Test
    fun `lying flat on the charger is no reading`() {
        assertNull(ChargingRotation.rotationFromGravity(0.3f, -0.5f, 9.7f))
        assertNull(ChargingRotation.rotationFromGravity(2.0f, 2.0f, 9.3f)) // about 17° of tilt
    }

    @Test
    fun `a reading that is not a watch at rest is ignored`() {
        assertNull(ChargingRotation.rotationFromGravity(0f, 0f, 0f))
        assertNull(ChargingRotation.rotationFromGravity(0f, 25f, 0f))
    }

    @Test
    fun `near 45 degrees the current rotation holds`() {
        // 50° from upright towards 90 (top pointing left): nearest is 1, but 0 holds within 45 + 15.
        val x = (g * kotlin.math.sin(Math.toRadians(50.0))).toFloat()
        val y = (g * kotlin.math.cos(Math.toRadians(50.0))).toFloat()
        assertEquals(1, ChargingRotation.rotationFromGravity(x, y, 0f))
        assertEquals(0, ChargingRotation.rotationFromGravity(x, y, 0f, current = 0))
        // Well past the band it moves.
        assertEquals(1, ChargingRotation.rotationFromGravity(g, 0.5f, 0f, current = 0))
    }

    // Decisions.

    @Test
    fun `auto on the stand turns to the sensed rotation and saves the user's own`() {
        assertEquals(Step.Apply(3, Saved(0, false)), next(Mode.AUTO, sensed = 3))
    }

    @Test
    fun `auto lying flat or upright does nothing`() {
        assertEquals(Step.None, next(Mode.AUTO, sensed = null))
        assertEquals(Step.None, next(Mode.AUTO, sensed = 0))
    }

    @Test
    fun `auto is absolute even on a crown-left watch`() {
        // Crown-left runs at 180; on a stand where up is the screen's left, gravity says 270 regardless.
        assertEquals(Step.Apply(3, Saved(2, false)), next(Mode.AUTO, current = 2, sensed = 3))
    }

    @Test
    fun `auto puts the user's rotation back when the watch is laid flat mid-charge`() {
        val saved = Saved(0, true)
        assertEquals(Step.Restore(saved), next(Mode.AUTO, current = 3, saved = saved, sensed = null))
    }

    @Test
    fun `manual turn overrides auto and is measured from the user's rotation`() {
        assertEquals(Step.Apply(3, Saved(0, false)), next(Mode.LEFT, sensed = 1))
        assertEquals(Step.Apply(1, Saved(2, false)), next(Mode.LEFT, current = 2))
        assertEquals(Step.Apply(0, Saved(2, false)), next(Mode.HALF, current = 2))
        assertEquals(Step.Apply(3, Saved(2, false)), next(Mode.RIGHT, current = 2))
    }

    @Test
    fun `already turned does nothing`() {
        assertEquals(Step.None, next(Mode.LEFT, current = 3, saved = Saved(0, false)))
        assertEquals(Step.None, next(Mode.AUTO, current = 3, saved = Saved(0, false), sensed = 3))
    }

    @Test
    fun `changing the choice while charging re-applies without re-saving`() {
        assertEquals(Step.Apply(2, null), next(Mode.HALF, current = 3, saved = Saved(0, false)))
    }

    @Test
    fun `unplugging or off restores, only while charging is the display ever turned`() {
        val saved = Saved(0, true)
        assertEquals(Step.Restore(saved), next(Mode.LEFT, plugged = false, current = 3, saved = saved))
        assertEquals(Step.Restore(saved), next(Mode.AUTO, plugged = false, current = 3, saved = saved, sensed = 3))
        assertEquals(Step.Restore(saved), next(Mode.OFF, current = 3, saved = saved))
        assertEquals(Step.None, next(Mode.LEFT, plugged = false))
        assertEquals(Step.None, next(Mode.AUTO, plugged = false, sensed = 3))
    }

    @Test
    fun `no turn without the keep-alive, since the unplug would reach a cached app late`() {
        // The v0.1.5 bug: the display turned, the app got cached, and Android held the unplug back 28 s+.
        assertEquals(Step.None, next(Mode.AUTO, held = false, sensed = 3))
        assertEquals(Step.None, next(Mode.LEFT, held = false))
    }

    @Test
    fun `losing the keep-alive mid-charge puts the user's rotation back`() {
        val saved = Saved(0, false)
        assertEquals(Step.Restore(saved), next(Mode.LEFT, held = false, current = 3, saved = saved))
        assertEquals(Step.Restore(saved), next(Mode.AUTO, held = false, current = 3, saved = saved, sensed = 3))
    }

    @Test
    fun `unplugging restores whatever path runs it, held or not`() {
        val saved = Saved(0, true)
        // The receiver (held by the service), the worker's stop and app start (not held) all restore on unplug.
        assertEquals(Step.Restore(saved), next(Mode.AUTO, plugged = false, held = true, current = 3, saved = saved, sensed = 3))
        assertEquals(Step.Restore(saved), next(Mode.AUTO, plugged = false, held = false, current = 3, saved = saved))
    }

    @Test
    fun `nothing happens without the grant`() {
        assertEquals(Step.None, next(Mode.LEFT, canWrite = false))
        assertEquals(Step.None, next(Mode.AUTO, canWrite = false, sensed = 3))
    }

    // Settings and text.

    @Test
    fun `settings round-trip and default to auto`() {
        val bytes = ChargingRotation.encodeSettings(ChargingRotation.WatchSettings(Mode.LEFT.name))
        assertEquals(Mode.LEFT, Mode.parse(ChargingRotation.decodeSettings(bytes)?.chargingRotation))
        assertEquals(Mode.AUTO, Mode.parse(null))
        assertEquals(Mode.AUTO, Mode.parse("SIDEWAYS"))
        assertNull(ChargingRotation.decodeSettings("not json".encodeToByteArray()))
    }

    @Test
    fun `status line follows the watch's report`() {
        assertEquals("Needs permission: open battery-sync on the watch and tap Allow", ChargingRotation.statusText(Mode.AUTO, false, true, null, true))
        assertEquals("Needs the latest watch app", ChargingRotation.statusText(Mode.AUTO, null, null, null, false))
        assertEquals("Needs one more permission on the watch, so the screen turns back the moment it comes off", ChargingRotation.statusText(Mode.AUTO, true, false, null, true))
        assertEquals("Needs one more permission on the watch, so the screen turns back the moment it comes off", ChargingRotation.statusText(Mode.LEFT, true, false, null, false))
        assertEquals("Charging · turned left 90°", ChargingRotation.statusText(Mode.AUTO, true, true, 3, true))
        assertEquals("Charging · lying flat or upright, no turn", ChargingRotation.statusText(Mode.AUTO, true, true, null, true))
        assertEquals("Turns the screen left 90° while the watch charges", ChargingRotation.statusText(Mode.LEFT, true, true, null, false))
        assertEquals("Turns the screen upright while the watch charges on a stand", ChargingRotation.statusText(Mode.AUTO, true, true, null, false))
        assertEquals("The charging screen stays as Wear OS draws it", ChargingRotation.statusText(Mode.OFF, false, false, null, true))
    }

    @Test
    fun `phone shows only the commands still missing`() {
        assertEquals(listOf(ChargingRotation.ALLOW_ROTATION_COMMAND, ChargingRotation.ALLOW_BACKGROUND_COMMAND), ChargingRotation.missingCommands(Mode.AUTO, false, false))
        // Manual turns need the keep-alive too.
        assertEquals(listOf(ChargingRotation.ALLOW_ROTATION_COMMAND, ChargingRotation.ALLOW_BACKGROUND_COMMAND), ChargingRotation.missingCommands(Mode.LEFT, false, false))
        assertEquals(listOf(ChargingRotation.ALLOW_BACKGROUND_COMMAND), ChargingRotation.missingCommands(Mode.HALF, true, false))
        assertEquals(listOf(ChargingRotation.ALLOW_ROTATION_COMMAND), ChargingRotation.missingCommands(Mode.AUTO, false, true))
        assertEquals(emptyList<String>(), ChargingRotation.missingCommands(Mode.OFF, false, false))
        assertEquals(emptyList<String>(), ChargingRotation.missingCommands(Mode.AUTO, null, null))
    }

    @Test
    fun `a bluetooth reading keeps the watch's turn and permission`() {
        val report = BatteryState(deviceId = "watch", name = "Watch", kind = DeviceKind.WATCH, level = 50,
            chargeState = ChargeState.CHARGING, timestampMs = 1_000, appVersionCode = 1100,
            chargingRotationAllowed = true, chargingTurns = 3)
        val bt = BatteryState(deviceId = "watch", name = "Watch", kind = DeviceKind.WATCH, level = 51,
            chargeState = ChargeState.CHARGING, timestampMs = 2_000)
        val merged = FreshestReading.merge(report, bt)
        assertEquals(true, merged.chargingRotationAllowed)
        assertEquals(3, merged.chargingTurns)
        // A newer watch report that is no longer turned clears it.
        assertNull(FreshestReading.merge(merged, report.copy(timestampMs = 3_000, chargingTurns = null)).chargingTurns)
    }
}
