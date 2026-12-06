package com.vnchflex.vietkeyboard.ime.emoji

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

// Non-Compose port of Funput EmojiCategoryIcon + EmojiCategoryPaths (MIT). FLAGS removed.

internal class EmojiCategoryIconView(context: Context) : View(context) {
    var category: EmojiCategory = EmojiCategory.SMILEYS_PEOPLE
        set(value) { field = value; invalidate() }
    var tint: Int = android.graphics.Color.GRAY
        set(value) { field = value; paint.color = value; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.7f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = tint
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = width.coerceAtMost(height).toFloat() / 24f
        canvas.save()
        canvas.scale(s, s)
        val path = EmojiCategoryPaths.create(category)
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}

internal object EmojiCategoryPaths {
    fun create(category: EmojiCategory): Path = Path().apply {
        when (category) {
            EmojiCategory.RECENT -> clock()
            EmojiCategory.SMILEYS_PEOPLE -> smile()
            EmojiCategory.ANIMALS_NATURE -> leaf()
            EmojiCategory.FOOD_DRINK -> food()
            EmojiCategory.ACTIVITIES -> ball()
            EmojiCategory.TRAVEL_PLACES -> location()
            EmojiCategory.OBJECTS -> bulb()
            EmojiCategory.SYMBOLS -> heart()
        }
    }

    private fun Path.clock() {
        addOval(RectF(3.5f, 3.5f, 20.5f, 20.5f), Path.Direction.CW)
        moveTo(12f, 7f); lineTo(12f, 12f); lineTo(16f, 12f)
    }
    private fun Path.smile() {
        addOval(RectF(3.5f, 3.5f, 20.5f, 20.5f), Path.Direction.CW)
        addOval(RectF(7.4f, 8f, 8.6f, 9.2f), Path.Direction.CW); addOval(RectF(15.4f, 8f, 16.6f, 9.2f), Path.Direction.CW)
        moveTo(7.5f, 13f); cubicTo(9f, 17f, 15f, 17f, 16.5f, 13f)
    }
    private fun Path.leaf() {
        moveTo(5f, 18.5f); cubicTo(5f, 10f, 10f, 5f, 19f, 4.5f)
        cubicTo(18.5f, 13.5f, 13.5f, 18.5f, 5f, 18.5f)
        moveTo(6f, 18f); lineTo(15.5f, 8.5f)
    }
    private fun Path.food() {
        moveTo(5f, 4f); lineTo(5f, 10f); cubicTo(5f, 12f, 9f, 12f, 9f, 10f)
        lineTo(9f, 4f); moveTo(7f, 4f); lineTo(7f, 20f)
        moveTo(15f, 20f); lineTo(15f, 4f); cubicTo(20f, 7f, 19f, 13f, 15f, 13f)
    }
    private fun Path.ball() {
        addOval(RectF(3.5f, 3.5f, 20.5f, 20.5f), Path.Direction.CW)
        moveTo(12f, 3.5f); lineTo(12f, 20.5f)
        moveTo(4.5f, 8f); cubicTo(8f, 10f, 16f, 10f, 19.5f, 8f)
        moveTo(4.5f, 16f); cubicTo(8f, 14f, 16f, 14f, 19.5f, 16f)
    }
    private fun Path.location() {
        moveTo(12f, 21f); cubicTo(9f, 17f, 5.5f, 13f, 5.5f, 9.5f)
        cubicTo(5.5f, 1.5f, 18.5f, 1.5f, 18.5f, 9.5f)
        cubicTo(18.5f, 13f, 15f, 17f, 12f, 21f)
        addOval(RectF(9.5f, 7f, 14.5f, 12f), Path.Direction.CW)
    }
    private fun Path.bulb() {
        moveTo(9f, 17f); lineTo(9f, 15f); cubicTo(3f, 9f, 7f, 3f, 12f, 3f)
        cubicTo(17f, 3f, 21f, 9f, 15f, 15f); lineTo(15f, 17f)
        moveTo(9f, 19f); lineTo(15f, 19f); moveTo(10f, 21f); lineTo(14f, 21f)
    }
    private fun Path.heart() {
        moveTo(12f, 20f); cubicTo(9f, 17f, 4f, 13.5f, 4f, 8.5f)
        cubicTo(4f, 3f, 10f, 3f, 12f, 7f); cubicTo(14f, 3f, 20f, 3f, 12f, 20f)
    }
}
