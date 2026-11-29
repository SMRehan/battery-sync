import AppKit
import BatterySyncMacCore
import ServiceManagement
import SwiftUI

/// Whether the app starts at login (SMAppService agent, see LoginItem).
enum LoginState: Equatable {
    case on, off, needsApproval, unavailable(String)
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
    @Published var historyCount = 0
    @Published var historyOldestMs: Int64?
    @Published var historyAckMs: Int64?
    @Published var historyWaiting = 0

    /// Called when a pairing request starts (the code), moves on, or ends (`paired` is true when a phone was added).
    var onPairing: ((PairingState, _ paired: Bool) -> Void)?

    let macName = MacInfo.computerName()
    private let state: AppState
    private let history: HistoryLog
    private let keys = KeychainKeyStore()
    private let snapshots: SnapshotService
    private var server: MacPeripheralServer?
    private var watcher: BluetoothConnectionWatcher?
    private var timer: Timer?
    private var pruneTimer: Timer?
    private var debounce: Task<Void, Never>?
    private var deviceRefreshRunning = false

    /// `live: false` builds a model with no Bluetooth, timers or recording (the `--render-preview` boards).
    init(live: Bool = true) {
        state = AppState()
        history = HistoryLog(directory: live ? AppState.defaultDirectory() : nil)
        snapshots = SnapshotService(identity: MacInfo.identity(state: state), state: state)
        link.pairedPhones = keys.allPhoneIds().count
        link.lastSyncMs = state.lastSyncMs
        refreshLogin()
        refreshHistoryStats()
        guard live else { return }

        // The Bluetooth permission needs the bundle's Info.plist; a bare `swift run` binary would crash in CoreBluetooth.
        if Bundle.main.bundleIdentifier == Self.bundleId {
            let s = MacPeripheralServer(keyStore: keys, snapshots: snapshots, history: history, state: state)
            s.onStatus = { [weak self] status in Task { @MainActor in self?.apply(status: status) } }
            s.onHistoryAck = { [weak self] _ in Task { @MainActor in self?.refreshHistoryStats() } }
            server = s
            s.start()
        } else {
            link.bluetoothNote = "Not running as the app bundle: Bluetooth sharing is off (build with mac/build.sh)"
        }

        watcher = BluetoothConnectionWatcher { [weak self] in
            Task { @MainActor in self?.deviceChangeNotified() }
        }
        watcher?.start()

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
    }

    func refreshDevices() {
        guard !deviceRefreshRunning else { return }
        deviceRefreshRunning = true
        Task.detached(priority: .utility) { [weak self] in
            let merged = DeviceMerger.merge(profiler: BluetoothProfilerReader.read(), hid: HidBatteryReader.read())
            await self?.apply(devices: merged)
        }
    }

    private func apply(devices merged: [BtDevice]) {
        devices = merged
        devicesLoaded = true
        snapshots.update(devices: merged)
        deviceRefreshRunning = false
        if history.recordDevices(merged, atMs: Self.nowMs()) > 0 { refreshHistoryStats() }
        server?.snapshotChanged()
    }

    private func deviceChangeNotified() {
        debounce?.cancel()
        debounce = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 3_000_000_000)  // let the profiler see the new state
            if !Task.isCancelled { self?.refreshDevices() }
        }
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
        link.lastSyncMs = nil
        refreshHistoryStats()
    }

    // MARK: Login item

    func refreshLogin() { login = LoginItem.state }

    /// First launch only: start at login from now on (later the user's choice, here or in System Settings, stands).
    func registerLoginItemOnce() {
        guard !state.loginItemSet, Bundle.main.bundleIdentifier == Self.bundleId else { return }
        setLogin(true)
        if login == .on || login == .needsApproval { state.markLoginItemSet() }
    }

    func setLogin(_ on: Bool) {
        do {
            try LoginItem.set(on)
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

    static var state: LoginState {
        guard Bundle.main.bundleIdentifier == AppModel.bundleId else { return .unavailable("Only the app bundle can start at login") }
        switch service.status {
        case .enabled: return .on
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
