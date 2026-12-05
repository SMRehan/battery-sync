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

@Suite struct PluggedStateTests {
    let now: Int64 = 1_795_950_000_000

    @Test func aMacOnPowerButNotChargingIsPluggedAtAnyLevel() {
        let t = WidgetRateTracker()
        let m80 = WidgetItemBuilder.mac(level: 80, charging: false, external: true, voltageMv: 12_000, currentMa: 0, atMs: now, tracker: t)
        #expect(m80.plugged == true && !m80.full && m80.onPower && WidgetBadge.of(m80, lowLevel: 15) == .plug)
        #expect(WidgetPriority.reason(m80, nowMs: now) == "Plugged in")
        let m100 = WidgetItemBuilder.mac(level: 100, charging: false, external: true, voltageMv: 12_000, currentMa: 0, atMs: now, tracker: t)
        #expect(m100.full && m100.onPower && WidgetBadge.of(m100, lowLevel: 15) == .plug)
        let chg = WidgetItemBuilder.mac(level: 60, charging: true, external: true, voltageMv: 12_000, currentMa: 900, atMs: now, tracker: t)
        #expect(chg.plugged == nil && WidgetBadge.of(chg, lowLevel: 15) == .charging)
        let bat = WidgetItemBuilder.mac(level: 60, charging: false, external: false, voltageMv: 12_000, currentMa: -900, atMs: now, tracker: t)
        #expect(!bat.onPower && WidgetBadge.of(bat, lowLevel: 15) == .none)
        // Plugged at a low level: still critical (red row), with the plug badge.
        let low = WidgetItemBuilder.mac(level: 8, charging: false, external: true, voltageMv: 12_000, currentMa: 0, atMs: now, tracker: t)
        #expect(WidgetBadge.of(low, lowLevel: 15) == .plug && WidgetPriority.tier(low, nowMs: now) == .low)
    }

    @Test func relayedStatesMapToThePlug() {
        let t = WidgetRateTracker()
        func dev(_ state: String, _ level: Int) -> WidgetItem {
            WidgetItemBuilder.phoneDevice(id: "d", name: "D", kind: "OTHER", level: level, state: state, left: nil, right: nil, caseLevel: nil,
                                          connected: true, readingAtMs: now, src: "phone", tracker: t)!
        }
        #expect(dev("NOT_CHARGING", 70).plugged == true && WidgetBadge.of(dev("NOT_CHARGING", 70), lowLevel: 15) == .plug)
        #expect(dev("FULL", 100).full && WidgetBadge.of(dev("FULL", 100), lowLevel: 15) == .plug)
        #expect(WidgetBadge.of(dev("CHARGING", 50), lowLevel: 15) == .charging)
        #expect(WidgetBadge.of(dev("DISCHARGING", 9), lowLevel: 15) == .low)
        #expect(WidgetBadge.of(charging: false, onPower: true, level: 80) == .plug && WidgetBadge.of(charging: true, onPower: false, level: 5) == .charging)
        let phone = WidgetItemBuilder.phone(name: "P", level: 80, state: "NOT_CHARGING", currentMa: nil, readingAtMs: now, tracker: t)
        #expect(phone.plugged == true)
    }

    @Test func oldFilesWithoutPluggedStillDecode() throws {
        let t = WidgetRateTracker()
        let m = WidgetItemBuilder.mac(level: 80, charging: false, external: true, voltageMv: nil, currentMa: nil, atMs: now, tracker: t)
        let snap = WidgetSnapshot(writtenAtMs: now, macName: "Test", phonePaired: true, items: [m])
        let json = String(data: try snap.jsonData(), encoding: .utf8)!.replacingOccurrences(of: "\"plugged\":true,", with: "")
        #expect(!json.contains("plugged"))
        let back = try JSONDecoder().decode(WidgetSnapshot.self, from: Data(json.utf8))
        #expect(back.items[0].plugged == nil && !back.items[0].onPower)
    }
}

@Suite struct PluggedCriticalTests {
    let now: Int64 = 1_795_950_000_000

    @Test func pluggedInAtOrBelowFifteenIsCriticalWithThePlug() {
        let t = WidgetRateTracker()
        let mac = WidgetItemBuilder.mac(level: 9, charging: false, external: true, voltageMv: nil, currentMa: nil, atMs: now, tracker: t)
        #expect(WidgetPriority.isCritical(level: mac.level, charging: mac.charging))
        #expect(WidgetPriority.tier(mac, nowMs: now) == .low)
        #expect(WidgetBadge.of(mac, lowLevel: 15) == .plug)          // red row, plug icon
        let dev = WidgetItemBuilder.phoneDevice(id: "d", name: "D", kind: "OTHER", level: 9, state: "NOT_CHARGING", left: nil, right: nil, caseLevel: nil,
                                                connected: true, readingAtMs: now, src: "phone", tracker: t)!
        #expect(WidgetPriority.tier(dev, nowMs: now) == .low && WidgetBadge.of(dev, lowLevel: 15) == .plug)
        // Charging keeps its behaviour: not critical, bolt.
        let chg = WidgetItemBuilder.mac(level: 9, charging: true, external: true, voltageMv: nil, currentMa: nil, atMs: now, tracker: t)
        #expect(!WidgetPriority.isCritical(level: 9, charging: true) && WidgetBadge.of(chg, lowLevel: 15) == .charging)
        #expect(!WidgetPriority.isCritical(level: 16, charging: false))
    }
}

@Suite struct LinkLevelTests {
    let now: Int64 = 1_795_950_000_000

    private func item(_ source: WidgetSource, direct: Bool = false) -> WidgetItem {
        WidgetItem(id: "x", name: "X", kind: "OTHER", level: 50, readingAtMs: now, source: source, direct: direct)
    }

    @Test func purpleIsAnyLinkOfThisMacsOwnTealIsOneHopFurther() {
        // This Mac's own Bluetooth readers, the phone itself and a directly paired Mac: purple.
        #expect(item(.macBluetooth).hasDirectLink && item(.macHID).hasDirectLink)
        #expect(item(.phone).hasDirectLink)
        #expect(item(.otherMac, direct: true).hasDirectLink)
        // The phone's devices, the watch, Home Assistant, a Mac known only through the phone and a peer's devices: teal.
        #expect(!item(.phoneBluetooth).hasDirectLink && !item(.watchApp).hasDirectLink && !item(.homeAssistant).hasDirectLink)
        #expect(!item(.otherMac).hasDirectLink)
    }

    @Test func directFlagSurvivesTheFileAndOldFilesReadFalse() throws {
        let snap = WidgetSnapshot(writtenAtMs: now, macName: "T", phonePaired: true, items: [item(.otherMac, direct: true)])
        let data = try snap.jsonData()
        #expect(try JSONDecoder().decode(WidgetSnapshot.self, from: data).items[0].direct == true)
        let old = String(data: data, encoding: .utf8)!.replacingOccurrences(of: "\"direct\":true,", with: "")
        #expect(try JSONDecoder().decode(WidgetSnapshot.self, from: Data(old.utf8)).items[0].hasDirectLink == false)
    }
}
