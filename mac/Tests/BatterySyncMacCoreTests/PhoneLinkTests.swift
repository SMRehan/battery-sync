import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct PhoneLinkTests {
    let v = try! Vectors.load()
    let now: Int64 = 1_795_950_060_000

    func tempDir() -> URL {
        let d = FileManager.default.temporaryDirectory.appendingPathComponent("bs-phone-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    // MARK: Frame and document against the shared vector

    @Test func vectorFrameVerifiesAndDecodes() throws {
        let frame = v.hex("phoneSnapshotFrameUncompressedBody")
        let body = Data(v.str("phoneSnapshotBodyUtf8").utf8)
        #expect(MacProtocol.phoneFrame(key: v.hex("key"), seq: v.int("phoneSnapshotSeq"), sentAtMs: v.int("phoneSnapshotSentAtMs"), body: body) == frame)
        let parsed = try #require(MacProtocol.parsePhoneFrame(frame, key: v.hex("key")))
        #expect(parsed.seq == v.int("phoneSnapshotSeq"))
        let doc = try #require(MacProtocol.phoneDocument(body: parsed.body))
        #expect(doc.v == 1 && doc.phone?.name == "Pixel 8" && doc.phone?.level == 64 && doc.phone?.state == "CHARGING" && doc.phone?.minutesToFull == 42)
        #expect(doc.devices.count == 2 && doc.devices[0].caseLevel == 90 && doc.devices[0].addr == "02:00:5E:10:00:01" && doc.devices[1].src == "watch")
        // gzip bodies decode too.
        #expect(MacProtocol.phoneDocument(body: try Gzip.compress(body)) == doc)
    }

    @Test func relayedDeviceAndPowerFieldsMatchTheVectors() throws {
        let d = try JSONDecoder().decode(PhoneDevice.self, from: Data(v.str("phoneSnapshotRelayedDeviceUtf8").utf8))
        #expect(d.src == "mac" && d.macId == "mini" && d.via == "Mac mini" && d.level == 41 && !d.isMac)
        let b = try JSONDecoder().decode(MacBattery.self, from: Data(v.str("macBatteryPowerUtf8").utf8))
        #expect(b.instantCurrentMa == 2626 && b.powerW == 31.1 && b.adapterW == 65 && b.systemW == 34.7 && b.adapterName == "67W USB-C Power Adapter")
        // The Mac writes the same keys.
        let enc = JSONEncoder(); enc.outputFormatting = [.sortedKeys]
        let keys = try JSONSerialization.jsonObject(with: enc.encode(b)) as! [String: Any]
        #expect(Set(keys.keys) == ["level", "charging", "external", "currentMa", "voltageMv", "instantCurrentMa", "powerW", "adapterW", "adapterName", "systemW"])
    }

    @Test func framesNeverCrossDirections() {
        #expect(MacProtocol.parsePhoneFrame(v.hex("snapshotFrameUncompressedBody"), key: v.hex("key")) == nil)
        #expect(MacProtocol.parseFrame(v.hex("phoneSnapshotFrameUncompressedBody"), key: v.hex("key")) == nil)
        var forced = v.hex("snapshotFrameUncompressedBody"); forced[0] = MacProtocol.phoneFrameType
        #expect(MacProtocol.parsePhoneFrame(forced, key: v.hex("key")) == nil)
        #expect(MacProtocol.parsePhoneFrame(v.hex("phoneSnapshotFrameUncompressedBody"), key: Data(repeating: 1, count: 32)) == nil)
    }

    @Test func longWritesAreReassembled() {
        let a = Data(repeating: 1, count: 200), b = Data(repeating: 2, count: 200), c = Data(repeating: 3, count: 50)
        #expect(MacProtocol.assembleLongWrite([(400, c), (0, a), (200, b)]) == a + b + c)
        #expect(MacProtocol.assembleLongWrite([(0, a), (250, b)]) == nil)                // a hole
        #expect(MacProtocol.assembleLongWrite([(0, a), (200, b), (400, a)]) == nil)      // over 512
    }

    // MARK: Store

    @Test func storeAcceptsNewerSeqsOnlyKeepsItAndLogsIt() throws {
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let key = v.hex("key"), phoneId = Data(repeating: 7, count: 16)
        let frame = try #require(MacProtocol.parsePhoneFrame(v.hex("phoneSnapshotFrameUncompressedBody"), key: key))
        let store = PhoneStore(directory: dir, nowMs: now)
        #expect(store.accept(frame, phoneId: phoneId, nowMs: now) != nil)
        #expect(store.accept(frame, phoneId: phoneId, nowMs: now + 1) == nil)          // replay
        #expect(store.accept(frame, phoneId: Data(repeating: 8, count: 16), nowMs: now + 2) != nil)  // another phone has its own seq
        let reloaded = PhoneStore(directory: dir, nowMs: now)
        #expect(reloaded.document?.phone?.level == 64 && reloaded.receivedAtMs == now + 2)
        #expect(PhoneStore.peek(directory: dir).doc?.devices.count == 2)
        let kinds = reloaded.history.all.map(\.k)
        #expect(kinds.contains("phone") && kinds.filter { $0 == "dev" }.count == 2)
        // The phone's log is its own file: the Mac's history (what HISTORY serves) has none of it.
        #expect(HistoryLog(directory: dir, nowMs: now).count == 0)
        reloaded.forget()
        #expect(PhoneStore(directory: dir, nowMs: now).document == nil)
        #expect(reloaded.accept(frame, phoneId: phoneId, nowMs: now + 3) != nil)     // a re-paired phone starts over
    }

    // MARK: Merge

    func mac(_ level: Int?, at: Int64, left: Int? = nil, caseLevel: Int? = nil, addr: String? = "02:00:5E:10:00:01", name: String = "Buds") -> BtDevice {
        BtDevice(addr: addr, name: name, kind: .earbuds, level: level, left: left, caseLevel: caseLevel, readingAtMs: at, src: "profiler")
    }
    func doc(_ devices: [PhoneDevice]) -> PhoneSnapshotDocument { PhoneSnapshotDocument(phone: nil, devices: devices) }

    @Test func freshestValueWinsPerValueWithTolerance() {
        let p = PhoneDevice(id: "02:00:5E:10:00:01", addr: "02:00:5E:10:00:01", name: "Buds", kind: "EARBUDS", level: 50, state: "CHARGING", left: 50, caseLevel: 70, readingAtMs: now)
        // The Mac's reading is 20 s older: inside the tolerance, the Mac keeps its values, the phone fills the case it lacks.
        let a = PhoneMerge.merge(mac: [mac(80, at: now - 20_000, left: 80)], phone: doc([p]), receivedAtMs: now).merged[0]
        #expect(a.device.level == 80 && a.device.left == 80 && a.device.caseLevel == 70 && a.fromPhone == ["case"] && a.state == nil)
        // 40 s older: the phone's values win.
        let b = PhoneMerge.merge(mac: [mac(80, at: now - 40_000, left: 80)], phone: doc([p]), receivedAtMs: now).merged[0]
        #expect(b.device.level == 50 && b.device.left == 50 && b.fromPhone.contains("level") && b.state == "CHARGING" && b.readingAtMs == now)
        // A phone clock ahead of the Mac's is clamped to when the snapshot arrived.
        var ahead = p; ahead.readingAtMs = now + 3_600_000
        let c = PhoneMerge.merge(mac: [mac(80, at: now - 20_000)], phone: doc([ahead]), receivedAtMs: now).merged[0]
        #expect(c.device.level == 80)
    }

    @Test func matchingAndPhoneOnlyDevices() {
        let byName = PhoneDevice(id: "watchbt:x", name: "buds ", kind: "EARBUDS", level: 40, readingAtMs: now)
        let watch = PhoneDevice(id: "watch", name: "Pixel Watch 3", kind: "WATCH", level: 45, state: "DISCHARGING", connected: true, readingAtMs: now, src: "watch")
        let otherAddr = PhoneDevice(id: "02:00:5E:10:00:09", addr: "02:00:5E:10:00:09", name: "Buds", kind: "EARBUDS", level: 10, readingAtMs: now)
        let r = PhoneMerge.merge(mac: [mac(nil, at: now - 60_000, caseLevel: 90, addr: nil)], phone: doc([byName, watch, otherAddr]), receivedAtMs: now)
        #expect(r.merged.count == 1 && r.merged[0].device.level == 40)        // the Mac had no level: the phone's fills it
        #expect(r.phoneOnly.map(\.device.name) == ["Pixel Watch 3", "Buds"])  // an address that differs is another device
        #expect(r.phoneOnly[0].phoneSource == "watch" && r.phoneOnly[0].device.kind == .watch)
        #expect(PhoneMerge.merge(mac: [mac(70, at: now)], phone: nil, receivedAtMs: nil).merged[0].fromPhone.isEmpty)
    }

    // MARK: Low alerts

    @Test func lowAlertsFireOncePerDischargeAndOnlyForFreshReadings() {
        let a = LowAlerts()
        func item(_ level: Int, charging: Bool = false, at: Int64? = nil) -> LowAlerts.Item {
            .init(key: "w", name: "Watch", level: level, charging: charging, readingAtMs: at ?? now)
        }
        #expect(a.check([item(25)], threshold: 20, nowMs: now).isEmpty)
        #expect(a.check([item(20)], threshold: 20, nowMs: now).count == 1)
        #expect(a.check([item(15)], threshold: 20, nowMs: now).isEmpty)          // already told
        #expect(a.check([item(24)], threshold: 20, nowMs: now).isEmpty)          // not re-armed yet
        #expect(a.check([item(19)], threshold: 20, nowMs: now).isEmpty)
        _ = a.check([item(19, charging: true)], threshold: 20, nowMs: now)      // charging re-arms
        #expect(a.check([item(18)], threshold: 20, nowMs: now).count == 1)
        #expect(LowAlerts().check([item(5, at: now - LowAlerts.maxAgeMs - 1)], threshold: 20, nowMs: now).isEmpty)
    }

    // MARK: Words

    @Test func words() {
        let p = PhoneInfo(name: "Pixel 8", level: 64, state: "CHARGING", tempC: 31.5, healthPct: 96.5, minutesToFull: 42, readingAtMs: now)
        #expect(StatusText.phoneLine(p, readingAtMs: now - 60_000, nowMs: now) == "Charging · full in 42 min · now")
        #expect(StatusText.phoneLine(PhoneInfo(level: 80, state: "NOT_CHARGING"), readingAtMs: now - 600_000, nowMs: now) == "Plugged in · holding at 80% · 10 min ago")
        #expect(StatusText.phoneLine(PhoneInfo(level: 100, state: "FULL"), readingAtMs: now, nowMs: now) == "Full · on charger · now")
        #expect(StatusText.phoneFacts(p) == "Health 96% · 31.5 °C" || StatusText.phoneFacts(p) == "Health 97% · 31.5 °C")
        let watch = ShownDevice(device: BtDevice(name: "Pixel Watch 3", kind: .watch, level: 45, readingAtMs: now - 3 * 3_600_000, src: "phone"),
                                state: "DISCHARGING", readingAtMs: now - 3 * 3_600_000, fromPhone: ["level"], phoneSource: "watch", connected: true)
        #expect(StatusText.deviceLine(watch, nowMs: now) == "via your watch · 3 h ago")
        let merged = ShownDevice(device: BtDevice(name: "Buds", kind: .earbuds, level: 50, left: 50, right: 60, caseLevel: 70, readingAtMs: now, src: "profiler"),
                                 state: nil, readingAtMs: now - 300_000, fromPhone: ["case"], phoneSource: nil, connected: true)
        #expect(StatusText.deviceLine(merged, nowMs: now) == "L 50% · R 60% · Case 70% · partly via your phone · 5 min ago")
    }

    // MARK: Readers

    struct Fixed: BatteryDeviceReader {
        let name: String; let devices: [BtDevice]
        func read() -> [BtDevice] { devices }
    }

    @Test func readersMergeInOrderFirstWins() {
        let a = Fixed(name: "a", devices: [BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", level: 80, readingAtMs: 1, src: "a")])
        let b = Fixed(name: "b", devices: [BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", level: 10, caseLevel: 50, readingAtMs: 1, src: "b"),
                                           BtDevice(name: "Mouse", level: 30, readingAtMs: 1, src: "b")])
        let all = DeviceReaders.readAll([a, b])
        #expect(all.count == 2 && all.first { $0.name == "Buds" }?.level == 80 && all.first { $0.name == "Buds" }?.caseLevel == 50)
    }
}

@Suite struct OtherMacTests {
    let now: Int64 = 1_795_950_060_000

    @Test func otherMacsAndTheirDevicesAreRelayedAndThisMacIsDropped() {
        let doc = PhoneSnapshotDocument(phone: nil, devices: [
            PhoneDevice(id: "mac:mini", name: "Mac mini", kind: "LAPTOP", level: 100, state: "FULL", readingAtMs: now, src: "mac", macId: "mini", via: "Mac mini"),
            PhoneDevice(id: "mac:me", name: "This Mac", kind: "LAPTOP", level: 50, readingAtMs: now, src: "mac", macId: "me", via: "This Mac"),
            PhoneDevice(id: "02:00:5E:10:00:05", addr: "02:00:5E:10:00:05", name: "Trackpad", kind: "OTHER", level: 41, readingAtMs: now, src: "mac", macId: "mini", via: "Mac mini"),
            PhoneDevice(id: "02:00:5E:10:00:01", addr: "02:00:5E:10:00:01", name: "Buds", kind: "EARBUDS", level: 30, readingAtMs: now, src: "mac", macId: "mini", via: "Mac mini"),
            PhoneDevice(id: "02:00:5E:10:00:06", addr: "02:00:5E:10:00:06", name: "Mine", kind: "OTHER", level: 10, readingAtMs: now, src: "mac", macId: "me", via: "This Mac"),
        ])
        let mine = BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, level: 70, readingAtMs: now - 120_000, src: "profiler")
        let r = PhoneMerge.merge(mac: [mine], phone: doc, receivedAtMs: now, ownMacId: "me")
        #expect(r.otherMacs.map(\.device.name) == ["Mac mini"] && r.otherMacs[0].device.kind == .laptop)
        #expect(r.phoneOnly.map(\.device.name) == ["Trackpad"])
        // A device both Macs see: the fresher Mac mini reading wins, and it says where it came from.
        #expect(r.merged[0].device.level == 30 && r.merged[0].via == "Mac mini")
        #expect(StatusText.deviceLine(r.merged[0], nowMs: now) == "partly via Mac mini · now")
        #expect(StatusText.deviceLine(r.phoneOnly[0], nowMs: now) == "via Mac mini · now")
        #expect(StatusText.deviceLine(r.otherMacs[0], nowMs: now) == "Full · on charger · now")
    }
}
