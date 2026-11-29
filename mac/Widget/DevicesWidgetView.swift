import SwiftUI
import WidgetKit

// Layout (until the round 5 boards land): every device is a pill filled to its level (DESIGN.md "the charge is the fill of its own
// shape"), with the device glyph and its state badge at the start, the source glyph (how the reading reaches this Mac) and the
// level at the end. Small: 3 pills. Medium: 2 x 2 cells with the rate. Large: header + 7 rows with the source in words.

/// Brand tokens (design/tokens/tokens.json, scheme `brand`). Picked by colour scheme: widgets do not resolve dynamic NSColors.
struct WidgetPalette {
    struct Family { let fill: Color, track: Color, content: Color }
    let scheme: ColorScheme
    private var dark: Bool { scheme == .dark }
    private static func hex(_ v: UInt32) -> Color {
        Color(.sRGB, red: Double((v >> 16) & 0xff) / 255, green: Double((v >> 8) & 0xff) / 255, blue: Double(v & 0xff) / 255)
    }
    private func pick(_ l: UInt32, _ d: UInt32) -> Color { Self.hex(dark ? d : l) }

    /// Widget background (secondary 95 / 10); a plain colour the container can tint.
    static var background: some View { BackgroundView() }
    var content: Color { pick(0x181E0C, 0xDFE6C9) }
    var muted: Color { pick(0x46483E, 0xC6C7BA) }

    var own: Family { Family(fill: pick(0x9AB55B, 0x4F6614), track: pick(0xD0EE8C, 0x263500), content: pick(0x151F00, 0xD0EE8C)) }
    var accessory: Family { Family(fill: pick(0x68B6CA, 0x00687A), track: pick(0xACEDFF, 0x003640), content: pick(0x001F26, 0xACEDFF)) }
    var low: Family { Family(fill: pick(0xFF897D, 0xBA1A1A), track: pick(0xFFDAD6, 0x690005), content: pick(0x410002, 0xFFDAD6)) }
    var stale: Family { Family(fill: pick(0xABAC9F, 0x5D5F55), track: pick(0xE3E3D6, 0x2F3128), content: pick(0x1A1C14, 0xE3E3D6)) }

    func family(_ item: WidgetItem, lowLevel: Int) -> Family {
        if !item.connected { return stale }
        if item.level <= lowLevel && !item.charging { return low }
        return item.isThisMac ? own : accessory
    }

    private struct BackgroundView: View {
        @Environment(\.colorScheme) private var scheme
        var body: some View { WidgetPalette(scheme: scheme).pick(0xEEF4D6, 0x181E0C) }
    }
}

/// Archivo when the extension bundles it (ATSApplicationFontsPath), the system font otherwise; tabular figures either way.
enum WidgetType {
    static func font(_ size: CGFloat, weight: Font.Weight = .regular, wide: Bool = false) -> Font {
        let name = NSFontManager.shared.availableFontFamilies.contains("Archivo") ? "Archivo" : nil
        let base: Font = name.map { Font.custom($0, size: size).weight(weight) } ?? .system(size: size, weight: weight)
        return (wide ? base.width(.expanded) : base).monospacedDigit()
    }
}

struct DevicesEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
    /// True for the gallery's placeholder / snapshot (sample devices).
    let isSample: Bool
}

/// Reads the family from the widget environment (the preview renderer passes it directly).
struct DevicesWidgetFamilyView: View {
    let entry: DevicesEntry
    @Environment(\.widgetFamily) private var family
    var body: some View { DevicesWidgetView(entry: entry, familySize: family) }
}

struct DevicesWidgetView: View {
    let entry: DevicesEntry
    let familySize: WidgetFamily
    @Environment(\.colorScheme) private var scheme

    private var nowMs: Int64 { Int64(entry.date.timeIntervalSince1970 * 1000) }

    var body: some View {
        let palette = WidgetPalette(scheme: scheme)
        if let snap = entry.snapshot {
            let items = WidgetPriority.ordered(snap.items, nowMs: nowMs, lowLevel: snap.lowLevel)
            if items.isEmpty {
                EmptyState(text: "Nothing is reporting a battery right now", palette: palette)
            } else {
                switch familySize {
                case .systemSmall: SmallLayout(items: Array(items.prefix(3)), snap: snap, palette: palette, nowMs: nowMs)
                case .systemMedium: MediumLayout(items: Array(items.prefix(4)), snap: snap, palette: palette, nowMs: nowMs)
                default: LargeLayout(items: Array(items.prefix(7)), snap: snap, palette: palette, nowMs: nowMs)
                }
            }
        } else {
            EmptyState(text: "Open battery-sync for Mac to start", palette: palette)
        }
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

/// Device glyph with its state badge (bolt, PLUG, !) in a small circle at the bottom trailing corner.
struct DeviceGlyph: View {
    let item: WidgetItem
    let lowLevel: Int
    let color: Color
    var size: CGFloat = 15

    var body: some View {
        Image(systemName: item.glyph)
            .font(.system(size: size, weight: .medium))
            .frame(width: size * 1.45, height: size * 1.3)
            .foregroundStyle(color)
            .overlay(alignment: .bottomTrailing) { badge.offset(x: size * 0.25, y: size * 0.2) }
            .accessibilityLabel(item.kind.capitalized)
    }

    @ViewBuilder private var badge: some View {
        let b = WidgetBadge.of(item, lowLevel: lowLevel)
        let d = size * 0.78
        switch b {
        case .none: EmptyView()
        case .charging: badgeCircle(Image(systemName: "bolt.fill").font(.system(size: d * 0.62, weight: .bold)), d: d)
        case .low: badgeCircle(Text("!").font(.system(size: d * 0.75, weight: .heavy)), d: d)
        case .plug: badgeCircle(Image(systemName: "powerplug.portrait.fill").font(.system(size: d * 0.6, weight: .bold)), d: d)
        }
    }

    private func badgeCircle(_ content: some View, d: CGFloat) -> some View {
        content.foregroundStyle(.background).frame(width: d, height: d).background(Circle().fill(color))
    }
}

/// How the reading reaches this Mac: laptop (read here) or phone (relayed), plus BT / HID / APP / HA / MAC.
struct SourceGlyph: View {
    let source: WidgetSource
    let color: Color
    var size: CGFloat = 10
    var showsTag = true

    var body: some View {
        HStack(spacing: 2) {
            Image(systemName: source.glyph).font(.system(size: size, weight: .semibold))
            if showsTag && !source.tag.isEmpty {
                Text(source.tag).font(.system(size: size * 0.82, weight: .bold, design: .rounded)).fixedSize()
            }
        }
        .foregroundStyle(color.opacity(0.85))
        .accessibilityLabel(source.label)
    }
}

/// A rounded container filled from the start edge to the level, content on top.
struct LevelPill<Content: View>: View {
    let level: Int
    let family: WidgetPalette.Family
    var radius: CGFloat = 12
    @ViewBuilder let content: () -> Content

    var body: some View {
        ZStack(alignment: .leading) {
            RoundedRectangle(cornerRadius: radius, style: .continuous).fill(family.track)
            GeometryReader { g in
                Rectangle().fill(family.fill)
                    .frame(width: g.size.width * CGFloat(max(0, min(100, level))) / 100)
                    .widgetAccentable()
            }
            .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
            content().foregroundStyle(family.content)
        }
    }
}

func percentText(_ item: WidgetItem) -> String { "\(item.level)%" }

func ageText(_ item: WidgetItem, nowMs: Int64) -> String? {
    let mins = (nowMs - item.readingAtMs) / 60_000
    guard mins >= 2 else { return nil }
    return mins < 60 ? "\(mins) min ago" : "\(mins / 60) h ago"
}

// MARK: Sizes

struct SmallLayout: View {
    let items: [WidgetItem]
    let snap: WidgetSnapshot
    let palette: WidgetPalette
    let nowMs: Int64

    var body: some View {
        VStack(spacing: 6) {
            ForEach(items) { item in
                let fam = palette.family(item, lowLevel: snap.lowLevel)
                LevelPill(level: item.level, family: fam) {
                    HStack(spacing: 6) {
                        DeviceGlyph(item: item, lowLevel: snap.lowLevel, color: fam.content, size: 13)
                        Spacer(minLength: 2)
                        SourceGlyph(source: item.source, color: fam.content, size: 9, showsTag: false)
                        Text(percentText(item)).font(WidgetType.font(15, weight: .semibold))
                    }
                    .padding(.horizontal, 10)
                }
                .accessibilityElement(children: .combine)
                .accessibilityLabel("\(item.name), \(item.level) percent, \(item.source.label)")
            }
            if items.count < 3 { Spacer(minLength: 0) }
        }
    }
}

struct MediumLayout: View {
    let items: [WidgetItem]
    let snap: WidgetSnapshot
    let palette: WidgetPalette
    let nowMs: Int64

    var body: some View {
        // Two rows of two; cells share the height so nothing overlaps at any margin.
        let rows = stride(from: 0, to: items.count, by: 2).map { Array(items[$0..<min($0 + 2, items.count)]) }
        VStack(spacing: 8) {
            ForEach(rows.indices, id: \.self) { r in
                HStack(spacing: 8) {
                    ForEach(rows[r]) { item in cell(item) }
                    if rows[r].count == 1 { Color.clear.frame(maxWidth: .infinity) }
                }
            }
            if rows.count == 1 { Color.clear.frame(maxHeight: .infinity) }
        }
    }

    private func cell(_ item: WidgetItem) -> some View {
        let fam = palette.family(item, lowLevel: snap.lowLevel)
        return LevelPill(level: item.level, family: fam, radius: 14) {
            VStack(alignment: .leading, spacing: 0) {
                HStack(alignment: .top) {
                    DeviceGlyph(item: item, lowLevel: snap.lowLevel, color: fam.content, size: 13)
                    Spacer(minLength: 2)
                    SourceGlyph(source: item.source, color: fam.content, size: 9)
                }
                Spacer(minLength: 0)
                HStack(alignment: .lastTextBaseline, spacing: 4) {
                    VStack(alignment: .leading, spacing: 1) {
                        Text(item.name).font(WidgetType.font(11, weight: .semibold)).lineLimit(1)
                        if let line = detail(item) {
                            Text(line).font(WidgetType.font(9.5, weight: .medium)).lineLimit(1).minimumScaleFactor(0.8)
                        }
                    }
                    Spacer(minLength: 2)
                    Text(percentText(item)).font(WidgetType.font(18, weight: .semibold, wide: true)).fixedSize()
                }
            }
            .padding(9)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .clipped()
        .accessibilityElement(children: .combine)
    }

    private func detail(_ item: WidgetItem) -> String? {
        if item.full && item.connected { return "Full · unplug" }
        if !item.connected { return "not connected" }
        if let r = item.rate, r.value != 0 { return r.text }
        return ageText(item, nowMs: nowMs)
    }
}

struct LargeLayout: View {
    let items: [WidgetItem]
    let snap: WidgetSnapshot
    let palette: WidgetPalette
    let nowMs: Int64

    var body: some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack {
                Text("Batteries").font(WidgetType.font(15, weight: .semibold))
                Spacer()
                Text(entryLine).font(WidgetType.font(11)).foregroundStyle(palette.muted)
            }
            .foregroundStyle(palette.content)
            ForEach(items) { item in row(item) }
            Spacer(minLength: 0)
        }
    }

    private var entryLine: String {
        guard snap.phonePaired else { return "No phone paired" }
        guard let at = snap.phoneReceivedAtMs else { return "Phone not seen yet" }
        let mins = (nowMs - at) / 60_000
        return mins < 2 ? "Phone just now" : (mins < 60 ? "Phone \(mins) min ago" : "Phone \(mins / 60) h ago")
    }

    private func row(_ item: WidgetItem) -> some View {
        let fam = palette.family(item, lowLevel: snap.lowLevel)
        return LevelPill(level: item.level, family: fam, radius: 13) {
            HStack(spacing: 8) {
                DeviceGlyph(item: item, lowLevel: snap.lowLevel, color: fam.content, size: 15)
                VStack(alignment: .leading, spacing: 1) {
                    Text(item.name).font(WidgetType.font(12, weight: .semibold)).lineLimit(1)
                    HStack(spacing: 4) {
                        SourceGlyph(source: item.source, color: fam.content, size: 8, showsTag: false)
                        Text(subline(item)).font(WidgetType.font(10)).lineLimit(1)
                    }
                    .opacity(0.9)
                }
                Spacer(minLength: 4)
                Text(percentText(item)).font(WidgetType.font(17, weight: .semibold, wide: true))
            }
            .padding(.horizontal, 10)
        }
        .frame(height: 38)
        .accessibilityElement(children: .combine)
    }

    /// After the hop glyph: the route in words, then the state or rate, then the age (the most useful facts first, truncation eats the end).
    private func subline(_ item: WidgetItem) -> String {
        var parts = [item.source.route]
        if item.full && item.connected { parts.append("Full · unplug") }
        else if !item.connected { parts.append("not connected") }
        else if let r = item.rate, r.value != 0 { parts.append(r.text) }
        else if let l = item.left, let r = item.right { parts.append("L \(l) · R \(r)") }
        if let age = ageText(item, nowMs: nowMs) { parts.append(age) }
        return parts.joined(separator: " · ")
    }
}
