import AppKit
import BatterySyncMacCore
import SwiftUI

struct PopoverView: View {
    @ObservedObject var model: AppModel

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            header
            if let note = model.link.bluetoothNote { notice(note) }
            if let b = model.battery {
                FillRow(level: b.level, charging: b.charging, family: Brand.family(level: b.level, base: Brand.own), height: 100, radius: 24) {
                    MacBatteryContent(name: model.macName, battery: b)
                }
                .accessibilityElement(children: .combine)
            } else {
                Text("No battery found on this Mac").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
            }
            devicesSection
            if let extras = model.deviceExtras { HIDPermissionNote(extras: extras) }
            Divider().overlay(Brand.outlineVariant)
            LinkSection(model: model)
            if let e = model.loginError { notice(e) }
        }
        .padding(16)
        .frame(width: 360)
        .background(Brand.surface)
        .foregroundStyle(Brand.onSurface)
        .onAppear { model.refreshBattery(); model.refreshDevices(); model.refreshLaunchAtLogin() }
    }

    private var header: some View {
        HStack {
            Text("battery-sync").font(Brand.titleLarge)
            Spacer()
            Menu {
                Toggle("Launch at login", isOn: Binding(get: { model.launchAtLogin }, set: { model.setLaunchAtLogin($0) }))
                Button("Forget phone", role: .destructive) { model.forgetPhone() }.disabled(model.link.pairedPhones == 0)
                Divider()
                Button("Quit battery-sync") { NSApplication.shared.terminate(nil) }
            } label: {
                Image(systemName: "ellipsis.circle").font(.system(size: 17))
            }
            .menuStyle(.borderlessButton).menuIndicator(.hidden).fixedSize()
            .accessibilityLabel("Menu")
        }
    }

    @ViewBuilder private var devicesSection: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Bluetooth devices").font(Brand.labelLarge).foregroundStyle(Brand.onSurfaceVariant)
            if model.devices.isEmpty {
                Text(model.devicesLoaded ? "No connected device reports a battery." : "Looking for devices...")
                    .font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant).padding(.vertical, 6)
            } else {
                ForEach(model.devices.indices, id: \.self) { i in
                    let d = model.devices[i]
                    let level = d.level ?? d.caseLevel ?? 0
                    FillRow(level: level, charging: false, family: Brand.family(level: level, base: Brand.accessory), height: 64, radius: 20) {
                        DeviceContent(device: d)
                    }
                    .accessibilityElement(children: .combine)
                }
            }
        }
    }

    private func notice(_ text: String) -> some View {
        Text(text).font(Brand.bodyMedium).foregroundStyle(Brand.onErrorContainer)
            .padding(10).frame(maxWidth: .infinity, alignment: .leading)
            .background(Brand.errorContainer, in: RoundedRectangle(cornerRadius: 12))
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

struct DeviceContent: View {
    let device: BtDevice

    private var icon: String {
        switch (device.kind, device.minorType?.lowercased() ?? "") {
        case (.earbuds, _): return "earbuds"
        case (.headphones, _): return "headphones"
        case (.speaker, _): return "hifispeaker"
        case (.controller, _): return "gamecontroller"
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
                Text(parts).font(Brand.bodyMedium).lineLimit(1)
            }
            Spacer(minLength: 8)
            if let l = device.level { Text("\(l)%").font(Brand.titleMedium) }
        }
    }
}

struct LinkSection: View {
    @ObservedObject var model: AppModel

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            switch model.link.pairing {
            case .awaitingUser(let code):
                Text("Pair with your phone?").font(Brand.titleMedium)
                Text(Format.code(code)).font(Brand.numeralMedium)
                Text("Check that your phone shows the same code, then confirm here.").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                HStack {
                    Button("Confirm") { model.confirmPairing() }.buttonStyle(PrimaryButton())
                    Button("Cancel") { model.cancelPairing() }.buttonStyle(SecondaryButton())
                }
            case .awaitingPhone(let code):
                Text("Code \(Format.code(code)) confirmed here").font(Brand.titleMedium)
                Text("Waiting for your phone to confirm.").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                Button("Cancel") { model.cancelPairing() }.buttonStyle(SecondaryButton())
            case .idle:
                idleLine
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    @ViewBuilder private var idleLine: some View {
        TimelineView(.periodic(from: .now, by: 30)) { _ in
            if model.link.pairedPhones == 0 {
                VStack(alignment: .leading, spacing: 2) {
                    Text("No phone paired").font(Brand.titleMedium)
                    Text("Pair a phone: open battery-sync on it, then Add Mac.").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                }
            } else {
                let sync = model.link.lastSyncMs.map { "last sync \(Format.ago(from: $0))" } ?? "not synced yet"
                Text("\(model.link.phoneConnected ? "Phone connected" : "Phone paired") · \(sync)").font(Brand.titleMedium)
            }
        }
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
