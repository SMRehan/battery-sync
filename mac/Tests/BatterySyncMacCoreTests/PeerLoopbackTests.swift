import Foundation
import Network
import Testing
@testable import BatterySyncMacCore

/// Two instances of the link on this Mac, with separate data folders, talking real TCP over loopback (mac-to-mac-link.md section 11).
/// Bonjour, the timers and the Tailscale lookup are off; the loopback source is allowed for these tests only.
struct LoopbackMac {
    let id: String, name: String
    let keys = MemoryPeerKeyStore()
    let dir: URL
    let store: PeerStore
    let service: PeerLinkService
    let own: [BtDevice]
    let battery: MacBattery
    static let now = Int64(Date().timeIntervalSince1970 * 1000)

    init(id: String, name: String, own: [BtDevice], level: Int) {
        self.id = id; self.name = name; self.own = own
        battery = MacBattery(level: level, charging: false, external: false, healthPct: 94, cycles: 212)
        dir = FileManager.default.temporaryDirectory.appendingPathComponent("peer-loopback-\(UUID().uuidString)", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        store = PeerStore(directory: dir)
        var c = PeerLinkService.Config()
        c.port = 0; c.bonjour = false; c.allowLoopback = true; c.autoSchedule = false; c.lookUpTailscaleName = false
        let (b, d) = (battery, own)
        service = PeerLinkService(identity: { MacIdentity(id: id, name: name, model: "") }, keys: keys, store: store, config: c, frameSource: { (b, d) })
    }

    var endpoint: NWEndpoint { .hostPort(host: "127.0.0.1", port: NWEndpoint.Port(rawValue: UInt16(service.listeningPort))!) }

    func display(of other: LoopbackMac? = nil) -> DisplayModel {
        PeerMerge.build(own: own, phone: nil, phoneReceivedAtMs: nil, ownMacId: id, peers: store.snapshots(), nowMs: Self.now)
    }

    func cleanUp() { service.stop(); try? FileManager.default.removeItem(at: dir) }
}

func waitUntil(_ seconds: Double = 5, _ cond: () -> Bool) async -> Bool {
    let end = Date().addingTimeInterval(seconds)
    while Date() < end { if cond() { return true }; try? await Task.sleep(nanoseconds: 20_000_000) }
    return cond()
}

@Suite(.serialized) struct PeerLoopbackTests {
    static let idA = "00000000-0000-4000-8000-00000000000a"  // lower: initiates
    static let idB = "00000000-0000-4000-8000-00000000000b"
    static let testKey = Data((0..<32).map { UInt8(($0 * 5 + 3) % 256) })  // test-only fixed key, never a real one

    static func k6(_ level: Int = 69) -> BtDevice {
        BtDevice(name: "Test Keyboard", kind: .other, level: level, readingAtMs: LoopbackMac.now - 60_000, src: "accessory", minorType: "Keyboard", vendorId: 1452, productId: 591)
    }
    static func mouse() -> BtDevice {
        BtDevice(addr: "02:00:5E:10:00:09", name: "Test Mouse", kind: .other, level: 41, readingAtMs: LoopbackMac.now - 30_000, src: "profiler", minorType: "Mouse")
    }

    func pairedMacs(keyB: Data = PeerLoopbackTests.testKey) async -> (LoopbackMac, LoopbackMac) {
        let a = LoopbackMac(id: Self.idA, name: "Test Mac A", own: [Self.k6()], level: 81)
        let b = LoopbackMac(id: Self.idB, name: "Test Mac B", own: [Self.mouse()], level: 55)
        a.keys.save(macId: Self.idB, name: "Test Mac B", key: Self.testKey)
        b.keys.save(macId: Self.idA, name: "Test Mac A", key: keyB)
        a.service.start(); b.service.start()
        _ = await waitUntil { a.service.listeningPort != 0 && b.service.listeningPort != 0 }
        a.service.testEndpoints = [Self.idB: [b.endpoint]]
        return (a, b)
    }

    @Test func twoInstancesExchangeFramesOverLoopbackAndListEachOther() async throws {
        let (a, b) = await pairedMacs()
        defer { a.cleanUp(); b.cleanUp() }
        #expect(await a.service.exchange(with: Self.idB) == .success)
        #expect(await waitUntil { b.store.state(for: Self.idA)?.snapshot != nil })

        // A lists B's battery and the mouse B reads; B lists A's battery and the K6 as "on Test Mac A".
        let onA = a.display(), onB = b.display()
        #expect(onA.sections.count == 1 && onA.sections[0].name == "Test Mac B" && onA.sections[0].battery?.device.level == 55)
        #expect(onA.sections[0].devices.map(\.shown.device.name) == ["Test Mouse"])
        #expect(onB.sections.count == 1 && onB.sections[0].name == "Test Mac A" && onB.sections[0].battery?.device.level == 81)
        let k6 = try #require(onB.sections[0].devices.first)
        #expect(k6.shown.device.name == "Test Keyboard" && k6.shown.device.level == 69 && k6.onMac == "Test Mac A")
        let line = PeerText.deviceLine(k6, nowMs: LoopbackMac.now)
        #expect(line.hasSuffix("on Test Mac A"))
        print("loopback: Test Mac B lists \(k6.shown.device.name) · \(k6.shown.device.level ?? 0)% · \(line)")
        // Each Mac's own list is untouched by the other's devices (display-only).
        #expect(onA.shown.map(\.device.name) == ["Test Keyboard"] && onB.shown.map(\.device.name) == ["Test Mouse"])
        // The route is learned from the frame (`net.port`) and the link says how it went.
        #expect(a.store.state(for: Self.idB)?.port == b.service.listeningPort)
        #expect(a.store.state(for: Self.idB)?.lastTransport == "Wi-Fi")
    }

    @Test func aMacWithADifferentKeyFailsTheProofAndNothingIsStoredOrSent() async {
        let (a, b) = await pairedMacs(keyB: Data(repeating: 9, count: 32))
        defer { a.cleanUp(); b.cleanUp() }
        #expect(await a.service.exchange(with: Self.idB) == .authFailed)
        #expect(a.store.state(for: Self.idB)?.snapshot == nil && b.store.state(for: Self.idA)?.snapshot == nil)
        #expect(a.store.state(for: Self.idB)?.cantVerifyAtMs != nil)
    }

    @Test func aResponderWithoutTheKeyAnswersNotPairedOnTheDirectRouteAndNothingIsDeleted() async {
        let (a, b) = await pairedMacs()
        defer { a.cleanUp(); b.cleanUp() }
        b.keys.remove(macId: Self.idA)
        // Over the local network a NOT_PAIRED only means "some other Mac"; the direct (Tailscale-style) route sets the hint.
        a.service.testEndpoints = [:]
        a.store.update(Self.idB, name: "Test Mac B") { $0.tailscaleOverride = "127.0.0.1"; $0.port = b.service.listeningPort }
        #expect(await a.service.exchange(with: Self.idB) == .notPaired)
        #expect(await waitUntil { a.store.state(for: Self.idB)?.hint != nil })
        #expect(a.store.state(for: Self.idB)?.hint == "Test Mac B doesn't know this Mac; pair again")
        #expect(a.keys.contains(Self.idB))
    }

    @Test func theTailscaleRouteIsTriedWhenTheLocalNetworkHasNothing() async {
        let (a, b) = await pairedMacs()
        defer { a.cleanUp(); b.cleanUp() }
        a.service.testEndpoints = [:]
        a.store.update(Self.idB, name: "Test Mac B") { $0.tailscaleOverride = "127.0.0.1"; $0.port = b.service.listeningPort }
        #expect(await a.service.exchange(with: Self.idB) == .success)
        #expect(a.store.state(for: Self.idB)?.lastTransport == "Tailscale")
    }

    /// A caller that knows B's id for it but not the key: sends HELLO, then a made-up PROOF. Returns whether B answered at all.
    func badCaller(to b: LoopbackMac) async -> (answered: Bool, closed: Bool) {
        final class Box: @unchecked Sendable { var messages: [PeerMessage] = []; var closed = false }
        let box = Box()
        let q = DispatchQueue(label: "bad-caller")
        let conn = makePeerConnection(to: b.endpoint, queue: q)
        conn.onMessage = { m in box.messages.append(m); if m.type == PeerWire.proof { conn.send(PeerMessage(type: PeerWire.proof, payload: Data(repeating: 0, count: 32))) } }
        conn.onClose = { _ in box.closed = true }
        conn.onReady = { conn.send(PeerMessage(type: PeerWire.hello, payload: MacId.bytes(Self.idA)! + Data(repeating: 7, count: 16))) }
        conn.start()
        _ = await waitUntil(2) { box.closed }
        conn.cancel()
        return (!box.messages.isEmpty, box.closed)
    }

    @Test func threeBadProofsBlockTheCallerAddressAndTheListenerThenAnswersNothing() async {
        let (a, b) = await pairedMacs()
        defer { a.cleanUp(); b.cleanUp() }
        for _ in 0..<3 { #expect(await badCaller(to: b).answered) }  // each gets HELLO and PROOF, then fails its own proof
        let blocked = await badCaller(to: b)
        #expect(!blocked.answered && blocked.closed)
        // The real peer from the same (loopback) address is blocked too, as the spec says of an address.
        #expect(await a.service.exchange(with: Self.idB) == .unreachable)
    }

    // MARK: Pairing over TCP

    @Test func pairingOverTcpNeedsTheWindowOnBothMacsAndEndsWithTheSameKey() async throws {
        let a = LoopbackMac(id: Self.idA, name: "Test Mac A", own: [], level: 80)
        let b = LoopbackMac(id: Self.idB, name: "Test Mac B", own: [], level: 60)
        defer { a.cleanUp(); b.cleanUp() }
        a.service.start(); b.service.start()
        _ = await waitUntil { a.service.listeningPort != 0 && b.service.listeningPort != 0 }
        let port = UInt16(b.service.listeningPort)

        // B's window is closed: it answers nothing.
        a.service.openPairingWindow()
        _ = await waitUntil { a.service.status().pairingOpen }
        a.service.startPairing(host: "127.0.0.1", port: port)
        _ = await waitUntil(1) { a.service.status().pairing != nil }
        #expect(a.service.status().pairing == nil)
        _ = await waitUntil { a.service.status().lastPairingMessage != nil }
        #expect(a.keys.all().isEmpty && b.keys.all().isEmpty)

        // Both windows open.
        b.service.openPairingWindow()
        _ = await waitUntil { b.service.status().pairingOpen }
        a.service.startPairing(host: "127.0.0.1", port: port)
        #expect(await waitUntil { a.service.status().pairing != nil && b.service.status().pairing != nil })
        let ca = try #require(a.service.status().pairing), cb = try #require(b.service.status().pairing)
        #expect(ca.code == cb.code && ca.peerName == "Test Mac B" && cb.peerName == "Test Mac A")
        a.service.confirmPairing()
        b.service.confirmPairing()
        #expect(await waitUntil { a.keys.contains(Self.idB) && b.keys.contains(Self.idA) })
        #expect(a.keys.key(for: Self.idB) == b.keys.key(for: Self.idA))
        #expect(a.keys.record(for: Self.idB)?.name == "Test Mac B" && b.keys.record(for: Self.idA)?.name == "Test Mac A")
        #expect(await waitUntil { !a.service.status().pairingOpen && !b.service.status().pairingOpen })  // the window closes after a pairing
    }

    @Test func pairingIsRefusedWhenAKeyAlreadyExistsUnlessPairAgainWasChosen() async throws {
        let a = LoopbackMac(id: Self.idA, name: "Test Mac A", own: [], level: 80)
        let b = LoopbackMac(id: Self.idB, name: "Test Mac B", own: [], level: 60)
        defer { a.cleanUp(); b.cleanUp() }
        b.keys.save(macId: Self.idA, name: "Test Mac A", key: Self.testKey)
        a.service.start(); b.service.start()
        _ = await waitUntil { a.service.listeningPort != 0 && b.service.listeningPort != 0 }
        a.service.openPairingWindow(); b.service.openPairingWindow()
        _ = await waitUntil { a.service.status().pairingOpen && b.service.status().pairingOpen }
        a.service.startPairing(host: "127.0.0.1", port: UInt16(b.service.listeningPort))
        _ = await waitUntil { a.service.status().lastPairingMessage != nil }
        #expect(b.keys.key(for: Self.idA) == Self.testKey)  // untouched
        #expect(a.keys.all().isEmpty)
    }
}
