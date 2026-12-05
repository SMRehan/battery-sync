import AppKit
import BatterySyncMacCore
import BatterySyncWidgetData
import Foundation
import ServiceManagement
import SwiftUI
import WidgetKit

/// `--data-dir <path>`: a separate data folder (and Keychain services) for a second instance on this Mac. Parsed before anything reads the folder.
if let i = CommandLine.arguments.firstIndex(of: "--data-dir"), i + 1 < CommandLine.arguments.count {
    AppState.directoryOverride = URL(fileURLWithPath: CommandLine.arguments[i + 1], isDirectory: true)
}

/// `--dump-snapshot`: print the current snapshot JSON (Mac battery + connected devices; no BLE, no pairing) and exit.
func dumpSnapshot() -> Never {
    let directory = AppState.defaultDirectory()
    let id = AppState.existingMacId(directory: directory) ?? "(generated at first app launch)"
    let identity = MacIdentity(id: id, name: MacInfo.computerName(), model: MacInfo.hardwareModel())
    // What the app would send, without writing anything: the remembered addresses are used, new ones are kept in memory only.
    let book = DeviceAddressBook(directory: directory, readOnly: true)
    let devices = DeviceReaders.readAll(DeviceReaders.readers(learningInto: book), book: book)
    let doc = SnapshotDocument(identity: identity, battery: MacBatteryReader.read(), devices: devices)
    do {
        print(try doc.prettyJSON())
        exit(0)
    } catch {
        FileHandle.standardError.write(Data("snapshot failed: \(error)\n".utf8))
        exit(1)
    }
}

/// `--fixture-status [n]`: dev aid. Packs a fixture phone snapshot of `n` devices (default 20) into frames like the phone does, feeds
/// them through the real store (in a temporary folder, shuffled), merges them with three fixture Mac devices and prints what the
/// status window would list. Touches no Bluetooth and none of the app's own files.
func fixtureStatus(count n: Int) -> Never {
    let now = Int64(Date().timeIntervalSince1970 * 1000)
    let key = Data((0..<32).map { UInt8($0) }), phoneId = Data(repeating: 7, count: 16)
    let dir = FileManager.default.temporaryDirectory.appendingPathComponent("bs-fixture-\(UUID().uuidString)")
    try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: dir) }
    var devices = PhoneFixture.devices(count: n - 1, nowMs: now - 5_000)
    devices.append(PhoneDevice(id: "macdev:keychron k6|OTHER", name: "Keychron K6", kind: "OTHER", level: 42, connected: true, readingAtMs: now - 60_000, src: "mac", macId: "mini", via: "Mac mini", vid: 1452, pid: 591))
    do {
        let frames = try PhoneFixture.frames(key: key, seq: UInt64(now), sentAtMs: UInt64(now), phone: PhoneInfo(name: "Pixel 8", level: 64, state: "DISCHARGING", readingAtMs: now - 5_000), devices: devices)
        print("phone snapshot: \(devices.count) devices in \(frames.count) frames (\(frames.map { "\($0.count) B" }.joined(separator: ", ")))")
        let store = PhoneStore(directory: dir, nowMs: now)
        for (i, f) in ([frames[0]] + frames.dropFirst().reversed()).enumerated() {
            if f[0] == MacProtocol.phonePartType, let p = MacProtocol.parsePhonePart(f, key: key) { store.accept(part: p, phoneId: phoneId, nowMs: now + Int64(i)) }
            else if let p = MacProtocol.parsePhoneFrame(f, key: key) { store.accept(p, phoneId: phoneId, nowMs: now + Int64(i)) }
        }
        let mac = [BtDevice(addr: "02:00:5E:10:00:00", name: "Bluetooth device 0", level: 70, readingAtMs: now - 600_000, src: "profiler"),
                   BtDevice(name: "Keychron K6", kind: .other, level: 40, readingAtMs: now - 300_000, src: "accessory", vendorId: 1452, productId: 591),
                   BtDevice(addr: "02:00:5E:10:00:03", name: "Bluetooth device 3", level: 60, readingAtMs: now - 100_000, src: "ioreg")]
        let r = PhoneMerge.merge(mac: mac, phone: store.document, receivedAtMs: store.receivedAtMs, ownMacId: "me")
        print("on the Mac: \(r.merged.count) it reads itself, \(r.phoneOnly.count) only the phone has = \(r.merged.count + r.phoneOnly.count) devices")
        for d in r.merged + r.phoneOnly { print("  \(d.device.name): \(d.device.level.map { "\($0)%" } ?? "no level") · \(StatusText.deviceLine(d, nowMs: now))") }
        exit(0)
    } catch {
        FileHandle.standardError.write(Data("fixture failed: \(error)\n".utf8)); exit(1)
    }
}

/// `--status`: what the status window shows, as text, read without starting Bluetooth or changing any state.
func printStatus() -> Never {
    let dir = AppState.defaultDirectory()
    let stored = AppState.existing(directory: dir)
    let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "dev"
    var lines = ["battery-sync for Mac \(version)"]
    lines.append("Running: " + (InstanceLock.isHeld(directory: dir) ? "yes" : "no"))
    if let b = MacBatteryReader.read() {
        var facts = ["\(b.level)%", b.charging ? "charging" : (b.external ? "plugged in" : "on battery")]
        if let h = b.healthPct { facts.append(String(format: "health %.0f%%", h)) }
        if let c = b.cycles { facts.append("\(c) cycles") }
        if let f = b.fullMah, let d = b.designMah { facts.append("\(f) of \(d) mAh") }
        if let cond = b.condition { facts.append(cond) }
        if let t = b.tempC { facts.append(String(format: "%.1f °C", t)) }
        lines.append("Mac battery: " + facts.joined(separator: " · "))
    } else {
        lines.append("Mac battery: none found")
    }
    let phones = PeerLinkModel.standardPhoneKeyStore().allPhoneIds().count
    lines.append("Paired phones: \(phones)")
    // Reads every key with prompts off: shows nothing, prints no key bytes.
    let services = PeerLinkModel.keyServices()
    let keys = KeyAccessCheck.run(reader: SystemKeychainReader(), phoneService: services.phone, peerService: services.peers, allowUI: false)
    var keyLine = keys.statusLine
    if keys.needsAllow, let until = AppState.existingKeySnooze(directory: dir), until > Date() {
        keyLine = keyLine.replacingOccurrences(of: "(macOS asks after each update)", with: "(macOS asks after each update) (snoozed until \(Format.stamp(Int64(until.timeIntervalSince1970 * 1000))))")
    }
    lines.append(keyLine)
    lines.append("Last sync: " + (stored?.lastSyncMs.map { "\(Format.stamp($0)) (\(Format.ago(from: $0)))" } ?? "never"))
    let h = HistorySummary.read(directory: dir, ackMs: stored?.historyAckMs)
    var hist = "History: \(h.count) readings"
    if let o = h.oldestMs, let n = h.newestMs { hist += " from \(Format.stamp(o)) to \(Format.stamp(n))" }
    if let a = stored?.historyAckMs { hist += "; the phone has them through \(Format.stamp(a)), \(h.newerThanAck) waiting" }
    else if phones > 0 { hist += "; the phone has not fetched any yet" }
    lines.append(hist)
    let phone = PhoneStore.peek(directory: dir)
    if let p = phone.doc?.phone, let level = p.level {
        let at = PhoneMerge.clamp(p.readingAtMs, phone.receivedAtMs)
        lines.append("Phone: \(p.name ?? "phone") \(level)% · " + StatusText.phoneLine(p, readingAtMs: at, nowMs: Int64(Date().timeIntervalSince1970 * 1000)))
        for d in phone.doc?.devices ?? [] {
            let age = StatusText.age(PhoneMerge.clamp(d.readingAtMs, phone.receivedAtMs), nowMs: Int64(Date().timeIntervalSince1970 * 1000))
            lines.append("  \(d.name ?? d.id): \(d.level.map { "\($0)%" } ?? "no level")\(StatusText.charge(d.state, level: d.level).map { " · \($0)" } ?? "") · \(StatusText.sourceName(d.src)) · \(age)")
        }
    } else {
        lines.append("Phone: nothing received yet")
    }
    lines.append(contentsOf: peerStatusLines(dir: dir))
    lines.append("Low device notifications: " + (stored == nil ? "off" : (AppState(directory: dir).lowAlerts ? "on" : "off")))
    lines.append("Open at login: " + {
        // From the plist and launchd's job itself: never "on" for a job launchd cannot start.
        switch LoginItem.state() {
        case .on: return "on (launchd job \(LoginAgent.label): \(LoginAgent.describe(LoginItem.jobState())))"
        case .off: return "off"
        case .broken(let why): return "not working: \(why)"
        case .unavailable(let why): return "unavailable (\(why))"
        }
    }())
    print(lines.joined(separator: "\n"))
    exit(0)
}

/// The linked Macs for `--status`: how each was last reached and when, and any hint. Reads the key store and `peers.json` only.
func peerStatusLines(dir: URL, now: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> [String] {
    let paired = PeerLinkModel.standardKeyStore().all()
    var lines = ["Linked Macs: \(paired.count)"]
    let states = Dictionary(uniqueKeysWithValues: PeerStore.peek(directory: dir).map { ($0.macId, $0) })
    for rec in paired {
        let st = states[rec.macId]
        var parts = [PeerText.link(transport: st?.lastTransport, lastExchangeMs: st?.lastExchangeMs, nowMs: now)]
        if let t = st?.lastTransport { parts.append("last used \(t)") }
        if let at = st?.lastExchangeMs { parts.append("last exchange \(Format.stamp(at))") }
        if let b = st?.snapshot?.mac.battery { parts.append("\(b.level)%") }
        if let n = st?.snapshot?.devices.count { parts.append("\(n) devices") }
        if let h = st?.tailscaleHost { parts.append("Tailscale route set") ; _ = h }
        if let hint = st?.hint { parts.append(hint) }
        if st?.cantVerifyAtMs != nil { parts.append("can't verify it") }
        lines.append("  \(st?.name ?? rec.name): " + parts.joined(separator: " · "))
    }
    return lines
}

/// `--render-preview <out.png> [dark] [pair|waiting|unpaired|peers|keyblocked|keysnoozed]`: dev aid, renders the status window (or with `pair`/`waiting` the
/// pairing panel) with sample devices to a PNG and exits. Touches no Bluetooth and records nothing.
@MainActor func renderPreview(path: String, dark: Bool, mode: String?) -> Never {
    NSApplication.shared.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
    // `badge`: the picture a low-battery notification carries for a picked icon (doorbell), as a PNG.
    if mode == "badge", let doorbell = BSGlyph(rawValue: "doorbell"), let png = doorbell.badgePNG() {
        try? png.write(to: URL(fileURLWithPath: path))
        exit(0)
    }
    // `glyphs`: the doorbell next to the speaker (and the other new device glyphs), as badges in one row, to compare art.
    if mode == "glyphs" {
        let keys = ["doorbell", "speaker", "camera", "lock", "thermostat", "light"]
        let side = 240, gap = 24
        let out = NSImage(size: NSSize(width: keys.count * (side + gap) + gap, height: side + 2 * gap))
        out.lockFocus()
        (dark ? NSColor.black : NSColor.white).setFill()
        NSRect(origin: .zero, size: out.size).fill()
        for (i, k) in keys.enumerated() {
            guard let g = BSGlyph(rawValue: k), let png = g.badgePNG(pixels: side), let img = NSImage(data: png) else { continue }
            img.draw(in: NSRect(x: gap + i * (side + gap), y: gap, width: side, height: side))
        }
        out.unlockFocus()
        if let tiff = out.tiffRepresentation, let rep = NSBitmapImageRep(data: tiff), let png = rep.representation(using: .png, properties: [:]) {
            try? png.write(to: URL(fileURLWithPath: path))
        }
        exit(0)
    }
    if mode == "allstates" {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        let view = AnyView(AllStatesSheet(now: now).fixedSize(horizontal: false, vertical: true))
        let renderer = ImageRenderer(content: view.environment(\.colorScheme, dark ? .dark : .light))
        renderer.scale = 2
        if let cg = renderer.cgImage, let png = NSBitmapImageRep(cgImage: cg).representation(using: .png, properties: [:]) {
            try? png.write(to: URL(fileURLWithPath: path))
            exit(0)
        }
        exit(1)
    }
    let model = AppModel(live: false)
    model.macName = "MacBook Pro"  // a sample, never this Mac's own name
    let now = Int64(Date().timeIntervalSince1970 * 1000)
    // `plugged`: a Mac on power at 80 % that macOS holds there (not charging), the phone and a watch plugged in, earbuds with a charging case.
    let plugged = mode == "plugged"
    model.battery = MacBattery(level: plugged ? 80 : 81, charging: false, external: plugged, minutesToEmpty: plugged ? nil : 256, designMah: 6249, fullMah: 5872,
                               healthPct: 94.0, cycles: 212, tempC: 31.2, condition: "Normal")
    model.devices = [
        BtDevice(addr: "02:00:5E:10:00:01", name: "Pixel Buds Pro 2", kind: .earbuds, level: 85, left: 100, right: 98, caseLevel: 85, caseCharging: plugged ? true : nil, readingAtMs: now, src: "profiler", minorType: "Headset"),
        BtDevice(addr: "02:00:5E:10:00:02", name: "MX Master 3", kind: .mouse, level: 12, readingAtMs: now, src: "profiler", minorType: "Mouse"),
        BtDevice(addr: "02:00:5E:10:00:03", name: "Magic Keyboard", kind: .keyboard, level: 73, readingAtMs: now, src: "ioreg", minorType: "Keyboard"),
        // Published to macOS's accessory list by another app (a helper that reads the keyboard itself).
        BtDevice(name: "Test Keys 75", kind: .keyboard, level: 58, readingAtMs: now - 60_000, src: "accessory", minorType: "Keyboard"),
    ]
    model.devicesLoaded = true
    // `noicons` draws the same devices without the icons picked on the phone (the "before" of a comparison).
    func picked(_ key: String) -> String? { mode == "noicons" ? nil : key }
    if mode != "unpaired" {
        let doc = PhoneSnapshotDocument(
            phone: PhoneInfo(name: "Pixel 8", level: 64, state: plugged ? "NOT_CHARGING" : "CHARGING", currentMa: plugged ? nil : 1520, tempC: 31.5, healthPct: 96.5, minutesToFull: 42, readingAtMs: now - 60_000),
            devices: [
                PhoneDevice(id: "02:00:5E:10:00:01", addr: "02:00:5E:10:00:01", name: "Pixel Buds Pro 2", kind: "EARBUDS", level: 80, left: 80, right: 96, caseLevel: 85, readingAtMs: now - 30_000, src: "phone"),
                PhoneDevice(id: "watch", name: "Pixel Watch 3", kind: "WATCH", level: plugged ? 62 : 18, state: plugged ? "NOT_CHARGING" : "DISCHARGING", connected: true, readingAtMs: now - 240_000, src: "watch"),
                PhoneDevice(id: "watchbt:02:00:5E:10:00:06", name: "Running headphones", kind: "HEADPHONES", level: 64, connected: true, readingAtMs: now - 600_000, src: "watch"),
                PhoneDevice(id: "ha:sensor.door_battery", name: "Front door", kind: "OTHER", level: 55, readingAtMs: now - 3 * 3_600_000, src: "ha", icon: picked("doorbell")),
                PhoneDevice(id: "ha:lock.back_door", name: "Back door lock", kind: "OTHER", level: 71, readingAtMs: now - 2 * 3_600_000, src: "ha", icon: picked("lock")),
                PhoneDevice(id: "ha:climate.hall", name: "Hallway thermostat", kind: "OTHER", level: 88, readingAtMs: now - 20 * 60_000, src: "ha", icon: picked("thermostat")),
                PhoneDevice(id: "mac:mini", name: "Mac mini", kind: "LAPTOP", level: 100, state: "FULL", connected: true, readingAtMs: now - 120_000, src: "mac", macId: "mini", via: "Mac mini"),
                PhoneDevice(id: "02:00:5E:10:00:05", addr: "02:00:5E:10:00:05", name: "Magic Trackpad", kind: "OTHER", level: 41, readingAtMs: now - 120_000, src: "mac", macId: "mini", via: "Mac mini"),
            ])
        model.phone = doc.phone
        model.phoneReceivedAtMs = now - 60_000
        let r = PhoneMerge.merge(mac: model.devices, phone: doc, receivedAtMs: now - 60_000)
        model.shown = r.merged
        model.phoneOnly = r.phoneOnly
        model.otherMacs = r.otherMacs
    } else {
        model.shown = PhoneMerge.merge(mac: model.devices, phone: nil, receivedAtMs: nil).merged
    }
    if mode == "peers" {
        let peerDoc = PeerFrameDocument(identity: MacIdentity(id: "00000000-0000-4000-8000-00000000000b", name: "Mac mini", model: ""),
                                        battery: MacBattery(level: 100, charging: false, external: true, healthPct: 97, cycles: 41), net: nil, devices: [
            PeerDevice(name: "Keychron K6", kind: "OTHER", minorType: "Keyboard", level: 69, readingAtMs: now - 5 * 60_000, src: "accessory", connected: true, vid: 1452, pid: 591),
            PeerDevice(addr: "02:00:5E:10:00:07", name: "Magic Trackpad", kind: "OTHER", minorType: "Trackpad", level: 41, readingAtMs: now - 3 * 3_600_000, src: "profiler", connected: false),
        ])
        let snap = PeerSnapshot(macId: "00000000-0000-4000-8000-00000000000b", name: "Mac mini", doc: peerDoc, receivedAtMs: now - 60_000, transport: "Wi-Fi")
        let d = PeerMerge.build(own: model.devices, phone: nil, phoneReceivedAtMs: nil, ownMacId: "00000000-0000-4000-8000-00000000000a", peers: [snap], nowMs: now)
        model.shown = d.shown; model.peerSections = d.sections
        // The sample Mac mini is linked directly here: drop the phone's relay of it, as PeerMerge does for a fresher direct link.
        model.otherMacs = []; model.phoneOnly = model.phoneOnly.filter { $0.phoneSource != "mac" }
        let ps = PeerLinkPeerStatus(macId: snap.macId, name: "Mac mini", transport: "Wi-Fi", lastExchangeMs: now - 60_000, hint: nil, cantVerify: false, tailscaleHost: nil, initiates: true, syncing: false)
        model.peers.setPreview(snapshots: [snap], status: PeerLinkStatus(listening: true, port: 47630, localNetworkNote: nil, pairingOpen: false, pairingSecondsLeft: 0, candidates: [], pairing: nil, lastPairingMessage: nil, tailscaleName: nil, peers: [ps]))
    }
    model.link.bluetoothNote = nil
    model.link.pairedPhones = mode == "unpaired" ? 0 : 1
    model.link.phoneConnected = true
    model.link.lastSyncMs = now - 120_000
    model.historyCount = 4213
    model.historyOldestMs = now - 29 * 86_400_000
    model.historyWaiting = mode == "unpaired" ? 4213 : 0
    model.login = .on
    if mode == "pair" { model.link.pairing = .awaitingUser(code: "482913") }
    if mode == "keyblocked" { model.keyAccess = KeyAccessReport(phone: .needsAllow, peers: .noKeys) }
    if mode == "keysnoozed" { model.keyAccess = KeyAccessReport(phone: .needsAllow, peers: .noKeys); model.keySnoozedUntil = Date().addingTimeInterval(KeyWarningPolicy.snoozeFor) }
    if mode == "waiting" { model.link.pairing = .awaitingPhone(code: "482913") }
    let view: AnyView = (mode == "pair" || mode == "waiting") ? AnyView(PairingView(model: model)) : AnyView(StatusView(model: model, scrolls: false).fixedSize(horizontal: false, vertical: true))
    let renderer = ImageRenderer(content: view.environment(\.colorScheme, dark ? .dark : .light))
    renderer.scale = 2
    if let cg = renderer.cgImage, let png = NSBitmapImageRep(cgImage: cg).representation(using: .png, properties: [:]) {
        try? png.write(to: URL(fileURLWithPath: path))
        exit(0)
    }
    exit(1)
}

/// `--widget-sample`: writes made-up devices to the widgets' snapshot and reloads them (dev aid for the widget gallery and
/// screenshots; the running app overwrites it with real data at its next reading). `--widget-dump` prints the stored snapshot.
func widgetSample(dump: Bool) -> Never {
    if dump {
        guard let (snap, url) = WidgetStore.read(), let data = try? snap.jsonData() else { print("No widget snapshot yet"); exit(1) }
        print(url.path)
        print(String(decoding: data, as: UTF8.self))
        exit(0)
    }
    let written = WidgetStore.write(WidgetSamples.snapshot())
    WidgetCenter.shared.reloadAllTimelines()
    print(written.isEmpty ? "Could not write the widget snapshot" : "Wrote " + written.map(\.path).joined(separator: ", "))
    // Give WidgetKit's XPC a moment before exiting.
    RunLoop.main.run(until: Date().addingTimeInterval(1))
    exit(written.isEmpty ? 1 : 0)
}

let args = CommandLine.arguments
if args.contains("--widget-sample") { widgetSample(dump: false) }
if args.contains("--widget-dump") { widgetSample(dump: true) }
if args.contains("--dump-snapshot") { dumpSnapshot() }
if args.contains("--status") { printStatus() }
if let i = args.firstIndex(of: "--fixture-status") { fixtureStatus(count: (i + 1 < args.count ? Int(args[i + 1]) : nil) ?? 20) }
if args.contains("--hid-battery") { hidBatteryWatch(arguments: args) }
if args.contains("--peer-loopback-demo") { peerLoopbackDemo() }
if let i = args.firstIndex(of: "--render-preview"), i + 1 < args.count {
    let mode = ["pair", "waiting", "unpaired", "peers", "keyblocked", "keysnoozed", "noicons", "badge", "glyphs", "plugged", "allstates"].first { args.contains($0) }
    MainActor.assumeIsolated { renderPreview(path: args[i + 1], dark: args.contains("dark"), mode: mode) }
}

let background = args.contains("--background")
guard let instance = InstanceLock.acquire() else {
    // Already running (the login agent, or a copy opened earlier): opened by hand, ask it to show its window; either way, leave.
    if !background {
        DistributedNotificationCenter.default().postNotificationName(InstanceLock.showStatusNotification, object: nil, userInfo: nil, deliverImmediately: true)
    }
    exit(0)
}
MainActor.assumeIsolated {
    let app = NSApplication.shared
    let delegate = AppDelegate(background: background, instance: instance)
    app.delegate = delegate
    withExtendedLifetime(delegate) { app.run() }
}
