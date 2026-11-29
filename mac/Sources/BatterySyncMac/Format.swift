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
}
