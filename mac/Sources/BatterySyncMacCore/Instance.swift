import Darwin
import Foundation

/// One running copy of the app: an exclusive `flock` on a file in Application Support, held for the life of the process.
/// A second copy (opened from Finder while the login agent runs, or the agent starting while a Finder copy runs) fails to take it,
/// tells the first one to show its window when it was opened by hand, and exits.
public final class InstanceLock: @unchecked Sendable {
    public static let showStatusNotification = Notification.Name("com.rehansyed.batterysync.mac.showStatus")
    private let fd: Int32

    private init(fd: Int32) { self.fd = fd }

    /// Takes the lock; nil when another process holds it (or the file cannot be opened).
    public static func acquire(directory: URL = AppState.defaultDirectory()) -> InstanceLock? {
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let fd = open(directory.appendingPathComponent("instance.lock").path, O_RDWR | O_CREAT, 0o600)
        guard fd >= 0 else { return nil }
        guard flock(fd, LOCK_EX | LOCK_NB) == 0 else { close(fd); return nil }
        return InstanceLock(fd: fd)
    }

    /// Whether another process holds the lock right now (for `--status`), without keeping it.
    public static func isHeld(directory: URL = AppState.defaultDirectory()) -> Bool {
        guard let l = acquire(directory: directory) else { return true }
        l.release()
        return false
    }

    public func release() { flock(fd, LOCK_UN); close(fd) }
}

/// A read-only look at the history file for `--status` (no import, no compaction).
public struct HistorySummary: Equatable, Sendable {
    public var count: Int
    public var oldestMs: Int64?
    public var newestMs: Int64?
    public var newerThanAck: Int

    public static func read(directory: URL, ackMs: Int64?) -> HistorySummary {
        struct T: Decodable { var t: Int64 }
        let text = (try? String(contentsOf: directory.appendingPathComponent("history.jsonl"), encoding: .utf8)) ?? ""
        let dec = JSONDecoder()
        let times = text.split(separator: "\n").compactMap { try? dec.decode(T.self, from: Data($0.utf8)).t }
        return HistorySummary(count: times.count, oldestMs: times.min(), newestMs: times.max(), newerThanAck: times.filter { $0 > (ackMs ?? 0) }.count)
    }
}
