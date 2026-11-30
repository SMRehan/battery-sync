import Foundation

/// One record of the Mac's history (docs/mac-companion.md section 4b). `k` is "mac" (this Mac's battery), "dev" (one Bluetooth
/// device) or "health" (once a day); fields the kind does not use are nil and left out of the JSON.
public struct HistoryEntry: Codable, Equatable, Sendable {
    public static let kindMac = "mac"
    public static let kindDevice = "dev"
    public static let kindHealth = "health"
    /// The phone's own battery, in the Mac's log of what the phone sent (`phone-history.jsonl`, never sent back).
    public static let kindPhone = "phone"

    public var t: Int64
    public var k: String
    // mac
    public var level: Int?
    public var charging: Bool?
    public var external: Bool?
    public var tempC: Double?
    public var currentMa: Int?
    public var voltageMv: Int?
    // dev (level above, plus these)
    public var addr: String?
    public var name: String?
    public var kind: String?
    public var left: Int?
    public var right: Int?
    public var caseLevel: Int?
    // health
    public var cycles: Int?
    public var designMah: Int?
    public var fullMah: Int?
    public var healthPct: Double?
    public var condition: String?

    public init(t: Int64, k: String, level: Int? = nil, charging: Bool? = nil, external: Bool? = nil, tempC: Double? = nil,
                currentMa: Int? = nil, voltageMv: Int? = nil, addr: String? = nil, name: String? = nil, kind: String? = nil, left: Int? = nil, right: Int? = nil, caseLevel: Int? = nil,
                cycles: Int? = nil, designMah: Int? = nil, fullMah: Int? = nil, healthPct: Double? = nil, condition: String? = nil) {
        self.t = t; self.k = k; self.level = level; self.charging = charging; self.external = external; self.tempC = tempC
        self.currentMa = currentMa; self.voltageMv = voltageMv
        self.addr = addr; self.name = name; self.kind = kind; self.left = left; self.right = right; self.caseLevel = caseLevel
        self.cycles = cycles; self.designMah = designMah; self.fullMah = fullMah; self.healthPct = healthPct; self.condition = condition
    }

    enum CodingKeys: String, CodingKey {
        case t, k, level, charging, external, tempC, currentMa, voltageMv, addr, name, kind, left, right
        case caseLevel = "case"
        case cycles, designMah, fullMah, healthPct, condition
    }

    public static func mac(_ b: MacBattery, at t: Int64) -> HistoryEntry {
        HistoryEntry(t: t, k: kindMac, level: b.level, charging: b.charging, external: b.external, tempC: b.tempC.map { ($0 * 10).rounded() / 10 },
                     currentMa: b.instantCurrentMa ?? b.currentMa, voltageMv: b.voltageMv)
    }

    public static func device(_ d: BtDevice, at t: Int64) -> HistoryEntry {
        HistoryEntry(t: t, k: kindDevice, level: d.level, addr: d.addr, name: String(d.name.prefix(HistoryLog.maxNameLength)), kind: d.kind.rawValue,
                     left: d.left, right: d.right, caseLevel: d.caseLevel)
    }

    public static func health(_ b: MacBattery, at t: Int64) -> HistoryEntry {
        HistoryEntry(t: t, k: kindHealth, cycles: b.cycles, designMah: b.designMah, fullMah: b.fullMah,
                     healthPct: b.healthPct.map { ($0 * 10).rounded() / 10 }, condition: b.condition)
    }
}

/// The Mac's own history: 30 days of readings in Application Support (`history.jsonl`, one JSON record per line), kept whether or
/// not a phone is in reach. Append-only between compactions; times strictly increase across all kinds, so a phone's "everything
/// after t" cursor is exact. A Mac reading is stored when level, charging or power source changed, or every 15 minutes; a device
/// when one of its levels changed, or every 15 minutes while it stays connected; health once per local day (or when cycles or
/// full capacity change). Capped at `maxEntries`, oldest dropped first.
public final class HistoryLog: @unchecked Sendable {
    public static let window: Int64 = 30 * 24 * 60 * 60 * 1000
    public static let repeatMs: Int64 = 15 * 60 * 1000
    public static let maxEntries = 60_000
    public static let maxNameLength = 64
    public static let maxPageBytes = 512
    static let pageHeaderLength = 22

    private let url: URL?
    private let lock = NSLock()
    private var entries: [HistoryEntry] = []
    private let calendar: Calendar

    public init(directory: URL? = AppState.defaultDirectory(), fileName: String = "history.jsonl", calendar: Calendar = .current,
                nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) {
        self.calendar = calendar
        guard let directory else { url = nil; return }
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let file = directory.appendingPathComponent(fileName)
        url = file
        if let text = try? String(contentsOf: file, encoding: .utf8) {
            let dec = JSONDecoder()
            entries = text.split(separator: "\n").compactMap { try? dec.decode(HistoryEntry.self, from: Data($0.utf8)) }
            entries.sort { $0.t < $1.t }
        }
        if fileName == "history.jsonl" { importLegacyRing(directory: directory) }
        lock.withLock { compact(nowMs: nowMs) }
    }

    /// The 24 h ring of 0.1.6 (`history.json`): its samples become "mac" entries once, then the file goes.
    private func importLegacyRing(directory: URL) {
        struct Old: Decodable { var t: Int64; var level: Int; var charging: Bool; var external: Bool; var tempC: Double? }
        let old = directory.appendingPathComponent("history.json")
        guard let data = try? Data(contentsOf: old) else { return }
        if let rows = try? JSONDecoder().decode([Old].self, from: data) {
            let first = entries.first?.t ?? .max
            let imported = rows.filter { $0.t < first }.map { HistoryEntry(t: $0.t, k: HistoryEntry.kindMac, level: $0.level, charging: $0.charging, external: $0.external, tempC: $0.tempC) }
            entries = imported + entries
            lock.withLock { rewrite() }
        }
        try? FileManager.default.removeItem(at: old)
    }

    public var count: Int { lock.withLock { entries.count } }
    public var all: [HistoryEntry] { lock.withLock { entries } }
    public var oldestMs: Int64? { lock.withLock { entries.first?.t } }

    /// Entries newer than `ms` (what a phone that acknowledged `ms` still has to fetch).
    public func countAfter(_ ms: Int64) -> Int { lock.withLock { entries.count - firstIndex(after: ms) } }

    // MARK: Recording

    /// Stores the Mac's battery when it changed or `repeatMs` passed since the last Mac entry; returns whether it stored.
    @discardableResult
    public func recordMac(_ b: MacBattery, atMs now: Int64) -> Bool {
        recordBattery(kind: HistoryEntry.kindMac, level: b.level, charging: b.charging, external: b.external, tempC: b.tempC,
                      currentMa: b.instantCurrentMa ?? b.currentMa, voltageMv: b.voltageMv, atMs: now)
    }

    /// The same rule for any battery of `kind` ("mac", or "phone" in the phone's log).
    @discardableResult
    public func recordBattery(kind: String, level: Int, charging: Bool, external: Bool?, tempC: Double?,
                              currentMa: Int? = nil, voltageMv: Int? = nil, atMs now: Int64) -> Bool {
        lock.withLock {
            if let last = entries.last(where: { $0.k == kind }),
               last.level == level, last.charging == charging, last.external == external, now - last.t < Self.repeatMs { return false }
            append(HistoryEntry(t: now, k: kind, level: level, charging: charging, external: external, tempC: tempC.map { ($0 * 10).rounded() / 10 },
                                currentMa: currentMa, voltageMv: voltageMv))
            return true
        }
    }

    /// Stores each device with a level when one of its levels changed or `repeatMs` passed since its last entry.
    @discardableResult
    public func recordDevices(_ devices: [BtDevice], atMs now: Int64) -> Int {
        lock.withLock {
            var stored = 0
            for d in devices where d.level != nil || d.hasParts {
                let key = Self.deviceKey(addr: d.addr, name: d.name, kind: d.kind.rawValue)
                if let last = entries.last(where: { $0.k == HistoryEntry.kindDevice && Self.deviceKey(addr: $0.addr, name: $0.name, kind: $0.kind) == key }),
                   last.level == d.level, last.left == d.left, last.right == d.right, last.caseLevel == d.caseLevel, now - last.t < Self.repeatMs { continue }
                append(.device(d, at: now))
                stored += 1
            }
            return stored
        }
    }

    /// Stores the battery's health once per local day, or sooner when cycles or full capacity changed.
    @discardableResult
    public func recordHealth(_ b: MacBattery, atMs now: Int64) -> Bool {
        guard b.cycles != nil || b.healthPct != nil else { return false }
        return lock.withLock {
            if let last = entries.last(where: { $0.k == HistoryEntry.kindHealth }),
               calendar.isDate(Self.date(last.t), inSameDayAs: Self.date(now)), last.cycles == b.cycles, last.fullMah == b.fullMah { return false }
            append(.health(b, at: now))
            return true
        }
    }

    static func deviceKey(addr: String?, name: String?, kind: String?) -> String {
        normalizeAddress(addr) ?? "\(name ?? "")|\(kind ?? "")".lowercased()
    }

    private static func date(_ ms: Int64) -> Date { Date(timeIntervalSince1970: Double(ms) / 1000) }

    /// Appends with a time strictly after the last entry's, then writes the line; compacts when over the cap.
    private func append(_ e: HistoryEntry) {
        var e = e
        if let last = entries.last, e.t <= last.t { e.t = last.t + 1 }
        entries.append(e)
        if entries.count > Self.maxEntries + Self.maxEntries / 10 { compact(nowMs: e.t); return }
        guard let url, let line = try? Self.encoder.encode(e) else { return }
        let data = line + Data([0x0a])
        if let h = try? FileHandle(forWritingTo: url) {
            defer { try? h.close() }
            _ = try? h.seekToEnd()
            try? h.write(contentsOf: data)
        } else {
            try? data.write(to: url, options: .atomic)
        }
    }

    /// Drops entries older than the window and beyond the cap, and rewrites the file when anything went.
    private func compact(nowMs: Int64) {
        let before = entries.count
        let cutoff = nowMs - Self.window
        if let first = entries.firstIndex(where: { $0.t >= cutoff }) { if first > 0 { entries.removeFirst(first) } } else { entries.removeAll() }
        if entries.count > Self.maxEntries { entries.removeFirst(entries.count - Self.maxEntries) }
        if entries.count != before { rewrite() }
    }

    private func rewrite() {
        guard let url else { return }
        var data = Data()
        for e in entries { if let line = try? Self.encoder.encode(e) { data.append(line); data.append(0x0a) } }
        try? data.write(to: url, options: .atomic)
    }

    /// Drops old entries now (the app calls this hourly so a quiet log still forgets the 31st day).
    public func prune(nowMs: Int64) { lock.withLock { compact(nowMs: nowMs) } }

    static let encoder: JSONEncoder = {
        let enc = JSONEncoder()
        enc.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return enc
    }()

    // MARK: Pages (section 4b)

    private func firstIndex(after ms: Int64) -> Int {
        var lo = 0, hi = entries.count
        while lo < hi { let mid = (lo + hi) / 2; if entries[mid].t <= ms { lo = mid + 1 } else { hi = mid } }
        return lo
    }

    /// Entries strictly newer than `after`, oldest first, at most `max` (capped at 500).
    public func entries(after: Int64, max: Int) -> [HistoryEntry] {
        let limit = Swift.min(Swift.max(max, 0), MacProtocol.maxHistoryRecords)
        return lock.withLock {
            let from = firstIndex(after: after)
            return Array(entries[from..<Swift.min(entries.count, from + limit)])
        }
    }

    /// The HISTORY read value for a request: as many of the next entries as fit in `maxBytes` (at least one), signed with `key`.
    public func page(after: Int64, max: Int, key: Data, maxBytes: Int = HistoryLog.maxPageBytes) throws -> Data {
        let candidates = entries(after: after, max: max)
        let newest = lock.withLock { entries.last?.t ?? after }
        func build(_ n: Int) throws -> Data {
            let slice = Array(candidates.prefix(n))
            let body = try Gzip.compress(try Self.encoder.encode(slice))
            let through = slice.last?.t ?? after
            return MacProtocol.historyPage(key: key, after: after, through: through, more: newest > through, count: slice.count, body: body)
        }
        if candidates.isEmpty { return try build(0) }
        // Largest prefix that fits: compressed size grows with the count, so a binary search finds it.
        var lo = 1, hi = candidates.count, best = try build(1)
        while lo <= hi {
            let mid = (lo + hi) / 2
            let p = try build(mid)
            if p.count <= maxBytes { best = p; lo = mid + 1 } else { hi = mid - 1 }
        }
        return best
    }
}
