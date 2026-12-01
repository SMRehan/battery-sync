package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The model-keyed spec table: lookup by Fast Pair id, vendor and product ID, exact model and name, and the user's value winning. */
class DeviceSpecTableTest {
    // Test-only specs with made-up figures: the real table's figures are checked against the maker's page, never invented here.
    private val buds = DeviceSpec("Test Buds 1", ratedHours = 6.0, earbuds = RatedLifeSpec("Test Buds 1", 6.0, 24.0))
    private val mouse = DeviceSpec("Test Mouse", ratedHours = 500.0, designCapacityMah = 240.0)
    private val phone = DeviceSpec("Test Phone", designCapacityMah = 4000.0)
    private val watch = DeviceSpec("Test Watch 2", designCapacityMah = 300.0)
    private val sensor = DeviceSpec("Test Sensor", ratedHours = 8760.0)
    private val table = DeviceSpecTable(
        listOf(
            DeviceSpecTable.Entry(buds, aliases = listOf("testbuds1"), fastPairIds = setOf("A1B2C3")),
            DeviceSpecTable.Entry(mouse, aliases = listOf("testmouse"), usbIds = setOf(0xFFFE to 0x0042)),
            DeviceSpecTable.Entry(phone, models = listOf("Test Phone 9")),
            DeviceSpecTable.Entry(watch, models = listOf("Google Test Watch 2", "Test Watch 2")),
            DeviceSpecTable.Entry(sensor, models = listOf("TS-100")),
        ),
    )

    @Test fun earbudsAreFoundByFastPairIdEvenWhenTheOwnerRenamedThem() {
        val m = table.lookup(SpecQuery(name = "SMR's Buds", fastPairModelId = "a1b2c3"))
        assertEquals("Test Buds 1", m?.spec?.model); assertEquals(SpecVia.FAST_PAIR_ID, m?.via)
        assertEquals(24.0, m?.spec?.earbuds?.caseTotalHours)
    }

    @Test fun earbudsAreFoundByThePairedDevicesOriginalNameWhenTheTitleIsAnAlias() {
        val m = table.lookup(SpecQuery(name = "SMR's Buds", model = "Test Buds 1"))
        assertEquals(SpecVia.NAME, m?.via); assertEquals("Test Buds 1", m?.spec?.model)
        assertNull(table.lookup(SpecQuery(name = "SMR's Buds")))
    }

    @Test fun aMacReadDeviceIsFoundByVendorAndProductIdWhateverItsName() {
        val m = table.lookup(SpecQuery(name = "Master", vendorId = 0xFFFE, productId = 0x0042))
        assertEquals(SpecVia.USB_ID, m?.via); assertEquals(500.0, m?.spec?.ratedHours)
        assertNull(table.lookup(SpecQuery(name = "Master", vendorId = 0xFFFE, productId = 0x0043)))
        assertNull(table.lookup(SpecQuery(name = "Master", vendorId = 0xFFFE)))
    }

    @Test fun thePhoneTheWatchAndAHomeAssistantDeviceAreFoundByTheirModelText() {
        assertEquals(4000.0, table.lookup(SpecQuery(name = "My phone", model = "test phone 9"))?.spec?.designCapacityMah)
        assertEquals(SpecVia.MODEL, table.lookup(SpecQuery(model = "TEST PHONE 9"))?.via)
        assertEquals(300.0, table.lookup(SpecQuery(name = "SMR's Watch", model = "Google Test Watch 2"))?.spec?.designCapacityMah)
        assertEquals(8760.0, table.lookup(SpecQuery(name = "Hallway motion", model = "TS-100"))?.spec?.ratedHours)
        // A different model does not match a neighbour (exact, not "contains").
        assertNull(table.lookup(SpecQuery(model = "Test Phone 9 Pro")))
    }

    @Test fun theStrongestKeyWins() {
        // Name says mouse, the ids say buds: the Fast Pair id is stronger than a name alias.
        val m = table.lookup(SpecQuery(name = "Test Mouse", fastPairModelId = "A1B2C3"))
        assertEquals("Test Buds 1", m?.spec?.model)
        // An exact model beats a name alias.
        assertEquals(SpecVia.USB_ID, table.lookup(SpecQuery(name = "Test Buds 1", vendorId = 0xFFFE, productId = 0x0042))?.via)
    }

    @Test fun theUsersValueStillWinsAndTheSourceIsSaid() {
        val q = SpecQuery(name = "Master", vendorId = 0xFFFE, productId = 0x0042)
        val spec = table.resolve(q)
        assertEquals(500.0, spec.hours.value); assertEquals(FigureSource.SPEC, spec.hours.source)
        assertEquals("From the maker's spec (Test Mouse)", spec.hours.sourceText)
        assertEquals(240.0, spec.mah.value)
        val own = table.resolve(q, userHours = 400.0)
        assertEquals(400.0, own.hours.value); assertEquals(FigureSource.USER, own.hours.source); assertEquals("Your value", own.hours.sourceText)
        assertEquals(FigureSource.SPEC, own.mah.source) // each figure on its own: the capacity still comes from the spec
        // Zero or negative is not a value.
        assertEquals(FigureSource.SPEC, table.resolve(q, userHours = 0.0, userMah = -1.0).hours.source)
        val none = table.resolve(SpecQuery(name = "Unknown thing"), userHours = null)
        assertEquals(FigureSource.NONE, none.hours.source); assertNull(none.hours.value); assertNull(none.hours.sourceText); assertNull(none.match)
    }

    @Test fun theBuiltInTableStillHoldsTheEarbudsAndMatchesWhatRatedLifeTableDid() {
        val q = SpecQuery(name = "SMR's Buds", model = "Pixel Buds Pro 2")
        val m = DeviceSpecTable.DEFAULT.lookup(q)
        assertNotNull(m)
        assertEquals(RatedLifeTable.lookup("Pixel Buds Pro 2"), m?.spec?.earbuds)
        assertEquals(8.0, DeviceSpecTable.DEFAULT.resolve(q).hours.value)
        // The title alone (an unrelated alias) finds nothing, as before.
        assertNull(DeviceSpecTable.DEFAULT.lookup(SpecQuery(name = "SMR's Buds")))
        // "Pixel Buds Pro 2" is never read as "Pixel Buds Pro".
        assertEquals("Pixel Buds Pro 2", DeviceSpecTable.DEFAULT.lookup(SpecQuery(name = "pixel-buds pro 2"))?.spec?.model)
        assertTrue(DeviceSpecTable.DEFAULT.lookup(SpecQuery(name = "Totally unknown speaker")) == null)
    }
}
