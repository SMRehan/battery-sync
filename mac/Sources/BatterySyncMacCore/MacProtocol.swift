import CryptoKit
import Foundation

/// Constants, key derivation and frame formats of docs/mac-companion.md. Pure functions, no I/O.
public enum MacProtocol {
    // MARK: GATT layout (section 2)

    public static let serviceUUIDString = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0001"
    public static let pairUUIDString = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0002"
    public static let challengeUUIDString = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0003"
    public static let authUUIDString = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0004"
    public static let snapshotUUIDString = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0005"
    public static let historyUUIDString = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0006"

    // MARK: Message types

    public enum PairType {
        public static let phoneHello: UInt8 = 0x01   // phone -> Mac: 0x01 | phonePub(65) | phoneNonce(16) | phoneId(16)
        public static let macHello: UInt8 = 0x02     // Mac -> phone: 0x02 | macPub(65) | macNonce(16)
        public static let phoneConfirm: UInt8 = 0x03 // phone -> Mac: 0x03 | HMAC(32)
        public static let macConfirm: UInt8 = 0x04   // Mac -> phone: 0x04 | HMAC(32)
    }
    public static let snapshotFrameType: UInt8 = 0x01
    public static let snapshotNotifyType: UInt8 = 0x02

    public static let pubKeyLength = 65
    public static let nonceLength = 16
    public static let phoneIdLength = 16
    public static let hmacLength = 32
    public static let headerLength = 21
    public static let maxHistoryRecords = 500

    // MARK: Pairing maths (section 3)

    public static func sasInput(phonePub: Data, macPub: Data, phoneNonce: Data, macNonce: Data) -> Data {
        var d = Data("bs-sas-v1".utf8)
        d.append(phonePub); d.append(macPub); d.append(phoneNonce); d.append(macNonce)
        return d
    }

    public static func transcript(phonePub: Data, macPub: Data, phoneNonce: Data, macNonce: Data) -> Data {
        Data(SHA256.hash(data: sasInput(phonePub: phonePub, macPub: macPub, phoneNonce: phoneNonce, macNonce: macNonce)))
    }

    /// First 4 bytes of the transcript, big endian, mod 1 000 000, zero padded to 6 digits.
    public static func sas(transcript: Data) -> String {
        let v = transcript.bigEndianValue(at: 0, width: 4) % 1_000_000
        return String(format: "%06llu", v)
    }

    /// HKDF-SHA256(ikm = shared, salt = phoneNonce | macNonce, info = "bs-mac-v1", L = 32).
    public static func deriveKey(shared: Data, phoneNonce: Data, macNonce: Data) -> Data {
        let key = HKDF<SHA256>.deriveKey(
            inputKeyMaterial: SymmetricKey(data: shared),
            salt: phoneNonce + macNonce,
            info: Data("bs-mac-v1".utf8),
            outputByteCount: 32)
        return key.withUnsafeBytes { Data($0) }
    }

    public static func hmac(key: Data, _ parts: Data...) -> Data {
        var h = HMAC<SHA256>(key: SymmetricKey(data: key))
        for p in parts { h.update(data: p) }
        return Data(h.finalize())
    }

    public static func confirmPhone(key: Data, transcript: Data) -> Data {
        hmac(key: key, Data("confirm-phone".utf8), transcript)
    }

    public static func confirmMac(key: Data, transcript: Data) -> Data {
        hmac(key: key, Data("confirm-mac".utf8), transcript)
    }

    /// `HMAC(key, "auth-v1" | challenge | phoneId)`; the AUTH characteristic value is `phoneId | this`.
    public static func authHmac(key: Data, challenge: Data, phoneId: Data) -> Data {
        hmac(key: key, Data("auth-v1".utf8), challenge, phoneId)
    }

    /// Constant-time comparison.
    public static func equal(_ a: Data, _ b: Data) -> Bool {
        guard a.count == b.count else { return false }
        var diff: UInt8 = 0
        for (x, y) in zip(a, b) { diff |= x ^ y }
        return diff == 0
    }

    // MARK: Snapshot frame (section 4)

    /// `0x01 | seq(8, BE) | sentAtMs(8, BE) | bodyLen(4, BE) | body | HMAC(32)` with
    /// `HMAC = HMAC-SHA256(key, "snap-v1" | header(21 bytes) | body)`.
    public static func frame(key: Data, seq: UInt64, sentAtMs: UInt64, body: Data) -> Data {
        var header = Data([snapshotFrameType])
        header.append(.bigEndian(seq, width: 8))
        header.append(.bigEndian(sentAtMs, width: 8))
        header.append(.bigEndian(UInt64(body.count), width: 4))
        let mac = hmac(key: key, Data("snap-v1".utf8), header, body)
        return header + body + mac
    }

    public struct ParsedFrame: Equatable {
        public let seq: UInt64
        public let sentAtMs: UInt64
        public let body: Data
    }

    /// Verifies and splits a frame; nil on any malformation or bad HMAC.
    public static func parseFrame(_ frame: Data, key: Data) -> ParsedFrame? {
        let f = Data(frame)
        guard f.count >= headerLength + hmacLength, f[0] == snapshotFrameType else { return nil }
        let len = Int(f.bigEndianValue(at: 17, width: 4))
        guard f.count == headerLength + len + hmacLength else { return nil }
        let header = f.subdata(in: 0..<headerLength)
        let body = f.subdata(in: headerLength..<(headerLength + len))
        let mac = f.subdata(in: (headerLength + len)..<f.count)
        guard equal(mac, hmac(key: key, Data("snap-v1".utf8), header, body)) else { return nil }
        return ParsedFrame(seq: f.bigEndianValue(at: 1, width: 8), sentAtMs: f.bigEndianValue(at: 9, width: 8), body: body)
    }

    // MARK: History (section 4b)

    public enum HistoryType {
        public static let request: UInt8 = 0x01 // phone -> Mac: 0x01 | after(8) | max(2)
        public static let ack: UInt8 = 0x02     // phone -> Mac: 0x02 | through(8)
        public static let page: UInt8 = 0x03    // Mac -> phone (read)
    }

    /// What the phone wrote to HISTORY.
    public enum HistoryWrite: Equatable {
        case request(after: Int64, max: Int)
        case ack(through: Int64)
    }

    public static func parseHistoryWrite(_ d: Data) -> HistoryWrite? {
        let d = Data(d)
        guard let type = d.first else { return nil }
        switch (type, d.count) {
        case (HistoryType.request, 11):
            let after = d.bigEndianValue(at: 1, width: 8)
            guard after <= UInt64(Int64.max) else { return nil }
            return .request(after: Int64(after), max: Int(d.bigEndianValue(at: 9, width: 2)))
        case (HistoryType.ack, 9):
            let through = d.bigEndianValue(at: 1, width: 8)
            guard through <= UInt64(Int64.max) else { return nil }
            return .ack(through: Int64(through))
        default:
            return nil
        }
    }

    public static func historyRequest(after: Int64, max: Int) -> Data {
        var d = Data([HistoryType.request])
        d.append(.bigEndian(UInt64(after), width: 8))
        d.append(.bigEndian(UInt64(max), width: 2))
        return d
    }

    public static func historyAck(through: Int64) -> Data {
        var d = Data([HistoryType.ack])
        d.append(.bigEndian(UInt64(through), width: 8))
        return d
    }

    /// `0x03 | after(8) | through(8) | flags(1) | count(2) | bodyLen(2) | body | HMAC(32)`,
    /// `HMAC = HMAC-SHA256(key, "hist-v1" | header(22 bytes) | body)`; flag bit 0 = more entries follow.
    public static func historyPage(key: Data, after: Int64, through: Int64, more: Bool, count: Int, body: Data) -> Data {
        var header = Data([HistoryType.page])
        header.append(.bigEndian(UInt64(after), width: 8))
        header.append(.bigEndian(UInt64(through), width: 8))
        header.append(more ? 1 : 0)
        header.append(.bigEndian(UInt64(count), width: 2))
        header.append(.bigEndian(UInt64(body.count), width: 2))
        return header + body + hmac(key: key, Data("hist-v1".utf8), header, body)
    }

    public struct ParsedHistoryPage: Equatable {
        public let after: Int64, through: Int64, more: Bool, count: Int, body: Data
    }

    /// Verifies and splits a page (the phone's side; used by the tests); nil on any malformation or a bad HMAC.
    public static func parseHistoryPage(_ page: Data, key: Data) -> ParsedHistoryPage? {
        let p = Data(page)
        guard p.count >= 22 + hmacLength, p[0] == HistoryType.page else { return nil }
        let len = Int(p.bigEndianValue(at: 20, width: 2))
        guard p.count == 22 + len + hmacLength else { return nil }
        let header = p.subdata(in: 0..<22), body = p.subdata(in: 22..<(22 + len)), mac = p.subdata(in: (22 + len)..<p.count)
        guard equal(mac, hmac(key: key, Data("hist-v1".utf8), header, body)) else { return nil }
        return ParsedHistoryPage(after: Int64(p.bigEndianValue(at: 1, width: 8)), through: Int64(p.bigEndianValue(at: 9, width: 8)),
                                 more: p[17] & 1 == 1, count: Int(p.bigEndianValue(at: 18, width: 2)), body: body)
    }

    /// SNAPSHOT notification value: `0x02 | seq(8)`.
    public static func snapshotNotification(seq: UInt64) -> Data {
        var d = Data([snapshotNotifyType])
        d.append(.bigEndian(seq, width: 8))
        return d
    }
}
