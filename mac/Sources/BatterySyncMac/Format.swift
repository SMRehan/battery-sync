import Foundation

/// Units and wording from DESIGN.md: "4 h 16 min", "31.4 °C", true minus, 24-hour clock.
enum Format {
    static func duration(minutes: Int) -> String {
        if minutes < 60 { return "\(minutes) min" }
        let h = minutes / 60, m = minutes % 60
        return m == 0 ? "\(h) h" : "\(h) h \(m) min"
    }

    static func ago(from ms: Int64, now: Date = Date()) -> String {
        let secs = max(0, Int(now.timeIntervalSince1970 - Double(ms) / 1000))
        if secs < 60 { return "just now" }
        let m = secs / 60
        if m < 60 { return "\(m) min ago" }
        if m < 24 * 60 { return "\(m / 60) h ago" }
        return "\(m / (24 * 60)) d ago"
    }

    static func code(_ six: String) -> String {
        guard six.count == 6 else { return six }
        return String(six.prefix(3)) + " " + String(six.suffix(3))
    }

    /// "Keeps 4,213 readings since 1 Nov · the phone has them all" (or "· 120 waiting for the phone").
    static func history(count: Int, oldestMs: Int64?, waiting: Int, paired: Bool) -> String {
        guard count > 0 else { return "No readings kept yet." }
        let n = NumberFormatter.localizedString(from: NSNumber(value: count), number: .decimal)
        var s = "Keeps \(n) \(count == 1 ? "reading" : "readings")"
        if let o = oldestMs { s += " since \(day(o))" }
        guard paired else { return s + " · sent when a phone pairs" }
        return s + (waiting == 0 ? " · the phone has them all" : " · \(waiting) waiting for the phone")
    }

    static func day(_ ms: Int64) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_GB")
        f.setLocalizedDateFormatFromTemplate("d MMM")
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    /// "30 Nov 14:05" on the 24-hour clock.
    static func stamp(_ ms: Int64) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_GB")
        f.dateFormat = "d MMM yyyy HH:mm"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    /// "14:05" today, "Tue 14:05" on another day, on the 24-hour clock.
    static func clock(_ d: Date, now: Date = Date()) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_GB")
        f.dateFormat = Calendar.current.isDate(d, inSameDayAs: now) ? "HH:mm" : "EEE HH:mm"
        return f.string(from: d)
    }
}
