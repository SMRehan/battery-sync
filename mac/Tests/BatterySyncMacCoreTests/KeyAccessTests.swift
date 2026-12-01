import Foundation
import Security
import Testing
@testable import BatterySyncMacCore

/// A Keychain stand-in: accounts per service and the status each read returns, recording whether UI was allowed.
final class FakeKeychain: KeychainSecretReader, @unchecked Sendable {
    var items: [String: [String: OSStatus]] = [:]
    var withUI: [OSStatus] = []
    private(set) var reads: [(String, Bool)] = []

    func accounts(service: String) -> [String] { items[service].map { Array($0.keys).sorted() } ?? [] }
    func readStatus(service: String, account: String, allowUI: Bool) -> OSStatus {
        reads.append((account, allowUI))
        let s = items[service]?[account] ?? errSecItemNotFound
        return allowUI && s == errSecInteractionNotAllowed && !withUI.isEmpty ? withUI.removeFirst() : s
    }
}

@Suite struct KeyAccessTests {
    let phone = "test.pairing", peers = "test.peers"

    @Test func outcomesTellNeedsAllowApartFromMissing() {
        #expect(KeyReadOutcome.of(errSecSuccess) == .readable)
        #expect(KeyReadOutcome.of(errSecItemNotFound) == .notFound)
        for s in [errSecInteractionNotAllowed, errSecAuthFailed, errSecUserCanceled, errSecNoAccessForItem, errSecInteractionRequired] {
            #expect(KeyReadOutcome.of(s) == .needsAllow)
        }
        #expect(KeyReadOutcome.of(errSecDecode) == .failed(errSecDecode))
    }

    @Test func combine() {
        #expect(KeyAccessState.combine([]) == .noKeys)
        #expect(KeyAccessState.combine([.notFound]) == .noKeys)
        #expect(KeyAccessState.combine([.readable, .readable]) == .ok)
        #expect(KeyAccessState.combine([.readable, .needsAllow, .failed(-1)]) == .needsAllow)
        #expect(KeyAccessState.combine([.readable, .failed(-5)]) == .failed(-5))
    }

    @Test func aNewBuildThatMayNotReadIsFoundWithoutAPrompt() {
        let k = FakeKeychain()
        k.items = [phone: ["0102": errSecInteractionNotAllowed], peers: ["mac-a": errSecSuccess]]
        let r = KeyAccessCheck.run(reader: k, phoneService: phone, peerService: peers, allowUI: false)
        #expect(r == KeyAccessReport(phone: .needsAllow, peers: .ok) && r.needsAllow)
        #expect(k.reads.allSatisfy { !$0.1 })
        #expect(r.statusLine == "Pairing key: needs Allow (macOS asks after each update)\nPeer Mac keys: OK")
    }

    @Test func allowedKeysAndNoKeys() {
        let k = FakeKeychain()
        k.items = [phone: ["0102": errSecSuccess]]
        let r = KeyAccessCheck.run(reader: k, phoneService: phone, peerService: peers, allowUI: false)
        #expect(r == KeyAccessReport(phone: .ok, peers: .noKeys) && !r.needsAllow)
        #expect(r.statusLine == "Pairing key: OK")
        #expect(KeyAccessCheck.run(reader: FakeKeychain(), phoneService: phone, peerService: peers, allowUI: false).statusLine == "Pairing key: none stored")
        k.items = [phone: ["0102": errSecDecode]]
        #expect(KeyAccessCheck.run(reader: k, phoneService: phone, peerService: peers, allowUI: false).statusLine == "Pairing key: cannot be read (Keychain error \(errSecDecode))")
    }

    @Test func theButtonReadsWithTheUIAllowed() {
        let k = FakeKeychain()
        k.items = [phone: ["0102": errSecInteractionNotAllowed]]
        k.withUI = [errSecSuccess]  // the user clicked Allow in the prompt
        let r = KeyAccessCheck.run(reader: k, phoneService: phone, peerService: peers, allowUI: true)
        #expect(r.phone == .ok && k.reads.last?.1 == true)
    }

    @Test func onlyAccessFailuresAreReported() {
        final class Box: @unchecked Sendable { var got: [OSStatus] = [] }
        let box = Box()
        KeyReadReporter.setHandler { box.got.append($0) }
        defer { KeyReadReporter.setHandler(nil) }
        KeyReadReporter.report(errSecItemNotFound)
        KeyReadReporter.report(errSecSuccess)
        KeyReadReporter.report(errSecInteractionNotAllowed)
        KeyReadReporter.report(errSecAuthFailed)
        #expect(box.got == [errSecInteractionNotAllowed, errSecAuthFailed])
    }

    // MARK: Warning policy (injected clock)

    let t0 = Date(timeIntervalSince1970: 1_800_000_000)
    typealias D = KeyWarningPolicy.Decision

    @Test func blockedShowsMenuItemAndPostsOnceWhileTheNotificationStays() {
        var p = KeyWarningPolicy()
        #expect(p.update(needsAllow: false, notificationShown: false, now: t0) == D(menuBarItem: false, notification: .none, snoozeChanged: false))
        #expect(p.update(needsAllow: true, notificationShown: false, now: t0) == D(menuBarItem: true, notification: .post, snoozeChanged: false))
        // Still in Notification Centre: never posted again, however long it stays blocked.
        #expect(p.update(needsAllow: true, notificationShown: true, now: t0 + 60) == D(menuBarItem: true, notification: .none, snoozeChanged: false))
        #expect(p.update(needsAllow: true, notificationShown: true, now: t0 + 2 * KeyWarningPolicy.repostAfter) == D(menuBarItem: true, notification: .none, snoozeChanged: false))
    }

    @Test func aDismissedNotificationComesBackAfterSixHours() {
        var p = KeyWarningPolicy()
        _ = p.update(needsAllow: true, notificationShown: false, now: t0)
        #expect(p.update(needsAllow: true, notificationShown: false, now: t0 + KeyWarningPolicy.repostAfter - 1).notification == .none)
        #expect(p.update(needsAllow: true, notificationShown: false, now: t0 + KeyWarningPolicy.repostAfter).notification == .post)
        #expect(p.update(needsAllow: true, notificationShown: false, now: t0 + KeyWarningPolicy.repostAfter + 60).notification == .none)
    }

    @Test func keysThatReadClearEverythingTheSnoozeToo() {
        var p = KeyWarningPolicy()
        _ = p.update(needsAllow: true, notificationShown: false, now: t0)
        _ = p.snooze(now: t0 + 10)
        #expect(p.update(needsAllow: false, notificationShown: false, now: t0 + 20) == D(menuBarItem: false, notification: .remove, snoozeChanged: true))
        #expect(p.snoozedUntil == nil)
        #expect(p.update(needsAllow: false, notificationShown: false, now: t0 + 30) == D(menuBarItem: false, notification: .none, snoozeChanged: false))
        // Blocked again later: a fresh warning.
        #expect(p.update(needsAllow: true, notificationShown: false, now: t0 + 40).notification == .post)
    }

    @Test func snoozeHidesBothForADayThenBothComeBack() {
        var p = KeyWarningPolicy()
        _ = p.update(needsAllow: true, notificationShown: false, now: t0)
        #expect(p.snooze(now: t0 + 60) == D(menuBarItem: false, notification: .remove, snoozeChanged: true))
        #expect(p.snoozedUntil == t0 + 60 + KeyWarningPolicy.snoozeFor && p.isSnoozed(now: t0 + 120))
        #expect(p.update(needsAllow: true, notificationShown: false, now: t0 + 3600) == D(menuBarItem: false, notification: .none, snoozeChanged: false))
        // A notification still showing while snoozed is taken away.
        #expect(p.update(needsAllow: true, notificationShown: true, now: t0 + 7200).notification == .remove)
        // The snooze ends: menu bar item and notification right away, and the stored snooze goes.
        let end = t0 + 60 + KeyWarningPolicy.snoozeFor
        #expect(p.update(needsAllow: true, notificationShown: false, now: end) == D(menuBarItem: true, notification: .post, snoozeChanged: true))
        #expect(p.snoozedUntil == nil && !p.isSnoozed(now: end))
    }

    @Test func aStoredSnoozeSurvivesARestartAndAnEarlierPostIsKept() {
        var p = KeyWarningPolicy(snoozedUntil: t0 + 3600)
        #expect(p.update(needsAllow: true, notificationShown: false, now: t0).menuBarItem == false)
        var q = KeyWarningPolicy()
        // The previous run's notification is still there after a restart: not posted twice.
        #expect(q.update(needsAllow: true, notificationShown: true, now: t0) == D(menuBarItem: true, notification: .none, snoozeChanged: false))
        #expect(q.update(needsAllow: true, notificationShown: false, now: t0 + 60).notification == .none)
        #expect(q.update(needsAllow: true, notificationShown: false, now: t0 + KeyWarningPolicy.repostAfter).notification == .post)
    }

    @Test func snoozeIsStoredInState() {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("bs-snooze-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: dir) }
        let a = AppState(directory: dir)
        #expect(a.keyWarningSnoozedUntil == nil && AppState.existingKeySnooze(directory: dir) == nil)
        a.setKeyWarningSnoozedUntil(t0)
        #expect(AppState(directory: dir).keyWarningSnoozedUntil == t0 && AppState.existingKeySnooze(directory: dir) == t0)
        a.setKeyWarningSnoozedUntil(nil)
        #expect(AppState(directory: dir).keyWarningSnoozedUntil == nil)
    }

    /// The real reader on a service nobody uses: no items, no prompt, "not found".
    @Test func realKeychainMissingServiceIsNotFound() {
        let service = "com.example.battery-sync-test.\(UUID().uuidString)"
        let r = SystemKeychainReader()
        #expect(r.accounts(service: service).isEmpty)
        #expect(KeyReadOutcome.of(r.readStatus(service: service, account: "none", allowUI: false)) == .notFound)
        #expect(KeyAccessCheck.run(reader: r, phoneService: service, peerService: service + ".peers", allowUI: false) == KeyAccessReport(phone: .noKeys, peers: .noKeys))
    }

    /// Manual check of the real case, off by default: create an item another program owns, then run with its service, e.g.
    /// `security add-generic-password -s com.example.bs-keytest -a test -w "$(uuidgen)"` and
    /// `BS_KEYTEST_SERVICE=com.example.bs-keytest swift test --filter anotherProgramsItem`, in a logged-in session.
    /// The read must come back "needs Allow" at once, without a prompt (a prompt would hang the test).
    @Test(.enabled(if: ProcessInfo.processInfo.environment["BS_KEYTEST_SERVICE"] != nil))
    func anotherProgramsItemNeedsAllowWithoutAPrompt() {
        let service = ProcessInfo.processInfo.environment["BS_KEYTEST_SERVICE"]!
        let r = SystemKeychainReader()
        #expect(r.accounts(service: service) == ["test"])
        let started = Date()
        #expect(KeyReadOutcome.of(r.readStatus(service: service, account: "test", allowUI: false)) == .needsAllow)
        #expect(Date().timeIntervalSince(started) < 5)
        #expect(KeyAccessCheck.run(reader: r, phoneService: service, peerService: service + ".none", allowUI: false).statusLine
                == "Pairing key: needs Allow (macOS asks after each update)")
    }
}

