import Foundation
import Testing
@testable import BatterySyncMacCore

/// The Bluetooth fallback's protocol (mac-to-mac-link.md section 5), driven in memory: the central's `PeerBleClient` talks to the
/// peripheral's `PeerBleResponder` through the same four operations CoreBluetooth would carry.
@Suite struct PeerBleTests {
    static let idA = "00000000-0000-4000-8000-00000000000a"
    static let idB = "00000000-0000-4000-8000-00000000000b"
    static let key = Data((0..<32).map { UInt8(($0 * 11 + 1) % 256) })

    final class MemoryLink: PeerBleLink, @unchecked Sendable {
        let responder: PeerBleResponder
        let central = UUID()
        var sizes: [Int] = []
        var wroteDataRejected = false
        init(_ r: PeerBleResponder) { responder = r }
        struct Refused: Error {}
        func writeHello(_ v: Data) async throws { sizes.append(v.count); if !responder.writeHello(central: central, value: v) { throw Refused() } }
        func readHello() async throws -> Data { let d = responder.readHello(central: central); sizes.append(d.count); return d }
        func writeData(_ v: Data) async throws { sizes.append(v.count); if !responder.writeData(central: central, value: v) { wroteDataRejected = true; throw Refused() } }
        func readData() async throws -> Data { let d = responder.readData(central: central); sizes.append(d.count); return d }
    }

    static func frame(id: String, name: String, devices: Int) -> () -> Data? {
        let ds = (0..<devices).map { PeerDevice(addr: String(format: "02:00:5E:10:00:%02X", $0), name: "Test Device Number \($0)", level: 50, readingAtMs: 1_800_000_000_000 - Int64($0) * 1000, src: "profiler", connected: true, vid: 100 + $0, pid: 9) }
        let doc = PeerFrameDocument(identity: MacIdentity(id: id, name: name, model: "Mac15,6"), battery: MacBattery(level: 70, charging: false, external: false, healthPct: 94, cycles: 200), net: PeerNet(tailscaleName: "test.example.ts.net", port: 47630), devices: ds)
        return { try? PeerFrameCodec.encode(doc, maxSealed: PeerBleLimits.maxSealed) }
    }

    func setup(keyB: Data? = key, devicesA: Int = 40, devicesB: Int = 2) -> (MemoryLink, MemoryPeerKeyStore, MemoryPeerKeyStore, Box) {
        let ka = MemoryPeerKeyStore(), kb = MemoryPeerKeyStore()
        ka.save(macId: Self.idB, name: "Test Mac B", key: Self.key)
        if let keyB { kb.save(macId: Self.idA, name: "Test Mac A", key: keyB) }
        let box = Box()
        let responder = PeerBleResponder(ownMacId: { Self.idB }, keys: kb, frame: Self.frame(id: Self.idB, name: "Test Mac B", devices: devicesB))
        responder.onData = { d, id in box.responderGot = (PeerFrameCodec.decode(d), id) }
        return (MemoryLink(responder), ka, kb, box)
    }
    final class Box: @unchecked Sendable { var responderGot: (PeerFrameDocument?, String)?; var initiatorGot: PeerFrameDocument? }

    @Test func aPairedPeerExchangesSealedFramesOverTheTwoCharacteristicsWithinFiveHundredTwelveBytes() async throws {
        let (link, ka, _, box) = setup()
        let r = await PeerBleClient.exchange(link: link, ownMacId: Self.idA, peerId: Self.idB, keys: ka, frame: Self.frame(id: Self.idA, name: "Test Mac A", devices: 40),
                                             onData: { d, id in box.initiatorGot = PeerFrameCodec.decode(d); return id == Self.idB && box.initiatorGot != nil })
        #expect(r == .success)
        #expect(box.initiatorGot?.mac.name == "Test Mac B")
        #expect(box.responderGot?.1 == Self.idA && box.responderGot?.0?.mac.battery?.level == 70)
        #expect((box.responderGot?.0?.devices.count ?? 99) < 40)       // the oldest readings went first to fit
        #expect(box.responderGot?.0?.mac.battery != nil)                // the Mac's own battery always stays
        #expect(link.sizes.allSatisfy { $0 <= PeerBleLimits.maxValue })
    }

    @Test func aResponderWithoutTheKeyAnswersNotPaired() async {
        let (link, ka, _, box) = setup(keyB: nil)
        let r = await PeerBleClient.exchange(link: link, ownMacId: Self.idA, peerId: Self.idB, keys: ka, frame: { Data("x".utf8) }, onData: { _, _ in true })
        #expect(r == .notPaired && box.responderGot == nil && ka.contains(Self.idB))
    }

    @Test func aWrongKeyFailsTheProofBeforeAnyDataMoves() async {
        let (link, ka, _, box) = setup(keyB: Data(repeating: 4, count: 32))
        let r = await PeerBleClient.exchange(link: link, ownMacId: Self.idA, peerId: Self.idB, keys: ka, frame: { Data("x".utf8) }, onData: { _, _ in true })
        #expect(r == .authFailed && box.responderGot == nil && !link.wroteDataRejected)
    }

    @Test func dataBeforeTheProofsIsRefusedAndThePhoneStoreIsNeverConsulted() {
        let kb = MemoryPeerKeyStore()
        let phones = MemoryKeyStore()
        phones.save(phoneId: MacId.bytes(Self.idA)!, key: Self.key)   // a phone key under the same id
        kb.save(macId: Self.idA, name: "A", key: Self.key)
        let responder = PeerBleResponder(ownMacId: { Self.idB }, keys: kb, frame: { Data("x".utf8) })
        let c = UUID()
        #expect(!responder.writeData(central: c, value: PeerWire.encode(type: PeerWire.data, Data(repeating: 1, count: 40))))
        // With no peer key at all, a phone key does not help: NOT_PAIRED.
        let none = PeerBleResponder(ownMacId: { Self.idB }, keys: MemoryPeerKeyStore(), frame: { nil })
        #expect(none.writeHello(central: c, value: PeerWire.encode(type: PeerWire.hello, MacId.bytes(Self.idA)! + Data(count: 16))))
        #expect(PeerWire.decodeAll(none.readHello(central: c)) == [PeerMessage(type: PeerWire.notPaired)])
        #expect(phones.key(for: MacId.bytes(Self.idA)!) == Self.key)
    }

    @Test func malformedValuesAreRefused() {
        let r = PeerBleResponder(ownMacId: { Self.idB }, keys: MemoryPeerKeyStore(), frame: { nil })
        #expect(!r.writeHello(central: UUID(), value: Data([1, 2, 3])))
        #expect(!r.writeHello(central: UUID(), value: Data()))
        #expect(r.readHello(central: UUID()).isEmpty && r.readData(central: UUID()).isEmpty)
    }
}
