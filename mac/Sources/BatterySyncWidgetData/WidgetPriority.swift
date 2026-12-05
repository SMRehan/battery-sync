import Foundation

/// The order the Mac widgets show devices in, the same rule as the phone's widgets (task brief, round 5):
/// just reached full on a charger (unplug nudge, 30 min) > low > draining fast > charging > other connected > not connected.
/// Devices whose newest reading is older than `staleAfterMs` are left out (widgets draw only what is being reported).
/// This Mac's own battery always comes last: the menu bar already shows it.
public enum WidgetPriority {
    public enum Tier: Int, Comparable, Sendable {
        case justFull = 0, low, drainingFast, charging, connected, notConnected
        public static func < (a: Tier, b: Tier) -> Bool { a.rawValue < b.rawValue }
    }

    public static let defaultLowLevel = 15
    /// How long "full on the charger" outranks everything (the unplug nudge).
    public static let justFullWindowMs: Int64 = 30 * 60_000
    /// Same as the phone's DisplayRules.STALE_AFTER_MS.
    public static let staleAfterMs: Int64 = 30 * 60_000
    /// A drain at least this steep (in %/h) counts as draining fast.
    public static let fastDrainPctPerHour = 10.0

    /// Critical: at or below the low level and not charging. On power but not charging still counts (the row is red, with the plug badge).
    public static func isCritical(level: Int, charging: Bool, lowLevel: Int = defaultLowLevel) -> Bool { level <= lowLevel && !charging }

    public static func tier(_ item: WidgetItem, nowMs: Int64, lowLevel: Int = defaultLowLevel) -> Tier {
        if item.full, item.connected, let since = item.fullSinceMs, nowMs - since <= justFullWindowMs { return .justFull }
        if !item.connected { return .notConnected }
        if isCritical(level: item.level, charging: item.charging, lowLevel: lowLevel) { return .low }
        if !item.charging, let r = item.pctPerHour, r <= -fastDrainPctPerHour { return .drainingFast }
        if item.charging { return .charging }
        return .connected
    }

    public static func isReporting(_ item: WidgetItem, nowMs: Int64) -> Bool {
        nowMs - item.readingAtMs <= staleAfterMs && (0...100).contains(item.level)
    }

    /// The items to draw, most urgent first. Ties: lower level first, then name (so cells don't jump around).
    public static func ordered(_ items: [WidgetItem], nowMs: Int64, lowLevel: Int = defaultLowLevel) -> [WidgetItem] {
        items.filter { isReporting($0, nowMs: nowMs) }
            .map { ($0, tier($0, nowMs: nowMs, lowLevel: lowLevel)) }
            .sorted { a, b in
                if a.0.isThisMac != b.0.isThisMac { return !a.0.isThisMac }
                if a.1 != b.1 { return a.1 < b.1 }
                if a.0.level != b.0.level { return a.0.level < b.0.level }
                return a.0.name.localizedCaseInsensitiveCompare(b.0.name) == .orderedAscending
            }
            .map(\.0)
    }

    /// The single most urgent device for the Control Center control, falling back to this Mac when nothing else reports.
    /// Here low outranks "full · unplug" (design: one slot, the one that needs you first).
    public static func mostUrgent(_ snapshot: WidgetSnapshot, nowMs: Int64) -> WidgetItem? {
        let list = ordered(snapshot.items, nowMs: nowMs, lowLevel: snapshot.lowLevel)
        return list.first { !$0.isThisMac && tier($0, nowMs: nowMs, lowLevel: snapshot.lowLevel) == .low } ?? list.first
    }

    /// The second line of a cell: why it is there ("Full · unplug", "Low · ~1 h 45 min", "≈−9 %/h · fast", "≈+18 %/h"), or the
    /// rate, or nil. "not connected" for a device that is reporting but not linked.
    public static func reason(_ item: WidgetItem, nowMs: Int64, lowLevel: Int = defaultLowLevel) -> String? {
        let t = tier(item, nowMs: nowMs, lowLevel: lowLevel)
        let trend = item.pctPerHour.map { WidgetRate(value: $0, unit: .percentPerHour).text }
        switch t {
        case .justFull: return "Full · unplug"
        case .notConnected: return "not connected"
        case .low:
            if let r = item.pctPerHour, r < 0 { return "Low · ~" + duration(minutes: Int(Double(item.level) / -r * 60)) }
            return "Low"
        case .drainingFast: return (trend ?? "") + " · fast"
        case .charging: return trend ?? item.rate.map(\.text) ?? "Charging"
        case .connected:
            if item.full { return "Full · on charger" }
            if item.plugged == true { return "Plugged in" }
            return trend ?? item.rate.flatMap { $0.value != 0 ? $0.text : nil }
        }
    }

    /// "12 min", "4 h 16 min", "2 h" (the design's duration style).
    public static func duration(minutes: Int) -> String {
        let m = max(0, minutes)
        if m < 60 { return "\(m) min" }
        return m % 60 == 0 ? "\(m / 60) h" : "\(m / 60) h \(m % 60) min"
    }

    /// "3 min ago", "2 h ago"; nil under 2 minutes (DESIGN.md: every reading older than 2 min carries its age).
    public static func age(_ item: WidgetItem, nowMs: Int64) -> String? {
        let m = Int((nowMs - item.readingAtMs) / 60_000)
        guard m >= 2 else { return nil }
        return m < 60 ? "\(m) min ago" : "\(m / 60) h ago"
    }

    /// The next time the order can change on its own (a just-full window ending, a reading going stale), for the timeline.
    public static func nextChangeMs(_ items: [WidgetItem], nowMs: Int64) -> Int64? {
        var times: [Int64] = []
        for i in items {
            if let since = i.fullSinceMs, i.full { times.append(since + justFullWindowMs + 1) }
            times.append(i.readingAtMs + staleAfterMs + 1)
        }
        return times.filter { $0 > nowMs }.min()
    }
}

/// The state badge on a device glyph: bolt = charging, PLUG = on power and not charging (full or not), ! = low, link-break = not connected.
public enum WidgetBadge: Sendable, Equatable {
    case none, charging, plug, low, offline

    public static func of(_ item: WidgetItem, lowLevel: Int) -> WidgetBadge {
        item.connected ? of(charging: item.charging, onPower: item.onPower, level: item.level, lowLevel: lowLevel) : .offline
    }

    /// The badge for plain values (the status window): plug when on power and not charging, bolt while charging, ! when low and
    /// not on power, else none. Plug and bolt win over low: a device on power is not draining.
    public static func of(charging: Bool, onPower: Bool, level: Int?, lowLevel: Int = WidgetPriority.defaultLowLevel) -> WidgetBadge {
        if charging { return .charging }
        if onPower { return .plug }
        if let l = level, l <= lowLevel { return .low }
        return .none
    }
}
