package com.ling20.translator

import android.graphics.Paint
import android.graphics.Rect
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal fun photoLabelSlot(source: Rect, lines: List<Rect>, width: Int, height: Int): Rect {
    val left = source.left.coerceIn(0, width)
    val top = source.top.coerceIn(0, height)
    var right = min(width, left + max(source.width() * 2, source.height() * 12))
    var bottom = source.bottom.coerceIn(top, height)
    // Include original numbers and untranslated cells as obstacles.
    for (other in lines) {
        val overlap = min(bottom, other.bottom) - max(top, other.top)
        if (other.left > left && overlap > 0 && overlap * 2 >= min(source.height(), other.height())) {
            right = min(right, other.left)
        }
    }
    for (other in lines) {
        if (other.top > top && other.top < bottom && other.right > left && other.left < right) {
            bottom = other.top
        }
    }
    return Rect(left, top, right, bottom)
}

internal fun fitPhotoLabel(text: String, width: Int, height: Int, maxFontPx: Float): StaticLayout {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK }
    fun measure(size: Float): StaticLayout {
        paint.textSize = size
        val natural = ceil(Layout.getDesiredWidth(text, paint).toDouble()).toInt().coerceIn(1, width)
        return StaticLayout.Builder.obtain(text, 0, text.length, TextPaint(paint), natural)
            .setIncludePad(false)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
            .build()
    }
    var high = min(maxFontPx, height * 0.84f).coerceAtLeast(1f)
    val largest = measure(high)
    if (largest.height <= height) return largest
    var low = 0.25f
    var best = measure(low)
    repeat(8) {
        val mid = (low + high) / 2
        val layout = measure(mid)
        if (layout.height <= height) {
            best = layout
            low = mid
        } else high = mid
    }
    return best
}
