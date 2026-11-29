import Foundation
import Testing
@testable import BatterySyncMacCore

@Suite struct BatteryParseTests {
    /// Keys as shown by `ioreg -rn AppleSmartBattery` on an Apple silicon Mac.
    let appleSilicon: [String: Any] = [
        "TimeRemaining": 65535, "ExternalConnected": true, "IsCharging": false, "BatteryInstalled": true,
        "CurrentCapacity": 80, "MaxCapacity": 100, "CycleCount": 710, "Voltage": 12077,
        "Amperage": NSNumber(value: UInt64.max - 639),  // -640 as two's complement
        "BatteryData": ["AppleRawMaxCapacity": 4405, "DesignCapacity": 6075] as [String: Any],
    ]

    @Test func appleSiliconRegistry() {
        let b = MacBatteryReader.parse(appleSilicon)!
        #expect(b.level == 80 && b.charging == false && b.external == true)
        #expect(b.designMah == 6075 && b.fullMah == 4405 && b.healthPct == 72.5)
        #expect(b.cycles == 710 && b.voltageMv == 12077 && b.currentMa == -640)
        #expect(b.minutesToFull == nil && b.minutesToEmpty == nil && b.tempC == nil)
        #expect(b.condition == "Normal")
    }

    @Test func powerAdapterAndSystemLoad() {
        var d = appleSilicon
        d["IsCharging"] = true
        d["Amperage"] = 2600; d["InstantAmperage"] = 2626; d["Voltage"] = 11836
        d["AdapterDetails"] = ["Watts": 65, "Name": "67W USB-C Power Adapter", "SerialString": "NOT-SENT"] as [String: Any]
        d["PowerTelemetryData"] = ["SystemLoad": 34680] as [String: Any]
        let b = MacBatteryReader.parse(d)!
        #expect(b.currentMa == 2600 && b.instantCurrentMa == 2626 && b.powerW == 31.1)
        #expect(b.adapterW == 65 && b.adapterName == "67W USB-C Power Adapter" && b.systemW == 34.7)
        let json = String(decoding: try! JSONEncoder().encode(b), as: UTF8.self)
        #expect(!json.contains("NOT-SENT"))
        // On battery: power is negative and there is no adapter.
        let off = MacBatteryReader.parse(appleSilicon)!
        #expect(off.powerW == -7.7 && off.adapterW == nil)
    }

    @Test func intelCapacitiesInMahAndTime() {
        var d: [String: Any] = ["CurrentCapacity": 2500, "MaxCapacity": 5000, "DesignCapacity": 6000, "AppleRawMaxCapacity": 5400,
                                "IsCharging": true, "ExternalConnected": true, "TimeRemaining": 90, "Temperature": 3120, "BatteryInstalled": true]
        var b = MacBatteryReader.parse(d)!
        #expect(b.level == 50 && b.minutesToFull == 90 && b.minutesToEmpty == nil && b.tempC == 31.2 && b.healthPct == 90.0)
        d["IsCharging"] = false; d["ExternalConnected"] = false
        b = MacBatteryReader.parse(d)!
        #expect(b.minutesToEmpty == 90 && b.minutesToFull == nil)
        d["BatteryInstalled"] = false
        #expect(MacBatteryReader.parse(d) == nil)
    }
}

@Suite struct BluetoothParseTests {
    /// Layout of macOS 15 to 27: `device_connected` / `device_not_connected` arrays (devices here are made up).
    let modern = """
    {"SPBluetoothDataType":[{"controller_properties":{"controller_address":"11:22:33:44:55:66"},
     "device_connected":[
      {"Pixel Buds Pro 2":{"device_address":"02:00:5e:10:00:01","device_minorType":"Headset","device_batteryLevelLeft":"100%","device_batteryLevelRight":"98%","device_batteryLevelCase":"85%"}},
      {"MX Master 3":{"device_address":"AA-BB-CC-DD-EE-01","device_minorType":"Mouse","device_batteryLevelMain":"40%"}},
      {"Quiet Speaker":{"device_address":"AA:BB:CC:DD:EE:02","device_minorType":"Speaker"}}],
     "device_not_connected":[{"Old Keyboard":{"device_address":"AA:BB:CC:DD:EE:03","device_minorType":"Keyboard","device_batteryLevelMain":"10%"}}]}]}
    """

    /// Older layout: one list with a connection flag per device.
    let legacy = """
    {"SPBluetoothDataType":[{"device_title":[
      {"Magic Keyboard":{"device_address":"AA:BB:CC:DD:EE:04","device_connected":"attrib_Yes","device_minorType":"Keyboard","device_batteryLevelMain":"73%"}},
      {"Away Gamepad":{"device_address":"AA:BB:CC:DD:EE:05","device_connected":"attrib_No","device_minorType":"Gamepad","device_batteryLevelMain":"55%"}}]}]}
    """

    @Test func modernLayout() {
        let d = BluetoothProfilerReader.parse(json: Data(modern.utf8), nowMs: 42)
        #expect(d.count == 2)  // not-connected and battery-less devices are skipped
        let buds = d.first { $0.name == "Pixel Buds Pro 2" }!
        #expect(buds.addr == "02:00:5E:10:00:01" && buds.kind == .earbuds)
        #expect(buds.left == 100 && buds.right == 98 && buds.caseLevel == 85 && buds.level == 98 && buds.readingAtMs == 42 && buds.src == "profiler")
        let mouse = d.first { $0.name == "MX Master 3" }!
        #expect(mouse.addr == "AA:BB:CC:DD:EE:01" && mouse.kind == .other && mouse.minorType == "Mouse" && mouse.level == 40 && mouse.left == nil)
    }

    @Test func legacyLayout() {
        let d = BluetoothProfilerReader.parse(json: Data(legacy.utf8), nowMs: 1)
        #expect(d.map(\.name) == ["Magic Keyboard"] && d[0].level == 73)
    }

    @Test func garbageIsEmpty() {
        #expect(BluetoothProfilerReader.parse(json: Data("{}".utf8), nowMs: 1).isEmpty)
        #expect(BluetoothProfilerReader.parse(json: Data("nope".utf8), nowMs: 1).isEmpty)
    }

    @Test func hidRegistryEntryAndMerge() {
        let hid = HidBatteryReader.device(props: ["Product": "Magic Mouse", "DeviceAddress": "aa-bb-cc-dd-ee-01", "BatteryPercent": 66], nowMs: 5)!
        #expect(hid.addr == "AA:BB:CC:DD:EE:01" && hid.level == 66 && hid.src == "ioreg" && hid.minorType == "Mouse")
        #expect(HidBatteryReader.device(props: ["Product": "Apple Internal Keyboard", "BatteryPercent": 90, "Transport": "SPI"], nowMs: 5) == nil)
        let profiler = BluetoothProfilerReader.parse(json: Data(modern.utf8), nowMs: 42)
        let merged = DeviceMerger.merge(profiler: profiler, hid: [hid])
        #expect(merged.count == 2)  // same address: the profiler's value wins, no duplicate
        #expect(merged.first { $0.addr == "AA:BB:CC:DD:EE:01" }!.level == 40)
    }

    @Test func addressesAndKinds() {
        #expect(normalizeAddress("02-00-5e-10-00-01") == "02:00:5E:10:00:01")
        #expect(normalizeAddress("02005e100001") == "02:00:5E:10:00:01")
        #expect(normalizeAddress("nope") == nil && normalizeAddress(nil) == nil)
        #expect(KindMapper.kind(minorType: "Headphones", name: "Dark Star", hasLeftRight: false) == .headphones)
        #expect(KindMapper.kind(minorType: "Headset", name: "SMR's Buds", hasLeftRight: false) == .earbuds)
        #expect(KindMapper.kind(minorType: "Gamepad", name: "Pad", hasLeftRight: false) == .controller)
        #expect(KindMapper.kind(minorType: nil, name: "Thing", hasLeftRight: false) == .other)
    }
}

@Suite struct SnapshotTests {
    @Test func jsonShapeMatchesTheNote() throws {
        let battery = MacBattery(level: 81, charging: false, external: true, designMah: 6249, fullMah: 5872, healthPct: 94.0, cycles: 212,
                                 tempC: 31.2, voltageMv: 12850, currentMa: -640, condition: "Normal")
        let dev = BtDevice(addr: "02:00:5E:10:00:01", name: "Pixel Buds Pro 2", kind: .earbuds, level: 85, left: 100, caseLevel: 85,
                           leftCharging: false, caseCharging: false, readingAtMs: 1795950000000, src: "profiler", minorType: "Headset")
        let doc = SnapshotDocument(identity: MacIdentity(id: "abc", name: "MacBook Pro", model: "Mac15,6"), battery: battery, devices: [dev])
        let obj = try JSONSerialization.jsonObject(with: doc.jsonData()) as! [String: Any]
        #expect(obj["v"] as? Int == 1)
        let mac = obj["mac"] as! [String: Any]
        #expect(mac["id"] as? String == "abc" && mac["model"] as? String == "Mac15,6")
        let bat = mac["battery"] as! [String: Any]
        #expect(bat["healthPct"] as? Double == 94.0 && bat["currentMa"] as? Int == -640 && bat["minutesToFull"] == nil)
        let d = (obj["devices"] as! [[String: Any]])[0]
        #expect(d["case"] as? Int == 85 && d["left"] as? Int == 100 && d["right"] == nil && d["minorType"] == nil && d["caseLevel"] == nil)
        #expect(d["readingAtMs"] as? Int64 == 1795950000000 && d["src"] as? String == "profiler" && d["kind"] as? String == "EARBUDS")
    }

    @Test func frameFromServiceIsGzipVerifiableAndGrowingSeq() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("bs-snap-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: dir) }
        let state = AppState(directory: dir)
        let svc = SnapshotService(identity: MacIdentity(id: state.macId, name: "Test", model: "M1"), state: state)
        svc.update(battery: MacBattery(level: 50, charging: true, external: true))
        let key = Data(repeating: 7, count: 32)
        let a = try svc.makeFrame(key: key), b = try svc.makeFrame(key: key)
        #expect(b.seq > a.seq)
        let parsed = try #require(MacProtocol.parseFrame(a.frame, key: key))
        #expect(parsed.seq == a.seq)
        let json = try JSONSerialization.jsonObject(with: Gzip.decompress(parsed.body)) as! [String: Any]
        #expect(json["v"] as? Int == 1)
        #expect(MacProtocol.parseFrame(a.frame, key: Data(repeating: 8, count: 32)) == nil)
    }
}

@Suite struct LiveProfilerTests {
    /// Runs the real `system_profiler` on this Mac; checks the JSON still has the root key the parser relies on.
    @Test func profilerOutputHasTheExpectedRoot() throws {
        guard FileManager.default.isExecutableFile(atPath: "/usr/sbin/system_profiler") else { return }
        let data = try #require(BluetoothProfilerReader.runProfiler(timeout: 30))
        let root = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        #expect(root["SPBluetoothDataType"] is [Any])
        _ = BluetoothProfilerReader.parse(json: data, nowMs: 0)  // must not crash on the real layout
    }
}
