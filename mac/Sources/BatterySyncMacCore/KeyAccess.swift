import Foundation
import LocalAuthentication
import Security

// Whether this build may read its pairing keys (docs/mac-companion.md, "Security" and "The Mac app").
//
// The app is signed with a self-signed certificate (no Team ID), so the login keychain lists each build's exact code hash
// (`cdhash:`) as allowed to read the pairing items. A new build is not on that list: macOS asks "allow battery-sync to use its
// pairing key?" and, until someone clicks Always Allow, every read fails. The phone's AUTH then fails and the link is silently
// dead, while the items themselves (and so "Paired phones: 1") are still there. This file finds that state without asking,
// so the app can say so plainly. It never returns, logs or prints key bytes: a read's data is dropped on the spot.

/// What one Keychain read came to.
public enum KeyReadOutcome: Equatable, Sendable {
    case readable
    case notFound
    /// The item is there but this build may not read it yet (the system's Allow prompt is pending or was refused).
    case needsAllow
    case failed(Int32)

    public static func of(_ status: OSStatus) -> KeyReadOutcome {
        switch status {
        case errSecSuccess: return .readable
        case errSecItemNotFound: return .notFound
        case errSecInteractionNotAllowed, errSecAuthFailed, errSecUserCanceled, errSecNoAccessForItem, errSecInteractionRequired:
            return .needsAllow
        default: return .failed(status)
        }
    }
}

/// The keys of one kind (the phone's, or the peer Macs').
public enum KeyAccessState: Equatable, Sendable {
    case noKeys
    case ok
    case needsAllow
    case failed(Int32)

    /// One state for several items: any item needing Allow wins, then any other failure; items that vanished meanwhile do not count.
    public static func combine(_ outcomes: [KeyReadOutcome]) -> KeyAccessState {
        let present = outcomes.filter { $0 != .notFound }
        if present.isEmpty { return .noKeys }
        if present.contains(.needsAllow) { return .needsAllow }
        for case .failed(let s) in present { return .failed(s) }
        return .ok
    }
}

public struct KeyAccessReport: Equatable, Sendable {
    public var phone: KeyAccessState
    public var peers: KeyAccessState
    public init(phone: KeyAccessState, peers: KeyAccessState) { self.phone = phone; self.peers = peers }

    /// macOS has to be told Always Allow before the link can work.
    public var needsAllow: Bool { phone == .needsAllow || peers == .needsAllow }

    /// One line for `--status`: "Pairing key: OK", "Pairing key: needs Allow (macOS asks after each update)", ...
    public var statusLine: String {
        func words(_ s: KeyAccessState) -> String {
            switch s {
            case .ok: return "OK"
            case .noKeys: return "none stored"
            case .needsAllow: return "needs Allow (macOS asks after each update)"
            case .failed(let code): return "cannot be read (Keychain error \(code))"
            }
        }
        var line = "Pairing key: " + words(phone)
        if peers != .noKeys { line += "\nPeer Mac keys: " + words(peers) }
        return line
    }
}

/// The Keychain as the check sees it. Behind a protocol so the tests need no Keychain.
public protocol KeychainSecretReader: Sendable {
    /// The accounts of `service`: attributes only, which never asks for permission.
    func accounts(service: String) -> [String]
    /// Reads the secret of one item and drops it; with `allowUI` false the system may not show its Allow prompt.
    func readStatus(service: String, account: String, allowUI: Bool) -> OSStatus
}

public enum KeyAccessCheck {
    /// Tries to read every phone key and every peer key. With `allowUI` false (launch, `--status`, rechecks) nothing is shown;
    /// with true (the window's button) macOS shows its prompt for the first item it may not read.
    public static func run(reader: KeychainSecretReader, phoneService: String, peerService: String, allowUI: Bool) -> KeyAccessReport {
        func state(_ service: String) -> KeyAccessState {
            KeyAccessState.combine(reader.accounts(service: service).map { KeyReadOutcome.of(reader.readStatus(service: service, account: $0, allowUI: allowUI)) })
        }
        return KeyAccessReport(phone: state(phoneService), peers: state(peerService))
    }
}

/// The real Keychain.
public struct SystemKeychainReader: KeychainSecretReader {
    public init() {}

    public func accounts(service: String) -> [String] {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                kSecReturnAttributes as String: true, kSecMatchLimit as String: kSecMatchLimitAll]
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let items = out as? [[String: Any]] else { return [] }
        return items.compactMap { $0[kSecAttrAccount as String] as? String }
    }

    public func readStatus(service: String, account: String, allowUI: Bool) -> OSStatus {
        var q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service,
                                kSecAttrAccount as String: account, kSecReturnData as String: true, kSecMatchLimit as String: kSecMatchLimitOne]
        if !allowUI {
            // Items behind user authentication: fail instead of asking (the login keychain's prompt is handled below).
            let context = LAContext()
            context.interactionNotAllowed = true
            q[kSecUseAuthenticationContext as String] = context
        }
        var out: CFTypeRef?
        let status = allowUI ? SecItemCopyMatching(q as CFDictionary, &out) : KeychainUI.withoutPrompts { SecItemCopyMatching(q as CFDictionary, &out) }
        out = nil  // the key itself is never kept
        return status
    }
}

/// The file-based login keychain's Allow prompt is not covered by an authentication context; turning user interaction off
/// for the read makes it fail with `errSecInteractionNotAllowed` instead of showing the prompt. The switch is process-wide, so
/// reads are serialised here and the previous setting is restored.
enum KeychainUI {
    private static let lock = NSLock()

    @available(macOS, deprecated: 10.10)
    private static func setInteraction(_ on: Bool) -> Bool {
        var was: DarwinBoolean = true
        SecKeychainGetUserInteractionAllowed(&was)
        SecKeychainSetUserInteractionAllowed(on)
        return was.boolValue
    }

    @available(macOS, deprecated: 10.10)
    private static func run(_ body: () -> OSStatus) -> OSStatus {
        let was = setInteraction(false)
        defer { _ = setInteraction(was) }
        return body()
    }

    static func withoutPrompts(_ body: () -> OSStatus) -> OSStatus {
        lock.withLock { Deprecated.run(body) }
    }

    /// Calls the deprecated API through a protocol so the deprecation warning stays in one place.
    private protocol Runner { func run(_ body: () -> OSStatus) -> OSStatus }
    private struct Deprecated: Runner {
        @available(macOS, deprecated: 10.10)
        func run(_ body: () -> OSStatus) -> OSStatus { KeychainUI.run(body) }
        static func run(_ body: () -> OSStatus) -> OSStatus { (Deprecated() as Runner).run(body) }
    }
}

/// Key stores report here when a read failed because this build may not read the item (never for a missing item or a bad
/// proof), so the app can check again and warn: the phone's AUTH and a peer Mac's handshake both read through it.
public enum KeyReadReporter {
    private static let lock = NSLock()
    nonisolated(unsafe) private static var handler: (@Sendable (OSStatus) -> Void)?

    public static func setHandler(_ h: (@Sendable (OSStatus) -> Void)?) { lock.withLock { handler = h } }

    public static func report(_ status: OSStatus) {
        guard KeyReadOutcome.of(status) == .needsAllow else { return }
        let h = lock.withLock { handler }
        h?(status)
    }
}

/// When to show and clear the "Allow battery-sync to use its pairing key" notification: once when the problem is first seen,
/// again only if it is still there after `repeatAfter`, and cleared as soon as the keys read.
public struct KeyAccessAlertPolicy: Equatable, Sendable {
    public enum Action: Equatable, Sendable { case none, notify, clear }
    public static let repeatAfter: TimeInterval = 6 * 3600
    public private(set) var lastNotified: Date?

    public init() {}

    public mutating func update(needsAllow: Bool, now: Date) -> Action {
        if !needsAllow {
            guard lastNotified != nil else { return .none }
            lastNotified = nil
            return .clear
        }
        if let last = lastNotified, now.timeIntervalSince(last) < Self.repeatAfter { return .none }
        lastNotified = now
        return .notify
    }
}

public enum KeyAccessText {
    public static let title = "Allow battery-sync to use its pairing key"
    public static let body = "macOS asks again after each update of the app. Until you choose Always Allow, your phone and other Macs can't connect."
    public static let button = "Allow access…"
}
