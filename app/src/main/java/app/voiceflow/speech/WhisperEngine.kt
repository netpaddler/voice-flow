package app.voiceflow.speech

import android.content.Context
import app.voiceflow.VoiceFlowApp
import app.voiceflow.whisper.WhisperContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Keeps one Whisper model loaded between dictations. Loading takes about a second,
 * so it starts while the user is still talking and stays in memory afterward.
 */
object WhisperEngine {
    private val mutex = Mutex()
    @Volatile private var loaded: WhisperContext? = null
    private var loadedFile: File? = null

    suspend fun get(context: Context, model: SpeechModel): WhisperContext = mutex.withLock {
        val models = (context.applicationContext as VoiceFlowApp).models
        val file = models.fileFor(model)
        loaded?.let { if (loadedFile == file) return@withLock it }
        loaded?.release()
        loaded = null
        val ctx = WhisperContext.load(file.absolutePath, models.vadModelFile()?.absolutePath)
        loaded = ctx
        loadedFile = file
        ctx
    }

    /** Stops a transcription in progress. Safe from any thread. */
    fun abortRunning() {
        loaded?.abort()
    }

    suspend fun release() = mutex.withLock {
        loaded?.release()
        loaded = null
        loadedFile = null
    }

    /** True when the Whisper library runs on this phone (64-bit ARM only). */
    fun isSupported(): Boolean = runCatching { WhisperContext.describeRuntime() }.isSuccess
}
