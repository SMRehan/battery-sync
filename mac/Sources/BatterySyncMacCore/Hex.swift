import Foundation

public extension Data {
    /// Parses a hex string (upper or lower case, even length); nil when malformed.
    init?(hex: String) {
        let chars = Array(hex.utf8)
        guard chars.count % 2 == 0 else { return nil }
        var out = Data(capacity: chars.count / 2)
        func nibble(_ c: UInt8) -> UInt8? {
            switch c {
            case 48...57: return c - 48
            case 97...102: return c - 87
            case 65...70: return c - 55
            default: return nil
            }
        }
        var i = 0
        while i < chars.count {
            guard let hi = nibble(chars[i]), let lo = nibble(chars[i + 1]) else { return nil }
            out.append(hi << 4 | lo)
            i += 2
        }
        self = out
    }

    /// Lowercase hex.
    var hex: String { map { String(format: "%02x", $0) }.joined() }

    /// Big-endian bytes of an integer, `width` bytes wide.
    static func bigEndian(_ value: UInt64, width: Int) -> Data {
        var out = Data(count: width)
        var v = value
        for i in stride(from: width - 1, through: 0, by: -1) {
            out[i] = UInt8(v & 0xff)
            v >>= 8
        }
        return out
    }

    /// Reads `width` big-endian bytes starting at `offset` (relative to startIndex).
    func bigEndianValue(at offset: Int, width: Int) -> UInt64 {
        var v: UInt64 = 0
        for i in 0..<width { v = v << 8 | UInt64(self[startIndex + offset + i]) }
        return v
    }
}
