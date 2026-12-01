import AppKit
import BatterySyncMacCore
import BatterySyncWidgetData
import os
import SwiftUI
import UserNotifications

/// App side of the HID battery reader (BatterySyncMacCore/HIDBatteryReader.swift): starts it, refreshes the device list when a
/// level changes, raises low-battery notifications for the devices the Mac reads, and backs the Input Monitoring note.
/// Kept apart from AppModel so the hooks there stay three lines.
@MainActor
final class MacDeviceExtras: ObservableObject {
    @Published private(set) var hidStatus = HIDBatteryStatus(access: .unknown, devices: [])

    /// `defaults write com.rehansyed.batterysync.mac lowBatteryAlerts -bool false` turns the notifications off.
    private let alerts = LowBatteryAlerts(enabled: UserDefaults.standard.object(forKey: "lowBatteryAlerts") as? Bool ?? true)
    private let onDevicesChanged: () -> Void
    /// The Mac's last device list, so a device another source covers never gets the Input Monitoring card.
    private var lastDevices: [BtDevice] = []
    private let log = Logger(subsystem: "com.rehansyed.batterysync.mac", category: "hid-battery")
    private var bundled: Bool { Bundle.main.bundleIdentifier == AppModel.bundleId }

    init(onDevicesChanged: @escaping () -> Void) {
        self.onDevicesChanged = onDevicesChanged
        let monitor = HIDBatteryMonitor.shared
        monitor.onChange = { [weak self] in Task { @MainActor in self?.hidChanged() } }
        monitor.start()
        // UNUserNotificationCenter needs the app bundle; asking again when already decided shows nothing.
        if bundled { UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in } }
    }

    /// After every device refresh (the merged list the phone gets).
    func devicesUpdated(_ devices: [BtDevice]) {
        for d in alerts.check(devices) { notifyLow(d) }
        lastDevices = devices
        let before = hidStatus
        hidStatus = HIDBatteryMonitor.shared.status().excluding(coveredBy: devices)
        // Input Monitoring was just allowed: open the waiting devices now rather than at the next poll.
        if before.access != .granted, hidStatus.access == .granted, !hidStatus.devices.isEmpty { HIDBatteryMonitor.shared.refresh() }
    }

    /// "Open Input Monitoring settings": gets battery-sync into the list so the user only flips the switch. macOS answers a
    /// request from a background (accessory) app that is not in front without a prompt and without listing it, so the app comes to
    /// the front first. A request that still does not end in "granted" leaves no usable entry (none at all, or a stale denial from
    /// an earlier build that is not shown): this app's own Input Monitoring entry is reset and asked for once more.
    func allowInputMonitoring() {
        NSApp.activate(ignoringOtherApps: true)
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { [self] in
            let before = HIDAccess.current()
            var granted = HIDAccess.request()
            if !granted {
                let r = Self.resetOwnInputMonitoringEntry()
                log.notice("Input Monitoring: request gave \(HIDAccess.current().rawValue, privacy: .public) (before \(before.rawValue, privacy: .public)); reset own entry: \(r, privacy: .public)")
                granted = HIDAccess.request()
            }
            log.notice("Input Monitoring: after the request \(HIDAccess.current().rawValue, privacy: .public), granted \(granted, privacy: .public)")
            NSWorkspace.shared.open(HIDAccess.settingsURL)
        }
    }

    /// `tccutil reset ListenEvent <this bundle id>`: clears this app's Input Monitoring decision only, never another app's.
    nonisolated static func resetOwnInputMonitoringEntry() -> String {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/usr/bin/tccutil")
        p.arguments = ["reset", "ListenEvent", AppModel.bundleId]
        let pipe = Pipe()
        p.standardOutput = pipe; p.standardError = pipe
        do { try p.run() } catch { return "could not run tccutil: \(error.localizedDescription)" }
        let out = String(decoding: pipe.fileHandleForReading.readDataToEndOfFile(), as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines)
        p.waitUntilExit()
        return "exit \(p.terminationStatus) \(out)"
    }

    private func hidChanged() {
        hidStatus = HIDBatteryMonitor.shared.status().excluding(coveredBy: lastDevices)
        onDevicesChanged()
    }

    private func notifyLow(_ d: BtDevice) {
        guard bundled, let level = d.level else { return }
        let content = UNMutableNotificationContent()
        content.title = "\(d.name) at \(level)%"
        content.body = "Charge it soon."
        content.sound = .default
        if let attachment = BSGlyph.device(kind: d.kind.rawValue, minorType: d.minorType, name: d.name).notificationAttachment() { content.attachments = [attachment] }
        let id = "low-" + (d.addr ?? d.name)
        UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: content, trigger: nil))
    }
}

/// Shown in the status window while a connected keyboard or mouse has a battery the app may not read yet.
struct HIDPermissionNote: View {
    @ObservedObject var extras: MacDeviceExtras

    var body: some View {
        if extras.hidStatus.needsPermission {
            let names = ListFormatter.localizedString(byJoining: extras.hidStatus.waitingNames)
            VStack(alignment: .leading, spacing: 8) {
                Text("Allow Input Monitoring to see \(names)'s battery").font(Brand.labelLarge)
                Text("macOS doesn't show this battery. battery-sync can ask the device for it once you allow Input Monitoring; it reads the battery report only, never keystrokes. If macOS asks, quit and reopen battery-sync afterwards.")
                    .font(Brand.bodyMedium).foregroundStyle(Brand.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
                Button("Open Input Monitoring settings") { extras.allowInputMonitoring() }
            }
            .padding(12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Brand.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 12))
        }
    }
}

/// `--hid-battery [poll seconds]`: dev aid for the live check. Watches Bluetooth HID devices with a battery field and prints
/// every reading with a timestamp (asked for every `poll seconds`, default 30, plus whatever the device sends by itself), so the
/// update cadence can be observed. Runs until interrupted. Input Monitoring is checked for the process that started it: run
/// the app bundle (`open -a ... --args --hid-battery`) and follow `log stream --predicate 'category == "hid-battery"'`, or
/// run the binary from a terminal that has the permission.
func hidBatteryWatch(arguments: [String]) -> Never {
    let i = arguments.firstIndex(of: "--hid-battery") ?? 0
    let interval = (i + 1 < arguments.count ? TimeInterval(arguments[i + 1]) : nil) ?? 30
    let monitor = HIDBatteryMonitor.shared
    monitor.pollInterval = max(5, interval)
    monitor.logSink = { line in
        print("\(Date().ISO8601Format(Date.ISO8601FormatStyle(timeZone: .current).year().month().day().dateSeparator(.dash).dateTimeSeparator(.space).time(includingFractionalSeconds: true).timeSeparator(.colon))) \(line)")
        fflush(stdout)
    }
    monitor.start()
    dispatchMain()
}
