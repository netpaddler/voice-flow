package app.voiceflow.whisper

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.Executors

/**
 * A loaded whisper model. whisper.cpp contexts are not thread safe, so every native call
 * runs on one dedicated thread. [abort] is the only method that is safe from any thread.
 */
class WhisperContext private constructor(private var ptr: Long) {

    private val lock = Any()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "whisper-inference")
    }
    private val dispatcher = executor.asCoroutineDispatcher()

    val threadCount: Int = CpuFeatures.preferredThreadCount()

    /**
     * Transcribes 16 kHz mono float samples in [-1, 1].
     * Returns the text ("" when the chunk has no speech) or null when inference failed or was aborted.
     * [prompt] is recent transcript text that helps the model keep names and spelling consistent.
     * [fitWindow] sizes the encoder window to the audio instead of a fixed 30 s. On utterance-length
     * chunks this measured 2.5-3.5x faster with the same text; keep it on for live use.
     */
    suspend fun transcribe(samples: FloatArray, prompt: String?, fitWindow: Boolean = true): String? =
        withContext(dispatcher) {
            val p = synchronized(lock) { ptr }
            check(p != 0L) { "WhisperContext already released" }
            val promptBytes = prompt?.takeIf { it.isNotBlank() }?.toByteArray(Charsets.UTF_8)
            val bytes = WhisperNative.transcribe(p, samples, threadCount, promptBytes, fitWindow)
                ?: return@withContext null
            String(bytes, Charsets.UTF_8)
        }

    /** Makes a running [transcribe] call return null as soon as possible. */
    fun abort() {
        synchronized(lock) {
            if (ptr != 0L) WhisperNative.requestAbort(ptr)
        }
    }

    suspend fun release() {
        abort()
        withContext(dispatcher) {
            val p = synchronized(lock) { ptr.also { ptr = 0L } }
            if (p != 0L) WhisperNative.freeContext(p)
        }
        executor.shutdown()
    }

    companion object {
        /** Loads a ggml whisper model. [vadModelPath] is an optional Silero VAD model in ggml format. */
        suspend fun load(modelPath: String, vadModelPath: String?): WhisperContext =
            withContext(Dispatchers.IO) {
                WhisperNative.ensureLoaded()
                val p = WhisperNative.initContext(modelPath, vadModelPath)
                if (p == 0L) throw IOException("Could not load speech model")
                WhisperContext(p)
            }

        /** Which native build is in use, plus ggml's CPU feature report (for diagnostics). */
        fun describeRuntime(): String {
            WhisperNative.ensureLoaded()
            return "${WhisperNative.loadedLibrary} · ${WhisperNative.systemInfo()}"
        }
    }
}
