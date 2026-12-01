package com.rehansyed.batterysync.debug

import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
import com.rehansyed.batterysync.shared.HaFill
import com.rehansyed.batterysync.shared.HomeAssistant
import com.rehansyed.batterysync.shared.MacMerge
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Debug only (sideloadDebug source set, never in release or play builds). The pure part of the demo seeder: what
 * [DemoSeedReceiver] writes for a scenario, with no Android and no database, so it is unit tested.
 *
 * Every history row it makes carries source [SOURCE_DEMO], so "clear" removes exactly the seeded rows and nothing else.
 */
object DemoSeed {
    const val ACTION = "com.rehansyed.batterysync.debug.SEED"

    /** Source text of every seeded history row. */
    const val SOURCE_DEMO = "DEMO"

    const val PHONE_ID = "phone"
    const val WATCH_ID = "watch"

    /** Documentation Bluetooth addresses (RFC 7042 range 00-00-5E-00-53-xx): never a real device. */
    const val BUDS_ID = "00:00:5E:00:53:01"
    const val CONTROLLER_ID = "00:00:5E:00:53:02"
    const val SPEAKER_ID = "00:00:5E:00:53:03"
    const val MAC_ID = "mac:demo-macbook-pro"
    const val DOORBELL_ID = "ha:sensor.demo_doorbell_battery"

    /** The sources scenario: two Macs (ids as the Mac companion makes them), the devices only they see, a second Home Assistant sensor. */
    const val MAC_SHORT_ID = "demo-macbook-pro"
    const val MAC_NAME = "MacBook Pro"
    const val MINI_SHORT_ID = "demo-mac-mini"
    const val MINI_NAME = "Mac mini"
    const val MOUSE_ID = "00:00:5E:00:53:04"
    const val KEYBOARD_ID = "00:00:5E:00:53:05"
    const val DISPLAY_SPEAKER_ID = "00:00:5E:00:53:06"
    const val TRACKPAD_ID = "00:00:5E:00:53:07"
    const val GARAGE_ID = "ha:sensor.demo_garage_battery"

    /** The links scenario: a mouse seen by two Macs under two addresses, a keyboard read with and without an address, a device to give an icon. */
    const val MX_OLD_ID = "00:00:5E:00:53:AB"
    const val MX_LIVE_ID = "00:00:5E:00:53:AC"
    const val KB_ADDR_ID = "00:00:5E:00:53:0A"
    const val KB_NOADDR_ID = "macdev:keychron k6|OTHER"
    const val FRONT_DOOR_ID = "00:00:5E:00:53:0D"
    val LINKS_IDS = listOf(WATCH_ID, MAC_ID, MX_OLD_ID, MX_LIVE_ID, KB_ADDR_ID, KB_NOADDR_ID, FRONT_DOOR_ID)

    /** The Home Assistant address the sources scenario writes into the settings: .test never resolves, and no token is saved, so nothing syncs. */
    const val DEMO_HA_URL = "http://homeassistant.demo.test:8123"

    /** The priority list: [count] seeds a prefix of it. */
    val DEVICE_IDS = listOf(WATCH_ID, BUDS_ID, CONTROLLER_ID, MAC_ID, DOORBELL_ID, SPEAKER_ID)

    /** The sources scenario's list: [count] seeds a prefix of it (the default is all ten). */
    val SOURCES_IDS = listOf(WATCH_ID, BUDS_ID, CONTROLLER_ID, MAC_ID, MOUSE_ID, KEYBOARD_ID, DISPLAY_SPEAKER_ID, TRACKPAD_ID, DOORBELL_ID, GARAGE_ID)

    /** Everything "clear" removes: the seeded devices and the phone's seeded history. */
    val CLEAR_IDS = (DEVICE_IDS + SOURCES_IDS + LINKS_IDS + PHONE_ID).distinct()

    const val MAX_COUNT = 6
    val MAX_SOURCES_COUNT get() = SOURCES_IDS.size
    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN

    enum class Scenario {
        /** The default: the watch charging at 72 %, buds with the right bud not seen, a low controller, a Mac, Home Assistant, a stale speaker. */
        NOTIFICATION,

        /** The watch full on its charger and the left bud full with its charging flag, then the rest of the list per count. */
        FULL,

        /**
         * Round 5: every source on the Devices page. The watch just full with a real current, buds with a Mac-supplied case and a
         * drain rate, a fast-draining low controller, a MacBook Pro with two devices only it sees, a Mac mini without a battery with two,
         * both Macs seeing the buds, and Home Assistant with a sync time.
         */
        SOURCES,

        /**
         * Home Assistant as a secondary source: Home Assistant sensors linked to this phone ("Same as this phone": the phone's history
         * has a two-hour hole that Home Assistant's points fill, with a few that sit next to the phone's own readings and are not drawn)
         * and to the watch (its own reading is three hours old and Home Assistant supplies the level), plus a standalone doorbell that Home
         * Assistant checked 6 minutes ago while its value last changed two hours ago.
         */
        HA,

        /**
         * Linking and icons: the same mouse under two addresses (the old row not connected, last seen 26 h ago under the Mac mini; the live one
         * under the MacBook Pro), a keyboard listed with an address and again without one, and "Front door", a device to give the doorbell icon.
         * Nothing is linked: the page offers it.
         */
        LINKS,

        /** Removes everything seeded. */
        CLEAR;

        companion object {
            fun parse(text: String?): Scenario? = when (text?.trim()?.lowercase()) {
                null, "", "notification" -> NOTIFICATION
                "full" -> FULL
                "sources" -> SOURCES
                "ha" -> HA
                "links" -> LINKS
                "clear" -> CLEAR
                else -> null
            }
        }
    }

    /** One seeded device: its latest state, the source it is recorded with, and its history rows. */
    data class Device(val state: BatteryState, val source: Source, val history: List<ReadingEntity>)

    /** [phoneHistory] are rows of the live phone (its own row is written by the monitor, never by the seeder). */
    data class Plan(
        val phoneHistory: List<ReadingEntity>,
        val devices: List<Device>,
        /** Device id to when it reached 100 % on its charger: the "priority-signals" `fullSince` entries (the watch ranks "Full · unplug"). */
        val fullSince: Map<String, Long> = emptyMap(),
        /** Home Assistant's settings when the scenario sets it up (null: leave them alone): its sensors and when the last sync worked. */
        val ha: HaSeed? = null,
    )

    /** What goes into the Home Assistant settings (no token: nothing syncs, the group header reads the stored sync time). */
    data class HaSeed(val baseUrl: String, val lastOkMs: Long, val selections: List<HomeAssistant.Selection>)

    /**
     * What to seed. [count] is how many devices besides the phone (1 to [MAX_COUNT], a prefix of [DEVICE_IDS]); the full scenario
     * always seeds the watch and the buds, even for a count of 1. [phoneLevel] and [chargingPhone] shape the phone's history so it
     * ends where the live phone is (set the live value with `adb shell dumpsys battery`, see docs/demo-seed.md).
     */
    fun plan(
        scenario: Scenario,
        count: Int,
        chargingPhone: Boolean,
        phoneLevel: Int?,
        nowMs: Long,
        appVersionCode: Long = 1,
        appVersionName: String = "debug",
    ): Plan {
        val level = (phoneLevel ?: if (chargingPhone) 62 else 54).coerceIn(1, 100)
        if (scenario == Scenario.HA) return haPlan(level, chargingPhone, nowMs, appVersionCode, appVersionName)
        if (scenario == Scenario.LINKS) return linksPlan(level, chargingPhone, nowMs, appVersionCode, appVersionName)
        if (scenario == Scenario.SOURCES) return sourcesPlan(count, level, chargingPhone, nowMs, appVersionCode, appVersionName)
        val full = scenario == Scenario.FULL
        val n = count.coerceIn(1, MAX_COUNT).let { if (full) maxOf(it, 2) else it }
        val all = listOf(
            watch(nowMs, full, appVersionCode, appVersionName),
            buds(nowMs, full),
            controller(nowMs),
            mac(nowMs),
            doorbell(nowMs),
            speaker(nowMs),
        )
        return Plan(phoneHistory(nowMs, level, chargingPhone), all.take(n))
    }

    // ---- Links scenario ----------------------------------------------------------------------------------------------

    private const val MX_VID = 0x4C4C
    private const val MX_PID = 0x0001

    private fun linksPlan(level: Int, chargingPhone: Boolean, now: Long, code: Long, name: String): Plan {
        fun withIds(d: Device, connected: Boolean = true) = d.copy(state = d.state.copy(connected = connected, vendorId = MX_VID, productId = MX_PID))
        val oldMx = withIds(macOnly(now, MX_OLD_ID, "MX Master 3", DeviceKind.OTHER, MINI_SHORT_ID, MINI_NAME, true, 40, 62.0, 26 * 60), connected = false)
        val liveMx = withIds(macOnly(now, MX_LIVE_ID, "MX Master 3", DeviceKind.OTHER, MAC_SHORT_ID, MAC_NAME, false, 71, 80.0, 1))
        val kbPhone = Device(
            BatteryState(deviceId = KB_ADDR_ID, name = "Keychron K6", kind = DeviceKind.KEYBOARD, level = 83, chargeState = ChargeState.UNKNOWN, connected = true, timestampMs = now - 3 * MIN),
            Source.BLUETOOTH, linear(KB_ADDR_ID, now - 6 * HOUR, now - 3 * MIN, 30 * MIN, 90.0, 83.0, ChargeState.UNKNOWN),
        )
        val kbMac = macOnly(now, KB_NOADDR_ID, "Keychron K6", DeviceKind.OTHER, MAC_SHORT_ID, MAC_NAME, false, 82, 90.0, 2)
        val door = Device(
            BatteryState(deviceId = FRONT_DOOR_ID, name = "Front door", kind = DeviceKind.OTHER, level = 52, chargeState = ChargeState.DISCHARGING, connected = true, timestampMs = now - 2 * MIN),
            Source.BLUETOOTH, linear(FRONT_DOOR_ID, now - 6 * HOUR, now - 2 * MIN, 30 * MIN, 58.0, 52.0, ChargeState.DISCHARGING),
        )
        return Plan(phoneHistory(now, level, chargingPhone), listOf(sourcesWatch(now, code, name), sourcesMac(now), oldMx, liveMx, kbPhone, kbMac, door))
    }

    // ---- Home Assistant scenario -------------------------------------------------------------------------------------

    const val HA_PHONE_ENTITY = "sensor.demo_pixel_8_battery_level"
    const val HA_WATCH_ENTITY = "sensor.demo_pixel_watch_2_battery_level"
    private const val HA_DOORBELL_ENTITY = "sensor.demo_doorbell_battery"

    private fun haRow(id: String, t: Long, level: Int, state: ChargeState = ChargeState.DISCHARGING) =
        reading(id, t, level, state).copy(source = Source.HOME_ASSISTANT.name)

    private fun haPlan(level: Int, chargingPhone: Boolean, now: Long, code: Long, name: String): Plan {
        // The phone's own history with a hole from 4 h to 2 h ago (the phone was off), filled by Home Assistant every 20 minutes. Two Home
        // Assistant points sit right next to the phone's own readings: stored before the phone's history arrived, and never drawn.
        val own = phoneHistory(now, level, chargingPhone).filter { it.timestampMs < now - 4 * HOUR || it.timestampMs > now - 2 * HOUR }
        val before = own.lastOrNull { it.timestampMs < now - 4 * HOUR }?.level ?: (level + 8)
        val after = own.firstOrNull { it.timestampMs > now - 2 * HOUR }?.level ?: level
        val fill = sample(listOf(Seg(now - 4 * HOUR + 20 * MIN, now - 2 * HOUR - 20 * MIN, before - 1.0, after + 1.0, false)), 20 * MIN, now - 2 * HOUR - 20 * MIN)
            .map { haRow(PHONE_ID, it.atMs, it.level) }
        val doubled = listOf(haRow(PHONE_ID, now - 5 * HOUR + 3 * MIN, before + 4), haRow(PHONE_ID, now - 30 * MIN + 2 * MIN, level))
        // The watch: its own readings stop 3 h ago (out of Bluetooth range), Home Assistant supplies the level since.
        val w = watch(now, false, code, name)
        val watchOwn = w.history.filter { it.timestampMs <= now - 3 * HOUR }
        val watchFilled = sample(listOf(Seg(now - 3 * HOUR + 30 * MIN, now - 9 * MIN, 66.0, 58.0, false)), 30 * MIN, now - 9 * MIN).map { haRow(WATCH_ID, it.atMs, it.level) }
        val watchState = w.state.copy(
            level = 58, chargeState = ChargeState.DISCHARGING, minutesToTarget = null, timestampMs = now - 3 * HOUR, readingAtMs = now - 9 * MIN,
            valueSources = mapOf("level" to HaFill.SOURCE), haCheckedAtMs = now - 4 * MIN, connected = false,
        )
        val bell = haSensor(now, DOORBELL_ID, "Doorbell", 45, 52.0, 2 * HOUR)
        val doorbell = bell.copy(state = bell.state.copy(haCheckedAtMs = now - 6 * MIN))
        return Plan(
            own + fill + doubled,
            listOf(Device(watchState, Source.WATCH, watchOwn + watchFilled), doorbell),
            ha = HaSeed(
                DEMO_HA_URL, now - 4 * MIN,
                listOf(
                    HomeAssistant.Selection(HA_PHONE_ENTITY, "Pixel 8", linkedDeviceId = PHONE_ID, backfilled = true),
                    HomeAssistant.Selection(HA_WATCH_ENTITY, "Pixel Watch 2", linkedDeviceId = WATCH_ID, backfilled = true),
                    HomeAssistant.Selection(HA_DOORBELL_ENTITY, "Doorbell", backfilled = true),
                ),
            ),
        )
    }

    // ---- Sources scenario --------------------------------------------------------------------------------------------

    private fun sourcesPlan(count: Int, level: Int, chargingPhone: Boolean, now: Long, code: Long, name: String): Plan {
        val n = count.coerceIn(1, MAX_SOURCES_COUNT)
        val all = listOf(
            sourcesWatch(now, code, name),
            sourcesBuds(now),
            sourcesController(now),
            sourcesMac(now),
            macOnly(now, MOUSE_ID, "Travel mouse", DeviceKind.MOUSE, MAC_SHORT_ID, MAC_NAME, false, 58, 70.0, 1),
            macOnly(now, KEYBOARD_ID, "Desk keyboard", DeviceKind.KEYBOARD, MAC_SHORT_ID, MAC_NAME, false, 91, 96.0, 1),
            macOnly(now, DISPLAY_SPEAKER_ID, "Studio Display speaker", DeviceKind.SPEAKER, MINI_SHORT_ID, MINI_NAME, true, 70, 78.0, 3),
            macOnly(now, TRACKPAD_ID, "Desk trackpad", DeviceKind.MOUSE, MINI_SHORT_ID, MINI_NAME, true, 45, 62.0, 3),
            haSensor(now, DOORBELL_ID, "Doorbell", 45, 52.0, 2 * HOUR),
            haSensor(now, GARAGE_ID, "Garage sensor", 88, 91.0, 4 * MIN),
        ).take(n)
        val ids = all.map { it.state.deviceId }.toSet()
        val ha = all.filter { HomeAssistant.isHaDevice(it.state.deviceId) }
        return Plan(
            phoneHistory(now, level, chargingPhone),
            all,
            // The watch has been full for 10 minutes: "Full · unplug" ranks it first.
            fullSince = if (WATCH_ID in ids) mapOf(WATCH_ID to now - 10 * MIN) else emptyMap(),
            ha = if (ha.isEmpty()) null else HaSeed(
                DEMO_HA_URL, now - 4 * MIN,
                ha.map { HomeAssistant.Selection(it.state.deviceId.removePrefix(HomeAssistant.ID_PREFIX), it.state.name) },
            ),
        )
    }

    /** The watch full on its charger for 10 minutes, with the real current the watch reports: +410 mA. */
    private fun sourcesWatch(now: Long, code: Long, name: String): Device {
        val d = watch(now, true, code, name)
        return d.copy(state = d.state.copy(currentMa = 410, voltageMv = 4385))
    }

    /** Left 64 %, case 41 % (read by the Mac mini, fresher than the phone's), right bud not seen; both Macs also see them; about -4 %/h. */
    private fun sourcesBuds(now: Long): Device {
        val d = buds(now, false)
        val mini = MacMerge.macSource(MINI_SHORT_ID)
        return d.copy(
            state = d.state.copy(
                valueSources = mapOf("level" to MacMerge.SRC_PHONE, "left" to MacMerge.SRC_PHONE, "case" to mini, "leftCharging" to MacMerge.SRC_PHONE, "caseCharging" to mini),
                alsoMacs = linkedMapOf(MAC_SHORT_ID to MAC_NAME, MINI_SHORT_ID to MINI_NAME),
                caseSeenMs = now - MIN,
                drainPctPerHour = -4.0, rateEstimated = true, rateAtMs = now,
            ),
        )
    }

    /** 12 % and low, draining about 9 % an hour in the last two hours, far above its own 7-day average (about 3 to 4 %/h). */
    private fun sourcesController(now: Long): Device {
        val state = BatteryState(
            deviceId = CONTROLLER_ID, name = "Wireless controller", kind = DeviceKind.CONTROLLER,
            level = 12, chargeState = ChargeState.DISCHARGING, connected = true, timestampMs = now,
            drainPctPerHour = -9.0, rateEstimated = true, rateAtMs = now,
        )
        val rows = sample(
            listOf(Seg(now - 7 * HOUR, now - 2 * HOUR, 38.0, 30.0, false), Seg(now - 2 * HOUR, now, 30.0, 12.0, false)),
            30 * MIN, now,
        ).map { reading(CONTROLLER_ID, it.atMs, it.level, ChargeState.DISCHARGING) }
        return Device(state, Source.BLUETOOTH, rows)
    }

    /** The MacBook Pro as the Mac companion reports it ([MacMerge.macState]): on battery, about 6 h 10 min left, 8.4 W, 312 cycles. */
    private fun sourcesMac(now: Long): Device {
        val at = now - MIN
        val state = BatteryState(
            deviceId = MAC_ID, name = MAC_NAME, model = "Mac14,9", kind = DeviceKind.LAPTOP,
            level = 76, chargeState = ChargeState.DISCHARGING, currentMa = -680, voltageMv = 12_340, temperatureC = 33.0f,
            healthPct = 91f, minutesToTarget = 370, connected = true, timestampMs = at,
            valueSources = mapOf("level" to MacMerge.macSource(MAC_SHORT_ID)), fromMac = true,
            viaMacId = MAC_SHORT_ID, viaMacName = MAC_NAME,
            cycleCount = 312, designCapacityMah = 8_700, fullCapacityMah = 7_920, batteryCondition = "Normal", systemPowerW = 8.4f,
        )
        return Device(state, Source.MAC, linear(MAC_ID, at - 6 * HOUR, at, 20 * MIN, 96.0, 76.0, ChargeState.DISCHARGING))
    }

    /** A device only a Mac sees (a `fromMac` row): [via] supplies it; a Mac mini ([viaDesktop]) has no battery of its own. */
    private fun macOnly(
        now: Long, id: String, name: String, kind: DeviceKind, via: String, viaName: String, viaDesktop: Boolean, level: Int, from: Double, agoMin: Int,
    ): Device {
        val at = now - agoMin * MIN
        val state = BatteryState(
            deviceId = id, name = name, kind = kind, level = level, chargeState = ChargeState.UNKNOWN, connected = true,
            timestampMs = at, readingAtMs = at, valueSources = mapOf("level" to MacMerge.macSource(via)), fromMac = true,
            viaMacId = via, viaMacName = viaName, viaMacDesktop = viaDesktop.takeIf { it },
        )
        return Device(state, Source.MAC, linear(id, at - 6 * HOUR, at, 30 * MIN, from, level.toDouble(), ChargeState.UNKNOWN))
    }

    /** A Home Assistant sensor [ageMs] old (the last sync, 4 minutes ago, read the newer ones). */
    private fun haSensor(now: Long, id: String, name: String, level: Int, from: Double, ageMs: Long): Device {
        val at = now - ageMs
        val state = BatteryState(deviceId = id, name = name, kind = DeviceKind.OTHER, level = level, chargeState = ChargeState.DISCHARGING, connected = true, timestampMs = at)
        return Device(state, Source.HOME_ASSISTANT, linear(id, at - 6 * HOUR, at, 30 * MIN, from, level.toDouble(), ChargeState.DISCHARGING))
    }

    // ---- Devices -----------------------------------------------------------------------------------------------------

    private fun watch(now: Long, full: Boolean, code: Long, name: String): Device {
        val level = if (full) 100 else 72
        val state = BatteryState(
            deviceId = WATCH_ID, name = "SMR's Watch", model = "Google Pixel Watch 2", kind = DeviceKind.WATCH,
            level = level, chargeState = if (full) ChargeState.FULL else ChargeState.CHARGING,
            temperatureC = 31.5f, healthPct = 94f, minutesToTarget = if (full) null else 29, connected = true, timestampMs = now,
            appVersionCode = code, appVersionName = name, capacityMah = 291.0, capacitySamples = 5,
            // A charging watch reports its real current (the widget's charging line shows it); none when full.
            currentMa = if (full) null else 410, voltageMv = if (full) null else 4_100,
        )
        // Draining about 5 % an hour, then on the charger: 40 minutes up to 72 %, or up to 100 % ten minutes ago.
        val chargeFrom = if (full) now - 70 * MIN else now - 40 * MIN
        val chargeTo = if (full) now - 10 * MIN else now
        val low = if (full) 62.0 else level - 25.0
        val segs = buildList {
            add(Seg(now - 6 * HOUR, chargeFrom, low + 5.2 * (chargeFrom - (now - 6 * HOUR)) / HOUR, low, false))
            add(Seg(chargeFrom, chargeTo, low, level.toDouble(), true))
            if (full) add(Seg(chargeTo, now, 100.0, 100.0, true))
        }
        val rows = sample(segs, 15 * MIN, now).map { (t, lv, ch) ->
            reading(WATCH_ID, t, lv, if (ch) (if (lv >= 100) ChargeState.FULL else ChargeState.CHARGING) else ChargeState.DISCHARGING)
        }
        return Device(state, Source.WATCH, rows)
    }

    private fun buds(now: Long, full: Boolean): Device {
        val left = if (full) 100 else 64
        val case = 41
        val rightSeenAt = now - 2 * HOUR
        val state = BatteryState(
            deviceId = BUDS_ID, name = "SMR's Pixel Buds Pro 2", model = "Pixel Buds Pro 2", kind = DeviceKind.EARBUDS,
            level = left, chargeState = ChargeState.UNKNOWN, connected = true, timestampMs = now,
            leftLevel = left, rightLevel = null, caseLevel = case,
            leftCharging = if (full) true else false, rightCharging = null, caseCharging = false,
            partsAtMs = now, readingAtMs = now,
            lastLeftLevel = left, leftSeenMs = now, lastCaseLevel = case, caseSeenMs = now,
            // The right bud was last seen two hours ago at 62 %: the page says "not seen, last 62%".
            lastRightLevel = 62, rightSeenMs = rightSeenAt,
        )
        // Left: 88 % six hours ago down to 64 %; in the full scenario it goes on charge for the last 40 minutes up to 100 %.
        val chargeFrom = now - 40 * MIN
        val leftDrainEnd = if (full) 78.0 else 64.0
        val leftSegs = buildList {
            add(Seg(now - 6 * HOUR, if (full) chargeFrom else now, 88.0, leftDrainEnd, false))
            if (full) add(Seg(chargeFrom, now, leftDrainEnd, 100.0, true))
        }
        val leftSamples = sample(leftSegs, 20 * MIN, now)
        val rows = leftSamples.map { (t, lv, ch) ->
            val caseLv = (58 - 17.0 * (t - (now - 6 * HOUR)) / (6 * HOUR)).roundToInt()
            val right = if (t <= rightSeenAt) (leftLevelOf(t, now) - 2).coerceIn(1, 100) else null
            ReadingEntity(
                deviceId = BUDS_ID, timestampMs = t, level = listOfNotNull(lv, right).min(), chargeState = ChargeState.UNKNOWN.name,
                source = SOURCE_DEMO, leftLevel = lv, rightLevel = right, caseLevel = if (t == now) case else caseLv,
                leftCharging = ch, rightCharging = right?.let { false }, caseCharging = false,
            )
        }
        return Device(state, Source.BLUETOOTH, rows)
    }

    /** The right bud's level a bit under the left's decline, only used before it was lost (88 % down to 64 % over the window). */
    private fun leftLevelOf(t: Long, now: Long): Int = (88 - 24.0 * (t - (now - 6 * HOUR)) / (6 * HOUR)).roundToInt()

    private fun controller(now: Long): Device {
        val state = BatteryState(
            deviceId = CONTROLLER_ID, name = "Wireless controller", kind = DeviceKind.CONTROLLER,
            level = 12, chargeState = ChargeState.DISCHARGING, connected = true, timestampMs = now,
        )
        return Device(state, Source.BLUETOOTH, linear(CONTROLLER_ID, now - 6 * HOUR, now, 30 * MIN, 31.0, 12.0, ChargeState.DISCHARGING))
    }

    private fun mac(now: Long): Device {
        val state = BatteryState(
            deviceId = MAC_ID, name = "MacBook Pro", model = "Mac14,9", kind = DeviceKind.LAPTOP,
            level = 80, chargeState = ChargeState.DISCHARGING, healthPct = 91f, minutesToTarget = 410,
            connected = true, timestampMs = now, fromMac = true,
        )
        return Device(state, Source.MAC, linear(MAC_ID, now - 6 * HOUR, now, 20 * MIN, 96.0, 80.0, ChargeState.DISCHARGING))
    }

    private fun doorbell(now: Long): Device {
        val at = now - 2 * HOUR
        val state = BatteryState(
            deviceId = DOORBELL_ID, name = "Doorbell", kind = DeviceKind.OTHER,
            level = 45, chargeState = ChargeState.DISCHARGING, connected = true, timestampMs = at,
        )
        return Device(state, Source.HOME_ASSISTANT, linear(DOORBELL_ID, at - 6 * HOUR, at, 30 * MIN, 52.0, 45.0, ChargeState.DISCHARGING))
    }

    private fun speaker(now: Long): Device {
        val at = now - 26 * HOUR
        val state = BatteryState(
            deviceId = SPEAKER_ID, name = "Old speaker", kind = DeviceKind.SPEAKER,
            level = 38, chargeState = ChargeState.UNKNOWN, connected = false, timestampMs = at,
        )
        return Device(state, Source.BLUETOOTH, linear(SPEAKER_ID, at - 4 * HOUR, at, 30 * MIN, 52.0, 38.0, ChargeState.UNKNOWN))
    }

    // ---- Phone history -----------------------------------------------------------------------------------------------

    /**
     * Six hours of the phone's readings ending at [level] now: draining about 9 % an hour, with one charge. Charging now: the charge is
     * the last 50 minutes. Otherwise it was between 3.5 and 2.5 hours ago.
     */
    fun phoneHistory(now: Long, level: Int, charging: Boolean): List<ReadingEntity> {
        val t0 = now - 6 * HOUR
        val segs = if (charging) {
            val b = maxOf(5.0, level - 33.0)
            listOf(
                Seg(t0, now - 50 * MIN, minOf(100.0, b + 46.0), b, false),
                Seg(now - 50 * MIN, now, b, level.toDouble(), true),
            )
        } else {
            val c = minOf(100.0, level + 20.0)
            val b = maxOf(5.0, c - 38.0)
            listOf(
                Seg(t0, now - 210 * MIN, minOf(100.0, b + 22.0), b, false),
                Seg(now - 210 * MIN, now - 150 * MIN, b, c, true),
                Seg(now - 150 * MIN, now, c, level.toDouble(), false),
            )
        }
        var last: Pair<Int, ChargeState>? = null
        return sample(segs, 5 * MIN, now).mapNotNull { (t, lv, ch) ->
            val state = if (ch) (if (lv >= 100) ChargeState.FULL else ChargeState.CHARGING) else ChargeState.DISCHARGING
            // Like the live recorder: a row when the level or the charge state changed (and always the newest one).
            if (last == (lv to state) && t != now) null else reading(PHONE_ID, t, lv, state).also { last = lv to state }
        }
    }

    // ---- Curves ------------------------------------------------------------------------------------------------------

    /** One stretch of a history: from ([startMs], [from] %) to ([endMs], [to] %), charging or draining. */
    internal data class Seg(val startMs: Long, val endMs: Long, val from: Double, val to: Double, val charging: Boolean)

    private data class Sample(val atMs: Long, val level: Int, val charging: Boolean)

    /**
     * Samples [segs] every [stepMs], the last sample exactly at [endMs]. A drain is slightly uneven (screen on and off), a charge is
     * fast at first and slows near the top; both stay monotone.
     */
    private fun sample(segs: List<Seg>, stepMs: Long, endMs: Long): List<Sample> {
        val out = ArrayList<Sample>()
        for (seg in segs) {
            var t = seg.startMs
            while (t < seg.endMs) {
                out += Sample(t, level(seg, t), seg.charging)
                t += stepMs
            }
        }
        val last = segs.last()
        out += Sample(endMs, last.to.roundToInt().coerceIn(0, 100), last.charging)
        return out
    }

    private fun level(seg: Seg, t: Long): Int {
        val u = (t - seg.startMs).toDouble() / (seg.endMs - seg.startMs).coerceAtLeast(1)
        val shaped = if (seg.charging) 1 - (1 - u).pow(1.6) else u + 0.04 * sin(u * 3 * PI)
        return (seg.from + (seg.to - seg.from) * shaped).roundToInt().coerceIn(0, 100)
    }

    private fun linear(id: String, fromMs: Long, toMs: Long, stepMs: Long, from: Double, to: Double, state: ChargeState): List<ReadingEntity> =
        sample(listOf(Seg(fromMs, toMs, from, to, false)), stepMs, toMs).map { reading(id, it.atMs, it.level, state) }

    private fun reading(id: String, t: Long, level: Int, state: ChargeState) =
        ReadingEntity(deviceId = id, timestampMs = t, level = level, chargeState = state.name, source = SOURCE_DEMO)
}
