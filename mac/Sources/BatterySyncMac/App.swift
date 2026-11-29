import AppKit
import BatterySyncMacCore
import SwiftUI
import UserNotifications

/// A background app with no menu bar item and no Dock icon (LSUIElement). It starts at login through its launch agent
/// (`--background`, no window). Opening it from Finder or /Applications shows the status window; a pairing request shows a
/// notification and a small floating Allow/Deny panel.
@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate, UNUserNotificationCenterDelegate {
    private let background: Bool
    private let instance: InstanceLock
    private var model: AppModel!
    private var statusWindow: NSWindow?
    private var pairingPanel: NSPanel?

    nonisolated static let pairCategory = "PAIR"
    nonisolated static let allowAction = "ALLOW"
    nonisolated static let denyAction = "DENY"
    static let pairNotificationId = "pairing"

    init(background: Bool, instance: InstanceLock) {
        self.background = background
        self.instance = instance
        super.init()
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        NSApp.setActivationPolicy(.accessory)  // also when run unbundled
        model = AppModel()
        model.onPairing = { [weak self] state, paired in self?.pairingChanged(state, paired: paired) }
        model.onLow = { [weak self] item in
            self?.notify(title: "\(item.name) is at \(item.level)%", body: "Charge it soon.", actions: false)
        }
        model.registerLoginItemOnce()
        setUpNotifications()
        DistributedNotificationCenter.default().addObserver(forName: InstanceLock.showStatusNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.showStatus() }
        }
        if !background { showStatus() }
    }

    /// Opening the app again (Finder, Spotlight, Dock) while it runs.
    func applicationShouldHandleReopen(_ sender: NSApplication, hasVisibleWindows flag: Bool) -> Bool {
        showStatus()
        return false
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { false }

    // MARK: Status window

    func showStatus() {
        if statusWindow == nil {
            let w = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 380, height: 560), styleMask: [.titled, .closable, .miniaturizable],
                             backing: .buffered, defer: false)
            w.title = "battery-sync for Mac"
            w.isReleasedWhenClosed = false
            w.contentView = NSHostingView(rootView: StatusView(model: model))
            w.center()
            w.setFrameAutosaveName("status")
            statusWindow = w
        }
        model.refreshBattery(); model.refreshDevices(); model.refreshLogin(); model.refreshHistoryStats()
        NSApp.activate(ignoringOtherApps: true)
        statusWindow?.makeKeyAndOrderFront(nil)
    }

    // MARK: Pairing

    private func pairingChanged(_ state: PairingState, paired: Bool) {
        switch state {
        case .awaitingUser(let code):
            showPairingPanel()
            notify(title: "Pair with your phone?", body: "Code \(Format.code(code)). Check that your phone shows the same code, then allow.", actions: true)
        case .awaitingPhone:
            showPairingPanel()
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.pairNotificationId])
        case .idle:
            closePairingPanel()
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.pairNotificationId])
            if paired { notify(title: "Phone paired", body: "Your phone now gets this Mac's battery and its Bluetooth devices.", actions: false) }
        }
    }

    private func showPairingPanel() {
        if pairingPanel == nil {
            let p = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 340, height: 230), styleMask: [.titled, .closable, .nonactivatingPanel, .utilityWindow],
                            backing: .buffered, defer: false)
            p.title = "battery-sync"
            p.level = .floating
            p.isFloatingPanel = true
            p.hidesOnDeactivate = false
            p.isReleasedWhenClosed = false
            p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
            p.contentView = NSHostingView(rootView: PairingView(model: model))
            p.delegate = PanelCloser.shared
            PanelCloser.shared.onClose = { [weak self] in self?.model.cancelPairing() }
            pairingPanel = p
        }
        guard let p = pairingPanel else { return }
        if !p.isVisible {
            if let screen = NSScreen.main?.visibleFrame {
                p.setFrameTopLeftPoint(NSPoint(x: screen.maxX - p.frame.width - 16, y: screen.maxY - 16))
            }
            p.orderFrontRegardless()
        }
    }

    private func closePairingPanel() {
        PanelCloser.shared.closingInCode = true
        pairingPanel?.close()
        PanelCloser.shared.closingInCode = false
    }

    // MARK: Notifications

    private func setUpNotifications() {
        guard Bundle.main.bundleIdentifier == AppModel.bundleId else { return }  // UNUserNotificationCenter needs the bundle
        let center = UNUserNotificationCenter.current()
        center.delegate = self
        let allow = UNNotificationAction(identifier: Self.allowAction, title: "Allow", options: [])
        let deny = UNNotificationAction(identifier: Self.denyAction, title: "Deny", options: [.destructive])
        center.setNotificationCategories([UNNotificationCategory(identifier: Self.pairCategory, actions: [allow, deny], intentIdentifiers: [])])
        center.requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    private func notify(title: String, body: String, actions: Bool) {
        guard Bundle.main.bundleIdentifier == AppModel.bundleId else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = actions ? .default : nil
        if actions { content.categoryIdentifier = Self.pairCategory }
        let request = UNNotificationRequest(identifier: actions ? Self.pairNotificationId : UUID().uuidString, content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request)
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                                            withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
        completionHandler([.banner, .sound])
    }

    nonisolated func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                                            withCompletionHandler completionHandler: @escaping () -> Void) {
        let action = response.actionIdentifier
        let isPair = response.notification.request.content.categoryIdentifier == Self.pairCategory
        Task { @MainActor in
            switch action {
            case Self.allowAction: self.model.confirmPairing()
            case Self.denyAction: self.model.cancelPairing()
            default: if isPair { self.showPairingPanel() } else { self.showStatus() }  // a click on the notification itself
            }
            completionHandler()
        }
    }
}

/// Closing the pairing panel with its close button is a Deny; closing it because pairing ended is not.
@MainActor
final class PanelCloser: NSObject, NSWindowDelegate {
    static let shared = PanelCloser()
    var onClose: (() -> Void)?
    var closingInCode = false
    func windowWillClose(_ notification: Notification) { if !closingInCode { onClose?() } }
}
