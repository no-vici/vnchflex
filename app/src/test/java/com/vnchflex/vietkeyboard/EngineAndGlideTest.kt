package com.vnchflex.vietkeyboard

import com.vnchflex.vietkeyboard.engine.VietnameseEngine
import com.vnchflex.vietkeyboard.ime.GlideDecoder
import com.vnchflex.vietkeyboard.suggestion.SuggestionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

        // 4. Đồng bộ chuẩn hóa chánh tả trong SuggestionEngine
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
}
