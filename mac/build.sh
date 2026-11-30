#!/usr/bin/env bash
# Builds "battery-sync for Mac.app" (release) into mac/build/ and signs it. The app has no menu bar item and no Dock icon
# (LSUIElement); it runs in the background, started at login by the agent below. Copy it to /Applications before the first launch:
# the login item points at the copy that registered it.
# Signing uses the local certificate so Bluetooth and Keychain grants survive rebuilds
# (an ad-hoc signature changes with every build). See ~/.claude/CLAUDE.md "Signing local macOS apps".
set -euo pipefail

cd "$(dirname "$0")"
APP_NAME="battery-sync for Mac"
BUNDLE_ID="com.rehansyed.batterysync.mac"
EXECUTABLE="BatterySyncMac"
CERT="Rehan Local Code Signing"
VERSION="$(tr -d '[:space:]' < ../version.txt)"
OUT="build/${APP_NAME}.app"

swift build -c release
BIN_DIR="$(swift build -c release --show-bin-path)"

rm -rf "$OUT"
mkdir -p "$OUT/Contents/MacOS" "$OUT/Contents/Resources" "$OUT/Contents/Library/LaunchAgents"
cp "$BIN_DIR/$EXECUTABLE" "$OUT/Contents/MacOS/$EXECUTABLE"
cp Resources/archivo_variable.ttf Resources/Archivo-OFL.txt "$OUT/Contents/Resources/"

cat > "$OUT/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>CFBundleDevelopmentRegion</key><string>en</string>
  <key>CFBundleExecutable</key><string>${EXECUTABLE}</string>
  <key>CFBundleIdentifier</key><string>${BUNDLE_ID}</string>
  <key>CFBundleName</key><string>${APP_NAME}</string>
  <key>CFBundleDisplayName</key><string>${APP_NAME}</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleInfoDictionaryVersion</key><string>6.0</string>
  <key>CFBundleShortVersionString</key><string>${VERSION}</string>
  <key>CFBundleVersion</key><string>${VERSION}</string>
  <key>LSMinimumSystemVersion</key><string>14.0</string>
  <key>LSUIElement</key><true/>
  <key>NSHighResolutionCapable</key><true/>
  <key>NSPrincipalClass</key><string>NSApplication</string>
  <key>NSBluetoothAlwaysUsageDescription</key>
  <string>battery-sync sends this Mac's battery and its connected Bluetooth devices' batteries to your paired phone over Bluetooth. Nothing leaves the two devices.</string>
</dict>
</plist>
PLIST

# The login item (SMAppService.agent): starts the app at login with --background (no window), restarts it after a crash but
# not after Quit (a clean exit), and only in the logged-in GUI session.
cat > "$OUT/Contents/Library/LaunchAgents/${BUNDLE_ID}.agent.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>${BUNDLE_ID}.agent</string>
  <key>BundleProgram</key><string>Contents/MacOS/${EXECUTABLE}</string>
  <key>ProgramArguments</key><array><string>${EXECUTABLE}</string><string>--background</string></array>
  <key>AssociatedBundleIdentifiers</key><array><string>${BUNDLE_ID}</string></array>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><dict><key>SuccessfulExit</key><false/></dict>
  <key>LimitLoadToSessionType</key><string>Aqua</string>
  <key>ProcessType</key><string>Interactive</string>
</dict>
</plist>
PLIST
plutil -lint "$OUT/Contents/Info.plist" "$OUT/Contents/Library/LaunchAgents/${BUNDLE_ID}.agent.plist" >/dev/null

if security find-certificate -c "$CERT" >/dev/null 2>&1; then
  codesign --force --sign "$CERT" --identifier "$BUNDLE_ID" "$OUT"
else
  echo "WARNING: certificate \"$CERT\" not found; signing ad hoc. The Bluetooth permission and Keychain" >&2
  echo "         access will have to be granted again after every rebuild." >&2
  codesign --force --sign - --identifier "$BUNDLE_ID" "$OUT"
fi
codesign --verify --strict "$OUT"
codesign -dr - "$OUT"
echo "Built: $(pwd)/$OUT (version ${VERSION})"
