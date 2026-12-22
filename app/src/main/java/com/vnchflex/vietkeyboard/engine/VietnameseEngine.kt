package com.vnchflex.vietkeyboard.engine

import android.view.inputmethod.InputConnection

/**
 * Engine Tiếng Việt Telex Bỏ dấu tự do theo phong cách vnchKey:
 * - Thuần Telex (loại bỏ VNI và loại bỏ SenFlex dấu trước âm phức tạp).
 * - Bỏ dấu tự do chuẩn vnchKey: người dùng có thể gõ dấu thanh (`s, f, r, x, j, z`) hoặc dấu mũ/móc/đ (`aa, ee, oo, aw, ow, uw, dd`)
 *   ngay sau nguyên âm hoặc ở cuối chữ sau phụ âm cuối (ví dụ: `vieetj` hoặc `vietej` -> `việt`, `nhana` -> `nhân`,
 *   `truwongr` hoặc `truongwr` -> `trưởng`, `dduowcj` hoặc `duocwdj` -> `được`).
 * - Hỗ trợ đầy đủ từ phương ngữ Nam Bộ & phụ âm mở rộng (`dz-`, `z-`, `f-`, `j-`, `w-`) giống vnchKey:
 *   + `dziaf` -> `dzìa`, `dzachs` -> `dzách`, `dzoo` -> `dzô`, `dzoj` -> `dzọ`, `dzui` -> `dzui`, `dzaayj` -> `dzậy`, `dzotj` -> `dzọt`
 *   + `zaayj` -> `zậy`, `zui` -> `zui`, `fairs` -> `fải`, `was` -> `wá`, `waayj` -> `wậy`, `jups` -> `júp`
 *   + Giữ nguyên các từ tiếng Anh có phụ âm mở rộng (`zero`, `zone`, `zip`, `zest`, `just`, `free`, `fee`, `water`, `web`)
 * - Đặt dấu đúng vị trí nguyên âm theo kiểu mới (`oà, oè, uý`) hoặc kiểu cũ/cổ điển (`òa, òe, úy`).
 * - Lặp phím dấu / phím mũ-móc để hoàn nguyên (escape) khi gõ tiếng Anh (`canhf + f -> canhf`, `aaa -> aa`, `ww -> w`, `ddd -> dd`).
 * - Nút `Bỏ dấu` (`removeDiacritics`) hoặc phím `z` để xóa dấu tự do.
 */
class VietnameseEngine {
    enum class Tone(val index: Int) {
        NONE(0),
        ACUTE(1), // Sắc (s)
        GRAVE(2), // Huyền (f)
        HOOK(3),  // Hỏi (r)
        TILDE(4), // Ngã (x)
        DOT(5)    // Nặng (j)
    }

    enum class RenderMode {
        COMPOSING,             // Dùng setComposingText (gạch chân - mặc định)
        COMMITTED,             // Common Prefix Diffing + deleteSurroundingText (Telegram, chat)
        COMMITTED_KEY_DELETE,  // Cách 1 (Ngân hàng Native): KEYCODE_DEL + KeyEvent(characters) chung hàng đợi FIFO
        COMMITTED_KEY_DELAYED  // Cách 2 (WebView / Ví điện tử): KEYCODE_DEL + postDelayed(16ms) commitText
    }

    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private var pendingDelayedCommit: Runnable? = null

    private fun flushPendingDelayedCommit() {
        pendingDelayedCommit?.let {
            mainHandler.removeCallbacks(it)
            pendingDelayedCommit = null
            it.run()
        }
    }

    var freeTonePlacement: Boolean = true
    var modernOrthography: Boolean = false
    var quickTelex: Boolean = false
    var relaxedCoda: Boolean = false
    /** Cho phép gõ từ phương ngữ Nam Bộ (`dzìa`, `dzách`, `dzô`...) và phụ âm mở rộng (`f, j, w, z`) chuẩn vnchKey */
    var southernDialectAndGenZ: Boolean = true
    var typeWToUMode: Int = 0 // 0 = NonStart (w đứng sau -> ư), 1 = Always (mọi w -> ư), 2 = Disabled
        set(value) {
            field = value
            nativeEngine?.setTypeWToU(value)
        }
    var developerMode: Boolean = true
        set(value) {
            field = value
            nativeEngine?.setDeveloperMode(value)
        }
    /** Tự động khôi phục từ tiếng Anh khi gõ trong chế độ Tiếng Việt (vd: text -> text thay vì tẽt) */
    var autoRestoreEnglish: Boolean = true
    /** Danh sách từ ngoại lệ do người dùng thêm để giữ nguyên raw text */
    var userWhitelist: Set<String> = emptySet()
        set(value) {
            field = value
            nativeEngine?.setWhitelist(value)
        }

    fun syncNativeOptions() {
        nativeEngine?.setOptions(modernOrthography, quickTelex, false, autoRestoreEnglish)
        nativeEngine?.setAllowForeignConsonants(true)
    }

    fun close() {
        nativeEngine?.close()
    }
    var renderMode: RenderMode = RenderMode.COMMITTED

    /** Giữ tương thích ngược với Unit Test & code cũ */
    var useComposingSpan: Boolean
        get() = renderMode == RenderMode.COMPOSING
        set(value) {
            renderMode = if (value) RenderMode.COMPOSING else RenderMode.COMMITTED
        }
    /** Cho phép rehydrate từ cũ khi Backspace / vuốt Space (tắt cho app ngân hàng / Telegram). */
    var allowRehydrate: Boolean = true
    var stripAccentsOnCommit: Boolean = false

    private fun editorTextFor(raw: String): String =
        if (stripAccentsOnCommit) DiacriticUtils.strip(raw) else raw

    /** Tự động nhận diện chế độ render & rehydrate theo packageName */
    fun configureForTargetPackage(
        packageName: String?,
        customPackages: Set<String>,
        useKeyDeleteForBanking: Boolean = false
    ) {
        flushPendingDelayedCommit()
        val pkg = packageName.orEmpty()
        val isTelegram = pkg.startsWith("org.telegram.", ignoreCase = true)
        val isWebViewWallet = !isTelegram && pkg.isNotEmpty() && (
            pkg.contains("momo", ignoreCase = true) ||
            pkg.contains("zalopay", ignoreCase = true) ||
            pkg.contains("ewallet", ignoreCase = true) ||
            pkg.contains("vnptpay", ignoreCase = true)
        )
        val isBanking = !isTelegram && !isWebViewWallet && pkg.isNotEmpty() && (
            BANKING_PACKAGES.any { it.equals(pkg, ignoreCase = true) } ||
            pkg.contains("bank", ignoreCase = true) ||
            pkg.contains("ipay", ignoreCase = true) ||
            pkg.contains("pay", ignoreCase = true) ||
            pkg.contains("finance", ignoreCase = true)
        )
        val isCustomNonComposing = pkg.isNotEmpty() && customPackages.any { it.equals(pkg, ignoreCase = true) }

        renderMode = when {
            isWebViewWallet && useKeyDeleteForBanking -> RenderMode.COMMITTED_KEY_DELAYED
            isBanking && useKeyDeleteForBanking -> RenderMode.COMMITTED_KEY_DELETE
            else -> RenderMode.COMMITTED
        }
        allowRehydrate = pkg.isEmpty() || (!isBanking && !isWebViewWallet)
    }

    data class RingEntry(val rawKeys: String, val rendered: String)

    private val rawChars = mutableListOf<Char>()
    private var renderedOutput: String = ""
    private var lastRawSnapshot: List<Char>? = null
    private var lastRenderedSnapshot: String? = null
    private val hotPathBuilder = StringBuilder(32)
    private val hotPathResult = ArrayList<Char>(32)
    private val wordRing = ArrayDeque<RingEntry>(MAX_WORD_RING_SIZE)
    private val nativeEngine: NativeVnchKey? = if (NativeVnchKey.isAvailable) NativeVnchKey() else null

    val composingText: String get() = renderedOutput
    val isComposing: Boolean get() = rawChars.isNotEmpty()

    fun onChar(input: Char, ic: InputConnection?): Boolean {
        if (input.isLetter()) {
            val prevText = renderedOutput
            lastRawSnapshot = rawChars.toList()
            lastRenderedSnapshot = renderedOutput
            rawChars.add(input)
            val native = nativeEngine
            if (native != null) {
                val res = native.processKey(input)
                val curWord = native.currentWord()
                renderedOutput = when {
                    curWord.isNotEmpty() -> curWord
                    res.commitText.isNotEmpty() -> res.commitText
                    else -> rawChars.joinToString("")
                }
                if (ic != null) replaceComposingDirect(ic, prevText, renderedOutput)
                return true
            }
            renderedOutput = transformTelex(rawChars)
            if (ic != null) replaceComposingDirect(ic, prevText, renderedOutput)
            return true
        }
        lastRawSnapshot = null
        lastRenderedSnapshot = null
        if (ic != null) commit(ic) else reset()
        return false
    }

    fun undoLastChar(ic: InputConnection?): Boolean {
        val snapRaw = lastRawSnapshot ?: return onBackspace(ic)
        val snapRendered = lastRenderedSnapshot ?: return onBackspace(ic)
        val prevText = renderedOutput
        rawChars.clear()
        rawChars.addAll(snapRaw)
        renderedOutput = snapRendered
        lastRawSnapshot = null
        lastRenderedSnapshot = null
        val native = nativeEngine
        if (native != null) {
            val replayed = native.replayKeys(snapRaw.joinToString(""))
            renderedOutput = replayed.ifEmpty { snapRendered }
        }
        if (ic != null) replaceComposingDirect(ic, prevText, renderedOutput)
        return true
    }

    fun undoMacro(): NativeVnchKey.UndoMacroResult {
        val native = nativeEngine ?: return NativeVnchKey.UndoMacroResult(false, 0, "")
        val undoResult = native.undoMacro()
        if (undoResult.reverted && undoResult.commitText.isNotEmpty()) {
            renderedOutput = undoResult.commitText
            rawChars.clear()
            rawChars.addAll(rawKeysFor(undoResult.commitText).toList())
        }
        return undoResult
    }

    fun onBackspace(ic: InputConnection?): Boolean {
        if (rawChars.isEmpty() && renderedOutput.isEmpty()) return false
        lastRawSnapshot = null
        lastRenderedSnapshot = null
        val prevText = renderedOutput
        val native = nativeEngine
        if (native != null) {
            val lastChar = prevText.lastOrNull()?.lowercaseChar()
            val wasToneEscapeTail = lastChar != null && lastChar in "sfrxj" &&
                prevText.dropLast(1).any { isVietnameseVowel(it) }
            if (wasToneEscapeTail) {
                val updated = prevText.dropLast(1)
                val keys = rawKeysFor(updated)
                native.reset()
                for (k in keys) {
                    native.processKey(k)
                }
                renderedOutput = native.currentWord().ifEmpty { updated }
                rawChars.clear()
                rawChars.addAll(keys.toList())
                if (ic != null) replaceComposingDirect(ic, prevText, renderedOutput)
                return true
            }
            val handled = native.handleBackspace()
            val afterNative = if (handled) native.currentWord() else ""
            if (handled && afterNative.isNotEmpty()) {
                val keys = rawKeysFor(afterNative)
                renderedOutput = native.replayKeys(keys).ifEmpty { afterNative }
                rawChars.clear()
                rawChars.addAll(keys.toList())
                if (ic != null) replaceComposingDirect(ic, prevText, renderedOutput)
                return true
            }
            if (prevText.length <= 1) {
                native.reset()
                rawChars.clear()
                renderedOutput = ""
                if (ic != null) replaceComposingDirect(ic, prevText, "")
                return true
            }
            val updated = prevText.dropLast(1)
            val keys = rawKeysFor(updated)
            rawChars.clear()
            rawChars.addAll(keys.toList())
            renderedOutput = native.replayKeys(keys).ifEmpty { updated }
            if (ic != null) replaceComposingDirect(ic, prevText, renderedOutput)
            return true
        }
        if (renderedOutput.isNotEmpty()) {
            val updated = renderedOutput.dropLast(1)
            if (updated.isEmpty()) {
                rawChars.clear()
                renderedOutput = ""
                if (ic != null) replaceComposingDirect(ic, prevText, "")
            } else {
                rawChars.clear()
                rawChars.addAll(rawKeysFor(updated).toList())
                renderedOutput = transformTelex(rawChars)
                if (ic != null) replaceComposingDirect(ic, prevText, renderedOutput)
            }
            return true
        }
        rawChars.removeAt(rawChars.lastIndex)
        renderedOutput = if (rawChars.isEmpty()) "" else transformTelex(rawChars)
        if (ic != null) replaceComposingDirect(ic, prevText, renderedOutput)
        return true
    }

    fun commit(ic: InputConnection) {
        commit(ic, "")
    }

    /**
     * Chốt từ đang gõ và (tuỳ chọn) ký tự đi kèm trong MỘT lần commitText duy nhất.
     *
     * Không dùng `setComposingText` rồi `finishComposingText` riêng lẻ: một số editor
     * (Chrome/WebView/Zalo...) chạy auto-correct ngay khi composing kết thúc, làm dời
     * dấu thanh trên `hóa` sang `a` chỉ vì người dùng gõ thêm `!` hoặc `?`.
     * `commitText` thay thế span composing hiện tại và kết thúc composing cùng lúc,
     * nên editor không có cơ hội tự sửa chữ trước khi dấu câu được chèn vào.
     */
    fun commit(ic: InputConnection, suffix: String) {
        flushPendingDelayedCommit()
        if (renderedOutput.isEmpty() && rawChars.isEmpty()) {
            if (suffix.isNotEmpty()) ic.commitText(suffix, 1)
            return
        }
        if (nativeEngine != null && suffix == " " && autoRestoreEnglish && renderedOutput.isNotEmpty()) {
            val res = nativeEngine.processKey(' ')
            if (res.autoRestored && res.commitText.isNotEmpty()) {
                val fullWithSpace = renderedOutput.dropLast(res.backspaces.coerceAtLeast(0)) + res.commitText
                val fullRestored = fullWithSpace.removeSuffix(" ")
                if (rawChars.isNotEmpty()) {
                    pushToRing(rawChars.joinToString(""), fullRestored)
                }
                lastRawSnapshot = null
                rawChars.clear()
                renderedOutput = ""
                if (useComposingSpan) {
                    ic.commitText(editorTextFor(fullWithSpace), 1)
                } else {
                    if (res.backspaces > 0) deleteBackward(ic, res.backspaces)
                    ic.commitText(res.commitText, 1)
                }
                return
            }
        }
        val finalStr = if (useComposingSpan && renderedOutput.isNotEmpty()) {
            editorTextFor(renderedOutput)
        } else {
            // Chế độ không dùng composing span: chữ đã được ghi trực tiếp vào editor.
            ""
        }
        if (renderedOutput.isNotEmpty() && rawChars.isNotEmpty()) {
            pushToRing(rawChars.joinToString(""), renderedOutput)
        }
        lastRawSnapshot = null
        lastRenderedSnapshot = null
        rawChars.clear()
        renderedOutput = ""
        nativeEngine?.reset()
        if (finalStr.isNotEmpty() || suffix.isNotEmpty()) {
            ic.beginBatchEdit()
            try {
                ic.commitText(finalStr + suffix, 1)
            } finally {
                ic.endBatchEdit()
            }
        }
    }

    fun reset(ic: InputConnection? = null) {
        flushPendingDelayedCommit()
        if (ic != null && (renderedOutput.isNotEmpty() || rawChars.isNotEmpty())) {
            if (renderMode == RenderMode.COMPOSING) {
                // Discard active composing span so stale composing text doesn't linger.
                ic.commitText("", 1)
            } else if (renderedOutput.isNotEmpty()) {
                // Non-composing mode: text was committed directly, so remove it from editor.
                deleteBackward(ic, editorTextFor(renderedOutput).length)
            }
        }
        lastRawSnapshot = null
        lastRenderedSnapshot = null
        rawChars.clear()
        renderedOutput = ""
        nativeEngine?.reset()
    }

    /**
     * Post-commit editing (chuẩn vnchKey): nạp lại từ đã gõ trước con trỏ vào bộ đệm
     * để người dùng có thể sửa dấu hoặc xóa lùi tiếp trên từ đó.
     * Biến từ đó thành composing span để lần gõ kế tiếp thay thế đúng, không bị dính/nhân đôi.
     * Lưu ý: Ở chế độ không dùng composing span (app ngân hàng / Telegram), không nạp lại từ cũ
     * để tránh xung đột với TextWatcher định dạng lại chữ trên mỗi phím xóa.
     */
    fun pushToRing(rawKeys: String, rendered: String) {
        if (rawKeys.isEmpty() || rendered.isEmpty()) return
        if (wordRing.size >= MAX_WORD_RING_SIZE) {
            wordRing.removeFirst()
        }
        wordRing.addLast(RingEntry(rawKeys, rendered))
    }

    fun ringSnapshot(): List<RingEntry> = wordRing.toList()

    fun clearRing() {
        wordRing.clear()
    }

    fun isWordInRing(word: String): Boolean =
        wordRing.any { it.rendered.equals(word, ignoreCase = false) }

    fun rehydrateFromRing(
        word: String,
        ic: InputConnection? = null,
        beforeLen: Int = word.length,
        afterLen: Int = 0
    ): Boolean {
        if (word.isEmpty() || !allowRehydrate) return false
        val entry = wordRing.lastOrNull { it.rendered == word }
        val keys = entry?.rawKeys ?: rawKeysFor(word)
        rawChars.clear()
        rawChars.addAll(keys.toList())
        val native = nativeEngine
        renderedOutput = if (native != null) {
            native.replayKeys(keys).ifEmpty { word }
        } else {
            word
        }
        if (ic != null) {
            if (useComposingSpan) {
                ic.beginBatchEdit()
                try {
                    ic.deleteSurroundingText(beforeLen, afterLen)
                    ic.setComposingText(word, 1)
                } finally {
                    ic.endBatchEdit()
                }
            } else if (afterLen > 0) {
                ic.beginBatchEdit()
                try {
                    ic.deleteSurroundingText(beforeLen, afterLen)
                    ic.commitText(word, 1)
                } finally {
                    ic.endBatchEdit()
                }
            }
        }
        return true
    }

    fun rehydrateWord(word: String, ic: InputConnection? = null) {
        rehydrateFromRing(word, ic)
    }

    /** Bỏ dấu tự do (kiểu vnchKey): xóa dấu trên từ đang gõ, vùng đang chọn, hoặc từ ngay trước con trỏ. */
    fun removeDiacritics(ic: InputConnection) {
        if (rawChars.isNotEmpty()) {
            val prevText = renderedOutput
            val stripped = DiacriticUtils.strip(renderedOutput)
            rawChars.clear()
            rawChars.addAll(stripped.toList())
            val replayed = nativeEngine?.replayKeys(stripped)
            renderedOutput = if (!replayed.isNullOrEmpty()) replayed else stripped
            replaceComposingDirect(ic, prevText, renderedOutput)
            return
        }
        val selected = ic.getSelectedText(0)?.toString()
        if (!selected.isNullOrEmpty()) {
            ic.commitText(DiacriticUtils.strip(selected), 1)
            return
        }
        val before = ic.getTextBeforeCursor(64, 0)?.toString().orEmpty()
        val word = before.takeLastWhile { !it.isWhitespace() }
        if (word.isEmpty()) return
        ic.beginBatchEdit()
        try {
            ic.deleteSurroundingText(word.length, 0)
            ic.commitText(DiacriticUtils.strip(word), 1)
        } finally {
            ic.endBatchEdit()
        }
    }

    private fun sendKeyDeletes(ic: InputConnection, count: Int) {
        if (count <= 0) return
        val now = android.os.SystemClock.uptimeMillis()
        repeat(count) {
            ic.sendKeyEvent(
                android.view.KeyEvent(
                    now, now,
                    android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_DEL,
                    0, 0,
                    android.view.KeyCharacterMap.VIRTUAL_KEYBOARD,
                    0,
                    android.view.KeyEvent.FLAG_SOFT_KEYBOARD or android.view.KeyEvent.FLAG_KEEP_TOUCH_MODE
                )
            )
            ic.sendKeyEvent(
                android.view.KeyEvent(
                    now, now,
                    android.view.KeyEvent.ACTION_UP,
                    android.view.KeyEvent.KEYCODE_DEL,
                    0, 0,
                    android.view.KeyCharacterMap.VIRTUAL_KEYBOARD,
                    0,
                    android.view.KeyEvent.FLAG_SOFT_KEYBOARD or android.view.KeyEvent.FLAG_KEEP_TOUCH_MODE
                )
            )
        }
    }

    private fun deleteBackward(ic: InputConnection, count: Int) {
        if (count <= 0) return
        if (renderMode == RenderMode.COMMITTED_KEY_DELETE || renderMode == RenderMode.COMMITTED_KEY_DELAYED) {
            sendKeyDeletes(ic, count)
        } else {
            ic.deleteSurroundingText(count, 0)
        }
    }

    private fun replaceComposingDirect(ic: InputConnection, prevText: String, newText: String) {
        flushPendingDelayedCommit()

        val prevEditor = editorTextFor(prevText)
        val nextEditor = editorTextFor(newText)
        ic.beginBatchEdit()
        try {
            if (nextEditor.isEmpty()) {
                if (prevEditor.isNotEmpty()) {
                    if (renderMode == RenderMode.COMPOSING) ic.commitText("", 1) else deleteBackward(ic, prevEditor.length)
                }
            } else if (renderMode == RenderMode.COMPOSING) {
                ic.setComposingText(nextEditor, 1)
            } else {
                var common = 0
                val maxCommon = minOf(prevEditor.length, nextEditor.length)
                while (common < maxCommon && prevEditor[common] == nextEditor[common]) common++
                val delCount = prevEditor.length - common
                val appendStr = nextEditor.substring(common)

                when {
                    delCount == 0 -> {
                        if (appendStr.isNotEmpty()) ic.commitText(appendStr, 1)
                    }
                    renderMode == RenderMode.COMMITTED_KEY_DELETE -> {
                        sendKeyDeletes(ic, delCount)
                        if (appendStr.isNotEmpty()) {
                            @Suppress("DEPRECATION")
                            ic.sendKeyEvent(
                                android.view.KeyEvent(
                                    android.os.SystemClock.uptimeMillis(),
                                    appendStr,
                                    android.view.KeyCharacterMap.VIRTUAL_KEYBOARD,
                                    android.view.KeyEvent.FLAG_SOFT_KEYBOARD or android.view.KeyEvent.FLAG_KEEP_TOUCH_MODE
                                )
                            )
                        }
                    }
                    renderMode == RenderMode.COMMITTED_KEY_DELAYED -> {
                        sendKeyDeletes(ic, delCount)
                        if (appendStr.isNotEmpty()) {
                            val runnable = Runnable {
                                pendingDelayedCommit = null
                                ic.commitText(appendStr, 1)
                            }
                            pendingDelayedCommit = runnable
                            mainHandler.postDelayed(runnable, 16L)
                        }
                    }
                    else -> {
                        ic.deleteSurroundingText(delCount, 0)
                        if (appendStr.isNotEmpty()) ic.commitText(appendStr, 1)
                    }
                }
            }
        } finally {
            ic.endBatchEdit()
        }
    }

    // ==================== TELEX BỎ DẤU TỰ DO & PHƯƠNG NGỮ NAM BỘ (PHONG CÁCH VNCHKEY) ====================
    fun transformTelex(chars: List<Char>): String {
        if (chars.isEmpty()) return ""
        hotPathBuilder.setLength(0)
        for (c in chars) hotPathBuilder.append(c.lowercaseChar())
        val lowerRaw = hotPathBuilder.toString()

        // Giữ nguyên các từ trong whitelist của người dùng
        if (lowerRaw in userWhitelist || lowerRaw in learnedEnglishWhitelist) {
            return chars.joinToString("")
        }

        // Tự động khôi phục từ tiếng Anh chuẩn vnchKey (vd: text -> text, next -> next, flex -> flex, more -> more...)
        if (autoRestoreEnglish &&
            lowerRaw !in VIETNAMESE_COLLISION_EXCEPTIONS &&
            lowerRaw in ENGLISH_AUTO_RESTORE_WORDS
        ) {
            return chars.joinToString("")
        }

        // Luật ghép phụ âm đầu tiếng Việt (c, g, ng, gh, ngh)
        if (!hasValidVietnameseOnsetVowel(lowerRaw)) {
            return chars.joinToString("")
        }

        // Bảo toàn kéo dài nguyên âm biểu cảm (vd: ừaaa, ờaaa, trờiiii, mưaaaa, nhéeee)
        transformElongatedExpressive(chars)?.let { return it }

        // Kiểm tra phụ âm đầu không chuẩn tiếng Việt (dz-, f-, j-, z-, w-) theo quy tắc vnchKey
        val firstLower = lowerRaw.first()
        val isDzOnset = lowerRaw.startsWith("dz")
        if (!southernDialectAndGenZ && (isDzOnset || firstLower == 'f' || firstLower == 'j' || firstLower == 'z')) {
            return chars.joinToString("")
        }
        if (southernDialectAndGenZ && !isDzOnset && (firstLower == 'f' || firstLower == 'j' || firstLower == 'z')) {
            // Bảo vệ các từ tiếng Anh thông dụng bắt đầu bằng f/j/z (free, fee, zero, zone, zip, zest, just...)
            if (lowerRaw in ENGLISH_FJZ_PROTECTED_WORDS ||
                (firstLower == 'f' && lowerRaw.startsWith("fr")) ||
                ((firstLower == 'z' || firstLower == 'j') && lowerRaw.endsWith("st"))
            ) {
                return chars.joinToString("")
            }
        }

        // Xử lý từ bắt đầu bằng 'w' trong chế độ Nam Bộ / Gen-Z (vd: was -> wá, waayj -> wậy, wans -> wán)
        if (southernDialectAndGenZ && firstLower == 'w' && chars.size >= 3) {
            val c1 = chars[1].lowercaseChar()
            if ((c1 == 'a' || c1 == 'e' || c1 == 'y') && lowerRaw !in ENGLISH_W_PROTECTED_WORDS) {
                val zChars = chars.toMutableList().apply { this[0] = if (chars[0].isUpperCase()) 'Z' else 'z' }
                val zTransformed = transformTelexCore(zChars, isDzOnset = false)
                if (zTransformed.lowercase() != zChars.joinToString("").lowercase()) {
                    return chars[0] + zTransformed.drop(1)
                }
            }
        }

        return transformTelexCore(chars, isDzOnset = isDzOnset)
    }

    private fun transformElongatedExpressive(chars: List<Char>): String? {
        if (chars.size < 4) return null
        val tailChar = chars.last().lowercaseChar()
        if (tailChar !in "aeiouy") return null
        var runStart = chars.lastIndex
        while (runStart > 0 && chars[runStart - 1].lowercaseChar() == tailChar) {
            runStart--
        }
        val runLen = chars.size - runStart
        if (runLen < 2 || runStart == 0) return null

        // Case A: phần trước cụm lặp đã là âm tiết tiếng Việt có dấu (vd: uwf + aaa -> ừaaa, owf + aaa -> ờaaa)
        val prefix = chars.subList(0, runStart)
        val prefixTransformed = transformTelexCore(prefix, isDzOnset = prefix.size >= 2 && prefix[0].lowercaseChar() == 'd' && prefix[1].lowercaseChar() == 'z')
        if (prefixTransformed.any { it.code > 127 }) {
            val candidate = prefixTransformed + chars.subList(runStart, chars.size).joinToString("")
            if (isValidElongatedVietnameseWord(candidate)) return candidate
        }

        // Case B: phần trước + 1 nguyên âm cuối là âm tiết tiếng Việt có dấu (vd: trowfi + iii -> trờiiii, nhes + eee -> nhéeee, muwa + aaa -> mưaaaa)
        if (runLen >= 3) {
            val baseWithOne = chars.subList(0, runStart + 1)
            val baseTransformed = transformTelexCore(baseWithOne, isDzOnset = baseWithOne.size >= 2 && baseWithOne[0].lowercaseChar() == 'd' && baseWithOne[1].lowercaseChar() == 'z')
            if (baseTransformed.any { it.code > 127 }) {
                val candidate = baseTransformed + chars.subList(runStart + 1, chars.size).joinToString("")
                if (isValidElongatedVietnameseWord(candidate)) return candidate
            }
        }
        return null
    }

    private fun transformTelexCore(chars: List<Char>, isDzOnset: Boolean): String {
        val result = hotPathResult
        result.clear()
        var tone = Tone.NONE
        var toneEscapeActive = false
        var hornCancelled = false
        var circumflexCancelledKey: Char? = null
        var strokeDCancelled = false

        var i = 0
        // Nếu từ bắt đầu bằng phụ âm kép Nam Bộ "dz" (vd: dzìa, dzách, dzô, dzậy, dzọt, dzui),
        // giữ nguyên cụm phụ âm đầu "dz" không biến đổi thành "đ" và nhận diện nguyên âm + dấu thanh bình thường.
        if (isDzOnset && chars.size >= 2) {
            result.add(chars[0])
            result.add(chars[1])
            i = 2
        }

        while (i < chars.size) {
            val ch = chars[i]
            val lower = ch.lowercaseChar()

            // 1. Check dd -> đ và ddd -> dd (escape) khi không phải onset Nam Bộ "dz"
            if (!isDzOnset && lower == 'd' && !result.any { isVietnameseVowel(it) }) {
                if (i + 2 < chars.size &&
                    chars[i + 1].lowercaseChar() == 'd' &&
                    chars[i + 2].lowercaseChar() == 'd'
                ) {
                    result.add(ch)
                    result.add(chars[i + 1])
                    strokeDCancelled = true
                    toneEscapeActive = true
                    i += 3
                    continue
                }
                if (i + 1 < chars.size && chars[i + 1].lowercaseChar() == 'd') {
                    result.add(if (ch.isUpperCase()) 'Đ' else 'đ')
                    i += 2
                    continue
                }
            }

            // 2. Quick Telex phụ âm đầu (cc -> ch, gg -> gi, qq -> qu)
            if (quickTelex && result.isEmpty() && i + 1 < chars.size) {
                val nextLower = chars[i + 1].lowercaseChar()
                if (lower == 'c' && nextLower == 'c') {
                    result.addAll((if (ch.isUpperCase()) "Ch" else "ch").toList())
                    i += 2
                    continue
                }
                if (lower == 'g' && nextLower == 'g') {
                    result.addAll((if (ch.isUpperCase()) "Gi" else "gi").toList())
                    i += 2
                    continue
                }
                if (lower == 'q' && nextLower == 'q') {
                    result.addAll((if (ch.isUpperCase()) "Qu" else "qu").toList())
                    i += 2
                    continue
                }
            }

            // 3. Lặp 3 nguyên âm để hoàn nguyên (aaa -> aa, eee -> ee, ooo -> oo)
            if (!toneEscapeActive && (lower == 'a' || lower == 'e' || lower == 'o') &&
                i + 2 < chars.size &&
                chars[i + 1].lowercaseChar() == lower &&
                chars[i + 2].lowercaseChar() == lower
            ) {
                result.add(ch)
                result.add(chars[i + 1])
                tone = Tone.NONE
                circumflexCancelledKey = lower
                i += 3
                continue
            }

            // 4. Hai nguyên âm liền nhau tạo dấu mũ (aa -> â, ee -> ê, oo -> ô)
            if (!toneEscapeActive && (lower == 'a' || lower == 'e' || lower == 'o') &&
                i + 1 < chars.size &&
                chars[i + 1].lowercaseChar() == lower &&
                circumflexCancelledKey != lower &&
                result.none { it.lowercaseChar() == lower }
            ) {
                val hasPriorCircumflex = result.any { "âêôă".contains(it.lowercaseChar()) }
                if (!hasPriorCircumflex) {
                    val circumflex = when (lower) {
                        'a' -> if (ch.isUpperCase()) 'Â' else 'â'
                        'e' -> if (ch.isUpperCase()) 'Ê' else 'ê'
                        else -> if (ch.isUpperCase()) 'Ô' else 'ô'
                    }
                    result.add(circumflex)
                    i += 2
                    continue
                }
            }

            // 5. Bỏ dấu mũ & gạch ngang chữ đ tự do ở cuối từ (nhana -> nhân, vietej -> việt, trongo -> trông, dodongf -> đồng)
            // Lưu ý: Không biến đổi 'd' của phụ âm đầu Nam Bộ "dz" thành "đz"
            if (freeTonePlacement && !toneEscapeActive && result.isNotEmpty()) {
                if (!isDzOnset && lower == 'd' && result.any { isVietnameseVowel(it) }) {
                    val firstLower = result.first().lowercaseChar()
                    if (firstLower == 'd' && !strokeDCancelled) {
                        result[0] = if (result[0].isUpperCase()) 'Đ' else 'đ'
                        i += 1
                        continue
                    } else if (firstLower == 'đ') {
                        result[0] = if (result[0].isUpperCase()) 'D' else 'd'
                        strokeDCancelled = true
                        result.add(ch)
                        i += 1
                        continue
                    }
                }

                if ((lower == 'a' || lower == 'e' || lower == 'o') && circumflexCancelledKey != lower) {
                    val circumflexChar = when (lower) {
                        'a' -> 'â'
                        'e' -> 'ê'
                        else -> 'ô'
                    }
                    val existingCircIdx = result.indexOfLast { it.lowercaseChar() == circumflexChar }
                    if (existingCircIdx >= 0) {
                        val wasUpper = result[existingCircIdx].isUpperCase()
                        result[existingCircIdx] = if (wasUpper) lower.uppercaseChar() else lower
                        circumflexCancelledKey = lower
                        result.add(ch)
                        i += 1
                        continue
                    }
                    val targetIdx = result.indexOfLast {
                        val c = it.lowercaseChar()
                        c == lower || (lower == 'o' && c == 'ơ') || (lower == 'a' && c == 'ă')
                    }
                    if (targetIdx >= 0 && (targetIdx < result.lastIndex || result[targetIdx].lowercaseChar() != lower)) {
                        val between = if (targetIdx + 1 < result.size) {
                            result.subList(targetIdx + 1, result.size).joinToString("") { it.lowercaseChar().toString() }
                        } else ""
                        val validCoda = between.isEmpty() || between in setOf("c", "ch", "m", "n", "ng", "nh", "p", "t", "i", "u", "y")
                        if (validCoda) {
                            val isUpper = result[targetIdx].isUpperCase()
                            if (lower == 'o' && targetIdx >= 1 && result[targetIdx - 1].lowercaseChar() == 'ư') {
                                result[targetIdx - 1] = if (result[targetIdx - 1].isUpperCase()) 'U' else 'u'
                            }
                            result[targetIdx] = when (lower) {
                                'a' -> if (isUpper) 'Â' else 'â'
                                'e' -> if (isUpper) 'Ê' else 'ê'
                                else -> if (isUpper) 'Ô' else 'ô'
                            }
                            i += 1
                            continue
                        }
                    }
                }
            }

            // 6. Phím w (aw -> ă, ow -> ơ, uw -> ư, uow -> ươ, ww -> w)
            if (lower == 'w') {
                if (hornCancelled) {
                    result.add(ch)
                    i += 1
                    continue
                }
                if (i + 1 < chars.size && chars[i + 1].lowercaseChar() == 'w') {
                    result.add(ch)
                    hornCancelled = true
                    i += 2
                    continue
                }
                var transformed = false
                val searchIndices = if (freeTonePlacement) result.indices.reversed() else listOfNotNull(result.indices.lastOrNull())
                for (idx in searchIndices) {
                    val vLower = result[idx].lowercaseChar()
                    val vUpper = result[idx].isUpperCase()
                    if (vLower == 'ă' || vLower == 'ư' || vLower == 'ơ') {
                        // Nhấn đúp w trên nguyên âm đã có trăng/móc -> hoàn nguyên về nguyên âm gốc + 'w'
                        val plain = when (vLower) {
                            'ă' -> 'a'
                            'ơ' -> 'o'
                            else -> 'u'
                        }
                        if (vLower == 'ơ' && idx >= 1 && result[idx - 1].lowercaseChar() == 'ư') {
                            result[idx - 1] = if (result[idx - 1].isUpperCase()) 'U' else 'u'
                        }
                        result[idx] = if (vUpper) plain.uppercaseChar() else plain
                        result.add(ch)
                        hornCancelled = true
                        transformed = true
                        break
                    } else if (vLower == 'a' || vLower == 'â') {
                        if (idx >= 1 && result[idx - 1].lowercaseChar() == 'u') {
                            val isAfterQ = idx >= 2 && result[idx - 2].lowercaseChar() == 'q'
                            if (!isAfterQ) {
                                result[idx - 1] = if (result[idx - 1].isUpperCase()) 'Ư' else 'ư'
                                transformed = true
                                break
                            }
                        }
                        result[idx] = if (vUpper) 'Ă' else 'ă'
                        transformed = true
                        break
                    } else if (vLower == 'o' || vLower == 'ô') {
                        if (idx >= 1) {
                            val prevLower = result[idx - 1].lowercaseChar()
                            val isAfterQ = idx >= 2 && result[idx - 2].lowercaseChar() == 'q'
                            val isUoException = idx == result.lastIndex && (
                                (idx == 2 && result[0].lowercaseChar() == 'h') ||
                                (idx == 3 && result[0].lowercaseChar() == 't' && result[1].lowercaseChar() == 'h')
                            )
                            if (!isAfterQ && !isUoException && (prevLower == 'u' || prevLower == 'ư')) {
                                result[idx - 1] = if (result[idx - 1].isUpperCase()) 'Ư' else 'ư'
                            }
                        }
                        result[idx] = if (vUpper) 'Ơ' else 'ơ'
                        transformed = true
                        break
                    } else if (vLower == 'u') {
                        if (idx >= 1 && (result[idx - 1].lowercaseChar() == 'o' || result[idx - 1].lowercaseChar() == 'ơ')) {
                            continue
                        }
                        val isSingleUAfterQ = idx >= 1 && result[idx - 1].lowercaseChar() == 'q'
                        if (isSingleUAfterQ) continue
                        if (idx >= 1 && result[idx - 1].lowercaseChar() == 'u') {
                            result[idx - 1] = if (result[idx - 1].isUpperCase()) 'Ư' else 'ư'
                            transformed = true
                            break
                        }
                        result[idx] = if (vUpper) 'Ư' else 'ư'
                        transformed = true
                        break
                    }
                }
                if (transformed) {
                    i += 1
                    continue
                } else {
                    result.add(ch)
                    i += 1
                    continue
                }
            }

            // 7. Phím dấu thanh Telex (s, f, r, x, j) và phím xóa dấu (z)
            val hasVowels = !result.any { it.lowercaseChar() == 'w' } && result.any { isVietnameseVowel(it) }
            if (hasVowels && lower in "sfrxjz") {
                if (lower == 'z' && tone != Tone.NONE) {
                    tone = Tone.NONE
                    i += 1
                    continue
                }
                val newTone = when (lower) {
                    's' -> Tone.ACUTE
                    'f' -> Tone.GRAVE
                    'r' -> Tone.HOOK
                    'x' -> Tone.TILDE
                    'j' -> Tone.DOT
                    else -> null
                }
                if (newTone != null) {
                    if (toneEscapeActive) {
                        result.add(ch)
                        i += 1
                        continue
                    }
                    if (tone == newTone) {
                        // Nhấn lặp lại cùng phím dấu để hủy dấu và xuất chữ cái thường (vd: canhf + f -> canhf)
                        tone = Tone.NONE
                        toneEscapeActive = true
                        result.add(ch)
                    } else {
                        tone = newTone
                    }
                    i += 1
                    continue
                }
            }

            // 8. Tốc gõ phụ âm cuối (-g -> -ng, -h -> -nh, -k -> -c)
            if (relaxedCoda && !toneEscapeActive && hasVowels &&
                result.lastOrNull()?.let { isVietnameseVowel(it) } == true &&
                ((i + 1) until chars.size).all { chars[it].lowercaseChar() in "sfrxjzwaeod" }
            ) {
                when (lower) {
                    'g' -> {
                        result.addAll((if (ch.isUpperCase()) "NG" else "ng").toList())
                        i += 1
                        continue
                    }
                    'h' -> {
                        result.addAll((if (ch.isUpperCase()) "NH" else "nh").toList())
                        i += 1
                        continue
                    }
                    'k' -> {
                        result.add(if (ch.isUpperCase()) 'C' else 'c')
                        i += 1
                        continue
                    }
                }
            }

            result.add(ch)
            i += 1
        }

        // Đồng bộ cụm nguyên âm đôi 'ưo' -> 'ươ' khi có phụ âm/nguyên âm theo sau (vd: truwongr -> trưởng, dduwocj -> được)
        if (!hornCancelled && result.size >= 3) {
            for (idx in 0 until result.size - 2) {
                if (result[idx].lowercaseChar() == 'ư' && result[idx + 1].lowercaseChar() == 'o') {
                    result[idx + 1] = if (result[idx + 1].isUpperCase()) 'Ơ' else 'ơ'
                }
            }
        }

        if (tone != Tone.NONE) {
            val isForbiddenStopTone = hasStopCoda(result) &&
                (tone == Tone.GRAVE || tone == Tone.HOOK || tone == Tone.TILDE)
            if (isForbiddenStopTone) {
                // Âm cuối tắc (-c, -ch, -p, -t, -k) không nhận dấu huyền/hỏi/ngã:
                // Trả lại ký tự phím dấu thô ở cuối từ (vd: được + f -> đượcf)
                val rejectedKey = when (tone) {
                    Tone.GRAVE -> 'f'
                    Tone.HOOK -> 'r'
                    Tone.TILDE -> 'x'
                    else -> null
                }
                if (rejectedKey != null && result.lastOrNull()?.lowercaseChar() != rejectedKey) {
                    result.add(rejectedKey)
                }
            } else {
                applyTone(result, tone, modernOrthography)
            }
        }
        hotPathBuilder.setLength(0)
        for (c in result) hotPathBuilder.append(c)
        return hotPathBuilder.toString()
    }

    // ==================== QUY TẮC ĐẶT DẤU CHUẨN TIẾNG VIỆT ====================
    private fun applyTone(chars: MutableList<Char>, tone: Tone, modern: Boolean) {
        if (tone == Tone.NONE) return
        val vowelIndices = chars.indices.filter { isVietnameseVowel(chars[it]) }
        if (vowelIndices.isEmpty()) return

        // Bổ sung phụ âm cuối -k (teen-code cho -c) vào tập coda để đặt dấu đúng trên âm tiết đóng
        val validCodaChars = setOf('c', 'm', 'n', 'p', 't', 'g', 'h', 'k')
        val targetIndex: Int = when (vowelIndices.size) {
            1 -> vowelIndices[0]
            2 -> {
                val firstV = chars[vowelIndices[0]].lowercaseChar()
                val secondV = chars[vowelIndices[1]].lowercaseChar()
                val isFallingOffglide = secondV == 'u' ||
                    (secondV == 'o' && firstV != 'u') ||
                    (secondV == 'i' && firstV != 'u') ||
                    (secondV == 'y' && firstV != 'u')
                val nextCharAfterVowel = chars.getOrNull(vowelIndices[1] + 1)?.lowercaseChar()
                val trailingIsCoda = nextCharAfterVowel != null &&
                    nextCharAfterVowel.isLetter() &&
                    nextCharAfterVowel in validCodaChars
                val isOpenOnlyDiphthong = secondV == 'a' && (firstV == 'i' || firstV == 'u' || firstV == 'ư')
                val hasCoda = trailingIsCoda && !isFallingOffglide && !isOpenOnlyDiphthong

                if (vowelIndices[0] > 0 && chars[vowelIndices[0] - 1].lowercaseChar() == 'q' && firstV == 'u') {
                    vowelIndices[1]
                } else if (vowelIndices[0] > 0 && chars[vowelIndices[0] - 1].lowercaseChar() == 'g' && firstV == 'i') {
                    vowelIndices[1]
                } else if (hasCoda) {
                    vowelIndices[1]
                } else {
                    val pair = "$firstV$secondV"
                    when {
                        // Từ Nam Bộ / chuẩn tiếng Việt có vần "ia" (dzìa, tía, mía), "ua", "ưa" đặt dấu ở nguyên âm đầu;
                        // riêng "oa", "oe", "uy", "uê" đặt dấu theo chuẩn mới/cũ
                        pair == "oa" || pair == "oe" || pair == "uy" || pair == "uê" ->
                            if (modern) vowelIndices[1] else vowelIndices[0]
                        pair == "iê" || pair == "yê" || pair == "uô" || pair == "ươ" || pair == "ưo" || pair == "uơ" ->
                            vowelIndices[1]
                        else -> vowelIndices[0]
                    }
                }
            }
            else -> {
                val lastVIdx = vowelIndices.last()
                val hasCoda = lastVIdx < chars.lastIndex && chars[lastVIdx + 1].lowercaseChar() in validCodaChars
                if (hasCoda) {
                    lastVIdx
                } else {
                    val lastLower = chars[lastVIdx].lowercaseChar()
                    if (lastLower == 'i' || lastLower == 'y' || lastLower == 'u') {
                        vowelIndices[vowelIndices.size - 2]
                    } else {
                        val modIdx = vowelIndices.firstOrNull { chars[it].lowercaseChar() in "âêôơưă" }
                        modIdx ?: vowelIndices[vowelIndices.size - 2]
                    }
                }
            }
        }
        chars[targetIndex] = addToneToVowel(chars[targetIndex], tone)
    }

    private fun rawKeysFor(text: String): String {
        val sb = StringBuilder()
        var toneKey: Char? = null
        for (ch in text) {
            val isUpper = ch.isUpperCase()
            val lower = ch.lowercaseChar()
            if (lower == 'đ') {
                sb.append(if (isUpper) "DD" else "dd")
                continue
            }
            val base = REVERSE_BASE_VOWEL_MAP[lower]
            val toneIdx = TONE_INDEX_MAP[lower] ?: 0
            if (base != null) {
                val rawBase = when (base) {
                    'ă' -> "aw"
                    'â' -> "aa"
                    'ê' -> "ee"
                    'ô' -> "oo"
                    'ơ' -> "ow"
                    'ư' -> "uw"
                    else -> base.toString()
                }
                val cased = if (isUpper) rawBase.replaceFirstChar { it.uppercaseChar() } else rawBase
                sb.append(cased)
                if (toneIdx > 0) {
                    toneKey = when (toneIdx) {
                        1 -> 's'
                        2 -> 'f'
                        3 -> 'r'
                        4 -> 'x'
                        5 -> 'j'
                        else -> null
                    }
                }
            } else {
                sb.append(ch)
            }
        }
        if (toneKey != null) sb.append(toneKey)
        return sb.toString()
    }

    private val learnedEnglishWhitelist = mutableSetOf<String>()
    private val habitCancelCounts = mutableMapOf<String, Int>()
    private var englishMomentumCount = 0

    fun recordEnglishHabit(rawWord: String) {
        val key = rawWord.lowercase()
        if (key.length < 2) return
        val count = (habitCancelCounts[key] ?: 0) + 1
        habitCancelCounts[key] = count
        if (count >= 3) {
            learnedEnglishWhitelist.add(key)
        }
    }

    fun recordCommittedWord(word: String, wasEnglish: Boolean) {
        if (wasEnglish) {
            englishMomentumCount = (englishMomentumCount + 1).coerceAtMost(5)
        } else if (word.any { it.code > 127 }) {
            englishMomentumCount = 0
        }
    }

    fun isInEnglishMomentum(): Boolean = englishMomentumCount >= 2

    companion object {
        const val MAX_WORD_RING_SIZE = 24

        private val BANKING_PACKAGES = setOf(
            "mobile.acb.com.vn",
            "com.VCB",
            "vn.com.techcombank.bb.app",
            "com.mbmobile",
            "com.vnpay.bidv",
            "com.tpb.mb.gprsandroid",
            "com.vietinbank.ipay",
            "vn.com.sacombank.ewallet",
            "com.vib.myvib2",
            "com.vnpay.vpbankonline",
            "com.ocb.omniextra",
            "com.hdbank.retail.mb",
            "com.eximbank.edigi",
            "com.msb.mbanking",
            "vn.com.seabank.mb1",
            "com.shb.mbanking",
            "com.scb.mobilebanking",
            "com.mservice.momotransfer",
            "vn.com.vng.zalopay",
            "com.vnpay.ewallet",
            "vn.com.vnpt.vnptpay"
        )

        fun isValidElongatedVietnameseWord(word: String): Boolean {
            if (word.length < 4) return false
            val tail = word.last().lowercaseChar()
            if (tail !in "aeiouy") return false
            var runStart = word.lastIndex
            while (runStart > 0 && word[runStart - 1].lowercaseChar() == tail) {
                runStart--
            }
            if (word.length - runStart < 2 || runStart == 0) return false
            return word.substring(0, runStart + 1).any { it.code > 127 }
        }

        private fun hasValidVietnameseOnsetVowel(lowerRaw: String): Boolean {
            if (lowerRaw.length < 2) return true
            return when {
                lowerRaw.startsWith("ngh") -> lowerRaw.length < 4 || lowerRaw[3] in "ei"
                lowerRaw.startsWith("gh") -> lowerRaw.length < 3 || lowerRaw[2] in "ei"
                lowerRaw.startsWith("ng") -> lowerRaw.length < 3 || lowerRaw[2] !in "ei"
                lowerRaw.startsWith("ch") -> true
                lowerRaw.startsWith("c") -> lowerRaw[1] !in "eiy"
                lowerRaw.startsWith("g") -> lowerRaw[1] != 'e'
                else -> true
            }
        }

        private fun hasStopCoda(chars: List<Char>): Boolean {
            val lastVowelIdx = chars.indexOfLast { isVietnameseVowel(it) }
            if (lastVowelIdx < 0 || lastVowelIdx >= chars.lastIndex) return false
            val coda = chars.subList(lastVowelIdx + 1, chars.size)
                .joinToString("") { it.lowercaseChar().toString() }
            return coda == "c" || coda == "ch" || coda == "p" || coda == "t" || coda == "k"
        }

        private val VIETNAMESE_COLLISION_EXCEPTIONS = setOf(
            "this", "these", "there", "those", "most", "must", "chaos",
            "its", "boss", "less", "reset", "has", "his", "bus", "her",
            "see", "can", "man", "son", "con", "max", "mix", "sex", "six", "var"
        )

        private val ENGLISH_AUTO_RESTORE_WORDS = setOf(
            "text", "next", "flex", "fix", "box", "mix", "six", "tax", "wax", "fox", "ox", "ex",
            "more", "does", "life", "care", "user", "users", "test", "tests", "rest", "best", "fast",
            "last", "past", "list", "most", "post", "host", "cost", "lost", "just", "must", "rust",
            "dust", "trust", "first", "worst", "worth", "work", "works", "word", "words", "world",
            "wind", "will", "with", "what", "when", "where", "which", "while", "white", "who", "why",
            "way", "ways", "want", "wants", "wait", "walk", "wall", "warm", "wash", "watch", "wave",
            "wear", "web", "week", "weeks", "well", "went", "were", "west", "wide", "wife", "wild",
            "win", "wine", "wing", "winter", "wire", "wise", "wish", "woman", "women", "wonder",
            "wood", "write", "writer", "wrong", "zero", "zeros", "zone", "zones", "zoom", "zip",
            "zest", "zebra", "free", "fee", "fees", "feel", "feed", "feet", "file", "files", "find",
            "fine", "fire", "firm", "five", "flat", "flow", "focus", "folder", "follow", "font",
            "food", "foot", "force", "form", "format", "found", "four", "frame", "fresh", "friend",
            "from", "front", "full", "func", "function", "fund", "future", "java", "json", "join",
            "job", "jobs", "jump", "june", "july", "judge", "server", "service", "system", "status",
            "string", "stream", "start", "stop", "step", "store", "style", "switch", "search",
            "select", "send", "set", "show", "size", "sort", "source", "space", "split", "state",
            "static", "sync", "tab", "tag", "target", "task", "team", "term", "theme", "then",
            "there", "these", "they", "this", "those", "three", "time", "title", "tool", "tools",
            "true", "type", "update", "upload", "used", "using", "value", "view", "void", "your",
            "android", "gboard", "vnchflex", "macro", "keyboard", "shift", "enter", "delete",
            "english", "vietnamese", "release", "debug", "build", "gradle", "commit", "push", "pull"
        )

        private val ENGLISH_FJZ_PROTECTED_WORDS = setOf(
            "fee", "fees", "feel", "feed", "feet", "fast", "first", "file", "files", "find", "fine", "fire", "firm",
            "five", "flat", "flow", "focus", "folder", "follow", "font", "food", "foot", "force", "form", "format",
            "found", "four", "frame", "free", "fresh", "friend", "from", "front", "full", "func", "function", "fund",
            "future", "zero", "zeros", "zone", "zones", "zoom", "zip", "zest", "zebra", "just", "join", "json", "java",
            "job", "jobs", "jump", "june", "july", "judge"
        )

        private val ENGLISH_W_PROTECTED_WORDS = setOf(
            "water", "want", "wants", "wait", "walk", "wall", "warm", "warn", "wash", "watch", "wave", "way", "ways",
            "wear", "weather", "web", "week", "weeks", "weight", "welcome", "well", "went", "were", "west", "what",
            "when", "where", "which", "while", "white", "who", "whole", "whom", "whose", "why", "wide", "wife", "wild",
            "will", "win", "wind", "window", "windows", "wine", "wing", "winter", "wire", "wise", "wish", "with",
            "within", "without", "woman", "women", "wonder", "wood", "word", "words", "work", "works", "world",
            "worry", "worse", "worst", "worth", "would", "write", "writer", "wrong"
        )

        private val TONE_VOWEL_TABLE: Map<Char, List<Char>> = mapOf(
            // [none, acute, grave, hook, tilde, dot]
            'a' to listOf('a', 'á', 'à', 'ả', 'ã', 'ạ'),
            'ă' to listOf('ă', 'ắ', 'ằ', 'ẳ', 'ẵ', 'ặ'),
            'â' to listOf('â', 'ấ', 'ầ', 'ẩ', 'ẫ', 'ậ'),
            'e' to listOf('e', 'é', 'è', 'ẻ', 'ẽ', 'ẹ'),
            'ê' to listOf('ê', 'ế', 'ề', 'ể', 'ễ', 'ệ'),
            'i' to listOf('i', 'í', 'ì', 'ỉ', 'ĩ', 'ị'),
            'o' to listOf('o', 'ó', 'ò', 'ỏ', 'õ', 'ọ'),
            'ô' to listOf('ô', 'ố', 'ồ', 'ổ', 'ỗ', 'ộ'),
            'ơ' to listOf('ơ', 'ớ', 'ờ', 'ở', 'ỡ', 'ợ'),
            'u' to listOf('u', 'ú', 'ù', 'ủ', 'ũ', 'ụ'),
            'ư' to listOf('ư', 'ứ', 'ừ', 'ử', 'ữ', 'ự'),
            'y' to listOf('y', 'ý', 'ỳ', 'ỷ', 'ỹ', 'ỵ'),
        )

        private val REVERSE_BASE_VOWEL_MAP: Map<Char, Char> = buildMap {
            for ((base, tones) in TONE_VOWEL_TABLE) {
                for (t in tones) put(t, base)
            }
        }

        private val TONE_INDEX_MAP: Map<Char, Int> = buildMap {
            for ((_, tones) in TONE_VOWEL_TABLE) {
                tones.forEachIndexed { idx, t -> put(t, idx) }
            }
        }

        fun isVietnameseVowel(ch: Char): Boolean = REVERSE_BASE_VOWEL_MAP.containsKey(ch.lowercaseChar())

        fun addToneToVowel(ch: Char, tone: Tone): Char {
            val isUpper = ch.isUpperCase()
            val lower = ch.lowercaseChar()
            val base = REVERSE_BASE_VOWEL_MAP[lower] ?: return ch
            val row = TONE_VOWEL_TABLE[base] ?: return ch
            val accented = row.getOrElse(tone.index) { ch }
            return if (isUpper) accented.uppercaseChar() else accented
        }
    }
}
