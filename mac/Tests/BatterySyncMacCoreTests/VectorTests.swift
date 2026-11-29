import Foundation
import Testing
@testable import BatterySyncMacCore

/// Loads docs/mac-companion-vectors.json (the contract with the Kotlin side).
struct Vectors {
    let json: [String: Any]
    static func load() throws -> Vectors {
        // mac/Tests/BatterySyncMacCoreTests/VectorTests.swift -> repo root
        var url = URL(fileURLWithPath: #filePath)
        for _ in 0..<4 { url.deleteLastPathComponent() }
        url.appendPathComponent("docs/mac-companion-vectors.json")
        let data = try Data(contentsOf: url)
        return Vectors(json: try JSONSerialization.jsonObject(with: data) as! [String: Any])
    }
    func hex(_ k: String) -> Data { Data(hex: json[k] as! String)! }
    func str(_ k: String) -> String { json[k] as! String }
    func int(_ k: String) -> UInt64 { UInt64((json[k] as! NSNumber).int64Value) }
}

@Suite struct VectorTests {
    let v = try! Vectors.load()

    @Test func sasInputTranscriptAndCode() {
        let input = MacProtocol.sasInput(phonePub: v.hex("phonePub"), macPub: v.hex("macPub"), phoneNonce: v.hex("phoneNonce"), macNonce: v.hex("macNonce"))
        #expect(input == v.hex("sasInput"))
        let t = MacProtocol.transcript(phonePub: v.hex("phonePub"), macPub: v.hex("macPub"), phoneNonce: v.hex("phoneNonce"), macNonce: v.hex("macNonce"))
        #expect(t == v.hex("transcript"))
        #expect(MacProtocol.sas(transcript: t) == v.str("sas"))
    }

    @Test func hkdfKey() {
        let key = MacProtocol.deriveKey(shared: v.hex("sharedSecret"), phoneNonce: v.hex("phoneNonce"), macNonce: v.hex("macNonce"))
        #expect(key == v.hex("key"))
    }

    @Test func confirmHmacs() {
        #expect(MacProtocol.confirmPhone(key: v.hex("key"), transcript: v.hex("transcript")) == v.hex("confirmPhone"))
        #expect(MacProtocol.confirmMac(key: v.hex("key"), transcript: v.hex("transcript")) == v.hex("confirmMac"))
    }

    @Test func authHmac() {
        #expect(MacProtocol.authHmac(key: v.hex("key"), challenge: v.hex("challenge"), phoneId: v.hex("phoneId")) == v.hex("authHmac"))
    }

    @Test func snapshotFrameWithUncompressedBody() {
        let body = Data(v.str("snapshotBodyUtf8").utf8)
        let frame = MacProtocol.frame(key: v.hex("key"), seq: v.int("snapshotSeq"), sentAtMs: v.int("snapshotSentAtMs"), body: body)
        #expect(frame == v.hex("snapshotFrameUncompressedBody"))
        let parsed = MacProtocol.parseFrame(frame, key: v.hex("key"))
        #expect(parsed == MacProtocol.ParsedFrame(seq: 7, sentAtMs: 1795950000000, body: body))
    }

    @Test func tamperedFrameIsRejected() {
        var frame = v.hex("snapshotFrameUncompressedBody")
        frame[frame.count - 40] ^= 0x01
        #expect(MacProtocol.parseFrame(frame, key: v.hex("key")) == nil)
        #expect(MacProtocol.parseFrame(v.hex("snapshotFrameUncompressedBody"), key: Data(repeating: 1, count: 32)) == nil)
    }
}
