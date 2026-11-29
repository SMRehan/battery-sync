import AppKit
import BatterySyncMacCore
import SwiftUI

struct BatterySyncApp: App {
    @StateObject private var model = AppModel()

    init() { NSApplication.shared.setActivationPolicy(.accessory) }  // no Dock icon, also when run unbundled

    var body: some Scene {
        MenuBarExtra {
            PopoverView(model: model)
        } label: {
            HStack(spacing: 4) {
                Image(systemName: "laptopcomputer.and.iphone")
                if case .awaitingUser = model.link.pairing { Text("Pair?") }
            }
        }
        .menuBarExtraStyle(.window)
    }
}
