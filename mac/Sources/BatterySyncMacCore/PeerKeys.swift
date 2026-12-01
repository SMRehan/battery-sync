import Foundation
import Security

// Keys for paired peer Macs (docs/design/mac-to-mac-link.md sections 3 and 9). They live in their own store, apart from the
// phone keys (`PhoneKeyStore`, service ...mac.pairing): the phone's AUTH only ever looks in the phone store, the PEER handshake
// only in this one, so neither key can stand in for the other, and "Forget phone" never touches a peer.

/// A Mac id is the lowercase UUID string in code, JSON and on the phone; its 16 raw bytes are what goes on the wire.
public enum MacId {
    public static func bytes(_ id: String) -> Data? {
        UUID(uuidString: id).map { u in withUnsafeBytes(of: u.uuid) { Data($0) } }
    }

    public static func string(_ bytes: Data) -> String? {
        guard bytes.count == 16 else { return nil }
        let b = [UInt8](bytes)
        let u = UUID(uuid: (b[0], b[1], b[2], b[3], b[4], b[5], b[6], b[7], b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15]))
        return u.uuidString.lowercased()
    }
}

public struct PeerKeyRecord: Equatable, Sendable {
    public var macId: String
    public var name: String
    public var key: Data
    public init(macId: String, name: String, key: Data) { self.macId = macId; self.name = name; self.key = key }
}

public protocol PeerKeyStore: AnyObject {
    /// Stores the key (role peer) for `macId`, replacing any earlier one.
    func save(macId: String, name: String, key: Data)
    func record(for macId: String) -> PeerKeyRecord?
    func remove(macId: String)
    func all() -> [PeerKeyRecord]
}

public extension PeerKeyStore {
    func key(for macId: String) -> Data? { record(for: macId)?.key }
    func contains(_ macId: String) -> Bool { record(for: macId) != nil }
}

public final class MemoryPeerKeyStore: PeerKeyStore, @unchecked Sendable {
    private var items: [String: PeerKeyRecord] = [:]
    private let lock = NSLock()
    public init() {}
    public func save(macId: String, name: String, key: Data) { lock.withLock { items[macId.lowercased()] = PeerKeyRecord(macId: macId.lowercased(), name: name, key: key) } }
    public func record(for macId: String) -> PeerKeyRecord? { lock.withLock { items[macId.lowercased()] } }
    public func remove(macId: String) { lock.withLock { items[macId.lowercased()] = nil } }
    public func all() -> [PeerKeyRecord] { lock.withLock { items.values.sorted { $0.name < $1.name } } }
}

/// Generic-password items in `com.rehansyed.batterysync.mac.peers`, one per peer (account = the peer's macId, comment = its name,
/// description = the role `peer`). An item without the role is never returned.
public final class KeychainPeerKeyStore: PeerKeyStore, @unchecked Sendable {
    public static let defaultService = "com.rehansyed.batterysync.mac.peers"
    public static let role = "peer"
    public let service: String
    public init(service: String = KeychainPeerKeyStore.defaultService) { self.service = service }

    private func base(_ macId: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: macId.lowercased()]
    }

    public func save(macId: String, name: String, key: Data) {
        remove(macId: macId)
        var q = base(macId)
        q[kSecValueData as String] = key
        q[kSecAttrLabel as String] = "battery-sync peer Mac key"
        q[kSecAttrDescription as String] = Self.role
        q[kSecAttrComment as String] = name
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(q as CFDictionary, nil)
    }

    public func record(for macId: String) -> PeerKeyRecord? {
        var q = base(macId)
        q[kSecReturnData as String] = true
        q[kSecReturnAttributes as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: CFTypeRef?
        let status = SecItemCopyMatching(q as CFDictionary, &out)
        if status != errSecSuccess { KeyReadReporter.report(status) }  // a build not yet allowed: see KeyAccess.swift
        guard status == errSecSuccess, let item = out as? [String: Any],
              item[kSecAttrDescription as String] as? String == Self.role, let key = item[kSecValueData as String] as? Data else { return nil }
        return PeerKeyRecord(macId: macId.lowercased(), name: item[kSecAttrComment as String] as? String ?? "Mac", key: key)
    }

    public func remove(macId: String) { SecItemDelete(base(macId) as CFDictionary) }

    public func all() -> [PeerKeyRecord] {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                kSecReturnAttributes as String: true, kSecMatchLimit as String: kSecMatchLimitAll]
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let items = out as? [[String: Any]] else { return [] }
        return items.compactMap { $0[kSecAttrAccount as String] as? String }.compactMap { record(for: $0) }.sorted { $0.name < $1.name }
    }
}
