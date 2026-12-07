package com.vnchflex.vietkeyboard.ime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class ClipboardItem(
    val id: String,
    val text: String,
    val timestamp: Long,
    val isPinned: Boolean = false
)

/**
 * Persistent Gboard-style clipboard history store.
 * - Unpinned items expire automatically after 1 hour (3,600,000 ms).
 * - Pinned items are kept indefinitely and sorted before unpinned items.
 */
class ClipboardStore(context: Context) {
    private val prefs = context.getSharedPreferences("vnchflex_clipboard", Context.MODE_PRIVATE)
    private var cachedItems: MutableList<ClipboardItem>? = null

    companion object {
        private const val KEY_ITEMS = "clipboard_items_json"
        const val UNPINNED_TTL_MS = 60L * 60L * 1000L // 1 hour
        const val MAX_ITEMS = 20
    }

    @Synchronized
    fun getItems(now: Long = System.currentTimeMillis()): List<ClipboardItem> {
        val raw = loadRaw()
        val valid = raw.filter { it.isPinned || (now - it.timestamp) <= UNPINNED_TTL_MS }
        if (valid.size != raw.size) {
            saveRaw(valid)
        }
        return valid.sortedWith(
            compareByDescending<ClipboardItem> { it.isPinned }
                .thenByDescending { it.timestamp }
        )
    }

    @Synchronized
    fun addClip(text: String, now: Long = System.currentTimeMillis()) {
        // Loại bỏ ký tự zero-width / điều khiển vô hình gây ra entry trắng trơn
        val sanitized = text
            .replace(Regex("[\\u200B-\\u200D\\uFEFF\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), "")
            .trim()
        if (sanitized.isEmpty()) return

        val current = loadRaw()
            .filter { it.isPinned || (now - it.timestamp) <= UNPINNED_TTL_MS }
            .toMutableList()
        val existingIdx = current.indexOfFirst { it.text == sanitized }
        if (existingIdx >= 0) {
            val existing = current.removeAt(existingIdx)
            current.add(0, existing.copy(timestamp = now))
        } else {
            val baseId = "clip_${now}_${sanitized.hashCode()}"
            val id = if (current.any { it.id == baseId }) "${baseId}_${System.nanoTime()}" else baseId
            current.add(0, ClipboardItem(id = id, text = sanitized, timestamp = now, isPinned = false))
        }
        // Keep pinned items + most recent unpinned up to MAX_ITEMS
        val pinned = current.filter { it.isPinned }
        val unpinned = current.filter { !it.isPinned }.take((MAX_ITEMS - pinned.size).coerceAtLeast(0))
        saveRaw(pinned + unpinned)
    }

    @Synchronized
    fun togglePin(id: String) {
        val current = loadRaw().map {
            if (it.id == id) it.copy(isPinned = !it.isPinned) else it
        }
        saveRaw(current)
    }

    @Synchronized
    fun delete(id: String) {
        val current = loadRaw().filterNot { it.id == id }
        saveRaw(current)
    }

    @Synchronized
    fun updateText(id: String, newText: String) {
        if (newText.isBlank()) return
        val current = loadRaw().map {
            if (it.id == id) it.copy(text = newText) else it
        }
        saveRaw(current)
    }

    private fun loadRaw(): List<ClipboardItem> {
        cachedItems?.let { return it.toList() }
        val json = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        val parsed = try {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val text = obj.optString("text", "")
                    if (text.isBlank()) continue
                    add(
                        ClipboardItem(
                            id = obj.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                            text = text,
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                            isPinned = obj.optBoolean("isPinned", false)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
        cachedItems = parsed.toMutableList()
        return parsed
    }

    private fun saveRaw(items: List<ClipboardItem>) {
        cachedItems = items.toMutableList()
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("text", item.text)
                    put("timestamp", item.timestamp)
                    put("isPinned", item.isPinned)
                }
            )
        }
        prefs.edit().putString(KEY_ITEMS, arr.toString()).apply()
    }
}
