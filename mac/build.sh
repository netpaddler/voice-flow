#!/bin/bash
# Builds "build/Voice Flow.app". Signs with the first Apple Development identity so macOS
# keeps the Accessibility and mic permissions across rebuilds. Override with SIGN_ID.
set -euo pipefail
cd "$(dirname "$0")"

swift build -c release
BIN=$(swift build -c release --show-bin-path)

OUT=${OUT:-build}
APP="$OUT/Voice Flow.app"
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
cp "$BIN/VoiceFlow" "$APP/Contents/MacOS/"
strip -Sx "$APP/Contents/MacOS/VoiceFlow"
cp Resources/Info.plist "$APP/Contents/"
cp Resources/AppIcon.icns "$APP/Contents/Resources/"

SIGN_ID=${SIGN_ID:-$(security find-identity -v -p codesigning | awk '/Apple Development/{print $2; exit}')}
codesign --force --options runtime --entitlements Resources/VoiceFlow.entitlements --sign "${SIGN_ID:--}" "$APP"
codesign --verify --strict "$APP"
echo "Built $APP"
