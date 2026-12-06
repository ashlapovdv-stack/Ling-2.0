package com.ling20.translator

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FastCameraTest {
    @Test fun importAndTranslateWithTheOptimizedNativeEngine() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.getExternalFilesDir(null), "Ling-camera-to-RU.zip")
        val packs = CameraPacks(context)
        packs.install(Uri.fromFile(file))
        assertFalse(packs.missing("zh-en"))
        assertFalse(packs.missing("en-ru"))
        val started = SystemClock.elapsedRealtime()
        FastCameraTranslation(packs).use { engine ->
            for ((source, text) in listOf(Language.ENGLISH to "Open the door", Language.CHINESE to "请关门")) {
                val output = engine.translate(text, source, Language.RUSSIAN)
                assertTrue(output, output.any { it in 'А'..'я' })
                Log.i("LingCameraTest", "$text -> $output")
            }
        }
        Log.i("LingCameraTest", "Two routes including model load: ${SystemClock.elapsedRealtime() - started} ms")
    }
}
