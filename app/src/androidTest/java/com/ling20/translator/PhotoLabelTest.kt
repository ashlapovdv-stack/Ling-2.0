package com.ling20.translator

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoLabelTest {
    @Test fun fitsLongTranslationBesideValueAndAboveNextRow() {
        val source = Rect(30, 40, 65, 67)
        val value = Rect(152, 42, 192, 64)
        val nextRow = Rect(30, 65, 89, 83)
        val slot = photoLabelSlot(source, listOf(source, value, nextRow), 300, 180)
        assertEquals(Rect(30, 40, 152, 65), slot)
        val text = "Допустимая рабочая температура"
        for (scale in listOf(0.5f, 1f, 2f)) {
            val width = (slot.width() * scale).toInt()
            val height = (slot.height() * scale).toInt()
            val layout = fitPhotoLabel(text, width, height, 24f)
            assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
            assertTrue(layout.height <= height)
            assertTrue(layout.width <= width)
            assertTrue((0 until layout.lineCount).all { layout.getEllipsisCount(it) == 0 })
        }
    }

    @Test fun protectsNumbersUnderTallSourceAndFitsAtRightEdge() {
        val source = Rect(154, 32, 169, 90)
        val values = listOf(Rect(177, 30, 200, 48), Rect(177, 48, 200, 70))
        val slot = photoLabelSlot(source, values + source, 200, 100)
        assertTrue(values.none { Rect.intersects(it, slot) })
        val last = Rect(183, 90, 198, 100)
        assertEquals(200, photoLabelSlot(last, listOf(last), 200, 100).right)
    }
}
