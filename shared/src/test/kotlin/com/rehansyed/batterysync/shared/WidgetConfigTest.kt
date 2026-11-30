package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetConfigTest {
    private class MapKv : StringKeyValue {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private val kv = MapKv()
    private val config: WidgetConfigStore = KeyValueWidgetConfig(kv)

    @Test fun defaultsToCombined() {
        assertEquals(EarbudsMode.COMBINED, config.earbudsMode(42))
    }

    @Test fun setsAndReadsBack() {
        config.setEarbudsMode(42, EarbudsMode.SPLIT)
        assertEquals(EarbudsMode.SPLIT, config.earbudsMode(42))
        config.setEarbudsMode(42, EarbudsMode.COMBINED)
        assertEquals(EarbudsMode.COMBINED, config.earbudsMode(42))
        assertNull("the default leaves nothing stored", kv.map.values.firstOrNull())
    }

    @Test fun clearOnDeleteGoesBackToTheDefault() {
        config.setEarbudsMode(7, EarbudsMode.SPLIT)
        config.clear(7)
        assertEquals(EarbudsMode.COMBINED, config.earbudsMode(7))
        assertEquals(true, kv.map.isEmpty())
    }

    @Test fun twoWidgetsAreIndependent() {
        config.setEarbudsMode(1, EarbudsMode.SPLIT)
        assertEquals(EarbudsMode.COMBINED, config.earbudsMode(2))
        config.setEarbudsMode(2, EarbudsMode.SPLIT)
        config.clear(1)
        assertEquals(EarbudsMode.COMBINED, config.earbudsMode(1))
        assertEquals(EarbudsMode.SPLIT, config.earbudsMode(2))
    }

    @Test fun anUnknownStoredValueReadsAsCombined() {
        kv.put("earbuds_9", "something-from-a-later-version")
        assertEquals(EarbudsMode.COMBINED, config.earbudsMode(9))
        assertEquals(EarbudsMode.COMBINED, EarbudsMode.parse(null))
        assertEquals(EarbudsMode.SPLIT, EarbudsMode.parse("split"))
    }

    // ---- phone policy and device choice ----

    @Test fun phoneAndDevicesDefaultToRoomAndAutomaticAndStoreNothing() {
        assertEquals(PhonePolicy.WHEN_ROOM, config.phonePolicy(5))
        assertEquals(DeviceChoice.Automatic, config.deviceChoice(5))
        assertEquals(WidgetSettings(), config.settings(5))
        config.setPhonePolicy(5, PhonePolicy.WHEN_ROOM)
        config.setDeviceChoice(5, DeviceChoice.Automatic)
        assertEquals(true, kv.map.isEmpty())
    }

    @Test fun phonePolicySetsAndReadsBack() {
        for (p in PhonePolicy.entries) {
            config.setPhonePolicy(3, p)
            assertEquals(p, config.phonePolicy(3))
        }
        kv.put("phone_3", "from-a-later-version")
        assertEquals(PhonePolicy.WHEN_ROOM, config.phonePolicy(3))
        assertEquals(PhonePolicy.WHEN_ROOM, PhonePolicy.parse(null))
        assertEquals(PhonePolicy.NEVER, PhonePolicy.parse("never"))
    }

    @Test fun theChosenDeviceSetRoundTripsIncludingAwkwardIds() {
        val ids = setOf("bt:AA:BB:CC:DD:EE:01", "ha,sensor%1", "wear", "")
        config.setDeviceChoice(8, DeviceChoice.Chosen(ids))
        assertEquals(DeviceChoice.Chosen(ids), config.deviceChoice(8))
        config.setDeviceChoice(8, DeviceChoice.Chosen(setOf("only")))
        assertEquals(DeviceChoice.Chosen(setOf("only")), config.deviceChoice(8))
        // Choosing nothing is not the same as Automatic.
        config.setDeviceChoice(8, DeviceChoice.Chosen(emptySet()))
        assertEquals(DeviceChoice.Chosen(emptySet<String>()), config.deviceChoice(8))
        config.setDeviceChoice(8, DeviceChoice.Automatic)
        assertEquals(DeviceChoice.Automatic, config.deviceChoice(8))
        assertEquals(true, kv.map.isEmpty())
    }

    @Test fun allSettingsAreIndependentPerWidgetAndClearTogether() {
        val a = WidgetSettings(EarbudsMode.SPLIT, PhonePolicy.NEVER, DeviceChoice.Chosen(setOf("x", "y")))
        config.save(1, a)
        config.save(2, WidgetSettings(phone = PhonePolicy.ALWAYS))
        assertEquals(a, config.settings(1))
        assertEquals(WidgetSettings(phone = PhonePolicy.ALWAYS), config.settings(2))
        assertEquals(WidgetSettings(), config.settings(3))
        config.clear(1)
        assertEquals(WidgetSettings(), config.settings(1))
        assertEquals(PhonePolicy.ALWAYS, config.phonePolicy(2))
        config.clear(2)
        assertEquals(true, kv.map.isEmpty())
    }

    @Test fun anUnknownChoiceValueReadsAsAutomatic() {
        kv.put("devices_4", "garbage")
        assertEquals(DeviceChoice.Automatic, config.deviceChoice(4))
    }
}
