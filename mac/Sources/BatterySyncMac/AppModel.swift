import AppKit
import os
import BatterySyncMacCore
import BatterySyncWidgetData
import ServiceManagement
import SwiftUI

/// Whether the app starts at login (a plain launch agent, see LoginItem).
enum LoginState: Equatable {
    case on, off, unavailable(String)
    /// The switch is on but the app would not start at login (launchd cannot start the job, or it starts another copy).
    case broken(String)
}

@MainActor
final class AppModel: ObservableObject {
    nonisolated static let bundleId = "com.rehansyed.batterysync.mac"

    @Published var battery: MacBattery?
    @Published var devices: [BtDevice] = []
    @Published var devicesLoaded = false
    @Published var link = LinkStatus(bluetoothReady: false, bluetoothNote: nil, advertising: false, pairedPhones: 0,
                                     phoneConnected: false, lastSyncMs: nil, pairing: .idle)
    /// "Mac was asleep — phone couldn't reach it" when the gap since the last sync overlaps sleep (memory only: a restart forgets it).
    @Published var sleepNote: String?
    var sleepLog = SleepLog()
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

    /// This Mac's name (a sample name in `--render-preview`).
    var macName = MacInfo.computerName()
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
            Task { @MainActor in
                self?.sleepLog.didWake(atMs: Self.nowMs()); self?.sleepNote = self?.currentSleepNote()
                self?.server?.didWake(); self?.peers.didWake()
            }
        }
        NSWorkspace.shared.notificationCenter.addObserver(forName: NSWorkspace.willSleepNotification, object: nil, queue: .main) { [weak self] _ in
            Task { @MainActor in self?.sleepLog.willSleep(atMs: Self.nowMs()) }
        }
        deviceExtras = MacDeviceExtras { [weak self] in self?.refreshDevices() }
        // A key read that failed because this build is not allowed yet (the phone's AUTH, a peer's handshake): check and warn.
        KeyReadReporter.setHandler { [weak self] _ in Task { @MainActor in self?.keyReadBlocked() } }
        checkKeyAccess()

        refreshBattery()
        refreshDevices()
        timer = Timer.scheduledTimer(withTimeInterval: 60, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.refreshBattery(); self?.refreshDevices(); self?.sleepNote = self?.currentSleepNote() }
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
        sleepNote = currentSleepNote()
    }

    private func currentSleepNote() -> String? {
        sleepLog.note(lastSyncMs: link.lastSyncMs, phoneConnected: link.phoneConnected, paired: link.pairedPhones > 0, nowMs: Self.nowMs())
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
            let book = DeviceAddressBook.shared
            let merged = DeviceReaders.readAll(DeviceReaders.readers(learningInto: book), book: book)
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
                        otherMacs: otherMacs + peerSections.flatMap { ($0.battery.map { [$0] } ?? []) + $0.devices.map(\.shown) },
                        directMacs: Set(peerSections.map(\.name)), phone: phone,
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
            items.append(.init(key: "phone", name: p.name ?? "Your phone", level: level, charging: p.state == "CHARGING" || p.state == "FULL" || p.state == "NOT_CHARGING",
                               readingAtMs: PhoneMerge.clamp(p.readingAtMs, phoneReceivedAtMs), kind: "PHONE"))
        }
        for d in shown + phoneOnly + otherMacs {
            guard let level = d.device.level else { continue }
            // Mac-read keyboards, mice and trackpads have their own default-on alerts (HIDBatteryHooks.swift): never twice.
            if d.phoneSource == nil, d.fromPhone.isEmpty, LowBatteryAlerts.alertsByDefault(d.device) { continue }
            let charging = d.state == "CHARGING" || d.state == "FULL" || d.state == "NOT_CHARGING" || d.device.charging == true || d.device.leftCharging == true || d.device.rightCharging == true
            items.append(.init(key: d.device.addr ?? "\(d.device.name)|\(d.device.kind.rawValue)", name: d.device.name, level: level, charging: charging, readingAtMs: d.readingAtMs,
                               kind: d.device.kind.rawValue, icon: d.icon))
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

    func refreshLogin() { login = LoginItem.state() }

    /// At launch, once: the SMAppService agent of 0.1.7 to 0.1.10 goes (launchd refuses new builds through it) and, when it was on,
    /// or on the very first launch, the plain launch agent takes its place.
    func migrateLoginItem() {
        guard LoginItem.bundled else { return }
        let m = LoginAgent.migration(oldRegistered: LoginItem.oldRegistered, plistExists: FileManager.default.fileExists(atPath: LoginAgent.plistURL().path),
                                     firstLaunch: !state.loginItemSet)
        let log = Logger(subsystem: Self.bundleId, category: "login")
        if m.unregisterOld {
            do { try LoginItem.oldService.unregister(); log.notice("old SMAppService login agent unregistered") }
            catch { log.error("old login agent unregister failed: \(error.localizedDescription, privacy: .public)") }
        }
        if SMAppService.mainApp.status == .enabled { try? SMAppService.mainApp.unregister() }  // 0.1.6
        if m.install { setLogin(true); log.notice("plain login agent installed") }
        state.markLoginItemSet()
        refreshLogin()
    }

    func setLogin(_ on: Bool) {
        do {
            if on { try LoginItem.enable() } else { try LoginItem.disable() }
            loginError = nil
        } catch {
            loginError = "Could not change Open at login: \(error.localizedDescription)"
        }
        refreshLogin()
    }
}

/// The login item: ~/Library/LaunchAgents/com.rehansyed.batterysync.mac.login.plist (LoginAgent), loaded into the user's GUI
/// domain with launchctl. Its state is read from launchd itself, so "on" means launchd can start this very app.
enum LoginItem {
    struct Failure: LocalizedError { let errorDescription: String? }

    static var bundled: Bool { Bundle.main.bundleIdentifier == AppModel.bundleId }
    static var executable: String? { Bundle.main.executableURL?.resolvingSymlinksInPath().path }
    static var domain: String { "gui/\(getuid())" }
    static var oldService: SMAppService { SMAppService.agent(plistName: LoginAgent.oldAgentPlistName) }
    static var oldRegistered: Bool { oldService.status == .enabled || oldService.status == .requiresApproval }

    @discardableResult
    static func launchctl(_ args: [String]) -> (status: Int32, output: String) {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/bin/launchctl")
        p.arguments = args
        let pipe = Pipe()
        p.standardOutput = pipe; p.standardError = pipe
        do { try p.run() } catch { return (-1, error.localizedDescription) }
        let data = pipe.fileHandleForReading.readDataToEndOfFile()
        p.waitUntilExit()
        return (p.terminationStatus, String(decoding: data, as: UTF8.self))
    }

    static func jobState() -> LoginAgent.JobState {
        LoginAgent.parse(launchctlPrint: launchctl(["print", "\(domain)/\(LoginAgent.label)"]).output)
    }

    static func state() -> LoginState {
        guard bundled, let exe = executable else { return .unavailable("Only the app bundle can start at login") }
        let data = try? Data(contentsOf: LoginAgent.plistURL())
        switch LoginAgent.status(plistExecutable: LoginAgent.executable(inPlist: data), currentExecutable: exe, job: jobState()) {
        case .on: return .on
        case .off: return .off
        case .broken(let why): return .broken(why)
        }
    }

    /// Writes the plist for this copy of the app and loads it (again). Loading runs it once (RunAtLoad); with the app already
    /// running that copy finds the instance lock taken and exits cleanly.
    static func enable() throws {
        guard bundled, let exe = executable else { throw Failure(errorDescription: "only the app bundle can start at login") }
        let url = LoginAgent.plistURL()
        try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
        try LoginAgent.plistData(executable: exe, bundleId: AppModel.bundleId).write(to: url, options: .atomic)
        // Never boot out the job this process runs in: launchd would stop the app.
        if !LoginAgent.isOwnJob(), jobState() != .notLoaded { launchctl(["bootout", "\(domain)/\(LoginAgent.label)"]) }
        if jobState() == .notLoaded {
            let r = launchctl(["bootstrap", domain, url.path])
            if r.status != 0, jobState() == .notLoaded { throw Failure(errorDescription: "launchctl bootstrap failed: \(r.output.trimmingCharacters(in: .whitespacesAndNewlines))") }
        }
    }

    /// Unloads the job (unless this process is it) and removes the plist, so nothing starts the app at login.
    static func disable() throws {
        if !LoginAgent.isOwnJob() { launchctl(["bootout", "\(domain)/\(LoginAgent.label)"]) }
        let url = LoginAgent.plistURL()
        if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) }
    }
}
