import AppKit
import BatterySyncMacCore
import BatterySyncWidgetData
import SwiftUI

/// "Your other Macs" for directly linked peers (docs/design/mac-to-mac-link.md section 8): one block per peer with its name, the
/// link now, its battery with health and cycles and the devices it reads, plus Add another Mac, Pair again, Forget and the
/// Tailscale name.
struct PeerBlocks: View {
    @ObservedObject var model: AppModel
    @ObservedObject var peers: PeerLinkModel

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            TimelineView(.periodic(from: .now, by: 30)) { ctx in
                let now = Int64(ctx.date.timeIntervalSince1970 * 1000)
                VStack(alignment: .leading, spacing: 14) {
                    ForEach(peers.status.peers, id: \.macId) { p in
                        PeerBlock(peer: p, section: model.peerSections.first { $0.macId == p.macId }, peers: peers, now: now)
                    }
                }
            }
            AddMacBlock(peers: peers)
        }
    }
}

struct PeerBlock: View {
    let peer: PeerLinkPeerStatus
    let section: PeerSection?
    @ObservedObject var peers: PeerLinkModel
    let now: Int64
    @StateObject private var ui = PeerRowState()

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text(peer.name).font(Brand.titleMedium)
                Text(PeerText.link(transport: peer.transport, lastExchangeMs: peer.lastExchangeMs, nowMs: now))
                    .font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                if !peer.initiates { Text("Waits for \(peer.name) to connect").font(Brand.labelMedium).foregroundStyle(Brand.onSurfaceVariant) }
            }
            if peer.cantVerify { PeerNotice("Can't verify \(peer.name). Pair again if it was reinstalled.") }
            if let hint = peer.hint { PeerNotice(hint) }
            if let s = section {
                if let b = s.battery {
                    FillRow(level: b.device.level ?? 0, charging: b.state == "CHARGING", family: Brand.family(level: b.device.level ?? 0, base: Brand.relayed, charging: b.state == "CHARGING"), height: 84, radius: 24) {
                        PeerMacContent(name: s.name, level: b.device.level ?? 0, line: macLine(b),
                                       badge: WidgetBadge.of(charging: b.state == "CHARGING", onPower: b.state == "FULL" || b.state == "NOT_CHARGING", level: b.device.level), facts: s.batteryFacts.flatMap(PeerText.facts),
                                       source: RowSource.of(group: .otherMac(s.name), readerSource: nil, phoneSource: nil, kind: "MAC", isGroupDevice: true))
                    }
                    .accessibilityElement(children: .combine)
                }
                ForEach(s.devices.indices, id: \.self) { i in
                    let r = s.devices[i]
                    let level = r.shown.device.level ?? r.shown.device.caseLevel ?? 0
                    let row = FillRow(level: level, charging: r.shown.device.charging == true, family: Brand.family(level: level, base: Brand.relayed, charging: r.shown.device.charging == true), height: partsRowHeight(r.shown.device), radius: 20, stale: r.stale || !r.shown.connected) {
                        DeviceContent(device: r.shown.device, line: PeerText.deviceLine(r, nowMs: now, partsAsText: false),
                                      source: RowSource.of(group: .otherMac(s.name), readerSource: r.readerSource, phoneSource: nil, kind: r.shown.device.kind.rawValue, isGroupDevice: false),
                                      badge: !r.shown.connected ? .offline : WidgetBadge.of(charging: r.shown.device.charging == true || r.shown.device.leftCharging == true || r.shown.device.rightCharging == true, onPower: false, level: level))
                    }
                    .accessibilityElement(children: .combine)
                    // Under the Mac's own row when it has one, as the phone shows devices under a Mac.
                    if s.battery != nil { NestedRow(last: i == s.devices.count - 1) { row } } else { row }
                }
            }
            actions
        }
    }

    private func macLine(_ b: ShownDevice) -> String {
        [StatusText.charge(b.state, level: b.device.level), StatusText.age(b.readingAtMs, nowMs: now)].compactMap { $0 }.joined(separator: " · ")
    }

    @ViewBuilder private var actions: some View {
        HStack(spacing: 8) {
            Button("Pair again") { peers.pairAgain(peer.macId) }.buttonStyle(SecondaryButton())
            Button("Tailscale…") { ui.draft = peer.tailscaleHost ?? ""; ui.editingName.toggle() }.buttonStyle(SecondaryButton())
            Spacer(minLength: 0)
            Button("Forget…") { confirmForget() }.buttonStyle(SecondaryButton())
        }
        if ui.editingName {
            VStack(alignment: .leading, spacing: 6) {
                Text("What \(peer.name) last sent is filled in; edit it to reach it another way.").font(Brand.labelMedium).foregroundStyle(Brand.onSurfaceVariant)
                HStack {
                    TextField("name.tailnet.ts.net or 100.x.y.z", text: $ui.draft).textFieldStyle(.roundedBorder).font(Brand.bodyMedium)
                    Button("Save") { peers.setTailscaleName(peer.macId, ui.draft); ui.editingName = false }.buttonStyle(PrimaryButton())
                }
            }
        }
    }

    private func confirmForget() {
        let alert = NSAlert()
        alert.messageText = "Forget \(peer.name)?"
        alert.informativeText = "This Mac stops sharing batteries with it until you add it again. Your phone stays paired."
        alert.addButton(withTitle: "Forget").hasDestructiveAction = true
        alert.addButton(withTitle: "Cancel")
        if alert.runModal() == .alertFirstButtonReturn { peers.forget(peer.macId) }
    }
}

struct PeerMacContent: View {
    let name: String, level: Int, line: String
    var badge: WidgetBadge = .none
    let facts: String?
    var source: RowSource? = nil
    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                BadgedGlyph(glyph: BSGlyph.device(kind: "MAC", name: name), size: 20, badge: badge).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 4 }
                Text(name).font(Brand.titleMedium).lineLimit(1)
                Spacer(minLength: 8)
                Text("\(level)%").font(Brand.titleLarge)
            }
            SourceLine(source: source, text: line)
            if let f = facts { Text(f).font(Brand.bodyMedium).lineLimit(1) }
        }
    }
}

struct PeerNotice: View {
    let text: String
    init(_ t: String) { text = t }
    var body: some View {
        Text(text).font(Brand.bodyMedium).foregroundStyle(Brand.onErrorContainer)
            .padding(10).frame(maxWidth: .infinity, alignment: .leading)
            .background(Brand.errorContainer, in: RoundedRectangle(cornerRadius: 12))
    }
}

/// Add another Mac: opens the 2-minute window, lists Macs on the network that have it open too, and takes a Tailscale name.
struct AddMacBlock: View {
    @ObservedObject var peers: PeerLinkModel
    @StateObject private var ui = AddMacState()

    var body: some View {
        let s = peers.status
        VStack(alignment: .leading, spacing: 8) {
            if let note = s.localNetworkNote { PeerNotice(note) }
            if let p = s.pairing {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Pair with \(p.peerName)? Code \(Format.code(p.code))").font(Brand.titleMedium)
                    if p.awaitingUser {
                        Text("Allow only if \(p.peerName) shows the same code.").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                        HStack {
                            Button("Deny") { peers.cancelPairing() }.buttonStyle(SecondaryButton())
                            Button("Allow") { peers.confirmPairing() }.buttonStyle(PrimaryButton())
                        }
                    } else {
                        Text("Waiting for \(p.peerName) to confirm.").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                    }
                }
            } else if s.pairingOpen {
                VStack(alignment: .leading, spacing: 6) {
                    Text("Add another Mac · \(s.pairingSecondsLeft) s left").font(Brand.titleMedium)
                    Text("Open battery-sync on the other Mac and choose Add another Mac there too.").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                    ForEach(s.candidates, id: \.id) { c in Button(c.name) { peers.pair(with: c) }.buttonStyle(SecondaryButton()) }
                    if s.candidates.isEmpty { Text("Looking on this network…").font(Brand.labelMedium).foregroundStyle(Brand.onSurfaceVariant) }
                    if ui.byName {
                        HStack {
                            TextField("Tailscale name or 100.x.y.z", text: $ui.host).textFieldStyle(.roundedBorder).font(Brand.bodyMedium)
                            Button("Connect") { peers.pair(host: ui.host) }.buttonStyle(PrimaryButton()).disabled(ui.host.trimmingCharacters(in: .whitespaces).isEmpty)
                        }
                    } else {
                        Button("Connect by Tailscale name…") { ui.byName = true }.buttonStyle(SecondaryButton())
                    }
                    Button("Done") { peers.closePairing() }.buttonStyle(SecondaryButton())
                }
            } else {
                Button("Add another Mac") { peers.openPairing() }.buttonStyle(SecondaryButton())
                if let m = s.lastPairingMessage { Text(m).font(Brand.labelMedium).foregroundStyle(Brand.onSurfaceVariant) }
            }
        }
    }
}

/// The floating panel a Mac-to-Mac pairing opens (the same layout as the phone's): the other Mac's name, the code, Allow and Deny.
struct PeerPairingView: View {
    @ObservedObject var peers: PeerLinkModel

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let p = peers.status.pairing {
                Text("Pair with \(p.peerName)?").font(Brand.titleMedium)
                Text(Format.code(p.code)).font(Brand.numeralMedium).accessibilityLabel("Code \(p.code.map(String.init).joined(separator: " "))")
                if p.awaitingUser {
                    Text("Allow only if \(p.peerName) shows the same code.").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                    HStack {
                        Button("Deny") { peers.cancelPairing() }.buttonStyle(SecondaryButton()).keyboardShortcut(.cancelAction)
                        Spacer()
                        Button("Allow") { peers.confirmPairing() }.buttonStyle(PrimaryButton()).keyboardShortcut(.defaultAction)
                    }
                } else {
                    Text("Waiting for \(p.peerName) to confirm.").font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                    HStack { Spacer(); Button("Cancel") { peers.cancelPairing() }.buttonStyle(SecondaryButton()) }
                }
            } else {
                Text("No pairing request").font(Brand.titleMedium)
            }
        }
        .padding(20)
        .frame(width: 340, alignment: .leading)
        .background(Brand.surface)
        .foregroundStyle(Brand.onSurface)
    }
}

/// View state in small objects: the Command Line Tools SDK has no SwiftUI macro plugin, so `@State` is not available here.
final class PeerRowState: ObservableObject {
    @Published var editingName = false
    @Published var draft = ""
}

final class AddMacState: ObservableObject {
    @Published var host = ""
    @Published var byName = false
}
