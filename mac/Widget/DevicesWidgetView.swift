import AppKit
import SwiftUI
import WidgetKit

// Layout per the round 5 boards (design/canvas/project/AMacWidgets.dc.html, HANDOVER "Mac widgets"):
// - Small: header, 2 x 2 rings (device glyph + state badge inside), "source glyph + %" under each.
// - Medium: header, 4 rings in a row with "source glyph + %" and the name.
// - Large: header, 7 filled rows (glyph + badge, name, source glyph + reason, %), then "+N more".
// Rings: family colours, 5 pt stroke; charging = dashed inner ring + bolt badge; full on the charger = solid inner ring + plug badge.
// Order = WidgetPriority (this Mac last). Tinted / Clear rendering: everything in one tone, tracks at 30 %.

struct DevicesEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
    /// True for the gallery's placeholder / snapshot (sample devices).
    let isSample: Bool
}

/// Brand tokens (design/tokens/tokens.json, scheme `brand`), picked by colour scheme: widgets do not resolve dynamic NSColors.
struct WidgetPalette {
    struct Family {
        let fill: Color, track: Color, content: Color
        /// The glyph inside a state badge (statusGlyph: the track tone, so it reads on the content-coloured circle).
        var mono = false
        var badgeGlyph: Color { mono ? .black : track }
        init(fill: Color, track: Color, content: Color, mono: Bool = false) { self.fill = fill; self.track = track; self.content = content; self.mono = mono }
    }
    let scheme: ColorScheme
    /// Tinted or Clear (vibrant / accented): one tone, tracks at 30 %.
    var monochrome = false

    private static func hex(_ v: UInt32) -> Color {
        Color(.sRGB, red: Double((v >> 16) & 0xff) / 255, green: Double((v >> 8) & 0xff) / 255, blue: Double(v & 0xff) / 255)
    }
    private func pick(_ l: UInt32, _ d: UInt32) -> Color { Self.hex(scheme == .dark ? d : l) }

    /// Widget surface (surfaceContainer), the board's neutral card.
    static var background: some View { BackgroundView() }
    var content: Color { monochrome ? .primary : pick(0x1B1C18, 0xE4E2DC) }
    var muted: Color { monochrome ? .secondary : pick(0x46483E, 0xC6C7BA) }

    func family(_ item: WidgetItem, lowLevel: Int) -> Family {
        if monochrome { return Family(fill: .primary, track: .primary.opacity(0.3), content: .primary, mono: true) }
        if !item.connected { return Family(fill: pick(0xABAC9F, 0x5D5F55), track: pick(0xE3E3D6, 0x2F3128), content: pick(0x1A1C14, 0xE3E3D6)) }
        if item.level <= lowLevel && !item.charging {
            return Family(fill: pick(0xFF897D, 0xBA1A1A), track: pick(0xFFDAD6, 0x690005), content: pick(0x410002, 0xFFDAD6))
        }
        if item.isThisMac { return Family(fill: pick(0x9AB55B, 0x4F6614), track: pick(0xD0EE8C, 0x263500), content: pick(0x151F00, 0xD0EE8C)) }
        return Family(fill: pick(0x68B6CA, 0x00687A), track: pick(0xACEDFF, 0x003640), content: pick(0x001F26, 0xACEDFF))
    }

    private struct BackgroundView: View {
        @Environment(\.colorScheme) private var scheme
        var body: some View { WidgetPalette(scheme: scheme).pick(0xF0EEE8, 0x1F201C) }
    }
}

/// Archivo when the extension bundles it (ATSApplicationFontsPath), the system font otherwise; tabular figures either way.
enum WidgetType {
    static let hasArchivo = NSFontManager.shared.availableFontFamilies.contains("Archivo")
    static func font(_ size: CGFloat, weight: Font.Weight = .regular) -> Font {
        (hasArchivo ? Font.custom("Archivo", size: size).weight(weight) : .system(size: size, weight: weight)).monospacedDigit()
    }
}

/// Reads the family and rendering mode from the widget environment (the preview renderer passes them directly).
struct DevicesWidgetFamilyView: View {
    let entry: DevicesEntry
    @Environment(\.widgetFamily) private var family
    @Environment(\.widgetRenderingMode) private var mode
    var body: some View { DevicesWidgetView(entry: entry, familySize: family, monochrome: mode != .fullColor) }
}

struct DevicesWidgetView: View {
    let entry: DevicesEntry
    let familySize: WidgetFamily
    var monochrome = false
    @Environment(\.colorScheme) private var scheme

    private var nowMs: Int64 { Int64(entry.date.timeIntervalSince1970 * 1000) }

    var body: some View {
        let palette = WidgetPalette(scheme: scheme, monochrome: monochrome)
        VStack(alignment: .leading, spacing: 0) {
            Header(title: familySize == .systemSmall ? "Batteries" : "Batteries · most urgent first", palette: palette)
            if let snap = entry.snapshot {
                let items = WidgetPriority.ordered(snap.items, nowMs: nowMs, lowLevel: snap.lowLevel)
                if items.isEmpty {
                    EmptyState(text: "Nothing is reporting a battery right now", palette: palette)
                } else {
                    switch familySize {
                    case .systemSmall: SmallLayout(items: items, snap: snap, palette: palette)
                    case .systemMedium: MediumLayout(items: items, snap: snap, palette: palette)
                    default: LargeLayout(items: items, snap: snap, palette: palette, nowMs: nowMs)
                    }
                }
            } else {
                EmptyState(text: "Open battery-sync for Mac to start", palette: palette)
            }
        }
    }
}

struct Header: View {
    let title: String
    let palette: WidgetPalette
    var body: some View {
        HStack(spacing: 5) {
            PathGlyphView(glyph: .sync, size: 10)
            Text(title).font(WidgetType.font(11, weight: .semibold)).lineLimit(1)
        }
        .foregroundStyle(palette.content)
        .padding(.bottom, 8)
    }
}

struct EmptyState: View {
    let text: String
    let palette: WidgetPalette
    var body: some View {
        VStack(spacing: 6) {
            Image(systemName: "battery.50percent").font(.title2)
            Text(text).font(WidgetType.font(12, weight: .semibold)).multilineTextAlignment(.center)
        }
        .foregroundStyle(palette.muted)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

// MARK: Pieces

/// Device glyph with its state badge (bolt, plug, !) in a small filled circle at the bottom trailing corner.
struct DeviceGlyph: View {
    let item: WidgetItem
    let lowLevel: Int
    let family: WidgetPalette.Family
    var size: CGFloat = 15
    private var color: Color { family.content }

    var body: some View {
        WidgetGlyph(glyph: item.bsGlyph, size: size * 1.2)
            .frame(width: size * 1.4, height: size * 1.3)
            .foregroundStyle(color)
            .overlay(alignment: .bottomTrailing) { badge.offset(x: size * 0.3, y: size * 0.25) }
            .accessibilityHidden(true)
    }

    @ViewBuilder private var badge: some View {
        let d = size * 0.8
        switch WidgetBadge.of(item, lowLevel: lowLevel) {
        case .none: EmptyView()
        case .charging: badgeCircle(Image(systemName: "bolt.fill").font(.system(size: d * 0.6, weight: .bold)), d: d)
        case .offline: badgeCircle(WidgetGlyph(glyph: .offline, size: d * 0.7), d: d)
        case .low: badgeCircle(WidgetGlyph(glyph: .low, size: d * 0.7), d: d)
        case .plug: badgeCircle(WidgetGlyph(glyph: .plug, size: d * 0.7), d: d)
        }
    }

    private func badgeCircle(_ content: some View, d: CGFloat) -> some View {
        content.foregroundStyle(family.badgeGlyph).frame(width: d, height: d).background(Circle().fill(color))
    }
}

/// The level ring: track, arc from 12 o'clock, and an inner ring (dashed while charging, solid when full on the charger).
struct LevelRing: View {
    let item: WidgetItem
    let family: WidgetPalette.Family
    let lowLevel: Int
    var diameter: CGFloat = 40
    var stroke: CGFloat = 5

    var body: some View {
        let badge = WidgetBadge.of(item, lowLevel: lowLevel)
        ZStack {
            Circle().stroke(family.track, lineWidth: stroke)
            Circle().trim(from: 0, to: CGFloat(max(0, min(100, item.level))) / 100)
                .stroke(family.fill, style: StrokeStyle(lineWidth: stroke, lineCap: .round))
                .rotationEffect(.degrees(-90))
                .widgetAccentable()
            if badge == .charging || badge == .plug {
                Circle()
                    .stroke(family.fill, style: StrokeStyle(lineWidth: 1.5, dash: badge == .charging ? [2.5, 2.5] : []))
                    .padding(stroke + 2)
            }
            DeviceGlyph(item: item, lowLevel: lowLevel, family: family, size: diameter * 0.3)
        }
        .frame(width: diameter, height: diameter)
    }
}

/// "path glyph + %" under a ring.
struct RingCaption: View {
    let item: WidgetItem
    let palette: WidgetPalette
    var size: CGFloat = 11
    var body: some View {
        HStack(spacing: 3) {
            PathGlyphView(glyph: item.pathGlyph, size: size * 0.8).foregroundStyle(palette.muted)
            Text("\(item.level)%").font(WidgetType.font(size, weight: .bold)).foregroundStyle(palette.content)
        }
        .lineLimit(1)
    }
}

func spokenLabel(_ item: WidgetItem, reason: String?) -> String {
    [item.name, "\(item.level) percent", reason, item.pathLabel].compactMap { $0 }.joined(separator: ", ")
}

// MARK: Sizes

struct SmallLayout: View {
    let items: [WidgetItem]
    let snap: WidgetSnapshot
    let palette: WidgetPalette

    var body: some View {
        let shown = Array(items.prefix(4))
        Grid(horizontalSpacing: 8, verticalSpacing: 6) {
            ForEach(Array(stride(from: 0, to: shown.count, by: 2)), id: \.self) { r in
                GridRow {
                    ForEach(shown[r..<min(r + 2, shown.count)]) { cell($0) }
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
    }

    private func cell(_ item: WidgetItem) -> some View {
        VStack(spacing: 3) {
            LevelRing(item: item, family: palette.family(item, lowLevel: snap.lowLevel), lowLevel: snap.lowLevel, diameter: 36, stroke: 4.5)
            RingCaption(item: item, palette: palette, size: 10.5)
        }
        .frame(maxWidth: .infinity)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spokenLabel(item, reason: nil))
    }
}

struct MediumLayout: View {
    let items: [WidgetItem]
    let snap: WidgetSnapshot
    let palette: WidgetPalette

    var body: some View {
        HStack(alignment: .top, spacing: 6) {
            ForEach(items.prefix(4)) { item in
                VStack(spacing: 4) {
                    LevelRing(item: item, family: palette.family(item, lowLevel: snap.lowLevel), lowLevel: snap.lowLevel, diameter: 50, stroke: 5)
                    RingCaption(item: item, palette: palette, size: 11)
                    Text(item.name).font(WidgetType.font(10)).foregroundStyle(palette.muted).lineLimit(1).truncationMode(.tail)
                }
                .frame(maxWidth: .infinity)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(spokenLabel(item, reason: nil))
            }
            if items.count < 4 { ForEach(0..<(4 - items.count), id: \.self) { _ in Color.clear.frame(maxWidth: .infinity) } }
        }
        .frame(maxHeight: .infinity, alignment: .center)
    }
}

struct LargeLayout: View {
    let items: [WidgetItem]
    let snap: WidgetSnapshot
    let palette: WidgetPalette
    let nowMs: Int64
    static let rows = 7

    var body: some View {
        let shown = Array(items.prefix(Self.rows))
        VStack(alignment: .leading, spacing: 5) {
            ForEach(shown) { row($0) }
            Spacer(minLength: 0)
            if items.count > shown.count {
                Text("+\(items.count - shown.count) more").font(WidgetType.font(10, weight: .semibold)).foregroundStyle(palette.muted)
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
    }

    private func row(_ item: WidgetItem) -> some View {
        let fam = palette.family(item, lowLevel: snap.lowLevel)
        let reason = WidgetPriority.reason(item, nowMs: nowMs, lowLevel: snap.lowLevel)
        // With nothing to say, the route in words, so every row says how its reading arrives.
        let line = [reason ?? (WidgetPriority.age(item, nowMs: nowMs) == nil ? item.source.route : nil), WidgetPriority.age(item, nowMs: nowMs)]
            .compactMap { $0 }.joined(separator: " · ")
        return FilledRow(level: item.level, family: fam, stripes: WidgetBadge.of(item, lowLevel: snap.lowLevel) == .charging && item.level < 100) {
            HStack(spacing: 8) {
                DeviceGlyph(item: item, lowLevel: snap.lowLevel, family: fam, size: 13)
                VStack(alignment: .leading, spacing: 0) {
                    Text(item.name).font(WidgetType.font(11.5, weight: .semibold)).lineLimit(1)
                    HStack(spacing: 3) {
                        PathGlyphView(glyph: item.pathGlyph, size: 8)
                        if !line.isEmpty { Text(line).font(WidgetType.font(9.5)).lineLimit(1) }
                    }
                    .opacity(0.85)
                }
                Spacer(minLength: 4)
                Text("\(item.level)%").font(WidgetType.font(12.5, weight: .bold))
            }
            .padding(.horizontal, 9)
        }
        .frame(height: 38)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spokenLabel(item, reason: reason))
    }
}

/// A rounded row filled from the start edge to the level (stripes while charging), content on top.
struct FilledRow<Content: View>: View {
    let level: Int
    let family: WidgetPalette.Family
    var stripes = false
    @ViewBuilder let content: () -> Content

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: 9, style: .continuous)
        ZStack(alignment: .leading) {
            shape.fill(family.track)
            GeometryReader { g in
                ZStack(alignment: .leading) {
                    Rectangle().fill(family.fill).widgetAccentable()
                    if stripes { Stripes().fill(family.track.opacity(0.45)) }
                }
                .frame(width: g.size.width * CGFloat(max(0, min(100, level))) / 100)
                .clipped()
            }
            .clipShape(shape)
            content().foregroundStyle(family.content)
        }
    }
}

/// Diagonal charging stripes (the phone's striped fill).
struct Stripes: Shape {
    func path(in rect: CGRect) -> Path {
        var p = Path()
        let w: CGFloat = 5, gap: CGFloat = 9
        var x = rect.minX - rect.height
        while x < rect.maxX {
            p.move(to: CGPoint(x: x, y: rect.maxY))
            p.addLine(to: CGPoint(x: x + rect.height, y: rect.minY))
            p.addLine(to: CGPoint(x: x + rect.height + w, y: rect.minY))
            p.addLine(to: CGPoint(x: x + w, y: rect.maxY))
            p.closeSubpath()
            x += gap
        }
        return p
    }
}
