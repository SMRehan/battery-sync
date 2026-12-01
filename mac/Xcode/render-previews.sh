#!/usr/bin/env bash
# Renders the Mac widgets with sample devices to PNGs (dev aid; works with the Command Line Tools or Xcode).
# usage: mac/Xcode/render-previews.sh <out-dir> [--no-picked-icons]
set -euo pipefail
cd "$(dirname "$0")/.."
OUT="${1:?usage: render-previews.sh <out-dir> [--no-picked-icons]}"
BIN="build/widget-previews"
mkdir -p build
swiftc -O -target "$(uname -m)-apple-macos14.0" -o "$BIN" \
  Sources/BatterySyncWidgetData/*.swift Widget/DevicesWidgetView.swift Widget/PathGlyphs.swift Xcode/WidgetPreviews/main.swift
"$BIN" "$OUT" "${@:2}"
