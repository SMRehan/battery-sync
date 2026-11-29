import Foundation
import IOBluetooth

/// Calls `onChange` when any Bluetooth device connects or disconnects (IOBluetooth notifications).
public final class BluetoothConnectionWatcher: NSObject {
    private var connectNote: IOBluetoothUserNotification?
    private var disconnectNotes: [String: IOBluetoothUserNotification] = [:]
    private let onChange: () -> Void

    public init(onChange: @escaping () -> Void) {
        self.onChange = onChange
        super.init()
    }

    public func start() {
        connectNote = IOBluetoothDevice.register(forConnectNotifications: self, selector: #selector(deviceConnected(_:device:)))
        for case let d as IOBluetoothDevice in IOBluetoothDevice.pairedDevices() ?? [] where d.isConnected() { watchDisconnect(d) }
    }

    public func stop() {
        connectNote?.unregister(); connectNote = nil
        disconnectNotes.values.forEach { $0.unregister() }
        disconnectNotes = [:]
    }

    private func watchDisconnect(_ d: IOBluetoothDevice) {
        guard let key = d.addressString, disconnectNotes[key] == nil else { return }
        disconnectNotes[key] = d.register(forDisconnectNotification: self, selector: #selector(deviceDisconnected(_:device:)))
    }

    @objc private func deviceConnected(_ note: IOBluetoothUserNotification, device: IOBluetoothDevice) {
        watchDisconnect(device)
        onChange()
    }

    @objc private func deviceDisconnected(_ note: IOBluetoothUserNotification, device: IOBluetoothDevice) {
        if let key = device.addressString { disconnectNotes[key]?.unregister(); disconnectNotes[key] = nil }
        onChange()
    }
}
