import Foundation

/// When the phone link's peripheral manager is thrown away for a fresh one.
///
/// After a sleep CoreBluetooth can keep advertising on an old manager that no central ever reaches again (seen on the M1: dark
/// wakes every minute, then a full wake with advertising and no request until the app was restarted). A new manager fixes it.
public enum AdvertisingWatchdog {
    /// Advertising this long with a paired phone and no authenticated request means the link is probably dead.
    public static let limit: TimeInterval = 30 * 60

    /// - Parameters:
    ///   - since: when advertising last started on the current manager.
    ///   - lastAuth: the last time a phone passed AUTH.
    ///   - lastRebuild: when the manager was last rebuilt (so a quiet phone costs one rebuild per `limit`, not one per check).
    public static func shouldRebuild(now: Date, advertising: Bool, paired: Bool, since: Date?, lastAuth: Date?, lastRebuild: Date?) -> Bool {
        guard advertising, paired, let since else { return false }
        let baseline = [since, lastAuth, lastRebuild].compactMap { $0 }.max() ?? since
        return now.timeIntervalSince(baseline) > limit
    }
}

/// The stretches this Mac was asleep, to tell the user why the phone could not reach it.
public struct SleepLog: Equatable, Sendable {
    public struct Interval: Equatable, Sendable { public var fromMs: Int64; public var toMs: Int64 }

    /// Asleep this long after the last sync before the window blames sleep.
    public static let minOverlapMs: Int64 = 5 * 60_000
    static let keepMs: Int64 = 7 * 24 * 3_600_000

    public private(set) var intervals: [Interval] = []
    public private(set) var asleepSinceMs: Int64?

    public init() {}

    public mutating func willSleep(atMs ms: Int64) { if asleepSinceMs == nil { asleepSinceMs = ms } }

    public mutating func didWake(atMs ms: Int64) {
        if let from = asleepSinceMs, ms > from { intervals.append(Interval(fromMs: from, toMs: ms)) }
        asleepSinceMs = nil
        intervals.removeAll { $0.toMs < ms - Self.keepMs }
        if intervals.count > 500 { intervals.removeFirst(intervals.count - 500) }
    }

    /// Total time asleep between `sinceMs` and `nowMs`, a sleep still going on included.
    public func asleepMs(since sinceMs: Int64, nowMs: Int64) -> Int64 {
        var all = intervals
        if let open = asleepSinceMs { all.append(Interval(fromMs: open, toMs: nowMs)) }
        return all.reduce(0) { $0 + max(0, $1.toMs - max($1.fromMs, sinceMs)) }
    }

    /// The line for the phone section when the gap since the last sync overlaps sleep; nil otherwise.
    public func note(lastSyncMs: Int64?, phoneConnected: Bool, paired: Bool, nowMs: Int64) -> String? {
        guard paired, !phoneConnected, let last = lastSyncMs, asleepMs(since: last, nowMs: nowMs) >= Self.minOverlapMs else { return nil }
        return "Mac was asleep — phone couldn't reach it"
    }
}
