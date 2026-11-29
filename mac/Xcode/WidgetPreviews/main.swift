import AppKit
import SwiftUI
import WidgetKit

// Dev aid: renders the widget views with the sample devices to PNGs (small, medium, large; light and dark) plus the Control Center
// control's content, without WidgetKit's host. Build and run with mac/Xcode/render-previews.sh <out-dir>.
// Sizes are macOS's widget sizes in points with the default 16 pt content margins.

let out = URL(fileURLWithPath: CommandLine.arguments.dropFirst().first ?? ".", isDirectory: true)
try? FileManager.default.createDirectory(at: out, withIntermediateDirectories: true)
let now = Date()
let entry = DevicesEntry(date: now, snapshot: WidgetSamples.snapshot(nowMs: Int64(now.timeIntervalSince1970 * 1000)), isSample: true)

struct Framed: View {
    let family: WidgetFamily
    let size: CGSize
    let scheme: ColorScheme
    var body: some View {
        DevicesWidgetView(entry: entry, familySize: family)
            .padding(16)
            .frame(width: size.width, height: size.height)
            .background(WidgetPalette.background)
            .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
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
}
