package com.vnchflex.vietkeyboard.ime

/**
 * Abstraction for decoding key/touch input into editor text mutations.
 * Decouples [VietKeyboardService] from composing, macro expansion, spatial correction,
 * and bilingual decoding logic.
 */
interface InputDecoder {
    fun onChar(c: Char)
    fun onSpacePressed(): Boolean
    fun onPunctuation(c: Char)
    fun onBackspace()
    fun onEnter()
    fun onDigitOrSymbol(text: String)
    fun onSecondarySymbol(symbol: String)
    fun commitRaw(text: String)
    fun resyncAfterBackspaceRepeat()
    fun reset()
}
