import AppKit
import BatterySyncMacCore
import ServiceManagement
import SwiftUI

@MainActor
final class AppModel: ObservableObject {
    static let bundleId = "com.rehansyed.batterysync.mac"

    @Published var battery: MacBattery?
    @Published var devices: [BtDevice] = []
    @Published var devicesLoaded = false
    @Published var link = LinkStatus(bluetoothReady: false, bluetoothNote: nil, advertising: false, pairedPhones: 0,
                                     phoneConnected: false, lastSyncMs: nil, pairing: .idle)
    @Published var launchAtLogin = false
    @Published var loginError: String?

    let macName = MacInfo.computerName()
    private let state = AppState()
    private let history = HistoryStore()
    private let keys = KeychainKeyStore()
    private let snapshots: SnapshotService
    private var server: MacPeripheralServer?
    private var watcher: BluetoothConnectionWatcher?
    private var timer: Timer?
    private var debounce: Task<Void, Never>?
    private var deviceRefreshRunning = false
    /// HID battery reader and low-battery notifications (HIDBatteryHooks.swift).
    private(set) var deviceExtras: MacDeviceExtras?

    init() {
        snapshots = SnapshotService(identity: MacInfo.identity(state: state), state: state)
        link.pairedPhones = keys.allPhoneIds().count
        link.lastSyncMs = state.lastSyncMs
        refreshLaunchAtLogin()

        // The Bluetooth permission needs the bundle's Info.plist; a bare `swift run` binary would crash in CoreBluetooth.
        if Bundle.main.bundleIdentifier == Self.bundleId {
            let s = MacPeripheralServer(keyStore: keys, snapshots: snapshots, history: history, state: state)
            s.onStatus = { [weak self] status in Task { @MainActor in self?.link = status } }
            server = s
            s.start()
        } else {
            link.bluetoothNote = "Not running as the app bundle: Bluetooth sharing is off (build with mac/build.sh)"
        }

        watcher = BluetoothConnectionWatcher { [weak self] in
            Task { @MainActor in self?.deviceChangeNotified() }
        }
        watcher?.start()
        deviceExtras = MacDeviceExtras { [weak self] in self?.refreshDevices() }

        refreshBattery()
        refreshDevices()
        timer = Timer.scheduledTimer(withTimeInterval: 60, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.refreshBattery(); self?.refreshDevices() }
        }
    }

    // MARK: Readings

    func refreshBattery() {
        let b = MacBatteryReader.read()
        battery = b
        snapshots.update(battery: b)
        if let b { history.append(HistoryRecord(sampleAtMs: Int64(Date().timeIntervalSince1970 * 1000), from: b)) }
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
        deviceExtras?.devicesUpdated(merged)
        server?.snapshotChanged()
    }

    private func deviceChangeNotified() {
        debounce?.cancel()
        debounce = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 3_000_000_000)  // let the profiler see the new state
            if !Task.isCancelled { self?.refreshDevices() }
        }
    }

    // MARK: Actions

    func confirmPairing() { server?.confirmPairing() }
    func cancelPairing() { server?.cancelPairing() }
    func forgetPhone() { server?.forgetPhones(); if server == nil { keys.removeAll(); link.pairedPhones = 0 } }

    func refreshLaunchAtLogin() { launchAtLogin = SMAppService.mainApp.status == .enabled }

    func setLaunchAtLogin(_ on: Bool) {
        do {
            if on { try SMAppService.mainApp.register() } else { try SMAppService.mainApp.unregister() }
            loginError = nil
        } catch {
            loginError = "Could not change launch at login: \(error.localizedDescription)"
        }
        refreshLaunchAtLogin()
    }
}
