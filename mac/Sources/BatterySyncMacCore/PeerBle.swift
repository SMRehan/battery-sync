import Foundation

// The Bluetooth fallback between paired Macs (docs/design/mac-to-mac-link.md section 5): the same handshake and sealed frames as
// TCP, carried by two characteristics of the Mac's peripheral service. PEER_HELLO (...0008, write + read) carries HELLO, PROOF and
// NOT_PAIRED; PEER_DATA (...0009, long write + long read) carries sealed frames. Both use peer-role keys only; the phone
// characteristics never accept a peer key and these never accept a phone key (they look in the peer key store alone).
// This file is the pure part (the responder's per-central state and the initiator's driver); CoreBluetooth is in PeerBleCentral.swift.

public extension MacProtocol {
    static let peerHelloUUIDString = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0008"
    static let peerDataUUIDString = "7A1C0000-BA77-4E01-8B5E-0A5C0D1A0009"
}

public enum PeerBleLimits {
    /// A value of a characteristic: the whole DATA message (len | type | sealed frame) stays within 512 bytes.
    public static let maxValue = 512
    public static let messageOverhead = 5
    /// The most a sealed frame may take over Bluetooth.
    public static let maxSealed = maxValue - messageOverhead
}

/// The peripheral side of the PEER characteristics: one responder handshake per connected central. Pure and synchronous; the
/// peripheral server calls it from its own queue.
public final class PeerBleResponder: @unchecked Sendable {
    private final class Link {
        let handshake: PeerHandshake
        var helloOut = Data()
        var dataOut = Data()
        var authenticated = false
        init(handshake: PeerHandshake) { self.handshake = handshake }
    }

    private let ownMacId: () -> String
    private let keys: PeerKeyStore
    private let frame: () -> Data?
    private let blocker: PeerFailureBlocker
    private var links: [UUID: Link] = [:]
    private let lock = NSLock()
    /// The peer's gzipped frame with the authenticated peer's id.
    public var onData: (@Sendable (Data, String) -> Void)?

    /// - Parameter frame: this Mac's gzipped frame, fitted to `PeerBleLimits.maxSealed`.
    public init(ownMacId: @escaping () -> String, keys: PeerKeyStore, blocker: PeerFailureBlocker = PeerFailureBlocker(), frame: @escaping () -> Data?) {
        self.ownMacId = ownMacId; self.keys = keys; self.blocker = blocker; self.frame = frame
    }

    /// A write to PEER_HELLO: one or more framed messages (HELLO starts a fresh handshake). False when refused.
    public func writeHello(central: UUID, value: Data) -> Bool {
        lock.withLock {
            let key = "ble:\(central.uuidString)"
            guard !blocker.isBlocked(key), let messages = PeerWire.decodeAll(value), !messages.isEmpty else { return false }
            for m in messages {
                if m.type == PeerWire.hello {
                    if links.count > 16 { links.removeAll() }  // there is no disconnect callback; a stale link only costs memory
                    links[central] = Link(handshake: PeerHandshake(role: .responder, ownMacId: ownMacId(), keys: keys, ownFrame: frame))
                }
                guard let link = links[central] else { return false }
                process(link.handshake.receive(m), link: link, key: key)
            }
            return true
        }
    }

    /// A read of PEER_HELLO: the queued replies, framed (empty when none). Reading takes them.
    public func readHello(central: UUID) -> Data {
        lock.withLock { guard let l = links[central] else { return Data() }; defer { l.helloOut = Data() }; return l.helloOut }
    }

    /// A write to PEER_DATA: one framed DATA message, only after the proofs passed.
    public func writeData(central: UUID, value: Data) -> Bool {
        lock.withLock {
            let key = "ble:\(central.uuidString)"
            guard let link = links[central], link.authenticated, !blocker.isBlocked(key), let m = PeerWire.decodeAll(value), m.count == 1, m[0].type == PeerWire.data else { return false }
            process(link.handshake.receive(m[0]), link: link, key: key)
            return true
        }
    }

    /// A read of PEER_DATA: this Mac's sealed frame for the last DATA written (empty before that).
    public func readData(central: UUID) -> Data {
        lock.withLock { guard let l = links[central] else { return Data() }; defer { l.dataOut = Data() }; return l.dataOut }
    }

    public func disconnect(central: UUID) { lock.withLock { links[central] = nil } }

    private func process(_ events: [PeerHandshake.Event], link: Link, key: String) {
        for e in events {
            switch e {
            case .send(let m):
                if m.type == PeerWire.data { link.dataOut.append(PeerWire.encode(m)) } else { link.helloOut.append(PeerWire.encode(m)) }
            case .authenticated: link.authenticated = true
            case .data(let d): if let id = link.handshake.peerMacId { onData?(d, id) }
            case .finished(_, let authFailure): if authFailure { blocker.recordFailure(key) } else { blocker.recordSuccess(key) }
            case .notPaired: break
            }
        }
    }
}

/// What the central needs from a connected peripheral: the two characteristics, one operation at a time.
public protocol PeerBleLink {
    func writeHello(_ value: Data) async throws
    func readHello() async throws -> Data
    func writeData(_ value: Data) async throws
    func readData() async throws -> Data
}

/// The initiator side over Bluetooth: HELLO, read the answer, PROOF, DATA, read the peer's DATA.
public enum PeerBleClient {
    public static func exchange(link: PeerBleLink, ownMacId: String, peerId: String, keys: PeerKeyStore, frame: @escaping () -> Data?,
                                onData: (Data, String) -> Bool) async -> PeerExchangeResult {
        let hs = PeerHandshake(role: .initiator, ownMacId: ownMacId, expectedPeer: peerId, keys: keys, ownFrame: frame)
        var received = false
        var sentData = false
        func run(_ events: [PeerHandshake.Event]) async throws -> PeerExchangeResult? {
            for e in events {
                switch e {
                case .send(let m):
                    if m.type == PeerWire.data { try await link.writeData(PeerWire.encode(m)); sentData = true }
                    else if m.type != PeerWire.bye { try await link.writeHello(PeerWire.encode(m)) }
                case .data(let d): if let id = hs.peerMacId, onData(d, id) { received = true }
                case .notPaired: return .notPaired
                case .finished(let reason, let authFailure):
                    if received { return .success }
                    return authFailure && reason != "wrong Mac answered" ? .authFailed : .unreachable
                case .authenticated: break
                }
            }
            return nil
        }
        do {
            if let r = try await run(hs.start()) { return r }
            // The peripheral's answer: HELLO + PROOF, or NOT_PAIRED.
            guard let reply = PeerWire.decodeAll(try await link.readHello()), !reply.isEmpty else { return .unreachable }
            for m in reply { if let r = try await run(hs.receive(m)) { return r } }
            guard sentData else { return .unreachable }
            guard let back = PeerWire.decodeAll(try await link.readData()), let m = back.first else { return .unreachable }
            if let r = try await run(hs.receive(m)) { return r }
            return received ? .success : .unreachable
        } catch {
            return .unreachable
        }
    }
}
