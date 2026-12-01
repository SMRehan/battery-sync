import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct AccessoryBatteryTests {
    static let keyboard: [String: Any] = [
        "Type": "Accessory Source", "Accessory Category": "Keyboard", "Name": "Test Keyboard", "Transport Type": "Bluetooth",
        "Power Source State": "Battery Power", "Current Capacity": 79, "Max Capacity": 100, "Is Present": true, "Is Charging": false,
        "Vendor ID": 0x1234, "Product ID": 0x0042, "Accessory Identifier": "aa-00-00-00-00-01",
    ]
    static let mouse: [String: Any] = [
        "Type": "Accessory Source", "Accessory Category": "Mouse", "Name": "Test Mouse", "Transport Type": "Bluetooth LE",
        "Power Source State": "Battery Power", "Current Capacity": 100, "Max Capacity": 100, "Vendor ID": 0x4321, "Product ID": 0x00A1,
    ]

    @Test func parsesAccessoryEntryWithoutGuessingCharging() {
        let d = AccessoryBatteries.device(from: Self.keyboard, nowMs: 5)
        #expect(d?.name == "Test Keyboard" && d?.level == 79 && d?.minorType == "Keyboard" && d?.src == "accessory")
        #expect(d?.charging == nil)  // Is Charging false is not reported as "not charging"
        #expect(d?.addr == nil)      // the identifier is never read
        #expect(d?.vendorId == 0x1234 && d?.productId == 0x42)
        #expect(AccessoryBatteries.device(from: Self.mouse, nowMs: 5)?.charging == nil)
    }

    @Test func chargingOnlyWhenMacOSSaysSo() {
        var a = Self.keyboard; a["Is Charging"] = true
        #expect(AccessoryBatteries.device(from: a, nowMs: 1)?.charging == true)
        var b = Self.keyboard; b["Power Source State"] = "AC Power"
        #expect(AccessoryBatteries.device(from: b, nowMs: 1)?.charging == true)
    }

    @Test func skipsOtherTypesAbsentAndLevelless() {
        var internalBat = Self.keyboard; internalBat["Type"] = "InternalBattery"
        var absent = Self.keyboard; absent["Is Present"] = false
        var noLevel = Self.keyboard; noLevel["Current Capacity"] = nil
        #expect(AccessoryBatteries.devices(from: [internalBat, absent, noLevel, Self.mouse], nowMs: 1).map(\.name) == ["Test Mouse"])
    }

    @Test func mergesWithProfilerByNameAndIds() {
        let prof = BtDevice(addr: "AA:00:00:00:00:02", name: "Test Mouse", kind: .other, level: 90, readingAtMs: 1, src: "profiler", minorType: "Mouse",
                            vendorId: 0x4321, productId: 0x00A1)
        let acc = AccessoryBatteries.devices(from: [Self.keyboard, Self.mouse], nowMs: 2)
        let merged = DeviceMerger.merge([[prof], [], acc])
        #expect(merged.count == 2)
        // One device, no duplicate: the address stays from the profiler and the value is the fresher reading's (the accessory entry,
        // read at 2 ms, over the profiler's at 1 ms).
        let mouse = merged.first { $0.name == "Test Mouse" }
        #expect(mouse?.level == 100 && mouse?.addr == "AA:00:00:00:00:02" && mouse?.readingAtMs == 2)
        // The same readings the other way round (the profiler's is newer): its value stays.
        let newer = BtDevice(addr: "AA:00:00:00:00:02", name: "Test Mouse", kind: .other, level: 90, readingAtMs: 3, src: "profiler", minorType: "Mouse",
                             vendorId: 0x4321, productId: 0x00A1)
        #expect(DeviceMerger.merge([[newer], [], acc]).first { $0.name == "Test Mouse" }?.level == 90)
        #expect(merged.first { $0.name == "Test Keyboard" }?.src == "accessory")
        // Same name but a different product is another device.
        let other = BtDevice(name: "Test Mouse", level: 50, readingAtMs: 1, src: "accessory", vendorId: 0x4321, productId: 0x9999)
        #expect(DeviceMerger.merge([[prof], [other]]).count == 2)
    }

    @Test func profilerIdsParse() {
        #expect(BluetoothProfilerReader.hexInt("0x046D") == 0x46D)
        #expect(BluetoothProfilerReader.hexInt("1133") == 1133)
        #expect(BluetoothProfilerReader.hexInt(nil) == nil)
    }

    @Test func chargingFlowsToTheStatusLineAndJSON() throws {
        let d = BtDevice(name: "Test Keyboard", level: 40, readingAtMs: 1, src: "accessory", charging: true)
        let json = try SnapshotDocument(identity: .init(id: "x", name: "m", model: ""), battery: nil, devices: [d]).jsonData()
        #expect(String(decoding: json, as: UTF8.self).contains("\"charging\":true"))
        let plain = try SnapshotDocument(identity: .init(id: "x", name: "m", model: ""), battery: nil,
                                         devices: [BtDevice(name: "K", level: 40, readingAtMs: 1, src: "accessory")]).jsonData()
        #expect(!String(decoding: plain, as: UTF8.self).contains("charging"))
        let shown = ShownDevice(device: d, state: nil, readingAtMs: 1, fromPhone: [], phoneSource: nil, connected: true)
        #expect(StatusText.deviceLine(shown, nowMs: 2).contains("Charging"))
    }
}
