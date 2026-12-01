# battery-sync for Mac: design note

A background app on the Mac (no menu bar item, no Dock icon) that sends the Mac's own battery and every Bluetooth device connected to the Mac to the phone, over Bluetooth Low Energy, with no internet and no account. It also keeps 30 days of its own readings, so the phone gets the stretches it was away for when it next connects. The phone merges what it receives into its device list. The link is two-way: the phone sends the Mac a snapshot of itself and of every device it shows (section 4c), which the Mac's status window lists.

## 1. What the Mac reads

- **Mac battery**, IOKit `AppleSmartBattery`: level (`CurrentCapacity` / `MaxCapacity` %), `IsCharging`, `ExternalConnected`, `TimeRemaining` (65535 = unknown), `DesignCapacity` and `AppleRawMaxCapacity` (health % = full / design), `CycleCount`, `Temperature` (/100 °C), `Voltage`, `Amperage`, `BatteryInstalled`, condition. Read every minute; what is kept is in section 4b.
- **Connected Bluetooth devices with a battery**:
  1. `system_profiler SPBluetoothDataType -json` (every 60 s and on connect/disconnect notifications): per device `device_address`, `device_connected`, `device_minorType`, `device_batteryLevelMain`, `device_batteryLevelLeft`, `device_batteryLevelRight`, `device_batteryLevelCase`. This is where macOS exposes AirPods-style per-part levels.
  2. IORegistry (`BatteryPercent`, `BatteryPercentLeft/Right/Case`, `BatteryPercentSingle`, charging flags) for HID devices that publish them there.
  3. CoreBluetooth Battery Service (0x180F) for BLE devices macOS does not list. Optional; skipped when the system already gave a level.
  4. HID Battery Strength (`HIDBatteryReader.swift`) for Bluetooth keyboards and mice whose battery macOS shows nowhere (Keychron K-series over Bluetooth Classic is the known case). A device matches when its transport is Bluetooth (Classic or LE) and its HID report descriptor, read from the IORegistry, declares a variable input (else feature) field with Usage Page 0x06 Generic Device Controls, Usage 0x20 Battery Strength and a usable logical range. Vendor and product IDs are never used: the Keychron K6 reports Apple's (0x05AC / 0x024F). The app opens such a device without seizing it, asks for the battery report (`GET_REPORT`, the element value as fallback) when it connects and every 5 minutes, and listens for the value when the device sends it by itself (input value matching on that one usage, so no other input reaches the app). That listener is registered once, on the IOHIDManager, with the matching for that usage, before the manager is activated, and the monitor makes no per-device register, schedule or activate calls (IOHIDManager.h: all Register calls go before activation; activation hands over the devices that are already connected, already active, and on macOS 26 IOHIDDeviceRegisterInputValueCallback on one of them asserts "Device has already been activated/cancelled", which killed 0.1.12 at every start once Input Monitoring was granted). The level is scaled by the logical range to 0–100. These devices join the registry list with `src: "hid"`, kind `OTHER` and minor type Keyboard / Mouse (from the name, the primary usage, then the descriptor's application collections), so the phone shows them under Other devices "From your Mac" with no phone change. Opening a keyboard needs **Input Monitoring**: the first battery device found triggers the system prompt once; while it is not allowed the status window names the device (only devices no other source covers: a device whose battery another source already reads, e.g. the K6 helper publishing the Keychron K6 to macOS's accessory list, matched by address or name, gets no card) and offers a button to System Settings › Privacy & Security › Input Monitoring. The button first brings battery-sync to the front and asks again (`IOHIDRequestAccess`): macOS answers a request from a background app that is not in front without a prompt and without adding it to the list, the likely reason it was missing from that list on the M1. If the answer is still not "granted", the app resets its own Input Monitoring entry only (`tccutil reset ListenEvent com.rehansyed.batterysync.mac`) and asks once more, then opens the pane, where battery-sync should then be listed and only need its switch turned on. The build signs with the local certificate, so the grant survives rebuilds. `BatterySyncMac --hid-battery [seconds]` logs every reading with a timestamp (also in the system log, category `hid-battery`) to observe how often a device updates.
  Each device: name, address (normalised `AA:BB:CC:DD:EE:FF`, or absent), kind, `level`, `left`/`right`/`case` (absent when unknown), charging flags where known, `readingAtMs`.
  **One device, one identity.** The phone joins a device by its Bluetooth address, and an address-less reading becomes a second row there (`macdev:<name>|<KIND>`). The same hardware is often read by several sources, some without an address: the Keychron K6, for example, is in the profiler with its address and USB IDs but no battery, in the HID reader with its address (a Bluetooth HID device's `SerialNumber` is its address) and in the accessory list (a helper app's publication) with the IDs only. So before anything is sent the Mac (`DeviceReaders.readAll`): (1) joins the readings of one device (same address, or same name with vendor and product IDs that do not disagree), keeping the address, the more specific kind and the IDs and taking each value from the freshest reading; (2) puts a remembered address on a reading that has none. The remembering is `DeviceAddressBook` (`device-addresses.json` in Application Support, local to this Mac, 200 entries): every device the profiler lists with an address (battery or not) and every addressed reading teach it name, vendor and product IDs and address, and an address-less reading gets the address when exactly one remembered device fits (two devices with the same name that the IDs cannot tell apart are not guessed). The HID reading carries the vendor and product IDs for this. `--dump-snapshot` uses the remembered addresses but writes nothing.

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
| PHONE_SNAPSHOT | 7 | write | the phone's own snapshot frame (section 4c), a long write when longer than the MTU |

PEER_HELLO (`...0008`) and PEER_DATA (`...0009`) are the Mac-to-Mac Bluetooth fallback (below); they use peer-role keys only, never the phone's.

**Mac to Mac (0.1.9).** Paired Macs also talk directly, local network first, Tailscale next, Bluetooth last: a TCP listener on port 47630 (any port when taken) advertised on Bonjour `_bsmac._tcp` under a random instance name, mutual proofs, per-direction session keys and ChaCha20-Poly1305 frames. The full protocol, pairing ("Add another Mac", 2-minute window on both Macs) and the display-only rule for peer rows are in `docs/design/mac-to-mac-link.md`; vectors are the `m2m*` entries of `mac-companion-vectors.json`.

Until AUTH succeeds on a connection, SNAPSHOT and HISTORY reads and PHONE_SNAPSHOT writes fail with "insufficient authentication"; only PAIR and CHALLENGE answer. An unpaired phone can only start the pairing.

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
    "designMah":6249,"fullMah":5872,"healthPct":94.0,"cycles":212,"tempC":31.2,"voltageMv":12850,"currentMa":-640,"condition":"Normal",
    "instantCurrentMa":-652,"powerW":-8.4,"systemW":9.8}},
 "devices":[{"addr":"02:00:5E:10:00:01","name":"Pixel Buds Pro 2","kind":"EARBUDS","level":85,
   "left":100,"right":null,"case":85,"leftCharging":false,"rightCharging":null,"caseCharging":false,
   "readingAtMs":1795950000000,"src":"profiler"}]}
```

Fields are optional and absent means unknown. `v` is bumped only for breaking changes; the phone ignores unknown fields.

Power (0.1.7, additive): `currentMa` is the averaged `Amperage`, `instantCurrentMa` is `InstantAmperage` (mA, + into the battery), `powerW` = voltage × instant current (+ charging, − on battery), `adapterW` and `adapterName` come from `AdapterDetails` while plugged in (`Watts`, `Name`; its serial number is never read out), `systemW` is `PowerTelemetryData.SystemLoad` (what the whole Mac draws). The phone shows battery W, current, adapter W and system draw on the Mac's page (`BatteryState.adapterWatts`, `systemPowerW`). History `mac` records carry `currentMa` and `voltageMv` too. For the Mac's Bluetooth devices the Mac sends readings with their times (snapshots and history `dev` records); rates such as %/h are the phone's to estimate. Vector: `macBatteryPowerUtf8`.

## 4b. History

The Mac keeps its own readings in `~/Library/Application Support/battery-sync for Mac/history.jsonl` (one JSON record per line, appended; rewritten only to drop old lines) whether or not a phone is in reach, for **30 days** and at most 60 000 records, oldest dropped first. Times strictly increase across the whole log (a record that would share a time gets the next millisecond), so "everything after t" is an exact cursor. The 24 h ring of 0.1.6 (`history.json`) is imported once and deleted.

| `k` | When | Fields |
|---|---|---|
| `mac` | level, charging or power source changed, else every 15 min | `level`, `charging`, `external`, `tempC`, `currentMa`, `voltageMv` |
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

## 4c. The phone's snapshot (phone to Mac)

After each sync (once the snapshot and history are done) and after each notify-driven read on a held link, the phone writes its own snapshot to PHONE_SNAPSHOT when one is due: at most once a minute, when what it shows changed (the values, not the reading times), and otherwise every 15 minutes so the ages on the Mac stay honest.

`0x04 | seq(8, BE) | sentAtMs(8, BE) | bodyLen(4, BE) | body | HMAC(32)`, `HMAC = HMAC-SHA256(key, "phone-snap-v1" | header(21 bytes) | body)`, body = gzip of UTF-8 JSON. Same layout as the Mac's frame with its own type byte and label, so neither direction accepts the other's frame. The Mac accepts it only from a phone that passed AUTH on that connection, verified with that phone's key, and only with a seq greater than the last it accepted from that phone (kept per phone id); the phone's seq starts at its wall clock in ms and only grows, across pairings. Every frame is at most 512 bytes (the Android long-write limit), so a snapshot with more devices than fit goes in several frames (below); nothing is dropped until a snapshot would need more than 8 frames (about 30 devices or more), when the devices with the oldest readings are left out (the phone itself always stays). An older Mac build has no PHONE_SNAPSHOT; the write fails and the sync goes on.

```json
{"v":1,"phone":{"name":"Pixel 8","level":64,"state":"CHARGING","currentMa":1520,"tempC":31.5,"healthPct":96.5,"minutesToFull":42,"readingAtMs":1795950000000},
 "devices":[{"id":"02:00:5E:10:00:01","addr":"02:00:5E:10:00:01","name":"Pixel Buds Pro 2","kind":"EARBUDS","level":60,"state":"UNKNOWN",
   "left":60,"right":70,"case":90,"connected":true,"readingAtMs":1795949990000,"src":"phone"},
  {"id":"watch","name":"Pixel Watch 3","kind":"WATCH","level":45,"state":"DISCHARGING","connected":true,"readingAtMs":1795949900000,"src":"watch"}]}
```

`state` is a ChargeState name (CHARGING, FULL on the charger at 100 %, NOT_CHARGING plugged in and holding, DISCHARGING, UNKNOWN). `src` says where the phone got the device: `phone` (its own Bluetooth), `watch` (the watch and devices it reports), `ha` (Home Assistant) or `mac` (relayed from another paired Mac, with `macId` and `via` = that Mac's name; a `LAPTOP` device with id `mac:<id>` is that Mac itself).

**Multi-part snapshots (0.1.9).** The devices are sorted newest reading first and packed into frames of at most 512 bytes (gzip size found by a binary search, as for history pages). A snapshot that fits one frame is exactly the frame above. Otherwise:

- **Part 0** is the normal `0x04` frame with the phone itself and the freshest devices, and its JSON adds `"parts":N` (N = frames in all, 2 to 8). Its seq is the **snapshot id**. An older Mac build ignores `parts` and applies part 0 as before, so it still gets the phone and the freshest devices.
- **Parts 1 to N-1** are `0x05 | seq(8) | sentAtMs(8) | bodyLen(4) | index(1) | count(1) | body | HMAC(32)`, `HMAC = HMAC-SHA256(key, "phone-snap-part-v1" | header(23 bytes) | body)`, body = gzip of `{"v":1,"devices":[...]}`. `seq` and `sentAtMs` repeat part 0's, so all parts share one snapshot id, and index and count are inside the signed header. A device is in exactly one part. An older Mac rejects the other type byte and label; the phone ignores that write error, counts part 0 as sent and sends the whole snapshot again on the next change or after 15 min.
- The phone writes part 0, then the rest in order, on the same authenticated link (one write each; cadence as for a single frame).
- **The Mac applies a snapshot only when part 0 and every part 1..N-1 verified.** It accepts a part only from an authenticated phone, with that phone's key and a `seq` greater than the last snapshot it applied from that phone (the last applied seq moves when the snapshot is complete, so a replayed set is refused and a replayed single part is ignored). Parts may arrive in any order; a part that arrives twice or whose count differs from the others is ignored. A set still incomplete 30 s after its first part is discarded (in memory only; the last applied snapshot stays), at most 4 incomplete sets are held per phone, and applying a snapshot discards older incomplete ones. A snapshot is applied in one step (stored, logged, shown), never a part at a time; the devices are joined and a device id that appears twice keeps its freshest reading.
- Why this and not a paged read like HISTORY: the Mac would have to pull (a new request/response round trip per page, with the phone writing a request first), the Mac's own state (pending request per central) grows, and a Mac that never reads would never get the devices. Several writes use the same long-write path, the same HMAC rules and the same authentication that exist, and part 0 alone keeps an old Mac working.

Vectors: `phonePartsBody0Utf8`, `phonePartsBody1Utf8`, `phonePartsFrame0UncompressedBody`, `phonePartsFrame1UncompressedBody` (`phonePartsSeq`, `phonePartsSentAtMs`), checked by `PhoneSnapshotPartsTest` (Kotlin) and `PhoneLinkTests` (Swift).

**Several Macs.** Each Mac pairs with the phone on its own (its own key). The phone builds one document per recipient (`PhoneSnapshot.build(..., recipientMacId, macOf)`): it relays every other Mac and the devices only another Mac sees, and never sends a Mac its own rows back; with the recipient unknown it sends no Mac data at all. The Mac drops anything with its own id, lists the other Macs under "Your other Macs", and merges a device both Macs see by address with the same freshest-value rule, labelled "via Mac mini". Which Mac supplied a row is the phone's N-Mac bookkeeping (`macOf`). Since 0.1.9 paired Macs also link directly (section 2); a directly linked Mac replaces the phone's relay of it when at least as fresh. Vector: `phoneSnapshotRelayedDeviceUtf8`. Absent fields are unknown; both sides ignore fields they do not know.

**On the Mac.** The last snapshot is kept in `phone.json` (the window has it after a restart) and logged with the same rules as the Mac's own history in `phone-history.jsonl` for 30 days (kinds `phone` and `dev`); that log is the Mac's record and is never sent back over HISTORY. The Mac sends the phone only what it read itself, never the phone's values back.

**Dedupe on the Mac.** A device the Mac reads and the phone also reports is joined, strongest rule first (the best match wins, each phone device joins one Mac device): (1) the same normalised Bluetooth address (two different addresses never match); (2) the same `macdev:<name trimmed, lower case>|<KIND>` key, for a device with no address on either side (the accessory-list batteries such as a Keychron K6 or an MX Master; the phone uses this key as the id of such a device, `MacMerge.accessoryId` / `MacMerge.noAddressKey`, and the Mac derives it the same way; the kind may differ when one side says OTHER); (3) the same vendor and product ID and the same name, when both sides have IDs (`vid`/`pid` in the phone's device JSON where the phone knows them: a device a Mac reported with them, relayed on; the Mac exports them as `vid`/`pid` when its source knows them); (4) the same name and kind, when either side has no address. Different vendor or product IDs never match. The phone's own list is deduplicated too: the same device listed twice (an address row and an address-less one, or relayed by two Macs) is one row with the freshest reading. A row relayed from this Mac itself (`macId` = this Mac, or `mac:<own id>`) is dropped, so a device this Mac reads through the accessory list and the phone relays back is never shown twice; rows relayed from another Mac keep "via <that Mac>". Per value (level, left, right, case, each charging flag) the Mac's own value wins, unless it has none or the phone's reading is newer by more than 30 s (the same rule as section 5, seen from the Mac). Phone reading times are clamped to when the snapshot arrived. The phone's other devices (its watch, Home Assistant sensors, buds the Mac does not see) are listed under the phone, with their source and age. This also covers devices whose battery the Mac cannot read itself.

**Readers on the Mac are pluggable**: `BatteryDeviceReader` (`DeviceReaders.standard` = system_profiler, then IORegistry); the first reader's values win, later readers fill gaps.

**Low notifications.** "Notify when a device is low" in the status window, off by default, at 10, 15, 20 (default) or 30 %: the phone, its devices and the Mac's Bluetooth devices. One notification per device per discharge: it fires when a reading less than an hour old is at or below the level and the device is not charging, and re-arms when it charges or rises 5 points above the level.

Test vectors: `phoneSnapshotBodyUtf8` (exactly what the phone's encoder writes), `phoneSnapshotSeq`, `phoneSnapshotSentAtMs`, `phoneSnapshotFrameUncompressedBody`, checked by `PhoneSnapshotTest` (Kotlin) and `PhoneLinkTests` (Swift).

## 5. Phone side and the dedupe rule

New reading source `MAC`. The Mac itself is a device `mac:<id>` (kind laptop, label "From your Mac") with history, health and cycles from its own figures: its state carries `healthPct` (full / design when the Mac sent no percentage), `cycleCount`, `designCapacityMah`, `fullCapacityMah` and `batteryCondition` (additive `BatteryState` fields, no schema change). Its row adds "Health 94% · 212 cycles" to the status line, and its device page has a Health section: health % with the condition, cycles, full charge of design capacity, temperature, and health over the days the Mac reported it. Devices from the Mac join the phone's device list by Bluetooth address (case and separator normalised). With no address the match falls back to name + kind, and only then.

For a device seen by both the phone and the Mac, per value (level, left, right, case, each charging flag):

- the **phone's value wins**;
- unless the phone has no value for it, or the **Mac's reading is newer** than the phone's newest reading of that same value (per-part `readingAt` from the freshness work; 30 s tolerance so clock jitter does not flip winners).

So a Mac that sees the case while the phone only sees left and right fills in the case; a stale phone reading of the buds loses to a fresh Mac one. The state records which source each shown value came from, and history rows keep the source they were stored with (`OWN`/`BLUETOOTH`/`AUTOMATE`/`MAC`). A device only the Mac sees is added as a normal accessory and is marked as coming from the Mac.

## 6. Security

- The phone link is Bluetooth only. The Mac also listens on TCP for the Mac-to-Mac link (0.1.9): only private, link-local and Tailscale source addresses, at most 4 unauthenticated connections, nothing answered without a peer key (pairing only inside the 2-minute window); peer keys live in their own Keychain service `com.rehansyed.batterysync.mac.peers`, apart from the phone keys, and "Forget phone" never touches them. The app is not sandboxed, so no network entitlement is needed; `NSLocalNetworkUsageDescription` and `NSBonjourServices` are in its Info.plist. Data flows both ways only between a paired phone and Mac, each direction signed with the pairing key. The Mac app is not sandboxed (it must read IOKit and run `system_profiler`) and declares `NSBluetoothAlwaysUsageDescription`.
- Pairing is MITM-resistant by comparing the code on both screens; the key never travels. Reads need AUTH on that connection; snapshots are HMAC'd and replay-protected, so a rogue peripheral cannot feed the phone data and a rogue central cannot read.
- The snapshot holds device names and Bluetooth addresses (the same data the phone already keeps). The pairing key sits in the Keychain on the Mac and in the phone's private prefs (included in the app backup like the Automate token).
- Built and signed with the local certificate `Rehan Local Code Signing`, bundle id `com.rehansyed.batterysync.mac`, so the Bluetooth permission survives rebuilds.
- **Keychain access does not survive a rebuild.** The certificate is self-signed (no Team ID), so the login keychain records each build's exact code hash (`cdhash:` in the items' partition list) as allowed to read `com.rehansyed.batterysync.mac.pairing` and `...mac.peers`. TCC grants carry over; Keychain access does not. A new build gets macOS's "allow battery-sync to use ..." prompt, and until someone chooses **Always Allow** every key read fails: the phone's AUTH is answered with insufficient authorization and the link is dead, while listing the items (no secret needed) still shows the phone as paired. Rehan chose to keep the Keychain and warn clearly (`KeyAccess.swift`):
  - The app reads every pairing and peer key with prompts off (user interaction disabled for that read, and an authentication context that may not interact) at launch, after any key read that failed for access reasons (the phone's AUTH, a peer's handshake; never for a missing item or a bad proof), and every minute while blocked. errSecInteractionNotAllowed, errSecAuthFailed, user-cancelled, errSecNoAccessForItem and errSecInteractionRequired mean "needs Allow"; errSecItemNotFound means no key; anything else is reported with its code.
  - A key's bytes are dropped right after the read and never logged or printed.
  - Checked for real: an item owned by another program reads as "needs Allow" in milliseconds with no prompt (`KeyAccessTests.anotherProgramsItemNeedsAllowWithoutAPrompt`, opt-in with `BS_KEYTEST_SERVICE`).

## 6b. The Mac app

- **No menu bar, no Dock icon.** `LSUIElement`; the app is an accessory process with no status item. One exception: while this build may not read its pairing keys and the warning is not snoozed, a key icon (template image) shows in the menu bar, with "battery-sync can't use its pairing key", **Allow access…**, **Snooze for a day** and **Open battery-sync**; it goes as soon as the keys read.
- **Login item.** A plain per-user launch agent, `~/Library/LaunchAgents/com.rehansyed.batterysync.mac.login.plist` (`LoginAgent.swift`): the app's absolute executable path with `--background`, RunAtLoad, KeepAlive only after a crash (not after Quit), GUI session only, `AssociatedBundleIdentifiers` so Login Items names the app. The app turns it on at its first launch; after that the user's choice stands. The window's **Open at login** switch writes or removes the plist and loads or unloads it (`launchctl bootstrap` / `bootout gui/<uid>`; never booting out the job the app itself runs in). The window and `--status` read launchd's own job state (`launchctl print`): they say "on" only when the plist starts this very copy of the app and launchd can start it, else what is wrong (not loaded, cannot start with its exit code, starts another copy). **Why not SMAppService (0.1.7 to 0.1.10):** registering an `SMAppService.agent` records a launch requirement that, for this teamless self-signed app, pins the registering build's code hash; after an update launchd refused the new build ("spawn failed", exit 78 EX_CONFIG, "needs LWCR update"), and unregistering and registering again did not clear it (tried on the M1 with 0.1.10). A plain plist has no `BundleProgram` and no such requirement. **Migration, once at launch:** an SMAppService agent that is still registered is unregistered, and if it was on the plain agent replaces it (an old 0.1.6 `SMAppService.mainApp` item is removed too). The bundle still carries the old agent plist only so that this unregistration can find it.
- **One copy.** An exclusive `flock` on `instance.lock` in Application Support. A second copy (opened from Finder while the agent runs) posts a distributed notification so the running one shows its window, and exits; a second `--background` copy just exits.
- **Status window.** Opening the app by hand (Finder, /Applications, Spotlight, or again while it runs) shows a small window: this Mac's battery with health and cycles; the paired phone (connected now or the last sync, readings kept and how many the phone still has to fetch), the phone itself (level, charging or full, time to full or empty, health, temperature, age) and the devices only the phone knows; the Bluetooth devices on this Mac with fresher phone values filled in; Open at login, Notify when a device is low, Forget phone (asks first) and Quit. Closing it leaves the app running. While this build may not read its pairing keys, the window opens with a red notice, "Allow battery-sync to use its pairing key" (macOS asks again after each update; choose Always Allow), and an **Allow access…** button that reads the keys with the system prompt allowed. A read without the prompt then decides: only Always Allow clears the notice (Allow alone lasts one read). A notification with the same text and two actions (**Allow access…**, which opens the app and shows the prompt, and **Snooze for a day**) is posted when the problem is found and left in Notification Centre; if it was dismissed while the keys are still blocked it is posted again at most every 6 hours, and at once when a snooze ends. **Snooze for a day** hides the menu bar item and the notification for 24 hours (the end is kept in `state.json`, so it survives a restart); the window's notice stays, with "Snoozed until <time>". When the snooze ends and the keys are still blocked, both come back; keys that read meanwhile clear the snooze. Once the keys read, the notification is removed and the menu bar item goes (`KeyWarningPolicy`, tested with an injected clock).
- **Pairing.** A pairing request shows a notification (Allow and Deny actions; the app asks for notification permission at first launch) and a floating panel at the top right of the screen with the code, Allow and Deny. Closing the panel denies. "Phone paired" is notified when it worked.
- **Command line.** `--status` prints the same as the window (running or not, battery, health and cycles, paired phones, "Pairing key: OK" or "Pairing key: needs Allow (macOS asks after each update)" with "(snoozed until …)" while snoozed, plus a "Peer Mac keys" line when there are peers, last sync, history and ack, the phone and its devices, login item, low notifications) without starting Bluetooth, changing state or showing a prompt. `--dump-snapshot` prints the snapshot JSON. `--render-preview <png> [dark] [pair|waiting|unpaired|peers|keyblocked|keysnoozed]` renders the window or the panel with sample data (development aid; `keyblocked` and `keysnoozed` show the pairing key notice).

## 7. Low-battery notifications on the Mac

The Mac raises a notification ("<name> at <level>%", "Charge it soon.") for the devices it reads, with the phone's accessory rule (`AccessoryLow`): at or under 15 %, once per discharge, re-armed 10 points above the threshold or on charge. On by default for keyboards, mice and trackpads only, since the phone already alerts for the accessories it sees itself. `defaults write com.rehansyed.batterysync.mac lowBatteryAlerts -bool false` turns them off.

The status window's "Notify when a device is low" (section 4c, off by default, its own level) covers everything else: the phone, the devices the phone reports, other Macs, and Mac-read devices that are not keyboards, mice or trackpads. Those three kinds stay with the rule above, so no device is notified twice.

## 8. Later: desktop and Control Center widgets

Not built yet: a WidgetKit extension needs an `.appex` target, which needs full Xcode (this Mac has only the Command Line Tools, and SwiftPM cannot build app extensions). Plan:
1. Xcode project wrapping the existing SwiftPM package: the app target keeps `BatterySyncMac`, plus a Widget Extension target that links `BatterySyncMacCore`.
2. Shared data through an App Group container (`group.com.rehansyed.batterysync`): the app writes the latest `SnapshotDocument` JSON there after every refresh and calls `WidgetCenter.shared.reloadTimelines(ofKind:)` when a level changes by a point or more (WidgetKit budgets reloads).
3. Widgets: small (Mac battery plus the lowest device), medium (Mac plus up to four devices, filled rows per DESIGN.md), and a Control Center control (macOS 26 `ControlWidget`) that shows the lowest device and opens the status window.
4. Signing: App Groups need a provisioning profile, so the extension cannot use the local self-signed certificate; it needs a free or paid Apple Developer team. Decide that first.
5. Timeline: one entry per refresh with `.after(15 min)`; the widget never reads IOKit or Bluetooth itself.

## 9. Build order

1. This note and the vectors. 2. `mac/` (SwiftPM, background app with a status window). 3. Shared protocol, merge rule and tests, then the phone's BLE client, **Add Mac** screen and device integration. 4. Optional later: a CI job for the Mac build.
