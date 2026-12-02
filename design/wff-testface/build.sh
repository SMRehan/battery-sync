#!/bin/sh
# Builds design/wff-testface into wff-testface.apk (aapt2 + apksigner with the debug keystore). Run where the Android SDK is (the M2):
#   ANDROID_HOME=/opt/homebrew/share/android-commandlinetools design/wff-testface/build.sh [outdir]
set -e
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=${1:-$(mktemp -d)}
BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
JAR=$(ls -d "$ANDROID_HOME"/platforms/android-3* | sort -V | tail -1)/android.jar
mkdir -p "$OUT/compiled"
"$BT/aapt2" compile --dir "$HERE/res" -o "$OUT/compiled"
"$BT/aapt2" link -o "$OUT/unsigned.apk" -I "$JAR" --manifest "$HERE/AndroidManifest.xml" --min-sdk-version 30 --target-sdk-version 34 "$OUT"/compiled/*.flat
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$BT/apksigner" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --key-pass pass:android --out "$OUT/wff-testface.apk" "$OUT/aligned.apk"
echo "$OUT/wff-testface.apk"
