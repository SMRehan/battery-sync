import Foundation

// A Swift packer for phone snapshots, used by the tests and by `BatterySyncMac --fixture-status`. The real encoder is the phone's
// (Kotlin, `PhoneSnapshot.frames`); this follows the same wire format (docs/mac-companion.md section 4c) so the Mac side can be
// exercised end to end without a phone. The Mac app itself never sends a phone snapshot.

public enum PhoneFixture {
    /// The frames of one snapshot, in write order: part 0 (`0x04`, with `"parts":N` when there are continuations) then `0x05` parts.
    /// Every frame is at most `maxBytes`. Devices go into frames in the order given.
    public static func frames(key: Data, seq: UInt64, sentAtMs: UInt64, phone: PhoneInfo?, devices: [PhoneDevice], maxBytes: Int = 512) throws -> [Data] {
        func encode(_ doc: PhoneSnapshotDocument) throws -> Data {
            // Sorted keys: Foundation's key order can differ between runs, and the packing measures sizes, so it must be stable.
            let enc = JSONEncoder(); enc.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
            return try Gzip.compress(try enc.encode(doc))
        }
        let overhead = MacProtocol.headerLength + MacProtocol.hmacLength
        let partOverhead = MacProtocol.phonePartHeaderLength + MacProtocol.hmacLength
        var rest = devices
        var first: [PhoneDevice] = []
        while let d = rest.first, try encode(PhoneSnapshotDocument(phone: phone, devices: first + [d], parts: 2)).count + overhead <= maxBytes - 24 {
            first.append(d); rest.removeFirst()
        }
        if rest.isEmpty, try encode(PhoneSnapshotDocument(phone: phone, devices: devices)).count + overhead <= maxBytes {
            return [MacProtocol.phoneFrame(key: key, seq: seq, sentAtMs: sentAtMs, body: try encode(PhoneSnapshotDocument(phone: phone, devices: devices)))]
        }
        var chunks: [[PhoneDevice]] = []
        while !rest.isEmpty && chunks.count < MacProtocol.maxPhoneParts - 1 {
            var chunk: [PhoneDevice] = []
            while let d = rest.first, try encode(PhoneSnapshotDocument(phone: nil, devices: chunk + [d])).count + partOverhead <= maxBytes {
                chunk.append(d); rest.removeFirst()
            }
            if chunk.isEmpty { rest.removeFirst(); continue }
            chunks.append(chunk)
        }
        let count = chunks.count + 1
        if chunks.isEmpty { return [MacProtocol.phoneFrame(key: key, seq: seq, sentAtMs: sentAtMs, body: try encode(PhoneSnapshotDocument(phone: phone, devices: first)))] }
        var out = [MacProtocol.phoneFrame(key: key, seq: seq, sentAtMs: sentAtMs, body: try encode(PhoneSnapshotDocument(phone: phone, devices: first, parts: count)))]
        for (i, c) in chunks.enumerated() {
            out.append(MacProtocol.phonePart(key: key, seq: seq, sentAtMs: sentAtMs, index: i + 1, count: count, body: try encode(PhoneSnapshotDocument(phone: nil, devices: c))))
        }
        return out
    }

    /// `n` phone devices from every source: Bluetooth addresses (some the Mac also reads), a watch, Home Assistant sensors, an
    /// address-less keyboard another Mac relays, with documentation addresses only. Newest reading first.
    public static func devices(count n: Int, nowMs: Int64) -> [PhoneDevice] {
        (0..<n).map { i in
            switch i % 5 {
            case 1: return PhoneDevice(id: "ha:sensor.door_\(i)", name: "Door sensor \(i)", kind: "OTHER", level: 90 - i, state: "UNKNOWN", connected: true, readingAtMs: nowMs - Int64(i) * 20_000, src: "ha")
            case 2: return PhoneDevice(id: "02:00:5E:11:00:\(String(format: "%02X", i))", addr: "02:00:5E:11:00:\(String(format: "%02X", i))", name: "Gamepad \(i)", kind: "OTHER", level: 80 - i, state: "UNKNOWN", connected: true, readingAtMs: nowMs - Int64(i) * 20_000, src: "mac", macId: "mini", via: "Mac mini")
            default: return PhoneDevice(id: "02:00:5E:10:00:\(String(format: "%02X", i))", addr: "02:00:5E:10:00:\(String(format: "%02X", i))", name: "Bluetooth device \(i)", kind: "OTHER", level: 95 - i, state: "UNKNOWN", connected: true, readingAtMs: nowMs - Int64(i) * 20_000, src: "phone")
            }
        }
    }
}
