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

// Dropdowns may be separate accessibility windows from their parent activity.
internal fun UiAutomation.findInApp(label: String): AccessibilityNodeInfo? {
    currentRoot()?.findControl(label)?.let { return it }
    val info = serviceInfo ?: return null
    val retrieve = android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
    if (info.flags and retrieve == 0) {
        info.flags = info.flags or retrieve
        serviceInfo = info
    }
    for (window in windows) {
        val root = window.root ?: continue
        if (root.packageName?.toString() == "com.ling20.translator") {
            root.findControl(label)?.let { return it }
        }
    }
    return null
}
