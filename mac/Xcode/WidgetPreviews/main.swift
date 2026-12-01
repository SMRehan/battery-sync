import AppKit
import SwiftUI
import WidgetKit

// Dev aid: renders the widget views with the sample devices to PNGs (small, medium, large; light and dark) plus the Control Center
// control's content, without WidgetKit's host. Build and run with mac/Xcode/render-previews.sh <out-dir>.
// Sizes are macOS's widget sizes in points with the default 16 pt content margins.

let out = URL(fileURLWithPath: CommandLine.arguments.dropFirst().first { !$0.hasPrefix("--") } ?? ".", isDirectory: true)
try? FileManager.default.createDirectory(at: out, withIntermediateDirectories: true)
let now = Date()
// `--no-picked-icons` draws the devices with their kinds' icons (the "before" of a comparison with the icons picked on the phone).
let pickedIcons = !CommandLine.arguments.contains("--no-picked-icons")
let entry = DevicesEntry(date: now, snapshot: WidgetSamples.snapshot(nowMs: Int64(now.timeIntervalSince1970 * 1000), pickedIcons: pickedIcons), isSample: true)

struct Framed: View {
    let family: WidgetFamily
    let size: CGSize
    let scheme: ColorScheme
    var monochrome = false
    var body: some View {
        DevicesWidgetView(entry: entry, familySize: family, monochrome: monochrome)
            .padding(16)
            .frame(width: size.width, height: size.height)
            .background { if monochrome { Color.gray.opacity(0.35) } else { WidgetPalette.background } }
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .padding(20)
            .background(scheme == .dark ? Color(white: 0.12) : Color(white: 0.86))
            .environment(\.colorScheme, scheme)
    }
}

/// Approximation of the Control Center control (260 x 64): ring + "name · %" + path glyph + reason.
struct ControlMock: View {
    let scheme: ColorScheme
    var body: some View {
        let snap = entry.snapshot!
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        let item = WidgetPriority.mostUrgent(snap, nowMs: nowMs)!
        let palette = WidgetPalette(scheme: scheme)
        HStack(spacing: 10) {
            LevelRing(item: item, family: palette.family(item, lowLevel: snap.lowLevel), lowLevel: snap.lowLevel, diameter: 40, stroke: 4.5)
            VStack(alignment: .leading, spacing: 2) {
                Text("\(item.name) · \(item.level)%").font(WidgetType.font(13, weight: .semibold)).foregroundStyle(palette.content)
                HStack(spacing: 3) {
                    PathGlyphView(glyph: item.pathGlyph, size: 9)
                    Text(WidgetPriority.reason(item, nowMs: nowMs, lowLevel: snap.lowLevel) ?? "").font(WidgetType.font(11))
                }
                .foregroundStyle(palette.muted)
            }
            Spacer()
        }
        .padding(.horizontal, 12)
        .frame(width: 260, height: 64)
        .background(WidgetPalette.background.clipShape(Capsule()))
        .padding(20)
        .background(scheme == .dark ? Color(white: 0.12) : Color(white: 0.86))
        .environment(\.colorScheme, scheme)
    }
}

@MainActor func render(_ view: some View, to name: String) {
    let r = ImageRenderer(content: view)
    r.scale = 2
    guard let cg = r.cgImage, let png = NSBitmapImageRep(cgImage: cg).representation(using: .png, properties: [:]) else {
        print("failed: \(name)"); return
    }
    try? png.write(to: out.appendingPathComponent(name))
    print(out.appendingPathComponent(name).path)
}

MainActor.assumeIsolated {
    let sizes: [(WidgetFamily, String, CGSize)] = [
        (.systemSmall, "small", CGSize(width: 170, height: 170)),
        (.systemMedium, "medium", CGSize(width: 364, height: 170)),
        (.systemLarge, "large", CGSize(width: 364, height: 382)),
    ]
    for scheme in [ColorScheme.light, .dark] {
        for (family, name, size) in sizes {
            NSApplication.shared.appearance = NSAppearance(named: scheme == .dark ? .darkAqua : .aqua)
            render(Framed(family: family, size: size, scheme: scheme), to: "widget-\(name)-\(scheme == .dark ? "dark" : "light").png")
        }
    }
    // Tinted / Clear approximation (one tone, tracks at 30 %).
    NSApplication.shared.appearance = NSAppearance(named: .darkAqua)
    render(Framed(family: .systemLarge, size: CGSize(width: 364, height: 382), scheme: .dark, monochrome: true), to: "widget-large-tinted.png")
    render(Framed(family: .systemSmall, size: CGSize(width: 170, height: 170), scheme: .dark, monochrome: true), to: "widget-small-tinted.png")
    // The control's content (macOS draws its own capsule; this shows what goes in it).
    for scheme in [ColorScheme.light, .dark] {
        NSApplication.shared.appearance = NSAppearance(named: scheme == .dark ? .darkAqua : .aqua)
        render(ControlMock(scheme: scheme), to: "control-\(scheme == .dark ? "dark" : "light").png")
    }
}
