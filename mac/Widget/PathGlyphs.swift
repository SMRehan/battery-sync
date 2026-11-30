import SwiftUI

/// The data-path glyph of a cell (design legend): SF Symbols where macOS has one; Bluetooth is drawn from Material Symbols Rounded
/// "bluetooth" (Apache 2.0, design/icons/android/ic_bs_bluetooth.xml) since SF Symbols has no Bluetooth glyph.
struct PathGlyphView: View {
    let glyph: WidgetSource.PathGlyph
    var size: CGFloat = 10

    var body: some View {
        switch glyph {
        case .bluetooth: MaterialPath(BluetoothGlyph.path).fill(style: FillStyle(eoFill: true)).frame(width: size, height: size)
        case .sync: symbol("arrow.triangle.2.circlepath")
        case .phone: symbol("smartphone")
        case .laptop: symbol("laptopcomputer")
        case .desktop: symbol("desktopcomputer")
        case .home: symbol("house")
        }
    }

    private func symbol(_ name: String) -> some View {
        Image(systemName: name).font(.system(size: size * 0.9, weight: .semibold)).frame(width: size, height: size)
    }
}

enum BluetoothGlyph {
    static let path = "M440-137v-247L284-228q-11 11-28 11t-28-11q-11-11-11-28t11-28l196-196-196-196q-11-11-11-28t11-28q11-11 28-11t28 11l156 156v-247q0-18 12-29.5t28-11.5q8 0 15 3t13 9l172 172q6 6 8.5 13t2.5 15q0 8-2.5 15t-8.5 13L536-480l144 144q6 6 8.5 13t2.5 15q0 8-2.5 15t-8.5 13L508-108q-6 6-13 9t-15 3q-16 0-28-11.5T440-137Zm80-439 76-76-76-74v150Zm0 342 76-74-76-76v150Z"
}

/// A Material Symbols path (960 viewport, y from -960 to 0), filled with even-odd. Supports M L H V Q T C S Z, absolute and relative.
struct MaterialPath: Shape {
    let data: String
    init(_ data: String) { self.data = data }

    func path(in rect: CGRect) -> Path {
        let raw = Self.parse(data)
        let scale = min(rect.width, rect.height) / 960
        let t = CGAffineTransform(translationX: rect.minX, y: rect.minY + 960 * scale).scaledBy(x: scale, y: scale)
        return raw.applying(t)
    }

    static func parse(_ d: String) -> Path {
        var p = Path()
        var tokens: [String] = []
        var cur = ""
        for ch in d {
            if ch.isLetter {
                if !cur.isEmpty { tokens.append(cur); cur = "" }
                tokens.append(String(ch))
            } else if ch == "-" {
                if !cur.isEmpty, cur.last != "e" { tokens.append(cur); cur = "" }
                cur.append(ch)
            } else if ch == " " || ch == "," {
                if !cur.isEmpty { tokens.append(cur); cur = "" }
            } else if ch == ".", cur.contains(".") {
                tokens.append(cur); cur = "."
            } else {
                cur.append(ch)
            }
        }
        if !cur.isEmpty { tokens.append(cur) }

        var i = 0
        var cmd: Character = "M"
        var pt = CGPoint.zero, start = CGPoint.zero, lastCtrl: CGPoint?
        func num() -> CGFloat { defer { i += 1 }; return CGFloat(Double(tokens[i]) ?? 0) }
        while i < tokens.count {
            if let c = tokens[i].first, c.isLetter, tokens[i].count == 1 { cmd = c; i += 1; if c == "Z" || c == "z" { p.closeSubpath(); pt = start; lastCtrl = nil; continue } }
            let rel = cmd.isLowercase
            func abs(_ x: CGFloat, _ y: CGFloat) -> CGPoint { rel ? CGPoint(x: pt.x + x, y: pt.y + y) : CGPoint(x: x, y: y) }
            switch cmd.uppercased().first! {
            case "M":
                pt = abs(num(), num()); start = pt; p.move(to: pt); lastCtrl = nil
                cmd = rel ? "l" : "L"
            case "L": pt = abs(num(), num()); p.addLine(to: pt); lastCtrl = nil
            case "H": let x = num(); pt = CGPoint(x: rel ? pt.x + x : x, y: pt.y); p.addLine(to: pt); lastCtrl = nil
            case "V": let y = num(); pt = CGPoint(x: pt.x, y: rel ? pt.y + y : y); p.addLine(to: pt); lastCtrl = nil
            case "Q":
                let c = abs(num(), num()); let e = abs(num(), num())
                p.addQuadCurve(to: e, control: c); lastCtrl = c; pt = e
            case "T":
                let c = lastCtrl.map { CGPoint(x: 2 * pt.x - $0.x, y: 2 * pt.y - $0.y) } ?? pt
                let e = abs(num(), num())
                p.addQuadCurve(to: e, control: c); lastCtrl = c; pt = e
            case "C":
                let c1 = abs(num(), num()); let c2 = abs(num(), num()); let e = abs(num(), num())
                p.addCurve(to: e, control1: c1, control2: c2); lastCtrl = nil; pt = e
            case "S":
                let c2 = abs(num(), num()); let e = abs(num(), num())
                p.addCurve(to: e, control1: pt, control2: c2); lastCtrl = nil; pt = e
            default: i += 1
            }
        }
        return p
    }
}
