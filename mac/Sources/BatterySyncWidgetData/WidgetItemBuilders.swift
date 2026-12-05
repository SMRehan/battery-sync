import Foundation

/// Turning the app's readings into widget items. Takes plain values so it compiles without the app's model types.
public enum WidgetItemBuilder {
    /// This Mac's own battery. `powerW` is the battery power (+ charging, − on battery); without it, volts × `currentMa`
    /// (IOKit's Amperage, negative while draining).
    public static func mac(level: Int, charging: Bool, external: Bool, voltageMv: Int?, currentMa: Int?, powerW: Double? = nil, atMs: Int64,
                           tracker: WidgetRateTracker) -> WidgetItem {
        let full = external && level >= 100
        var rate: WidgetRate?
        if let w = powerW, abs(w) >= 0.05 { rate = WidgetRate(value: w, unit: .watts) }
        else if let v = voltageMv, let a = currentMa, a != 0 { rate = WidgetRate(value: Double(v) * Double(a) / 1_000_000, unit: .watts) }
        let trend = tracker.record(id: "mac", level: level, charging: charging, atMs: atMs)
        var item = WidgetItem(id: "mac", name: "This Mac", kind: "MAC", level: level, charging: charging && !full, full: full,
                              fullSince: tracker.fullSince(id: "mac", full: full, nowMs: atMs), readingAtMs: atMs, source: .macBattery,
                              rate: rate, pctPerHour: trend)
        // On power but not charging below full (AC attached, macOS holding the charge): plugged in.
        item.plugged = (external && !charging && !full) ? true : nil
        return item
    }

    /// A device this Mac read (BtDevice fields). `kind` is the exported DeviceKind; `minorType` (Keyboard, Mouse...) refines OTHER.
    /// `charging` is the reader's own flag when it has one (most Mac readers do not).
    public static func macDevice(addr: String?, name: String, kind: String, minorType: String?, level: Int?, left: Int?, right: Int?,
                                 caseLevel: Int?, charging: Bool?, readingAtMs: Int64, src: String, tracker: WidgetRateTracker) -> WidgetItem? {
        guard let shown = level ?? [left, right].compactMap({ $0 }).min() else { return nil }
        let id = addr ?? "name:\(name)|\(kind)"
        return device(id: id, name: name, kind: refine(kind, minorType: minorType, name: name), level: shown, state: charging == true ? "CHARGING" : nil,
                      connected: true, readingAtMs: readingAtMs, source: WidgetSource.fromMac(src: src), left: left, right: right,
                      caseLevel: caseLevel, tracker: tracker)
    }

    /// A device the phone sent (PhoneDevice fields: `state` is CHARGING, FULL, NOT_CHARGING, DISCHARGING or UNKNOWN; `src` is
    /// phone, watch, ha or mac).
    public static func phoneDevice(id: String, name: String?, kind: String?, level: Int?, state: String?, left: Int?, right: Int?,
                                   caseLevel: Int?, connected: Bool?, readingAtMs: Int64, src: String?, tracker: WidgetRateTracker) -> WidgetItem? {
        guard let shown = level ?? [left, right].compactMap({ $0 }).min() else { return nil }
        return device(id: id, name: name ?? id, kind: kind ?? "OTHER", level: shown, state: state, connected: connected ?? true,
                      readingAtMs: readingAtMs, source: WidgetSource.fromPhone(src: src, id: id), left: left, right: right,
                      caseLevel: caseLevel, tracker: tracker)
    }

    /// A row of the Mac app's merged list (ShownDevice fields): Mac-read devices with fresher phone values filled in
    /// (`phoneSource` nil), devices only the phone knows (`phoneSource` phone, watch, ha), and other Macs and their devices
    /// relayed by the phone (`phoneSource` "mac" or `via` set).
    public static func shown(addr: String?, name: String, kind: String, minorType: String?, level: Int?, left: Int?, right: Int?,
                             caseLevel: Int?, partCharging: Bool, state: String?, connected: Bool, readingAtMs: Int64, macSrc: String,
                             phoneSource: String?, via: String?, icon: String? = nil, tracker: WidgetRateTracker) -> WidgetItem? {
        guard let shownLevel = level ?? [left, right].compactMap({ $0 }).min() else { return nil }
        let source: WidgetSource
        switch phoneSource {
        case nil: source = WidgetSource.fromMac(src: macSrc)
        case "mac": source = .otherMac
        case let src?: source = via != nil ? .otherMac : WidgetSource.fromPhone(src: src, id: addr ?? name)
        }
        let kindOut = phoneSource == "mac" ? "MAC" : refine(kind, minorType: minorType, name: name)
        let id = addr ?? "\(phoneSource ?? "mac"):\(via.map { "\($0)/" } ?? "")\(name)|\(kindOut)"
        var item = device(id: id, name: name, kind: kindOut, level: shownLevel, state: state ?? (partCharging ? "CHARGING" : nil),
                          connected: connected, readingAtMs: readingAtMs, source: source, left: left, right: right, caseLevel: caseLevel,
                          tracker: tracker)
        item.via = via
        item.icon = icon
        return item
    }

    /// The phone itself (PhoneInfo fields). `currentMa` positive while charging (Android's BatteryManager convention).
    public static func phone(name: String?, level: Int, state: String?, currentMa: Int?, readingAtMs: Int64, tracker: WidgetRateTracker) -> WidgetItem {
        var item = device(id: "phone", name: name ?? "Phone", kind: "PHONE", level: level, state: state, connected: true,
                          readingAtMs: readingAtMs, source: .phone, left: nil, right: nil, caseLevel: nil, tracker: tracker)
        if let c = currentMa, c != 0 { item.rate = WidgetRate(value: Double(c), unit: .milliamps) }
        return item
    }

    static func device(id: String, name: String, kind: String, level: Int, state: String?, connected: Bool, readingAtMs: Int64,
                       source: WidgetSource, left: Int?, right: Int?, caseLevel: Int?, tracker: WidgetRateTracker) -> WidgetItem {
        let charging = state == "CHARGING"
        let full = state == "FULL" || (state == "NOT_CHARGING" && level >= 100)
        let plugged = state == "NOT_CHARGING" && !full
        let trend = tracker.record(id: id, level: level, charging: charging, atMs: readingAtMs)
        return WidgetItem(id: id, name: name, kind: kind, level: level, charging: charging, full: full,
                          fullSinceMs: tracker.fullSince(id: id, full: full, nowMs: readingAtMs), connected: connected,
                          readingAtMs: readingAtMs, source: source, rate: trend.map { WidgetRate(value: $0, unit: .percentPerHour) },
                          pctPerHour: trend, left: left, right: right, caseLevel: caseLevel, plugged: plugged)
    }

    /// OTHER refined by the profiler's minor type or the name (keyboards and mice export as OTHER).
    static func refine(_ kind: String, minorType: String?, name: String) -> String {
        guard kind == "OTHER" else { return kind }
        let hint = (minorType ?? name).lowercased()
        if hint.contains("keyboard") { return "KEYBOARD" }
        if hint.contains("trackpad") { return "TRACKPAD" }
        if hint.contains("mouse") { return "MOUSE" }
        return kind
    }
}

private extension WidgetItem {
    init(id: String, name: String, kind: String, level: Int, charging: Bool, full: Bool, fullSince: Int64?, readingAtMs: Int64,
         source: WidgetSource, rate: WidgetRate?, pctPerHour: Double?) {
        self.init(id: id, name: name, kind: kind, level: level, charging: charging, full: full, fullSinceMs: fullSince,
                  readingAtMs: readingAtMs, source: source, rate: rate, pctPerHour: pctPerHour)
    }
}
