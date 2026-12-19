package com.ling20.translator

import android.view.accessibility.AccessibilityNodeInfo

// Compose exposes virtual children, but its node provider does not implement
// findAccessibilityNodeInfosByText. Inspect the same nodes a screen reader sees.
internal fun AccessibilityNodeInfo.findControl(label: String): AccessibilityNodeInfo? {
    if (text?.toString() == label || contentDescription?.toString() == label) return this
    for (i in 0 until childCount) {
        getChild(i)?.findControl(label)?.let { return it }
    }
    return null
}
