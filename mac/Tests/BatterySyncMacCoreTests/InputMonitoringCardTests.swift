import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct InputMonitoringCardTests {
    let waiting = HIDBatteryStatus(access: .unknown, devices: [
        .init(name: "Test Keys 75", minorType: "Keyboard", level: nil, readingAtMs: nil, addr: "AA:BB:CC:00:11:22"),
        .init(name: "Test Mouse", minorType: "Mouse", level: nil, readingAtMs: nil, addr: nil),
    ])

    @Test func aDeviceAnotherSourceReadsGetsNoCard() {
        // A helper publishes the keyboard's battery to macOS (accessory source), by name.
        let helper = BtDevice(name: "test keys 75 ", kind: .other, level: 80, readingAtMs: 0, src: "accessory")
        let s = waiting.excluding(coveredBy: [helper])
        #expect(s.waitingNames == ["Test Mouse"] && s.needsPermission)
        // Matched by address too, whatever the name.
        let byAddr = BtDevice(addr: "aa-bb-cc-00-11-22", name: "Other name", kind: .other, level: 70, readingAtMs: 0, src: "profiler")
        #expect(waiting.excluding(coveredBy: [byAddr]).waitingNames == ["Test Mouse"])
    }

    @Test func onlyAReadLevelFromAnotherSourceCounts() {
        let hidItself = BtDevice(addr: "AA:BB:CC:00:11:22", name: "Test Keys 75", kind: .other, level: 80, readingAtMs: 0, src: "hid")
        let noLevel = BtDevice(name: "Test Mouse", kind: .other, level: nil, readingAtMs: 0, src: "profiler")
        #expect(waiting.excluding(coveredBy: [hidItself, noLevel]).waitingNames == ["Test Keys 75", "Test Mouse"])
        // Everything covered: no card at all.
        let all = [BtDevice(name: "Test Keys 75", level: 1, readingAtMs: 0, src: "accessory"), BtDevice(name: "Test Mouse", level: 2, readingAtMs: 0, src: "accessory")]
        #expect(!waiting.excluding(coveredBy: all).needsPermission)
    }
}
