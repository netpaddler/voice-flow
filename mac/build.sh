#!/bin/bash
# Builds "build/Voice Flow.app". Signs with the first Apple Development identity so macOS
# keeps the Accessibility and mic permissions across rebuilds. Override with SIGN_ID.
set -euo pipefail
cd "$(dirname "$0")"

CMAKE=$(command -v cmake || ls -d "$HOME"/Library/Android/sdk/cmake/*/bin/cmake 2>/dev/null | tail -1)
[ -n "$CMAKE" ] || { echo "cmake not found"; exit 1; }

if [ ! -f .whisper-build/src/libwhisper.a ]; then
  "$CMAKE" -S ../third_party/whisper.cpp -B .whisper-build -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_OSX_ARCHITECTURES=arm64 -DCMAKE_OSX_DEPLOYMENT_TARGET=14.0 -DBUILD_SHARED_LIBS=OFF \
    -DWHISPER_BUILD_TESTS=OFF -DWHISPER_BUILD_EXAMPLES=OFF -DWHISPER_BUILD_SERVER=OFF \
    -DGGML_METAL=ON -DGGML_METAL_EMBED_LIBRARY=ON -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_BLAS=ON
  "$CMAKE" --build .whisper-build -j 6
fi

swift build -c release
BIN=$(swift build -c release --show-bin-path)

APP="build/Voice Flow.app"
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"
cp "$BIN/VoiceFlow" "$APP/Contents/MacOS/"
cp Resources/Info.plist "$APP/Contents/"
cp Resources/AppIcon.icns "$APP/Contents/Resources/"
cp ../app/src/main/assets/ggml-silero-v6.2.0.bin "$APP/Contents/Resources/"

SIGN_ID=${SIGN_ID:-$(security find-identity -v -p codesigning | awk '/Apple Development/{print $2; exit}')}
codesign --force --options runtime --entitlements Resources/VoiceFlow.entitlements --sign "${SIGN_ID:--}" "$APP"
codesign --verify --strict "$APP"
echo "Built $PWD/$APP"
