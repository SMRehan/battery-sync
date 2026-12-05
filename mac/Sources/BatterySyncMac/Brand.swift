import AppKit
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

    /// This Mac: the primary ("phone") family.
    static let own = Family(fill: c(0x9AB55B, 0x4F6614), track: c(0xD0EE8C, 0x263500), content: c(0x151F00, 0xD0EE8C),
                            chargeFill: c(0x809A43, 0x394D00), chargeStripe: c(0x9AB55B, 0x4F6614))
    /// Accessories: the tertiary family.
    static let accessory = Family(fill: c(0x68B6CA, 0x00687A), track: c(0xACEDFF, 0x003640), content: c(0x001F26, 0xACEDFF),
                                  chargeFill: c(0x4C9BAF, 0x004E5C), chargeStripe: c(0x68B6CA, 0x00687A))
    /// Not connected, or a reading older than 30 min: the neutral-variant family (DESIGN.md "stale"; tokens.json battery.stale).
    static let stale = Family(fill: c(0xABAC9F, 0x5D5F55), track: c(0xE3E3D6, 0x2F3128), content: c(0x1A1C14, 0xE3E3D6),
                              chargeFill: c(0xABAC9F, 0x5D5F55), chargeStripe: c(0xE3E3D6, 0x2F3128))
    /// Level at or below 15.
    static let low = Family(fill: c(0xFF897D, 0xBA1A1A), track: c(0xFFDAD6, 0x690005), content: c(0x410002, 0xFFDAD6),
                            chargeFill: c(0xFF5449, 0x93000A), chargeStripe: c(0xFF897D, 0xBA1A1A))

    static func family(level: Int, base: Family) -> Family { level <= 15 ? low : base }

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
