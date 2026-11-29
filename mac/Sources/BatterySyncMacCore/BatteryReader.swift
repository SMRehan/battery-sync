import Foundation
import IOKit
import IOKit.ps

/// Reads the Mac's battery from the `AppleSmartBattery` IORegistry entry.
public enum MacBatteryReader {
    /// Current reading, or nil on a Mac without a battery.
    public static func read() -> MacBattery? {
        let service = IOServiceGetMatchingService(kIOMainPortDefault, IOServiceMatching("AppleSmartBattery"))
        guard service != 0 else { return nil }
        defer { IOObjectRelease(service) }
        var props: Unmanaged<CFMutableDictionary>?
        guard IORegistryEntryCreateCFProperties(service, &props, kCFAllocatorDefault, 0) == KERN_SUCCESS,
              let dict = props?.takeRetainedValue() as? [String: Any] else { return nil }
        return parse(dict, powerSourceHealth: powerSourceHealth())
    }

    /// `BatteryHealth` string from IOPowerSources ("Good", "Fair", "Poor"), if present.
    static func powerSourceHealth() -> String? {
        guard let info = IOPSCopyPowerSourcesInfo()?.takeRetainedValue(),
              let list = IOPSCopyPowerSourcesList(info)?.takeRetainedValue() as? [CFTypeRef] else { return nil }
        for ps in list {
            if let d = IOPSGetPowerSourceDescription(info, ps)?.takeUnretainedValue() as? [String: Any],
               let h = d["BatteryHealth"] as? String { return h }
        }
        return nil
    }

    /// Signed integer from an IORegistry number (signed values come back as two's complement unsigned).
    static func int(_ v: Any?) -> Int? {
        guard let n = v as? NSNumber else { return nil }
        if CFGetTypeID(n) == CFBooleanGetTypeID() { return n.boolValue ? 1 : 0 }
        return Int(Int64(bitPattern: n.uint64Value))
    }

    static func bool(_ v: Any?) -> Bool? {
        guard let n = v as? NSNumber else { return nil }
        return n.boolValue
    }

    /// Pure parsing of the registry dictionary (tested with fixtures).
    static func parse(_ d: [String: Any], powerSourceHealth: String? = nil) -> MacBattery? {
        if let installed = bool(d["BatteryInstalled"]), !installed { return nil }
        let data = d["BatteryData"] as? [String: Any] ?? [:]
        func pick(_ key: String) -> Any? { d[key] ?? data[key] }

        // Apple silicon: CurrentCapacity / MaxCapacity are percent (MaxCapacity == 100).
        // Intel: both are mAh, so derive the percentage.
        guard let cur = int(pick("CurrentCapacity")), let max = int(pick("MaxCapacity")), max > 0 else { return nil }
        let level = max == 100 ? cur : Int((Double(cur) / Double(max) * 100).rounded())

        let design = int(pick("DesignCapacity"))
        let full = int(pick("AppleRawMaxCapacity")) ?? int(pick("NominalChargeCapacity")) ?? int(pick("FullChargeCapacity"))
        var health: Double?
        if let design, let full, design > 0 { health = (Double(full) / Double(design) * 1000).rounded() / 10 }

        let charging = bool(d["IsCharging"]) ?? false
        let external = bool(d["ExternalConnected"]) ?? false

        func minutes(_ keys: [String]) -> Int? {
            for k in keys { if let m = int(pick(k)), m != 65535, m >= 0 { return m } }
            return nil
        }
        let timeRemaining = minutes(["TimeRemaining"])
        let toFull = charging ? (timeRemaining ?? minutes(["AvgTimeToFull"])) : nil
        let toEmpty = (!charging && !external) ? (timeRemaining ?? minutes(["AvgTimeToEmpty"])) : nil

        var temp: Double?
        if let t = int(d["Temperature"] ?? d["VirtualTemperature"] ?? data["Temperature"]) { temp = Double(t) / 100 }

        var condition = "Normal"
        if let h = d["BatteryHealthCondition"] as? String, !h.isEmpty { condition = h }
        else if let failure = int(d["PermanentFailureStatus"]), failure != 0 { condition = "Service recommended" }
        else if let h = powerSourceHealth, h != "Good" { condition = h }

        let voltage = int(d["Voltage"] ?? d["AppleRawBatteryVoltage"])
        let average = int(d["Amperage"] ?? d["InstantAmperage"])
        let instant = int(d["InstantAmperage"])
        var power: Double?
        if let v = voltage, let i = instant ?? average { power = (Double(v) * Double(i) / 1e5).rounded() / 10 }
        // AdapterDetails also carries a serial number: only the rating and the generic name are kept.
        let adapter = external ? d["AdapterDetails"] as? [String: Any] : nil
        let adapterW = int(adapter?["Watts"]).flatMap { $0 > 0 ? $0 : nil }
        let adapterName = (adapter?["Name"] as? String)?.trimmingCharacters(in: .whitespaces).nilIfEmpty
        let telemetry = d["PowerTelemetryData"] as? [String: Any]
        let systemW = int(telemetry?["SystemLoad"]).flatMap { $0 > 0 ? (Double($0) / 100).rounded() / 10 : nil }

        return MacBattery(
            level: Swift.min(100, Swift.max(0, level)), charging: charging, external: external,
            minutesToFull: toFull, minutesToEmpty: toEmpty, designMah: design, fullMah: full, healthPct: health,
            cycles: int(pick("CycleCount")), tempC: temp.map { ($0 * 10).rounded() / 10 },
            voltageMv: voltage, currentMa: average, condition: condition,
            instantCurrentMa: instant, powerW: power, adapterW: adapterW, adapterName: adapterName, systemW: systemW)
    }
}

extension String {
    var nilIfEmpty: String? { isEmpty ? nil : self }
}
