import BatterySyncMacCore
import BatterySyncWidgetData
import Foundation
import WidgetKit

/// Writes the widgets' snapshot whenever the app's data changes and asks WidgetKit to reload, at most every few minutes:
/// right away (30 s floor) when a device changes tier or badge (plugged in, went low, reached full, appeared, left), otherwise
/// at most every 5 minutes. A reload that is due but too early is scheduled for when it is allowed.
@MainActor
final class WidgetPublisher {
    static let urgentFloorMs: Int64 = 30_000
    static let routineFloorMs: Int64 = 5 * 60_000

    private let tracker = WidgetRateTracker()
    private var lastSignature: [String] = []
    private var lastContent: Data?
    private var lastReloadMs: Int64 = 0
    private var pending: Task<Void, Never>?
    private var pendingDueMs: Int64 = .max

    /// Phone-side items (the phone and its devices), set by the two-way link; kept until replaced.
    private(set) var phoneItems: [WidgetItem] = []
    var phoneReceivedAtMs: Int64?

    /// Builds widget items from what the Mac read itself plus `phoneItems`, writes the snapshot and reloads if due.
    func publish(battery: MacBattery?, devices: [BtDevice], phonePaired: Bool, macName: String, lowLevel: Int = WidgetPriority.defaultLowLevel,
                 nowMs: Int64) {
        var items: [WidgetItem] = []
        if let b = battery {
            items.append(WidgetItemBuilder.mac(level: b.level, charging: b.charging, external: b.external, voltageMv: b.voltageMv,
                                               currentMa: b.currentMa, atMs: nowMs, tracker: tracker))
        }
        for d in devices {
            let charging: Bool? = (d.leftCharging == true || d.rightCharging == true) ? true : nil
            if let item = WidgetItemBuilder.macDevice(addr: d.addr, name: d.name, kind: d.kind.rawValue, minorType: d.minorType, level: d.level,
                                                      left: d.left, right: d.right, caseLevel: d.caseLevel, charging: charging,
                                                      readingAtMs: d.readingAtMs, src: d.src, tracker: tracker) {
                items.append(item)
            }
        }
        // A device both sides see: the Mac's own reading stays (the merge in the app decides values; here the Mac wins on a tie).
        let macIds = Set(items.map(\.id))
        items += phoneItems.filter { !macIds.contains($0.id) }
        let snapshot = WidgetSnapshot(writtenAtMs: nowMs, macName: macName, lowLevel: lowLevel, phonePaired: phonePaired,
                                      phoneReceivedAtMs: phoneReceivedAtMs, items: items)
        write(snapshot, nowMs: nowMs)
    }

    /// Replaces the phone-side items (call before `publish`).
    func setPhoneItems(_ items: [WidgetItem], receivedAtMs: Int64?) {
        phoneItems = items
        phoneReceivedAtMs = receivedAtMs
    }

    var rateTracker: WidgetRateTracker { tracker }

    private func write(_ snapshot: WidgetSnapshot, nowMs: Int64) {
        var forCompare = snapshot
        forCompare.writtenAtMs = 0
        let content = try? forCompare.jsonData()
        guard content != lastContent else { return }
        lastContent = content
        WidgetStore.write(snapshot)

        let signature = WidgetPriority.ordered(snapshot.items, nowMs: nowMs, lowLevel: snapshot.lowLevel).map {
            "\($0.id)|\(WidgetPriority.tier($0, nowMs: nowMs, lowLevel: snapshot.lowLevel).rawValue)|\(WidgetBadge.of($0, lowLevel: snapshot.lowLevel))"
        }
        let urgent = signature != lastSignature
        lastSignature = signature
        reload(urgent: urgent, nowMs: nowMs)
    }

    private func reload(urgent: Bool, nowMs: Int64) {
        let floor = urgent ? Self.urgentFloorMs : Self.routineFloorMs
        let dueAt = lastReloadMs + floor
        if nowMs >= dueAt {
            pending?.cancel(); pending = nil; pendingDueMs = .max
            lastReloadMs = nowMs
            WidgetCenter.shared.reloadAllTimelines()
            return
        }
        guard dueAt < pendingDueMs else { return }
        pending?.cancel()
        pendingDueMs = dueAt
        let wait = UInt64(dueAt - nowMs) * 1_000_000
        pending = Task { [weak self] in
            try? await Task.sleep(nanoseconds: wait)
            guard !Task.isCancelled, let self else { return }
            self.pending = nil
            self.pendingDueMs = .max
            self.lastReloadMs = Int64(Date().timeIntervalSince1970 * 1000)
            WidgetCenter.shared.reloadAllTimelines()
        }
    }
}
