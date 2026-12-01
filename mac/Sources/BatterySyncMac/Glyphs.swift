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

/// A row's second line led by its source glyph (the phone's list rows do the same): how the reading got here.
struct SourceLine: View {
    let source: RowSource?
    let text: String

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 5) {
            if let s = source {
                GlyphView(glyph: s.glyph, size: 13, label: s.label).alignmentGuide(.firstTextBaseline) { $0[.bottom] - 2 }
            }
            Text(text).font(Brand.bodyMedium).lineLimit(1)
        }
        .accessibilityElement(children: .combine)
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
