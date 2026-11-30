import Foundation
import Network

// TCP through Network.framework: a framed connection, the handshake runner, the listener and the Bonjour browser
// (docs/design/mac-to-mac-link.md sections 2 and 4). The protocol itself is in PeerProtocol.swift; this file only moves messages.

/// One TCP connection delivering whole protocol messages. Everything runs on the queue it was given.
final class PeerTCPConnection: @unchecked Sendable {
    let connection: NWConnection
    private let queue: DispatchQueue
    private var reader = PeerWire.Reader()
    private var closed = false
    var onReady: (() -> Void)?
    var onMessage: ((PeerMessage) -> Void)?
    /// Called once when the connection ends (reason nil for an orderly close).
    var onClose: ((String?) -> Void)?

    init(_ connection: NWConnection, queue: DispatchQueue) { self.connection = connection; self.queue = queue }

    /// The remote address without any interface zone, "" when unknown.
    var remoteHost: String {
        guard case .hostPort(let host, _)? = connection.currentPath?.remoteEndpoint ?? Optional(connection.endpoint) else { return "" }
        switch host {
        case .ipv4(let a): return "\(a)".split(separator: "%").first.map(String.init) ?? ""
        case .ipv6(let a): return "\(a)".split(separator: "%").first.map(String.init) ?? ""
        case .name(let n, _): return n
        @unknown default: return ""
        }
    }

    func start() {
        connection.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            switch state {
            case .ready: self.onReady?(); self.receiveLoop()
            case .failed(let e): self.close(e.localizedDescription)
            case .waiting(let e): self.close("waiting: \(e.localizedDescription)")  // no route now: not worth holding a short attempt open
            case .cancelled: self.close(nil)
            default: break
            }
        }
        connection.start(queue: queue)
    }

    func send(_ m: PeerMessage, completion: (() -> Void)? = nil) {
        connection.send(content: PeerWire.encode(m), completion: .contentProcessed { _ in completion?() })
    }

    func cancel() { connection.cancel(); close(nil) }

    private func close(_ reason: String?) {
        guard !closed else { return }
        closed = true
        onClose?(reason)
    }

    private func receiveLoop() {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 16 * 1024) { [weak self] data, _, isComplete, error in
            guard let self, !self.closed else { return }
            if let data, !data.isEmpty {
                self.reader.append(data)
                do {
                    while let m = try self.reader.next() { self.onMessage?(m); if self.closed { return } }
                } catch {
                    self.connection.cancel(); self.close("bad framing"); return
                }
            }
            if let error { self.connection.cancel(); self.close(error.localizedDescription); return }
            if isComplete { self.connection.cancel(); self.close(nil); return }
            self.receiveLoop()
        }
    }
}

/// What one handshake run came to.
struct PeerExchangeOutcome: Equatable, Sendable {
    var peerId: String?
    var authenticated = false
    var gotData = false
    var notPaired = false
    var authFailure = false
    var reason: String?
}

/// Drives a `PeerHandshake` over a connection until it finishes or `timeout` passes, then closes it after its last message is out.
final class PeerHandshakeRunner: @unchecked Sendable {
    private let conn: PeerTCPConnection
    private let handshake: PeerHandshake
    private let queue: DispatchQueue
    private let onData: (Data, String) -> Void
    private let onFinish: (PeerExchangeOutcome) -> Void
    private var outcome = PeerExchangeOutcome()
    private var pendingSends = 0
    private var finished = false
    private var completed = false
    private var timer: DispatchSourceTimer?

    init(conn: PeerTCPConnection, handshake: PeerHandshake, queue: DispatchQueue, timeout: TimeInterval,
         onData: @escaping (Data, String) -> Void, onFinish: @escaping (PeerExchangeOutcome) -> Void) {
        self.conn = conn; self.handshake = handshake; self.queue = queue; self.onData = onData; self.onFinish = onFinish
        let t = DispatchSource.makeTimerSource(queue: queue)
        t.schedule(deadline: .now() + timeout)
        // The runner keeps itself alive through these closures until `complete()` clears them (a responder's runner has no other owner).
        t.setEventHandler { [self] in handle(handshake.abort("timed out")) }
        t.resume()
        timer = t
        conn.onMessage = { [self] m in handle(handshake.receive(m)) }
        conn.onClose = { [self] reason in
            guard !completed else { return }
            handle(handshake.abort(reason ?? "closed"))
            complete()
        }
    }

    /// The initiator's first message, or nothing for a responder (its first message is fed with `feed`).
    func begin() { handle(handshake.start()) }
    func feed(_ m: PeerMessage) { handle(handshake.receive(m)) }

    private func handle(_ events: [PeerHandshake.Event]) {
        for e in events {
            switch e {
            case .send(let m):
                pendingSends += 1
                conn.send(m) { [weak self] in self?.queue.async { self?.pendingSends -= 1; self?.completeIfFlushed() } }
            case .authenticated(let id): outcome.peerId = id; outcome.authenticated = true
            case .data(let d): outcome.gotData = true; onData(d, outcome.peerId ?? "")
            case .notPaired: outcome.notPaired = true
            case .finished(let reason, let authFailure): outcome.reason = reason; outcome.authFailure = authFailure; finished = true
            }
        }
        completeIfFlushed()
    }

    private func completeIfFlushed() { if finished, pendingSends == 0 { complete() } }

    private func complete() {
        guard !completed else { return }
        completed = true
        timer?.cancel(); timer = nil
        conn.onMessage = nil
        conn.onClose = nil
        conn.onReady = nil
        conn.cancel()
        onFinish(outcome)
    }
}

/// The TCP listener: port 47630 or any port when taken, with an optional Bonjour advertisement (random instance name, no identity).
final class PeerTCPListener: @unchecked Sendable {
    static let preferredPort: UInt16 = 47630
    static let serviceType = "_bsmac._tcp"

    private let queue: DispatchQueue
    private var listener: NWListener?
    private(set) var port: UInt16 = 0
    private(set) var instanceName: String?
    var onConnection: ((PeerTCPConnection) -> Void)?
    var onState: ((String) -> Void)?

    init(queue: DispatchQueue) { self.queue = queue }

    /// Random each time the listener starts, so nothing tracks a Mac across networks.
    static func randomInstanceName() -> String { "bs-" + (0..<6).map { _ in String(format: "%02x", UInt8.random(in: 0...255)) }.joined() }

    func start(preferredPort: UInt16 = PeerTCPListener.preferredPort, bonjour: Bool, pairing: Bool) throws {
        let l: NWListener
        if let p = NWEndpoint.Port(rawValue: preferredPort), let first = try? NWListener(using: .tcp, on: p) { l = first } else { l = try NWListener(using: .tcp) }
        if bonjour {
            let name = Self.randomInstanceName()
            instanceName = name
            l.service = NWListener.Service(name: name, type: Self.serviceType, txtRecord: Self.txt(pairing: pairing))
        }
        l.newConnectionHandler = { [weak self] c in
            guard let self else { return }
            let conn = PeerTCPConnection(c, queue: self.queue)
            self.onConnection?(conn)
        }
        l.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            switch state {
            case .ready: self.port = l.port?.rawValue ?? 0; self.onState?("ready")
            case .failed(let e): self.onState?("failed: \(e.localizedDescription)")
            case .waiting(let e): self.onState?("waiting: \(e.localizedDescription)")
            default: break
            }
        }
        listener = l
        l.start(queue: queue)
    }

    /// The only thing the advertisement says besides its name: that "Add another Mac" is open (so a Mac pairing can list it).
    static func txt(pairing: Bool) -> Data? {
        pairing ? NetService.data(fromTXTRecord: ["p": Data("1".utf8)]) : nil
    }

    func setPairing(_ on: Bool) {
        guard let l = listener, let name = instanceName else { return }
        l.service = NWListener.Service(name: name, type: Self.serviceType, txtRecord: Self.txt(pairing: on))
    }

    func stop() { listener?.cancel(); listener = nil; port = 0 }
}

/// A Mac found on the local network.
struct PeerBonjourCandidate: Equatable, Sendable {
    var name: String
    var endpoint: NWEndpoint
    /// "Add another Mac" is open on it.
    var pairing: Bool
}

final class PeerBonjourBrowser: @unchecked Sendable {
    private let queue: DispatchQueue
    private var browser: NWBrowser?
    var onResults: (([PeerBonjourCandidate]) -> Void)?
    /// The Local Network permission was refused (or the browse failed).
    var onFailure: ((String) -> Void)?

    init(queue: DispatchQueue) { self.queue = queue }

    func start() {
        guard browser == nil else { return }
        let b = NWBrowser(for: .bonjourWithTXTRecord(type: PeerTCPListener.serviceType, domain: nil), using: .tcp)
        b.browseResultsChangedHandler = { [weak self] results, _ in
            let list = results.compactMap { r -> PeerBonjourCandidate? in
                guard case .service(let name, _, _, _) = r.endpoint else { return nil }
                var pairing = false
                if case .bonjour(let txt) = r.metadata { pairing = txt.dictionary["p"] == "1" }
                return PeerBonjourCandidate(name: name, endpoint: r.endpoint, pairing: pairing)
            }
            self?.onResults?(list)
        }
        b.stateUpdateHandler = { [weak self] state in
            switch state {
            case .failed(let e): self?.onFailure?(e.localizedDescription)
            case .waiting(let e): self?.onFailure?(e.localizedDescription)
            default: break
            }
        }
        browser = b
        b.start(queue: queue)
    }

    func stop() { browser?.cancel(); browser = nil }
}

/// A fresh outgoing TCP connection (not started).
func makePeerConnection(to endpoint: NWEndpoint, queue: DispatchQueue) -> PeerTCPConnection {
    PeerTCPConnection(NWConnection(to: endpoint, using: .tcp), queue: queue)
}

func peerEndpoint(host: String, port: UInt16) -> NWEndpoint? {
    guard let p = NWEndpoint.Port(rawValue: port), !host.isEmpty else { return nil }
    return .hostPort(host: NWEndpoint.Host(host), port: p)
}
