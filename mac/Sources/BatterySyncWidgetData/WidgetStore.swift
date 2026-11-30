import Foundation

/// Where the snapshot lives. The App Group container is the shared place; the app's Application Support folder is the fallback
/// (the widget extension may read it through a read-only sandbox exception), so a build without the App Group still works.
public enum WidgetStore {
    public static let appGroup = "group.com.rehansyed.batterysync"
    public static let fileName = "widget-snapshot.json"
    /// The widget kind strings (WidgetCenter reloads by kind).
    public static let devicesKind = "com.rehansyed.batterysync.mac.devices"
    public static let controlKind = "com.rehansyed.batterysync.mac.urgent"

    /// The App Group container, when this process is entitled to it.
    public static func groupDirectory() -> URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup)
    }

    /// The Mac app's Application Support folder, as a real home path (a sandboxed extension's ~ points into its container).
    public static func appSupportDirectory() -> URL {
        let home: String
        if let pw = getpwuid(getuid()), let dir = pw.pointee.pw_dir { home = String(cString: dir) } else { home = NSHomeDirectory() }
        return URL(fileURLWithPath: home).appendingPathComponent("Library/Application Support/battery-sync for Mac", isDirectory: true)
    }

    /// Every place the app writes to (group first).
    public static func writeTargets() -> [URL] {
        var out: [URL] = []
        if let g = groupDirectory() { out.append(g.appendingPathComponent(fileName)) }
        out.append(appSupportDirectory().appendingPathComponent(fileName))
        return out
    }

    /// Writes atomically to every target; returns the ones that worked.
    @discardableResult
    public static func write(_ snapshot: WidgetSnapshot) -> [URL] {
        guard let data = try? snapshot.jsonData() else { return [] }
        return writeTargets().filter { url in
            try? FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            return (try? data.write(to: url, options: .atomic)) != nil
        }
    }

    /// The newest readable snapshot of all places, and where it came from.
    public static func read() -> (snapshot: WidgetSnapshot, url: URL)? {
        writeTargets()
            .compactMap { url -> (WidgetSnapshot, URL)? in
                guard let data = try? Data(contentsOf: url), let s = WidgetSnapshot.decode(data) else { return nil }
                return (s, url)
            }
            .max { $0.0.writtenAtMs < $1.0.writtenAtMs }
            .map { (snapshot: $0.0, url: $0.1) }
    }
}

/// Level trends per device from the readings the app sees, for "draining fast" and the ≈ %/h rate.
/// Keeps readings of the last `windowMs`; needs `minSpanMs` of them and a level change before it says anything.
public final class WidgetRateTracker: @unchecked Sendable {
    public static let windowMs: Int64 = 60 * 60_000
    public static let minSpanMs: Int64 = 10 * 60_000

    private var readings: [String: [(ms: Int64, level: Int, charging: Bool)]] = [:]
    private var fullSince: [String: Int64] = [:]
    private let lock = NSLock()
    public init() {}

    /// Records a reading (a repeat of the same reading time is ignored) and returns the trend in %/h.
    public func record(id: String, level: Int, charging: Bool, atMs: Int64) -> Double? {
        lock.withLock {
            var r = readings[id] ?? []
            if r.last?.ms != atMs { r.append((atMs, level, charging)) }
            r.removeAll { atMs - $0.ms > Self.windowMs }
            // A plug or unplug starts a new trend.
            if let i = r.lastIndex(where: { $0.charging != charging }) { r.removeFirst(i + 1) }
            readings[id] = r
            guard let first = r.first, let last = r.last, last.ms - first.ms >= Self.minSpanMs, last.level != first.level else { return nil }
            return Double(last.level - first.level) * 3_600_000 / Double(last.ms - first.ms)
        }
    }

    /// When `full` was first seen for `id` (nil once it is no longer full).
    public func fullSince(id: String, full: Bool, nowMs: Int64) -> Int64? {
        lock.withLock {
            guard full else { fullSince[id] = nil; return nil }
            if let s = fullSince[id] { return s }
            fullSince[id] = nowMs
            return nowMs
        }
    }
}
