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
    private var isKaomojiMode = false
    private var isSearchingState = false
    private lateinit var emojiTabButton: TextView
    private lateinit var kaomojiTabButton: TextView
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
        hint = context.getString(com.vnchflex.vietkeyboard.R.string.emoji_search_hint)
        textSize = 13f
        setSingleLine(true)
        background = GradientDrawable().apply {
            setColor(Color.argb(28, 128, 128, 128))
            cornerRadius = dp(18).toFloat()
        }
        setPadding(dp(12), dp(6), dp(12), dp(6))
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
        // top bar (Gboard): ↩ + pill Search + Category icons
        header.addView(actionButton("↩", "Quay lại", 20f, true) {
            if (isSearchingState) {
                confirmSearch()
                onSearchFocusChanged(false)
            } else {
                onLettersRequested()
            }
        }, LayoutParams(dp(36), dp(46)))
        header.addView(searchInput, LayoutParams(dp(92), dp(34)).apply {
            marginEnd = dp(2)
        })
        header.addView(categoryScroll, LayoutParams(0, dp(46), 1f))
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))
        // divider
        addView(topDivider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)))
        // content grid
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, position, _ ->
            val glyph = adapter.getItem(position) as? String ?: return@setOnItemClickListener
            if (glyph.isNotEmpty()) onEmojiClicked(glyph)
        }
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        // divider
        addView(bottomDivider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)))
        // bottom bar (Gboard): ABC + Emoji tab + Kaomoji (:-) tab + Backspace
        bottom.addView(actionButton("ABC", "Về bàn phím") { onLettersRequested() }, LayoutParams(dp(56), dp(46)))
        emojiTabButton = actionButton("😊", "Emoji") { setKaomojiMode(false) }
        kaomojiTabButton = actionButton(":-)", "Kaomoji") { setKaomojiMode(true) }
        bottom.addView(emojiTabButton, LayoutParams(0, dp(38), 1f).apply {
            marginStart = dp(4); marginEnd = dp(4)
        })
        bottom.addView(kaomojiTabButton, LayoutParams(0, dp(38), 1f).apply {
            marginStart = dp(4); marginEnd = dp(4)
        })
        bottom.addView(actionButton("⌫", "Xóa") { onBackspaceRequested() }, LayoutParams(dp(56), dp(46)))
        addView(bottom, LayoutParams(LayoutParams.MATCH_PARENT, dp(48)))

        updateTabStyles()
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

    private fun actionButton(
        label: String,
        description: String,
        sizeSp: Float = 15f,
        bold: Boolean = false,
        onClick: () -> Unit
    ): TextView =
        TextView(context).apply {
            text = label; gravity = Gravity.CENTER; textSize = sizeSp
            if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
            contentDescription = description; isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }

    private val kaomojiList = listOf(
        // Happy & Joy
        "(◕‿◕)", "(✿◠‿◠)", "(≧∇≦)/", "(ﾉ◕ヮ◕)ﾉ*:･ﾟ✧", "(^▽^)", "(⌒‿⌒)", "(☆▽☆)", "(o^▽^o)",
        "(*^▽^*)", "( ´ ▽ ` )", "(´∀｀)", "(＾▽＾)", "٩(◕‿◕｡)۶", "\\(^ヮ^)/", "(ﾉ´ヮ`)ﾉ*: ･ﾟ", "(*≧ω≦*)",
        "(o･ω･o)", "(^人^)", "(^ω^)", "(・∀・)", "(￣▽￣)", "(´ω｀)", "(*´▽`*)", "(^ー^)",
        // Love & Cute
        "(｡♥‿♥｡)", "(つ≧▽≦)つ", "(づ｡◕‿‿◕｡)づ", "(づ￣ ³￣)づ", "(♥ω♥*)", "(♡˙︶˙♡)", "(´ε｀ )♡", "( ´ ▽ ` ).｡ｏ♡",
        "(*˘︶˘*).｡.:*♡", "(◍•ᴗ•◍)❤", "(◕‿◕)♡", "(´,,•ω•,,)♡", "(*^3^)/~☆", "( ˘ ³˘)♥", "(ʃƪ˘³˘)", "(灬º‿º灬)♡",
        // Wink & Smug & Cool
        "(^_−)☆", "(¬‿¬)", "(☞ﾟヮﾟ)☞", "☜(ﾟヮﾟ☜)", "(•_•)", "( •_•)>⌐■-■", "(⌐■_■)", "(￣ー￣)",
        "(￣ω￣)", "(¬_¬ )", "(͡° ͜ʖ ͡°)", "(✧ω✧)", "(☆ω☆)", "(－‿－)", "(￣▽￣)ノ", "(´-ω-`)",
        // Shrug & Confused & Surprised
        "¯\\_(ツ)_/¯", "¯\\(°_o)/¯", "(⊙_⊙;)", "(O_O;)", "(°o°)", "(・_・;)", "(・・?", "(；一_一)",
        "(・_・)", "(゜o゜)", "(@_@)", "(⊙_◎)", "(°ロ°)!", "(ﾟДﾟ;)", "Σ(°△°|||)", "(・・;)",
        // Sad & Crying
        "(╥﹏╥)", "(ಥ﹏ಥ)", "(T_T)", "(;_;)", "(ToT)", "(ノ_<。)", "(´；ω；`)", "(っ˘̩╭╮˘̩)っ",
        "(｡•́︿•̀｡)", "(´-﹏-`；)", "(╯︵╰,)", "(μ_μ)", "(っ´ω`)ﾉ(╥ω╥)", "(；へ：)", "(´Д⊂ヽ", "(´･_･`)",
        // Angry & Table Flip
        "(╯°□°）╯︵ ┻━┻", "┬─┬ ノ( ゜-゜ノ)", "┻━┻ ︵ヽ(`Д´)ﾉ︵ ┻━┻", "(ง'̀-'́)ง", "(╬ಠ益ಠ)", "(눈_눈)", "(｀ε´)", "(ﾒ` ﾛ ´)",
        "凸(｀0´)凸", "(҂ `з´ )", "(；￣Д￣)", "(￣^￣)", "( `ε´ )", "(＃`Д´)", "o(>< )o", "(>_<)",
        // Animals & Misc
        "ʕ•ᴥ•ʔ", "ʕ •ᴥ• ʔ", "(^・x・^)", "(=^･ω･^=)", "(=^･ｪ･^=)", "(U・x・U)", "(・⊝・)", "<コ:彡",
        "／(≧ x ≦)＼", "( ´(00)ˋ )", "▼・ᴥ・▼", "૮ ・ﻌ・ა", "♪┏(・o･)┛♪", "♪┗(・o･)┓♪", "(っ•̀ω•́)っ✎⁾⁾", "(ง •̀_•́)ง"
    )

    private fun updateTabStyles() {
        val activeBg = GradientDrawable().apply {
            setColor(Color.argb(40, 26, 115, 232))
            cornerRadius = dp(19).toFloat()
        }
        val inactiveBg = GradientDrawable().apply {
            setColor(Color.argb(18, 128, 128, 128))
            cornerRadius = dp(19).toFloat()
        }
        emojiTabButton.background = if (!isKaomojiMode) activeBg else inactiveBg
        kaomojiTabButton.background = if (isKaomojiMode) activeBg else inactiveBg
        emojiTabButton.alpha = if (!isKaomojiMode) 1.0f else 0.7f
        kaomojiTabButton.alpha = if (isKaomojiMode) 1.0f else 0.7f
    }

    private fun setKaomojiMode(enabled: Boolean) {
        if (isKaomojiMode == enabled) return
        isKaomojiMode = enabled
        updateTabStyles()
        if (isKaomojiMode) {
            grid.numColumns = 3
            adapter.setItems(kaomojiList)
            categoryScroll.visibility = View.INVISIBLE
        } else {
            grid.numColumns = EmojiGridMetrics.columnsFor((resources.displayMetrics.widthPixels / density))
            categoryScroll.visibility = View.VISIBLE
            buildCategoryBar()
            refresh()
        }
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
            cell.addView(icon, LayoutParams(dp(20), dp(20)))
            categoryRow.addView(cell, LayoutParams(dp(36), dp(46)))
        }
    }

    private fun wireSearch() {
        searchInput.showSoftInputOnFocus = false
        searchInput.isFocusable = true
        searchInput.isFocusableInTouchMode = true
        searchInput.isClickable = true
        searchInput.setOnClickListener {
            onSearchFocusChanged(true)
        }
        searchInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus && !isSearchingState) {
                onSearchFocusChanged(true)
            }
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { refresh() }
        })
    }

    fun setSearchMode(searching: Boolean) {
        isSearchingState = searching
        val bottomVis = if (searching) View.GONE else View.VISIBLE
        topDivider.visibility = View.VISIBLE
        grid.visibility = View.VISIBLE
        bottomDivider.visibility = bottomVis
        bottom.visibility = bottomVis
        categoryScroll.visibility = if (searching || isKaomojiMode) View.GONE else View.VISIBLE
        (searchInput.layoutParams as? LayoutParams)?.let { lp ->
            lp.width = if (searching) 0 else dp(92)
            lp.weight = if (searching) 1f else 0f
            searchInput.layoutParams = lp
        }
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
            return tv
        }
    }
}
