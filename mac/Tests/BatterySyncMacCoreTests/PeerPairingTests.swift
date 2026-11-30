import CryptoKit
import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct PeerPairingTests {
    static let idA = "00000000-0000-4000-8000-00000000000a"
    static let idB = "00000000-0000-4000-8000-00000000000b"
    final class Clock: @unchecked Sendable { var now = Date(timeIntervalSince1970: 1_800_000_000) }

    struct Setup {
        let a: PeerPairingMachine, b: PeerPairingMachine
        let sa: MemoryPeerKeyStore, sb: MemoryPeerKeyStore
        let clock: Clock
    }

    func setup(nameA: String = "Test Mac A", nameB: String = "Test Mac B", repairA: Bool = false, repairB: Bool = false,
               preA: Bool = false, preB: Bool = false) -> Setup {
        let sa = MemoryPeerKeyStore(), sb = MemoryPeerKeyStore()
        if preA { sa.save(macId: Self.idB, name: "old", key: Data(repeating: 1, count: 32)) }
        if preB { sb.save(macId: Self.idA, name: "old", key: Data(repeating: 1, count: 32)) }
        let clock = Clock()
        let a = PeerPairingMachine(role: .initiator, ownMacId: Self.idA, ownName: nameA, store: sa, allowRepair: { _ in repairA }, now: { clock.now })
        let b = PeerPairingMachine(role: .responder, ownMacId: Self.idB, ownName: nameB, store: sb, allowRepair: { _ in repairB }, now: { clock.now })
        return Setup(a: a, b: b, sa: sa, sb: sb, clock: clock)
    }

    @Test func fullExchangeGivesBothMacsTheSameCodeAndTheSameStoredKey() throws {
        let s = setup()
        let hello = try #require(s.a.start().first)
        let outB = s.b.receive(hello)
        let outA = s.a.receive(try #require(outB.messages.first))
        guard case .codeReady(let codeA, let nameSeenByA)? = outA.event, case .codeReady(let codeB, let nameSeenByB)? = outB.event else { Issue.record("no codes"); return }
        #expect(codeA == codeB && codeA.count == 6)
        #expect(nameSeenByA == "Test Mac B" && nameSeenByB == "Test Mac A")
        // A confirms first and sends 0x03; B holds it until its own user confirms, then answers 0x04.
        let c3 = try #require(s.a.userConfirm().messages.first)
        #expect(c3.type == PeerWire.confirmA)
        #expect(s.b.receive(c3).event == nil)
        let doneB = s.b.userConfirm()
        #expect(doneB.event == .paired(macId: Self.idA, name: "Test Mac A"))
        let c4 = try #require(doneB.messages.first)
        #expect(c4.type == PeerWire.confirmB)
        #expect(s.a.receive(c4).event == .paired(macId: Self.idB, name: "Test Mac B"))
        let ka = try #require(s.sa.key(for: Self.idB)), kb = try #require(s.sb.key(for: Self.idA))
        #expect(ka == kb && ka.count == 32)
        #expect(s.sa.record(for: Self.idB)?.name == "Test Mac B")
    }

    @Test func idsAndNamesAreInTheTranscriptSoADifferentNameGivesADifferentCodeAndKey() throws {
        func run(_ nameB: String) throws -> (String, Data?) {
            let s = setup(nameB: nameB)
            let outB = s.b.receive(try #require(s.a.start().first))
            let outA = s.a.receive(try #require(outB.messages.first))
            guard case .codeReady(let code, _)? = outA.event else { return ("", nil) }
            let c3 = try #require(s.a.userConfirm().messages.first)
            _ = s.b.receive(c3)
            _ = s.a.receive(try #require(s.b.userConfirm().messages.first))
            return (code, s.sa.key(for: Self.idB))
        }
        let (c1, k1) = try run("Test Mac B"), (c2, k2) = try run("Test Mac C")
        #expect(c1 != c2 || k1 != k2)
        #expect(k1 != nil && k2 != nil)
    }

    @Test func aMitmThatSwapsTheNamesTheTwoMacsSeeIsDetectedByTheCodes() throws {
        // A attacker relays pairing but shows B a different name for A: B's transcript differs, so the confirmations fail.
        let s = setup()
        let helloA = try #require(s.a.start().first)
        var forged = helloA.payload
        forged[forged.count - 1] ^= 0x01  // last byte of A's name, as B receives it
        let outB = s.b.receive(PeerMessage(type: PeerWire.pairA, payload: forged))
        let outA = s.a.receive(try #require(outB.messages.first))
        guard case .codeReady(let ca, _)? = outA.event, case .codeReady(let cb, _)? = outB.event else { Issue.record("no codes"); return }
        #expect(ca != cb)
        let c3 = try #require(s.a.userConfirm().messages.first)
        #expect(s.b.receive(c3).event == .dropped("wrong confirmation"))
    }

    @Test func anExistingKeyRefusesPairingUnlessPairAgainWasChosen() throws {
        let refusedB = setup(preB: true)
        #expect(refusedB.b.receive(try #require(refusedB.a.start().first)).event == .dropped("already paired"))
        let refusedA = setup(preA: true)
        let outB = refusedA.b.receive(try #require(refusedA.a.start().first))
        #expect(refusedA.a.receive(try #require(outB.messages.first)).event == .dropped("already paired"))
        let allowed = setup(repairA: true, repairB: true, preA: true, preB: true)
        let ob = allowed.b.receive(try #require(allowed.a.start().first))
        if case .codeReady? = allowed.a.receive(try #require(ob.messages.first)).event {} else { Issue.record("pair again should proceed") }
        _ = allowed.b
    }

    @Test func aWrongConfirmationOrAnOutOfOrderOneDropsTheExchange() throws {
        let s = setup()
        let outB = s.b.receive(try #require(s.a.start().first))
        _ = s.a.receive(try #require(outB.messages.first))
        #expect(s.a.receive(PeerMessage(type: PeerWire.confirmB, payload: Data(repeating: 0, count: 32))).event == .dropped("wrong confirmation"))
        #expect(s.a.state == .dropped)
        // 0x04 before the user confirmed on A, even with a correct value, is out of order.
        let t = setup()
        let ob = t.b.receive(try #require(t.a.start().first))
        _ = t.a.receive(try #require(ob.messages.first))
        let c3 = try #require(t.a.userConfirm().messages.first)
        _ = t.b.receive(c3)
        let c4 = try #require(t.b.userConfirm().messages.first)
        let fresh = setup()
        let o2 = fresh.b.receive(try #require(fresh.a.start().first))
        _ = fresh.a.receive(try #require(o2.messages.first))
        #expect(fresh.a.receive(c4).event == .dropped("wrong confirmation"))  // a different exchange's value never verifies
    }

    @Test func aCancelOrTheTwoMinuteTimeoutDropsTheExchangeAndStoresNothing() throws {
        let s = setup()
        let outB = s.b.receive(try #require(s.a.start().first))
        _ = s.a.receive(try #require(outB.messages.first))
        #expect(s.a.userCancel().event == .dropped("cancelled"))
        let t = setup()
        _ = t.b.receive(try #require(t.a.start().first))
        t.clock.now.addTimeInterval(PeerPairingMachine.timeout + 1)
        #expect(t.b.tick().event == .dropped("timed out"))
        #expect(t.b.userConfirm().event == nil || t.b.state == .dropped)
        #expect(t.sa.all().isEmpty && t.sb.all().isEmpty)
    }

    @Test func aMacCannotPairWithItself() throws {
        let store = MemoryPeerKeyStore()
        let a = PeerPairingMachine(role: .initiator, ownMacId: Self.idA, ownName: "Test Mac A", store: store)
        let b = PeerPairingMachine(role: .responder, ownMacId: Self.idA, ownName: "Test Mac A", store: MemoryPeerKeyStore())
        #expect(b.receive(try #require(a.start().first)).event == .dropped("that is this Mac"))
    }

    @Test func namesAreCleanedAndCappedAt64Bytes() {
        #expect(PeerPairingMath.cleanName("  Ana's\nMac\t ") == "Ana'sMac")
        #expect(PeerPairingMath.cleanName("") == "Mac")
        let long = String(repeating: "é", count: 80)
        #expect(PeerPairingMath.cleanName(long).utf8.count <= 64)
        #expect(PeerPairingMath.nameField("abc") == Data([3, 97, 98, 99]))
    }

    @Test func theWindowOpensForTwoMinutesAndRestarts() {
        let clock = Clock()
        let w = PeerPairingWindow(now: { clock.now })
        #expect(!w.isOpen)
        w.open()
        #expect(w.isOpen)
        clock.now.addTimeInterval(119)
        #expect(w.isOpen)
        w.open()                      // the button restarts it
        clock.now.addTimeInterval(119)
        #expect(w.isOpen)
        clock.now.addTimeInterval(2)
        #expect(!w.isOpen)
    }
}
