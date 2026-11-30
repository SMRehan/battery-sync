// Draws the Mac app icon (mac/Resources/AppIcon.icns, committed) from the design's app icon: DESIGN.md "two pills filled to different
// levels (phone over accessory) on the primary container" (phone/src/main/res/drawable/ic_launcher_foreground.xml), as a macOS
// squircle on Apple's 1024 grid (824 pt body, 100 pt margin, soft shadow). Brand colours from design/tokens (scheme brand).
//
//   swift mac/Xcode/make-icon.swift mac/Resources/AppIcon.icns [preview.png]
//   swift mac/Xcode/make-icon.swift --icon mac/Resources/AppIcon.icon
// The second form writes the Icon Composer bundle macOS 26 wants (a layered icon: solid brand fill + one layer with the pills);
// actool compiles it into Assets.car as an IconImageStack. The .icns stays for older macOS and the Command Line Tools build.
import AppKit

let out = CommandLine.arguments.dropFirst().first ?? "AppIcon.icns"
let wantsIconBundle = out == "--icon"

func color(_ hex: UInt32, _ alpha: CGFloat = 1) -> NSColor {
    NSColor(srgbRed: CGFloat((hex >> 16) & 0xff) / 255, green: CGFloat((hex >> 8) & 0xff) / 255, blue: CGFloat(hex & 0xff) / 255, alpha: alpha)
}

let container = color(0xD0EE8C)   // primary container (ic_launcher_background)
let phone = color(0x4F6614)       // primary (ic_launcher_phone)
let accessory = color(0x00687A)   // tertiary (ic_launcher_accessory)

func draw(size px: Int) -> NSBitmapImageRep {
    let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: px, pixelsHigh: px, bitsPerSample: 8, samplesPerPixel: 4,
                               hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
    rep.size = NSSize(width: px, height: px)
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
    let s = CGFloat(px) / 1024
    let ctx = NSGraphicsContext.current!.cgContext
    ctx.scaleBy(x: s, y: s)

    // Body with Apple's template shadow.
    let body = NSRect(x: 100, y: 100, width: 824, height: 824)
    let squircle = NSBezierPath(roundedRect: body, xRadius: 185.4, yRadius: 185.4)
    NSGraphicsContext.saveGraphicsState()
    let shadow = NSShadow()
    shadow.shadowColor = NSColor.black.withAlphaComponent(0.3)
    shadow.shadowBlurRadius = 28
    shadow.shadowOffset = NSSize(width: 0, height: -12)
    shadow.set()
    container.setFill()
    squircle.fill()
    NSGraphicsContext.restoreGraphicsState()

    // Two pills: phone at 82 % over an accessory at 46 % (the Android foreground, scaled to the body).
    let pillW: CGFloat = 560, pillH: CGFloat = 160, gap: CGFloat = 90
    let x = (1024 - pillW) / 2
    let top = (1024 + pillH * 2 + gap) / 2 - pillH   // AppKit's y grows upward: the phone pill is the upper one
    func pill(y: CGFloat, level: CGFloat, tint: NSColor) {
        let r = NSRect(x: x, y: y, width: pillW, height: pillH)
        let shape = NSBezierPath(roundedRect: r, xRadius: pillH / 2, yRadius: pillH / 2)
        tint.withAlphaComponent(0.25).setFill()
        shape.fill()
        NSGraphicsContext.saveGraphicsState()
        shape.addClip()
        tint.setFill()
        NSRect(x: x, y: y, width: pillW * level, height: pillH).fill()
        NSGraphicsContext.restoreGraphicsState()
    }
    pill(y: top, level: 0.82, tint: phone)
    pill(y: top - gap - pillH, level: 0.46, tint: accessory)

    NSGraphicsContext.restoreGraphicsState()
    return rep
}

/// The pills alone on a transparent 1024 canvas, the Icon Composer layer (the canvas is the icon body; macOS adds the shape,
/// the glass and the shadow).
func drawPillsLayer() -> NSBitmapImageRep {
    let px = 1024
    let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: px, pixelsHigh: px, bitsPerSample: 8, samplesPerPixel: 4,
                               hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
    NSGraphicsContext.saveGraphicsState()
    NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
    // The squircle body's 560 x 160 pills (gap 90) on 824, scaled to the 1024 canvas.
    let k: CGFloat = 1024 / 824
    let pillW = 560 * k, pillH = 160 * k, gap = 90 * k
    let x = (1024 - pillW) / 2
    let top = (1024 + pillH * 2 + gap) / 2 - pillH
    func pill(y: CGFloat, level: CGFloat, tint: NSColor) {
        let r = NSRect(x: x, y: y, width: pillW, height: pillH)
        let shape = NSBezierPath(roundedRect: r, xRadius: pillH / 2, yRadius: pillH / 2)
        tint.withAlphaComponent(0.25).setFill()
        shape.fill()
        NSGraphicsContext.saveGraphicsState()
        shape.addClip()
        tint.setFill()
        NSRect(x: x, y: y, width: pillW * level, height: pillH).fill()
        NSGraphicsContext.restoreGraphicsState()
    }
    pill(y: top, level: 0.82, tint: phone)
    pill(y: top - gap - pillH, level: 0.46, tint: accessory)
    NSGraphicsContext.restoreGraphicsState()
    return rep
}

let fm = FileManager.default
if wantsIconBundle {
    let dir = URL(fileURLWithPath: CommandLine.arguments.count > 2 ? CommandLine.arguments[2] : "AppIcon.icon")
    try? fm.removeItem(at: dir)
    try! fm.createDirectory(at: dir.appendingPathComponent("Assets"), withIntermediateDirectories: true)
    try! drawPillsLayer().representation(using: .png, properties: [:])!.write(to: dir.appendingPathComponent("Assets/pills.png"))
    let c = container.usingColorSpace(.sRGB)!
    let fill = String(format: "srgb:%.5f,%.5f,%.5f,1.00000", c.redComponent, c.greenComponent, c.blueComponent)
    let json = """
    {
      "fill" : { "solid" : "\(fill)" },
      "groups" : [
        {
          "layers" : [ { "image-name" : "pills.png", "name" : "pills" } ],
          "shadow" : { "kind" : "neutral", "opacity" : 0.5 },
          "translucency" : { "enabled" : false, "value" : 0.5 }
        }
      ],
      "supported-platforms" : { "squares" : "shared" }
    }

    """
    try! json.write(to: dir.appendingPathComponent("icon.json"), atomically: true, encoding: .utf8)
    print("Wrote \(dir.path)")
    exit(0)
}
let iconset = URL(fileURLWithPath: NSTemporaryDirectory()).appendingPathComponent("AppIcon-\(getpid()).iconset")
try? fm.removeItem(at: iconset)
try! fm.createDirectory(at: iconset, withIntermediateDirectories: true)
for base in [16, 32, 128, 256, 512] {
    for scale in [1, 2] {
        let name = scale == 1 ? "icon_\(base)x\(base).png" : "icon_\(base)x\(base)@2x.png"
        let png = draw(size: base * scale).representation(using: .png, properties: [:])!
        try! png.write(to: iconset.appendingPathComponent(name))
    }
}
let p = Process()
p.executableURL = URL(fileURLWithPath: "/usr/bin/iconutil")
p.arguments = ["-c", "icns", iconset.path, "-o", out]
try! p.run()
p.waitUntilExit()
try? fm.removeItem(at: iconset)
if p.terminationStatus != 0 { fatalError("iconutil failed") }
// Optionally a 1024 PNG for docs and previews.
if CommandLine.arguments.count > 2 {
    try! draw(size: 1024).representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: CommandLine.arguments[2]))
}
print("Wrote \(out)")
