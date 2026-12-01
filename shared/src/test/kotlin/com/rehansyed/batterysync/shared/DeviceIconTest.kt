package com.rehansyed.batterysync.shared

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The picked icon: the catalog, and the optional wire field every older reader ignores. */
class DeviceIconTest {
    private val now = 1_800_000_000_000L

    private fun state(icon: String? = null, kind: DeviceKind = DeviceKind.OTHER) = BatteryState(
        deviceId = "00:00:5E:00:53:01", name = "Front door", kind = kind, level = 64, chargeState = ChargeState.DISCHARGING, timestampMs = now, icon = icon,
    )

    /** What a build from before the icon field decodes: the same JSON, none of the new keys (and `ignoreUnknownKeys` like [Protocol.json]). */
    @Serializable
    private data class OldState(val deviceId: String, val name: String, val kind: DeviceKind, val level: Int, val timestampMs: Long, val connected: Boolean = true)

    @Test fun theCatalogHasEveryRequestedIconWithUniqueKeys() {
        val keys = DeviceIcon.choices.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        listOf("doorbell", "camera", "lock", "thermostat", "sensor", "light", "tablet", "headphones", "speaker", "controller", "car", "keyboard", "mouse", "trackpad", "laptop", "desktop", "home")
            .forEach { assertTrue("missing $it", it in keys) }
        // Every device kind keeps its own icon among the choices.
        DeviceKind.entries.forEach { k -> assertEquals(k, DeviceIcon.ofKind(k).kind) }
    }

    @Test fun anIconResolvesFromTheKeyElseTheKind() {
        assertEquals(DeviceIcon.DOORBELL, DeviceIcon.resolve(state("doorbell")))
        assertEquals(DeviceIcon.DOORBELL, DeviceIcon.resolve(state(" Doorbell ")))
        assertEquals(DeviceIcon.MOUSE, DeviceIcon.resolve(state(null, DeviceKind.MOUSE)))
        // A key a newer build wrote that this one does not know falls back to the kind's icon.
        assertEquals(DeviceIcon.SPEAKER, DeviceIcon.resolve(state("hologram", DeviceKind.SPEAKER)))
        assertNull(DeviceIcon.fromKey("")); assertNull(DeviceIcon.fromKey(null))
    }

    @Test fun pickingTheKindsOwnIconClearsTheOverride() {
        assertNull(DeviceIcon.keyToStore(DeviceIcon.SPEAKER, DeviceKind.SPEAKER))
        assertEquals("camera", DeviceIcon.keyToStore(DeviceIcon.CAMERA, DeviceKind.SPEAKER))
        assertNull(DeviceIcon.overrides(state("speaker", DeviceKind.SPEAKER)))
        assertEquals(DeviceIcon.LOCK, DeviceIcon.overrides(state("lock", DeviceKind.OTHER)))
    }

    @Test fun theIconRoundTripsOverTheDataLayerAndStaysOutOfOldStates() {
        val sent = Protocol.decodeDevices(Protocol.encodeDevices(listOf(state("doorbell"))))
        assertEquals("doorbell", sent.single().icon)
        assertNull(Protocol.decodeDevices(Protocol.encodeDevices(listOf(state()))).single().icon)
        val one = Protocol.decodeState(Protocol.encode(state("camera")))
        assertEquals("camera", one?.icon)
    }

    @Test fun anOlderWatchOrMacDecoderIgnoresTheField() {
        val json = String(Protocol.encodeDevices(listOf(state("doorbell"))))
        assertTrue("\"icon\":\"doorbell\"" in json.replace(" ", ""))
        val old = Protocol.json.decodeFromString<List<OldState>>(Json.parseToJsonElement(json).let { (it as kotlinx.serialization.json.JsonObject)["devices"].toString() })
        assertEquals("Front door", old.single().name); assertEquals(64, old.single().level)
        // And the other way: JSON written before the field existed decodes with no icon.
        val legacy = """{"devices":[{"deviceId":"x","name":"Old","kind":"SPEAKER","level":50,"chargeState":"UNKNOWN","timestampMs":1}]}"""
        val d = Protocol.decodeDevices(legacy.encodeToByteArray()).single()
        assertNull(d.icon); assertEquals(DeviceIcon.SPEAKER, DeviceIcon.resolve(d))
    }

    @Test fun theSnapshotToTheMacCarriesTheIconOnlyWhenOneIsSet() {
        val doc = PhoneSnapshot.build(listOf(state("doorbell"), state().copy(deviceId = "00:00:5E:00:53:02")), now)
        assertEquals(setOf("doorbell", null), doc.devices.map { it.icon }.toSet())
        val text = PhoneSnapshot.json.encodeToString(PhoneSnapshotDoc.serializer(), doc)
        assertEquals(1, Regex("\"icon\"").findAll(text).count()) // absent fields stay out of the 512-byte frame
        val back = PhoneSnapshot.json.decodeFromString(PhoneSnapshotDoc.serializer(), text)
        assertEquals("doorbell", back.devices.first { it.icon != null }.icon)
        // A frame from before the field decodes.
        val legacy = PhoneSnapshot.json.decodeFromString(PhoneSnapshotDoc.serializer(), """{"devices":[{"id":"x","name":"Old"}]}""")
        assertNull(legacy.devices.single().icon)
        assertNotNull(legacy)
        assertFalse(legacy.devices.isEmpty())
    }
}
