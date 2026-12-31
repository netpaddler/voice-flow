package app.voiceflow.speech

/** One dictation from tap to transcript. [DictationRecognizer] implements it on Android's recognizer. */
interface SpeechInput {
    /** Callbacks arrive on the main thread. */
    interface Listener {
        /** Mic level for the bubble animation, roughly 0..1. */
        fun onLevel(level: Float)

        /** Recording ended and the words are being worked out. */
        fun onTranscribing() {}
        fun onFinished(transcript: String)
        fun onFailed(message: String)
    }

    val isActive: Boolean

    /** User tapped stop: finish up and deliver what was said. */
    fun stop()

    /** Throw everything away. No callback. */
    fun cancel()
}
