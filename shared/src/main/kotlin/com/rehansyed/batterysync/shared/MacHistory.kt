package com.rehansyed.batterysync.shared

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.TimeZone

/**
 * The Mac's own history and how the phone fetches it (docs/mac-companion.md section 4b). The Mac keeps 30 days of readings
 * whether or not the phone is in reach: its battery ([KIND_MAC]), its Bluetooth devices' levels ([KIND_DEVICE]) and once a day
 * its battery health ([KIND_HEALTH]). Every record has its own time [MacHistoryRecord.t], strictly increasing across the whole
 * log, so "everything after t" is an exact cursor.
 *
 * On the HISTORY characteristic, after AUTH on the same link:
 * - the phone writes a request `0x01 | after(8 ms, BE) | max(2, BE)`;
 * - it reads one page `0x03 | after(8) | through(8) | flags(1) | count(2) | bodyLen(2) | body | HMAC(32)`, with
 *   `HMAC = HMAC-SHA256(key, "hist-v1" | header(22 bytes) | body)` and body = gzip of a UTF-8 JSON array of records, oldest first.
 *   `after` repeats the request (the phone rejects a page for another request), `through` is the newest record's time (the
 *   next request's `after`; equal to `after` when the page is empty), flag bit 0 = more records follow. A page is never longer
 *   than [MAX_PAGE_BYTES] (Android reads at most 512 bytes of a value), so it holds as many records as fit, at least one;
 * - once it has stored everything it fetched, it writes an ack `0x02 | through(8)` so the Mac can show how far the phone has it.
 *
 * Pure JVM, checked against docs/mac-companion-vectors.json like [MacProtocol].
 */
object MacHistory {
    const val TYPE_REQUEST: Byte = 0x01
    const val TYPE_ACK: Byte = 0x02
    const val TYPE_PAGE: Byte = 0x03
    const val REQUEST_LEN = 11
    const val ACK_LEN = 9
    const val PAGE_HEADER_LEN = 22
    const val MAX_PAGE_BYTES = 512
    const val FLAG_MORE = 0x01

    /** The most records one request may ask for. */
    const val MAX_RECORDS = 500

    /** How long the Mac keeps its readings: what a first sync can bring back. */
    const val KEEP_MS = 30 * 24 * 3_600_000L

    /** The phone ignores records stamped further than this into its future (a Mac with a wrong clock). */
    const val MAX_FUTURE_MS = 24 * 3_600_000L

    /**
     * A Mac reading of a device the phone keeps itself is stored only where the phone has no reading of its own within this
     * distance: it fills gaps (the buds were with the Mac) and never doubles the phone's line.
     */
    const val GAP_MS = 15 * 60_000L

    const val KIND_MAC = "mac"
    const val KIND_DEVICE = "dev"
    const val KIND_HEALTH = "health"

    private val HIST_LABEL = "hist-v1".toByteArray(Charsets.UTF_8)

    // ---- wire format ----

    fun requestBytes(afterMs: Long, max: Int = MAX_RECORDS): ByteArray {
        val m = max.coerceIn(1, MAX_RECORDS)
        return byteArrayOf(TYPE_REQUEST) + be(afterMs, 8) + be(m.toLong(), 2)
    }

    fun ackBytes(throughMs: Long): ByteArray = byteArrayOf(TYPE_ACK) + be(throughMs, 8)

    /** A page around an already prepared [body] (gzip on the wire; the vectors use an uncompressed one). */
    fun encodePageRaw(key: ByteArray, afterMs: Long, throughMs: Long, more: Boolean, count: Int, body: ByteArray): ByteArray {
        val h = header(afterMs, throughMs, more, count, body.size)
        return h + body + MacProtocol.hmacSha256(key, HIST_LABEL, h, body)
    }

    private fun header(afterMs: Long, throughMs: Long, more: Boolean, count: Int, bodyLen: Int): ByteArray =
        byteArrayOf(TYPE_PAGE) + be(afterMs, 8) + be(throughMs, 8) + byteArrayOf(if (more) FLAG_MORE.toByte() else 0) +
            be(count.toLong(), 2) + be(bodyLen.toLong(), 2)

    /** A page whose HMAC verified. */
    class Page(val afterMs: Long, val throughMs: Long, val more: Boolean, val count: Int, val body: ByteArray) {
        /** The records, oldest first; null for a corrupt body, JSON that is not a record list, or a count that does not match. */
        fun records(): List<MacHistoryRecord>? = runCatching {
            val text = MacProtocol.gunzipIfNeeded(body).decodeToString()
            MacProtocol.json.decodeFromString<List<MacHistoryRecord>>(text)
        }.getOrNull()?.takeIf { it.size == count }
    }

    enum class PageError { MALFORMED, BAD_HMAC, WRONG_REQUEST }

    sealed class PageResult {
        class Ok(val page: Page) : PageResult()
        class Rejected(val reason: PageError) : PageResult()
    }

    /** Checks the length, the HMAC (constant time) and that the page answers the request for [expectedAfterMs]. */
    fun decodePage(key: ByteArray, bytes: ByteArray, expectedAfterMs: Long): PageResult {
        if (bytes.size < PAGE_HEADER_LEN + MacProtocol.MAC_LEN || bytes[0] != TYPE_PAGE) return PageResult.Rejected(PageError.MALFORMED)
        val bodyLen = readBe(bytes, 20, 2).toInt()
        if (bytes.size != PAGE_HEADER_LEN + bodyLen + MacProtocol.MAC_LEN) return PageResult.Rejected(PageError.MALFORMED)
        val head = bytes.copyOfRange(0, PAGE_HEADER_LEN)
        val body = bytes.copyOfRange(PAGE_HEADER_LEN, PAGE_HEADER_LEN + bodyLen)
        val tag = bytes.copyOfRange(bytes.size - MacProtocol.MAC_LEN, bytes.size)
        if (!MacProtocol.constantTimeEquals(MacProtocol.hmacSha256(key, HIST_LABEL, head, body), tag)) return PageResult.Rejected(PageError.BAD_HMAC)
        val after = readBe(bytes, 1, 8)
        val through = readBe(bytes, 9, 8)
        if (after != expectedAfterMs || through < after) return PageResult.Rejected(PageError.WRONG_REQUEST)
        return PageResult.Ok(Page(after, through, (bytes[17].toInt() and FLAG_MORE) != 0, readBe(bytes, 18, 2).toInt(), body))
    }

    private fun be(v: Long, n: Int): ByteArray = ByteArray(n) { i -> (v ushr (8 * (n - 1 - i))).toByte() }
    private fun readBe(b: ByteArray, from: Int, n: Int): Long {
        var v = 0L
        for (i in 0 until n) v = (v shl 8) or (b[from + i].toLong() and 0xFF)
        return v
    }

    // ---- what the phone keeps of a page ----

    /** The records worth storing: a known kind, a time after 0 and not beyond [MAX_FUTURE_MS], levels 0 to 100; one per time, oldest first. */
    fun valid(records: List<MacHistoryRecord>, nowMs: Long): List<MacHistoryRecord> =
        records.filter { r ->
            r.t > 0 && r.t <= nowMs + MAX_FUTURE_MS && when (r.k) {
                KIND_MAC -> r.level in 0..100
                KIND_DEVICE -> levelOf(r) != null
                KIND_HEALTH -> r.healthPct != null || r.cycles != null
                else -> false
            }
        }.sortedBy { it.t }.distinctBy { it.t }

    /** A device record's level: its own, else the lower bud, else the case (as [MacMerge] does for snapshots). */
    fun levelOf(r: MacHistoryRecord): Int? =
        (r.level ?: listOfNotNull(r.left, r.right).minOrNull() ?: r.case)?.takeIf { it in 0..100 }

    /** A device record as the [MacDevice] the snapshot merge rule understands. */
    fun asDevice(r: MacHistoryRecord): MacDevice =
        MacDevice(addr = r.addr, name = r.name, kind = r.kind, level = r.level, left = r.left, right = r.right, case = r.case, readingAtMs = r.t)

    /** The charge state stored for a Mac battery record (same mapping as [MacMerge.macState]). */
    fun chargeStateName(r: MacHistoryRecord): String = when {
        r.charging == true -> ChargeState.CHARGING.name
        r.external == true -> if ((r.level ?: 0) >= 100) ChargeState.FULL.name else ChargeState.NOT_CHARGING.name
        r.charging == false || r.external == false -> ChargeState.DISCHARGING.name
        else -> ChargeState.UNKNOWN.name
    }

    /**
     * The phone also stores the Mac's level from each snapshot, a moment after the Mac recorded the same sample. A Mac record is
     * the same reading as a stored row when the row is within [SAME_READING_MS] with the same level and charge state.
     */
    const val SAME_READING_MS = 2 * 60_000L

    fun sameReading(t: Long, level: Int, chargeState: String, rowT: Long, rowLevel: Int, rowChargeState: String): Boolean =
        t == rowT || (kotlin.math.abs(t - rowT) <= SAME_READING_MS && level == rowLevel && chargeState == rowChargeState)

    /** True when [t] is more than [GAP_MS] from every one of the phone's own reading times [ownTimes]. */
    fun fillsGap(t: Long, ownTimes: Collection<Long>): Boolean = ownTimes.none { kotlin.math.abs(it - t) <= GAP_MS }

    /** The cursor after a stored page: its `through`, never lower than [cursorMs]. */
    fun nextCursor(cursorMs: Long, page: Page): Long = maxOf(cursorMs, page.throughMs)
}

/**
 * One record of the Mac's history (section 4b). [k] is [MacHistory.KIND_MAC], [MacHistory.KIND_DEVICE] or [MacHistory.KIND_HEALTH];
 * the fields that kind does not use are absent. Unknown fields are ignored, so the Mac can add some.
 */
@Serializable
data class MacHistoryRecord(
    val t: Long,
    val k: String,
    // mac: the Mac's battery
    val level: Int? = null,
    val charging: Boolean? = null,
    val external: Boolean? = null,
    val tempC: Float? = null,
    val currentMa: Int? = null,
    val voltageMv: Int? = null,
    // dev: one Bluetooth device (level above, plus these)
    val addr: String? = null,
    val name: String? = null,
    val kind: String? = null,
    val left: Int? = null,
    val right: Int? = null,
    @SerialName("case") val case: Int? = null,
    // health: once a day
    val cycles: Int? = null,
    val designMah: Int? = null,
    val fullMah: Int? = null,
    val healthPct: Float? = null,
    val condition: String? = null,
)

/** One day of the Mac's battery health as the phone keeps it. */
data class MacHealthPoint(val atMs: Long, val healthPct: Float?, val cycles: Int?, val fullMah: Int?, val designMah: Int?)

/**
 * The Mac's daily health series on the phone (one point per local day, the latest of that day wins) and the words for it.
 * Encoded as `atMs|healthPct|cycles|fullMah|designMah` joined by `;`, empty fields for unknown.
 */
object MacHealth {
    /** The most days kept (a year and a bit). */
    const val MAX_POINTS = 400

    fun encode(points: List<MacHealthPoint>): String = points.joinToString(";") { p ->
        listOf(p.atMs.toString(), p.healthPct?.toString().orEmpty(), p.cycles?.toString().orEmpty(), p.fullMah?.toString().orEmpty(), p.designMah?.toString().orEmpty())
            .joinToString("|")
    }

    fun decode(text: String?): List<MacHealthPoint> {
        if (text.isNullOrBlank()) return emptyList()
        return text.split(';').mapNotNull { row ->
            val f = row.split('|')
            val at = f.getOrNull(0)?.toLongOrNull() ?: return@mapNotNull null
            MacHealthPoint(at, f.getOrNull(1)?.toFloatOrNull(), f.getOrNull(2)?.toIntOrNull(), f.getOrNull(3)?.toIntOrNull(), f.getOrNull(4)?.toIntOrNull())
        }.sortedBy { it.atMs }
    }

    private fun day(ms: Long, tz: TimeZone): Long = Math.floorDiv(ms + tz.getOffset(ms), 86_400_000L)

    /**
     * [points] with [p] added: a point the same local day as an existing one replaces it when it is newer and its figures differ;
     * older points and repeats of the same figures leave [points] as they are (so a snapshot every minute writes nothing).
     */
    fun add(points: List<MacHealthPoint>, p: MacHealthPoint, tz: TimeZone = TimeZone.getDefault()): List<MacHealthPoint> {
        val d = day(p.atMs, tz)
        val same = points.firstOrNull { day(it.atMs, tz) == d }
        if (same != null && (same.atMs >= p.atMs || same.copy(atMs = p.atMs) == p)) return points
        return (points.filterNot { day(it.atMs, tz) == d } + p).sortedBy { it.atMs }.takeLast(MAX_POINTS)
    }

    /** A health record of the Mac's history as a point; null for other kinds. */
    fun pointOf(r: MacHistoryRecord): MacHealthPoint? =
        if (r.k != MacHistory.KIND_HEALTH) null else MacHealthPoint(r.t, r.healthPct, r.cycles, r.fullMah, r.designMah)

    /** The Mac's latest figures from its snapshot state as a point; null when it reported none. */
    fun pointOf(s: BatteryState): MacHealthPoint? =
        if (s.healthPct == null && s.cycleCount == null) null else MacHealthPoint(s.timestampMs, s.healthPct, s.cycleCount, s.fullCapacityMah, s.designCapacityMah)

    /** "Health 94% · 212 cycles" for the Mac's row, or null when the Mac reported neither. */
    fun rowFacts(s: BatteryState): String? =
        listOfNotNull(s.healthPct?.let { "Health %.0f%%".format(java.util.Locale.ENGLISH, it) }, s.cycleCount?.let { cycles(it) })
            .joinToString(" · ").ifEmpty { null }

    fun cycles(n: Int): String = if (n == 1) "1 cycle" else "$n cycles"

    /** "5,872 of 6,249 mAh" (full charge capacity of design capacity); null unless both are known. */
    /** Battery power in W from voltage and current, + charging, − on battery; null unless both are known. */
    fun batteryWatts(voltageMv: Int?, currentMa: Int?): Float? =
        if (voltageMv == null || currentMa == null) null else Math.round(voltageMv.toLong() * currentMa / 100_000.0) / 10f

    /** "+31.1 W" / "−7.7 W". */
    fun watts(w: Float): String = (if (w < 0) "\u2212" else if (w > 0) "+" else "") + "%.1f W".format(java.util.Locale.ENGLISH, kotlin.math.abs(w))

    fun capacityLine(full: Int?, design: Int?): String? =
        if (full == null || design == null || design <= 0) null else "%,d of %,d mAh".format(java.util.Locale.ENGLISH, full, design)

    /** The condition macOS reports ("Normal", "Service Recommended"); null when absent or blank. */
    fun conditionText(condition: String?): String? = condition?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * How the health moved over the stored days, e.g. "−2% and 31 cycles in 90 days"; null with fewer than two points
     * a week apart, or when neither figure is known at both ends.
     */
    fun trend(points: List<MacHealthPoint>): String? {
        val first = points.firstOrNull() ?: return null
        val last = points.last()
        val days = ((last.atMs - first.atMs) / 86_400_000L).toInt()
        if (days < 7) return null
        val parts = buildList {
            val h0 = first.healthPct; val h1 = last.healthPct
            if (h0 != null && h1 != null) {
                val d = Math.round(h1 - h0)
                add(if (d == 0) "Health steady" else (if (d < 0) "−" else "+") + "${kotlin.math.abs(d)}% health")
            }
            val c0 = first.cycles; val c1 = last.cycles
            if (c0 != null && c1 != null && c1 >= c0) add(cycles(c1 - c0))
        }
        if (parts.isEmpty()) return null
        return parts.joinToString(" and ") + " in $days days"
    }
}
