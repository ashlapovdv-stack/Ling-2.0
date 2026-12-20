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
        // A slider can also consume SCROLL_FORWARD. Only page the vertical list.
        val action = if (forward) AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN
            else AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP
        if (node.isScrollable && node.rangeInfo == null) {
            if (node.performAction(action.id)) return true
            val page = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            if (node.performAction(page)) return true
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (scroll(child, forward)) return true
        }
        return false
    }

    // The list grows when the asynchronous Android voice inventory arrives.
    // Wait for the target to be on screen instead of assuming a fixed page count.
    private fun scrollTo(label: String, forward: Boolean) {
        val timeout = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < timeout) {
            if (find(label)?.isVisibleToUser == true) {
                inst.waitForIdleSync()
                SystemClock.sleep(400)
                if (find(label)?.isVisibleToUser == true) return
            }
            inst.uiAutomation.currentRoot()?.let { scroll(it, forward) }
            inst.waitForIdleSync()
            SystemClock.sleep(600)
        }
        capture("settings-timeout.png")
        error("Unable to scroll to $label")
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
            scrollTo("Быстрее", true)
            await("Скорость речи")
            click("Быстрее")
            await("1,1×")
            assertEquals(11, context.getSharedPreferences("ling_voices", Context.MODE_PRIVATE).getInt("speed", 0))
            capture("settings-voice.png")
            click("Назад")
            click("Языки и модели")
            await("Активна")
            scrollTo("Медленнее", true)
            await("1,1×")
            click("Медленнее")
            await("1,0×")
            scrollTo("Действия с моделью", false)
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
            Log.i("LingSettingsTest", "Invalid file left previous model active")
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
            capture("settings-one-pack.png")
            val packs = CameraPacks(context)
            assertTrue(packs.missing("en-ru"))
            assertFalse(packs.missing("ru-en"))
            click("Диалог")
            assertNull(find("Языковые пакеты"))
            await("Открыть настройки")
            capture("settings-from-dialog.png")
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
