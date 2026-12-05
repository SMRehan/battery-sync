import CoreBluetooth
import Foundation
import os

/// What the popover shows about the phone link.
public struct LinkStatus: Equatable, Sendable {
    public var bluetoothReady: Bool
    public var bluetoothNote: String?
    public var advertising: Bool
    public var pairedPhones: Int
    /// An authenticated phone is connected right now.
    public var phoneConnected: Bool
    public var lastSyncMs: Int64?
    public var pairing: PairingState

    public init(bluetoothReady: Bool, bluetoothNote: String?, advertising: Bool, pairedPhones: Int,
                phoneConnected: Bool, lastSyncMs: Int64?, pairing: PairingState) {
        self.bluetoothReady = bluetoothReady; self.bluetoothNote = bluetoothNote; self.advertising = advertising
        self.pairedPhones = pairedPhones; self.phoneConnected = phoneConnected; self.lastSyncMs = lastSyncMs; self.pairing = pairing
    }
}

/// The BLE peripheral of section 2: PAIR, CHALLENGE, AUTH, SNAPSHOT, HISTORY.
public final class MacPeripheralServer: NSObject, CBPeripheralManagerDelegate, @unchecked Sendable {
    private struct CentralState {
        var central: CBCentral
        var challenge: Data?
        var phoneId: Data?
        var key: Data?
        var authedAt: Date?
        var snapshotSubscribed = false
        var pendingFrame: Data?
        var readFrame: Data?
        var historyRequest: (after: Int64, max: Int)?
        var readHistory: Data?
        var lastSeen = Date()
    }

    static let authValidity: TimeInterval = 10 * 60
    private let log = Logger(subsystem: "com.rehansyed.batterysync.mac", category: "ble")
    private let queue = DispatchQueue(label: "com.rehansyed.batterysync.mac.ble")
    private let keyStore: PhoneKeyStore
    private let machine: PairingMachine
    private let snapshots: SnapshotService
    private let history: HistoryLog
    private let state: AppState
    private let phones: PhoneStore?

    private var manager: CBPeripheralManager?
    private var pairChar: CBMutableCharacteristic!
    private var challengeChar: CBMutableCharacteristic!
    private var authChar: CBMutableCharacteristic!
    private var snapshotChar: CBMutableCharacteristic!
    private var historyChar: CBMutableCharacteristic!
    private var phoneChar: CBMutableCharacteristic!
    private var peerHelloChar: CBMutableCharacteristic?
    private var peerDataChar: CBMutableCharacteristic?
    private var peerReads: [UUID: [CBUUID: Data]] = [:]
    private var centrals: [UUID: CentralState] = [:]
    private var pairCentral: UUID?
    private var pairSubscribed: Set<UUID> = []
    private var pendingUpdates: [(Data, CBMutableCharacteristic, UUID)] = []
    private var serviceAdded = false
    /// The state the current manager reported before the present one (nil until it reports); an Off to On change rebuilds it.
    private var lastManagerState: CBManagerState?
    /// The current manager had a service added: only then does a return to On mean the service is gone and must be rebuilt.
    private var managerHadService = false
    private var advertisingSince: Date?
    private var lastAuthAt: Date?
    private var lastRebuildAt: Date?
    private var rebuildPending = false
    private var timer: DispatchSourceTimer?

    /// Called on an arbitrary queue whenever the status changes.
    public var onStatus: (@Sendable (LinkStatus) -> Void)?

    /// Called on an arbitrary queue with each phone snapshot accepted (section 4c).
    public var onPhoneSnapshot: (@Sendable (PhoneSnapshotDocument) -> Void)?

    /// The PEER characteristics of the Mac-to-Mac Bluetooth fallback (docs/design/mac-to-mac-link.md section 5); nil leaves them out.
    /// Set before `start()`. They use the peer key store only, never the phone keys.
    public var peerBle: PeerBleResponder?

    /// Called on an arbitrary queue when a phone acknowledged history up to the given time.
    public var onHistoryAck: (@Sendable (Int64) -> Void)?

    public init(keyStore: PhoneKeyStore, snapshots: SnapshotService, history: HistoryLog, state: AppState, phones: PhoneStore? = nil) {
        self.keyStore = keyStore; self.snapshots = snapshots; self.history = history; self.state = state; self.phones = phones
        machine = PairingMachine(keyStore: keyStore)
        super.init()
    }

    // MARK: Lifecycle

    public func start() {
        queue.async { [self] in
            guard manager == nil else { return }
            manager = CBPeripheralManager(delegate: self, queue: queue)
            let t = DispatchSource.makeTimerSource(queue: queue)
            t.schedule(deadline: .now() + 5, repeating: 5)
            t.setEventHandler { [weak self] in self?.housekeeping() }
            t.resume()
            timer = t
        }
    }

    /// The Mac woke from sleep: start over with a fresh manager (after a pause for Bluetooth to come back).
    public func didWake() { scheduleRebuild("wake", after: 3) }

    private func scheduleRebuild(_ reason: String, after delay: TimeInterval = 1) {
        queue.async { [self] in
            guard manager != nil, !rebuildPending else { return }
            rebuildPending = true
            queue.asyncAfter(deadline: .now() + delay) { [self] in
                rebuildPending = false
                rebuild(reason)
            }
        }
    }

    /// Tears the peripheral manager down and makes a new one, which adds the service and advertises when it reports On.
    private func rebuild(_ reason: String) {
        guard let old = manager else { return }
        log.notice("rebuilding the Bluetooth peripheral manager: \(reason, privacy: .public)")
        old.delegate = nil
        old.stopAdvertising()
        old.removeAllServices()
        centrals.removeAll(); pairCentral = nil; pairSubscribed.removeAll(); pendingUpdates.removeAll(); peerReads.removeAll()
        serviceAdded = false; managerHadService = false; lastManagerState = nil; advertisingSince = nil
        lastRebuildAt = Date()
        manager = CBPeripheralManager(delegate: self, queue: queue)
        publishStatus()
    }

    public func stop() {
        queue.async {
            self.manager?.delegate = nil
            self.manager?.stopAdvertising()
            self.manager?.removeAllServices()
            self.manager = nil
            self.timer?.cancel(); self.timer = nil
            self.serviceAdded = false
            self.publishStatus()
        }
    }

    // MARK: Calls from the popover

    public func confirmPairing() { queue.async { self.handle(self.machine.userConfirm()) ; self.publishStatus() } }
    public func cancelPairing() { queue.async { self.handle(self.machine.userCancel()); self.publishStatus() } }

    /// "Forget phone": delete every pairing key and drop all authenticated connections.
    public func forgetPhones() {
        queue.async {
            self.keyStore.removeAll()
            self.state.resetPhone()
            self.phones?.forget()
            for id in self.centrals.keys { self.centrals[id]?.key = nil; self.centrals[id]?.authedAt = nil; self.centrals[id]?.phoneId = nil }
            self.publishStatus()
        }
    }

    /// Tell subscribed, authenticated phones that a new snapshot is ready (`0x02 | seq`).
    public func snapshotChanged() {
        queue.async {
            guard let manager = self.manager else { return }
            for (id, var c) in self.centrals where c.snapshotSubscribed && self.isAuthed(c) {
                guard let key = c.key, let made = try? self.snapshots.makeFrame(key: key) else { continue }
                c.pendingFrame = made.frame
                self.centrals[id] = c
                if !manager.updateValue(MacProtocol.snapshotNotification(seq: made.seq), for: self.snapshotChar, onSubscribedCentrals: [c.central]) {
                    self.pendingUpdates.append((MacProtocol.snapshotNotification(seq: made.seq), self.snapshotChar, id))
                }
            }
            self.publishStatus()
        }
    }

    // MARK: CBPeripheralManagerDelegate

    public func peripheralManagerDidUpdateState(_ peripheral: CBPeripheralManager) {
        guard peripheral === manager else { return }
        let previous = lastManagerState
        lastManagerState = peripheral.state
        if peripheral.state == .poweredOn {
            // Off to On on a manager that had the service (a sleep, Bluetooth switched off and on): its service and advertising are
            // not to be trusted, so a new manager is made instead of adding to this one.
            if previous != nil, previous != .poweredOn, managerHadService {
                log.notice("Bluetooth is On again after \(String(describing: previous), privacy: .public)")
                scheduleRebuild("Bluetooth state Off to On")
            } else if !serviceAdded { addService(to: peripheral) }
        } else {
            serviceAdded = false
            advertisingSince = nil
        }
        publishStatus()
    }

    private func addService(to p: CBPeripheralManager) {
        func ch(_ uuid: String, _ props: CBCharacteristicProperties, _ perms: CBAttributePermissions) -> CBMutableCharacteristic {
            CBMutableCharacteristic(type: CBUUID(string: uuid), properties: props, value: nil, permissions: perms)
        }
        pairChar = ch(MacProtocol.pairUUIDString, [.write, .indicate], [.writeable])
        challengeChar = ch(MacProtocol.challengeUUIDString, [.read], [.readable])
        authChar = ch(MacProtocol.authUUIDString, [.write], [.writeable])
        snapshotChar = ch(MacProtocol.snapshotUUIDString, [.read, .notify], [.readable])
        historyChar = ch(MacProtocol.historyUUIDString, [.write, .read], [.writeable, .readable])
        phoneChar = ch(MacProtocol.phoneSnapshotUUIDString, [.write], [.writeable])
        let service = CBMutableService(type: CBUUID(string: MacProtocol.serviceUUIDString), primary: true)
        service.characteristics = [pairChar, challengeChar, authChar, snapshotChar, historyChar, phoneChar]
        if peerBle != nil {
            let h = ch(MacProtocol.peerHelloUUIDString, [.write, .read], [.writeable, .readable])
            let d = ch(MacProtocol.peerDataUUIDString, [.write, .read], [.writeable, .readable])
            peerHelloChar = h; peerDataChar = d
            service.characteristics?.append(contentsOf: [h, d])
        }
        p.add(service)
        serviceAdded = true
    }

    public func peripheralManager(_ peripheral: CBPeripheralManager, didAdd service: CBService, error: Error?) {
        guard peripheral === manager else { return }
        if error == nil { managerHadService = true }
        if let error { log.error("add service failed: \(error.localizedDescription)"); serviceAdded = false; return }
        peripheral.startAdvertising([CBAdvertisementDataServiceUUIDsKey: [CBUUID(string: MacProtocol.serviceUUIDString)]])
    }

    public func peripheralManagerDidStartAdvertising(_ peripheral: CBPeripheralManager, error: Error?) {
        guard peripheral === manager else { return }
        if let error { log.error("advertising failed: \(error.localizedDescription)") } else { advertisingSince = Date() }
        publishStatus()
    }

    public func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral, didSubscribeTo characteristic: CBCharacteristic) {
        var c = centrals[central.identifier] ?? CentralState(central: central)
        c.central = central; c.lastSeen = Date()
        if characteristic.uuid == snapshotChar.uuid { c.snapshotSubscribed = true }
        centrals[central.identifier] = c
        if characteristic.uuid == pairChar.uuid { pairSubscribed.insert(central.identifier) }
        publishStatus()
    }

    public func peripheralManager(_ peripheral: CBPeripheralManager, central: CBCentral, didUnsubscribeFrom characteristic: CBCharacteristic) {
        if characteristic.uuid == snapshotChar.uuid { centrals[central.identifier]?.snapshotSubscribed = false }
        if characteristic.uuid == pairChar.uuid { pairSubscribed.remove(central.identifier) }
        publishStatus()
    }

    public func peripheralManagerIsReady(toUpdateSubscribers peripheral: CBPeripheralManager) {
        while let (data, char, id) = pendingUpdates.first {
            guard let c = centrals[id]?.central else { pendingUpdates.removeFirst(); continue }
            if peripheral.updateValue(data, for: char, onSubscribedCentrals: [c]) { pendingUpdates.removeFirst() } else { break }
        }
    }

    public func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveRead request: CBATTRequest) {
        let id = request.central.identifier
        var c = centrals[id] ?? CentralState(central: request.central)
        c.central = request.central; c.lastSeen = Date()
        defer { centrals[id] = c }
        let uuid = request.characteristic.uuid

        func answer(_ value: Data) {
            guard request.offset <= value.count else { peripheral.respond(to: request, withResult: .invalidOffset); return }
            request.value = value.subdata(in: request.offset..<value.count)
            peripheral.respond(to: request, withResult: .success)
        }

        if uuid == challengeChar.uuid {
            // New challenge per connection; a new challenge also ends any earlier authentication.
            let ch = Auth.newChallenge()
            c.challenge = ch; c.authedAt = nil; c.phoneId = nil; c.key = nil; c.pendingFrame = nil
            answer(ch)
        } else if uuid == snapshotChar.uuid {
            guard isAuthed(c), let key = c.key else { peripheral.respond(to: request, withResult: .insufficientAuthorization); return }
            if request.offset == 0 {
                if let pending = c.pendingFrame { c.readFrame = pending; c.pendingFrame = nil }
                else if let made = try? snapshots.makeFrame(key: key) { c.readFrame = made.frame }
                else { peripheral.respond(to: request, withResult: .unlikelyError); return }
                state.recordSync(atMs: Int64(Date().timeIntervalSince1970 * 1000))
            }
            guard let frame = c.readFrame else { peripheral.respond(to: request, withResult: .invalidOffset); return }
            answer(frame)
            publishStatus()
        } else if uuid == historyChar.uuid {
            guard isAuthed(c), let key = c.key else { peripheral.respond(to: request, withResult: .insufficientAuthorization); return }
            if request.offset == 0 {
                let req = c.historyRequest ?? (after: 0, max: MacProtocol.maxHistoryRecords)
                guard let page = try? history.page(after: req.after, max: req.max, key: key) else { peripheral.respond(to: request, withResult: .unlikelyError); return }
                c.readHistory = page
            }
            guard let chunk = c.readHistory else { peripheral.respond(to: request, withResult: .invalidOffset); return }
            answer(chunk)
        } else if let peer = peerBle, uuid == peerHelloChar?.uuid || uuid == peerDataChar?.uuid {
            // Section 5: the value is taken once at offset 0 and sliced for the later offsets of a long read.
            if request.offset == 0 {
                peerReads[id, default: [:]][uuid] = uuid == peerHelloChar?.uuid ? peer.readHello(central: id) : peer.readData(central: id)
            }
            answer(peerReads[id]?[uuid] ?? Data())
        } else {
            peripheral.respond(to: request, withResult: .attributeNotFound)
        }
    }

    public func peripheralManager(_ peripheral: CBPeripheralManager, didReceiveWrite requests: [CBATTRequest]) {
        guard let first = requests.first else { return }
        var result: CBATTError.Code = .success
        // A phone snapshot can exceed the MTU: its parts (a long write) arrive together and are put back together first.
        let phoneParts = requests.filter { $0.characteristic.uuid == phoneChar.uuid }
        let peerUUIDs = [peerHelloChar?.uuid, peerDataChar?.uuid].compactMap { $0 }
        for request in requests where request.characteristic.uuid == peerHelloChar?.uuid || request.characteristic.uuid == peerDataChar?.uuid {
            // Section 5: peer-role keys only; a long write arrives as several requests, put back together first.
            guard let peer = peerBle else { result = .attributeNotFound; break }
            let id = request.central.identifier
            let parts = requests.filter { $0.characteristic.uuid == request.characteristic.uuid }
            guard let value = MacProtocol.assembleLongWrite(parts.map { ($0.offset, ($0.value ?? Data())) }, max: PeerBleLimits.maxValue) else { result = .invalidAttributeValueLength; break }
            let ok = request.characteristic.uuid == peerHelloChar?.uuid ? peer.writeHello(central: id, value: value) : peer.writeData(central: id, value: value)
            if !ok { result = .insufficientAuthorization }
            break
        }
        for request in requests where request.characteristic.uuid != phoneChar.uuid && !peerUUIDs.contains(request.characteristic.uuid) {
            let id = request.central.identifier
            var c = centrals[id] ?? CentralState(central: request.central)
            c.central = request.central; c.lastSeen = Date()
            let value = request.value ?? Data()
            let uuid = request.characteristic.uuid
            if uuid == pairChar.uuid {
                pairCentral = id
                centrals[id] = c
                let out = machine.handlePairWrite(value)
                if case .dropped(let why) = out { log.notice("pairing dropped: \(why)"); result = .unlikelyError }
                handle(out)
                publishStatus()
                continue
            } else if uuid == authChar.uuid {
                if let ch = c.challenge, let phoneId = Auth.verify(value, challenge: ch, keyStore: keyStore) {
                    c.phoneId = phoneId; c.key = keyStore.key(for: phoneId); c.authedAt = Date(); lastAuthAt = c.authedAt
                } else {
                    c.phoneId = nil; c.key = nil; c.authedAt = nil; result = .insufficientAuthorization
                }
                c.challenge = nil  // one attempt per challenge
            } else if uuid == historyChar.uuid {
                guard isAuthed(c) else { result = .insufficientAuthorization; centrals[id] = c; continue }
                switch MacProtocol.parseHistoryWrite(value) {
                case .request(let after, let max)?: c.historyRequest = (after, max); c.readHistory = nil
                case .ack(let through)?: state.recordHistoryAck(through); onHistoryAck?(through)
                case nil: result = .invalidAttributeValueLength
                }
            } else {
                result = .attributeNotFound
            }
            centrals[id] = c
        }
        if !phoneParts.isEmpty, result == .success { result = handlePhoneSnapshot(phoneParts) }
        peripheral.respond(to: first, withResult: result)
        publishStatus()
    }

    /// Section 4c: only from a phone that passed AUTH on this connection, signed with its key, with a seq newer than the last one.
    private func handlePhoneSnapshot(_ parts: [CBATTRequest]) -> CBATTError.Code {
        let id = parts[0].central.identifier
        guard var c = centrals[id], isAuthed(c), let key = c.key, let phoneId = c.phoneId else { return .insufficientAuthorization }
        c.lastSeen = Date(); centrals[id] = c
        guard let value = MacProtocol.assembleLongWrite(parts.map { ($0.offset, $0.value ?? Data()) }) else { return .invalidAttributeValueLength }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        if value.first == MacProtocol.phonePartType {
            // A continuation of a multi-part snapshot (section 4c): applied together with part 0 once every part is in.
            guard let part = MacProtocol.parsePhonePart(value, key: key) else { return .unlikelyError }
            if let doc = phones?.accept(part: part, phoneId: phoneId, nowMs: nowMs) { onPhoneSnapshot?(doc) }
            return .success
        }
        guard let frame = MacProtocol.parsePhoneFrame(value, key: key) else { return .unlikelyError }
        if let doc = phones?.accept(frame, phoneId: phoneId, nowMs: nowMs) { onPhoneSnapshot?(doc) }
        return .success
    }

    // MARK: Internals

    private func isAuthed(_ c: CentralState) -> Bool {
        guard c.key != nil, let at = c.authedAt else { return false }
        return Date().timeIntervalSince(at) < Self.authValidity
    }

    private func handle(_ out: PairingOutput) {
        guard case .indicate(let data) = out, let manager, let id = pairCentral, let c = centrals[id]?.central else { return }
        if data.count > c.maximumUpdateValueLength {
            log.error("PAIR indication of \(data.count) bytes exceeds the negotiated limit \(c.maximumUpdateValueLength); the phone must request a larger MTU")
        }
        if !manager.updateValue(data, for: pairChar, onSubscribedCentrals: [c]) { pendingUpdates.append((data, pairChar, id)) }
    }

    private func housekeeping() {
        if case .dropped = machine.tick() { publishStatus() }
        let cutoff = Date().addingTimeInterval(-3600)
        centrals = centrals.filter { $0.value.lastSeen > cutoff }
        if peerReads.count > 32 { peerReads.removeAll() }
        if AdvertisingWatchdog.shouldRebuild(now: Date(), advertising: manager?.isAdvertising ?? false, paired: !keyStore.allPhoneIds().isEmpty,
                                             since: advertisingSince, lastAuth: lastAuthAt, lastRebuild: lastRebuildAt) {
            scheduleRebuild("advertising for over \(Int(AdvertisingWatchdog.limit / 60)) min with a paired phone and no authenticated request")
        }
    }

    private func publishStatus() {
        let connected = centrals.values.contains { isAuthed($0) && ($0.snapshotSubscribed || Date().timeIntervalSince($0.authedAt ?? .distantPast) < 120) }
        let (ready, note) = Self.describe(manager?.state)
        let s = LinkStatus(bluetoothReady: ready, bluetoothNote: note, advertising: manager?.isAdvertising ?? false,
                           pairedPhones: keyStore.allPhoneIds().count, phoneConnected: connected,
                           lastSyncMs: state.lastSyncMs, pairing: machine.state)
        onStatus?(s)
    }

    static func describe(_ s: CBManagerState?) -> (Bool, String?) {
        switch s {
        case .poweredOn: return (true, nil)
        case .poweredOff: return (false, "Bluetooth is off")
        case .unauthorized: return (false, "Bluetooth permission denied (System Settings > Privacy & Security > Bluetooth)")
        case .unsupported: return (false, "This Mac cannot act as a Bluetooth peripheral")
        case .resetting: return (false, "Bluetooth is resetting")
        default: return (false, nil)
        }
    }
}
