package app.voiceflow.settings

/**
 * The AI services a user can pick in Settings.
 *
 * Claude gets its own connector (the official Anthropic SDK). Everything else
 * speaks the OpenAI chat-completions format, so one connector with a base URL
 * covers OpenAI, Grok, Gemini, OpenRouter and local servers like Ollama.
 */
enum class Provider(
    val label: String,
    val defaultBaseUrl: String,
    val keyRequired: Boolean,
    val keyPageUrl: String?,
    val modelPresets: List<ModelPreset>,
    val modelHint: String,
) {
    CLAUDE(
        label = "Claude",
        defaultBaseUrl = "",
        keyRequired = true,
        keyPageUrl = "https://platform.claude.com/settings/keys",
        modelPresets = listOf(
            ModelPreset("claude-haiku-5-5", "Haiku 5.5 (fastest)"),
            ModelPreset("claude-sonnet-5-5", "Sonnet 5.5"),
            ModelPreset("claude-opus-5-5", "Opus 5.5 (smartest)"),
        ),
        modelHint = "claude-haiku-5-5",
    ),
    OPENAI(
        label = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        keyRequired = true,
        keyPageUrl = "https://platform.openai.com/api-keys",
        modelPresets = emptyList(),
        modelHint = "Tap Load models",
    ),
    GROK(
        label = "Grok (xAI)",
        defaultBaseUrl = "https://api.x.ai/v1",
        keyRequired = true,
        keyPageUrl = "https://console.x.ai/",
        modelPresets = emptyList(),
        modelHint = "Tap Load models",
    ),
    GEMINI(
        label = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        keyRequired = true,
        keyPageUrl = "https://aistudio.google.com/apikey",
        modelPresets = emptyList(),
        modelHint = "Tap Load models",
    ),
    OPENROUTER(
        label = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        keyRequired = true,
        keyPageUrl = "https://openrouter.ai/keys",
        modelPresets = emptyList(),
        modelHint = "Tap Load models",
    ),
    LOCAL(
        label = "Local or custom",
        defaultBaseUrl = "http://192.168.1.10:11434/v1",
        keyRequired = false,
        keyPageUrl = null,
        modelPresets = emptyList(),
        modelHint = "e.g. the model name in Ollama",
    );

    val usesOpenAiFormat: Boolean get() = this != CLAUDE
}

data class ModelPreset(val id: String, val label: String)
