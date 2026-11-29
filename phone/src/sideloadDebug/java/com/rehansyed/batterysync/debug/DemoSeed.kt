package com.rehansyed.batterysync.debug

import com.rehansyed.batterysync.data.ReadingEntity
import com.rehansyed.batterysync.data.Source
import com.rehansyed.batterysync.shared.BatteryState
import com.rehansyed.batterysync.shared.ChargeState
import com.rehansyed.batterysync.shared.DeviceKind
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

    /** The priority list: [count] seeds a prefix of it. */
    val DEVICE_IDS = listOf(WATCH_ID, BUDS_ID, CONTROLLER_ID, MAC_ID, DOORBELL_ID, SPEAKER_ID)

    /** Everything "clear" removes: the seeded devices and the phone's seeded history. */
    val CLEAR_IDS = DEVICE_IDS + PHONE_ID

    const val MAX_COUNT = 6
    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN

    enum class Scenario {
        /** The default: the watch charging at 72 %, buds with the right bud not seen, a low controller, a Mac, Home Assistant, a stale speaker. */
        NOTIFICATION,

        /** The watch full on its charger and the left bud full with its charging flag, then the rest of the list per count. */
        FULL,

        /** Removes everything seeded. */
        CLEAR;

        companion object {
            fun parse(text: String?): Scenario? = when (text?.trim()?.lowercase()) {
                null, "", "notification" -> NOTIFICATION
                "full" -> FULL
                "clear" -> CLEAR
                else -> null
            }
        }
    }

    /** One seeded device: its latest state, the source it is recorded with, and its history rows. */
    data class Device(val state: BatteryState, val source: Source, val history: List<ReadingEntity>)

    /** [phoneHistory] are rows of the live phone (its own row is written by the monitor, never by the seeder). */
    data class Plan(val phoneHistory: List<ReadingEntity>, val devices: List<Device>)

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
        val level = (phoneLevel ?: if (chargingPhone) 62 else 54).coerceIn(1, 100)
        return Plan(phoneHistory(nowMs, level, chargingPhone), all.take(n))
    }

    // ---- Devices -----------------------------------------------------------------------------------------------------

    private fun watch(now: Long, full: Boolean, code: Long, name: String): Device {
        val level = if (full) 100 else 72
        val state = BatteryState(
            deviceId = WATCH_ID, name = "SMR's Watch", model = "Google Pixel Watch 2", kind = DeviceKind.WATCH,
            level = level, chargeState = if (full) ChargeState.FULL else ChargeState.CHARGING,
            temperatureC = 31.5f, healthPct = 94f, minutesToTarget = if (full) null else 29, connected = true, timestampMs = now,
            appVersionCode = code, appVersionName = name, capacityMah = 291.0, capacitySamples = 5,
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
