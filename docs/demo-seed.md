# Demo seeder (debug builds only)

Seeds realistic devices and a few hours of history so the notification, the widgets and the Devices page can be photographed on an emulator. It exists in the `sideloadDebug` variant only: release and play builds contain neither the receiver nor the class (`ManifestTest` checks this). The receiver is exported but needs `android.permission.DUMP`, which only the adb shell holds.

## Commands

```
# notification scenario (default), the phone plus the 6 devices below
adb shell am broadcast -n com.rehansyed.batterysync/.debug.DemoSeedReceiver -a com.rehansyed.batterysync.debug.SEED --es scenario notification --ei count 6

# watch and left bud full on the charger ("Full · on charger")
adb shell am broadcast -n com.rehansyed.batterysync/.debug.DemoSeedReceiver -a com.rehansyed.batterysync.debug.SEED --es scenario full --ei count 6

# remove everything seeded
adb shell am broadcast -n com.rehansyed.batterysync/.debug.DemoSeedReceiver -a com.rehansyed.batterysync.debug.SEED --es scenario clear
```

Extras: `scenario` (`notification` default, `full`, `clear`), `count` (`--ei`, 1, 3 or 6 other devices, default 6), `charging_phone` (`--ez`, default false) and `level` (`--ei`, optional) shape the phone's seeded history.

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

Every history row has source `DEMO`. Each run starts by clearing the previous seed, so reseeding with another count or scenario is safe. `clear` deletes the seeded device rows (including `watch`) and every `DEMO` row, and touches nothing else.
