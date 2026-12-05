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
    /// Vendor and product ID where the phone knows them (a device a Mac reported with them); absent is fine.
    public var vid: Int?
    public var pid: Int?
    /// The icon the user picked for this device on the phone (a catalog key such as "doorbell"); absent when none was picked, and any
    /// key the Mac does not know draws the icon of `kind` (a later phone build can add keys). Docs: "Picked icon".
    public var icon: String?

    public init(id: String, addr: String? = nil, name: String? = nil, kind: String? = nil, level: Int? = nil, state: String? = nil,
                left: Int? = nil, right: Int? = nil, caseLevel: Int? = nil, leftCharging: Bool? = nil, rightCharging: Bool? = nil,
                caseCharging: Bool? = nil, connected: Bool? = nil, readingAtMs: Int64? = nil, src: String? = nil, macId: String? = nil, via: String? = nil,
                vid: Int? = nil, pid: Int? = nil, icon: String? = nil) {
        self.vid = vid; self.pid = pid; self.icon = icon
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
        case leftCharging, rightCharging, caseCharging, connected, readingAtMs, src, macId, via, vid, pid, icon
    }

    /// `macdev:<name trimmed, lower case>|<KIND>` for a device with no Bluetooth address: the phone's id for a device only a Mac sees
    /// (`MacMerge.accessoryId`), else built from the name and kind the same way. Nil for a device with an address.
    public var macdevKey: String? {
        if id.hasPrefix(noAddressPrefix) { return id }
        guard normalizeAddress(addr) == nil, normalizeAddress(id) == nil else { return nil }
        return noAddressKey(name: name ?? "", kind: kind ?? DeviceKind.other.rawValue)
    }
}

public let noAddressPrefix = "macdev:"

/// The key of a device with no Bluetooth address, the same on the phone (`MacMerge.noAddressKey`) and on the Mac.
public func noAddressKey(name: String, kind: String) -> String {
    noAddressPrefix + name.trimmingCharacters(in: .whitespaces).lowercased() + "|" + kind
}

public extension BtDevice {
    /// The `macdev:` key of a device the Mac reads without an address (the accessory list); nil when it has an address.
    var macdevKey: String? { normalizeAddress(addr) == nil ? noAddressKey(name: name, kind: kind.rawValue) : nil }
}

public struct PhoneSnapshotDocument: Codable, Equatable, Sendable {
    public var v: Int?
    public var phone: PhoneInfo?
    public var devices: [PhoneDevice]
    /// Part 0 only: how many frames the snapshot has (the rest are `0x05` continuations). Absent: this frame is everything.
    public var parts: Int?

    public init(phone: PhoneInfo?, devices: [PhoneDevice], parts: Int? = nil) { v = 1; self.phone = phone; self.devices = devices; self.parts = parts }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v)
        phone = try c.decodeIfPresent(PhoneInfo.self, forKey: .phone)
        devices = try c.decodeIfPresent([PhoneDevice].self, forKey: .devices) ?? []
        parts = try c.decodeIfPresent(Int.self, forKey: .parts)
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

    static let phonePartType: UInt8 = 0x05
    /// `0x05 | seq(8) | sentAtMs(8) | bodyLen(4) | index(1) | count(1)`.
    static let phonePartHeaderLength = headerLength + 2
    /// The most frames one snapshot may have.
    static let maxPhoneParts = 8

    /// A verified continuation: part `index` of `count` of the snapshot `seq` (the seq of its part 0).
    struct PhonePart: Equatable {
        public let seq: UInt64
        public let sentAtMs: UInt64
        public let index: Int
        public let count: Int
        public let body: Data
    }

    /// `0x05 | seq | sentAtMs | bodyLen | index | count | body | HMAC(key, "phone-snap-part-v1" | header(23) | body)`.
    static func phonePart(key: Data, seq: UInt64, sentAtMs: UInt64, index: Int, count: Int, body: Data) -> Data {
        var header = Data([phonePartType])
        header.append(.bigEndian(seq, width: 8))
        header.append(.bigEndian(sentAtMs, width: 8))
        header.append(.bigEndian(UInt64(body.count), width: 4))
        header.append(contentsOf: [UInt8(index), UInt8(count)])
        return header + body + hmac(key: key, Data("phone-snap-part-v1".utf8), header, body)
    }

    /// Verifies and splits a continuation frame; nil on any malformation, an impossible index or count, or a bad HMAC.
    static func parsePhonePart(_ frame: Data, key: Data) -> PhonePart? {
        let f = Data(frame)
        guard f.count >= phonePartHeaderLength + hmacLength, f[0] == phonePartType else { return nil }
        let len = Int(f.bigEndianValue(at: 17, width: 4))
        guard f.count == phonePartHeaderLength + len + hmacLength else { return nil }
        let index = Int(f[21]), count = Int(f[22])
        guard (2...maxPhoneParts).contains(count), (1..<count).contains(index) else { return nil }
        let header = f.subdata(in: 0..<phonePartHeaderLength)
        let body = f.subdata(in: phonePartHeaderLength..<(phonePartHeaderLength + len))
        let tag = f.subdata(in: (phonePartHeaderLength + len)..<f.count)
        guard equal(tag, hmac(key: key, Data("phone-snap-part-v1".utf8), header, body)) else { return nil }
        return PhonePart(seq: f.bigEndianValue(at: 1, width: 8), sentAtMs: f.bigEndianValue(at: 9, width: 8), index: index, count: count, body: body)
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

    /// A snapshot that arrived in part, waiting for the rest (never saved: a restart or the timeout drops it).
    struct Pending {
        var count: Int
        var head: PhoneSnapshotDocument?
        var parts: [Int: [PhoneDevice]] = [:]
        var firstAtMs: Int64
        var complete: Bool { head != nil && parts.count == count - 1 }
    }

    /// A partial snapshot is discarded this long after its first part arrived.
    public static let partTimeoutMs: Int64 = 30_000
    /// At most this many incomplete snapshots are held per phone (the newest).
    static let maxPending = 4
    private var pending: [String: [UInt64: Pending]] = [:]

    /// Accepts a verified frame (part 0, or a whole snapshot) from `phoneId` when its seq is greater than the last accepted one.
    /// A snapshot with continuations (`parts` > 1) is applied only when every part has arrived. Returns the document once it is
    /// applied (stored and logged), or nil for a replay, an unreadable body or a snapshot still waiting for its parts.
    @discardableResult
    public func accept(_ frame: MacProtocol.ParsedFrame, phoneId: Data, nowMs: Int64) -> PhoneSnapshotDocument? {
        guard let doc = MacProtocol.phoneDocument(body: frame.body) else { return nil }
        let id = phoneId.hex
        let applied: PhoneSnapshotDocument? = lock.withLock {
            purge(id, nowMs: nowMs)
            guard frame.seq > (stored.seqs[id] ?? 0) else { return nil }
            guard let n = doc.parts, n > 1 else { return apply(doc, seq: frame.seq, id: id, nowMs: nowMs) }
            guard n <= MacProtocol.maxPhoneParts else { return nil }
            var p = pending[id]?[frame.seq] ?? Pending(count: n, head: nil, firstAtMs: nowMs)
            guard p.count == n, p.head == nil else { return nil }          // another count, or part 0 again
            p.head = doc
            return hold(p, seq: frame.seq, id: id, nowMs: nowMs)
        }
        if let applied { log(applied, nowMs: nowMs) }
        return applied
    }

    /// Accepts a verified continuation frame of the snapshot `part.seq`; the same rules as `accept`. A part of a snapshot already
    /// applied (a replay), a part that arrived twice, or one whose count differs from the others is ignored.
    @discardableResult
    public func accept(part: MacProtocol.PhonePart, phoneId: Data, nowMs: Int64) -> PhoneSnapshotDocument? {
        guard let doc = MacProtocol.phoneDocument(body: part.body) else { return nil }
        let id = phoneId.hex
        let applied: PhoneSnapshotDocument? = lock.withLock {
            purge(id, nowMs: nowMs)
            guard part.seq > (stored.seqs[id] ?? 0) else { return nil }
            var p = pending[id]?[part.seq] ?? Pending(count: part.count, head: nil, firstAtMs: nowMs)
            guard p.count == part.count, p.parts[part.index] == nil else { return nil }
            p.parts[part.index] = doc.devices
            return hold(p, seq: part.seq, id: id, nowMs: nowMs)
        }
        if let applied { log(applied, nowMs: nowMs) }
        return applied
    }

    /// How many incomplete snapshots wait for parts (tests, `--status`).
    public func pendingCount(phoneId: Data) -> Int { lock.withLock { pending[phoneId.hex]?.count ?? 0 } }

    // Called with the lock held.
    private func hold(_ p: Pending, seq: UInt64, id: String, nowMs: Int64) -> PhoneSnapshotDocument? {
        guard p.complete, let head = p.head else {
            var all = pending[id] ?? [:]
            all[seq] = p
            while all.count > Self.maxPending, let oldest = all.keys.min() { all[oldest] = nil }
            pending[id] = all
            return nil
        }
        var merged = head
        merged.parts = nil
        var seen = Set<String>()
        merged.devices = (head.devices + (1..<p.count).flatMap { p.parts[$0] ?? [] }).sorted { ($0.readingAtMs ?? 0) > ($1.readingAtMs ?? 0) }
            .filter { seen.insert($0.id).inserted }          // one row per device id: the freshest reading
        return apply(merged, seq: seq, id: id, nowMs: nowMs)
    }

    // Called with the lock held.
    private func apply(_ doc: PhoneSnapshotDocument, seq: UInt64, id: String, nowMs: Int64) -> PhoneSnapshotDocument {
        var doc = doc
        doc.parts = nil
        stored.seqs[id] = seq
        stored.doc = doc
        stored.receivedAtMs = nowMs
        pending[id] = pending[id]?.filter { $0.key > seq }
        save()
        return doc
    }

    // Called with the lock held.
    private func purge(_ id: String, nowMs: Int64) {
        guard var all = pending[id] else { return }
        all = all.filter { nowMs - $0.value.firstAtMs <= Self.partTimeoutMs }
        pending[id] = all.isEmpty ? nil : all
    }

    private func log(_ doc: PhoneSnapshotDocument, nowMs: Int64) {
        if let p = doc.phone, let level = p.level {
            history.recordBattery(kind: HistoryEntry.kindPhone, level: level, charging: p.state == "CHARGING", external: p.state.map { $0 != "DISCHARGING" && $0 != "UNKNOWN" },
                                  tempC: p.tempC, atMs: nowMs)
        }
        history.recordDevices(doc.devices.compactMap(\.asBtDevice), atMs: nowMs)
    }

    /// Forget phone: its data and seqs go; the log stays (it is the Mac's record of the past, like its own).
    public func forget() {
        lock.withLock { stored = Stored(doc: nil, receivedAtMs: nil, seqs: [:]); pending = [:]; save() }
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
    /// The icon the user picked for this device on the phone (BSGlyph.picked draws it); nil: the icon of its kind.
    public var icon: String? = nil

    public init(device: BtDevice, state: String?, readingAtMs: Int64, fromPhone: Set<String>, phoneSource: String?, connected: Bool,
                via: String? = nil, icon: String? = nil) {
        self.device = device; self.state = state; self.readingAtMs = readingAtMs; self.fromPhone = fromPhone
        self.phoneSource = phoneSource; self.connected = connected; self.via = via; self.icon = icon
    }
}

public enum PhoneMerge {
    /// The phone's value must be MORE than this much newer to replace the Mac's (clock jitter must not flip winners).
    public static let tolerance: Int64 = 30_000

    /// The Mac's devices with fresher phone values filled in, and the phone's devices the Mac does not see.
    /// Phone times are clamped to when the snapshot arrived (a fast phone clock must not win forever).
    /// `otherMacs` are the other paired Macs the phone relays (section 4c); `ownMacId` drops anything about this Mac itself.
    public static func merge(mac: [BtDevice], phone: PhoneSnapshotDocument?, receivedAtMs: Int64?, ownMacId: String? = nil)
        -> (merged: [ShownDevice], phoneOnly: [ShownDevice], otherMacs: [ShownDevice]) {
        let isOwn: (PhoneDevice) -> Bool = { d in ownMacId != nil && (d.macId == ownMacId || d.id == "mac:\(ownMacId!)") }
        let all = (phone?.devices ?? []).filter { !isOwn($0) }
        // Devices of this Mac that are not connected now: the Mac lists only connected ones, so the phone's relay of the last reading
        // (the phone keeps it) is what shows them, greyed with their age. A connected device of this Mac is never taken back.
        let ownGone = dedupe((phone?.devices ?? []).filter { isOwn($0) && !$0.isMac && $0.connected == false })
            .filter { p in !mac.contains { bestMatch($0, in: [p], excluding: []) != nil } }
        let otherMacs = all.filter(\.isMac).compactMap { p -> ShownDevice? in
            guard var d = p.asBtDevice else { return nil }
            d.kind = .laptop
            let at = clamp(p.readingAtMs, receivedAtMs)
            d.readingAtMs = at
            return ShownDevice(device: d, state: p.state, readingAtMs: at, fromPhone: ["level"], phoneSource: "mac", connected: p.connected ?? true, via: p.name, icon: p.icon)
        }
        let phoneDevices = all.filter { !$0.isMac }
        var used = Set<Int>()
        var merged: [ShownDevice] = []
        for d in mac {
            if let i = bestMatch(d, in: phoneDevices, excluding: used) {
                used.insert(i)
                merged.append(combine(d, phoneDevices[i], receivedAtMs: receivedAtMs))
            } else {
                merged.append(ShownDevice(device: d, state: nil, readingAtMs: d.readingAtMs, fromPhone: [], phoneSource: nil, connected: true))
            }
        }
        let only = dedupe(phoneDevices.indices.filter { !used.contains($0) }.map { phoneDevices[$0] }).compactMap { p -> ShownDevice? in
            guard let d = p.asBtDevice else { return nil }
            let at = clamp(p.readingAtMs, receivedAtMs)
            var dev = d; dev.readingAtMs = at
            return ShownDevice(device: dev, state: p.state, readingAtMs: at, fromPhone: ["level", "left", "right", "case"],
                               phoneSource: p.src ?? "phone", connected: p.connected ?? true, via: p.via, icon: p.icon)
        }
        for p in ownGone {
            guard let d = p.asBtDevice else { continue }
            let at = clamp(p.readingAtMs, receivedAtMs)
            var dev = d; dev.readingAtMs = at
            merged.append(ShownDevice(device: dev, state: p.state, readingAtMs: at, fromPhone: ["level", "left", "right", "case"],
                                      phoneSource: "mac", connected: false, via: p.via, icon: p.icon))
        }
        return (merged, only, otherMacs)
    }

    public static func clamp(_ at: Int64?, _ received: Int64?) -> Int64 {
        let r = received ?? Int64.max
        return min(at ?? r, r)
    }

    /// How well the Mac's device `d` and the phone's `p` match, 0 for not at all. Strongest first:
    /// 4 the same normalised address; 3 the same `macdev:<name>|<KIND>` key (an address-less device both sides know, such as an accessory
    /// power source); 2 the same vendor and product ID and the same name; 1 the same name and kind when either side has no address.
    /// Two different addresses, or two different vendor/product IDs, never match.
    static func score(_ d: BtDevice, _ p: PhoneDevice) -> Int {
        let da = normalizeAddress(d.addr), pa = normalizeAddress(p.addr) ?? normalizeAddress(p.id)
        if let da, let pa { return da == pa ? 4 : 0 }
        if let v = d.vendorId, let w = p.vid, v != w { return 0 }
        if let v = d.productId, let w = p.pid, v != w { return 0 }
        let sameName = !name(d.name).isEmpty && name(d.name) == name(p.name)
        if let key = d.macdevKey, let other = p.macdevKey, key == other || (sameMacdevName(key, other) && kindsCompatible(d.kind.rawValue, p.kind, otherMatchesAny: true)) { return 3 }
        guard sameName else { return 0 }
        if d.vendorId != nil, p.vid != nil, d.productId != nil, p.pid != nil { return 2 }
        // Name and kind: only when one side has no address to join by.
        return p.kind == nil || kindsCompatible(d.kind.rawValue, p.kind) ? 1 : 0
    }

    /// Whether two kind names can be the same device: the same kind, or any two of OTHER, KEYBOARD and MOUSE. The phone (v0.1.12)
    /// keeps the id of a device it first stored as OTHER (`macdev:<name>|OTHER`) and only changes its kind, while this Mac maps the
    /// same device to KEYBOARD or MOUSE, so neither the keys nor the kinds agree. With `otherMatchesAny` (the `macdev:` key rule)
    /// OTHER is also compatible with every other kind, as one side only guessed.
    static func kindsCompatible(_ a: String, _ b: String?, otherMatchesAny: Bool = false) -> Bool {
        let x = a.uppercased(), y = (b ?? DeviceKind.other.rawValue).uppercased()
        let loose: Set<String> = [DeviceKind.other.rawValue, DeviceKind.keyboard.rawValue, DeviceKind.mouse.rawValue]
        if x == y || (loose.contains(x) && loose.contains(y)) { return true }
        return otherMatchesAny && (x == DeviceKind.other.rawValue || y == DeviceKind.other.rawValue)
    }

    private static func name(_ n: String?) -> String { (n ?? "").trimmingCharacters(in: .whitespaces).lowercased() }

    /// The name part of two `macdev:` keys is the same (the kind may differ: the phone guesses it from the name, the Mac maps a category).
    private static func sameMacdevName(_ a: String, _ b: String) -> Bool {
        func n(_ k: String) -> Substring { k.dropFirst(noAddressPrefix.count).split(separator: "|", omittingEmptySubsequences: false).first ?? "" }
        return n(a) == n(b) && !n(a).isEmpty
    }

    static func matches(_ d: BtDevice, _ p: PhoneDevice) -> Bool { score(d, p) > 0 }

    /// The unused phone device that matches `d` best (the first among equals).
    static func bestMatch(_ d: BtDevice, in phone: [PhoneDevice], excluding used: Set<Int>) -> Int? {
        var best: (index: Int, score: Int)?
        for i in phone.indices where !used.contains(i) {
            let sc = score(d, phone[i])
            if sc > (best?.score ?? 0) { best = (i, sc) }
        }
        return best?.index
    }

    /// The same device listed twice by the phone (an address row and an address-less row from another source, or the same address
    /// relayed by two Macs): one row, the freshest reading, with the other row's missing values filled in. Rows with different
    /// addresses are different devices.
    static func dedupe(_ list: [PhoneDevice]) -> [PhoneDevice] {
        var out: [PhoneDevice] = []
        for p in list {
            if let i = out.firstIndex(where: { same($0, p) }) {
                let (fresh, old) = (p.readingAtMs ?? 0) > (out[i].readingAtMs ?? 0) ? (p, out[i]) : (out[i], p)
                var m = fresh
                m.addr = m.addr ?? old.addr; m.vid = m.vid ?? old.vid; m.pid = m.pid ?? old.pid
                m.left = m.left ?? old.left; m.right = m.right ?? old.right; m.caseLevel = m.caseLevel ?? old.caseLevel
                out[i] = m
            } else {
                out.append(p)
            }
        }
        return out
    }

    private static func same(_ a: PhoneDevice, _ b: PhoneDevice) -> Bool {
        if a.id == b.id { return true }
        let x = normalizeAddress(a.addr) ?? normalizeAddress(a.id), y = normalizeAddress(b.addr) ?? normalizeAddress(b.id)
        if let x, let y { return x == y }
        // Different sources (watch, Home Assistant, a Mac) never fold into each other by name alone.
        if let v = a.vid, let w = b.vid, v != w { return false }
        if let v = a.pid, let w = b.pid, v != w { return false }
        guard !name(a.name).isEmpty, name(a.name) == name(b.name), !a.isMac, !b.isMac else { return false }
        let accessory = { (p: PhoneDevice) in p.src == nil || p.src == "phone" || p.src == "mac" }
        return accessory(a) && accessory(b) && (a.kind == b.kind || a.kind == nil || b.kind == nil)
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
        // The user's pick on the phone shows on the Mac's own row of the same device too.
        return ShownDevice(device: out, state: from.contains("level") ? p.state : nil, readingAtMs: at, fromPhone: from, phoneSource: nil, connected: true,
                           via: from.isEmpty ? nil : p.via, icon: p.icon)
    }
}

// MARK: Low alerts

/// "Notify when a device is low": off by default. One notification per device per discharge: it fires when a fresh reading is at or
/// below the level and the device is not charging, and re-arms once the device charges or rises 5 points above the level.
public final class LowAlerts: @unchecked Sendable {
    public struct Item: Equatable, Sendable {
        public var key: String, name: String, level: Int, charging: Bool, readingAtMs: Int64
        /// What the notification draws: the device kind's name (PHONE, EARBUDS...) and the icon picked on the phone, if any.
        public var kind: String?, icon: String?
        public init(key: String, name: String, level: Int, charging: Bool, readingAtMs: Int64, kind: String? = nil, icon: String? = nil) {
            self.key = key; self.name = name; self.level = level; self.charging = charging; self.readingAtMs = readingAtMs
            self.kind = kind; self.icon = icon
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
    public func read() -> [BtDevice] { BluetoothProfilerReader.read(book: learnInto) }
    /// The address book to teach (nil: none, e.g. the read-only `--dump-snapshot`).
    public var learnInto: DeviceAddressBook? = nil
}

public struct HidDeviceReader: BatteryDeviceReader {
    public init() {}
    public var name: String { "ioreg" }
    public func read() -> [BtDevice] { HidBatteryReader.read() }
}

public enum DeviceReaders {
    public static let standard: [BatteryDeviceReader] = [ProfilerDeviceReader(), HidDeviceReader(), AccessoryDeviceReader()]

    /// The standard readers, with the profiler teaching `book` every address it lists (the app's own book; tests pass none).
    public static func readers(learningInto book: DeviceAddressBook?) -> [BatteryDeviceReader] {
        var profiler = ProfilerDeviceReader(); profiler.learnInto = book
        return [profiler, HidDeviceReader(), AccessoryDeviceReader()]
    }

    /// Every reader's devices as one list with one entry per device: readings of the same device join (address, kind and IDs kept,
    /// the freshest value per field), and a reading without an address gets the one remembered for that device, so a device
    /// keeps the same identity whichever readers see it at the moment (the phone would otherwise list it twice).
    /// `book` nil (the default, so a test or a read-only caller never touches the app's own book): nothing is remembered or filled in.
    public static func readAll(_ readers: [BatteryDeviceReader] = standard, book: DeviceAddressBook? = nil, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> [BtDevice] {
        let merged = DeviceMerger.merge(readers.map { $0.read() })
        guard let book else { return merged }
        book.learn(from: merged, nowMs: nowMs)
        // Joined again after the addresses went in: an address-less reading and an addressed one of the same device are one now.
        return DeviceMerger.merge(profiler: [], hid: book.fill(merged)).sorted { ($0.addr ?? $0.name) < ($1.addr ?? $1.name) }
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
