import AppKit
import BatterySyncMacCore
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
                    FillRow(level: b.level, charging: b.charging, family: Brand.family(level: b.level, base: Brand.own), height: 100, radius: 24) {
                        MacBatteryContent(name: model.macName, battery: b)
                    }
                    .accessibilityElement(children: .combine)
                } else {
                    Text("No battery found on this Mac").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                }
                section("Phone") {
                    LinkSection(model: model)
                    phoneRows
                }
                section("Your other Macs") {
                    PeerBlocks(model: model, peers: model.peers)
                    if !model.otherMacs.isEmpty {
                        TimelineView(.periodic(from: .now, by: 30)) { ctx in
                            let now = Int64(ctx.date.timeIntervalSince1970 * 1000)
                            VStack(spacing: 8) { ForEach(model.otherMacs.indices, id: \.self) { i in shownRow(model.otherMacs[i], now: now) } }
                        }
                    }
                }
                devicesSection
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

    /// The phone itself and the devices only the phone knows (its Bluetooth, the watch, Home Assistant).
    @ViewBuilder private var phoneRows: some View {
        TimelineView(.periodic(from: .now, by: 30)) { ctx in
            let now = Int64(ctx.date.timeIntervalSince1970 * 1000)
            VStack(alignment: .leading, spacing: 8) {
                if let p = model.phone, let level = p.level {
                    let at = PhoneMerge.clamp(p.readingAtMs, model.phoneReceivedAtMs)
                    FillRow(level: level, charging: p.state == "CHARGING", family: Brand.family(level: level, base: Brand.own), height: 84, radius: 24) {
                        PhoneContent(phone: p, line: StatusText.phoneLine(p, readingAtMs: at, nowMs: now))
                    }
                    .accessibilityElement(children: .combine)
                }
                ForEach(model.phoneOnly.indices, id: \.self) { i in shownRow(model.phoneOnly[i], now: now) }
            }
        }
    }

    @ViewBuilder private var devicesSection: some View {
        section("Bluetooth devices on this Mac") {
            if model.shown.isEmpty {
                Text(model.devicesLoaded ? "No connected device reports a battery." : "Looking for devices…")
                    .font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant).padding(.vertical, 6)
            } else {
                TimelineView(.periodic(from: .now, by: 30)) { ctx in
                    let now = Int64(ctx.date.timeIntervalSince1970 * 1000)
                    VStack(spacing: 8) { ForEach(model.shown.indices, id: \.self) { i in shownRow(model.shown[i], now: now) } }
                }
            }
        }
    }

    private func shownRow(_ d: ShownDevice, now: Int64) -> some View {
        let level = d.device.level ?? d.device.caseLevel ?? 0
        return FillRow(level: level, charging: d.state == "CHARGING", family: Brand.family(level: level, base: Brand.accessory), height: 64, radius: 20) {
            DeviceContent(device: d.device, line: StatusText.deviceLine(d, nowMs: now))
        }
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var settings: some View {
        VStack(alignment: .leading, spacing: 10) {
            Toggle(isOn: Binding(get: { model.login == .on || model.login == .needsApproval || model.login == .needsReregister }, set: { model.setLogin($0) })) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Open at login").font(Brand.bodyMedium)
                    Text(loginNote).font(Brand.labelMedium).foregroundStyle(Brand.onSurfaceVariant)
                }
            }
            .toggleStyle(.switch)
            .disabled({ if case .unavailable = model.login { return true } else { return false } }())
            if model.login == .needsApproval {
                Button("Open Login Items settings") { LoginItem.openSettings() }.buttonStyle(SecondaryButton())
            }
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
        case .needsApproval: return "Allow battery-sync in System Settings > General > Login Items."
        case .needsReregister: return "Needs re-registering after the update: turn it off and on."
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
    @ViewBuilder var content: () -> Content
    @Environment(\.layoutDirection) private var direction

    var body: some View {
        ZStack(alignment: .leading) {
            family.track
            GeometryReader { geo in
                let w = geo.size.width * CGFloat(max(0, min(100, level))) / 100
                Group {
                    if charging { StripedFill(base: family.chargeFill, stripe: family.chargeStripe) } else { family.fill }
                }
                .frame(width: w)
            }
            content().foregroundStyle(family.content).padding(.horizontal, 14)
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

    private var status: String {
        if battery.charging { return battery.minutesToFull.map { "Charging · \(Format.duration(minutes: $0)) to full" } ?? "Charging" }
        if battery.external { return battery.level >= 100 ? "Plugged in · full" : "Plugged in · holding at \(battery.level)%" }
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
                Image(systemName: "laptopcomputer").font(.system(size: 20))
                Text(name).font(Brand.titleMedium).lineLimit(1)
                Spacer(minLength: 8)
                Text("\(battery.level)%").font(Brand.numeralMedium)
            }
            Text(status).font(Brand.bodyMedium).lineLimit(1)
            if !facts.isEmpty { Text(facts).font(Brand.bodyMedium).lineLimit(1) }
        }
    }
}

/// The phone's row: name, level, charge words with age, health and temperature.
struct PhoneContent: View {
    let phone: PhoneInfo
    let line: String

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Image(systemName: "iphone").font(.system(size: 18))
                Text(phone.name ?? "Your phone").font(Brand.titleMedium).lineLimit(1)
                Spacer(minLength: 8)
                Text("\(phone.level ?? 0)%").font(Brand.titleLarge)
            }
            Text(line).font(Brand.bodyMedium).lineLimit(1)
            if let f = StatusText.phoneFacts(phone) { Text(f).font(Brand.bodyMedium).lineLimit(1) }
        }
    }
}

struct DeviceContent: View {
    let device: BtDevice
    /// The second line; the parts (or "Connected") when not given.
    var line: String? = nil

    private var icon: String {
        switch (device.kind, device.minorType?.lowercased() ?? "") {
        case (.earbuds, _): return "earbuds"
        case (.headphones, _): return "headphones"
        case (.speaker, _): return "hifispeaker"
        case (.controller, _): return "gamecontroller"
        case (.laptop, _): return "laptopcomputer"
        case (.watch, _): return "applewatch"
        case (.phone, _): return "iphone"
        case (.car, _): return "car"
        case (.stylus, _): return "pencil.tip"
        case (_, "keyboard"): return "keyboard"
        case (_, "mouse"): return "computermouse"
        case (_, "trackpad"): return "rectangle.and.hand.point.up.left"
        default: return "dot.radiowaves.left.and.right"
        }
    }

    private var parts: String {
        guard device.hasParts else { return "Connected" }
        var p: [String] = []
        if let l = device.left { p.append("L \(l)%") }
        if let r = device.right { p.append("R \(r)%") }
        if let c = device.caseLevel { p.append("Case \(c)%") }
        return p.joined(separator: " · ")
    }

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: icon).font(.system(size: 22)).frame(width: 28)
            VStack(alignment: .leading, spacing: 1) {
                Text(device.name).font(Brand.titleMedium).lineLimit(1)
                Text(line ?? parts).font(Brand.bodyMedium).lineLimit(1)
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
                Image(systemName: "key.fill").font(.system(size: 15))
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
