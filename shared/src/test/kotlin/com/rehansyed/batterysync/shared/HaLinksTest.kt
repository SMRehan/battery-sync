package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HaLinksTest {
    private val phone = HaLinks.Target("phone", "this phone", HaLinks.Kind.PHONE, listOf("Rio's Pixel", "Pixel 8"), "Google", "Pixel 8")
    private val watch = HaLinks.Target("watch", "Pixel Watch 2", HaLinks.Kind.WATCH, listOf("Pixel Watch 2", "Google Pixel Watch 2"), null, "Google Pixel Watch 2")
    private val buds = HaLinks.Target("AA:BB:CC:DD:EE:01", "Pixel Buds Pro", HaLinks.Kind.BLUETOOTH, listOf("Pixel Buds Pro"), address = "AA:BB:CC:DD:EE:01")
    private val mac = HaLinks.Target("mac:m1", "Studio Mac", HaLinks.Kind.MAC, listOf("Studio Mac"))
    private val targets = listOf(phone, watch, buds, mac)

    private fun cand(entity: String, name: String, deviceName: String? = name, model: String? = null, maker: String? = null, bt: String? = null) =
        HomeAssistant.Candidate(entity, name, null, 80, true, 0L, null, bt, deviceName, maker, model)

    @Test fun companionAppOfThisPhoneMatchesByModelAndByAlias() {
        val byModel = cand("sensor.pixel_8_battery_level", "Pixel 8", model = "Pixel 8", maker = "Google")
        assertEquals(mapOf("sensor.pixel_8_battery_level" to "phone"), HaLinks.suggest(listOf(byModel), targets))
        val byAlias = cand("sensor.rios_pixel_battery_level", "Rio's Pixel", model = "Pixel 8")
        assertEquals("phone", HaLinks.suggest(listOf(byAlias), targets)["sensor.rios_pixel_battery_level"])
        val aliasOnly = cand("sensor.x", "Rio's Pixel")
        assertEquals("phone", HaLinks.suggest(listOf(aliasOnly), targets)["sensor.x"])
    }

    @Test fun anotherManufacturerWithTheSameModelTextIsNotThisPhone() {
        val other = cand("sensor.y", "Spare", model = "Pixel 8", maker = "Acme")
        assertNull(HaLinks.suggest(listOf(other), targets)["sensor.y"])
    }

    @Test fun theWatchIsNeverTakenForThePhone() {
        val w = cand("sensor.pixel_watch_2_battery_level", "Pixel Watch 2", model = "Google Pixel Watch 2", maker = "Google")
        assertEquals(mapOf("sensor.pixel_watch_2_battery_level" to "watch"), HaLinks.suggest(listOf(w), targets))
        // A watch-like HA device with an unknown name does not fall back to the phone.
        val unknown = cand("sensor.z", "Pixel Watch 9", model = "Pixel Watch 9")
        assertNull(HaLinks.suggest(listOf(unknown), targets)["sensor.z"])
    }

    @Test fun bluetoothByAddressThenByExactName() {
        val byAddr = cand("sensor.b1", "Left bud thing", bt = "aa-bb-cc-dd-ee-01")
        assertEquals("AA:BB:CC:DD:EE:01", HaLinks.suggest(listOf(byAddr), targets)["sensor.b1"])
        val byName = cand("sensor.b2", "Pixel Buds Pro")
        assertEquals("AA:BB:CC:DD:EE:01", HaLinks.suggest(listOf(byName), targets)["sensor.b2"])
        val near = cand("sensor.b3", "Pixel Buds Pro 2")
        assertNull(HaLinks.suggest(listOf(near), targets)["sensor.b3"])
    }

    @Test fun macByName() {
        assertEquals("mac:m1", HaLinks.suggest(listOf(cand("sensor.m", "Studio Mac")), targets)["sensor.m"])
    }

    @Test fun ambiguousMatchesGetNoSuggestion() {
        // Two sensors claim the phone equally.
        val a = cand("sensor.a", "Pixel 8", model = "Pixel 8")
        val b = cand("sensor.b", "Pixel 8 (2)", deviceName = "Pixel 8", model = "Pixel 8")
        assertEquals(emptyMap<String, String>(), HaLinks.suggest(listOf(a, b), targets))
        // One sensor matches two devices equally.
        val twin = listOf(buds, buds.copy(deviceId = "AA:BB:CC:DD:EE:02", address = "AA:BB:CC:DD:EE:02"))
        assertEquals(emptyMap<String, String>(), HaLinks.suggest(listOf(cand("sensor.c", "Pixel Buds Pro")), twin))
        // A stronger claim beats a weaker one on the same device.
        val strong = cand("sensor.s", "Rio's Pixel", model = "Pixel 8")
        val weak = cand("sensor.w", "Other", model = "Pixel 8", maker = "Google")
        assertEquals(mapOf("sensor.s" to "phone"), HaLinks.suggest(listOf(strong, weak), targets))
    }

    @Test fun targetsComeFromTheDeviceRows() {
        fun st(id: String, name: String, kind: DeviceKind, model: String? = null) =
            BatteryState(deviceId = id, name = name, kind = kind, level = 50, chargeState = ChargeState.UNKNOWN, timestampMs = 0, model = model)
        val t = HaLinks.targets(
            listOf(st("phone", "Rio's Pixel", DeviceKind.PHONE, "Pixel 8"), st("watch", "Pixel Watch 2", DeviceKind.WATCH), st("mac:m1", "Studio Mac", DeviceKind.LAPTOP),
                st("AA:BB:CC:DD:EE:01", "Buds", DeviceKind.EARBUDS), st("ha:sensor.x", "X", DeviceKind.OTHER)),
            "Google", "Pixel 8",
        )
        assertEquals(listOf("phone", "watch", "mac:m1", "AA:BB:CC:DD:EE:01"), t.map { it.deviceId })
        assertEquals(HaLinks.Kind.BLUETOOTH, t.last().kind)
        assertEquals("Same as this phone", HaLinks.sameAs(t.first()))
        assertEquals("Show as its own device", HaLinks.sameAs(null, t))
    }

    private fun sel(entity: String, bt: String? = null, link: String? = null) = HomeAssistant.Selection(entity, entity, btAddress = bt, linkedDeviceId = link)

    @Test fun migrationLinksOnlyTheUnambiguous() {
        val cands = listOf(
            cand("sensor.pixel_8_battery_level", "Pixel 8", model = "Pixel 8", maker = "Google"),
            cand("sensor.door", "Front door"),
            cand("sensor.a", "Pixel 8", model = "Pixel 8"), cand("sensor.b", "Pixel 8", model = "Pixel 8"),
        )
        val before = listOf(sel("sensor.door"), sel("sensor.a"), sel("sensor.b"))
        // sensor.a and sensor.b tie for the phone: nothing is linked; the door matches nothing.
        assertEquals(before, HaLinks.migrate(before, cands, targets))
        val one = listOf(sel("sensor.pixel_8_battery_level"), sel("sensor.door"))
        val after = HaLinks.migrate(one, cands.take(2), targets)
        assertEquals("phone", after[0].linkedDeviceId)
        assertNull(after[1].linkedDeviceId)
    }

    @Test fun migrationKeepsTheBluetoothLinkAndAnExistingChoice() {
        val before = listOf(sel("sensor.k", bt = "AA:BB:CC:DD:EE:01"), sel("sensor.own", link = null), sel("sensor.chosen", link = "watch"))
        val after = HaLinks.migrate(before, listOf(cand("sensor.own", "Pixel Buds Pro")), targets)
        assertEquals("AA:BB:CC:DD:EE:01", after[0].linkedDeviceId)
        // Unticked-before sensors with a matching name are linked; one the user already linked is left alone.
        assertEquals("AA:BB:CC:DD:EE:01", after[1].linkedDeviceId)
        assertEquals("watch", after[2].linkedDeviceId)
    }

    @Test fun selectionsFromBeforeLinksStillDecode() {
        val old = """{"entityId":"sensor.a","name":"A","btAddress":"AA:BB:CC:DD:EE:01","backfilled":true}"""
        val s = Protocol.json.decodeFromString(HomeAssistant.Selection.serializer(), old)
        assertNull(s.linkedDeviceId)
        assertEquals("ha:sensor.a", s.ownRowId)
        assertEquals(mapOf("sensor.a" to (null to "phone")), HaLinks.changed(listOf(s), listOf(s.copy(linkedDeviceId = "phone"))))
    }
}
