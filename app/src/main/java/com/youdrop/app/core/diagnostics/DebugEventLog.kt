package com.youdrop.app.core.diagnostics

import android.content.Context

/**
 * Tiny, persisted ring buffer of app-level scheduling/lifecycle events (queue enqueued,
 * service requested, worker loop started, ...). Per-task diagnostics cannot explain a delay
 * that happens before a task is picked up; this log can, and it stays capped so the copied
 * debug report never grows unbounded.
 *
 * Every line is redacted before persistence, same as task diagnostics.
 */
object DebugEventLog {

    private const val PREFS_NAME = "youdrop_debug_events"
    private const val KEY_EVENTS = "events"
    private const val MAX_LINES = 40

    @Synchronized
    fun record(context: Context, tag: String, message: String) {
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lines = prefs.getString(KEY_EVENTS, "")
                .orEmpty()
                .lineSequence()
                .filter { it.isNotBlank() }
                .toMutableList()
            lines.add(DownloadDiagnostics.format(message = message, tag = "evt:$tag"))
            while (lines.size > MAX_LINES) lines.removeAt(0)
            prefs.edit().putString(KEY_EVENTS, lines.joinToString("\n")).apply()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun read(context: Context): List<String> = try {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_EVENTS, "")
            .orEmpty()
            .lineSequence()
            .filter { it.isNotBlank() }
            .toList()
    } catch (_: Exception) {
        emptyList()
    }

    @Synchronized
    fun clear(context: Context) {
        try {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_EVENTS)
                .apply()
        } catch (_: Exception) {
        }
    }
}
