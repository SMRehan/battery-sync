import CryptoKit
import Foundation

// "Add another Mac" (docs/design/mac-to-mac-link.md section 3): pairing over TCP only, while the pairing window is open on both
// Macs, with both Macs' ids and names in the transcript and the key derivation.

public enum PeerPairingMath {
    public static let maxNameBytes = 64

    /// Trimmed, no control characters, at most 64 UTF-8 bytes (cut on a character boundary), "Mac" when nothing is left.
    public static func cleanName(_ raw: String) -> String {
        var s = raw.unicodeScalars.filter { !CharacterSet.controlCharacters.contains($0) }.map(String.init).joined().trimmingCharacters(in: .whitespaces)
        while s.utf8.count > maxNameBytes { s.removeLast() }
        return s.isEmpty ? "Mac" : s
    }

    /// `len(1) | UTF-8 bytes`.
    public static func nameField(_ name: String) -> Data {
        let b = Data(cleanName(name).utf8)
        return Data([UInt8(b.count)]) + b
    }

    /// `"bs-sas-mac-v1" | pubA | pubB | nonceA | nonceB | idA | idB | nameA | nameB` (names length-prefixed, so no two pairs of names
    /// give the same bytes).
    public static func sasInput(pubA: Data, pubB: Data, nonceA: Data, nonceB: Data, idA: Data, idB: Data, nameA: String, nameB: String) -> Data {
        Data("bs-sas-mac-v1".utf8) + pubA + pubB + nonceA + nonceB + idA + idB + nameField(nameA) + nameField(nameB)
    }

    public static func transcript(_ sasInput: Data) -> Data { Data(SHA256.hash(data: sasInput)) }

    /// `HKDF-SHA256(ikm = shared, salt = nonceA | nonceB, info = "bs-mac2mac-v1" | idA | idB, L = 32)`.
    public static func deriveKey(shared: Data, nonceA: Data, nonceB: Data, idA: Data, idB: Data) -> Data {
        let k = HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: shared), salt: nonceA + nonceB,
                                       info: Data("bs-mac2mac-v1".utf8) + idA + idB, outputByteCount: 32)
        return k.withUnsafeBytes { Data($0) }
    }

    public static func confirmA(key: Data, transcript: Data) -> Data { MacProtocol.hmac(key: key, Data("confirm-a".utf8), transcript) }
    public static func confirmB(key: Data, transcript: Data) -> Data { MacProtocol.hmac(key: key, Data("confirm-b".utf8), transcript) }
}

public enum PeerPairingEvent: Equatable, Sendable {
    /// Both Macs derived the same code: show "Pair with <name>? Code 482 913".
    case codeReady(code: String, peerName: String)
    case paired(macId: String, name: String)
    case dropped(String)
}

public struct PeerPairingOutput: Equatable, Sendable {
    public var messages: [PeerMessage] = []
    public var event: PeerPairingEvent?
}

/// One pairing exchange, either side. Not thread-safe: the owner serialises calls. Randomness and the clock are injectable.
public final class PeerPairingMachine {
    public static let timeout: TimeInterval = 120
    public enum Role: Sendable { case initiator, responder }  // A starts (sends 0x01), B answers

    public enum State: Equatable, Sendable {
        case waiting
        case awaitingUser(code: String, peerName: String)
        case awaitingPeer(code: String, peerName: String)
        case paired
        case dropped
    }

    public let role: Role
    private let ownId: Data
    private let ownName: String
    private let store: PeerKeyStore
    private let allowRepair: (String) -> Bool
    private let now: () -> Date
    private let priv: P256.KeyAgreement.PrivateKey
    private let ownNonce: Data
    private let deadline: Date
    public private(set) var state: State = .waiting
    private var peer: (id: Data, name: String, pub: Data, nonce: Data)?
    private var transcript = Data()
    private var key = Data()
    private var userConfirmed = false
    private var peerConfirmed = false

    public init(role: Role, ownMacId: String, ownName: String, store: PeerKeyStore, allowRepair: @escaping (String) -> Bool = { _ in false },
                now: @escaping () -> Date = Date.init,
                makeKey: () -> P256.KeyAgreement.PrivateKey = { P256.KeyAgreement.PrivateKey() },
                makeNonce: () -> Data = { Data((0..<16).map { _ in UInt8.random(in: 0...255) }) }) {
        self.role = role
        ownId = MacId.bytes(ownMacId) ?? Data(count: 16)
        self.ownName = PeerPairingMath.cleanName(ownName)
        self.store = store; self.allowRepair = allowRepair; self.now = now
        priv = makeKey(); ownNonce = makeNonce()
        deadline = now().addingTimeInterval(Self.timeout)
    }

    private var hello: Data { priv.publicKey.x963Representation + ownNonce + ownId + PeerPairingMath.nameField(ownName) }

    /// The initiator's first message (`0x01 | pubA | nonceA | idA | nameA`).
    public func start() -> [PeerMessage] { role == .initiator ? [PeerMessage(type: PeerWire.pairA, payload: hello)] : [] }

    public func receive(_ m: PeerMessage) -> PeerPairingOutput {
        if now() > deadline { return drop("timed out") }
        switch (role, m.type) {
        case (.responder, PeerWire.pairA): return handleHello(m.payload, reply: true)
        case (.initiator, PeerWire.pairB): return handleHello(m.payload, reply: false)
        case (.responder, PeerWire.confirmA): return handleConfirm(m.payload, label: PeerPairingMath.confirmA)
        case (.initiator, PeerWire.confirmB): return handleConfirm(m.payload, label: PeerPairingMath.confirmB)
        default: return drop("unexpected message")
        }
    }

    private func handleHello(_ p: Data, reply: Bool) -> PeerPairingOutput {
        guard state == .waiting, peer == nil, p.count >= 65 + 16 + 16 + 1 else { return drop("bad hello") }
        let pub = p.subdata(in: 0..<65), nonce = p.subdata(in: 65..<81), id = p.subdata(in: 81..<97)
        let n = Int(p[p.startIndex + 97])
        guard n <= PeerPairingMath.maxNameBytes, p.count == 98 + n,
              let name = String(data: p.subdata(in: 98..<(98 + n)), encoding: .utf8), let peerMacId = MacId.string(id),
              let peerKey = try? P256.KeyAgreement.PublicKey(x963Representation: pub),
              let secret = try? priv.sharedSecretFromKeyAgreement(with: peerKey) else { return drop("bad hello") }
        guard id != ownId else { return drop("that is this Mac") }
        // A key for that Mac already exists: only "Pair again" on its row allows another pairing.
        if store.contains(peerMacId), !allowRepair(peerMacId) { return drop("already paired") }
        let cleaned = PeerPairingMath.cleanName(name)
        peer = (id, cleaned, pub, nonce)
        let shared = secret.withUnsafeBytes { Data($0) }
        let a = role == .initiator
        let input = PeerPairingMath.sasInput(pubA: a ? priv.publicKey.x963Representation : pub, pubB: a ? pub : priv.publicKey.x963Representation,
                                             nonceA: a ? ownNonce : nonce, nonceB: a ? nonce : ownNonce, idA: a ? ownId : id, idB: a ? id : ownId,
                                             nameA: a ? ownName : cleaned, nameB: a ? cleaned : ownName)
        transcript = PeerPairingMath.transcript(input)
        key = PeerPairingMath.deriveKey(shared: shared, nonceA: a ? ownNonce : nonce, nonceB: a ? nonce : ownNonce, idA: a ? ownId : id, idB: a ? id : ownId)
        let code = MacProtocol.sas(transcript: transcript)
        state = .awaitingUser(code: code, peerName: cleaned)
        return PeerPairingOutput(messages: reply ? [PeerMessage(type: PeerWire.pairB, payload: hello)] : [], event: .codeReady(code: code, peerName: cleaned))
    }

    private func handleConfirm(_ p: Data, label: (Data, Data) -> Data) -> PeerPairingOutput {
        guard peer != nil, p.count == 32, MacProtocol.equal(p, label(key, transcript)) else { return drop("wrong confirmation") }
        // The initiator only ever hears 0x04 after it confirmed (the responder needs 0x03 first).
        if role == .initiator, !userConfirmed { return drop("confirmation out of order") }
        peerConfirmed = true
        return completeIfReady()
    }

    /// The user compared the codes and allowed it.
    public func userConfirm() -> PeerPairingOutput {
        if now() > deadline { return drop("timed out") }
        guard let p = peer, case .awaitingUser(let code, let name) = state else { return PeerPairingOutput() }
        _ = p
        userConfirmed = true
        state = .awaitingPeer(code: code, peerName: name)
        var out = PeerPairingOutput()
        if role == .initiator { out.messages = [PeerMessage(type: PeerWire.confirmA, payload: PeerPairingMath.confirmA(key: key, transcript: transcript))] }
        let done = completeIfReady()
        out.messages += done.messages
        out.event = done.event
        return out
    }

    public func userCancel() -> PeerPairingOutput { state == .paired || state == .dropped ? PeerPairingOutput() : drop("cancelled") }

    /// Drops an expired exchange.
    public func tick() -> PeerPairingOutput { now() > deadline && state != .paired && state != .dropped ? drop("timed out") : PeerPairingOutput() }

    private func completeIfReady() -> PeerPairingOutput {
        guard let p = peer, userConfirmed, peerConfirmed, state != .paired else { return PeerPairingOutput() }
        guard let id = MacId.string(p.id) else { return drop("bad id") }
        store.save(macId: id, name: p.name, key: key)
        state = .paired
        let msgs = role == .responder ? [PeerMessage(type: PeerWire.confirmB, payload: PeerPairingMath.confirmB(key: key, transcript: transcript))] : []
        return PeerPairingOutput(messages: msgs, event: .paired(macId: id, name: p.name))
    }

    private func drop(_ why: String) -> PeerPairingOutput {
        state = .dropped
        return PeerPairingOutput(messages: [], event: .dropped(why))
    }
}

/// The 2-minute window during which a Mac answers pairing messages (section 3); restarted by the "Add another Mac" button.
public final class PeerPairingWindow: @unchecked Sendable {
    public static let duration: TimeInterval = 120
    private let now: () -> Date
    private var until: Date?
    private let lock = NSLock()
    public init(now: @escaping () -> Date = Date.init) { self.now = now }

    public func open() { lock.withLock { until = now().addingTimeInterval(Self.duration) } }
    public func close() { lock.withLock { until = nil } }
    public var isOpen: Bool { lock.withLock { until.map { now() < $0 } ?? false } }
    public var remaining: TimeInterval { lock.withLock { max(0, until?.timeIntervalSince(now()) ?? 0) } }
}
