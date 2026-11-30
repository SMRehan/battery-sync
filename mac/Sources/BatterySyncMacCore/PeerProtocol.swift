import CryptoKit
import Foundation

// The Mac-to-Mac wire protocol (docs/design/mac-to-mac-link.md section 4) and the pairing maths (section 3). Pure: framing, the
// HELLO / PROOF / DATA state machine for one connection, session keys and sealing. The transports (TCP, BLE) only move messages.

public struct PeerMessage: Equatable, Sendable {
    public var type: UInt8
    public var payload: Data
    public init(type: UInt8, payload: Data = Data()) { self.type = type; self.payload = payload }
}

public enum PeerWire {
    // Pairing window only (section 3).
    public static let pairA: UInt8 = 0x01
    public static let pairB: UInt8 = 0x02
    public static let confirmA: UInt8 = 0x03
    public static let confirmB: UInt8 = 0x04
    // Authenticated exchange (section 4).
    public static let hello: UInt8 = 0x10
    public static let proof: UInt8 = 0x11
    public static let data: UInt8 = 0x12
    public static let bye: UInt8 = 0x13
    public static let notPaired: UInt8 = 0x14

    /// A message is `len(4, BE) | type(1) | payload` with `len` = 1 + payload bytes, at most 64 KiB in all.
    public static let maxMessage = 64 * 1024
    public static let idLength = 16
    public static let challengeLength = 16

    public static func encode(_ m: PeerMessage) -> Data {
        var d = Data.bigEndian(UInt64(1 + m.payload.count), width: 4)
        d.append(m.type)
        d.append(m.payload)
        return d
    }

    public static func encode(type: UInt8, _ payload: Data = Data()) -> Data { encode(PeerMessage(type: type, payload: payload)) }

    public enum FramingError: Error, Equatable { case badLength(Int) }

    /// Reassembles messages from a byte stream (TCP delivers them in arbitrary pieces; BLE writes arrive whole).
    public struct Reader {
        private var buffer = Data()
        public init() {}

        public mutating func append(_ d: Data) { buffer.append(d) }

        /// The next complete message, nil when more bytes are needed; throws for a length of zero or over the limit.
        public mutating func next() throws -> PeerMessage? {
            guard buffer.count >= 4 else { return nil }
            let len = Int(buffer.bigEndianValue(at: 0, width: 4))
            guard len >= 1, len + 4 <= PeerWire.maxMessage else { throw FramingError.badLength(len) }
            guard buffer.count >= 4 + len else { return nil }
            let type = buffer[buffer.startIndex + 4]
            let payload = buffer.subdata(in: (buffer.startIndex + 5)..<(buffer.startIndex + 4 + len))
            buffer = Data(buffer.dropFirst(4 + len))
            return PeerMessage(type: type, payload: payload)
        }

        public var pendingBytes: Int { buffer.count }
    }

    /// Every complete message in `d` (a BLE value that carries one or several), nil when malformed or trailing bytes remain.
    public static func decodeAll(_ d: Data) -> [PeerMessage]? {
        var r = Reader()
        r.append(d)
        var out: [PeerMessage] = []
        do { while let m = try r.next() { out.append(m) } } catch { return nil }
        return r.pendingBytes == 0 ? out : nil
    }

    // MARK: Keys and proofs

    /// `HMAC(key, "auth-m2m-v1" | role | idI | idR | chalI | chalR)`; role is `"I"` or `"R"`.
    public static func proofHmac(key: Data, role: Character, idI: Data, idR: Data, chalI: Data, chalR: Data) -> Data {
        MacProtocol.hmac(key: key, Data("auth-m2m-v1".utf8), Data(String(role).utf8), idI, idR, chalI, chalR)
    }

    /// `HKDF(key, salt = chalI | chalR, info = "m2m-sess" | idI | idR | "I2R" or "R2I")`, 32 bytes.
    public static func sessionKey(key: Data, idI: Data, idR: Data, chalI: Data, chalR: Data, direction: String) -> Data {
        let k = HKDF<SHA256>.deriveKey(inputKeyMaterial: SymmetricKey(data: key), salt: chalI + chalR,
                                       info: Data("m2m-sess".utf8) + idI + idR + Data(direction.utf8), outputByteCount: 32)
        return k.withUnsafeBytes { Data($0) }
    }
}

/// One direction pair of a session: ChaCha20-Poly1305 with a 96-bit counter nonce starting at 0 for each direction.
public struct PeerSession {
    public static let aad = Data("m2m-data".utf8)
    private let sendKey: SymmetricKey
    private let recvKey: SymmetricKey
    public private(set) var sendCounter: UInt64 = 0
    public private(set) var receiveCounter: UInt64 = 0

    public init(sendKey: Data, receiveKey: Data) { self.sendKey = SymmetricKey(data: sendKey); recvKey = SymmetricKey(data: receiveKey) }

    /// The session an initiator or a responder holds once both proofs passed.
    public init(key: Data, idI: Data, idR: Data, chalI: Data, chalR: Data, initiator: Bool) {
        let i2r = PeerWire.sessionKey(key: key, idI: idI, idR: idR, chalI: chalI, chalR: chalR, direction: "I2R")
        let r2i = PeerWire.sessionKey(key: key, idI: idI, idR: idR, chalI: chalI, chalR: chalR, direction: "R2I")
        self.init(sendKey: initiator ? i2r : r2i, receiveKey: initiator ? r2i : i2r)
    }

    /// 12 bytes: four zero bytes, then the counter, big endian.
    static func nonce(_ counter: UInt64) throws -> ChaChaPoly.Nonce { try ChaChaPoly.Nonce(data: Data(count: 4) + Data.bigEndian(counter, width: 8)) }

    /// `ciphertext | tag(16)`; the nonce is the implicit counter.
    public mutating func seal(_ plain: Data) throws -> Data {
        let box = try ChaChaPoly.seal(plain, using: sendKey, nonce: Self.nonce(sendCounter), authenticating: Self.aad)
        sendCounter += 1
        var out = Data(capacity: plain.count + PeerFrameCodec.tagLength)  // a fresh Data: `ciphertext + tag` would keep the slice's start index
        out.append(box.ciphertext)
        out.append(box.tag)
        return out
    }

    /// nil for a tampered, replayed, reordered or reflected frame (the counter only moves on success).
    public mutating func open(_ sealed: Data) -> Data? {
        let s = Data(sealed)
        guard s.count >= PeerFrameCodec.tagLength, let n = try? Self.nonce(receiveCounter) else { return nil }
        let cut = s.endIndex - PeerFrameCodec.tagLength
        guard let box = try? ChaChaPoly.SealedBox(nonce: n, ciphertext: s[s.startIndex..<cut], tag: s[cut...]),
              let plain = try? ChaChaPoly.open(box, using: recvKey, authenticating: Self.aad) else { return nil }
        receiveCounter += 1
        return plain
    }
}

/// One connection's HELLO / PROOF / DATA exchange (section 4), for either side and any transport. Not thread-safe: the owner
/// serialises calls. Feed every received message to `receive`; send everything it returns, in order.
public final class PeerHandshake {
    public enum Role: Sendable { case initiator, responder }

    public enum Event: Equatable, Sendable {
        case send(PeerMessage)
        /// Both proofs passed.
        case authenticated(peerId: String)
        /// The peer's sealed frame, still gzipped (`PeerFrameCodec.decode`).
        case data(Data)
        /// The responder has no key for this Mac (unauthenticated hint only; never deletes anything).
        case notPaired
        /// The connection is over. `authFailure` counts toward the address block (a wrong proof or a bad sealed frame).
        case finished(reason: String?, authFailure: Bool)
    }

    public let role: Role
    private let ownId: Data
    private let keys: PeerKeyStore
    private let makeChallenge: () -> Data
    private let ownFrame: () -> Data?
    private var expectedPeer: Data?
    private var key: Data?
    private var chalOwn = Data()
    private var chalPeer: Data?
    private var peerId: Data?
    private var peerProofOk = false
    private var session: PeerSession?
    public private(set) var done = false
    public private(set) var peerMacId: String?

    /// - Parameters:
    ///   - expectedPeer: the initiator's target macId (the responder learns the peer from HELLO).
    ///   - ownFrame: the gzipped frame to seal and send, called once when both proofs passed.
    public init(role: Role, ownMacId: String, expectedPeer: String? = nil, keys: PeerKeyStore,
                makeChallenge: @escaping () -> Data = { Data((0..<16).map { _ in UInt8.random(in: 0...255) }) },
                ownFrame: @escaping () -> Data?) {
        self.role = role
        ownId = MacId.bytes(ownMacId) ?? Data(count: 16)
        self.expectedPeer = expectedPeer.flatMap(MacId.bytes)
        self.keys = keys; self.makeChallenge = makeChallenge; self.ownFrame = ownFrame
        if let p = expectedPeer, let r = keys.record(for: p) { key = r.key }
    }

    /// The initiator's first message.
    public func start() -> [Event] {
        guard role == .initiator else { return [] }
        guard key != nil, expectedPeer != nil else { return finish("no key for that Mac", false) }
        chalOwn = makeChallenge()
        return [.send(PeerMessage(type: PeerWire.hello, payload: ownId + chalOwn))]
    }

    public func receive(_ m: PeerMessage) -> [Event] {
        guard !done else { return [] }
        switch (role, m.type) {
        case (_, PeerWire.bye): return finish(nil, false)
        case (.initiator, PeerWire.notPaired): done = true; return [.notPaired, .finished(reason: "peer does not know this Mac", authFailure: false)]
        case (.responder, PeerWire.hello): return responderHello(m.payload)
        case (.initiator, PeerWire.hello): return initiatorHello(m.payload)
        case (_, PeerWire.proof): return handleProof(m.payload)
        case (_, PeerWire.data): return handleData(m.payload)
        default: return finish("unexpected message", false)
        }
    }

    // MARK: Steps

    private func responderHello(_ p: Data) -> [Event] {
        guard chalPeer == nil, p.count == PeerWire.idLength + PeerWire.challengeLength else { return finish("bad hello", false) }
        let idI = p.subdata(in: 0..<16)
        guard let id = MacId.string(idI), let record = keys.record(for: id) else {
            done = true
            return [.send(PeerMessage(type: PeerWire.notPaired)), .finished(reason: "no key for the caller", authFailure: false)]
        }
        key = record.key; peerId = idI; peerMacId = id; expectedPeer = idI
        chalPeer = p.subdata(in: 16..<32)
        chalOwn = makeChallenge()
        let mine = PeerWire.proofHmac(key: record.key, role: "R", idI: idI, idR: ownId, chalI: chalPeer!, chalR: chalOwn)
        return [.send(PeerMessage(type: PeerWire.hello, payload: ownId + chalOwn)), .send(PeerMessage(type: PeerWire.proof, payload: mine))]
    }

    private func initiatorHello(_ p: Data) -> [Event] {
        guard chalPeer == nil, p.count == PeerWire.idLength + PeerWire.challengeLength else { return finish("bad hello", false) }
        let idR = p.subdata(in: 0..<16)
        guard idR == expectedPeer else { return finish("wrong Mac answered", true) }
        peerId = idR; peerMacId = MacId.string(idR); chalPeer = p.subdata(in: 16..<32)
        return []
    }

    private func handleProof(_ p: Data) -> [Event] {
        guard let key, let peerId, let chalPeer, p.count == 32, !peerProofOk else { return finish("unexpected proof", false) }
        let (idI, idR, chalI, chalR): (Data, Data, Data, Data) = role == .initiator ? (ownId, peerId, chalOwn, chalPeer) : (peerId, ownId, chalPeer, chalOwn)
        let expected = PeerWire.proofHmac(key: key, role: role == .initiator ? "R" : "I", idI: idI, idR: idR, chalI: chalI, chalR: chalR)
        guard MacProtocol.equal(p, expected) else { return finish("wrong proof", true) }
        peerProofOk = true
        session = PeerSession(key: key, idI: idI, idR: idR, chalI: chalI, chalR: chalR, initiator: role == .initiator)
        var out: [Event] = []
        if role == .initiator {
            let mine = PeerWire.proofHmac(key: key, role: "I", idI: idI, idR: idR, chalI: chalI, chalR: chalR)
            out.append(.send(PeerMessage(type: PeerWire.proof, payload: mine)))
            out.append(.authenticated(peerId: peerMacId ?? ""))
            out += sendFrame()
        } else {
            out.append(.authenticated(peerId: peerMacId ?? ""))
        }
        return out
    }

    private func handleData(_ p: Data) -> [Event] {
        guard peerProofOk, var s = session else { return finish("data before authentication", false) }
        guard let plain = s.open(p) else { return finish("bad sealed frame", true) }
        session = s
        var out: [Event] = [.data(plain)]
        if role == .responder { out += sendFrame(); done = true; out.append(.finished(reason: nil, authFailure: false)) }
        else { out.append(.send(PeerMessage(type: PeerWire.bye))); done = true; out.append(.finished(reason: nil, authFailure: false)) }
        return out
    }

    private func sendFrame() -> [Event] {
        guard var s = session, let plain = ownFrame(), let sealed = try? s.seal(plain) else { return [] }
        session = s
        return [.send(PeerMessage(type: PeerWire.data, payload: sealed))]
    }

    private func finish(_ reason: String?, _ authFailure: Bool) -> [Event] {
        done = true
        return [.finished(reason: reason, authFailure: authFailure)]
    }

    /// The transport closed or timed out before the exchange finished.
    public func abort(_ reason: String) -> [Event] { done ? [] : finish(reason, false) }
}
