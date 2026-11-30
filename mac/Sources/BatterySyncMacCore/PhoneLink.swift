import Foundation

// The phone-to-Mac direction (docs/mac-companion.md section 4c): the phone writes a signed snapshot of itself and of every device
// it shows; the Mac keeps it (with its own 30-day log), merges it with what it reads itself and shows it in the status window.

// MARK: JSON v1

public struct PhoneInfo: Codable, Equatable, Sendable {
    public var name: String?
    public var level: Int?
    /// CHARGING, FULL (on the charger at 100 %), NOT_CHARGING (plugged in, holding), DISCHARGING or UNKNOWN.
    public var state: String?
    public var currentMa: Int?
    public var tempC: Double?
    public var healthPct: Double?
    public var minutesToFull: Int?
    public var minutesToEmpty: Int?
    public var readingAtMs: Int64?

    public init(name: String? = nil, level: Int? = nil, state: String? = nil, currentMa: Int? = nil, tempC: Double? = nil, healthPct: Double? = nil,
                minutesToFull: Int? = nil, minutesToEmpty: Int? = nil, readingAtMs: Int64? = nil) {
        self.name = name; self.level = level; self.state = state; self.currentMa = currentMa; self.tempC = tempC; self.healthPct = healthPct
        self.minutesToFull = minutesToFull; self.minutesToEmpty = minutesToEmpty; self.readingAtMs = readingAtMs
    }
}

public struct PhoneDevice: Codable, Equatable, Sendable {
    /// The phone's device id: a Bluetooth address, `watch`, `ha:<entity>`, `watchbt:<addr>`...
    public var id: String
    public var addr: String?
    public var name: String?
    public var kind: String?
    public var level: Int?
    public var state: String?
    public var left: Int?
    public var right: Int?
    public var caseLevel: Int?
    public var leftCharging: Bool?
    public var rightCharging: Bool?
    public var caseCharging: Bool?
    public var connected: Bool?
    public var readingAtMs: Int64?
    /// phone (the phone's own Bluetooth), watch, ha (Home Assistant) or mac (relayed from another paired Mac).
    public var src: String?
    /// With src mac: the other Mac's id and name (a LAPTOP device is that Mac itself).
    public var macId: String?
    public var via: String?

    public init(id: String, addr: String? = nil, name: String? = nil, kind: String? = nil, level: Int? = nil, state: String? = nil,
                left: Int? = nil, right: Int? = nil, caseLevel: Int? = nil, leftCharging: Bool? = nil, rightCharging: Bool? = nil,
                caseCharging: Bool? = nil, connected: Bool? = nil, readingAtMs: Int64? = nil, src: String? = nil, macId: String? = nil, via: String? = nil) {
        self.id = id; self.addr = addr; self.name = name; self.kind = kind; self.level = level; self.state = state
        self.left = left; self.right = right; self.caseLevel = caseLevel; self.leftCharging = leftCharging
        self.rightCharging = rightCharging; self.caseCharging = caseCharging; self.connected = connected; self.readingAtMs = readingAtMs; self.src = src
        self.macId = macId; self.via = via
    }

    /// Another Mac itself (not one of its devices).
    public var isMac: Bool { kind == DeviceKind.laptop.rawValue || id.hasPrefix("mac:") }

    enum CodingKeys: String, CodingKey {
        case id, addr, name, kind, level, state, left, right
        case caseLevel = "case"
        case leftCharging, rightCharging, caseCharging, connected, readingAtMs, src, macId, via
    }
}

public struct PhoneSnapshotDocument: Codable, Equatable, Sendable {
    public var v: Int?
    public var phone: PhoneInfo?
    public var devices: [PhoneDevice]

    public init(phone: PhoneInfo?, devices: [PhoneDevice]) { v = 1; self.phone = phone; self.devices = devices }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v)
        phone = try c.decodeIfPresent(PhoneInfo.self, forKey: .phone)
        devices = try c.decodeIfPresent([PhoneDevice].self, forKey: .devices) ?? []
    }
}

// MARK: Frame

public extension MacProtocol {
    static let phoneSnapshotUUIDString = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0007"
    static let phoneFrameType: UInt8 = 0x04

    /// `0x04 | seq(8) | sentAtMs(8) | bodyLen(4) | body | HMAC(32)`, `HMAC = HMAC-SHA256(key, "phone-snap-v1" | header(21) | body)`.
    static func phoneFrame(key: Data, seq: UInt64, sentAtMs: UInt64, body: Data) -> Data {
        var header = Data([phoneFrameType])
        header.append(.bigEndian(seq, width: 8))
        header.append(.bigEndian(sentAtMs, width: 8))
        header.append(.bigEndian(UInt64(body.count), width: 4))
        return header + body + hmac(key: key, Data("phone-snap-v1".utf8), header, body)
    }

    /// Verifies and splits a phone frame; nil on any malformation or a bad HMAC (a Mac snapshot frame never passes: other type and label).
    static func parsePhoneFrame(_ frame: Data, key: Data) -> ParsedFrame? {
        let f = Data(frame)
        guard f.count >= headerLength + hmacLength, f[0] == phoneFrameType else { return nil }
        let len = Int(f.bigEndianValue(at: 17, width: 4))
        guard f.count == headerLength + len + hmacLength else { return nil }
        let header = f.subdata(in: 0..<headerLength)
        let body = f.subdata(in: headerLength..<(headerLength + len))
        let mac = f.subdata(in: (headerLength + len)..<f.count)
        guard equal(mac, hmac(key: key, Data("phone-snap-v1".utf8), header, body)) else { return nil }
        return ParsedFrame(seq: f.bigEndianValue(at: 1, width: 8), sentAtMs: f.bigEndianValue(at: 9, width: 8), body: body)
    }

    /// A phone frame's body as a document (gzip or plain JSON).
    static func phoneDocument(body: Data) -> PhoneSnapshotDocument? {
        let raw = body.starts(with: [0x1f, 0x8b]) ? (try? Gzip.decompress(body)) : body
        guard let raw else { return nil }
        return try? JSONDecoder().decode(PhoneSnapshotDocument.self, from: raw)
    }

    /// The value of a long (prepared) write from its parts: contiguous from offset 0, at most `max` bytes; nil otherwise.
    static func assembleLongWrite(_ parts: [(offset: Int, value: Data)], max: Int = 512) -> Data? {
        var out = Data()
        for p in parts.sorted(by: { $0.offset < $1.offset }) {
            guard p.offset == out.count else { return nil }
            out.append(p.value)
        }
        return out.count <= max ? out : nil
    }
}

// MARK: Store

/// The phone's last snapshot (`phone.json`, so the window has it after a restart), the last accepted seq per phone (replay check),
/// and a 30-day log of the phone and its devices (`phone-history.jsonl`, the same rules as the Mac's own log; not sent back).
public final class PhoneStore: @unchecked Sendable {
    struct Stored: Codable { var doc: PhoneSnapshotDocument?; var receivedAtMs: Int64?; var seqs: [String: UInt64] }

    private let url: URL?
    private let lock = NSLock()
    private var stored = Stored(doc: nil, receivedAtMs: nil, seqs: [:])
    public let history: HistoryLog

    public init(directory: URL? = AppState.defaultDirectory(), nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) {
        history = HistoryLog(directory: directory, fileName: "phone-history.jsonl", nowMs: nowMs)
        url = directory?.appendingPathComponent("phone.json")
        if let url, let data = try? Data(contentsOf: url), let s = try? JSONDecoder().decode(Stored.self, from: data) { stored = s }
    }

    /// The stored snapshot without creating or changing anything (for `--status`).
    public static func peek(directory: URL) -> (doc: PhoneSnapshotDocument?, receivedAtMs: Int64?) {
        guard let data = try? Data(contentsOf: directory.appendingPathComponent("phone.json")),
              let s = try? JSONDecoder().decode(Stored.self, from: data) else { return (nil, nil) }
        return (s.doc, s.receivedAtMs)
    }

    public var document: PhoneSnapshotDocument? { lock.withLock { stored.doc } }
    public var receivedAtMs: Int64? { lock.withLock { stored.receivedAtMs } }

    /// Accepts a verified frame from `phoneId` when its seq is greater than the last accepted one; stores it and logs it.
    /// Returns the document, or nil for a replay or an unreadable body.
    @discardableResult
    public func accept(_ frame: MacProtocol.ParsedFrame, phoneId: Data, nowMs: Int64) -> PhoneSnapshotDocument? {
        let id = phoneId.hex
        guard let doc = MacProtocol.phoneDocument(body: frame.body) else { return nil }
        let ok: Bool = lock.withLock {
            guard frame.seq > (stored.seqs[id] ?? 0) else { return false }
            stored.seqs[id] = frame.seq
            stored.doc = doc
            stored.receivedAtMs = nowMs
            save()
            return true
        }
        guard ok else { return nil }
        if let p = doc.phone, let level = p.level {
            history.recordBattery(kind: HistoryEntry.kindPhone, level: level, charging: p.state == "CHARGING", external: p.state.map { $0 != "DISCHARGING" && $0 != "UNKNOWN" },
                                  tempC: p.tempC, atMs: nowMs)
        }
        history.recordDevices(doc.devices.compactMap(\.asBtDevice), atMs: nowMs)
        return doc
    }

    /// Forget phone: its data and seqs go; the log stays (it is the Mac's record of the past, like its own).
    public func forget() {
        lock.withLock { stored = Stored(doc: nil, receivedAtMs: nil, seqs: [:]); save() }
    }

    private func save() {
        guard let url else { return }
        if let data = try? JSONEncoder().encode(stored) { try? data.write(to: url, options: .atomic) }
    }
}

public extension PhoneDevice {
    /// As a Mac device record for the log and the merge (no level at all: nil).
    var asBtDevice: BtDevice? {
        guard level != nil || left != nil || right != nil || caseLevel != nil else { return nil }
        return BtDevice(addr: normalizeAddress(addr), name: name ?? id, kind: DeviceKind(rawValue: kind ?? "") ?? .other, level: level, left: left, right: right,
                        caseLevel: caseLevel, leftCharging: leftCharging, rightCharging: rightCharging, caseCharging: caseCharging,
                        readingAtMs: readingAtMs ?? 0, src: "phone")
    }
}

// MARK: Merge (the same per-value rule as the phone's, mirrored)

/// One row of the status window: the values shown and where each came from.
public struct ShownDevice: Equatable, Sendable {
    public var device: BtDevice
    /// CHARGING, FULL, ... when the phone said so (the Mac's own readers do not know it for most devices).
    public var state: String?
    /// The newest reading of any shown value.
    public var readingAtMs: Int64
    /// Values the phone supplied: level, left, right, case, leftCharging, rightCharging, caseCharging.
    public var fromPhone: Set<String>
    /// Where the phone had it (phone, watch, ha, mac) for a device only the phone knows; nil for one the Mac reads.
    public var phoneSource: String?
    public var connected: Bool
    /// The other Mac's name when the values were relayed from it ("Mac mini").
    public var via: String? = nil
}

public enum PhoneMerge {
    /// The phone's value must be MORE than this much newer to replace the Mac's (clock jitter must not flip winners).
    public static let tolerance: Int64 = 30_000

    /// The Mac's devices with fresher phone values filled in, and the phone's devices the Mac does not see.
    /// Phone times are clamped to when the snapshot arrived (a fast phone clock must not win forever).
    /// `otherMacs` are the other paired Macs the phone relays (section 4c); `ownMacId` drops anything about this Mac itself.
    public static func merge(mac: [BtDevice], phone: PhoneSnapshotDocument?, receivedAtMs: Int64?, ownMacId: String? = nil)
        -> (merged: [ShownDevice], phoneOnly: [ShownDevice], otherMacs: [ShownDevice]) {
        let all = (phone?.devices ?? []).filter { d in ownMacId == nil || (d.macId != ownMacId && d.id != "mac:\(ownMacId!)") }
        let otherMacs = all.filter(\.isMac).compactMap { p -> ShownDevice? in
            guard var d = p.asBtDevice else { return nil }
            d.kind = .laptop
            let at = clamp(p.readingAtMs, receivedAtMs)
            d.readingAtMs = at
            return ShownDevice(device: d, state: p.state, readingAtMs: at, fromPhone: ["level"], phoneSource: "mac", connected: p.connected ?? true, via: p.name)
        }
        let phoneDevices = all.filter { !$0.isMac }
        var used = Set<Int>()
        var merged: [ShownDevice] = []
        for d in mac {
            if let i = phoneDevices.indices.first(where: { !used.contains($0) && matches(d, phoneDevices[$0]) }) {
                used.insert(i)
                merged.append(combine(d, phoneDevices[i], receivedAtMs: receivedAtMs))
            } else {
                merged.append(ShownDevice(device: d, state: nil, readingAtMs: d.readingAtMs, fromPhone: [], phoneSource: nil, connected: true))
            }
        }
        let only = phoneDevices.indices.filter { !used.contains($0) }.compactMap { i -> ShownDevice? in
            let p = phoneDevices[i]
            guard let d = p.asBtDevice else { return nil }
            let at = clamp(p.readingAtMs, receivedAtMs)
            var dev = d; dev.readingAtMs = at
            return ShownDevice(device: dev, state: p.state, readingAtMs: at, fromPhone: ["level", "left", "right", "case"],
                               phoneSource: p.src ?? "phone", connected: p.connected ?? true, via: p.via)
        }
        return (merged, only, otherMacs)
    }

    public static func clamp(_ at: Int64?, _ received: Int64?) -> Int64 {
        let r = received ?? Int64.max
        return min(at ?? r, r)
    }

    /// By normalised address; by name and kind only when the phone has no address for it.
    static func matches(_ d: BtDevice, _ p: PhoneDevice) -> Bool {
        if let a = normalizeAddress(p.addr) { return normalizeAddress(d.addr) == a }
        guard let name = p.name?.trimmingCharacters(in: .whitespaces).lowercased(), !name.isEmpty else { return false }
        return d.name.trimmingCharacters(in: .whitespaces).lowercased() == name && (p.kind == nil || p.kind == d.kind.rawValue)
    }

    static func combine(_ d: BtDevice, _ p: PhoneDevice, receivedAtMs: Int64?) -> ShownDevice {
        let phoneAt = clamp(p.readingAtMs, receivedAtMs)
        let phoneNewer = phoneAt - d.readingAtMs > tolerance
        var out = d
        var from = Set<String>()
        func pick<T>(_ key: String, _ mine: T?, _ theirs: T?) -> T? {
            guard let theirs else { return mine }
            if mine == nil || phoneNewer { from.insert(key); return theirs }
            return mine
        }
        out.level = pick("level", d.level, p.level)
        out.left = pick("left", d.left, p.left)
        out.right = pick("right", d.right, p.right)
        out.caseLevel = pick("case", d.caseLevel, p.caseLevel)
        out.leftCharging = pick("leftCharging", d.leftCharging, p.leftCharging)
        out.rightCharging = pick("rightCharging", d.rightCharging, p.rightCharging)
        out.caseCharging = pick("caseCharging", d.caseCharging, p.caseCharging)
        let at = from.isEmpty ? d.readingAtMs : max(d.readingAtMs, phoneAt)
        return ShownDevice(device: out, state: from.contains("level") ? p.state : nil, readingAtMs: at, fromPhone: from, phoneSource: nil, connected: true,
                           via: from.isEmpty ? nil : p.via)
    }
}

// MARK: Low alerts

/// "Notify when a device is low": off by default. One notification per device per discharge: it fires when a fresh reading is at or
/// below the level and the device is not charging, and re-arms once the device charges or rises 5 points above the level.
public final class LowAlerts: @unchecked Sendable {
    public struct Item: Equatable, Sendable {
        public var key: String, name: String, level: Int, charging: Bool, readingAtMs: Int64
        public init(key: String, name: String, level: Int, charging: Bool, readingAtMs: Int64) {
            self.key = key; self.name = name; self.level = level; self.charging = charging; self.readingAtMs = readingAtMs
        }
    }

    /// Readings older than this never alert (a device left in a drawer last week).
    public static let maxAgeMs: Int64 = 60 * 60 * 1000
    public static let rearmMargin = 5
    public static let levels = [10, 15, 20, 30]

    private var fired = Set<String>()
    private let lock = NSLock()
    public init() {}

    /// The items to notify about now.
    public func check(_ items: [Item], threshold: Int, nowMs: Int64) -> [Item] {
        lock.withLock {
            var out: [Item] = []
            for i in items {
                if i.charging || i.level > threshold + Self.rearmMargin { fired.remove(i.key); continue }
                guard i.level <= threshold, nowMs - i.readingAtMs <= Self.maxAgeMs, !fired.contains(i.key) else { continue }
                fired.insert(i.key)
                out.append(i)
            }
            return out
        }
    }
}

// MARK: Readers (pluggable)

/// A source of Bluetooth devices with a battery. The app reads every registered reader and merges what they return (first reader
/// wins a value; later ones fill gaps). New sources (another API, a device-specific protocol) are added to `DeviceReaders.standard`.
public protocol BatteryDeviceReader: Sendable {
    var name: String { get }
    func read() -> [BtDevice]
}

public struct ProfilerDeviceReader: BatteryDeviceReader {
    public init() {}
    public var name: String { "profiler" }
    public func read() -> [BtDevice] { BluetoothProfilerReader.read() }
}

public struct HidDeviceReader: BatteryDeviceReader {
    public init() {}
    public var name: String { "ioreg" }
    public func read() -> [BtDevice] { HidBatteryReader.read() }
}

public enum DeviceReaders {
    public static let standard: [BatteryDeviceReader] = [ProfilerDeviceReader(), HidDeviceReader(), AccessoryDeviceReader()]

    public static func readAll(_ readers: [BatteryDeviceReader] = standard) -> [BtDevice] {
        DeviceMerger.merge(readers.map { $0.read() })
    }
}

public extension DeviceMerger {
    /// Several readers' lists merged in order: the first list's values win, later lists fill gaps or add devices.
    static func merge(_ lists: [[BtDevice]]) -> [BtDevice] {
        guard var result = lists.first else { return [] }
        for next in lists.dropFirst() { result = merge(profiler: result, hid: next) }
        return result.sorted { ($0.addr ?? $0.name) < ($1.addr ?? $1.name) }
    }
}
