import BatterySyncMacCore
import Foundation
import Network

/// `--peer-loopback-demo`: two instances of the Mac-to-Mac link on this Mac with separate data folders, paired with a fixed test key
/// (test-only: never a real key, nothing in the Keychain), talking TCP over loopback. Prints what each lists of the other, then
/// stops both and removes the folders. No Bluetooth, no Bonjour, no Local Network prompt, nothing left running.
func peerLoopbackDemo() -> Never {
    let done = DispatchSemaphore(value: 0)
    Task.detached {
        await runPeerLoopbackDemo()
        done.signal()
    }
    done.wait()
    exit(0)
}

private func runPeerLoopbackDemo() async {
    let idA = "00000000-0000-4000-8000-00000000000a", idB = "00000000-0000-4000-8000-00000000000b"
    let key = Data((0..<32).map { UInt8(($0 * 5 + 3) % 256) })
    let now = Int64(Date().timeIntervalSince1970 * 1000)
    let root = FileManager.default.temporaryDirectory.appendingPathComponent("battery-sync-peer-demo-\(UUID().uuidString)", isDirectory: true)
    struct Side { let id: String, name: String, own: [BtDevice], battery: MacBattery, store: PeerStore, keys: MemoryPeerKeyStore, service: PeerLinkService }
    func make(_ id: String, _ name: String, _ own: [BtDevice], level: Int, dir: String) -> Side {
        let url = root.appendingPathComponent(dir, isDirectory: true)
        try? FileManager.default.createDirectory(at: url, withIntermediateDirectories: true)
        let store = PeerStore(directory: url), keys = MemoryPeerKeyStore()
        var c = PeerLinkService.Config()
        c.port = 0; c.bonjour = false; c.allowLoopback = true; c.autoSchedule = false; c.lookUpTailscaleName = false
        let battery = MacBattery(level: level, charging: false, external: false, healthPct: 94, cycles: 212)
        let svc = PeerLinkService(identity: { MacIdentity(id: id, name: name, model: "") }, keys: keys, store: store, config: c, frameSource: { (battery, own) })
        return Side(id: id, name: name, own: own, battery: battery, store: store, keys: keys, service: svc)
    }
    // The fixture: Mac A reads a keyboard that has no Bluetooth address (the K6 case, published by a helper); Mac B reads a mouse.
    let a = make(idA, "Test Mac A", [BtDevice(name: "Test Keyboard", kind: .other, level: 69, readingAtMs: now - 120_000, src: "accessory", minorType: "Keyboard", vendorId: 1452, productId: 591)], level: 81, dir: "mac-a")
    let b = make(idB, "Test Mac B", [BtDevice(addr: "02:00:5E:10:00:09", name: "Test Mouse", kind: .other, level: 41, readingAtMs: now - 30_000, src: "profiler", minorType: "Mouse")], level: 55, dir: "mac-b")
    a.keys.save(macId: idB, name: b.name, key: key)
    b.keys.save(macId: idA, name: a.name, key: key)
    a.service.start(); b.service.start()
    for _ in 0..<200 where a.service.listeningPort == 0 || b.service.listeningPort == 0 { try? await Task.sleep(nanoseconds: 20_000_000) }
    print("data folders: \(root.path)")
    print("Test Mac A listens on 127.0.0.1:\(a.service.listeningPort), Test Mac B on 127.0.0.1:\(b.service.listeningPort)")
    guard let port = NWEndpoint.Port(rawValue: UInt16(b.service.listeningPort)) else { return }
    a.service.testEndpoints = [idB: [.hostPort(host: "127.0.0.1", port: port)]]
    let result = await a.service.exchange(with: idB)
    print("exchange (Test Mac A calls the higher id): \(result)")
    try? await Task.sleep(nanoseconds: 200_000_000)
    for (me, label) in [(a, "Test Mac A"), (b, "Test Mac B")] {
        let d = PeerMerge.build(own: me.own, phone: nil, phoneReceivedAtMs: nil, ownMacId: me.id, peers: me.store.snapshots(), nowMs: Int64(Date().timeIntervalSince1970 * 1000))
        print("\n\(label) shows:")
        for dev in d.shown { print("  \(dev.device.name) · \(dev.device.level ?? 0)% · reads it itself") }
        for s in d.sections {
            let st = me.store.state(for: s.macId)
            print("  \(s.name): \(s.battery?.device.level ?? 0)% · \(PeerText.link(transport: st?.lastTransport, lastExchangeMs: st?.lastExchangeMs, nowMs: Int64(Date().timeIntervalSince1970 * 1000)))")
            for r in s.devices { print("    \(r.shown.device.name) · \(r.shown.device.level ?? 0)% · \(PeerText.deviceLine(r, nowMs: Int64(Date().timeIntervalSince1970 * 1000)))") }
        }
    }
    a.service.stop(); b.service.stop()
    try? await Task.sleep(nanoseconds: 200_000_000)
    try? FileManager.default.removeItem(at: root)
    print("\nstopped both; data folders removed")
}
