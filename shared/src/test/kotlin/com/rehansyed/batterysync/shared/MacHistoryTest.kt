package com.rehansyed.batterysync.shared

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.TimeZone

/** The HISTORY page format against docs/mac-companion-vectors.json (the Swift tests check the same values), and the phone's rules for a page. */
class MacHistoryTest {
    private val v: JsonObject = Json.parseToJsonElement(File("../docs/mac-companion-vectors.json").readText()).jsonObject
    private fun hex(name: String): ByteArray = MacProtocol.unhex(v.getValue(name).jsonPrimitive.content)
    private fun long(name: String): Long = v.getValue(name).jsonPrimitive.long
    private val key get() = hex("key")

    @Test fun requestAndAckMatchTheVectors() {
        assertArrayEquals(hex("historyRequest"), MacHistory.requestBytes(long("historyRequestAfterMs"), v.getValue("historyRequestMax").jsonPrimitive.int))
        assertArrayEquals(hex("historyAck"), MacHistory.ackBytes(long("historyAckThroughMs")))
        assertEquals(MacHistory.REQUEST_LEN, hex("historyRequest").size)
        assertEquals(MacHistory.ACK_LEN, hex("historyAck").size)
    }

    @Test fun requestMaxIsClamped() {
        val r = MacHistory.requestBytes(0, 5000)
        assertEquals(500, ((r[9].toInt() and 0xFF) shl 8) or (r[10].toInt() and 0xFF))
    }

    @Test fun pageMatchesTheVector() {
        val body = v.getValue("historyPageBodyUtf8").jsonPrimitive.content.toByteArray()
        val page = MacHistory.encodePageRaw(key, long("historyPageAfterMs"), long("historyPageThroughMs"), v.getValue("historyPageMore").jsonPrimitive.boolean,
            v.getValue("historyPageCount").jsonPrimitive.int, body)
        assertArrayEquals(hex("historyPageUncompressedBody"), page)
    }

    @Test fun vectorPageDecodesIntoRecords() {
        val r = MacHistory.decodePage(key, hex("historyPageUncompressedBody"), long("historyPageAfterMs"))
        assertTrue(r is MacHistory.PageResult.Ok)
        val p = (r as MacHistory.PageResult.Ok).page
        assertTrue(p.more); assertEquals(3, p.count); assertEquals(long("historyPageThroughMs"), p.throughMs)
        val recs = p.records()!!
        assertEquals(listOf("mac", "dev", "health"), recs.map { it.k })
        assertEquals(81, recs[0].level); assertEquals(true, recs[0].external); assertEquals(31.5f, recs[0].tempC)
        assertEquals("02:00:5E:10:00:01", recs[1].addr); assertEquals(85, recs[1].case); assertEquals(98, recs[1].right)
        assertEquals(212, recs[2].cycles); assertEquals(6249, recs[2].designMah); assertEquals(94.5f, recs[2].healthPct)
    }

    @Test fun gzipBodyDecodesToo() {
        val body = MacProtocol.gzip(v.getValue("historyPageBodyUtf8").jsonPrimitive.content.toByteArray())
        val bytes = MacHistory.encodePageRaw(key, 5, 9, false, 3, body)
        val p = (MacHistory.decodePage(key, bytes, 5) as MacHistory.PageResult.Ok).page
        assertEquals(3, p.records()!!.size); assertFalse(p.more)
    }

    @Test fun badPagesAreRejected() {
        val good = hex("historyPageUncompressedBody")
        fun reason(b: ByteArray, after: Long = long("historyPageAfterMs")) = (MacHistory.decodePage(key, b, after) as MacHistory.PageResult.Rejected).reason
        val flipped = good.copyOf().also { it[30] = (it[30].toInt() xor 1).toByte() }
        assertEquals(MacHistory.PageError.BAD_HMAC, reason(flipped))
        assertEquals(MacHistory.PageError.BAD_HMAC, (MacHistory.decodePage(ByteArray(32), good, long("historyPageAfterMs")) as MacHistory.PageResult.Rejected).reason)
        assertEquals(MacHistory.PageError.MALFORMED, reason(good.copyOf(good.size - 1)))
        assertEquals(MacHistory.PageError.MALFORMED, reason(byteArrayOf(0x01) + good.copyOfRange(1, good.size)))
        // A genuine page, but for another request: the answer to an older write must not move the cursor.
        assertEquals(MacHistory.PageError.WRONG_REQUEST, reason(good, after = 0))
    }

    @Test fun aCountThatDoesNotMatchTheBodyGivesNoRecords() {
        val body = v.getValue("historyPageBodyUtf8").jsonPrimitive.content.toByteArray()
        val p = (MacHistory.decodePage(key, MacHistory.encodePageRaw(key, 1, 2, false, 2, body), 1) as MacHistory.PageResult.Ok).page
        assertNull(p.records())
    }

    @Test fun emptyPage() {
        val p = (MacHistory.decodePage(key, MacHistory.encodePageRaw(key, 7, 7, false, 0, "[]".toByteArray()), 7) as MacHistory.PageResult.Ok).page
        assertEquals(emptyList<MacHistoryRecord>(), p.records())
        assertEquals(7, MacHistory.nextCursor(7, p))
    }

    @Test fun validKeepsKnownKindsInRange() {
        val now = 1_800_000_000_000L
        val recs = listOf(
            MacHistoryRecord(t = now - 10, k = "mac", level = 50),
            MacHistoryRecord(t = now - 10, k = "mac", level = 51), // same time: one kept
            MacHistoryRecord(t = now - 20, k = "mac", level = 101),
            MacHistoryRecord(t = now - 30, k = "dev", left = 40, right = 30),
            MacHistoryRecord(t = now - 40, k = "dev", name = "x"),
            MacHistoryRecord(t = now - 50, k = "health", cycles = 3),
            MacHistoryRecord(t = now - 60, k = "health"),
            MacHistoryRecord(t = now - 70, k = "later-kind", level = 5),
            MacHistoryRecord(t = 0, k = "mac", level = 5),
            MacHistoryRecord(t = now + MacHistory.MAX_FUTURE_MS + 1, k = "mac", level = 5),
        )
        val kept = MacHistory.valid(recs, now)
        assertEquals(listOf(now - 50, now - 30, now - 10), kept.map { it.t })
        assertEquals(30, MacHistory.levelOf(kept[1]))
    }

    @Test fun chargeStateOfAMacRecord() {
        fun cs(level: Int, charging: Boolean?, external: Boolean?) = MacHistory.chargeStateName(MacHistoryRecord(t = 1, k = "mac", level = level, charging = charging, external = external))
        assertEquals("CHARGING", cs(50, true, true))
        assertEquals("FULL", cs(100, false, true))
        assertEquals("NOT_CHARGING", cs(80, false, true))
        assertEquals("DISCHARGING", cs(80, false, false))
        assertEquals("UNKNOWN", cs(80, null, null))
    }

    @Test fun gapRule() {
        val t = 1_000_000_000L
        assertTrue(MacHistory.fillsGap(t, emptyList()))
        assertFalse(MacHistory.fillsGap(t, listOf(t + MacHistory.GAP_MS)))
        assertTrue(MacHistory.fillsGap(t, listOf(t - MacHistory.GAP_MS - 1, t + MacHistory.GAP_MS + 1)))
    }

    @Test fun cursorNeverGoesBack() {
        val p = MacHistory.Page(5, 9, false, 0, ByteArray(0))
        assertEquals(9, MacHistory.nextCursor(3, p))
        assertEquals(12, MacHistory.nextCursor(12, p))
    }

    // ---- daily health series ----

    private val utc = TimeZone.getTimeZone("UTC")
    private val day = 86_400_000L

    @Test fun oneHealthPointPerDayTheLatestWins() {
        var s = emptyList<MacHealthPoint>()
        s = MacHealth.add(s, MacHealthPoint(10 * day + 1_000, 95f, 200, 5900, 6249), utc)
        s = MacHealth.add(s, MacHealthPoint(10 * day + 5_000, 94.9f, 201, 5890, 6249), utc)
        s = MacHealth.add(s, MacHealthPoint(10 * day + 2_000, 99f, 1, 1, 1), utc) // older than the stored one that day
        s = MacHealth.add(s, MacHealthPoint(11 * day, 94.8f, 202, null, null), utc)
        assertEquals(2, s.size); assertEquals(201, s[0].cycles); assertEquals(202, s[1].cycles)
        // The same figures later that day change nothing (the same list comes back).
        assertTrue(MacHealth.add(s, MacHealthPoint(11 * day + 60_000, 94.8f, 202, null, null), utc) === s)
        assertEquals(s, MacHealth.decode(MacHealth.encode(s)))
    }

    @Test fun healthWords() {
        val s = BatteryState(deviceId = "mac:u", name = "MacBook Pro", kind = DeviceKind.LAPTOP, level = 80, chargeState = ChargeState.DISCHARGING,
            timestampMs = 1, healthPct = 94.4f, cycleCount = 212)
        assertEquals("Health 94% · 212 cycles", MacHealth.rowFacts(s))
        assertNull(MacHealth.rowFacts(s.copy(healthPct = null, cycleCount = null)))
        assertEquals("1 cycle", MacHealth.cycles(1))
        assertEquals("5,872 of 6,249 mAh", MacHealth.capacityLine(5872, 6249))
        assertNull(MacHealth.capacityLine(5872, null))
        assertNull(MacHealth.conditionText("  "))
        val pts = listOf(MacHealthPoint(0, 96f, 180, null, null), MacHealthPoint(90 * day, 94f, 211, null, null))
        assertEquals("−2% health and 31 cycles in 90 days", MacHealth.trend(pts))
        assertNull(MacHealth.trend(listOf(pts[0], pts[0].copy(atMs = 3 * day))))
    }

    @Test fun macPowerFigures() {
        val s = MacMerge.macState(MacInfo(id = "u", battery = MacBattery(level = 50, charging = true, external = true, currentMa = 2600, instantCurrentMa = 2626,
            voltageMv = 11836, powerW = 31.1f, adapterW = 65, adapterName = "67W USB-C Power Adapter", systemW = 34.7f)), 0, 0)!!
        assertEquals(2626, s.currentMa); assertEquals(65, s.adapterWatts); assertEquals(34.7f, s.systemPowerW)
        assertEquals(31.1f, MacHealth.batteryWatts(s.voltageMv, s.currentMa)!!, 0.001f)
        assertEquals("+31.1 W", MacHealth.watts(31.1f)); assertEquals("\u22127.7 W", MacHealth.watts(-7.7f))
        assertNull(MacMerge.macState(MacInfo(id = "u", battery = MacBattery(level = 50, external = false, adapterW = 65)), 0, 0)!!.adapterWatts)
    }

    @Test fun macStateCarriesHealthFigures() {
        val s = MacMerge.macState(MacInfo(id = "u", battery = MacBattery(level = 50, designMah = 6249, fullMah = 5872, cycles = 212, condition = " Normal ")), 0, 0)!!
        assertEquals(212, s.cycleCount); assertEquals(6249, s.designCapacityMah); assertEquals(5872, s.fullCapacityMah); assertEquals("Normal", s.batteryCondition)
        // No percentage sent: derived from full and design.
        assertEquals(93.97f, s.healthPct!!, 0.01f)
        val p = MacHealth.pointOf(s)!!
        assertEquals(212, p.cycles); assertEquals(5872, p.fullMah)
    }
}
