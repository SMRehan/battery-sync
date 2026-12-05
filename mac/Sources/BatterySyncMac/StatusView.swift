import AppKit
import BatterySyncMacCore
import BatterySyncWidgetData
import SwiftUI

/// The window that opens when the app is opened by hand: this Mac's battery, the paired phone and the history it holds for it,
/// the Bluetooth devices it sends, Open at login, Forget phone and Quit. The app keeps running when it is closed.
struct StatusView: View {
    @ObservedObject var model: AppModel
    /// False for `--render-preview` (ImageRenderer does not draw a ScrollView's content).
    var scrolls = true

    var body: some View {
        Group {
            if scrolls { ScrollView { content }.frame(minHeight: 420, idealHeight: 560) } else { content }
        }
        .frame(width: 380)
        .background(Brand.surface)
        .foregroundStyle(Brand.onSurface)
    }

    private var content: some View {
            VStack(alignment: .leading, spacing: 14) {
                Text("battery-sync").font(Brand.titleLarge)
                if model.keyAccess?.needsAllow == true { KeyAccessNotice(model: model) }
                if let note = model.link.bluetoothNote { notice(note) }
                if let extras = model.deviceExtras { HIDPermissionNote(extras: extras) }
                if let b = model.battery {
                    FillRow(level: b.level, charging: b.charging, family: Brand.family(level: b.level, base: Brand.own, charging: b.charging), height: 100, radius: 24) {
                        MacBatteryContent(name: model.macName, battery: b)
                    }
                    .accessibilityElement(children: .combine)
                } else {
                    Text("No battery found on this Mac").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                }
                group(.srcPhone, "Phone") {
                    LinkSection(model: model)
                    phoneRows
                }
                group(.srcLaptop, "Your other Macs") {
                    PeerBlocks(model: model, peers: model.peers)
                    relayedMacs
                }
                devicesSection
                SourceLegend()
                section("This app") { settings }
            }
            .padding(20)
    }

    private func section<C: View>(_ title: String, @ViewBuilder _ content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(Brand.labelLarge).foregroundStyle(Brand.onSurfaceVariant)
            content()
        }
    }

    /// A group with its source glyph in the header (the phone's source groups).
    private func group<C: View>(_ glyph: BSGlyph, _ title: String, @ViewBuilder _ content: () -> C) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            GroupHeader(glyph: glyph, title: title)
            content()
        }
    }

    /// The phone's devices, without those it relays from another Mac (they sit under that Mac).
    private var phoneDevices: [ShownDevice] { model.phoneOnly.filter { $0.phoneSource != "mac" } }

    /// The phone itself, then the devices only the phone knows (its Bluetooth, the watch, Home Assistant) indented under it.
    @ViewBuilder private var phoneRows: some View {
        TimelineView(.periodic(from: .now, by: 30)) { ctx in
            let now = Int64(ctx.date.timeIntervalSince1970 * 1000)
            let rows = phoneDevices
            VStack(alignment: .leading, spacing: 8) {
                if let p = model.phone, let level = p.level {
                    let at = PhoneMerge.clamp(p.readingAtMs, model.phoneReceivedAtMs)
                    let away = now - at > PeerMerge.staleMs  // DESIGN.md "stale": not connected, or a reading older than 30 min
                    FillRow(level: level, charging: p.state == "CHARGING" && !away, family: Brand.family(level: level, base: Brand.relayed, charging: p.state == "CHARGING"), height: 84, radius: 24, stale: away) {
                        PhoneContent(phone: p, line: away ? "not connected · \(StatusText.age(at, nowMs: now))" : StatusText.phoneLine(p, readingAtMs: at, nowMs: now),
                                     source: RowSource.of(group: .phone, readerSource: nil, phoneSource: nil, kind: "PHONE", isGroupDevice: true), away: away)
                    }
                    .accessibilityElement(children: .combine)
                }
                ForEach(rows.indices, id: \.self) { i in
                    let d = rows[i]
                    let src = RowSource.of(group: .phone, readerSource: d.device.src, phoneSource: d.phoneSource, kind: d.device.kind.rawValue, isGroupDevice: false)
                    if model.phone?.level != nil { NestedRow(last: i == rows.count - 1) { shownRow(d, now: now, source: src, base: Brand.relayed) } }
                    else { shownRow(d, now: now, source: src, base: Brand.relayed) }
                }
            }
        }
    }

    /// Other Macs the phone relays: each Mac's row, with the devices it reads indented under it. Devices of a Mac that sent no
    /// battery row of its own (a desktop) sit under its name.
    @ViewBuilder private var relayedMacs: some View {
        let relayed = model.phoneOnly.filter { $0.phoneSource == "mac" }
        let macNames = model.otherMacs.map { $0.via ?? $0.device.name }
        let orphanNames = Array(Set(relayed.compactMap(\.via)).subtracting(macNames)).sorted()
        if !model.otherMacs.isEmpty || !orphanNames.isEmpty {
            TimelineView(.periodic(from: .now, by: 30)) { ctx in
                let now = Int64(ctx.date.timeIntervalSince1970 * 1000)
                VStack(alignment: .leading, spacing: 8) {
                    ForEach(model.otherMacs.indices, id: \.self) { i in
                        let mac = model.otherMacs[i]
                        let name = mac.via ?? mac.device.name
                        shownRow(mac, now: now, source: RowSource.of(group: .otherMac(name), readerSource: nil, phoneSource: "mac", kind: "LAPTOP", isGroupDevice: true), base: Brand.relayed)
                        nested(relayed.filter { $0.via == name }, under: name, now: now)
                    }
                    ForEach(orphanNames, id: \.self) { name in
                        HStack(spacing: 8) {
                            GlyphView(glyph: BSGlyph.device(kind: "MAC", name: name), size: 18)
                            Text(name).font(Brand.titleMedium)
                            Text("No battery").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                        }
                        nested(relayed.filter { $0.via == name }, under: name, now: now)
                    }
                }
            }
        }
    }

    @ViewBuilder private func nested(_ rows: [ShownDevice], under mac: String, now: Int64) -> some View {
        ForEach(rows.indices, id: \.self) { i in
            NestedRow(last: i == rows.count - 1) {
                shownRow(rows[i], now: now, source: RowSource.of(group: .otherMac(mac), readerSource: nil, phoneSource: "mac", kind: rows[i].device.kind.rawValue, isGroupDevice: false), base: Brand.relayed)
            }
        }
    }

    @ViewBuilder private var devicesSection: some View {
        group(RowSource.header(.thisMac), "Bluetooth devices on this Mac") {
            if model.shown.isEmpty {
                Text(model.devicesLoaded ? "No connected device reports a battery." : "Looking for devices…")
                    .font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant).padding(.vertical, 6)
            } else {
                TimelineView(.periodic(from: .now, by: 30)) { ctx in
                    let now = Int64(ctx.date.timeIntervalSince1970 * 1000)
                    VStack(spacing: 8) {
                        ForEach(model.shown.indices, id: \.self) { i in
                            let d = model.shown[i]
                            shownRow(d, now: now, source: RowSource.of(group: .thisMac, readerSource: d.device.src, phoneSource: nil, kind: d.device.kind.rawValue, isGroupDevice: false))
                        }
                    }
                }
            }
        }
    }

    /// The corner badge of a row: plug on power and not charging (full or not), bolt while charging, ! when low; none when not connected.
    static func badge(of d: ShownDevice) -> WidgetBadge {
        guard d.connected else { return .offline }
        let charging = d.state == "CHARGING" || d.device.charging == true || d.device.leftCharging == true || d.device.rightCharging == true
        let onPower = d.state == "FULL" || d.state == "NOT_CHARGING"
        return WidgetBadge.of(charging: charging, onPower: onPower, level: d.device.level ?? d.device.caseLevel)
    }

    /// `base`: the colour level of the row (direct for this Mac's own Bluetooth devices, relayed for what comes through another device).
    private func shownRow(_ d: ShownDevice, now: Int64, source: RowSource? = nil, base: Brand.Family = Brand.direct) -> some View {
        let level = d.device.level ?? d.device.caseLevel ?? 0
        let isMac = d.device.kind == .laptop
        return FillRow(level: level, charging: d.state == "CHARGING", family: Brand.family(level: level, base: base, charging: d.state == "CHARGING"), height: partsRowHeight(d.device), radius: 20, stale: !d.connected) {
            DeviceContent(device: d.device, line: StatusText.deviceLine(d, nowMs: now, namesSource: source == nil, partsAsText: false), source: source,
                          homeAssistant: d.phoneSource == "ha", icon: d.icon, badge: Self.badge(of: d))
        }
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var settings: some View {
        VStack(alignment: .leading, spacing: 10) {
            Toggle(isOn: Binding(get: { switch model.login { case .on, .broken: return true; case .off, .unavailable: return false } }, set: { model.setLogin($0) })) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Open at login").font(Brand.bodyMedium)
                    Text(loginNote).font(Brand.labelMedium).foregroundStyle(Brand.onSurfaceVariant)
                }
            }
            .toggleStyle(.switch)
            .disabled({ if case .unavailable = model.login { return true } else { return false } }())
            if let e = model.loginError { notice(e) }
            Toggle(isOn: Binding(get: { model.lowAlerts }, set: { model.setLowAlerts($0) })) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Notify when a device is low").font(Brand.bodyMedium)
                    Text("Your phone, its devices and this Mac's Bluetooth devices, once per discharge.").font(Brand.labelMedium).foregroundStyle(Brand.onSurfaceVariant)
                }
            }
            .toggleStyle(.switch)
            if model.lowAlerts {
                Picker("At", selection: Binding(get: { model.lowAlertLevel }, set: { model.setLowAlerts(true, level: $0) })) {
                    ForEach(LowAlerts.levels, id: \.self) { Text("\($0)%").tag($0) }
                }
                .pickerStyle(.segmented).font(Brand.bodyMedium)
            }
            HStack {
                Button("Forget phone") { confirmForget() }.buttonStyle(SecondaryButton()).disabled(model.link.pairedPhones == 0)
                Spacer()
                Button("Quit battery-sync") { NSApplication.shared.terminate(nil) }.buttonStyle(SecondaryButton())
            }
        }
    }

    private func confirmForget() {
        let alert = NSAlert()
        alert.messageText = "Forget your phone?"
        alert.informativeText = "The phone stops getting this Mac's batteries until you add the Mac again on it. The history stays on this Mac."
        alert.addButton(withTitle: "Forget phone").hasDestructiveAction = true
        alert.addButton(withTitle: "Cancel")
        if alert.runModal() == .alertFirstButtonReturn { model.forgetPhone() }
    }

    private var loginNote: String {
        switch model.login {
        case .on: return "Runs in the background, with no menu bar icon."
        case .off: return "Starts only when you open it."
        case .broken(let why): return "On, but battery-sync would not start at login: \(why)."
        case .unavailable(let why): return why
        }
    }

    private func notice(_ text: String) -> some View {
        Text(text).font(Brand.bodyMedium).foregroundStyle(Brand.onErrorContainer)
            .padding(10).frame(maxWidth: .infinity, alignment: .leading)
            .background(Brand.errorContainer, in: RoundedRectangle(cornerRadius: 12))
    }
}

/// The floating panel a pairing request opens: the code to compare, Allow and Deny.
struct PairingView: View {
    @ObservedObject var model: AppModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            switch model.link.pairing {
            case .awaitingUser(let code):
                Text("Pair with your phone?").font(Brand.titleMedium)
                Text(Format.code(code)).font(Brand.numeralMedium).accessibilityLabel("Code \(code.map(String.init).joined(separator: " "))")
                Text("Allow only if your phone shows the same code.").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                HStack {
                    Button("Deny") { model.cancelPairing() }.buttonStyle(SecondaryButton()).keyboardShortcut(.cancelAction)
                    Spacer()
                    Button("Allow") { model.confirmPairing() }.buttonStyle(PrimaryButton()).keyboardShortcut(.defaultAction)
                }
            case .awaitingPhone(let code):
                Text("Code \(Format.code(code)) allowed").font(Brand.titleMedium)
                Text("Waiting for your phone to confirm.").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                HStack { Spacer(); Button("Cancel") { model.cancelPairing() }.buttonStyle(SecondaryButton()) }
            case .idle:
                Text("No pairing request").font(Brand.titleMedium)
            }
        }
        .padding(20)
        .frame(width: 340, alignment: .leading)
        .background(Brand.surface)
        .foregroundStyle(Brand.onSurface)
    }
}

/// A container filled from the start edge to `level` (DESIGN.md "the idea"); charging draws 45 degree stripes in the fill.
struct FillRow<Content: View>: View {
    let level: Int, charging: Bool, family: Brand.Family, height: CGFloat, radius: CGFloat
    /// Not connected (or an old reading): the stale family for fill, track, text and icon, never stripes.
    var stale = false
    @ViewBuilder var content: () -> Content
    @Environment(\.layoutDirection) private var direction
    private var fam: Brand.Family { stale ? Brand.stale : family }

    var body: some View {
        ZStack(alignment: .leading) {
            fam.track
            GeometryReader { geo in
                let w = geo.size.width * CGFloat(max(0, min(100, level))) / 100
                Group {
                    if charging && !stale { StripedFill(base: fam.chargeFill, stripe: fam.chargeStripe) } else { fam.fill }
                }
                .frame(width: w)
                .clipped()  // stripes stop at the level, like the plain fill
            }
            content().foregroundStyle(fam.content).padding(.horizontal, 14)
        }
        .frame(height: height)
        .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
    }
}

struct StripedFill: View {
    let base: Color, stripe: Color
    var body: some View {
        Canvas { ctx, size in
            ctx.fill(Path(CGRect(origin: .zero, size: size)), with: .color(base))
            let step: CGFloat = 12
            var x = -size.height
            while x < size.width {
                var p = Path()
                p.move(to: CGPoint(x: x, y: size.height))
                p.addLine(to: CGPoint(x: x + step / 2, y: size.height))
                p.addLine(to: CGPoint(x: x + size.height + step / 2, y: 0))
                p.addLine(to: CGPoint(x: x + size.height, y: 0))
                p.closeSubpath()
                ctx.fill(p, with: .color(stripe))
                x += step
            }
        }
    }
}

struct MacBatteryContent: View {
    let name: String
    let battery: MacBattery

    private var badge: WidgetBadge { WidgetBadge.of(charging: battery.charging, onPower: battery.external, level: battery.level) }

    private var status: String {
        if battery.charging { return battery.minutesToFull.map { "Charging · \(Format.duration(minutes: $0)) to full" } ?? "Charging" }
        if battery.external { return battery.level >= 100 ? "Full · on charger" : "Plugged in" }
        return battery.minutesToEmpty.map { "On battery · \(Format.duration(minutes: $0)) left" } ?? "On battery"
    }

    private var facts: String {
        var parts: [String] = []
        if let h = battery.healthPct { parts.append("Health \(String(format: "%.0f", h))%") }
        if let c = battery.cycles { parts.append("\(c) cycles") }
        if let t = battery.tempC { parts.append(String(format: "%.1f °C", t)) }
        return parts.joined(separator: " · ")
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                BadgedGlyph(glyph: BSGlyph.device(kind: "MAC", name: name), size: 22, badge: badge).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 4 }
                Text(name).font(Brand.titleMedium).lineLimit(1)
                Spacer(minLength: 8)
                Text("\(battery.level)%").font(Brand.numeralMedium)
            }
            SourceLine(source: RowSource.of(group: .thisMac, readerSource: nil, phoneSource: nil, kind: "MAC", isGroupDevice: true), text: status)
            if !facts.isEmpty { Text(facts).font(Brand.bodyMedium).lineLimit(1) }
        }
    }
}

/// The phone's row: name, level, charge words with age, health and temperature.
struct PhoneContent: View {
    let phone: PhoneInfo
    let line: String
    var source: RowSource? = nil
    /// Not connected: the link-break badge instead of the state badge.
    var away = false

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                BadgedGlyph(glyph: .phone, size: 20, badge: away ? .offline : WidgetBadge.of(charging: phone.state == "CHARGING", onPower: phone.state == "FULL" || phone.state == "NOT_CHARGING", level: phone.level)).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 4 }
                Text(phone.name ?? "Your phone").font(Brand.titleMedium).lineLimit(1)
                Spacer(minLength: 8)
                Text("\(phone.level ?? 0)%").font(Brand.titleLarge)
            }
            SourceLine(source: source, text: line)
            if let f = StatusText.phoneFacts(phone) { Text(f).font(Brand.bodyMedium).lineLimit(1) }
        }
    }
}

struct DeviceContent: View {
    let device: BtDevice
    /// The second line; the parts (or "Connected") when not given.
    var line: String? = nil
    /// How the reading got here, drawn before the second line.
    var source: RowSource? = nil
    /// A Home Assistant entity: the house glyph, as on the phone.
    var homeAssistant = false
    /// The icon the user picked on the phone; it replaces the kind's glyph.
    var icon: String? = nil
    /// The state badge on the glyph (bolt, plug, !).
    var badge: WidgetBadge = .none
    /// Earbuds with a state of their own per part (plugged, not connected).
    var partBadges: [WidgetBadge?] = [nil, nil, nil]

    /// Without a given line: "Connected" (parts, when there are some, are drawn as bud glyphs).
    private var plain: String { device.hasParts ? "" : "Connected" }

    var body: some View {
        HStack(spacing: 12) {
            BadgedGlyph(glyph: BSGlyph.device(kind: device.kind.rawValue, minorType: device.minorType, name: device.name, homeAssistant: homeAssistant, icon: icon), size: 24, badge: badge).frame(width: 28)
            VStack(alignment: .leading, spacing: 1) {
                Text(device.name).font(Brand.titleMedium).lineLimit(1)
                SourceLine(source: source, text: line ?? plain, parts: device, partBadges: partBadges)
            }
            Spacer(minLength: 8)
            if let l = device.level { Text("\(l)%").font(Brand.titleMedium) }
        }
    }
}

/// The phone part of the status window: paired or not, connected now or the last sync, and how much history it has.
struct LinkSection: View {
    @ObservedObject var model: AppModel

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            switch model.link.pairing {
            case .awaitingUser(let code):
                Text("Pairing request · code \(Format.code(code))").font(Brand.titleMedium)
                HStack {
                    Button("Deny") { model.cancelPairing() }.buttonStyle(SecondaryButton())
                    Button("Allow") { model.confirmPairing() }.buttonStyle(PrimaryButton())
                }
            case .awaitingPhone(let code):
                Text("Code \(Format.code(code)) allowed · waiting for your phone").font(Brand.titleMedium)
            case .idle:
                TimelineView(.periodic(from: .now, by: 30)) { _ in VStack(alignment: .leading, spacing: 4) { idle } }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder private var idle: some View {
        if model.link.pairedPhones == 0 {
            Text("No phone paired").font(Brand.titleMedium)
            Text("On your phone open battery-sync, then Settings > Add Mac. This Mac asks you to allow it.")
                .font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant).fixedSize(horizontal: false, vertical: true)
        } else {
            let sync = model.link.lastSyncMs.map { "last sync \(Format.ago(from: $0))" } ?? "not synced yet"
            Text(model.link.phoneConnected ? "Phone connected · \(sync)" : "Phone paired · \(sync)").font(Brand.titleMedium)
            if let note = model.sleepNote {
                Text(note).font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant).fixedSize(horizontal: false, vertical: true)
            }
        }
        Text(Format.history(count: model.historyCount, oldestMs: model.historyOldestMs, waiting: model.historyWaiting, paired: model.link.pairedPhones > 0))
            .font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant).fixedSize(horizontal: false, vertical: true)
    }
}

struct PrimaryButton: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(Brand.labelLarge)
            .padding(.horizontal, 16).padding(.vertical, 6)
            .foregroundStyle(Brand.onPrimary)
            .background(Brand.primary.opacity(configuration.isPressed ? 0.8 : 1), in: Capsule())
    }
}

struct SecondaryButton: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(Brand.labelLarge)
            .padding(.horizontal, 16).padding(.vertical, 6)
            .foregroundStyle(Brand.onSurface)
            .background(Brand.surfaceContainerHigh.opacity(configuration.isPressed ? 0.7 : 1), in: Capsule())
            .overlay(Capsule().stroke(Brand.outlineVariant, lineWidth: 1))
    }
}

/// Shown at the top of the window while this build may not read its pairing keys (KeyAccess.swift). The button reads them with
/// the system prompt allowed; choosing Always Allow there clears this within a minute.
struct KeyAccessNotice: View {
    @ObservedObject var model: AppModel

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                GlyphView(glyph: .key, size: 18)
                Text(KeyAccessText.title).font(Brand.titleMedium).fixedSize(horizontal: false, vertical: true)
            }
            Text(KeyAccessText.body).font(Brand.bodyMedium).fixedSize(horizontal: false, vertical: true)
            Text("Click the button, then choose Always Allow in the macOS prompt.").font(Brand.bodyMedium).fixedSize(horizontal: false, vertical: true)
            if let until = model.keySnoozedUntil, until > Date() {
                Text("Snoozed until \(Format.clock(until)): no menu bar item or notification till then.").font(Brand.labelMedium).fixedSize(horizontal: false, vertical: true)
            }
            Button(KeyAccessText.button) { model.checkKeyAccess(allowUI: true) }.buttonStyle(PrimaryButton())
        }
        .foregroundStyle(Brand.onErrorContainer)
        .padding(14)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Brand.errorContainer, in: RoundedRectangle(cornerRadius: 16))
        .accessibilityElement(children: .contain)
    }
}
