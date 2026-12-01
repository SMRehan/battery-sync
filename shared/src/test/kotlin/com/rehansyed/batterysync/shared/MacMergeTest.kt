package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacMergeTest {
    private val addr = "02:00:5E:10:00:01"
    private val t0 = 1_800_000_000_000L

    private fun phoneBuds(
        level: Int = 80, left: Int? = null, right: Int? = null, case: Int? = null,
        at: Long = t0, connected: Boolean = true, readingAt: Long? = null,
        leftC: Boolean? = null, id: String = addr, name: String = "Pixel Buds Pro 2",
    ) = BatteryState(
        deviceId = id, name = name, kind = DeviceKind.EARBUDS, level = level, chargeState = ChargeState.UNKNOWN,
        connected = connected, timestampMs = at, readingAtMs = readingAt,
        leftLevel = left, rightLevel = right, caseLevel = case, leftCharging = leftC,
        partsAtMs = if (left != null || right != null || case != null) at else null,
        leftSeenMs = left?.let { at }, rightSeenMs = right?.let { at }, caseSeenMs = case?.let { at },
    )

    private fun macDev(
        a: String? = addr, level: Int? = null, left: Int? = null, right: Int? = null, case: Int? = null,
        leftC: Boolean? = null, rightC: Boolean? = null, caseC: Boolean? = null, at: Long = t0, name: String = "Pixel Buds Pro 2", kind: String = "EARBUDS",
    ) = MacDevice(addr = a, name = name, kind = kind, level = level, left = left, right = right, case = case,
        leftCharging = leftC, rightCharging = rightC, caseCharging = caseC, readingAtMs = at)

    // ---- addresses ----

    @Test fun addressVariantsNormaliseTheSame() {
        listOf("02:00:5e:10:00:01", "02-00-5E-10-00-01", "02005e100001", "02:00:5E:10:00:01", " 02:00:5e:10:00:01 ").forEach {
            assertEquals(it, addr, MacMerge.normalizeAddress(it))
        }
        assertNull(MacMerge.normalizeAddress(null)); assertNull(MacMerge.normalizeAddress("")); assertNull(MacMerge.normalizeAddress("02:00:5E"))
        assertNull(MacMerge.normalizeAddress("ZZ:00:5E:10:00:01")); assertNull(MacMerge.normalizeAddress("phone"))
    }

    @Test fun matchesByAddressWhateverTheCaseOrSeparator() {
        val known = listOf(phoneBuds(), phoneBuds(id = "11:22:33:44:55:66", name = "Other"))
        listOf("02-00-5e-10-00-01", "02005E100001", "02:00:5e:10:00:01").forEach {
            assertEquals(addr, MacMerge.match(macDev(a = it), known)?.deviceId)
        }
        assertNull(MacMerge.match(macDev(a = "AA:AA:AA:AA:AA:AA"), known))
    }

    @Test fun anAddressThatNoRowHasIsNotMatchedByName() {
        // Same name and kind, but the Mac gave a different address: another device.
        assertNull(MacMerge.match(macDev(a = "AA:AA:AA:AA:AA:AA"), listOf(phoneBuds())))
    }

    @Test fun nameAndKindFallbackOnlyWithoutAnAddress() {
        val known = listOf(phoneBuds(), phoneBuds(id = "11:22:33:44:55:66", name = "Speaker X").copy(kind = DeviceKind.SPEAKER))
        assertEquals(addr, MacMerge.match(macDev(a = null, name = "  pixel buds PRO 2 "), known)?.deviceId)
        assertNull(MacMerge.match(macDev(a = null, name = "Pixel Buds Pro 2", kind = "SPEAKER"), known)) // same name, other kind
        assertNull(MacMerge.match(macDev(a = null, name = "Nope"), known))
        assertNull(MacMerge.match(macDev(a = null, name = ""), known))
        assertEquals("11:22:33:44:55:66", MacMerge.match(macDev(a = "garbage", name = "Speaker X", kind = "SPEAKER"), known)?.deviceId)
    }

    @Test fun phoneWatchAndMacRowsAreNeverMatched() {
        val phone = BatteryState(deviceId = "phone", name = "Pixel", kind = DeviceKind.OTHER, level = 50, chargeState = ChargeState.UNKNOWN, timestampMs = t0)
        val mac = phoneBuds(id = "mac:abc", name = "Pixel Buds Pro 2")
        val wbt = phoneBuds(id = "watchbt:$addr")
        assertNull(MacMerge.match(macDev(a = null), listOf(phone, mac, wbt)))
        assertNull(MacMerge.match(macDev(), listOf(wbt)))
    }

    // ---- merge ----

    @Test fun phoneOnlyIsUntouchedWhenTheMacHasNoValues() {
        val p = phoneBuds(left = 70, right = 71)
        val r = MacMerge.merge(p, macDev(), t0 + 5 * 60_000)
        assertEquals(p, r)
        assertNull(r.valueSources)
    }

    @Test fun macOnlyDeviceBecomesAnAccessory() {
        val s = MacMerge.macOnly(macDev(level = 64, at = t0 + 7), macAtMs = t0 + 7)!!
        assertEquals(addr, s.deviceId); assertEquals(DeviceKind.EARBUDS, s.kind); assertEquals(64, s.level)
        assertTrue(s.fromMac); assertTrue(s.connected); assertEquals(t0 + 7, s.timestampMs)
        assertEquals(mapOf("level" to "mac"), s.valueSources)
        assertNull(s.leftLevel)
        assertNull(MacMerge.macOnly(macDev(), t0)) // no level at all: nothing to show
    }

    @Test fun macOnlyLevelFollowsTheLowerBudThenTheCase() {
        assertEquals(60, MacMerge.macOnly(macDev(left = 70, right = 60, case = 90), t0)!!.level)
        assertEquals(90, MacMerge.macOnly(macDev(case = 90), t0)!!.level)
        val s = MacMerge.macOnly(macDev(left = 70, case = 90, leftC = true, caseC = false), t0)!!
        assertEquals(true, s.leftCharging); assertNull(s.rightCharging); assertEquals(false, s.caseCharging)
        assertEquals("mac", s.valueSources!!["caseCharging"]); assertEquals(t0, s.caseSeenMs)
    }

    @Test fun bothSeeItAndThePhoneIsNewerKeepsThePhone() {
        val p = phoneBuds(level = 80, at = t0 + 60_000)
        val r = MacMerge.merge(p, macDev(level = 50, at = t0), t0 + 60_000)
        assertEquals(80, r.level)
        assertNull(r.valueSources)
        assertFalse(MacMerge.shownChanged(p, r))
    }

    @Test fun bothSeeItAndTheMacIsNewerTakesTheMac() {
        val p = phoneBuds(level = 80, at = t0)
        val macAt = t0 + 5 * 60_000
        val r = MacMerge.merge(p, macDev(level = 55, at = macAt), macAt)
        assertEquals(55, r.level)
        assertEquals("mac", r.valueSources!!["level"])
        assertEquals(macAt, r.readingAtMs)
        assertEquals(t0, r.timestampMs) // the link reading keeps its own time
        assertEquals(addr, r.deviceId); assertFalse(r.fromMac)
        assertTrue(MacMerge.shownChanged(p, r))
    }

    @Test fun readingAtCountsForThePhonesNewestReading() {
        // A Fast Pair reading without the link (readingAtMs) is the phone's newest one.
        val p = phoneBuds(level = 80, at = t0, connected = false, readingAt = t0 + 4 * 60_000)
        val r = MacMerge.merge(p, macDev(level = 55, at = t0 + 4 * 60_000 + 20_000), t0 + 4 * 60_000 + 20_000)
        assertEquals(80, r.level) // only 20 s newer
    }

    @Test fun toleranceBoundary() {
        val p = phoneBuds(level = 80, at = t0)
        assertEquals(80, MacMerge.merge(p, macDev(level = 55, at = t0 + 30_000), t0 + 30_000).level)  // exactly 30 s: phone
        assertEquals(55, MacMerge.merge(p, macDev(level = 55, at = t0 + 30_001), t0 + 30_001).level)  // just over: Mac
        assertEquals(80, MacMerge.merge(p, macDev(level = 55, at = t0 - 5_000), t0 - 5_000).level)   // older: phone
    }

    @Test fun macCaseFillsInWhilePhoneKeepsLeftAndRight() {
        val p = phoneBuds(level = 70, left = 70, right = 72, case = null, at = t0)
        val r = MacMerge.merge(p, macDev(left = 65, right = 66, case = 88, at = t0 + 10_000), t0 + 10_000)
        assertEquals(70, r.leftLevel); assertEquals(72, r.rightLevel) // Mac only 10 s newer: phone wins
        assertEquals(88, r.caseLevel)
        assertEquals(mapOf("level" to "phone", "left" to "phone", "right" to "phone", "case" to "mac"), r.valueSources)
        assertEquals(70, r.level)
        assertEquals(t0 + 10_000, r.caseSeenMs); assertEquals(88, r.lastCaseLevel)
        assertEquals(t0 + 10_000, r.partsAtMs)
    }

    @Test fun staleLeftLosesToAFreshMacWhileTheFreshRightKeeps() {
        val p = phoneBuds(level = 60, left = 60, right = 90, at = t0).copy(leftSeenMs = t0 - 10 * 60_000, rightSeenMs = t0)
        val r = MacMerge.merge(p, macDev(left = 75, right = 80, at = t0 + 20_000), t0 + 20_000)
        assertEquals(75, r.leftLevel) // phone's left is 10 min older
        assertEquals(90, r.rightLevel) // phone's right only 20 s older
        assertEquals("mac", r.valueSources!!["left"]); assertEquals("phone", r.valueSources!!["right"])
        assertEquals(75, r.level) // earbuds follow the lower bud when the Mac gave parts but no level
        assertEquals("mac", r.valueSources!!["level"])
    }

    @Test fun chargingFlagsAreMergedPerFlag() {
        val p = phoneBuds(level = 70, left = 70, right = 70, at = t0, leftC = false)
        val r = MacMerge.merge(p, macDev(left = 70, right = 70, leftC = true, rightC = true, at = t0 + 2 * 60_000), t0 + 2 * 60_000)
        assertEquals(true, r.leftCharging)  // Mac newer than the phone's left reading by > 30 s
        assertEquals(true, r.rightCharging) // phone had none
        assertEquals("mac", r.valueSources!!["leftCharging"]); assertEquals("mac", r.valueSources!!["rightCharging"])
        val keep = MacMerge.merge(p, macDev(left = 70, right = 70, leftC = true, at = t0 + 10_000), t0 + 10_000)
        assertEquals(false, keep.leftCharging) // within tolerance: the phone's flag
    }

    @Test fun aFlagWithoutItsPartLevelIsDropped() {
        val p = phoneBuds(level = 70)
        val r = MacMerge.merge(p, macDev(level = 70, rightC = true, at = t0 + 5 * 60_000), t0 + 5 * 60_000)
        assertNull(r.rightCharging)
    }

    @Test fun anEarlierMacValueIsReplacedAndDroppedWhenNoLongerReported() {
        val p = phoneBuds(level = 80, at = t0)
        val first = MacMerge.merge(p, macDev(level = 55, case = 90, at = t0 + 5 * 60_000), t0 + 5 * 60_000)
        assertEquals(90, first.caseLevel)
        // The Mac's next reading is older than what the first merge stamped by less than 30 s: it still replaces its own value.
        val second = MacMerge.merge(first, macDev(level = 54, case = 89, at = t0 + 5 * 60_000 + 10_000), t0 + 5 * 60_000 + 10_000)
        assertEquals(54, second.level); assertEquals(89, second.caseLevel)
        val third = MacMerge.merge(second, macDev(level = 54, at = t0 + 7 * 60_000), t0 + 7 * 60_000)
        assertNull(third.caseLevel)
        assertEquals(54, third.level)
    }

    @Test fun disconnectedPhoneRowGetsAFreshMacLevelAndStopsBeingStale() {
        val p = phoneBuds(level = 80, at = t0, connected = false)
        val macAt = t0 + 20 * 60_000
        val r = MacMerge.merge(p, macDev(level = 77, at = macAt), macAt)
        assertEquals(77, r.level); assertFalse(r.connected)
        assertTrue(DisplayRules.linkless(r)); assertFalse(DisplayRules.isStale(r, macAt + 60_000))
        assertTrue(DisplayRules.isStale(p, macAt + 60_000))
    }

    @Test fun macReadingTimeIsClampedToNow() {
        val d = macDev(at = t0 + 3_600_000)
        assertEquals(t0 + 1000, MacMerge.readingAt(d, t0, t0 + 1000))
        assertEquals(t0 + 500, MacMerge.readingAt(MacDevice(), t0 + 500, t0 + 1000))
    }

    @Test fun macDeviceWithNoAddressGetsAStableOwnId() {
        val d = macDev(a = null, level = 40, name = "Magic Keyboard", kind = "OTHER")
        val s = MacMerge.macOnly(d, t0)!!
        // The Mac says OTHER, the name says keyboard: the kind is part of the key.
        assertEquals("macdev:magic keyboard|KEYBOARD", s.deviceId)
        assertEquals(s.deviceId, MacMerge.accessoryId(d.copy(name = " MAGIC keyboard ")))
        assertEquals("macdev:thing|OTHER", MacMerge.macOnly(macDev(a = null, level = 40, name = "Thing", kind = "OTHER"), t0)!!.deviceId)
        assertEquals("Magic Keyboard", s.name)
    }

    @Test fun unknownKindFallsBackToTheName() {
        assertEquals(DeviceKind.EARBUDS, MacMerge.kindOf(MacDevice(name = "AirPods Pro", kind = "CAR_SEAT")))
        assertEquals(DeviceKind.HEADPHONES, MacMerge.kindOf(MacDevice(name = "x", kind = "headphones")))
        assertEquals(DeviceKind.OTHER, MacMerge.kindOf(MacDevice(name = "Thing")))
    }

    // ---- the Mac itself ----

    @Test fun macStateFromTheBattery() {
        val info = MacInfo(
            id = "u-1", name = "MacBook Pro", model = "Mac15,6",
            battery = MacBattery(level = 81, charging = true, external = true, minutesToFull = 42, minutesToEmpty = 65535, healthPct = 94f, cycles = 212, tempC = 31.2f, voltageMv = 12850, currentMa = 640),
        )
        val s = MacMerge.macState(info, sentAtMs = t0 + 5_000, nowMs = t0 + 6_000)!!
        assertEquals("mac:u-1", s.deviceId); assertEquals("MacBook Pro", s.name); assertEquals(DeviceKind.LAPTOP, s.kind)
        assertEquals(81, s.level); assertEquals(ChargeState.CHARGING, s.chargeState); assertEquals(42, s.minutesToTarget)
        assertEquals(94f, s.healthPct); assertEquals(31.2f, s.temperatureC); assertEquals(12850, s.voltageMv); assertEquals(640, s.currentMa)
        assertTrue(s.connected); assertTrue(s.fromMac); assertEquals(t0 + 5_000, s.timestampMs)
        assertEquals("mac", s.valueSources!!["level"])
    }

    @Test fun macChargeStates() {
        fun st(b: MacBattery) = MacMerge.macState(MacInfo(id = "u", battery = b), t0, t0)!!.chargeState
        assertEquals(ChargeState.DISCHARGING, st(MacBattery(level = 50, charging = false, external = false)))
        assertEquals(ChargeState.NOT_CHARGING, st(MacBattery(level = 80, charging = false, external = true)))
        assertEquals(ChargeState.FULL, st(MacBattery(level = 100, charging = false, external = true)))
        assertEquals(ChargeState.UNKNOWN, st(MacBattery(level = 50)))
        // Discharging: the time left, and the unknown marker 65535 is ignored.
        assertEquals(190, MacMerge.macState(MacInfo(id = "u", battery = MacBattery(level = 50, charging = false, minutesToEmpty = 190)), t0, t0)!!.minutesToTarget)
        assertNull(MacMerge.macState(MacInfo(id = "u", battery = MacBattery(level = 50, minutesToEmpty = 65535)), t0, t0)!!.minutesToTarget)
    }

    @Test fun macWithoutBatteryOrIdHasNoRow() {
        assertNull(MacMerge.macState(MacInfo(id = "u"), t0, t0))
        assertNull(MacMerge.macState(MacInfo(id = "u", battery = MacBattery(charging = true)), t0, t0))
        assertNull(MacMerge.macState(MacInfo(battery = MacBattery(level = 50)), t0, t0))
        assertEquals("Mac15,6", MacMerge.macState(MacInfo(id = "u", model = "Mac15,6", battery = MacBattery(level = 50)), t0, t0)!!.name)
    }

    // ---- the state stays decodable by builds that do not know the new fields ----

    @Test fun newFieldsRoundTripAndOldJsonDecodes() {
        val s = MacMerge.macOnly(macDev(level = 64), t0)!!
        val back = Protocol.decodeState(Protocol.encode(s))!!
        assertEquals(s, back)
        val old = """{"version":1,"deviceId":"x","name":"X","kind":"EARBUDS","level":5,"chargeState":"UNKNOWN","timestampMs":1}"""
        val d = Protocol.decodeState(old.toByteArray())!!
        assertFalse(d.fromMac); assertNull(d.valueSources)
        val withFuture = """{"deviceId":"x","name":"X","kind":"LAPTOP","level":5,"chargeState":"UNKNOWN","timestampMs":1,"somethingNew":1}"""
        assertEquals(DeviceKind.LAPTOP, Protocol.decodeState(withFuture.toByteArray())!!.kind)
    }

    @Test fun sourceNotes() {
        assertNull(MacMerge.sourceNote(phoneBuds()))
        assertEquals("From your Mac.", MacMerge.sourceNote(MacMerge.macOnly(macDev(level = 50), t0)!!)!!.first)
        val p = phoneBuds(level = 70, left = 70, right = 72, case = null, at = t0)
        val r = MacMerge.merge(p, macDev(case = 88, caseC = true, at = t0 + 10_000), t0 + 10_000)
        val n = MacMerge.sourceNote(r)!!
        assertEquals("Partly from your Mac.", n.first)
        assertEquals("The Mac read the case and charging state more recently than this phone.", n.second)
        val lvl = MacMerge.merge(phoneBuds(at = t0), macDev(level = 40, at = t0 + 120_000), t0 + 120_000)
        assertEquals("The Mac read the level more recently than this phone.", MacMerge.sourceNote(lvl)!!.second)
    }
}
