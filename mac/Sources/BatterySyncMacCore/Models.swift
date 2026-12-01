import Foundation

/// Names match `DeviceKind` in shared/.../Protocol.kt (KEYBOARD and MOUSE from v0.1.12; an older phone guesses from the name).
/// `minorType` keeps the finer type (Keyboard, Mouse, Trackpad) for the window and the low-battery rule.
public enum DeviceKind: String, Codable, Sendable {
    case phone = "PHONE", watch = "WATCH", earbuds = "EARBUDS", headphones = "HEADPHONES"
    case speaker = "SPEAKER", car = "CAR", controller = "CONTROLLER", stylus = "STYLUS", other = "OTHER"
    /// Another Mac, relayed by the phone (section 4c); never read on this Mac.
    case laptop = "LAPTOP"
    /// Keyboards and mice (trackpads count as mice): the phone's own kinds from v0.1.12. An older phone does not know the names and
    /// guesses from the device name (ending in OTHER), so sending them is safe.
    case keyboard = "KEYBOARD", mouse = "MOUSE"
}

/// The Mac's own battery (section 1 and the `mac.battery` JSON object).
public struct MacBattery: Codable, Equatable, Sendable {
    public var level: Int
    public var charging: Bool
    public var external: Bool
    public var minutesToFull: Int?
    public var minutesToEmpty: Int?
    public var designMah: Int?
    public var fullMah: Int?
    public var healthPct: Double?
    public var cycles: Int?
    public var tempC: Double?
    public var voltageMv: Int?
    public var currentMa: Int?
    public var condition: String?
    /// Current right now (`InstantAmperage`, mA, + into the battery); `currentMa` is the averaged `Amperage`.
    public var instantCurrentMa: Int?
    /// Battery power in W, + while charging, − on battery: voltage × instant (else average) current.
    public var powerW: Double?
    /// The connected adapter's rating in W (`AdapterDetails.Watts`) and its generic name ("67W USB-C Power Adapter"); nil on battery.
    public var adapterW: Int?
    public var adapterName: String?
    /// What the whole Mac draws in W (`PowerTelemetryData.SystemLoad`), when macOS reports it.
    public var systemW: Double?

    public init(level: Int, charging: Bool, external: Bool, minutesToFull: Int? = nil, minutesToEmpty: Int? = nil,
                designMah: Int? = nil, fullMah: Int? = nil, healthPct: Double? = nil, cycles: Int? = nil,
                tempC: Double? = nil, voltageMv: Int? = nil, currentMa: Int? = nil, condition: String? = nil,
                instantCurrentMa: Int? = nil, powerW: Double? = nil, adapterW: Int? = nil, adapterName: String? = nil, systemW: Double? = nil) {
        self.level = level; self.charging = charging; self.external = external
        self.minutesToFull = minutesToFull; self.minutesToEmpty = minutesToEmpty
        self.designMah = designMah; self.fullMah = fullMah; self.healthPct = healthPct; self.cycles = cycles
        self.tempC = tempC; self.voltageMv = voltageMv; self.currentMa = currentMa; self.condition = condition
        self.instantCurrentMa = instantCurrentMa; self.powerW = powerW; self.adapterW = adapterW; self.adapterName = adapterName; self.systemW = systemW
    }
}

/// A connected Bluetooth device with a battery. Absent values mean unknown.
public struct BtDevice: Codable, Equatable, Sendable {
    public var addr: String?
    public var name: String
    public var kind: DeviceKind
    public var level: Int?
    public var left: Int?
    public var right: Int?
    public var caseLevel: Int?
    public var leftCharging: Bool?
    public var rightCharging: Bool?
    public var caseCharging: Bool?
    /// Whole-device charging, only when the source says so (macOS accessory list: Is Charging or "AC Power"); nil = unknown.
    public var charging: Bool?
    public var readingAtMs: Int64
    public var src: String
    /// Profiler's `device_minorType` (Keyboard, Mouse, ...); popover only, not exported.
    public var minorType: String?
    /// USB/Bluetooth vendor and product IDs when a source knows them; used to match the same device across sources, not exported.
    public var vendorId: Int?
    public var productId: Int?

    public init(addr: String? = nil, name: String, kind: DeviceKind = .other, level: Int? = nil, left: Int? = nil,
                right: Int? = nil, caseLevel: Int? = nil, leftCharging: Bool? = nil, rightCharging: Bool? = nil,
                caseCharging: Bool? = nil, readingAtMs: Int64, src: String, minorType: String? = nil,
                charging: Bool? = nil, vendorId: Int? = nil, productId: Int? = nil) {
        self.charging = charging; self.vendorId = vendorId; self.productId = productId
        self.addr = addr; self.name = name; self.kind = kind; self.level = level; self.left = left
        self.right = right; self.caseLevel = caseLevel; self.leftCharging = leftCharging
        self.rightCharging = rightCharging; self.caseCharging = caseCharging
        self.readingAtMs = readingAtMs; self.src = src; self.minorType = minorType
    }

    /// The part levels that exist, for the popover.
    public var hasParts: Bool { left != nil || right != nil || caseLevel != nil }

    enum CodingKeys: String, CodingKey {
        case addr, name, kind, level, left, right
        case caseLevel = "case"
        case leftCharging, rightCharging, caseCharging, charging, readingAtMs, src
        case vendorId = "vid", productId = "pid"
    }
    // minorType is deliberately not coded. vendorId and productId go out as vid and pid (when known) so the phone can relay them
    // and another Mac can match the same device without an address.
}

public struct MacIdentity: Equatable, Sendable {
    public var id: String
    public var name: String
    public var model: String
    public init(id: String, name: String, model: String) { self.id = id; self.name = name; self.model = model }
}

/// The JSON v1 document of section 4.
public struct SnapshotDocument: Codable, Equatable, Sendable {
    public struct Mac: Codable, Equatable, Sendable {
        public var id: String
        public var name: String
        public var model: String?
        public var battery: MacBattery?
    }
    public var v: Int = 1
    public var mac: Mac
    public var devices: [BtDevice]

    public init(identity: MacIdentity, battery: MacBattery?, devices: [BtDevice]) {
        mac = Mac(id: identity.id, name: identity.name, model: identity.model.isEmpty ? nil : identity.model, battery: battery)
        self.devices = devices
    }

    public func jsonData() throws -> Data {
        let enc = JSONEncoder()
        enc.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return try enc.encode(self)
    }

    public func prettyJSON() throws -> String {
        let enc = JSONEncoder()
        enc.outputFormatting = [.sortedKeys, .withoutEscapingSlashes, .prettyPrinted]
        return String(decoding: try enc.encode(self), as: UTF8.self)
    }
}

/// Bluetooth addresses as `AA:BB:CC:DD:EE:FF`; nil when the input is not 6 bytes.
public func normalizeAddress(_ raw: String?) -> String? {
    guard let raw else { return nil }
    let hex = raw.uppercased().filter { $0.isHexDigit }
    guard hex.count == 12 else { return nil }
    let chars = Array(hex)
    return stride(from: 0, to: 12, by: 2).map { String(chars[$0..<$0 + 2]) }.joined(separator: ":")
}
