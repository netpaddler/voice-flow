# Voice Flow

Voice dictation for Android with a floating mic bubble. Tap the bubble in any app, talk, tap again. Your phone turns speech into text, the AI service you choose cleans it up, and Voice Flow types the result where your cursor is.

Bring your own AI: Claude, OpenAI, Grok, Gemini, OpenRouter, or a local model server (Ollama, LM Studio) on your home network.

Status: early prototype (v0.1). First target device is a Samsung Galaxy S24 Ultra.

## How it works

1. **Bubble.** An accessibility service draws the bubble over other apps and knows which text field has the cursor.
2. **Speech to text.** Android's built-in speech recognizer, on-device when the phone supports it. Audio is not sent to the AI provider.
3. **Cleanup.** The transcript goes to the provider picked in settings with instructions to fix punctuation, drop filler words, apply "scratch that" style corrections, and spell your custom words correctly. It is told never to answer or act on what you said, only to clean it.
4. **Insert.** The result is written straight into the focused field at the cursor, so your clipboard is left alone. Voice Flow checks the text landed. If a field won't take it, the text goes on the clipboard with a notice. It never types into password, PIN, card or phone fields; those dictations go to the clipboard hidden from previews.

If the AI call fails or the provider declines, Voice Flow types the raw transcript so nothing is lost.

## Build and run

Requirements: Android Studio (Apple Silicon build on an M1/M2/M3 Mac), a phone running Android 12 or newer.

1. Clone this repo and open the folder in Android Studio. Let Gradle sync.
2. On the phone: Settings > About phone > Software information, tap **Build number** seven times to unlock Developer options. Then Settings > Developer options > turn on **USB debugging**.
3. Plug the phone into the Mac, accept the prompt on the phone, pick it in Android Studio's device menu, and press **Run**.
4. In the app: allow the microphone and notifications, then tap **Turn on** next to Floating bubble and enable **Voice Flow bubble** under Installed apps.
   - If the switch is grayed out: App info > three-dot menu > **Allow restricted settings**, then try again.
5. Pick an AI service, paste an API key, and use **Try it** to check the cleanup before dictating for real.

## API keys

Chat subscriptions (ChatGPT Plus, Claude Pro or Max, SuperGrok, Gemini paid plans) do not include API access. Each provider issues API keys separately and bills per use:

| Provider | Where to get a key |
|---|---|
| Claude | Claude Console, platform.claude.com |
| OpenAI | platform.openai.com/api-keys |
| Grok | console.x.ai |
| Gemini | aistudio.google.com/apikey |
| OpenRouter | openrouter.ai/keys |
| Local | No key. Run Ollama or LM Studio on a computer on the same Wi-Fi and enter its address. |

Keys are encrypted on the phone with a key held in the Android Keystore and are sent only to the provider they belong to.

Cleanup requests are small. With Claude Haiku 5.5 a typical dictation costs about one hundredth of a cent.

## Project layout

```
app/src/main/java/app/voiceflow/
  bubble/    floating bubble, accessibility service, mic foreground service, text insertion
  speech/    continuous dictation on top of Android's SpeechRecognizer
  llm/       cleanup prompt, Claude connector (Anthropic Java SDK), OpenAI-format connector
  settings/  provider list, settings storage, encrypted key storage
  ui/        settings screen (Jetpack Compose)
```

## Known limits and next steps

- Android's recognizer pauses between phrases. Voice Flow restarts it automatically, but a word can drop at a restart. A Whisper-based recognizer is a likely upgrade.
- Release builds have minification off until keep rules for the Anthropic SDK are written, so the APK is large.
- `applicationId` is a working value. Choose the final one before the first Play Store upload; it cannot change afterward.
- Play Store review is strict about apps that use accessibility services. Plan the declaration form and in-app disclosure before submitting.
- The name "Voice Flow" is a placeholder. Check trademarks before selling under it.
