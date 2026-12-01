package com.rehansyed.batterysync.shared

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The other direction of the Mac link (docs/mac-companion.md section 4c): the phone writes the Mac a signed snapshot of itself and
 * of every device it shows, so the Mac's status window has them too. Same frame as the Mac's snapshot with its own type byte and
 * HMAC label, so a frame can never be reflected from one direction into the other:
 *
 * `0x04 | seq(8, BE) | sentAtMs(8, BE) | bodyLen(4, BE) | body | HMAC(32)`, `HMAC = HMAC-SHA256(key, "phone-snap-v1" | header(21) | body)`,
 * body = gzip of UTF-8 JSON ([PhoneSnapshotDoc]). The Mac accepts a frame only from a phone that passed AUTH on that connection,
 * and only with a seq greater than the last it accepted from that phone; the phone's seq starts at its wall clock in ms and only grows.
 * The frame is written to PHONE_SNAPSHOT (`...0007`) with a write request (a long write when it exceeds the MTU), at most [MAX_FRAME_BYTES].
 */
object PhoneSnapshot {
    const val FRAME_TYPE: Byte = 0x04
    const val MAX_FRAME_BYTES = 512
    private const val OVERHEAD = MacProtocol.FRAME_HEADER_LEN + MacProtocol.MAC_LEN
    private val LABEL = "phone-snap-v1".toByteArray(Charsets.UTF_8)

    /** At most one write a minute; an unchanged snapshot is written again only after [REPEAT_MS]. */
    const val MIN_GAP_MS = 60_000L
    const val REPEAT_MS = 15 * 60_000L

    /** Absent fields stay out of the JSON (the frame has 512 bytes). */
    val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = false; explicitNulls = false }

    const val SRC_PHONE = "phone"
    const val SRC_WATCH = "watch"
    const val SRC_HOME_ASSISTANT = "ha"
    /** Relayed from another paired Mac ([PhoneDevice.macId], [PhoneDevice.via]). */
    const val SRC_MAC = "mac"

    /** A paired Mac as the phone knows it. */
    data class MacRef(val id: String, val name: String)

    // ---- building ----

    /**
     * The document for [states] (the phone's visible device list) as sent to the Mac [recipientMacId], built once per paired Mac: the phone itself
     * (`deviceId == phoneId`), every device the phone has from its own sources, and, relayed with `src = mac`, every other paired
     * Mac (`mac:<id>` rows) and the devices only another Mac sees. [macOf] says which Mac supplied a device only a Mac sees (null:
     * unknown, the device is left out). The recipient's own rows never go back to it; with [recipientMacId] null no Mac data goes. Devices are newest reading first.
     */
    fun build(
        states: List<BatteryState>, nowMs: Long, phoneId: String = "phone",
        recipientMacId: String? = null, macOf: (BatteryState) -> MacRef? = { null },
    ): PhoneSnapshotDoc {
        val phone = states.firstOrNull { it.deviceId == phoneId }?.let { s ->
            val charging = s.chargeState == ChargeState.CHARGING
            PhoneInfo(
                name = s.name.takeIf { it.isNotBlank() }, level = s.level, state = s.chargeState.name, currentMa = s.currentMa,
                tempC = s.temperatureC, healthPct = s.healthPct,
                minutesToFull = s.fullAtMs?.takeIf { charging && it > nowMs }?.let { ((it - nowMs + 59_999) / 60_000).toInt() },
                minutesToEmpty = s.minutesToTarget?.takeIf { s.chargeState == ChargeState.DISCHARGING && it in 0 until 65_535 },
                readingAtMs = DisplayRules.readingMs(s),
            )
        }
        val devices = states.asSequence()
            .filter { it.deviceId != phoneId }
            .mapNotNull { s ->
                val isMac = s.deviceId.startsWith(MacMerge.MAC_PREFIX)
                val mac: MacRef? = when {
                    isMac -> MacRef(s.deviceId.removePrefix(MacMerge.MAC_PREFIX), s.name)
                    s.fromMac || s.kind == DeviceKind.LAPTOP -> macOf(s) ?: return@mapNotNull null
                    else -> null
                }
                // Unknown recipient: no Mac data at all (it could be the recipient's own).
                if (mac != null && (recipientMacId == null || mac.id == recipientMacId)) return@mapNotNull null
                // A device the recipient also sees itself is not "only another Mac's": it already has its own reading.
                if (mac != null && !isMac && s.alsoMacs?.containsKey(recipientMacId) == true) return@mapNotNull null
                PhoneDevice(
                    id = s.deviceId, addr = MacMerge.normalizeAddress(s.deviceId), name = s.name, kind = s.kind.name, level = s.level,
                    state = s.chargeState.name, left = s.leftLevel, right = s.rightLevel, case = s.caseLevel,
                    leftCharging = s.leftCharging, rightCharging = s.rightCharging, caseCharging = s.caseCharging,
                    connected = s.connected, readingAtMs = DisplayRules.readingMs(s),
                    src = if (mac != null) SRC_MAC else sourceOf(s), macId = mac?.id, via = mac?.name,
                    vid = s.vendorId, pid = s.productId,
                    icon = s.icon,
                )
            }
            .sortedByDescending { it.readingAtMs ?: 0L }
            .toList()
        return PhoneSnapshotDoc(phone = phone, devices = devices)
    }

    /** Where the phone got a device: its own Bluetooth (`phone`), the watch (`watch`, the watch itself and devices it reports) or Home Assistant (`ha`). */
    fun sourceOf(s: BatteryState): String = when {
        HomeAssistant.isHaDevice(s.deviceId) -> SRC_HOME_ASSISTANT
        s.kind == DeviceKind.WATCH || s.deviceId.startsWith("watchbt:") -> SRC_WATCH
        else -> SRC_PHONE
    }

    // ---- frame ----

    fun encodeFrameRaw(key: ByteArray, seq: Long, sentAtMs: Long, body: ByteArray): ByteArray {
        val h = byteArrayOf(FRAME_TYPE) + be(seq, 8) + be(sentAtMs, 8) + be(body.size.toLong(), 4)
        return h + body + MacProtocol.hmacSha256(key, LABEL, h, body)
    }

    /**
     * The frame for [doc], fitted to [maxBytes]: the devices with the oldest readings go first, one at a time; the phone itself
     * always stays. Returns the frame and the document it carries.
     */
    fun frame(key: ByteArray, seq: Long, sentAtMs: Long, doc: PhoneSnapshotDoc, maxBytes: Int = MAX_FRAME_BYTES): Pair<ByteArray, PhoneSnapshotDoc> {
        var d = doc.copy(devices = doc.devices.sortedByDescending { it.readingAtMs ?: 0L })
        var body = body(d)
        while (body.size + OVERHEAD > maxBytes && d.devices.isNotEmpty()) {
            d = d.copy(devices = d.devices.dropLast(1))
            body = body(d)
        }
        return encodeFrameRaw(key, seq, sentAtMs, body) to d
    }

    /** The most parts one snapshot may have (part 0 plus 7 continuations); devices beyond them (oldest readings) are dropped. */
    const val MAX_PARTS = 8
    const val PART_TYPE: Byte = 0x05
    /** `0x05 | seq(8) | sentAtMs(8) | bodyLen(4) | index(1) | count(1)`. */
    const val PART_HEADER_LEN = MacProtocol.FRAME_HEADER_LEN + 2
    private const val PART_OVERHEAD = PART_HEADER_LEN + MacProtocol.MAC_LEN
    private val PART_LABEL = "phone-snap-part-v1".toByteArray(Charsets.UTF_8)
    /** Room kept in part 0 for the `"parts":N` field and the few bytes the compression of a different N can add. */
    private const val PARTS_SLACK = 24

    /** A verified continuation frame: part [index] of [count] of the snapshot [seq] (the seq of its part 0). */
    class Part(val seq: Long, val sentAtMs: Long, val index: Int, val count: Int, val body: ByteArray) {
        fun bodyJson(): String? = runCatching { MacProtocol.gunzipIfNeeded(body).decodeToString() }.getOrNull()
    }

    fun encodePartRaw(key: ByteArray, seq: Long, sentAtMs: Long, index: Int, count: Int, body: ByteArray): ByteArray {
        val h = byteArrayOf(PART_TYPE) + be(seq, 8) + be(sentAtMs, 8) + be(body.size.toLong(), 4) + byteArrayOf(index.toByte(), count.toByte())
        return h + body + MacProtocol.hmacSha256(key, PART_LABEL, h, body)
    }

    /** Verifies a continuation frame; null when malformed, not a part, an impossible index or count, or the HMAC does not match. */
    fun decodePart(key: ByteArray, frame: ByteArray): Part? {
        if (frame.size < PART_OVERHEAD || frame[0] != PART_TYPE) return null
        val len = readBe(frame, 17, 4)
        if (len != (frame.size - PART_OVERHEAD).toLong()) return null
        val index = frame[21].toInt() and 0xFF
        val count = frame[22].toInt() and 0xFF
        if (count !in 2..MAX_PARTS || index !in 1 until count) return null
        val head = frame.copyOfRange(0, PART_HEADER_LEN)
        val body = frame.copyOfRange(PART_HEADER_LEN, PART_HEADER_LEN + len.toInt())
        val tag = frame.copyOfRange(frame.size - MacProtocol.MAC_LEN, frame.size)
        if (!MacProtocol.constantTimeEquals(MacProtocol.hmacSha256(key, PART_LABEL, head, body), tag)) return null
        return Part(readBe(frame, 1, 8), readBe(frame, 9, 8), index, count, body)
    }

    /** The frames of one snapshot, in write order: part 0 (a normal `0x04` frame) then the continuations. [delivered] is what they carry. */
    class Frames(val frames: List<ByteArray>, val delivered: PhoneSnapshotDoc)

    /**
     * Every device of [doc] in as many frames of at most [maxBytes] as needed (up to [MAX_PARTS]; the devices with the oldest readings
     * are dropped beyond that). Part 0 is a normal phone frame with the phone itself and the freshest devices, plus `"parts":N` when
     * there are continuations; an older Mac build reads it as before and rejects the continuations. All parts carry [seq], the
     * snapshot id. A snapshot that fits one frame is exactly what [frame] returns.
     */
    fun frames(key: ByteArray, seq: Long, sentAtMs: Long, doc: PhoneSnapshotDoc, maxBytes: Int = MAX_FRAME_BYTES): Frames {
        val sorted = doc.devices.sortedByDescending { it.readingAtMs ?: 0L }
        val whole = doc.copy(devices = sorted)
        if (body(whole).size + OVERHEAD <= maxBytes) return Frames(listOf(encodeFrameRaw(key, seq, sentAtMs, body(whole))), whole)

        val head = doc.copy(parts = 2, devices = emptyList())
        val headCount = fit(sorted) { n -> body(head.copy(devices = sorted.take(n))).size + OVERHEAD <= maxBytes - PARTS_SLACK }
        var rest = sorted.drop(headCount)
        val chunks = mutableListOf<List<PhoneDevice>>()
        while (rest.isNotEmpty() && chunks.size < MAX_PARTS - 1) {
            val n = fit(rest) { k -> body(PhoneSnapshotDoc(devices = rest.take(k))).size + PART_OVERHEAD <= maxBytes }
            if (n == 0) { rest = rest.drop(1); continue }   // a device that cannot fit a frame alone is dropped
            chunks += rest.take(n); rest = rest.drop(n)
        }
        val count = chunks.size + 1
        if (chunks.isEmpty()) return Frames(listOf(encodeFrameRaw(key, seq, sentAtMs, body(doc.copy(devices = sorted.take(headCount))))), doc.copy(devices = sorted.take(headCount)))
        val first = head.copy(parts = count, devices = sorted.take(headCount))
        val out = mutableListOf(encodeFrameRaw(key, seq, sentAtMs, body(first)))
        chunks.forEachIndexed { i, c -> out += encodePartRaw(key, seq, sentAtMs, i + 1, count, body(PhoneSnapshotDoc(devices = c))) }
        return Frames(out, first.copy(parts = null, devices = first.devices + chunks.flatten()))
    }

    /** The largest n in 0..list.size for which [ok] holds (binary search, then walked down in case the size is not monotonic). */
    private fun fit(list: List<*>, ok: (Int) -> Boolean): Int {
        var lo = 0
        var hi = list.size
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (ok(mid)) lo = mid else hi = mid - 1
        }
        while (lo > 0 && !ok(lo)) lo--
        return lo
    }

    fun body(doc: PhoneSnapshotDoc): ByteArray = MacProtocol.gzip(json.encodeToString(PhoneSnapshotDoc.serializer(), doc).toByteArray(Charsets.UTF_8))

    /** Verifies a frame (the Mac's side; the phone's tests use it); null when malformed or the HMAC does not match. */
    fun decodeFrame(key: ByteArray, frame: ByteArray): MacProtocol.Frame? {
        if (frame.size < OVERHEAD || frame[0] != FRAME_TYPE) return null
        val len = readBe(frame, 17, 4)
        if (len != (frame.size - OVERHEAD).toLong()) return null
        val head = frame.copyOfRange(0, MacProtocol.FRAME_HEADER_LEN)
        val body = frame.copyOfRange(MacProtocol.FRAME_HEADER_LEN, MacProtocol.FRAME_HEADER_LEN + len.toInt())
        val tag = frame.copyOfRange(frame.size - MacProtocol.MAC_LEN, frame.size)
        if (!MacProtocol.constantTimeEquals(MacProtocol.hmacSha256(key, LABEL, head, body), tag)) return null
        return MacProtocol.Frame(readBe(frame, 1, 8), readBe(frame, 9, 8), body)
    }

    fun parse(text: String): PhoneSnapshotDoc? = runCatching { json.decodeFromString(PhoneSnapshotDoc.serializer(), text) }.getOrNull()

    /** The next seq: the wall clock in ms, or one more than the last when the clock went back. */
    fun nextSeq(last: Long, nowMs: Long): Long = maxOf(last + 1, nowMs)

    /**
     * Whether to write now: never within [MIN_GAP_MS] of the last write; then when the document changed ([fingerprint] differs
     * from [lastFingerprint]) or [REPEAT_MS] passed (so the Mac's "age" stays honest).
     */
    fun shouldSend(lastSentAtMs: Long, lastFingerprint: String?, fingerprint: String, nowMs: Long): Boolean {
        val gap = nowMs - lastSentAtMs
        if (lastSentAtMs > 0 && gap in 0 until MIN_GAP_MS) return false
        return fingerprint != lastFingerprint || lastSentAtMs <= 0 || gap >= REPEAT_MS || gap < 0
    }

    /** What decides "changed": the values shown, not the reading times (those move on every report). */
    fun fingerprint(doc: PhoneSnapshotDoc): String = json.encodeToString(
        PhoneSnapshotDoc.serializer(),
        doc.copy(phone = doc.phone?.copy(readingAtMs = null, currentMa = null, tempC = null), devices = doc.devices.map { it.copy(readingAtMs = null) }),
    )

    private fun be(v: Long, n: Int): ByteArray = ByteArray(n) { i -> (v ushr (8 * (n - 1 - i))).toByte() }
    private fun readBe(b: ByteArray, from: Int, n: Int): Long {
        var v = 0L
        for (i in 0 until n) v = (v shl 8) or (b[from + i].toLong() and 0xFF)
        return v
    }
}

/** Phone snapshot JSON v1 (section 4c). Absent means unknown; unknown fields are ignored on both sides. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PhoneSnapshotDoc(
    @EncodeDefault val v: Int = 1,
    val phone: PhoneInfo? = null,
    val devices: List<PhoneDevice> = emptyList(),
    /** Part 0 only, when the snapshot has continuation frames (`0x05`): how many frames there are in all. Absent: this frame is everything. */
    val parts: Int? = null,
)

@Serializable
data class PhoneInfo(
    val name: String? = null,
    val level: Int? = null,
    /** A [ChargeState] name: CHARGING, FULL (on the charger at 100 %), NOT_CHARGING (plugged in, holding), DISCHARGING, UNKNOWN. */
    val state: String? = null,
    val currentMa: Int? = null,
    val tempC: Float? = null,
    val healthPct: Float? = null,
    val minutesToFull: Int? = null,
    val minutesToEmpty: Int? = null,
    val readingAtMs: Long? = null,
)

@Serializable
data class PhoneDevice(
    /** The phone's device id (a Bluetooth address, `watch`, `ha:<entity>`, `watchbt:<addr>`...). */
    val id: String,
    /** `AA:BB:CC:DD:EE:FF` when the id is a Bluetooth address: what the Mac joins its own devices by. */
    val addr: String? = null,
    val name: String? = null,
    /** A [DeviceKind] name. */
    val kind: String? = null,
    val level: Int? = null,
    /** A [ChargeState] name. */
    val state: String? = null,
    val left: Int? = null,
    val right: Int? = null,
    @SerialName("case") val case: Int? = null,
    val leftCharging: Boolean? = null,
    val rightCharging: Boolean? = null,
    val caseCharging: Boolean? = null,
    val connected: Boolean? = null,
    val readingAtMs: Long? = null,
    /** [PhoneSnapshot.SRC_PHONE], [PhoneSnapshot.SRC_WATCH], [PhoneSnapshot.SRC_HOME_ASSISTANT] or [PhoneSnapshot.SRC_MAC]. */
    val src: String? = null,
    /** With src `mac`: the id and name of the other Mac that read it (a `mac:<id>` row is that Mac itself). */
    val macId: String? = null,
    val via: String? = null,
    /** Vendor and product ID where the phone knows them (a device a Mac reported with them); the Mac matches on them. Absent is fine. */
    val vid: Int? = null,
    val pid: Int? = null,
    /** The icon the user picked for the device ([DeviceIcon.key]: `doorbell`, `camera`, ...); absent = the icon of [kind]. A reader that does not know the key (or the field) draws the kind's icon. */
    val icon: String? = null,
)
