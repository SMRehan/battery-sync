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

    @Test func notificationOnceThenAfterSixHoursAndClearedWhenAllowed() {
        var p = KeyAccessAlertPolicy()
        let t0 = Date(timeIntervalSince1970: 1_800_000_000)
        #expect(p.update(needsAllow: false, now: t0) == .none)
        #expect(p.update(needsAllow: true, now: t0) == .notify)
        #expect(p.update(needsAllow: true, now: t0 + 60) == .none)
        #expect(p.update(needsAllow: true, now: t0 + KeyAccessAlertPolicy.repeatAfter - 1) == .none)
        #expect(p.update(needsAllow: true, now: t0 + KeyAccessAlertPolicy.repeatAfter) == .notify)
        #expect(p.update(needsAllow: false, now: t0 + KeyAccessAlertPolicy.repeatAfter + 60) == .clear)
        #expect(p.update(needsAllow: false, now: t0 + KeyAccessAlertPolicy.repeatAfter + 120) == .none)
        #expect(p.update(needsAllow: true, now: t0 + KeyAccessAlertPolicy.repeatAfter + 180) == .notify)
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

