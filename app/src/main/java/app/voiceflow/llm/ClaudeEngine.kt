package app.voiceflow.llm

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.NotFoundException
import com.anthropic.errors.OverloadedException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.MessageCreateParams
import java.time.Duration

/**
 * Claude through the official Anthropic Java SDK.
 *
 * Uses the beta Messages endpoint so that, on models that support it, a
 * classifier refusal is retried server-side on a fallback model
 * (fallbacks: "default"). If Claude still refuses, we return the raw
 * transcript, so the user never loses words.
 */
class ClaudeEngine(
    apiKey: String,
    private val model: String,
    private val systemPrompt: String,
) : CleanupEngine {

    private val hasKey = apiKey.isNotBlank()

    private val client: AnthropicClient by lazy {
        AnthropicOkHttpClient.builder()
            .apiKey(apiKey)
            .timeout(Duration.ofSeconds(20))
            .maxRetries(1)
            .build()
    }

    override fun clean(transcript: String, appPackage: String?): String {
        requireReady()
        val builder = MessageCreateParams.builder()
            .model(model)
            .maxTokens(4096L)
            .systemOfBetaTextBlockParams(
                listOf(
                    BetaTextBlockParam.builder()
                        .text(systemPrompt)
                        // Caches the instructions once they are long enough to qualify; shorter ones are sent as is.
                        .cacheControl(BetaCacheControlEphemeral.builder().build())
                        .build(),
                ),
            )
            .addUserMessage(CleanupPrompt.user(transcript, appPackage))

        if (supportsEffort(model)) {
            // Cleanup is simple work. Low effort keeps the wait short.
            builder.outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
        }
        if (supportsServerFallback(model)) {
            builder.addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
            builder.fallbacksDefault()
        }

        val response = try {
            client.beta().messages().create(builder.build())
        } catch (e: Exception) {
            throw translate(e)
        }

        if (response.stopReason().orElse(null) == BetaStopReason.REFUSAL) {
            // Declined by a safety classifier. Fall back to the words as spoken.
            return transcript
        }
        val text = response.content().mapNotNull { block -> block.text().orElse(null)?.text() }.joinToString("")
        return CleanupPrompt.tidyOutput(text)
    }

    override fun listModels(): List<String> {
        requireReady(needModel = false)
        return try {
            val ids = mutableListOf<String>()
            var page = client.models().list()
            while (true) {
                page.data().forEach { ids += it.id() }
                if (!page.hasNextPage()) break
                page = page.nextPage()
            }
            ids
        } catch (e: Exception) {
            throw translate(e)
        }
    }

    override fun warmUp() {
        if (!hasKey || model.isBlank()) return
        // Costs no tokens. Opens the TLS connection so the real call starts faster.
        runCatching { client.models().retrieve(model) }
    }

    private fun requireReady(needModel: Boolean = true) {
        if (!hasKey) throw CleanupException("Add your Claude API key in Voice Flow settings.")
        if (needModel && model.isBlank()) throw CleanupException("Pick a Claude model in Voice Flow settings.")
    }

    private fun translate(e: Exception): CleanupException = when (e) {
        is CleanupException -> e
        is UnauthorizedException -> CleanupException("Claude rejected the API key. Check it in settings.", e)
        is PermissionDeniedException -> CleanupException("This Claude key can't use that model.", e)
        is NotFoundException -> CleanupException("Claude doesn't know model \"$model\". Pick another in settings.", e)
        is RateLimitException -> CleanupException("Claude rate limit hit. Try again in a moment.", e)
        is OverloadedException -> CleanupException("Claude is overloaded right now. Try again.", e)
        is BadRequestException -> CleanupException("Claude refused the request: ${e.message}", e)
        is AnthropicServiceException -> CleanupException("Claude error ${e.statusCode()}: ${e.message}", e)
        is AnthropicIoException -> CleanupException("Couldn't reach Claude. Check your connection.", e)
        else -> CleanupException("Claude call failed: ${e.message}", e)
    }

    companion object {
        private val EFFORT_MODELS = Regex("^claude-(fable|mythos|opus|sonnet|haiku)-5|^claude-opus-4-[5-8]|^claude-sonnet-4-6")

        private val FALLBACK_MODELS = setOf(
            "claude-fable-5-2", "claude-fable-5-1", "claude-mythos-5-2", "claude-mythos-5-1",
            "claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5",
        )

        fun supportsEffort(model: String) = EFFORT_MODELS.containsMatchIn(model)

        fun supportsServerFallback(model: String) = model in FALLBACK_MODELS
    }
}
