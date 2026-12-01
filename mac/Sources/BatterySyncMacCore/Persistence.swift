import Foundation

/// Small JSON state in Application Support: the Mac's stable id, the last sequence number issued, the last sync, how far the
/// phone has acknowledged the history, and whether the app already registered itself as a login item once.
public final class AppState: @unchecked Sendable {
    struct Stored: Codable {
        var macId: String; var lastSeq: UInt64; var lastSyncMs: Int64?
        var historyAckMs: Int64?; var loginItemSet: Bool?
        var lowAlerts: Bool?; var lowAlertLevel: Int?
        var keyWarningSnoozedUntilMs: Int64?
        var loginAgentBuild: String?
    }

    private let url: URL
    private let lock = NSLock()
    private var stored: Stored

    /// `--data-dir <path>`: a separate data folder for a second instance on the same Mac (the Mac-to-Mac loopback test). Set before use.
    public static var directoryOverride: URL?

    public static func defaultDirectory() -> URL {
        if let o = directoryOverride { return o }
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

    /// The newest history time the phone said it holds (HISTORY ack); never moves back.
    public var historyAckMs: Int64? { lock.withLock { stored.historyAckMs } }
    public func recordHistoryAck(_ ms: Int64) { lock.withLock { stored.historyAckMs = max(stored.historyAckMs ?? 0, ms); save() } }

    /// Forgetting the phone also forgets how far it had the history (a new pairing starts over).
    public func resetPhone() { lock.withLock { stored.historyAckMs = nil; stored.lastSyncMs = nil; save() } }

    /// True once the app registered itself as a login item at first launch; later the user's choice in System Settings stands.
    public var loginItemSet: Bool { lock.withLock { stored.loginItemSet ?? false } }
    public func markLoginItemSet() { lock.withLock { stored.loginItemSet = true; save() } }

    /// "Notify when a device is low" (off by default) and its level (20 % by default).
    public var lowAlerts: Bool { lock.withLock { stored.lowAlerts ?? false } }
    public var lowAlertLevel: Int { lock.withLock { stored.lowAlertLevel ?? 20 } }

    /// "Snooze for a day" on the pairing key warning (KeyWarningPolicy); nil when not snoozed.
    public var keyWarningSnoozedUntil: Date? {
        lock.withLock { stored.keyWarningSnoozedUntilMs.map { Date(timeIntervalSince1970: Double($0) / 1000) } }
    }
    public func setKeyWarningSnoozedUntil(_ d: Date?) {
        lock.withLock { stored.keyWarningSnoozedUntilMs = d.map { Int64($0.timeIntervalSince1970 * 1000) }; save() }
    }

    /// The code hash of the build that last registered the login agent (LoginAgentRepair); nil before this was kept or when off.
    public var loginAgentBuild: String? { lock.withLock { stored.loginAgentBuild } }
    public func setLoginAgentBuild(_ build: String?) { lock.withLock { stored.loginAgentBuild = build; save() } }

    /// The stored login agent build without creating any state (for `--status`).
    public static func existingLoginAgentBuild(directory: URL) -> String? {
        guard let data = try? Data(contentsOf: directory.appendingPathComponent("state.json")),
              let s = try? JSONDecoder().decode(Stored.self, from: data) else { return nil }
        return s.loginAgentBuild
    }

    /// The stored snooze without creating any state (for `--status`).
    public static func existingKeySnooze(directory: URL) -> Date? {
        guard let data = try? Data(contentsOf: directory.appendingPathComponent("state.json")),
              let s = try? JSONDecoder().decode(Stored.self, from: data), let ms = s.keyWarningSnoozedUntilMs else { return nil }
        return Date(timeIntervalSince1970: Double(ms) / 1000)
    }
    public func setLowAlerts(_ on: Bool, level: Int) { lock.withLock { stored.lowAlerts = on; stored.lowAlertLevel = level; save() } }

    /// The stored state without creating any (for `--status`).
    public static func existing(directory: URL) -> (macId: String, lastSyncMs: Int64?, historyAckMs: Int64?)? {
        guard let data = try? Data(contentsOf: directory.appendingPathComponent("state.json")),
              let s = try? JSONDecoder().decode(Stored.self, from: data) else { return nil }
        return (s.macId, s.lastSyncMs, s.historyAckMs)
    }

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
