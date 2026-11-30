import CoreBluetooth
import Foundation
import os

/// The central role of the Bluetooth fallback (section 5). It scans only while called, i.e. only after both network transports
/// failed for a peer, and tries every Mac that advertises the service: the peer is the one that completes the handshake.
public final class PeerBleCentral: NSObject, CBCentralManagerDelegate, @unchecked Sendable {
    private let log = Logger(subsystem: "com.rehansyed.batterysync.mac", category: "peer-ble")
    private let queue = DispatchQueue(label: "com.rehansyed.batterysync.mac.peerble")
    private var manager: CBCentralManager?
    private var stateWaiters: [CheckedContinuation<Bool, Never>] = []
    private var discovered: [CBPeripheral] = []
    private var connectWaiter: CheckedContinuation<Bool, Never>?
    private var scanning = false
    private var busy = false
    private var currentLink: CoreBluetoothPeerLink?

    public override init() { super.init() }

    // MARK: Entry

    /// One attempt within `timeout` seconds (10 by default: scan and connect, then the exchange).
    public func exchange(peerId: String, ownMacId: String, keys: PeerKeyStore, frame: @escaping () -> Data?,
                         onData: @escaping (Data, String) -> Bool, timeout: TimeInterval = PeerTransport.bluetooth.timeout) async -> PeerExchangeResult {
        let started = queue.sync { () -> Bool in if busy { return false }; busy = true; return true }
        guard started else { return .unreachable }
        defer { queue.sync { busy = false } }
        let deadline = Date().addingTimeInterval(timeout)
        guard await ensureReady(until: deadline) else { return .unreachable }
        queue.sync { discovered = []; scanning = true; manager?.scanForPeripherals(withServices: [CBUUID(string: MacProtocol.serviceUUIDString)], options: nil) }
        defer { queue.sync { scanning = false; manager?.stopScan() } }
        var tried = Set<UUID>()
        while Date() < deadline {
            let next = queue.sync { discovered.first { !tried.contains($0.identifier) } }
            guard let p = next else { try? await Task.sleep(nanoseconds: 150_000_000); continue }
            tried.insert(p.identifier)
            let left = deadline.timeIntervalSinceNow
            guard left > 0.5, await connect(p, timeout: left) else { disconnect(p); continue }
            let link = await CoreBluetoothPeerLink.open(peripheral: p, queue: queue, timeout: max(1, deadline.timeIntervalSinceNow))
            guard let link else { disconnect(p); continue }
            queue.sync { currentLink = link }
            let r = await withTaskGroup(of: PeerExchangeResult.self) { group in
                group.addTask { await PeerBleClient.exchange(link: link, ownMacId: ownMacId, peerId: peerId, keys: keys, frame: frame, onData: onData) }
                group.addTask { try? await Task.sleep(nanoseconds: UInt64(max(0.1, deadline.timeIntervalSinceNow) * 1_000_000_000)); return .unreachable }
                let first = await group.next() ?? .unreachable
                group.cancelAll()
                return first
            }
            queue.sync { currentLink = nil }
            link.failPending()
            disconnect(p)
            if r == .success || r == .authFailed { return r }
        }
        return .unreachable
    }

    // MARK: Plumbing

    private func ensureReady(until deadline: Date) async -> Bool {
        let ready: Bool? = queue.sync {
            if manager == nil { manager = CBCentralManager(delegate: self, queue: queue, options: [CBCentralManagerOptionShowPowerAlertKey: false]) }
            return manager?.state == .poweredOn ? true : nil
        }
        if ready == true { return true }
        return await withTaskGroup(of: Bool.self) { group in
            group.addTask { await withCheckedContinuation { c in self.queue.async { if self.manager?.state == .poweredOn { c.resume(returning: true) } else { self.stateWaiters.append(c) } } } }
            group.addTask { try? await Task.sleep(nanoseconds: UInt64(max(0, deadline.timeIntervalSinceNow) * 1_000_000_000)); return false }
            let first = await group.next() ?? false
            group.cancelAll()
            if !first { queue.sync { let w = stateWaiters; stateWaiters = []; w.forEach { $0.resume(returning: false) } } }
            return first
        }
    }

    private func connect(_ p: CBPeripheral, timeout: TimeInterval) async -> Bool {
        await withCheckedContinuation { (c: CheckedContinuation<Bool, Never>) in
            queue.async {
                self.connectWaiter = c
                self.manager?.connect(p, options: nil)
                self.queue.asyncAfter(deadline: .now() + timeout) {
                    if let w = self.connectWaiter { self.connectWaiter = nil; self.manager?.cancelPeripheralConnection(p); w.resume(returning: false) }
                }
            }
        }
    }

    private func disconnect(_ p: CBPeripheral) { queue.async { self.manager?.cancelPeripheralConnection(p) } }

    // MARK: CBCentralManagerDelegate

    public func centralManagerDidUpdateState(_ central: CBCentralManager) {
        guard central.state == .poweredOn || central.state == .unauthorized || central.state == .unsupported || central.state == .poweredOff else { return }
        let w = stateWaiters; stateWaiters = []
        w.forEach { $0.resume(returning: central.state == .poweredOn) }
    }

    public func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral, advertisementData: [String: Any], rssi RSSI: NSNumber) {
        if scanning, !discovered.contains(where: { $0.identifier == peripheral.identifier }) { discovered.append(peripheral) }
    }

    public func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        if let w = connectWaiter { connectWaiter = nil; w.resume(returning: true) }
    }

    public func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        currentLink?.failPending()
    }

    public func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        if let w = connectWaiter { connectWaiter = nil; w.resume(returning: false) }
    }
}

/// A connected peripheral's PEER characteristics as a `PeerBleLink`: one write or read at a time, each awaited.
final class CoreBluetoothPeerLink: NSObject, PeerBleLink, CBPeripheralDelegate, @unchecked Sendable {
    struct LinkError: Error {}
    private let peripheral: CBPeripheral
    private let queue: DispatchQueue
    private var hello: CBCharacteristic?
    private var data: CBCharacteristic?
    private var setUp: CheckedContinuation<Bool, Never>?
    private var pendingWrite: CheckedContinuation<Void, Error>?
    private var pendingRead: CheckedContinuation<Data, Error>?

    private init(_ p: CBPeripheral, queue: DispatchQueue) { peripheral = p; self.queue = queue; super.init(); p.delegate = self }

    static func open(peripheral: CBPeripheral, queue: DispatchQueue, timeout: TimeInterval) async -> CoreBluetoothPeerLink? {
        let link = CoreBluetoothPeerLink(peripheral, queue: queue)
        let ok: Bool = await withCheckedContinuation { c in
            queue.async {
                link.setUp = c
                peripheral.discoverServices([CBUUID(string: MacProtocol.serviceUUIDString)])
                queue.asyncAfter(deadline: .now() + timeout) { if let w = link.setUp { link.setUp = nil; w.resume(returning: false) } }
            }
        }
        return ok ? link : nil
    }

    /// A dropped connection or a timeout ends whatever write or read is waiting.
    func failPending() {
        queue.async {
            if let k = self.pendingWrite { self.pendingWrite = nil; k.resume(throwing: LinkError()) }
            if let k = self.pendingRead { self.pendingRead = nil; k.resume(throwing: LinkError()) }
        }
    }

    func writeHello(_ value: Data) async throws { try await write(value, to: hello) }
    func writeData(_ value: Data) async throws { try await write(value, to: data) }
    func readHello() async throws -> Data { try await read(hello) }
    func readData() async throws -> Data { try await read(data) }

    private func write(_ value: Data, to c: CBCharacteristic?) async throws {
        guard let c else { throw LinkError() }
        try await withCheckedThrowingContinuation { (k: CheckedContinuation<Void, Error>) in
            queue.async { self.pendingWrite = k; self.peripheral.writeValue(value, for: c, type: .withResponse) }
        }
    }

    private func read(_ c: CBCharacteristic?) async throws -> Data {
        guard let c else { throw LinkError() }
        return try await withCheckedThrowingContinuation { (k: CheckedContinuation<Data, Error>) in
            queue.async { self.pendingRead = k; self.peripheral.readValue(for: c) }
        }
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        guard error == nil, let s = peripheral.services?.first else { finishSetUp(false); return }
        peripheral.discoverCharacteristics([CBUUID(string: MacProtocol.peerHelloUUIDString), CBUUID(string: MacProtocol.peerDataUUIDString)], for: s)
    }

    func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        for c in service.characteristics ?? [] {
            if c.uuid == CBUUID(string: MacProtocol.peerHelloUUIDString) { hello = c }
            if c.uuid == CBUUID(string: MacProtocol.peerDataUUIDString) { data = c }
        }
        finishSetUp(error == nil && hello != nil && data != nil)  // an older Mac build has no PEER characteristics
    }

    private func finishSetUp(_ ok: Bool) { if let w = setUp { setUp = nil; w.resume(returning: ok) } }

    func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        guard let k = pendingWrite else { return }
        pendingWrite = nil
        if let error { k.resume(throwing: error) } else { k.resume() }
    }

    func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        guard let k = pendingRead else { return }
        pendingRead = nil
        if let error { k.resume(throwing: error) } else { k.resume(returning: characteristic.value ?? Data()) }
    }
}
