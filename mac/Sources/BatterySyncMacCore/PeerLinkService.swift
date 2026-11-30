import Foundation
import Network

// The Mac-to-Mac link orchestrator (docs/design/mac-to-mac-link.md sections 2, 3, 8 and 10): listens on TCP, advertises on Bonjour,
// starts the exchanges when this Mac has the lower id, runs the "Add another Mac" pairing window and keeps the peers' last frames.
// Everything it keeps is display data; nothing it receives is ever recorded to history or sent to the phone.

public struct PeerLinkPairingStatus: Equatable, Sendable {
    public var peerName: String
    public var code: String
    /// False once this Mac's user allowed it and the other Mac has yet to confirm.
    public var awaitingUser: Bool
    public init(peerName: String, code: String, awaitingUser: Bool) { self.peerName = peerName; self.code = code; self.awaitingUser = awaitingUser }
}

public struct PeerLinkPeerStatus: Equatable, Sendable {
    public var macId: String
    public var name: String
    /// "Wi-Fi", "Tailscale" or "Bluetooth": how the last exchange went.
    public var transport: String?
    public var lastExchangeMs: Int64?
    /// "<name> doesn't know this Mac; pair again", when it said so.
    public var hint: String?
    /// The last attempt failed the proof: "Can't verify <name>".
    public var cantVerify: Bool
    public var tailscaleHost: String?
    /// This Mac starts the connections to it (the lower id), else it waits to be called.
    public var initiates: Bool
    public var syncing: Bool
    public init(macId: String, name: String, transport: String?, lastExchangeMs: Int64?, hint: String?, cantVerify: Bool, tailscaleHost: String?, initiates: Bool, syncing: Bool) {
        self.macId = macId; self.name = name; self.transport = transport; self.lastExchangeMs = lastExchangeMs; self.hint = hint
        self.cantVerify = cantVerify; self.tailscaleHost = tailscaleHost; self.initiates = initiates; self.syncing = syncing
    }
}

public struct PairingCandidate: Equatable, Sendable, Hashable {
    public var id: String
    public var name: String
}

public struct PeerLinkStatus: Equatable, Sendable {
    public var listening: Bool
    public var port: Int
    /// The Local Network permission was refused (only Tailscale and Bluetooth work then).
    public var localNetworkNote: String?
    public var pairingOpen: Bool
    public var pairingSecondsLeft: Int
    /// Macs on the network that also have "Add another Mac" open.
    public var candidates: [PairingCandidate]
    public var pairing: PeerLinkPairingStatus?
    /// The outcome of the last pairing ("Paired with Test Mac B", "Pairing stopped: already paired"), until the next one starts.
    public var lastPairingMessage: String?
    public var tailscaleName: String?
    public var peers: [PeerLinkPeerStatus]

    public init(listening: Bool, port: Int, localNetworkNote: String?, pairingOpen: Bool, pairingSecondsLeft: Int, candidates: [PairingCandidate],
                pairing: PeerLinkPairingStatus?, lastPairingMessage: String?, tailscaleName: String?, peers: [PeerLinkPeerStatus]) {
        self.listening = listening; self.port = port; self.localNetworkNote = localNetworkNote; self.pairingOpen = pairingOpen
        self.pairingSecondsLeft = pairingSecondsLeft; self.candidates = candidates; self.pairing = pairing
        self.lastPairingMessage = lastPairingMessage; self.tailscaleName = tailscaleName; self.peers = peers
    }

    public static let empty = PeerLinkStatus(listening: false, port: 0, localNetworkNote: nil, pairingOpen: false, pairingSecondsLeft: 0, candidates: [],
                                             pairing: nil, lastPairingMessage: nil, tailscaleName: nil, peers: [])
}

/// How one attempt to exchange with a peer ended.
public enum PeerExchangeResult: Equatable, Sendable {
    case success
    /// The peer answered but has no key for this Mac.
    case notPaired
    /// The proof (or a sealed frame) failed.
    case authFailed
    case unreachable
}

public final class PeerLinkService: @unchecked Sendable {
    /// The TCP port a Mac listens on when it is free (any port when taken).
    public static let defaultPort: UInt16 = 47630

    public struct Config: Sendable {
        public var port: UInt16 = PeerTCPListener.preferredPort
        public var bonjour = true
        /// Accept 127.0.0.1 / ::1 (the loopback integration test only).
        public var allowLoopback = false
        /// Every-5-minutes timer and the network-change monitor (off in tests, which drive the exchanges by hand).
        public var autoSchedule = true
        public var lookUpTailscaleName = true
        public init() {}
    }

    public typealias FrameSource = @Sendable () -> (battery: MacBattery?, devices: [BtDevice])

    public let window: PeerPairingWindow
    public let planner = PeerTransportPlanner()
    public var onPeerData: (@Sendable (PeerSnapshot) -> Void)?
    public var onStatus: (@Sendable (PeerLinkStatus) -> Void)?
    /// Code ready (notify and show the panel), paired, or dropped.
    public var onPairingEvent: (@Sendable (PeerPairingEvent) -> Void)?
    /// The Bluetooth fallback (PeerBle.swift), tried last and only for an already-paired peer.
    public var bluetooth: (@Sendable (_ peerId: String) async -> PeerExchangeResult)?
    /// Extra endpoints per peer tried as the local network (the loopback integration test).
    public var testEndpoints: [String: [NWEndpoint]] {
        get { q.sync { _testEndpoints } }
        set { q.sync { _testEndpoints = newValue } }
    }

    private let identity: () -> MacIdentity
    private let keys: PeerKeyStore
    private let store: PeerStore
    private let config: Config
    private let frameSource: FrameSource
    private let now: () -> Date
    private let q = DispatchQueue(label: "com.rehansyed.batterysync.mac.peers")
    private let blocker: PeerFailureBlocker
    private let gate = PeerConnectionGate()
    private let listener: PeerTCPListener
    private let browser: PeerBonjourBrowser
    private var _testEndpoints: [String: [NWEndpoint]] = [:]
    private var listenerState = "stopped"
    private var tailscaleName: String?
    private var localNetworkNote: String?
    private var found: [PeerBonjourCandidate] = []
    private var timer: DispatchSourceTimer?
    private var monitor: NWPathMonitor?
    private var monitorSeen = false
    private var running = Set<String>()
    private var repairAllowed = Set<String>()
    private var pairing: PairingSession?
    private var lastPairingMessage: String?
    private var pending: DispatchWorkItem?
    private var lastExchangeStart = Date.distantPast
    private var started = false

    private final class PairingSession {
        let conn: PeerTCPConnection
        let machine: PeerPairingMachine
        var timer: DispatchSourceTimer?
        var status: PeerLinkPairingStatus?
        init(conn: PeerTCPConnection, machine: PeerPairingMachine) { self.conn = conn; self.machine = machine }
    }

    public init(identity: @escaping () -> MacIdentity, keys: PeerKeyStore, store: PeerStore, window: PeerPairingWindow = PeerPairingWindow(),
                config: Config = Config(), frameSource: @escaping FrameSource, now: @escaping () -> Date = Date.init) {
        self.identity = identity; self.keys = keys; self.store = store; self.window = window; self.config = config
        self.frameSource = frameSource; self.now = now
        blocker = PeerFailureBlocker(now: now)
        listener = PeerTCPListener(queue: q)
        browser = PeerBonjourBrowser(queue: q)
    }

    // MARK: Lifecycle

    public func start() {
        q.async { [self] in
            guard !started else { return }
            started = true
            listener.onConnection = { [weak self] c in self?.handleIncoming(c) }
            listener.onState = { [weak self] s in self?.q.async { self?.listenerState = s; self?.publishStatus() } }
            do { try listener.start(preferredPort: config.port, bonjour: config.bonjour, pairing: window.isOpen) } catch { listenerState = "failed: \(error.localizedDescription)" }
            if config.bonjour {
                browser.onResults = { [weak self] list in self?.q.async { self?.found = list; self?.publishStatus() } }
                browser.onFailure = { [weak self] why in
                    self?.q.async {
                        self?.localNetworkNote = "Local network access is off for battery-sync, so only Tailscale and Bluetooth can reach other Macs. Allow it in System Settings > Privacy & Security > Local Network."
                        _ = why
                        self?.publishStatus()
                    }
                }
                browser.start()
            }
            if config.autoSchedule { startSchedule() }
            refreshTailscaleName()
            publishStatus()
            if config.autoSchedule { scheduleExchanges(after: Double.random(in: 0...PeerCadence.jitterMax)) }
        }
    }

    public func stop() {
        q.async { [self] in
            started = false
            timer?.cancel(); timer = nil
            monitor?.cancel(); monitor = nil
            pending?.cancel(); pending = nil
            browser.stop(); listener.stop()
            pairing?.conn.cancel(); pairing = nil
            publishStatus()
        }
    }

    /// The TCP port this Mac listens on (0 until the listener is ready).
    public var listeningPort: Int { q.sync { Int(listener.port) } }

    private func startSchedule() {
        let t = DispatchSource.makeTimerSource(queue: q)
        t.schedule(deadline: .now() + PeerCadence.interval, repeating: PeerCadence.interval)
        t.setEventHandler { [weak self] in
            self?.exchangeAll()
            self?.refreshTailscaleName()
            self?.publishStatus()  // keeps the pairing countdown honest
        }
        t.resume()
        timer = t
        let m = NWPathMonitor()
        m.pathUpdateHandler = { [weak self] _ in
            self?.q.async {
                guard let self else { return }
                if !self.monitorSeen { self.monitorSeen = true; return }  // the first callback is the current state, not a change
                self.planner.reset()
                self.scheduleExchanges(after: Double.random(in: 0...PeerCadence.jitterMax))
            }
        }
        m.start(queue: q)
        monitor = m
    }

    private func refreshTailscaleName() {
        guard config.lookUpTailscaleName else { return }
        Task.detached(priority: .utility) { [weak self] in
            let name = TailscaleInfo.selfName()
            self?.q.async { self?.tailscaleName = name; self?.publishStatus() }
        }
    }

    // MARK: Triggers (section 2, cadence)

    /// Exchange with every peer this Mac initiates to, now.
    public func syncNow() { q.async { self.exchangeAll() } }

    /// What the Mac shows changed: within 60 s, at most once a minute.
    public func contentChanged() {
        q.async { [self] in
            let wait = max(1, PeerCadence.changeDelay - now().timeIntervalSince(lastExchangeStart))
            scheduleExchanges(after: wait, onlyIfSooner: true)
        }
    }

    /// After wake: the order restarts at the local network, after a random 0-10 s delay.
    public func didWake() { q.async { self.planner.reset(); self.scheduleExchanges(after: Double.random(in: 0...PeerCadence.jitterMax)) } }
    public func networkChanged() { q.async { self.planner.reset(); self.scheduleExchanges(after: Double.random(in: 0...PeerCadence.jitterMax)) } }

    private func scheduleExchanges(after delay: TimeInterval, onlyIfSooner: Bool = false) {
        if onlyIfSooner, let p = pending, !p.isCancelled { return }
        pending?.cancel()
        let w = DispatchWorkItem { [weak self] in self?.pending = nil; self?.exchangeAll() }
        pending = w
        q.asyncAfter(deadline: .now() + delay, execute: w)
    }

    // MARK: Exchanges (this Mac initiates only to a higher id)

    private func exchangeAll() {
        lastExchangeStart = now()
        let own = identity().id
        for rec in keys.all() where PeerRoles.initiates(ownId: own, peerId: rec.macId) { exchange(rec) }
    }

    /// Runs one exchange with `macId` now, whatever the roles say (the integration test and "Sync now"); returns how it ended.
    public func exchange(with macId: String) async -> PeerExchangeResult {
        guard let rec = keys.record(for: macId) else { return .unreachable }
        return await runExchange(rec)
    }

    private func exchange(_ rec: PeerKeyRecord) {
        guard !running.contains(rec.macId) else { return }
        running.insert(rec.macId)
        publishStatus()
        Task.detached { [self] in
            _ = await runExchange(rec)
            q.async { self.running.remove(rec.macId); self.publishStatus() }
        }
    }

    private func runExchange(_ rec: PeerKeyRecord) async -> PeerExchangeResult {
        let order = q.sync { planner.order(for: rec.macId) }
        var best = PeerExchangeResult.unreachable
        for t in order {
            let r: PeerExchangeResult
            switch t {
            case .wifi: r = await tryLocalNetwork(rec)
            case .tailscale: r = await tryTailscale(rec)
            case .bluetooth: r = await bluetooth?(rec.macId) ?? .unreachable
            }
            switch r {
            case .success:
                q.sync { self.planner.succeeded(t, for: rec.macId); self.publishStatus() }
                return .success
            case .notPaired:
                if t != .wifi { q.sync { self.store.update(rec.macId, name: rec.name) { $0.hint = "\($0.name) doesn't know this Mac; pair again" }; self.publishStatus() } }
                best = .notPaired
                if t != .wifi { return .notPaired }
            case .authFailed:
                q.sync { self.store.update(rec.macId, name: rec.name) { $0.cantVerifyAtMs = Int64(self.now().timeIntervalSince1970 * 1000) }; self.publishStatus() }
                return .authFailed
            case .unreachable: break
            }
        }
        return best == .notPaired ? .unreachable : best
    }

    /// Bonjour: every instance is tried (the peer is the one that completes the handshake); a NOT_PAIRED from an instance only
    /// means it is some other Mac, so it never sets the peer's hint.
    private func tryLocalNetwork(_ rec: PeerKeyRecord) async -> PeerExchangeResult {
        let own = q.sync { listener.instanceName }
        let endpoints = q.sync { _testEndpoints[rec.macId] ?? [] } + q.sync { found.filter { $0.name != own }.map(\.endpoint) }
        let deadline = Date().addingTimeInterval(PeerTransport.wifi.timeout)
        for ep in endpoints {
            let left = deadline.timeIntervalSinceNow
            guard left > 0.05 else { break }
            let r = await attempt(ep, peerId: rec.macId, timeout: left, transport: .wifi)
            if r == .success || r == .authFailed { return r }
        }
        return .unreachable
    }

    private func tryTailscale(_ rec: PeerKeyRecord) async -> PeerExchangeResult {
        guard let st = store.state(for: rec.macId), let host = st.tailscaleHost,
              let ep = peerEndpoint(host: host, port: UInt16(st.port ?? Int(PeerTCPListener.preferredPort))) else { return .unreachable }
        return await attempt(ep, peerId: rec.macId, timeout: PeerTransport.tailscale.timeout, transport: .tailscale)
    }

    private func attempt(_ endpoint: NWEndpoint, peerId: String, timeout: TimeInterval, transport: PeerTransport) async -> PeerExchangeResult {
        await withCheckedContinuation { (cont: CheckedContinuation<PeerExchangeResult, Never>) in
            q.async { [self] in
                let conn = makePeerConnection(to: endpoint, queue: q)
                let hs = PeerHandshake(role: .initiator, ownMacId: identity().id, expectedPeer: peerId, keys: keys, ownFrame: { [weak self] in self?.frameData(maxSealed: nil) })
                var ingested = false
                let runner = PeerHandshakeRunner(conn: conn, handshake: hs, queue: q, timeout: timeout,
                                                 onData: { [weak self] d, pid in ingested = self?.ingest(d, from: pid, transport: transport) ?? false },
                                                 onFinish: { o in
                    if o.gotData && ingested { cont.resume(returning: .success) }
                    else if o.notPaired { cont.resume(returning: .notPaired) }
                    else if o.authFailure && o.reason != "wrong Mac answered" { cont.resume(returning: .authFailed) }
                    else { cont.resume(returning: .unreachable) }
                })
                conn.onReady = { runner.begin() }
                conn.start()
            }
        }
    }

    // MARK: Bluetooth (section 5)

    /// The PEER characteristics' responder for the peripheral server: peer-role keys only, frames fitted to 512 bytes.
    public func makeBleResponder() -> PeerBleResponder {
        let r = PeerBleResponder(ownMacId: { [identity] in identity().id }, keys: keys, blocker: blocker, frame: { [weak self] in self?.frameData(maxSealed: PeerBleLimits.maxSealed) })
        r.onData = { [weak self] d, id in self?.q.async { _ = self?.ingest(d, from: id, transport: .bluetooth) } }
        return r
    }

    /// The central role, used only when both network transports failed for a peer.
    public func enableBluetooth(_ central: PeerBleCentral) {
        bluetooth = { [weak self] peerId in
            guard let self else { return .unreachable }
            let ingested = Box()
            let r = await central.exchange(peerId: peerId, ownMacId: self.identity().id, keys: self.keys,
                                           frame: { [weak self] in self?.frameData(maxSealed: PeerBleLimits.maxSealed) },
                                           onData: { d, id in ingested.value = self.q.sync { self.ingest(d, from: id, transport: .bluetooth) }; return ingested.value })
            return r
        }
    }

    private final class Box: @unchecked Sendable { var value = false }

    // MARK: Frames

    /// This Mac's own battery and the devices it reads itself, gzipped (what a peer receives).
    func frameData(maxSealed: Int?) -> Data? {
        let (battery, devices) = frameSource()
        let net = PeerNet(tailscaleName: tailscaleName, port: listener.port == 0 ? nil : Int(listener.port))
        let doc = PeerFrameDocument(identity: identity(), battery: battery, net: net, devices: devices.map { PeerDevice($0) })
        return try? PeerFrameCodec.encode(doc, maxSealed: maxSealed)
    }

    /// Stores a peer's frame once it is known to come from the authenticated peer; false otherwise.
    func ingest(_ gz: Data, from peerId: String, transport: PeerTransport) -> Bool {
        guard let doc = PeerFrameCodec.decode(gz), doc.mac.id.lowercased() == peerId.lowercased(), peerId.lowercased() != identity().id.lowercased() else { return false }
        let nowMs = Int64(now().timeIntervalSince1970 * 1000)
        var d = doc
        d.mac.name = PeerPairingMath.cleanName(d.mac.name)
        store.recordExchange(peerId, doc: d, atMs: nowMs, transport: transport.rawValue)
        if let cb = onPeerData { cb(PeerSnapshot(macId: peerId.lowercased(), name: d.mac.name, doc: d, receivedAtMs: nowMs, transport: transport.rawValue)) }
        publishStatus()
        return true
    }

    // MARK: Listener side

    private func handleIncoming(_ conn: PeerTCPConnection) {
        let host = conn.remoteHost
        guard PeerAddressFilter.allows(host, allowLoopback: config.allowLoopback), !blocker.isBlocked(host), gate.tryEnter() else { conn.cancel(); return }
        var left = false
        func leave() { if !left { left = true; gate.leave() } }
        let timer = DispatchSource.makeTimerSource(queue: q)
        timer.schedule(deadline: .now() + PeerConnectionGate.handshakeTimeout)
        timer.setEventHandler { conn.cancel(); leave() }
        timer.resume()
        conn.onClose = { _ in timer.cancel(); leave() }
        conn.onMessage = { [weak self] first in
            guard let self else { return }
            switch first.type {
            case PeerWire.hello:
                timer.cancel()
                let transport: PeerTransport = PeerAddressFilter.isTailscale(host) ? .tailscale : .wifi
                let hs = PeerHandshake(role: .responder, ownMacId: self.identity().id, keys: self.keys, ownFrame: { [weak self] in self?.frameData(maxSealed: nil) })
                let runner = PeerHandshakeRunner(conn: conn, handshake: hs, queue: self.q, timeout: PeerConnectionGate.handshakeTimeout,
                                                 onData: { [weak self] d, pid in _ = self?.ingest(d, from: pid, transport: transport) },
                                                 onFinish: { [weak self] o in
                    leave()
                    if o.authFailure { self?.blocker.recordFailure(host) } else if o.gotData { self?.blocker.recordSuccess(host) }
                })
                runner.feed(first)
            case PeerWire.pairA:
                timer.cancel()
                leave()
                self.beginIncomingPairing(conn, first: first)
            default:
                conn.cancel()
            }
        }
        conn.start()
    }

    // MARK: Pairing (section 3)

    /// Opens (or restarts) the 2-minute window: this Mac answers pairing messages and shows up for other Macs that are pairing.
    public func openPairingWindow() {
        q.async { [self] in
            window.open()
            lastPairingMessage = nil
            listener.setPairing(true)
            q.asyncAfter(deadline: .now() + PeerPairingWindow.duration + 1) { [weak self] in
                guard let self else { return }
                if !self.window.isOpen { self.listener.setPairing(false); self.repairAllowed.removeAll() }
                self.publishStatus()
            }
            publishStatus()
        }
    }

    public func closePairingWindow() {
        q.async { [self] in window.close(); listener.setPairing(false); pairing?.conn.cancel(); pairing = nil; repairAllowed.removeAll(); publishStatus() }
    }

    /// "Pair again" on a peer's row: the next pairing with that Mac may replace its key.
    public func allowRepair(_ macId: String) { q.async { self.repairAllowed.insert(macId.lowercased()); self.publishStatus() } }

    /// Pairs with a Mac found on the network (its Bonjour instance), or by Tailscale name (`host`, default port 47630).
    public func startPairing(candidate: PairingCandidate) {
        q.async { [self] in
            guard let c = found.first(where: { $0.name == candidate.id }) else { return }
            beginOutgoingPairing(to: c.endpoint)
        }
    }

    public func startPairing(host: String, port: UInt16 = PeerLinkService.defaultPort) {
        q.async { [self] in
            guard let ep = peerEndpoint(host: host.trimmingCharacters(in: .whitespaces), port: port) else { return }
            beginOutgoingPairing(to: ep)
        }
    }

    private func machine(_ role: PeerPairingMachine.Role) -> PeerPairingMachine {
        let id = identity()
        return PeerPairingMachine(role: role, ownMacId: id.id, ownName: id.name, store: keys, allowRepair: { [weak self] in self?.repairAllowed.contains($0) ?? false }, now: now)
    }

    private func beginOutgoingPairing(to endpoint: NWEndpoint) {
        guard window.isOpen, pairing == nil else { return }
        lastPairingMessage = nil
        let conn = makePeerConnection(to: endpoint, queue: q)
        let session = PairingSession(conn: conn, machine: machine(.initiator))
        adopt(session)
        conn.onReady = { conn.send(session.machine.start()[0]) }
        conn.start()
    }

    private func beginIncomingPairing(_ conn: PeerTCPConnection, first: PeerMessage) {
        guard window.isOpen, pairing == nil else { conn.cancel(); return }  // outside the window the listener answers nothing
        lastPairingMessage = nil
        let session = PairingSession(conn: conn, machine: machine(.responder))
        adopt(session)
        apply(session.machine.receive(first), to: session)
    }

    private func adopt(_ s: PairingSession) {
        pairing = s
        let t = DispatchSource.makeTimerSource(queue: q)
        t.schedule(deadline: .now() + PeerPairingMachine.timeout + 5)
        t.setEventHandler { [weak self] in self?.end(s, message: "Pairing timed out") }
        t.resume()
        s.timer = t
        s.conn.onMessage = { [weak self] m in guard let self else { return }; self.apply(s.machine.receive(m), to: s) }
        s.conn.onClose = { [weak self] _ in self?.q.async { if self?.pairing === s { self?.end(s, message: s.machine.state == .paired ? nil : "Pairing stopped") } } }
    }

    private func apply(_ out: PeerPairingOutput, to s: PairingSession) {
        for m in out.messages { s.conn.send(m) }
        guard let e = out.event else { return }
        switch e {
        case .codeReady(let code, let name):
            s.status = PeerLinkPairingStatus(peerName: name, code: code, awaitingUser: true)
        case .paired(let id, let name):
            repairAllowed.remove(id)
            lastPairingMessage = "Paired with \(name)"
            window.close(); listener.setPairing(false)
            store.update(id, name: name) { $0.name = name; $0.hint = nil; $0.cantVerifyAtMs = nil }
            end(s, message: lastPairingMessage, flush: true)
            scheduleExchanges(after: 1)
        case .dropped(let why):
            end(s, message: "Pairing stopped: \(why)")
        }
        onPairingEvent?(e)
        publishStatus()
    }

    private func end(_ s: PairingSession, message: String?, flush: Bool = false) {
        s.timer?.cancel(); s.timer = nil
        if pairing === s { pairing = nil }
        if let message { lastPairingMessage = message }
        // The 0x04 confirmation must reach the other Mac before the connection closes.
        if flush { q.asyncAfter(deadline: .now() + 0.5) { s.conn.cancel() } } else { s.conn.cancel() }
        publishStatus()
    }

    /// The user compared the codes and allowed it on this Mac.
    public func confirmPairing() {
        q.async { [self] in
            guard let s = pairing else { return }
            s.status?.awaitingUser = false
            apply(s.machine.userConfirm(), to: s)
        }
    }

    public func cancelPairing() {
        q.async { [self] in
            guard let s = pairing else { return }
            apply(s.machine.userCancel(), to: s)
        }
    }

    // MARK: Per-peer actions

    /// Forget on this side: only that peer's key (and its stored frame) goes; the phone's keys are never touched.
    public func forget(_ macId: String) {
        q.async { [self] in
            keys.remove(macId: macId); store.remove(macId); repairAllowed.remove(macId.lowercased())
            planner.reset()
            publishStatus()
        }
    }

    /// The Tailscale name used to reach a peer; empty goes back to what the peer last sent.
    public func setTailscaleName(_ macId: String, _ name: String) {
        q.async { [self] in
            let n = name.trimmingCharacters(in: .whitespaces)
            store.update(macId, name: keys.record(for: macId)?.name ?? "Mac") { $0.tailscaleOverride = n.isEmpty ? nil : n }
            publishStatus()
        }
    }

    // MARK: Status

    public func status() -> PeerLinkStatus { q.sync { buildStatus() } }

    private func publishStatus() { onStatus?(buildStatus()) }

    private func buildStatus() -> PeerLinkStatus {
        let own = identity().id
        let ownInstance = listener.instanceName
        let peers = keys.all().map { rec -> PeerLinkPeerStatus in
            let st = store.state(for: rec.macId)
            return PeerLinkPeerStatus(macId: rec.macId, name: st?.name ?? rec.name, transport: st?.lastTransport, lastExchangeMs: st?.lastExchangeMs, hint: st?.hint,
                                      cantVerify: st?.cantVerifyAtMs != nil, tailscaleHost: st?.tailscaleHost, initiates: PeerRoles.initiates(ownId: own, peerId: rec.macId),
                                      syncing: running.contains(rec.macId))
        }
        return PeerLinkStatus(listening: listener.port != 0, port: Int(listener.port), localNetworkNote: localNetworkNote, pairingOpen: window.isOpen,
                              pairingSecondsLeft: Int(window.remaining.rounded(.up)),
                              candidates: found.filter { $0.pairing && $0.name != ownInstance }.map { PairingCandidate(id: $0.name, name: "Mac on this network (\($0.name.suffix(4)))") },
                              pairing: pairing?.status, lastPairingMessage: lastPairingMessage, tailscaleName: tailscaleName, peers: peers)
    }
}
