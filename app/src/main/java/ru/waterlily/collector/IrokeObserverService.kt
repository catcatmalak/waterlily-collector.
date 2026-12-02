package ru.waterlily.collector

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import java.io.File

/**
 * Explicitly enabled, read-only observer. It records text events only from the
 * package the user selected in Collector settings. It never performs gestures.
 */
class IrokeObserverService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val prefs = getSharedPreferences("collector_settings", MODE_PRIVATE)
        val target = prefs.getString("target_app_package", null) ?: return
        if (event.packageName?.toString() != target) return

        val parts = mutableListOf<String>()
        event.text?.forEach { value ->
            value?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(parts::add)
        }
        event.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(parts::add)
        if (parts.isEmpty()) return

        val uniqueText = parts.distinct().joinToString(" | ").take(4000)
        val line = "${System.currentTimeMillis()}\t${event.eventType}\t$uniqueText\n"
        runCatching {
            val file = File(filesDir, "iroke_observer.log")
            synchronized(FILE_LOCK) {
                if (file.exists() && file.length() > MAX_LOG_BYTES) {
                    val tail = file.readLines().takeLast(100).joinToString("\n", postfix = "\n")
                    file.writeText(tail)
                }
                file.appendText(line)
            }
        }
    }

    override fun onInterrupt() = Unit

    companion object {
        private const val MAX_LOG_BYTES = 512_000L
        private val FILE_LOCK = Any()
    }
}
