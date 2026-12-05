import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct SleepWatchTests {
    let now: Int64 = 1_795_950_060_000
    let t0 = Date(timeIntervalSince1970: 1_795_000_000)

    // MARK: Watchdog

    @Test func watchdogWaitsThirtyMinutesFromTheLatestSignOfLife() {
        func go(_ min: Double, advertising: Bool = true, paired: Bool = true, auth: Double? = nil, rebuilt: Double? = nil) -> Bool {
            AdvertisingWatchdog.shouldRebuild(now: t0.addingTimeInterval(min * 60), advertising: advertising, paired: paired, since: t0,
                                              lastAuth: auth.map { t0.addingTimeInterval($0 * 60) }, lastRebuild: rebuilt.map { t0.addingTimeInterval($0 * 60) })
        }
        #expect(!go(29) && go(31))
        #expect(!go(31, advertising: false) && !go(31, paired: false))
        #expect(!go(50, auth: 40) && go(71, auth: 40))       // an authenticated request restarts the wait
        #expect(!go(50, rebuilt: 40) && go(71, rebuilt: 40)) // so does a rebuild: one per 30 minutes at most
        #expect(!AdvertisingWatchdog.shouldRebuild(now: t0, advertising: true, paired: true, since: nil, lastAuth: nil, lastRebuild: nil))
    }

    // MARK: Sleep log

    @Test func sleepOverlappingTheSyncGapIsNamed() {
        var log = SleepLog()
        log.willSleep(atMs: now - 3_600_000); log.didWake(atMs: now - 3_000_000)   // 10 min asleep, after the last sync
        let last = now - 4_000_000
        #expect(log.note(lastSyncMs: last, phoneConnected: false, paired: true, nowMs: now) == "Mac was asleep — phone couldn't reach it")
        #expect(log.note(lastSyncMs: last, phoneConnected: true, paired: true, nowMs: now) == nil)
        #expect(log.note(lastSyncMs: last, phoneConnected: false, paired: false, nowMs: now) == nil)
        #expect(log.note(lastSyncMs: nil, phoneConnected: false, paired: true, nowMs: now) == nil)
        // The sleep was before the last sync: nothing to blame.
        #expect(log.note(lastSyncMs: now - 60_000, phoneConnected: false, paired: true, nowMs: now) == nil)
    }

    @Test func shortNapsAndOpenSleepsAreCountedRight() {
        var log = SleepLog()
        log.willSleep(atMs: now - 200_000); log.didWake(atMs: now - 100_000)       // under 5 min
        #expect(log.note(lastSyncMs: now - 500_000, phoneConnected: false, paired: true, nowMs: now) == nil)
        log.willSleep(atMs: now - 400_000)                                          // asleep right now
        #expect(log.asleepMs(since: now - 500_000, nowMs: now) == 100_000 + 400_000)
        #expect(log.note(lastSyncMs: now - 500_000, phoneConnected: false, paired: true, nowMs: now) != nil)
        log.didWake(atMs: now)
        #expect(log.asleepSinceMs == nil && log.intervals.count == 2)
    }

    // MARK: Disconnected devices of this Mac

    @Test func aDisconnectedDeviceOfThisMacStaysInItsListAsNotConnected() {
        let gone = PhoneDevice(id: "macdev:mx master 3|OTHER", name: "MX Master 3", kind: "OTHER", level: 55, connected: false, readingAtMs: now - 3 * 86_400_000, src: "mac", macId: "me", via: "Test Mac")
        let live = PhoneDevice(id: "02:00:5E:10:00:01", addr: "02:00:5E:10:00:01", name: "Buds", kind: "EARBUDS", level: 30, connected: false, readingAtMs: now, src: "mac", macId: "me", via: "Test Mac")
        let unknown = PhoneDevice(id: "02:00:5E:10:00:07", name: "Old", kind: "OTHER", level: 20, readingAtMs: now, src: "mac", macId: "me", via: "Test Mac")  // no `connected`: dropped as before
        let mine = BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, level: 70, readingAtMs: now - 60_000, src: "profiler")
        let r = PhoneMerge.merge(mac: [mine], phone: PhoneSnapshotDocument(phone: nil, devices: [gone, live, unknown]), receivedAtMs: now, ownMacId: "me")
        #expect(r.merged.map(\.device.name) == ["Buds", "MX Master 3"])
        #expect(r.merged[0].connected && r.merged[0].device.level == 70)   // the one this Mac reads is not taken back
        let g = r.merged[1]
        #expect(!g.connected && g.device.level == 55 && g.readingAtMs == now - 3 * 86_400_000)
        #expect(StatusText.deviceLine(g, nowMs: now, namesSource: false).contains("not connected · 3 d ago"))
        // Another Mac's list never gets this Mac's rows, and without an own id nothing is added.
        #expect(PhoneMerge.merge(mac: [], phone: PhoneSnapshotDocument(phone: nil, devices: [gone]), receivedAtMs: now, ownMacId: "other").merged.isEmpty)
        #expect(PhoneMerge.merge(mac: [], phone: PhoneSnapshotDocument(phone: nil, devices: [gone]), receivedAtMs: now).merged.isEmpty)
    }
}

@Suite struct PluggedWordsTests {
    @Test func wordsForPlugAndFull() {
        #expect(StatusText.charge("NOT_CHARGING", level: 80) == "Plugged in")
        #expect(StatusText.charge("NOT_CHARGING", level: 100) == "Full · on charger")
        #expect(StatusText.charge("FULL", level: 100) == "Full · on charger")
    }

    @Test func earbudPartsLeaveTheLineWhenTheWindowDrawsGlyphs() {
        let d = BtDevice(addr: "02:00:5E:10:00:01", name: "Buds", kind: .earbuds, level: 70, left: 70, right: 65, caseLevel: 40, readingAtMs: 1_795_950_000_000, src: "profiler")
        let s = ShownDevice(device: d, state: nil, readingAtMs: d.readingAtMs, fromPhone: [], phoneSource: nil, connected: true)
        #expect(StatusText.deviceLine(s, nowMs: d.readingAtMs).contains("L 70%"))
        let line = StatusText.deviceLine(s, nowMs: d.readingAtMs, namesSource: false, partsAsText: false)
        #expect(!line.contains("L ") && !line.contains("Case"))
    }
}
