import Foundation
import IOKit.ps

// macOS's own list of accessory batteries (Bluetooth menu, Control Center Batteries, `pmset -g accps`): entries of Type
// "Accessory Source". The public IOPSCopyPowerSourcesInfo() returns only the internal battery on current macOS; the accessories
// come from the IOKit SPI IOPSCopyPowerSourcesByType (resolved with dlsym, so a missing symbol just means no accessories).
// This is also how a device whose battery another tool publishes to macOS (a helper that reads it itself) becomes visible here.
// The "Accessory Identifier" key can hold a Bluetooth address, so it is never read, stored or logged.

public enum AccessoryBatteries {
    /// IOPSCopyPowerSourcesByType argument: 0 all, 1 internal, 4 accessories only.
    static let accessoryType: Int32 = 4

    /// One "Accessory Source" description as a device; nil for any other type or an entry without a usable level.
    /// Charging is reported only when macOS says so: Is Charging true, or Power Source State "AC Power". Otherwise unknown (nil).
    public static func device(from d: [String: Any], nowMs: Int64) -> BtDevice? {
        guard d["Type"] as? String == "Accessory Source" else { return nil }
        if let present = d["Is Present"] as? NSNumber, !present.boolValue { return nil }
        guard let name = (d["Name"] as? String)?.trimmingCharacters(in: .whitespaces), !name.isEmpty,
              let cur = (d["Current Capacity"] as? NSNumber)?.intValue else { return nil }
        let max = (d["Max Capacity"] as? NSNumber)?.intValue ?? 100
        guard max > 0, cur >= 0 else { return nil }
        let level = Swift.min(100, Int((Double(cur) * 100 / Double(max)).rounded()))
        let category = (d["Accessory Category"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        let isCharging = (d["Is Charging"] as? NSNumber)?.boolValue == true
        let onAC = d["Power Source State"] as? String == "AC Power"
        return BtDevice(name: name, kind: KindMapper.kind(minorType: category, name: name, hasLeftRight: false), level: level,
                        readingAtMs: nowMs, src: "accessory", minorType: category,
                        charging: (isCharging || onAC) ? true : nil,
                        vendorId: (d["Vendor ID"] as? NSNumber)?.intValue, productId: (d["Product ID"] as? NSNumber)?.intValue)
    }

    public static func devices(from descriptions: [[String: Any]], nowMs: Int64) -> [BtDevice] {
        descriptions.compactMap { device(from: $0, nowMs: nowMs) }.sorted { $0.name < $1.name }
    }

    private typealias ByTypeFn = @convention(c) (Int32) -> Unmanaged<CFTypeRef>?

    /// The accessory descriptions from macOS; empty when the SPI is missing or there are none.
    public static func read(now: Date = Date()) -> [BtDevice] {
        guard let handle = dlopen("/System/Library/Frameworks/IOKit.framework/IOKit", RTLD_LAZY),
              let sym = dlsym(handle, "IOPSCopyPowerSourcesByType") else { return [] }
        let byType = unsafeBitCast(sym, to: ByTypeFn.self)
        guard let info = byType(accessoryType)?.takeRetainedValue(),
              let list = IOPSCopyPowerSourcesList(info)?.takeRetainedValue() as? [CFTypeRef] else { return [] }
        let descriptions = list.compactMap { IOPSGetPowerSourceDescription(info, $0)?.takeUnretainedValue() as? [String: Any] }
        return devices(from: descriptions, nowMs: Int64(now.timeIntervalSince1970 * 1000))
    }
}

public struct AccessoryDeviceReader: BatteryDeviceReader {
    public init() {}
    public var name: String { "accessory" }
    public func read() -> [BtDevice] { AccessoryBatteries.read() }
}
