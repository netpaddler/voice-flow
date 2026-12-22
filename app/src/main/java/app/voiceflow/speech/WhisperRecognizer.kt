package app.voiceflow.speech

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Records the mic until the user taps stop, then transcribes the whole recording
 * with whisper.cpp on the phone. The user's word list goes in as Whisper's prompt,
 * which steers it toward those spellings. Call from the main thread.
 */
class WhisperRecognizer(
    private val context: Context,
    private val listener: SpeechInput.Listener,
    private val model: SpeechModel,
    private val wordList: String,
) : SpeechInput {

    private enum class State { IDLE, RECORDING, TRANSCRIBING }

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var state = State.IDLE
    private var record: AudioRecord? = null
    private var reader: Thread? = null
    @Volatile private var reading = false
    private var job: Job? = null

    // Written by the reader thread, read after it has stopped.
    private var samples = FloatArray(SAMPLE_RATE * 30)
    private var count = 0
    @Volatile private var lastSpeechAt = 0L

    private val silenceCheck = object : Runnable {
        override fun run() {
            if (state != State.RECORDING) return
            if (System.currentTimeMillis() - lastSpeechAt > MAX_SILENCE_MS || count >= MAX_SAMPLES) {
                stop() // user probably forgot to tap stop
            } else {
                main.postDelayed(this, 1_000)
            }
        }
    }

    override val isActive: Boolean get() = state != State.IDLE

    @SuppressLint("MissingPermission") // The service checks RECORD_AUDIO before starting.
    fun start() {
        if (state != State.IDLE) return
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_FLOAT,
                maxOf(minBuffer, CHUNK * 4 * 4),
            )
        } catch (e: Exception) {
            null
        }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            listener.onFailed("Couldn't open the mic. Another app may be using it.")
            return
        }
        record = rec
        count = 0
        lastSpeechAt = System.currentTimeMillis()
        state = State.RECORDING

        // Load the model while the user talks.
        scope.launch(Dispatchers.IO) { runCatching { WhisperEngine.get(context, model) } }

        rec.startRecording()
        reading = true
        reader = Thread({ readLoop(rec) }, "whisper-mic").also { it.start() }
        main.postDelayed(silenceCheck, 1_000)
    }

    override fun stop() {
        if (state != State.RECORDING) return
        state = State.TRANSCRIBING
        main.removeCallbacks(silenceCheck)
        stopRecording()
        listener.onTranscribing()

        val audio = samples.copyOf(count)
        job = scope.launch {
            val text = try {
                withContext(Dispatchers.IO) {
                    val ctx = WhisperEngine.get(context, model)
                    ctx.transcribe(audio, prompt())
                }
            } catch (e: Exception) {
                Log.w(TAG, "Whisper failed", e)
                null
            }
            if (state != State.TRANSCRIBING) return@launch // cancelled meanwhile
            state = State.IDLE
            if (text == null) listener.onFailed("Speech recognition failed. Try again.")
            else listener.onFinished(tidy(text))
        }
    }

    override fun cancel() {
        main.removeCallbacks(silenceCheck)
        val wasTranscribing = state == State.TRANSCRIBING
        state = State.IDLE
        stopRecording()
        job?.cancel()
        if (wasTranscribing) WhisperEngine.abortRunning()
        scope.cancel()
    }

    private fun stopRecording() {
        reading = false
        reader?.join(500)
        reader = null
        record?.let {
            runCatching { it.stop() }
            it.release()
        }
        record = null
    }

    private fun readLoop(rec: AudioRecord) {
        val buf = FloatArray(CHUNK)
        while (reading) {
            val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
            if (n <= 0) {
                if (n < 0) break
                continue
            }
            if (count + n > samples.size) {
                if (samples.size >= MAX_SAMPLES) continue
                samples = samples.copyOf(minOf(samples.size * 2, MAX_SAMPLES))
            }
            val take = minOf(n, samples.size - count)
            System.arraycopy(buf, 0, samples, count, take)
            count += take

            var sum = 0.0
            for (i in 0 until n) sum += buf[i] * buf[i]
            val rms = sqrt(sum / n).toFloat()
            // Speech on a phone mic is roughly 0.01 to 0.2 RMS. Map that to 0..1 for the bubble.
            val level = (rms * 8f).coerceIn(0f, 1f)
            if (level > 0.12f) lastSpeechAt = System.currentTimeMillis()
            main.post { if (state == State.RECORDING) listener.onLevel(level) }
        }
    }

    /** Whisper treats the prompt as text said just before, so a list of terms nudges its spelling. */
    private fun prompt(): String? {
        val words = wordList.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return if (words.isEmpty()) null else words.joinToString(", ", postfix = ".")
    }

    private fun tidy(text: String): String =
        text.replace(NOISE_TAGS, " ").replace(Regex("\\s+"), " ").trim()

    private companion object {
        const val TAG = "WhisperRecognizer"
        const val SAMPLE_RATE = 16_000
        const val CHUNK = 1_600 // 100 ms
        const val MAX_SAMPLES = SAMPLE_RATE * 60 * 5 // 5 minutes
        const val MAX_SILENCE_MS = 45_000L
        val NOISE_TAGS = Regex("\\[(BLANK_AUDIO|MUSIC|NOISE|SILENCE)]|\\((music|silence|inaudible|blank audio)\\)", RegexOption.IGNORE_CASE)
    }
}
