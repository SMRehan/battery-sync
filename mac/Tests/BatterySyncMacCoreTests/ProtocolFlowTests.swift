import CryptoKit
import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct GzipTests {
    @Test func roundTrip() throws {
        let text = Data(String(repeating: "{\"v\":1,\"level\":81}", count: 200).utf8)
        let gz = try Gzip.compress(text)
        #expect(gz.count < text.count)
        #expect(try Gzip.decompress(gz) == text)
        #expect(try Gzip.decompress(try Gzip.compress(Data())) == Data())
    }

    @Test func commandLineGunzipReadsIt() throws {
        let text = Data("{\"v\":1,\"mac\":{\"name\":\"Test\"}}".utf8)
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("bs-\(UUID().uuidString).gz")
        try Gzip.compress(text).write(to: file)
        defer { try? FileManager.default.removeItem(at: file) }
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/usr/bin/gunzip")
        p.arguments = ["-c", file.path]
        let out = Pipe()
        p.standardOutput = out
        try p.run()
        let data = out.fileHandleForReading.readDataToEndOfFile()
        p.waitUntilExit()
        #expect(p.terminationStatus == 0)
        #expect(data == text)
    }
}

@Suite struct PairingFlowTests {
    /// Plays the phone's side of section 3 against the machine.
    struct Phone {
        let priv = P256.KeyAgreement.PrivateKey()
        let nonce = Data((0..<16).map { _ in UInt8.random(in: 0...255) })
        let id = Data((0..<16).map { _ in UInt8.random(in: 0...255) })
        var hello: Data { Data([1]) + priv.publicKey.x963Representation + nonce + id }
    }

    func setup() -> (PairingMachine, MemoryKeyStore, Box) {
        let store = MemoryKeyStore()
        let clock = Box()
        return (PairingMachine(keyStore: store, now: { clock.now }), store, clock)
    }
    final class Box { var now = Date(timeIntervalSince1970: 1_800_000_000) }

    @Test func fullExchangeStoresMatchingKeyAndBothSidesSeeTheSameCode() throws {
        let (m, store, _) = setup()
        let phone = Phone()
        guard case .indicate(let reply) = m.handlePairWrite(phone.hello) else { Issue.record("no reply"); return }
        #expect(reply.count == 82 && reply[0] == 2)
        let macPub = reply.subdata(in: 1..<66), macNonce = reply.subdata(in: 66..<82)
        // Phone computes the same transcript, code and key.
        let t = MacProtocol.transcript(phonePub: phone.priv.publicKey.x963Representation, macPub: macPub, phoneNonce: phone.nonce, macNonce: macNonce)
        let shared = try phone.priv.sharedSecretFromKeyAgreement(with: P256.KeyAgreement.PublicKey(x963Representation: macPub)).withUnsafeBytes { Data($0) }
        let key = MacProtocol.deriveKey(shared: shared, phoneNonce: phone.nonce, macNonce: macNonce)
        #expect(m.state == .awaitingUser(code: MacProtocol.sas(transcript: t)))

        // Phone confirms first, the user later: nothing is stored until both did.
        #expect(m.handlePairWrite(Data([3]) + MacProtocol.confirmPhone(key: key, transcript: t)) == .none)
        #expect(store.key(for: phone.id) == nil)
        let out = m.userConfirm()
        #expect(out == .indicate(Data([4]) + MacProtocol.confirmMac(key: key, transcript: t)))
        #expect(store.key(for: phone.id) == key)
        #expect(m.state == .idle)

        // A later connection authenticates with the stored key.
        let challenge = Auth.newChallenge()
        let auth = phone.id + MacProtocol.authHmac(key: key, challenge: challenge, phoneId: phone.id)
        #expect(Auth.verify(auth, challenge: challenge, keyStore: store) == phone.id)
        #expect(Auth.verify(auth, challenge: Auth.newChallenge(), keyStore: store) == nil)
        #expect(Auth.verify(Data(repeating: 0, count: 48), challenge: challenge, keyStore: store) == nil)
    }

    @Test func wrongPhoneConfirmationDropsTheExchange() {
        let (m, store, _) = setup()
        let phone = Phone()
        _ = m.handlePairWrite(phone.hello)
        let out = m.handlePairWrite(Data([3]) + Data(repeating: 9, count: 32))
        #expect(out == .dropped("wrong confirmation"))
        #expect(m.state == .idle)
        #expect(m.userConfirm() == .none)
        #expect(store.allPhoneIds().isEmpty)
    }

    @Test func lateConfirmationDropsTheExchange() {
        let (m, store, clock) = setup()
        _ = m.handlePairWrite(Phone().hello)
        clock.now = clock.now.addingTimeInterval(PairingMachine.timeout + 1)
        #expect(m.state == .idle)
        #expect(m.userConfirm() == .dropped("late confirmation"))
        #expect(store.allPhoneIds().isEmpty)
    }

    @Test func cancelAndMalformedMessages() {
        let (m, _, _) = setup()
        #expect(m.handlePairWrite(Data([1, 2, 3])) == .dropped("bad hello length"))
        var hello = Phone().hello
        hello.replaceSubrange(1..<66, with: Data(repeating: 4, count: 65))  // not a curve point
        #expect(m.handlePairWrite(hello) == .dropped("bad public key"))
        _ = m.handlePairWrite(Phone().hello)
        #expect(m.userCancel() == .dropped("cancelled"))
        #expect(m.state == .idle)
    }
}

@Suite struct PersistenceTests {
    func tempDir() -> URL {
        let d = FileManager.default.temporaryDirectory.appendingPathComponent("bs-test-\(UUID().uuidString)")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }

    @Test func seqStartsAtWallClockOnlyGrowsAndSurvivesRestart() {
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let a = AppState(directory: dir)
        let s1 = a.nextSeq(nowMs: 1_000_000), s2 = a.nextSeq(nowMs: 1_000_000), s3 = a.nextSeq(nowMs: 999)
        #expect(s1 == 1_000_000 && s2 == 1_000_001 && s3 == 1_000_002)
        let b = AppState(directory: dir)
        #expect(b.macId == a.macId)
        #expect(b.nextSeq(nowMs: 5) == 1_000_003)
    }

    @Test func historyRingKeeps24HoursAndSurvivesRestart() {
        let dir = tempDir(); defer { try? FileManager.default.removeItem(at: dir) }
        let h = HistoryStore(directory: dir)
        let t0: Int64 = 1_800_000_000_000
        for i in 0..<(25 * 60) { h.append(HistoryRecord(t: t0 + Int64(i) * 60_000, level: 50 + i % 40, charging: i % 2 == 0, external: true)) }
        #expect(h.count == 24 * 60 + 1)
        let reloaded = HistoryStore(directory: dir)
        #expect(reloaded.count == h.count)
        let newest = reloaded.all.last!.t
        #expect(reloaded.records(after: newest - 5 * 60_000, max: 500).count == 5)
        #expect(reloaded.records(after: 0, max: 100_000).count == 500)
        #expect(reloaded.records(after: 0, max: 3).first!.t < reloaded.records(after: 0, max: 3).last!.t)
    }

    @Test func historyChunkIsGzipJsonAndRequestParses() throws {
        let h = HistoryStore(directory: nil)
        h.append(HistoryRecord(t: 10, level: 80, charging: false, external: false, tempC: 30.5))
        h.append(HistoryRecord(t: 20, level: 79, charging: false, external: false))
        let rows = try JSONSerialization.jsonObject(with: Gzip.decompress(h.chunk(after: 10, max: 10))) as! [[String: Any]]
        #expect(rows.count == 1 && rows[0]["t"] as? Int == 20 && rows[0]["level"] as? Int == 79)
        #expect(HistoryStore.parseRequest(Data.bigEndian(10, width: 8) + Data.bigEndian(500, width: 2))! == (10, 500))
        #expect(HistoryStore.parseRequest(Data([1, 2])) == nil)
    }
}
