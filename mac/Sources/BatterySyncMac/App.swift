import AppKit
import os
import BatterySyncMacCore
import BatterySyncWidgetData
import SwiftUI
import UserNotifications

/// A background app with no menu bar item and no Dock icon (LSUIElement). It starts at login through its launch agent
/// (`--background`, no window). Opening it from Finder or /Applications shows the status window; a pairing request shows a
/// notification and a small floating Allow/Deny panel. The one exception to "no menu bar item": while this build may not read
/// its pairing keys (and the warning is not snoozed) a key item shows in the menu bar, with Allow access…, Snooze and Open.
@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate, UNUserNotificationCenterDelegate {
    private let background: Bool
    private let instance: InstanceLock
    private var model: AppModel!
    private var statusWindow: NSWindow?
    private var pairingPanel: NSPanel?
    private var peerPanel: NSPanel?

    nonisolated static let pairCategory = "PAIR"
    nonisolated static let allowAction = "ALLOW"
    nonisolated static let denyAction = "DENY"
    static let pairNotificationId = "pairing"
    nonisolated static let peerNotificationId = "peer-pairing"
    nonisolated static let keyNotificationId = "key-access"
    nonisolated static let keyCategory = "KEYACCESS"
    nonisolated static let keyAllowAction = "KEY_ALLOW"
    nonisolated static let keySnoozeAction = "KEY_SNOOZE"
    private var keyStatusItem: NSStatusItem?
    private let log = Logger(subsystem: "com.rehansyed.batterysync.mac", category: "key-access")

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
            self?.notify(title: "\(item.name) is at \(item.level)%", body: "Charge it soon.", actions: false,
                         glyph: BSGlyph.device(kind: item.kind ?? "OTHER", name: item.name, icon: item.icon))
        }
        model.peers.onPairingEvent = { [weak self] e in self?.peerPairing(e) }
        model.keyNotificationShown = { await Self.keyNotificationDelivered() }
        model.onKeyWarning = { [weak self] d in self?.keyWarning(d) }
        model.migrateLoginItem()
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

    // MARK: Pairing with another Mac (docs/design/mac-to-mac-link.md section 3)

    private func peerPairing(_ event: PeerPairingEvent) {
        switch event {
        case .codeReady(let code, let name):
            showPeerPanel()
            notify(title: "Pair with \(name)?", body: "Code \(Format.code(code)). Check that \(name) shows the same code, then allow.", actions: true, identifier: Self.peerNotificationId)
        case .paired(_, let name):
            closePeerPanel()
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.peerNotificationId])
            notify(title: "\(name) paired", body: "This Mac and \(name) now share their batteries.", actions: false)
        case .dropped:
            closePeerPanel()
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.peerNotificationId])
        }
    }

    private func showPeerPanel() {
        if peerPanel == nil {
            let p = NSPanel(contentRect: NSRect(x: 0, y: 0, width: 340, height: 230), styleMask: [.titled, .closable, .nonactivatingPanel, .utilityWindow],
                            backing: .buffered, defer: false)
            p.title = "battery-sync"
            p.level = .floating
            p.isFloatingPanel = true
            p.hidesOnDeactivate = false
            p.isReleasedWhenClosed = false
            p.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary]
            p.contentView = NSHostingView(rootView: PeerPairingView(peers: model.peers))
            p.delegate = PeerPanelCloser.shared
            PeerPanelCloser.shared.onClose = { [weak self] in self?.model.peers.cancelPairing() }
            peerPanel = p
        }
        guard let p = peerPanel else { return }
        if !p.isVisible {
            if let screen = NSScreen.main?.visibleFrame {
                p.setFrameTopLeftPoint(NSPoint(x: screen.maxX - p.frame.width - 16, y: screen.maxY - 16))
            }
            p.orderFrontRegardless()
        }
    }

    private func closePeerPanel() {
        PeerPanelCloser.shared.closingInCode = true
        peerPanel?.close()
        PeerPanelCloser.shared.closingInCode = false
    }

    // MARK: Notifications

    private func setUpNotifications() {
        guard Bundle.main.bundleIdentifier == AppModel.bundleId else { return }  // UNUserNotificationCenter needs the bundle
        let center = UNUserNotificationCenter.current()
        center.delegate = self
        let allow = UNNotificationAction(identifier: Self.allowAction, title: "Allow", options: [])
        let deny = UNNotificationAction(identifier: Self.denyAction, title: "Deny", options: [.destructive])
        let keyAllow = UNNotificationAction(identifier: Self.keyAllowAction, title: KeyAccessText.button, options: [.foreground])
        let keySnooze = UNNotificationAction(identifier: Self.keySnoozeAction, title: KeyAccessText.snooze, options: [])
        center.setNotificationCategories([
            UNNotificationCategory(identifier: Self.pairCategory, actions: [allow, deny], intentIdentifiers: []),
            UNNotificationCategory(identifier: Self.keyCategory, actions: [keyAllow, keySnooze], intentIdentifiers: [], options: [.customDismissAction]),
        ])
        center.requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    // MARK: Pairing key warning (KeyWarningPolicy)

    /// Whether the key notification is still in Notification Centre (not dismissed).
    nonisolated static func keyNotificationDelivered() async -> Bool {
        guard Bundle.main.bundleIdentifier == AppModel.bundleId else { return false }
        return await UNUserNotificationCenter.current().deliveredNotifications().contains { $0.request.identifier == keyNotificationId }
    }

    private func keyWarning(_ d: KeyWarningPolicy.Decision) {
        setKeyStatusItem(d.menuBarItem)
        switch d.notification {
        case .post:
            guard Bundle.main.bundleIdentifier == AppModel.bundleId else { break }
            let content = UNMutableNotificationContent()
            content.title = KeyAccessText.title
            content.body = KeyAccessText.body
            content.categoryIdentifier = Self.keyCategory
            content.sound = .default
            UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: Self.keyNotificationId, content: content, trigger: nil))
            log.notice("pairing key warning: notification posted")
        case .remove:
            UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [Self.keyNotificationId])
            log.notice("pairing key warning: notification removed")
        case .none: break
        }
    }

    /// The menu bar item: only while the keys are blocked and the warning is not snoozed.
    private func setKeyStatusItem(_ on: Bool) {
        if !on {
            if let item = keyStatusItem { NSStatusBar.system.removeStatusItem(item); keyStatusItem = nil; log.notice("pairing key warning: menu bar item removed") }
            return
        }
        guard keyStatusItem == nil else { return }
        let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.squareLength)
        let image = NSImage(systemSymbolName: "key.slash", accessibilityDescription: KeyAccessText.menuHeader)
            ?? NSImage(systemSymbolName: "key.fill", accessibilityDescription: KeyAccessText.menuHeader)
        image?.isTemplate = true
        item.button?.image = image
        item.button?.toolTip = KeyAccessText.title
        let menu = NSMenu()
        let header = NSMenuItem(title: KeyAccessText.menuHeader, action: nil, keyEquivalent: "")
        header.isEnabled = false
        menu.addItem(header)
        menu.addItem(.separator())
        menu.addItem(withTitle: KeyAccessText.button, action: #selector(keyAllowFromMenu), keyEquivalent: "").target = self
        menu.addItem(withTitle: KeyAccessText.snooze, action: #selector(keySnoozeFromMenu), keyEquivalent: "").target = self
        menu.addItem(.separator())
        menu.addItem(withTitle: KeyAccessText.open, action: #selector(openFromMenu), keyEquivalent: "").target = self
        menu.autoenablesItems = false
        item.menu = menu
        keyStatusItem = item
        log.notice("pairing key warning: menu bar item shown")
    }

    @objc private func keyAllowFromMenu() { model.checkKeyAccess(allowUI: true) }
    @objc private func keySnoozeFromMenu() { model.snoozeKeyWarning() }
    @objc private func openFromMenu() { showStatus() }

    private func notify(title: String, body: String, actions: Bool, identifier: String? = nil, glyph: BSGlyph? = nil) {
        guard Bundle.main.bundleIdentifier == AppModel.bundleId else { return }
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        if let attachment = glyph?.notificationAttachment() { content.attachments = [attachment] }
        content.sound = actions ? .default : nil
        if actions { content.categoryIdentifier = Self.pairCategory }
        let request = UNNotificationRequest(identifier: identifier ?? (actions ? Self.pairNotificationId : UUID().uuidString), content: content, trigger: nil)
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
        let isPeer = response.notification.request.identifier == Self.peerNotificationId
        let isKey = response.notification.request.identifier == Self.keyNotificationId
        Task { @MainActor in
            switch action {
            case Self.keyAllowAction: self.showStatus(); self.model.checkKeyAccess(allowUI: true)
            case Self.keySnoozeAction: self.model.snoozeKeyWarning()
            case UNNotificationDismissActionIdentifier where isKey: self.model.evaluateKeyWarning()  // re-posted later if still blocked
            case Self.allowAction: if isPeer { self.model.peers.confirmPairing() } else { self.model.confirmPairing() }
            case Self.denyAction: if isPeer { self.model.peers.cancelPairing() } else { self.model.cancelPairing() }
            default: if isPeer { self.showPeerPanel() } else if isPair { self.showPairingPanel() } else { self.showStatus() }  // a click on the notification itself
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

/// Closing the Mac pairing panel with its close button is a Deny; closing it because pairing ended is not.
@MainActor
final class PeerPanelCloser: NSObject, NSWindowDelegate {
    static let shared = PeerPanelCloser()
    var onClose: (() -> Void)?
    var closingInCode = false
    func windowWillClose(_ notification: Notification) { if !closingInCode { onClose?() } }
}
