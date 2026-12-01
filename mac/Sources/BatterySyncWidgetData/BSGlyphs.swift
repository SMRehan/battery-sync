import CoreGraphics
import Foundation

// battery-sync's own glyphs on the Mac (BSGlyphData.swift, generated from the phone's drawables), so the Mac app and its widgets
// draw the same device icons and data-path glyphs as the phone. The app and the widget wrap `cgPath(in:)` in a SwiftUI Shape.

public extension BSGlyph {
    /// The glyph drawn in `rect` (centred, as large as fits): one path per drawable path, each to be filled on its own (as Android
    /// draws them), with `evenOdd` saying which fill rule it takes.
    func cgPaths(in rect: CGRect) -> [(path: CGPath, evenOdd: Bool)] {
        let side = min(rect.width, rect.height)
        let ox = rect.minX + (rect.width - side) / 2, oy = rect.minY + (rect.height - side) / 2
        func p(_ x: Double, _ y: Double) -> CGPoint { CGPoint(x: ox + x * side, y: oy + y * side) }
        var out: [(path: CGPath, evenOdd: Bool)] = []
        for path in paths {
            let sub = CGMutablePath()
            let o = path.ops
            var i = 0
            while i < o.count {
                let code = Int(o[i]); i += 1
                switch code {
                case 0: sub.move(to: p(o[i], o[i + 1])); i += 2
                case 1: sub.addLine(to: p(o[i], o[i + 1])); i += 2
                case 2: sub.addQuadCurve(to: p(o[i + 2], o[i + 3]), control: p(o[i], o[i + 1])); i += 4
                case 3: sub.addCurve(to: p(o[i + 4], o[i + 5]), control1: p(o[i], o[i + 1]), control2: p(o[i + 2], o[i + 3])); i += 6
                default: sub.closeSubpath()
                }
            }
            out.append((sub, path.evenOdd))
        }
        return out
    }

    /// The device glyph, as the phone's DeviceKind icons: kind names of the shared protocol (PHONE, WATCH, EARBUDS...), the Mac's
    /// own minor types (Keyboard). Another Mac is a laptop, a desktop Mac (Mac mini, iMac...) the desktop glyph. Anything else is
    /// the Bluetooth glyph, as on the phone.
    ///
    /// A Home Assistant entity of kind OTHER is the house, as the phone's StateIcon draws it (`homeAssistant`).
    /// Mice and trackpads are the mouse glyph (the phone has no separate trackpad kind).
    static func device(kind: String, minorType: String? = nil, name: String = "", homeAssistant: Bool = false) -> BSGlyph {
        if homeAssistant, kind.uppercased() == "OTHER" { return .home }
        switch kind.uppercased() {
        case "MAC", "LAPTOP": return WidgetSource.isDesktopMac(name) ? .srcDesktop : .laptop
        case "PHONE": return .phone
        case "WATCH": return .watch
        case "EARBUDS": return .buds
        case "HEADPHONES": return .headphones
        case "SPEAKER": return .speaker
        case "CAR": return .car
        case "CONTROLLER": return .controller
        case "STYLUS": return .stylus
        case "KEYBOARD": return .keyboard
        case "MOUSE", "TRACKPAD": return .mouse
        default:
            switch minorType?.lowercased() {
            case "keyboard": return .keyboard
            case "mouse", "trackpad": return .mouse
            default: return .bluetooth
            }
        }
    }

    /// The data-path glyph of the legend (the phone's ic_src_*).
    static func path(_ g: WidgetSource.PathGlyph) -> BSGlyph {
        switch g {
        case .sync: return .srcSync
        case .bluetooth: return .srcBluetooth
        case .phone: return .srcPhone
        case .laptop: return .srcLaptop
        case .desktop: return .srcDesktop
        case .home: return .srcHome
        }
    }
}

/// How one row of the status window got its reading, drawn as a small glyph before its second line. Rows are grouped by who
/// relayed them (this Mac, the phone, another Mac; the group's header carries that glyph), so the row's glyph says how that device
/// got it, with the phone's legend: the battery-sync app on the device itself, Bluetooth, the watch, Home Assistant. One more
/// for this Mac: a battery another app publishes to macOS's accessory list (a helper app that reads it itself).
public struct RowSource: Equatable, Sendable {
    public var glyph: BSGlyph
    /// Words for VoiceOver and the window's legend.
    public var label: String

    public enum Group: Equatable, Sendable {
        case thisMac
        case phone
        /// Another Mac, by name (relayed by the phone or linked directly).
        case otherMac(String)
    }

    /// - Parameters:
    ///   - readerSource: the Mac reader's source of the row (profiler, ioreg, hid, accessory), or "phone" for a row built from the
    ///     phone's snapshot.
    ///   - phoneSource: where the phone had it (phone, watch, ha, mac), for rows the phone carried.
    ///   - kind: the device kind name.
    ///   - isGroupDevice: the row is the group's own device (this Mac's battery, the phone itself, the other Mac itself).
    public static func of(group: Group, readerSource: String?, phoneSource: String?, kind: String, isGroupDevice: Bool) -> RowSource {
        switch group {
        case .thisMac:
            if isGroupDevice { return RowSource(glyph: .srcSync, label: "battery-sync on this Mac") }
            if readerSource == "accessory" { return RowSource(glyph: .apps, label: "another app on this Mac reports it to macOS") }
            return RowSource(glyph: .srcBluetooth, label: "Bluetooth, direct to this Mac")
        case .phone:
            if isGroupDevice { return RowSource(glyph: .srcSync, label: "battery-sync app on the phone") }
            switch phoneSource {
            case "watch":
                return kind.uppercased() == "WATCH" ? RowSource(glyph: .srcSync, label: "battery-sync app on the watch")
                    : RowSource(glyph: .srcWatch, label: "via the watch")
            case "ha": return RowSource(glyph: .srcHome, label: "Home Assistant, via the phone")
            default: return RowSource(glyph: .srcBluetooth, label: "the phone's Bluetooth")
            }
        case .otherMac(let name):
            if isGroupDevice { return RowSource(glyph: .srcSync, label: "battery-sync on \(name)") }
            if readerSource == "accessory" { return RowSource(glyph: .apps, label: "another app on \(name) reports it to macOS") }
            return RowSource(glyph: .srcBluetooth, label: "\(name)'s Bluetooth")
        }
    }

    /// The glyph of a group's header: this Mac, the phone, another Mac (laptop or desktop by its name).
    public static func header(_ group: Group) -> BSGlyph {
        switch group {
        case .thisMac: return .srcBluetooth
        case .phone: return .srcPhone
        case .otherMac(let name): return WidgetSource.isDesktopMac(name) ? .srcDesktop : .srcLaptop
        }
    }

    /// The window's legend, one row per glyph, as the phone's "Where readings come from".
    public static let legend: [RowSource] = [
        RowSource(glyph: .srcSync, label: "battery-sync app on the device itself"),
        RowSource(glyph: .srcBluetooth, label: "Bluetooth, direct"),
        RowSource(glyph: .srcWatch, label: "via the watch"),
        RowSource(glyph: .srcHome, label: "Home Assistant"),
        RowSource(glyph: .apps, label: "another app on this Mac"),
        RowSource(glyph: .srcPhone, label: "relayed by the phone"),
        RowSource(glyph: .srcLaptop, label: "relayed by another Mac"),
    ]
}
