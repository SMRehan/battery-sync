import Foundation
import Testing
@testable import BatterySyncMacCore

/// Report descriptors built by hand for the tests. Names and addresses are made up.
enum Descriptors {
    /// Boot keyboard, report ID 1: 8 modifier bits, a reserved byte, six key indices (an array).
    static let keyboard: [UInt8] = [
        0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, 0x01,
        0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
        0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
        0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07, 0x19, 0x00, 0x29, 0x65, 0x81, 0x00,
        0xC0,
    ]
    /// The K-series layout: a Consumer application collection holding a Generic Desktop Keyboard logical collection with
    /// Battery Strength, logical 0...100, 8 bits, input report ID 3.
    static let batteryReport3: [UInt8] = [
        0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, 0x03,
        0x05, 0x01, 0x09, 0x06, 0xA1, 0x02,
        0x05, 0x06, 0x09, 0x20, 0x15, 0x00, 0x25, 0x64, 0x75, 0x08, 0x95, 0x01, 0x81, 0x02,
        0xC0, 0xC0,
    ]
    static let keyboardWithBattery = keyboard + batteryReport3
}

@Suite struct HIDDescriptorTests {
    @Test func findsTheBatteryFieldInANestedCollection() {
        let d = HIDDescriptor.parse(Descriptors.keyboardWithBattery)
        let e = HIDBattery.batteryElement(in: d.elements)
        #expect(e == HIDElementInfo(usagePage: 0x06, usage: 0x20, logicalMin: 0, logicalMax: 100, reportID: 3, reportType: .input,
                                    bitOffset: 0, bitSize: 8, isVariable: true))
        // Only application collections count; the nested logical keyboard collection does not.
        #expect(d.applications == [HIDUsagePair(page: 0x01, usage: 0x06), HIDUsagePair(page: 0x0C, usage: 0x01)])
    }

    @Test func keyboardWithoutBatteryHasNone() {
        let d = HIDDescriptor.parse(Descriptors.keyboard)
        #expect(HIDBattery.batteryElement(in: d.elements) == nil)
        // The modifier bits are variables at offsets 0...7 of report 1; the key array starts after the reserved byte.
        let mods = d.elements.filter { $0.usagePage == 0x07 && $0.isVariable }
        #expect(mods.count == 8 && mods.map(\.bitOffset) == (0..<8).map { $0 })
        #expect(d.elements.first { !$0.isVariable }?.bitOffset == 16)
    }

    @Test func outputAndArrayBatteryFieldsDoNotCount() {
        let output: [UInt8] = [0x05, 0x06, 0x09, 0x01, 0xA1, 0x01, 0x09, 0x20, 0x15, 0x00, 0x25, 0x64, 0x75, 0x08, 0x95, 0x01, 0x91, 0x02, 0xC0]
        #expect(HIDBattery.batteryElement(in: HIDDescriptor.parse(output).elements) == nil)
        let array: [UInt8] = [0x05, 0x06, 0x09, 0x01, 0xA1, 0x01, 0x09, 0x20, 0x15, 0x00, 0x25, 0x64, 0x75, 0x08, 0x95, 0x01, 0x81, 0x00, 0xC0]
        #expect(HIDBattery.batteryElement(in: HIDDescriptor.parse(array).elements) == nil)
        // Both fields were parsed; they are just not usable as a battery level.
        #expect(HIDDescriptor.parse(output).elements.map(\.reportType) == [.output])
        #expect(HIDDescriptor.parse(array).elements.map(\.isVariable) == [false])
    }

    @Test func featureFieldIsTheFallbackAndInputWins() {
        let feature: [UInt8] = [0x05, 0x06, 0x09, 0x01, 0xA1, 0x01, 0x85, 0x07, 0x09, 0x20, 0x15, 0x00, 0x25, 0x64, 0x75, 0x08, 0x95, 0x01, 0xB1, 0x02, 0xC0]
        #expect(HIDBattery.batteryElement(in: HIDDescriptor.parse(feature).elements)?.reportType == .feature)
        let both = HIDDescriptor.parse(feature + Descriptors.batteryReport3)
        #expect(HIDBattery.batteryElement(in: both.elements)?.reportType == .input)
        #expect(HIDBattery.batteryElement(in: both.elements)?.reportID == 3)
    }

    @Test func extendedUsageLongItemAndUnsignedMaximum() {
        // Usage page 0xFF00 is current, but the 4-byte usage names page 0x06 itself; a long item sits in front;
        // logical maximum 0xFF in one byte means 255 when the minimum is 0.
        let d: [UInt8] = [0xFE, 0x02, 0x10, 0xAA, 0xBB,
                          0x06, 0x00, 0xFF, 0xA1, 0x01,
                          0x0B, 0x20, 0x00, 0x06, 0x00, 0x15, 0x00, 0x25, 0xFF, 0x75, 0x08, 0x95, 0x01, 0x81, 0x02, 0xC0]
        let e = HIDBattery.batteryElement(in: HIDDescriptor.parse(d).elements)
        #expect(e?.logicalMax == 255 && e?.reportID == 0)
    }

    @Test func truncatedDescriptorDoesNotCrash() {
        for n in 0..<Descriptors.keyboardWithBattery.count {
            _ = HIDDescriptor.parse(Array(Descriptors.keyboardWithBattery.prefix(n)))
        }
        #expect(HIDDescriptor.parse([0x26, 0xFF]).elements.isEmpty)
    }
}

@Suite struct HIDBatteryValueTests {
    let battery = HIDBattery.batteryElement(in: HIDDescriptor.parse(Descriptors.batteryReport3).elements)!

    @Test func reportWithID() {
        #expect(HIDBattery.percent(report: [0x03, 57], element: battery) == 57)
        #expect(HIDBattery.percent(report: [0x03, 100, 0, 0, 0, 0, 0, 0], element: battery) == 100)
        #expect(HIDBattery.percent(report: [0x03, 0], element: battery) == 0)
    }

    @Test func wrongIDShortOrOutOfRangeIsNil() {
        #expect(HIDBattery.percent(report: [0x01, 57], element: battery) == nil)
        #expect(HIDBattery.percent(report: [0x03], element: battery) == nil)
        #expect(HIDBattery.percent(report: [], element: battery) == nil)
        #expect(HIDBattery.percent(report: [0x03, 200], element: battery) == nil)
    }

    @Test func scaledAndBitPackedFields() {
        // No report IDs: 4 padding bits, then a 4-bit battery field 0...10.
        let d: [UInt8] = [0x05, 0x06, 0xA1, 0x01, 0x75, 0x04, 0x95, 0x01, 0x81, 0x03,
                          0x09, 0x20, 0x15, 0x00, 0x25, 0x0A, 0x75, 0x04, 0x95, 0x01, 0x81, 0x02, 0xC0]
        let e = HIDBattery.batteryElement(in: HIDDescriptor.parse(d).elements)!
        #expect(e.bitOffset == 4 && e.bitSize == 4)
        #expect(HIDBattery.percent(report: [0x7F], element: e) == 70)
        #expect(HIDBattery.percent(report: [0xBF], element: e) == nil)  // 11 is outside 0...10
        #expect(HIDBattery.percent(raw: 128, min: 0, max: 255) == 50)
        #expect(HIDBattery.percent(raw: 5, min: 5, max: 5) == nil)
    }

    @Test func reportLengthCoversTheWholeReport() {
        let d = HIDDescriptor.parse(Descriptors.keyboardWithBattery)
        #expect(HIDBattery.reportLength(for: battery, in: d) == 2)
    }
}

@Suite struct HIDCandidateTests {
    let address = "AA-BB-CC-00-11-22"

    func info(transport: String = "Bluetooth", descriptor: [UInt8]? = Descriptors.keyboardWithBattery, product: String? = "Test Keys 75",
              usage: Int? = nil) -> HIDDeviceInfo {
        HIDDeviceInfo(product: product, transport: transport, vendorID: 0x05AC, productID: 0x024F, serialNumber: address,
                      primaryUsagePage: usage == nil ? nil : 0x01, primaryUsage: usage, reportDescriptor: descriptor)
    }

    @Test func bluetoothKeyboardWithBatteryFieldMatches() throws {
        let c = try #require(HIDBatteryCandidate.evaluate(info()))
        #expect(c.name == "Test Keys 75" && c.minorType == "Keyboard" && c.info.address == "AA:BB:CC:00:11:22")
        let d = c.device(level: 63, readingAtMs: 1_000)
        // The address (a Bluetooth HID device's serial number) and the vendor and product IDs go with the reading, so it joins the same
        // device's other readings (profiler, the accessory list) into one.
        #expect(d == BtDevice(addr: "AA:BB:CC:00:11:22", name: "Test Keys 75", kind: .keyboard, level: 63, readingAtMs: 1_000, src: "hid",
                              minorType: "Keyboard", vendorId: 0x05AC, productId: 0x024F))
        #expect(HIDBatteryCandidate.evaluate(info(transport: "BluetoothLowEnergy")) != nil)
        #expect(HIDBatteryCandidate.evaluate(info(transport: "Bluetooth Low Energy")) != nil)
    }

    /// Same vendor and product IDs (Apple's), no battery field: a real Apple keyboard, left to macOS.
    @Test func appleIDKeyboardWithoutBatteryFieldIsIgnored() {
        #expect(HIDBatteryCandidate.evaluate(info(descriptor: Descriptors.keyboard)) == nil)
        #expect(HIDBatteryCandidate.evaluate(info(descriptor: nil)) == nil)
        #expect(HIDBatteryCandidate.evaluate(info(descriptor: [])) == nil)
    }

    @Test func otherTransportsAreIgnored() {
        #expect(HIDBatteryCandidate.evaluate(info(transport: "USB")) == nil)
        #expect(HIDBatteryCandidate.evaluate(info(transport: "SPI")) == nil)
    }

    @Test func kindFromNameThenPrimaryUsageThenCollections() {
        #expect(HIDBatteryCandidate.evaluate(info(product: "Test Mouse"))?.minorType == "Mouse")
        #expect(HIDBatteryCandidate.evaluate(info(product: "Thing", usage: 0x02))?.minorType == "Mouse")
        #expect(HIDBatteryCandidate.evaluate(info(product: "Thing"))?.minorType == "Keyboard")  // the 0x01:0x06 collection
        let onlyBattery = HIDBatteryCandidate.evaluate(info(descriptor: Descriptors.batteryReport3, product: nil))
        #expect(onlyBattery?.minorType == nil && onlyBattery?.name == "Bluetooth device")
    }
}

@Suite struct HIDPermissionTests {
    let waiting = HIDBatteryStatus.Device(name: "Test Keys 75", minorType: "Keyboard", level: nil, readingAtMs: nil)

    @Test func noteShowsOnlyWhenADeviceWaits() {
        #expect(HIDBatteryStatus(access: .denied, devices: [waiting]).needsPermission)
        #expect(HIDBatteryStatus(access: .unknown, devices: [waiting]).waitingNames == ["Test Keys 75"])
        #expect(!HIDBatteryStatus(access: .granted, devices: [waiting]).needsPermission)
        #expect(!HIDBatteryStatus(access: .denied, devices: []).needsPermission)
        #expect(HIDBatteryStatus(access: .granted, devices: [waiting]).waitingNames.isEmpty)
    }

    @Test func promptsOnceOnlyWhenUndecided() {
        #expect(HIDAccess.step(access: .granted, alreadyPrompted: false, mayPrompt: true) == .open)
        #expect(HIDAccess.step(access: .unknown, alreadyPrompted: false, mayPrompt: true) == .prompt)
        #expect(HIDAccess.step(access: .unknown, alreadyPrompted: true, mayPrompt: true) == .wait)
        #expect(HIDAccess.step(access: .unknown, alreadyPrompted: false, mayPrompt: false) == .wait)
        #expect(HIDAccess.step(access: .denied, alreadyPrompted: false, mayPrompt: true) == .wait)
    }

    @Test func idleMonitorAddsNothingToTheRegistryReader() {
        let m = HIDBatteryMonitor()
        #expect(m.devices(nowMs: 0).isEmpty && m.status().devices.isEmpty)
    }
}

@Suite struct LowBatteryAlertTests {
    func keyboard(_ level: Int) -> BtDevice {
        BtDevice(addr: "AA:BB:CC:00:11:22", name: "Test Keys 75", kind: .other, level: level, readingAtMs: 0, src: "hid", minorType: "Keyboard")
    }

    @Test func oncePerDischargeAndRearmedTenAbove() {
        let a = LowBatteryAlerts()
        #expect(a.check([keyboard(40)]).isEmpty)
        #expect(a.check([keyboard(15)]).map(\.level) == [15])
        #expect(a.check([keyboard(12)]).isEmpty)
        #expect(a.check([]).isEmpty)  // disconnected: state kept
        #expect(a.check([keyboard(10)]).isEmpty)
        #expect(a.check([keyboard(24)]).isEmpty)
        #expect(a.check([keyboard(25)]).isEmpty)  // re-armed here
        #expect(a.check([keyboard(14)]).count == 1)
    }

    @Test func onlyKeyboardsMiceAndTrackpadsByDefault() {
        let a = LowBatteryAlerts()
        let buds = BtDevice(addr: "AA:BB:CC:00:11:33", name: "Test Buds", kind: .earbuds, level: 5, readingAtMs: 0, src: "profiler")
        let mouse = BtDevice(addr: "AA:BB:CC:00:11:44", name: "Test Mouse", level: 5, readingAtMs: 0, src: "profiler", minorType: "Mouse")
        #expect(a.check([buds, mouse]).map(\.name) == ["Test Mouse"])
        #expect(LowBatteryAlerts(enabled: false).check([keyboard(5)]).isEmpty)
        #expect(LowBatteryAlerts(threshold: 30).check([keyboard(25)]).count == 1)
    }
}
