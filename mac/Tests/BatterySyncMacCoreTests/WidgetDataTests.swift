import Foundation
import Testing
@testable import BatterySyncWidgetData

@Suite struct WidgetDataTests {
    let now: Int64 = 1_795_950_000_000
    let min: Int64 = 60_000

    private func item(_ id: String, level: Int, charging: Bool = false, full: Bool = false, fullAgo: Int64? = nil, connected: Bool = true,
                      ago: Int64 = 60_000, trend: Double? = nil, source: WidgetSource = .macBluetooth) -> WidgetItem {
        WidgetItem(id: id, name: id, kind: "OTHER", level: level, charging: charging, full: full, fullSinceMs: fullAgo.map { now - $0 },
                   connected: connected, readingAtMs: now - ago, source: source, pctPerHour: trend)
    }

    @Test func orderFollowsTheTiers() {
        let items = [
            item("other", level: 50),
            item("charging", level: 70, charging: true),
            item("away", level: 5, connected: false),
            item("draining", level: 60, trend: -12),
            item("low", level: 10),
            item("full", level: 100, full: true, fullAgo: 5 * min),
        ]
        #expect(WidgetPriority.ordered(items, nowMs: now).map(\.id) == ["full", "low", "draining", "charging", "other", "away"])
    }

    @Test func justFullLastsThirtyMinutes() {
        let full = item("full", level: 100, full: true, fullAgo: 31 * min)
        #expect(WidgetPriority.tier(full, nowMs: now) == .connected)
        #expect(WidgetPriority.tier(item("f", level: 100, full: true, fullAgo: 29 * min), nowMs: now) == .justFull)
    }

    @Test func thisMacIsAlwaysLast() {
        let mac = WidgetItem(id: "mac", name: "This Mac", kind: "MAC", level: 4, readingAtMs: now, source: .macBattery)
        let ordered = WidgetPriority.ordered([mac, item("mouse", level: 90)], nowMs: now)
        #expect(ordered.map(\.id) == ["mouse", "mac"])
    }

    @Test func staleDevicesAreLeftOut() {
        let ordered = WidgetPriority.ordered([item("old", level: 40, ago: 31 * min), item("new", level: 40)], nowMs: now)
        #expect(ordered.map(\.id) == ["new"])
    }

    @Test func tiesGoLowestFirstThenByName() {
        let ordered = WidgetPriority.ordered([item("b", level: 50), item("a", level: 50), item("c", level: 20)], nowMs: now)
        #expect(ordered.map(\.id) == ["c", "a", "b"])
    }

    @Test func badges() {
        #expect(WidgetBadge.of(item("x", level: 100, full: true), lowLevel: 15) == .plug)
        #expect(WidgetBadge.of(item("x", level: 40, charging: true), lowLevel: 15) == .charging)
        #expect(WidgetBadge.of(item("x", level: 12), lowLevel: 15) == .low)
        #expect(WidgetBadge.of(item("x", level: 12, charging: true), lowLevel: 15) == .charging)
        #expect(WidgetBadge.of(item("x", level: 50), lowLevel: 15) == .none)
    }

    @Test func sourcesFromThePhone() {
        #expect(WidgetSource.fromPhone(src: "watch", id: "watch") == .watchApp)
        #expect(WidgetSource.fromPhone(src: "ha", id: "ha:sensor.x") == .homeAssistant)
        #expect(WidgetSource.fromPhone(src: nil, id: "ha:sensor.x") == .homeAssistant)
        #expect(WidgetSource.fromPhone(src: "phone", id: "AA:00:00:00:00:01") == .phoneBluetooth)
        #expect(WidgetSource.fromPhone(src: "mac", id: "mac:x") == .otherMac)
        #expect(WidgetSource.fromMac(src: "ioreg") == .macHID)
        #expect(WidgetSource.fromMac(src: "profiler") == .macBluetooth)
        #expect(WidgetSource.otherMac.viaPhone && !WidgetSource.macHID.viaPhone)
    }

    @Test func rateText() {
        #expect(WidgetRate(value: -7.84, unit: .watts).text == "\u{2212}7.8 W")
        #expect(WidgetRate(value: 12.4, unit: .watts).text == "+12 W")
        #expect(WidgetRate(value: 850, unit: .milliamps).text == "+850 mA")
        #expect(WidgetRate(value: -9.4, unit: .percentPerHour).text == "\u{2248}\u{2212}9 %/h")
        #expect(WidgetRate(value: -0.025, unit: .percentPerHour).text == "\u{2248}\u{2212}0.6 %/day")
    }

    @Test func reasons() {
        #expect(WidgetPriority.reason(item("f", level: 100, full: true, fullAgo: min), nowMs: now) == "Full · unplug")
        #expect(WidgetPriority.reason(item("l", level: 7, trend: -4), nowMs: now) == "Low · ~1 h 45 min")
        #expect(WidgetPriority.reason(item("l", level: 7), nowMs: now) == "Low")
        #expect(WidgetPriority.reason(item("d", level: 60, trend: -12), nowMs: now) == "\u{2248}\u{2212}12 %/h · fast")
        #expect(WidgetPriority.reason(item("c", level: 60, charging: true, trend: 18), nowMs: now) == "\u{2248}+18 %/h")
        #expect(WidgetPriority.reason(item("o", level: 60), nowMs: now) == nil)
        #expect(WidgetPriority.duration(minutes: 256) == "4 h 16 min")
    }

    @Test func controlPrefersLowOverFull() {
        let snap = WidgetSnapshot(writtenAtMs: now, macName: "Mac", phonePaired: true,
                                  items: [item("full", level: 100, full: true, fullAgo: min), item("low", level: 9)])
        #expect(WidgetPriority.mostUrgent(snap, nowMs: now)?.id == "low")
        #expect(WidgetPriority.ordered(snap.items, nowMs: now).first?.id == "full")
    }

    @Test func trackerNeedsTenMinutesAndResetsOnPlug() {
        let t = WidgetRateTracker()
        #expect(t.record(id: "a", level: 80, charging: false, atMs: now) == nil)
        #expect(t.record(id: "a", level: 79, charging: false, atMs: now + 5 * min) == nil)
        #expect(t.record(id: "a", level: 76, charging: false, atMs: now + 20 * min) == -12)
        #expect(t.record(id: "a", level: 77, charging: true, atMs: now + 21 * min) == nil)
    }

    @Test func fullSinceIsKeptUntilUnplugged() {
        let t = WidgetRateTracker()
        #expect(t.fullSince(id: "a", full: true, nowMs: now) == now)
        #expect(t.fullSince(id: "a", full: true, nowMs: now + min) == now)
        #expect(t.fullSince(id: "a", full: false, nowMs: now + 2 * min) == nil)
        #expect(t.fullSince(id: "a", full: true, nowMs: now + 3 * min) == now + 3 * min)
    }

    @Test func buildersMapStateAndKinds() {
        let t = WidgetRateTracker()
        let kb = WidgetItemBuilder.macDevice(addr: "AA:00:00:00:00:03", name: "Keyboard", kind: "OTHER", minorType: "Keyboard", level: 70,
                                             left: nil, right: nil, caseLevel: nil, charging: nil, readingAtMs: now, src: "ioreg", tracker: t)
        #expect(kb?.kind == "KEYBOARD" && kb?.source == .macHID)
        let buds = WidgetItemBuilder.phoneDevice(id: "AA:00:00:00:00:02", name: "Earbuds", kind: "EARBUDS", level: nil, state: "FULL",
                                                 left: 100, right: 98, caseLevel: nil, connected: true, readingAtMs: now, src: "phone", tracker: t)
        #expect(buds?.level == 98 && buds?.full == true && buds?.fullSinceMs == now && buds?.source == .phoneBluetooth)
        let mac = WidgetItemBuilder.mac(level: 100, charging: false, external: true, voltageMv: 12_000, currentMa: -500, atMs: now, tracker: t)
        #expect(mac.full && mac.rate == WidgetRate(value: -6, unit: .watts))
        #expect(WidgetItemBuilder.phoneDevice(id: "x", name: nil, kind: nil, level: nil, state: nil, left: nil, right: nil, caseLevel: nil,
                                              connected: nil, readingAtMs: now, src: nil, tracker: t) == nil)
    }

    @Test func shownRowsKeepTheirPath() {
        let t = WidgetRateTracker()
        let macRead = WidgetItemBuilder.shown(addr: "AA:00:00:00:00:01", name: "Mouse", kind: "OTHER", minorType: "Mouse", level: 40, left: nil,
                                              right: nil, caseLevel: nil, partCharging: false, state: nil, connected: true, readingAtMs: now,
                                              macSrc: "profiler", phoneSource: nil, via: nil, tracker: t)
        #expect(macRead?.source == .macBluetooth && macRead?.kind == "MOUSE" && macRead?.pathGlyph == .bluetooth)
        let watch = WidgetItemBuilder.shown(addr: nil, name: "Watch", kind: "WATCH", minorType: nil, level: 70, left: nil, right: nil,
                                            caseLevel: nil, partCharging: false, state: "CHARGING", connected: true, readingAtMs: now,
                                            macSrc: "phone", phoneSource: "watch", via: nil, tracker: t)
        #expect(watch?.source == .watchApp && watch?.charging == true && watch?.pathGlyph == .phone)
        let otherMac = WidgetItemBuilder.shown(addr: nil, name: "Mac mini", kind: "LAPTOP", minorType: nil, level: 0, left: nil, right: nil,
                                               caseLevel: nil, partCharging: false, state: nil, connected: true, readingAtMs: now,
                                               macSrc: "phone", phoneSource: "mac", via: "Mac mini", tracker: t)
        #expect(otherMac?.source == .otherMac && otherMac?.pathGlyph == .desktop && otherMac?.glyph == "desktopcomputer")
        let relayed = WidgetItemBuilder.shown(addr: "AA:00:00:00:00:09", name: "Keyboard", kind: "OTHER", minorType: nil, level: 50,
                                              left: nil, right: nil, caseLevel: nil, partCharging: false, state: nil, connected: true,
                                              readingAtMs: now, macSrc: "phone", phoneSource: "mac", via: "Work MacBook", tracker: t)
        #expect(relayed?.pathGlyph == .laptop && relayed?.pathLabel == "via Work MacBook")
        let mac = WidgetItemBuilder.mac(level: 50, charging: false, external: false, voltageMv: 12_000, currentMa: -500, powerW: -7.25,
                                        atMs: now, tracker: t)
        #expect(mac.rate == WidgetRate(value: -7.25, unit: .watts))
    }

    @Test func snapshotRoundTripsAndRejectsNewerVersions() throws {
        let s = WidgetSamples.snapshot(nowMs: now)
        let data = try s.jsonData()
        #expect(WidgetSnapshot.decode(data) == s)
        var newer = s; newer.v = 99
        #expect(WidgetSnapshot.decode(try newer.jsonData()) == nil)
    }

    @Test func sampleCoversEverySource() {
        let sources = Set(WidgetSamples.snapshot(nowMs: now).items.map(\.source))
        #expect(sources == Set(WidgetSource.allCases))
    }
}
