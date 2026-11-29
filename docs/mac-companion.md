# battery-sync for Mac: design note

A background app on the Mac (no menu bar item, no Dock icon) that sends the Mac's own battery and every Bluetooth device connected to the Mac to the phone, over Bluetooth Low Energy, with no internet and no account. It also keeps 30 days of its own readings, so the phone gets the stretches it was away for when it next connects. The phone merges what it receives into its device list.

## 1. What the Mac reads

- **Mac battery**, IOKit `AppleSmartBattery`: level (`CurrentCapacity` / `MaxCapacity` %), `IsCharging`, `ExternalConnected`, `TimeRemaining` (65535 = unknown), `DesignCapacity` and `AppleRawMaxCapacity` (health % = full / design), `CycleCount`, `Temperature` (/100 °C), `Voltage`, `Amperage`, `BatteryInstalled`, condition. Read every minute; what is kept is in section 4b.
- **Connected Bluetooth devices with a battery**:
  1. `system_profiler SPBluetoothDataType -json` (every 60 s and on connect/disconnect notifications): per device `device_address`, `device_connected`, `device_minorType`, `device_batteryLevelMain`, `device_batteryLevelLeft`, `device_batteryLevelRight`, `device_batteryLevelCase`. This is where macOS exposes AirPods-style per-part levels.
  2. IORegistry (`BatteryPercent`, `BatteryPercentLeft/Right/Case`, `BatteryPercentSingle`, charging flags) for HID devices that publish them there.
  3. CoreBluetooth Battery Service (0x180F) for BLE devices macOS does not list. Optional; skipped when the system already gave a level.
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
| HISTORY | 6 | write, read | write a request `0x01 \| after(8) \| max(2)` or an ack `0x02 \| through(8)`; read the page for the last request (section 4b) |

Until AUTH succeeds on a connection, SNAPSHOT and HISTORY reads fail with "insufficient authentication"; only PAIR and CHALLENGE answer. An unpaired phone can only start the pairing.

## 3. Pairing ("Add Mac")

Numeric comparison, so a 6-digit code is never a secret input that could be brute-forced offline:

1. Phone: **Add Mac**, scans for the service, connects, writes `0x01 | phonePub(65, X9.63 P-256) | phoneNonce(16) | phoneId(16)` to PAIR.
2. Mac replies by indication `0x02 | macPub(65) | macNonce(16)`; the Mac shows a notification "Pair with your phone? Code 482 913" (with Allow and Deny actions) and a small floating panel with the code, Allow and Deny; the phone shows its own computed code.
3. `sasInput = "bs-sas-v1" | phonePub | macPub | phoneNonce | macNonce`; `transcript = SHA-256(sasInput)`; `SAS = (first 4 bytes of transcript, big endian) mod 1 000 000`, zero padded to 6 digits. The user confirms the codes match on both screens.
4. `shared = ECDH(P-256)` x coordinate (32 bytes); `key = HKDF-SHA256(ikm = shared, salt = phoneNonce | macNonce, info = "bs-mac-v1", L = 32)`.
5. Phone writes `0x03 | HMAC(key, "confirm-phone" | transcript)`; once the Mac user also confirmed and the HMAC verifies, the Mac indicates `0x04 | HMAC(key, "confirm-mac" | transcript)`. Both sides then store `key` (Mac: Keychain, per phoneId; phone: app-private `mac-pairing` prefs with the Mac's id and name) and the Mac forgets the pending exchange. A wrong or late confirmation drops the exchange.
6. Later connections: read CHALLENGE, write AUTH = `phoneId | HMAC(key, "auth-v1" | challenge | phoneId)`.

Unpair on either side deletes the key; the Mac's status window has "Forget phone" (it also resets the history ack, so a new pairing fetches the 30 days again; rows the phone already has are skipped).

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

## 4b. History

The Mac keeps its own readings in `~/Library/Application Support/battery-sync for Mac/history.jsonl` (one JSON record per line, appended; rewritten only to drop old lines) whether or not a phone is in reach, for **30 days** and at most 60 000 records, oldest dropped first. Times strictly increase across the whole log (a record that would share a time gets the next millisecond), so "everything after t" is an exact cursor. The 24 h ring of 0.1.6 (`history.json`) is imported once and deleted.

| `k` | When | Fields |
|---|---|---|
| `mac` | level, charging or power source changed, else every 15 min | `level`, `charging`, `external`, `tempC` |
| `dev` | one of a device's levels changed, else every 15 min while connected | `addr`, `name` (64 chars at most), `kind`, `level`, `left`, `right`, `case` |
| `health` | once per local day, or when cycles or full capacity change | `cycles`, `designMah`, `fullMah`, `healthPct`, `condition` |

Every record has `t` (ms) and `k`; absent fields are unknown and the phone ignores fields it does not know.

**Paging.** After AUTH on the same link the phone writes `0x01 | after(8, BE) | max(2, BE)` (max at most 500) to HISTORY and reads one page:

`0x03 | after(8) | through(8) | flags(1) | count(2) | bodyLen(2) | body | HMAC(32)`, `HMAC = HMAC-SHA256(key, "hist-v1" | header(22 bytes) | body)`

The body is gzip of a UTF-8 JSON array of `count` records, oldest first. `after` repeats the request (the phone rejects a page for any other request), `through` is the newest record's time (equal to `after` for an empty page) and the next request's `after`; flag bit 0 says more records follow. Android reads at most 512 bytes of a value, so the Mac puts in as many records as fit in 512 bytes (at least one, found by a binary search on the gzip size): roughly 35 records a page with devices mixed in, 60 or more with only the Mac's own. Pages are HMAC'd like snapshots: a rogue peripheral cannot feed the phone history.

**Cursor and ack.** The phone keeps a cursor (the newest time it stored with nothing missing before it; 0 after pairing). On every connection, after the snapshot, it fetches pages from the cursor until `more` is clear or its time budget is spent (8 s for the 15 min job, and never into the last 2 s of that job's 20 s; 60 s on a link held while the app is open), storing each page before the cursor moves past it. Then it writes `0x02 | cursor(8)`; the Mac keeps the highest ack and its status window says how many readings the phone still has to fetch. A bad page, a store failure, a drop or an older Mac build that rejects the request ends the fetch without failing the sync; the next connection resumes from the cursor.

**What the phone stores** (source `MAC`, original times, rows the phone already has are skipped):

- `mac` records as readings of `mac:<id>`, skipping a record within 2 min of a stored row with the same level and charge state (the same sample already stored from a snapshot);
- `dev` records on the device's row, matched as in section 5 (a device with no row is skipped: history adds no devices to the list). On a device only the Mac sees, every record; on one the phone keeps itself, only records with no phone reading within 15 min, so the Mac fills gaps (the buds were with the Mac) and never doubles the phone's line;
- `health` records as one point per local day in the phone's Mac health series (app prefs `mac_health`), shown on the Mac's device page.

Test vectors for the request, ack and a page: `historyRequest`, `historyAck`, `historyPageUncompressedBody` in `docs/mac-companion-vectors.json`, checked by `MacHistoryTest` (Kotlin) and `HistoryLogTests` (Swift), which also checks that the Swift encoder writes the vector's record JSON.

## 5. Phone side and the dedupe rule

New reading source `MAC`. The Mac itself is a device `mac:<id>` (kind laptop, label "From your Mac") with history, health and cycles from its own figures: its state carries `healthPct` (full / design when the Mac sent no percentage), `cycleCount`, `designCapacityMah`, `fullCapacityMah` and `batteryCondition` (additive `BatteryState` fields, no schema change). Its row adds "Health 94% · 212 cycles" to the status line, and its device page has a Health section: health % with the condition, cycles, full charge of design capacity, temperature, and health over the days the Mac reported it. Devices from the Mac join the phone's device list by Bluetooth address (case and separator normalised). With no address the match falls back to name + kind, and only then.

For a device seen by both the phone and the Mac, per value (level, left, right, case, each charging flag):

- the **phone's value wins**;
- unless the phone has no value for it, or the **Mac's reading is newer** than the phone's newest reading of that same value (per-part `readingAt` from the freshness work; 30 s tolerance so clock jitter does not flip winners).

So a Mac that sees the case while the phone only sees left and right fills in the case; a stale phone reading of the buds loses to a fresh Mac one. The state records which source each shown value came from, and history rows keep the source they were stored with (`OWN`/`BLUETOOTH`/`AUTOMATE`/`MAC`). A device only the Mac sees is added as a normal accessory and is marked as coming from the Mac.

## 6. Security

- No network entitlement; Bluetooth only. The Mac app is not sandboxed (it must read IOKit and run `system_profiler`) and declares `NSBluetoothAlwaysUsageDescription`.
- Pairing is MITM-resistant by comparing the code on both screens; the key never travels. Reads need AUTH on that connection; snapshots are HMAC'd and replay-protected, so a rogue peripheral cannot feed the phone data and a rogue central cannot read.
- The snapshot holds device names and Bluetooth addresses (the same data the phone already keeps). The pairing key sits in the Keychain on the Mac and in the phone's private prefs (included in the app backup like the Automate token).
- Built and signed with the local certificate `Rehan Local Code Signing`, bundle id `com.rehansyed.batterysync.mac`, so the Bluetooth permission survives rebuilds.

## 6b. The Mac app

- **No menu bar, no Dock icon.** `LSUIElement`; the app is an accessory process with no status item.
- **Login item.** `SMAppService.agent` with `Contents/Library/LaunchAgents/com.rehansyed.batterysync.mac.agent.plist` (written by `mac/build.sh`): runs `BatterySyncMac --background` at login in the GUI session, restarts it after a crash, not after Quit. The app registers it on its first launch; after that the user's choice (the status window's "Open at login", or System Settings > General > Login Items) stands. A 0.1.6 `SMAppService.mainApp` registration is removed. Copy the app to /Applications before the first launch: the login item points at the copy that registered it.
- **One copy.** An exclusive `flock` on `instance.lock` in Application Support. A second copy (opened from Finder while the agent runs) posts a distributed notification so the running one shows its window, and exits; a second `--background` copy just exits.
- **Status window.** Opening the app by hand (Finder, /Applications, Spotlight, or again while it runs) shows a small window: this Mac's battery with health and cycles, the paired phone (connected now or the last sync, readings kept and how many the phone still has to fetch), the Bluetooth devices it sends, Open at login, Forget phone (asks first) and Quit. Closing it leaves the app running.
- **Pairing.** A pairing request shows a notification (Allow and Deny actions; the app asks for notification permission at first launch) and a floating panel at the top right of the screen with the code, Allow and Deny. Closing the panel denies. "Phone paired" is notified when it worked.
- **Command line.** `--status` prints the same as the window (running or not, battery, health and cycles, paired phones, last sync, history and ack, login item) without starting Bluetooth or changing state. `--dump-snapshot` prints the snapshot JSON. `--render-preview <png> [dark] [pair|waiting|unpaired]` renders the window or the panel with sample data (development aid).

## 7. Build order

1. This note and the vectors. 2. `mac/` (SwiftPM, background app with a status window). 3. Shared protocol, merge rule and tests, then the phone's BLE client, **Add Mac** screen and device integration. 4. Optional later: a CI job for the Mac build.
