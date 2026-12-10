package com.vnchflex.vietkeyboard.ime

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.PopupWindow
import com.vnchflex.vietkeyboard.R
import com.vnchflex.vietkeyboard.ime.emoji.EmojiCatalogContent
import com.vnchflex.vietkeyboard.ime.emoji.EmojiCatalogLoader
import com.vnchflex.vietkeyboard.ime.emoji.EmojiKeyboardView

/**
 * Manages the floating emoji picker popup and its inline search-mode resizing.
 */
class EmojiPanelController(
    private val context: Context,
    private val onEmojiSelected: (View, String) -> Unit,
    private val onBackspace: () -> Unit,
    private val keyboardHeightProvider: () -> Int,
) {
    var isSearchActive: Boolean = false
        private set

    private var activeView: EmojiKeyboardView? = null
    private var activePopup: PopupWindow? = null
    private var inlineRoot: android.view.ViewGroup? = null
    private var inlineOnClosed: (() -> Unit)? = null

    fun show(anchor: View) {
        EmojiCatalogLoader.load(context) { content ->
            showGridPopup(anchor, content)
        }
    }

    fun showInline(
        root: android.view.ViewGroup,
        canvas: View?,
        topStrip: View?,
        onClosed: () -> Unit
    ) {
        EmojiCatalogLoader.load(context) { _ ->
            dismiss()
            val density = context.resources.displayMetrics.density
            val heightPx = root.height.takeIf { it > 0 } ?: (keyboardHeightProvider().takeIf { it > 0 } ?: (260 * density).toInt())
            val emojiView = EmojiKeyboardView(context).apply {
                onEmojiSelected = { emoji ->
                    this@EmojiPanelController.onEmojiSelected(this, emoji)
                }
                onBackspaceRequested = {
                    if (isSearchActive) {
                        backspaceSearchText()
                    } else {
                        onBackspace()
                    }
                }
                onLettersRequested = { dismiss() }
                onSearchFocusChanged = { searching ->
                    isSearchActive = searching
                    setSearchMode(searching)
                    if (searching) {
                        layoutParams = android.widget.LinearLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            (104 * density).toInt()
                        )
                        canvas?.visibility = View.VISIBLE
                    } else {
                        layoutParams = android.widget.LinearLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            heightPx
                        )
                        canvas?.visibility = View.GONE
                    }
                }
            }
            activeView = emojiView
            inlineRoot = root
            inlineOnClosed = onClosed
            topStrip?.visibility = View.GONE
            canvas?.visibility = View.GONE
            root.addView(
                emojiView,
                0,
                android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    heightPx
                )
            )
        }
    }

    fun appendSearchText(text: String) {
        activeView?.appendSearchText(text)
    }

    fun backspaceSearchText() {
        activeView?.backspaceSearchText()
    }

    fun confirmSearch() {
        isSearchActive = false
        activeView?.confirmSearch()
        val dm = context.resources.displayMetrics
        val density = dm.density
        val widthPx = (360 * density).toInt()
        val heightPx = (280 * density).toInt()
        val fullBottomOffset = (56 * density).toInt()
        val x = ((dm.widthPixels - widthPx) / 2).coerceAtLeast(0)
        val y = (dm.heightPixels - fullBottomOffset - heightPx).coerceAtLeast(0)
        activePopup?.isOutsideTouchable = true
        activePopup?.update(x, y, widthPx, heightPx)
    }

    fun dismiss() {
        isSearchActive = false
        activePopup?.dismiss()
        activePopup = null
        val view = activeView
        val root = inlineRoot
        val onClosed = inlineOnClosed
        activeView = null
        inlineRoot = null
        inlineOnClosed = null
        if (view != null && root != null) {
            root.removeView(view)
            onClosed?.invoke()
        }
    }

    private fun showGridPopup(anchor: View, @Suppress("UNUSED_PARAMETER") content: EmojiCatalogContent) {
        val dm = context.resources.displayMetrics
        val density = dm.density
        val widthPx = (360 * density).toInt()
        val heightPx = (280 * density).toInt()
        val searchBarHeightPx = (104 * density).toInt()
        val fullBottomOffset = (56 * density).toInt()
        val searchBottomOffset = keyboardHeightProvider().takeIf { it > 0 } ?: (260 * density).toInt()
        val centerX = ((dm.widthPixels - widthPx) / 2).coerceAtLeast(0)
        var popupRef: PopupWindow? = null

        val emojiView = EmojiKeyboardView(context).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            background = GradientDrawable().apply {
                setColor(context.getColor(R.color.keyboard_bg))
                cornerRadius = 20f * density
                setStroke((1f * density).toInt(), Color.argb(48, 0, 0, 0))
            }
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BOUNDS
            updateGridColumns(widthPx)
            onEmojiSelected = { emoji ->
                isSearchActive = false
                popupRef?.dismiss()
                this@EmojiPanelController.onEmojiSelected(this, emoji)
            }
            onLettersRequested = { popupRef?.dismiss() }
            onBackspaceRequested = onBackspace
            onSearchFocusChanged = { searching ->
                isSearchActive = searching
                setSearchMode(searching)
                if (searching) {
                    val y = (dm.heightPixels - searchBottomOffset - searchBarHeightPx).coerceAtLeast(0)
                    popupRef?.isOutsideTouchable = false
                    popupRef?.update(centerX, y, widthPx, searchBarHeightPx)
                } else {
                    val y = (dm.heightPixels - fullBottomOffset - heightPx).coerceAtLeast(0)
                    popupRef?.isOutsideTouchable = true
                    popupRef?.update(centerX, y, widthPx, heightPx)
                }
            }
        }

        val popup = PopupWindow(emojiView, widthPx, heightPx, false).apply {
            isOutsideTouchable = true
            isTouchable = true
            isClippingEnabled = true
            setBackgroundDrawable(GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = 20f * density
            })
            setOnDismissListener {
                isSearchActive = false
                activeView = null
                activePopup = null
            }
        }
        popupRef = popup
        activeView = emojiView
        activePopup = popup
        isSearchActive = false
        popup.showAtLocation(anchor.rootView, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, fullBottomOffset)
    }
}
