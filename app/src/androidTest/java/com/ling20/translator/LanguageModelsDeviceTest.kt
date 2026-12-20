package com.ling20.translator

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class LanguageModelsDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private fun fixture(name: String) = File(context.filesDir, "device-tests/$name")
    private fun find(label: String) = inst.uiAutomation.findInApp(label)
    private fun capture(name: String) {
        inst.waitForIdleSync()
        SystemClock.sleep(350)
        val image = inst.uiAutomation.takeScreenshot()
        fixture(name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    private fun await(label: String): AccessibilityNodeInfo {
        val timeout = SystemClock.elapsedRealtime() + 25000
        while (SystemClock.elapsedRealtime() < timeout) {
            find(label)?.let { return it }
            SystemClock.sleep(150)
        }
        capture("settings-timeout.png")
        error("Missing control: $label")
    }

    private fun click(label: String) {
        var node: AccessibilityNodeInfo? = await(label)
        while (node != null) {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                inst.waitForIdleSync()
                SystemClock.sleep(350)
                return
            }
            node = node.parent
        }
        capture("settings-timeout.png")
        error("Not clickable: $label")
    }

    private fun scroll(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        if (node.isScrollable && node.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return true
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (scroll(child, forward)) return true
        }
        return false
    }

    private fun scrollPage(forward: Boolean) {
        repeat(3) {
            scroll(checkNotNull(inst.uiAutomation.currentRoot()), forward)
            inst.waitForIdleSync()
            SystemClock.sleep(450)
        }
    }

    private fun select(file: File) {
        val monitor = inst.addMonitor(IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addDataType("*/*")
        }, Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(file))), true)
        try {
            click("Установить из файла")
        } finally {
            inst.removeMonitor(monitor)
        }
    }

    @Test fun upgradeAndManageSharedModels() {
        val activity = inst.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        try {
            click("Настройки")
            await("Языки и модели")
            capture("settings-root.png")
            click("Языки и модели")
            await("Активна")
            await("test-model.gguf")
            await("Пакет «На русский»")
            await("Пакет «С русского»")
            capture("settings-models.png")
            Log.i("LingSettingsTest", "Installed GGUF and both packs present after upgrade")
            scrollPage(true)
            await("Скорость речи")
            click("Быстрее")
            await("1,1×")
            assertEquals(11, context.getSharedPreferences("ling_voices", Context.MODE_PRIVATE).getInt("speed", 0))
            capture("settings-voice.png")
            click("Назад")
            click("Языки и модели")
            scrollPage(true)
            await("1,1×")
            click("Медленнее")
            await("1,0×")
            scrollPage(false)
            Log.i("LingSettingsTest", "Speech rate persisted")
            val bad = fixture("broken.gguf")
            bad.outputStream().use { it.write(byteArrayOf(71, 71, 85, 70, 0, 0, 0, 0)) }
            select(bad)
            await("Заменить модель GGUF?")
            click("Заменить")
            await("Не удалось обновить модели")
            click("Закрыть")
            await("Активна")
            await("test-model.gguf")
            select(fixture("fixture.gguf"))
            await("Заменить модель GGUF?")
            click("Заменить")
            await("fixture.gguf")
            await("Активна")
            Log.i("LingSettingsTest", "Rejected invalid file and replaced model through document picker")
            click("Действия с моделью")
            click("Удалить")
            await("Удалить модель GGUF?")
            click("Отмена")
            await("Активна")
            click("Действия с моделью")
            click("Удалить")
            await("Удалить модель GGUF?")
            click("Удалить")
            await("Не установлена")
            assertFalse(File(context.filesDir, "models/model.gguf").exists())
            click("Пакет «На русский»")
            click("Удалить")
            await("Удалить пакет «На русский»?")
            click("Удалить")
            await("Не установлен")
            val packs = CameraPacks(context)
            assertTrue(packs.missing("en-ru"))
            assertFalse(packs.missing("ru-en"))
            click("Диалог")
            assertNull(find("Языковые пакеты"))
            click("Открыть настройки")
            await("Языки и модели")
            select(fixture("Ling-camera-to-RU.zip"))
            await("Пакет «На русский»")
            assertFalse(packs.missing("en-ru"))
            assertFalse(packs.missing("ru-en"))
            click("Назад")
            await("Начать диалог")
            assertTrue(fixture("fixture.gguf").isFile)
            assertTrue(fixture("Ling-camera-to-RU.zip").isFile)
            Log.i("LingSettingsTest", "Removed just one direction, installed it and returned to dialog")
        } finally {
            inst.runOnMainSync { activity.finish() }
        }
    }
}
