package com.rehansyed.batterysync.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthEstimatorTest {
    private val est = HealthEstimator()
    private fun session(start: Int, end: Int, mah: Double, t: Long, sleep: Double = 0.0, m: HealthMethod = HealthMethod.CHARGE_COUNTER) =
        ChargeSessionMeasurement(m, start, end, mah, sleep, t)

    @Test fun shortSessionsAreIgnored() {
        assertNull(est.sessionCapacity(session(50, 100, 2000.0, 1), 4550.0))
    }

    @Test fun capacityFromSession() {
        // 20 → 100 % (80 points) taking 3174 mAh ⇒ 3968 mAh, the Pixel 8's learned capacity.
        assertEquals(3967.5, est.sessionCapacity(session(20, 100, 3174.0, 1), 4550.0)!!, 0.5)
    }

    @Test fun implausibleSessionsAreRejected() {
        assertNull(est.sessionCapacity(session(20, 100, 6000.0, 1), 4550.0)) // 165 %
        assertNull(est.sessionCapacity(session(20, 100, 1000.0, 1), 4550.0)) // 27 %
    }

    @Test fun deepSleepOnlyMattersForIntegration() {
        assertNull(est.sessionCapacity(session(20, 100, 3174.0, 1, 0.5, HealthMethod.CURRENT_INTEGRATION), 4550.0))
        assertNotNull(est.sessionCapacity(session(20, 100, 3174.0, 1, 0.5, HealthMethod.CHARGE_COUNTER), 4550.0))
    }

    @Test fun estimateAveragesLastFive() {
        val sessions = (1..7).map { session(20, 100, 3100.0 + it * 10, it.toLong()) }
        val e = est.estimate(HealthMethod.CHARGE_COUNTER, sessions, 4550.0)!!
        assertEquals(5, e.sessionsUsed)
        assertEquals((3130.0 + 3170.0) / 2 / 0.8, e.capacityMah, 0.01)
        assertEquals(e.capacityMah / 4550.0 * 100, e.healthPct, 0.01)
    }

    @Test fun pickDefaultPrefersKernelThenMostSamplesNeverSystemIndex() {
        val a = HealthEstimate(HealthMethod.CHARGE_COUNTER, 3900.0, 85.7, 5, 1.0)
        val b = HealthEstimate(HealthMethod.CURRENT_INTEGRATION, 3800.0, 83.5, 2, 1.0)
        val soh = HealthEstimate(HealthMethod.SYSTEM_STATE_OF_HEALTH, 4550.0, 100.0, 1, 0.0)
        val kernel = HealthEstimate(HealthMethod.PRIVILEGED_LEARNED_CAPACITY, 3950.0, 86.8, 1, 0.0)
        assertEquals(a, est.pickDefault(listOf(a, b)))
        assertEquals(a, est.pickDefault(listOf(soh, a, b)))
        assertEquals(kernel, est.pickDefault(listOf(soh, a, b, kernel)))
        assertEquals(soh, est.pickDefault(listOf(soh))) // only method available: shown, labelled
    }
}

class WearModelTest {
    @Test fun fullChargeIsOneCycle() {
        assertEquals(1.0, WearModel.wear(0, 100), 1e-9)
    }

    @Test fun stoppingAt80IsMuchCheaper() {
        val to80 = WearModel.wear(20, 80)
        val to100 = WearModel.wear(20, 100)
        assertTrue("20→80 = $to80 should be under half of 20→100 = $to100", to80 < to100 / 2)
    }

    @Test fun dischargeHasNoWear() {
        assertEquals(0.0, WearModel.wear(80, 20), 0.0)
    }

    @Test fun voltageIsMonotonic() {
        (0 until 100).forEach { assertTrue(WearModel.voltageAt(it + 1) >= WearModel.voltageAt(it)) }
    }
}

class PredictorTest {
    private val p = Predictor()
    private val hour = 3_600_000L

    @Test fun recentRateFromSteadyDrain() {
        val pts = (0..6).map { LevelPoint(it * 15 * 60_000L, 80 - it * 2, false, 10) } // 8 %/h
        assertEquals(8.0, p.recentDischargeRate(pts, 90 * 60_000L)!!, 0.01)
    }

    @Test fun recentRateIgnoresChargingBeforeUnplug() {
        val pts = listOf(
            LevelPoint(0, 50, true, 10), LevelPoint(30 * 60_000L, 60, true, 10),
            LevelPoint(40 * 60_000L, 60, false, 10), LevelPoint(70 * 60_000L, 58, false, 10),
        )
        assertEquals(4.0, p.recentDischargeRate(pts, 70 * 60_000L)!!, 0.01)
    }

    @Test fun minutesUntilLevelWithRecentRateOnly() {
        val pred = p.minutesUntilLevel(82, 30, 0, 0, recentRate = 10.0, profile = emptyMap())!!
        assertEquals(312, pred.minutes)
        assertEquals(Prediction.Basis.RECENT_ONLY, pred.basis)
    }

    @Test fun profileShapesLaterHours() {
        val quietNight = (0 until 168).associateWith { if (it in 0..6) 1.0 else 10.0 }
        val pred = p.minutesUntilLevel(50, 40, 0, nowHourOfWeek = 0, recentRate = null, profile = quietNight)!!
        assertEquals(Prediction.Basis.PROFILE_ONLY, pred.basis)
        // 7 h at 1 %/h then 3 % at 10 %/h = 7 h + 18 min.
        assertEquals(7 * 60 + 18, pred.minutes)
    }

    @Test fun profileUsesMedianPerHour() {
        val pts = listOf(
            LevelPoint(0, 90, false, 5), LevelPoint(hour, 80, false, 5),
            LevelPoint(hour * 168, 90, false, 5), LevelPoint(hour * 169, 86, false, 5),
            LevelPoint(hour * 336, 90, false, 5), LevelPoint(hour * 337, 84, false, 5),
        )
        assertEquals(6.0, p.dischargeProfile(pts)[5]!!, 0.01)
    }

    @Test fun chargeTimeTapersAbove80() {
        val linear = p.minutesUntilCharged(20, 80, 60.0)!!
        val tapered = p.minutesUntilCharged(80, 100, 60.0)!!
        assertEquals(60, linear)
        assertTrue(tapered > 20)
    }
}

class CurrentCalibrationTest {
    @Test fun milliampsWithInvertedSign() {
        val c = CurrentCalibration.calibrate(listOf(-412, -390, -500, -455, -420), charging = true)!!
        assertEquals(1000, c.multiplierToMicroAmps)
        assertTrue(c.invertSign)
        assertEquals(412_000L, c.toMicroAmps(-412))
    }

    @Test fun pixelReportsDocumentedUnits() {
        val c = CurrentCalibration.calibrate(listOf(1_605_000, 1_568_750, 1_590_000, 1_600_000, 1_610_000), charging = true)!!
        assertEquals(CurrentCalibration.DEFAULT, c)
    }
}

class DisplayRulesTest {
    private val now = 10 * 3_600_000L
    private fun s(id: String, kind: DeviceKind, level: Int, ageMin: Long = 0, connected: Boolean = true, charging: Boolean = false) =
        BatteryState(deviceId = id, name = id, kind = kind, level = level,
            chargeState = if (charging) ChargeState.CHARGING else ChargeState.DISCHARGING,
            connected = connected, timestampMs = now - ageMin * 60_000)

    @Test fun orderPhoneFirstThenConnectedThenLowest() {
        val list = listOf(
            s("headphones", DeviceKind.HEADPHONES, 47, connected = false),
            s("controller", DeviceKind.CONTROLLER, 12),
            s("watch", DeviceKind.WATCH, 100),
            s("phone", DeviceKind.PHONE, 82),
        )
        assertEquals(listOf("phone", "controller", "watch", "headphones"), DisplayRules.order(list, now).map { it.deviceId })
    }

    @Test fun neverChargingWhenStale() {
        assertTrue(DisplayRules.displayCharging(s("p", DeviceKind.PHONE, 50, charging = true), now))
        assertFalse(DisplayRules.displayCharging(s("p", DeviceKind.PHONE, 50, ageMin = 31, charging = true), now))
        assertFalse(DisplayRules.displayCharging(s("p", DeviceKind.PHONE, 50, connected = false, charging = true), now))
    }

    @Test fun familyRules() {
        assertEquals(DisplayRules.Family.PHONE, DisplayRules.family(s("phone", DeviceKind.PHONE, 82), now))
        assertEquals(DisplayRules.Family.LOW, DisplayRules.family(s("c", DeviceKind.CONTROLLER, 12), now))
        assertEquals(DisplayRules.Family.ACCESSORY, DisplayRules.family(s("c", DeviceKind.CONTROLLER, 12, charging = true), now))
        assertEquals(DisplayRules.Family.STALE, DisplayRules.family(s("h", DeviceKind.HEADPHONES, 47, connected = false), now))
    }

    @Test fun budsMergeRule() {
        assertTrue(DisplayRules.mergeBuds(64, 58, false, false))
        assertFalse(DisplayRules.mergeBuds(80, 50, false, false))
        assertFalse(DisplayRules.mergeBuds(64, 58, true, false))
    }

    @Test fun shortAges() {
        assertEquals("now", DisplayRules.shortAge(30_000))
        assertEquals("4m", DisplayRules.shortAge(4 * 60_000))
        assertEquals("2h", DisplayRules.shortAge(125 * 60_000))
        assertEquals("3d", DisplayRules.shortAge(3 * 24 * 3_600_000L))
    }
}

class AccessoryHealthTest {
    private val min = 60_000L

    /** One discharge from 100 to 10 over [hours] of use, readings every 10 min. */
    private fun cycle(startMs: Long, hours: Double): List<LevelPoint> {
        val steps = (hours * 6).toInt()
        val pts = (0..steps).map { i -> LevelPoint(startMs + i * 10 * min, 100 - (90 * i / steps), false, 0) }
        return pts + LevelPoint(pts.last().timestampMs + min, 10, true, 0)
    }

    @Test fun needsThreeCycles() {
        val two = cycle(0, 6.0) + cycle(100 * 60 * min, 6.0)
        assertNull(AccessoryHealth().estimate(two, ratedHours = 8.0))
    }

    @Test fun healthFromUseTimePerCharge() {
        // 90 points in 6 h ⇒ 6.67 h per 100 %; rated 8 h ⇒ 83 %.
        val pts = cycle(0, 6.0) + cycle(1000 * min, 6.0) + cycle(2000 * min, 6.0)
        val e = AccessoryHealth().estimate(pts, ratedHours = 8.0)!!
        assertEquals(3, e.cycles)
        assertEquals(6.67, e.hoursPerFullCharge, 0.05)
        assertEquals(83.3, e.healthPct, 0.6)
    }

    @Test fun longGapsAreNotUseTime() {
        val pts = listOf(
            LevelPoint(0, 95, false, 0), LevelPoint(60 * min, 80, false, 0),
            LevelPoint(10 * 60 * min, 78, false, 0), // 9 h in the case drawer, not use
            LevelPoint(11 * 60 * min, 20, false, 0),
        )
        val c = AccessoryHealth().cycles(pts).single()
        assertEquals(2 * 60 * min, c.activeMs)
    }
}

class ProtocolTest {
    @Test fun roundTrip() {
        val s = BatteryState(deviceId = "phone", name = "Pixel 8", kind = DeviceKind.PHONE, level = 82,
            chargeState = ChargeState.CHARGING, currentMa = 1605, temperatureC = 24.8f, timestampMs = 1L)
        assertEquals(s, Protocol.decodeState(Protocol.encode(s)))
        assertEquals(listOf(s), Protocol.decodeDevices(Protocol.encodeDevices(listOf(s))))
    }

    @Test fun ignoresUnknownKeysAndGarbage() {
        val json = """{"deviceId":"watch","name":"W","kind":"WATCH","level":5,"chargeState":"FULL","timestampMs":2,"future":true}"""
        assertEquals(5, Protocol.decodeState(json.encodeToByteArray())!!.level)
        assertNull(Protocol.decodeState("nope".encodeToByteArray()))
    }
}

class UpdateRulesTest {
    private val assets = listOf(
        UpdateRules.Asset("battery-sync-phone-41.apk", "https://github.com/x/battery-sync/releases/download/v0.2.0/battery-sync-phone-41.apk"),
        UpdateRules.Asset("battery-sync-watch-41.apk", "https://github.com/x/battery-sync/releases/download/v0.2.0/battery-sync-watch-41.apk"),
        UpdateRules.Asset("checksums.txt", "https://github.com/x/battery-sync/releases/download/v0.2.0/checksums.txt"),
    )
    private val release = UpdateRules.release("v0.2.0", "notes", "https://github.com/x/battery-sync/releases/tag/v0.2.0", assets)

    @Test fun parsesAssets() {
        assertEquals(41L, release.phoneCode)
        assertEquals(41L, release.watchCode)
        assertEquals("0.2.0", release.versionName)
    }

    @Test fun phoneOfferedOnlyWhenNewer() {
        assertTrue(UpdateRules.offerPhone(release, installedCode = 40))
        assertFalse(UpdateRules.offerPhone(release, installedCode = 41))
        assertFalse(UpdateRules.offerPhone(null, installedCode = 1))
    }

    @Test fun watchOfferedOnlyWhenWatchIsBehind() {
        assertTrue(UpdateRules.offerWatch(release, watchKnown = true, watchCode = 40))
        assertFalse(UpdateRules.offerWatch(release, watchKnown = true, watchCode = 41))
        assertFalse(UpdateRules.offerWatch(release, watchKnown = true, watchCode = 42))
    }

    @Test fun watchThatNeverReportedIsBehindButNoWatchMeansNoOffer() {
        assertTrue(UpdateRules.offerWatch(release, watchKnown = true, watchCode = null))
        assertFalse(UpdateRules.offerWatch(release, watchKnown = false, watchCode = null))
    }

    @Test fun releaseWithoutWatchAssetOffersNothingForWatch() {
        val phoneOnly = UpdateRules.release("v0.2.1", "", "", assets.take(1))
        assertFalse(UpdateRules.offerWatch(phoneOnly, watchKnown = true, watchCode = 1))
    }

    @Test fun onlyGithubHostsAllowed() {
        assertTrue(UpdateRules.isAllowedDownloadUrl(assets[0].url))
        assertFalse(UpdateRules.isAllowedDownloadUrl("https://evil.example/battery-sync-watch-99.apk"))
        assertFalse(UpdateRules.isAllowedDownloadUrl("http://github.com/x.apk"))
    }

    @Test fun lookalikeHostsRejected() {
        assertFalse(UpdateRules.isAllowedDownloadUrl("https://github.com.evil.example/x.apk"))
        assertTrue(UpdateRules.isAllowedDownloadUrl("https://objects.githubusercontent.com/a/b.apk"))
        assertTrue(UpdateRules.isAllowedDownloadUrl("https://release-assets.githubusercontent.com/a/b.apk"))
        assertFalse(UpdateRules.isAllowedDownloadUrl("https://evilgithub.com/x.apk"))
        assertFalse(UpdateRules.isAllowedDownloadUrl("ftp://github.com/x.apk"))
        assertFalse(UpdateRules.isAllowedDownloadUrl(""))
    }

    @Test fun sizeCap() {
        assertTrue(UpdateRules.withinSizeCap(1))
        assertTrue(UpdateRules.withinSizeCap(50L * 1024 * 1024))
        assertFalse(UpdateRules.withinSizeCap(50L * 1024 * 1024 + 1))
        assertFalse(UpdateRules.withinSizeCap(0))
        assertFalse(UpdateRules.withinSizeCap(-1))
    }

    @Test fun archiveMustBeThisAppAtTheReleaseCode() {
        val pkg = UpdateRules.PACKAGE
        assertTrue(UpdateRules.isExpectedArchive(pkg, 41, pkg, 41))
        assertFalse(UpdateRules.isExpectedArchive(pkg, 40, pkg, 41))
        assertFalse(UpdateRules.isExpectedArchive("com.other", 41, pkg, 41))
        assertFalse(UpdateRules.isExpectedArchive(null, null, pkg, 41))
    }

    @Test fun versionCompare() {
        assertTrue(UpdateRules.isNewer(1001, 1000))
        assertFalse(UpdateRules.isNewer(1000, 1000))
        assertFalse(UpdateRules.isNewer(999, 1000))
        assertFalse(UpdateRules.isNewer(null, 0))
    }

    @Test fun http404IsNoReleaseNotAnError() {
        assertEquals(UpdateRules.CheckOutcome.RELEASE, UpdateRules.outcomeForHttp(200))
        assertEquals(UpdateRules.CheckOutcome.NO_RELEASE, UpdateRules.outcomeForHttp(404))
        assertEquals(UpdateRules.CheckOutcome.FAILED, UpdateRules.outcomeForHttp(403))
        assertEquals(UpdateRules.CheckOutcome.FAILED, UpdateRules.outcomeForHttp(500))
    }

    @Test fun checkIsDueOncePerSixHours() {
        val six = 6 * 3_600_000L
        val now = 100 * six
        assertTrue(UpdateRules.shouldCheck(0, 0, now, force = false))
        assertFalse(UpdateRules.shouldCheck(now - 1_000, 0, now, force = false))
        assertFalse(UpdateRules.shouldCheck(now - six + 1, 0, now, force = false))
        assertTrue(UpdateRules.shouldCheck(now - six, 0, now, force = false))
    }

    @Test fun failureBacksOffSixHoursAndForceBypasses() {
        val six = 6 * 3_600_000L
        val now = 100 * six
        assertFalse(UpdateRules.shouldCheck(now - 10 * six, now - 60_000, now, force = false))
        assertTrue(UpdateRules.shouldCheck(now - 10 * six, now - six, now, force = false))
        assertTrue(UpdateRules.shouldCheck(now - 1_000, now - 1_000, now, force = true))
    }

    @Test fun clockMovedBackwardsIsDue() {
        assertTrue(UpdateRules.shouldCheck(lastCheckMs = 5_000_000, lastFailureMs = 5_000_000, nowMs = 1_000, force = false))
    }

    @Test fun pendingConfirmationOnlyOpensWhileAppIsOpen() {
        assertEquals(UpdateRules.PendingRoute.START_NOW, UpdateRules.routePending(appOpen = true))
        assertEquals(UpdateRules.PendingRoute.NOTIFY, UpdateRules.routePending(appOpen = false))
    }

    @Test fun allowInstallsCommandNamesTheApp() {
        assertEquals("adb shell appops set com.rehansyed.batterysync REQUEST_INSTALL_PACKAGES allow", UpdateRules.ALLOW_INSTALLS_COMMAND)
    }
}

class WatchDevicesProtocolTest {
    private fun dev(id: String, name: String, kind: DeviceKind, level: Int) = BatteryState(
        deviceId = id, name = name, kind = kind, level = level, chargeState = ChargeState.UNKNOWN, timestampMs = 1_000L,
    )

    @Test fun watchDevicesRoundTrip() {
        val list = listOf(dev("AA:BB:CC:DD:EE:01", "Galaxy Buds", DeviceKind.EARBUDS, 64), dev("AA:BB:CC:DD:EE:02", "Kitchen speaker", DeviceKind.SPEAKER, 80))
        assertEquals(list, Protocol.decodeWatchDevices(Protocol.encodeWatchDevices(list)))
    }

    @Test fun emptyAndCorruptWatchDevices() {
        assertEquals(emptyList<BatteryState>(), Protocol.decodeWatchDevices(Protocol.encodeWatchDevices(emptyList())))
        assertEquals(emptyList<BatteryState>(), Protocol.decodeWatchDevices("not json".encodeToByteArray()))
    }

    @Test fun pathIsDistinctFromOtherPaths() {
        assertEquals("/bs/watch-devices", Protocol.PATH_WATCH_DEVICES)
        assertFalse(Protocol.PATH_WATCH_DEVICES.startsWith(Protocol.PATH_WATCH_BATTERY))
    }

    @Test fun kindFromName() {
        assertEquals(DeviceKind.EARBUDS, Protocol.kindFromName("Pixel Buds Pro"))
        assertEquals(DeviceKind.STYLUS, Protocol.kindFromName("Surface Pen"))
        assertEquals(DeviceKind.CONTROLLER, Protocol.kindFromName("Xbox Wireless Controller"))
        assertEquals(DeviceKind.HEADPHONES, Protocol.kindFromName("WH-1000XM4"))
        assertEquals(DeviceKind.SPEAKER, Protocol.kindFromName("JBL Flip 6"))
        assertEquals(DeviceKind.OTHER, Protocol.kindFromName("Tracker"))
    }
}

class NotificationRowsTest {
    private val now = 10_000_000_000L
    private fun dev(id: String, kind: DeviceKind, level: Int, connected: Boolean = true, ageMs: Long = 0, l: Int? = null, r: Int? = null, c: Int? = null,
                    charge: ChargeState = ChargeState.DISCHARGING) = BatteryState(
        deviceId = id, name = id, kind = kind, level = level, chargeState = charge, connected = connected,
        timestampMs = now - ageMs, leftLevel = l, rightLevel = r, caseLevel = c,
    )

    @Test fun lowestConnectedFirstAndOldOnesDrop() {
        val rows = NotificationRows.build(
            listOf(
                dev("a", DeviceKind.CONTROLLER, 12),
                dev("b", DeviceKind.HEADPHONES, 47, connected = false, ageMs = 3 * 3_600_000L),
                dev("c", DeviceKind.SPEAKER, 90, connected = false, ageMs = 7 * 3_600_000L),
                dev("d", DeviceKind.OTHER, 60),
            ),
            now,
        )
        assertEquals(listOf("a", "d", "b"), rows.map { it.deviceId })
        assertEquals("3h ago", rows.last().line)
        assertTrue(rows.last().stale)
    }

    @Test fun budsMergeWhenClose() {
        val rows = NotificationRows.build(listOf(dev("buds", DeviceKind.EARBUDS, 58, l = 64, r = 58, c = 41)), now)
        assertEquals(1, rows.size)
        assertEquals(58, rows[0].level)
        assertEquals("L 64% · case 41%", rows[0].line)
        assertTrue(rows[0].parts)
    }

    @Test fun budsSplitWhenFarApartWithCase() {
        val rows = NotificationRows.build(listOf(dev("buds", DeviceKind.EARBUDS, 20, l = 90, r = 20, c = 55)), now)
        assertEquals(3, rows.size)
        assertEquals(listOf(20, 55, 90), rows.map { it.level }.sorted())
        assertTrue(rows.any { it.name.endsWith("case") })
    }

    @Test fun chargingNeverDrawnWhenStale() {
        val rows = NotificationRows.build(listOf(dev("x", DeviceKind.OTHER, 50, ageMs = 40 * 60_000L, charge = ChargeState.CHARGING)), now)
        assertFalse(rows[0].charging)
        assertEquals(DisplayRules.Family.STALE, rows[0].family)
    }
}
