import Foundation
import Security

/// Pairing keys per phone (section 3). The Keychain in the app, memory in tests.
public protocol PhoneKeyStore: AnyObject {
    func save(phoneId: Data, key: Data)
    func key(for phoneId: Data) -> Data?
    func remove(phoneId: Data)
    func allPhoneIds() -> [Data]
}

public extension PhoneKeyStore {
    func removeAll() { allPhoneIds().forEach { remove(phoneId: $0) } }
}

public final class MemoryKeyStore: PhoneKeyStore, @unchecked Sendable {
    private var keys: [Data: Data] = [:]
    private let lock = NSLock()
    public init() {}
    public func save(phoneId: Data, key: Data) { lock.withLock { keys[phoneId] = key } }
    public func key(for phoneId: Data) -> Data? { lock.withLock { keys[phoneId] } }
    public func remove(phoneId: Data) { lock.withLock { keys[phoneId] = nil } }
    public func allPhoneIds() -> [Data] { lock.withLock { Array(keys.keys) } }
}

/// Generic-password items, one per phone id (account = hex of the id), this app's own items only.
public final class KeychainKeyStore: PhoneKeyStore, @unchecked Sendable {
    public let service: String
    public init(service: String = "com.rehansyed.batterysync.mac.pairing") { self.service = service }

    private func base(_ phoneId: Data) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: phoneId.hex]
    }

    public func save(phoneId: Data, key: Data) {
        remove(phoneId: phoneId)
        var q = base(phoneId)
        q[kSecValueData as String] = key
        q[kSecAttrLabel as String] = "battery-sync phone pairing key"
        q[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(q as CFDictionary, nil)
    }

    public func key(for phoneId: Data) -> Data? {
        var q = base(phoneId)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var out: CFTypeRef?
        let status = SecItemCopyMatching(q as CFDictionary, &out)
        guard status == errSecSuccess else { KeyReadReporter.report(status); return nil }  // a build not yet allowed: see KeyAccess.swift
        return out as? Data
    }

    public func remove(phoneId: Data) { SecItemDelete(base(phoneId) as CFDictionary) }

    public func allPhoneIds() -> [Data] {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                kSecReturnAttributes as String: true, kSecMatchLimit as String: kSecMatchLimitAll]
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let items = out as? [[String: Any]] else { return [] }
        return items.compactMap { ($0[kSecAttrAccount as String] as? String).flatMap { Data(hex: $0) } }
    }
}
