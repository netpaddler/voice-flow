package app.voiceflow.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Wraps Android's SpeechRecognizer for push-to-talk dictation.
 *
 * Android's recognizer stops on its own after a pause in speech. For dictation
 * we want it to keep going until the user taps stop, so each time it stops we
 * save what it heard and start it again. All calls must be on the main thread.
 */
class DictationRecognizer(
    private val context: Context,
    private val listener: Listener,
) {
    interface Listener {
        /** Mic level for the bubble animation, roughly 0..1. */
        fun onLevel(level: Float)
        fun onFinished(transcript: String)
        fun onFailed(message: String)
    }

    private enum class State { IDLE, LISTENING, STOPPING }

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var state = State.IDLE
    private val segments = mutableListOf<String>()
    private var lastPartial = ""
    private var onDevice = false
    private var preferOnDevice = true
    private var languageTag: String? = null
    private var lastSpeechAt = 0L

    private val stopTimeout = Runnable { finish() }
    private val silenceCheck = object : Runnable {
        override fun run() {
            if (state != State.LISTENING) return
            if (System.currentTimeMillis() - lastSpeechAt > MAX_SILENCE_MS) {
                stop() // user probably forgot to tap stop
            } else {
                main.postDelayed(this, 1_000)
            }
        }
    }

    val isActive: Boolean get() = state != State.IDLE

    fun start(preferOnDevice: Boolean, languageTag: String?) {
        if (state != State.IDLE) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            listener.onFailed("No speech recognizer on this phone. Install or enable Google's speech services.")
            return
        }
        this.preferOnDevice = preferOnDevice
        this.languageTag = languageTag?.takeIf { it.isNotBlank() }
        segments.clear()
        lastPartial = ""
        lastSpeechAt = System.currentTimeMillis()
        state = State.LISTENING
        createRecognizer(useOnDevice = preferOnDevice && onDeviceAvailable())
        listenAgain()
        main.postDelayed(silenceCheck, 1_000)
    }

    /** User tapped stop. Waits briefly for the last words, then finishes. */
    fun stop() {
        if (state != State.LISTENING) return
        state = State.STOPPING
        main.removeCallbacks(silenceCheck)
        recognizer?.stopListening()
        main.postDelayed(stopTimeout, STOP_GRACE_MS)
    }

    /** Throws away everything. No callback. */
    fun cancel() {
        main.removeCallbacks(stopTimeout)
        main.removeCallbacks(silenceCheck)
        state = State.IDLE
        destroyRecognizer()
    }

    private fun onDeviceAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

    private fun createRecognizer(useOnDevice: Boolean) {
        destroyRecognizer()
        onDevice = useOnDevice
        recognizer = (
            if (useOnDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else SpeechRecognizer.createSpeechRecognizer(context)
            ).also { it.setRecognitionListener(callbacks) }
    }

    private fun destroyRecognizer() {
        recognizer?.let {
            it.setRecognitionListener(null)
            it.cancel()
            it.destroy()
        }
        recognizer = null
    }

    private fun listenAgain() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, preferOnDevice)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2_500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2_000L)
            languageTag?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
        }
        recognizer?.startListening(intent)
    }

    private fun keep(text: String?) {
        val t = text?.trim().orEmpty()
        if (t.isNotEmpty()) segments += t
        lastPartial = ""
    }

    private fun finish() {
        if (state == State.IDLE) return
        main.removeCallbacks(stopTimeout)
        main.removeCallbacks(silenceCheck)
        // If the final result never came, use the last partial result rather than lose words.
        keep(lastPartial)
        state = State.IDLE
        destroyRecognizer()
        listener.onFinished(segments.joinToString(" "))
    }

    private fun fail(message: String) {
        main.removeCallbacks(stopTimeout)
        main.removeCallbacks(silenceCheck)
        state = State.IDLE
        destroyRecognizer()
        listener.onFailed(message)
    }

    private val callbacks = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {
            lastSpeechAt = System.currentTimeMillis()
        }

        override fun onRmsChanged(rmsdB: Float) {
            // Typical range is about -2 dB (quiet) to 10 dB (loud).
            val level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            if (level > 0.35f) lastSpeechAt = System.currentTimeMillis()
            listener.onLevel(level)
        }

        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let {
                    lastPartial = it
                    lastSpeechAt = System.currentTimeMillis()
                }
        }

        override fun onResults(results: Bundle?) {
            val final = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            keep(final?.takeIf { it.isNotBlank() } ?: lastPartial)
            when (state) {
                State.LISTENING -> listenAgain()
                State.STOPPING -> finish()
                State.IDLE -> Unit
            }
        }

        override fun onError(error: Int) {
            if (state == State.IDLE) return
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                SpeechRecognizer.ERROR_CLIENT,
                -> if (state == State.STOPPING) finish() else main.postDelayed({ restartIfListening() }, 50)

                SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                    if (state == State.STOPPING) finish()
                    else main.postDelayed({ if (state == State.LISTENING) { createRecognizer(onDevice); listenAgain() } }, 300)

                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                -> if (onDevice && state == State.LISTENING) {
                    // On-device model missing for this language. Use the regular recognizer instead.
                    createRecognizer(useOnDevice = false)
                    listenAgain()
                } else if (segments.isNotEmpty() || lastPartial.isNotEmpty()) {
                    finish()
                } else {
                    fail("Speech recognition doesn't support this language on your phone.")
                }

                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    fail("Voice Flow needs microphone permission. Open the app to grant it.")

                SpeechRecognizer.ERROR_AUDIO ->
                    fail("Couldn't open the mic. Another app may be using it.")

                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                SpeechRecognizer.ERROR_SERVER,
                SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
                SpeechRecognizer.ERROR_TOO_MANY_REQUESTS,
                -> if (segments.isNotEmpty() || lastPartial.isNotEmpty()) {
                    finish()
                } else {
                    fail("Speech recognition needs a connection on this phone. Check your signal.")
                }

                else -> if (segments.isNotEmpty() || lastPartial.isNotEmpty()) finish()
                else fail("Speech recognition error $error.")
            }
        }
    }

    private fun restartIfListening() {
        if (state == State.LISTENING) listenAgain()
    }

    private companion object {
        const val STOP_GRACE_MS = 2_500L
        const val MAX_SILENCE_MS = 45_000L
    }
}
