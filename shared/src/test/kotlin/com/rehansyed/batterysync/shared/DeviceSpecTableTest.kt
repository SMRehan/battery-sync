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

    // ---- the built-in figures ----------------------------------------------------------------------------------------

    private val built = DeviceSpecTable.DEFAULT
    private fun hours(q: SpecQuery) = built.resolve(q).hours.value
    private fun mah(q: SpecQuery) = built.resolve(q).mah.value

    @Test fun thePhoneAndTheWatchAreFoundByTheirModel() {
        assertEquals(4485.0, mah(SpecQuery(model = "Pixel 8"))); assertEquals(24.0, hours(SpecQuery(model = "Pixel 8")))
        assertNull(built.lookup(SpecQuery(model = "Pixel 8 Pro"))) // a neighbour is not the same model
        assertEquals(306.0, mah(SpecQuery(name = "SMR's Watch", model = "Google Pixel Watch 2")))
        assertEquals(24.0, hours(SpecQuery(model = "Pixel Watch 2")))
        assertNull(built.lookup(SpecQuery(model = "Pixel Watch 3")))
    }

    @Test fun earbudsKeepTheirHoursAndBudsPlusAddsItsBatteryWithoutCatchingItsNeighbours() {
        val plus = built.lookup(SpecQuery(name = "My buds", model = "Galaxy Buds+ (1A2B)"))
        assertEquals("Galaxy Buds+", plus?.spec?.model)
        assertEquals(11.0, plus?.spec?.earbuds?.earbudHours); assertEquals(22.0, plus?.spec?.earbuds?.caseTotalHours)
        assertEquals(85.0, mah(SpecQuery(model = "Galaxy Buds+ (1A2B)")))
        assertEquals(11.0, RatedLifeTable.lookup("Galaxy Buds+ (1A2B)")?.earbudHours)
        // Buds Live, Buds FE and the plain Galaxy Buds are other models: no figure rather than a wrong one.
        listOf("Galaxy Buds Live (1A2B)", "Galaxy Buds FE", "Galaxy Buds (1A2B)").forEach { assertNull(it, built.lookup(SpecQuery(model = it))) }
        assertEquals("Galaxy Buds2", built.lookup(SpecQuery(model = "Galaxy Buds2 (1A2B)"))?.spec?.model)
        // Pixel Buds Pro 2 is still found by its original name when the owner renamed it.
        assertEquals(8.0, hours(SpecQuery(name = "SMR's Buds", model = "Pixel Buds Pro 2")))
        assertNull(mah(SpecQuery(name = "SMR's Buds", model = "Pixel Buds Pro 2"))) // Google publishes none
    }

    @Test fun theMouseAndTheKeyboardsAreFoundByIdAndByName() {
        val mx = SpecQuery(name = "MX Master 3", vendorId = 1133, productId = 45091)
        assertEquals(1680.0, hours(mx)); assertEquals(500.0, mah(mx))
        assertNull(built.lookup(SpecQuery(name = "MX Master 3S"))) // by ID only: the 3S shares the name
        val k6 = SpecQuery(name = "Keyboard", vendorId = 1452, productId = 591)
        assertEquals(72.0, hours(k6)); assertEquals(4000.0, mah(k6))
        assertEquals(72.0, hours(SpecQuery(name = "Keychron K6")))
        assertNull(built.lookup(SpecQuery(name = "Keychron K6 Pro")))
        assertNull(built.lookup(SpecQuery(name = "Keychron K61")))
    }

    @Test fun replaceableBatteriesSaySoAndHaveNoCapacity() {
        val k380 = built.resolve(SpecQuery(name = "Keyboard K380"))
        assertEquals(17_520.0, k380.hours.value); assertNull(k380.mah.value)
        assertEquals("From the maker's spec (K380, replaceable battery)", k380.hours.sourceText)
        assertEquals(17_520.0, hours(SpecQuery(name = "M720 Triathlon")))
        assertTrue(built.resolve(SpecQuery(name = "M720 Triathlon")).hours.replaceable)
        // The K380s (Pebble Keys 2) rates 36 months: another model, no figure.
        assertNull(built.lookup(SpecQuery(name = "Keyboard K380s")))
        // A rechargeable one does not claim to be replaceable.
        assertEquals("From the maker's spec (MX Master 3)", built.resolve(SpecQuery(vendorId = 1133, productId = 45091)).hours.sourceText)
    }

    @Test fun aReolinkDoorbellGetsAFigureOnlyWhenItsModelNamesWhichOne() {
        assertEquals(3650.0, hours(SpecQuery(name = "Front door", model = "Reolink Video Doorbell (Battery)")))
        assertEquals(7000.0, mah(SpecQuery(model = "Reolink Video Doorbell (Battery)")))
        assertEquals(7200.0, hours(SpecQuery(name = "Front door", model = "Reolink Battery Video Doorbell (2nd Gen)")))
        assertNull(mah(SpecQuery(model = "Reolink Battery Video Doorbell (2nd Gen)"))) // not published
        assertNull(built.lookup(SpecQuery(name = "Front door", model = "Reolink Video Doorbell")))
        assertNull(built.lookup(SpecQuery(name = "Reolink Doorbell")))
    }

    @Test fun macsGetTheirRatedWebHoursFromTheModelId() {
        assertEquals(11.0, hours(SpecQuery(name = "MacBook Pro", model = "MacBookPro18,3")))
        assertEquals(12.0, hours(SpecQuery(name = "Rehan's MacBook Pro", model = "Mac14,5")))
        assertNull(mah(SpecQuery(model = "Mac14,5"))) // the Mac sends its own design capacity
        assertNull(built.lookup(SpecQuery(model = "Mac14,9")))
    }

    @Test fun theExactTextHomeAssistantShowsFindsTheOriginalDoorbellAndNotTheSecondGen() {
        val q = SpecQuery(name = "Front door", model = "Reolink Video Doorbell Battery")
        val m = built.lookup(q)
        assertEquals("Reolink Video Doorbell (Battery)", m?.spec?.model); assertEquals(SpecVia.MODEL, m?.via)
        assertEquals(3650.0, hours(q)); assertEquals(7000.0, mah(q))
        assertEquals(7200.0, hours(SpecQuery(model = "Reolink Battery Video Doorbell (2nd Gen)")))
        // A model text that is only part of either name does not pick one.
        assertNull(built.lookup(SpecQuery(model = "Reolink Video Doorbell")))
        assertNull(built.lookup(SpecQuery(model = "Reolink Battery Video Doorbell")))
    }
}
