package com.rehansyed.batterysync.shared

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The phone's half of the Mac companion protocol (docs/mac-companion.md): pairing math, pairing messages,
 * the snapshot frame and the JSON model. Pure JVM (javax.crypto, java.security, java.util.zip), no Android classes,
 * so it is checked against docs/mac-companion-vectors.json in the shared unit tests.
 */
object MacProtocol {
    /** GATT service and characteristics (section 2 of the note). */
    const val SERVICE_UUID = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0001"
    const val PAIR_UUID = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0002"
    const val CHALLENGE_UUID = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0003"
    const val AUTH_UUID = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0004"
    const val SNAPSHOT_UUID = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0005"
    const val HISTORY_UUID = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0006"

    /** The phone writes its own snapshot here ([PhoneSnapshot], section 4c). */
    const val PHONE_SNAPSHOT_UUID = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0007"

    const val PUB_LEN = 65
    const val NONCE_LEN = 16
    const val ID_LEN = 16
    const val MAC_LEN = 32
    const val CHALLENGE_LEN = 16
    const val FRAME_HEADER_LEN = 21
    const val FRAME_TYPE: Byte = 0x01

    /** Pairing message types on the PAIR characteristic. */
    const val MSG_PHONE_HELLO: Byte = 0x01
    const val MSG_MAC_HELLO: Byte = 0x02
    const val MSG_CONFIRM_PHONE: Byte = 0x03
    const val MSG_CONFIRM_MAC: Byte = 0x04

    /** A snapshot body inflating beyond this is rejected (a real one is a few KB). */
    const val MAX_BODY_BYTES = 1 shl 20

    private val SAS_LABEL = "bs-sas-v1".toByteArray(Charsets.UTF_8)
    private val HKDF_INFO = "bs-mac-v1".toByteArray(Charsets.UTF_8)
    private val CONFIRM_PHONE_LABEL = "confirm-phone".toByteArray(Charsets.UTF_8)
    private val CONFIRM_MAC_LABEL = "confirm-mac".toByteArray(Charsets.UTF_8)
    private val AUTH_LABEL = "auth-v1".toByteArray(Charsets.UTF_8)
    private val SNAP_LABEL = "snap-v1".toByteArray(Charsets.UTF_8)

    val json: Json = Json { ignoreUnknownKeys = true }

    // ---- hashing and MACs ----

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun hmacSha256(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(if (key.isEmpty()) ByteArray(1) else key, "HmacSHA256"))
        parts.forEach { mac.update(it) }
        return mac.doFinal()
    }

    /** Constant-time comparison (no early exit on the first differing byte). */
    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    /** RFC 5869 HKDF with SHA-256. */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..(255 * MAC_LEN)) { "bad HKDF length" }
        // An empty salt means HashLen zero bytes (RFC 5869 section 2.2); hmacSha256 maps an empty key to one zero byte, which is the same HMAC key.
        val prk = hmacSha256(salt, ikm)
        val out = ByteArrayOutputStream()
        var t = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            t = hmacSha256(prk, t, info, byteArrayOf(counter.toByte()))
            out.write(t)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    // ---- pairing math (section 3) ----

    /** `"bs-sas-v1" | phonePub | macPub | phoneNonce | macNonce`. */
    fun sasInput(phonePub: ByteArray, macPub: ByteArray, phoneNonce: ByteArray, macNonce: ByteArray): ByteArray =
        SAS_LABEL + phonePub + macPub + phoneNonce + macNonce

    /** `SHA-256(sasInput)`. */
    fun transcript(sasInput: ByteArray): ByteArray = sha256(sasInput)

    /** The 6-digit code both screens show: first 4 bytes of the transcript, big endian, mod 1 000 000, zero padded. */
    fun sas(transcript: ByteArray): String {
        val v = ((transcript[0].toLong() and 0xFF) shl 24) or ((transcript[1].toLong() and 0xFF) shl 16) or
            ((transcript[2].toLong() and 0xFF) shl 8) or (transcript[3].toLong() and 0xFF)
        return (v % 1_000_000L).toString().padStart(6, '0')
    }

    /** `HKDF-SHA256(ikm = shared, salt = phoneNonce | macNonce, info = "bs-mac-v1", L = 32)`. */
    fun deriveKey(sharedSecret: ByteArray, phoneNonce: ByteArray, macNonce: ByteArray): ByteArray =
        hkdfSha256(sharedSecret, phoneNonce + macNonce, HKDF_INFO, 32)

    /** `HMAC(key, "confirm-phone" | transcript)`, written by the phone (message 0x03). */
    fun confirmPhone(key: ByteArray, transcript: ByteArray): ByteArray = hmacSha256(key, CONFIRM_PHONE_LABEL, transcript)

    /** `HMAC(key, "confirm-mac" | transcript)`, indicated by the Mac (message 0x04). */
    fun confirmMac(key: ByteArray, transcript: ByteArray): ByteArray = hmacSha256(key, CONFIRM_MAC_LABEL, transcript)

    /** `HMAC(key, "auth-v1" | challenge | phoneId)`. */
    fun authHmac(key: ByteArray, challenge: ByteArray, phoneId: ByteArray): ByteArray =
        hmacSha256(key, AUTH_LABEL, challenge, phoneId)

    /** The value written to the AUTH characteristic: `phoneId(16) | HMAC(32)`. */
    fun authPayload(key: ByteArray, challenge: ByteArray, phoneId: ByteArray): ByteArray =
        phoneId + authHmac(key, challenge, phoneId)

    fun randomBytes(n: Int, random: SecureRandom = SecureRandom()): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    // ---- P-256 keys (java.security) ----

    /** A fresh P-256 pair: [publicPoint] is the 65-byte X9.63 uncompressed point (`04 | X | Y`). */
    class EcKeyPair(val publicPoint: ByteArray, val privateKey: PrivateKey)

    private val p256Params: ECParameterSpec by lazy {
        AlgorithmParameters.getInstance("EC").apply { init(ECGenParameterSpec("secp256r1")) }.getParameterSpec(ECParameterSpec::class.java)
    }

    fun generateKeyPair(random: SecureRandom = SecureRandom()): EcKeyPair {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"), random)
        val pair = gen.generateKeyPair()
        return EcKeyPair(encodePoint(pair.public as ECPublicKey), pair.private)
    }

    /** Java public key to the 65-byte uncompressed point. */
    fun encodePoint(key: ECPublicKey): ByteArray {
        val out = ByteArray(PUB_LEN)
        out[0] = 0x04
        fixed32(key.w.affineX).copyInto(out, 1)
        fixed32(key.w.affineY).copyInto(out, 33)
        return out
    }

    /** The 65-byte uncompressed point to a Java public key; throws [IllegalArgumentException] for a malformed point or one not on the curve. */
    fun decodePoint(point: ByteArray): ECPublicKey {
        require(point.size == PUB_LEN && point[0] == 0x04.toByte()) { "not an uncompressed P-256 point" }
        val x = BigInteger(1, point.copyOfRange(1, 33))
        val y = BigInteger(1, point.copyOfRange(33, 65))
        val p = (p256Params.curve.field as ECFieldFp).p
        require(x < p && y < p) { "coordinate out of range" }
        val lhs = y.multiply(y).mod(p)
        val rhs = x.pow(3).add(p256Params.curve.a.multiply(x)).add(p256Params.curve.b).mod(p)
        require(lhs == rhs) { "point is not on the curve" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), p256Params)) as ECPublicKey
    }

    /** ECDH: the 32-byte x coordinate of the shared point. */
    fun ecdh(privateKey: PrivateKey, peerPoint: ByteArray): ByteArray {
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(privateKey)
        ka.doPhase(decodePoint(peerPoint), true)
        return fixed32(BigInteger(1, ka.generateSecret()))
    }

    private fun fixed32(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        val out = ByteArray(32)
        val src = if (raw.size > 32) raw.copyOfRange(raw.size - 32, raw.size) else raw
        src.copyInto(out, 32 - src.size)
        return out
    }

    // ---- pairing messages (section 3) ----

    sealed class PairingMessage {
        /** 0x01, phone to Mac. */
        class PhoneHello(val phonePub: ByteArray, val phoneNonce: ByteArray, val phoneId: ByteArray) : PairingMessage()

        /** 0x02, Mac to phone (indication). */
        class MacHello(val macPub: ByteArray, val macNonce: ByteArray) : PairingMessage()

        /** 0x03, phone to Mac. */
        class ConfirmPhone(val hmac: ByteArray) : PairingMessage()

        /** 0x04, Mac to phone (indication). */
        class ConfirmMac(val hmac: ByteArray) : PairingMessage()
    }

    fun encodePairing(m: PairingMessage): ByteArray = when (m) {
        is PairingMessage.PhoneHello -> byteArrayOf(MSG_PHONE_HELLO) + m.phonePub.also { require(it.size == PUB_LEN) } +
            m.phoneNonce.also { require(it.size == NONCE_LEN) } + m.phoneId.also { require(it.size == ID_LEN) }
        is PairingMessage.MacHello -> byteArrayOf(MSG_MAC_HELLO) + m.macPub.also { require(it.size == PUB_LEN) } +
            m.macNonce.also { require(it.size == NONCE_LEN) }
        is PairingMessage.ConfirmPhone -> byteArrayOf(MSG_CONFIRM_PHONE) + m.hmac.also { require(it.size == MAC_LEN) }
        is PairingMessage.ConfirmMac -> byteArrayOf(MSG_CONFIRM_MAC) + m.hmac.also { require(it.size == MAC_LEN) }
    }

    /** Parses a pairing message; null for an unknown type or a wrong length. */
    fun decodePairing(b: ByteArray): PairingMessage? {
        if (b.isEmpty()) return null
        return when (b[0]) {
            MSG_PHONE_HELLO -> if (b.size == 1 + PUB_LEN + NONCE_LEN + ID_LEN) PairingMessage.PhoneHello(
                b.copyOfRange(1, 66), b.copyOfRange(66, 82), b.copyOfRange(82, 98),
            ) else null
            MSG_MAC_HELLO -> if (b.size == 1 + PUB_LEN + NONCE_LEN) PairingMessage.MacHello(b.copyOfRange(1, 66), b.copyOfRange(66, 82)) else null
            MSG_CONFIRM_PHONE -> if (b.size == 1 + MAC_LEN) PairingMessage.ConfirmPhone(b.copyOfRange(1, 33)) else null
            MSG_CONFIRM_MAC -> if (b.size == 1 + MAC_LEN) PairingMessage.ConfirmMac(b.copyOfRange(1, 33)) else null
            else -> null
        }
    }

    /**
     * The phone's side of one pairing exchange, in memory only. Flow: write [helloBytes]; on the Mac's 0x02 indication call
     * [onMacHello] (then show [sas] and compare with the Mac's popover); after the user confirms write [confirmBytes];
     * on the Mac's 0x04 indication call [verifyMacConfirm]; when it is true store [key] (see the phone's MacPairingStore).
     */
    class PhonePairing(val phoneId: ByteArray, random: SecureRandom = SecureRandom()) {
        private val pair = generateKeyPair(random)
        val phoneNonce: ByteArray = randomBytes(NONCE_LEN, random)
        val phonePub: ByteArray get() = pair.publicPoint
        private var macNonceValue: ByteArray? = null
        private var transcriptValue: ByteArray? = null
        private var keyValue: ByteArray? = null

        init { require(phoneId.size == ID_LEN) }

        fun helloBytes(): ByteArray = encodePairing(PairingMessage.PhoneHello(pair.publicPoint, phoneNonce, phoneId))

        /** Handles the Mac's hello; false when the message is not a valid hello (bad point). */
        fun onMacHello(m: PairingMessage.MacHello): Boolean {
            val shared = runCatching { ecdh(pair.privateKey, m.macPub) }.getOrNull() ?: return false
            macNonceValue = m.macNonce
            transcriptValue = transcript(sasInput(pair.publicPoint, m.macPub, phoneNonce, m.macNonce))
            keyValue = deriveKey(shared, phoneNonce, m.macNonce)
            return true
        }

        /** The 6-digit code, null until [onMacHello] succeeded. */
        val sas: String? get() = transcriptValue?.let { sas(it) }

        /** The derived key, null until [onMacHello] succeeded. Store it only after [verifyMacConfirm] is true. */
        val key: ByteArray? get() = keyValue

        /** Message 0x03; null until [onMacHello] succeeded. */
        fun confirmBytes(): ByteArray? {
            val k = keyValue ?: return null
            return encodePairing(PairingMessage.ConfirmPhone(confirmPhone(k, transcriptValue!!)))
        }

        fun verifyMacConfirm(m: PairingMessage.ConfirmMac): Boolean {
            val k = keyValue ?: return false
            return constantTimeEquals(confirmMac(k, transcriptValue!!), m.hmac)
        }
    }

    // ---- snapshot frame (section 4) ----

    /** A frame whose HMAC verified. [body] is the raw body bytes (gzip on the wire; see [bodyJson]). */
    class Frame(val seq: Long, val sentAtMs: Long, val body: ByteArray) {
        /** The UTF-8 JSON text: the body inflated when it is gzip, taken as is otherwise. Null for a corrupt or oversized body. */
        fun bodyJson(): String? = runCatching { gunzipIfNeeded(body).decodeToString() }.getOrNull()

        /** The parsed snapshot; null for a corrupt body or JSON that is not a snapshot. */
        fun snapshot(): MacSnapshot? = bodyJson()?.let { parseSnapshot(it) }
    }

    /** Why a frame was not accepted. */
    enum class FrameError { MALFORMED, BAD_HMAC }

    sealed class FrameResult {
        class Ok(val frame: Frame) : FrameResult()
        class Rejected(val reason: FrameError) : FrameResult()
    }

    private fun be64(v: Long): ByteArray = ByteArray(8) { i -> (v ushr (56 - 8 * i)).toByte() }
    private fun readBe(b: ByteArray, from: Int, n: Int): Long {
        var v = 0L
        for (i in 0 until n) v = (v shl 8) or (b[from + i].toLong() and 0xFF)
        return v
    }

    private fun header(seq: Long, sentAtMs: Long, bodyLen: Int): ByteArray =
        byteArrayOf(FRAME_TYPE) + be64(seq) + be64(sentAtMs) + byteArrayOf((bodyLen ushr 24).toByte(), (bodyLen ushr 16).toByte(), (bodyLen ushr 8).toByte(), bodyLen.toByte())

    /** Builds a frame around an already prepared [body] (gzip bytes; the tests use it with an uncompressed body for the vector). */
    fun encodeFrameRaw(key: ByteArray, seq: Long, sentAtMs: Long, body: ByteArray): ByteArray {
        val h = header(seq, sentAtMs, body.size)
        return h + body + hmacSha256(key, SNAP_LABEL, h, body)
    }

    /** Builds a frame: gzip of the UTF-8 [jsonText], then the HMAC. */
    fun encodeFrame(key: ByteArray, seq: Long, sentAtMs: Long, jsonText: String): ByteArray =
        encodeFrameRaw(key, seq, sentAtMs, gzip(jsonText.toByteArray(Charsets.UTF_8)))

    /** Checks length and HMAC (constant time). Replay is a separate check: [isFresh]. */
    fun decodeFrame(key: ByteArray, frame: ByteArray): FrameResult {
        if (frame.size < FRAME_HEADER_LEN + MAC_LEN || frame[0] != FRAME_TYPE) return FrameResult.Rejected(FrameError.MALFORMED)
        val bodyLen = readBe(frame, 17, 4)
        if (bodyLen < 0 || bodyLen != (frame.size - FRAME_HEADER_LEN - MAC_LEN).toLong()) return FrameResult.Rejected(FrameError.MALFORMED)
        val head = frame.copyOfRange(0, FRAME_HEADER_LEN)
        val body = frame.copyOfRange(FRAME_HEADER_LEN, FRAME_HEADER_LEN + bodyLen.toInt())
        val tag = frame.copyOfRange(frame.size - MAC_LEN, frame.size)
        if (!constantTimeEquals(hmacSha256(key, SNAP_LABEL, head, body), tag)) return FrameResult.Rejected(FrameError.BAD_HMAC)
        return FrameResult.Ok(Frame(readBe(frame, 1, 8), readBe(frame, 9, 8), body))
    }

    /** Replay check: a frame is accepted only when its [seq] is greater than the last accepted one (0 = none yet). */
    fun isFresh(seq: Long, lastAccepted: Long): Boolean = seq > lastAccepted

    fun gzip(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    /** Inflates [data] when it starts with the gzip magic, else returns it; throws when the result exceeds [MAX_BODY_BYTES]. */
    fun gunzipIfNeeded(data: ByteArray): ByteArray {
        if (data.size < 2 || data[0] != 0x1f.toByte() || data[1] != 0x8b.toByte()) return data
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        GZIPInputStream(ByteArrayInputStream(data)).use { gz ->
            while (true) {
                val n = gz.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_BODY_BYTES) throw java.io.IOException("snapshot body too large")
            }
        }
        return out.toByteArray()
    }

    /** Parses the snapshot JSON; null when it is not valid snapshot JSON. */
    fun parseSnapshot(text: String): MacSnapshot? = runCatching { json.decodeFromString<MacSnapshot>(text) }.getOrNull()

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }
    fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
}

/** Snapshot JSON v1 (section 4). Every field is optional: absent means unknown; unknown fields are ignored. */
@Serializable
data class MacSnapshot(
    val v: Int = 1,
    val mac: MacInfo? = null,
    val devices: List<MacDevice> = emptyList(),
)

@Serializable
data class MacInfo(
    /** Stable uuid of this Mac install. */
    val id: String? = null,
    val name: String? = null,
    val model: String? = null,
    val battery: MacBattery? = null,
)

@Serializable
data class MacBattery(
    val level: Int? = null,
    val charging: Boolean? = null,
    /** Mains power connected. */
    val external: Boolean? = null,
    val minutesToFull: Int? = null,
    val minutesToEmpty: Int? = null,
    val designMah: Int? = null,
    val fullMah: Int? = null,
    val healthPct: Float? = null,
    val cycles: Int? = null,
    val tempC: Float? = null,
    val voltageMv: Int? = null,
    val currentMa: Int? = null,
    val condition: String? = null,
    /** Current right now (InstantAmperage, mA, + into the battery); [currentMa] is the averaged Amperage. */
    val instantCurrentMa: Int? = null,
    /** Battery power in W, + while charging, − on battery. */
    val powerW: Float? = null,
    /** The adapter's rating in W and its generic name ("67W USB-C Power Adapter"); absent on battery. */
    val adapterW: Int? = null,
    val adapterName: String? = null,
    /** What the whole Mac draws in W, when macOS reports it. */
    val systemW: Float? = null,
)

@Serializable
data class MacDevice(
    /** `AA:BB:CC:DD:EE:FF` as the Mac normalises it, or absent. The phone normalises again. */
    val addr: String? = null,
    val name: String? = null,
    /** A [DeviceKind] name; anything else is treated as unknown. */
    val kind: String? = null,
    val level: Int? = null,
    val left: Int? = null,
    val right: Int? = null,
    @SerialName("case") val case: Int? = null,
    val leftCharging: Boolean? = null,
    val rightCharging: Boolean? = null,
    val caseCharging: Boolean? = null,
    val readingAtMs: Long? = null,
    /** Where the Mac got it: profiler, ioreg or ble. */
    val src: String? = null,
    /** USB/Bluetooth vendor and product ID when the Mac's source knows them (accessory list, profiler); absent otherwise. */
    val vid: Int? = null,
    val pid: Int? = null,
)
