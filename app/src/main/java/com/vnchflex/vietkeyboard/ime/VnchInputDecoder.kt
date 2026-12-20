package com.vnchflex.vietkeyboard.ime

import android.view.KeyEvent
import android.view.inputmethod.InputConnection
import com.vnchflex.vietkeyboard.macro.MacroEngine
import com.vnchflex.vietkeyboard.engine.VietnameseEngine
import com.vnchflex.vietkeyboard.settings.KeyboardPreferences
import com.vnchflex.vietkeyboard.suggestion.SuggestionEngine

/**
 * Default [InputDecoder] implementation that coordinates [VietnameseEngine],
 * [MacroEngine], [SuggestionEngine], spatial auto-correction, and raw/English typing.
 */
class VnchInputDecoder(
    private val vnEngine: VietnameseEngine,
    private val macroEngine: MacroEngine,
    private val suggestionEngine: SuggestionEngine,
    private val prefs: KeyboardPreferences,
    private val host: Host
) : InputDecoder {

    interface Host {
        fun activeIc(): InputConnection?
        fun markOwnIcEdit()

        fun isLettersMode(): Boolean
        fun isVietnameseMode(): Boolean
        fun isForceRawAsciiForField(): Boolean
        fun isEditingClipboardItem(): Boolean

        fun isEmojiSearchActive(): Boolean
        fun appendEmojiSearchText(text: String)
        fun backspaceEmojiSearchText()
        fun confirmEmojiSearch()

        fun dismissAltPopupIfShowing()
        fun isShiftActive(): Boolean
        fun consumeShiftIfShifted()

        fun isSpacePressed(): Boolean
        fun setSpacePressed(pressed: Boolean)
        fun isSpaceCommittedByRollover(): Boolean
        fun setSpaceCommittedByRollover(committed: Boolean)

        fun isBackspaceRepeating(): Boolean
        fun getLastGlideCommittedLength(): Int
        fun clearLastGlideCommittedLength()

        fun getEnComposing(): StringBuilder
        fun getCurrentTokenBuffer(): StringBuilder
        fun getTouchNeighbors(): MutableList<Char?>
        fun getPrevCommittedWord1(): String
        fun getPrevCommittedWord2(): String
        fun recordCommittedWord(word: String, forceImmediate: Boolean = false)

        fun isMacroTrigger(c: Char): Boolean
        fun tryExpandMacroOnTrigger(c: Char): Boolean

        fun trackCommittedChar(c: Char?)
        fun getLastCommittedChar(): Char?
        fun getPrevCommittedChar(): Char?

        fun updateAutoCapitalization(beforeText: String? = null)
        fun updateSuggestions(word: String)
        fun scheduleSuggestionsUpdate(word: String)
        fun updateSelectionToolbarState(selected: Boolean)
        fun syncContextFromEditor()
        fun deleteBeforeCursorSmart(ic: InputConnection, count: Int)
    }

    var justExpandedMacroWithSpace: Boolean = false
    var justInsertedAutoSpaceAfterPunct: Boolean = false
    var lastAutoCorrection: Pair<String, String>? = null
    var lastSpaceClickTime: Long = 0L
    var lastBackspaceClickTime: Long = 0L
    val touchCoords: MutableList<Pair<Float, Float>> = mutableListOf()

    override fun reset() {
        justExpandedMacroWithSpace = false
        justInsertedAutoSpaceAfterPunct = false
        lastAutoCorrection = null
        lastSpaceClickTime = 0L
        lastBackspaceClickTime = 0L
        touchCoords.clear()
    }

    override fun onTouchChar(event: TouchKeyEvent) {
        touchCoords.add(event.normX to event.normY)
        onChar(event.char)
    }

    override fun onDigitOrSymbol(text: String) {
        if (text.length == 1 && host.tryExpandMacroOnTrigger(text[0])) return
        commitRaw(text)
    }

    override fun onSecondarySymbol(symbol: String) {
        host.activeIc() ?: return
        if (symbol.length == 1 && symbol[0].isLetter()) {
            val ch = if (host.isShiftActive()) symbol.uppercase()[0] else symbol.lowercase()[0]
            onChar(ch)
            host.consumeShiftIfShifted()
            return
        }
        if (symbol.length == 1 && symbol[0] in ".,;:!?") {
            onPunctuation(symbol[0])
            return
        }
        if (symbol.length == 1 && host.tryExpandMacroOnTrigger(symbol[0])) return
        commitRaw(symbol)
    }

    override fun onSpacePressed(): Boolean {
        val ic = host.activeIc() ?: return false
        host.markOwnIcEdit()
        if (justInsertedAutoSpaceAfterPunct) {
            justInsertedAutoSpaceAfterPunct = false
            return false
        }
        val now = System.currentTimeMillis()
        if (prefs.doubleSpacePeriod && now - lastSpaceClickTime < 350L && !vnEngine.isComposing) {
            if (host.getLastCommittedChar() == ' ' && host.getPrevCommittedChar()?.isLetterOrDigit() == true) {
                ic.beginBatchEdit()
                ic.deleteSurroundingText(1, 0)
                ic.commitText(". ", 1)
                ic.endBatchEdit()
                host.trackCommittedChar('.')
                host.trackCommittedChar(' ')
                lastSpaceClickTime = 0L
                host.updateAutoCapitalization()
                host.scheduleSuggestionsUpdate("")
                return true
            }
        }
        lastSpaceClickTime = now
        onChar(' ')
        return true
    }

    override fun onPunctuation(c: Char) {
        val ic = host.activeIc()
        ic?.beginBatchEdit()
        if (justExpandedMacroWithSpace && c in ".,;:!?") {
            justExpandedMacroWithSpace = false
            ic?.deleteSurroundingText(1, 0)
        }
        onChar(c)
        if (prefs.autoSpaceAfterPunctuation && (c == ',' || c == '.' || c == '!' || c == '?')) {
            ic?.commitText(" ", 1)
            host.trackCommittedChar(' ')
            justInsertedAutoSpaceAfterPunct = true
        } else {
            justInsertedAutoSpaceAfterPunct = false
        }
        ic?.endBatchEdit()
        lastSpaceClickTime = 0L
        host.updateAutoCapitalization()
    }

    override fun onChar(c: Char) {
        if (host.isEmojiSearchActive()) {
            host.appendEmojiSearchText(c.toString())
            return
        }
        if (c != ' ') {
            justInsertedAutoSpaceAfterPunct = false
            macroEngine.clearLastExpansion()
        }
        if (c != ' ' && host.isSpacePressed() && !host.isSpaceCommittedByRollover()) {
            host.setSpacePressed(false)
            val committed = onSpacePressed()
            host.setSpaceCommittedByRollover(committed)
        }
        host.clearLastGlideCommittedLength()
        host.dismissAltPopupIfShowing()
        val ic = host.activeIc() ?: return
        host.markOwnIcEdit()
        if (!host.isLettersMode()) {
            commitRaw(c.toString())
            return
        }

        val enComposing = host.getEnComposing()
        val currentTokenBuffer = host.getCurrentTokenBuffer()
        val touchNeighbors = host.getTouchNeighbors()
        val isEditingClip = host.isEditingClipboardItem()

        if (!host.isVietnameseMode() || (host.isForceRawAsciiForField() && !isEditingClip)) {
            if (host.isMacroTrigger(c)) {
                val finishedEn = enComposing.toString()
                val tokenForMacro = if (currentTokenBuffer.isNotEmpty()) currentTokenBuffer.toString() else finishedEn
                enComposing.clear()
                currentTokenBuffer.clear()
                touchNeighbors.clear()
                if (finishedEn.isNotEmpty()) {
                    host.recordCommittedWord(finishedEn)
                }
                if (prefs.macroEnabled && tokenForMacro.isNotEmpty() && macroEngine.tryExpand(
                        ic, c,
                        beforeCursor = tokenForMacro,
                        displayToken = vnEngine.composingText,
                        useKeyEventDelete = (vnEngine.renderMode == VietnameseEngine.RenderMode.COMMITTED_KEY_DELETE || vnEngine.renderMode == VietnameseEngine.RenderMode.COMMITTED_KEY_DELAYED)
                    )
                ) {
                    justExpandedMacroWithSpace = (c == ' ')
                    host.trackCommittedChar(c)
                    host.updateAutoCapitalization()
                    host.updateSuggestions("")
                    return
                }
                justExpandedMacroWithSpace = false
                ic.commitText(c.toString(), 1)
                host.trackCommittedChar(c)
                host.updateAutoCapitalization()
                host.updateSuggestions("")
                return
            }
            if (c.isLetterOrDigit() || c == '\'') {
                if (c.isLetter() || c == '\'') enComposing.append(c) else enComposing.clear()
                currentTokenBuffer.append(c)
            } else {
                enComposing.clear()
                currentTokenBuffer.clear()
                touchNeighbors.clear()
            }
            ic.commitText(c.toString(), 1)
            host.trackCommittedChar(c)
            host.updateAutoCapitalization()
            host.updateSuggestions(enComposing.toString())
            return
        }

        if (host.isMacroTrigger(c)) {
            val finishedWord = vnEngine.composingText
            val tokenForMacro = if (currentTokenBuffer.isNotEmpty()) currentTokenBuffer.toString() else finishedWord
            val composingLen = finishedWord.length
            currentTokenBuffer.clear()
            touchNeighbors.clear()
            if (prefs.macroEnabled && tokenForMacro.isNotEmpty() &&
                macroEngine.tryExpand(
                    ic, c,
                    beforeCursor = tokenForMacro,
                    composingLength = composingLen,
                    displayToken = finishedWord,
                    useKeyEventDelete = (vnEngine.renderMode == VietnameseEngine.RenderMode.COMMITTED_KEY_DELETE || vnEngine.renderMode == VietnameseEngine.RenderMode.COMMITTED_KEY_DELAYED)
                )
            ) {
                if (finishedWord.isNotEmpty()) host.recordCommittedWord(finishedWord)
                vnEngine.reset()
                justExpandedMacroWithSpace = (c == ' ')
                lastAutoCorrection = null
                host.trackCommittedChar(c)
                host.updateAutoCapitalization()
                host.scheduleSuggestionsUpdate("")
                return
            }
            if (c == ' ' && prefs.autoRestoreEnglish && tokenForMacro.length >= 2 &&
                suggestionEngine.shouldPreferEnglishRaw(tokenForMacro, finishedWord, prefs.englishWhitelist)
            ) {
                val replacement = "$tokenForMacro "
                ic.beginBatchEdit()
                vnEngine.reset(ic)
                ic.commitText(replacement, 1)
                ic.endBatchEdit()
                lastAutoCorrection = finishedWord to replacement
                justExpandedMacroWithSpace = false
                host.recordCommittedWord(tokenForMacro)
                host.trackCommittedChar(' ')
                host.updateAutoCapitalization()
                host.scheduleSuggestionsUpdate("")
                return
            }
            if (c == ' ' && prefs.autoCorrection && finishedWord.length in 2..7) {
                val corrected = suggestionEngine.findSpatialAutoCorrection(
                    typedWord = finishedWord,
                    prevWord1 = host.getPrevCommittedWord1(),
                    prevWord2 = host.getPrevCommittedWord2(),
                    whitelist = prefs.englishWhitelist
                )
                if (corrected != null && corrected != finishedWord) {
                    val replacement = "$corrected "
                    ic.beginBatchEdit()
                    vnEngine.reset(ic)
                    ic.commitText(replacement, 1)
                    ic.endBatchEdit()
                    lastAutoCorrection = finishedWord to replacement
                    justExpandedMacroWithSpace = false
                    host.recordCommittedWord(corrected)
                    host.trackCommittedChar(' ')
                    host.updateAutoCapitalization()
                    host.scheduleSuggestionsUpdate("")
                    return
                }
            }
            if (finishedWord.isNotEmpty()) {
                host.recordCommittedWord(finishedWord)
            }
            lastAutoCorrection = null
            justExpandedMacroWithSpace = false
            vnEngine.commit(ic, c.toString())
            host.trackCommittedChar(c)
            host.updateAutoCapitalization()
            host.scheduleSuggestionsUpdate("")
            return
        }

        lastAutoCorrection = null
        justExpandedMacroWithSpace = false
        val handled = vnEngine.onChar(c, ic)
        if (!handled) {
            vnEngine.commit(ic)
            ic.commitText(c.toString(), 1)
        }
        if (c.isLetterOrDigit()) {
            currentTokenBuffer.append(c)
        } else {
            currentTokenBuffer.clear()
            touchNeighbors.clear()
        }
        host.trackCommittedChar(c)
        host.scheduleSuggestionsUpdate(vnEngine.composingText)
    }

    override fun commitRaw(text: String) {
        if (host.isEmojiSearchActive()) {
            host.appendEmojiSearchText(text)
            return
        }
        host.clearLastGlideCommittedLength()
        justExpandedMacroWithSpace = false
        host.dismissAltPopupIfShowing()
        val ic = host.activeIc() ?: return
        host.markOwnIcEdit()
        vnEngine.commit(ic, text)
        val currentTokenBuffer = host.getCurrentTokenBuffer()
        if (text.isNotEmpty() && text.all { it.isLetterOrDigit() }) {
            currentTokenBuffer.append(text)
        } else {
            currentTokenBuffer.clear()
            host.getTouchNeighbors().clear()
        }
        host.trackCommittedChar(text.lastOrNull())
        host.updateAutoCapitalization()
        host.updateSuggestions("")
    }

    override fun resyncAfterBackspaceRepeat() {
        val ic = host.activeIc() ?: return
        if (!host.isLettersMode() || !host.isVietnameseMode()) {
            vnEngine.reset()
            return
        }
        if (vnEngine.isComposing) return
        if (!vnEngine.useComposingSpan || !vnEngine.allowRehydrate) return
        val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
        val prevWord = before.takeLastWhile { it.isLetter() }
        if (prevWord.isNotEmpty()) {
            host.markOwnIcEdit()
            vnEngine.rehydrateWord(prevWord, ic)
        } else {
            vnEngine.reset()
        }
    }

    override fun onBackspace() {
        if (host.isEmojiSearchActive()) {
            host.backspaceEmojiSearchText()
            return
        }
        val ic = host.activeIc() ?: return
        host.markOwnIcEdit()
        val now = System.currentTimeMillis()
        justExpandedMacroWithSpace = false
        justInsertedAutoSpaceAfterPunct = false

        val enComposing = host.getEnComposing()
        val currentTokenBuffer = host.getCurrentTokenBuffer()
        val touchNeighbors = host.getTouchNeighbors()
        val backspaceRepeating = host.isBackspaceRepeating()

        if (!ic.getSelectedText(0).isNullOrEmpty()) {
            vnEngine.reset()
            enComposing.clear()
            currentTokenBuffer.clear()
            touchNeighbors.clear()
            touchCoords.clear()
            host.clearLastGlideCommittedLength()
            lastAutoCorrection = null
            ic.commitText("", 1)
            host.updateSelectionToolbarState(false)
            host.trackCommittedChar(null)
            host.updateAutoCapitalization()
            host.updateSuggestions("")
            return
        }

        val lastGlideLen = host.getLastGlideCommittedLength()
        if (lastGlideLen > 0 && !backspaceRepeating) {
            currentTokenBuffer.clear()
            touchNeighbors.clear()
            touchCoords.clear()
        } else if (currentTokenBuffer.isNotEmpty()) {
            currentTokenBuffer.deleteCharAt(currentTokenBuffer.length - 1)
            if (touchNeighbors.isNotEmpty()) touchNeighbors.removeAt(touchNeighbors.lastIndex)
            if (touchCoords.isNotEmpty()) touchCoords.removeAt(touchCoords.lastIndex)
        }

        if (lastGlideLen > 0 && !backspaceRepeating) {
            ic.deleteSurroundingText(lastGlideLen, 0)
            host.clearLastGlideCommittedLength()
            host.syncContextFromEditor()
            host.updateAutoCapitalization()
            host.updateSuggestions("")
            return
        }
        host.clearLastGlideCommittedLength()

        val autoCorr = lastAutoCorrection
        if (autoCorr != null && prefs.undoAutoCorrectOnBackspace && !backspaceRepeating) {
            val (origWord, committedReplacement) = autoCorr
            lastAutoCorrection = null
            ic.beginBatchEdit()
            ic.deleteSurroundingText(committedReplacement.length, 0)
            ic.commitText("$origWord ", 1)
            ic.endBatchEdit()
            host.recordCommittedWord(origWord, forceImmediate = true)
            host.trackCommittedChar(' ')
            host.updateAutoCapitalization()
            host.scheduleSuggestionsUpdate("")
            return
        }
        lastAutoCorrection = null

        val lastMacro = macroEngine.lastExpansion
        if (lastMacro != null && !backspaceRepeating) {
            when (macroEngine.undoState) {
                MacroEngine.UndoState.EXPANDED -> {
                    ic.deleteSurroundingText(1, 0)
                    macroEngine.markTriggerDeleted()
                    lastBackspaceClickTime = now
                    host.scheduleSuggestionsUpdate("")
                    return
                }
                MacroEngine.UndoState.TRIGGER_DELETED -> {
                    val (orig, expanded) = lastMacro
                    val before = ic.getTextBeforeCursor(expanded.length + 2, 0)?.toString().orEmpty()
                    val expandedAfterOneDelete = expanded.dropLast(1)
                    if (expandedAfterOneDelete.isNotEmpty() && before.endsWith(expandedAfterOneDelete)) {
                        val rawToken = orig.dropLast(1)
                        ic.beginBatchEdit()
                        ic.deleteSurroundingText(expandedAfterOneDelete.length, 0)
                        ic.commitText(rawToken, 1)
                        ic.endBatchEdit()
                        macroEngine.markSuppressed(rawToken)
                        lastBackspaceClickTime = 0L
                        host.scheduleSuggestionsUpdate("")
                        return
                    } else {
                        macroEngine.clearLastExpansion()
                    }
                }
                MacroEngine.UndoState.NONE -> macroEngine.clearLastExpansion()
            }
        } else if (lastMacro != null) {
            macroEngine.clearLastExpansion()
        }
        lastBackspaceClickTime = now

        if (host.isLettersMode() && host.isVietnameseMode() && !backspaceRepeating && vnEngine.composingText.isEmpty()) {
            val undo = vnEngine.undoMacro()
            if (undo.reverted && (undo.backspaces > 0 || undo.commitText.isNotEmpty())) {
                if (undo.backspaces > 0) {
                    host.deleteBeforeCursorSmart(ic, undo.backspaces)
                }
                if (undo.commitText.isNotEmpty()) {
                    ic.commitText(undo.commitText, 1)
                }
                host.scheduleSuggestionsUpdate(vnEngine.composingText)
                return
            }
        }

        if (host.isLettersMode() && host.isVietnameseMode() && vnEngine.onBackspace(ic)) {
            if (!backspaceRepeating) host.scheduleSuggestionsUpdate(vnEngine.composingText)
            return
        }
        if (host.isLettersMode() && !host.isVietnameseMode() && enComposing.isNotEmpty()) {
            enComposing.deleteCharAt(enComposing.length - 1)
            host.deleteBeforeCursorSmart(ic, 1)
            if (!backspaceRepeating) {
                host.updateSuggestions(enComposing.toString())
                host.updateAutoCapitalization()
            }
            return
        }

        if (!backspaceRepeating && host.isLettersMode() && host.isVietnameseMode() && vnEngine.allowRehydrate) {
            val before = ic.getTextBeforeCursor(33, 0)?.toString().orEmpty()
            if (before.isNotEmpty()) {
                val afterDel = before.dropLast(1)
                val prevWord = afterDel.takeLastWhile { it.isLetter() }
                if (prevWord.isNotEmpty()) {
                    if (vnEngine.useComposingSpan) {
                        vnEngine.rehydrateFromRing(prevWord, ic, beforeLen = prevWord.length + 1, afterLen = 0)
                    } else {
                        ic.deleteSurroundingText(1, 0)
                        vnEngine.rehydrateWord(prevWord, ic)
                    }
                    host.scheduleSuggestionsUpdate(vnEngine.composingText)
                    host.updateAutoCapitalization(afterDel)
                    return
                }
            }
        }
        host.deleteBeforeCursorSmart(ic, 1)
        if (!backspaceRepeating) {
            val afterDel = ic.getTextBeforeCursor(4, 0)?.toString().orEmpty()
            host.updateAutoCapitalization(afterDel)
            host.scheduleSuggestionsUpdate("")
        }
    }

    override fun onEnter() {
        if (host.isEmojiSearchActive()) {
            host.confirmEmojiSearch()
            return
        }
        host.getCurrentTokenBuffer().clear()
        host.getTouchNeighbors().clear()
        justExpandedMacroWithSpace = false
        host.clearLastGlideCommittedLength()
        host.trackCommittedChar('\n')
        val ic = host.activeIc() ?: return
        host.markOwnIcEdit()
        vnEngine.commit(ic)
        if (host.isEditingClipboardItem()) {
            ic.commitText("\n", 1)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
        host.updateAutoCapitalization()
        host.updateSuggestions("")
    }
}
