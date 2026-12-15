package com.vnchflex.vietkeyboard

import android.view.inputmethod.InputConnection
import com.vnchflex.vietkeyboard.engine.VietnameseEngine
import com.vnchflex.vietkeyboard.ime.GlideDecoder
import com.vnchflex.vietkeyboard.suggestion.SuggestionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class EngineAndGlideTest {

    @Test
    fun telexFreeDiacriticsAndSouthernDialect() {
        val engine = VietnameseEngine()
        assertEquals("không", engine.transformTelex("khongo".toList()))
        assertEquals("tiếng", engine.transformTelex("tieengs".toList()))
        assertEquals("việt", engine.transformTelex("vieetj".toList()))
        engine.southernDialectAndGenZ = true
        assertEquals("dzìa", engine.transformTelex("dziaf".toList()))
        assertEquals("dzách", engine.transformTelex("dzachs".toList()))
    }

    @Test
    fun toneReplacementAndOrthographyStyles() {
        val engine = VietnameseEngine().apply {
            modernOrthography = false
        }

        // 1. Thay dấu trên vần mở oa: hòa -> hóa -> hoán (có âm cuối thì dời sang a)
        assertEquals("hòa", engine.transformTelex("hoaf".toList()))
        assertEquals("hóa", engine.transformTelex("hoafs".toList()))
        assertEquals("hoán", engine.transformTelex("hoafsn".toList()))

        // 2. Thay dấu & khóa vị trí dấu trên vần mở ưa, ia, ua: nữa -> nứa
        assertEquals("nữa", engine.transformTelex("nuwax".toList()))
        assertEquals("nứa", engine.transformTelex("nuwaxs".toList()))
        assertEquals("mía", engine.transformTelex("mias".toList()))
        assertEquals("mùa", engine.transformTelex("muaf".toList()))

        // 3. Kiểm tra các cặp nguyên âm oa, oe, uy ở chuẩn cũ vs chuẩn mới & giữ nguyên quý/quỳ
        assertEquals("khỏe", engine.transformTelex("khoer".toList()))
        assertEquals("thủy", engine.transformTelex("thuyr".toList()))
        assertEquals("quý", engine.transformTelex("quys".toList()))
        assertEquals("quỳ", engine.transformTelex("quyf".toList()))

        engine.modernOrthography = true
        assertEquals("hoà", engine.transformTelex("hoaf".toList()))
        assertEquals("khoẻ", engine.transformTelex("khoer".toList()))
        assertEquals("thuỷ", engine.transformTelex("thuyr".toList()))
        assertEquals("quý", engine.transformTelex("quys".toList()))

        // 4. Kiểm tra nhấn giữ phím m (?) hoặc n (!) sau "hóa" (ACTION_DOWN gõ 'm'/'n' rồi undoLastChar/onBackspace)
        engine.modernOrthography = false
        engine.reset()
        "hoas".forEach { engine.onChar(it, null) }
        assertEquals("hóa", engine.composingText)
        engine.onChar('m', null) // ACTION_DOWN trên phím m (có ký hiệu phụ '?') tạm biến thành "hoám"
        assertEquals("hoám", engine.composingText)
        engine.undoLastChar(null) // Long-press kích hoạt '?' -> undo phím 'm' phải trả lại đúng "hóa"
        assertEquals("hóa", engine.composingText)

        // Và kể cả khi xóa lùi thủ công bằng Backspace từ "hoán" -> phải trả dấu về "hóa"
        engine.onChar('n', null)
        assertEquals("hoán", engine.composingText)
        engine.onBackspace(null)
        assertEquals("hóa", engine.composingText)

        // 5. Đồng bộ chuẩn hóa chánh tả trong SuggestionEngine
        val suggestion = SuggestionEngine(null).apply { modernOrthography = false }
        assertEquals("hòa", suggestion.normalizeOrthography("hoà"))
        assertEquals("khỏe", suggestion.normalizeOrthography("khoẻ"))
        assertEquals("thủy", suggestion.normalizeOrthography("thuỷ"))
        assertEquals("nữa", suggestion.normalizeOrthography("nưã"))
        assertEquals("quý", suggestion.normalizeOrthography("quý"))
    }

    @Test
    fun bilingualSuggestionAndContractions() {
        val suggestion = SuggestionEngine(null)
        assertTrue(suggestion.isKnownWord("ok"))
        assertTrue(suggestion.isKnownWord("make"))
        assertTrue(suggestion.isKnownWord("chào"))

        val dontSugs = suggestion.suggest("dont", "", "", limit = 3)
        assertTrue("Expected don't in $dontSugs", dontSugs.contains("don't"))

        val biaSugs = suggestion.suggest("bia", "", "", limit = 3, includeEmoji = true)
        assertTrue("Expected 🍺 in $biaSugs", biaSugs.contains("🍺"))
    }

    @Test
    fun glideDecoderAccuracyAndBenchmark() {
        val suggestion = SuggestionEngine(null)
        val chao = GlideDecoder.decode("chao", suggestion, "", "", limit = 3, isVietnameseMode = true)
        assertEquals("chào", chao.firstOrNull())

        val love = GlideDecoder.decode("love", suggestion, "", "", limit = 3, isVietnameseMode = false)
        assertEquals("love", love.firstOrNull())

        // Micro-benchmark (100 iterations)
        val startNs = System.nanoTime()
        repeat(100) {
            GlideDecoder.decode("chao", suggestion, "xin", "", limit = 3, isVietnameseMode = true)
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        println("GlideDecoder 100x decode took: $elapsedMs ms (${elapsedMs * 10} us/call)")
        assertTrue("GlideDecoder too slow: $elapsedMs ms", elapsedMs < 2000.0)
    }

    /** InputConnection giả để kiểm tra thứ tự thao tác khi chốt composing. */
    private class RecordingInputConnection {
        val calls = mutableListOf<Pair<String, String>>()

        val ic: InputConnection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java)
        ) { _, method, args ->
            calls += method.name to args?.joinToString("|") { it?.toString().orEmpty() }.orEmpty()
            when (method.returnType) {
                java.lang.Boolean.TYPE -> true
                CharSequence::class.java -> ""
                else -> null
            }
        } as InputConnection
    }

    @Test
    fun punctuationCommitKeepsToneOnO() {
        val tones = listOf(
            's' to "hóa", 'f' to "hòa", 'r' to "hỏa", 'x' to "hõa", 'j' to "họa"
        )
        for ((toneKey, expected) in tones) {
            for (punct in listOf("!", "?")) {
                val rec = RecordingInputConnection()
                val engine = VietnameseEngine().apply {
                    modernOrthography = false
                    useComposingSpan = true
                }
                "hoa$toneKey".forEach { engine.onChar(it, rec.ic) }
                assertEquals(expected, engine.composingText)

                engine.commit(rec.ic, punct)

                assertEquals(
                    "$expected$punct",
                    rec.calls.first { it.first == "commitText" }.second.substringBefore("|")
                )
                assertEquals(1, rec.calls.count { it.first == "commitText" })
                assertEquals(
                    "Không được gọi finishComposingText riêng (editor sẽ auto-correct hóa -> hoá)",
                    0, rec.calls.count { it.first == "finishComposingText" }
                )
                assertEquals(
                    "Thao tác cuối cùng phải là commitText, không để composing span tồn tại riêng",
                    "commitText",
                    rec.calls.last { it.first in setOf("commitText", "setComposingText", "finishComposingText") }.first
                )
            }
        }
    }

    @Test
    fun oldOrthographyIsRecognizedWithoutRewriting() {
        val suggestion = SuggestionEngine(null).apply { modernOrthography = false }
        assertTrue("hóa phải được coi là từ đúng ở chánh tả cũ", suggestion.isKnownWord("hóa"))
        assertTrue("hòa phải được coi là từ đúng ở chánh tả cũ", suggestion.isKnownWord("hòa"))
        assertEquals("hóa", suggestion.normalizeOrthography("hoá"))
    }

    @Test
    fun nonComposingBankingTransferNoteNoDuplicateAndCleanBackspace() {
        val rec = RecordingInputConnection()
        val engine = VietnameseEngine()
        engine.configureForTargetPackage("com.vcb", setOf("com.VCB", "mobile.acb.com.vn"))
        engine.stripAccentsOnCommit = true

        assertTrue("useComposingSpan must be false for banking apps", !engine.useComposingSpan)

        // Gõ "chuyeenr" -> composingText vẫn có dấu "chuyển" cho thanh gợi ý,
        // nhưng editor chỉ nhận đúng 6 lần commitText("c"), ("h"), ("u"), ("y"), ("e"), ("n") và 0 lần xóa lùi!
        "chuyeenr".forEach { engine.onChar(it, rec.ic) }
        assertEquals("chuyển", engine.composingText)
        assertEquals(0, rec.calls.count { it.first == "setComposingText" })
        assertEquals(0, rec.calls.count { it.first == "deleteSurroundingText" })
        val committedChars = rec.calls.filter { it.first == "commitText" }.joinToString("") { it.second.substringBefore("|") }
        assertEquals("chuyen", committedChars)

        // Bấm Backspace 1 lần -> chỉ xóa 1 ký tự 'n', không rehydrate hay ghi đè lại cả từ
        rec.calls.clear()
        assertTrue(engine.onBackspace(rec.ic))
        assertEquals(1, rec.calls.count { it.first == "deleteSurroundingText" })
        assertEquals("1|0", rec.calls.first { it.first == "deleteSurroundingText" }.second)
        assertEquals(0, rec.calls.count { it.first == "commitText" })

        // rehydrateWord phải bị bỏ qua hoàn toàn khi useComposingSpan == false
        rec.calls.clear()
        engine.reset()
        engine.rehydrateWord("CHUYEN", rec.ic)
        assertTrue(!engine.isComposing)
        assertEquals(0, rec.calls.size)
    }

    @Test
    fun vnchKeyParityStopCodaCollisionAndDiacriticSwap() {
        val engine = VietnameseEngine().apply {
            autoRestoreEnglish = true
        }

        // 1. Luật chặn âm cuối tắc (-c, -ch, -p, -t, -k) với thanh Huyền/Hỏi/Ngã
        assertEquals("duocf", engine.transformTelex("duocf".toList()))
        assertEquals("dươcf", engine.transformTelex("duowcf".toList()))
        assertEquals("bacr", engine.transformTelex("bacr".toList()))

        // 2. Bảo vệ từ tiếng Việt va chạm khỏi auto-restore tiếng Anh
        assertEquals("thí", engine.transformTelex("this".toList()))
        assertEquals("thế", engine.transformTelex("thees".toList()))
        assertEquals("thể", engine.transformTelex("theer".toList()))

        // 3. Hoán đổi dấu phụ bảo toàn thanh điệu (â <-> ă, ô <-> ơ)
        assertEquals("ắm", engine.transformTelex("aamsw".toList()))
        assertEquals("bớn", engine.transformTelex("boonsw".toList()))
        assertEquals("tất", engine.transformTelex("tatsa".toList()))
        assertEquals("hộp", engine.transformTelex("hopjo".toList()))

        // 4. Luật ghép phụ âm đầu tiếng Việt (chặn center, general, get)
        assertEquals("center", engine.transformTelex("center".toList()))
        assertEquals("general", engine.transformTelex("general".toList()))
        assertEquals("get", engine.transformTelex("get".toList()))

        // 5. HabitLearner & Sentence Momentum
        repeat(3) { engine.recordEnglishHabit("customs") }
        assertEquals("customs", engine.transformTelex("customs".toList()))

        engine.recordCommittedWord("hello", wasEnglish = true)
        engine.recordCommittedWord("world", wasEnglish = true)
        assertTrue(engine.isInEnglishMomentum())
        engine.recordCommittedWord("chào", wasEnglish = false)
        assertTrue(!engine.isInEnglishMomentum())

        // 6. Bộ ba ngoại lệ vần uơ (thuở, quởn/quơ, huơ)
        assertEquals("thuở", engine.transformTelex("thuowr".toList()))
        assertEquals("quơ", engine.transformTelex("quow".toList()))
        assertEquals("quởn", engine.transformTelex("quownr".toList()))
        assertEquals("huơ", engine.transformTelex("huow".toList()))

        // 7. MacroEngine 2-step undo state machine + suppressed_macro
        val macroEngine = com.vnchflex.vietkeyboard.macro.MacroEngine(
            listOf(com.vnchflex.vietkeyboard.macro.Macro("hn", "Hà Nội", enabled = true))
        )
        val rec = RecordingInputConnection()
        assertTrue(macroEngine.tryExpand(rec.ic, ' ', beforeCursor = "hn"))
        assertEquals(
            com.vnchflex.vietkeyboard.macro.MacroEngine.UndoState.EXPANDED,
            macroEngine.undoState
        )
        macroEngine.markTriggerDeleted()
        assertEquals(
            com.vnchflex.vietkeyboard.macro.MacroEngine.UndoState.TRIGGER_DELETED,
            macroEngine.undoState
        )
        macroEngine.markSuppressed("hn")
        assertTrue(!macroEngine.tryExpand(rec.ic, ' ', beforeCursor = "hn"))
        assertTrue(macroEngine.tryExpand(rec.ic, ' ', beforeCursor = "hn"))

        // 8. Ring 24 từ & rehydrateFromRing để sửa dấu
        val ringEngine = VietnameseEngine()
        val ringRec = RecordingInputConnection()
        val words = (1..26).map { idx -> if (idx == 4) "boons" else "tu${'a' + (idx - 1)}" }
        for (w in words) {
            w.forEach { ringEngine.onChar(it, ringRec.ic) }
            ringEngine.commit(ringRec.ic, " ")
        }
        val ring = ringEngine.ringSnapshot()
        assertEquals(VietnameseEngine.MAX_WORD_RING_SIZE, ring.size)
        assertEquals("tuc", ring.first().rendered)
        assertEquals("tuz", ring.last().rendered)
        assertTrue(ringEngine.isWordInRing("bốn"))
        assertTrue(!ringEngine.isWordInRing("tua"))

        // Rehydrate từ "bốn" trong ring và nhấn 'w' để đổi thành "bớn"
        assertTrue(ringEngine.rehydrateFromRing("bốn", ringRec.ic))
        assertEquals("bốn", ringEngine.composingText)
        ringEngine.onChar('w', ringRec.ic)
        assertEquals("bớn", ringEngine.composingText)

        // 9. Bảo toàn kéo dài nguyên âm biểu cảm (ừaaa, ờaaa, trờiiii, mưaaaa, nhéeee)
        assertEquals("ừaaa", engine.transformTelex("uwfaaa".toList()))
        assertEquals("ờaaa", engine.transformTelex("owfaaa".toList()))
        assertEquals("trờiiii", engine.transformTelex("trowfiiii".toList()))
        assertEquals("mưaaaa", engine.transformTelex("muwaaaa".toList()))
        assertEquals("nhéeee", engine.transformTelex("nheseee".toList()))
        assertTrue(VietnameseEngine.isValidElongatedVietnameseWord("ừaaa"))
        assertTrue(VietnameseEngine.isValidElongatedVietnameseWord("trờiiii"))
        assertTrue(!VietnameseEngine.isValidElongatedVietnameseWord("aaaaa"))

        // 10. Chế độ COMMITTED (không gạch chân) vẫn rehydrate được
        val gboardEngine = VietnameseEngine().apply {
            renderMode = VietnameseEngine.RenderMode.COMMITTED
        }
        val gboardRec = RecordingInputConnection()
        assertTrue(!gboardEngine.useComposingSpan)
        assertTrue(gboardEngine.allowRehydrate)
        "hoaf".forEach { gboardEngine.onChar(it, gboardRec.ic) }
        assertEquals(0, gboardRec.calls.count { it.first == "setComposingText" })
        gboardEngine.commit(gboardRec.ic, " ")
        assertTrue(gboardEngine.rehydrateFromRing("hòa", gboardRec.ic))
        assertEquals("hòa", gboardEngine.composingText)
        gboardEngine.onChar('s', gboardRec.ic)
        assertEquals("hóa", gboardEngine.composingText)

        // 11. hông + lặp phím dấu (s/f/r/x/j) -> Backspace -> gõ lại dấu -> khôi phục đúng thanh
        val toneEscapeCases = listOf(
            's' to "hống",
            'f' to "hồng",
            'r' to "hổng",
            'x' to "hỗng",
            'j' to "hộng"
        )
        for ((toneKey, expected) in toneEscapeCases) {
            val te = VietnameseEngine()
            val tr = RecordingInputConnection()
            "hoong$toneKey$toneKey".forEach { te.onChar(it, tr.ic) }
            assertEquals("hông$toneKey", te.composingText)
            assertTrue(te.onBackspace(tr.ic))
            assertEquals("hông", te.composingText)
            te.onChar(toneKey, tr.ic)
            assertEquals(expected, te.composingText)
        }
    }

    @Test
    fun rehydrateFromRingWithTrailingCharDeleteAndTelexEdit() {
        val rec = RecordingInputConnection()
        val engine = VietnameseEngine().apply {
            renderMode = VietnameseEngine.RenderMode.COMPOSING
            allowRehydrate = true
        }

        "hoaf".forEach { engine.onChar(it, rec.ic) }
        assertEquals("hòa", engine.composingText)
        engine.commit(rec.ic, " ")
        assertTrue(!engine.isComposing)

        rec.calls.clear()
        val prevWord = "hòa"
        assertTrue(engine.rehydrateFromRing(prevWord, rec.ic, beforeLen = prevWord.length + 1, afterLen = 0))
        assertTrue(engine.isComposing)
        assertEquals("hòa", engine.composingText)

        val deletes = rec.calls.filter { it.first == "deleteSurroundingText" }
        assertEquals(1, deletes.size)
        assertEquals("${prevWord.length + 1}|0", deletes.first().second)
        val composings = rec.calls.filter { it.first == "setComposingText" }
        assertEquals(1, composings.size)
        assertEquals("hòa|1", composings.first().second)

        engine.onChar('s', rec.ic)
        assertEquals("hóa", engine.composingText)
    }

    @Test
    fun clipboardStoreSanitizesHiddenCharsAndUpdatesText() {
        val storeMap = mutableMapOf<String, Any?>()
        val fakeEditor = Proxy.newProxyInstance(
            android.content.SharedPreferences.Editor::class.java.classLoader,
            arrayOf(android.content.SharedPreferences.Editor::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "putString" -> storeMap[args[0] as String] = args[1]
                "remove" -> storeMap.remove(args[0] as String)
                "clear" -> storeMap.clear()
            }
            proxy
        } as android.content.SharedPreferences.Editor

        val fakePrefs = Proxy.newProxyInstance(
            android.content.SharedPreferences::class.java.classLoader,
            arrayOf(android.content.SharedPreferences::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getString" -> storeMap[args[0] as String] as? String ?: (args[1] as? String)
                "edit" -> fakeEditor
                else -> null
            }
        } as android.content.SharedPreferences

        val fakeContext = object : android.content.ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int) = fakePrefs
        }

        val store = com.vnchflex.vietkeyboard.ime.ClipboardStore(fakeContext)
        val now = 1_700_000_000_000L

        store.addClip("\u200B\u200C\u200D\uFEFF\u0007   \n\t ", now = now)
        assertEquals(0, store.getItems(now).size)

        store.addClip("  \u200BXin\uFEFF chào\u200D  ", now = now + 1000L)
        val itemsAfterAdd = store.getItems(now + 1000L)
        assertEquals(1, itemsAfterAdd.size)
        assertEquals("Xin chào", itemsAfterAdd.first().text)

        val itemId = itemsAfterAdd.first().id
        store.updateText(itemId, "Xin chào Việt Nam")
        val itemsAfterUpdate = store.getItems(now + 2000L)
        assertEquals(1, itemsAfterUpdate.size)
        assertEquals(itemId, itemsAfterUpdate.first().id)
        assertEquals("Xin chào Việt Nam", itemsAfterUpdate.first().text)

        store.updateText(itemId, "   ")
        assertEquals("Xin chào Việt Nam", store.getItems(now + 2000L).first().text)

        store.addClip("Mục thứ hai", now = now + 3000L)
        assertEquals(2, store.getItems(now + 3000L).size)
        store.delete(itemId)
        val remaining = store.getItems(now + 3000L)
        assertEquals(1, remaining.size)
        assertEquals("Mục thứ hai", remaining.first().text)
    }

    @Test
    fun clipboardStoreTogglePinAndOneHourTtlExpiration() {
        val storeMap = mutableMapOf<String, Any?>()
        val fakeEditor = Proxy.newProxyInstance(
            android.content.SharedPreferences.Editor::class.java.classLoader,
            arrayOf(android.content.SharedPreferences.Editor::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "putString" -> storeMap[args[0] as String] = args[1]
                "remove" -> storeMap.remove(args[0] as String)
                "clear" -> storeMap.clear()
            }
            proxy
        } as android.content.SharedPreferences.Editor

        val fakePrefs = Proxy.newProxyInstance(
            android.content.SharedPreferences::class.java.classLoader,
            arrayOf(android.content.SharedPreferences::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getString" -> storeMap[args[0] as String] as? String ?: (args[1] as? String)
                "edit" -> fakeEditor
                else -> null
            }
        } as android.content.SharedPreferences

        val fakeContext = object : android.content.ContextWrapper(null) {
            override fun getSharedPreferences(name: String?, mode: Int) = fakePrefs
        }

        val store = com.vnchflex.vietkeyboard.ime.ClipboardStore(fakeContext)
        val t0 = 1_700_000_000_000L
        val ttl = com.vnchflex.vietkeyboard.ime.ClipboardStore.UNPINNED_TTL_MS

        store.addClip("Mục cũ sẽ ghim", now = t0)
        store.addClip("Mục mới không ghim", now = t0 + 10_000L)

        val initialItems = store.getItems(now = t0 + 10_000L)
        assertEquals(2, initialItems.size)
        assertEquals("Mục mới không ghim", initialItems[0].text)
        assertEquals("Mục cũ sẽ ghim", initialItems[1].text)

        val pinnedId = initialItems[1].id
        store.togglePin(pinnedId)

        val afterPinItems = store.getItems(now = t0 + 20_000L)
        assertEquals(2, afterPinItems.size)
        assertEquals("Mục cũ sẽ ghim", afterPinItems[0].text)
        assertTrue(afterPinItems[0].isPinned)
        assertEquals("Mục mới không ghim", afterPinItems[1].text)
        assertTrue(!afterPinItems[1].isPinned)

        val atExactTtl = t0 + 10_000L + ttl
        assertEquals(2, store.getItems(now = atExactTtl).size)

        val afterTtl = atExactTtl + 1L
        val remainingItems = store.getItems(now = afterTtl)
        assertEquals(1, remainingItems.size)
        assertEquals("Mục cũ sẽ ghim", remainingItems[0].text)
        assertTrue(remainingItems[0].isPinned)

        store.togglePin(pinnedId)
        assertTrue(store.getItems(now = afterTtl).isEmpty())
    }

    @Test
    fun glideSwipeDoesNotDuplicateInitialLetterAndSupportsBilingualVietnameseMode() {
        val suggestion = SuggestionEngine(null)

        val loveInVn = GlideDecoder.decode(
            swipedKeys = "love",
            suggestionEngine = suggestion,
            prevWord1 = "i",
            prevWord2 = "",
            limit = 3,
            isVietnameseMode = true
        )
        assertEquals("love", loveInVn.firstOrNull())

        val helloInVn = GlideDecoder.decode(
            swipedKeys = "hello",
            suggestionEngine = suggestion,
            prevWord1 = "say",
            prevWord2 = "",
            limit = 3,
            isVietnameseMode = true
        )
        assertEquals("hello", helloInVn.firstOrNull())

        val chaoInVn = GlideDecoder.decode(
            swipedKeys = "chao",
            suggestionEngine = suggestion,
            prevWord1 = "xin",
            prevWord2 = "",
            limit = 3,
            isVietnameseMode = true
        )
        assertEquals("chào", chaoInVn.firstOrNull())
    }
}
