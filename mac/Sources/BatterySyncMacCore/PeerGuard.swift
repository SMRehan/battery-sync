import Foundation
import Network

// Listener exposure and scheduling rules of docs/design/mac-to-mac-link.md section 2. Pure (no sockets), so tests cover them.

/// Which source addresses the TCP listener answers.
public enum PeerAddressFilter {
    /// RFC 1918, link-local, CGNAT 100.64.0.0/10 (Tailscale), IPv6 unique-local fc00::/7 (Tailscale's fd7a:115c:a1e0::/48 is inside it)
    /// and fe80::/10, including IPv4-mapped IPv6. Loopback only when `allowLoopback` (the integration test).
    public static func allows(_ host: String, allowLoopback: Bool = false) -> Bool {
        guard let b = bytes(host) else { return false }
        return allows(bytes: b, allowLoopback: allowLoopback)
    }

    /// 4 bytes (IPv4) or 16 (IPv6).
    public static func allows(bytes b: [UInt8], allowLoopback: Bool = false) -> Bool {
        if b.count == 4 {
            if b[0] == 127 { return allowLoopback }
            return b[0] == 10 || (b[0] == 172 && (16...31).contains(b[1])) || (b[0] == 192 && b[1] == 168)
                || (b[0] == 169 && b[1] == 254) || (b[0] == 100 && b[1] & 0xC0 == 0x40)
        }
        guard b.count == 16 else { return false }
        if b[0..<10].allSatisfy({ $0 == 0 }), b[10] == 0xff, b[11] == 0xff { return allows(bytes: Array(b[12..<16]), allowLoopback: allowLoopback) }
        if b[0..<15].allSatisfy({ $0 == 0 }), b[15] == 1 { return allowLoopback }
        return b[0] & 0xFE == 0xFC || (b[0] == 0xFE && b[1] & 0xC0 == 0x80)
    }

    /// True for Tailscale's address space (100.64.0.0/10, fd7a:115c:a1e0::/48), which labels the transport "Tailscale".
    public static func isTailscale(_ host: String) -> Bool {
        guard let b = bytes(host) else { return false }
        if b.count == 4 { return b[0] == 100 && b[1] & 0xC0 == 0x40 }
        if b.count == 16, b[0..<10].allSatisfy({ $0 == 0 }), b[10] == 0xff, b[11] == 0xff { return b[12] == 100 && b[13] & 0xC0 == 0x40 }
        return b.count == 16 && b[0] == 0xfd && b[1] == 0x7a && b[2] == 0x11 && b[3] == 0x5c && b[4] == 0xa1 && b[5] == 0xe0
    }

    static func bytes(_ host: String) -> [UInt8]? {
        let h = host.split(separator: "%").first.map(String.init) ?? host  // drop an interface zone
        if let v4 = IPv4Address(h) { return [UInt8](v4.rawValue) }
        if let v6 = IPv6Address(h) { return [UInt8](v6.rawValue) }
        return nil
    }
}

/// Three failed proofs from one address inside 10 minutes block it for 10 minutes. A NOT_PAIRED reply never counts.
public final class PeerFailureBlocker: @unchecked Sendable {
    public static let maxFailures = 3
    public static let window: TimeInterval = 600
    public static let blockFor: TimeInterval = 600
    private let now: () -> Date
    private let lock = NSLock()
    private var failures: [String: [Date]] = [:]
    private var blockedUntil: [String: Date] = [:]

    public init(now: @escaping () -> Date = Date.init) { self.now = now }

    public func recordFailure(_ address: String) {
        lock.withLock {
            let t = now()
            var list = (failures[address] ?? []).filter { t.timeIntervalSince($0) < Self.window }
            list.append(t)
            failures[address] = list
            if list.count >= Self.maxFailures { blockedUntil[address] = t.addingTimeInterval(Self.blockFor); failures[address] = nil }
        }
    }

    public func recordSuccess(_ address: String) { lock.withLock { failures[address] = nil } }

    public func isBlocked(_ address: String) -> Bool {
        lock.withLock {
            guard let until = blockedUntil[address] else { return false }
            if now() >= until { blockedUntil[address] = nil; return false }
            return true
        }
    }
}

/// At most 4 connections that have not finished the handshake; each is closed after 10 s.
public final class PeerConnectionGate: @unchecked Sendable {
    public static let maxPending = 4
    public static let handshakeTimeout: TimeInterval = 10
    private var pending = 0
    private let lock = NSLock()
    public init() {}

    /// False when the cap is reached (close the new connection at once).
    public func tryEnter() -> Bool { lock.withLock { guard pending < Self.maxPending else { return false }; pending += 1; return true } }
    public func leave() { lock.withLock { pending = max(0, pending - 1) } }
    public var count: Int { lock.withLock { pending } }
}

public enum PeerTransport: String, CaseIterable, Codable, Sendable {
    case wifi = "Wi-Fi", tailscale = "Tailscale", bluetooth = "Bluetooth"

    /// Local network 3 s, Tailscale 5 s, Bluetooth 10 s (scan and connect).
    public var timeout: TimeInterval {
        switch self { case .wifi: return 3; case .tailscale: return 5; case .bluetooth: return 10 }
    }
}

/// Local network first, Tailscale next, Bluetooth last; after a success that transport goes first until a wake or network change
/// restarts the order.
public final class PeerTransportPlanner: @unchecked Sendable {
    public static let defaultOrder: [PeerTransport] = [.wifi, .tailscale, .bluetooth]
    private var lastGood: [String: PeerTransport] = [:]
    private let lock = NSLock()
    public init() {}

    public func order(for macId: String) -> [PeerTransport] {
        lock.withLock {
            guard let good = lastGood[macId] else { return Self.defaultOrder }
            return [good] + Self.defaultOrder.filter { $0 != good }
        }
    }

    public func succeeded(_ t: PeerTransport, for macId: String) { lock.withLock { lastGood[macId] = t } }

    /// After wake or a network change the order restarts at the local network.
    public func reset() { lock.withLock { lastGood.removeAll() } }
}

public enum PeerRoles {
    /// Only the Mac with the lower macId starts connections (the ids are lowercase UUID strings, which order like their bytes).
    public static func initiates(ownId: String, peerId: String) -> Bool { ownId.lowercased() < peerId.lowercased() }
}

/// Cadence of section 2: every 5 minutes, within 60 s of a change (at most once a minute), after wake or a network change after a
/// random 0-10 s delay.
public enum PeerCadence {
    public static let interval: TimeInterval = 300
    public static let changeDelay: TimeInterval = 60
    public static let jitterMax: TimeInterval = 10
}
