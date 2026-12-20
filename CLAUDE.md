# Voice Flow

Android dictation app: floating mic bubble (accessibility service), Android speech recognizer, bring-your-own-key AI cleanup, text inserted at the cursor. Kotlin, Jetpack Compose, minSdk 31.

## Build and run

- Java: use Android Studio's bundled JDK. `export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`
- Build: `./gradlew assembleDebug`
- SDK: `~/Library/Android/sdk` (adb, emulator under platform-tools/ and emulator/)
- Default test device is the `Pixel_6` emulator (API 37.1, arm64). Start it with `~/Library/Android/sdk/emulator/emulator -avd Pixel_6 -no-snapshot-save`.
- The S24 Ultra is the real target but is only plugged in sometimes. Check `adb devices` and prefer it when present.
- On the emulator, turn the bubble on without the settings UI:
  `adb shell settings put secure enabled_accessibility_services app.voiceflow/app.voiceflow.bubble.BubbleAccessibilityService`
- The emulator mic hears silence, so real dictation can't be tested there. Test cleanup with the "Try it" box in settings.

## Distribution

Going to the Play Store and also sold as a paid download from Pete's own website. Keep both paths in mind: Play's accessibility-service policy and declaration, and a sideload build with its own licensing.
