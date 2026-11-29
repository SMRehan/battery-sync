# Releasing battery-sync

GitHub Releases is the only way builds reach the phone and the watch.

## Ship a release

1. In the pull request, bump `version.txt` (for example `0.1.2`). Every push to the pull request builds both APKs and attaches them to the CI run as an artifact (kept 30 days) for testing; no release is made.
2. Merge the pull request into `main` once its CI run has passed. The merge publishes the pull request's own tested APKs (no rebuild, about a minute): CI checks that the merged code is exactly what the pull request built, that its run succeeded and that its version code is above the last release's, then creates the tag `v<version.txt>` on the merged commit and publishes `battery-sync-phone-<code>.apk` and `battery-sync-watch-<code>.apk`. If any of that doesn't hold (main moved while the pull request was open, it was merged before its run finished, or a fork built it with the debug key), CI rebuilds from the merge commit instead (about 6 minutes). To always get the fast path, update the pull request with `main` and let its run pass before merging. If that version already has a release (version.txt wasn't bumped), the merge publishes nothing, and the pull request run warns about it beforehand. Don't push `v*` tags by hand.
3. On the phone, open battery-sync. It checks GitHub when it opens or comes back (at most every 6 hours; 6 hours after a failed check; a 404 means "no release yet"). Or go to Settings, Updates, tap Check now: it says "Version 0.1.1 available".
4. On the update card (top of Devices), tap **Update** on the Phone app row. The app downloads the APK (GitHub hosts only, 50 MB cap), checks it is battery-sync at the release's version code and installs it itself. The first time Android opens "Install unknown apps" for battery-sync: allow it, then tap Update again. **Download in browser** is the fallback.
5. Tap **Send to watch** on the Watch app row (only offered when a watch connected right now reported an older build). The phone streams the APK to the watch; the watch checks it, stages it and starts the install by itself.

Both apps restart their own work after the install (phone: BootReceiver on MY_PACKAGE_REPLACED starts the monitor service; watch: UpdateReceiver re-schedules the workers and reports the new version to the phone).

### One-time permission on every watch

Wear OS has no "Install unknown apps" screen, so each watch needs this once, from a computer, with the watch connected over adb (it survives updates, not an uninstall):

```bash
adb shell appops set com.rehansyed.batterysync REQUEST_INSTALL_PACKAGES allow
```

Until then the watch says "Needs a one-time permission · Steps are on your phone" and the phone's update card shows this command with a Copy button (the watch reports whether it may install).

The charging screen turn (phone: Settings → Watch → Charging screen, also on the Watch page) needs its own one-time grants, once the watch runs 0.1.5 or later (Android ignores the first for a build that doesn't declare the permission). From 0.1.6 the first needs no computer: open battery-sync on the watch and tap **Charging screen turns**, which opens Wear OS's "Modify system settings?" screen. The commands:

```bash
adb shell appops set com.rehansyed.batterysync WRITE_SETTINGS allow
adb shell dumpsys deviceidle whitelist +com.rehansyed.batterysync
```

The first lets the watch change its display rotation (any turn). The second exempts the watch app from battery optimisation, which every turn needs: only then may it start, from the background, the foreground service that holds it awake while the screen is turned (Android defers power broadcasts to cached apps, so without it the unplug arrives late and the screen stays turned) and reads the accelerometer for Auto. Without it nothing turns. The watch reports both; the phone's Charging screen row shows only the missing ones, with a Copy button. The sideload builds declare `REQUEST_INSTALL_PACKAGES`; the Play builds don't and have no updater code. Both phone builds declare `INTERNET` (the Home Assistant source, which both have); `ManifestTest` checks both rules.

### What happens on each device

- **Phone, Update tapped:** download, check, PackageInstaller session with `USER_ACTION_NOT_REQUIRED` (Android 12+). Once battery-sync has installed itself it is the installer of record and later updates install without a confirmation. If Android still asks, the confirmation opens at once while the app is open; otherwise a notification ("battery-sync update ready, Tap to install", channel "App updates") carries it, because Android blocks activity starts from the background.
- **Watch, file arrives:** Play services writes the file (`receiveFile`), the watch checks and stages it, then starts the install session straight away, with the same confirm-or-notification rule. The watch asks for notification permission when the app opens. Tapping the "Version X ready" card in the app also installs.
- **Which watch counts:** the version comes from the watch's own battery report (a Data Layer item), read only from watches connected right now, so an unpaired watch's old item never triggers "Send to watch".

### Reading logs

Tag `AppUpdates` on the phone, `WatchUpdates` on the watch. The watch's log buffer covers only about two minutes, so stream it to a file before you start:

```bash
adb -s <watch> logcat > watch.log
```

Keep the watch unlocked while testing: a locked watch drops wireless adb.

## Never install a local debug build on the devices

Local builds are signed with the debug key, CI releases with the release key. Android refuses to update an app with a different key, and the only way round it is to uninstall, which deletes the history. The phone and watch also only talk to each other when both carry the same key. If you must reinstall (lost key, corrupted install), take a backup in Data settings first and restore it afterwards.

Test code on an emulator or a spare device, not on the two daily devices.

## Signing secrets

Repository secrets (Settings, Secrets and variables, Actions). Never commit them.

- `KEYSTORE_BASE64`: the release keystore, base64 encoded. The workflow decodes it to a temp file and sets `SIGNING_STORE_FILE`.
- `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS`, `SIGNING_KEY_PASSWORD`: read by `phone/build.gradle.kts` and `wear/build.gradle.kts` from those environment variables.

A tag build without `KEYSTORE_BASE64` fails. Keep an offline copy of the keystore: losing it means every device has to be reinstalled.

## Version codes

`versionCode = 1000 + github.run_number`, the same value for the phone and the watch from one run. It only grows, so every release is newer than the last. The code is also in the asset file names, and the app reads it from there. `versionName` is the tag without the `v`. Never set `VERSION_CODE` by hand for a release.

## Roll back

Codes only go up, so a rollback is a new release, not an older file:

1. Revert the bad commit on main.
2. Tag the next version (for example `v0.1.2`). CI gives it a higher code.
3. Update phone and watch as above.

If a release is broken and you want the app to stop offering it, delete that GitHub release (or mark it a pre-release): the app checks the latest non-pre-release.
