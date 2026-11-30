import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct HistoryLogTests {
    let v = try! Vectors.load()
    let t0: Int64 = 1_800_000_000_000
    let minute: Int64 = 60_000

    func tempDir() -> URL {
        let d = FileManager.default.temporaryDirectory.appendingPathComponent("bs-hist-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    func battery(_ level: Int, charging: Bool = false, external: Bool = false) -> MacBattery {
        MacBattery(level: level, charging: charging, external: external, designMah: 6249, fullMah: 5872, healthPct: 94.0, cycles: 212, tempC: 31.24, condition: "Normal")
    }

    // MARK: Wire format against the shared vectors

    @Test func requestAndAckMatchTheVectors() {
        let after = Int64(v.int("historyRequestAfterMs")), max = Int(v.int("historyRequestMax"))
        #expect(MacProtocol.historyRequest(after: after, max: max) == v.hex("historyRequest"))
        #expect(MacProtocol.parseHistoryWrite(v.hex("historyRequest")) == .request(after: after, max: max))
        #expect(MacProtocol.historyAck(through: Int64(v.int("historyAckThroughMs"))) == v.hex("historyAck"))
        #expect(MacProtocol.parseHistoryWrite(v.hex("historyAck")) == .ack(through: Int64(v.int("historyAckThroughMs"))))
        #expect(MacProtocol.parseHistoryWrite(Data([1, 2, 3])) == nil)
        // The 0.1.6 request (no type byte, 10 bytes) is not accepted: the phone never sent it.
        #expect(MacProtocol.parseHistoryWrite(Data(repeating: 0, count: 10)) == nil)
    }

    @Test func pageMatchesTheVector() {
        let body = Data(v.str("historyPageBodyUtf8").utf8)
        let page = MacProtocol.historyPage(key: v.hex("key"), after: Int64(v.int("historyPageAfterMs")), through: Int64(v.int("historyPageThroughMs")),
                                           more: v.json["historyPageMore"] as! Bool, count: Int(v.int("historyPageCount")), body: body)
        #expect(page == v.hex("historyPageUncompressedBody"))
        let parsed = MacProtocol.parseHistoryPage(page, key: v.hex("key"))
        #expect(parsed?.count == 3 && parsed?.more == true && parsed?.body == body)
        var bad = page; bad[30] ^= 1
        #expect(MacProtocol.parseHistoryPage(bad, key: v.hex("key")) == nil)
    }

    /// The Swift encoder writes the same record JSON as the vector (sorted keys, nil fields left out), so both sides agree on the names.
    @Test func entriesEncodeLikeTheVectorBody() throws {
        let entries = [
            HistoryEntry(t: 1795950000000, k: "mac", level: 81, charging: false, external: true, tempC: 31.5),
            HistoryEntry(t: 1795950000001, k: "dev", level: 85, addr: "02:00:5E:10:00:01", name: "Pixel Buds Pro 2", kind: "EARBUDS", left: 100, right: 98, caseLevel: 85),
            HistoryEntry(t: 1795950000002, k: "health", cycles: 212, designMah: 6249, fullMah: 5872, healthPct: 94.5, condition: "Normal"),
        ]
        #expect(String(decoding: try HistoryLog.encoder.encode(entries), as: UTF8.self) == v.str("historyPageBodyUtf8"))
        let decoded = try JSONDecoder().decode([HistoryEntry].self, from: Data(v.str("historyPageBodyUtf8").utf8))
        #expect(decoded == entries)
    }

    // MARK: Recording rules

    @Test func macReadingsAreStoredOnChangeOrEvery15Minutes() {
        let h = HistoryLog(directory: nil, nowMs: t0)
        #expect(h.recordMac(battery(80), atMs: t0))
        #expect(!h.recordMac(battery(80), atMs: t0 + minute))
        #expect(h.recordMac(battery(80, external: true), atMs: t0 + 2 * minute))
        #expect(h.recordMac(battery(79, external: true), atMs: t0 + 3 * minute))
        #expect(!h.recordMac(battery(79, external: true), atMs: t0 + 17 * minute))
        #expect(h.recordMac(battery(79, external: true), atMs: t0 + 18 * minute))
        #expect(h.count == 4)
        #expect(h.all[0].tempC == 31.2)
    }

    @Test func devicesAreStoredPerDeviceOnChange() {
        let h = HistoryLog(directory: nil, nowMs: t0)
        let buds = BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, level: 80, left: 80, right: 90, readingAtMs: t0, src: "profiler")
        let mouse = BtDevice(addr: nil, name: "Mouse", kind: .other, level: 50, readingAtMs: t0, src: "ioreg")
        let silent = BtDevice(addr: "02:00:5E:10:00:02", name: "Speaker", kind: .speaker, readingAtMs: t0, src: "profiler")
        #expect(h.recordDevices([buds, mouse, silent], atMs: t0) == 2)
        #expect(h.recordDevices([buds, mouse], atMs: t0 + minute) == 0)
        var b2 = buds; b2.right = 85
        #expect(h.recordDevices([b2, mouse], atMs: t0 + 2 * minute) == 1)
        let e = h.all.last!
        #expect(e.k == "dev" && e.right == 85 && e.kind == "EARBUDS")
    }

    @Test func healthIsStoredOncePerDayOrWhenCyclesChange() {
        var cal = Calendar(identifier: .gregorian); cal.timeZone = TimeZone(identifier: "UTC")!
        let day: Int64 = 86_400_000
        let start = (t0 / day) * day + 3_600_000
        let h = HistoryLog(directory: nil, calendar: cal, nowMs: start)
        #expect(h.recordHealth(battery(80), atMs: start))
        #expect(!h.recordHealth(battery(70), atMs: start + 60 * minute))
        var more = battery(70); more.cycles = 213
        #expect(h.recordHealth(more, atMs: start + 120 * minute))
        #expect(h.recordHealth(more, atMs: start + day))
        #expect(!h.recordHealth(MacBattery(level: 50, charging: false, external: true), atMs: start + 2 * day))
    }

    @Test func timesStrictlyIncreaseAcrossKinds() {
        let h = HistoryLog(directory: nil, nowMs: t0)
        h.recordMac(battery(80), atMs: t0)
        h.recordHealth(battery(80), atMs: t0)
        h.recordDevices([BtDevice(name: "Mouse", level: 40, readingAtMs: t0, src: "ioreg")], atMs: t0)
        #expect(h.all.map(\.t) == [t0, t0 + 1, t0 + 2])
    }

    // MARK: Retention

    @Test func keeps30DaysSurvivesRestartAndCaps() {
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let h = HistoryLog(directory: dir, nowMs: t0)
        let step: Int64 = 20 * minute
        let n = 32 * 24 * 3  // 32 days of a change every 20 minutes
        for i in 0..<n { h.recordMac(battery(20 + i % 80), atMs: t0 + Int64(i) * step) }
        let now = t0 + Int64(n - 1) * step
        h.prune(nowMs: now)
        #expect(h.oldestMs! >= now - HistoryLog.window)
        #expect(h.count == 30 * 24 * 3 + 1)
        let reloaded = HistoryLog(directory: dir, nowMs: now)
        #expect(reloaded.all == h.all)
        #expect(reloaded.countAfter(now - 5 * step) == 5)
    }

    @Test func importsThe24HourRingOfTheOldBuild() throws {
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let old = #"[{"t":1000,"level":50,"charging":false,"external":true},{"t":2000,"level":49,"charging":false,"external":false,"tempC":30.5}]"#
        try Data(old.utf8).write(to: dir.appendingPathComponent("history.json"))
        let h = HistoryLog(directory: dir, nowMs: 3000)
        #expect(h.count == 2 && h.all[1].tempC == 30.5 && h.all[1].k == "mac")
        #expect(!FileManager.default.fileExists(atPath: dir.appendingPathComponent("history.json").path))
        #expect(HistoryLog(directory: dir, nowMs: 3000).count == 2)
    }

    // MARK: Pages

    @Test func pagesFitIn512BytesAndWalkTheWholeLog() throws {
        let h = HistoryLog(directory: nil, nowMs: t0)
        for i in 0..<1200 {
            let at = t0 + Int64(i) * 5 * minute
            h.recordMac(battery(100 - i % 90, charging: i % 7 == 0), atMs: at)
            if i % 3 == 0 { h.recordDevices([BtDevice(addr: "02:00:5E:10:00:01", name: "Pixel Buds Pro 2", kind: .earbuds, level: i % 100, left: i % 100, right: (i + 3) % 100, caseLevel: 90, readingAtMs: at, src: "profiler")], atMs: at + 1) }
            if i % 288 == 0 { h.recordHealth(battery(80), atMs: at + 2) }
        }
        let key = v.hex("key")
        var after: Int64 = 0, got: [HistoryEntry] = [], pages = 0, more = true
        while more {
            let bytes = try h.page(after: after, max: 500, key: key)
            #expect(bytes.count <= 512)
            let p = try #require(MacProtocol.parseHistoryPage(bytes, key: key))
            #expect(p.after == after)
            let entries = try JSONDecoder().decode([HistoryEntry].self, from: Gzip.decompress(p.body))
            #expect(entries.count == p.count && entries.count > 0)
            got += entries; after = p.through; more = p.more; pages += 1
        }
        #expect(got == h.all)
        #expect(pages < h.count / 10)  // compact: well over ten entries a page
        // Nothing newer: an empty page that keeps the cursor.
        let empty = try #require(MacProtocol.parseHistoryPage(try h.page(after: after, max: 500, key: key), key: key))
        #expect(empty.count == 0 && empty.through == after && !empty.more)
    }

    @Test func maxLimitsThePage() throws {
        let h = HistoryLog(directory: nil, nowMs: t0)
        for i in 0..<10 { h.recordMac(battery(90 - i), atMs: t0 + Int64(i) * minute) }
        let p = try #require(MacProtocol.parseHistoryPage(try h.page(after: 0, max: 3, key: v.hex("key")), key: v.hex("key")))
        #expect(p.count == 3 && p.more && p.through == t0 + 2 * minute)
    }
}

@Suite struct InstanceTests {
    @Test func secondLockFailsUntilReleased() {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("bs-lock-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: dir) }
        let first = InstanceLock.acquire(directory: dir)
        #expect(first != nil)
        // flock is per open file description, so a second open in the same process conflicts like another process would.
        #expect(InstanceLock.acquire(directory: dir) == nil)
        #expect(InstanceLock.isHeld(directory: dir))
        first?.release()
        #expect(!InstanceLock.isHeld(directory: dir))
    }

    @Test func summaryReadsTheLogWithoutChangingIt() {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("bs-sum-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: dir) }
        let h = HistoryLog(directory: dir, nowMs: 1_000)
        for i in 0..<5 { h.recordMac(MacBattery(level: 50 + i, charging: false, external: false), atMs: 1_000 + Int64(i)) }
        let s = HistorySummary.read(directory: dir, ackMs: 1_002)
        #expect(s == HistorySummary(count: 5, oldestMs: 1_000, newestMs: 1_004, newerThanAck: 2))
    }
}
