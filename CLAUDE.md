# Voice Flow

Android dictation app (plus a Mac version in `mac/`): floating mic bubble (accessibility service), Android speech recognizer, bring-your-own-key AI cleanup, text inserted at the cursor. Kotlin, Jetpack Compose, minSdk 31.

## Build and run

- Java: use Android Studio's bundled JDK. `export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`
- Build: `./gradlew assembleDebug`
- SDK: `~/Library/Android/sdk` (adb, emulator under platform-tools/ and emulator/)
- Default test device is the `Pixel_6` emulator (API 37.1, arm64). Start it with `~/Library/Android/sdk/emulator/emulator -avd Pixel_6 -no-snapshot-save`.
- The S24 Ultra is the real target but is only plugged in sometimes. Check `adb devices` and prefer it when present.
- On the emulator, turn the bubble on without the settings UI:
  `adb shell settings put secure enabled_accessibility_services app.voiceflow/app.voiceflow.bubble.BubbleAccessibilityService`
- The emulator mic hears silence, so real dictation can't be tested there. Test cleanup with the "Try it" box in settings.
- Debug builds have a hook that sends text through the real insert path, no mic needed. Quote the whole command so adb keeps spaces:
  `adb shell "am broadcast -a app.voiceflow.DEBUG_DICTATE --es text 'hello there' --ez raw true"`
  Drop `--ez raw true` to run AI cleanup first. `--ez dump true` logs the windows and editable fields the service can see (tag `VoiceFlow`).
- Insert is modeled on Wispr Flow's Android method: write via ACTION_SET_TEXT, verify, clipboard only as fallback. Android 10+ blocks background clipboard reads, so a paste can't restore the user's clipboard.
- On the S24 (Android 17, sideloaded build) adb can't turn the service on: the phone rejects the whole list and drops other services too. Turn it on by hand in Settings > Accessibility > Installed apps.
- `isAccessibilityTool="true"` is required. Without it Gmail (and other apps that mark content sensitive) hide their windows from the service, so no field is found. Wispr Flow sets it too. Play reviews this claim.
- Whisper: whisper.cpp is a git submodule at third_party/whisper.cpp (pinned to CallScribe's version). After cloning run `git submodule update --init --depth 1`. Native code builds for arm64 only, two variants (ARMv8.0 baseline and ARMv8.2 dotprod+fp16), picked at runtime.
- Whisper test without a mic: copy a 16 kHz mono 16-bit WAV into the app's files dir with run-as, then `adb shell "am broadcast -a app.voiceflow.DEBUG_DICTATE --es whisper_wav sample.wav"`. Logs load and run times. Keep the phone screen on: a dozing S24 ran 25x slower.
- Unit tests: `./gradlew testDebugUnitTest`

## Distribution

Going to the Play Store and also sold as a paid download from Pete's own website. Keep both paths in mind: Play's accessibility-service policy and declaration, and a sideload build with its own licensing.

## Mac app (mac/)

- Menu bar app in Swift (SwiftPM, macOS 14+, Apple silicon). Build: `cd mac && ./build.sh`, which makes `mac/build/Voice Flow.app`. Needs Xcode and cmake (it finds the one in the Android SDK).
- Tests: `cd mac && swift test` (run `build.sh` once first, for the whisper.cpp libraries).
- Two speech engines, picked in settings: Whisper (whisper.cpp on the GPU) and Apple's SpeechAnalyzer (macOS 26 and later, built in). Apple's gets the audio while the user talks, so most of the text is done at release. If it fails, Whisper runs on the same audio when its model is downloaded.
- Speech check without a mic: `"build/Voice Flow.app/Contents/MacOS/VoiceFlow" --transcribe file.wav small.en` (16 kHz mono). Put `apple` in place of the model id to run Apple's engine.
- The mic stays on 0.4 s after the hotkey is released (`Dictation.tail`), since people let go while finishing the last word.
- Hotkey uses global event monitors, which need the Accessibility permission. Text goes in by pasting, then the old clipboard is put back.
- The cleanup prompt is a copy of `CleanupPrompt.kt`. Change both together.
- Release: `cd mac && ./release.sh` makes the zip in `mac/build/release/`. Tags are `mac-vX.Y.Z`. Never publish the plain `build.sh` app: its development certificate contains an email address.
- Sold from the website, not the Mac App Store: the sandbox blocks reading the focused field. A release needs a Developer ID certificate and notarization.
