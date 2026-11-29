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
}
