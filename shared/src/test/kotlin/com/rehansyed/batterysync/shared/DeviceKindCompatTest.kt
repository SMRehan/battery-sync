package com.rehansyed.batterysync.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Keyboard and mouse kinds, and why adding them must not break builds that don't know them.
 *
 * [V0111] copies what 0.1.11 has: a plain enum without KEYBOARD and MOUSE and the same Json settings as [Protocol.json]. That is the
 * decoder an already-installed watch (or an older phone) runs on every payload the new phone sends.
 */
class DeviceKindCompatTest {
    private object V0111 {
        @Serializable enum class Kind { PHONE, WATCH, EARBUDS, HEADPHONES, SPEAKER, CAR, CONTROLLER, STYLUS, OTHER, LAPTOP }
        @Serializable data class Device(val deviceId: String, val name: String, val kind: Kind, val level: Int, val timestampMs: Long, val chargeState: ChargeState)
        @Serializable data class DeviceList(val devices: List<Device>)
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun decodeDevices(bytes: ByteArray): List<Device> = runCatching { json.decodeFromString<DeviceList>(bytes.decodeToString()).devices }.getOrDefault(emptyList())
    }

    private val t0 = 1_800_000_000_000L
    private fun state(id: String, name: String, kind: DeviceKind, level: Int = 60) =
        BatteryState(deviceId = id, name = name, kind = kind, level = level, chargeState = ChargeState.DISCHARGING, timestampMs = t0)

    // ---- decoding: unknown names read as OTHER ----

    @Test fun unknownKindNameDecodesAsOtherInsteadOfFailing() {
        val json = """{"deviceId":"x","name":"Thing","kind":"HOVERBOARD","level":50,"chargeState":"DISCHARGING","timestampMs":1}"""
        assertEquals(DeviceKind.OTHER, Protocol.json.decodeFromString<BatteryState>(json).kind)
    }

    @Test fun keyboardAsSentByANewerBuildDecodesAsOtherOnTheOldDecoder() {
        // Raw KEYBOARD (what a build without forWire would send) kills the old decoder: this is the failure the wire fallback avoids.
        val raw = """{"devices":[{"deviceId":"a","name":"K","kind":"KEYBOARD","level":50,"chargeState":"DISCHARGING","timestampMs":1}]}"""
        assertThrows(SerializationException::class.java) { V0111.json.decodeFromString<V0111.DeviceList>(raw) }
        assertTrue(V0111.decodeDevices(raw.encodeToByteArray()).isEmpty())
    }

    @Test fun keyboardAndMouseGoToAnOldWatchAsOther() {
        val list = listOf(state("00:00:5E:00:53:01", "Desk Keyboard", DeviceKind.KEYBOARD), state("00:00:5E:00:53:02", "Desk Mouse", DeviceKind.MOUSE), state("00:00:5E:00:53:03", "Pad", DeviceKind.CONTROLLER))
        val old = V0111.decodeDevices(Protocol.encodeDevices(list))
        assertEquals(listOf(V0111.Kind.OTHER, V0111.Kind.OTHER, V0111.Kind.CONTROLLER), old.map { it.kind })
        assertEquals(listOf("Desk Keyboard", "Desk Mouse", "Pad"), old.map { it.name })
    }

    @Test fun laptopStillGoesToAnOldWatchAsOther() {
        val old = V0111.decodeDevices(Protocol.encodeDevices(listOf(state("mac:1", "Mac", DeviceKind.LAPTOP))))
        assertEquals(listOf(V0111.Kind.OTHER), old.map { it.kind })
    }

    @Test fun singleStateToAnOldBuildIsDecodable() {
        val bytes = Protocol.encode(state("00:00:5E:00:53:01", "Desk Mouse", DeviceKind.MOUSE))
        assertEquals(V0111.Kind.OTHER, V0111.json.decodeFromString<V0111.Device>(bytes.decodeToString()).kind)
    }

    @Test fun newBuildsGetTheRealKindBack() {
        val list = listOf(state("a", "Desk Keyboard", DeviceKind.KEYBOARD), state("b", "Desk Mouse", DeviceKind.MOUSE), state("c", "Mac", DeviceKind.LAPTOP), state("d", "Pad", DeviceKind.CONTROLLER))
        val back = Protocol.decodeDevices(Protocol.encodeDevices(list))
        // LAPTOP has always gone out as plain OTHER: the watch has no use for the distinction.
        assertEquals(listOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE, DeviceKind.OTHER, DeviceKind.CONTROLLER), back.map { it.kind })
        assertTrue(back.all { it.kindDetail == null })
        assertEquals(DeviceKind.MOUSE, Protocol.decodeState(Protocol.encode(state("b", "Desk Mouse", DeviceKind.MOUSE)))!!.kind)
    }

    @Test fun anOtherRowWithoutDetailStaysOther() {
        assertEquals(DeviceKind.OTHER, Protocol.fromWire(state("a", "Tracker", DeviceKind.OTHER)).kind)
        assertEquals(DeviceKind.OTHER, Protocol.fromWire(state("a", "Tracker", DeviceKind.OTHER).copy(kindDetail = "SOMETHING_NEW")).kind)
    }

    @Test fun kindDetailIsNeverStored() {
        // Stored rows (Room, Mac store) use Protocol.json directly: no detail, the real kind.
        val text = Protocol.json.encodeToString(BatteryState.serializer(), state("a", "Desk Keyboard", DeviceKind.KEYBOARD))
        assertTrue(text, "\"kind\":\"KEYBOARD\"" in text)
        assertEquals(DeviceKind.KEYBOARD, Protocol.json.decodeFromString<BatteryState>(text).kind)
    }

    @Test fun oldStoredRowsStillDecode() {
        // A row written by 0.1.11: no kindDetail, kind OTHER.
        val old = """{"deviceId":"a","name":"Keychron K6","kind":"OTHER","level":40,"chargeState":"UNKNOWN","timestampMs":1}"""
        assertEquals(DeviceKind.OTHER, Protocol.json.decodeFromString<BatteryState>(old).kind)
    }

    @Test fun phoneSnapshotToTheMacCarriesTheRealName() {
        // The Mac side reads the kind as a string, so a newer name is fine there; it just has to be the enum name.
        assertEquals("KEYBOARD", DeviceKind.KEYBOARD.name)
        assertEquals("MOUSE", DeviceKind.MOUSE.name)
    }

    @Test fun kindsAreAppendedSoOrdinalsOfOlderKindsHold() {
        assertEquals(DeviceKind.LAPTOP, DeviceKind.entries[9])
        assertEquals(listOf(DeviceKind.KEYBOARD, DeviceKind.MOUSE), DeviceKind.entries.drop(10))
    }

    // ---- guessing from the name ----

    @Test fun keyboardNames() {
        listOf("Keychron K6", "Keyboard", "Magic Keyboard", "MX Keys S", "Logitech POP Keys", "MX Keys Mini", "Bluetooth Keyboard", "K380 keyboard").forEach {
            assertEquals(it, DeviceKind.KEYBOARD, Protocol.kindFromName(it))
        }
    }

    @Test fun mouseNames() {
        listOf("MX Master 3S", "MX Anywhere 3", "Magic Mouse", "Magic Trackpad", "Trackpad", "Kensington Trackball", "Pebble Mouse 2", "Logitech MX Ergo trackball").forEach {
            assertEquals(it, DeviceKind.MOUSE, Protocol.kindFromName(it))
        }
    }

    @Test fun existingMatchesDoNotChange() {
        assertEquals(DeviceKind.EARBUDS, Protocol.kindFromName("Pixel Buds Pro"))
        assertEquals(DeviceKind.STYLUS, Protocol.kindFromName("Surface Pen"))
        assertEquals(DeviceKind.CONTROLLER, Protocol.kindFromName("Xbox Wireless Controller"))
        assertEquals(DeviceKind.HEADPHONES, Protocol.kindFromName("WH-1000XM4"))
        assertEquals(DeviceKind.SPEAKER, Protocol.kindFromName("JBL Flip 6"))
        assertEquals(DeviceKind.CAR, Protocol.kindFromName("Car Audio"))
        assertEquals(DeviceKind.OTHER, Protocol.kindFromName("Tracker"))
        // The older rules win when a name matches two: a gaming headset called a keyboard-and-mouse set, a "Car keys" tag.
        assertEquals(DeviceKind.EARBUDS, Protocol.kindFromName("Mouse Buds"))
        assertEquals(DeviceKind.CAR, Protocol.kindFromName("Car keys"))
        assertEquals(DeviceKind.CONTROLLER, Protocol.kindFromName("Xbox keyboard"))
    }

    @Test fun plainKeysIsNotAKeyboard() {
        assertEquals(DeviceKind.OTHER, Protocol.kindFromName("House keys"))
        assertEquals(DeviceKind.OTHER, Protocol.kindFromName("Keys"))
    }

    @Test fun peripheralClassBits() {
        assertEquals(DeviceKind.KEYBOARD, Protocol.kindFromPeripheralClass(0x0540))
        assertEquals(DeviceKind.MOUSE, Protocol.kindFromPeripheralClass(0x0580))
        assertEquals(DeviceKind.KEYBOARD, Protocol.kindFromPeripheralClass(0x05C0)) // keyboard with a pointing device
        assertNull(Protocol.kindFromPeripheralClass(0x0504)) // joystick
        assertNull(Protocol.kindFromPeripheralClass(0x0508)) // gamepad
        assertNull(Protocol.kindFromPeripheralClass(0x0500))
        assertNull(Protocol.kindFromPeripheralClass(0x0418)) // audio/video
    }

    // ---- the Mac ----

    private fun macDev(name: String, kind: String?, addr: String? = null) = MacDevice(addr = addr, name = name, kind = kind, level = 42, readingAtMs = t0)

    @Test fun macKindsAreAccepted() {
        assertEquals(DeviceKind.KEYBOARD, MacMerge.kindOf(macDev("Anything", "KEYBOARD")))
        assertEquals(DeviceKind.MOUSE, MacMerge.kindOf(macDev("Anything", "mouse")))
    }

    @Test fun macOtherAndUnknownKindsFallBackToTheName() {
        assertEquals(DeviceKind.KEYBOARD, MacMerge.kindOf(macDev("Keychron K6", "OTHER")))
        assertEquals(DeviceKind.MOUSE, MacMerge.kindOf(macDev("MX Master 3S", null)))
        assertEquals(DeviceKind.MOUSE, MacMerge.kindOf(macDev("MX Master 3S", "TRACKPAD"))) // a Mac kind this build lacks
        assertEquals(DeviceKind.OTHER, MacMerge.kindOf(macDev("Tracker", "OTHER")))
    }

    @Test fun macOnlyKeyboardRowCarriesTheKind() {
        val s = MacMerge.macOnly(macDev("Keychron K6", "KEYBOARD", "02:00:5E:10:00:09"), t0)!!
        assertEquals(DeviceKind.KEYBOARD, s.kind)
    }

    @Test fun storedOtherRowTakesTheKindFromTheMac() {
        val stored = state("02:00:5E:10:00:09", "Desk Keyboard", DeviceKind.OTHER)
        val merged = MacMerge.merge(stored, macDev("Desk Keyboard", "KEYBOARD", "02:00:5E:10:00:09"), t0 + 1000)
        assertEquals(DeviceKind.KEYBOARD, merged.kind)
        assertEquals("02:00:5E:10:00:09", merged.deviceId)
    }

    @Test fun storedKindIsNotOverwrittenByTheMac() {
        val stored = state("02:00:5E:10:00:09", "Pad", DeviceKind.CONTROLLER)
        assertEquals(DeviceKind.CONTROLLER, MacMerge.merge(stored, macDev("Pad", "KEYBOARD", "02:00:5E:10:00:09"), t0 + 1000).kind)
    }

    @Test fun addresslessOtherRowKeepsItsIdAndPicksUpTheKind() {
        // Stored by 0.1.11 under macdev:<name>|OTHER; the Mac now says KEYBOARD. Same device: no second row.
        val legacyId = MacMerge.noAddressKey("Keychron K6", DeviceKind.OTHER)
        val stored = MacMerge.macOnly(macDev("Keychron K6", "OTHER"), t0, legacyId)!!.copy(kind = DeviceKind.OTHER)
        val d = macDev("Keychron K6", "KEYBOARD")
        val row = MacMerge.match(d, listOf(stored))
        assertNotNull(row)
        assertEquals(legacyId, row!!.deviceId)
        val next = MacMerge.macOnly(d, t0 + 1000, row.deviceId)!!
        assertEquals(DeviceKind.KEYBOARD, next.kind)
        assertEquals(legacyId, next.deviceId)
    }

    @Test fun addresslessMatchPrefersTheSameKind() {
        val other = MacMerge.macOnly(macDev("Keychron K6", "OTHER"), t0, "macdev:keychron k6|OTHER")!!.copy(kind = DeviceKind.OTHER)
        val kb = MacMerge.macOnly(macDev("Keychron K6", "KEYBOARD"), t0)!!
        assertEquals(kb.deviceId, MacMerge.match(macDev("Keychron K6", "KEYBOARD"), listOf(other, kb))!!.deviceId)
    }

    @Test fun addresslessOtherDoesNotSwallowADifferentKindedName() {
        val ctrl = state("macdev:pad|CONTROLLER", "Pad", DeviceKind.CONTROLLER)
        assertNull(MacMerge.match(macDev("Pad", "KEYBOARD"), listOf(ctrl)))
    }

    @Test fun homeAssistantRowThatWasOtherReGuessesItsKind() {
        val stored = state("ha:sensor.k", "Desk Keyboard", DeviceKind.OTHER)
        val level = HomeAssistant.HaState("sensor.k", "55", lastChangedMs = t0)
        val s = HomeAssistant.toState("ha:sensor.k", "Desk Keyboard", level, null, stored)
        assertEquals(DeviceKind.KEYBOARD, s!!.kind)
        assertFalse(s.kind == DeviceKind.OTHER)
    }
}
