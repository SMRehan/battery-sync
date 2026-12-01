package com.rehansyed.batterysync.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeAssistantTest {
    private fun ok(input: String) = HomeAssistant.checkUrl(input) as? HomeAssistant.UrlCheck.Ok
        ?: error("expected Ok for '$input', got ${HomeAssistant.checkUrl(input)}")
    private fun bad(input: String) = HomeAssistant.checkUrl(input) is HomeAssistant.UrlCheck.Bad

    // ---- URL validation ----

    @Test fun urlReducedToOrigin() {
        assertEquals("http://homeassistant.local:8123", ok("http://homeassistant.local:8123/lovelace/0?x=1#y").baseUrl)
        assertEquals("http://homeassistant.local:8123", ok(" homeassistant.local:8123/ ").baseUrl)
        assertEquals("https://abc123.ui.nabu.casa", ok("abc123.ui.nabu.casa").baseUrl)
        assertEquals("https://abc123.ui.nabu.casa", ok("https://abc123.ui.nabu.casa:443/").baseUrl)
        assertEquals("http://192.168.1.20:8123", ok("192.168.1.20:8123").baseUrl)
        assertEquals("http://[fd7a:115c:a1e0::1]:8123", ok("http://[fd7a:115c:a1e0::1]:8123").baseUrl)
        assertEquals("http://ha.tail1234.ts.net:8123", ok("HTTP://HA.tail1234.TS.NET:8123").baseUrl)
    }

    @Test fun httpOnlyForLocalAndTailscale() {
        listOf("http://10.0.0.5:8123", "http://172.20.1.1", "http://192.168.0.2", "http://100.101.102.103:8123",
            "http://homeassistant:8123", "http://ha.lan", "http://ha.home.arpa", "http://localhost:8123", "http://127.0.0.1")
            .forEach { assertTrue(it, !bad(it)) }
        listOf("http://example.com", "http://8.8.8.8:8123", "http://100.128.0.1", "http://abc.ui.nabu.casa", "http://172.32.0.1")
            .forEach { assertTrue(it, bad(it)) }
    }

    @Test fun rejectsBrokenAddresses() {
        assertTrue(bad(""))
        assertTrue(bad("   "))
        assertTrue(bad("ftp://ha.local"))
        assertTrue(bad("http://user:pass@ha.local:8123"))
        assertTrue(bad("http://ha local"))
        assertTrue(bad("https://"))
    }

    @Test fun localHostRules() {
        assertTrue(HomeAssistant.isLocalHost("100.64.0.1"))
        assertTrue(HomeAssistant.isLocalHost("100.127.255.254"))
        assertFalse(HomeAssistant.isLocalHost("100.63.255.255"))
        assertTrue(HomeAssistant.isLocalHost("fe80::1"))
        assertFalse(HomeAssistant.isLocalHost("2001:4860::8888"))
        assertFalse(HomeAssistant.isLocalHost("my.duckdns.org"))
    }

    @Test fun redactMasksToken() {
        val token = "eyJhbGciOiJIUzI1NiJ9.secret.part"
        assertEquals("Authorization: Bearer [token]", HomeAssistant.redact("Authorization: Bearer $token", token))
        assertEquals("nothing here", HomeAssistant.redact("nothing here", token))
    }

    @Test fun apiRunningCheck() {
        assertTrue(HomeAssistant.isApiRunning("""{"message": "API running."}"""))
        assertFalse(HomeAssistant.isApiRunning("""<html>login</html>"""))
        assertFalse(HomeAssistant.isApiRunning("""{"message": "nope"}"""))
    }

    @Test fun problemsForStatus() {
        assertEquals(HomeAssistant.Problem.UNAUTHORIZED, HomeAssistant.problemFor(401))
        assertEquals(HomeAssistant.Problem.FORBIDDEN, HomeAssistant.problemFor(403))
        assertEquals(HomeAssistant.Problem.NOT_FOUND, HomeAssistant.problemFor(404))
        assertEquals(HomeAssistant.Problem.SERVER, HomeAssistant.problemFor(502))
        assertTrue(HomeAssistant.problemText(HomeAssistant.Problem.UNAUTHORIZED, "h").contains("401"))
    }

    // ---- Entity filtering ----

    private val states = """
        [
          {"entity_id":"sensor.front_door_battery","state":"64","attributes":{"device_class":"battery","unit_of_measurement":"%","friendly_name":"Front door Battery"},
           "last_changed":"2026-11-29T08:00:00+00:00","last_updated":"2026-11-29T08:00:00+00:00","last_reported":"2026-11-29T09:30:00.123456+00:00"},
          {"entity_id":"binary_sensor.front_door_battery_charging","state":"off","attributes":{"device_class":"battery_charging"},
           "last_changed":"2026-11-28T08:00:00+00:00","last_updated":"2026-11-28T08:00:00+00:00"},
          {"entity_id":"sensor.garden_cam_battery","state":"unavailable","attributes":{"device_class":"battery","friendly_name":"Garden cam battery"},
           "last_changed":"2026-11-29T07:00:00+00:00","last_updated":"2026-11-29T07:00:00+00:00"},
          {"entity_id":"sensor.motion_battery","state":"88.6","attributes":{"device_class":"battery","unit_of_measurement":"%","friendly_name":"Motion battery level"},
           "last_changed":"2026-11-29T06:00:00Z","last_updated":"2026-11-29T06:00:00Z"},
          {"entity_id":"sensor.ups_battery_voltage","state":"13.4","attributes":{"device_class":"voltage","unit_of_measurement":"V"}},
          {"entity_id":"sensor.weird_battery","state":"low","attributes":{"device_class":"battery"}},
          {"entity_id":"sensor.mv_battery","state":"3000","attributes":{"device_class":"battery","unit_of_measurement":"mV"}},
          {"entity_id":"binary_sensor.leak_battery","state":"off","attributes":{"device_class":"battery","friendly_name":"Leak battery"}},
          {"entity_id":"light.kitchen","state":"on","attributes":{}},
          {"state":"no id"}
        ]
    """.trimIndent()

    @Test fun filtersBatterySensors() {
        val parsed = HomeAssistant.parseStates(states)
        assertEquals(9, parsed.size)
        val levels = parsed.filter(HomeAssistant::isBatteryLevel).map { it.entityId }
        assertEquals(listOf("sensor.front_door_battery", "sensor.garden_cam_battery", "sensor.motion_battery"), levels)
        assertEquals(listOf("binary_sensor.front_door_battery_charging"), parsed.filter(HomeAssistant::isCharging).map { it.entityId })
        assertEquals(listOf("binary_sensor.leak_battery"), parsed.filter(HomeAssistant::isLowOnly).map { it.entityId })
    }

    @Test fun parsesTimesAndLevels() {
        val front = HomeAssistant.parseStates(states).first()
        assertEquals(java.time.Instant.parse("2026-11-29T09:30:00.123Z").toEpochMilli(), front.readingAtMs)
        assertEquals(java.time.Instant.parse("2026-11-29T08:00:00Z").toEpochMilli(), front.lastChangedMs)
        assertEquals(89, HomeAssistant.level("88.6"))
        assertEquals(100, HomeAssistant.level("104"))
        assertNull(HomeAssistant.level("unavailable"))
        assertNull(HomeAssistant.level("NaN"))
    }

    @Test fun listingWithoutRegistryUsesFriendlyNames() {
        val listing = HomeAssistant.listing(HomeAssistant.parseStates(states), null)
        assertFalse(listing.grouped)
        assertEquals(1, listing.groups.size)
        assertEquals(HomeAssistant.ALL_SENSORS, listing.groups[0].title)
        assertEquals(listOf("Front door", "Garden cam", "Motion"), listing.all.map { it.name })
        val front = listing.all.first()
        assertEquals("binary_sensor.front_door_battery_charging", front.chargingEntityId)
        assertEquals(64, front.level)
        val garden = listing.all[1]
        assertFalse(garden.available)
        assertNull(garden.level)
        assertEquals(1, listing.lowOnlyCount)
    }

    private val registry = HomeAssistant.Registry(
        entities = HomeAssistant.parseEntityRegistry(Json.parseToJsonElement("""
            [{"entity_id":"sensor.front_door_battery","device_id":"d1","area_id":null},
             {"entity_id":"binary_sensor.front_door_battery_charging","device_id":"d1"},
             {"entity_id":"sensor.garden_cam_battery","device_id":"d2"},
             {"entity_id":"sensor.motion_battery","device_id":"d3","area_id":"hall"},
             {"entity_id":"binary_sensor.leak_battery","device_id":"d4"}]
        """)),
        devices = HomeAssistant.parseDeviceRegistry(Json.parseToJsonElement("""
            [{"id":"d1","name":"Reolink Doorbell","name_by_user":null,"area_id":"front","connections":[["mac","aa:bb:cc:dd:ee:01"]]},
             {"id":"d2","name":"Argus 3","name_by_user":"Garden cam","area_id":"garden","connections":[]},
             {"id":"d3","name":"Motion sensor","area_id":"kitchen","connections":[["bluetooth","aa-bb-cc-00-11-22"]]},
             {"id":"d4","name":"Leak sensor","area_id":"kitchen"}]
        """)),
        areas = HomeAssistant.parseAreaRegistry(Json.parseToJsonElement("""
            [{"area_id":"front","name":"Front door"},{"area_id":"garden","name":"Garden"},{"area_id":"hall","name":"Hall"},{"area_id":"kitchen","name":"Kitchen"}]
        """)),
    )

    @Test fun listingGroupsByArea() {
        val listing = HomeAssistant.listing(HomeAssistant.parseStates(states), registry)
        assertTrue(listing.grouped)
        assertEquals(listOf("Front door", "Garden", "Hall"), listing.groups.map { it.title })
        assertEquals("Reolink Doorbell", listing.groups[0].items.single().name)
        assertEquals("Garden cam", listing.groups[1].items.single().name) // name_by_user wins
        // The entity's own area beats its device's area.
        assertEquals("Motion sensor", listing.groups[2].items.single().name)
        assertEquals("AA:BB:CC:00:11:22", listing.groups[2].items.single().btAddress)
        assertNull(listing.groups[0].items.single().btAddress) // a "mac" connection is Wi-Fi, not Bluetooth
        assertEquals(1, listing.lowOnlyCount)
    }

    @Test fun noAreaGoesLastAndDuplicateNamesGetTheirArea() {
        val s = """
            [{"entity_id":"sensor.a_battery","state":"50","attributes":{"device_class":"battery","unit_of_measurement":"%"}},
             {"entity_id":"sensor.b_battery","state":"40","attributes":{"device_class":"battery","unit_of_measurement":"%"}},
             {"entity_id":"sensor.c_battery","state":"30","attributes":{"device_class":"battery","unit_of_measurement":"%"}}]
        """
        val reg = HomeAssistant.Registry(
            entities = mapOf(
                "sensor.a_battery" to HomeAssistant.RegEntity("sensor.a_battery", "da", null, null),
                "sensor.b_battery" to HomeAssistant.RegEntity("sensor.b_battery", "db", null, null),
                "sensor.c_battery" to HomeAssistant.RegEntity("sensor.c_battery", "dc", null, null),
            ),
            devices = mapOf(
                "da" to HomeAssistant.RegDevice("da", "Door sensor", null, "x", emptyList()),
                "db" to HomeAssistant.RegDevice("db", "Door sensor", null, "y", emptyList()),
                "dc" to HomeAssistant.RegDevice("dc", "Remote", null, null, emptyList()),
            ),
            areas = mapOf("x" to "Back door", "y" to "Garage"),
        )
        val listing = HomeAssistant.listing(HomeAssistant.parseStates(s), reg)
        assertEquals(listOf("Back door", "Garage", HomeAssistant.NO_AREA), listing.groups.map { it.title })
        assertEquals("Back door · Door sensor", listing.groups[0].items.single().name)
        assertEquals("Garage · Door sensor", listing.groups[1].items.single().name)
    }

    // ---- Current state ----

    @Test fun stateFromPoll() {
        val parsed = HomeAssistant.parseStates(states)
        val front = parsed[0]
        val charging = parsed[1]
        val s = HomeAssistant.toState("ha:sensor.front_door_battery", "Reolink Doorbell", front, charging, null)!!
        assertEquals(64, s.level)
        assertEquals(ChargeState.DISCHARGING, s.chargeState)
        assertTrue(s.connected)
        assertEquals(front.lastReportedMs, s.timestampMs)

        // Unavailable: the last level stays, not connected, with the time of the last good reading.
        val garden = parsed[2]
        assertNull(HomeAssistant.toState("ha:x", "Garden", garden, null, null))
        val old = s.copy(deviceId = "ha:x", timestampMs = 1_000L)
        val down = HomeAssistant.toState("ha:x", "Garden cam", garden, null, old)!!
        assertFalse(down.connected)
        assertEquals(64, down.level)
        assertEquals(1_000L, down.timestampMs)
        assertEquals("Garden cam", down.name)
    }

    @Test fun chargeStateFromSensor() {
        fun st(v: String) = HomeAssistant.HaState("binary_sensor.x", v)
        assertEquals(ChargeState.CHARGING, HomeAssistant.chargeState(st("on")))
        assertEquals(ChargeState.DISCHARGING, HomeAssistant.chargeState(st("off")))
        assertEquals(ChargeState.UNKNOWN, HomeAssistant.chargeState(st("unavailable")))
        assertEquals(ChargeState.UNKNOWN, HomeAssistant.chargeState(null))
    }

    // ---- History ----

    private val history = """
        [
          [{"entity_id":"sensor.front_door_battery","state":"70","last_changed":"2026-11-20T00:00:00+00:00"},
           {"state":"69","last_changed":"2026-11-21T00:00:00+00:00"},
           {"state":"unavailable","last_changed":"2026-11-21T06:00:00+00:00"},
           {"state":"68","last_changed":"2026-11-22T00:00:00+00:00"}],
          [{"entity_id":"binary_sensor.front_door_battery_charging","state":"off","last_changed":"2026-11-20T00:00:00+00:00"},
           {"state":"on","last_changed":"2026-11-23T00:00:00+00:00"}],
          []
        ]
    """.trimIndent()

    private fun t(iso: String) = java.time.Instant.parse(iso).toEpochMilli()

    @Test fun parsesMinimalResponseHistory() {
        val h = HomeAssistant.parseHistory(history)
        assertEquals(setOf("sensor.front_door_battery", "binary_sensor.front_door_battery_charging"), h.keys)
        assertEquals(4, h.getValue("sensor.front_door_battery").size)
        assertEquals(t("2026-11-21T00:00:00Z"), h.getValue("sensor.front_door_battery")[1].atMs)
        assertTrue(HomeAssistant.parseHistory("{}").isEmpty())
    }

    @Test fun rowsJoinLevelAndCharging() {
        val h = HomeAssistant.parseHistory(history)
        val start = t("2026-11-20T00:00:00Z")
        val rows = HomeAssistant.rows(h.getValue("sensor.front_door_battery"), h["binary_sensor.front_door_battery_charging"], start, keepStart = true)
        assertEquals(
            listOf(
                HomeAssistant.Row(start, 70, ChargeState.DISCHARGING),
                HomeAssistant.Row(t("2026-11-21T00:00:00Z"), 69, ChargeState.DISCHARGING),
                // 06:00 unavailable: no row
                HomeAssistant.Row(t("2026-11-22T00:00:00Z"), 68, ChargeState.DISCHARGING),
                HomeAssistant.Row(t("2026-11-23T00:00:00Z"), 68, ChargeState.CHARGING),
            ),
            rows,
        )
        // A later sync skips the point the history API repeats at the window's start.
        val later = HomeAssistant.rows(h.getValue("sensor.front_door_battery"), null, start)
        assertEquals(listOf(69, 68), later.map { it.level })
        assertTrue(later.all { it.chargeState == ChargeState.UNKNOWN })
    }

    @Test fun dedupeByDeviceTime() {
        val rows = listOf(
            HomeAssistant.Row(3, 50, ChargeState.UNKNOWN), HomeAssistant.Row(1, 52, ChargeState.UNKNOWN),
            HomeAssistant.Row(2, 51, ChargeState.UNKNOWN), HomeAssistant.Row(2, 51, ChargeState.UNKNOWN),
        )
        assertEquals(listOf(2L, 3L), HomeAssistant.fresh(rows, setOf(1L)).map { it.atMs })
        assertTrue(HomeAssistant.fresh(rows, setOf(1L, 2L, 3L)).isEmpty())
    }

    @Test fun currentRowsRepeatSteadyLevelPerStoreRule() {
        val min = 60_000L
        val level = HomeAssistant.HaState("sensor.x", "64", lastChangedMs = 0, lastUpdatedMs = 0, lastReportedMs = 20 * min)
        // Nothing stored yet: the change, then the report 20 min later (identical row due after 15 min).
        assertEquals(listOf(0L, 20 * min), HomeAssistant.currentRows(level, null, null).map { it.atMs })
        // Last stored row 10 min before the report: not due again.
        assertEquals(listOf(0L), HomeAssistant.currentRows(level, null, Triple(10 * min, 64, "UNKNOWN")).map { it.atMs })
        // Unavailable: nothing.
        assertTrue(HomeAssistant.currentRows(level.copy(state = "unavailable"), null, null).isEmpty())
        // A charging change counts as a change of the row.
        val charging = HomeAssistant.HaState("binary_sensor.x", "on", lastChangedMs = 5 * min)
        assertEquals(HomeAssistant.Row(5 * min, 64, ChargeState.CHARGING), HomeAssistant.currentRows(level, charging, null).first())
    }

    @Test fun historyStartBackfillsNewSensors() {
        val now = 100 * 86_400_000L
        val sel = HomeAssistant.Selection("sensor.x", "X")
        assertEquals(now - HomeAssistant.BACKFILL_MS, HomeAssistant.historyStart(sel, now - 3_600_000L, now))
        val done = sel.copy(backfilled = true)
        assertEquals(now - 3_600_000L - HomeAssistant.OVERLAP_MS, HomeAssistant.historyStart(done, now - 3_600_000L, now))
        // Never further back than the backfill window.
        assertEquals(now - HomeAssistant.BACKFILL_MS, HomeAssistant.historyStart(done, 1L, now))
    }

    @Test fun entitiesToReadIncludesCharging() {
        val sel = listOf(HomeAssistant.Selection("sensor.a", "A", "binary_sensor.a_charging"), HomeAssistant.Selection("sensor.b", "B"))
        assertEquals(listOf("sensor.a", "binary_sensor.a_charging", "sensor.b"), HomeAssistant.entitiesToRead(sel))
    }

    @Test fun selectionSurvivesJson() {
        val sel = HomeAssistant.Selection("sensor.a", "A", "binary_sensor.a_charging", "AA:BB:CC:DD:EE:FF", backfilled = true)
        val text = Protocol.json.encodeToString(HomeAssistant.Selection.serializer(), sel)
        assertEquals(sel, Protocol.json.decodeFromString(HomeAssistant.Selection.serializer(), text))
        assertTrue(Json.parseToJsonElement(text).jsonObject.containsKey("entityId"))
    }

    // ---- Source, status, merge ----

    @Test fun sourceMarkByDevice() {
        val ha = BatteryState(deviceId = "ha:sensor.x", name = "X", kind = DeviceKind.OTHER, level = 50, chargeState = ChargeState.UNKNOWN, timestampMs = 0)
        assertEquals(ReadingSource.HOME_ASSISTANT, ReadingSource.of(ha))
        assertEquals(ReadingSource.BLUETOOTH, ReadingSource.of(ha.copy(deviceId = "AA:BB:CC:DD:EE:FF")))
        assertEquals(ReadingSource.SYNC, ReadingSource.of(ha.copy(deviceId = "phone", kind = DeviceKind.PHONE)))
    }

    @Test fun haStatusLine() {
        val now = 10 * 3_600_000L
        val s = BatteryState(deviceId = "ha:sensor.x", name = "X", kind = DeviceKind.OTHER, level = 64, chargeState = ChargeState.UNKNOWN, timestampMs = now - 3_600_000L)
        assertEquals("Updated 1 h ago", DeviceStatusText.homeAssistant(s, now))
        assertEquals("Updated just now", DeviceStatusText.homeAssistant(s.copy(timestampMs = now), now))
        assertEquals("Low · updated 4 min ago", DeviceStatusText.homeAssistant(s.copy(level = 12, timestampMs = now - 4 * 60_000L), now))
        assertEquals("Charging · updated 4 min ago", DeviceStatusText.homeAssistant(s.copy(chargeState = ChargeState.CHARGING, timestampMs = now - 4 * 60_000L), now))
        // Charging is never drawn from a stale reading.
        assertEquals("Updated 1 h ago", DeviceStatusText.homeAssistant(s.copy(chargeState = ChargeState.CHARGING), now))
        assertEquals("Unavailable in Home Assistant · 6 h ago", DeviceStatusText.homeAssistant(s.copy(connected = false, timestampMs = now - 6 * 3_600_000L), now))
    }

    @Test fun haReadingOfABluetoothDeviceUsesTheSharedMergeRule() {
        val now = 1_000_000_000L
        val bt = BatteryState(deviceId = "AA:BB:CC:DD:EE:FF", name = "Sensor", kind = DeviceKind.OTHER, level = 80, chargeState = ChargeState.DISCHARGING,
            connected = false, timestampMs = now - 3_600_000L)
        val ha = MacMerge.SRC_HOME_ASSISTANT
        // Home Assistant's reading is newer: its level wins and is labelled as Home Assistant's; the link fields stay the phone's.
        val merged = MacMerge.merge(bt, MacDevice(addr = bt.deviceId, level = 70), now - 60_000L, ha)
        assertEquals(70, merged.level)
        assertEquals(mapOf("level" to ha), merged.valueSources)
        assertEquals(now - 60_000L, merged.readingAtMs)
        assertFalse(merged.connected)
        assertEquals(bt.timestampMs, merged.timestampMs)
        assertEquals("Partly from Home Assistant." to "Home Assistant reported the level more recently than this phone.", MacMerge.sourceNote(merged, ha))
        assertNull(MacMerge.sourceNote(merged))
        // Within the 30 s tolerance of the phone's own reading: the phone's value stays.
        val fresh = bt.copy(timestampMs = now)
        assertEquals(80, MacMerge.merge(fresh, MacDevice(level = 60), now + 20_000L, ha).level)
        // A value the Mac supplied keeps its label when Home Assistant's older reading does not win.
        val fromMac = MacMerge.merge(bt, MacDevice(level = 75), now, MacMerge.SRC_MAC)
        val both = MacMerge.merge(fromMac, MacDevice(level = 60), now - 10 * 60_000L, ha)
        assertEquals(75, both.level)
        assertEquals(mapOf("level" to MacMerge.SRC_MAC), both.valueSources)
    }

    @Test fun haDevicesStayOutOfTheOngoingNotification() {
        val now = 1_000_000L
        val buds = BatteryState(deviceId = "AA:BB:CC:DD:EE:01", name = "Buds", kind = DeviceKind.HEADPHONES, level = 50, chargeState = ChargeState.DISCHARGING, timestampMs = now)
        val cam = buds.copy(deviceId = "ha:sensor.door_battery", name = "Doorbell", kind = DeviceKind.OTHER)
        assertEquals(listOf("Buds"), NotificationRows.build(listOf(buds, cam), now).map { it.name })
    }

    // ---- Prediction ----

    private fun lp(hours: Long, level: Int, charging: Boolean = false) = LevelPoint(hours * 3_600_000L, level, charging, 0)

    @Test fun slowDrainPredictsLowLevel() {
        val now = 100 * 3_600_000L
        // 1 point every 10 h: 80, 79, ... 72 over 80 h = 0.1 %/h.
        val pts = (0..8).map { lp(20L + it * 10, 80 - it) }
        val rate = SlowDrain.ratePerHour(pts, now)!!
        assertEquals(0.1, rate, 0.001)
        val at = SlowDrain.reachAt(pts, 72, 100 * 3_600_000L, 15, now)!!
        assertEquals(100 + 570L, at / 3_600_000L)
        // Already at or below the target, or too little data: nothing.
        assertNull(SlowDrain.reachAt(pts, 15, now, 15, now))
        assertNull(SlowDrain.ratePerHour(pts.take(2), now))
        assertNull(SlowDrain.ratePerHour(listOf(lp(90, 80), lp(95, 79), lp(99, 78)), now)) // under a day
    }

    @Test fun slowDrainStartsAfterACharge() {
        val now = 200 * 3_600_000L
        val pts = listOf(lp(0, 30), lp(20, 25), lp(40, 100, charging = true), lp(60, 99), lp(100, 97), lp(140, 95), lp(180, 93))
        val run = SlowDrain.currentRun(pts, now)
        assertEquals(listOf(99, 97, 95, 93), run.map { it.level })
        assertEquals(0.05, SlowDrain.ratePerHour(pts, now)!!, 0.001)
        // A flat line predicts nothing.
        assertNull(SlowDrain.ratePerHour(listOf(lp(100, 50), lp(140, 50), lp(180, 50)), now))
    }

    @Test fun deviceLowResolvesAndExpires() {
        val obs = Observation(nowMs = 10, level = 15, charging = false)
        assertEquals(PredictionStatus.RESOLVED, PredictionRules.resolve(PredictionKind.DEVICE_LOW, 15, 0, 5, obs))
        assertEquals(PredictionStatus.EXPIRED, PredictionRules.resolve(PredictionKind.DEVICE_LOW, 15, 0, 5, obs.copy(level = 40, charging = true)))
        assertEquals(PredictionStatus.OPEN, PredictionRules.resolve(PredictionKind.DEVICE_LOW, 15, 0, 5, obs.copy(level = 40)))
    }

    // ---- The registry model reaches the spec lookup ----

    private val doorbellRegistry = HomeAssistant.Registry(
        entities = mapOf("sensor.front_door_battery" to HomeAssistant.RegEntity("sensor.front_door_battery", "dev1", null, null)),
        devices = mapOf("dev1" to HomeAssistant.RegDevice("dev1", "Front door", null, null, emptyList(), "Reolink", "Reolink Video Doorbell Battery")),
    )

    @Test fun aSensorsRegistryModelIsKeptOnItsSelectionAndItsRowAndFindsTheMakersFigures() {
        val parsed = HomeAssistant.parseStates(states)
        val candidate = HomeAssistant.listing(parsed, doorbellRegistry).all.first { it.entityId == "sensor.front_door_battery" }
        assertEquals("Reolink Video Doorbell Battery", candidate.model)
        val selection = HomeAssistant.selectionOf(candidate)
        assertEquals("Reolink Video Doorbell Battery", selection.model)
        val state = HomeAssistant.toState(selection.ownRowId, selection.name, parsed[0], parsed[1], null, model = selection.model)!!
        assertEquals("Reolink Video Doorbell Battery", state.model)
        val spec = DeviceSpecTable.DEFAULT.resolve(SpecQuery.of(state))
        assertEquals(3650.0, spec.hours.value); assertEquals(7000.0, spec.mah.value)
        assertEquals("From the maker's spec (Reolink Video Doorbell (Battery))", spec.hours.sourceText)
        // The next poll without a model keeps the stored one; an unavailable sensor keeps it too.
        assertEquals("Reolink Video Doorbell Battery", HomeAssistant.toState(selection.ownRowId, selection.name, parsed[0], parsed[1], state)!!.model)
        assertEquals("Reolink Video Doorbell Battery", HomeAssistant.toState(selection.ownRowId, selection.name, parsed[2], null, state)!!.model)
    }

    @Test fun aSensorWithoutARegistryModelOrFromAnOlderBuildHasNoModelAndNoFigures() {
        val parsed = HomeAssistant.parseStates(states)
        val candidate = HomeAssistant.listing(parsed, null).all.first { it.entityId == "sensor.front_door_battery" }
        assertNull(HomeAssistant.selectionOf(candidate).model)
        val old = Protocol.json.decodeFromString(HomeAssistant.Selection.serializer(), """{"entityId":"sensor.x","name":"X"}""")
        assertNull(old.model)
        val state = HomeAssistant.toState(old.ownRowId, old.name, parsed[0], null, null, model = old.model)!!
        assertNull(state.model); assertNull(DeviceSpecTable.DEFAULT.lookup(SpecQuery.of(state)))
    }
}
