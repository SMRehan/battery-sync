import CryptoKit
import Foundation
import Testing
@testable import BatterySyncMacCore

/// Framing, the HELLO / PROOF / DATA machine, session keys and sealing (mac-to-mac-link.md section 4).
@Suite struct PeerProtocolTests {
    static let idA = "00000000-0000-4000-8000-00000000000a"   // lower id: the initiator
    static let idB = "00000000-0000-4000-8000-00000000000b"
    let key = Data((0..<32).map { UInt8($0 &* 7) })

    /// Runs two machines against each other in memory; returns every event each side produced.
    func run(_ a: PeerHandshake, _ b: PeerHandshake, tamper: ((PeerMessage) -> PeerMessage)? = nil) -> (a: [PeerHandshake.Event], b: [PeerHandshake.Event]) {
        var evA: [PeerHandshake.Event] = [], evB: [PeerHandshake.Event] = []
        var toB: [PeerMessage] = [], toA: [PeerMessage] = []
        func absorb(_ events: [PeerHandshake.Event], into log: inout [PeerHandshake.Event], out: inout [PeerMessage]) {
            log += events
            for e in events { if case .send(let m) = e { out.append(tamper?(m) ?? m) } }
        }
        absorb(a.start(), into: &evA, out: &toB)
        var guardCount = 0
        while (!toB.isEmpty || !toA.isEmpty) && guardCount < 50 {
            guardCount += 1
            if !toB.isEmpty { let m = toB.removeFirst(); absorb(b.receive(m), into: &evB, out: &toA) }
            if !toA.isEmpty { let m = toA.removeFirst(); absorb(a.receive(m), into: &evA, out: &toB) }
        }
        return (evA, evB)
    }

    func pair(keyA: Data? = nil, keyB: Data? = nil, frameA: Data? = Data("frame-from-a".utf8), frameB: Data? = Data("frame-from-b".utf8)) -> (PeerHandshake, PeerHandshake) {
        let ka = MemoryPeerKeyStore(), kb = MemoryPeerKeyStore()
        ka.save(macId: Self.idB, name: "B", key: keyA ?? key)
        kb.save(macId: Self.idA, name: "A", key: keyB ?? key)
        return (PeerHandshake(role: .initiator, ownMacId: Self.idA, expectedPeer: Self.idB, keys: ka, ownFrame: { frameA }),
                PeerHandshake(role: .responder, ownMacId: Self.idB, keys: kb, ownFrame: { frameB }))
    }

    // MARK: Framing

    @Test func framingRoundTripsAcrossArbitraryChunks() throws {
        let msgs = [PeerMessage(type: PeerWire.hello, payload: Data(repeating: 1, count: 32)), PeerMessage(type: PeerWire.bye), PeerMessage(type: PeerWire.data, payload: Data(repeating: 9, count: 5000))]
        let wire = msgs.map(PeerWire.encode).reduce(Data(), +)
        #expect(wire.prefix(4) == Data([0, 0, 0, 33]))  // len = type + payload
        var r = PeerWire.Reader()
        var out: [PeerMessage] = []
        for chunk in stride(from: 0, to: wire.count, by: 7) {
            r.append(wire.subdata(in: chunk..<min(wire.count, chunk + 7)))
            while let m = try r.next() { out.append(m) }
        }
        #expect(out == msgs && r.pendingBytes == 0)
        #expect(PeerWire.decodeAll(wire) == msgs)
    }

    @Test func framingRejectsZeroAndOversizedLengths() {
        var r = PeerWire.Reader()
        r.append(Data([0, 0, 0, 0, 0x10]))
        #expect(throws: PeerWire.FramingError.self) { _ = try r.next() }
        var big = PeerWire.Reader()
        big.append(Data.bigEndian(UInt64(PeerWire.maxMessage), width: 4) + Data([0x12]))
        #expect(throws: PeerWire.FramingError.self) { _ = try big.next() }
        var ok = PeerWire.Reader()
        ok.append(Data.bigEndian(UInt64(PeerWire.maxMessage - 4), width: 4) + Data([0x12]))
        #expect((try? ok.next()) == nil)  // the largest allowed message just waits for its bytes
    }

    // MARK: Handshake

    @Test func bothSidesAuthenticateAndExchangeFrames() {
        let (a, b) = pair()
        let (evA, evB) = run(a, b)
        #expect(evA.contains(.authenticated(peerId: Self.idB)) && evB.contains(.authenticated(peerId: Self.idA)))
        #expect(evA.contains(.data(Data("frame-from-b".utf8))) && evB.contains(.data(Data("frame-from-a".utf8))))
        #expect(evA.last == .finished(reason: nil, authFailure: false) && evB.last == .finished(reason: nil, authFailure: false))
    }

    @Test func aWrongKeyFailsTheProofAndCountsAsAFailureWithNoDataSent() {
        let (a, b) = pair(keyB: Data(repeating: 9, count: 32))
        let (evA, evB) = run(a, b)
        #expect(evA.contains(.finished(reason: "wrong proof", authFailure: true)))
        #expect(!evA.contains { if case .data = $0 { return true } else { return false } })
        #expect(!evB.contains { if case .data = $0 { return true } else { return false } })
        #expect(!evA.contains { if case .authenticated = $0 { return true } else { return false } })
    }

    @Test func aReflectedProofIsRejected() {
        // An attacker echoes the initiator's own proof back as the responder's: the role letter differs, so it fails.
        let (a, b) = pair()
        var sentProofI: Data?
        let r = run(a, b) { m in
            if m.type == PeerWire.proof { if sentProofI == nil { sentProofI = m.payload } }
            return m
        }
        _ = r
        let ka = MemoryPeerKeyStore(); ka.save(macId: Self.idB, name: "B", key: key)
        let i = PeerHandshake(role: .initiator, ownMacId: Self.idA, expectedPeer: Self.idB, keys: ka, makeChallenge: { Data(repeating: 1, count: 16) }, ownFrame: { nil })
        _ = i.start()
        _ = i.receive(PeerMessage(type: PeerWire.hello, payload: MacId.bytes(Self.idB)! + Data(repeating: 2, count: 16)))
        let idI = MacId.bytes(Self.idA)!, idR = MacId.bytes(Self.idB)!
        let reflected = PeerWire.proofHmac(key: key, role: "I", idI: idI, idR: idR, chalI: Data(repeating: 1, count: 16), chalR: Data(repeating: 2, count: 16))
        #expect(i.receive(PeerMessage(type: PeerWire.proof, payload: reflected)).contains(.finished(reason: "wrong proof", authFailure: true)))
    }

    @Test func swappedRolesGiveDifferentProofs() {
        let idI = MacId.bytes(Self.idA)!, idR = MacId.bytes(Self.idB)!, c1 = Data(repeating: 1, count: 16), c2 = Data(repeating: 2, count: 16)
        let p = PeerWire.proofHmac(key: key, role: "I", idI: idI, idR: idR, chalI: c1, chalR: c2)
        #expect(p != PeerWire.proofHmac(key: key, role: "R", idI: idI, idR: idR, chalI: c1, chalR: c2))
        #expect(p != PeerWire.proofHmac(key: key, role: "I", idI: idR, idR: idI, chalI: c1, chalR: c2))   // ids swapped
        #expect(p != PeerWire.proofHmac(key: key, role: "I", idI: idI, idR: idR, chalI: c2, chalR: c1))   // challenges swapped
    }

    @Test func aResponderWithoutAKeyAnswersNotPairedAndTheInitiatorOnlyGetsAHint() {
        let ka = MemoryPeerKeyStore(); ka.save(macId: Self.idB, name: "B", key: key)
        let a = PeerHandshake(role: .initiator, ownMacId: Self.idA, expectedPeer: Self.idB, keys: ka, ownFrame: { Data("x".utf8) })
        let b = PeerHandshake(role: .responder, ownMacId: Self.idB, keys: MemoryPeerKeyStore(), ownFrame: { nil })
        let (evA, evB) = run(a, b)
        #expect(evB.contains(.send(PeerMessage(type: PeerWire.notPaired))))
        #expect(evA.contains(.notPaired))
        #expect(evA.last == .finished(reason: "peer does not know this Mac", authFailure: false))  // not a failure: never counts toward a block
        #expect(ka.contains(Self.idB))                                                               // and nothing was deleted
    }

    @Test func theInitiatorRefusesAnotherMacAnsweringTheHello() {
        let ka = MemoryPeerKeyStore(); ka.save(macId: Self.idB, name: "B", key: key)
        let a = PeerHandshake(role: .initiator, ownMacId: Self.idA, expectedPeer: Self.idB, keys: ka, ownFrame: { nil })
        _ = a.start()
        let out = a.receive(PeerMessage(type: PeerWire.hello, payload: MacId.bytes("00000000-0000-4000-8000-00000000000c")! + Data(count: 16)))
        #expect(out == [.finished(reason: "wrong Mac answered", authFailure: true)])
    }

    @Test func dataBeforeBothProofsIsRefused() {
        let kb = MemoryPeerKeyStore(); kb.save(macId: Self.idA, name: "A", key: key)
        let b = PeerHandshake(role: .responder, ownMacId: Self.idB, keys: kb, ownFrame: { nil })
        _ = b.receive(PeerMessage(type: PeerWire.hello, payload: MacId.bytes(Self.idA)! + Data(count: 16)))
        #expect(b.receive(PeerMessage(type: PeerWire.data, payload: Data(repeating: 1, count: 40))) == [.finished(reason: "data before authentication", authFailure: false)])
    }

    // MARK: Session

    func sessions() -> (PeerSession, PeerSession) {
        let idI = MacId.bytes(Self.idA)!, idR = MacId.bytes(Self.idB)!, c1 = Data(repeating: 1, count: 16), c2 = Data(repeating: 2, count: 16)
        return (PeerSession(key: key, idI: idI, idR: idR, chalI: c1, chalR: c2, initiator: true), PeerSession(key: key, idI: idI, idR: idR, chalI: c1, chalR: c2, initiator: false))
    }

    @Test func sealingRoundTripsInBothDirectionsAndKeepsContentsOffTheWire() throws {
        var (i, r) = sessions()
        let plain = Data("Pixel Buds Pro 2 02:00:5E:10:00:01".utf8)
        let sealed = try i.seal(plain)
        #expect(sealed.count == plain.count + 16 && sealed.range(of: Data("Pixel".utf8)) == nil)
        #expect(r.open(sealed) == plain)
        #expect(i.open(try r.seal(Data("back".utf8))) == Data("back".utf8))
    }

    @Test func tamperReplayReorderAndReflectionAllFail() throws {
        var (i, r) = sessions()
        let f1 = try i.seal(Data("one".utf8))
        let f2 = try i.seal(Data("two".utf8))
        var bad = f1; bad[0] ^= 1
        #expect(r.open(bad) == nil)                               // tamper
        #expect(r.open(f2) == nil)                                // reorder: the counter expects frame 0
        #expect(r.open(f1) == Data("one".utf8))
        #expect(r.open(f1) == nil)                                // replay
        #expect(r.open(f2) == Data("two".utf8))
        var (i2, _) = sessions()
        let own = try i2.seal(Data("mine".utf8))
        #expect(i2.open(own) == nil)                              // reflection: a frame never opens at its own sender
        #expect(r.open(Data(count: 3)) == nil)
    }

    @Test func eachConnectionGetsFreshKeysSoAFrameDoesNotReplayAcrossThem() throws {
        let idI = MacId.bytes(Self.idA)!, idR = MacId.bytes(Self.idB)!
        var s1 = PeerSession(key: key, idI: idI, idR: idR, chalI: Data(repeating: 1, count: 16), chalR: Data(repeating: 2, count: 16), initiator: true)
        var other = PeerSession(key: key, idI: idI, idR: idR, chalI: Data(repeating: 3, count: 16), chalR: Data(repeating: 2, count: 16), initiator: false)
        #expect(other.open(try s1.seal(Data("x".utf8))) == nil)
    }

    @Test func aSealedFrameWithATamperedByteEndsTheHandshakeAsAFailure() {
        let (a, b) = pair()
        let (_, evB) = run(a, b) { m in
            guard m.type == PeerWire.data, m.payload.count > 20 else { return m }
            var p = m.payload; p[3] ^= 0xff
            return PeerMessage(type: m.type, payload: p)
        }
        #expect(evB.contains(.finished(reason: "bad sealed frame", authFailure: true)))
    }
}
