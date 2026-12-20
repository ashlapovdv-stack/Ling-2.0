package com.ling20.translator

import android.app.UiAutomation
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo

// After a Compose node changes its label (Start/Stop/Resume), the framework
// may still have the same ID with the previous text in its accessibility cache.
internal fun UiAutomation.currentRoot(): AccessibilityNodeInfo? {
    if (Build.VERSION.SDK_INT >= 34) clearCache()
    return rootInActiveWindow
}

// Compose exposes virtual children, but its node provider does not implement
// findAccessibilityNodeInfosByText. Inspect the same nodes a screen reader sees.
internal fun AccessibilityNodeInfo.findControl(label: String): AccessibilityNodeInfo? {
    if (Build.VERSION.SDK_INT < 34 && !refresh()) return null
    if (text?.toString() == label || contentDescription?.toString() == label) return this
    for (i in 0 until childCount) {
        getChild(i)?.findControl(label)?.let { return it }
    }
    return null
}
