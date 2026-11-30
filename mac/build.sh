#!/usr/bin/env bash
# Builds "battery-sync for Mac.app" (release) into mac/build/ and signs it. The app has no menu bar item and no Dock icon
# (LSUIElement); it runs in the background, started at login by the agent below. Copy it to /Applications before the first launch:
# the login item points at the copy that registered it.
# Signing uses the local certificate so Bluetooth and Keychain grants survive rebuilds
# (an ad-hoc signature changes with every build). See ~/.claude/CLAUDE.md "Signing local macOS apps".
#
# Widgets: with full Xcode selected (xcode-select -p is not the Command Line Tools), the WidgetKit extension in Widget/ is built
# from Xcode/BatterySyncWidgets.xcodeproj and embedded in Contents/PlugIns. WIDGETS=0 skips it, WIDGETS=1 fails without Xcode.
# With only the Command Line Tools the app builds as before, without widgets.
set -euo pipefail

cd "$(dirname "$0")"
APP_NAME="battery-sync for Mac"
BUNDLE_ID="com.rehansyed.batterysync.mac"
EXECUTABLE="BatterySyncMac"
CERT="Rehan Local Code Signing"
VERSION="$(tr -d '[:space:]' < ../version.txt)"
OUT="build/${APP_NAME}.app"
WIDGET_ID="${BUNDLE_ID}.widgets"
WIDGETS="${WIDGETS:-auto}"

has_xcode() { [[ "$(xcode-select -p 2>/dev/null)" != *CommandLineTools* ]] && xcodebuild -version >/dev/null 2>&1; }
build_widgets=false
case "$WIDGETS" in
  0) ;;
  1) has_xcode || { echo "WIDGETS=1 needs full Xcode (xcode-select -p is $(xcode-select -p))" >&2; exit 1; }; build_widgets=true ;;
  *) if has_xcode; then build_widgets=true; else echo "Note: no full Xcode selected; building without the widgets." >&2; fi ;;
esac

swift build -c release
BIN_DIR="$(swift build -c release --show-bin-path)"

rm -rf "$OUT"
mkdir -p "$OUT/Contents/MacOS" "$OUT/Contents/Resources" "$OUT/Contents/Library/LaunchAgents"
cp "$BIN_DIR/$EXECUTABLE" "$OUT/Contents/MacOS/$EXECUTABLE"
cp Resources/archivo_variable.ttf Resources/Archivo-OFL.txt Resources/AppIcon.icns "$OUT/Contents/Resources/"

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
  <key>CFBundleIconFile</key><string>AppIcon</string>
  <key>CFBundleIconName</key><string>AppIcon</string>
  <key>NSHumanReadableCopyright</key><string>© 2026 SMRehan · MIT License</string>
  <key>LSApplicationCategoryType</key><string>public.app-category.utilities</string>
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

# With Xcode, also compile the icon into an asset catalog (Assets.car): macOS 26 surfaces such as the widget gallery look the
# icon up by CFBundleIconName there and show a generic icon for an .icns alone. The .icns stays for the CLT-only build.
if has_xcode && [[ "$WIDGETS" != 0 ]]; then
  ICONSET="build/AppIcon.iconset"; XCASSETS="build/Assets.xcassets"
  rm -rf "$ICONSET" "$XCASSETS"
  iconutil -c iconset Resources/AppIcon.icns -o "$ICONSET"
  mkdir -p "$XCASSETS/AppIcon.appiconset"
  cp "$ICONSET"/*.png "$XCASSETS/AppIcon.appiconset/"
  images=""
  for base in 16 32 128 256 512; do
    for scale in 1 2; do
      suffix=""; if [[ $scale == 2 ]]; then suffix="@2x"; fi
      f="icon_${base}x${base}${suffix}.png"
      images+="{\"idiom\":\"mac\",\"size\":\"${base}x${base}\",\"scale\":\"${scale}x\",\"filename\":\"$f\"},"
    done
  done
  printf '{"images":[%s],"info":{"version":1,"author":"xcode"}}\n' "${images%,}" > "$XCASSETS/AppIcon.appiconset/Contents.json"
  printf '{"info":{"version":1,"author":"xcode"}}\n' > "$XCASSETS/Contents.json"
  xcrun actool "$XCASSETS" --compile "$OUT/Contents/Resources" --platform macosx --minimum-deployment-target 14.0 \
    --app-icon AppIcon --output-partial-info-plist build/assetcatalog-info.plist --output-format human-readable-text \
    --notices --warnings | grep -v "^/\* com.apple.actool" || true
  [[ -f "$OUT/Contents/Resources/Assets.car" ]] || { echo "actool did not write Assets.car" >&2; exit 1; }
fi

APP_ENTITLEMENTS=()
if $build_widgets; then
  xcodebuild -quiet -project Xcode/BatterySyncWidgets.xcodeproj -target BatterySyncWidgets -configuration Release \
    CODE_SIGNING_ALLOWED=NO SYMROOT="$PWD/build/xcode" OBJROOT="$PWD/build/xcode/obj" BS_VERSION="$VERSION" build
  mkdir -p "$OUT/Contents/PlugIns"
  cp -R build/xcode/Release/BatterySyncWidgets.appex "$OUT/Contents/PlugIns/"
  APP_ENTITLEMENTS=(--entitlements Xcode/BatterySyncMac.entitlements)
fi

if security find-certificate -c "$CERT" >/dev/null 2>&1; then
  IDENTITY="$CERT"
else
  echo "WARNING: certificate \"$CERT\" not found; signing ad hoc. The Bluetooth permission and Keychain" >&2
  echo "         access will have to be granted again after every rebuild." >&2
  IDENTITY="-"
fi
# Nested code first: the extension with its sandbox + App Group entitlements, then the app around it.
if $build_widgets; then
  codesign --force --sign "$IDENTITY" --identifier "$WIDGET_ID" --entitlements Xcode/BatterySyncWidgets.entitlements \
    "$OUT/Contents/PlugIns/BatterySyncWidgets.appex"
fi
codesign --force --sign "$IDENTITY" --identifier "$BUNDLE_ID" ${APP_ENTITLEMENTS[@]+"${APP_ENTITLEMENTS[@]}"} "$OUT"
codesign --verify --strict --deep "$OUT"
codesign -dr - "$OUT"
$build_widgets && echo "Widgets: embedded (Contents/PlugIns/BatterySyncWidgets.appex)"
echo "Built: $(pwd)/$OUT (version ${VERSION})"
