// swift-tools-version: 6.0
import PackageDescription

// battery-sync for Mac: menu-bar app that sends the Mac's battery and its connected
// Bluetooth devices' batteries to the phone over BLE (see ../docs/mac-companion.md).
let package = Package(
    name: "BatterySyncMac",
    platforms: [.macOS(.v14)],
    products: [
        .library(name: "BatterySyncMacCore", targets: ["BatterySyncMacCore"]),
        .library(name: "BatterySyncWidgetData", targets: ["BatterySyncWidgetData"]),
        .executable(name: "BatterySyncMac", targets: ["BatterySyncMac"]),
    ],
    targets: [
        .target(
            name: "BatterySyncMacCore",
            linkerSettings: [
                .linkedFramework("IOKit"),
                .linkedFramework("IOBluetooth"),
                .linkedFramework("CoreBluetooth"),
                .linkedFramework("Security"),
                .linkedFramework("LocalAuthentication"),
            ]
        ),
        // What the widgets read (snapshot format, priority, store). Foundation only: the widget extension (mac/Widget, built with
        // Xcode, see mac/Xcode/) compiles these same files.
        .target(name: "BatterySyncWidgetData"),
        .executableTarget(
            name: "BatterySyncMac",
            dependencies: ["BatterySyncMacCore", "BatterySyncWidgetData"],
            linkerSettings: [.linkedFramework("WidgetKit")]
        ),
        .testTarget(
            name: "BatterySyncMacCoreTests",
            dependencies: ["BatterySyncMacCore", "BatterySyncWidgetData"]
        ),
    ],
    swiftLanguageModes: [.v5]
)
