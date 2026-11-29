import Foundation

/// Holds the latest readings and builds signed snapshot frames (section 4).
public final class SnapshotService: @unchecked Sendable {
    private let lock = NSLock()
    private var identity: MacIdentity
    private var battery: MacBattery?
    private var devices: [BtDevice] = []
    private let state: AppState
    private let now: () -> Date

    public init(identity: MacIdentity, state: AppState, now: @escaping () -> Date = Date.init) {
        self.identity = identity; self.state = state; self.now = now
    }

    public func update(battery: MacBattery?) { lock.withLock { self.battery = battery } }
    public func update(devices: [BtDevice]) { lock.withLock { self.devices = devices } }

    public func document() -> SnapshotDocument {
        lock.withLock { SnapshotDocument(identity: identity, battery: battery, devices: devices) }
    }

    /// Android reads at most 512 bytes of a characteristic value, so a frame never exceeds this.
    public static let maxFrameBytes = 512
    private static let frameOverhead = 21 + 32 // header + HMAC

    /// The document and its gzip body, shrunk until the frame fits [maxFrameBytes]: first the model name goes, then the
    /// devices with the oldest readings, one at a time. The Mac's own battery always stays.
    public static func fitted(_ doc: SnapshotDocument, maxFrame: Int = maxFrameBytes) throws -> (doc: SnapshotDocument, body: Data) {
        var d = doc
        var body = try Gzip.compress(try d.jsonData())
        if body.count + frameOverhead > maxFrame {
            d.mac.model = nil
            body = try Gzip.compress(try d.jsonData())
        }
        if body.count + frameOverhead > maxFrame {
            d.devices.sort { $0.readingAtMs > $1.readingAtMs }
            while body.count + frameOverhead > maxFrame, !d.devices.isEmpty {
                d.devices.removeLast()
                body = try Gzip.compress(try d.jsonData())
            }
        }
        return (d, body)
    }

    /// A frame signed with `key`, with a fresh sequence number, and that number.
    public func makeFrame(key: Data) throws -> (frame: Data, seq: UInt64) {
        let body = try Self.fitted(document()).body
        let nowMs = Int64(now().timeIntervalSince1970 * 1000)
        let seq = state.nextSeq(nowMs: nowMs)
        return (MacProtocol.frame(key: key, seq: seq, sentAtMs: UInt64(nowMs), body: body), seq)
    }
}

public enum MacInfo {
    public static func hardwareModel() -> String {
        var size = 0
        sysctlbyname("hw.model", nil, &size, nil, 0)
        guard size > 0 else { return "" }
        var buf = [CChar](repeating: 0, count: size)
        sysctlbyname("hw.model", &buf, &size, nil, 0)
        return String(cString: buf)
    }

    public static func computerName() -> String {
        Host.current().localizedName ?? ProcessInfo.processInfo.hostName
    }

    public static func identity(state: AppState) -> MacIdentity {
        MacIdentity(id: state.macId, name: computerName(), model: hardwareModel())
    }
}
