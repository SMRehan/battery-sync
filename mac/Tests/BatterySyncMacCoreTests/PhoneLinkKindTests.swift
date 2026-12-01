import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct PhoneLinkKindTests {
    /// v0.1.12: the phone keeps `macdev:<name>|OTHER` as the id of a device first stored as OTHER and only changes its kind, while
    /// this Mac maps the same device to KEYBOARD or MOUSE: the Mac must still see one device, not its own plus the phone's copy.
    @Test func aKeyboardThePhoneRetypedIsNotListedTwice() {
        let now: Int64 = 1_795_950_060_000
        let own = BtDevice(name: "Test Keys 75", kind: .keyboard, level: 60, readingAtMs: now - 120_000, src: "accessory", minorType: "Keyboard")
        let theirs = PhoneDevice(id: "macdev:test keys 75|OTHER", name: "Test Keys 75", kind: "KEYBOARD", level: 58, readingAtMs: now, src: "mac", macId: "mini", via: "Mac mini")
        let r = PhoneMerge.merge(mac: [own], phone: PhoneSnapshotDocument(phone: nil, devices: [theirs]), receivedAtMs: now)
        #expect(r.merged.count == 1 && r.phoneOnly.isEmpty, "the same device must not appear twice")
        #expect(r.merged[0].device.level == 58)  // the phone's reading is newer by more than 30 s
        // The other spelling of the same thing: the phone says MOUSE, the Mac only knows OTHER.
        let mouse = BtDevice(name: "Test Mouse", kind: .other, level: 40, readingAtMs: now - 120_000, src: "accessory")
        let mouseTheirs = PhoneDevice(id: "macdev:test mouse|OTHER", name: "Test Mouse", kind: "MOUSE", level: 38, readingAtMs: now, src: "phone")
        let r2 = PhoneMerge.merge(mac: [mouse], phone: PhoneSnapshotDocument(phone: nil, devices: [mouseTheirs]), receivedAtMs: now)
        #expect(r2.merged.count == 1 && r2.phoneOnly.isEmpty)
    }

    @Test func compatibleKinds() {
        for a in ["OTHER", "KEYBOARD", "MOUSE"] { for b in ["OTHER", "KEYBOARD", "MOUSE", nil] { #expect(PhoneMerge.kindsCompatible(a, b), "\(a) vs \(b ?? "nil")") } }
        #expect(PhoneMerge.kindsCompatible("EARBUDS", "EARBUDS"))
        // A real kind against OTHER: only in a macdev key match, where one side only guessed.
        #expect(!PhoneMerge.kindsCompatible("EARBUDS", "OTHER") && PhoneMerge.kindsCompatible("EARBUDS", "OTHER", otherMatchesAny: true))
        #expect(!PhoneMerge.kindsCompatible("EARBUDS", "KEYBOARD", otherMatchesAny: true) && !PhoneMerge.kindsCompatible("WATCH", "MOUSE"))
        // Different names stay different devices, whatever the kinds.
        let a = BtDevice(name: "Desk Keys", kind: .keyboard, level: 50, readingAtMs: 1, src: "accessory")
        let b = PhoneDevice(id: "macdev:other keys|OTHER", name: "Other Keys", kind: "KEYBOARD", level: 50, readingAtMs: 1, src: "phone")
        #expect(!PhoneMerge.matches(a, b))
    }
}
