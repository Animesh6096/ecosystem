package dev.eco

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Auto clipboard trigger that survives reboots: Android keeps an enabled accessibility service running and restarts it
 * itself. Every copy shows SystemUI's clipboard popup; when that window appears we fire the same invisible-activity read
 * as the logcat watcher (which Android 13+ stops after a reboot: log access is only granted to apps on screen).
 */
class ClipWatch : AccessibilityService() {
    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (e.packageName != "com.android.systemui" || e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        // The popup's views are named like "com.android.systemui:id/clipboard_…"; nothing else in SystemUI is.
        val ids = mutableListOf<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 4 || ids.size > 40) return
            n.viewIdResourceName?.let { ids += it.substringAfter('/') }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(e.source, 0)
        if (ids.isEmpty()) windows.mapNotNull { it.root }.filter { it.packageName == "com.android.systemui" }.forEach { walk(it, 0) } // the event sometimes arrives without its views: look at SystemUI's windows instead
        val hit = ids.any { it.contains("clipboard", true) }
        if (hit) Eco.copied(this)
    }

    override fun onInterrupt() {}
}
