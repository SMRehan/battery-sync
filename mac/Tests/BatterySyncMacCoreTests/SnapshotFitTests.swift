import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct SnapshotFitTests {
    private func device(_ i: Int) -> BtDevice {
        BtDevice(addr: String(format: "AA:BB:CC:DD:%02X:%02X", i / 256, i % 256), name: "Bluetooth accessory number \(i)", kind: .earbuds,
                 level: 50 + i % 40, left: 60, right: 61, caseLevel: 70, leftCharging: false, rightCharging: false, caseCharging: false,
                 readingAtMs: 1_795_950_000_000 + Int64(i) * 1000, src: "profiler")
    }

    private func doc(devices: Int) -> SnapshotDocument {
        SnapshotDocument(identity: MacIdentity(id: "8F0B0A52-3D84-4F1F-A0E5-1D7A9B6C2E11", name: "MacBook Pro", model: "MacBookPro18,3"),
                         battery: MacBattery(level: 80, charging: false, external: true, designMah: 6075, fullMah: 4405, healthPct: 72.5, cycles: 710, voltageMv: 12069),
                         devices: (0..<devices).map(device))
    }

    @Test func fewDevicesAreKeptWhole() throws {
        let r = try SnapshotService.fitted(doc(devices: 2))
        #expect(r.doc.devices.count == 2)
        #expect(r.body.count + 53 <= SnapshotService.maxFrameBytes)
    }

    @Test func manyDevicesAreTrimmedToFitTheLimit() throws {
        let r = try SnapshotService.fitted(doc(devices: 40))
        #expect(r.body.count + 53 <= SnapshotService.maxFrameBytes)
        #expect(r.doc.devices.count > 0 && r.doc.devices.count < 40)
        #expect(r.doc.mac.battery != nil)
        // The newest readings are the ones kept.
        #expect(r.doc.devices.first!.readingAtMs >= r.doc.devices.last!.readingAtMs)
        #expect(r.doc.devices.first!.readingAtMs == 1_795_950_000_000 + 39 * 1000)
    }
}
