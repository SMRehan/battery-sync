import Foundation

/// Words for the status window (DESIGN.md wording: "4 h 16 min", middle dots, "Full · on charger"). Pure, so tests cover them.
public enum StatusText {
    public static func duration(minutes: Int) -> String {
        if minutes < 60 { return "\(minutes) min" }
        let h = minutes / 60, m = minutes % 60
        return m == 0 ? "\(h) h" : "\(h) h \(m) min"
    }

    /// "now" under 2 minutes, else "3 min ago", "2 h ago", "4 d ago".
    public static func age(_ ms: Int64, nowMs: Int64) -> String {
        let secs = max(0, (nowMs - ms) / 1000)
        if secs < 120 { return "now" }
        let m = secs / 60
        if m < 60 { return "\(m) min ago" }
        if m < 24 * 60 { return "\(m / 60) h ago" }
        return "\(m / (24 * 60)) d ago"
    }

    /// The charge words for a ChargeState name and level; nil when the state says nothing worth showing.
    public static func charge(_ state: String?, level: Int?) -> String? {
        switch state {
        case "CHARGING": return "Charging"
        case "FULL": return "Full · on charger"
        case "NOT_CHARGING": return (level ?? 0) >= 100 ? "Full · on charger" : "Plugged in"
        case "DISCHARGING": return "On battery"
        default: return nil
        }
    }

    /// "Charging · full in 42 min · now" for the phone's row.
    public static func phoneLine(_ p: PhoneInfo, readingAtMs: Int64, nowMs: Int64) -> String {
        var parts: [String] = []
        if let c = charge(p.state, level: p.level) {
            if p.state == "CHARGING", let m = p.minutesToFull { parts.append("\(c) · full in \(duration(minutes: m))") }
            else if p.state == "DISCHARGING", let m = p.minutesToEmpty { parts.append("\(c) · \(duration(minutes: m)) left") }
            else { parts.append(c) }
        }
        parts.append(age(readingAtMs, nowMs: nowMs))
        return parts.joined(separator: " · ")
    }

    /// "Health 97% · 31.5 °C", or nil.
    public static func phoneFacts(_ p: PhoneInfo) -> String? {
        var parts: [String] = []
        if let h = p.healthPct { parts.append(String(format: "Health %.0f%%", h)) }
        if let t = p.tempC { parts.append(String(format: "%.1f °C", t)) }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    public static func sourceName(_ src: String?, via: String? = nil) -> String {
        switch src {
        case "watch": return "via your watch"
        case "ha": return "via Home Assistant"
        case "mac": return "via \(via ?? "your other Mac")"
        default: return "via your phone"
        }
    }

    /// The second line of a device row: parts or charge words, then where the values came from and how old they are.
    /// - Parameter namesSource: false when a source glyph already says where the reading came from (the status window's rows,
    ///   whose glyph carries the words for VoiceOver): the line then keeps the parts, charge words and age only.
    /// - Parameter partsAsText: false when the window draws the earbud parts itself (bud glyphs with their levels).
    public static func deviceLine(_ d: ShownDevice, nowMs: Int64, namesSource: Bool = true, partsAsText: Bool = true) -> String {
        var parts: [String] = []
        let dev = d.device
        if dev.hasParts {
            if partsAsText {
            var p: [String] = []
            if let l = dev.left { p.append("L \(l)%" + (dev.leftCharging == true ? " charging" : "")) }
            if let r = dev.right { p.append("R \(r)%" + (dev.rightCharging == true ? " charging" : "")) }
            if let c = dev.caseLevel { p.append("Case \(c)%") }
            parts.append(p.joined(separator: " · "))
            }
        } else if let c = charge(d.state, level: dev.level), d.state != "DISCHARGING" || dev.kind == .laptop {
            parts.append(c)
        } else if dev.charging == true {
            parts.append("Charging")
        }
        if let src = d.phoneSource {
            if namesSource, src != "mac" || d.device.kind != .laptop { parts.append(sourceName(src, via: d.via)) }
            parts.append(d.connected ? age(d.readingAtMs, nowMs: nowMs) : "not connected · \(age(d.readingAtMs, nowMs: nowMs))")
        } else if !d.fromPhone.isEmpty {
            parts.append("partly \(d.via.map { "via \($0)" } ?? "via your phone") · \(age(d.readingAtMs, nowMs: nowMs))")
        } else if parts.isEmpty && !(dev.hasParts && !partsAsText) {
            parts.append("Connected")
        }
        return parts.joined(separator: " · ")
    }
}
