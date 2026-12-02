package ru.waterlily.collector

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File

/**
 * Read-only observer for the user-selected game package.
 * Reads exposed accessibility-node text; never clicks or gestures.
 */
class IrokeObserverService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val prefs = getSharedPreferences("collector_settings", MODE_PRIVATE)
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            prefs.edit().putString("active_package", event.packageName?.toString()).apply()
        }
        val target = prefs.getString("target_app_package", null) ?: return
        if (event.packageName?.toString() != target) return

        val parts = linkedSetOf<String>()
        event.text?.forEach { value ->
            value?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(parts::add)
        }
        event.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(parts::add)

        // Some apps expose text in the accessibility tree but not in event.text.
        runCatching {
            rootInActiveWindow?.let { root ->
                if (root.packageName?.toString() == target) collectNodeText(root, parts, 0)
                root.recycle()
            }
        }

        if (parts.isEmpty()) return
        val uniqueText = parts.joinToString(" | ").take(6000)
        val line = "${System.currentTimeMillis()}\t${event.eventType}\t$uniqueText\n"
        runCatching {
            val file = File(filesDir, "iroke_observer.log")
            synchronized(FILE_LOCK) {
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val tail = file.readLines().takeLast(120).joinToString("\n", postfix = "\n")
                    file.writeText(tail)
                }
                file.appendText(line)
            }
        }
    }

    private fun collectNodeText(node: AccessibilityNodeInfo, output: MutableSet<String>, depth: Int) {
        if (depth > 18 || output.size >= 160) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(output::add)
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(output::add)
        for (index in 0 until node.childCount) {
            val child = runCatching { node.getChild(index) }.getOrNull() ?: continue
            try {
                collectNodeText(child, output, depth + 1)
            } finally {
                child.recycle()
            }
            if (output.size >= 160) break
        }
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val MAX_LOG_BYTES = 512_000L
        private val FILE_LOCK = Any()
    }
}
