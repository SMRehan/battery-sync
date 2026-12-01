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

/// What the app shows while this build may not read its pairing keys, decided on every check (launch, each minute while
/// blocked, after a blocked read, after the window's button, at a snooze's end):
/// - a menu bar item (the app has none otherwise) while blocked and not snoozed;
/// - a notification that stays in Notification Centre: posted when blocked, re-posted only if it was dismissed and the last post
///   is `repostAfter` old, and right away when a snooze ends; removed when snoozed and when the keys read;
/// - "Snooze for a day" hides both for `snoozeFor`; the window's notice stays, with "Snoozed until ...".
/// Keys that read again clear everything, the snooze too. The snooze end is stored by the app (state.json) and handed back here.
public struct KeyWarningPolicy: Equatable, Sendable {
    public static let repostAfter: TimeInterval = 6 * 3600
    public static let snoozeFor: TimeInterval = 24 * 3600

    public enum NotificationAction: Equatable, Sendable { case none, post, remove }

    public struct Decision: Equatable, Sendable {
        public var menuBarItem: Bool
        public var notification: NotificationAction
        /// The snooze changed (set, ended or cleared): store `snoozedUntil`.
        public var snoozeChanged: Bool
    }

    public private(set) var lastPosted: Date?
    public private(set) var snoozedUntil: Date?

    public init(snoozedUntil: Date? = nil) { self.snoozedUntil = snoozedUntil }

    public func isSnoozed(now: Date) -> Bool { snoozedUntil.map { now < $0 } ?? false }

    /// `notificationShown`: whether the notification is still in Notification Centre (not dismissed).
    public mutating func update(needsAllow: Bool, notificationShown: Bool, now: Date) -> Decision {
        var changed = false
        if !needsAllow {
            changed = snoozedUntil != nil
            snoozedUntil = nil
            let remove = lastPosted != nil || notificationShown
            lastPosted = nil
            return Decision(menuBarItem: false, notification: remove ? .remove : .none, snoozeChanged: changed)
        }
        if let until = snoozedUntil {
            if now < until {
                return Decision(menuBarItem: false, notification: notificationShown ? .remove : .none, snoozeChanged: false)
            }
            snoozedUntil = nil   // the snooze is over and the keys are still blocked: both come back now
            lastPosted = nil
            changed = true
        }
        let due: Bool
        if let last = lastPosted { due = !notificationShown && now.timeIntervalSince(last) >= Self.repostAfter } else { due = !notificationShown }
        if due { lastPosted = now }
        if lastPosted == nil && notificationShown { lastPosted = now }  // posted by an earlier run of the app
        return Decision(menuBarItem: true, notification: due ? .post : .none, snoozeChanged: changed)
    }

    /// "Snooze for a day": hides the menu bar item and the notification until `now + snoozeFor`.
    public mutating func snooze(now: Date) -> Decision {
        snoozedUntil = now.addingTimeInterval(Self.snoozeFor)
        return Decision(menuBarItem: false, notification: .remove, snoozeChanged: true)
    }
}

public enum KeyAccessText {
    public static let title = "Allow battery-sync to use its pairing key"
    public static let body = "macOS asks again after each update of the app. Until you choose Always Allow, your phone and other Macs can't connect."
    public static let button = "Allow access…"
    public static let menuHeader = "battery-sync can't use its pairing key"
    public static let snooze = "Snooze for a day"
    public static let open = "Open battery-sync"
}
