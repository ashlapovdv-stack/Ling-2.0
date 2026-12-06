package com.ling20.translator

import android.graphics.*
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PhotoOcrTest {
    @Test fun readsTechnicalLabelOffline() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("technical-label", ".png", context.cacheDir)
        val lines = listOf("Модель АБ-127", "24 V DC", "Нагрузка 75%")
        try {
            val image = Bitmap.createBitmap(650, 260, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            canvas.drawColor(Color.WHITE)
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 38f }
            lines.forEachIndexed { i, text -> canvas.drawText(text, 28f, 52f + 75f * i, pen) }
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
            val result = CameraOcrEngine.recognize(context, file.toURI().toString(), Language.RUSSIAN)
            assertEquals(lines, result.lines.map { it.best.text })
        } finally { file.delete() }
    }
}
