import Foundation

/// The phone's accessory-low rule (shared `AccessoryLow` in QuietHours.kt): one alert per discharge at or under the threshold,
/// re-armed once the level is `rearmPoints` above it or the device charges.
public enum AccessoryLowRule {
    public static let rearmPoints = 10
    /// The phone's `DisplayRules.DEFAULT_LOW_LEVEL`.
    public static let defaultThreshold = 15

    public static func shouldFire(level: Int, charging: Bool, threshold: Int, armed: Bool) -> Bool {
        armed && !charging && level <= threshold
    }

    public static func nextArmed(level: Int, charging: Bool, threshold: Int, armed: Bool, fired: Bool) -> Bool {
        if fired { return false }
        if charging || level >= threshold + rearmPoints { return true }
        return armed
    }
}

/// Low-battery alerts for the devices the Mac reads. On by default for keyboards, mice and trackpads (the phone already alerts
/// for the accessories it sees itself); `enabled` can switch them all off.
public final class LowBatteryAlerts {
    public var threshold: Int
    public var enabled: Bool
    private var armed: [String: Bool] = [:]

    public init(threshold: Int = AccessoryLowRule.defaultThreshold, enabled: Bool = true) {
        self.threshold = threshold; self.enabled = enabled
    }

    public static func alertsByDefault(_ d: BtDevice) -> Bool {
        ["keyboard", "mouse", "trackpad"].contains((d.minorType ?? "").lowercased())
    }

    /// The devices to alert for now, given the latest readings. A device that is missing keeps its state.
    public func check(_ devices: [BtDevice]) -> [BtDevice] {
        guard enabled else { return [] }
        var fire: [BtDevice] = []
        for d in devices where Self.alertsByDefault(d) {
            guard let level = d.level else { continue }
            let key = d.addr ?? d.name
            let charging = [d.charging, d.leftCharging, d.rightCharging, d.caseCharging].contains(true)
            let wasArmed = armed[key] ?? true
            let fired = AccessoryLowRule.shouldFire(level: level, charging: charging, threshold: threshold, armed: wasArmed)
            armed[key] = AccessoryLowRule.nextArmed(level: level, charging: charging, threshold: threshold, armed: wasArmed, fired: fired)
            if fired { fire.append(d) }
        }
        return fire
    }
}
