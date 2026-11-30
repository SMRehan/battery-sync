import Foundation

/// What the Mac remembers about one paired peer (the key itself is in the Keychain): its last frame, so the window and the widgets
/// have it after a restart and show its age while it is offline, and how it was last reached.
public struct PeerState: Codable, Equatable, Sendable {
    public var macId: String
    public var name: String
    /// What the peer last sent in `net`, and the user's own entry (which wins).
    public var tailscaleName: String?
    public var tailscaleOverride: String?
    public var port: Int?
    public var lastTransport: String?
    public var lastExchangeMs: Int64?
    public var snapshot: PeerFrameDocument?
    public var snapshotAtMs: Int64?
    /// "<name> doesn't know this Mac; pair again" after a NOT_PAIRED answer (a hint only; nothing is deleted).
    public var hint: String?
    /// Set when a proof failed ("Can't verify <name>"); cleared by the next good exchange.
    public var cantVerifyAtMs: Int64?

    public init(macId: String, name: String) { self.macId = macId; self.name = name }

    /// Where to reach it over Tailscale: the user's entry, else what the peer sent.
    public var tailscaleHost: String? { [tailscaleOverride, tailscaleName].compactMap { $0 }.first { !$0.isEmpty } }
}

/// `peers.json` in the data folder: per paired peer, display data only (never read by history, the phone link or the alerts).
public final class PeerStore: @unchecked Sendable {
    private let url: URL?
    private let lock = NSLock()
    private var states: [String: PeerState] = [:]

    public init(directory: URL? = AppState.defaultDirectory()) {
        url = directory?.appendingPathComponent("peers.json")
        if let url, let data = try? Data(contentsOf: url), let s = try? JSONDecoder().decode([String: PeerState].self, from: data) { states = s }
    }

    /// The stored states without creating or changing anything (for `--status`).
    public static func peek(directory: URL) -> [PeerState] {
        guard let data = try? Data(contentsOf: directory.appendingPathComponent("peers.json")),
              let s = try? JSONDecoder().decode([String: PeerState].self, from: data) else { return [] }
        return s.values.sorted { $0.name < $1.name }
    }

    public func all() -> [PeerState] { lock.withLock { states.values.sorted { $0.name < $1.name } } }
    public func state(for macId: String) -> PeerState? { lock.withLock { states[macId.lowercased()] } }

    /// Applies `change` to the peer's state (created with `name` when new) and saves.
    @discardableResult
    public func update(_ macId: String, name: String, _ change: (inout PeerState) -> Void) -> PeerState {
        lock.withLock {
            let id = macId.lowercased()
            var s = states[id] ?? PeerState(macId: id, name: name)
            change(&s)
            states[id] = s
            save()
            return s
        }
    }

    /// A good exchange: the peer's frame, route and name; clears any hint.
    public func recordExchange(_ macId: String, doc: PeerFrameDocument, atMs: Int64, transport: String) {
        update(macId, name: doc.mac.name) { s in
            s.name = doc.mac.name; s.snapshot = doc; s.snapshotAtMs = atMs; s.lastExchangeMs = atMs; s.lastTransport = transport
            s.hint = nil; s.cantVerifyAtMs = nil
            if let n = doc.net?.tailscaleName, !n.isEmpty { s.tailscaleName = n }
            if let p = doc.net?.port { s.port = p }
        }
    }

    public func remove(_ macId: String) { lock.withLock { states[macId.lowercased()] = nil; save() } }

    /// The display snapshots (peers with a frame).
    public func snapshots() -> [PeerSnapshot] {
        all().compactMap { s in
            guard let doc = s.snapshot, let at = s.snapshotAtMs else { return nil }
            return PeerSnapshot(macId: s.macId, name: s.name, doc: doc, receivedAtMs: at, transport: s.lastTransport)
        }
    }

    private func save() {
        guard let url else { return }
        if let data = try? JSONEncoder().encode(states) { try? data.write(to: url, options: .atomic) }
    }
}
