package com.vnchflex.vietkeyboard.engine

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import org.json.JSONArray
import java.io.File
import java.nio.LongBuffer

/**
 * Bộ sửa lỗi dấu thanh & chánh tả Tiếng Việt 100% offline chạy trên ONNX Runtime Android.
 * Tự động nạp `vi_corrector.onnx` + `vi_corrector_vocab.json` từ `filesDir/models/` hoặc `assets/` nếu có.
 */
class OnnxVietnameseCorrector(private val context: Context) {

    var modernOrthography: Boolean = false

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var char2Id: Map<Char, Int> = emptyMap()
    private var id2Char: List<Char> = emptyList()

    @Volatile
    var isReady: Boolean = false
        private set

    fun initAsync(onLoaded: ((Boolean) -> Unit)? = null) {
        Thread {
            val ok = runCatching {
                val vocabRaw = loadVocabText() ?: return@runCatching false
                val arr = JSONArray(vocabRaw)
                val list = ArrayList<Char>(arr.length())
                val map = HashMap<Char, Int>(arr.length())
                for (i in 0 until arr.length()) {
                    val token = arr.getString(i)
                    val ch = if (token.length == 1) token[0] else '\u0000'
                    list.add(ch)
                    if (token.length == 1) map[ch] = i
                }
                id2Char = list
                char2Id = map

                val modelBytes = loadModelBytes() ?: return@runCatching false
                val ortEnv = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                env = ortEnv
                session = ortEnv.createSession(modelBytes, opts)
                isReady = true
                true
            }.getOrDefault(false)
            onLoaded?.invoke(ok)
        }.start()
    }

    /**
     * Sửa lỗi dấu & chánh tả cho một câu hoặc đoạn văn bản (tự động chia nhỏ theo ranh giới câu/từ nếu > 128 ký tự).
     */
    fun correctSentence(input: String): String {
        if (!isReady || input.isBlank()) return input
        val rawOut = if (input.length <= 128) {
            correctChunk(input)
        } else {
            val sb = StringBuilder(input.length)
            var start = 0
            while (start < input.length) {
                var end = (start + 128).coerceAtMost(input.length)
                if (end < input.length) {
                    val lastBreak = input.lastIndexOfAny(charArrayOf('\n', '.', '!', '?', ' '), startIndex = end - 1)
                    if (lastBreak > start + 32) {
                        end = lastBreak + 1
                    }
                }
                sb.append(correctChunk(input.substring(start, end)))
                start = end
            }
            sb.toString()
        }
        return applyOrthographyStyle(rawOut)
    }

    companion object {
        private val WORD_REGEX = Regex("[\\p{L}]+")
        private val OA_MODERN_REGEX = Regex("(?i)(?<![q])([òóỏõọ])a$")
        private val OE_MODERN_REGEX = Regex("(?i)(?<![q])([òóỏõọ])e$")
        private val UY_MODERN_REGEX = Regex("(?i)(?<![q])([ùúủũụ])y$")
    }

    private fun applyOrthographyStyle(text: String): String {
        return WORD_REGEX.replace(text) { match ->
            val w = match.value
            if (!modernOrthography) {
                var res = w
                    .replace("oà", "òa").replace("oá", "óa").replace("oả", "ỏa").replace("oã", "õa").replace("oạ", "ọa")
                    .replace("Oà", "Òa").replace("Oá", "Óa").replace("Oả", "Ỏa").replace("Oã", "Õa").replace("Oạ", "Ọa")
                    .replace("oè", "òe").replace("oé", "óe").replace("oẻ", "ỏe").replace("oẽ", "õe").replace("oẹ", "ọe")
                    .replace("Oè", "Òe").replace("Oé", "Óe").replace("Oẻ", "Ỏe").replace("Oẽ", "Õe").replace("Oẹ", "Ọe")
                    .replace("ưà", "ừa").replace("ưá", "ứa").replace("ưả", "ửa").replace("ưã", "ữa").replace("ưạ", "ựa")
                    .replace("Ưà", "Ừa").replace("Ưá", "Ứa").replace("Ưả", "Ửa").replace("Ưã", "Ữa").replace("Ưạ", "Ựa")
                if (!res.startsWith("qu", ignoreCase = true)) {
                    res = res
                        .replace("uỳ", "ùy").replace("uý", "úy").replace("uỷ", "ủy").replace("uỹ", "ũy").replace("uỵ", "ụy")
                        .replace("Uỳ", "Ùy").replace("Uý", "Úy").replace("Uỷ", "Ủy").replace("Uỹ", "Ũy").replace("Uỵ", "Ụy")
                }
                res
            } else {
                w.replace(OA_MODERN_REGEX) { m ->
                    when (m.groupValues[1]) {
                        "ò" -> "oà"; "ó" -> "oá"; "ỏ" -> "oả"; "õ" -> "oã"; "ọ" -> "oạ"
                        "Ò" -> "Oà"; "Ó" -> "Oá"; "Ỏ" -> "Oả"; "Õ" -> "Oã"; else -> "Oạ"
                    }
                }.replace(OE_MODERN_REGEX) { m ->
                    when (m.groupValues[1]) {
                        "ò" -> "oè"; "ó" -> "oé"; "ỏ" -> "oẻ"; "õ" -> "oẽ"; "ọ" -> "oẹ"
                        "Ò" -> "Oè"; "Ó" -> "Oé"; "Ỏ" -> "Oẻ"; "Õ" -> "Oẽ"; else -> "Oẹ"
                    }
                }.replace(UY_MODERN_REGEX) { m ->
                    when (m.groupValues[1]) {
                        "ù" -> "uỳ"; "ú" -> "uý"; "ủ" -> "uỷ"; "ũ" -> "uỹ"; "ụ" -> "uỵ"
                        "Ù" -> "Uỳ"; "Ú" -> "Uý"; "Ủ" -> "Uỷ"; "Ũ" -> "Uỹ"; else -> "Uỵ"
                    }
                }
            }
        }
    }

    private fun correctChunk(input: String): String {
        val ortEnv = env ?: return input
        val ortSession = session ?: return input
        if (!isReady || input.isBlank()) return input

        val trimmed = input.take(128)
        val seqLen = trimmed.length
        val inputIds = LongArray(seqLen) { idx ->
            (char2Id[trimmed[idx]] ?: 1).toLong() // 1 = <UNK>
        }

        val shape = longArrayOf(1L, seqLen.toLong())
        val tensor = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(inputIds), shape)

        return tensor.use { inTensor ->
            ortSession.run(mapOf("input_ids" to inTensor)).use { outputs ->
                @Suppress("UNCHECKED_CAST")
                val logits = outputs[0].value as Array<Array<FloatArray>> // [1, seqLen, vocabSize]
                val sb = StringBuilder(seqLen)
                for (t in 0 until seqLen) {
                    val srcChar = trimmed[t]
                    if (!srcChar.isLetter()) {
                        sb.append(srcChar)
                        continue
                    }
                    val srcBase = DiacriticUtils.strip(srcChar.toString()).lowercase()
                    val scores = logits[0][t]
                    var bestId = -1
                    var bestScore = Float.NEGATIVE_INFINITY
                    for (v in 2 until scores.size) { // Bỏ qua <PAD>=0 và <UNK>=1
                        val candChar = id2Char.getOrNull(v) ?: continue
                        if (candChar == '\u0000' || !candChar.isLetter()) continue
                        val candBase = DiacriticUtils.strip(candChar.toString()).lowercase()
                        if (candBase != srcBase) continue
                        if (scores[v] > bestScore) {
                            bestScore = scores[v]
                            bestId = v
                        }
                    }
                    val outChar = if (bestId >= 0) id2Char[bestId] else srcChar
                    sb.append(
                        if (srcChar.isUpperCase()) outChar.uppercaseChar() else outChar.lowercaseChar()
                    )
                }
                sb.toString()
            }
        }
    }

    private fun loadModelBytes(): ByteArray? {
        val externalFile = File(context.filesDir, "models/vi_corrector.onnx")
        if (externalFile.exists()) return externalFile.readBytes()
        return runCatching {
            context.assets.open("vi_corrector.onnx").use { it.readBytes() }
        }.getOrNull()
    }

    private fun loadVocabText(): String? {
        val externalVocab = File(context.filesDir, "models/vi_corrector_vocab.json")
        if (externalVocab.exists()) return externalVocab.readText(Charsets.UTF_8)
        return runCatching {
            context.assets.open("vi_corrector_vocab.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()
    }

    fun reload(onLoaded: ((Boolean) -> Unit)? = null) {
        close()
        initAsync(onLoaded)
    }

    fun close() {
        isReady = false
        runCatching { session?.close() }
        session = null
    }
}
