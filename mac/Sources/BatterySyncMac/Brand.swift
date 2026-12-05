import AppKit
import BatterySyncWidgetData
import CoreText
import SwiftUI

/// Colours from design/tokens/tokens.json (scheme `brand`, light and dark) and the type of DESIGN.md.
/// Values are copied from the generated tokens; change the generator, not these.
enum Brand {
    private static func c(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(nsColor: NSColor(name: nil) { appearance in
            let isDark = appearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
            let v = isDark ? dark : light
            return NSColor(srgbRed: CGFloat((v >> 16) & 0xff) / 255, green: CGFloat((v >> 8) & 0xff) / 255, blue: CGFloat(v & 0xff) / 255, alpha: 1)
        })
    }

    static let surface = c(0xFCF9F3, 0x131410)
    static let surfaceContainer = c(0xF0EEE8, 0x1F201C)
    static let surfaceContainerHigh = c(0xEAE8E2, 0x2A2A27)
    static let onSurface = c(0x1B1C18, 0xE4E2DC)
    static let onSurfaceVariant = c(0x46483E, 0xC6C7BA)
    static let primary = c(0x4F6614, 0xB5D173)
    static let onPrimary = c(0xFFFFFF, 0x263500)
    static let errorContainer = c(0xFFDAD6, 0x93000A)
    static let onErrorContainer = c(0x93000A, 0xFFDAD6)
    static let outlineVariant = c(0xC6C7BA, 0x46483E)

    /// A battery family (fill, track, content, charging stripes), design tokens `color.schemes.brand.<mode>.battery`.
    struct Family {
        let fill: Color, track: Color, content: Color, chargeFill: Color, chargeStripe: Color
    }

    // Colour levels (design/tokens color.levels): the colour says how the reading reaches this Mac.
    /// This Mac itself: blue.
    static let own = Family(fill: c(0x8EACE3, 0x415F91), track: c(0xD6E3FF, 0x0A305F), content: c(0x001B3E, 0xD6E3FF),
                            chargeFill: c(0x7491C6, 0x274777), chargeStripe: c(0x8EACE3, 0x415F91))
    /// Connected directly to this Mac over Bluetooth (its own mouse, keyboard, earbuds): purple.
    static let direct = Family(fill: c(0xC29DDA, 0x715188), track: c(0xF3DAFF, 0x412357), content: c(0x2A0C40, 0xF3DAFF),
                               chargeFill: c(0xA683BE, 0x583A6F), chargeStripe: c(0xC29DDA, 0x715188))
    /// Comes through another device (the phone, its devices, other Macs and theirs): teal.
    static let relayed = Family(fill: c(0x65B9B2, 0x006A64), track: c(0x9DF2E9, 0x003734), content: c(0x00201E, 0x9DF2E9),
                                chargeFill: c(0x489E97, 0x00504B), chargeStripe: c(0x65B9B2, 0x006A64))
    /// Not connected, or a reading older than 30 min: grey.
    static let stale = Family(fill: c(0xC4C6D0, 0x44474E), track: c(0xEFF0FA, 0x181C22), content: c(0x181C22, 0xE0E2EC),
                              chargeFill: c(0xA9ABB4, 0x2D3038), chargeStripe: c(0xC4C6D0, 0x44474E))
    /// Critical, at any level: red.
    static let low = Family(fill: c(0xFF897D, 0xBA1A1A), track: c(0xFFDAD6, 0x690005), content: c(0x410002, 0xFFDAD6),
                            chargeFill: c(0xFF5449, 0x93000A), chargeStripe: c(0xFF897D, 0xBA1A1A))

    /// Red at or below 15 % unless charging; a device plugged in but not charging is still red (its badge is the plug).
    static func family(level: Int, base: Family, charging: Bool = false) -> Family {
        WidgetPriority.isCritical(level: level, charging: charging, lowLevel: WidgetPriority.defaultLowLevel) ? low : base
    }

    // MARK: Type (Archivo, bundled; falls back to the system font if it cannot be registered)

    private static var archivoAvailable: Bool = {
        guard let url = Bundle.main.url(forResource: "archivo_variable", withExtension: "ttf") else { return false }
        var err: Unmanaged<CFError>?
        let ok = CTFontManagerRegisterFontsForURL(url as CFURL, .process, &err)
        return ok || NSFont(name: "ArchivoRoman-Thin", size: 12) != nil
    }()

    /// Archivo at `weight` (100...900) and `width` (62...125), tabular figures; the system font when Archivo is not bundled.
    static func font(_ size: CGFloat, weight: CGFloat = 400, width: CGFloat = 100) -> Font {
        guard archivoAvailable else {
            let w: Font.Weight = weight >= 600 ? .semibold : .regular
            return .system(size: size, weight: w).monospacedDigit()
        }
        let variation: [Int: CGFloat] = [2003265652: weight, 2003072104: width]
        let features: [[String: Int]] = [[kCTFontFeatureTypeIdentifierKey as String: kNumberSpacingType,
                                          kCTFontFeatureSelectorIdentifierKey as String: kMonospacedNumbersSelector]]
        let desc = CTFontDescriptorCreateWithAttributes([
            kCTFontFamilyNameAttribute: "Archivo",
            kCTFontVariationAttribute: variation,
            kCTFontFeatureSettingsAttribute: features,
        ] as CFDictionary)
        return Font(CTFontCreateWithFontDescriptor(desc, size, nil))
    }

    static let titleMedium = font(16, weight: 600)
    static let bodyMedium = font(14)
    static let labelLarge = font(14, weight: 600)
    static let labelMedium = font(12, weight: 600)
    static let numeralMedium = font(32, weight: 600, width: 104)
    static let titleLarge = font(22, weight: 600)
}
