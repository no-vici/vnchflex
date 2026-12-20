package com.vnchflex.vietkeyboard.engine

import java.io.Closeable

class NativeVnchKey : Closeable {
    private var handle: Long = nativeCreate()
    private val commitHolder = arrayOfNulls<String>(1)

    data class KeyResult(
        val consumed: Boolean,
        val backspaces: Int,
        val commitText: String,
        val autoRestored: Boolean
    )

    data class UndoMacroResult(
        val reverted: Boolean,
        val backspaces: Int,
        val commitText: String
    )

    fun processKey(ch: Char, timestampMs: Double = System.currentTimeMillis().toDouble()): KeyResult {
        if (handle == 0L) return KeyResult(false, 0, ch.toString(), false)
        commitHolder[0] = ""
        val meta = nativeProcessKey(handle, ch.code, timestampMs, commitHolder)
        return KeyResult(
            consumed = meta[0] != 0,
            backspaces = meta[1],
            commitText = commitHolder[0].orEmpty(),
            autoRestored = meta[2] != 0
        )
    }

    fun handleBackspace(): Boolean = handle != 0L && nativeHandleBackspace(handle)

    fun undoMacro(): UndoMacroResult {
        if (handle == 0L) return UndoMacroResult(false, 0, "")
        commitHolder[0] = ""
        val meta = nativeUndoMacro(handle, commitHolder)
        if (meta.size < 2 || meta[0] == 0) {
            return UndoMacroResult(false, 0, "")
        }
        return UndoMacroResult(
            reverted = true,
            backspaces = meta[1],
            commitText = commitHolder[0].orEmpty()
        )
    }

    fun setAllowForeignConsonants(enabled: Boolean) {
        if (handle != 0L) nativeSetAllowForeignConsonants(handle, enabled)
    }

    fun currentWord(): String = if (handle != 0L) nativeGetCurrentWord(handle).orEmpty() else ""

    fun replayKeys(keys: String): String =
        if (handle != 0L) nativeReplayKeys(handle, keys).orEmpty() else ""

    fun reset() {
        if (handle != 0L) nativeReset(handle)
    }

    fun setOptions(
        modernOrthography: Boolean,
        quickTelex: Boolean,
        quickEndConsonant: Boolean,
        autoRestoreEnglish: Boolean
    ) {
        if (handle != 0L) {
            nativeSetOptions(handle, modernOrthography, quickTelex, quickEndConsonant, autoRestoreEnglish)
        }
    }

    fun setWhitelist(words: Set<String>) {
        if (handle != 0L) {
            nativeSetWhitelist(handle, words.toTypedArray())
        }
    }

    fun setTypeWToU(mode: Int) {
        if (handle != 0L) nativeSetTypeWToU(handle, mode)
    }

    fun setDeveloperMode(enabled: Boolean) {
        if (handle != 0L) nativeSetDeveloperMode(handle, enabled)
    }

    override fun close() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    companion object {
        val isAvailable: Boolean = runCatching {
            System.loadLibrary("vnchkey_jni")
            true
        }.getOrDefault(false)

        @JvmStatic private external fun nativeCreate(): Long
        @JvmStatic private external fun nativeDestroy(ptr: Long)
        @JvmStatic private external fun nativeReset(ptr: Long)
        @JvmStatic private external fun nativeSetOptions(
            ptr: Long,
            modernOrthography: Boolean,
            quickTelex: Boolean,
            quickEndConsonant: Boolean,
            autoRestoreEnglish: Boolean
        )
        @JvmStatic private external fun nativeSetTypeWToU(ptr: Long, mode: Int)
        @JvmStatic private external fun nativeSetDeveloperMode(ptr: Long, enabled: Boolean)
        @JvmStatic private external fun nativeSetWhitelist(ptr: Long, words: Array<String>)
        @JvmStatic private external fun nativeProcessKey(
            ptr: Long,
            codePoint: Int,
            timestampMs: Double,
            outCommitHolder: Array<String?>
        ): IntArray
        @JvmStatic private external fun nativeHandleBackspace(ptr: Long): Boolean
        @JvmStatic private external fun nativeUndoMacro(ptr: Long, outCommitHolder: Array<String?>): IntArray
        @JvmStatic private external fun nativeSetAllowForeignConsonants(ptr: Long, enabled: Boolean)
        @JvmStatic private external fun nativeGetCurrentWord(ptr: Long): String?
        @JvmStatic private external fun nativeReplayKeys(ptr: Long, keys: String): String?
    }
}
