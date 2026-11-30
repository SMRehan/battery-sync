import Foundation
import Testing
@testable import BatterySyncMacCore

/// Identity, joins and display-only peer rows (mac-to-mac-link.md section 7). Names and ids are placeholders.
@Suite struct PeerMergeTests {
    static let ownId = "00000000-0000-4000-8000-00000000000a"
    static let peerId = "00000000-0000-4000-8000-00000000000b"
    static let now: Int64 = 1_800_000_000_000

    static func battery(_ level: Int = 70) -> MacBattery { MacBattery(level: level, charging: false, external: false, healthPct: 94, cycles: 212) }

    static func peer(_ devices: [PeerDevice], at: Int64 = now, id: String = peerId, name: String = "Test Mac B", battery level: Int = 70) -> PeerSnapshot {
        let doc = PeerFrameDocument(identity: MacIdentity(id: id, name: name, model: ""), battery: battery(level), net: nil, devices: devices)
        return PeerSnapshot(macId: id, name: name, doc: doc, receivedAtMs: at, transport: "Wi-Fi")
    }

    static func k6(at: Int64 = now, connected: Bool = true, level: Int = 69) -> PeerDevice {
        PeerDevice(name: "Test Keyboard", kind: "OTHER", minorType: "Keyboard", level: level, readingAtMs: at, src: "accessory", connected: connected, vid: 1452, pid: 591)
    }

    static func build(own: [BtDevice] = [], phone: PhoneSnapshotDocument? = nil, peers: [PeerSnapshot], phoneAt: Int64? = nil) -> DisplayModel {
        PeerMerge.build(own: own, phone: phone, phoneReceivedAtMs: phoneAt ?? now, ownMacId: ownId, peers: peers, nowMs: now)
    }

    // MARK: Identity

    @Test func identityIsAddressElseMacdevInThePhonesForm() {
        #expect(PeerIdentity.key(addr: "aa-00-00-00-00-01", name: "X", kind: "OTHER") == "bt:AA:00:00:00:00:01")
        #expect(PeerIdentity.key(addr: nil, name: " Magic Keyboard ", kind: "other") == "macdev:magic keyboard|OTHER")
    }

    @Test func frameRoundTripsAndFitsTheBleLimitKeepingTheMacBattery() throws {
        let devices = (0..<30).map { PeerDevice(addr: String(format: "02:00:5E:10:00:%02X", $0), name: "Test Device Number \($0)", level: $0, readingAtMs: Self.now - Int64($0) * 1000, src: "profiler", connected: true, vid: 100 + $0, pid: 7) }
        let doc = PeerFrameDocument(identity: MacIdentity(id: Self.ownId, name: "Test Mac A", model: "Mac15,6"), battery: Self.battery(), net: PeerNet(tailscaleName: "test-a.example.ts.net", port: 47630), devices: devices)
        let full = try PeerFrameCodec.encode(doc)
        #expect(PeerFrameCodec.decode(full) == doc)
        let ble = try PeerFrameCodec.encode(doc, maxSealed: PeerFrameCodec.bleSealedLimit)
        #expect(ble.count + PeerFrameCodec.tagLength <= PeerFrameCodec.bleSealedLimit)
        let back = try #require(PeerFrameCodec.decode(ble))
        #expect(back.mac.battery == Self.battery())
        #expect(back.devices.count < devices.count)
        #expect(back.devices.first?.readingAtMs == devices.first?.readingAtMs)  // the oldest readings go first
    }

    // MARK: Joins

    @Test func sameAddressJoinsAndTheFreshestValueWinsWithOwnOnATie() {
        let own = [BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, level: 80, caseLevel: nil, readingAtMs: Self.now - 10_000, src: "profiler")]
        let theirs = PeerDevice(addr: "02-00-5e-10-00-01", name: "Buds", kind: "EARBUDS", level: 60, caseLevel: 90, readingAtMs: Self.now, src: "profiler", connected: true)
        let m = Self.build(own: own, peers: [Self.peer([theirs])])
        #expect(m.shown.count == 1)
        #expect(m.shown[0].device.level == 80)       // 10 s newer is within the 30 s tolerance: own wins
        #expect(m.shown[0].device.caseLevel == 90)   // the peer fills what this Mac lacks
        #expect(m.shown[0].via == "Test Mac B")
        #expect(m.sections[0].devices.isEmpty)       // joined, not listed twice

        let old = [BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, level: 80, readingAtMs: Self.now - 120_000, src: "profiler")]
        let m2 = Self.build(own: old, peers: [Self.peer([theirs])])
        #expect(m2.shown[0].device.level == 60)      // more than 30 s newer: the peer wins
    }

    @Test func peerReadingTimesAreClampedToTheReceiveTime() {
        let own = [BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, level: 80, readingAtMs: Self.now - 60_000, src: "profiler")]
        let future = PeerDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: "EARBUDS", level: 50, readingAtMs: Self.now + 86_400_000, connected: true)
        let m = Self.build(own: own, peers: [Self.peer([future], at: Self.now - 40_000)])
        // clamped to now-40 s: 20 s newer than own, inside the tolerance
        #expect(m.shown[0].device.level == 80)
    }

    @Test func addressLessPeerRowJoinsAnAddressRowOnlyWhenVidPidAndNameAllMatch() {
        func own(vid: Int?, pid: Int?, name: String = "Test Keyboard") -> [BtDevice] {
            [BtDevice(addr: "02:00:5E:10:00:09", name: name, kind: .other, level: 40, readingAtMs: Self.now - 200_000, src: "profiler", minorType: "Keyboard", vendorId: vid, productId: pid)]
        }
        let all = Self.build(own: own(vid: 1452, pid: 591), peers: [Self.peer([Self.k6()])])
        #expect(all.shown[0].device.level == 69 && all.sections[0].devices.isEmpty)
        for o in [own(vid: 1452, pid: 592), own(vid: nil, pid: nil), own(vid: 1452, pid: 591, name: "Other Keyboard")] {
            let m = Self.build(own: o, peers: [Self.peer([Self.k6()])])
            #expect(m.shown[0].device.level == 40)
            #expect(m.sections[0].devices.count == 1)
        }
    }

    @Test func twoIdenticalAddressLessKeyboardsOnTwoMacsNeverJoin() {
        let mine = [BtDevice(name: "Test Keyboard", kind: .other, level: 55, readingAtMs: Self.now, src: "accessory", minorType: "Keyboard")]
        let m = Self.build(own: mine, peers: [Self.peer([Self.k6(connected: true)])])
        #expect(m.shown.count == 1 && m.shown[0].device.level == 55 && m.shown[0].fromPhone.isEmpty)
        #expect(m.sections[0].devices.count == 1)
        #expect(m.sections[0].devices[0].shown.device.level == 69)
    }

    @Test func aDisconnectedAddressLessRowJoinsTheSameDeviceHere() {
        let mine = [BtDevice(name: "Test Keyboard", kind: .other, level: 55, readingAtMs: Self.now, src: "accessory")]
        let m = Self.build(own: mine, peers: [Self.peer([Self.k6(connected: false)])])
        #expect(m.sections[0].devices.isEmpty)
    }

    @Test func aDeviceOnlyThePeerSeesShowsUnderThatMacAsOnIt() {
        let tz = TimeZone(identifier: "UTC")!
        let at = Self.now - 5 * 60_000
        let m = Self.build(peers: [Self.peer([Self.k6(at: at)])])
        let row = m.sections[0].devices[0]
        #expect(!row.stale && row.onMac == "Test Mac B")
        let line = PeerText.deviceLine(row, nowMs: Self.now, timeZone: tz)
        #expect(line == "\(PeerText.clock(at, timeZone: tz)) · on Test Mac B")
        let old = Self.build(peers: [Self.peer([Self.k6(at: Self.now - 2 * 3_600_000)])]).sections[0].devices[0]
        #expect(old.stale)
        #expect(PeerText.deviceLine(old, nowMs: Self.now, timeZone: tz) == "2 h ago · on Test Mac B")
    }

    // MARK: Relay and direct

    static func relayDoc(at: Int64, level: Int = 66, macId: String = peerId) -> PhoneSnapshotDocument {
        PhoneSnapshotDocument(phone: nil, devices: [
            PhoneDevice(id: "mac:\(macId)", name: "Test Mac B", kind: "LAPTOP", level: 90, readingAtMs: at, src: "mac", macId: macId, via: "Test Mac B"),
            PhoneDevice(id: "macdev:test keyboard|OTHER", name: "Test Keyboard", kind: "OTHER", level: level, readingAtMs: at, src: "mac", macId: macId, via: "Test Mac B"),
        ])
    }

    @Test func aDirectRowReplacesTheRelayWhenAtLeastAsFresh() {
        let m = Self.build(phone: Self.relayDoc(at: Self.now - 60_000), peers: [Self.peer([Self.k6(at: Self.now - 60_000)])])
        #expect(m.phoneOnly.isEmpty && m.otherMacs.isEmpty)
        #expect(m.sections[0].devices.count == 1 && m.sections[0].battery != nil)
    }

    @Test func aFresherRelayStaysAndTheDirectRowStepsAside() {
        let phoneAt = Self.now - 5_000
        let m = Self.build(phone: Self.relayDoc(at: phoneAt), peers: [Self.peer([Self.k6(at: Self.now - 600_000)], at: Self.now - 600_000)], phoneAt: phoneAt)
        #expect(m.phoneOnly.count == 1 && m.phoneOnly[0].device.level == 66)
        #expect(m.otherMacs.count == 1)
        #expect(m.sections[0].devices.isEmpty && m.sections[0].battery == nil)
    }

    @Test func relayedRowsOfAMacThatIsNotAPeerStay() {
        let other = "00000000-0000-4000-8000-00000000000c"
        let m = Self.build(phone: Self.relayDoc(at: Self.now, macId: other), peers: [Self.peer([])])
        #expect(m.phoneOnly.count == 1 && m.otherMacs.count == 1)
    }

    // MARK: Loop guard

    @Test func rowsFromThisMacOrAnotherMacOrForeignSourcesAreDropped() {
        let looped = PeerDevice(name: "Looped", level: 10, readingAtMs: Self.now, src: "profiler", connected: true, origin: Self.ownId)
        let other = PeerDevice(name: "Third Mac Thing", level: 10, readingAtMs: Self.now, src: "profiler", connected: true, origin: "00000000-0000-4000-8000-00000000000c")
        let fromPhone = PeerDevice(name: "Phone Thing", level: 10, readingAtMs: Self.now, src: "phone", connected: true)
        let relay = PeerDevice(name: "Relayed Thing", level: 10, readingAtMs: Self.now, src: "mac", connected: true)
        let ok = PeerDevice(name: "Fine", level: 10, readingAtMs: Self.now, src: "profiler", connected: true)
        let m = Self.build(peers: [Self.peer([looped, other, fromPhone, relay, ok])])
        #expect(m.sections[0].devices.map(\.shown.device.name) == ["Fine"])
    }

    @Test func aFrameNotFromTheAuthenticatedPeerOrFromThisMacIsDropped() {
        var wrong = Self.peer([Self.k6()])
        wrong.doc.mac.id = "00000000-0000-4000-8000-00000000000c"
        #expect(Self.build(peers: [wrong]).sections.isEmpty)
        let me = Self.peer([Self.k6()], id: Self.ownId)
        #expect(Self.build(peers: [me]).sections.isEmpty)
    }

    // MARK: Display only

    @Test func peerRowsNeverReachHistoryTheSnapshotOrTheAlerts() throws {
        let own = [BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, level: 80, readingAtMs: Self.now, src: "profiler")]
        let low = PeerDevice(addr: "02:00:5E:10:00:77", name: "Peer Mouse", kind: "OTHER", minorType: "Mouse", level: 3, readingAtMs: Self.now, src: "profiler", connected: true)
        let history = HistoryLog(directory: nil, nowMs: Self.now)
        let state = AppState(directory: FileManager.default.temporaryDirectory.appendingPathComponent("peer-merge-\(UUID().uuidString)"))
        let snapshots = SnapshotService(identity: MacIdentity(id: Self.ownId, name: "Test Mac A", model: ""), state: state)
        snapshots.update(devices: own)
        history.recordDevices(own, atMs: Self.now)
        let before = history.count

        let m = Self.build(own: own, peers: [Self.peer([low])])
        #expect(m.sections[0].devices.count == 1)
        // The app records history and the phone's snapshot from `own` alone; nothing a peer sent is in either.
        #expect(history.count == before)
        #expect(snapshots.document().devices.map(\.name) == ["Buds"])
        let json = String(decoding: try snapshots.document().jsonData(), as: UTF8.self)
        #expect(!json.contains("Peer Mouse"))
        // The alert candidates exclude peer sections (and the peer's low mouse).
        #expect(!m.alertRows.contains { $0.device.name == "Peer Mouse" || $0.device.name == "Test Mac B" })
        #expect(m.widgetRows.contains { $0.device.name == "Peer Mouse" && $0.via == "Test Mac B" })
    }
}
