import Foundation

/// Small JSON state in Application Support: the Mac's stable id, the last sequence number issued, the last sync.
public final class AppState: @unchecked Sendable {
    struct Stored: Codable { var macId: String; var lastSeq: UInt64; var lastSyncMs: Int64? }

    private let url: URL
    private let lock = NSLock()
    private var stored: Stored

    public static func defaultDirectory() -> URL {
        let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
        return base.appendingPathComponent("battery-sync for Mac", isDirectory: true)
    }

    public init(directory: URL = AppState.defaultDirectory()) {
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        url = directory.appendingPathComponent("state.json")
        if let data = try? Data(contentsOf: url), let s = try? JSONDecoder().decode(Stored.self, from: data) {
            stored = s
        } else {
            stored = Stored(macId: UUID().uuidString.lowercased(), lastSeq: 0, lastSyncMs: nil)
            save()
        }
    }

    /// The stored Mac id without creating any state (for `--dump-snapshot`).
    public static func existingMacId(directory: URL) -> String? {
        guard let data = try? Data(contentsOf: directory.appendingPathComponent("state.json")) else { return nil }
        return (try? JSONDecoder().decode(Stored.self, from: data))?.macId
    }

    public var macId: String { lock.withLock { stored.macId } }
    public var lastSyncMs: Int64? { lock.withLock { stored.lastSyncMs } }

    public func recordSync(atMs ms: Int64) { lock.withLock { stored.lastSyncMs = ms; save() } }

    /// Next sequence number: starts at the wall clock in ms and only grows; persisted on every issue.
    public func nextSeq(nowMs: Int64) -> UInt64 {
        lock.withLock {
            let next = max(stored.lastSeq + 1, UInt64(max(0, nowMs)))
            stored.lastSeq = next
            save()
            return next
        }
    }

    private func save() {
        if let data = try? JSONEncoder().encode(stored) { try? data.write(to: url, options: .atomic) }
    }
}

/// One minute-by-minute sample of the Mac's battery for the HISTORY characteristic.
public struct HistoryRecord: Codable, Equatable, Sendable {
    public var t: Int64
    public var level: Int
    public var charging: Bool
    public var external: Bool
    public var tempC: Double?
    public var voltageMv: Int?
    public var currentMa: Int?

    public init(t: Int64, level: Int, charging: Bool, external: Bool, tempC: Double? = nil, voltageMv: Int? = nil, currentMa: Int? = nil) {
        self.t = t; self.level = level; self.charging = charging; self.external = external
        self.tempC = tempC; self.voltageMv = voltageMv; self.currentMa = currentMa
    }

    public init(sampleAtMs t: Int64, from b: MacBattery) {
        self.init(t: t, level: b.level, charging: b.charging, external: b.external, tempC: b.tempC, voltageMv: b.voltageMv, currentMa: b.currentMa)
    }
}

/// A 24 h ring of samples, persisted so it survives restarts.
public final class HistoryStore: @unchecked Sendable {
    public static let window: Int64 = 24 * 60 * 60 * 1000
    private let url: URL?
    private let lock = NSLock()
    private var records: [HistoryRecord] = []

    public init(directory: URL? = AppState.defaultDirectory()) {
        if let directory {
            try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            url = directory.appendingPathComponent("history.json")
            if let url, let data = try? Data(contentsOf: url), let r = try? JSONDecoder().decode([HistoryRecord].self, from: data) { records = r }
        } else {
            url = nil
        }
    }

    public var count: Int { lock.withLock { records.count } }
    public var all: [HistoryRecord] { lock.withLock { records } }

    public func append(_ r: HistoryRecord) {
        lock.withLock {
            if let last = records.last, r.t <= last.t { return }
            records.append(r)
            let cutoff = r.t - Self.window
            if let first = records.firstIndex(where: { $0.t >= cutoff }), first > 0 { records.removeFirst(first) }
            if let url, let data = try? JSONEncoder().encode(records) { try? data.write(to: url, options: .atomic) }
        }
    }

    /// Records strictly newer than `after`, oldest first, at most `max` (capped at 500).
    public func records(after: Int64, max: Int) -> [HistoryRecord] {
        let limit = Swift.min(Swift.max(max, 0), MacProtocol.maxHistoryRecords)
        return lock.withLock { Array(records.lazy.filter { $0.t > after }.prefix(limit)) }
    }

    /// The HISTORY read value: gzip of a UTF-8 JSON array of records (see docs deviation notes).
    public func chunk(after: Int64, max: Int) throws -> Data {
        let enc = JSONEncoder()
        enc.outputFormatting = [.sortedKeys]
        return try Gzip.compress(try enc.encode(records(after: after, max: max)))
    }

    /// HISTORY write value: `after(8 ms BE) | max(2 BE)`.
    public static func parseRequest(_ d: Data) -> (after: Int64, max: Int)? {
        guard d.count == 10 else { return nil }
        let after = d.bigEndianValue(at: 0, width: 8)
        guard after <= UInt64(Int64.max) else { return nil }
        return (Int64(after), Int(d.bigEndianValue(at: 8, width: 2)))
    }
}
