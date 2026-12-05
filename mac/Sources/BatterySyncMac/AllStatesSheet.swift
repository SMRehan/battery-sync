import BatterySyncMacCore
import BatterySyncWidgetData
import SwiftUI

/// `--render-preview <out.png> [dark] allstates`: dev aid. Every state the rows can show (normal, critical, charging, plugged in, full on
/// the charger, not connected) for this Mac, the phone, a relayed device and earbuds, drawn with the window's own row views.
struct AllStatesSheet: View {
    let now: Int64

    private enum S: String, CaseIterable { case normal = "Normal", critical = "Critical", charging = "Charging", plugged = "Plugged in", pluggedLow = "Plugged in at 9%", full = "Full on charger", away = "Not connected" }

    private func level(_ s: S) -> Int { [.normal: 62, .critical: 9, .charging: 55, .plugged: 80, .pluggedLow: 9, .full: 100, .away: 47][s] ?? 50 }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("battery-sync · every state").font(Brand.titleLarge)
            header("This Mac")
            ForEach(S.allCases.filter { $0 != .away }, id: \.self) { s in mac(s) }  // this Mac is never "not connected"
            header("Phone")
            ForEach(S.allCases, id: \.self) { s in phone(s) }
            header("Another Mac, directly linked (peer link)")
            ForEach(S.allCases, id: \.self) { s in peerMac(s, base: Brand.direct, group: "Mac mini") }
            header("Another Mac, known only through the phone")
            ForEach(S.allCases, id: \.self) { s in peerMac(s, base: Brand.relayed, group: "Mac Studio") }
            header("A device the phone has (teal) or a peer Mac reads")
            ForEach(S.allCases, id: \.self) { s in relayed(s) }
            header("A device on this Mac's own Bluetooth")
            ForEach(S.allCases, id: \.self) { s in relayed(s, base: Brand.direct, thisMac: true) }
            header("Earbuds with parts")
            ForEach(S.allCases, id: \.self) { s in buds(s, parts: nil) }
            header("Earbuds, one part each: left charging, right plugged in, case not connected")
            buds(.normal, parts: (.charging, .plug, .offline))
        }
        .padding(16)
        .frame(width: 380)
        .background(Brand.surface)
    }

    private func header(_ t: String) -> some View { Text(t).font(Brand.labelMedium).foregroundStyle(Brand.onSurfaceVariant).padding(.top, 6) }

    /// Another Mac's own battery row; `base` says how this Mac reaches it (direct peer link: purple, through the phone: teal).
    @ViewBuilder private func peerMac(_ s: S, base: Brand.Family, group: String) -> some View {
        let l = level(s)
        let state: String? = [S.charging: "CHARGING", .plugged: "NOT_CHARGING", .pluggedLow: "NOT_CHARGING", .full: "FULL", .normal: "DISCHARGING", .critical: "DISCHARGING"][s]
        let at = s == .away ? now - 3 * 86_400_000 : now - 120_000
        let d = BtDevice(name: group, kind: .laptop, level: l, readingAtMs: at, src: "peer")
        let sd = ShownDevice(device: d, state: state, readingAtMs: at, fromPhone: ["level"], phoneSource: "mac", connected: s != .away, via: group)
        row(l, charging: s == .charging, base: base, height: 84, radius: 24, dim: s == .away) {
            PeerMacContent(name: group, level: l, line: s == .away ? "not connected · \(StatusText.age(at, nowMs: now))" : (StatusText.charge(state, level: l).map { $0 + " · " } ?? "") + StatusText.age(at, nowMs: now),
                           badge: StatusView.badge(of: sd), facts: nil,
                           source: RowSource.of(group: .otherMac(group), readerSource: nil, phoneSource: nil, kind: "MAC", isGroupDevice: true))
        }
    }

    @ViewBuilder private func mac(_ s: S) -> some View {
        let l = level(s)
        if s == .away {
            let b = MacBattery(level: l, charging: false, external: false, healthPct: 94, cycles: 212)
            row(l, charging: false, base: Brand.own, height: 84, radius: 24, dim: true) { MacBatteryContent(name: "MacBook Pro", battery: b) }
        } else {
            let b = MacBattery(level: l, charging: s == .charging, external: s == .charging || s == .plugged || s == .pluggedLow || s == .full, healthPct: 94, cycles: 212)
            row(l, charging: s == .charging, base: Brand.own, height: 84, radius: 24, dim: false) { MacBatteryContent(name: "MacBook Pro", battery: b) }
        }
    }

    @ViewBuilder private func phone(_ s: S) -> some View {
        let l = level(s)
        let state: String? = [S.charging: "CHARGING", .plugged: "NOT_CHARGING", .pluggedLow: "NOT_CHARGING", .full: "FULL", .normal: "DISCHARGING", .critical: "DISCHARGING"][s]
        let at = s == .away ? now - 3 * 3_600_000 : now - 60_000
        let info = PhoneInfo(name: "Pixel 8", level: l, state: state, readingAtMs: at)
        row(l, charging: s == .charging, base: Brand.direct, height: 84, radius: 24, dim: s == .away) {
            PhoneContent(phone: info, line: s == .away ? "not connected · \(StatusText.age(at, nowMs: now))" : StatusText.phoneLine(info, readingAtMs: at, nowMs: now),
                         source: RowSource.of(group: .phone, readerSource: nil, phoneSource: nil, kind: "PHONE", isGroupDevice: true), away: s == .away)
        }
    }

    private func shown(_ d: BtDevice, _ s: S, phoneSource: String? = "phone") -> ShownDevice {
        let state: String? = [S.charging: "CHARGING", .plugged: "NOT_CHARGING", .pluggedLow: "NOT_CHARGING", .full: "FULL"][s]
        let at = s == .away ? now - 3 * 86_400_000 : now - 120_000
        var dev = d; dev.readingAtMs = at
        return ShownDevice(device: dev, state: state, readingAtMs: at, fromPhone: ["level"], phoneSource: phoneSource, connected: s != .away)
    }

    @ViewBuilder private func relayed(_ s: S, base: Brand.Family = Brand.relayed, thisMac: Bool = false) -> some View {
        let l = level(s)
        let sd = shown(BtDevice(addr: "02:00:5E:10:00:02", name: "MX Master 3", kind: .mouse, level: l, readingAtMs: now, src: "profiler", minorType: "Mouse"), s)
        row(l, charging: sd.state == "CHARGING", base: base, height: 64, radius: 20, dim: !sd.connected) {
            DeviceContent(device: sd.device, line: StatusText.deviceLine(sd, nowMs: now, namesSource: false, partsAsText: false),
                          source: RowSource.of(group: thisMac ? .thisMac : .phone, readerSource: thisMac ? "profiler" : nil, phoneSource: thisMac ? nil : "phone", kind: "MOUSE", isGroupDevice: false), badge: StatusView.badge(of: sd))
        }
    }

    @ViewBuilder private func buds(_ s: S, parts: (WidgetBadge, WidgetBadge, WidgetBadge)?) -> some View {
        let l = level(s)
        let (pl, pr, pc) = (l, max(0, l - 2), min(100, l + 20))
        let d = BtDevice(addr: "02:00:5E:10:00:01", name: "Pixel Buds Pro 2", kind: .earbuds, level: parts == nil ? l : 62, left: parts == nil ? pl : 62, right: parts == nil ? pr : 70,
                         caseLevel: parts == nil ? pc : 55, leftCharging: parts != nil ? true : (s == .charging ? true : nil),
                         caseCharging: s == .charging ? true : nil, readingAtMs: now, src: "profiler", minorType: "Headset")
        let sd = shown(d, s)
        row(d.level ?? l, charging: false, base: Brand.direct, height: partsRowHeight(d), radius: 20, dim: !sd.connected) {
            DeviceContent(device: sd.device, line: StatusText.deviceLine(sd, nowMs: now, namesSource: false, partsAsText: false),
                          source: RowSource.of(group: .phone, readerSource: nil, phoneSource: "phone", kind: "EARBUDS", isGroupDevice: false),
                          badge: parts == nil ? StatusView.badge(of: sd) : .none, partBadges: parts.map { [$0.0, $0.1, $0.2] } ?? [nil, nil, nil])
        }
    }

    private func row<C: View>(_ level: Int, charging: Bool, base: Brand.Family, height: CGFloat, radius: CGFloat, dim: Bool, @ViewBuilder _ content: @escaping () -> C) -> some View {
        FillRow(level: level, charging: charging, family: Brand.family(level: level, base: base, charging: charging), height: height, radius: radius, stale: dim, content: content)
    }
}
