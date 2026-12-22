#!/bin/bash
# Makes a zip to share. No Developer ID yet, so it is signed without an identity: the personal
# development certificate would put an email address in every copy.
set -euo pipefail
cd "$(dirname "$0")"
VERSION=$(/usr/libexec/PlistBuddy -c "Print CFBundleShortVersionString" Resources/Info.plist)
rm -rf build/release && mkdir -p build/release
OUT=build/release SIGN_ID=- ./build.sh
if strings -a "build/release/Voice Flow.app/Contents/MacOS/VoiceFlow" | grep -q "$HOME"; then
  echo "The app contains paths from this Mac. Delete .whisper-build and .build, then retry."; exit 1
fi
ditto -c -k --keepParent "build/release/Voice Flow.app" "build/release/VoiceFlow-Mac-$VERSION.zip"
shasum -a 256 "build/release/VoiceFlow-Mac-$VERSION.zip"
