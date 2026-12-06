package com.ling20.translator

import android.graphics.PointF
import com.paddle.ocr.model.OCRBox
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoTranslationTest {
    @Test fun publishesEachLineAndSkipsOnlyStandaloneValues() = runBlocking {
        val texts = listOf("流量", "35 mg", "10%", "出口 22 V", "译文")
        val regions = texts.mapIndexed { index, text ->
            val y = index * 20f
            val box = OCRBox(listOf(PointF(0f, y), PointF(80f, y), PointF(80f, y + 10), PointF(0f, y + 10)))
            PhotoRegion(box, listOf(Reading(text, 1f, "ch")), 960)
        }
        val calls = mutableListOf<String>()
        val engine = object : TranslationEngine {
            override val isReady = true
            override val loadedModelName = "test"
            override fun translate(text: String, source: Language, target: Language): String {
                calls += text
                return when (text) {
                    "流量" -> "Расход"
                    "出口 22 V" -> text
                    else -> "Перевод"
                }
            }
        }
        val states = mutableListOf<PhotoTranslation>()
        translateCameraOcrBlocks(engine, CameraOcrResult(80, 100, regions, regions, 1),
            null, Language.RUSSIAN) { states += it }
        assertEquals(listOf("流量", "出口 22 V", "译文"), calls)
        assertEquals(listOf(0, 1, 2, 3), states.map { it.processed })
        assertEquals(listOf(0, 1, 1, 2), states.map { it.blocks.size })
        assertEquals(3, states.last().total)
        assertEquals(1, states.last().missed)
    }
}
