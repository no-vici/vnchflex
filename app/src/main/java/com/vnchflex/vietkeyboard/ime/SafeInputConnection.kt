package com.vnchflex.vietkeyboard.ime

import android.inputmethodservice.InputMethodService
import android.view.KeyEvent
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

/**
 * Wrapper around [InputConnection] inspired by HeliBoard's `RichInputConnection`.
 * Tracks expected cursor bounds locally across batch edits to distinguish IME-driven
 * selection updates from user/editor-driven cursor jumps.
 */
class SafeInputConnection(private val service: InputMethodService) {
    var expectedSelStart: Int = -1
        private set
    var expectedSelEnd: Int = -1
        private set

    private var batchDepth: Int = 0

    val raw: InputConnection?
        get() = service.currentInputConnection

    fun resetOnStartInput(selStart: Int, selEnd: Int) {
        expectedSelStart = selStart
        expectedSelEnd = selEnd
        batchDepth = 0
    }

    fun isExpectedSelection(newSelStart: Int, newSelEnd: Int): Boolean {
        return expectedSelStart >= 0 &&
            expectedSelStart == newSelStart &&
            expectedSelEnd == newSelEnd
    }

    fun syncSelectionFromEditor(newSelStart: Int, newSelEnd: Int) {
        expectedSelStart = newSelStart
        expectedSelEnd = newSelEnd
    }

    fun beginBatchEdit(): Boolean {
        val ic = raw ?: return false
        batchDepth++
        return ic.beginBatchEdit()
    }

    fun endBatchEdit(): Boolean {
        val ic = raw ?: return false
        if (batchDepth > 0) batchDepth--
        return ic.endBatchEdit()
    }

    fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
        val ic = raw ?: return false
        if (expectedSelStart >= 0 && newCursorPosition > 0) {
            val len = text.length
            expectedSelStart += len
            expectedSelEnd = expectedSelStart
        }
        return ic.commitText(text, newCursorPosition)
    }

    fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
        val ic = raw ?: return false
        if (expectedSelStart >= 0 && newCursorPosition > 0) {
            val len = text.length
            expectedSelStart += len
            expectedSelEnd = expectedSelStart
        }
        return ic.setComposingText(text, newCursorPosition)
    }

    fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        val ic = raw ?: return false
        if (expectedSelStart >= 0 && beforeLength > 0) {
            expectedSelStart = (expectedSelStart - beforeLength).coerceAtLeast(0)
            expectedSelEnd = expectedSelStart
        }
        return ic.deleteSurroundingText(beforeLength, afterLength)
    }

    fun setSelection(start: Int, end: Int): Boolean {
        val ic = raw ?: return false
        expectedSelStart = start
        expectedSelEnd = end
        return ic.setSelection(start, end)
    }

    fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? =
        raw?.getTextBeforeCursor(n, flags)

    fun getTextAfterCursor(n: Int, flags: Int): CharSequence? =
        raw?.getTextAfterCursor(n, flags)

    fun getSelectedText(flags: Int): CharSequence? =
        raw?.getSelectedText(flags)

    fun getExtractedText(request: ExtractedTextRequest, flags: Int): ExtractedText? =
        raw?.getExtractedText(request, flags)

    fun sendKeyEvent(event: KeyEvent): Boolean =
        raw?.sendKeyEvent(event) ?: false
}
