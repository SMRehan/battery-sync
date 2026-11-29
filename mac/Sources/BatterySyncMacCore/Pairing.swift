import CryptoKit
import Foundation

/// What the pairing machine wants the transport to do next.
public enum PairingOutput: Equatable, Sendable {
    case none
    /// Indicate this value on the PAIR characteristic.
    case indicate(Data)
    /// The exchange was dropped (bad message, wrong confirmation, timeout or cancel).
    case dropped(String)
}

public enum PairingState: Equatable, Sendable {
    case idle
    /// Phone started pairing; the Mac user compares the code and confirms or cancels.
    case awaitingUser(code: String)
    /// The Mac user confirmed; waiting for the phone's confirmation HMAC.
    case awaitingPhone(code: String)
}

/// The Mac side of section 3. Not thread-safe: the owner serialises calls. Randomness and the clock are injectable.
public final class PairingMachine {
    public static let timeout: TimeInterval = 120

    private struct Pending {
        let phoneId: Data
        let macPub: Data
        let macNonce: Data
        let transcript: Data
        let key: Data
        let code: String
        let deadline: Date
        var phoneConfirmed = false
        var userConfirmed = false
    }

    private let keyStore: PhoneKeyStore
    private let now: () -> Date
    private let makeKey: () -> P256.KeyAgreement.PrivateKey
    private let makeNonce: () -> Data
    private var pending: Pending?

    public init(keyStore: PhoneKeyStore, now: @escaping () -> Date = Date.init,
                makeKey: @escaping () -> P256.KeyAgreement.PrivateKey = { P256.KeyAgreement.PrivateKey() },
                makeNonce: @escaping () -> Data = { Data((0..<16).map { _ in UInt8.random(in: 0...255) }) }) {
        self.keyStore = keyStore; self.now = now; self.makeKey = makeKey; self.makeNonce = makeNonce
    }

    public var state: PairingState {
        guard let p = pending else { return .idle }
        if now() > p.deadline { return .idle }
        return p.userConfirmed ? .awaitingPhone(code: p.code) : .awaitingUser(code: p.code)
    }

    /// Handle a write to PAIR.
    public func handlePairWrite(_ data: Data) -> PairingOutput {
        let d = Data(data)
        guard let type = d.first else { return .none }
        switch type {
        case MacProtocol.PairType.phoneHello: return handleHello(d)
        case MacProtocol.PairType.phoneConfirm: return handleConfirm(d)
        default: return .none
        }
    }

    private func handleHello(_ d: Data) -> PairingOutput {
        let expected = 1 + MacProtocol.pubKeyLength + MacProtocol.nonceLength + MacProtocol.phoneIdLength
        guard d.count == expected else { return .dropped("bad hello length") }
        let phonePub = d.subdata(in: 1..<66)
        let phoneNonce = d.subdata(in: 66..<82)
        let phoneId = d.subdata(in: 82..<98)
        guard let phoneKey = try? P256.KeyAgreement.PublicKey(x963Representation: phonePub) else { return .dropped("bad public key") }
        let priv = makeKey()
        let macPub = priv.publicKey.x963Representation
        let macNonce = makeNonce()
        guard let secret = try? priv.sharedSecretFromKeyAgreement(with: phoneKey) else { return .dropped("ecdh failed") }
        let shared = secret.withUnsafeBytes { Data($0) }
        let transcript = MacProtocol.transcript(phonePub: phonePub, macPub: macPub, phoneNonce: phoneNonce, macNonce: macNonce)
        pending = Pending(phoneId: phoneId, macPub: macPub, macNonce: macNonce, transcript: transcript,
                          key: MacProtocol.deriveKey(shared: shared, phoneNonce: phoneNonce, macNonce: macNonce),
                          code: MacProtocol.sas(transcript: transcript), deadline: now().addingTimeInterval(Self.timeout))
        return .indicate(Data([MacProtocol.PairType.macHello]) + macPub + macNonce)
    }

    private func handleConfirm(_ d: Data) -> PairingOutput {
        guard var p = pending else { return .none }
        if now() > p.deadline { return drop("late confirmation") }
        guard d.count == 1 + MacProtocol.hmacLength,
              MacProtocol.equal(d.subdata(in: 1..<33), MacProtocol.confirmPhone(key: p.key, transcript: p.transcript)) else {
            return drop("wrong confirmation")
        }
        p.phoneConfirmed = true
        pending = p
        return completeIfReady()
    }

    /// The Mac user pressed Confirm.
    public func userConfirm() -> PairingOutput {
        guard var p = pending else { return .none }
        if now() > p.deadline { return drop("late confirmation") }
        p.userConfirmed = true
        pending = p
        return completeIfReady()
    }

    /// The Mac user pressed Cancel.
    public func userCancel() -> PairingOutput {
        guard pending != nil else { return .none }
        return drop("cancelled")
    }

    /// Drops an expired exchange; returns `.dropped` when it did.
    public func tick() -> PairingOutput {
        guard let p = pending, now() > p.deadline else { return .none }
        return drop("timed out")
    }

    private func completeIfReady() -> PairingOutput {
        guard let p = pending, p.phoneConfirmed, p.userConfirmed else { return .none }
        keyStore.save(phoneId: p.phoneId, key: p.key)
        pending = nil
        return .indicate(Data([MacProtocol.PairType.macConfirm]) + MacProtocol.confirmMac(key: p.key, transcript: p.transcript))
    }

    private func drop(_ why: String) -> PairingOutput {
        pending = nil
        return .dropped(why)
    }
}

/// Per-connection AUTH check (sections 2 and 3, step 6).
public enum Auth {
    public static func newChallenge() -> Data { Data((0..<16).map { _ in UInt8.random(in: 0...255) }) }

    /// Value is `phoneId(16) | HMAC(32)`; returns the phone id when it holds a stored key.
    public static func verify(_ value: Data, challenge: Data, keyStore: PhoneKeyStore) -> Data? {
        let v = Data(value)
        guard v.count == MacProtocol.phoneIdLength + MacProtocol.hmacLength else { return nil }
        let phoneId = v.subdata(in: 0..<16)
        guard let key = keyStore.key(for: phoneId) else { return nil }
        let expected = MacProtocol.authHmac(key: key, challenge: challenge, phoneId: phoneId)
        return MacProtocol.equal(v.subdata(in: 16..<48), expected) ? phoneId : nil
    }
}
