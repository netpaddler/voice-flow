package app.voiceflow.llm

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/**
 * Any service that speaks the OpenAI chat-completions format:
 * OpenAI, Grok (xAI), Gemini, OpenRouter, Ollama, LM Studio and others.
 */
class OpenAiCompatEngine(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
    private val systemPrompt: String,
    private val providerLabel: String,
) : CleanupEngine {

    override fun clean(transcript: String, appPackage: String?): String {
        if (baseUrl.isBlank()) throw CleanupException("Set the server address for $providerLabel in settings.")
        if (model.isBlank()) throw CleanupException("Pick a $providerLabel model in settings.")

        val body = JSONObject()
            .put("model", model)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", systemPrompt))
                    .put(JSONObject().put("role", "user").put("content", CleanupPrompt.user(transcript, appPackage))),
            )
            .put("stream", false)

        val request = baseRequest("$baseUrl/chat/completions")
            .post(body.toString().toRequestBody(JSON))
            .build()

        val json = execute(request)
        val text = json.optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content", "")
            .orEmpty()
        return CleanupPrompt.tidyOutput(text)
    }

    override fun listModels(): List<String> {
        if (baseUrl.isBlank()) throw CleanupException("Set the server address for $providerLabel first.")
        val json = execute(baseRequest("$baseUrl/models").get().build())
        val data = json.optJSONArray("data") ?: return emptyList()
        return (0 until data.length())
            .mapNotNull { data.optJSONObject(it)?.optString("id")?.takeIf { id -> id.isNotBlank() } }
            .map { it.removePrefix("models/") }
            .sorted()
    }

    override fun warmUp() {
        if (baseUrl.isBlank()) return
        runCatching { http.newCall(baseRequest("$baseUrl/models").head().build()).execute().close() }
    }

    private fun baseRequest(url: String): Request.Builder {
        val b = Request.Builder().url(url).header("Accept", "application/json")
        if (apiKey.isNotBlank()) b.header("Authorization", "Bearer $apiKey")
        return b
    }

    private fun execute(request: Request): JSONObject {
        val response: Response = try {
            http.newCall(request).execute()
        } catch (e: IOException) {
            throw CleanupException("Couldn't reach $providerLabel at ${request.url.host}. Check the address and your connection.", e)
        }
        response.use { r ->
            val raw = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                val detail = runCatching { JSONObject(raw).optJSONObject("error")?.optString("message") }.getOrNull()
                    ?: raw.take(200)
                throw CleanupException(
                    when (r.code) {
                        401, 403 -> "$providerLabel rejected the API key. Check it in settings."
                        404 -> "$providerLabel says not found. Check the model name and server address."
                        429 -> "$providerLabel rate limit or quota hit. ${detail.orEmpty()}"
                        else -> "$providerLabel error ${r.code}: $detail"
                    }.trim(),
                )
            }
            return try {
                JSONObject(raw)
            } catch (e: Exception) {
                throw CleanupException("$providerLabel sent back something that isn't JSON.", e)
            }
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        // Shared so connections stay warm between dictations.
        private val http: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS) // local models on a laptop can be slow
            .callTimeout(75, TimeUnit.SECONDS)
            .build()
    }
}
