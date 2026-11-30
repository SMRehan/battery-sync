import Foundation

// The Mac-to-Mac link (docs/design/mac-to-mac-link.md): the sealed frame's contents (section 6) and the helpers that turn this
// Mac's readings into one and back. Pure; no I/O.

/// Where to reach the sender over Tailscale (section 6, `net`), refreshed in every authenticated frame.
public struct PeerNet: Codable, Equatable, Sendable {
    public var tailscaleName: String?
    public var port: Int?
    public init(tailscaleName: String? = nil, port: Int? = nil) { self.tailscaleName = tailscaleName; self.port = port }
}

/// A device the sending Mac reads itself. Wider than the phone's `BtDevice` JSON: it carries the minor type, vendor and
/// product ids and whether the device is connected, which the receiver needs to join and label rows.
public struct PeerDevice: Codable, Equatable, Sendable {
    public var addr: String?
    public var name: String
    public var kind: String
    public var minorType: String?
    public var level: Int?
    public var left: Int?
    public var right: Int?
    public var caseLevel: Int?
    public var leftCharging: Bool?
    public var rightCharging: Bool?
    public var caseCharging: Bool?
    public var charging: Bool?
    public var readingAtMs: Int64
    public var src: String?
    public var connected: Bool?
    public var vid: Int?
    public var pid: Int?
    /// The Mac that first read the row. Senders leave it out (they send only their own readings); a receiver drops a row whose
    /// origin is itself (loop guard) or anyone but the sender (one hop only).
    public var origin: String?

    public init(addr: String? = nil, name: String, kind: String = "OTHER", minorType: String? = nil, level: Int? = nil, left: Int? = nil,
                right: Int? = nil, caseLevel: Int? = nil, leftCharging: Bool? = nil, rightCharging: Bool? = nil, caseCharging: Bool? = nil,
                charging: Bool? = nil, readingAtMs: Int64, src: String? = nil, connected: Bool? = nil, vid: Int? = nil, pid: Int? = nil,
                origin: String? = nil) {
        self.addr = addr; self.name = name; self.kind = kind; self.minorType = minorType; self.level = level; self.left = left
        self.right = right; self.caseLevel = caseLevel; self.leftCharging = leftCharging; self.rightCharging = rightCharging
        self.caseCharging = caseCharging; self.charging = charging; self.readingAtMs = readingAtMs; self.src = src
        self.connected = connected; self.vid = vid; self.pid = pid; self.origin = origin
    }

    /// A device this Mac reads itself, as sent to a peer (connected: every device the Mac lists is connected).
    public init(_ d: BtDevice, connected: Bool = true) {
        self.init(addr: normalizeAddress(d.addr), name: d.name, kind: d.kind.rawValue, minorType: d.minorType, level: d.level, left: d.left,
                  right: d.right, caseLevel: d.caseLevel, leftCharging: d.leftCharging, rightCharging: d.rightCharging,
                  caseCharging: d.caseCharging, charging: d.charging, readingAtMs: d.readingAtMs, src: d.src, connected: connected,
                  vid: d.vendorId, pid: d.productId)
    }

    /// The Mac's device record (for display only: never for history, the phone or alerts).
    public var asBtDevice: BtDevice {
        BtDevice(addr: normalizeAddress(addr), name: name, kind: DeviceKind(rawValue: kind) ?? .other, level: level, left: left, right: right,
                 caseLevel: caseLevel, leftCharging: leftCharging, rightCharging: rightCharging, caseCharging: caseCharging,
                 readingAtMs: readingAtMs, src: "peer", minorType: minorType, charging: charging, vendorId: vid, productId: pid)
    }

    /// A reading the phone, the watch, Home Assistant or another Mac supplied is never a peer's own.
    static let foreignSources: Set<String> = ["phone", "watch", "ha", "mac", "peer", "relay"]

    enum CodingKeys: String, CodingKey {
        case addr, name, kind, minorType, level, left, right
        case caseLevel = "case"
        case leftCharging, rightCharging, caseCharging, charging, readingAtMs, src, connected, vid, pid, origin
    }
}

/// The sealed plaintext (after gunzip): the sender's battery, its own route and the devices it reads itself.
public struct PeerFrameDocument: Codable, Equatable, Sendable {
    public var v: Int
    public var mac: SnapshotDocument.Mac
    public var net: PeerNet?
    public var devices: [PeerDevice]

    public init(identity: MacIdentity, battery: MacBattery?, net: PeerNet?, devices: [PeerDevice]) {
        v = 1
        mac = SnapshotDocument.Mac(id: identity.id.lowercased(), name: identity.name, model: identity.model.isEmpty ? nil : identity.model, battery: battery)
        self.net = net; self.devices = devices
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        v = try c.decodeIfPresent(Int.self, forKey: .v) ?? 1
        mac = try c.decode(SnapshotDocument.Mac.self, forKey: .mac)
        net = try c.decodeIfPresent(PeerNet.self, forKey: .net)
        devices = try c.decodeIfPresent([PeerDevice].self, forKey: .devices) ?? []
    }

    enum CodingKeys: String, CodingKey { case v, mac, net, devices }

    public func jsonData() throws -> Data {
        let enc = JSONEncoder()
        enc.outputFormatting = [.sortedKeys, .withoutEscapingSlashes]
        return try enc.encode(self)
    }
}

public enum PeerFrameCodec {
    /// A sealed BLE frame stays within this many bytes (section 5).
    public static let bleSealedLimit = 512
    public static let tagLength = 16
    /// What a gunzipped frame may be (the wire limit is 64 KiB compressed; a bomb is dropped unread).
    public static let maxPlainBytes = 1 << 20

    /// gzip of the UTF-8 JSON, as long as it fits `maxSealed` once sealed (body + 16-byte tag): the model name goes first, then the
    /// devices with the oldest readings one at a time, then the route. The Mac's own battery always stays.
    public static func encode(_ doc: PeerFrameDocument, maxSealed: Int? = nil) throws -> Data {
        var d = doc
        var body = try Gzip.compress(try d.jsonData())
        guard let maxSealed else { return body }
        func fits() -> Bool { body.count + tagLength <= maxSealed }
        if !fits() { d.mac.model = nil; body = try Gzip.compress(try d.jsonData()) }
        if !fits() {
            d.devices.sort { $0.readingAtMs > $1.readingAtMs }
            while !fits(), !d.devices.isEmpty {
                d.devices.removeLast()
                body = try Gzip.compress(try d.jsonData())
            }
        }
        if !fits() { d.net = nil; body = try Gzip.compress(try d.jsonData()) }
        return body
    }

    /// The document in a gzip body; nil for anything malformed or too large.
    public static func decode(_ gz: Data) -> PeerFrameDocument? {
        let b = Data(gz)
        guard b.count >= 18, b[b.startIndex] == 0x1f else { return nil }
        let t = b.endIndex
        let isize = UInt32(b[t - 4]) | UInt32(b[t - 3]) << 8 | UInt32(b[t - 2]) << 16 | UInt32(b[t - 1]) << 24
        guard isize <= maxPlainBytes, let raw = try? Gzip.decompress(b) else { return nil }
        return try? JSONDecoder().decode(PeerFrameDocument.self, from: raw)
    }
}

/// A peer's identity string for joining rows (section 7), the same shape the phone uses for address-less Mac devices.
public enum PeerIdentity {
    public static func nameKey(_ name: String?) -> String { (name ?? "").trimmingCharacters(in: .whitespaces).lowercased() }

    /// `bt:<normalised address>` when an address is known, else `macdev:<name>|<KIND>`.
    public static func key(addr: String?, name: String, kind: String) -> String {
        if let a = normalizeAddress(addr) { return "bt:\(a)" }
        return "macdev:\(nameKey(name))|\(kind.uppercased())"
    }
}

/// A peer's last exchange as the display layer sees it.
public struct PeerSnapshot: Equatable, Sendable {
    public var macId: String
    public var name: String
    public var doc: PeerFrameDocument
    /// When the frame arrived (peer reading times are clamped to it).
    public var receivedAtMs: Int64
    /// "Wi-Fi", "Tailscale" or "Bluetooth".
    public var transport: String?

    public init(macId: String, name: String, doc: PeerFrameDocument, receivedAtMs: Int64, transport: String? = nil) {
        self.macId = macId; self.name = name; self.doc = doc; self.receivedAtMs = receivedAtMs; self.transport = transport
    }
}
