package com.vnchflex.vietkeyboard.ime.emoji

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * v1.6 Full emoji keyboard, professional native (non-Compose) port of Funput `EmojiBrowserPanelView`.
 * - header search (`EmojiSearchIndex`)
 * - categorized sections (`EmojiSections`, RECENT + `EmojiCategory`, FLAGS removed)
 * - `EmojiCatalogLoader`, `EmojiGlyphSupportCache`, `EmojiRecentsStore`
 * - `EmojiGridMetrics`, `EmojiCategoryIconView`, custom `EmojiCell`
 * - bottom bar: ABC + categories + backspace
 *
 * NOTE: visual/TalkBack runtime not verified on device.
 */
class EmojiKeyboardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    var onEmojiSelected: (String) -> Unit = {}
    var onLettersRequested: () -> Unit = {}
    var onBackspaceRequested: () -> Unit = {}
    var onSearchFocusChanged: (Boolean) -> Unit = {}

    private val recents = EmojiRecentsStore(context)
    private var catalog: EmojiCatalog = EmojiCatalog.Empty
    private var index: EmojiSearchIndex = EmojiSearchIndex(emptyList())
    private var selectedCategory: EmojiCategory = EmojiCategory.SMILEYS_PEOPLE

    private val density = resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val cellSize = dp(EmojiGridMetrics.CellDp)

    private val header = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val searchInput = EditText(context).apply {
        hint = "Tìm emoji"
        textSize = 14f
        setSingleLine(true)
        background = GradientDrawable().apply { setColor(Color.TRANSPARENT); cornerRadius = dp(8).toFloat() }
        setPadding(dp(12), 0, dp(12), 0)
    }
    private val grid = GridView(context).apply {
        numColumns = EmojiGridMetrics.columnsFor((resources.displayMetrics.widthPixels / density))
        stretchMode = GridView.STRETCH_COLUMN_WIDTH
        setColumnWidth(cellSize)
        horizontalSpacing = dp(2); verticalSpacing = dp(2)
        setPadding(dp(8), dp(8), dp(8), dp(8))
        clipToPadding = false
        isHorizontalScrollBarEnabled = false
    }
    private val bottom = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val categoryRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val categoryScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(categoryRow); weightSum = 1f }

    private val adapter = EmojiAdapter()

    private val topDivider = View(context).apply { setBackgroundColor(Color.argb(40, 0, 0, 0)) }
    private val bottomDivider = View(context).apply { setBackgroundColor(Color.argb(40, 0, 0, 0)) }

    init {
        orientation = VERTICAL
        // header
        header.addView(searchInput, LayoutParams(0, dp(46), 1f))
        header.addView(View(context), LayoutParams(dp(1), dp(1))) // spacer
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)))
        // divider
        addView(topDivider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)))
        // content grid
        grid.adapter = adapter
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        // divider
        addView(bottomDivider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)))
        // bottom bar: ABC + categories + backspace
        bottom.addView(actionButton("ABC", "Về bàn phím") { onLettersRequested() }, LayoutParams(dp(52), dp(46)))
        bottom.addView(categoryScroll, LayoutParams(0, dp(46), 1f))
        bottom.addView(actionButton("⌫", "Xóa") { onBackspaceRequested() }, LayoutParams(dp(52), dp(46)))
        addView(bottom, LayoutParams(LayoutParams.MATCH_PARENT, dp(46)))

        buildCategoryBar()
        wireSearch()

        EmojiCatalogLoader.load(context) { loaded ->
            catalog = loaded.catalog
            index = loaded.searchIndex
            refresh()
        }
    }

    fun updateGridColumns(widthPx: Int) {
        grid.numColumns = EmojiGridMetrics.columnsFor(widthPx / density)
    }

    private fun actionButton(label: String, description: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label; gravity = Gravity.CENTER; textSize = 15f
            contentDescription = description; isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun buildCategoryBar() {
        categoryRow.removeAllViews()
        for (category in EmojiCategory.entries) {
            val cell = LinearLayout(context).apply {
                gravity = Gravity.CENTER; orientation = HORIZONTAL
                contentDescription = category.label; isClickable = true; isFocusable = true
                setOnClickListener { selectCategory(category) }
            }
            val icon = EmojiCategoryIconView(context).apply {
                this.category = category
                tint = if (category == selectedCategory) Color.rgb(26, 115, 232) else Color.GRAY
            }
            cell.addView(icon, LayoutParams(dp(22), dp(22)))
            categoryRow.addView(cell, LayoutParams(dp(44), dp(46)))
        }
    }

    private fun wireSearch() {
        searchInput.showSoftInputOnFocus = false
        searchInput.isFocusable = false
        searchInput.isFocusableInTouchMode = false
        searchInput.isClickable = true
        searchInput.setOnClickListener {
            onSearchFocusChanged(true)
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { refresh() }
        })
    }

    fun setSearchMode(searching: Boolean) {
        val bottomVis = if (searching) View.GONE else View.VISIBLE
        topDivider.visibility = View.VISIBLE
        grid.visibility = View.VISIBLE
        bottomDivider.visibility = bottomVis
        bottom.visibility = bottomVis
        if (searching) {
            searchInput.requestFocus()
        }
    }

    fun appendSearchText(text: String) {
        val editable = searchInput.text ?: return
        val start = searchInput.selectionStart.coerceAtLeast(0)
        val end = searchInput.selectionEnd.coerceAtLeast(0)
        val min = minOf(start, end)
        val max = maxOf(start, end)
        editable.replace(min, max, text)
    }

    fun backspaceSearchText() {
        val editable = searchInput.text ?: return
        val start = searchInput.selectionStart.coerceAtLeast(0)
        val end = searchInput.selectionEnd.coerceAtLeast(0)
        if (start != end) {
            editable.delete(minOf(start, end), maxOf(start, end))
        } else if (start > 0) {
            editable.delete(start - 1, start)
        }
    }

    fun confirmSearch() {
        setSearchMode(false)
        refresh()
    }

    fun reset() {
        if (!searchInput.text.isNullOrEmpty()) {
            searchInput.setText("")
        }
        setSearchMode(false)
        refresh()
    }

    fun selectCategory(category: EmojiCategory) {
        selectedCategory = category
        buildCategoryBar()
        refresh()
    }

    private fun refresh() {
        val query = searchInput.text?.toString().orEmpty()
        val items = if (query.isNotBlank()) {
            index.search(query, 256).map { it.glyph }
        } else {
            currentSectionGlyphs()
        }
        adapter.setItems(items)
    }

    private fun currentSectionGlyphs(): List<String> {
        val sections = EmojiSections.from(catalog, recents.glyphs())
        if (selectedCategory != EmojiCategory.RECENT) {
            return sections.values.firstOrNull { it.category == selectedCategory }?.items?.map { it.glyph }
                ?: sections.values.flatMap { sec -> sec.items.map { it.glyph } }
        }
        return sections.values.flatMap { sec -> sec.items.map { it.glyph } }
    }

    /** Sectioned classified list (Funput `EmojiSections`), exposed for hosts that want categorized sections. */
    internal fun classifiedSections(): List<EmojiSection> =
        EmojiSections.from(catalog, recents.glyphs()).values

    private fun onEmojiClicked(glyph: String) {
        recents.record(glyph)
        onEmojiSelected(glyph)
    }

    private inner class EmojiAdapter : BaseAdapter() {
        private var items: List<String> = emptyList()
        fun setItems(newItems: List<String>) { items = newItems; notifyDataSetChanged() }
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any? = items.getOrNull(position)
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val tv = (convertView as? TextView) ?: TextView(context).apply {
                textSize = 22f; gravity = Gravity.CENTER; includeFontPadding = false; setPadding(0, 0, 0, 0)
            }
            val glyph = items.getOrNull(position).orEmpty()
            tv.text = glyph
            tv.contentDescription = glyph
            tv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cellSize)
            tv.setOnClickListener { onEmojiClicked(glyph) }
            return tv
        }
    }
}
