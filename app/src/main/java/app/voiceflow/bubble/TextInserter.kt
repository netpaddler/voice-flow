package app.voiceflow.bubble

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Bundle
import android.os.PersistableBundle
import android.text.InputType
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import app.voiceflow.BuildConfig
import kotlinx.coroutines.delay

/**
 * Puts text into the field that has the cursor, in whatever app is in front.
 *
 * Writes straight into the field through the accessibility service, so the
 * user's clipboard is left alone. The clipboard is only the fallback when a
 * field won't take the text. Rules:
 * - Never replace what's already in the field. Splice at the cursor, or add at the end.
 * - Check the text actually landed. If we can't tell, put it on the clipboard
 *   rather than try again and risk typing it twice.
 * - Never type into password, PIN, card or phone fields. Those go to the
 *   clipboard, hidden from previews and keyboard suggestions.
 */
object TextInserter {

    enum class Result {
        /** The text is in the field. */
        INSERTED,
        /** No usable field, or it wouldn't take the text. It's on the clipboard. */
        COPIED,
        /** Sensitive field. Not typed; on the clipboard, hidden. */
        BLOCKED,
    }

    private const val TAG = "VoiceFlow"
    private const val LABEL = "Voice Flow"

    /** Apps can update a field a beat after accepting text (Chrome takes about 300 ms). */
    private const val VERIFY_STEP_MS = 150L
    private const val VERIFY_MAX_MS = 1_200L

    /** Web pages build their accessibility tree on demand, so the field can be missing on the first look. */
    private const val FIND_RETRY_MS = 250L
    private const val FIND_TRIES = 3

    /** Field contents are private: log them in debug builds only. */
    private inline fun debug(message: () -> String) {
        if (BuildConfig.DEBUG) Log.d(TAG, message())
    }

    /** Call on the main thread. */
    suspend fun insert(service: AccessibilityService, captured: AccessibilityNodeInfo?, text: String): Result {
        var node = findField(service, captured)
        var tries = 0
        while (node == null && tries < FIND_TRIES) {
            delay(FIND_RETRY_MS)
            node = findField(service, captured)
            tries++
        }

        if (node == null) {
            debug { "No editable focused field" }
            copy(service, text, hidden = false)
            return Result.COPIED
        }
        if (isSensitive(node)) {
            copy(service, text, hidden = true)
            return Result.BLOCKED
        }

        val existing = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
        val (start, end) =
            if (selStart in 0..existing.length && selEnd in selStart..existing.length) selStart to selEnd
            else existing.length to existing.length // cursor unknown: add at the end

        val toInsert = withSpacing(existing, start, end, text)
        val spliced = existing.substring(0, start) + toInsert + existing.substring(end)
        val cursor = start + toInsert.length

        // 1. Write straight into the field.
        val setArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, spliced)
        }
        val setOk = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)
        debug { "${node.packageName}/${node.className}: existing=\"$existing\" sel=$selStart..$selEnd setText=$setOk" }
        if (setOk) {
            if (landed(node, spliced)) {
                placeCursor(node, cursor)
                return Result.INSERTED
            }
            // The app said yes but the field doesn't show it. Don't try again; a
            // late update would type it twice. Hand it over on the clipboard.
            Log.w(TAG, "Set text accepted by ${node.packageName} but not confirmed")
            copy(service, text, hidden = false)
            return Result.COPIED
        }

        // 2. The field refused a direct write, so nothing went in. Paste is safe to try.
        //    This uses the clipboard, which Android won't let us restore afterward.
        copy(service, toInsert, hidden = false)
        val pasteOk = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        debug { "paste=$pasteOk" }
        if (pasteOk) return Result.INSERTED

        // 3. Leave it on the clipboard for a manual paste.
        copy(service, text, hidden = false)
        return Result.COPIED
    }

    private fun findField(service: AccessibilityService, captured: AccessibilityNodeInfo?): AccessibilityNodeInfo? =
        service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: captured?.takeIf { it.refresh() && it.isEditable }
            ?: searchFocusedField(service.rootInActiveWindow)

    /**
     * Walks the front window for the focused editable field. Needed for web pages,
     * where the quick focus lookup can miss until the page's tree is built, and
     * walking the tree is what gets it built.
     */
    internal fun searchFocusedField(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        root ?: return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val n = queue.removeFirst()
            visited++
            if (n.isFocused && n.isEditable) return n
            for (i in 0 until n.childCount) n.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    private const val MAX_NODES = 3_000

    private suspend fun landed(node: AccessibilityNodeInfo, expected: String): Boolean {
        var waited = 0L
        while (true) {
            if (matches(node, expected)) return true
            if (waited >= VERIFY_MAX_MS) return false
            delay(VERIFY_STEP_MS)
            waited += VERIFY_STEP_MS
        }
    }

    private fun matches(node: AccessibilityNodeInfo, expected: String): Boolean {
        if (!node.refresh()) return false
        val now = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        debug { "verify: field=\"$now\" expected=\"$expected\"" }
        // Some apps trim or reformat whitespace; compare without it.
        return now == expected || now.filterNot { it.isWhitespace() } == expected.filterNot { it.isWhitespace() }
    }

    private fun placeCursor(node: AccessibilityNodeInfo, cursor: Int) {
        val selArgs = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
    }

    /** Password, PIN, card and phone fields. */
    internal fun isSensitive(node: AccessibilityNodeInfo): Boolean =
        node.isPassword || isSensitiveInputType(node.inputType)

    internal fun isSensitiveInputType(inputType: Int): Boolean {
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE -> true
            InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            else -> false
        }
    }

    /** Adds a space before or after so dictated text doesn't run into the existing words. */
    internal fun withSpacing(existing: String, start: Int, end: Int, text: String): String {
        var out = text
        val before = existing.getOrNull(start - 1)
        val after = existing.getOrNull(end)
        if (before != null && !before.isWhitespace() && out.firstOrNull()?.let { it in NO_SPACE_BEFORE } != true) {
            out = " $out"
        }
        if (after != null && !after.isWhitespace() && after !in NO_SPACE_BEFORE && out.lastOrNull()?.isWhitespace() != true) {
            out = "$out "
        }
        return out
    }

    private val NO_SPACE_BEFORE = setOf('.', ',', '!', '?', ';', ':', ')', ']', '}', '\'', '"')

    /** [hidden] keeps it out of Android's "copied" preview and keyboard paste suggestions. */
    private fun copy(service: AccessibilityService, text: String, hidden: Boolean) {
        val clipboard = service.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(LABEL, text)
        if (hidden) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        clipboard.setPrimaryClip(clip)
    }
}
