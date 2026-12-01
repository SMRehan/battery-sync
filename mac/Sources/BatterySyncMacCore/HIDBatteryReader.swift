import Foundation
import IOKit
import IOKit.hid
import os

// Generic Bluetooth HID battery reader (docs/mac-companion.md section 1, source 4).
//
// Some keyboards and mice declare a Battery Strength field in their HID report descriptor (Usage Page 0x06 Generic Device
// Controls, Usage 0x20) but macOS never shows it: not in the Bluetooth menu, the Batteries widget, `ioreg` BatteryPercent or
// IOBluetooth. Keychron's K-series over Bluetooth Classic is the known case. This reader finds such devices by the descriptor
// itself (never by vendor or product ID: some of these keyboards reuse Apple's IDs), opens them without seizing them, asks for
// the battery report and listens for the ones the device sends by itself. Opening a keyboard needs the Input Monitoring
// permission; without it the devices are still found (the descriptor is public in the IORegistry) and reported as waiting for
// the permission.

// MARK: - Report descriptor parsing (pure)

/// One field of a HID report: what it means, its range and where it sits.
public struct HIDElementInfo: Equatable, Sendable {
    public enum ReportType: String, Sendable { case input, output, feature }

    public var usagePage: Int
    public var usage: Int
    public var logicalMin: Int
    public var logicalMax: Int
    /// 0 when the device uses no report IDs.
    public var reportID: Int
    public var reportType: ReportType
    /// Bit position after the report ID byte; nil for elements that came from IOKit rather than the descriptor.
    public var bitOffset: Int?
    public var bitSize: Int
    /// Variable (a value) rather than array (an index into the usages).
    public var isVariable: Bool

    public init(usagePage: Int, usage: Int, logicalMin: Int, logicalMax: Int, reportID: Int, reportType: ReportType = .input,
                bitOffset: Int? = nil, bitSize: Int = 8, isVariable: Bool = true) {
        self.usagePage = usagePage; self.usage = usage; self.logicalMin = logicalMin; self.logicalMax = logicalMax
        self.reportID = reportID; self.reportType = reportType; self.bitOffset = bitOffset; self.bitSize = bitSize
        self.isVariable = isVariable
    }
}

public struct HIDUsagePair: Hashable, Sendable {
    public var page: Int, usage: Int
    public init(page: Int, usage: Int) { self.page = page; self.usage = usage }
}

/// The fields and top-level collections of a report descriptor.
public struct HIDDescriptor: Equatable, Sendable {
    public var elements: [HIDElementInfo] = []
    /// Usages of the application collections, in order (Generic Desktop Keyboard = 0x01:0x06, Mouse = 0x01:0x02).
    public var applications: [HIDUsagePair] = []

    /// Parses the short items of a HID 1.11 report descriptor. Long items are skipped; constant (padding) fields only move
    /// the bit position. Malformed input yields what was parsed up to that point.
    public static func parse(_ bytes: [UInt8]) -> HIDDescriptor {
        struct Globals { var page = 0, logMin = 0, logMax = 0, size = 0, count = 0, reportID = 0 }
        var out = HIDDescriptor()
        var g = Globals()
        var stack: [Globals] = []
        var usages: [Int] = []          // local usages, extended (page << 16 | usage) when the item had 4 bytes
        var usageMin: Int?, usageMax: Int?
        var offsets: [String: Int] = [:]  // "type/reportID" -> next bit
        var i = 0

        func fullUsage(_ u: Int) -> HIDUsagePair {
            u > 0xFFFF ? HIDUsagePair(page: (u >> 16) & 0xFFFF, usage: u & 0xFFFF) : HIDUsagePair(page: g.page, usage: u)
        }
        func clearLocals() { usages = []; usageMin = nil; usageMax = nil }

        while i < bytes.count {
            let prefix = bytes[i]
            if prefix == 0xFE {  // long item: FE, size, tag, data
                guard i + 1 < bytes.count else { break }
                i += 3 + Int(bytes[i + 1])
                continue
            }
            let sizeCode = Int(prefix & 0x03)
            let size = sizeCode == 3 ? 4 : sizeCode
            let type = Int((prefix >> 2) & 0x03)
            let tag = Int((prefix >> 4) & 0x0F)
            guard i + 1 + size <= bytes.count else { break }
            var unsigned = 0
            for k in 0..<size { unsigned |= Int(bytes[i + 1 + k]) << (8 * k) }
            let signed: Int = {
                switch size {
                case 1: return Int(Int8(truncatingIfNeeded: unsigned))
                case 2: return Int(Int16(truncatingIfNeeded: unsigned))
                case 4: return Int(Int32(truncatingIfNeeded: unsigned))
                default: return 0
                }
            }()
            i += 1 + size

            switch (type, tag) {
            // Main items
            case (0, 8), (0, 9), (0, 11):
                let reportType: HIDElementInfo.ReportType = tag == 8 ? .input : tag == 9 ? .output : .feature
                let key = "\(reportType.rawValue)/\(g.reportID)"
                var bit = offsets[key] ?? 0
                let constant = unsigned & 0x01 != 0
                let variable = unsigned & 0x02 != 0
                // A logical maximum that reads negative with a non-negative minimum was meant as unsigned (a common quirk).
                var logMax = g.logMax
                if g.logMin >= 0, logMax < 0, g.size > 0, g.size < 32 { logMax &= (1 << g.size) - 1 }
                for field in 0..<max(0, g.count) {
                    if !constant {
                        let u: Int?
                        if !usages.isEmpty {
                            u = usages[min(field, usages.count - 1)]
                        } else if let lo = usageMin, let hi = usageMax {
                            u = min(lo + field, hi)
                        } else {
                            u = nil
                        }
                        if let u, variable || field == 0 {
                            let p = fullUsage(u)
                            out.elements.append(HIDElementInfo(usagePage: p.page, usage: p.usage, logicalMin: g.logMin,
                                                               logicalMax: logMax, reportID: g.reportID, reportType: reportType,
                                                               bitOffset: bit, bitSize: g.size, isVariable: variable))
                        }
                    }
                    bit += g.size
                }
                offsets[key] = bit
                clearLocals()
            case (0, 10):  // Collection
                if unsigned == 0x01, let u = usages.first { out.applications.append(fullUsage(u)) }
                clearLocals()
            case (0, 12):  // End Collection
                clearLocals()
            // Global items
            case (1, 0): g.page = unsigned
            case (1, 1): g.logMin = signed
            case (1, 2): g.logMax = signed
            case (1, 7): g.size = unsigned
            case (1, 8): g.reportID = unsigned
            case (1, 9): g.count = unsigned
            case (1, 10): stack.append(g)
            case (1, 11): if let top = stack.popLast() { g = top }
            // Local items
            case (2, 0): usages.append(unsigned)
            case (2, 1): usageMin = unsigned
            case (2, 2): usageMax = unsigned
            default: break
            }
        }
        return out
    }
}

// MARK: - Battery matching and value parsing (pure)

public enum HIDBattery {
    /// Generic Device Controls page, Battery Strength usage.
    public static let usagePage = 0x06
    public static let usage = 0x20

    /// The battery field among `elements`: Battery Strength, a variable with a usable range of at most 32 bits; an input field
    /// first (the device can send it by itself), else a feature field.
    public static func batteryElement(in elements: [HIDElementInfo]) -> HIDElementInfo? {
        let usable = elements.filter {
            $0.usagePage == usagePage && $0.usage == usage && $0.isVariable && $0.logicalMax > $0.logicalMin
                && (1...32).contains($0.bitSize) && $0.reportType != .output
        }
        return usable.first { $0.reportType == .input } ?? usable.first
    }

    /// A raw value scaled to 0...100 by the element's logical range; nil when it falls outside the range.
    public static func percent(raw: Int, min lo: Int, max hi: Int) -> Int? {
        guard hi > lo, (lo...hi).contains(raw) else { return nil }
        if lo == 0, hi == 100 { return raw }
        return Int((Double(raw - lo) * 100 / Double(hi - lo)).rounded())
    }

    /// The element's value in a report as macOS returns it (`IOHIDDeviceGetReport` and input report callbacks): the report ID
    /// first when the device uses IDs, then the fields little-endian. Nil when the report is for another ID or too short.
    public static func rawValue(in report: [UInt8], element: HIDElementInfo) -> Int? {
        guard let offset = element.bitOffset, (1...32).contains(element.bitSize) else { return nil }
        var data = report[...]
        if element.reportID != 0 {
            guard data.first == UInt8(truncatingIfNeeded: element.reportID) else { return nil }
            data = data.dropFirst()
        }
        let bytes = Array(data)
        guard offset + element.bitSize <= bytes.count * 8 else { return nil }
        var v = 0
        for k in 0..<element.bitSize {
            let bit = offset + k
            if bytes[bit / 8] & (1 << UInt8(bit % 8)) != 0 { v |= 1 << k }
        }
        if element.logicalMin < 0, element.bitSize < 64, v & (1 << (element.bitSize - 1)) != 0 { v -= 1 << element.bitSize }
        return v
    }

    /// The level in a report, 0...100.
    public static func percent(report: [UInt8], element: HIDElementInfo) -> Int? {
        rawValue(in: report, element: element).flatMap { percent(raw: $0, min: element.logicalMin, max: element.logicalMax) }
    }

    /// Bytes to ask for when reading the element's report: its last field's end, plus the report ID byte.
    public static func reportLength(for element: HIDElementInfo, in descriptor: HIDDescriptor) -> Int {
        let bits = descriptor.elements.filter { $0.reportID == element.reportID && $0.reportType == element.reportType }
            .compactMap { e in e.bitOffset.map { $0 + e.bitSize } }.max() ?? ((element.bitOffset ?? 0) + element.bitSize)
        return (bits + 7) / 8 + (element.reportID != 0 ? 1 : 0)
    }
}

/// What the IORegistry says about one HID device (`IOHIDDeviceGetProperty`), enough to decide and to name it.
public struct HIDDeviceInfo: Equatable, Sendable {
    public var product: String?
    public var transport: String?
    public var vendorID: Int?
    public var productID: Int?
    /// `SerialNumber`, which is the Bluetooth address on Bluetooth HID devices.
    public var serialNumber: String?
    public var deviceAddress: String?
    public var primaryUsagePage: Int?
    public var primaryUsage: Int?
    public var reportDescriptor: [UInt8]?

    public init(product: String? = nil, transport: String? = nil, vendorID: Int? = nil, productID: Int? = nil,
                serialNumber: String? = nil, deviceAddress: String? = nil, primaryUsagePage: Int? = nil, primaryUsage: Int? = nil,
                reportDescriptor: [UInt8]? = nil) {
        self.product = product; self.transport = transport; self.vendorID = vendorID; self.productID = productID
        self.serialNumber = serialNumber; self.deviceAddress = deviceAddress
        self.primaryUsagePage = primaryUsagePage; self.primaryUsage = primaryUsage; self.reportDescriptor = reportDescriptor
    }

    /// Bluetooth Classic or LE ("Bluetooth", "BluetoothLowEnergy", "Bluetooth Low Energy").
    public var isBluetooth: Bool {
        (transport ?? "").lowercased().replacingOccurrences(of: " ", with: "").hasPrefix("bluetooth")
    }

    public var address: String? { normalizeAddress(deviceAddress) ?? normalizeAddress(serialNumber) }
}

/// A Bluetooth HID device whose descriptor declares a battery field.
public struct HIDBatteryCandidate: Equatable, Sendable {
    public var info: HIDDeviceInfo
    public var descriptor: HIDDescriptor
    public var element: HIDElementInfo

    /// Matches on the descriptor's battery element and the Bluetooth transport only. Vendor and product IDs play no part:
    /// the Keychron K6 reports Apple's IDs, and an Apple keyboard with those IDs but no battery field must not match.
    public static func evaluate(_ info: HIDDeviceInfo) -> HIDBatteryCandidate? {
        guard info.isBluetooth, let bytes = info.reportDescriptor, !bytes.isEmpty else { return nil }
        let d = HIDDescriptor.parse(bytes)
        guard let e = HIDBattery.batteryElement(in: d.elements) else { return nil }
        return HIDBatteryCandidate(info: info, descriptor: d, element: e)
    }

    public var name: String {
        let p = (info.product ?? "").trimmingCharacters(in: .whitespaces)
        return p.isEmpty ? (minorType.map { "Bluetooth \($0.lowercased())" } ?? "Bluetooth device") : p
    }

    /// "Keyboard" / "Mouse" / "Trackpad" for the status window and the low-battery rule: the name first (mice often carry a
    /// keyboard interface for extra buttons), then the primary usage, then the descriptor's application collections.
    public var minorType: String? {
        let n = (info.product ?? "").lowercased()
        if n.contains("keyboard") { return "Keyboard" }
        if n.contains("trackpad") { return "Trackpad" }
        if n.contains("mouse") { return "Mouse" }
        func type(_ p: HIDUsagePair) -> String? {
            guard p.page == 0x01 else { return nil }
            switch p.usage {
            case 0x06, 0x07: return "Keyboard"
            case 0x02, 0x01: return "Mouse"
            default: return nil
            }
        }
        if let page = info.primaryUsagePage, let usage = info.primaryUsage, let t = type(HIDUsagePair(page: page, usage: usage)) { return t }
        return descriptor.applications.lazy.compactMap(type).first
    }

    public func device(level: Int, readingAtMs: Int64) -> BtDevice {
        // The address is the HID device's own (for Bluetooth devices its SerialNumber is the address), with the vendor and product IDs
        // so that this reading and the same device's other readings (profiler, accessory list) join into one.
        BtDevice(addr: info.address, name: name, kind: KindMapper.kind(minorType: minorType, name: name, hasLeftRight: false), level: level,
                 readingAtMs: readingAtMs, src: "hid", minorType: minorType, vendorId: info.vendorID, productId: info.productID)
    }
}

// MARK: - Input Monitoring permission

public enum HIDAccess: String, Sendable {
    case granted, denied, unknown

    public static func current() -> HIDAccess {
        switch IOHIDCheckAccess(kIOHIDRequestTypeListenEvent) {
        case kIOHIDAccessTypeGranted: return .granted
        case kIOHIDAccessTypeDenied: return .denied
        default: return .unknown
        }
    }

    /// Shows the system prompt the first time and lists the app under Input Monitoring. Returns whether access is granted now.
    @discardableResult public static func request() -> Bool { IOHIDRequestAccess(kIOHIDRequestTypeListenEvent) }

    public enum Step: Equatable, Sendable { case open, prompt, wait }

    /// What to do with a battery device that is not open yet: open it when allowed, show the system prompt once when the user
    /// has not decided, otherwise wait (the status window explains why).
    public static func step(access: HIDAccess, alreadyPrompted: Bool, mayPrompt: Bool) -> Step {
        switch access {
        case .granted: return .open
        case .unknown where mayPrompt && !alreadyPrompted: return .prompt
        default: return .wait
        }
    }

    /// System Settings › Privacy & Security › Input Monitoring.
    public static let settingsURL = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_ListenEvent")!
}

/// What the status window shows about the HID battery reader.
public struct HIDBatteryStatus: Equatable, Sendable {
    public struct Device: Equatable, Sendable {
        public var name: String
        public var minorType: String?
        public var level: Int?
        public var readingAtMs: Int64?
        public var addr: String? = nil
    }
    public var access: HIDAccess
    public var devices: [Device]

    public init(access: HIDAccess, devices: [Device]) { self.access = access; self.devices = devices }

    /// A connected device has a battery field the app cannot read until Input Monitoring is allowed.
    public var needsPermission: Bool { access != .granted && !devices.isEmpty }
    public var waitingNames: [String] { needsPermission ? devices.map(\.name) : [] }

    /// Without the devices whose battery another source already reads (a helper that publishes it to macOS, the system's own
    /// lists): the Input Monitoring card is only for devices nothing else covers. Matched by address, else by name; never by
    /// vendor and product ID (some keyboards report Apple's).
    public func excluding(coveredBy others: [BtDevice]) -> HIDBatteryStatus {
        let covered = others.filter { $0.src != "hid" && $0.level != nil }
        func norm(_ s: String) -> String { s.trimmingCharacters(in: .whitespaces).lowercased() }
        let kept = devices.filter { d in
            !covered.contains { o in
                if let a = normalizeAddress(d.addr), let b = normalizeAddress(o.addr) { return a == b }
                return norm(o.name) == norm(d.name)
            }
        }
        return HIDBatteryStatus(access: access, devices: kept)
    }
}

// MARK: - Manager setup (the order IOKit requires)

/// The calls the monitor makes on its IOHIDManager, behind a protocol so the order can be tested without a device.
///
/// IOHIDManager.h: "All calls to 'Register' functions should be done before activation". Activating the manager hands over the
/// devices that are already connected, in the same call, and those devices are already active: on macOS 26
/// IOHIDDeviceRegisterInputValueCallback on one of them asserts ("Device has already been activated/cancelled") and the app dies at
/// every start once Input Monitoring is granted. So the input value callback is registered once, on the manager, before activation,
/// and the monitor makes no per-device register, schedule or activate calls.
protocol HIDManagerCalls: AnyObject {
    func setDeviceMatching(transports: [String])
    func registerDeviceCallbacks(matched: @escaping (IOHIDDevice) -> Void, removed: @escaping (IOHIDDevice) -> Void)
    /// Values of one usage from every device of the manager, whatever opened it.
    func registerInputValueCallback(usagePage: Int, usage: Int, handler: @escaping (IOHIDValue) -> Void)
    func setDispatchQueue(_ queue: DispatchQueue)
    func activate()
}

enum HIDManagerSetup {
    static let transports = [kIOHIDTransportBluetoothValue, kIOHIDTransportBluetoothLowEnergyValue, "Bluetooth Low Energy"]

    /// Every setting and every callback first, `activate()` last.
    static func configure(_ m: HIDManagerCalls, queue: DispatchQueue, matched: @escaping (IOHIDDevice) -> Void, removed: @escaping (IOHIDDevice) -> Void,
                          valueArrived: @escaping (IOHIDValue) -> Void) {
        m.setDeviceMatching(transports: transports)
        m.registerDeviceCallbacks(matched: matched, removed: removed)
        m.registerInputValueCallback(usagePage: HIDBattery.usagePage, usage: HIDBattery.usage, handler: valueArrived)
        m.setDispatchQueue(queue)
        m.activate()  // enumeration works without Input Monitoring; only opening a device needs it
    }
}

/// The real IOHIDManager.
final class LiveHIDManager: HIDManagerCalls {
    let manager = IOHIDManagerCreate(kCFAllocatorDefault, IOOptionBits(kIOHIDOptionsTypeNone))
    private var matched: ((IOHIDDevice) -> Void)?
    private var removed: ((IOHIDDevice) -> Void)?
    private var value: ((IOHIDValue) -> Void)?
    private var context: UnsafeMutableRawPointer { Unmanaged.passUnretained(self).toOpaque() }

    func setDeviceMatching(transports: [String]) {
        IOHIDManagerSetDeviceMatchingMultiple(manager, transports.map { [kIOHIDTransportKey: $0] } as CFArray)
    }

    func registerDeviceCallbacks(matched: @escaping (IOHIDDevice) -> Void, removed: @escaping (IOHIDDevice) -> Void) {
        self.matched = matched; self.removed = removed
        IOHIDManagerRegisterDeviceMatchingCallback(manager, { ctx, _, _, device in
            guard let ctx else { return }
            Unmanaged<LiveHIDManager>.fromOpaque(ctx).takeUnretainedValue().matched?(device)
        }, context)
        IOHIDManagerRegisterDeviceRemovalCallback(manager, { ctx, _, _, device in
            guard let ctx else { return }
            Unmanaged<LiveHIDManager>.fromOpaque(ctx).takeUnretainedValue().removed?(device)
        }, context)
    }

    func registerInputValueCallback(usagePage: Int, usage: Int, handler: @escaping (IOHIDValue) -> Void) {
        value = handler
        // Only this one usage reaches the app: no other input from a keyboard or mouse is delivered to it.
        IOHIDManagerSetInputValueMatching(manager, [kIOHIDElementUsagePageKey: usagePage, kIOHIDElementUsageKey: usage] as CFDictionary)
        IOHIDManagerRegisterInputValueCallback(manager, { ctx, _, _, value in
            guard let ctx else { return }
            Unmanaged<LiveHIDManager>.fromOpaque(ctx).takeUnretainedValue().value?(value)
        }, context)
    }

    func setDispatchQueue(_ queue: DispatchQueue) { IOHIDManagerSetDispatchQueue(manager, queue) }
    func activate() { IOHIDManagerActivate(manager) }
}

// MARK: - Live reader (IOKit)

/// Watches Bluetooth HID devices and keeps the latest battery level of those that declare one. All IOKit work runs on one
/// private queue; `devices(nowMs:)` and `status()` may be called from any thread.
public final class HIDBatteryMonitor: @unchecked Sendable {
    public static let shared = HIDBatteryMonitor()

    /// Called on the monitor's queue when a level changes or a battery device appears or goes.
    public var onChange: (@Sendable () -> Void)?
    /// Extra log sink (the `--hid-battery` command prints here); the system log always gets the same lines.
    public var logSink: (@Sendable (String) -> Void)?
    /// Asks for the battery report this often. The value may also arrive unasked, which is logged as "sent".
    public var pollInterval: TimeInterval = 300
    /// Ask for Input Monitoring (the system prompt) the first time a battery device is found and the user has not decided yet.
    public var promptForAccess = true

    private final class Tracked {
        let device: IOHIDDevice
        let candidate: HIDBatteryCandidate
        var opened = false
        var level: Int?
        var readingAtMs: Int64?
        init(device: IOHIDDevice, candidate: HIDBatteryCandidate) { self.device = device; self.candidate = candidate }
    }

    private let queue = DispatchQueue(label: "com.rehansyed.batterysync.hid-battery")
    private let logger = Logger(subsystem: "com.rehansyed.batterysync.mac", category: "hid-battery")
    private var manager: LiveHIDManager?
    private var timer: DispatchSourceTimer?
    private var tracked: [UInt64: Tracked] = [:]
    private let lock = NSLock()
    private var published: [Tracked] = []
    private var publishedAccess: HIDAccess = .unknown
    private var prompted = false

    public init() {}

    public var isRunning: Bool { queue.sync { manager != nil } }

    /// Starts watching (idempotent). Devices already connected are reported through the matching callback.
    public func start() {
        queue.async { [self] in
            guard manager == nil else { return }
            let m = LiveHIDManager()
            manager = m  // before activation: the matching callbacks run inside it
            HIDManagerSetup.configure(m, queue: queue, matched: { [weak self] in self?.matched($0) }, removed: { [weak self] in self?.removed($0) },
                                      valueArrived: { [weak self] in self?.valueArrived($0) })
            publishedAccess = HIDAccess.current()
            log("watching Bluetooth HID devices for a battery field (Input Monitoring: \(publishedAccess.rawValue))")

            let t = DispatchSource.makeTimerSource(queue: queue)
            t.schedule(deadline: .now() + pollInterval, repeating: pollInterval, leeway: .seconds(10))
            t.setEventHandler { [weak self] in self?.pollAll(reason: "timer") }
            t.resume()
            timer = t
        }
    }

    /// Reads every battery device now (also re-checks the permission and opens devices it now allows).
    public func refresh() { queue.async { [self] in pollAll(reason: "refresh") } }

    /// The latest levels as Bluetooth devices, one per address (or name), skipping those `existing` already lists with a level.
    public func devices(nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000), skipping existing: [BtDevice] = []) -> [BtDevice] {
        let list = lock.withLock { published }
        var out: [BtDevice] = []
        for t in list {
            guard let level = t.level else { continue }
            let d = t.candidate.device(level: level, readingAtMs: t.readingAtMs ?? nowMs)
            let dup: (BtDevice) -> Bool = { o in
                if let a = o.addr, let b = d.addr { return a == b }
                return o.name == d.name
            }
            if existing.contains(where: { dup($0) && $0.level != nil }) || out.contains(where: dup) { continue }
            out.append(d)
        }
        return out
    }

    public func status() -> HIDBatteryStatus {
        lock.withLock {
            HIDBatteryStatus(access: HIDAccess.current(), devices: published.map {
                .init(name: $0.candidate.name, minorType: $0.candidate.minorType, level: $0.level, readingAtMs: $0.readingAtMs, addr: $0.candidate.info.address)
            })
        }
    }

    // MARK: Queue-confined work

    /// A device the manager found (also called for every device already connected, during activation, and again if the same device
    /// is reported twice: the second call changes nothing).
    private func matched(_ device: IOHIDDevice) {
        guard tracked[Self.registryID(device)] == nil else { return }
        let info = Self.info(of: device)
        guard let candidate = HIDBatteryCandidate.evaluate(info) else {
            log("\(info.product ?? "unnamed device") (\(info.transport ?? "?")): descriptor \(info.reportDescriptor?.count ?? 0) bytes, no battery field", debug: true)
            return
        }
        let id = Self.registryID(device)
        guard tracked[id] == nil else { return }
        let t = Tracked(device: device, candidate: candidate)
        tracked[id] = t
        let e = candidate.element
        log("found \(candidate.name): battery field in \(e.reportType.rawValue) report \(e.reportID), logical \(e.logicalMin)...\(e.logicalMax), \(e.bitSize) bits")
        openAndRead(t, reason: "connected")
        publish()
        onChange?()
    }

    private func removed(_ device: IOHIDDevice) {
        guard let t = tracked.removeValue(forKey: Self.registryID(device)) else { return }
        log("\(t.candidate.name) disconnected (last level \(t.level.map { "\($0)%" } ?? "unknown"))")
        if t.opened { IOHIDDeviceClose(t.device, IOOptionBits(kIOHIDOptionsTypeNone)) }
        publish()
        onChange?()
    }

    private func pollAll(reason: String) {
        let before = publishedAccess
        publishedAccess = HIDAccess.current()
        if before != publishedAccess { log("Input Monitoring is now \(publishedAccess.rawValue)") }
        for t in tracked.values { openAndRead(t, reason: reason) }
        publish()
    }

    private func openAndRead(_ t: Tracked, reason: String) {
        if !t.opened {
            var access = HIDAccess.current()
            if HIDAccess.step(access: access, alreadyPrompted: prompted, mayPrompt: promptForAccess) == .prompt {
                prompted = true
                log("asking for Input Monitoring to read \(t.candidate.name)")
                access = HIDAccess.request() ? .granted : HIDAccess.current()
            }
            publishedAccess = access
            guard access == .granted else {
                log("\(t.candidate.name): waiting for Input Monitoring (\(access.rawValue))")
                return
            }
            let r = IOHIDDeviceOpen(t.device, IOOptionBits(kIOHIDOptionsTypeNone))  // shared open, keystrokes still go to macOS
            guard r == kIOReturnSuccess else {
                log("\(t.candidate.name): open failed \(Self.hex(r))")
                return
            }
            // Opened, the device sends its battery value to the manager's input value callback (registered before activation,
            // HIDManagerSetup). Nothing is registered on the device itself: it is already active, and that call asserts.
            t.opened = true
        }
        if let level = read(t) { update(t, level: level, how: "asked, \(reason)") }
    }

    /// GET_REPORT for the battery report, then the element value with an update request as a fallback.
    private func read(_ t: Tracked) -> Int? {
        let e = t.candidate.element
        let type: IOHIDReportType = e.reportType == .feature ? kIOHIDReportTypeFeature : kIOHIDReportTypeInput
        var length = max(HIDBattery.reportLength(for: e, in: t.candidate.descriptor), 2)
        var buffer = [UInt8](repeating: 0, count: max(length, 64))
        length = buffer.count
        let r = IOHIDDeviceGetReport(t.device, type, CFIndex(e.reportID), &buffer, &length)
        if r == kIOReturnSuccess, let level = HIDBattery.percent(report: Array(buffer.prefix(length)), element: e) { return level }
        if r != kIOReturnSuccess { log("\(t.candidate.name): GET_REPORT \(e.reportID) failed \(Self.hex(r)), trying the element value") }

        let match = [kIOHIDElementUsagePageKey: e.usagePage, kIOHIDElementUsageKey: e.usage] as CFDictionary
        guard let element = (IOHIDDeviceCopyMatchingElements(t.device, match, IOOptionBits(kIOHIDOptionsTypeNone)) as? [IOHIDElement])?.first else {
            return nil
        }
        // IOKit writes back a value it owns (not retained); the placeholder only has to live through the call.
        let placeholder = IOHIDValueCreateWithIntegerValue(kCFAllocatorDefault, element, 0, 0)
        var value = Unmanaged.passUnretained(placeholder)
        let v = withExtendedLifetime(placeholder) {
            IOHIDDeviceGetValueWithOptions(t.device, element, &value, UInt32(kIOHIDValueOptionsUpdateElementValues))
        }
        guard v == kIOReturnSuccess else {
            log("\(t.candidate.name): element read failed \(Self.hex(v))")
            return nil
        }
        return Self.percent(of: value.takeUnretainedValue())
    }

    private func valueArrived(_ value: IOHIDValue) {
        let element = IOHIDValueGetElement(value)
        guard IOHIDElementGetUsagePage(element) == UInt32(HIDBattery.usagePage), IOHIDElementGetUsage(element) == UInt32(HIDBattery.usage),
              let t = tracked[Self.registryID(IOHIDElementGetDevice(element))], let level = Self.percent(of: value) else { return }
        update(t, level: level, how: "sent by the device")
        publish()
    }

    private func update(_ t: Tracked, level: Int, how: String) {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let old = t.level
        t.level = level
        t.readingAtMs = now
        if old != level {
            log("\(t.candidate.name): \(old.map { "\($0)% -> " } ?? "")\(level)% (\(how))")
            publish()
            onChange?()
        } else {
            log("\(t.candidate.name): \(level)% unchanged (\(how))", debug: true)
        }
    }

    private func publish() {
        let list = tracked.values.sorted { $0.candidate.name < $1.candidate.name }
        let access = publishedAccess
        lock.withLock { published = list; publishedAccess = access }
    }

    private func log(_ line: String, debug: Bool = false) {
        if debug { logger.debug("\(line, privacy: .public)") } else { logger.notice("\(line, privacy: .public)") }
        logSink?(line)
    }

    // MARK: IOKit helpers

    static func info(of device: IOHIDDevice) -> HIDDeviceInfo {
        func prop(_ key: String) -> Any? { IOHIDDeviceGetProperty(device, key as CFString) }
        func int(_ key: String) -> Int? { (prop(key) as? NSNumber)?.intValue }
        return HIDDeviceInfo(product: prop(kIOHIDProductKey) as? String, transport: prop(kIOHIDTransportKey) as? String,
                             vendorID: int(kIOHIDVendorIDKey), productID: int(kIOHIDProductIDKey),
                             serialNumber: prop(kIOHIDSerialNumberKey) as? String, deviceAddress: prop("DeviceAddress") as? String,
                             primaryUsagePage: int(kIOHIDPrimaryUsagePageKey), primaryUsage: int(kIOHIDPrimaryUsageKey),
                             reportDescriptor: (prop(kIOHIDReportDescriptorKey) as? Data).map { [UInt8]($0) })
    }

    static func registryID(_ device: IOHIDDevice) -> UInt64 {
        var id: UInt64 = 0
        IORegistryEntryGetRegistryEntryID(IOHIDDeviceGetService(device), &id)
        return id
    }

    static func percent(of value: IOHIDValue) -> Int? {
        let element = IOHIDValueGetElement(value)
        return HIDBattery.percent(raw: IOHIDValueGetIntegerValue(value), min: IOHIDElementGetLogicalMin(element),
                                  max: IOHIDElementGetLogicalMax(element))
    }

    static func hex(_ r: IOReturn) -> String { String(format: "0x%08x", UInt32(bitPattern: r)) }
}
