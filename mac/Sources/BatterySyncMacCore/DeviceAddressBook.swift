import Foundation

// One device must keep one identity in what the Mac sends. The phone joins a device by Bluetooth address; a reading with none
// (the accessory list a helper app publishes to, an IORegistry entry) becomes a second row there (`macdev:<name>|<KIND>`) next to
// the addressed one. So the Mac remembers which address belongs to which device (name, vendor, product) from every reading that
// has one, and puts it on the readings that do not, before anything is sent.

/// A device as the profiler (or a HID device) names it: what ties a reading without an address to one that has it.
public struct DeviceIdentity: Codable, Equatable, Sendable {
    public var addr: String
    /// Lower case, trimmed.
    public var name: String
    public var vendorId: Int?
    public var productId: Int?
    public var seenMs: Int64

    public init(addr: String, name: String, vendorId: Int? = nil, productId: Int? = nil, seenMs: Int64) {
        self.addr = addr; self.name = Self.key(name); self.vendorId = vendorId; self.productId = productId; self.seenMs = seenMs
    }

    public static func key(_ name: String) -> String { name.trimmingCharacters(in: .whitespaces).lowercased() }
}

/// Addresses by device identity, kept in `device-addresses.json` (Application Support, local to this Mac) so a restart does not
/// lose them. Capped, oldest seen dropped first.
public final class DeviceAddressBook: @unchecked Sendable {
    public static let maxEntries = 200

    /// The app's own book (the data folder in use when it is first needed).
    public static let shared = DeviceAddressBook()

    private let url: URL?
    private let readOnly: Bool
    private let lock = NSLock()
    private var entries: [String: DeviceIdentity] = [:]  // by address

    /// `readOnly`: loads what is stored and learns in memory, but never creates the folder or writes the file (`--dump-snapshot`).
    public init(directory: URL? = AppState.defaultDirectory(), readOnly: Bool = false) {
        self.readOnly = readOnly
        guard let directory else { url = nil; return }
        if !readOnly { try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true) }
        url = directory.appendingPathComponent("device-addresses.json")
        if let url, let data = try? Data(contentsOf: url), let list = try? JSONDecoder().decode([DeviceIdentity].self, from: data) {
            for e in list { entries[e.addr] = e }
        }
    }

    public var all: [DeviceIdentity] { lock.withLock { entries.values.sorted { $0.addr < $1.addr } } }

    /// Remembers identities with a usable address; a device already known keeps what it had where the new one knows less.
    public func learn(_ identities: [DeviceIdentity]) {
        lock.withLock {
            var changed = false
            for i in identities {
                guard let addr = normalizeAddress(i.addr), !i.name.isEmpty else { continue }
                var e = i; e.addr = addr
                if let old = entries[addr] {
                    e.vendorId = e.vendorId ?? old.vendorId; e.productId = e.productId ?? old.productId
                    // Only a changed fact is a change; seenMs alone is written when something else moved or a day passed.
                    if e.name == old.name, e.vendorId == old.vendorId, e.productId == old.productId, e.seenMs - old.seenMs < 86_400_000 { continue }
                }
                entries[addr] = e
                changed = true
            }
            guard changed else { return }
            if entries.count > Self.maxEntries {
                for e in entries.values.sorted(by: { $0.seenMs < $1.seenMs }).prefix(entries.count - Self.maxEntries) { entries[e.addr] = nil }
            }
            save()
        }
    }

    /// Learns from devices that carry an address.
    public func learn(from devices: [BtDevice], nowMs: Int64) {
        learn(devices.compactMap { d in
            normalizeAddress(d.addr).map { DeviceIdentity(addr: $0, name: d.name, vendorId: d.vendorId, productId: d.productId, seenMs: nowMs) }
        })
    }

    /// The address of the one device that `name` (and the vendor and product, when both sides know them) can be; nil when none is
    /// known or two different devices carry the same name.
    public func address(name: String, vendorId: Int?, productId: Int?) -> String? {
        let key = DeviceIdentity.key(name)
        let candidates = lock.withLock { entries.values }.filter { e in
            guard e.name == key else { return false }
            if let v = vendorId, let w = e.vendorId, v != w { return false }
            if let p = productId, let q = e.productId, p != q { return false }
            return true
        }
        let addrs = Set(candidates.map(\.addr))
        return addrs.count == 1 ? addrs.first : nil
    }

    /// `devices` with the address put on every reading that has none and a known identity.
    public func fill(_ devices: [BtDevice]) -> [BtDevice] {
        devices.map { d in
            guard normalizeAddress(d.addr) == nil, let a = address(name: d.name, vendorId: d.vendorId, productId: d.productId) else { return d }
            var out = d
            out.addr = a
            return out
        }
    }

    private func save() {
        guard let url, !readOnly else { return }
        if let data = try? JSONEncoder().encode(entries.values.sorted { $0.addr < $1.addr }) { try? data.write(to: url, options: .atomic) }
    }
}

public extension BluetoothProfilerReader {
    /// Every device the profiler lists with an address, connected or not and with or without a battery: the K6 has an address and
    /// IDs there although no battery. Used to teach the address book.
    static func identities(json: Data, nowMs: Int64) -> [DeviceIdentity] {
        guard let root = (try? JSONSerialization.jsonObject(with: json)) as? [String: Any],
              let sections = root["SPBluetoothDataType"] as? [[String: Any]] else { return [] }
        var out: [DeviceIdentity] = []
        for section in sections {
            for (key, value) in section {
                guard let list = value as? [[String: Any]], key.hasPrefix("device_") else { continue }
                for entry in list {
                    for (name, rawProps) in entry {
                        guard let props = rawProps as? [String: Any], let addr = normalizeAddress(props["device_address"] as? String) else { continue }
                        out.append(DeviceIdentity(addr: addr, name: name, vendorId: hexInt(props["device_vendorID"]), productId: hexInt(props["device_productID"]), seenMs: nowMs))
                    }
                }
            }
        }
        return out
    }
}
