import Foundation

// What the Mac app hands its widgets: one JSON file (`widget-snapshot.json`) in the shared App Group container, written by the app
// whenever its data changes. The widget extension only reads it. Pure Foundation so the app (SwiftPM), the extension (Xcode) and
// the tests all compile the same file.

/// How a device's reading reaches this Mac (the source glyph in every widget cell).
public enum WidgetSource: String, Codable, Sendable, CaseIterable {
    /// This Mac's own battery.
    case macBattery
    /// Read by this Mac from Bluetooth (system_profiler / IOBluetooth).
    case macBluetooth
    /// Read by this Mac from a HID battery report (IOKit HID, over Bluetooth or USB).
    case macHID
    /// The phone's own battery, sent over the paired link.
    case phone
    /// A Bluetooth device of the phone, relayed by the phone.
    case phoneBluetooth
    /// The watch, reported by the battery-sync watch app to the phone, relayed by the phone.
    case watchApp
    /// A Home Assistant entity the phone reads, relayed by the phone.
    case homeAssistant
    /// A device of the other Mac, relayed by the phone.
    case otherMac

    /// True when the phone carried it here (everything but this Mac's own readers).
    public var viaPhone: Bool {
        switch self {
        case .macBattery, .macBluetooth, .macHID: return false
        case .phone, .phoneBluetooth, .watchApp, .homeAssistant, .otherMac: return true
        }
    }

    /// The path glyph of the design's legend (HANDOVER "Data path glyphs"): the battery-sync app on the device itself (sync),
    /// Bluetooth direct to this Mac (also HID batteries), via the phone, via another Mac, Home Assistant.
    public enum PathGlyph: String, Sendable { case sync, bluetooth, phone, laptop, desktop, home }

    public var pathGlyph: PathGlyph {
        switch self {
        case .macBattery: return .sync
        case .macBluetooth, .macHID: return .bluetooth
        case .phone, .phoneBluetooth, .watchApp: return .phone
        case .homeAssistant: return .home
        case .otherMac: return .laptop
        }
    }

    /// Words for accessibility and the large widget.
    public var label: String {
        switch self {
        case .macBattery: return "battery-sync on this Mac"
        case .macBluetooth: return "Bluetooth, direct"
        case .macHID: return "Bluetooth, direct (HID)"
        case .phone: return "via the phone"
        case .phoneBluetooth: return "via the phone (its Bluetooth)"
        case .watchApp: return "via the phone (watch app)"
        case .homeAssistant: return "via the phone (Home Assistant)"
        case .otherMac: return "via the other Mac"
        }
    }

    /// The route in words after the hop glyph (the glyph already says Mac or phone).
    public var route: String {
        switch self {
        case .macBattery: return "this Mac"
        case .macBluetooth, .phoneBluetooth: return "Bluetooth"
        case .macHID: return "HID"
        case .phone: return "phone"
        case .watchApp: return "watch app"
        case .homeAssistant: return "Home Assistant"
        case .otherMac: return "other Mac"
        }
    }

    /// Mac mini, Mac Studio, iMac and Mac Pro are desktops; anything else (MacBook...) is drawn as a laptop.
    public static func isDesktopMac(_ name: String) -> Bool {
        let n = name.lowercased()
        if n.contains("macbook") { return false }
        return ["mac mini", "macmini", "mac studio", "imac", "mac pro"].contains { n.contains($0) }
    }

    /// The source of a device the phone sent, from its `src` (phone, watch, ha, mac) and id.
    public static func fromPhone(src: String?, id: String) -> WidgetSource {
        switch src?.lowercased() {
        case "watch": return .watchApp
        case "ha": return .homeAssistant
        case "mac": return .otherMac
        default:
            if id.hasPrefix("ha:") { return .homeAssistant }
            if id == "watch" { return .watchApp }
            if id.hasPrefix("mac:") { return .otherMac }
            return .phoneBluetooth
        }
    }

    /// The source of a device this Mac read, from BtDevice.src (profiler, ioreg, hid...).
    public static func fromMac(src: String) -> WidgetSource {
        switch src.lowercased() {
        case "ioreg", "hid": return .macHID
        default: return .macBluetooth
        }
    }
}

/// A signed rate: positive charges, negative drains.
public struct WidgetRate: Codable, Equatable, Sendable {
    public enum Unit: String, Codable, Sendable { case watts = "W", milliamps = "mA", percentPerHour = "%/h" }
    public var value: Double
    public var unit: Unit
    public init(value: Double, unit: Unit) { self.value = value; self.unit = unit }

    /// `+12 W`, `−7.8 W`, `+850 mA`, `≈−9 %/h`, `≈−0.6 %/day` below 0.5 %/h (true minus sign, no sign for zero).
    public var text: String {
        let sign = value > 0 ? "+" : (value < 0 ? "\u{2212}" : "")
        let mag = abs(value)
        switch unit {
        case .watts: return sign + (mag >= 10 ? String(format: "%.0f", mag) : String(format: "%.1f", mag)) + " W"
        case .milliamps: return sign + String(format: "%.0f", mag) + " mA"
        case .percentPerHour:
            if mag < 0.5 {
                let day = mag * 24
                return "\u{2248}" + sign + (day < 10 ? String(format: "%.1f", day) : String(format: "%.0f", day)) + " %/day"
            }
            return "\u{2248}" + sign + String(format: "%.0f", mag.rounded()) + " %/h"
        }
    }
}

/// One device as the widgets draw it.
public struct WidgetItem: Codable, Equatable, Sendable, Identifiable {
    /// Stable per device (address, phone id or `mac`); widget cells and the tracker key on it.
    public var id: String
    public var name: String
    /// MAC, PHONE, WATCH, EARBUDS, HEADPHONES, SPEAKER, CAR, CONTROLLER, STYLUS, KEYBOARD, MOUSE, TRACKPAD or OTHER.
    public var kind: String
    public var level: Int
    public var charging: Bool
    /// Charged and still on its charger (the unplug nudge).
    public var full: Bool
    /// On power but not charging, below full (macOS holding the charge, a phone at its charge limit): the plug state.
    /// Absent in files an older app wrote: false.
    public var plugged: Bool?
    /// This Mac has its own direct link to the device (a Mac peer paired over the Mac-to-Mac link): purple, not teal.
    /// Absent in files an older app wrote: false.
    public var direct: Bool?
    /// When `full` was first seen (for the 30-minute "just reached full" window).
    public var fullSinceMs: Int64?
    public var connected: Bool
    public var readingAtMs: Int64
    public var source: WidgetSource
    public var rate: WidgetRate?
    /// The level's own trend in %/h (negative drains), from the readings the app saw; drives "draining fast".
    public var pctPerHour: Double?
    /// The other Mac's name when the reading was relayed from it ("Mac mini"); picks the laptop or desktop glyph.
    public var via: String?
    /// Earbuds parts when known (cells show the lower bud; the large widget can show L / R / case).
    public var left: Int?
    public var right: Int?
    public var caseLevel: Int?
    /// The icon the user picked for this device on the phone (a catalog key, BSGlyph.picked); nil: the icon of its kind.
    public var icon: String?

    public init(id: String, name: String, kind: String, level: Int, charging: Bool = false, full: Bool = false, fullSinceMs: Int64? = nil,
                connected: Bool = true, readingAtMs: Int64, source: WidgetSource, rate: WidgetRate? = nil,
                pctPerHour: Double? = nil, via: String? = nil, left: Int? = nil, right: Int? = nil, caseLevel: Int? = nil, icon: String? = nil,
                plugged: Bool = false, direct: Bool = false) {
        self.icon = icon; self.plugged = plugged ? true : nil; self.direct = direct ? true : nil
        self.id = id; self.name = name; self.kind = kind; self.level = level; self.charging = charging; self.full = full
        self.fullSinceMs = fullSinceMs; self.connected = connected; self.readingAtMs = readingAtMs; self.source = source; self.rate = rate
        self.pctPerHour = pctPerHour; self.via = via
        self.left = left; self.right = right; self.caseLevel = caseLevel
    }

    public var isThisMac: Bool { source == .macBattery }

    /// A link of this Mac's own, not one hop further: its Bluetooth readers, the phone itself (its own BLE link), a directly paired Mac.
    /// The phone's devices, other Macs known only through the phone and devices a peer Mac reads are one hop further.
    public var hasDirectLink: Bool { direct == true || source == .phone || !source.viaPhone }

    /// On power and not charging, at any level (full or not): the plug badge.
    public var onPower: Bool { full || plugged == true }

    /// The path glyph, with laptop or desktop for the other Mac by its name.
    public var pathGlyph: WidgetSource.PathGlyph {
        guard source == .otherMac else { return source.pathGlyph }
        return WidgetSource.isDesktopMac(via ?? name) ? .desktop : .laptop
    }

    /// The path in words, naming the other Mac ("via Mac mini").
    public var pathLabel: String {
        if source == .otherMac, let v = via ?? (kind == "MAC" ? name : nil) { return "via \(v)" }
        return source.label
    }

    /// The device glyph, as the phone draws it (BSGlyph).
    public var bsGlyph: BSGlyph {
        BSGlyph.device(kind: kind, name: name, homeAssistant: source == .homeAssistant, icon: icon)
    }

    /// The device glyph as an SF Symbol: only for the Control Center control, which can show SF Symbols only.
    public var glyph: String {
        switch kind {
        case "MAC", "LAPTOP": return WidgetSource.isDesktopMac(name) ? "desktopcomputer" : "laptopcomputer"
        case "PHONE": return "smartphone"
        case "WATCH": return "watch.analog"
        case "EARBUDS": return "earbuds"
        case "HEADPHONES": return "headphones"
        case "SPEAKER": return "hifispeaker"
        case "CAR": return "car"
        case "CONTROLLER": return "gamecontroller"
        case "STYLUS": return "pencil"
        case "KEYBOARD": return "keyboard"
        case "MOUSE": return "computermouse"
        case "TRACKPAD": return "rectangle.and.hand.point.up.left"
        default: return "dot.radiowaves.left.and.right"
        }
    }

    enum CodingKeys: String, CodingKey {
        case id, name, kind, level, charging, full, plugged, direct, fullSinceMs, connected, readingAtMs, source, rate, pctPerHour, via, left, right, icon
        case caseLevel = "case"
    }
}

/// The whole file. `v` changes only on an incompatible change; readers ignore unknown fields.
public struct WidgetSnapshot: Codable, Equatable, Sendable {
    public static let currentVersion = 1
    public var v: Int
    public var writtenAtMs: Int64
    /// This Mac's name, for the widget header.
    public var macName: String
    /// The level at or below which a device counts as low (the app's alert level, else 15).
    public var lowLevel: Int
    /// True while a phone is paired (the widgets say "No phone paired" otherwise).
    public var phonePaired: Bool
    /// When the phone's last snapshot arrived.
    public var phoneReceivedAtMs: Int64?
    public var items: [WidgetItem]

    public init(writtenAtMs: Int64, macName: String, lowLevel: Int = WidgetPriority.defaultLowLevel, phonePaired: Bool,
                phoneReceivedAtMs: Int64? = nil, items: [WidgetItem]) {
        v = Self.currentVersion; self.writtenAtMs = writtenAtMs; self.macName = macName; self.lowLevel = lowLevel
        self.phonePaired = phonePaired; self.phoneReceivedAtMs = phoneReceivedAtMs; self.items = items
    }

    public func jsonData() throws -> Data {
        let enc = JSONEncoder()
        enc.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return try enc.encode(self)
    }

    public static func decode(_ data: Data) -> WidgetSnapshot? {
        guard let s = try? JSONDecoder().decode(WidgetSnapshot.self, from: data), s.v <= currentVersion else { return nil }
        return s
    }
}
