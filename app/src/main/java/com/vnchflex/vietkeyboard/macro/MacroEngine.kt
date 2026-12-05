package com.vnchflex.vietkeyboard.macro

import android.view.inputmethod.InputConnection

/**
 * Macro replacement engine with vnchKey smart case adaptation
 * (e.g. "hn" -> "Hà Nội", "HN" -> "HÀ NỘI", "dc" -> "được", "Dc" -> "Được", "DC" -> "ĐƯỢC")
 * and technical delimiter suppression (e.g. `.vn`, `user@hn`, `file_dc.txt`).
 */
class MacroEngine(initialMacros: List<Macro> = emptyList()) {
    enum class UndoState {
        NONE,
        EXPANDED,
        TRIGGER_DELETED
    }

    @Volatile
    private var macros: List<Macro> = initialMacros

    /** Stores (originalTokenWithTrigger, expandedTextWithTrigger) for 2-step backspace undo */
    var lastExpansion: Pair<String, String>? = null
        private set

    var undoState: UndoState = UndoState.NONE
        private set

    private var suppressedToken: String? = null

    fun markTriggerDeleted() {
        if (undoState == UndoState.EXPANDED) {
            undoState = UndoState.TRIGGER_DELETED
        }
    }

    fun markSuppressed(token: String) {
        suppressedToken = token
        clearLastExpansion()
    }

    fun clearLastExpansion() {
        lastExpansion = null
        undoState = UndoState.NONE
    }

    fun update(newMacros: List<Macro>) {
        macros = newMacros
    }

    fun tryExpand(
        ic: InputConnection,
        trigger: Char,
        beforeCursor: String? = null,
        composingLength: Int = 0,
        displayToken: String? = null,
        useKeyEventDelete: Boolean = false
    ): Boolean {
        if (isTechnicalDelimiter(trigger) || trigger in "([{<") return false

        val before = beforeCursor ?: ic.getTextBeforeCursor(MAX_LOOKBACK, 0)?.toString() ?: return false
        val rawToken = before.takeLastWhile { !it.isWhitespace() && !isTechnicalDelimiter(it) }
        val cleanDisplay = displayToken?.takeLastWhile { !it.isWhitespace() && !isTechnicalDelimiter(it) }.orEmpty()
        if (rawToken.isEmpty() && cleanDisplay.isEmpty()) return false

        val charBeforeTokenIdx = before.length - rawToken.length - 1
        if (charBeforeTokenIdx >= 0 && isTechnicalDelimiter(before[charBeforeTokenIdx])) {
            return false
        }

        val matchedToken = when {
            cleanDisplay.isNotEmpty() && findMacro(cleanDisplay) != null -> cleanDisplay
            rawToken.isNotEmpty() && findMacro(rawToken) != null -> rawToken
            else -> return false
        }

        if (suppressedToken != null &&
            (suppressedToken.equals(matchedToken, ignoreCase = true) ||
                suppressedToken.equals(rawToken, ignoreCase = true))
        ) {
            suppressedToken = null
            return false
        }
        suppressedToken = null

        val macro = findMacro(matchedToken) ?: return false
        val expanded = adaptCase(matchedToken, resolveVariables(macro.expansion))
        val expandedWithTrigger = expanded + trigger
        val actualDeleteLen = if (cleanDisplay.isNotEmpty()) cleanDisplay.length else rawToken.length

        ic.beginBatchEdit()
        try {
            if (composingLength > 0) {
                ic.finishComposingText()
            }
            if (useKeyEventDelete) {
                val now = android.os.SystemClock.uptimeMillis()
                repeat(actualDeleteLen) {
                    ic.sendKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL, 0))
                    ic.sendKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_DEL, 0))
                }
            } else {
                val deleted = ic.deleteSurroundingText(actualDeleteLen, 0)
                if (!deleted) return false
            }
            ic.commitText(expandedWithTrigger, 1)
            lastExpansion = (matchedToken + trigger) to expandedWithTrigger
            undoState = UndoState.EXPANDED
        } finally {
            ic.endBatchEdit()
        }
        return true
    }

    fun findMacro(token: String): Macro? = macros.firstOrNull { m ->
        m.enabled && (if (m.caseSensitive) m.shortcut == token else m.shortcut.equals(token, ignoreCase = true))
    }

    fun lookupPreview(token: String): String? {
        if (token.isEmpty()) return null
        val macro = findMacro(token) ?: return null
        return adaptCase(token, resolveVariables(macro.expansion))
    }

    private fun adaptCase(inputToken: String, expansion: String): String {
        if (expansion.isEmpty()) return expansion
        if (inputToken.length >= 2 && inputToken == inputToken.uppercase() && inputToken != inputToken.lowercase()) {
            return expansion.uppercase()
        }
        if (inputToken.first().isUpperCase()) {
            return expansion.replaceFirstChar { it.uppercaseChar() }
        }
        return expansion
    }

    private fun resolveVariables(text: String): String {
        val now = java.time.ZonedDateTime.now()
        return text
            .replace("{date}", now.toLocalDate().toString())
            .replace("{time}", now.toLocalTime().withNano(0).toString())
    }

    private fun isTechnicalDelimiter(c: Char): Boolean = c in "/@_-#\\=$~`"

    companion object {
        private const val MAX_LOOKBACK = 64
    }
}
