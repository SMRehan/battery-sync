# Demo seeder (debug builds only)

Seeds realistic devices and a few hours of history so the notification, the widgets and the Devices page can be photographed on an emulator. It exists in the `sideloadDebug` variant only: release and play builds contain neither the receiver nor the class (`ManifestTest` checks this). The receiver is exported but needs `android.permission.DUMP`, which only the adb shell holds.

## Commands

```
# notification scenario (default), the phone plus the 6 devices below
adb shell am broadcast -n com.rehansyed.batterysync/.debug.DemoSeedReceiver -a com.rehansyed.batterysync.debug.SEED --es scenario notification --ei count 6

# watch and left bud full on the charger ("Full · on charger")
adb shell am broadcast -n com.rehansyed.batterysync/.debug.DemoSeedReceiver -a com.rehansyed.batterysync.debug.SEED --es scenario full --ei count 6

# Round 5: every source on the Devices page (two Macs, Home Assistant, rates, "Full · unplug" watch)
adb shell am broadcast -n com.rehansyed.batterysync/.debug.DemoSeedReceiver -a com.rehansyed.batterysync.debug.SEED --es scenario sources

# remove everything seeded
adb shell am broadcast -n com.rehansyed.batterysync/.debug.DemoSeedReceiver -a com.rehansyed.batterysync.debug.SEED --es scenario clear
```

Extras: `scenario` (`notification` default, `full`, `sources`, `ha`, `clear`), `count` (`--ei`, 1, 3 or 6 other devices, default 6; `sources`: 1 to 10, default 10), `charging_phone` (`--ez`, default false) and `level` (`--ei`, optional) shape the phone's seeded history.

The live phone level and charge state are the system's, not the seeder's. Set them on the emulator to match:

```
adb shell dumpsys battery set level 54      # and: set ac 1  (charging) / unplug / reset
```

## What is seeded

`count` takes a prefix of this list (the `full` scenario always includes the first two):

1. SMR's Watch (Google Pixel Watch 2), id `watch`: charging 72 % (`full`: 100 %, FULL).
2. SMR's Pixel Buds Pro 2: Left 64 %, Case 41 %, right bud not seen (last seen 2 h ago at 62 %), connected (`full`: left 100 % with its charging flag).
3. Wireless controller: 12 %, discharging (low).
4. MacBook Pro (`mac:` id, laptop, from the Mac): 80 %.
5. Doorbell (Home Assistant, `ha:` id): 45 %, reading 2 h old; off the widgets, like a new Home Assistant device.
6. Old speaker: 38 %, not connected, last seen 26 h ago.

History: the phone's last 6 h (draining about 9 % an hour with one charge, ending at `level`, or on the charger with `charging_phone`), the watch and buds over the same 6 h (buds with per-part levels), and 6 h for each other device.

### The `sources` scenario

A prefix of this list (default all ten); the phone's history is seeded as above.

1. SMR's Watch (Google Pixel Watch 2): 100 %, FULL on the charger since 10 minutes ago, real current +410 mA. The "full since" time is written to the `priority-signals` preferences (`fullSince`), so it ranks first as "Full · unplug".
2. SMR's Pixel Buds Pro 2: Left 64 %, Case 41 % (read by the Mac mini, a fresher reading than the phone's), right bud not seen; rate about -4 %/h (estimated); `alsoMacs` = MacBook Pro and Mac mini, so the row says "also seen by MacBook Pro and Mac mini" (and the Mac mini's "reports N devices" counts it).
3. Wireless controller: 12 % (low), draining about -9 %/h over its own 7-hour history of about 3 to 4 %/h.
4. MacBook Pro (`mac:demo-macbook-pro`, laptop): 76 % on battery, 6 h 10 min left, system power 8.4 W, 312 cycles, health 91 %, nested under it: 5. Travel mouse 58 % (mouse kind) and 6. Desk keyboard 91 % (keyboard kind) (`viaMacId`/`viaMacName` = MacBook Pro).
7. and 8. Under the Mac mini (a desktop Mac without a battery, `viaMacDesktop` true, no row of its own): Studio Display speaker 70 % and Desk trackpad 45 % (mouse kind).
9. Doorbell (Home Assistant) 45 %, reading 2 h old, and 10. Garage sensor 88 %. The Home Assistant settings are written with the address `http://homeassistant.demo.test:8123`, the two sensors and a last sync 4 minutes ago ("synced 4 min ago"); no token is saved, so nothing ever syncs or overwrites it. Both are off the widgets, like any new Home Assistant device.

History: 6 hours of readings per device (the controller 7), source `DEMO`. The Mac and Home Assistant states are written through `Repository.record` like the other scenarios, then the seeded rate is pinned (record would re-estimate or drop it).

Every history row has source `DEMO`. Each run starts by clearing the previous seed, so reseeding with another count or scenario is safe. `clear` deletes the seeded device rows (including `watch`) and every `DEMO` row, removes the seeded `fullSince` entries from the `priority-signals` preferences and the Home Assistant settings when they are the demo address (a real Home Assistant setup is never touched), and nothing else.

### The `ha` scenario

Home Assistant as a secondary source: a sensor linked to this phone (its history has a two-hour hole that Home Assistant's points fill, drawn dashed, with two redundant ones that are never drawn), a sensor linked to the watch (its own reading is three hours old, Home Assistant supplies the level), and a standalone doorbell that Home Assistant checked 6 minutes ago ("Checked 6 min ago · unchanged since ..."). Writes the demo Home Assistant address and the three selections into the settings; no token is saved, so nothing syncs.
