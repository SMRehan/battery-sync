import SwiftUI
import WidgetKit

// battery-sync for Mac: desktop / Notification Center widgets (small, medium, large) and, on macOS 26+, a Control Center control
// with the most urgent device. Data: the app's snapshot (WidgetStore), written whenever its readings change.

@main
struct BatterySyncWidgets: WidgetBundle {
    var body: some Widget {
        DevicesWidget()
        if #available(macOS 26.0, *) {
            UrgentDeviceControl()
        }
    }
}

struct DevicesProvider: TimelineProvider {
    func placeholder(in context: Context) -> DevicesEntry {
        DevicesEntry(date: .now, snapshot: WidgetSamples.snapshot(), isSample: true)
    }

    /// The gallery (isPreview) shows real data only when something is reporting right now; otherwise the sample devices, so the
    /// gallery never shows an empty widget. On the desktop the empty state stays honest.
    func getSnapshot(in context: Context, completion: @escaping (DevicesEntry) -> Void) {
        let snap = WidgetStore.read()?.snapshot
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let reporting = snap.map { !WidgetPriority.ordered($0.items, nowMs: nowMs, lowLevel: $0.lowLevel).isEmpty } ?? false
        if context.isPreview && !reporting {
            completion(placeholder(in: context))
        } else {
            completion(DevicesEntry(date: .now, snapshot: snap, isSample: false))
        }
    }

    /// One entry now, one at the next moment the order changes on its own (a just-full window ending, a reading going stale),
    /// then every 15 minutes so the ages stay right. The app's reloads move it on in between.
    func getTimeline(in context: Context, completion: @escaping (Timeline<DevicesEntry>) -> Void) {
        let snap = WidgetStore.read()?.snapshot
        let now = Date()
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        var entries = [DevicesEntry(date: now, snapshot: snap, isSample: false)]
        let quarter = now.addingTimeInterval(15 * 60)
        if let snap, let next = WidgetPriority.nextChangeMs(snap.items, nowMs: nowMs) {
            let at = Date(timeIntervalSince1970: TimeInterval(next) / 1000)
            if at < quarter { entries.append(DevicesEntry(date: at, snapshot: snap, isSample: false)) }
        }
        entries.append(DevicesEntry(date: quarter, snapshot: snap, isSample: false))
        completion(Timeline(entries: entries, policy: .after(quarter)))
    }
}

struct DevicesWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WidgetStore.devicesKind, provider: DevicesProvider()) { entry in
            DevicesWidgetFamilyView(entry: entry)
                .containerBackground(for: .widget) { WidgetPalette.background }
        }
        .configurationDisplayName("Batteries")
        .description("Your devices' batteries, most urgent first, and how each one reaches this Mac.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
    }
}
