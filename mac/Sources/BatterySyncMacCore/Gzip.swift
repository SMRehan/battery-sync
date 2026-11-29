import Compression
import Foundation

/// Standard gzip streams (RFC 1952) built around the Compression framework's raw deflate,
/// so that Java's `GZIPInputStream` and `gunzip` read them.
public enum Gzip {
    public enum GzipError: Error { case compressFailed, malformed, crcMismatch, inflateFailed }

    private static let crcTable: [UInt32] = (0..<256).map { n -> UInt32 in
        var c = UInt32(n)
        for _ in 0..<8 { c = (c & 1) != 0 ? 0xEDB8_8320 ^ (c >> 1) : c >> 1 }
        return c
    }

    public static func crc32(_ data: Data) -> UInt32 {
        var c: UInt32 = 0xFFFF_FFFF
        for b in data { c = crcTable[Int((c ^ UInt32(b)) & 0xff)] ^ (c >> 8) }
        return c ^ 0xFFFF_FFFF
    }

    /// gzip = 10-byte header, raw deflate, CRC32 (LE), ISIZE (LE).
    public static func compress(_ input: Data) throws -> Data {
        var out = Data([0x1f, 0x8b, 0x08, 0x00, 0, 0, 0, 0, 0x00, 0xff])
        out.append(try rawDeflate(input))
        var crc = crc32(input).littleEndian
        var size = UInt32(truncatingIfNeeded: input.count).littleEndian
        withUnsafeBytes(of: &crc) { out.append(contentsOf: $0) }
        withUnsafeBytes(of: &size) { out.append(contentsOf: $0) }
        return out
    }

    public static func decompress(_ gz: Data) throws -> Data {
        let b = [UInt8](gz)
        guard b.count >= 18, b[0] == 0x1f, b[1] == 0x8b, b[2] == 8 else { throw GzipError.malformed }
        let flags = b[3]
        var pos = 10
        if flags & 0x04 != 0 {
            guard pos + 2 <= b.count else { throw GzipError.malformed }
            pos += 2 + Int(b[pos]) + Int(b[pos + 1]) << 8
        }
        for bit: UInt8 in [0x08, 0x10] where flags & bit != 0 {
            while pos < b.count, b[pos] != 0 { pos += 1 }
            pos += 1
        }
        if flags & 0x02 != 0 { pos += 2 }
        guard pos < b.count - 8 else { throw GzipError.malformed }
        let deflated = Data(b[pos..<(b.count - 8)])
        let out = try rawInflate(deflated)
        let tail = Data(b[(b.count - 8)...])
        let crc = UInt32(tail[tail.startIndex]) | UInt32(tail[tail.startIndex + 1]) << 8
            | UInt32(tail[tail.startIndex + 2]) << 16 | UInt32(tail[tail.startIndex + 3]) << 24
        guard crc == crc32(out) else { throw GzipError.crcMismatch }
        return out
    }

    private static func rawDeflate(_ input: Data) throws -> Data {
        if input.isEmpty { return Data([0x03, 0x00]) }  // an empty final fixed block
        let capacity = input.count + input.count / 8 + 1024
        let dst = UnsafeMutablePointer<UInt8>.allocate(capacity: capacity)
        defer { dst.deallocate() }
        let n = input.withUnsafeBytes { src -> Int in
            compression_encode_buffer(dst, capacity, src.bindMemory(to: UInt8.self).baseAddress!, input.count, nil, COMPRESSION_ZLIB)
        }
        guard n > 0 else { throw GzipError.compressFailed }
        return Data(bytes: dst, count: n)
    }

    private static func rawInflate(_ input: Data) throws -> Data {
        let streamPtr = UnsafeMutablePointer<compression_stream>.allocate(capacity: 1)
        defer { streamPtr.deallocate() }
        var status = compression_stream_init(streamPtr, COMPRESSION_STREAM_DECODE, COMPRESSION_ZLIB)
        guard status != COMPRESSION_STATUS_ERROR else { throw GzipError.inflateFailed }
        defer { compression_stream_destroy(streamPtr) }
        let bufSize = 64 * 1024
        let buf = UnsafeMutablePointer<UInt8>.allocate(capacity: bufSize)
        defer { buf.deallocate() }
        var out = Data()
        try input.withUnsafeBytes { (raw: UnsafeRawBufferPointer) in
            let base = raw.bindMemory(to: UInt8.self).baseAddress
            streamPtr.pointee.src_ptr = base ?? UnsafePointer(buf)
            streamPtr.pointee.src_size = input.count
            repeat {
                streamPtr.pointee.dst_ptr = buf
                streamPtr.pointee.dst_size = bufSize
                status = compression_stream_process(streamPtr, Int32(COMPRESSION_STREAM_FINALIZE.rawValue))
                switch status {
                case COMPRESSION_STATUS_OK, COMPRESSION_STATUS_END:
                    out.append(buf, count: bufSize - streamPtr.pointee.dst_size)
                default:
                    throw GzipError.inflateFailed
                }
            } while status == COMPRESSION_STATUS_OK
        }
        return out
    }
}
