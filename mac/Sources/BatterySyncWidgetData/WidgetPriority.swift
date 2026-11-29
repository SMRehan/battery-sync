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

    public static func tier(_ item: WidgetItem, nowMs: Int64, lowLevel: Int = defaultLowLevel) -> Tier {
        if item.full, item.connected, let since = item.fullSinceMs, nowMs - since <= justFullWindowMs { return .justFull }
        if !item.connected { return .notConnected }
        if item.level <= lowLevel && !item.charging { return .low }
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

    /// The single most urgent device (Control Center), falling back to this Mac when nothing else reports.
    public static func mostUrgent(_ snapshot: WidgetSnapshot, nowMs: Int64) -> WidgetItem? {
        ordered(snapshot.items, nowMs: nowMs, lowLevel: snapshot.lowLevel).first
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

/// The state badge on a device glyph: bolt = charging, PLUG = full on the charger, ! = low.
public enum WidgetBadge: Sendable, Equatable {
    case none, charging, plug, low

    public static func of(_ item: WidgetItem, lowLevel: Int) -> WidgetBadge {
        if item.full && item.connected { return .plug }
        if item.charging && item.connected { return .charging }
        if item.level <= lowLevel && !item.charging { return .low }
        return .none
    }
}
