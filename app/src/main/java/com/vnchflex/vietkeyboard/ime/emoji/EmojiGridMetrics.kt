package com.vnchflex.vietkeyboard.ime.emoji

import kotlin.math.floor

// Adapted from Funput EmojiGridMetrics (MIT).

internal object EmojiGridMetrics {
    const val CellDp = 44
    const val HorizontalInsetDp = 8

    fun columnsFor(widthDp: Float): Int =
        floor((widthDp - HorizontalInsetDp * 2) / CellDp).toInt().coerceIn(7, 10)
}
