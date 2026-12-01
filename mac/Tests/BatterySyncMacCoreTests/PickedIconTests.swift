import Foundation
import Testing
@testable import BatterySyncMacCore
@testable import BatterySyncWidgetData

/// The icon a user picks for a device on the phone (`icon` in the phone-to-Mac snapshot, docs "Picked icon").
@Suite struct PickedIconTests {
    let now: Int64 = 1_796_000_000_000

    func decode(_ json: String) throws -> PhoneDevice { try JSONDecoder().decode(PhoneDevice.self, from: Data(json.utf8)) }

    @Test func theKeyDecodesWhenPresentAndIsNilWhenAbsentOrBlank() throws {
        #expect(try decode(#"{"id":"ha:camera.front","name":"Front door","kind":"OTHER","level":55,"icon":"doorbell"}"#).icon == "doorbell")
        #expect(try decode(#"{"id":"ha:camera.front","name":"Front door","kind":"OTHER","level":55}"#).icon == nil)
        // A later phone build may add keys, and a key the Mac does not know decodes fine (it just draws the kind's icon).
        #expect(try decode(#"{"id":"x","name":"Thing","kind":"OTHER","level":5,"icon":"toaster","somethingNew":1}"#).icon == "toaster")
        // It round-trips, and a device with no pick does not write the key.
        let withIcon = PhoneDevice(id: "x", name: "Thing", level: 5, icon: "lock")
        #expect(String(decoding: try JSONEncoder().encode(withIcon), as: UTF8.self).contains(#""icon":"lock""#))
        #expect(!String(decoding: try JSONEncoder().encode(PhoneDevice(id: "x")), as: UTF8.self).contains("icon"))
        // Inside a whole document, next to devices without one.
        let doc = try JSONDecoder().decode(PhoneSnapshotDocument.self, from: Data(#"{"v":1,"devices":[{"id":"a","level":1,"icon":"camera"},{"id":"b","level":2}]}"#.utf8))
        #expect(doc.devices.map(\.icon) == ["camera", nil])
    }

    @Test func everyCatalogKeyOfTheWireFormatHasAGlyph() {
        let keys = ["earbuds", "headphones", "speaker", "controller", "keyboard", "mouse", "trackpad", "stylus", "phone", "tablet", "watch", "laptop",
                    "desktop", "car", "doorbell", "camera", "lock", "thermostat", "sensor", "light", "home", "bluetooth"]
        for k in keys { #expect(BSGlyph.picked(k) != nil, "no glyph for the icon key \(k)") }
        #expect(BSGlyph.picked("earbuds") == .buds && BSGlyph.picked("DOORBELL") == BSGlyph(rawValue: "doorbell") && BSGlyph.picked(" lock ") == BSGlyph(rawValue: "lock"))
        // The same art as the phone's catalog: desktop is the monitor, not the data-path box.
        #expect(BSGlyph.picked("desktop") == BSGlyph(rawValue: "desktop") && BSGlyph.picked("desktop") != .srcDesktop)
    }

    @Test func noPickAnUnknownKeyOrAnInternalGlyphDrawsTheKindsIcon() {
        #expect(BSGlyph.picked(nil) == nil && BSGlyph.picked("") == nil && BSGlyph.picked("toaster") == nil)
        // Glyphs that are not device icons can never be picked from the wire.
        for internalName in ["srcSync", "srcHome", "budLeft", "key", "apps", "bolt"] { #expect(BSGlyph.picked(internalName) == nil, "\(internalName)") }
        #expect(BSGlyph.device(kind: "KEYBOARD", icon: nil) == .keyboard)
        #expect(BSGlyph.device(kind: "KEYBOARD", icon: "toaster") == .keyboard)
        #expect(BSGlyph.device(kind: "OTHER", homeAssistant: true, icon: nil) == .home)
    }

    @Test func aPickReplacesTheKindsGlyph() {
        let doorbell = BSGlyph(rawValue: "doorbell")!
        #expect(BSGlyph.device(kind: "OTHER", homeAssistant: true, icon: "doorbell") == doorbell)   // over the house of a Home Assistant entity
        #expect(BSGlyph.device(kind: "KEYBOARD", icon: "laptop") == .laptop)                           // a keyboard shown as a laptop
        #expect(BSGlyph.device(kind: "EARBUDS", icon: "headphones") == .headphones)
    }

    // MARK: Where the pick goes

    func doc(_ devices: [PhoneDevice]) -> PhoneSnapshotDocument { PhoneSnapshotDocument(phone: nil, devices: devices) }

    @Test func theWindowRowsCarryThePick() {
        let only = PhoneDevice(id: "ha:camera.front", name: "Front door", kind: "OTHER", level: 55, readingAtMs: now, src: "ha", icon: "doorbell")
        let plain = PhoneDevice(id: "watch", name: "Pixel Watch 3", kind: "WATCH", level: 18, readingAtMs: now, src: "watch")
        // A device the Mac reads too: the Mac's own row shows what was picked on the phone.
        let k6 = BtDevice(addr: "02:00:5E:10:00:0A", name: "Test Keys 75", kind: .keyboard, level: 25, readingAtMs: now - 5_000, src: "accessory")
        let k6Phone = PhoneDevice(id: "02:00:5E:10:00:0A", addr: "02:00:5E:10:00:0A", name: "Test Keys 75", kind: "KEYBOARD", level: 25, readingAtMs: now, src: "phone", icon: "laptop")
        let r = PhoneMerge.merge(mac: [k6], phone: doc([only, plain, k6Phone]), receivedAtMs: now)
        #expect(r.phoneOnly.map(\.icon) == ["doorbell", nil] || Set(r.phoneOnly.map(\.icon)) == ["doorbell", nil])
        #expect(r.phoneOnly.first { $0.device.name == "Front door" }?.icon == "doorbell")
        #expect(r.phoneOnly.first { $0.device.name == "Pixel Watch 3" }?.icon == nil)
        #expect(r.merged.count == 1 && r.merged[0].icon == "laptop")
    }

    @Test func aMacOnlyRowWithoutAPhoneDeviceHasNoPick() {
        let r = PhoneMerge.merge(mac: [BtDevice(name: "Test Mouse", kind: .mouse, level: 40, readingAtMs: now, src: "profiler")], phone: nil, receivedAtMs: nil)
        #expect(r.merged[0].icon == nil)
    }

    @Test func theWidgetItemDrawsThePickAndKeepsItInTheSnapshotFile() throws {
        let tracker = WidgetRateTracker()
        let item = try #require(WidgetItemBuilder.shown(addr: nil, name: "Front door", kind: "OTHER", minorType: nil, level: 55, left: nil, right: nil, caseLevel: nil,
                                                       partCharging: false, state: nil, connected: true, readingAtMs: now, macSrc: "profiler",
                                                       phoneSource: "ha", via: nil, icon: "doorbell", tracker: tracker))
        #expect(item.icon == "doorbell" && item.bsGlyph == BSGlyph(rawValue: "doorbell"))
        let back = try JSONDecoder().decode(WidgetItem.self, from: try JSONEncoder().encode(item))
        #expect(back.icon == "doorbell" && back == item)
        // No pick: the Home Assistant house, as before; and a snapshot file from before the field decodes.
        var plain = item; plain.icon = nil
        #expect(plain.bsGlyph == .home)
        let old = #"{"id":"a","name":"Old","kind":"KEYBOARD","level":50,"charging":false,"full":false,"connected":true,"readingAtMs":1,"source":"macBluetooth"}"#
        let decoded = try JSONDecoder().decode(WidgetItem.self, from: Data(old.utf8))
        #expect(decoded.icon == nil && decoded.bsGlyph == .keyboard)
    }

    @Test func theNotificationPictureIsAPNG() throws {
        for glyph in [BSGlyph(rawValue: "doorbell")!, .keyboard, .phone] {
            let png = try #require(glyph.badgePNG(pixels: 96))
            #expect(Array(png.prefix(8)) == [0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A], "\(glyph) is not a PNG")
            #expect(png.count > 200)
        }
    }

    @Test func theLowAlertItemCarriesWhatTheNotificationDraws() {
        let i = LowAlerts.Item(key: "k", name: "Front door", level: 10, charging: false, readingAtMs: now, kind: "OTHER", icon: "doorbell")
        #expect(i.kind == "OTHER" && i.icon == "doorbell")
        #expect(BSGlyph.device(kind: i.kind ?? "OTHER", name: i.name, icon: i.icon) == BSGlyph(rawValue: "doorbell"))
        // Items made without the new fields still work.
        #expect(LowAlerts.Item(key: "k", name: "X", level: 1, charging: false, readingAtMs: 1).icon == nil)
    }
}
