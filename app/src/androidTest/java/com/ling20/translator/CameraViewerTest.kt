package com.ling20.translator

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class CameraViewerTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private fun find(label: String): AccessibilityNodeInfo? =
        inst.uiAutomation.findInApp(label)

    private fun awaitNode(label: String): AccessibilityNodeInfo {
        val end = SystemClock.elapsedRealtime() + 15000
        while (SystemClock.elapsedRealtime() < end) {
            find(label)?.let { return it }
            SystemClock.sleep(150)
        }
        val screen = inst.uiAutomation.takeScreenshot()
        val path = File(inst.targetContext.filesDir, "device-tests/camera-viewer-timeout.png")
        path.parentFile?.mkdirs()
        path.outputStream().use { screen.compress(Bitmap.CompressFormat.PNG, 100, it) }
        screen.recycle()
        error("Missing UI element: $label")
    }

    private fun click(label: String) {
        var node: AccessibilityNodeInfo? = awaitNode(label)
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

    @Test fun galleryPhotoFillsDisplayAndBackRestoresCameraControls() {
        val context = inst.targetContext
        inst.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.CAMERA)
        val image = File(context.cacheDir, "viewer-test.png")
        val bitmap = Bitmap.createBitmap(360, 480, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        val activity = inst.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        val monitor = inst.addMonitor(IntentFilter(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            addDataType("image/*")
        },
            Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(Uri.fromFile(image))), true)
        try {
            click("Камера")
            click("Выбрать изображение из галереи")
            awaitNode("Вернуться к камере")
            val photo = awaitNode("Выбранное изображение")
            val bounds = Rect().also(photo::getBoundsInScreen)
            val display = Point().also { activity.windowManager.defaultDisplay.getRealSize(it) }
            assertTrue("Photo bounds $bounds, display $display",
                bounds.left <= 1 && bounds.top <= 1 && bounds.right >= display.x - 1 && bounds.bottom >= display.y - 1)
            assertNull(find("Галерея"))
            assertNull(find("Настройки"))
            click("Параметры просмотра")
            click("Показать целиком")
            awaitNode("Вернуться к камере")
            click("Параметры просмотра")
            click("Диагностика OCR")
            awaitNode("Вернуться к камере")
            inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            awaitNode("Галерея")
            awaitNode("Настройки")
        } finally {
            inst.removeMonitor(monitor)
            inst.runOnMainSync { activity.finish() }
            image.delete()
        }
    }
}
