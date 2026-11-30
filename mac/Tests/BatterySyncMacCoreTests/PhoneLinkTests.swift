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

// MARK: Multi-part snapshots and the dedupe rules of section 4c

@Suite struct PhonePartsTests {
    let v = try! Vectors.load()
    let now: Int64 = 1_795_950_060_000
    let key = Data((0..<32).map { UInt8($0) })
    let phoneId = Data(repeating: 7, count: 16)

    func tempDir() -> URL {
        let d = FileManager.default.temporaryDirectory.appendingPathComponent("bs-parts-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    func frames(_ n: Int, seq: UInt64 = 1_000) throws -> [Data] {
        try PhoneFixture.frames(key: key, seq: seq, sentAtMs: seq, phone: PhoneInfo(name: "Pixel 8", level: 64), devices: PhoneFixture.devices(count: n, nowMs: now))
    }

    /// What the server does with one write.
    @discardableResult
    func receive(_ f: Data, _ store: PhoneStore, at: Int64? = nil, key k: Data? = nil) -> PhoneSnapshotDocument? {
        let k = k ?? key, at = at ?? now
        if f.first == MacProtocol.phonePartType {
            guard let p = MacProtocol.parsePhonePart(f, key: k) else { return nil }
            return store.accept(part: p, phoneId: phoneId, nowMs: at)
        }
        guard let p = MacProtocol.parsePhoneFrame(f, key: k) else { return nil }
        return store.accept(p, phoneId: phoneId, nowMs: at)
    }

    // MARK: Vectors

    @Test func vectorFramesMatchAndApplyTogether() throws {
        let seq = v.int("phonePartsSeq"), sent = v.int("phonePartsSentAtMs")
        let b0 = Data(v.str("phonePartsBody0Utf8").utf8), b1 = Data(v.str("phonePartsBody1Utf8").utf8)
        let f0 = v.hex("phonePartsFrame0UncompressedBody"), f1 = v.hex("phonePartsFrame1UncompressedBody")
        #expect(MacProtocol.phoneFrame(key: v.hex("key"), seq: seq, sentAtMs: sent, body: b0) == f0)
        #expect(MacProtocol.phonePart(key: v.hex("key"), seq: seq, sentAtMs: sent, index: 1, count: 2, body: b1) == f1)
        let part = try #require(MacProtocol.parsePhonePart(f1, key: v.hex("key")))
        #expect(part.seq == seq && part.index == 1 && part.count == 2)
        let f0parsed = try #require(MacProtocol.parsePhoneFrame(f0, key: v.hex("key")))
        let head = try #require(MacProtocol.phoneDocument(body: f0parsed.body))
        #expect(head.parts == 2 && head.devices.count == 1)
        let tail = try #require(MacProtocol.phoneDocument(body: part.body))
        #expect(tail.devices[0].vid == 1452 && tail.devices[0].pid == 591 && tail.devices[0].macdevKey == "macdev:keychron k6|OTHER")
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let store = PhoneStore(directory: dir, nowMs: now)
        #expect(store.accept(part: part, phoneId: phoneId, nowMs: now) == nil)           // part 1 first: waiting
        let done = try #require(store.accept(f0parsed, phoneId: phoneId, nowMs: now + 1))
        #expect(done.devices.map(\.name) == ["Pixel Buds Pro 2", "Keychron K6"] && done.parts == nil && done.phone?.name == "Pixel 8")
    }

    // MARK: Reassembly

    @Test func twentyFiveDevicesNeedEveryPartAndApplyOnce() throws {
        let fs = try frames(25)
        #expect(fs.count >= 2 && fs.allSatisfy { $0.count <= 512 })
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let store = PhoneStore(directory: dir, nowMs: now)
        for f in fs.dropLast() { #expect(receive(f, store) == nil) }
        #expect(store.document == nil && store.pendingCount(phoneId: phoneId) == 1)      // nothing shown from a partial set
        let doc = try #require(receive(fs.last!, store))
        #expect(doc.devices.count == 25 && Set(doc.devices.map(\.id)).count == 25 && doc.phone?.name == "Pixel 8")
        #expect(store.document == doc && store.pendingCount(phoneId: phoneId) == 0)
        #expect(PhoneStore(directory: dir, nowMs: now).document?.devices.count == 25)
    }

    @Test func partsInAnyOrderGiveTheSameSnapshot() throws {
        let fs = try frames(25)
        var results: [PhoneSnapshotDocument] = []
        for order in [fs, fs.reversed(), [fs[1], fs[0]] + fs.dropFirst(2)] {
            let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
            let store = PhoneStore(directory: dir, nowMs: now)
            results.append(try #require(order.compactMap { receive($0, store) }.last))
        }
        #expect(results[0] == results[1] && results[1] == results[2] && results[0].devices.count == 25)
    }

    @Test func aMissingPartLeavesTheLastSnapshotAndTimesOut() throws {
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let store = PhoneStore(directory: dir, nowMs: now)
        let first = try frames(25, seq: 1_000)
        for f in first { receive(f, store) }
        let old = try #require(store.document)
        let second = try frames(25, seq: 2_000)
        receive(second[0], store, at: now + 1_000)
        for f in second.dropFirst().dropLast() { receive(f, store, at: now + 1_000) }       // the last part never arrives
        #expect(store.document == old && store.pendingCount(phoneId: phoneId) == 1)
        // The late last part, after the timeout: the set is gone, so it waits alone and nothing is applied.
        let late = now + 1_000 + PhoneStore.partTimeoutMs + 1
        #expect(receive(second.last!, store, at: late) == nil)
        #expect(store.document == old)
        #expect(store.pendingCount(phoneId: phoneId) == 1)                                   // just that part, waiting for a part 0 that will not come
        let lastPart = try #require(MacProtocol.parsePhonePart(second.last!, key: key))
        #expect(store.accept(part: lastPart, phoneId: phoneId, nowMs: late + PhoneStore.partTimeoutMs + 1) == nil)
        #expect(store.pendingCount(phoneId: phoneId) == 1)
        // A complete newer snapshot still goes through.
        let third = try frames(25, seq: 3_000)
        #expect(third.compactMap { receive($0, store, at: late + 10) }.count == 1)
    }

    @Test func replaysAreRefusedPerPart() throws {
        let fs = try frames(25)
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let store = PhoneStore(directory: dir, nowMs: now)
        // A part received twice counts once.
        receive(fs[1], store); #expect(receive(fs[1], store) == nil)
        for f in fs where f != fs[1] { receive(f, store) }
        let applied = try #require(store.document)
        // Everything again (a recorded set replayed): refused, nothing changes.
        for f in fs { #expect(receive(f, store, at: now + 5_000) == nil) }
        #expect(store.document == applied && store.receivedAtMs == now && store.pendingCount(phoneId: phoneId) == 0)
        // An older snapshot id is refused too.
        for f in try frames(25, seq: 500) { #expect(receive(f, store) == nil) }
        #expect(store.document == applied)
    }

    @Test func aTamperedPartOrAnotherKeyNeverCounts() throws {
        let fs = try frames(25)
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let store = PhoneStore(directory: dir, nowMs: now)
        var bad = fs[1]; bad[30] ^= 0xFF
        #expect(MacProtocol.parsePhonePart(bad, key: key) == nil)
        var badIndex = fs[1]; badIndex[21] = 5                       // index is inside the signed header
        #expect(MacProtocol.parsePhonePart(badIndex, key: key) == nil)
        #expect(fs.count >= 2)
        var badCount = fs[1]; badCount[22] = fs[1][22] &+ 1          // any count other than the signed one
        #expect(MacProtocol.parsePhonePart(badCount, key: key) == nil)
        #expect(MacProtocol.parsePhonePart(fs[1], key: Data(repeating: 9, count: 32)) == nil)
        for f in fs { receive(f, store, key: Data(repeating: 9, count: 32)) }
        #expect(store.document == nil && store.pendingCount(phoneId: phoneId) == 0)
        // The bad part is skipped, the rest arrive: still incomplete.
        for f in fs where f != fs[1] { receive(f, store) }
        #expect(store.document == nil)
        #expect(receive(fs[1], store)?.devices.count == 25)
    }

    @Test func partsOfDifferentSnapshotsDoNotMix() throws {
        let a = try frames(25, seq: 1_000), b = try frames(25, seq: 2_000)
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let store = PhoneStore(directory: dir, nowMs: now)
        receive(a[0], store); for f in b.dropFirst() { receive(f, store) }
        #expect(store.document == nil)                                // part 0 of one, the rest of another: neither complete
        #expect(receive(b[0], store)?.devices.count == 25)
    }

    @Test func anOldMacSeesPartOneAsAnOrdinarySnapshotAndRejectsTheRest() throws {
        let fs = try frames(25)
        // An old build only has parsePhoneFrame (type 0x04) and accepts each frame on its own.
        let head = try #require(MacProtocol.parsePhoneFrame(fs[0], key: key))
        let doc = try #require(MacProtocol.phoneDocument(body: head.body))
        #expect(doc.phone?.name == "Pixel 8" && doc.devices.count >= 5 && doc.devices.count < 25)
        for f in fs.dropFirst() { #expect(MacProtocol.parsePhoneFrame(f, key: key) == nil) }
        #expect(MacProtocol.parsePhonePart(fs[0], key: key) == nil)
        // A small snapshot is a single frame with no parts field.
        let one = try frames(3)
        let oneParsed = try #require(MacProtocol.parsePhoneFrame(one[0], key: key))
        #expect(one.count == 1 && MacProtocol.phoneDocument(body: oneParsed.body)?.parts == nil)
    }

    @Test func everyDeviceOfA25DevicePhoneIsOnTheMac() throws {
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let store = PhoneStore(directory: dir, nowMs: now)
        for f in try frames(25) { receive(f, store) }
        let mac = [BtDevice(addr: "02:00:5E:10:00:00", name: "Bluetooth device 0", level: 70, readingAtMs: now - 600_000, src: "profiler"),
                   BtDevice(addr: "02:00:5E:10:00:03", name: "Bluetooth device 3", level: 60, readingAtMs: now - 100_000, src: "ioreg")]
        let r = PhoneMerge.merge(mac: mac, phone: store.document, receivedAtMs: store.receivedAtMs, ownMacId: "me")
        #expect(r.merged.count == 2 && r.phoneOnly.count == 23)
        #expect(Set((r.merged + r.phoneOnly).map(\.device.name)).count == 25)
    }

    // MARK: Dedupe

    func accessory(_ name: String = "Keychron K6", level: Int = 40, at: Int64? = nil) -> BtDevice {
        BtDevice(name: name, kind: .other, level: level, readingAtMs: at ?? now - 300_000, src: "accessory", vendorId: 1452, productId: 591)
    }
    func doc(_ d: [PhoneDevice]) -> PhoneSnapshotDocument { PhoneSnapshotDocument(phone: nil, devices: d) }

    @Test func anAccessoryTheMacReadsAndAnotherMacRelaysIsShownOnceViaThatMac() {
        let relayed = PhoneDevice(id: "macdev:keychron k6|OTHER", name: "Keychron K6", kind: "OTHER", level: 42, readingAtMs: now, src: "mac", macId: "mini", via: "Mac mini", vid: 1452, pid: 591)
        let r = PhoneMerge.merge(mac: [accessory()], phone: doc([relayed]), receivedAtMs: now, ownMacId: "me")
        #expect(r.merged.count == 1 && r.phoneOnly.isEmpty)
        #expect(r.merged[0].device.level == 42 && r.merged[0].via == "Mac mini")
    }

    @Test func theMacsOwnAccessoryRelayedBackIsDropped() {
        let own = PhoneDevice(id: "macdev:keychron k6|OTHER", name: "Keychron K6", kind: "OTHER", level: 99, readingAtMs: now, src: "mac", macId: "me", via: "This Mac")
        let r = PhoneMerge.merge(mac: [accessory()], phone: doc([own]), receivedAtMs: now, ownMacId: "me")
        #expect(r.merged.count == 1 && r.phoneOnly.isEmpty && r.merged[0].device.level == 40 && r.merged[0].fromPhone.isEmpty)
        // Without the Mac's row the relayed copy would be a duplicate in phoneOnly: it never shows.
        #expect(PhoneMerge.merge(mac: [], phone: doc([own]), receivedAtMs: now, ownMacId: "me").phoneOnly.isEmpty)
    }

    @Test func vendorAndProductIdsJoinAddressLessToAddressRowsAndNeverAcrossIds() {
        // The phone sees the same keyboard by address and knows the IDs; the Mac has it with no address.
        let seen = PhoneDevice(id: "02:00:5E:10:00:08", addr: "02:00:5E:10:00:08", name: "Keychron K6", kind: "OTHER", level: 50, readingAtMs: now, src: "phone", vid: 1452, pid: 591)
        #expect(PhoneMerge.merge(mac: [accessory()], phone: doc([seen]), receivedAtMs: now).merged.count == 1)
        // Same name, different product: another device.
        var other = seen; other.pid = 999
        let r = PhoneMerge.merge(mac: [accessory()], phone: doc([other]), receivedAtMs: now)
        #expect(r.phoneOnly.count == 1 && r.merged[0].fromPhone.isEmpty)
        // Different addresses never join, even with the same name.
        let a = BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, level: 80, readingAtMs: now, src: "profiler")
        let p = PhoneDevice(id: "02:00:5E:10:00:02", addr: "02:00:5E:10:00:02", name: "Buds", kind: "EARBUDS", level: 10, readingAtMs: now)
        #expect(PhoneMerge.merge(mac: [a], phone: doc([p]), receivedAtMs: now).phoneOnly.count == 1)
    }

    @Test func nameAndKindJoinWhenEitherSideHasNoAddress() {
        let p = PhoneDevice(id: "02:00:5E:10:00:08", addr: "02:00:5E:10:00:08", name: " mx master 3 ", kind: "OTHER", level: 20, readingAtMs: now, src: "phone")
        let d = BtDevice(name: "MX Master 3", kind: .other, level: 30, readingAtMs: now - 300_000, src: "accessory")
        #expect(PhoneMerge.merge(mac: [d], phone: doc([p]), receivedAtMs: now).merged[0].device.level == 20)
        let other = PhoneDevice(id: "02:00:5E:10:00:08", addr: "02:00:5E:10:00:08", name: "MX Master 3", kind: "EARBUDS", level: 20, readingAtMs: now)
        #expect(PhoneMerge.merge(mac: [d], phone: doc([other]), receivedAtMs: now).phoneOnly.count == 1)
    }

    @Test func theBestMatchWinsAndEachPhoneDeviceJoinsOneMacDevice() {
        let byAddr = PhoneDevice(id: "02:00:5E:10:00:01", addr: "02:00:5E:10:00:01", name: "Buds", kind: "EARBUDS", level: 11, readingAtMs: now)
        let byName = PhoneDevice(id: "watchbt:x", name: "Buds", kind: "EARBUDS", level: 22, readingAtMs: now)
        let a = BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, level: 80, readingAtMs: now - 100_000, src: "profiler")
        let b = BtDevice(name: "Buds", kind: .earbuds, level: 70, readingAtMs: now - 100_000, src: "accessory")
        let r = PhoneMerge.merge(mac: [b, a], phone: doc([byName, byAddr]), receivedAtMs: now)
        #expect(r.merged.map(\.device.level) == [22, 11] && r.phoneOnly.isEmpty)
    }

    @Test func thePhonesOwnDuplicatesFoldAndOtherMacsKeepVia() {
        let viaAddr = PhoneDevice(id: "02:00:5E:10:00:08", addr: "02:00:5E:10:00:08", name: "Trackpad", kind: "OTHER", level: 30, readingAtMs: now - 60_000, src: "phone")
        let viaMac = PhoneDevice(id: "macdev:trackpad|OTHER", name: "Trackpad", kind: "OTHER", level: 35, readingAtMs: now, src: "mac", macId: "mini", via: "Mac mini")
        let twice = PhoneDevice(id: "02:00:5E:10:00:09", addr: "02:00:5E:10:00:09", name: "Mouse", kind: "OTHER", level: 50, readingAtMs: now, src: "mac", macId: "mini", via: "Mac mini")
        let twiceOld = PhoneDevice(id: "02:00:5E:10:00:09", addr: "02:00:5E:10:00:09", name: "Mouse", kind: "OTHER", level: 51, readingAtMs: now - 90_000, src: "mac", macId: "studio", via: "Mac Studio")
        let r = PhoneMerge.merge(mac: [], phone: doc([viaAddr, viaMac, twice, twiceOld]), receivedAtMs: now, ownMacId: "me")
        #expect(r.phoneOnly.count == 2)
        let tp = r.phoneOnly.first { $0.device.name == "Trackpad" }!
        #expect(tp.device.level == 35 && tp.via == "Mac mini" && tp.device.addr == "02:00:5E:10:00:08")   // fresher reading, the address kept
        #expect(r.phoneOnly.first { $0.device.name == "Mouse" }!.device.level == 50)
        // The watch and Home Assistant sensors with the same name stay separate rows.
        let w = PhoneDevice(id: "watch", name: "Sensor", kind: "WATCH", level: 1, readingAtMs: now, src: "watch")
        let h = PhoneDevice(id: "ha:sensor.a", name: "Sensor", kind: "WATCH", level: 2, readingAtMs: now, src: "ha")
        #expect(PhoneMerge.merge(mac: [], phone: doc([w, h]), receivedAtMs: now).phoneOnly.count == 2)
    }

    @Test func macdevKeysAreTheSameOnBothSides() {
        #expect(BtDevice(name: " Keychron K6 ", kind: .other, readingAtMs: 0, src: "x").macdevKey == "macdev:keychron k6|OTHER")
        #expect(BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, readingAtMs: 0, src: "x").macdevKey == nil)
        #expect(PhoneDevice(id: "ha:x", name: "Door", kind: "OTHER").macdevKey == "macdev:door|OTHER")
        #expect(PhoneDevice(id: "02:00:5E:10:00:01", addr: "02:00:5E:10:00:01", name: "Buds", kind: "EARBUDS").macdevKey == nil)
    }
}
