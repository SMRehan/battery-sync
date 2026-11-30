# Mac-to-Mac link: design spec (draft 2 for v0.1.9)

Status: approved by Rehan (30 Nov), draft 2. Draft 1 was reviewed by a fresh design reviewer (2 blockers, 5 major, 4 minor); every finding is resolved below (section 13). Builds on `docs/mac-companion.md` (pairing in section 3, frames in 4, the phone's snapshot and relay in 4c, dedupe in 5). Decision (Rehan, 30 Nov): **local network first, Tailscale as the fallback, Bluetooth as the last fallback.**

## 1. Goal

Two (or more) Macs running battery-sync for Mac exchange what each one reads, directly, without the phone in reach:

- each Mac shows the other Mac's own battery (level, charging, power, health, cycles) and the devices that Mac reads itself (Bluetooth profiler, IORegistry, accessory power sources such as the Keychron K6 published by its helper);
- a device that moves between Macs (the K6 connects to one Mac at a time) shows on the other Mac with its last level, its time and "on M1";
- the phone keeps relaying between Macs as today (companion note 4c); a Mac that hears the same device directly and through the phone shows it once.

Out of scope for v1: history between Macs (each Mac keeps its own 30-day log; the phone collects both), publishing anything into macOS's own battery UI (Bluetooth menu, Control Center) for the other Mac, relay through more than one Mac.

## 2. Roles and transports

Every Mac is a peer. For each paired pair, **only the Mac with the lower macId starts connections**; the other only listens (no simultaneous-connect storms). On each sync the initiator tries:

| Order | Transport | Discovery | Timeout |
|---|---|---|---|
| 1 | Local network: TCP via `Network.framework` | Bonjour `_bsmac._tcp` with a **random instance name** and **no TXT identity**; the initiator tries each instance and the right peer is the one that completes the handshake (section 4) | 3 s |
| 2 | Tailscale: the same TCP protocol | the peer's MagicDNS name and port, which the peer sends inside every authenticated frame (section 6, `net`) | 5 s |
| 3 | Bluetooth LE | the existing peripheral service plus the PEER characteristics (section 5); **already-paired peers only** | 10 s scan + connect |

- After wake or a network change the order always restarts at 1. Otherwise the transport that worked last is tried first.
- **Listener exposure.** The TCP listener (`NWListener`, port 47630, or any port when taken) drops a connection at once unless its source address is private (RFC 1918, fc00::/7 including Tailscale's fd7a:115c:a1e0::/48), link-local, or CGNAT 100.64.0.0/10 (Tailscale). At most 4 connections that have not finished the handshake; each is closed after 10 s.
- macOS asks once for Local Network access (Bonjour) and may ask once to accept incoming connections; the status window explains both and says when either was refused (then only Tailscale or Bluetooth work).

**Cadence.** Every 5 minutes; within 60 s of a change in what the Mac shows (values, not times; at most once a minute); on wake and network change, after a random 0–10 s delay. One connection per exchange: handshake, exchange frames both ways, close.

## 3. Pairing ("Add another Mac")

Pairing runs **over TCP only** (local network or Tailscale), and **only while "Add another Mac" is open on both Macs** (a 2-minute window, restarted by the button). Outside the window the listener answers a PAIR message with nothing and closes.

1. Mac A: **Add another Mac** lists Bonjour peers that are also in pairing mode, plus "Connect by Tailscale name…" (the user types the other Mac's MagicDNS name or 100.x address). Mac B has opened the same window.
2. A sends `0x01 | pubA(65) | nonceA(16) | idA(16) | nameA(len-prefixed UTF-8, ≤ 64 bytes)`; B answers `0x02 | pubB(65) | nonceB(16) | idB(16) | nameB(len-prefixed)`.
3. `sasInput = "bs-sas-mac-v1" | pubA | pubB | nonceA | nonceB | idA | idB | nameA | nameB`; `transcript = SHA-256(sasInput)`; 6-digit SAS as in the companion note. Both Macs show "Pair with <the other's name>? Code 482 913" (notification + floating panel).
4. `shared = ECDH`; `key = HKDF-SHA256(ikm = shared, salt = nonceA | nonceB, info = "bs-mac2mac-v1" | idA | idB, L = 32)`.
5. Confirmations `0x03 | HMAC(key, "confirm-a" | transcript)` and `0x04 | HMAC(key, "confirm-b" | transcript)` after both users confirm.
6. Both store `key` in a **separate Keychain service** `com.rehansyed.batterysync.mac.peers`, keyed by the peer's macId, with role `peer` and the peer's name. Phone keys stay in `com.rehansyed.batterysync.mac.pairing`; the phone-side AUTH, HISTORY and PHONE_SNAPSHOT accept only phone-role keys, and "Forget phone" never touches peer keys.
7. If a key for that macId already exists, pairing is refused unless the user chose "Pair again" on that peer's row first.

Forget on either side deletes only that peer's key.

## 4. Network protocol

Messages: `len(4, BE) | type(1) | payload`, at most 64 KiB.

| Type | When | Payload |
|---|---|---|
| `0x01`–`0x04` | pairing window only | section 3 |
| `0x10` HELLO | initiator first, responder answers | `id(16) | challenge(16)` |
| `0x11` PROOF | both, after HELLO | `HMAC(key, "auth-m2m-v1" | role | idI | idR | chalI | chalR)` (32); role is `"I"` or `"R"` |
| `0x12` DATA | both, after both proofs pass | sealed frame (section 6) |
| `0x13` BYE | either | none |
| `0x14` NOT_PAIRED | responder, when it has no key for `idI` | none; unauthenticated, shown as a hint ("M2 doesn't know this Mac; pair again"), never used to delete a key |

**Mutual authentication.** Each side proves it holds the peer key, over both challenges and both ids, before any data. A wrong proof closes the connection; three failures from one address in 10 minutes block it for 10 minutes. A NOT_PAIRED reply does not count as a failure.

**Session keys and encryption.** After both proofs:
`kI→R = HKDF(key, salt = chalI | chalR, info = "m2m-sess" | idI | idR | "I2R")`, `kR→I` likewise with `"R2I"`. Each direction seals frames with ChaCha20-Poly1305 (CryptoKit `ChaChaPoly`), nonce = a 96-bit counter starting at 0 for that session. Direction-bound keys stop a frame being reflected back to its sender; fresh challenges per connection stop replay across connections; the counter stops replay and reordering within one; contents (names, addresses) are never readable on the network. No stored seq is needed.

## 5. Bluetooth fallback (paired peers only)

The Mac's peripheral service gets two characteristics: `PEER_HELLO` (`...0008`, write + read) carrying HELLO, PROOF and NOT_PAIRED as above, and `PEER_DATA` (`...0009`, long write + long read) carrying sealed frames. They use peer-role keys only; the phone characteristics never accept a peer key and the PEER ones never accept a phone key. The central role (`CBCentralManager`) runs only while both network transports have failed for that peer. Sealed frames over BLE stay within 512 bytes: the oldest device readings go first, the Mac's own battery always stays.

## 6. Frame contents

The sealed plaintext is gzip of UTF-8 JSON:

```json
{"v":1,
 "mac":{"id":"<lowercase uuid>","name":"MacBook Pro","battery":{ ...same fields as the Mac's snapshot... }},
 "net":{"tailscaleName":"mac-b.tailnet.ts.net","port":47630},
 "devices":[
  {"addr":"02:00:5E:10:00:01","name":"Pixel Buds Pro 2","kind":"EARBUDS","level":85,"readingAtMs":1795950000000,
   "src":"profiler","connected":true,"vid":1133,"pid":45091},
  {"name":"Keychron K6","kind":"OTHER","minorType":"Keyboard","level":69,"readingAtMs":1795990000000,
   "src":"accessory","connected":true,"vid":1452,"pid":591}]}
```

- **macId** is canonically the lowercase UUID string everywhere in code, JSON and on the phone; on the wire in HELLO and pairing it is that UUID's 16 raw bytes.
- `net` is the sender's own MagicDNS name (read from Tailscale's local CLI or LocalAPI when present, else absent) and listening port, refreshed on every exchange, so a pairing made over Bonjour learns the Tailscale route too.
- The receiver drops a frame whose `mac.id` is not the authenticated peer.
- **What a Mac sends:** its own battery and the devices it reads itself. Never the phone's devices, never another Mac's (one hop; the phone already relays between all paired Macs), never the peer's own rows.

## 7. Identity, dedupe and where peer rows go

Identity, in order:

1. `bt:<normalised address>` when an address is known;
2. otherwise `macdev:<name>|<KIND>`, **the same form the phone already uses** for address-less Mac devices (`MacMerge.accessoryId`), scoped by the Mac that reports it.

Joining rules:

- Rows with the same `bt:` key join.
- An address-less row joins an address row only when vendor id, product id and name all match (the K6 seen by the profiler on one Mac and as an accessory on another).
- Two address-less rows from **different** Macs that both say `connected: true` never join (two identical keyboards, one per Mac).
- A phone-relayed row whose `macId` is a directly paired peer is matched to that peer's direct rows by name and kind within that peer, and the direct row replaces it when it is at least as fresh.
- A row whose origin is the receiving Mac is dropped (loop guard).

Values: the existing freshest-wins rule (companion note 4c), own > direct peer > phone relay when times tie. Reading times are clamped to the receive time.

**Peer rows are display-only.** They never go into `history.jsonl` (history records only reader output), never into the snapshot, HISTORY or anything sent to the phone, and never trigger the Mac's low-battery notifications (the Mac that reads the device notifies). The merge for display is computed separately from `history.recordDevices(...)`.

**A device on the other Mac.** A device a peer reports as connected that this Mac doesn't see shows under that Mac as "69% · 14:43 · on M1"; older than 30 minutes, its age shows and the row greys out.

## 8. UI

- "Your other Macs" becomes one section per peer: name; link now ("Wi-Fi", "Tailscale", "Bluetooth", or "Last seen 2 h ago"); its battery with health and cycles; its devices.
- Add another Mac (pairing window); per peer: Pair again, Forget (asks first), Tailscale name (shows what the peer sent; editable).
- Widgets read the merged display model with the data-path glyph "via <Mac name>".
- `--status` lists peers, transport last used and last exchange.

## 9. Security and privacy

- Data leaves a Mac only to a paired peer, after mutual authentication, encrypted and authenticated per direction. The listener accepts only private, link-local and Tailscale source addresses and answers nothing without the key (pairing only inside the 2-minute window on both Macs).
- Bonjour advertises a random instance name and no identity; nothing tracks a Mac across networks.
- Peer keys and phone keys live in separate Keychain services with their roles; neither can stand in for the other.
- The companion note's "No network entitlement; Bluetooth only" (section 6) is updated: the Mac now listens on TCP. The app is not sandboxed, so no entitlement is needed.
- No Bluetooth addresses, device names or Mac names in logs. Tests and fixtures use the documentation ranges (02:00:5E:…, AA:00:00:…).
- Tailscale is only a network path: no Tailscale API keys, no control-plane calls.

## 10. Failure handling

| Case | Behaviour |
|---|---|
| Peer asleep / offline | all transports fail; last data stays with its age; next tick or wake |
| Local Network permission refused | skip Bonjour; Tailscale, then Bluetooth; window says so |
| Peer lost its key (reinstalled) | NOT_PAIRED hint: "pair again"; nothing deleted |
| Key mismatch | proof fails, connection closed; after 3 failures the address is blocked 10 min; window shows "Can't verify M2" |
| Clock skew | readings clamped to receive time |
| Large device lists | TCP has room; BLE drops oldest readings |
| Old peer build | no Bonjour service, no PEER characteristics; phone relay keeps working |

## 11. Tests

- Swift unit: framing; pairing transcript with ids and names; proofs (good, wrong key, reflected, swapped roles); session keys and sealing (tamper, replay, reorder, reflection); NOT_PAIRED; Keychain role separation (a peer key fails the phone AUTH; Forget phone keeps peers); listener source filter; identity and joins (bt, vid/pid, two identical keyboards on two Macs, relay replaced by direct, loop guard); peer rows never reach history, phone snapshot or low alerts; transport order and reset on network change; only the lower id initiates.
- Vectors added to `docs/mac-companion-vectors.json` (pairing transcript, proofs, session keys, a sealed frame).
- Integration: two instances on one Mac over loopback with separate data folders (`--data-dir`), a fixed test key.
- Live: M1 and M2 on the same Wi-Fi; M2 on Tailscale only; network off with Bluetooth on; the K6 moved from one Mac to the other.

## 12. Build order

1. Identity, joins and display-only peer rows (pure, tested).
2. Keychain role separation (and the phone characteristics refusing peer keys).
3. TCP framing, handshake, session keys, sealing; loopback test.
4. Pairing window over TCP; Bonjour; Tailscale name from `net`.
5. BLE PEER characteristics and central role.
6. UI, widgets, `--status`; companion note sections 2 and 6 updated.

## 13. Review resolutions (draft 1 → 2)

| # | Finding | Resolution |
|---|---|---|
| B1 | BLE pairing undefined; Mac and phone keys mixed | pairing over TCP only; separate Keychain service with roles; phone characteristics refuse peer keys (3, 5, 9) |
| B2 | anyone can start pairing; ids unauthenticated | 2-minute pairing window on both Macs; ids and names in the transcript and key derivation; no silent overwrite (3) |
| M3 | plaintext on the wire; frames reflectable | per-direction session keys, ChaCha20-Poly1305, counter nonces; frame must come from the authenticated peer (4, 6) |
| M4 | listener exposure; Bonjour identity | source-address filter; cap on unauthenticated connections; random instance name, no TXT id (2, 9) |
| M5 | identity keys don't match the phone's relay | `macdev:` form shared with the phone; vid/pid in frames; no join of two connected address-less rows across Macs; relay matched within its peer (7) |
| M6 | peer rows could reach history, phone, alerts | display-only rule (7) |
| M7 | no way to learn the peer's Tailscale name | `net` in every authenticated frame (6) |
| m8 | "not paired" undetectable | NOT_PAIRED hint message (4, 10) |
| m9 | sticky BLE after one success | order resets on wake and network change (2) |
| m10 | macId form | lowercase UUID string; 16 raw bytes on the wire (6) |
| m11 | connect storms | lower id initiates; 0–10 s jitter (2) |

## 14. Build notes (v0.1.9 implementation)

Clarifications made while building; none changes the approved behaviour.

- Message `len` counts the type byte and the payload (so the 64 KiB limit is on the whole message). Names in the pairing transcript are length-prefixed (1 byte) so no two name pairs give the same bytes.
- Bonjour advertises one TXT key `p=1` only while "Add another Mac" is open, so a pairing Mac can list the others that are pairing; it carries no identity.
- A NOT_PAIRED answer on a Bonjour instance only means "some other Mac" and never sets the peer's hint; over Tailscale (a name-specific route) it does.
- Only the lower-id Mac starts exchanges, so a change on the higher-id Mac reaches the other at its next call (at most 5 minutes).
- Bluetooth frames are fitted so the whole DATA message (5 bytes of framing plus the sealed frame) is at most 512 bytes. The central role lives in the same Bluetooth permission as the peripheral.
- `--data-dir <path>` gives a second instance its own folder and its own (suffixed) Keychain services, so it never reads the real keys. `--peer-loopback-demo` runs two in-process instances over loopback with a fixed test key.
