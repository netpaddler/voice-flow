package app.voiceflow.speech

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

sealed interface DownloadState {
    data object Idle : DownloadState
    data class Running(val model: SpeechModel, val bytes: Long) : DownloadState {
        val fraction: Float get() = (bytes.toFloat() / model.sizeBytes).coerceIn(0f, 1f)
    }
    data class Failed(val model: SpeechModel, val message: String) : DownloadState
}

/**
 * Downloads speech models into app storage (resumable) and provides the bundled voice
 * activity model. Downloads run in the app scope so they survive leaving the screen.
 */
class ModelManager(private val context: Context, private val scope: CoroutineScope) {

    private val dir = File(context.filesDir, "models")
    private val vadMutex = Mutex()
    private var job: Job? = null

    private val _download = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val download: StateFlow<DownloadState> = _download.asStateFlow()

    private val _installed = MutableStateFlow(scanInstalled())
    val installed: StateFlow<Set<SpeechModel>> = _installed.asStateFlow()

    fun fileFor(model: SpeechModel) = File(dir, model.fileName)

    fun isInstalled(model: SpeechModel): Boolean = fileFor(model).let { it.isFile && it.length() == model.sizeBytes }

    fun download(model: SpeechModel) {
        if (job?.isActive == true || isInstalled(model)) return
        job = scope.launch(Dispatchers.IO) {
            try {
                fetch(model)
                _installed.value = scanInstalled()
                _download.value = DownloadState.Idle
            } catch (e: kotlinx.coroutines.CancellationException) {
                _download.value = DownloadState.Idle
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Download failed", e)
                _download.value = DownloadState.Failed(model, "Download failed. Check your connection and try again.")
            }
        }
    }

    fun cancelDownload() {
        job?.cancel()
    }

    fun delete(model: SpeechModel) {
        fileFor(model).delete()
        File(dir, model.fileName + ".part").delete()
        _installed.value = scanInstalled()
    }

    /** Voice activity model shipped in the APK, copied to storage because whisper.cpp needs a file path. */
    suspend fun vadModelFile(): File? = vadMutex.withLock {
        withContext(Dispatchers.IO) {
            val target = File(dir, VAD_ASSET)
            runCatching {
                if (!target.isFile || target.length() == 0L) {
                    dir.mkdirs()
                    val tmp = File(dir, "$VAD_ASSET.tmp")
                    context.assets.open(VAD_ASSET).use { input ->
                        FileOutputStream(tmp).use { input.copyTo(it) }
                    }
                    if (!tmp.renameTo(target)) throw IOException("rename failed")
                }
                target
            }.onFailure { Log.w(TAG, "VAD model unavailable", it) }.getOrNull()
        }
    }

    private suspend fun fetch(model: SpeechModel) {
        dir.mkdirs()
        val part = File(dir, model.fileName + ".part")
        var existing = if (part.isFile) part.length() else 0L
        if (existing >= model.sizeBytes) {
            part.delete()
            existing = 0L
        }
        _download.value = DownloadState.Running(model, existing)

        val connection = (URL(model.url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 30_000
            if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
        }
        try {
            val code = connection.responseCode
            val append = when (code) {
                HttpURLConnection.HTTP_PARTIAL -> true
                HttpURLConnection.HTTP_OK -> false
                else -> throw IOException("HTTP $code")
            }
            var written = if (append) existing else 0L
            connection.inputStream.use { input ->
                FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var lastReport = 0L
                    while (true) {
                        coroutineContextEnsureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        written += n
                        if (written - lastReport >= 512 * 1024) {
                            lastReport = written
                            _download.value = DownloadState.Running(model, written)
                        }
                    }
                }
            }
            if (written != model.sizeBytes) {
                if (written > model.sizeBytes) part.delete()
                throw IOException("Incomplete download: $written of ${model.sizeBytes} bytes")
            }
            if (!part.renameTo(fileFor(model))) throw IOException("Could not save model")
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun coroutineContextEnsureActive() = kotlin.coroutines.coroutineContext.ensureActive()

    private fun scanInstalled(): Set<SpeechModel> = SpeechModel.entries.filter { isInstalled(it) }.toSet()

    companion object {
        private const val TAG = "ModelManager"
        const val VAD_ASSET = "ggml-silero-v6.2.0.bin"
    }
}
