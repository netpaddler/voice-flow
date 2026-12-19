package app.voiceflow.llm

import app.voiceflow.settings.Provider
import app.voiceflow.settings.SettingsStore

/** One AI connector. Implementations run blocking network calls; call them off the main thread. */
interface CleanupEngine {
    /** Returns the cleaned text. Throws [CleanupException] with a message fit to show the user. */
    fun clean(transcript: String, appPackage: String?): String

    /** Model IDs the provider offers, for the settings picker. */
    fun listModels(): List<String>

    /** Opens the network connection early (while the user is still talking) to cut wait time. */
    fun warmUp()
}

class CleanupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Holds the current connector and rebuilds it when the user changes provider, key, model or URL. */
object Engines {
    private data class Config(
        val provider: Provider,
        val key: String,
        val model: String,
        val baseUrl: String,
        val systemPrompt: String,
    )

    private var config: Config? = null
    private var engine: CleanupEngine? = null

    @Synchronized
    fun current(settings: SettingsStore): CleanupEngine {
        val p = settings.provider
        val cfg = Config(
            provider = p,
            key = settings.apiKey(p),
            model = settings.model(p),
            baseUrl = settings.baseUrl(p),
            systemPrompt = CleanupPrompt.system(settings.cleanupStyle, settings.wordList),
        )
        engine?.let { if (cfg == config) return it }
        val built = if (p == Provider.CLAUDE) {
            ClaudeEngine(apiKey = cfg.key, model = cfg.model, systemPrompt = cfg.systemPrompt)
        } else {
            OpenAiCompatEngine(
                baseUrl = cfg.baseUrl,
                apiKey = cfg.key,
                model = cfg.model,
                systemPrompt = cfg.systemPrompt,
                providerLabel = p.label,
            )
        }
        config = cfg
        engine = built
        return built
    }
}
