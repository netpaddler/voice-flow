package app.voiceflow.whisper

import android.util.Log

/** Raw JNI surface. Use [WhisperContext] instead of calling this directly. */
internal object WhisperNative {
    private const val TAG = "WhisperNative"
    private const val LIB_BASELINE = "voiceflow_whisper_v8"
    private const val LIB_FAST = "voiceflow_whisper_v82"

    @Volatile
    var loadedLibrary: String? = null
        private set

    @Synchronized
    fun ensureLoaded() {
        if (loadedLibrary != null) return
        val wantFast = CpuFeatures.supportsFastVariant()
        val name = if (wantFast) LIB_FAST else LIB_BASELINE
        loadedLibrary = try {
            System.loadLibrary(name)
            name
        } catch (e: UnsatisfiedLinkError) {
            if (!wantFast) throw e
            Log.w(TAG, "Fast variant failed to load, using baseline", e)
            System.loadLibrary(LIB_BASELINE)
            LIB_BASELINE
        }
        Log.i(TAG, "Loaded lib$loadedLibrary.so")
    }

    @JvmStatic external fun initContext(modelPath: String, vadModelPath: String?): Long
    @JvmStatic external fun freeContext(ptr: Long)
    @JvmStatic external fun requestAbort(ptr: Long)
    @JvmStatic external fun systemInfo(): String
    @JvmStatic external fun transcribe(
        ptr: Long,
        samples: FloatArray,
        nThreads: Int,
        prompt: ByteArray?,
        fitWindow: Boolean,
    ): ByteArray?
}
