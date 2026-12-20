package com.ling20.translator

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DialogDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private fun fixture(name: String) = File(context.filesDir, "device-tests/$name")

    @Test fun realOfflineVoiceAndLanguagePacks() = runBlocking<Unit> {
        val packs = CameraPacks(context)
        packs.install(Uri.fromFile(fixture("Ling-dialog.zip")))
        val bytes = ByteBuffer.wrap(fixture("dialog.pcm").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val audio = FloatArray(bytes.remaining() / 2) { bytes.short / 32768f }
        DialogSpeech(context).use { decoder ->
            val result = checkNotNull(decoder.recognize(audio, Language.RUSSIAN, Language.ENGLISH))
            assertEquals(Language.ENGLISH, result.language)
            assertTrue(result.text, result.text.contains("country", ignoreCase = true))
        }
        Log.i("LingDialogTest", "Offline voice recognized and language confirmed")
        FastCameraTranslation(packs).use { engine ->
            val ru = engine.translate("Where is the station?", Language.ENGLISH, Language.RUSSIAN)
            val en = engine.translate("Сколько стоит билет?", Language.RUSSIAN, Language.ENGLISH)
            assertTrue(ru, ru.any { it in 'А'..'я' })
            assertTrue(en, en.any { it in 'a'..'z' })
            Log.i("LingDialogTest", "Both translation directions completed")
        }
    }

    private fun find(label: String): AccessibilityNodeInfo? =
        inst.uiAutomation.currentRoot()?.findControl(label)

    private fun await(label: String): AccessibilityNodeInfo {
        val timeout = SystemClock.elapsedRealtime() + 20000
        while (SystemClock.elapsedRealtime() < timeout) {
            find(label)?.let { return it }
            SystemClock.sleep(150)
        }
        capture("dialog-timeout.png")
        error("Missing dialog control $label")
    }

    private fun click(label: String) {
        var node: AccessibilityNodeInfo? = await(label)
        while (node != null) {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                inst.waitForIdleSync()
                SystemClock.sleep(200)
                return
            }
            node = node.parent
        }
        error("Not clickable: $label")
    }

    private fun capture(name: String) {
        inst.waitForIdleSync()
        SystemClock.sleep(300)
        val image = inst.uiAutomation.takeScreenshot()
        fixture(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    @Test fun openStopAndLeaveTheConversation() {
        CameraPacks(context).install(Uri.fromFile(fixture("Ling-dialog.zip")))
        inst.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        val activity = inst.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        try {
            click("Диалог")
            await("Начать диалог")
            await("Ввести фразу")
            capture("dialog-start.png")
            click("Поменять языки местами")
            click("Выключить озвучивание")
            click("Ввести фразу")
            await("Перевести")
            val root = checkNotNull(inst.uiAutomation.currentRoot())
            fun editable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.isEditable) return node
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { editable(it) }?.let { return it }
                }
                return null
            }
            val field = checkNotNull(editable(root))
            val text = "Where is the station?"
            val data = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, data))
            inst.waitForIdleSync()
            SystemClock.sleep(350)
            click("Перевести")
            await("Повторить перевод")
            await("Продолжить диалог")
            capture("dialog-translation.png")
            click("Продолжить диалог")
            await("Слушаю")
            capture("dialog-listening.png")
            click("Остановить")
            await("Продолжить диалог")
            click("Продолжить диалог")
            await("Слушаю")
            click("Настройки")
            await("Локальная модель")
            click("Диалог")
            await("Продолжить диалог")
            await("Повторить перевод")
            assertNull(find("Остановить"))
            click("Очистить диалог")
            click("Очистить")
            await("Начать диалог")
            assertNull(find("Повторить перевод"))
        } finally {
            inst.runOnMainSync { activity.finish() }
        }
    }
}
