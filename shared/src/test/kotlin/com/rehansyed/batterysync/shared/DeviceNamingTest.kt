package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceNamingTest {
    @Test fun aliasOnlyIsTheTitleWithNoModel() {
        assertEquals(DeviceNaming.Names("SMR's Watch", null), DeviceNaming.resolve("SMR's Watch", null))
    }

    @Test fun systemNameOnlyIsTheTitleWithNoModel() {
        assertEquals(DeviceNaming.Names("Pixel Buds Pro 2", null), DeviceNaming.resolve(null, "Pixel Buds Pro 2"))
    }

    @Test fun bothDifferentGiveAliasAsTitleAndSystemNameAsModel() {
        assertEquals(DeviceNaming.Names("SMR's Pixel Buds Pro 2", "Pixel Buds Pro 2"), DeviceNaming.resolve("SMR's Pixel Buds Pro 2", "Pixel Buds Pro 2"))
    }

    @Test fun bothEqualIgnoringCaseSpacingAndPunctuationShowOnce() {
        assertEquals(DeviceNaming.Names("Pixel Buds Pro 2", null), DeviceNaming.resolve("Pixel Buds Pro 2", "pixel  buds-pro 2"))
        assertEquals(DeviceNaming.Names("SMR's Watch", null), DeviceNaming.resolve("SMR's Watch", "SMRs watch"))
    }

    @Test fun blankAliasFallsBackToTheSystemName() {
        assertEquals(DeviceNaming.Names("Pixel Buds Pro 2", null), DeviceNaming.resolve("   ", "Pixel Buds Pro 2"))
        assertEquals(DeviceNaming.Names("Pixel Buds Pro 2", null), DeviceNaming.resolve("", "Pixel Buds Pro 2"))
    }

    @Test fun reportedModelBeatsTheSystemNameAsTheModel() {
        assertEquals(DeviceNaming.Names("SMR's Watch", "Google Pixel Watch 2"), DeviceNaming.resolve("SMR's Watch", "Pixel Watch 2 AB12", "Google Pixel Watch 2"))
    }

    @Test fun nothingKnownUsesTheFallback() {
        assertEquals(DeviceNaming.Names("AA:BB", null), DeviceNaming.resolve(null, " ", fallback = "AA:BB"))
    }

    @Test fun aRenameChangesTheTitleAndKeepsTheModel() {
        val before = DeviceNaming.resolve("SMR's Buds", "Pixel Buds Pro 2")
        val after = DeviceNaming.resolve("Rehan's Buds", "Pixel Buds Pro 2")
        assertEquals("SMR's Buds", before.name); assertEquals("Rehan's Buds", after.name)
        assertEquals("Pixel Buds Pro 2", after.model)
    }

    @Test fun modelLineHidesBlankAndRepeatedText() {
        assertNull(DeviceNaming.modelLine("Pixel Watch 2", null))
        assertNull(DeviceNaming.modelLine("Pixel Watch 2", " "))
        assertNull(DeviceNaming.modelLine("Pixel Watch 2", "pixel watch 2"))
        assertEquals("Google Pixel Watch 2", DeviceNaming.modelLine("SMR's Watch", "Google Pixel Watch 2"))
    }

    @Test fun ratedLifeStillMatchesWithAnAliasTitle() {
        assertNotNull(RatedLifeTable.lookup("SMR's Pixel Buds Pro 2"))
        // The model is preferred when it names a known earbuds model; else the title is used.
        assertEquals("Pixel Buds Pro 2", DeviceNaming.ratedLifeName("SMR's Buds", "Pixel Buds Pro 2"))
        assertEquals("SMR's Pixel Buds Pro 2", DeviceNaming.ratedLifeName("SMR's Pixel Buds Pro 2", null))
        assertEquals("SMR's Pixel Buds Pro 2", DeviceNaming.ratedLifeName("SMR's Pixel Buds Pro 2", "Some Model"))
        assertEquals(8.0, RatedLifeTable.lookup(DeviceNaming.ratedLifeName("SMR's Buds", "Pixel Buds Pro 2"))!!.earbudHours, 0.0)
    }

    @Test fun friendlyWatchModel() {
        assertEquals("Google Pixel Watch 2", DeviceNaming.friendlyWatchModel("Pixel Watch 2"))
        assertEquals("Google Pixel Watch 2", DeviceNaming.friendlyWatchModel("Google Pixel Watch 2".removePrefix("Google ")))
        assertEquals("SM-R960", DeviceNaming.friendlyWatchModel("SM-R960"))
        assertTrue(DeviceNaming.sameText("Google Pixel Watch 2", "google pixel watch 2"))
    }

    // ---- BatteryState JSON ----

    private fun state(name: String, model: String?) = BatteryState(
        deviceId = "AA:BB", name = name, kind = DeviceKind.EARBUDS, level = 60, chargeState = ChargeState.UNKNOWN, timestampMs = 1_000, model = model,
    )

    @Test fun modelRoundTripsThroughTheProtocolJson() {
        val s = state("SMR's Pixel Buds Pro 2", "Pixel Buds Pro 2")
        val back = Protocol.decodeState(Protocol.encode(s))!!
        assertEquals("SMR's Pixel Buds Pro 2", back.name); assertEquals("Pixel Buds Pro 2", back.model)
        assertEquals(s, back)
    }

    @Test fun jsonWithoutModelDecodesWithNull() {
        val old = """{"version":1,"deviceId":"AA:BB","name":"Pixel Buds Pro 2","kind":"EARBUDS","level":60,"chargeState":"UNKNOWN","timestampMs":1000}"""
        val back = Protocol.decodeState(old.encodeToByteArray())!!
        assertEquals("Pixel Buds Pro 2", back.name); assertNull(back.model)
    }

    @Test fun anOlderBuildIgnoresTheModelKey() {
        // An old build's decoder is the same Json with ignoreUnknownKeys: a payload with a key it does not know still decodes.
        val withUnknown = """{"deviceId":"AA:BB","name":"X","kind":"EARBUDS","level":60,"chargeState":"UNKNOWN","timestampMs":1000,"model":"M","someFutureKey":1}"""
        assertEquals("X", Protocol.decodeState(withUnknown.encodeToByteArray())!!.name)
    }

    // ---- the watch row's two writers ----

    private fun watch(name: String, model: String?, ts: Long, app: Long?, bt: Boolean? = null) = BatteryState(
        deviceId = "watch", name = name, model = model, kind = DeviceKind.WATCH, level = 50, chargeState = ChargeState.DISCHARGING, timestampMs = ts,
        appVersionCode = app, aliasFromBluetooth = bt,
    )

    @Test fun theBluetoothAliasBeatsTheWatchReportedNameAndTheReportSuppliesTheModel() {
        // The bug: the report named the row "Google Pixel Watch 2" and a Bluetooth alias could never replace it.
        val report = watch("Google Pixel Watch 2", null, 100, app = 7)
        val bt = watch("SMR's Watch", "Pixel Watch 2", 200, app = null, bt = true)
        val m = FreshestReading.merge(report, bt)
        assertEquals("SMR's Watch", m.name); assertEquals("Google Pixel Watch 2", m.model); assertEquals(true, m.aliasFromBluetooth)
    }

    @Test fun aWatchReportDoesNotUndoTheBluetoothAlias() {
        val row = watch("SMR's Watch", "Pixel Watch 2", 200, app = 7, bt = true)
        val report = watch("Google Pixel Watch 2", null, 300, app = 7)
        val m = FreshestReading.merge(row, report)
        assertEquals("SMR's Watch", m.name); assertEquals("Google Pixel Watch 2", m.model); assertEquals(300L, m.timestampMs)
        // The next Bluetooth reading keeps that model line (the longer text), so it does not flip between the two.
        val again = FreshestReading.merge(m, watch("SMR's Watch", "Pixel Watch 2", 400, app = null, bt = true))
        assertEquals("SMR's Watch", again.name); assertEquals("Google Pixel Watch 2", again.model)
    }

    @Test fun aWatchSideAliasDoesNotBeatTheBluetoothAlias() {
        val row = watch("SMR's Watch", "Pixel Watch 2", 200, app = 7, bt = true)
        val m = FreshestReading.merge(row, watch("Wrist", "Google Pixel Watch 2", 300, app = 7))
        assertEquals("SMR's Watch", m.name); assertEquals("Google Pixel Watch 2", m.model)
    }

    @Test fun aRenameOnTheWatchAppReachesARowThatHasNoBluetoothAlias() {
        val old = watch("SMR's Watch", "Google Pixel Watch 2", 100, app = 7)
        val renamed = watch("Rehan's Watch", "Google Pixel Watch 2", 300, app = 7)
        assertEquals("Rehan's Watch", FreshestReading.merge(old, renamed).name)
    }

    @Test fun aBluetoothOnlyRowFollowsTheAliasOnTheNextReading() {
        val first = watch("SMR's Watch", "Pixel Watch 2", 100, app = null, bt = true)
        val renamed = watch("Rehan's Watch", "Pixel Watch 2", 200, app = null, bt = true)
        val m = FreshestReading.merge(first, renamed)
        assertEquals("Rehan's Watch", m.name); assertEquals("Pixel Watch 2", m.model)
    }

    // ---- DeviceNaming.mergeNames (what Repository.record and refreshBluetoothName store) ----

    private fun buds(name: String, model: String? = null, bt: Boolean? = null, id: String = "AA:BB:CC:DD:EE:FF") = BatteryState(
        deviceId = id, name = name, model = model, kind = DeviceKind.EARBUDS, level = 60, chargeState = ChargeState.UNKNOWN, timestampMs = 1_000, aliasFromBluetooth = bt,
    )

    @Test fun aliasBeatsTheStoredNameAndTheOldNameBecomesTheModel() {
        val r = DeviceNaming.mergeNames(buds("Pixel Buds Pro 2"), buds("SMR's Pixel Buds Pro 2", bt = true))
        assertEquals(DeviceNaming.Resolved("SMR's Pixel Buds Pro 2", "Pixel Buds Pro 2", true), r)
    }

    @Test fun anOldStateWithoutModelGetsItFromThePreviousNameWhenTheTitleChanges() {
        // A source that reports a new title and no model of its own (the watch app's report on a row never named by Bluetooth).
        val r = DeviceNaming.mergeNames(buds("Pixel Buds Pro 2"), buds("SMR's Buds"))
        assertEquals("SMR's Buds", r.name); assertEquals("Pixel Buds Pro 2", r.model)
    }

    @Test fun aRenameInAndroidSettingsFollowsAndKeepsTheModel() {
        val r = DeviceNaming.mergeNames(buds("SMR's Buds", "Pixel Buds Pro 2", bt = true), buds("Rehan's Buds", "Pixel Buds Pro 2", bt = true))
        assertEquals(DeviceNaming.Resolved("Rehan's Buds", "Pixel Buds Pro 2", true), r)
    }

    @Test fun resettingTheAliasShowsTheSystemNameOnce() {
        val r = DeviceNaming.mergeNames(buds("SMR's Buds", "Pixel Buds Pro 2", bt = true), buds("Pixel Buds Pro 2", null, bt = true))
        assertEquals(DeviceNaming.Resolved("Pixel Buds Pro 2", null, true), r)
    }

    @Test fun anAliasEqualToTheStoredNameChangesNothing() {
        val stored = buds("SMR's Buds", "Pixel Buds Pro 2", bt = true)
        val r = DeviceNaming.mergeNames(stored, buds("SMR's Buds", "Pixel Buds Pro 2", bt = true))
        assertEquals(DeviceNaming.Resolved("SMR's Buds", "Pixel Buds Pro 2", true), r)
        assertEquals(stored, DeviceNaming.applyNames(stored, stored.copy(timestampMs = 1_000)))
    }

    @Test fun aBlankOrAddressNameNeverOverwritesAGoodName() {
        val stored = buds("SMR's Buds", "Pixel Buds Pro 2", bt = true)
        for (bad in listOf("", "   ", "AA:BB:CC:DD:EE:FF", "aa-bb-cc-dd-ee-01")) {
            val r = DeviceNaming.mergeNames(stored, buds(bad))
            assertEquals(DeviceNaming.Resolved("SMR's Buds", "Pixel Buds Pro 2", true), r)
        }
    }

    @Test fun aSourceThatCannotReadTheAliasKeepsTheTitleAndOffersItsNameAsTheModel() {
        // The collector's report of the same buds, built from the stored state or from its own name.
        val stored = buds("SMR's Buds", null, bt = true)
        val r = DeviceNaming.mergeNames(stored, buds("Pixel Buds Pro 2"))
        assertEquals(DeviceNaming.Resolved("SMR's Buds", "Pixel Buds Pro 2", true), r)
    }

    @Test fun aBluetoothReadingWithoutAnAliasKeepsTheStoredAlias() {
        // aliasFromBluetooth is false when the alias could not be read; the system name is then only a model candidate.
        val r = DeviceNaming.mergeNames(buds("SMR's Buds", "Pixel Buds Pro 2", bt = true), buds("Pixel Buds Pro 2", null, bt = null))
        assertEquals("SMR's Buds", r.name); assertEquals("Pixel Buds Pro 2", r.model)
    }

    @Test fun aFirstSightingIsStoredAsReported() {
        assertEquals(DeviceNaming.Resolved("SMR's Buds", "Pixel Buds Pro 2", true), DeviceNaming.mergeNames(null, buds("SMR's Buds", "Pixel Buds Pro 2", bt = true)))
        assertEquals(DeviceNaming.Resolved("Pixel Buds Pro 2", null, null), DeviceNaming.mergeNames(null, buds("Pixel Buds Pro 2", "pixel buds pro 2")))
    }

    @Test fun aBluetoothAliasOnAnOldStoredRowWithOtherCasingKeepsASingleLine() {
        val r = DeviceNaming.mergeNames(buds("Pixel Buds Pro 2"), buds("pixel buds pro 2", "Pixel Buds Pro 2", bt = true))
        assertNull(r.model)
    }

    @Test fun aUnmarkedStoredAliasFromAnOlderBuildIsNotTakenForTheModel() {
        // v0.1.2 stored the alias as the name with no model; a rename then must not turn the old alias into the model line.
        val r = DeviceNaming.mergeNames(buds("SMR's Buds"), buds("Rehan's Buds", "Pixel Buds Pro 2", bt = true))
        assertEquals("Rehan's Buds", r.name); assertEquals("Pixel Buds Pro 2", r.model)
    }

    @Test fun applyNamesWritesTheResolvedNamesOntoTheState() {
        val out = DeviceNaming.applyNames(buds("Pixel Buds Pro 2"), buds("SMR's Pixel Buds Pro 2", "Pixel Buds Pro 2", bt = true).copy(level = 80))
        assertEquals("SMR's Pixel Buds Pro 2", out.name); assertEquals("Pixel Buds Pro 2", out.model); assertEquals(80, out.level)
        assertTrue(DeviceNaming.looksLikeAddress("AA:BB:CC:DD:EE:FF")); assertFalse(DeviceNaming.looksLikeAddress("Pixel Buds Pro 2"))
    }

    @Test fun aliasFlagRoundTripsAndOldJsonDecodesWithNull() {
        val s = buds("SMR's Buds", "Pixel Buds Pro 2", bt = true)
        assertEquals(s, Protocol.decodeState(Protocol.encode(s))!!)
        val old = """{"deviceId":"AA:BB","name":"X","kind":"EARBUDS","level":60,"chargeState":"UNKNOWN","timestampMs":1000}"""
        assertNull(Protocol.decodeState(old.encodeToByteArray())!!.aliasFromBluetooth)
    }

    @Test fun macStateCarriesTheModelIdAsTheModelLine() {
        val s = MacMerge.macState(MacInfo(id = "u", name = "Rehan's MacBook Pro", model = "Mac15,6", battery = MacBattery(level = 50)), 0, 0)!!
        assertEquals("Rehan's MacBook Pro", s.name); assertEquals("Mac15,6", s.model)
        assertNull(MacMerge.macState(MacInfo(id = "u", name = "Mac15,6", model = "Mac15,6", battery = MacBattery(level = 50)), 0, 0)!!.model)
    }
}
