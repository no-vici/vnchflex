package com.vnchflex.vietkeyboard.ime

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.IBinder
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.vnchflex.vietkeyboard.R
import com.vnchflex.vietkeyboard.engine.VietnameseEngine
import com.vnchflex.vietkeyboard.macro.MacroEngine
import com.vnchflex.vietkeyboard.macro.MacroStore
import com.vnchflex.vietkeyboard.settings.KeyboardPreferences
import com.vnchflex.vietkeyboard.settings.SettingsActivity
import com.vnchflex.vietkeyboard.suggestion.SuggestionEngine

class VietKeyboardService : InputMethodService() {
    private enum class Mode { LETTERS, SYMBOLS1, SYMBOLS2, NUMPAD }
    private enum class ShiftState { LOWER, SHIFTED, CAPS_LOCK }

    private lateinit var prefs: KeyboardPreferences
    private lateinit var vnEngine: VietnameseEngine
    private lateinit var macroEngine: MacroEngine
    private lateinit var macroStore: MacroStore
    private lateinit var suggestionEngine: SuggestionEngine
    private lateinit var onnxCorrector: com.vnchflex.vietkeyboard.engine.OnnxVietnameseCorrector

    private var keyboardView: View? = null
    private var topStripContainer: View? = null
    private var suggestionBar: LinearLayout? = null
    private var canvasView: KeyboardCanvasView? = null
    private var canvasGestureBaseEnd: Int = -1
    private var canvasGestureBeforeText: String = ""

    private var mode = Mode.LETTERS
    private var isVietnameseMode = true
    private val enComposing = StringBuilder()
    private val currentTokenBuffer = StringBuilder()
    private val touchNeighbors = mutableListOf<Char?>()
    private val reusedExtractedTextReq = android.view.inputmethod.ExtractedTextRequest().apply {
        hintMaxChars = 64
        hintMaxLines = 1
    }
    private lateinit var clipboardStore: ClipboardStore
    private var clipboardPanelController: ClipboardPanelController? = null
    private var isClipboardPanelOpen = false
    private var shouldReloadDictionaryOnResume = false
    private var clipboardManager: ClipboardManager? = null
    private var lastCapturedSystemClip: String? = null
    private val clipChangedListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!prefs.enableClipboardHistory) return@OnPrimaryClipChangedListener
        val clip = clipboardManager?.primaryClip ?: return@OnPrimaryClipChangedListener
        if (clip.itemCount > 0) {
            val text = clip.getItemAt(0).coerceToText(this)?.toString().orEmpty()
            if (text.isNotBlank() && text != lastCapturedSystemClip && ::clipboardStore.isInitialized) {
                lastCapturedSystemClip = text
                clipboardStore.addClip(text)
                popupHandler.post {
                    if (isClipboardPanelOpen) clipboardPanelController?.refresh()
                }
            }
        }
    }
    private val learnExecutor: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val hapticExecutor: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val aiToolsExecutor: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val suggestionExecutor: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val glideExecutor: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var suggestionGeneration = 0L
    private var shiftState = ShiftState.LOWER
    private var lastShiftClickTime = 0L
    private var isSpacePressed = false
    private var spaceCommittedByRollover = false
    private var lastCommittedChar: Char? = null
    private var prevCommittedChar: Char? = null
    private var justExpandedMacroBeforeDown = false
    private val inputDecoder: VnchInputDecoder by lazy {
        VnchInputDecoder(
            vnEngine = vnEngine,
            macroEngine = macroEngine,
            suggestionEngine = suggestionEngine,
            prefs = prefs,
            host = object : VnchInputDecoder.Host {
                override fun activeIc() = this@VietKeyboardService.activeIc()
                override fun markOwnIcEdit() = this@VietKeyboardService.markOwnIcEdit()
                override fun isLettersMode() = mode == Mode.LETTERS
                override fun isVietnameseMode() = isVietnameseMode
                override fun isForceRawAsciiForField() = forceRawAsciiForField
                override fun isEditingClipboardItem() = isClipboardPanelOpen && clipboardPanelController?.isEditingItem == true
                override fun isEmojiSearchActive() = emojiPanelController.isSearchActive
                override fun appendEmojiSearchText(text: String) = emojiPanelController.appendSearchText(text)
                override fun backspaceEmojiSearchText() = emojiPanelController.backspaceSearchText()
                override fun confirmEmojiSearch() = emojiPanelController.confirmSearch()
                override fun dismissAltPopupIfShowing() { if (altPopup?.isShowing == true) dismissAltPopup() }
                override fun isShiftActive() = shiftState != ShiftState.LOWER
                override fun consumeShiftIfShifted() {
                    if (shiftState == ShiftState.SHIFTED) {
                        shiftState = ShiftState.LOWER
                        refreshLetterKeyLabels()
                    }
                }
                override fun isSpacePressed() = isSpacePressed
                override fun setSpacePressed(pressed: Boolean) { isSpacePressed = pressed }
                override fun isSpaceCommittedByRollover() = spaceCommittedByRollover
                override fun setSpaceCommittedByRollover(committed: Boolean) { spaceCommittedByRollover = committed }
                override fun isBackspaceRepeating() = backspaceRepeating
                override fun getLastGlideCommittedLength() = lastGlideCommittedLength
                override fun clearLastGlideCommittedLength() { lastGlideCommittedLength = 0 }
                override fun getEnComposing() = enComposing
                override fun getCurrentTokenBuffer() = currentTokenBuffer
                override fun getTouchNeighbors() = touchNeighbors
                override fun getPrevCommittedWord1() = prevCommittedWord1
                override fun getPrevCommittedWord2() = prevCommittedWord2
                override fun recordCommittedWord(word: String, forceImmediate: Boolean) = this@VietKeyboardService.recordCommittedWord(word, forceImmediate)
                override fun isMacroTrigger(c: Char) = this@VietKeyboardService.isMacroTrigger(c)
                override fun tryExpandMacroOnTrigger(c: Char) = this@VietKeyboardService.tryExpandMacroOnTrigger(c)
                override fun trackCommittedChar(c: Char?) = this@VietKeyboardService.trackCommittedChar(c)
                override fun getLastCommittedChar() = lastCommittedChar
                override fun getPrevCommittedChar() = prevCommittedChar
                override fun updateAutoCapitalization(beforeText: String?) = this@VietKeyboardService.updateAutoCapitalization(beforeText)
                override fun updateSuggestions(word: String) = this@VietKeyboardService.updateSuggestions(word)
                override fun scheduleSuggestionsUpdate(word: String) = this@VietKeyboardService.scheduleSuggestionsUpdate(word)
                override fun updateSelectionToolbarState(selected: Boolean) = this@VietKeyboardService.updateSelectionToolbarState(selected)
                override fun syncContextFromEditor() = this@VietKeyboardService.syncContextFromEditor()
                override fun deleteBeforeCursorSmart(ic: android.view.inputmethod.InputConnection, count: Int) = this@VietKeyboardService.deleteBeforeCursorSmart(ic, count)
                override fun replaceBeforeCursorSmart(ic: android.view.inputmethod.InputConnection, backspaces: Int, commitText: String) = this@VietKeyboardService.replaceBeforeCursorSmart(ic, backspaces, commitText)
            }
        )
    }
    private var hasTextSelection = false
    private var aiToolsPopup: PopupWindow? = null
    private var pendingSuggestionRunnable: Runnable? = null
    private var lastOwnIcEditMs = 0L
    private var backspaceRepeating = false
    private var lastGlideCommittedLength = 0
    private var prevCommittedWord2 = ""
    private var prevCommittedWord1 = ""
    private var keyPopup: PopupWindow? = null
    private var keyPopupText: TextView? = null
    private var audioManager: AudioManager? = null
    private var vibrator: android.os.Vibrator? = null
    private val serviceScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate
    )
    private val popupHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingSpaceRehydrateRunnable: Runnable? = null
    private var isHandlingSelectionUpdate = false
    private var cachedSelStart = -1
    private var cachedSelEnd = -1
    private var spaceSwipeExpectedSelEnd = -1
    private var spaceSwipeLastStepMs = 0L
    private var inputSessionGeneration = 0L
    private val macroPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        popupHandler.post {
            // không nuốt lỗi: chỉ update khi đã init + propagate để không mất đồng bộ macro
            if (::macroStore.isInitialized && ::macroEngine.isInitialized) {
                macroEngine.update(macroStore.load())
            }
        }
    }
    private val mainPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        popupHandler.post {
            if (::prefs.isInitialized) {
                syncPreferencesToEngines()
            }
        }
    }
    private var pendingPopupAnchor: View? = null
    private var pendingPopupLabel: String = ""
    private val showPopupRunnable = Runnable {
        val anchor = pendingPopupAnchor
        pendingPopupAnchor = null // clear trên mọi path, không giữ view cũ
        if (anchor != null && anchor.isAttachedToWindow) showKeyPopup(anchor, pendingPopupLabel)
    }

    private var altPopup: PopupWindow? = null
    private var altPopupRow: LinearLayout? = null
    private val altButtons = mutableListOf<TextView>()
    private var altOptions: List<String> = emptyList()
    private var altSelectedIndex = -1
    private var altAnchor: View? = null

    private val suggestionSlots = mutableListOf<TextView>()
    private val suggestionDividers = mutableListOf<View>()
    private var lastSuggestionKey: String? = null

    private var lastAppliedPrefsKey: String? = null

    override fun onCreate() {
        super.onCreate()
        prefs = KeyboardPreferences(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
        vnEngine = VietnameseEngine()
        macroStore = MacroStore(this)
        macroEngine = MacroEngine(macroStore.load())
        getSharedPreferences("viet_keyboard_macros", Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(macroPrefsListener)
        getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(mainPrefsListener)
        suggestionEngine = SuggestionEngine(this)
        onnxCorrector = com.vnchflex.vietkeyboard.engine.OnnxVietnameseCorrector(this).also { it.initAsync() }
        GlideDecoder.initNeuralAsync(this)
        clipboardStore = ClipboardStore(this)
        syncPreferencesToEngines()
        clipboardManager = (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.also { cm ->
            cm.addPrimaryClipChangedListener(clipChangedListener)
        }
    }

    override fun onDestroy() {
        serviceScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        popupHandler.removeCallbacksAndMessages(null)
        getSharedPreferences("viet_keyboard_macros", Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(macroPrefsListener)
        getSharedPreferences(KeyboardPreferences.PREFS_NAME, Context.MODE_PRIVATE)
            .unregisterOnSharedPreferenceChangeListener(mainPrefsListener)
        clipboardManager?.removePrimaryClipChangedListener(clipChangedListener)
        if (::onnxCorrector.isInitialized) onnxCorrector.close()
        vnEngine.close()
        GlideDecoder.closeNeural()
        hapticExecutor.shutdownNow()
        try { hapticExecutor.awaitTermination(250, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        aiToolsExecutor.shutdownNow()
        suggestionExecutor.shutdownNow()
        glideExecutor.shutdownNow()
        learnExecutor.shutdown()
        try {
            learnExecutor.awaitTermination(250, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        if (::suggestionEngine.isInitialized) suggestionEngine.flushPendingSaves()
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val view = layoutInflater.inflate(R.layout.keyboard_view, null)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val density = resources.displayMetrics.density
            val baseHPad = (3 * density).toInt()
            val topPad = (3 * density).toInt()
            val sidePad = (resources.displayMetrics.widthPixels * 0.16f).toInt()
            val finalBottom = when {
                prefs.bottomPaddingDp < 0 -> {
                    if (isGestureNavigation()) {
                        insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
                    } else {
                        0
                    }
                }
                prefs.bottomPaddingDp == 0 -> 0
                else -> {
                    val userBottomPad = (prefs.bottomPaddingDp * density).toInt()
                    val navBottom = if (isGestureNavigation()) {
                        insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.navigationBars()).bottom
                    } else {
                        0
                    }
                    maxOf(userBottomPad, navBottom)
                }
            }
            when (prefs.oneHandedMode) {
                "left" -> v.setPadding(baseHPad, topPad, sidePad, finalBottom)
                "right" -> v.setPadding(sidePad, topPad, baseHPad, finalBottom)
                else -> v.setPadding(baseHPad, topPad, baseHPad, finalBottom)
            }
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
        keyboardView = view
        topStripContainer = view.findViewById(R.id.top_strip_container)
        suggestionBar = view.findViewById(R.id.suggestion_bar)
        val cv = view.findViewById<KeyboardCanvasView>(R.id.keyboard_canvas)
        canvasView = cv
        setupCanvasKeyboard(cv)
        bindClick(R.id.key_strip_diacritics, ::onStripDiacritics)
        bindClick(R.id.btn_toolbar_clipboard, ::onPasteClipboard)
        bindClick(R.id.btn_toolbar_ai_tools, ::onAiToolsClicked)
        bindClick(R.id.btn_toolbar_voice, ::onVoiceTyping)
        bindClick(R.id.btn_toolbar_settings) { openSettingsSection(null) }
        suggestionSlots.clear()
        suggestionDividers.clear()
        lastSuggestionKey = null
        lastAppliedPrefsKey = null
        initSuggestionSlots()
        applyPreferencesToView()
        showMode(Mode.LETTERS)
        return view
    }


    private fun renderGlideCandidates(candidates: List<String>) {
        if (!prefs.showSuggestionStrip || mode != Mode.LETTERS) return
        if (suggestionSlots.isEmpty()) initSuggestionSlots()
        val best = candidates.firstOrNull().orEmpty()
        val variants = candidates.drop(1).take(2)
        val nextWords = if (prefs.nextWordSuggestions && best.isNotEmpty()) {
            suggestionEngine.suggestNextWord(prevWord1 = best, prevWord2 = prevCommittedWord2, limit = 3)
                .filter { nw -> !candidates.any { it.equals(nw, ignoreCase = true) } }
        } else emptyList()

        // Gboard-style post-glide strip: [nextWord0 (or best), variant1 (or nextWord), variant2 (or nextWord)]
        val displayItems = ArrayList<Pair<String, Boolean>>(3) // word to isVariant
        for (v in variants) {
            if (displayItems.size < 2) displayItems.add(v to true)
        }
        for (nw in nextWords) {
            if (displayItems.size < 3) displayItems.add(nw to false)
        }
        if (displayItems.isEmpty() && best.isNotEmpty()) {
            displayItems.add(best to true)
        }

        lastSuggestionKey = "GLIDE:" + displayItems.joinToString("\u0002") { "${it.first}:${it.second}" }
        for (i in 0 until 3) {
            val tv = suggestionSlots[i]
            val item = displayItems.getOrNull(i)
            if (item == null) {
                tv.visibility = View.INVISIBLE
                tv.text = ""
                tv.setOnClickListener(null)
            } else {
                val (word, isVariant) = item
                val cased = if (shiftState == ShiftState.CAPS_LOCK) word.uppercase() else word
                tv.text = cased
                tv.setTextColor(if (!isVariant && i == 0) suggestionAccentColor() else getColor(R.color.key_text))
                tv.setTypeface(null, if (!isVariant && i == 0) Typeface.BOLD else Typeface.NORMAL)
                tv.setOnClickListener {
                    performKeyFeedback(tv)
                    if (isVariant) {
                        replaceLastGlideWordOrAccept(cased)
                    } else {
                        lastGlideCommittedLength = 0
                        acceptSuggestion(cased)
                    }
                }
                tv.visibility = View.VISIBLE
            }
        }
        suggestionDividers.forEachIndexed { idx, div ->
            val leftVisible = suggestionSlots.getOrNull(idx)?.visibility == View.VISIBLE
            val rightVisible = suggestionSlots.getOrNull(idx + 1)?.visibility == View.VISIBLE
            div.visibility = if (leftVisible && rightVisible) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun activeIc(): android.view.inputmethod.InputConnection? {
        if (isClipboardPanelOpen && clipboardPanelController?.isEditingItem == true) {
            return clipboardPanelController?.editInputConnection
        }
        return currentInputConnection
    }

    private fun replaceLastGlideWordOrAccept(word: String) {
        val ic = activeIc() ?: return
        if (lastGlideCommittedLength > 0) {
            ic.beginBatchEdit()
            ic.deleteSurroundingText(lastGlideCommittedLength, 0)
            val newCommitted = "$word "
            ic.commitText(newCommitted, 1)
            ic.endBatchEdit()
            lastGlideCommittedLength = newCommitted.length
            recordCommittedWord(word)
            updateAutoCapitalization()
            updateSuggestions("")
            return
        }
        acceptSuggestion(word)
    }

    private fun isGestureNavigation(): Boolean {
        val resId = resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
        return if (resId > 0) resources.getInteger(resId) == 2 else false
    }

    override fun onWindowShown() {
        super.onWindowShown()
        if (prefs.enableClipboardHistory) {
            captureCurrentClipboard()
            popupHandler.postDelayed({ captureCurrentClipboard() }, 150L)
        }
    }

    override fun onWindowHidden() {
        if (isClipboardPanelOpen) {
            closeClipboardPanel()
        }
        dismissKeyPopup()
        dismissAltPopup()
        dismissAiToolsPopup()
        emojiPanelController.dismiss()
        super.onWindowHidden()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (prefs.enableClipboardHistory) {
            popupHandler.postDelayed({ captureCurrentClipboard() }, 120L)
        }
        if (shouldReloadDictionaryOnResume) {
            shouldReloadDictionaryOnResume = false
            if (::suggestionEngine.isInitialized) {
                learnExecutor.execute { suggestionEngine.reloadFromStore() }
            }
            if (::onnxCorrector.isInitialized) {
                onnxCorrector.reload()
            }
        }
        syncPreferencesToEngines()
        applyPreferencesToView()
        showMode(if (isNumericInputType(info)) Mode.NUMPAD else Mode.LETTERS)
        updateAutoCapitalization()
        updateSuggestions(vnEngine.composingText)
        // Android 10+: đọc clipboard khi keyboard vừa mở + được hệ thống cấp quyền (không đọc khi nền)
        if (prefs.enableClipboardHistory) captureCurrentClipboard()
    }

    private val safeIc by lazy { SafeInputConnection(this) }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        safeIc.resetOnStartInput(attribute?.initialSelStart ?: -1, attribute?.initialSelEnd ?: -1)
        inputSessionGeneration++
        backspaceRepeating = false
        pendingSpaceRehydrateRunnable?.let { popupHandler.removeCallbacks(it) }
        pendingSpaceRehydrateRunnable = null
        spaceSwipeExpectedSelEnd = -1
        spaceSwipeLastStepMs = 0L
        if (!restarting) {
            vnEngine.clearRing()
        }
        forceRawAsciiForField = shouldForceRawAsciiInput(attribute)
        noSuggestionsForField = shouldDisableSuggestions(attribute)
        noAutoCapitalizationForField = shouldDisableAutoCapitalization(attribute)
        if (isInputViewShown) {
            showMode(if (isNumericInputType(attribute)) Mode.NUMPAD else Mode.LETTERS)
        }
        currentTargetPackage = attribute?.packageName.orEmpty()
        val nonComposingList = prefs.nonComposingPackages
        vnEngine.stripAccentsOnCommit = false
        vnEngine.configureForTargetPackage(
            packageName = currentTargetPackage,
            customPackages = nonComposingList,
            useKeyDeleteForBanking = prefs.bankingNoDeleteMode
        )
        currentTokenBuffer.clear()
        touchNeighbors.clear()
        enComposing.clear()
        lastGlideCommittedLength = 0
        inputDecoder.justExpandedMacroWithSpace = false
        inputDecoder.lastAutoCorrection = null
        val initStart = attribute?.initialSelStart ?: -1
        val initEnd = attribute?.initialSelEnd ?: -1
        cachedSelStart = if (initStart >= 0) initStart else -1
        cachedSelEnd = if (initEnd >= 0) initEnd else -1
        updateSelectionToolbarState(initStart >= 0 && initEnd >= 0 && initStart != initEnd)
        trackCommittedChar(null)
        syncPreferencesToEngines()
        vnEngine.reset()
        updateSuggestions("")
        showMode(if (isNumericInputType(attribute)) Mode.NUMPAD else Mode.LETTERS)
    }

    private fun isTelegramPackage(pkg: String?): Boolean {
        val p = pkg?.lowercase() ?: return false
        return p == "org.telegram.messenger" || p == "org.telegram.messenger.web" || p == "org.thunderdog.challegram" || p.startsWith("org.telegram.")
    }

    private fun syncPreferencesToEngines() {
        macroEngine.update(macroStore.load())
        vnEngine.freeTonePlacement = prefs.freeTonePlacement
        vnEngine.modernOrthography = prefs.modernOrthography
        vnEngine.quickTelex = prefs.quickTelex
        vnEngine.relaxedCoda = prefs.relaxedCoda
        vnEngine.southernDialectAndGenZ = prefs.southernDialectAndGenZ
        vnEngine.typeWToUMode = prefs.typeWToUMode
        vnEngine.autoRestoreEnglish = prefs.autoRestoreEnglish
        vnEngine.developerMode = prefs.developerMode
        vnEngine.userWhitelist = prefs.englishWhitelist
        vnEngine.syncNativeOptions()
        if (::suggestionEngine.isInitialized) {
            suggestionEngine.modernOrthography = prefs.modernOrthography
        }
        if (::onnxCorrector.isInitialized) {
            onnxCorrector.modernOrthography = prefs.modernOrthography
        }
    }

    /** v1.6 Material You: accent suggestion; giữ Gboard palette, chỉ accent dynamic khi material_you. */
    private fun suggestionAccentColor(): Int {
        return if (prefs.themeMode == "material_you") {
            materialAccentOrNull() ?: getColor(R.color.suggestion_primary)
        } else getColor(R.color.suggestion_primary)
    }

    /** v1.6 Material You: chỉ accent động, giữ Gboard palette cho keys. null -> accent Gboard mặc định. */
    private fun materialAccentOrNull(): Int? {
        return try {
            com.google.android.material.color.MaterialColors.getColor(
                this,
                com.google.android.material.R.attr.colorPrimary,
                0xFF1A73E8.toInt()
            )
        } catch (_: Throwable) { null }
    }

    private fun applyPreferencesToView() {
        val root = keyboardView ?: return
        // gboard_dark luôn tối; material_you theo trạng thái ngày/đêm của hệ thống (không phải Dynamic Color đầy đủ).
        val systemDark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val prefsKey = listOf(
            prefs.showNumberRow, prefs.showSuggestionStrip, prefs.showLanguageSwitchKey,
            prefs.showStripDiacriticsButton, prefs.enableVoiceTyping,
            prefs.themeMode, prefs.keyBorders, prefs.oneHandedMode, prefs.splitKeyboardMode, prefs.customBgImagePath, prefs.customBgDimPercent, prefs.keyboardHeight, prefs.dotKeySymbol, prefs.bottomPaddingDp,
            prefs.longPressForSymbols, prefs.enableGlideTyping, prefs.showGestureTrail,
            prefs.glideSensitivityDp, prefs.langSwitchKeyIcon,
            prefs.longPressDelayMs, prefs.enableGestureCursorControl,
            prefs.enableGestureDelete, prefs.popupOnKeypress,
            isVietnameseMode, shiftState.name, systemDark
        ).joinToString("|")
        if (prefsKey == lastAppliedPrefsKey) return
        lastAppliedPrefsKey = prefsKey

        topStripContainer?.visibility = if (prefs.showSuggestionStrip) View.VISIBLE else View.GONE
        canvasView?.setCustomBackground(prefs.customBgImagePath, prefs.customBgDimPercent)
        canvasView?.splitMode = prefs.splitKeyboardMode
        root.findViewById<View>(R.id.key_strip_diacritics)?.visibility =
            if (prefs.showStripDiacriticsButton) View.VISIBLE else View.GONE
        root.findViewById<View>(R.id.btn_toolbar_voice)?.visibility =
            if (prefs.enableVoiceTyping) View.VISIBLE else View.GONE

        val switchIconRes = when (prefs.langSwitchKeyIcon) {
            "ev" -> if (isVietnameseMode) R.drawable.ic_lang_v else R.drawable.ic_lang_e
            "globe" -> R.drawable.ic_lang_globe
            "vncharkey_logo" -> if (isVietnameseMode) R.drawable.ic_lang_vncharkey_logo else R.drawable.ic_lang_vncharkey_e
            else -> if (isVietnameseMode) R.drawable.ic_lang_vnchflex_logo else R.drawable.ic_lang_vnchflex_en
        }
        val spaceLabel = if (isVietnameseMode) getString(R.string.key_space) else "English"
        val isDark = prefs.themeMode == "gboard_dark" || (prefs.themeMode == "material_you" && systemDark)
        val showBorders = prefs.keyBorders
        root.setBackgroundColor(getColor(if (isDark) R.color.keyboard_bg_dark else R.color.keyboard_bg))

        val density = resources.displayMetrics.density
        val sidePad = (resources.displayMetrics.widthPixels * 0.16f).toInt()
        val baseHPad = (3 * density).toInt()
        val topPad = (3 * density).toInt()
        val bottomPad = root.paddingBottom
        when (prefs.oneHandedMode) {
            "left" -> root.setPadding(baseHPad, topPad, sidePad, bottomPad)
            "right" -> root.setPadding(sidePad, topPad, baseHPad, bottomPad)
            else -> root.setPadding(baseHPad, topPad, baseHPad, bottomPad)
        }
        androidx.core.view.ViewCompat.requestApplyInsets(root)
        val scale = prefs.keyHeightScale()

        canvasView?.let { cv ->
            cv.dynamicAccentColor = if (prefs.themeMode == "material_you") materialAccentOrNull() else null
            cv.showNumberRow = prefs.showNumberRow
            cv.showLanguageSwitchKey = prefs.showLanguageSwitchKey
            cv.longPressForSymbols = prefs.longPressForSymbols
            cv.isDarkTheme = isDark
            cv.showKeyBorders = showBorders
            cv.isShifted = (shiftState == ShiftState.SHIFTED)
            cv.isCapsLock = (shiftState == ShiftState.CAPS_LOCK)
            cv.isVietnameseMode = isVietnameseMode
            cv.spaceLabel = spaceLabel
            cv.keyHeightScale = scale
            // keyboardHeight="auto": reset/re-layout
            cv.dotKeySymbol = prefs.dotKeySymbol
            cv.longPressDelayMs = prefs.longPressDelayMs.toLong()
            cv.enableGlideTyping = prefs.enableGlideTyping
            cv.showGestureTrail = prefs.showGestureTrail
            cv.glideThresholdDp = prefs.glideSensitivityDp
            cv.enableGestureCursor = prefs.enableGestureCursorControl
            cv.enableGestureDelete = prefs.enableGestureDelete
            cv.popupOnKeypress = prefs.popupOnKeypress
            cv.langSwitchIconRes = switchIconRes
            cv.syncStateAndInvalidate()
        }
        showMode(mode)
    }

    private fun setupCanvasKeyboard(cv: KeyboardCanvasView) {
        cv.onHaptic = { isLong -> performKeyFeedback(cv, isLongPress = isLong) }
        cv.onLetterDown = { ch ->
            justExpandedMacroBeforeDown = inputDecoder.justExpandedMacroWithSpace
            // v1.6 touchNeighbors: nối cv.lastTouchNeighbor (keyboard) vào suggestion touch-neighbor
            touchNeighbors.add(cv.lastTouchNeighbor)
            inputDecoder.onTouchChar(TouchKeyEvent(ch, cv.lastTouchNormX, cv.lastTouchNormY, cv.lastTouchNeighbor))
            if (shiftState == ShiftState.SHIFTED) {
                shiftState = ShiftState.LOWER
                refreshLetterKeyLabels()
            }
        }
        cv.onUndoDownLetter = { undoDownLetterCommit() }
        cv.onSecondaryCommit = { sec -> onSecondarySymbol(sec) }
        cv.onDigitOrSymbol = { txt ->
            if (txt.length == 1 && txt[0] in ".,;:!?") {
                onPunctuation(txt[0])
            } else {
                onDigitOrSymbol(txt)
            }
        }
        cv.onShiftClick = { onShiftPressed() }
        cv.onBackspaceDown = { isRepeat ->
            val previous = backspaceRepeating
            backspaceRepeating = isRepeat
            try {
                onBackspace()
            } finally {
                backspaceRepeating = previous
            }
        }
        cv.onBackspaceRepeatEnd = {
            backspaceRepeating = false // redesign: chắc chắn clear repeat state khi kết thúc
            resyncAfterBackspaceRepeat()
            updateAutoCapitalization()
            updateSuggestions(vnEngine.composingText)
        }
        cv.onBackspaceGestureSelect = { wordsCount, isFirst ->
            val ic = activeIc()
            if (ic != null) {
                if (isFirst) {
                    markOwnIcEdit()
                    vnEngine.commit(ic)
                    val extracted = ic.getExtractedText(reusedExtractedTextReq, 0)
                    if (extracted != null && extracted.selectionEnd >= 0) {
                        canvasGestureBaseEnd = extracted.selectionEnd
                        canvasGestureBeforeText = ic.getTextBeforeCursor(512, 0)?.toString().orEmpty()
                    } else {
                        canvasGestureBaseEnd = -1
                        deleteWordBeforeCursor()
                    }
                }
                if (canvasGestureBaseEnd >= 0) {
                    var idx = canvasGestureBeforeText.length
                    var rem = wordsCount
                    while (rem > 0 && idx > 0) {
                        while (idx > 0 && canvasGestureBeforeText[idx - 1].isWhitespace()) idx--
                        while (idx > 0 && !canvasGestureBeforeText[idx - 1].isWhitespace()) idx--
                        rem--
                    }
                    val delLen = canvasGestureBeforeText.length - idx
                    val selStart = (canvasGestureBaseEnd - delLen).coerceAtLeast(0)
                    markOwnIcEdit()
                    ic.setSelection(selStart, canvasGestureBaseEnd)
                }
            }
        }
        cv.onBackspaceGestureFinish = { wordsCount, cancelled ->
            val ic = activeIc()
            if (ic != null && canvasGestureBaseEnd >= 0) {
                if (!cancelled && wordsCount > 0) {
                    markOwnIcEdit()
                    ic.commitText("", 1)
                    currentTokenBuffer.clear()
        touchNeighbors.clear()
                    inputDecoder.justExpandedMacroWithSpace = false
                    updateAutoCapitalization()
                    updateSuggestions("")
                } else {
                    markOwnIcEdit()
                    ic.setSelection(canvasGestureBaseEnd, canvasGestureBaseEnd)
                }
            }
            canvasGestureBaseEnd = -1
        }
        cv.onSpaceDown = { onSpacePressed() }
        cv.onUndoDownSpace = { undoDownSpaceCommit() }
        cv.onSpaceCursorMove = { delta -> moveCursor(delta) }
        cv.onSpaceLongPress = { showImePicker() }
        cv.onCommaDown = { onPunctuation(',') }
        cv.onCommaLongPress = { _ -> showEmojiPickerPopup(cv) }
        cv.onDotDown = { onPunctuation(prefs.dotKeySymbol.firstOrNull() ?: '.') }
        cv.onUndoDownPunctuation = { ch -> undoDownPunctuationCommit(ch) }
        cv.onSwitchLanguage = { switchKeyboard() }
        cv.onEnterClick = { onEnter() }
        cv.onGlideStart = {
            dismissKeyPopup()
            dismissAltPopup()
            activeIc()?.let { ic ->
                if (vnEngine.isComposing) {
                    vnEngine.undoLastChar(ic)
                } else if (!isVietnameseMode && enComposing.isNotEmpty()) {
                    enComposing.deleteCharAt(enComposing.length - 1)
                    ic.deleteSurroundingText(1, 0)
                } else if (currentTokenBuffer.isNotEmpty()) {
                    ic.deleteSurroundingText(1, 0)
                }
                if (currentTokenBuffer.isNotEmpty()) {
                    currentTokenBuffer.deleteCharAt(currentTokenBuffer.length - 1)
                }
            }
        }
        cv.onGlideCompleteWithPoints = { swipedKeys, normPts ->
            dismissKeyPopup()
            val ic = activeIc()
            if (ic != null && mode == Mode.LETTERS) {
                vnEngine.commit(ic)
                // v1.5 #5: GlideDecoder (kể cả ONNX predictNeuralSequence + DTW ~6k từ) chạy nền,
                // chỉ commit + render về main. Chống khựng khi vuốt xong.
                val prevWord1 = prevCommittedWord1
                val prevWord2 = prevCommittedWord2
                val isVn = isVietnameseMode
                if (!glideExecutor.isShutdown) {
                    glideExecutor.execute {
                        val candidates = try {
                            GlideDecoder.decode(
                                swipedKeys = swipedKeys,
                                suggestionEngine = suggestionEngine,
                                prevWord1 = prevWord1,
                                prevWord2 = prevWord2,
                                limit = 3,
                                isVietnameseMode = isVn,
                                normalizedPoints = normPts
                            )
                        } catch (_: Throwable) { emptyList() }
                        popupHandler.post {
                            if (mode != Mode.LETTERS) return@post
                            val curIc = activeIc() ?: return@post
                            val best = candidates.firstOrNull()
                            if (best != null) {
                                val out = if (shiftState != ShiftState.LOWER) {
                                    best.replaceFirstChar { it.uppercaseChar() }
                                } else best
                                val committedText = "$out "
                                curIc.commitText(committedText, 1)
                                lastGlideCommittedLength = committedText.length
                                recordCommittedWord(out)
                                if (shiftState == ShiftState.SHIFTED) {
                                    shiftState = ShiftState.LOWER
                                    refreshLetterKeyLabels()
                                }
                                updateAutoCapitalization()
                                renderGlideCandidates(candidates)
                            }
                        }
                    }
                }
            }
        }
    }


    private fun refreshLetterKeyLabels() {
        canvasView?.let { cv ->
            cv.isShifted = (shiftState == ShiftState.SHIFTED)
            cv.isCapsLock = (shiftState == ShiftState.CAPS_LOCK)
            cv.syncStateAndInvalidate()
        }
    }

    private fun onShiftPressed() {
        val now = System.currentTimeMillis()
        shiftState = when (shiftState) {
            ShiftState.LOWER -> ShiftState.SHIFTED
            ShiftState.SHIFTED -> if (now - lastShiftClickTime < 400L) ShiftState.CAPS_LOCK else ShiftState.LOWER
            ShiftState.CAPS_LOCK -> ShiftState.LOWER
        }
        lastShiftClickTime = now
        refreshLetterKeyLabels()
    }

    private fun updateAutoCapitalization(beforeText: String? = null) {
        if (!prefs.autoCapitalization || shiftState == ShiftState.CAPS_LOCK) return
        // Tôn trọng EditorInfo của field (browser search, URI, email, filter, no-suggestions, non-text, no-cap):
        if (noAutoCapitalizationForField || forceRawAsciiForField) return
        val shouldCap = if (beforeText != null) {
            val trimmed = beforeText.trimEnd()
            beforeText.isEmpty() || trimmed.endsWith(".") || trimmed.endsWith("!") || trimmed.endsWith("?") || trimmed.endsWith("\n")
        } else {
            lastCommittedChar == null || lastCommittedChar == '\n' ||
                (lastCommittedChar == ' ' && (prevCommittedChar == '.' || prevCommittedChar == '!' || prevCommittedChar == '?'))
        }
        val newShift = if (shouldCap) ShiftState.SHIFTED else ShiftState.LOWER
        if (shiftState != newShift) {
            shiftState = newShift
            refreshLetterKeyLabels()
        }
    }

    private fun bindClick(id: Int, action: () -> Unit) {
        keyboardView?.findViewById<View>(id)?.setOnClickListener { view ->
            performKeyFeedback(view)
            action()
        }
    }

    private fun bindRepeat(id: Int, action: () -> Unit) {
        val view = keyboardView?.findViewById<View>(id) ?: return
        var startX = 0f
        var didSwipeDelete = false
        var repeating = false
        var gestureBaseEnd = -1
        var gestureBeforeText = ""
        var currentSelectedWords = 0
        val repeatHandler = android.os.Handler(android.os.Looper.getMainLooper())
        lateinit var repeatRunnable: Runnable
        repeatRunnable = object : Runnable {
            override fun run() {
                if (didSwipeDelete) return
                repeating = true
                backspaceRepeating = true
                action()
                repeatHandler.postDelayed(this, 50L)
            }
        }

        fun wordDeleteLength(before: String, wordCount: Int): Int {
            if (wordCount <= 0 || before.isEmpty()) return 0
            var idx = before.length
            var remaining = wordCount
            while (remaining > 0 && idx > 0) {
                while (idx > 0 && before[idx - 1].isWhitespace()) idx--
                while (idx > 0 && !before[idx - 1].isWhitespace()) idx--
                remaining--
            }
            return before.length - idx
        }

        view.setOnClickListener(null)
        view.setOnLongClickListener(null)
        view.setOnTouchListener { _, event ->
            val density = resources.displayMetrics.density
            val swipeStartPx = 24f * density
            val stepPerWordPx = 36f * density
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    didSwipeDelete = false
                    repeating = false
                    backspaceRepeating = false
                    gestureBaseEnd = -1
                    gestureBeforeText = ""
                    currentSelectedWords = 0
                    performKeyFeedback(view)
                    action()
                    repeatHandler.removeCallbacks(repeatRunnable)
                    repeatHandler.postDelayed(repeatRunnable, 400L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!prefs.enableGestureDelete) return@setOnTouchListener true
                    val dragLeftPx = startX - event.x
                    if (!didSwipeDelete && dragLeftPx > swipeStartPx) {
                        didSwipeDelete = true
                        backspaceRepeating = false
                        repeatHandler.removeCallbacks(repeatRunnable)
                        performKeyFeedback(view, isLongPress = true)
                        val ic = currentInputConnection
                        if (ic != null) {
                            markOwnIcEdit()
                            vnEngine.commit(ic)
                            val extracted = ic.getExtractedText(reusedExtractedTextReq, 0)
                            if (extracted != null && extracted.selectionEnd >= 0) {
                                gestureBaseEnd = extracted.selectionEnd
                                gestureBeforeText = ic.getTextBeforeCursor(512, 0)?.toString().orEmpty()
                            } else {
                                deleteWordBeforeCursor()
                            }
                        }
                    }
                    if (didSwipeDelete && gestureBaseEnd >= 0) {
                        val extraPx = (dragLeftPx - swipeStartPx).coerceAtLeast(0f)
                        val targetWords = if (dragLeftPx <= swipeStartPx * 0.5f) {
                            0
                        } else {
                            1 + (extraPx / stepPerWordPx).toInt()
                        }
                        if (targetWords != currentSelectedWords) {
                            currentSelectedWords = targetWords
                            val delLen = wordDeleteLength(gestureBeforeText, targetWords)
                            val selStart = (gestureBaseEnd - delLen).coerceAtLeast(0)
                            markOwnIcEdit()
                            currentInputConnection?.setSelection(selStart, gestureBaseEnd)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    repeatHandler.removeCallbacks(repeatRunnable)
                    if (didSwipeDelete && gestureBaseEnd >= 0) {
                        val ic = currentInputConnection
                        if (ic != null && currentSelectedWords > 0) {
                            markOwnIcEdit()
                            ic.commitText("", 1)
                            currentTokenBuffer.clear()
        touchNeighbors.clear()
                            inputDecoder.justExpandedMacroWithSpace = false
                            updateAutoCapitalization()
                            updateSuggestions("")
                        } else if (ic != null) {
                            markOwnIcEdit()
                            ic.setSelection(gestureBaseEnd, gestureBaseEnd)
                        }
                        didSwipeDelete = false
                        gestureBaseEnd = -1
                        return@setOnTouchListener true
                    }
                    if (backspaceRepeating) {
                        backspaceRepeating = false
                        resyncAfterBackspaceRepeat()
                        updateAutoCapitalization()
                        updateSuggestions(vnEngine.composingText)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    repeatHandler.removeCallbacks(repeatRunnable)
                    if (didSwipeDelete && gestureBaseEnd >= 0) {
                        markOwnIcEdit()
                        currentInputConnection?.setSelection(gestureBaseEnd, gestureBaseEnd)
                    }
                    didSwipeDelete = false
                    gestureBaseEnd = -1
                    backspaceRepeating = false
                    true
                }
            }
            true
        }
    }

    private fun showMode(newMode: Mode) {
        mode = newMode
        canvasView?.visibility = View.VISIBLE
        canvasView?.page = when (newMode) {
            Mode.LETTERS -> KeyboardCanvasView.Page.LETTERS
            Mode.SYMBOLS1 -> KeyboardCanvasView.Page.SYMBOLS1
            Mode.SYMBOLS2 -> KeyboardCanvasView.Page.SYMBOLS2
            Mode.NUMPAD -> KeyboardCanvasView.Page.NUMPAD
        }
    }

    private fun isNumericInputType(info: EditorInfo?): Boolean {
        info ?: return false
        val klass = info.inputType and android.text.InputType.TYPE_MASK_CLASS
        return klass == android.text.InputType.TYPE_CLASS_NUMBER ||
            klass == android.text.InputType.TYPE_CLASS_PHONE ||
            klass == android.text.InputType.TYPE_CLASS_DATETIME
    }

    private fun tryExpandMacroOnTrigger(c: Char): Boolean {
        if (!prefs.macroEnabled || !isMacroTrigger(c)) return false
        val ic = activeIc() ?: return false
        markOwnIcEdit()
        val finishedWord = if (isVietnameseMode) vnEngine.composingText else enComposing.toString()
        val tokenForMacro = if (currentTokenBuffer.isNotEmpty()) currentTokenBuffer.toString() else finishedWord
        val composingLen = if (isVietnameseMode) finishedWord.length else 0
        if (tokenForMacro.isEmpty()) return false
        if (!macroEngine.tryExpand(
                ic, c,
                beforeCursor = tokenForMacro,
                composingLength = composingLen,
                displayToken = finishedWord,
                useKeyEventDelete = (vnEngine.renderMode == VietnameseEngine.RenderMode.COMMITTED_KEY_DELETE || vnEngine.renderMode == VietnameseEngine.RenderMode.COMMITTED_KEY_DELAYED)
            )
        ) {
            return false
        }
        currentTokenBuffer.clear()
        touchNeighbors.clear()
        enComposing.clear()
        if (finishedWord.isNotEmpty()) recordCommittedWord(finishedWord)
        if (isVietnameseMode) vnEngine.reset()
        inputDecoder.justExpandedMacroWithSpace = (c == ' ')
        inputDecoder.lastAutoCorrection = null
        trackCommittedChar(c)
        updateAutoCapitalization()
        scheduleSuggestionsUpdate("")
        return true
    }

    private fun onDigitOrSymbol(text: String) = inputDecoder.onDigitOrSymbol(text)

    private fun onSecondarySymbol(symbol: String) = inputDecoder.onSecondarySymbol(symbol)

    private fun trackCommittedChar(c: Char?) {
        if (c == null) {
            prevCommittedChar = null
            lastCommittedChar = null
        } else {
            prevCommittedChar = lastCommittedChar
            lastCommittedChar = c
        }
    }

    private fun scheduleSuggestionsUpdate(word: String) {
        pendingSuggestionRunnable?.let { popupHandler.removeCallbacks(it) }
        val runnable = Runnable { updateSuggestions(word) }
        pendingSuggestionRunnable = runnable
        popupHandler.postDelayed(runnable, 25L)
    }

    private fun onSpacePressed(): Boolean = inputDecoder.onSpacePressed()

    private fun onPunctuation(c: Char) = inputDecoder.onPunctuation(c)

    private fun onChar(c: Char) = inputDecoder.onChar(c)

    private fun commitRaw(text: String) = inputDecoder.commitRaw(text)

    private fun resyncAfterBackspaceRepeat() = inputDecoder.resyncAfterBackspaceRepeat()

    private fun onBackspace() = inputDecoder.onBackspace()

    private fun deleteBeforeCursorSmart(ic: android.view.inputmethod.InputConnection, count: Int) {
        if (count <= 0) return
        if (vnEngine.renderMode == VietnameseEngine.RenderMode.COMMITTED_KEY_DELETE || vnEngine.renderMode == VietnameseEngine.RenderMode.COMMITTED_KEY_DELAYED) {
            repeat(count) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
        } else {
            ic.deleteSurroundingText(count, 0)
        }
    }

    private fun replaceBeforeCursorSmart(ic: android.view.inputmethod.InputConnection, backspaces: Int, commitText: String) {
        if (vnEngine.renderMode == VietnameseEngine.RenderMode.COMMITTED_KEY_DELETE || vnEngine.renderMode == VietnameseEngine.RenderMode.COMMITTED_KEY_DELAYED) {
            for (i in 0 until backspaces) {
                popupHandler.postDelayed({
                    if (activeIc() === ic) {
                        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                    }
                }, i * 12L)
            }
            if (commitText.isNotEmpty()) {
                val delay = if (backspaces > 0) backspaces * 12L + 15L else 0L
                popupHandler.postDelayed({
                    if (activeIc() === ic) {
                        ic.commitText(commitText, 1)
                    }
                }, delay)
            }
        } else {
            if (backspaces > 0) ic.deleteSurroundingText(backspaces, 0)
            if (commitText.isNotEmpty()) ic.commitText(commitText, 1)
        }
    }

    private fun moveCursor(steps: Int) {
        if (steps == 0) return
        // clamp magnitude để tránh steps cực lớn/fragile (fallback KeyEvent đã coerceAtMost(8))
        val steps = steps.coerceIn(-8, 8)
        val ic = activeIc() ?: return
        pendingSpaceRehydrateRunnable?.let { popupHandler.removeCallbacks(it) }
        if (isVietnameseMode && vnEngine.isComposing) {
            vnEngine.commit(ic)
        }
        val now = System.currentTimeMillis()
        var movedBySetSelection = false
        if (cachedSelEnd >= 0 || spaceSwipeExpectedSelEnd >= 0) {
            val extracted = ic.getExtractedText(reusedExtractedTextReq, 0)
            val baseEnd = if (spaceSwipeExpectedSelEnd >= 0 && now - spaceSwipeLastStepMs < 350L) {
                spaceSwipeExpectedSelEnd
            } else if (extracted != null && extracted.selectionEnd >= 0) {
                extracted.selectionEnd
            } else {
                cachedSelEnd
            }
            // Không dùng extracted.text.length làm maxLen: khi hintMaxChars>0, text bị cắt ngắn
            // (mà selectionEnd vẫn là vị trí tuyệt đối trong toàn văn bản).
            // Android tự clamp setSelection trong nội bộ; chỉ đảm bảo targetPos >= 0 phía mình.
            val targetPos = (baseEnd + steps).coerceAtLeast(0)
            if (targetPos != baseEnd) {
                markOwnIcEdit()
                if (ic.setSelection(targetPos, targetPos)) {
                    movedBySetSelection = true
                    spaceSwipeExpectedSelEnd = targetPos
                    spaceSwipeLastStepMs = now
                    cachedSelStart = targetPos
                    cachedSelEnd = targetPos
                }
            } else {
                movedBySetSelection = true
                spaceSwipeExpectedSelEnd = targetPos
                spaceSwipeLastStepMs = now
            }
        }
        if (!movedBySetSelection) {
            spaceSwipeExpectedSelEnd = -1
            markOwnIcEdit()
            val keyCode = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            val count = kotlin.math.abs(steps).coerceAtMost(8)
            ic.beginBatchEdit()
            try {
                repeat(count) {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                }
            } finally {
                ic.endBatchEdit()
            }
        }

        if (isVietnameseMode && vnEngine.allowRehydrate) {
            pendingSpaceRehydrateRunnable?.let { popupHandler.removeCallbacks(it) }
            val expectedGen = inputSessionGeneration
            val runnable = Runnable {
                if (inputSessionGeneration != expectedGen) return@Runnable
                val targetIc = activeIc() ?: return@Runnable
                if (vnEngine.isComposing) return@Runnable
                val before = targetIc.getTextBeforeCursor(64, 0)?.toString().orEmpty()
                val after = targetIc.getTextAfterCursor(64, 0)?.toString().orEmpty()
                val beforeWord = before.takeLastWhile { it.isLetter() }
                val afterWord = after.takeWhile { it.isLetter() }
                val fullWord = beforeWord + afterWord
                if (fullWord.isNotEmpty() && beforeWord.isNotEmpty()) {
                    if (vnEngine.rehydrateFromRing(fullWord, targetIc, beforeWord.length, afterWord.length)) {
                        scheduleSuggestionsUpdate(fullWord)
                    }
                }
            }
            pendingSpaceRehydrateRunnable = runnable
            popupHandler.postDelayed(runnable, 200L)
        }
    }

    private fun alternatesForLetter(base: String): List<String> {
        val b = base.lowercase()
        val sec = secondarySymbolForLetter(b)
        val list = mutableListOf<String>()
        if (sec != null) list.add(sec)
        val extras = when (b) {
            "a" -> listOf("á", "à", "ả", "ã", "ạ", "ă", "â")
            "e" -> listOf("é", "è", "ẻ", "ẽ", "ẹ", "ê")
            "i" -> listOf("í", "ì", "ỉ", "ĩ", "ị")
            "o" -> listOf("ó", "ò", "ỏ", "õ", "ọ", "ô", "ơ")
            "u" -> listOf("ú", "ù", "ủ", "ũ", "ụ", "ư")
            "y" -> listOf("ý", "ỳ", "ỷ", "ỹ", "ỵ")
            "d" -> listOf("đ")
            "c" -> listOf("ç")
            "n" -> listOf("ñ")
            "s" -> listOf("ß")
            else -> emptyList()
        }
        for (e in extras) {
            val cased = if (shiftState != ShiftState.LOWER) e.uppercase() else e
            if (cased != sec && cased.lowercase() != b) list.add(cased)
        }
        return list.distinct()
    }

    private fun showAlternatesPopup(anchor: View, options: List<String>) {
        dismissKeyPopup()
        altOptions = options
        altSelectedIndex = 0
        altAnchor = anchor

        val row = altPopupRow ?: LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundResource(R.drawable.popup_bg)
            elevation = 10f
            val p = (4 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
            altPopupRow = this
        }
        row.removeAllViews()
        altButtons.clear()

        val padH = (12 * resources.displayMetrics.density).toInt()
        val padV = (8 * resources.displayMetrics.density).toInt()
        options.forEachIndexed { idx, opt ->
            val tv = TextView(this).apply {
                text = opt
                textSize = 20f
                gravity = Gravity.CENTER
                minWidth = (36 * resources.displayMetrics.density).toInt()
                setPadding(padH, padV, padH, padV)
                setTextColor(getColor(R.color.key_text))
            }
            altButtons.add(tv)
            row.addView(tv)
        }
        updateAltHighlight()

        val popup = altPopup ?: PopupWindow(
            row,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            false
        ).also { altPopup = it }
        if (popup.contentView !== row) popup.contentView = row
        popup.isClippingEnabled = false

        row.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        row.layout(0, 0, row.measuredWidth, row.measuredHeight)
        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        val popupW = row.measuredWidth
        val popupH = row.measuredHeight
        val screenW = resources.displayMetrics.widthPixels
        val x = (loc[0] + anchor.width / 2 - popupW / 2).coerceIn(0, (screenW - popupW).coerceAtLeast(0))
        val y = (loc[1] - popupH - 8).coerceAtLeast(0)
        if (popup.isShowing) popup.dismiss()
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, x, y)
    }

    private fun updateAltHighlight() {
        altButtons.forEachIndexed { i, tv ->
            if (i == altSelectedIndex) {
                tv.setBackgroundColor(getColor(R.color.accent))
                tv.setTextColor(getColor(R.color.enter_text))
            } else {
                tv.setBackgroundColor(Color.TRANSPARENT)
                tv.setTextColor(getColor(R.color.key_text))
            }
        }
    }

    private fun updateAltSelectionFromTouch(anchor: View, event: MotionEvent): Boolean {
        if (altPopup?.isShowing != true || altAnchor !== anchor || altButtons.isEmpty()) return false
        val row = altPopupRow ?: return false
        val rowLoc = IntArray(2)
        row.getLocationOnScreen(rowLoc)
        val touchXOnScreen = event.rawX.toInt()
        val relativeX = touchXOnScreen - rowLoc[0]
        var idx = altButtons.indexOfFirst { btn ->
            val left = btn.left
            val right = btn.right
            relativeX in left..right
        }
        if (idx < 0) {
            idx = when {
                relativeX < 0 -> 0
                relativeX > row.width -> altButtons.lastIndex
                else -> altSelectedIndex
            }
        }
        if (idx != altSelectedIndex) {
            altSelectedIndex = idx
            updateAltHighlight()
        }
        return true
    }

    private fun commitAltSelection(): Boolean {
        val popup = altPopup ?: return false
        if (!popup.isShowing) return false
        val sel = altOptions.getOrNull(altSelectedIndex) ?: return false
        popup.dismiss()
        altOptions = emptyList()
        altButtons.clear()
        altSelectedIndex = -1
        altAnchor = null
        commitPopupSelection(sel)
        return true
    }

    private fun dismissAltPopup() {
        altPopup?.dismiss()
        altOptions = emptyList()
        altButtons.clear()
        altSelectedIndex = -1
        altAnchor = null
    }

    /** v1.6 Full emoji keyboard — Funput `EmojiCatalog.json` + EmojiCatalogLoader + PopupWindow GridView + recents. */
    private fun showEmojiPickerPopup(@Suppress("UNUSED_PARAMETER") anchor: View) {
        dismissKeyPopup()
        dismissAltPopup()
        val root = keyboardView?.findViewById<LinearLayout>(R.id.keyboard_root)
        if (root != null) {
            val topStrip = root.findViewById<View>(R.id.top_strip_container)
            emojiPanelController.showInline(root, canvasView, topStrip) {
                topStrip?.visibility = if (prefs.showSuggestionStrip) View.VISIBLE else View.GONE
                showMode(mode)
            }
        } else {
            emojiPanelController.show(anchor)
        }
    }

    private val emojiPanelController by lazy {
        EmojiPanelController(
            context = this,
            onEmojiSelected = { view, emoji ->
                performKeyFeedback(view)
                commitRaw(emoji)
            },
            onBackspace = { onBackspace() },
            keyboardHeightProvider = { keyboardView?.height ?: 0 },
        )
    }

    private fun undoDownLetterCommit() {
        val ic = activeIc() ?: return
        markOwnIcEdit()
        if (mode == Mode.LETTERS && isVietnameseMode) {
            if (!vnEngine.undoLastChar(ic)) {
                ic.deleteSurroundingText(1, 0)
            }
        } else {
            ic.deleteSurroundingText(1, 0)
            if (enComposing.isNotEmpty()) enComposing.deleteCharAt(enComposing.length - 1)
        }
        if (currentTokenBuffer.isNotEmpty()) currentTokenBuffer.deleteCharAt(currentTokenBuffer.length - 1)
        lastCommittedChar = prevCommittedChar
        prevCommittedChar = null
        inputDecoder.justExpandedMacroWithSpace = justExpandedMacroBeforeDown
    }

    private fun undoDownSpaceCommit() {
        val ic = activeIc() ?: return
        markOwnIcEdit()
        ic.deleteSurroundingText(1, 0)
        lastCommittedChar = prevCommittedChar
        prevCommittedChar = null
    }

    private fun undoDownPunctuationCommit(punct: Char) {
        val ic = activeIc() ?: return
        markOwnIcEdit()
        val deleteLen = if (prefs.autoSpaceAfterPunctuation && punct in ",.!?") 2 else 1
        ic.deleteSurroundingText(deleteLen, 0)
        lastCommittedChar = prevCommittedChar
        prevCommittedChar = null
    }

    private fun commitPopupSelection(text: String) {
        if (text.length == 1) {
            val c = text[0]
            if (c.isLetter()) {
                val ch = if (shiftState != ShiftState.LOWER) c.uppercaseChar() else c.lowercaseChar()
                onChar(ch)
                if (shiftState == ShiftState.SHIFTED) {
                    shiftState = ShiftState.LOWER
                    refreshLetterKeyLabels()
                }
                return
            }
            if (c in ".,;:!?") {
                onPunctuation(c)
                return
            }
        }
        commitRaw(text)
    }

    private fun scheduleKeyPopup(anchor: View, label: String) {
        popupHandler.removeCallbacks(showPopupRunnable)
        pendingPopupAnchor = anchor
        pendingPopupLabel = label
        val delay = if (prefs.enableGlideTyping) 65L else 35L
        popupHandler.postDelayed(showPopupRunnable, delay)
    }

    private fun showKeyPopup(anchor: View, label: String) {
        val tv = keyPopupText ?: TextView(this).apply {
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(getColor(R.color.key_text))
            setBackgroundResource(R.drawable.key_bg)
            setPadding(28, 14, 28, 14)
            elevation = 8f
            keyPopupText = this
        }
        tv.text = label
        val popup = keyPopup ?: PopupWindow(
            tv,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            false
        ).also { keyPopup = it }
        if (popup.contentView !== tv) popup.contentView = tv
        val loc = IntArray(2)
        anchor.getLocationInWindow(loc)
        val y = (loc[1] - anchor.height - 16).coerceAtLeast(0)
        if (popup.isShowing) popup.dismiss()
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, loc[0], y)
    }

    private fun dismissKeyPopup() {
        popupHandler.removeCallbacks(showPopupRunnable)
        pendingPopupAnchor = null
        keyPopup?.let { if (it.isShowing) it.dismiss() }
    }

    private fun deleteWordBeforeCursor() {
        currentTokenBuffer.clear()
        touchNeighbors.clear()
        inputDecoder.justExpandedMacroWithSpace = false
        val ic = activeIc() ?: return
        markOwnIcEdit()
        if (vnEngine.isComposing) {
            vnEngine.reset(ic)
            updateSuggestions("")
            return
        }
        val before = ic.getTextBeforeCursor(64, 0)?.toString().orEmpty()
        if (before.isEmpty()) return
        val trailingSpaces = before.takeLastWhile { it.isWhitespace() }.length
        val wordLen = before.dropLast(trailingSpaces).takeLastWhile { !it.isWhitespace() }.length
        val totalDelete = (trailingSpaces + wordLen).coerceAtLeast(1)
        ic.deleteSurroundingText(totalDelete, 0)
        updateAutoCapitalization()
        updateSuggestions("")
    }

    private fun onEnter() = inputDecoder.onEnter()

    private fun onStripDiacritics() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        if (selected.isNotEmpty()) {
            markOwnIcEdit()
            ic.commitText(com.vnchflex.vietkeyboard.engine.VietnameseTextNormalizer.stripDiacritics(selected), 1)
            updateSelectionToolbarState(false)
            return
        }
        vnEngine.removeDiacritics(ic)
        updateSuggestions(vnEngine.composingText)
    }

    private fun updateSelectionToolbarState(selected: Boolean) {
        hasTextSelection = selected
        keyboardView?.findViewById<View>(R.id.btn_toolbar_ai_tools)?.visibility =
            if (selected) View.VISIBLE else View.GONE
        if (!selected) {
            dismissAiToolsPopup()
        }
    }

    private fun dismissAiToolsPopup() {
        aiToolsPopup?.let { if (it.isShowing) it.dismiss() }
        aiToolsPopup = null
    }

    private fun onAiToolsClicked() {
        if (aiToolsPopup?.isShowing == true) {
            dismissAiToolsPopup()
            return
        }
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        if (selected.isEmpty()) {
            updateSelectionToolbarState(false)
            return
        }
        val anchor = keyboardView?.findViewById<View>(R.id.btn_toolbar_ai_tools)
            ?: keyboardView
            ?: return
        val density = resources.displayMetrics.density

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(getColor(R.color.keyboard_bg))
                setStroke((1 * density).toInt(), Color.parseColor("#331A73E8"))
            }
            elevation = 10f * density
            setPadding((10 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
        }

        val actions: List<Pair<String, (String) -> String>> = listOf(
            "✨  Khôi phục dấu Tiếng Việt" to { txt ->
                if (::onnxCorrector.isInitialized && onnxCorrector.isReady) {
                    onnxCorrector.correctSentence(txt)
                } else {
                    com.vnchflex.vietkeyboard.engine.VietnameseTextNormalizer.restoreDiacriticsAndNormalize(txt, suggestionEngine)
                }
            },
            "📝  Chuẩn hóa dấu câu & viết hoa" to { txt ->
                com.vnchflex.vietkeyboard.engine.VietnameseTextNormalizer.normalizePunctuationAndCase(txt)
            },
            "🔤  Bỏ dấu Tiếng Việt" to { txt ->
                com.vnchflex.vietkeyboard.engine.VietnameseTextNormalizer.stripDiacritics(txt)
            },
            "🔠  Đổi IN HOA / chữ thường" to { txt ->
                com.vnchflex.vietkeyboard.engine.VietnameseTextNormalizer.cycleCase(txt)
            }
        )

        for ((label, transformer) in actions) {
            val btn = TextView(this).apply {
                text = label
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(getColor(R.color.key_text))
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(getColor(R.color.key_bg))
                }
                setPadding((12 * density).toInt(), (10 * density).toInt(), (12 * density).toInt(), (10 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = (3 * density).toInt()
                    bottomMargin = (3 * density).toInt()
                }
                setOnClickListener {
                    performKeyFeedback(this)
                    val currentSel = currentInputConnection?.getSelectedText(0)?.toString().orEmpty()
                    val target = if (currentSel.isNotEmpty()) currentSel else selected
                    // Xử lý nặng (ONNX corrector, chuẩn hóa) trên luồng nền, commit về main -> không jank/ANR.
                    if (aiToolsExecutor.isShutdown) return@setOnClickListener
                    aiToolsExecutor.execute {
                        val transformed = try { transformer(target) } catch (_: Throwable) { target }
                        popupHandler.post {
                            if (transformed.isNotEmpty()) {
                                markOwnIcEdit()
                                currentInputConnection?.commitText(transformed, 1)
                            }
                            dismissAiToolsPopup()
                            updateSelectionToolbarState(false)
                        }
                    }
                }
            }
            container.addView(btn)
        }

        val popup = PopupWindow(
            container,
            (265 * density).toInt(),
            LinearLayout.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isOutsideTouchable = true
            isTouchable = true
        }
        aiToolsPopup = popup
        popup.showAtLocation(
            anchor.rootView,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            0,
            (54 * density).toInt()
        )
    }

    private fun onVoiceTyping() {
        currentInputConnection?.let { vnEngine.commit(it) }
        // 1. Try switching to an enabled system Voice Input IME (e.g. Google Voice Typing) if available
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        val voiceImeId = imm?.enabledInputMethodList?.firstOrNull { imi ->
            imi.packageName != packageName && (
                imi.id.contains("voice", ignoreCase = true) ||
                    imi.packageName.contains("tts", ignoreCase = true) ||
                    (0 until imi.subtypeCount).any { idx ->
                        imi.getSubtypeAt(idx).mode.equals("voice", ignoreCase = true)
                    }
                )
        }?.id
        if (voiceImeId != null) {
            try {
                switchInputMethod(voiceImeId)
                return
            } catch (_: Exception) {
                // Fallback to VoiceInputActivity below
            }
        }

        // 2. Fallback: launch translucent VoiceInputActivity using RecognizerIntent.ACTION_RECOGNIZE_SPEECH
        VoiceInputActivity.onVoiceResult = { spokenText ->
            popupHandler.post {
                val trimmed = spokenText.trim()
                if (trimmed.isNotEmpty()) {
                    commitRaw("$trimmed ")
                    recordCommittedWord(trimmed)
                }
            }
        }
        val intent = Intent(this, VoiceInputActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(VoiceInputActivity.EXTRA_LANG, if (isVietnameseMode) "vi-VN" else "en-US")
        }
        startActivity(intent)
    }

    private fun captureCurrentClipboard() {
        if (!prefs.enableClipboardHistory) return
        val cm = clipboardManager ?: (getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.also { clipboardManager = it }
        val current = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (current.isNotBlank() && current != lastCapturedSystemClip) {
            lastCapturedSystemClip = current
            clipboardStore.addClip(current)
            if (isClipboardPanelOpen) clipboardPanelController?.refresh()
        }
    }

    private fun onPasteClipboard() {
        val root = keyboardView?.findViewById<LinearLayout>(R.id.keyboard_root) ?: return
        if (isClipboardPanelOpen) {
            closeClipboardPanel()
            return
        }
        captureCurrentClipboard()

        val controller = clipboardPanelController ?: ClipboardPanelController(
            context = this,
            prefs = prefs,
            store = clipboardStore,
            onPaste = { text -> commitRaw(text) },
            onClose = { closeClipboardPanel() },
            onCaptureCurrentClip = { captureCurrentClipboard() },
            onHaptic = { view -> performKeyFeedback(view) }
        ).apply {
            onEditingStateChanged = { editing ->
                activeIc()?.let { vnEngine.commit(it) }
                vnEngine.reset()
                enComposing.clear()
                currentTokenBuffer.clear()
                setClipboardInlineEditLayout(editing)
            }
            onEditCursorMoved = {
                if (vnEngine.isComposing) {
                    editInputConnection?.let { vnEngine.commit(it) } ?: vnEngine.reset()
                }
                enComposing.clear()
                currentTokenBuffer.clear()
            }
        }.also { clipboardPanelController = it }

        val targetHeight = root.height
        val panel = controller.createOrUpdateView(targetHeight)
        if (panel.parent !== root) {
            (panel.parent as? android.view.ViewGroup)?.removeView(panel)
            root.addView(panel)
        }
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child !== panel) child.visibility = View.GONE
        }
        panel.visibility = View.VISIBLE
        isClipboardPanelOpen = true
        // capture trước + render đã chạy; đợi apply + onPrimaryClipChanged settle rồi refresh một lần
        captureCurrentClipboard()
        popupHandler.post { controller.refresh() }
    }

    private fun setClipboardInlineEditLayout(editing: Boolean) {
        val root = keyboardView?.findViewById<LinearLayout>(R.id.keyboard_root) ?: return
        val panel = clipboardPanelController?.panelRoot() ?: return
        val canvas = canvasView ?: return
        if (editing) {
            vnEngine.renderMode = VietnameseEngine.RenderMode.COMPOSING
            vnEngine.allowRehydrate = true
            if (root.indexOfChild(panel) != 0) {
                root.removeView(panel)
                root.addView(panel, 0)
            }
            panel.layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                (135 * resources.displayMetrics.density).toInt()
            )
            canvas.visibility = View.VISIBLE
        } else {
            vnEngine.configureForTargetPackage(
                packageName = currentTargetPackage,
                customPackages = prefs.nonComposingPackages,
                useKeyDeleteForBanking = prefs.bankingNoDeleteMode
            )
            panel.layoutParams = LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                root.height.takeIf { it > 0 } ?: (260 * resources.displayMetrics.density).toInt()
            )
            canvas.visibility = View.GONE
        }
    }

    private fun closeClipboardPanel() {
        val root = keyboardView?.findViewById<LinearLayout>(R.id.keyboard_root) ?: return
        clipboardPanelController?.dismissMenus()
        clipboardPanelController?.resetEditMode()
        root.removeView(clipboardPanelController?.panelRoot()) // không createOrUpdateView lại khi đóng
        root.findViewById<View>(R.id.top_strip_container)?.visibility =
            if (prefs.showSuggestionStrip) View.VISIBLE else View.GONE
        showMode(mode)
        isClipboardPanelOpen = false
    }

    private fun openSettingsSection(section: String?) {
        shouldReloadDictionaryOnResume = true
        val intent = Intent(this, SettingsActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (section != null) putExtra("section", section)
        }
        startActivity(intent)
    }

    /**
     * Gboard behavior: Tap language switch key toggles Tiếng Việt <-> English.
     * Long-press Spacebar opens the system IME Picker.
     */
    private fun switchKeyboard() {
        currentInputConnection?.let { vnEngine.commit(it) }
        isVietnameseMode = !isVietnameseMode
        if (mode != Mode.LETTERS) showMode(Mode.LETTERS)
        applyPreferencesToView()
        updateSuggestions("")
    }

    private fun showImePicker() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showInputMethodPicker()
    }

    private fun performKeyFeedback(view: View, isLongPress: Boolean = false) {
        // v1.6: haptic + sound robust; không nuốt lỗi, tôn trọng pref app + hệ thống; cần VIBRATE permission.
        if (prefs.hapticOnKeypress) {
            val ms = prefs.vibrationStrengthMs
            if (ms > 0) {
                val flag = if (isLongPress) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.KEYBOARD_TAP
                // 1) system haptic (không cần VIBRATE); tôn trọng android.hapticFeedbackEnabled + system setting
                if (view.isHapticFeedbackEnabled) {
                    try { view.performHapticFeedback(flag) } catch (_: Throwable) {}
                }
                // 2) vibrator motor (cần android.permission.VIBRATE); chỉ khi user chọn !=15
                if (ms != 15 && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    val vib = vibrator ?: (getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator)?.also { vibrator = it }
                    if (vib?.hasVibrator() == true) {
                        val effect = android.os.VibrationEffect.createOneShot(ms.toLong(), android.os.VibrationEffect.DEFAULT_AMPLITUDE)
                        hapticExecutor.execute { try { vib.vibrate(effect) } catch (_: Throwable) {} }
                    }
                }
            }
        }
        if (prefs.soundOnKeypress) {
            val am = audioManager ?: (getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.also { audioManager = it }
            if (am != null) {
                val vol = (prefs.soundVolume / 100f).coerceIn(0f, 1f)
                try {
                    runCatching { am.loadSoundEffects() }
                    am.playSoundEffect(AudioManager.FX_KEY_CLICK, vol)
                } catch (_: Throwable) {
                    // fallback: view-level click sound
                    try { view.playSoundEffect(android.view.SoundEffectConstants.CLICK) } catch (_: Throwable) {}
                }
            }
        }
    }


    /**
     * Bảng ký hiệu phụ chuẩn Gboard Tiếng Việt dành riêng cho 26 phím chữ cái:
     * - Khi đã bật Hàng phím số (showNumberRow = true), hàng Q..P hiển thị bộ ký hiệu Gboard: % \ | = [ ] < > { }
     * - Khi tắt Hàng phím số (showNumberRow = false), hàng Q..P hiển thị số: 1 2 3 4 5 6 7 8 9 0
     * - Hàng A..L: @ # đ _ & - + ( )
     * - Hàng Z..M: * " ' : ; ! ?
     */
    private fun secondarySymbolForLetter(letterKey: String): String? = when (letterKey.lowercase()) {
        // Hàng chữ trên (QWERTYUIOP)
        "q" -> if (prefs.showNumberRow) "%" else "1"
        "w" -> if (prefs.showNumberRow) "\\" else "2"
        "e" -> if (prefs.showNumberRow) "|" else "3"
        "r" -> if (prefs.showNumberRow) "=" else "4"
        "t" -> if (prefs.showNumberRow) "[" else "5"
        "y" -> if (prefs.showNumberRow) "]" else "6"
        "u" -> if (prefs.showNumberRow) "<" else "7"
        "i" -> if (prefs.showNumberRow) ">" else "8"
        "o" -> if (prefs.showNumberRow) "{" else "9"
        "p" -> if (prefs.showNumberRow) "}" else "0"
        // Hàng chữ giữa (ASDFGHJKL) - chuẩn Gboard Tiếng Việt (D -> đ, F -> _)
        "a" -> "@"
        "s" -> "#"
        "d" -> if (shiftState != ShiftState.LOWER) "Đ" else "đ"
        "f" -> "_"
        "g" -> "&"
        "h" -> "-"
        "j" -> "+"
        "k" -> "("
        "l" -> ")"
        // Hàng chữ dưới (ZXCVBNM)
        "z" -> "*"
        "x" -> "\""
        "c" -> "'"
        "v" -> ":"
        "b" -> ";"
        "n" -> "!"
        "m" -> "?"
        else -> null
    }

    private fun initSuggestionSlots() {
        val bar = suggestionBar ?: return
        if (suggestionSlots.isNotEmpty()) return
        bar.removeAllViews()
        for (i in 0 until 3) {
            if (i > 0) {
                val divider = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(2, 42)
                    setBackgroundColor(getColor(R.color.strip_divider))
                    visibility = View.INVISIBLE
                }
                suggestionDividers.add(divider)
                bar.addView(divider)
            }
            val tv = TextView(this).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                textSize = 15f
                visibility = View.INVISIBLE
            }
            suggestionSlots.add(tv)
            bar.addView(tv)
        }
    }

    /**
     * Gboard 3-slot suggestion strip with Trigram Next-Word & Context-Aware Word Suggestions.
     * Reuses fixed slots to avoid view churn on every keystroke.
     */
    private fun updateSuggestions(prefix: String) {
        if (forceRawAsciiForField || noSuggestionsForField) {
            canvasView?.prioritizedNextChars = emptySet()
            suggestionSlots.forEach { it.text = ""; it.visibility = View.INVISIBLE }
            suggestionDividers.forEach { it.visibility = View.INVISIBLE }
            lastSuggestionKey = null
            return
        }
        val bar = suggestionBar ?: return
        if (suggestionSlots.isEmpty()) initSuggestionSlots()
        if (!prefs.showSuggestionStrip || mode != Mode.LETTERS) {
            canvasView?.prioritizedNextChars = emptySet()
            if (lastSuggestionKey != null) {
                suggestionSlots.forEach { it.visibility = View.INVISIBLE; it.text = "" }
                suggestionDividers.forEach { it.visibility = View.INVISIBLE }
                lastSuggestionKey = null
            }
            return
        }

        // v1.5 #2: tính suggestion TRIGGER/BIGRAM/UNIGRAM + next-word TRÊN LUỒNG NỀN,
        // chỉ đẩy kết quả về main render. Drop kết quả cũ bằng suggestionGeneration.
        val macroPreview = if (prefs.macroEnabled && prefix.isNotEmpty()) {
            macroEngine.lookupPreview(prefix)
        } else null

        // snapshot trên main để tránh đọc state đang bị sửa đồng thời
        val prevWord1 = prevCommittedWord1
        val prevWord2 = prevCommittedWord2
        val touchNeighborsSnapshot = touchNeighbors.toList()
        val includeEmoji = prefs.showEmojiSuggestions
        val nextWordSuggestions = prefs.nextWordSuggestions
        val gen = ++suggestionGeneration
        if (suggestionExecutor.isShutdown) return
        suggestionExecutor.execute {
            val suggestions = try {
                when {
                    prefix.isNotEmpty() -> suggestionEngine.suggest(
                        prefix = prefix,
                        prevWord1 = prevWord1,
                        prevWord2 = prevWord2,
                        limit = 3,
                        includeEmoji = includeEmoji,
                        macroPreview = macroPreview,
                        touchNeighbors = touchNeighborsSnapshot,
                    )
                    nextWordSuggestions -> suggestionEngine.suggestNextWord(
                        prevWord1 = prevWord1,
                        prevWord2 = prevWord2,
                        limit = 3,
                    )
                    else -> emptyList()
                }
            } catch (_: Throwable) { emptyList() }

            val pLen = com.vnchflex.vietkeyboard.engine.DiacriticUtils.strip(prefix.trim()).length
            val nextChars: Set<Char> = if (prefix.isNotEmpty() && suggestions.isNotEmpty()) {
                buildSet {
                    for (word in suggestions) {
                        val stripped = com.vnchflex.vietkeyboard.engine.DiacriticUtils.strip(word).lowercase()
                        if (stripped.length > pLen) {
                            val nextCh = stripped[pLen]
                            if (nextCh in 'a'..'z') add(nextCh)
                        }
                    }
                }
            } else emptySet()

            popupHandler.post {
                if (gen != suggestionGeneration) return@post
                renderSuggestions(prefix, suggestions, macroPreview, nextChars, prevWord1, prevWord2)
            }

            // Tầng 3: Lazy Contextual Re-ranking bằng OnnxVietnameseCorrector (chạy ngầm, không chặn phím)
            if (prefix.length >= 4 && suggestions.size >= 2 && gen == suggestionGeneration &&
                ::onnxCorrector.isInitialized && onnxCorrector.isReady
            ) {
                val phrase = buildString {
                    if (prevWord2.isNotBlank()) append(prevWord2).append(' ')
                    if (prevWord1.isNotBlank()) append(prevWord1).append(' ')
                    append(prefix)
                }
                val correctedPhrase = runCatching { onnxCorrector.correctSentence(phrase) }.getOrNull()
                if (!correctedPhrase.isNullOrBlank() && gen == suggestionGeneration) {
                    val aiWord = correctedPhrase.trim().substringAfterLast(' ')
                    if (aiWord.isNotEmpty() && aiWord != suggestions.getOrNull(1)) {
                        val idx = suggestions.indexOfFirst { it.equals(aiWord, ignoreCase = true) }
                        if (idx > 1) {
                            val reranked = suggestions.toMutableList().apply {
                                val promoted = removeAt(idx)
                                add(1.coerceAtMost(size), promoted)
                            }
                            popupHandler.post {
                                if (gen != suggestionGeneration) return@post
                                renderSuggestions(prefix, reranked, macroPreview, nextChars, prevWord1, prevWord2)
                            }
                        }
                    }
                }
            }
        }
    }

    /** Render kết quả suggestion trên main thread. */
    private fun renderSuggestions(
        prefix: String,
        suggestions: List<String>,
        macroPreview: String?,
        nextChars: Set<Char>,
        prevWord1: String,
        prevWord2: String,
    ) {
        // set prioritizedNextChars trước khi check suggestion bar/slots (không bỏ mất dynamic hit-target)
        canvasView?.prioritizedNextChars = nextChars
        if (suggestionBar == null || suggestionSlots.isEmpty()) return

        val key = prefix + "\u0001" + prevWord2 + "\u0001" + prevWord1 + "\u0001" + suggestions.joinToString("\u0002")
        if (key == lastSuggestionKey) return
        lastSuggestionKey = key

        for (i in 0 until 3) {
            val tv = suggestionSlots[i]
            val word = suggestions.getOrNull(i)
            if (word == null) {
                tv.animate().cancel()
                tv.visibility = View.INVISIBLE
                tv.text = ""
                tv.setOnClickListener(null)
            } else {
                val changed = tv.text.toString() != word || tv.visibility != View.VISIBLE
                val isPrimaryCenter = (i == 1 && prefix.isNotEmpty()) || (macroPreview != null && word == macroPreview)
                tv.text = word
                tv.setTextColor(
                    if (isPrimaryCenter) suggestionAccentColor()
                    else getColor(R.color.key_text)
                )
                tv.setTypeface(null, if (isPrimaryCenter) Typeface.BOLD else Typeface.NORMAL)
                tv.setOnClickListener {
                    performKeyFeedback(tv)
                    acceptSuggestion(word)
                }
                tv.visibility = View.VISIBLE
                if (changed) {
                    tv.animate().cancel()
                    tv.alpha = 0.65f
                    tv.scaleX = 0.94f
                    tv.scaleY = 0.94f
                    tv.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(90L)
                        .start()
                }
            }
        }
        suggestionDividers.forEachIndexed { idx, div ->
            val leftVisible = suggestionSlots.getOrNull(idx)?.visibility == View.VISIBLE
            val rightVisible = suggestionSlots.getOrNull(idx + 1)?.visibility == View.VISIBLE
            div.visibility = if (leftVisible && rightVisible) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun acceptSuggestion(word: String) {
        currentTokenBuffer.clear()
        touchNeighbors.clear()
        inputDecoder.justExpandedMacroWithSpace = false
        val ic = activeIc() ?: return
        markOwnIcEdit()
        val textToCommit = if (vnEngine.stripAccentsOnCommit) {
            com.vnchflex.vietkeyboard.engine.DiacriticUtils.strip(word)
        } else {
            word
        }
        val composing = vnEngine.composingText
        if (composing.isNotEmpty()) {
            // Replace composing span with suggestion
            vnEngine.reset(ic)
            ic.commitText("$textToCommit ", 1)
        } else if (!isVietnameseMode && enComposing.isNotEmpty()) {
            val len = enComposing.length
            enComposing.clear()
            ic.beginBatchEdit()
            ic.deleteSurroundingText(len, 0)
            ic.commitText("$textToCommit ", 1)
            ic.endBatchEdit()
        } else {
            vnEngine.reset(ic)
            val before = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
            val prefix = before.takeLastWhile { it.isLetter() }
            ic.beginBatchEdit()
            if (prefix.isNotEmpty()) ic.deleteSurroundingText(prefix.length, 0)
            ic.commitText("$textToCommit ", 1)
            ic.endBatchEdit()
        }
        recordCommittedWord(word, forceImmediate = true)
        trackCommittedChar(' ')
        updateAutoCapitalization()
        updateSuggestions("")
    }

    @Volatile private var forceRawAsciiForField: Boolean = false
    @Volatile private var noSuggestionsForField: Boolean = false
    @Volatile private var noAutoCapitalizationForField: Boolean = false
    private var currentTargetPackage: String = ""

    private fun isBankingApp(pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        val lower = pkg.lowercase()
        return lower == "mobile.acb.com.vn" ||
            lower == "com.vcb" ||
            lower == "vn.com.techcombank.bb.app" ||
            lower == "com.mbmobile" ||
            lower == "com.vnpay.bidv" ||
            lower == "com.tpb.mb.gprsandroid" ||
            lower == "com.vietinbank.ipay" ||
            lower == "vn.com.sacombank.ewallet" ||
            lower == "com.vib.myvib2" ||
            lower == "com.vnpay.vpbankonline" ||
            lower.contains("bank") ||
            lower.contains("ipay")
    }

    private fun shouldForceRawAsciiInput(info: EditorInfo?): Boolean {
        if (info == null) return false

        val inputType = info.inputType
        val klass = inputType and android.text.InputType.TYPE_MASK_CLASS
        val variation = inputType and android.text.InputType.TYPE_MASK_VARIATION

        if (klass == android.text.InputType.TYPE_CLASS_NUMBER &&
            variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ) return true

        if (klass == android.text.InputType.TYPE_CLASS_TEXT) {
            return variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        }
        return false
    }

    private fun shouldDisableAutoCapitalization(info: EditorInfo?): Boolean {
        if (info == null) return false
        val klass = info.inputType and android.text.InputType.TYPE_MASK_CLASS
        // không phải text -> không auto-cap
        if (klass != android.text.InputType.TYPE_CLASS_TEXT) return true
        val variation = info.inputType and android.text.InputType.TYPE_MASK_VARIATION
        // browser search / filter / URI / email / password / web... không viết hoa
        if (variation == android.text.InputType.TYPE_TEXT_VARIATION_URI ||
            variation == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
            variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == android.text.InputType.TYPE_TEXT_VARIATION_FILTER ||
            variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
        ) return true
        // IME action search -> không auto-cap
        val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
        if (action == EditorInfo.IME_ACTION_SEARCH) return true
        // app tắt suggestions -> không auto-cap
        if ((info.inputType and android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0) return true
        return false
    }

    private fun shouldDisableSuggestions(info: EditorInfo?): Boolean {
        if (info == null) return false
        return (info.inputType and android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0
    }

    private fun isSensitiveInputField(): Boolean {
        val info = currentInputEditorInfo ?: return false
        if ((info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return true
        val inputClass = info.inputType and android.text.InputType.TYPE_MASK_CLASS
        val variation = info.inputType and android.text.InputType.TYPE_MASK_VARIATION
        if (inputClass == android.text.InputType.TYPE_CLASS_NUMBER &&
            variation == android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ) return true
        if (inputClass == android.text.InputType.TYPE_CLASS_TEXT) {
            if (variation == android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                variation == android.text.InputType.TYPE_TEXT_VARIATION_URI
            ) return true
        }
        return false
    }

    private fun recordCommittedWord(word: String, forceImmediate: Boolean = false) {
        if (isSensitiveInputField() || noSuggestionsForField || forceRawAsciiForField) return
        val clean = word.trim()
        if (clean.isEmpty()) return
        val tokens = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (!::suggestionEngine.isInitialized) return
        for (token in tokens) {
            val p1 = prevCommittedWord1
            val p2 = prevCommittedWord2
            learnExecutor.execute {
                suggestionEngine.learn(token, prevWord1 = p1, prevWord2 = p2, forceImmediate = forceImmediate)
            }
            prevCommittedWord2 = prevCommittedWord1
            prevCommittedWord1 = token
        }
    }

    private fun syncContextFromEditor() {
        val ic = activeIc() ?: return
        val before = ic.getTextBeforeCursor(64, 0)?.toString().orEmpty()
        val committedPart = if (vnEngine.isComposing && before.endsWith(vnEngine.composingText)) {
            before.dropLast(vnEngine.composingText.length)
        } else {
            before
        }
        val tokens = committedPart
            .trim()
            .split(Regex("[\\s.,;:!?()\\[\\]\"']+"))
            .filter { it.isNotEmpty() }
        prevCommittedWord1 = tokens.getOrNull(tokens.size - 1).orEmpty()
        prevCommittedWord2 = tokens.getOrNull(tokens.size - 2).orEmpty()
    }

    private fun isMacroTrigger(c: Char): Boolean = c.isWhitespace() || c in ".,;:!?\n"

    private fun markOwnIcEdit() { lastOwnIcEditMs = System.currentTimeMillis() }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPreferencesToView()
    }

    override fun onFinishInput() {
        // reset field flags trước khi rời field; onStartInput sẽ set lại
        forceRawAsciiForField = false
        noSuggestionsForField = false
        noAutoCapitalizationForField = false
        super.onFinishInput()
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int,
        newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (isHandlingSelectionUpdate) return
        isHandlingSelectionUpdate = true
        try {
            val isSelected = newSelStart >= 0 && newSelEnd >= 0 && newSelStart != newSelEnd
            if (isSelected != hasTextSelection) {
                updateSelectionToolbarState(isSelected)
            }
            // update cached selection trên mọi path, kể cả own-edit <350ms
            cachedSelStart = newSelStart
            cachedSelEnd = newSelEnd
            if (safeIc.isExpectedSelection(newSelStart, newSelEnd)) return
            safeIc.syncSelectionFromEditor(newSelStart, newSelEnd)
            if (System.currentTimeMillis() - lastOwnIcEditMs < 350L) return
            spaceSwipeExpectedSelEnd = -1
            if (oldSelStart == newSelStart && oldSelEnd == newSelEnd) return
            val ic = currentInputConnection
            if (newSelStart != newSelEnd) {
                if (vnEngine.isComposing) {
                    if (ic != null) vnEngine.commit(ic) else vnEngine.reset()
                } else {
                    vnEngine.reset()
                }
                enComposing.clear()
                currentTokenBuffer.clear()
        touchNeighbors.clear()
                updateSuggestions("")
                return
            }
            if (vnEngine.isComposing) {
                if (ic != null) vnEngine.commit(ic) else vnEngine.reset()
            }
            enComposing.clear()
            currentTokenBuffer.clear()
        touchNeighbors.clear()
            syncContextFromEditor()
            updateSuggestions("")
        } finally {
            isHandlingSelectionUpdate = false
        }
    }
}
