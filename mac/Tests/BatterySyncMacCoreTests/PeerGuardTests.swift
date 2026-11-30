import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct PeerGuardTests {
    // MARK: Listener source filter

    @Test func theListenerAnswersOnlyPrivateLinkLocalAndTailscaleSources() {
        for ok in ["10.1.2.3", "172.16.0.1", "172.31.255.255", "192.168.1.20", "169.254.3.4", "100.64.0.1", "100.127.255.255",
                   "fd7a:115c:a1e0::1", "fc00::5", "fdab:1::2", "fe80::1%en0", "::ffff:192.168.1.5"] {
            #expect(PeerAddressFilter.allows(ok), "\(ok) should be allowed")
        }
        for bad in ["8.8.8.8", "172.15.0.1", "172.32.0.1", "100.63.0.1", "100.128.0.1", "192.169.0.1", "169.253.0.1", "11.0.0.1",
                    "2001:db8::1", "::ffff:8.8.8.8", "not an address", "", "127.0.0.1", "::1"] {
            #expect(!PeerAddressFilter.allows(bad), "\(bad) should be refused")
        }
    }

    @Test func loopbackIsAllowedOnlyForTheIntegrationTest() {
        #expect(!PeerAddressFilter.allows("127.0.0.1") && !PeerAddressFilter.allows("::1"))
        #expect(PeerAddressFilter.allows("127.0.0.1", allowLoopback: true) && PeerAddressFilter.allows("::1", allowLoopback: true))
        #expect(!PeerAddressFilter.allows("8.8.8.8", allowLoopback: true))
    }

    @Test func tailscaleAddressesAreRecognised() {
        #expect(PeerAddressFilter.isTailscale("100.100.1.1") && PeerAddressFilter.isTailscale("fd7a:115c:a1e0::9"))
        #expect(!PeerAddressFilter.isTailscale("192.168.1.2") && !PeerAddressFilter.isTailscale("fd00::1"))
    }

    // MARK: Unauthenticated cap and blocking

    @Test func atMostFourConnectionsMayBeUnauthenticated() {
        let g = PeerConnectionGate()
        #expect((0..<4).allSatisfy { _ in g.tryEnter() })
        #expect(!g.tryEnter())
        g.leave()
        #expect(g.tryEnter() && g.count == 4)
        #expect(PeerConnectionGate.handshakeTimeout == 10)
    }

    final class Clock: @unchecked Sendable { var now = Date(timeIntervalSince1970: 1_800_000_000) }

    @Test func threeFailuresInTenMinutesBlockAnAddressForTenMinutes() {
        let c = Clock()
        let b = PeerFailureBlocker(now: { c.now })
        b.recordFailure("10.0.0.5"); b.recordFailure("10.0.0.5")
        #expect(!b.isBlocked("10.0.0.5"))
        b.recordFailure("10.0.0.5")
        #expect(b.isBlocked("10.0.0.5") && !b.isBlocked("10.0.0.6"))
        c.now.addTimeInterval(599)
        #expect(b.isBlocked("10.0.0.5"))
        c.now.addTimeInterval(2)
        #expect(!b.isBlocked("10.0.0.5"))
    }

    @Test func failuresOutsideTheWindowDoNotAddUpAndASuccessClearsThem() {
        let c = Clock()
        let b = PeerFailureBlocker(now: { c.now })
        b.recordFailure("a"); b.recordFailure("a")
        c.now.addTimeInterval(601)
        b.recordFailure("a")
        #expect(!b.isBlocked("a"))
        b.recordFailure("a"); b.recordSuccess("a"); b.recordFailure("a")
        #expect(!b.isBlocked("a"))
    }

    // MARK: Order and roles

    @Test func transportOrderIsLocalNetworkTailscaleBluetoothAndStickyUntilAWakeOrNetworkChange() {
        let p = PeerTransportPlanner()
        #expect(p.order(for: "x") == [.wifi, .tailscale, .bluetooth])
        p.succeeded(.tailscale, for: "x")
        #expect(p.order(for: "x") == [.tailscale, .wifi, .bluetooth])
        #expect(p.order(for: "y") == [.wifi, .tailscale, .bluetooth])
        p.reset()  // wake or a network change
        #expect(p.order(for: "x") == [.wifi, .tailscale, .bluetooth])
        #expect(PeerTransport.allCases.map(\.timeout) == [3, 5, 10])
    }

    @Test func onlyTheLowerMacIdInitiates() {
        let a = "00000000-0000-4000-8000-00000000000a", b = "00000000-0000-4000-8000-00000000000b"
        #expect(PeerRoles.initiates(ownId: a, peerId: b) && !PeerRoles.initiates(ownId: b, peerId: a))
        #expect(!PeerRoles.initiates(ownId: a, peerId: a))
        #expect(PeerRoles.initiates(ownId: a.uppercased(), peerId: b))
    }

    @Test func peerStoreKeepsTheLastFrameAndTheRoute() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("peer-store-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let id = "00000000-0000-4000-8000-00000000000b"
        let doc = PeerFrameDocument(identity: MacIdentity(id: id, name: "Test Mac B", model: ""), battery: nil, net: PeerNet(tailscaleName: "test-b.example.ts.net", port: 47631), devices: [])
        let s = PeerStore(directory: dir)
        s.recordExchange(id, doc: doc, atMs: 1_800_000_000_000, transport: "Wi-Fi")
        s.update(id, name: "x") { $0.tailscaleOverride = "100.64.0.9" }
        let again = PeerStore(directory: dir).state(for: id)
        #expect(again?.snapshot == doc && again?.port == 47631 && again?.lastTransport == "Wi-Fi")
        #expect(again?.tailscaleHost == "100.64.0.9")
        #expect(PeerStore.peek(directory: dir).count == 1)
        s.remove(id)
        #expect(PeerStore(directory: dir).all().isEmpty)
    }
}
