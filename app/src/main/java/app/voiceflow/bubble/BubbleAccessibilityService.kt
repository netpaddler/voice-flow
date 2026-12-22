package app.voiceflow.bubble

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import app.voiceflow.BuildConfig
import app.voiceflow.llm.CleanupException
import app.voiceflow.llm.Engines
import app.voiceflow.settings.BubbleMode
import app.voiceflow.settings.SettingsStore
import app.voiceflow.settings.SpeechEngine
import app.voiceflow.speech.DictationRecognizer
import app.voiceflow.speech.DownloadState
import app.voiceflow.speech.SpeechInput
import app.voiceflow.speech.WhisperEngine
import app.voiceflow.speech.WhisperRecognizer
import app.voiceflow.VoiceFlowApp
import app.voiceflow.ui.MainActivity
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The heart of the app. Draws the floating bubble over other apps, runs
 * dictation when it's tapped, sends the transcript for cleanup, and types the
 * result into whatever text field has the cursor.
 *
 * Tap: start, tap again: stop. Long-press while listening: cancel.
 * Long-press while idle: open settings. Drag: move it; it snaps to the edge.
 */
class BubbleAccessibilityService : AccessibilityService(), SpeechInput.Listener {

    private lateinit var settings: SettingsStore
    private lateinit var wm: WindowManager
    private var bubble: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null

    private var phase = BubbleView.Phase.IDLE
    private var recognizer: SpeechInput? = null
    private var targetNode: AccessibilityNodeInfo? = null
    private var targetPackage: String? = null

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "bubble_mode") updateVisibility()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        settings = SettingsStore(this)
        wm = getSystemService(WindowManager::class.java)
        addBubble()
        settings.registerListener(prefListener)
        updateVisibility()
        if (BuildConfig.DEBUG) registerDebugHook()
    }

    // Debug builds only: lets adb push text through the real insert path, since an
    // emulator mic can't dictate. Runs cleanup too unless --ez raw true.
    //   adb shell am broadcast -a app.voiceflow.DEBUG_DICTATE --es text "hello there"
    private var debugReceiver: BroadcastReceiver? = null

    private fun registerDebugHook() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                intent.getStringExtra("whisper_wav")?.let { path ->
                    // Transcribes a 16 kHz mono 16-bit WAV with the chosen Whisper model and logs the timing.
                    scope.launch(Dispatchers.IO) {
                        runCatching {
                            val bytes = java.io.File(filesDir, path).readBytes()
                            val pcm = java.nio.ByteBuffer.wrap(bytes, 44, bytes.size - 44).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val audio = FloatArray(pcm.remaining()) { pcm.get(it) / 32768f }
                            val t0 = SystemClock.elapsedRealtime()
                            val ctx = WhisperEngine.get(this@BubbleAccessibilityService, settings.whisperModel)
                            val t1 = SystemClock.elapsedRealtime()
                            val text = ctx.transcribe(audio, intent.getStringExtra("prompt"))
                            val t2 = SystemClock.elapsedRealtime()
                            android.util.Log.d("VoiceFlow", "whisper ${settings.whisperModel.id} audio=${audio.size / 16}ms load=${t1 - t0}ms run=${t2 - t1}ms threads=${ctx.threadCount} text=$text")
                        }.onFailure { android.util.Log.w("VoiceFlow", "whisper test failed", it) }
                    }
                    return
                }
                if (intent.getBooleanExtra("dump", false)) {
                    windows.forEach { w ->
                        android.util.Log.d("VoiceFlow", "window type=${w.type} focused=${w.isFocused} active=${w.isActive} pkg=${w.root?.packageName}")
                    }
                    fun walk(n: AccessibilityNodeInfo?, depth: Int) {
                        if (n == null || depth > 40) return
                        if (n.isEditable || n.isFocused || n.className?.contains("Edit") == true) {
                            android.util.Log.d("VoiceFlow", "  ".repeat(depth.coerceAtMost(8)) + "${n.className} editable=${n.isEditable} focused=${n.isFocused} text=${n.text}")
                        }
                        for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
                    }
                    walk(rootInActiveWindow, 0)
                    android.util.Log.d("VoiceFlow", "findFocus(INPUT)=${findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.className}")
                    return
                }
                val text = intent.getStringExtra("text").orEmpty()
                if (text.isBlank() || phase != BubbleView.Phase.IDLE) return
                targetNode = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
                targetPackage = targetNode?.packageName?.toString()
                if (intent.getBooleanExtra("raw", false)) deliver(text) else onFinished(text)
            }
        }
        registerReceiver(receiver, IntentFilter(DEBUG_DICTATE), Context.RECEIVER_EXPORTED)
        debugReceiver = receiver
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Text events are requested only so Chrome and other web views expose their
        // fields to us. They don't change whether the keyboard is up, so skip them.
        when (event?.eventType) {
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> return
        }
        updateVisibility()
    }

    override fun onInterrupt() {
        cancelDictation()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        snapToEdge() // keep the bubble on screen after rotation
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    // region Bubble window

    private fun addBubble() {
        val view = BubbleView(this)
        val size = view.sizePx
        val screen = wm.currentWindowMetrics.bounds
        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = settings.bubbleX.takeIf { it >= 0 } ?: (screen.width() - size)
            y = settings.bubbleY.takeIf { it >= 0 } ?: (screen.height() / 3)
        }
        view.setOnTouchListener(TouchHandler())
        wm.addView(view, lp)
        bubble = view
        params = lp
    }

    private fun snapToEdge() {
        val view = bubble ?: return
        val lp = params ?: return
        val screen = wm.currentWindowMetrics.bounds
        val size = view.sizePx
        lp.x = if (lp.x + size / 2 < screen.width() / 2) 0 else screen.width() - size
        lp.y = lp.y.coerceIn(0, (screen.height() - size).coerceAtLeast(0))
        runCatching { wm.updateViewLayout(view, lp) }
        settings.bubbleX = lp.x
        settings.bubbleY = lp.y
    }

    private fun updateVisibility() {
        val view = bubble ?: return
        val show = phase != BubbleView.Phase.IDLE ||
            settings.bubbleMode == BubbleMode.ALWAYS ||
            keyboardShowing()
        view.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun keyboardShowing(): Boolean = runCatching {
        windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    }.getOrDefault(false)

    private inner class TouchHandler : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var dragging = false
        private var longPressed = false
        private val slop = ViewConfiguration.get(this@BubbleAccessibilityService).scaledTouchSlop
        private val longPress = Runnable {
            longPressed = true
            onBubbleLongPress()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val lp = params ?: return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    longPressed = false
                    main.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && hypot(dx, dy) > slop) {
                        dragging = true
                        main.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    if (dragging) snapToEdge() else if (!longPressed) onBubbleTap()
                    v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(longPress)
                    if (dragging) snapToEdge()
                    dragging = false
                }
            }
            return true
        }
    }

    // endregion

    // region Dictation flow

    private fun onBubbleTap() {
        when (phase) {
            BubbleView.Phase.IDLE -> startDictation()
            BubbleView.Phase.LISTENING -> recognizer?.stop()
            BubbleView.Phase.WORKING -> toast("Still working on the last one.")
        }
    }

    private fun onBubbleLongPress() {
        if (phase == BubbleView.Phase.LISTENING) {
            cancelDictation()
            toast("Cancelled.")
        } else {
            openApp()
        }
    }

    private fun startDictation() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("Open Voice Flow and allow the microphone.")
            openApp()
            return
        }
        // The search also wakes web pages (Chrome) so their fields are ready by the time we insert.
        targetNode = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: TextInserter.searchFocusedField(rootInActiveWindow)
        targetPackage = targetNode?.packageName?.toString() ?: rootInActiveWindow?.packageName?.toString()
        setPhase(BubbleView.Phase.LISTENING)

        // Open the connection to the AI while the user is still talking.
        if (settings.cleanupEnabled) {
            scope.launch(Dispatchers.IO) { runCatching { Engines.current(settings).warmUp() } }
        }

        var begun = false
        val begin = {
            if (!begun && phase == BubbleView.Phase.LISTENING) {
                begun = true
                recognizer = createRecognizer()
            }
        }
        // Start listening once the mic service is up, or after 1.5 s regardless.
        MicForegroundService.start(this) { main.post { begin() } }
        main.postDelayed({ begin() }, 1_500)
    }

    /** Whisper when it's chosen and its model is downloaded, otherwise Android's recognizer. */
    private fun createRecognizer(): SpeechInput {
        if (settings.speechEngine == SpeechEngine.WHISPER) {
            val model = settings.whisperModel
            val models = (application as VoiceFlowApp).models
            val ready = models.isInstalled(model)
            if (ready && WhisperEngine.isSupported()) {
                return WhisperRecognizer(this, this, model, settings.wordList).also { it.start() }
            }
            if (ready) {
                toast("Whisper doesn't run on this phone. Using Android's recognizer.")
            } else {
                val running = models.download.value as? DownloadState.Running
                if (running == null) models.download(model)
                val mb = model.sizeBytes / 1_000_000
                val pct = running?.takeIf { it.model == model }?.let { " (${it.bytes * 100 / model.sizeBytes}%)" } ?: ""
                toast("Downloading the Whisper ${model.label} model, $mb MB$pct. Using Android's recognizer until it's done.")
            }
        }
        return DictationRecognizer(this, this).also { it.start(settings.preferOnDevice, settings.languageTag) }
    }

    override fun onTranscribing() {
        setPhase(BubbleView.Phase.WORKING)
    }

    private fun cancelDictation() {
        recognizer?.cancel()
        recognizer = null
        MicForegroundService.stop(this)
        targetNode = null
        setPhase(BubbleView.Phase.IDLE)
    }

    override fun onLevel(level: Float) {
        bubble?.setLevel(level)
    }

    override fun onFinished(transcript: String) {
        recognizer = null
        MicForegroundService.stop(this)
        if (transcript.isBlank()) {
            setPhase(BubbleView.Phase.IDLE)
            toast("Didn't catch anything.")
            return
        }
        if (!settings.cleanupEnabled) {
            deliver(transcript)
            return
        }
        setPhase(BubbleView.Phase.WORKING)
        val appPackage = if (settings.sendAppContext) targetPackage else null
        scope.launch {
            val cleaned = try {
                withContext(Dispatchers.IO) { Engines.current(settings).clean(transcript, appPackage) }
            } catch (e: CleanupException) {
                toast("${e.message} Typed it as spoken.")
                transcript
            } catch (e: Exception) {
                toast("Cleanup failed. Typed it as spoken.")
                transcript
            }
            if (cleaned.isBlank()) {
                setPhase(BubbleView.Phase.IDLE)
                toast("Nothing to type.")
            } else {
                deliver(cleaned)
            }
        }
    }

    override fun onFailed(message: String) {
        recognizer = null
        MicForegroundService.stop(this)
        targetNode = null
        setPhase(BubbleView.Phase.IDLE)
        toast(message)
    }

    private fun deliver(text: String) {
        val captured = targetNode
        targetNode = null
        setPhase(BubbleView.Phase.WORKING) // inserting and checking can take a moment
        scope.launch {
            val result = TextInserter.insert(this@BubbleAccessibilityService, captured, text)
            setPhase(BubbleView.Phase.IDLE)
            when (result) {
                TextInserter.Result.INSERTED -> Unit
                TextInserter.Result.COPIED ->
                    toast("Couldn't type into this field. It's copied: long-press and paste.")
                TextInserter.Result.BLOCKED ->
                    toast("Voice Flow doesn't type into password, PIN, card or phone fields. It's copied.")
            }
        }
    }

    // endregion

    private fun setPhase(p: BubbleView.Phase) {
        phase = p
        bubble?.phase = p
        updateVisibility()
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun teardown() {
        recognizer?.cancel()
        recognizer = null
        MicForegroundService.stop(this)
        CoroutineScope(Dispatchers.IO).launch { WhisperEngine.release() }
        bubble?.let { runCatching { wm.removeView(it) } }
        bubble = null
        if (::settings.isInitialized) settings.unregisterListener(prefListener)
        debugReceiver?.let { runCatching { unregisterReceiver(it) } }
        debugReceiver = null
        scope.cancel()
    }

    private companion object {
        const val DEBUG_DICTATE = "app.voiceflow.DEBUG_DICTATE"
    }
}
