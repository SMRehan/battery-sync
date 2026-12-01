import CoreGraphics
import Foundation
import Testing
@testable import BatterySyncMacCore
@testable import BatterySyncWidgetData

@Suite struct GlyphTests {
    @Test func everyGlyphHasDrawableArtInsideItsBox() {
        let box = CGRect(x: 0, y: 0, width: 24, height: 24)
        for g in BSGlyph.allCases {
            let paths = g.cgPaths(in: box)
            #expect(!paths.isEmpty, "\(g) has no paths")
            for p in paths {
                let b = p.path.boundingBoxOfPath
                #expect(!b.isEmpty && b.minX >= -0.5 && b.minY >= -0.5 && b.maxX <= 24.5 && b.maxY <= 24.5, "\(g) leaves its box: \(b)")
            }
        }
    }

    @Test func deviceGlyphsFollowThePhone() {
        #expect(BSGlyph.device(kind: "PHONE") == .phone)
        #expect(BSGlyph.device(kind: "WATCH") == .watch)
        #expect(BSGlyph.device(kind: "EARBUDS") == .buds)
        #expect(BSGlyph.device(kind: "KEYBOARD") == .keyboard)
        #expect(BSGlyph.device(kind: "OTHER", minorType: "Keyboard") == .keyboard)
        #expect(BSGlyph.device(kind: "MOUSE") == .mouse)
        #expect(BSGlyph.device(kind: "OTHER", minorType: "Trackpad") == .mouse)  // trackpads are mice, as on the phone
        #expect(BSGlyph.device(kind: "TRACKPAD") == .mouse)
        #expect(BSGlyph.device(kind: "OTHER") == .bluetooth)
        #expect(BSGlyph.device(kind: "OTHER", homeAssistant: true) == .home)
        #expect(BSGlyph.device(kind: "EARBUDS", homeAssistant: true) == .buds)  // a real kind wins, as on the phone
        #expect(BSGlyph.device(kind: "LAPTOP", name: "MacBook Pro") == .laptop)
        #expect(BSGlyph.device(kind: "MAC", name: "Mac mini") == .srcDesktop)
    }

    @Test func rowSourcesByGroup() {
        func g(_ group: RowSource.Group, _ reader: String?, _ phone: String?, _ kind: String = "OTHER", own: Bool = false) -> BSGlyph {
            RowSource.of(group: group, readerSource: reader, phoneSource: phone, kind: kind, isGroupDevice: own).glyph
        }
        #expect(g(.thisMac, nil, nil, "MAC", own: true) == .srcSync)
        #expect(g(.thisMac, "profiler", nil) == .srcBluetooth)
        #expect(g(.thisMac, "hid", nil) == .srcBluetooth)
        #expect(g(.thisMac, "accessory", nil) == .apps)
        #expect(g(.phone, nil, nil, "PHONE", own: true) == .srcSync)
        #expect(g(.phone, "phone", "phone") == .srcBluetooth)
        #expect(g(.phone, "phone", "watch", "WATCH") == .srcSync)
        #expect(g(.phone, "phone", "watch", "HEADPHONES") == .srcWatch)
        #expect(g(.phone, "phone", "ha") == .srcHome)
        #expect(g(.otherMac("Mac mini"), nil, "mac", "LAPTOP", own: true) == .srcSync)
        #expect(g(.otherMac("Mac mini"), "profiler", nil) == .srcBluetooth)
        #expect(g(.otherMac("Mac mini"), "accessory", nil) == .apps)
        #expect(RowSource.header(.otherMac("Mac mini")) == .srcDesktop && RowSource.header(.otherMac("MacBook Air")) == .srcLaptop)
        // Every chip has words for VoiceOver.
        #expect(RowSource.of(group: .phone, readerSource: nil, phoneSource: "watch", kind: "HEADPHONES", isGroupDevice: false).label == "via the watch")
        #expect(RowSource.legend.allSatisfy { !$0.label.isEmpty })
    }

    @Test func keyboardsAndMiceGetTheirOwnKinds() {
        #expect(KindMapper.kind(minorType: "Keyboard", name: "Desk keys", hasLeftRight: false) == .keyboard)
        #expect(KindMapper.kind(minorType: "Mouse", name: "Desk mouse", hasLeftRight: false) == .mouse)
        #expect(KindMapper.kind(minorType: "Trackpad", name: "Test pad", hasLeftRight: false) == .mouse)
        #expect(KindMapper.kind(minorType: nil, name: "Test Keyboard 2", hasLeftRight: false) == .keyboard)
        #expect(KindMapper.kind(minorType: nil, name: "Test Mouse", hasLeftRight: false) == .mouse)
        #expect(KindMapper.kind(minorType: "Headset", name: "Test Buds", hasLeftRight: false) == .earbuds)
        #expect(KindMapper.kind(minorType: nil, name: "Test Speaker", hasLeftRight: false) == .other)
        // The JSON the phone gets carries the names.
        let json = String(decoding: try! JSONEncoder().encode(BtDevice(name: "Test Keyboard", kind: .keyboard, level: 50, readingAtMs: 1, src: "hid")), as: UTF8.self)
        #expect(json.contains("\"kind\":\"KEYBOARD\""))
        #expect(DeviceKind(rawValue: "MOUSE") == .mouse)
    }
}
