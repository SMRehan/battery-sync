import AppIntents
import SwiftUI
import WidgetKit

/// Control Center (and menu bar) control, macOS 26+: the most urgent device's glyph, name and level. Clicking opens the app.
@available(macOS 26.0, *)
struct UrgentDeviceControl: ControlWidget {
    var body: some ControlWidgetConfiguration {
        StaticControlConfiguration(kind: WidgetStore.controlKind, provider: UrgentValueProvider()) { value in
            ControlWidgetButton(action: OpenBatterySyncIntent()) {
                Label {
                    Text(value.title)
                    Text(value.subtitle)
                } icon: {
                    Image(systemName: value.glyph)
                }
            }
        }
        .displayName("Most urgent battery")
        .description("The device that needs you first: just full on a charger, low, or draining fast.")
    }
}

@available(macOS 26.0, *)
struct UrgentValue: Sendable {
    var title: String
    var subtitle: String
    var glyph: String
}

@available(macOS 26.0, *)
struct UrgentValueProvider: ControlValueProvider {
    var previewValue: UrgentValue { Self.value(from: WidgetSamples.snapshot()) }

    func currentValue() async throws -> UrgentValue {
        guard let snap = WidgetStore.read()?.snapshot else { return UrgentValue(title: "battery-sync", subtitle: "No data yet", glyph: "battery.50percent") }
        return Self.value(from: snap)
    }

    static func value(from snap: WidgetSnapshot) -> UrgentValue {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        guard let item = WidgetPriority.mostUrgent(snap, nowMs: nowMs) else {
            return UrgentValue(title: "battery-sync", subtitle: "Nothing reporting", glyph: "battery.50percent")
        }
        // Title "name · %", subtitle = the reason (and the path in words), glyph = the device; macOS draws the control's chrome.
        let reason = WidgetPriority.reason(item, nowMs: nowMs, lowLevel: snap.lowLevel)
        let subtitle = [reason, item.source.label].compactMap { $0 }.joined(separator: " · ")
        return UrgentValue(title: "\(item.name) · \(item.level)%", subtitle: subtitle, glyph: item.glyph)
    }
}

/// Opens battery-sync for Mac (its status window).
@available(macOS 26.0, *)
struct OpenBatterySyncIntent: AppIntent {
    static let title: LocalizedStringResource = "Open battery-sync"
    static let openAppWhenRun = true
    func perform() async throws -> some IntentResult { .result() }
}
