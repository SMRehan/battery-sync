# battery-sync for Mac: design note

A menu-bar app on the Mac that sends the Mac's own battery and every Bluetooth device connected to the Mac to the phone, over Bluetooth Low Energy, with no internet and no account. The phone merges what it receives into its device list.

## 1. What the Mac reads

- **Mac battery**, IOKit `AppleSmartBattery`: level (`CurrentCapacity` / `MaxCapacity` %), `IsCharging`, `ExternalConnected`, `TimeRemaining` (65535 = unknown), `DesignCapacity` and `AppleRawMaxCapacity` (health % = full / design), `CycleCount`, `Temperature` (/100 °C), `Voltage`, `Amperage`, `BatteryInstalled`, condition. A sample every minute is kept in a 24 h ring on the Mac for the history characteristic.
- **Connected Bluetooth devices with a battery**:
  1. `system_profiler SPBluetoothDataType -json` (every 60 s and on connect/disconnect notifications): per device `device_address`, `device_connected`, `device_minorType`, `device_batteryLevelMain`, `device_batteryLevelLeft`, `device_batteryLevelRight`, `device_batteryLevelCase`. This is where macOS exposes AirPods-style per-part levels.
  2. IORegistry (`BatteryPercent`, `BatteryPercentLeft/Right/Case`, `BatteryPercentSingle`, charging flags) for HID devices that publish them there.
  3. CoreBluetooth Battery Service (0x180F) for BLE devices macOS does not list. Optional; skipped when the system already gave a level.
  4. HID Battery Strength (`HIDBatteryReader.swift`) for Bluetooth keyboards and mice whose battery macOS shows nowhere (Keychron K-series over Bluetooth Classic is the known case). A device matches when its transport is Bluetooth (Classic or LE) and its HID report descriptor, read from the IORegistry, declares a variable input (else feature) field with Usage Page 0x06 Generic Device Controls, Usage 0x20 Battery Strength and a usable logical range. Vendor and product IDs are never used: the Keychron K6 reports Apple's (0x05AC / 0x024F). The app opens such a device without seizing it, asks for the battery report (`GET_REPORT`, the element value as fallback) when it connects and every 5 minutes, and listens for the value when the device sends it by itself (input value matching on that one usage, so no other input reaches the app). The level is scaled by the logical range to 0–100. These devices join the registry list with `src: "hid"`, kind `OTHER` and minor type Keyboard / Mouse (from the name, the primary usage, then the descriptor's application collections), so the phone shows them under Other devices "From your Mac" with no phone change. Opening a keyboard needs **Input Monitoring**: the first battery device found triggers the system prompt once; while it is not allowed the status window names the device and offers a button to System Settings › Privacy & Security › Input Monitoring. The build signs with the local certificate, so the grant survives rebuilds. `BatterySyncMac --hid-battery [seconds]` logs every reading with a timestamp (also in the system log, category `hid-battery`) to observe how often a device updates.
  Each device: name, address (normalised `AA:BB:CC:DD:EE:FF`, or absent), kind, `level`, `left`/`right`/`case` (absent when unknown), charging flags where known, `readingAtMs`.

## 2. Transport

The Mac is a BLE peripheral (`CBPeripheralManager`), advertising one custom service while the app runs. The phone is the central; it connects on a 15 min WorkManager job and stays subscribed while the app is open. Nothing leaves the two devices.

Service `7A1C0000-BA77-4E01-8B5E-0A5C0D1A0001`; characteristics (last group of the UUID):

| UUID `...0A5C0D1A000n` | n | Properties | Use |
|---|---|---|---|
| PAIR | 2 | write, indicate | pairing messages (section 3) |
| CHALLENGE | 3 | read | 16 random bytes, new on every connection |
| AUTH | 4 | write | `phoneId(16) \| HMAC(32)` proves the phone holds the key |
| SNAPSHOT | 5 | read, notify | the current snapshot frame (long read); notify = `0x02 \| seq(8)` |
| HISTORY | 6 | write, read | write `after(8 ms) \| max(2)`, then read the next chunk (gzip records, at most 500) |

Until AUTH succeeds on a connection, SNAPSHOT and HISTORY reads fail with "insufficient authentication"; only PAIR and CHALLENGE answer. An unpaired phone can only start the pairing.

## 3. Pairing ("Add Mac")

Numeric comparison, so a 6-digit code is never a secret input that could be brute-forced offline:

1. Phone: **Add Mac**, scans for the service, connects, writes `0x01 | phonePub(65, X9.63 P-256) | phoneNonce(16) | phoneId(16)` to PAIR.
2. Mac replies by indication `0x02 | macPub(65) | macNonce(16)`; the Mac shows its popover "Pair with <phone>? Code 482 913" and the phone shows its own computed code.
3. `sasInput = "bs-sas-v1" | phonePub | macPub | phoneNonce | macNonce`; `transcript = SHA-256(sasInput)`; `SAS = (first 4 bytes of transcript, big endian) mod 1 000 000`, zero padded to 6 digits. The user confirms the codes match on both screens.
4. `shared = ECDH(P-256)` x coordinate (32 bytes); `key = HKDF-SHA256(ikm = shared, salt = phoneNonce | macNonce, info = "bs-mac-v1", L = 32)`.
5. Phone writes `0x03 | HMAC(key, "confirm-phone" | transcript)`; once the Mac user also confirmed and the HMAC verifies, the Mac indicates `0x04 | HMAC(key, "confirm-mac" | transcript)`. Both sides then store `key` (Mac: Keychain, per phoneId; phone: app-private `mac-pairing` prefs with the Mac's id and name) and the Mac forgets the pending exchange. A wrong or late confirmation drops the exchange.
6. Later connections: read CHALLENGE, write AUTH = `phoneId | HMAC(key, "auth-v1" | challenge | phoneId)`.

Unpair on either side deletes the key; the Mac menu has "Forget phone".

## 4. Snapshot frame

`0x01 | seq(8, BE) | sentAtMs(8, BE) | bodyLen(4, BE) | body | HMAC(32)`, `HMAC = HMAC-SHA256(key, "snap-v1" | header(21 bytes) | body)`, body = gzip of UTF-8 JSON. The phone rejects a bad HMAC and any `seq` not greater than the last accepted (replay); `seq` starts at the Mac's wall clock in ms and only grows. Test vectors for the hashes, HKDF and HMACs: `docs/mac-companion-vectors.json`, checked by both the Swift and the Kotlin tests (`snapshotFrameUncompressedBody` holds the frame with an uncompressed body for the vector).

JSON v1:

```json
{"v":1,"mac":{"id":"<stable uuid>","name":"MacBook Pro","model":"Mac15,6",
  "battery":{"level":81,"charging":false,"external":true,"minutesToFull":null,"minutesToEmpty":null,
    "designMah":6249,"fullMah":5872,"healthPct":94.0,"cycles":212,"tempC":31.2,"voltageMv":12850,"currentMa":-640,"condition":"Normal"}},
 "devices":[{"addr":"02:00:5E:10:00:01","name":"Pixel Buds Pro 2","kind":"EARBUDS","level":85,
   "left":100,"right":null,"case":85,"leftCharging":false,"rightCharging":null,"caseCharging":false,
   "readingAtMs":1795950000000,"src":"profiler"}]}
```

Fields are optional and absent means unknown. `v` is bumped only for breaking changes; the phone ignores unknown fields.

## 5. Phone side and the dedupe rule

New reading source `MAC`. The Mac itself is a device `mac:<id>` (kind laptop, label "From your Mac") with history, health and cycles from its own figures. Devices from the Mac join the phone's device list by Bluetooth address (case and separator normalised). With no address the match falls back to name + kind, and only then.

For a device seen by both the phone and the Mac, per value (level, left, right, case, each charging flag):

- the **phone's value wins**;
- unless the phone has no value for it, or the **Mac's reading is newer** than the phone's newest reading of that same value (per-part `readingAt` from the freshness work; 30 s tolerance so clock jitter does not flip winners).

So a Mac that sees the case while the phone only sees left and right fills in the case; a stale phone reading of the buds loses to a fresh Mac one. The state records which source each shown value came from, and history rows keep the source they were stored with (`OWN`/`BLUETOOTH`/`AUTOMATE`/`MAC`). A device only the Mac sees is added as a normal accessory and is marked as coming from the Mac.

## 6. Security

- No network entitlement; Bluetooth only. The Mac app is not sandboxed (it must read IOKit and run `system_profiler`) and declares `NSBluetoothAlwaysUsageDescription`.
- Pairing is MITM-resistant by comparing the code on both screens; the key never travels. Reads need AUTH on that connection; snapshots are HMAC'd and replay-protected, so a rogue peripheral cannot feed the phone data and a rogue central cannot read.
- The snapshot holds device names and Bluetooth addresses (the same data the phone already keeps). The pairing key sits in the Keychain on the Mac and in the phone's private prefs (included in the app backup like the Automate token).
- Built and signed with the local certificate `Rehan Local Code Signing`, bundle id `com.rehansyed.batterysync.mac`, so the Bluetooth permission survives rebuilds.

## 7. Low-battery notifications on the Mac

The Mac raises a notification ("<name> at <level>%", "Charge it soon.") for the devices it reads, with the phone's accessory rule (`AccessoryLow`): at or under 15 %, once per discharge, re-armed 10 points above the threshold or on charge. On by default for keyboards, mice and trackpads only, since the phone already alerts for the accessories it sees itself. `defaults write com.rehansyed.batterysync.mac lowBatteryAlerts -bool false` turns them off.

## 8. Later: desktop and Control Center widgets

Not built yet: a WidgetKit extension needs an `.appex` target, which needs full Xcode (this Mac has only the Command Line Tools, and SwiftPM cannot build app extensions). Plan:
1. Xcode project wrapping the existing SwiftPM package: the app target keeps `BatterySyncMac`, plus a Widget Extension target that links `BatterySyncMacCore`.
2. Shared data through an App Group container (`group.com.rehansyed.batterysync`): the app writes the latest `SnapshotDocument` JSON there after every refresh and calls `WidgetCenter.shared.reloadTimelines(ofKind:)` when a level changes by a point or more (WidgetKit budgets reloads).
3. Widgets: small (Mac battery plus the lowest device), medium (Mac plus up to four devices, filled rows per DESIGN.md), and a Control Center control (macOS 26 `ControlWidget`) that shows the lowest device and opens the status window.
4. Signing: App Groups need a provisioning profile, so the extension cannot use the local self-signed certificate; it needs a free or paid Apple Developer team. Decide that first.
5. Timeline: one entry per refresh with `.after(15 min)`; the widget never reads IOKit or Bluetooth itself.

## 9. Build order

1. This note and the vectors. 2. `mac/` (SwiftPM, menu-bar popover). 3. Shared protocol, merge rule and tests, then the phone's BLE client, **Add Mac** screen and device integration. 4. Optional later: a CI job for the Mac build.
