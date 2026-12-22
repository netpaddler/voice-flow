package app.voiceflow.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

enum class CleanupStyle(val label: String) {
    LIGHT("Light: punctuation and filler words only"),
    STANDARD("Standard: also fix grammar and sentence structure"),
}

enum class SpeechEngine(val label: String) {
    ANDROID("Android (Google) recognizer"),
    WHISPER("Whisper, on this phone"),
}

enum class BubbleMode(val label: String) {
    WHEN_TYPING("Show when the keyboard is open"),
    ALWAYS("Always show"),
}

/** Everything the user sets in the app, kept in SharedPreferences. API keys are encrypted. */
class SettingsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("voiceflow", Context.MODE_PRIVATE)

    var provider: Provider
        get() = prefs.getString("provider", null)
            ?.let { name -> Provider.entries.firstOrNull { it.name == name } }
            ?: Provider.CLAUDE
        set(value) = prefs.edit { putString("provider", value.name) }

    fun apiKey(p: Provider): String =
        prefs.getString("key_${p.name}", null)?.let { KeyVault.decrypt(it) }.orEmpty()

    fun setApiKey(p: Provider, key: String) = prefs.edit {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) remove("key_${p.name}") else putString("key_${p.name}", KeyVault.encrypt(trimmed))
    }

    fun model(p: Provider): String =
        prefs.getString("model_${p.name}", null) ?: p.modelPresets.firstOrNull()?.id.orEmpty()

    fun setModel(p: Provider, model: String) = prefs.edit { putString("model_${p.name}", model.trim()) }

    fun baseUrl(p: Provider): String = prefs.getString("base_${p.name}", null) ?: p.defaultBaseUrl

    fun setBaseUrl(p: Provider, url: String) = prefs.edit { putString("base_${p.name}", url.trim().trimEnd('/')) }

    var cleanupEnabled: Boolean
        get() = prefs.getBoolean("cleanup_enabled", true)
        set(value) = prefs.edit { putBoolean("cleanup_enabled", value) }

    var cleanupStyle: CleanupStyle
        get() = prefs.getString("cleanup_style", null)
            ?.let { name -> CleanupStyle.entries.firstOrNull { it.name == name } }
            ?: CleanupStyle.STANDARD
        set(value) = prefs.edit { putString("cleanup_style", value.name) }

    /** Names, acronyms and jargon to spell exactly. One per line or comma separated. */
    var wordList: String
        get() = prefs.getString("word_list", "").orEmpty()
        set(value) = prefs.edit { putString("word_list", value) }

    /** Send the target app's package name so the AI can match its tone. */
    var sendAppContext: Boolean
        get() = prefs.getBoolean("send_app_context", true)
        set(value) = prefs.edit { putBoolean("send_app_context", value) }

    var speechEngine: SpeechEngine
        get() = prefs.getString("speech_engine", null)
            ?.let { name -> SpeechEngine.entries.firstOrNull { it.name == name } }
            ?: SpeechEngine.ANDROID
        set(value) = prefs.edit { putString("speech_engine", value.name) }

    var whisperModel: app.voiceflow.speech.SpeechModel
        get() = app.voiceflow.speech.SpeechModel.fromId(prefs.getString("whisper_model", null))
        set(value) = prefs.edit { putString("whisper_model", value.id) }

    var preferOnDevice: Boolean
        get() = prefs.getBoolean("prefer_on_device", true)
        set(value) = prefs.edit { putBoolean("prefer_on_device", value) }

    /** BCP 47 tag such as "en-US". Blank means the phone's language. */
    var languageTag: String
        get() = prefs.getString("language_tag", "").orEmpty()
        set(value) = prefs.edit { putString("language_tag", value.trim()) }

    var bubbleMode: BubbleMode
        get() = prefs.getString("bubble_mode", null)
            ?.let { name -> BubbleMode.entries.firstOrNull { it.name == name } }
            ?: BubbleMode.WHEN_TYPING
        set(value) = prefs.edit { putString("bubble_mode", value.name) }

    var bubbleX: Int
        get() = prefs.getInt("bubble_x", -1)
        set(value) = prefs.edit { putInt("bubble_x", value) }

    var bubbleY: Int
        get() = prefs.getInt("bubble_y", -1)
        set(value) = prefs.edit { putInt("bubble_y", value) }

    fun registerListener(l: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.registerOnSharedPreferenceChangeListener(l)

    fun unregisterListener(l: SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs.unregisterOnSharedPreferenceChangeListener(l)
}
