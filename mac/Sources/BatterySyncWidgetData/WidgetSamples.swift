import Foundation

/// Made-up devices for the widget gallery placeholder, previews and `--widget-sample` (no real names or addresses).
public enum WidgetSamples {
    /// `pickedIcons` false leaves out the icons the user picked on the phone (the same devices drawn with their kinds' icons: the
    /// "before" of a preview comparison).
    public static func snapshot(nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000), pickedIcons: Bool = true) -> WidgetSnapshot {
        let min: Int64 = 60_000
        let items: [WidgetItem] = [
            WidgetItem(id: "mac", name: "This Mac", kind: "MAC", level: 64, charging: false, readingAtMs: nowMs - min,
                       source: .macBattery, rate: WidgetRate(value: -7.8, unit: .watts), pctPerHour: -9),
            WidgetItem(id: "phone", name: "Phone", kind: "PHONE", level: 100, charging: false, full: true, fullSinceMs: nowMs - 6 * min,
                       readingAtMs: nowMs - 2 * min, source: .phone, rate: WidgetRate(value: 0, unit: .milliamps)),
            WidgetItem(id: "AA:00:00:00:00:01", name: "Desk Mouse", kind: "MOUSE", level: 9, readingAtMs: nowMs - min,
                       source: .macBluetooth, pctPerHour: -1),
            WidgetItem(id: "watch", name: "Watch", kind: "WATCH", level: 41, readingAtMs: nowMs - 3 * min,
                       source: .watchApp, rate: WidgetRate(value: -14, unit: .percentPerHour), pctPerHour: -14),
            WidgetItem(id: "AA:00:00:00:00:02", name: "Earbuds", kind: "EARBUDS", level: 58, charging: true, readingAtMs: nowMs - 2 * min,
                       source: .phoneBluetooth, rate: WidgetRate(value: 22, unit: .percentPerHour), pctPerHour: 22,
                       left: 58, right: 61, caseLevel: 80),
            WidgetItem(id: "AA:00:00:00:00:03", name: "Keyboard", kind: "KEYBOARD", level: 72, readingAtMs: nowMs - min, source: .macHID),
            WidgetItem(id: "ha:sensor.front_door_battery", name: "Front Door", kind: "OTHER", level: 63, readingAtMs: nowMs - 5 * min,
                       source: .homeAssistant, icon: pickedIcons ? "doorbell" : nil),
            WidgetItem(id: "ha:sensor.door_lock_battery", name: "Door Lock", kind: "OTHER", level: 35, readingAtMs: nowMs - 12 * min,
                       source: .homeAssistant, icon: pickedIcons ? "lock" : nil),
            WidgetItem(id: "mac:AA:00:00:00:00:04", name: "Trackpad", kind: "TRACKPAD", level: 88, readingAtMs: nowMs - 9 * min,
                       source: .otherMac, via: "Mac mini"),
            WidgetItem(id: "AA:00:00:00:00:05", name: "Headphones", kind: "HEADPHONES", level: 47, connected: false,
                       readingAtMs: nowMs - 20 * min, source: .phoneBluetooth),
        ]
        return WidgetSnapshot(writtenAtMs: nowMs, macName: "This Mac", phonePaired: true, phoneReceivedAtMs: nowMs - 2 * min, items: items)
    }
}
