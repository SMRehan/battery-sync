package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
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

    private fun watch(name: String, model: String?, ts: Long, app: Long?) = BatteryState(
        deviceId = "watch", name = name, model = model, kind = DeviceKind.WATCH, level = 50, chargeState = ChargeState.DISCHARGING, timestampMs = ts, appVersionCode = app,
    )

    @Test fun watchAppReportNamesTheRowAndABluetoothReadingDoesNotUndoIt() {
        val report = watch("SMR's Watch", "Google Pixel Watch 2", 100, app = 7)
        val bt = watch("Pixel Watch 2 AB12", null, 200, app = null)
        val m = FreshestReading.merge(report, bt)
        assertEquals("SMR's Watch", m.name); assertEquals("Google Pixel Watch 2", m.model); assertEquals(200L, m.timestampMs)
    }

    @Test fun aRenameOnTheWatchAppReachesTheRow() {
        val old = watch("SMR's Watch", "Google Pixel Watch 2", 100, app = 7)
        val renamed = watch("Rehan's Watch", "Google Pixel Watch 2", 300, app = 7)
        assertEquals("Rehan's Watch", FreshestReading.merge(old, renamed).name)
    }

    @Test fun aBluetoothOnlyRowFollowsTheAliasOnTheNextReading() {
        val first = watch("SMR's Watch", "Pixel Watch 2", 100, app = null)
        val renamed = watch("Rehan's Watch", "Pixel Watch 2", 200, app = null)
        assertEquals("Rehan's Watch", FreshestReading.merge(first, renamed).name)
    }

    @Test fun macStateCarriesTheModelIdAsTheModelLine() {
        val s = MacMerge.macState(MacInfo(id = "u", name = "Rehan's MacBook Pro", model = "Mac15,6", battery = MacBattery(level = 50)), 0, 0)!!
        assertEquals("Rehan's MacBook Pro", s.name); assertEquals("Mac15,6", s.model)
        assertNull(MacMerge.macState(MacInfo(id = "u", name = "Mac15,6", model = "Mac15,6", battery = MacBattery(level = 50)), 0, 0)!!.model)
    }
}
