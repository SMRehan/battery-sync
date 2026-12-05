import BatterySyncMacCore
import BatterySyncWidgetData
import SwiftUI
import UserNotifications

/// One of battery-sync's own glyphs (BSGlyph, the phone's art), drawn in the current foreground colour. Decorative unless a
/// `label` is given.
struct GlyphView: View {
    let glyph: BSGlyph
    var size: CGFloat = 22
    var label: String? = nil

    var body: some View {
        Canvas { ctx, sz in
            for p in glyph.cgPaths(in: CGRect(origin: .zero, size: sz)) {
                ctx.fill(Path(p.path), with: .foreground, style: FillStyle(eoFill: p.evenOdd))
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(label == nil)
        .accessibilityLabel(label ?? "")
    }
}

/// The state badge on a device glyph (the phone's corner badge): a bolt while charging, the plug when on power and not charging,
/// "!" when low. A filled disc in the row's own colour with the symbol cut out of it, so it reads on any fill.
struct StateBadgeView: View {
    let badge: WidgetBadge
    var size: CGFloat = 12

    var label: String? {
        switch badge {
        case .none: return nil
        case .charging: return "Charging"
        case .plug: return "Plugged in"
        case .low: return "Low"
        case .offline: return "Not connected"
        }
    }

    var body: some View {
        if badge != .none {
            ZStack {
                Circle().fill(.foreground)
                switch badge {
                case .charging: GlyphView(glyph: .bolt, size: size * 0.95).blendMode(.destinationOut)
                case .plug: GlyphView(glyph: .plug, size: size * 0.95).blendMode(.destinationOut)
                case .offline: GlyphView(glyph: .offline, size: size * 0.95).blendMode(.destinationOut)
                default: GlyphView(glyph: .low, size: size * 0.95).blendMode(.destinationOut)
                }
            }
            .compositingGroup()
            .frame(width: size, height: size)
            .accessibilityHidden(true)
        }
    }
}

/// A glyph with its state badge at the bottom trailing corner.
struct BadgedGlyph: View {
    let glyph: BSGlyph
    let size: CGFloat
    var badge: WidgetBadge = .none
    var body: some View {
        GlyphView(glyph: glyph, size: size)
            .overlay(alignment: .bottomTrailing) { StateBadgeView(badge: badge, size: max(10, size * 0.58)).offset(x: size * 0.22, y: size * 0.18) }
    }
}

/// The earbud parts as the left bud, right bud and case glyphs with their levels (never the letters L, R, C), each with a bolt badge
/// while that part charges.
struct PartsStrip: View {
    let device: BtDevice
    /// A part's own state when the source knows it (plugged, not connected); charging comes from the device's flags.
    var left: WidgetBadge? = nil, right: WidgetBadge? = nil, caseBadge: WidgetBadge? = nil

    private func badges() -> [WidgetBadge?] { [left, right, caseBadge] }

    private var parts: [(BSGlyph, Int, Bool, String)] {
        var p: [(BSGlyph, Int, Bool, String)] = []
        if let l = device.left { p.append((.budLeft, l, device.leftCharging == true, "Left bud")) }
        if let r = device.right { p.append((.budRight, r, device.rightCharging == true, "Right bud")) }
        if let c = device.caseLevel { p.append((.budCase, c, device.caseCharging == true, "Case")) }
        return p
    }

    var body: some View {
        HStack(spacing: 8) {
            ForEach(parts.indices, id: \.self) { i in
                let (g, level, charging, name) = parts[i]
                let slot = g == .budLeft ? 0 : (g == .budRight ? 1 : 2)
                let badge = badges()[slot] ?? (charging ? .charging : .none)
                HStack(spacing: 2) {
                    BadgedGlyph(glyph: g, size: 14, badge: badge).padding(.trailing, 2)
                    Text("\(level)%").font(Brand.bodyMedium)
                }
                .opacity(badge == .offline ? 0.55 : 1)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("\(name) \(level)%\(StateBadgeView(badge: badge).label.map { ", " + $0.lowercased() } ?? "")")
            }
        }
        .fixedSize()
    }
}

/// Height of a device row: earbuds with parts need one more line.
func partsRowHeight(_ d: BtDevice) -> CGFloat { d.hasParts ? 82 : 64 }

/// A row's second line led by its source glyph (the phone's list rows do the same): how the reading got here.
struct SourceLine: View {
    let source: RowSource?
    let text: String
    /// Earbuds with parts: drawn as bud glyphs before the text.
    var parts: BtDevice? = nil
    var partBadges: [WidgetBadge?] = [nil, nil, nil]

    var body: some View {
        if let d = parts, d.hasParts {
            // Earbuds: the parts on their own line, the words under them (the row is taller, see `partsRowHeight`).
            VStack(alignment: .leading, spacing: 1) {
                HStack(alignment: .firstTextBaseline, spacing: 5) {
                    if let s = source { GlyphView(glyph: s.glyph, size: 13, label: s.label).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 } }
                    PartsStrip(device: d, left: partBadges[0], right: partBadges[1], caseBadge: partBadges[2]).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 3 }
                }
                if !text.isEmpty { Text(text).font(Brand.bodyMedium).lineLimit(1).fixedSize(horizontal: true, vertical: false) }
            }
            .accessibilityElement(children: .combine)
        } else {
            HStack(alignment: .firstTextBaseline, spacing: 5) {
                if let s = source {
                    GlyphView(glyph: s.glyph, size: 13, label: s.label).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 }
                }
                if !text.isEmpty { Text(text).font(Brand.bodyMedium).lineLimit(1) }
            }
            .accessibilityElement(children: .combine)
        }
    }
}

/// A row relayed by the group's own device (under the phone, under another Mac): indented 28 pt with a 2 pt guide line that joins
/// it to the row above, as the phone draws devices under a Mac. `last` ends the line at the row's middle.
struct NestedRow<Content: View>: View {
    let last: Bool
    /// The gap to the row above (the VStack's spacing), drawn as part of the line so the branch reads as one.
    var gap: CGFloat = 8
    @ViewBuilder var content: () -> Content

    var body: some View {
        content()
            .padding(.leading, 28)
            .background(alignment: .topLeading) {
                GeometryReader { g in
                    Path { p in
                        let x: CGFloat = 14, mid = g.size.height / 2
                        p.move(to: CGPoint(x: x, y: -gap))
                        p.addLine(to: CGPoint(x: x, y: last ? mid : g.size.height + gap))
                        p.move(to: CGPoint(x: x, y: mid))
                        p.addLine(to: CGPoint(x: 26, y: mid))
                    }
                    .stroke(Brand.outlineVariant, lineWidth: 2)
                }
            }
    }
}

/// A group's title with its source glyph (the phone's SourceGroupHeader): this Mac's Bluetooth, the phone, another Mac.
struct GroupHeader: View {
    let glyph: BSGlyph
    let title: String

    var body: some View {
        HStack(spacing: 8) {
            GlyphView(glyph: glyph, size: 16)
            Text(title).font(Brand.labelLarge)
        }
        .foregroundStyle(Brand.onSurfaceVariant)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
    }
}

/// "Where readings come from": the glyphs of the window, one line each.
struct SourceLegend: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("Where readings come from").font(Brand.labelLarge).foregroundStyle(Brand.onSurfaceVariant)
            ForEach(RowSource.legend, id: \.glyph) { r in
                HStack(spacing: 8) {
                    GlyphView(glyph: r.glyph, size: 14)
                    Text(r.label).font(Brand.bodyMedium)
                }
                .foregroundStyle(Brand.onSurfaceVariant)
                .accessibilityElement(children: .combine)
            }
        }
    }
}

extension BSGlyph {
    /// The glyph as a notification's picture (the phone's icon for the device, or its kind's): a PNG badge in a temporary file, which the
    /// system takes over.
    func notificationAttachment() -> UNNotificationAttachment? {
        guard let png = badgePNG() else { return nil }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("glyph-\(UUID().uuidString).png")
        guard (try? png.write(to: url)) != nil else { return nil }
        return try? UNNotificationAttachment(identifier: rawValue, url: url, options: nil)
    }
}
