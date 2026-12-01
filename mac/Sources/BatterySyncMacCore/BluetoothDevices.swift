import Foundation
import IOKit

/// Maps profiler / IORegistry type strings and names to the Android `DeviceKind` names.
public enum KindMapper {
    public static func kind(minorType: String?, name: String, hasLeftRight: Bool) -> DeviceKind {
        let t = (minorType ?? "").lowercased()
        let n = name.lowercased()
        if hasLeftRight || n.contains("airpods") || n.contains("earbuds") || n.contains("buds") || n.contains("pods") { return .earbuds }
        if t.contains("headphone") || t.contains("headset") { return .headphones }
        if t.contains("speaker") || t.contains("audio") { return .speaker }
        if t.contains("car") { return .car }
        if t.contains("game") || t.contains("joystick") || t.contains("controller") { return .controller }
        if t.contains("pen") || t.contains("stylus") { return .stylus }
        if t.contains("watch") { return .watch }
        if t.contains("phone") { return .phone }
        if t.contains("keyboard") { return .keyboard }
        if t.contains("mouse") || t.contains("trackpad") || t.contains("pointing") { return .mouse }
        if n.contains("keyboard") { return .keyboard }
        if n.contains("mouse") || n.contains("trackpad") { return .mouse }
        return .other
    }
}

/// `system_profiler SPBluetoothDataType -json` (section 1, source 1).
public enum BluetoothProfilerReader {
    /// Runs the profiler (blocking, up to `timeout` s) and parses the result.
    /// With a `book`, every device the profiler lists with an address (battery or not) is remembered in it.
    public static func read(now: Date = Date(), timeout: TimeInterval = 25, book: DeviceAddressBook? = nil) -> [BtDevice] {
        guard let data = runProfiler(timeout: timeout) else { return [] }
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        book?.learn(identities(json: data, nowMs: nowMs))
        return parse(json: data, nowMs: nowMs)
    }

    static func runProfiler(timeout: TimeInterval) -> Data? {
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/usr/sbin/system_profiler")
        p.arguments = ["SPBluetoothDataType", "-json"]
        let out = Pipe()
        p.standardOutput = out
        p.standardError = FileHandle.nullDevice
        do { try p.run() } catch { return nil }
        var collected = Data()
        let reader = DispatchGroup()
        reader.enter()
        DispatchQueue.global().async {
            collected = out.fileHandleForReading.readDataToEndOfFile()
            reader.leave()
        }
        let done = DispatchSemaphore(value: 0)
        DispatchQueue.global().async { p.waitUntilExit(); done.signal() }
        if done.wait(timeout: .now() + timeout) == .timedOut { p.terminate() }
        _ = reader.wait(timeout: .now() + 5)
        return p.terminationStatus == 0 ? collected : nil
    }

    /// Percentage from `85`, `"85"` or `"85%"`.
    static func percent(_ v: Any?) -> Int? {
        if let n = v as? NSNumber { return clamp(n.intValue) }
        if let s = v as? String {
            let digits = s.filter { $0.isNumber }
            if let i = Int(digits), !digits.isEmpty { return clamp(i) }
        }
        return nil
    }
    private static func clamp(_ i: Int) -> Int? { (0...100).contains(i) ? i : nil }

    static func isYes(_ v: Any?) -> Bool {
        if let b = v as? Bool { return b }
        if let n = v as? NSNumber { return n.boolValue }
        if let s = v as? String { return ["yes", "true", "attrib_yes", "connected"].contains(s.lowercased()) }
        return false
    }

    /// Tolerates the layouts seen so far:
    /// - recent macOS: `device_connected` / `device_not_connected` arrays of `{ "Name": {props} }`;
    /// - older macOS: `device_title` array with a `device_connected` = "attrib_Yes" property per device.
    /// Only connected devices that report at least one battery value are returned.
    public static func parse(json: Data, nowMs: Int64) -> [BtDevice] {
        guard let root = (try? JSONSerialization.jsonObject(with: json)) as? [String: Any],
              let sections = root["SPBluetoothDataType"] as? [[String: Any]] else { return [] }
        var out: [BtDevice] = []
        for section in sections {
            for (key, value) in section {
                guard let list = value as? [[String: Any]], key.hasPrefix("device_") else { continue }
                if key == "device_not_connected" { continue }
                let sectionConnected = key == "device_connected"
                for entry in list {
                    for (name, rawProps) in entry {
                        guard let props = rawProps as? [String: Any] else { continue }
                        let connected = sectionConnected || isYes(props["device_connected"])
                        guard connected, let dev = device(name: name, props: props, nowMs: nowMs) else { continue }
                        out.append(dev)
                    }
                }
            }
        }
        return out.sorted { ($0.addr ?? $0.name) < ($1.addr ?? $1.name) }
    }

    /// "0x046D" or 1133 as an Int.
    static func hexInt(_ v: Any?) -> Int? {
        if let n = v as? NSNumber { return n.intValue }
        guard var s = (v as? String)?.trimmingCharacters(in: .whitespaces).lowercased(), !s.isEmpty else { return nil }
        if s.hasPrefix("0x") { s.removeFirst(2); return Int(s, radix: 16) }
        return Int(s)
    }

    static func device(name: String, props: [String: Any], nowMs: Int64) -> BtDevice? {
        let main = percent(props["device_batteryLevelMain"]) ?? percent(props["device_batteryLevel"])
        let left = percent(props["device_batteryLevelLeft"])
        let right = percent(props["device_batteryLevelRight"])
        let caseL = percent(props["device_batteryLevelCase"])
        guard main != nil || left != nil || right != nil || caseL != nil else { return nil }
        let minor = props["device_minorType"] as? String
        let kind = KindMapper.kind(minorType: minor, name: name, hasLeftRight: left != nil || right != nil)
        let level = main ?? [left, right].compactMap { $0 }.min() ?? caseL
        return BtDevice(addr: normalizeAddress(props["device_address"] as? String), name: name, kind: kind, level: level,
                        left: left, right: right, caseLevel: caseL, readingAtMs: nowMs, src: "profiler", minorType: minor,
                        vendorId: hexInt(props["device_vendorID"]), productId: hexInt(props["device_productID"]))
    }
}

/// IORegistry battery keys published by HID devices (section 1, source 2).
public enum HidBatteryReader {
    static let keys = ["BatteryPercent", "BatteryPercentSingle", "BatteryPercentLeft", "BatteryPercentRight", "BatteryPercentCase"]

    public static func read(now: Date = Date()) -> [BtDevice] {
        var iterator: io_iterator_t = 0
        guard IORegistryCreateIterator(kIOMainPortDefault, kIOServicePlane, IOOptionBits(kIORegistryIterateRecursively), &iterator) == KERN_SUCCESS else { return [] }
        defer { IOObjectRelease(iterator) }
        var found: [[String: Any]] = []
        var entry = IOIteratorNext(iterator)
        while entry != 0 {
            defer { IOObjectRelease(entry); entry = IOIteratorNext(iterator) }
            let hasBattery = keys.contains {
                guard let v = IORegistryEntryCreateCFProperty(entry, $0 as CFString, kCFAllocatorDefault, 0) else { return false }
                v.release()
                return true
            }
            guard hasBattery else { continue }
            var props: Unmanaged<CFMutableDictionary>?
            if IORegistryEntryCreateCFProperties(entry, &props, kCFAllocatorDefault, 0) == KERN_SUCCESS,
               let d = props?.takeRetainedValue() as? [String: Any] { found.append(d) }
        }
        let nowMs = Int64(now.timeIntervalSince1970 * 1000)
        let registry = found.compactMap { device(props: $0, nowMs: nowMs) }
        // Plus the devices whose battery only the HID report carries (HIDBatteryReader.swift; empty until it is started).
        return registry + HIDBatteryMonitor.shared.devices(nowMs: nowMs, skipping: registry)
    }

    /// Pure parsing of one registry entry (tested with fixtures).
    static func device(props: [String: Any], nowMs: Int64) -> BtDevice? {
        func pct(_ k: String) -> Int? { MacBatteryReader.int(props[k]).flatMap { (0...100).contains($0) ? $0 : nil } }
        let single = pct("BatteryPercentSingle") ?? pct("BatteryPercent")
        let left = pct("BatteryPercentLeft"), right = pct("BatteryPercentRight"), caseL = pct("BatteryPercentCase")
        guard single != nil || left != nil || right != nil || caseL != nil else { return nil }
        // Built-in keyboards and trackpads have no Bluetooth address; skip entries that are not Bluetooth devices.
        let name = (props["Product"] as? String) ?? (props["Name"] as? String) ?? "Bluetooth device"
        let addr = normalizeAddress((props["DeviceAddress"] as? String) ?? (props["SerialNumber"] as? String))
        guard addr != nil || props["Transport"] as? String == "Bluetooth" else { return nil }
        let minor = name.lowercased().contains("keyboard") ? "Keyboard" : name.lowercased().contains("mouse") ? "Mouse"
            : name.lowercased().contains("trackpad") ? "Trackpad" : nil
        return BtDevice(addr: addr, name: name, kind: KindMapper.kind(minorType: minor, name: name, hasLeftRight: left != nil || right != nil),
                        level: single ?? [left, right].compactMap { $0 }.min() ?? caseL, left: left, right: right, caseLevel: caseL,
                        readingAtMs: nowMs, src: "ioreg", minorType: minor)
    }
}

/// Combines the sources: the profiler wins per value, the registry fills what it lacks and adds devices it does not list.
public enum DeviceMerger {
    public static func merge(profiler: [BtDevice], hid: [BtDevice]) -> [BtDevice] {
        var result = profiler
        for h in hid {
            if let i = result.firstIndex(where: { sameDevice($0, h) }) {
                var d = result[i]
                // Per value the fresher reading wins (the first on a tie), and a value only one side has is kept. The address, the
                // more specific kind and the vendor and product IDs are kept from whichever reading has them.
                let hFresher = h.readingAtMs > d.readingAtMs
                func pick<T>(_ mine: T?, _ theirs: T?) -> T? { (hFresher ? theirs ?? mine : mine ?? theirs) }
                d.level = pick(d.level, h.level); d.left = pick(d.left, h.left); d.right = pick(d.right, h.right)
                d.caseLevel = pick(d.caseLevel, h.caseLevel)
                d.charging = pick(d.charging, h.charging)
                d.leftCharging = pick(d.leftCharging, h.leftCharging); d.rightCharging = pick(d.rightCharging, h.rightCharging)
                d.caseCharging = pick(d.caseCharging, h.caseCharging)
                d.addr = d.addr ?? h.addr
                if d.kind == .other { d.kind = h.kind }
                d.minorType = d.minorType ?? h.minorType
                d.readingAtMs = max(d.readingAtMs, h.readingAtMs)
                d.vendorId = d.vendorId ?? h.vendorId; d.productId = d.productId ?? h.productId
                result[i] = d
            } else {
                result.append(h)
            }
        }
        return result.sorted { ($0.addr ?? $0.name) < ($1.addr ?? $1.name) }
    }

    static func sameDevice(_ a: BtDevice, _ b: BtDevice) -> Bool {
        if let x = a.addr, let y = b.addr { return x == y }
        // Same name, and the same vendor/product when both sources know them.
        guard a.name.trimmingCharacters(in: .whitespaces).lowercased() == b.name.trimmingCharacters(in: .whitespaces).lowercased() else { return false }
        if let v = a.vendorId, let w = b.vendorId, v != w { return false }
        if let v = a.productId, let w = b.productId, v != w { return false }
        return true
    }
}
