import Foundation
import Testing
@testable import BatterySyncMacCore

/// Keychain role separation (mac-to-mac-link.md sections 3 and 9).
@Suite struct PeerKeysTests {
    static let peerId = "00000000-0000-4000-8000-00000000000b"
    let key = Data((0..<32).map { UInt8($0) })

    @Test func macIdsConvertBetweenTheUuidStringAndTheSixteenWireBytes() {
        let bytes = MacId.bytes(Self.peerId)!
        #expect(bytes.count == 16 && bytes.last == 0x0b)
        #expect(MacId.string(bytes) == Self.peerId)
        #expect(MacId.string(Data(count: 3)) == nil && MacId.bytes("nope") == nil)
    }

    @Test func aPeerKeyDoesNotPassThePhonesAuth() throws {
        let phones = MemoryKeyStore(), peers = MemoryPeerKeyStore()
        peers.save(macId: Self.peerId, name: "Test Mac B", key: key)
        let id = MacId.bytes(Self.peerId)!
        let challenge = Auth.newChallenge()
        let value = id + MacProtocol.authHmac(key: key, challenge: challenge, phoneId: id)
        #expect(Auth.verify(value, challenge: challenge, keyStore: phones) == nil)  // the phone store has no such id
        // Even if a phone id collided with a peer id, the phone AUTH never reads the peer store.
        #expect(phones.key(for: id) == nil && peers.key(for: Self.peerId) == key)
    }

    @Test func aPhoneKeyDoesNotCompleteThePeerHandshake() {
        let phones = MemoryKeyStore(), peers = MemoryPeerKeyStore()
        let phoneId = MacId.bytes(Self.peerId)!
        phones.save(phoneId: phoneId, key: key)
        let h = PeerHandshake(role: .responder, ownMacId: "00000000-0000-4000-8000-00000000000a", keys: peers, ownFrame: { nil })
        let out = h.receive(PeerMessage(type: PeerWire.hello, payload: phoneId + Data(count: 16)))
        #expect(out.contains(.send(PeerMessage(type: PeerWire.notPaired))))
    }

    @Test func forgetPhoneKeepsThePeers() {
        // Two Keychain services, as in the app; the test services never touch the real items.
        let suffix = UUID().uuidString
        let phones = KeychainKeyStore(service: "com.rehansyed.batterysync.mac.test.pairing.\(suffix)")
        let peers = KeychainPeerKeyStore(service: "com.rehansyed.batterysync.mac.test.peers.\(suffix)")
        defer { phones.removeAll(); peers.all().forEach { peers.remove(macId: $0.macId) } }
        phones.save(phoneId: Data(repeating: 7, count: 16), key: key)
        peers.save(macId: Self.peerId, name: "Test Mac B", key: key)
        phones.removeAll()  // "Forget phone"
        #expect(phones.allPhoneIds().isEmpty)
        #expect(peers.record(for: Self.peerId) == PeerKeyRecord(macId: Self.peerId, name: "Test Mac B", key: key))
        #expect(peers.all().count == 1)
        peers.remove(macId: Self.peerId)
        #expect(peers.record(for: Self.peerId) == nil)
    }

    @Test func theDefaultPeerServiceIsSeparateFromThePhoneService() {
        #expect(KeychainPeerKeyStore.defaultService == "com.rehansyed.batterysync.mac.peers")
        #expect(KeychainPeerKeyStore.defaultService != "com.rehansyed.batterysync.mac.pairing")
    }
}
