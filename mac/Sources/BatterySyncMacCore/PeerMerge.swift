import Foundation

// Identity, joins and display-only peer rows (docs/design/mac-to-mac-link.md section 7). Everything here is pure and only builds what
// the status window and the widgets show: peer rows never go into history, the snapshot or HISTORY sent to the phone, or the
// low-battery alerts. The caller keeps recording `history.recordDevices(own)` on this Mac's own readings only.

/// A device on another Mac, as listed under that Mac.
public struct PeerRow: Equatable, Sendable {
    /// The values shown (`phoneSource` "mac" and `via` = the peer's name, so the widgets say "via <Mac>").
    public var shown: ShownDevice
    /// The Mac the device is connected to.
    public var onMac: String
    /// Older than `PeerMerge.staleMs`: its age shows and the row greys out.
    public var stale: Bool
    /// How the peer itself read it (profiler, ioreg, hid, accessory), for the row's source glyph.
    public var readerSource: String? = nil
}

/// One paired peer Mac in the status window: its battery and the devices it reads that this Mac does not see.
public struct PeerSection: Equatable, Sendable {
    public var macId: String
    public var name: String
    /// The peer's own battery row; nil when the phone's relay of it is fresher (the relay row stays in `otherMacs`).
    public var battery: ShownDevice?
    public var batteryFacts: MacBattery?
    public var devices: [PeerRow]
    public var receivedAtMs: Int64
    public var transport: String?
}

/// What the Mac shows, built from its own readings, the phone's snapshot and the paired peers' last frames.
public struct DisplayModel: Equatable, Sendable {
    /// This Mac's devices, with fresher phone and peer values filled in.
    public var shown: [ShownDevice]
    /// The phone's own devices, and relayed devices no direct peer link replaced.
    public var phoneOnly: [ShownDevice]
    /// Other Macs known only through the phone's relay.
    public var otherMacs: [ShownDevice]
    /// Directly linked peers (display only).
    public var sections: [PeerSection]

    /// What the low-battery alerts see: never a peer row (the Mac that reads the device notifies).
    public var alertRows: [ShownDevice] { shown + phoneOnly + otherMacs }

    /// What the widgets see: everything, peer rows labelled "via <Mac>".
    public var widgetRows: [ShownDevice] {
        shown + phoneOnly + otherMacs + sections.flatMap { s in (s.battery.map { [$0] } ?? []) + s.devices.map(\.shown) }
    }
}

public enum PeerMerge {
    /// A device on a peer older than this greys out and shows its age instead of the time.
    public static let staleMs: Int64 = 30 * 60_000
    /// A peer value must be MORE than this much newer than this Mac's to replace it (same tolerance as the phone merge).
    public static let tolerance: Int64 = PhoneMerge.tolerance

    // MARK: Entry

    public static func build(own: [BtDevice], phone: PhoneSnapshotDocument?, phoneReceivedAtMs: Int64?, ownMacId: String?,
                             peers: [PeerSnapshot], nowMs: Int64) -> DisplayModel {
        let peers = peers.compactMap { sanitized($0, ownMacId: ownMacId) }
        let (filteredPhone, suppressed) = reconcileRelays(phone: phone, phoneReceivedAtMs: phoneReceivedAtMs, peers: peers)
        let r = PhoneMerge.merge(mac: own, phone: filteredPhone, receivedAtMs: phoneReceivedAtMs, ownMacId: ownMacId)
        var shown = r.merged
        var sections: [PeerSection] = []
        for p in peers.sorted(by: { $0.name.lowercased() < $1.name.lowercased() }) {
            var rows: [PeerRow] = []
            for (i, pd) in p.doc.devices.enumerated() where !(suppressed.devices[p.macId]?.contains(i) ?? false) {
                if let j = shown.indices.first(where: { joins(shown[$0], pd) }) {
                    shown[j] = combine(shown[j], pd, peer: p)
                } else {
                    rows.append(row(pd, peer: p, nowMs: nowMs))
                }
            }
            rows.sort { ($0.shown.connected ? 0 : 1, $0.shown.device.name.lowercased()) < ($1.shown.connected ? 0 : 1, $1.shown.device.name.lowercased()) }
            sections.append(PeerSection(macId: p.macId, name: p.name, battery: suppressed.batteries.contains(p.macId) ? nil : batteryRow(p),
                                        batteryFacts: p.doc.mac.battery, devices: rows, receivedAtMs: p.receivedAtMs, transport: p.transport))
        }
        return DisplayModel(shown: shown, phoneOnly: r.phoneOnly, otherMacs: r.otherMacs, sections: sections)
    }

    // MARK: Sanitising (loop guard, one hop)

    /// A frame must come from the authenticated peer (`mac.id` is that peer) and carries only the peer's own readings: a row
    /// that says it came from this Mac or from anyone else, or whose source is a phone, watch, Home Assistant or Mac relay, is dropped.
    static func sanitized(_ p: PeerSnapshot, ownMacId: String?) -> PeerSnapshot? {
        guard p.doc.mac.id.lowercased() == p.macId.lowercased(), p.macId.lowercased() != ownMacId?.lowercased() else { return nil }
        var out = p
        out.macId = p.macId.lowercased()
        out.doc.devices = p.doc.devices.filter { d in
            if let o = d.origin, !o.isEmpty { return false }
            if let s = d.src, PeerDevice.foreignSources.contains(s) { return false }
            return true
        }
        return out
    }

    // MARK: Relay replaced by direct

    struct Suppressed {
        /// peer id -> indexes in that peer's devices whose relayed copy is fresher (the direct row stays out).
        var devices: [String: Set<Int>] = [:]
        /// peers whose own battery relay is fresher.
        var batteries: Set<String> = []
    }

    /// A phone-relayed row whose `macId` is a directly paired peer is matched to that peer's direct rows by name and kind within that
    /// peer; the direct row replaces it when at least as fresh, else the relay stays and the direct row is left out. The same for the
    /// peer's own battery row (`mac:<id>`).
    static func reconcileRelays(phone: PhoneSnapshotDocument?, phoneReceivedAtMs: Int64?, peers: [PeerSnapshot]) -> (PhoneSnapshotDocument?, Suppressed) {
        guard var doc = phone else { return (nil, Suppressed()) }
        var sup = Suppressed()
        var keep: [PhoneDevice] = []
        for r in doc.devices {
            guard let p = peers.first(where: { relayBelongs(r, to: $0.macId) }) else { keep.append(r); continue }
            let relayAt = PhoneMerge.clamp(r.readingAtMs, phoneReceivedAtMs)
            if r.isMac {
                if p.receivedAtMs >= relayAt { continue } else { sup.batteries.insert(p.macId); keep.append(r) }
            } else if let i = p.doc.devices.firstIndex(where: { sameDevice($0, r) }) {
                let directAt = min(p.doc.devices[i].readingAtMs, p.receivedAtMs)
                if directAt >= relayAt { continue } else { sup.devices[p.macId, default: []].insert(i); keep.append(r) }
            } else {
                keep.append(r)
            }
        }
        doc.devices = keep
        return (doc, sup)
    }

    static func relayBelongs(_ r: PhoneDevice, to macId: String) -> Bool {
        r.macId?.lowercased() == macId || r.id.lowercased() == "mac:\(macId)"
    }

    static func sameDevice(_ d: PeerDevice, _ r: PhoneDevice) -> Bool {
        if let a = normalizeAddress(r.addr), let b = normalizeAddress(d.addr) { return a == b }
        return PeerIdentity.nameKey(d.name) == PeerIdentity.nameKey(r.name) && (r.kind == nil || r.kind?.uppercased() == d.kind.uppercased())
    }

    // MARK: Joins

    /// Same `bt:` key joins. An address-less row joins an address row only when vendor id, product id and name all match. Two
    /// address-less rows (from different Macs) join only when they name the same device and are not both connected.
    static func joins(_ own: ShownDevice, _ pd: PeerDevice) -> Bool {
        let d = own.device
        let a = normalizeAddress(d.addr), b = normalizeAddress(pd.addr)
        switch (a, b) {
        case let (a?, b?): return a == b
        case (nil, nil):
            let same = PeerIdentity.nameKey(d.name) == PeerIdentity.nameKey(pd.name) && d.kind.rawValue.uppercased() == pd.kind.uppercased()
            return same && !(own.connected && (pd.connected ?? true))
        default:
            guard let v1 = d.vendorId, let p1 = d.productId, let v2 = pd.vid, let p2 = pd.pid else { return false }
            return v1 == v2 && p1 == p2 && PeerIdentity.nameKey(d.name) == PeerIdentity.nameKey(pd.name)
        }
    }

    /// Per value: this Mac's own wins on a tie; the peer's replaces it when it has none or is MORE than 30 s newer. Peer times are
    /// clamped to the receive time.
    static func combine(_ own: ShownDevice, _ pd: PeerDevice, peer: PeerSnapshot) -> ShownDevice {
        let d = own.device
        let peerAt = min(pd.readingAtMs, peer.receivedAtMs)
        let newer = peerAt - d.readingAtMs > tolerance
        var out = d
        var from = own.fromPhone
        var supplied = false
        func pick<T>(_ key: String, _ mine: T?, _ theirs: T?) -> T? {
            guard let theirs else { return mine }
            if mine == nil || newer { from.insert(key); supplied = true; return theirs }
            return mine
        }
        out.level = pick("level", d.level, pd.level)
        out.left = pick("left", d.left, pd.left)
        out.right = pick("right", d.right, pd.right)
        out.caseLevel = pick("case", d.caseLevel, pd.caseLevel)
        out.leftCharging = pick("leftCharging", d.leftCharging, pd.leftCharging)
        out.rightCharging = pick("rightCharging", d.rightCharging, pd.rightCharging)
        out.caseCharging = pick("caseCharging", d.caseCharging, pd.caseCharging)
        if out.vendorId == nil { out.vendorId = pd.vid }
        if out.productId == nil { out.productId = pd.pid }
        var s = own
        s.device = out
        s.fromPhone = from
        if supplied {
            s.readingAtMs = max(own.readingAtMs, peerAt)
            s.via = peer.name
            s.state = nil
        }
        return s
    }

    // MARK: Rows

    static func row(_ pd: PeerDevice, peer: PeerSnapshot, nowMs: Int64) -> PeerRow {
        var dev = pd.asBtDevice
        let at = min(pd.readingAtMs, peer.receivedAtMs)
        dev.readingAtMs = at
        let shown = ShownDevice(device: dev, state: nil, readingAtMs: at, fromPhone: ["level", "left", "right", "case"], phoneSource: "mac",
                                connected: pd.connected ?? true, via: peer.name)
        return PeerRow(shown: shown, onMac: peer.name, stale: nowMs - at > staleMs, readerSource: pd.src)
    }

    static func batteryRow(_ p: PeerSnapshot) -> ShownDevice? {
        guard let b = p.doc.mac.battery else { return nil }
        let state = b.charging ? "CHARGING" : (b.external ? (b.level >= 100 ? "FULL" : "NOT_CHARGING") : "DISCHARGING")
        let dev = BtDevice(name: p.name, kind: .laptop, level: b.level, readingAtMs: p.receivedAtMs, src: "peer")
        return ShownDevice(device: dev, state: state, readingAtMs: p.receivedAtMs, fromPhone: ["level"], phoneSource: "mac", connected: true, via: p.name)
    }
}

// MARK: Words

public enum PeerText {
    /// "14:43", 24-hour, in `timeZone`.
    public static func clock(_ ms: Int64, timeZone: TimeZone = .current) -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_GB")
        f.timeZone = timeZone
        f.dateFormat = "HH:mm"
        return f.string(from: Date(timeIntervalSince1970: Double(ms) / 1000))
    }

    /// The second line of a device listed under another Mac: charge or part words, then the time of the reading (its age when older
    /// than 30 minutes or the device is no longer connected), then "on M1".
    /// - Parameter partsAsText: false when the window draws the earbud parts itself (bud glyphs with their levels).
    public static func deviceLine(_ r: PeerRow, nowMs: Int64, timeZone: TimeZone = .current, partsAsText: Bool = true) -> String {
        var parts: [String] = []
        let dev = r.shown.device
        if dev.hasParts {
            if !partsAsText {
            } else {
            var p: [String] = []
            if let l = dev.left { p.append("L \(l)%" + (dev.leftCharging == true ? " charging" : "")) }
            if let rr = dev.right { p.append("R \(rr)%" + (dev.rightCharging == true ? " charging" : "")) }
            if let c = dev.caseLevel { p.append("Case \(c)%") }
            parts.append(p.joined(separator: " · "))
            }
        } else if dev.charging == true {
            parts.append("Charging")
        }
        let at = r.shown.readingAtMs
        parts.append(r.stale || !r.shown.connected ? StatusText.age(at, nowMs: nowMs) : clock(at, timeZone: timeZone))
        parts.append("on \(r.onMac)")
        return parts.joined(separator: " · ")
    }

    /// "Wi-Fi", "Tailscale", "Bluetooth", or "Last seen 2 h ago" once the last exchange is older than two cadences.
    public static func link(transport: String?, lastExchangeMs: Int64?, nowMs: Int64) -> String {
        guard let last = lastExchangeMs else { return "Not reached yet" }
        if nowMs - last <= 12 * 60_000, let t = transport { return t }
        return "Last seen \(StatusText.age(last, nowMs: nowMs))"
    }

    /// "Health 94% · 212 cycles" for a peer's battery.
    public static func facts(_ b: MacBattery) -> String? {
        var parts: [String] = []
        if let h = b.healthPct { parts.append(String(format: "Health %.0f%%", h)) }
        if let c = b.cycles { parts.append("\(c) cycles") }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }
}
