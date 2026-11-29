import BatterySyncMacCore
import AppKit
import Foundation
import SwiftUI

/// `--dump-snapshot`: print the current snapshot JSON (Mac battery + connected devices; no BLE, no pairing) and exit.
func dumpSnapshot() -> Never {
    let directory = AppState.defaultDirectory()
    let id = AppState.existingMacId(directory: directory) ?? "(generated at first app launch)"
    let identity = MacIdentity(id: id, name: MacInfo.computerName(), model: MacInfo.hardwareModel())
    let devices = DeviceMerger.merge(profiler: BluetoothProfilerReader.read(), hid: HidBatteryReader.read())
    let doc = SnapshotDocument(identity: identity, battery: MacBatteryReader.read(), devices: devices)
    do {
        print(try doc.prettyJSON())
        exit(0)
    } catch {
        FileHandle.standardError.write(Data("snapshot failed: \(error)\n".utf8))
        exit(1)
    }
}

/// `--render-preview <out.png> [dark] [pair]`: dev aid, renders the popover with sample devices to a PNG and exits.
@MainActor func renderPreview(path: String, dark: Bool, pair: Bool) -> Never {
    NSApplication.shared.appearance = NSAppearance(named: dark ? .darkAqua : .aqua)
    let model = AppModel()
    RunLoop.current.run(until: Date().addingTimeInterval(1.5))
    let now = Int64(Date().timeIntervalSince1970 * 1000)
    model.devices = [
        BtDevice(addr: "02:00:5E:10:00:01", name: "Pixel Buds Pro 2", kind: .earbuds, level: 85, left: 100, right: 98, caseLevel: 85, readingAtMs: now, src: "profiler", minorType: "Headset"),
        BtDevice(addr: "AA:BB:CC:DD:EE:01", name: "MX Master 3", kind: .other, level: 12, readingAtMs: now, src: "profiler", minorType: "Mouse"),
        BtDevice(addr: "AA:BB:CC:DD:EE:04", name: "Magic Keyboard", kind: .other, level: 73, readingAtMs: now, src: "ioreg", minorType: "Keyboard"),
    ]
    model.link.pairedPhones = pair ? 0 : 1
    model.link.phoneConnected = true
    model.link.lastSyncMs = now - 120_000
    if pair { model.link.pairing = .awaitingUser(code: "482913") }
    let renderer = ImageRenderer(content: PopoverView(model: model).environment(\.colorScheme, dark ? .dark : .light))
    renderer.scale = 2
    if let cg = renderer.cgImage, let png = NSBitmapImageRep(cgImage: cg).representation(using: .png, properties: [:]) {
        try? png.write(to: URL(fileURLWithPath: path))
        exit(0)
    }
    exit(1)
}

if CommandLine.arguments.contains("--dump-snapshot") { dumpSnapshot() }
if CommandLine.arguments.contains("--hid-battery") { hidBatteryWatch(arguments: CommandLine.arguments) }
if let i = CommandLine.arguments.firstIndex(of: "--render-preview"), i + 1 < CommandLine.arguments.count {
    let args = CommandLine.arguments
    MainActor.assumeIsolated { renderPreview(path: args[i + 1], dark: args.contains("dark"), pair: args.contains("pair")) }
}
BatterySyncApp.main()
