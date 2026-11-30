import CryptoKit
import Foundation
import Testing
@testable import BatterySyncMacCore

/// The Mac-to-Mac vectors in docs/mac-companion-vectors.json (generated independently with Python's cryptography package).
@Suite struct PeerVectorTests {
    let v = try! Vectors.load()

    @Test func pairingTranscriptCodeKeyAndConfirmations() throws {
        let a = try P256.KeyAgreement.PrivateKey(rawRepresentation: v.hex("m2mPrivA"))
        let b = try P256.KeyAgreement.PrivateKey(rawRepresentation: v.hex("m2mPrivB"))
        #expect(a.publicKey.x963Representation == v.hex("m2mPubA") && b.publicKey.x963Representation == v.hex("m2mPubB"))
        let shared = try a.sharedSecretFromKeyAgreement(with: b.publicKey).withUnsafeBytes { Data($0) }
        #expect(shared == v.hex("m2mShared"))
        let input = PeerPairingMath.sasInput(pubA: v.hex("m2mPubA"), pubB: v.hex("m2mPubB"), nonceA: v.hex("m2mNonceA"), nonceB: v.hex("m2mNonceB"),
                                             idA: v.hex("m2mIdA"), idB: v.hex("m2mIdB"), nameA: v.str("m2mNameA"), nameB: v.str("m2mNameB"))
        #expect(input == v.hex("m2mSasInput"))
        let t = PeerPairingMath.transcript(input)
        #expect(t == v.hex("m2mTranscript") && MacProtocol.sas(transcript: t) == v.str("m2mSas"))
        let key = PeerPairingMath.deriveKey(shared: shared, nonceA: v.hex("m2mNonceA"), nonceB: v.hex("m2mNonceB"), idA: v.hex("m2mIdA"), idB: v.hex("m2mIdB"))
        #expect(key == v.hex("m2mPairKey"))
        #expect(PeerPairingMath.confirmA(key: key, transcript: t) == v.hex("m2mConfirmA"))
        #expect(PeerPairingMath.confirmB(key: key, transcript: t) == v.hex("m2mConfirmB"))
    }

    @Test func helloFramingProofsSessionKeysAndSealedFrames() throws {
        let hello = PeerMessage(type: PeerWire.hello, payload: v.hex("m2mIdA") + v.hex("m2mChalI"))
        #expect(PeerWire.encode(hello) == v.hex("m2mWireHello"))
        let key = v.hex("m2mKey")
        #expect(PeerWire.proofHmac(key: key, role: "I", idI: v.hex("m2mIdA"), idR: v.hex("m2mIdB"), chalI: v.hex("m2mChalI"), chalR: v.hex("m2mChalR")) == v.hex("m2mProofI"))
        #expect(PeerWire.proofHmac(key: key, role: "R", idI: v.hex("m2mIdA"), idR: v.hex("m2mIdB"), chalI: v.hex("m2mChalI"), chalR: v.hex("m2mChalR")) == v.hex("m2mProofR"))
        for (dir, name) in [("I2R", "m2mSessionKeyI2R"), ("R2I", "m2mSessionKeyR2I")] {
            #expect(PeerWire.sessionKey(key: key, idI: v.hex("m2mIdA"), idR: v.hex("m2mIdB"), chalI: v.hex("m2mChalI"), chalR: v.hex("m2mChalR"), direction: dir) == v.hex(name))
        }
        let plain = Data(v.str("m2mFramePlainUtf8").utf8)
        var i = PeerSession(key: key, idI: v.hex("m2mIdA"), idR: v.hex("m2mIdB"), chalI: v.hex("m2mChalI"), chalR: v.hex("m2mChalR"), initiator: true)
        var r = PeerSession(key: key, idI: v.hex("m2mIdA"), idR: v.hex("m2mIdB"), chalI: v.hex("m2mChalI"), chalR: v.hex("m2mChalR"), initiator: false)
        let s0 = try i.seal(plain), s1 = try i.seal(plain)
        #expect(s0 == v.hex("m2mSealedI2R0") && s1 == v.hex("m2mSealedI2R1"))
        #expect(r.open(s0) == plain && r.open(s1) == plain)
        #expect(try r.seal(plain) == v.hex("m2mSealedR2I0"))
    }
}
