# Home Assistant as a battery source

battery-sync can show batteries your Home Assistant knows about: a battery doorbell or camera (Reolink, Ring, Eufy,
Blink…), Zigbee and Z-Wave sensors, remotes, locks. They appear under **Other devices** with a house mark
("From Home Assistant"), with history, a low-battery alert at their own level and a "when to charge" prediction.

Both builds (Play and sideload) have it.

## Set up

1. In Home Assistant, open your profile (bottom left), **Security**, **Long-lived access tokens**, **Create token**.
   Name it "battery-sync" and copy it. Home Assistant shows it only once.
2. On the phone: **Settings**, **Data source**, **Home Assistant**, **Set up**.
3. **Address**: what you open Home Assistant with, for example
   - `http://homeassistant.local:8123` or `http://192.168.1.20:8123` at home,
   - `http://homeassistant.tail1234.ts.net:8123` or `http://100.x.y.z:8123` over Tailscale,
   - `https://xxxxxxxx.ui.nabu.casa` with Nabu Casa, or your own `https://` address.

   Paths are ignored (pasting `…/lovelace/0` is fine). Plain `http://` is accepted only for local, private and
   Tailscale addresses; an address on the internet must use `https://`, so the token never crosses the internet
   unencrypted.
4. Paste the token and tap **Test connection**. "Connected" means Home Assistant answered "API running" to the token.
   The address and the token are saved only then.
5. Tap **Choose devices**. Every battery sensor is listed, grouped by area, with its current level and age. Tick the
   ones to show and tap **Save**. Nothing is shown until it is ticked.

Errors say what went wrong: the address can't be found or doesn't answer (not on the same network or on Tailscale),
the HTTPS certificate isn't trusted, the token was refused (401), the user may not read the entities (403), or
something other than Home Assistant answered.

A self-signed certificate works once its CA is installed in Android (Settings, Security, Encryption and credentials,
Install a certificate, CA certificate). Otherwise use `http://` on your home network or Tailscale.

## What battery-sync reads

| Request | When | What for |
|---|---|---|
| `GET /api/` | Test connection | checks the address and the token |
| `GET /api/states` | Choose devices | the list of battery sensors |
| WebSocket `/api/websocket`: `config/entity_registry/list`, `config/device_registry/list`, `config/area_registry/list` | Choose devices | device names and areas for the list; if refused (a non-admin user), sensors are listed by their friendly names |
| `GET /api/states/<entity_id>` | every sync, per ticked sensor and its charging sensor | the current level |
| `GET /api/history/period/<start>?filter_entity_id=…&minimal_response&no_attributes` | every sync | the changes since the last sync; the first sync of a newly ticked sensor reads the last 10 days (Home Assistant's default recorder window) |

Syncs run every 15 minutes (WorkManager, only with a network), when the app opens or comes back (at most every
2 minutes), and right after **Save** or **Sync now**. battery-sync never writes to Home Assistant.

Which entities count:

- **Level**: `sensor.*` with `device_class: battery` and unit `%` (or none). The state is the level.
- **Charging**: a `binary_sensor.*` with `device_class: battery_charging` on the same device (or, without the
  registry, with the same entity id stem, such as `sensor.front_door_battery` and
  `binary_sensor.front_door_battery_charging`). `on` shows as charging.
- `binary_sensor.*` with `device_class: battery` (low or OK only) has no level, so it isn't listed; the picker says
  how many were left out.

## How readings are stored

- Each ticked sensor is a device `ha:<entity_id>` named after its Home Assistant device (or friendly name).
- Readings keep **Home Assistant's own times**: a history row at every change (`last_changed`), and while the level
  stands still a repeat row at most every 15 minutes at the time Home Assistant last heard from the device
  (`last_reported`, Home Assistant 2024.3 and later). Rows are deduplicated by device and time, so re-reading an
  overlap never doubles a point. Their source is "Home Assistant".
- The age shown ("Updated 1 h ago") is the time Home Assistant last heard from the device. Battery cameras report
  rarely, so they often show an age and the grey stale colour after 30 minutes, the same rule as every other device.
  A sensor Home Assistant marks unavailable keeps its last level and says "Unavailable in Home Assistant".
- When Home Assistant's device registry gives a Bluetooth address for the device and the phone already shows that
  Bluetooth device, the reading joins that row instead of adding a second one. The phone's own reading wins unless
  Home Assistant's is newer (by more than 30 seconds): the same per-value rule as the Mac companion (`MacMerge`, [mac-companion.md](mac-companion.md)). The device page then says "Partly from Home Assistant".
- "When to charge": once a few days of falling levels exist, a line through the current discharge says when the
  device reaches its alert level ("15% around 12 Dec · in 23 days"), with its track record, like every prediction.
- Home Assistant devices stay out of the ongoing notification (it lists what is with you) and start with
  **Show on widgets** off; turn it on on the device's page. Low alerts arrive as usual.
- Unticking a sensor removes its device and the rows Home Assistant added. **Remove Home Assistant** deletes the
  token, the address, every Home Assistant device and its history from battery-sync. Nothing changes in Home Assistant.

## Privacy and security

- battery-sync talks only to the address you enter. No other server sees anything about your Home Assistant.
- The token stays on the phone, encrypted with an AES key held in the Android Keystore. The encrypted file is in the
  app's no-backup folder: neither Android's backup nor battery-sync's own backup (Data settings) carries it, so a
  restore on another phone asks for the token again. The address and the ticked sensors are backed up.
- The token is sent only in the `Authorization` header and inside the WebSocket after Home Assistant asks for it,
  never in a URL. Redirects are not followed, so the token is never sent on to another address. Logs (tag
  `HomeAssistant`) carry only the host, the path and the outcome; tests check that the token never appears in them.
- Plain `http://` is refused for internet addresses. The app's network security configuration allows cleartext only
  because Android can't limit it to private addresses; the address check does that instead.
- Certificates you installed yourself are trusted (for a Home Assistant with your own CA). The GitHub update check in
  the sideload build is unaffected: it uses https only, checks that the download is battery-sync at the release's version, and Android installs only an update signed with the same key.
- A token gives full access to your Home Assistant as that user. Use a dedicated user (non-admin works; the picker
  then lists sensors by name) and revoke the token in your profile when you stop using battery-sync.

## Play and sideload

Both builds have the same features, so both declare `INTERNET` (in the main manifest). Only the self-updater
(GitHub Releases, `REQUEST_INSTALL_PACKAGES`, the install receiver) stays in the sideload build. `ManifestTest`
checks both rules. For the Play listing's Data safety form: the app sends no data to the developer or third parties;
network access is only to the user's own Home Assistant.

## Linking a sensor to a device battery-sync already has (0.1.9)

A Home Assistant battery sensor that is the same device as this phone, the watch, a Bluetooth device or a Mac can be linked to it in the picker ("Same as this phone", with Change and "Show as its own device"). The picker suggests a link only when it is clear: this phone by the registry device's model and manufacturer or its name equal to the phone's alias, the watch by name or model, a Bluetooth device by address and else exact name, a Mac by name; a sensor that matches two devices equally, or a device two sensors claim equally, gets no suggestion. Sensors ticked before links existed are matched once, on the next sync, by the same rule (an unambiguous match only; a Bluetooth sensor the phone already filled in keeps that link).

A linked sensor has no row of its own; Home Assistant is a secondary source:

- Live value: the device's own reading wins. Home Assistant's level is used only when its reading is more than 15 minutes newer than the device's own, and is marked as Home Assistant's (`valueSources.level = "ha"`). The device page says "Home Assistant fills gaps."
- History: Home Assistant's points are stored on the device (source `HOME_ASSISTANT`) only where the device has no reading of its own within 15 minutes either side, read back 10 days when linked and from the last good sync after. The charts apply the same rule to what is stored and draw Home Assistant-filled stretches dashed ("Filled by Home Assistant" in the legend).
- Freshness: a Home Assistant value is stale only when the last good sync is older than 30 minutes or Home Assistant marks it unavailable. A sensor that rarely changes reads "Checked 6 min ago · unchanged since 14:20" (Home Assistant's `last_reported` when it has one, else `last_updated`).
