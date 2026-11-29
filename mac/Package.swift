// swift-tools-version: 6.0
import PackageDescription

// battery-sync for Mac: menu-bar app that sends the Mac's battery and its connected
// Bluetooth devices' batteries to the phone over BLE (see ../docs/mac-companion.md).
let package = Package(
    name: "BatterySyncMac",
    platforms: [.macOS(.v14)],
    products: [
        .library(name: "BatterySyncMacCore", targets: ["BatterySyncMacCore"]),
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
            ]
        ),
        .executableTarget(
            name: "BatterySyncMac",
            dependencies: ["BatterySyncMacCore"]
        ),
        .testTarget(
            name: "BatterySyncMacCoreTests",
            dependencies: ["BatterySyncMacCore"]
        ),
    ],
    swiftLanguageModes: [.v5]
)
