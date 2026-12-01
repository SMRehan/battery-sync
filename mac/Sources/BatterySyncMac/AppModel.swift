import AppKit
import os
import BatterySyncMacCore
import BatterySyncWidgetData
import ServiceManagement
import SwiftUI

/// Whether the app starts at login (SMAppService agent, see LoginItem).
enum LoginState: Equatable {
    case on, off, needsApproval, unavailable(String)
    /// On, but registered by an earlier build: launchd will not start this one at login until it is registered again.
    case needsReregister
}

@MainActor
final class AppModel: ObservableObject {
    nonisolated static let bundleId = "com.rehansyed.batterysync.mac"

    @Published var battery: MacBattery?
    @Published var devices: [BtDevice] = []
    @Published var devicesLoaded = false
    @Published var link = LinkStatus(bluetoothReady: false, bluetoothNote: nil, advertising: false, pairedPhones: 0,
                                     phoneConnected: false, lastSyncMs: nil, pairing: .idle)
    @Published var login: LoginState = .off
    @Published var loginError: String?
    /// Whether this build may read its pairing keys (KeyAccess.swift); nil until the first check.
    @Published var keyAccess: KeyAccessReport?
    /// "Snooze for a day" on the warning: the menu bar item and notification are hidden until then (state.json).
    @Published var keySnoozedUntil: Date?
    /// What to show for the warning (menu bar item, notification), after every check; set by the app delegate.
    var onKeyWarning: ((KeyWarningPolicy.Decision) -> Void)?
    /// Whether the warning notification is still in Notification Centre; set by the app delegate.
    var keyNotificationShown: () async -> Bool = { false }
    private var keyPolicy = KeyWarningPolicy()
    private var keyRecheck: Timer?
    private var lastKeyCheck = Date.distantPast
    @Published var historyCount = 0
    @Published var historyOldestMs: Int64?
    @Published var historyAckMs: Int64?
    @Published var historyWaiting = 0
    /// The phone's last snapshot (section 4c) and when it came.
    @Published var phone: PhoneInfo?
    @Published var phoneReceivedAtMs: Int64?
    /// The Mac's devices with fresher phone values filled in, and the devices only the phone knows.
    @Published var shown: [ShownDevice] = []
    @Published var phoneOnly: [ShownDevice] = []
    /// Other Macs paired to the same phone, relayed by it (those with no direct link of their own).
    @Published var otherMacs: [ShownDevice] = []
    /// Macs linked directly (docs/design/mac-to-mac-link.md): their battery and the devices they read. Display only.
    @Published var peerSections: [PeerSection] = []
    @Published var lowAlerts = false
    @Published var lowAlertLevel = 20

    /// Called with each device that just went low (only while low alerts are on).
    var onLow: ((LowAlerts.Item) -> Void)?

    /// Called when a pairing request starts (the code), moves on, or ends (`paired` is true when a phone was added).
    var onPairing: ((PairingState, _ paired: Bool) -> Void)?

    let macName = MacInfo.computerName()
    private let state: AppState
    private let history: HistoryLog
    private let keys = PeerLinkModel.standardPhoneKeyStore()
    private let snapshots: SnapshotService
    private let phones: PhoneStore
    private let alerts = LowAlerts()
    private var server: MacPeripheralServer?
    private var watcher: BluetoothConnectionWatcher?
    private var timer: Timer?
    private var pruneTimer: Timer?
    private var debounce: Task<Void, Never>?
    private var deviceRefreshRunning = false
    /// HID battery reader and low-battery notifications (HIDBatteryHooks.swift).
    private(set) var deviceExtras: MacDeviceExtras?
    /// The desktop / Notification Center widgets' snapshot (App Group) and their reloads.
    let widgets = WidgetPublisher()
    /// The Mac-to-Mac link: listener, exchanges, pairing window and the peers' last frames.
    let peers: PeerLinkModel

    /// `live: false` builds a model with no Bluetooth, timers or recording (the `--render-preview` boards).
    init(live: Bool = true) {
        state = AppState()
        history = HistoryLog(directory: live ? AppState.defaultDirectory() : nil)
        phones = PhoneStore(directory: live ? AppState.defaultDirectory() : nil)
        snapshots = SnapshotService(identity: MacInfo.identity(state: state), state: state)
        peers = PeerLinkModel(live: live, snapshots: snapshots, identity: MacInfo.identity(state: state), bundled: Bundle.main.bundleIdentifier == Self.bundleId)
        peers.onChange = { [weak self] in self?.remerge() }
        link.pairedPhones = keys.allPhoneIds().count
        link.lastSyncMs = state.lastSyncMs
        lowAlerts = state.lowAlerts
        keyPolicy = KeyWarningPolicy(snoozedUntil: state.keyWarningSnoozedUntil)
        keySnoozedUntil = keyPolicy.snoozedUntil
        lowAlertLevel = state.lowAlertLevel
        phone = phones.document?.phone
        phoneReceivedAtMs = phones.receivedAtMs
        refreshLogin()
        refreshHistoryStats()
        guard live else { return }

        // The Bluetooth permission needs the bundle's Info.plist; a bare `swift run` binary would crash in CoreBluetooth.
        if Bundle.main.bundleIdentifier == Self.bundleId {
            let s = MacPeripheralServer(keyStore: keys, snapshots: snapshots, history: history, state: state, phones: phones)
            s.onStatus = { [weak self] status in Task { @MainActor in self?.apply(status: status) } }
            s.onPhoneSnapshot = { [weak self] _ in Task { @MainActor in self?.phoneChanged() } }
            s.onHistoryAck = { [weak self] _ in Task { @MainActor in self?.refreshHistoryStats() } }
            if let svc = peers.service { s.peerBle = svc.makeBleResponder() }
            server = s
            s.start()
        } else {
            link.bluetoothNote = "Not running as the app bundle: Bluetooth sharing is off (build with mac/build.sh)"
        }

        watcher = BluetoothConnectionWatcher { [weak self] in
            Task { @MainActor in self?.deviceChangeNotified() }
        }
        watcher?.start()
        NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.didWakeNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.peers.didWake() }
        }
        deviceExtras = MacDeviceExtras { [weak self] in self?.refreshDevices() }
        // A key read that failed because this build is not allowed yet (the phone's AUTH, a peer's handshake): check and warn.
        KeyReadReporter.setHandler { [weak self] _ in Task { @MainActor in self?.keyReadBlocked() } }
        checkKeyAccess()

        refreshBattery()
        refreshDevices()
        timer = Timer.scheduledTimer(withTimeInterval: 60, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.refreshBattery(); self?.refreshDevices() }
        }
        pruneTimer = Timer.scheduledTimer(withTimeInterval: 3600, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.history.prune(nowMs: Self.nowMs()); self?.refreshHistoryStats() }
        }
    }

    static func nowMs() -> Int64 { Int64(Date().timeIntervalSince1970 * 1000) }

    private func apply(status: LinkStatus) {
        let before = link
        link = status
        if before.pairing != status.pairing {
            onPairing?(status.pairing, status.pairing == .idle && status.pairedPhones > before.pairedPhones)
        } else if status.pairedPhones > before.pairedPhones {
            onPairing?(.idle, true)
        }
        if status.lastSyncMs != before.lastSyncMs { refreshHistoryStats() }
    }

    // MARK: Readings (recorded whether or not a phone is connected)

    func refreshBattery() {
        let b = MacBatteryReader.read()
        battery = b
        snapshots.update(battery: b)
        if let b {
            let now = Self.nowMs()
            let stored = history.recordMac(b, atMs: now)
            let health = history.recordHealth(b, atMs: now)
            if stored || health { refreshHistoryStats() }
        }
        server?.snapshotChanged()
        peers.contentChanged()
        publishWidgets()
    }

    func refreshDevices() {
        guard !deviceRefreshRunning else { return }
        deviceRefreshRunning = true
        Task.detached(priority: .utility) { [weak self] in
            let merged = DeviceReaders.readAll()
            await self?.apply(devices: merged)
        }
    }

    private func apply(devices merged: [BtDevice]) {
        devices = merged
        devicesLoaded = true
        // The phone gets only what the Mac read itself, never the phone's own values back.
        snapshots.update(devices: merged)
        remerge()
        deviceRefreshRunning = false
        if history.recordDevices(merged, atMs: Self.nowMs()) > 0 { refreshHistoryStats() }
        deviceExtras?.devicesUpdated(merged)
        server?.snapshotChanged()
        peers.contentChanged()
    }

    /// Hands the widgets this Mac's battery, the merged device lists and the phone (WidgetPublisher reloads them when due).
    /// Called at the end of remerge() (devices refreshed, a phone snapshot, forget phone) and after refreshBattery().
    func publishWidgets() {
        guard devicesLoaded else { return }  // the first battery read comes before the first device read; wait for both
        // Low = the alert level when alerts are on, else the window's 15 % (same as its colours).
        widgets.publish(battery: battery, shown: shown, phoneOnly: phoneOnly,
                        otherMacs: otherMacs + peerSections.flatMap { ($0.battery.map { [$0] } ?? []) + $0.devices.map(\.shown) }, phone: phone,
                        phoneReceivedAtMs: phoneReceivedAtMs, phonePaired: link.pairedPhones > 0, macName: macName,
                        lowLevel: lowAlerts ? lowAlertLevel : WidgetPriority.defaultLowLevel, nowMs: Self.nowMs())
    }

    private func deviceChangeNotified() {
        debounce?.cancel()
        debounce = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 3_000_000_000)  // let the profiler see the new state
            if !Task.isCancelled { self?.refreshDevices() }
        }
    }

    // MARK: The phone's data (section 4c)

    private func phoneChanged() {
        phone = phones.document?.phone
        phoneReceivedAtMs = phones.receivedAtMs
        remerge()
    }

    /// Rebuilds the shown lists and checks low levels.
    func remerge() {
        // Peer rows are display-only: history, the phone's snapshot and the alerts below use this Mac's own readings and the phone's
        // rows, never `peerSections` (PeerMerge.swift). A directly linked Mac replaces the phone's relay of it when at least as fresh.
        let r = PeerMerge.build(own: devices, phone: phones.document, phoneReceivedAtMs: phones.receivedAtMs, ownMacId: state.macId,
                                peers: peers.snapshots, nowMs: Self.nowMs())
        shown = r.shown
        phoneOnly = r.phoneOnly
        otherMacs = r.otherMacs
        peerSections = r.sections
        checkLow()
        publishWidgets()
    }

    private func checkLow() {
        guard lowAlerts else { return }
        var items: [LowAlerts.Item] = []
        if let p = phone, let level = p.level {
            items.append(.init(key: "phone", name: p.name ?? "Your phone", level: level, charging: p.state == "CHARGING" || p.state == "FULL",
                               readingAtMs: PhoneMerge.clamp(p.readingAtMs, phoneReceivedAtMs)))
        }
        for d in shown + phoneOnly + otherMacs {
            guard let level = d.device.level else { continue }
            // Mac-read keyboards, mice and trackpads have their own default-on alerts (HIDBatteryHooks.swift): never twice.
            if d.phoneSource == nil, d.fromPhone.isEmpty, LowBatteryAlerts.alertsByDefault(d.device) { continue }
            let charging = d.state == "CHARGING" || d.state == "FULL" || d.device.charging == true || d.device.leftCharging == true || d.device.rightCharging == true
            items.append(.init(key: d.device.addr ?? "\(d.device.name)|\(d.device.kind.rawValue)", name: d.device.name, level: level, charging: charging, readingAtMs: d.readingAtMs))
        }
        for item in alerts.check(items, threshold: lowAlertLevel, nowMs: Self.nowMs()) { onLow?(item) }
    }

    func setLowAlerts(_ on: Bool, level: Int? = nil) {
        lowAlerts = on
        if let level { lowAlertLevel = level }
        state.setLowAlerts(on, level: lowAlertLevel)
        checkLow()
    }

    func refreshHistoryStats() {
        historyCount = history.count
        historyOldestMs = history.oldestMs
        historyAckMs = state.historyAckMs
        historyWaiting = history.countAfter(state.historyAckMs ?? 0)
    }

    // MARK: Actions

    func confirmPairing() { server?.confirmPairing() }
    func cancelPairing() { server?.cancelPairing() }

    func forgetPhone() {
        if let server { server.forgetPhones() } else { keys.removeAll(); state.resetPhone(); link.pairedPhones = 0 }
        phones.forget()
        phoneChanged()
        link.lastSyncMs = nil
        refreshHistoryStats()
    }

    // MARK: Pairing key access (KeyAccess.swift)

    /// Reads every pairing key off the main thread. Without UI nothing is shown; with UI (the window's button) macOS shows its
    /// Allow prompt, and a second read without UI then tells whether Always Allow was chosen (Allow alone lasts one read).
    func checkKeyAccess(allowUI: Bool = false) {
        guard Bundle.main.bundleIdentifier == Self.bundleId else { return }  // the keys belong to the signed app
        lastKeyCheck = Date()
        let services = PeerLinkModel.keyServices()
        Task.detached(priority: .utility) { [weak self] in
            let reader = SystemKeychainReader()
            if allowUI { _ = KeyAccessCheck.run(reader: reader, phoneService: services.phone, peerService: services.peers, allowUI: true) }
            let report = KeyAccessCheck.run(reader: reader, phoneService: services.phone, peerService: services.peers, allowUI: false)
            await self?.applyKeyAccess(report)
        }
    }

    private func applyKeyAccess(_ report: KeyAccessReport) {
        keyAccess = report
        evaluateKeyWarning()
        // While blocked, look again every minute so the warning goes as soon as Always Allow was chosen in the system prompt.
        if report.needsAllow {
            if keyRecheck == nil {
                keyRecheck = Timer.scheduledTimer(withTimeInterval: 60, repeats: true) { [weak self] _ in Task { @MainActor in self?.checkKeyAccess() } }
            }
        } else {
            keyRecheck?.invalidate(); keyRecheck = nil
        }
    }

    /// Runs the warning policy on the last check: menu bar item, notification, snooze end.
    func evaluateKeyWarning(now: Date = Date()) {
        guard let report = keyAccess else { return }
        Task { @MainActor in
            let shown = await keyNotificationShown()
            apply(keyDecision: keyPolicy.update(needsAllow: report.needsAllow, notificationShown: shown, now: now))
        }
    }

    /// "Snooze for a day" (menu bar item or notification).
    func snoozeKeyWarning(now: Date = Date()) {
        apply(keyDecision: keyPolicy.snooze(now: now))
    }

    private func apply(keyDecision d: KeyWarningPolicy.Decision) {
        if d.snoozeChanged {
            keySnoozedUntil = keyPolicy.snoozedUntil
            state.setKeyWarningSnoozedUntil(keyPolicy.snoozedUntil)
        }
        onKeyWarning?(d)
    }

    private func keyReadBlocked() {
        guard Date().timeIntervalSince(lastKeyCheck) > 5 else { return }  // one AUTH attempt can read several times
        checkKeyAccess()
    }

    // MARK: Login item

    func refreshLogin() { login = LoginItem.state(registeredBuild: state.loginAgentBuild) }

    /// After an update: the agent is on but was registered by another build, so register it again (LoginAgentRepair).
    func repairLoginItemAfterUpdate() {
        guard Bundle.main.bundleIdentifier == Self.bundleId else { return }
        let current = BuildIdentity.currentCDHash()
        let wanted = LoginItem.service.status == .enabled || LoginItem.service.status == .requiresApproval
        switch LoginAgentRepair.decide(wanted: wanted, registeredBuild: state.loginAgentBuild, currentBuild: current,
                                       isAgentJob: LoginAgentRepair.isAgentJob()) {
        case .none: break
        case .recordOnly: state.setLoginAgentBuild(current)
        case .reregister:
            do {
                try? LoginItem.service.unregister()
                try LoginItem.service.register()
                state.setLoginAgentBuild(current)
                loginError = nil
                Logger(subsystem: Self.bundleId, category: "login").notice("login agent registered again for this build")
            } catch {
                loginError = "Open at login needs re-registering after the update: turn it off and on. (\(error.localizedDescription))"
                Logger(subsystem: Self.bundleId, category: "login").error("login agent re-registration failed: \(error.localizedDescription, privacy: .public)")
            }
        }
        refreshLogin()
    }

    /// First launch only: start at login from now on (later the user's choice, here or in System Settings, stands).
    func registerLoginItemOnce() {
        guard !state.loginItemSet, Bundle.main.bundleIdentifier == Self.bundleId else { return }
        setLogin(true)
        if login == .on || login == .needsApproval { state.markLoginItemSet() }
    }

    func setLogin(_ on: Bool) {
        do {
            try LoginItem.set(on)
            state.setLoginAgentBuild(on ? BuildIdentity.currentCDHash() : nil)
            loginError = nil
        } catch {
            loginError = "Could not change Open at login: \(error.localizedDescription)"
        }
        refreshLogin()
    }
}

/// The login item: a launch agent inside the bundle (`Contents/Library/LaunchAgents`, written by build.sh) that starts the app with
/// `--background` at login, so it runs without opening its window, and restarts it if it crashes (not after Quit).
enum LoginItem {
    static let plistName = "com.rehansyed.batterysync.mac.agent.plist"
    static var service: SMAppService { SMAppService.agent(plistName: plistName) }

    /// `registeredBuild`: the code hash stored when the agent was registered (state.json).
    static func state(registeredBuild: String?) -> LoginState {
        guard Bundle.main.bundleIdentifier == AppModel.bundleId else { return .unavailable("Only the app bundle can start at login") }
        switch service.status {
        case .enabled:
            return LoginAgentRepair.isStale(wanted: true, registeredBuild: registeredBuild, currentBuild: BuildIdentity.currentCDHash()) ? .needsReregister : .on
        case .requiresApproval: return .needsApproval
        case .notRegistered: return .off
        case .notFound:
            // An agent that was never registered reports notFound too; only a bundle without the plist is a real problem.
            let plist = Bundle.main.bundleURL.appendingPathComponent("Contents/Library/LaunchAgents/\(plistName)")
            return FileManager.default.fileExists(atPath: plist.path) ? .off : .unavailable("The login agent is missing from the app bundle (build with mac/build.sh)")
        @unknown default: return .off
        }
    }

    static func openSettings() { SMAppService.openSystemSettingsLoginItems() }

    static func set(_ on: Bool) throws {
        if on { try service.register() } else { try service.unregister() }
        // The 0.1.6 build registered the app itself; one way to start is enough.
        if SMAppService.mainApp.status == .enabled { try? SMAppService.mainApp.unregister() }
    }
}
