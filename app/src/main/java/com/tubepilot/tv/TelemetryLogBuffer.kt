package com.tubepilot.tv

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * Thread-safe in-memory ring buffer capturing WebView, KeyEvent, WebAI, and TunXBox telemetry.
 */
object TelemetryLogBuffer {
    private const val MAX_ENTRIES = 400
    private val lock = Any()
    private val entries = ArrayDeque<JSONObject>(MAX_ENTRIES)
    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Volatile
    var lastError: String = ""
        private set

    fun record(category: String, message: String, isError: Boolean = false) {
        val cleanMsg = message.take(1000)
        if (isError) {
            lastError = "[$category] $cleanMsg"
        }
        val item = JSONObject().apply {
            put("ts", System.currentTimeMillis())
            put("time", synchronized(timeFmt) { timeFmt.format(Date()) })
            put("cat", category)
            put("err", isError)
            put("msg", cleanMsg)
        }
        synchronized(lock) {
            while (entries.size >= MAX_ENTRIES) {
                entries.removeFirst()
            }
            entries.addLast(item)
        }
    }

    fun recent(limit: Int = 100): JSONArray {
        val cap = limit.coerceIn(1, MAX_ENTRIES)
        val out = JSONArray()
        synchronized(lock) {
            val skip = (entries.size - cap).coerceAtLeast(0)
            entries.drop(skip).forEach { out.put(it) }
        }
        return out
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
        lastError = ""
    }
}
