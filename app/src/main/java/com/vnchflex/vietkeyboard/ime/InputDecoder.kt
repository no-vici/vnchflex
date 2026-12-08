package com.vnchflex.vietkeyboard.ime

/**
 * Touch metadata for a single key press, including normalized (0..1) coordinates
 * within the key bounds (0.5, 0.5 = center) and the nearest neighbor key.
 */
data class TouchKeyEvent(
    val char: Char,
    val normX: Float = 0.5f,
    val normY: Float = 0.5f,
    val neighbor: Char? = null
)

/**
 * Abstraction for decoding key/touch input into editor text mutations.
 * Decouples [VietKeyboardService] from composing, macro expansion, spatial correction,
 * and bilingual decoding logic.
 */
interface InputDecoder {
    fun onChar(c: Char)
    fun onTouchChar(event: TouchKeyEvent) = onChar(event.char)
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
