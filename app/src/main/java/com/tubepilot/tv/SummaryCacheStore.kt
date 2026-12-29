package com.tubepilot.tv

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persistent local disk cache of generated AI video summaries (`filesDir/summary_cache.json`).
 * Stores up to [MAX_ENTRIES] most recent entries so summaries reopen instantly across app restarts.
 */
class SummaryCacheStore(context: Context) {

    data class Entry(
        val key: String,
        val videoId: String,
        val providerId: String,
        val providerName: String,
        val title: String,
        val url: String,
        val text: String,
        val modeTag: String,
        val updatedAtMs: Long
    )

    companion object {
        private const val MAX_ENTRIES = 50
        fun makeKey(videoId: String, providerId: String, preset: String = "full"): String =
            "$videoId|$providerId|$preset|v2"
    }

    private val cacheFile = File(context.applicationContext.filesDir, "summary_cache.json")
    private val entries = LinkedHashMap<String, Entry>(32, 0.75f, true)

    init {
        loadFromDisk()
    }

    @Synchronized
    fun get(videoId: String, providerId: String, preset: String = "full"): Entry? {
        if (videoId.isBlank()) return null
        return entries[makeKey(videoId, providerId, preset)]
    }

    @Synchronized
    fun getLatestForVideo(videoId: String, preset: String = "full"): Entry? {
        if (videoId.isBlank()) return null
        return entries.values.lastOrNull { it.videoId == videoId && it.text.isNotBlank() && it.key.endsWith("|$preset") }
            ?: entries.values.lastOrNull { it.videoId == videoId && it.text.isNotBlank() }
    }

    @Synchronized
    fun put(entry: Entry) {
        if (entry.videoId.isBlank() || entry.text.isBlank()) return
        entries[entry.key] = entry
        while (entries.size > MAX_ENTRIES) {
            val oldestKey = entries.entries.firstOrNull()?.key ?: break
            entries.remove(oldestKey)
        }
        saveToDisk()
    }

    @Synchronized
    fun listRecent(): List<Entry> {
        return entries.values.sortedByDescending { it.updatedAtMs }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        runCatching { cacheFile.delete() }
    }

    private fun loadFromDisk() {
        runCatching {
            if (!cacheFile.exists()) return
            val arr = JSONArray(cacheFile.readText())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val key = o.optString("key", "")
                val videoId = o.optString("videoId", "")
                val text = o.optString("text", "")
                if (key.isBlank() || videoId.isBlank() || text.isBlank()) continue
                entries[key] = Entry(
                    key = key,
                    videoId = videoId,
                    providerId = o.optString("providerId", "deepseek"),
                    providerName = o.optString("providerName", "ИИ"),
                    title = o.optString("title", "YouTube видео"),
                    url = o.optString("url", ""),
                    text = text,
                    modeTag = o.optString("modeTag", "файл .txt"),
                    updatedAtMs = o.optLong("updatedAtMs", 0L)
                )
            }
        }
    }

    private fun saveToDisk() {
        runCatching {
            val arr = JSONArray()
            entries.values.forEach { e ->
                arr.put(
                    JSONObject()
                        .put("key", e.key)
                        .put("videoId", e.videoId)
                        .put("providerId", e.providerId)
                        .put("providerName", e.providerName)
                        .put("title", e.title)
                        .put("url", e.url)
                        .put("text", e.text)
                        .put("modeTag", e.modeTag)
                        .put("updatedAtMs", e.updatedAtMs)
                )
            }
            cacheFile.writeText(arr.toString())
        }
    }
}
