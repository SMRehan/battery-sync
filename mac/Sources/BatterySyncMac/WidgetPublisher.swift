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

    /// Builds the widget items from the app's model: this Mac's battery, the merged device list (`shown`: what this Mac reads, with
    /// fresher phone values filled in), the devices only the phone knows (`phoneOnly`), the other Macs it relays (`otherMacs`) and the
    /// phone itself. Writes the snapshot and reloads if due.
    func publish(battery: MacBattery?, shown: [ShownDevice], phoneOnly: [ShownDevice], otherMacs: [ShownDevice], directMacs: Set<String> = [], phone: PhoneInfo?,
                 phoneReceivedAtMs: Int64?, phonePaired: Bool, macName: String, lowLevel: Int, nowMs: Int64) {
        var items: [WidgetItem] = []
        if let b = battery {
            items.append(WidgetItemBuilder.mac(level: b.level, charging: b.charging, external: b.external, voltageMv: b.voltageMv,
                                               currentMa: b.currentMa, powerW: b.powerW, atMs: nowMs, tracker: tracker))
        }
        if let p = phone, let level = p.level {
            items.append(WidgetItemBuilder.phone(name: p.name, level: level, state: p.state, currentMa: p.currentMa,
                                                 readingAtMs: PhoneMerge.clamp(p.readingAtMs, phoneReceivedAtMs), tracker: tracker))
        }
        for s in shown + phoneOnly + otherMacs {
            let d = s.device
            if var item = WidgetItemBuilder.shown(addr: d.addr, name: d.name, kind: d.kind.rawValue, minorType: d.minorType, level: d.level,
                                                  left: d.left, right: d.right, caseLevel: d.caseLevel,
                                                  partCharging: d.charging == true || d.leftCharging == true || d.rightCharging == true, state: s.state,
                                                  connected: s.connected, readingAtMs: s.readingAtMs, macSrc: d.src,
                                                  phoneSource: s.phoneSource, via: s.via, icon: s.icon, tracker: tracker) {
                // A Mac this Mac is paired with directly: its own battery row is a link of this Mac's own.
                if item.kind == "MAC", let v = s.via, directMacs.contains(v) { item.direct = true }
                items.append(item)
            }
        }
        // One cell per device id (a device can reach the Mac twice; the first, the Mac's own merged row, wins).
        var seen = Set<String>()
        items = items.filter { seen.insert($0.id).inserted }
        let snapshot = WidgetSnapshot(writtenAtMs: nowMs, macName: macName, lowLevel: lowLevel, phonePaired: phonePaired,
                                      phoneReceivedAtMs: phoneReceivedAtMs, items: items)
        write(snapshot, nowMs: nowMs)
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
