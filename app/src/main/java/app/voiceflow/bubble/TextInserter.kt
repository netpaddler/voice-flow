package app.voiceflow.bubble

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo

/** Puts text into the field that has the cursor, in whatever app is in front. */
object TextInserter {

    enum class Result { INSERTED, COPIED }

    fun insert(service: AccessibilityService, captured: AccessibilityNodeInfo?, text: String): Result {
        val node = service.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: captured?.takeIf { it.refresh() && it.isEditable }

        if (node == null) {
            copy(service, text)
            return Result.COPIED
        }

        val existing = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
        val selStart = node.textSelectionStart
        val selEnd = node.textSelectionEnd
        val (start, end) =
            if (selStart in 0..existing.length && selEnd in selStart..existing.length) selStart to selEnd
            else existing.length to existing.length

        val toInsert = withSpacing(existing, start, end, text)

        // 1. Paste. Behaves like the user pasting, so apps handle it normally (undo, formatting).
        copy(service, toInsert)
        if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return Result.INSERTED

        // 2. Replace the field's text with the new text spliced in at the cursor.
        val spliced = existing.substring(0, start) + toInsert + existing.substring(end)
        val setArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, spliced)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)) {
            val cursor = start + toInsert.length
            val selArgs = Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, cursor)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, cursor)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
            return Result.INSERTED
        }

        // 3. The field won't take text from us. It's on the clipboard for a manual paste.
        return Result.COPIED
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

    private fun copy(service: AccessibilityService, text: String) {
        val clipboard = service.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Voice Flow", text))
    }
}
