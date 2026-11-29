# battery-sync

Battery levels for your phone, watch and Bluetooth accessories, on one screen and on your watch face.
An Android phone app plus a Wear OS app, written in Kotlin and Jetpack Compose. It replaces the usual
mix of a battery-health app, a phone-battery watch complication and an accessory battery monitor.

- Phone: level, charging state, charge and drain history, battery health estimate, time-to-full and time-to-empty predictions.
- Accessories: earbuds (left, right and case), headphones, stylus, controllers and other Bluetooth devices that report a level.
- Watch: the same batteries in the app and tile, and complications (phone battery, lowest accessory) for any watch face.
- Alerts when something is low or a device has been disconnected for a while.
- Material You colours, light and dark, large text and right-to-left layouts.

## Flavours

| | `play` | `sideload` |
|---|---|---|
| Network | none (no `INTERNET` permission) | checks GitHub Releases once a day for a newer build |
| Updates | through Google Play | download from the release; "Send to watch" appears only when the watch reports an older build |
| Application id | `com.rehansyed.batterysync` | `com.rehansyed.batterysync` |

Phone and watch builds must be signed with the same key: Android only installs updates signed alike,
and the Wear Data Layer only connects apps signed alike.

## Build

Needs JDK 21 and the Android SDK (`local.properties` with `sdk.dir`, or `ANDROID_HOME`).

```bash
./gradlew :shared:test
./gradlew :phone:assembleSideloadDebug :wear:assembleSideloadDebug
```

APKs land in `phone/build/outputs/apk/` and `wear/build/outputs/apk/`. Release builds read the signing
key from environment variables (`SIGNING_STORE_FILE`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`,
`SIGNING_KEY_PASSWORD`) and fall back to the debug key when they are not set.

## Install the sideload APKs

1. Download `battery-sync-phone-<n>.apk` and `battery-sync-watch-<n>.apk` from the latest release (or from a CI run's artifacts).
2. Install the phone APK on the phone.
3. Install the watch APK with `adb`:

   ```bash
   adb -s <watch-serial> install battery-sync-watch-<n>.apk
   ```

4. To let the phone app push watch updates later ("Send to watch"), allow installs from the watch app once:

   ```bash
   adb -s <watch-serial> shell appops set com.rehansyed.batterysync REQUEST_INSTALL_PACKAGES allow
   ```

   The setting survives updates.

## Optional: kernel battery data

Capacity and state-of-health from the kernel need a permission that only the system can grant. Without it the app
falls back to estimates from charge sessions. To give it the data, grant once from a computer:

```bash
adb shell pm grant com.rehansyed.batterysync android.permission.BATTERY_STATS
```

The grant is lost if the app is uninstalled. Alternatively, an [Automate](https://llamalab.com/automate/) flow can read
the data and hand it to the app through a token-checked broadcast (Settings → Privileged: Automate).

## Optional: turn the watch's charging screen

On a stand that holds the watch sideways or upside down, Wear OS still draws its charging screen upright. In the phone
app, **Settings → Watch → Charging screen** chooses how the watch turns its display while it charges: **Auto** reads the
watch's accelerometer on the charger and turns the screen upright (lying flat, nothing turns), and **Left 90°**, **180°**
and **Right 90°** override it. The display turns back the moment the watch comes off its charger.

Two one-time permissions (both survive updates; the phone shows whichever are still missing). Changing the rotation:
open battery-sync on the watch and tap **Charging screen turns**, which opens Wear OS's "Modify system settings?" screen.
Any turn also needs battery optimisation off for the watch app, which Wear OS has no screen for. From a computer with
the watch on adb (the first line is the fallback for the tap):

```bash
adb -s <watch-serial> shell appops set com.rehansyed.batterysync WRITE_SETTINGS allow
adb -s <watch-serial> shell dumpsys deviceidle whitelist +com.rehansyed.batterysync
```

The first lets the watch app change the display rotation. The second turns battery optimisation off for the watch app,
so it may start the foreground service that holds it awake while the screen is turned: Android holds power broadcasts
back from a cached app until it is next active, so without the service the watch would hear the unplug late and stay
turned on the wrist. The service also reads the accelerometer for Auto (a background app gets no motion sensor events).
Without the second grant nothing turns. Android only accepts the first command once the watch runs a build that
declares the permission.

## Privacy

Everything stays on your devices. The `play` build has no network access at all. The `sideload` build only asks
GitHub Releases whether a newer version exists; it sends nothing about you or your devices. No analytics, no ads, no accounts.

## Design

The design system, boards and build handover are in [`DESIGN.md`](DESIGN.md) and [`design/`](design/).

## Licence

[MIT](LICENSE). Third-party icons are credited in [`NOTICE`](NOTICE).
