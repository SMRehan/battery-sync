import Foundation
import IOKit.hid
import Testing
@testable import BatterySyncMacCore

/// A manager that behaves like macOS 26: everything must be configured before `activate`; a call after it is a violation (the real
/// one asserts "Device has already been activated/cancelled" and kills the app).
final class FakeHIDManager: HIDManagerCalls {
    private(set) var calls: [String] = []
    private(set) var violations: [String] = []
    private var active = false

    private func record(_ name: String) {
        calls.append(name)
        if active { violations.append(name) }
    }

    func setDeviceMatching(transports: [String]) { record("setDeviceMatching") }
    func registerDeviceCallbacks(matched: @escaping (IOHIDDevice) -> Void, removed: @escaping (IOHIDDevice) -> Void) { record("registerDeviceCallbacks") }
    func registerInputValueCallback(usagePage: Int, usage: Int, handler: @escaping (IOHIDValue) -> Void) {
        record("registerInputValueCallback(\(usagePage),\(usage))")
    }
    func setDispatchQueue(_ queue: DispatchQueue) { record("setDispatchQueue") }
    func activate() { record("activate"); active = true }
}

@Suite struct HIDManagerOrderTests {
    @Test func everythingIsRegisteredBeforeTheManagerIsActivated() {
        let m = FakeHIDManager()
        HIDManagerSetup.configure(m, queue: DispatchQueue(label: "test"), matched: { _ in }, removed: { _ in }, valueArrived: { _ in })
        #expect(m.violations.isEmpty, "calls after activate: \(m.violations)")
        #expect(m.calls.last == "activate")
        // The battery value (usage page 0x06, usage 0x20) is registered once, on the manager.
        #expect(m.calls.filter { $0.hasPrefix("registerInputValueCallback") } == ["registerInputValueCallback(6,32)"])
        #expect(m.calls.firstIndex(of: "registerDeviceCallbacks")! < m.calls.firstIndex(of: "activate")!)
        #expect(m.calls.firstIndex(of: "setDispatchQueue")! < m.calls.firstIndex(of: "activate")!)
    }

    @Test func theTransportsAreBluetoothOnly() {
        #expect(HIDManagerSetup.transports.contains(kIOHIDTransportBluetoothValue) && !HIDManagerSetup.transports.contains(kIOHIDTransportUSBValue))
    }

    /// The crash: a per-device register call made from the matching callback, which runs inside `IOHIDManagerActivate`, on a device
    /// that is already active. It needs a live device to trigger, so this guards the source: the monitor makes no per-device
    /// register, schedule, activate or matching calls (the manager does it all, before activation).
    @Test func theMonitorNeverRegistersOnADeviceItself() throws {
        var url = URL(fileURLWithPath: #filePath)
        for _ in 0..<3 { url.deleteLastPathComponent() }  // mac/Tests/BatterySyncMacCoreTests/<file> -> mac
        let source = try String(contentsOf: url.appendingPathComponent("Sources/BatterySyncMacCore/HIDBatteryReader.swift"), encoding: .utf8)
        // Code only: the explanation above `HIDManagerCalls` names the call on purpose.
        let code = source.split(separator: "\n").filter { !$0.trimmingCharacters(in: .whitespaces).hasPrefix("//") }.joined(separator: "\n")
        for forbidden in ["IOHIDDeviceRegisterInputValueCallback", "IOHIDDeviceRegisterInputReportCallback", "IOHIDDeviceRegisterRemovalCallback",
                          "IOHIDDeviceSetInputValueMatching", "IOHIDDeviceSetDispatchQueue", "IOHIDDeviceScheduleWithRunLoop", "IOHIDDeviceActivate"] {
            #expect(!code.contains(forbidden), "\(forbidden) on an already active device asserts on macOS 26")
        }
        #expect(code.contains("IOHIDManagerRegisterInputValueCallback"))
    }
}
