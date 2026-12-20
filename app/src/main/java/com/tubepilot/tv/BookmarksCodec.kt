package com.tubepilot.tv

import org.json.JSONArray
import org.json.JSONObject

data class SavedBookmark(
    val title: String,
    val url: String,
    val savedAt: Long
)

/**
 * Pure JSON serializer/parser for local YouTube/Web bookmarks (works without Google account).
 */
object BookmarksCodec {
    fun encode(items: List<SavedBookmark>): String {
        val arr = JSONArray()
        items.forEach { b ->
            arr.put(
                JSONObject()
                    .put("title", b.title)
                    .put("url", b.url)
                    .put("savedAt", b.savedAt)
            )
        }
        return arr.toString()
    }

    fun decode(raw: String): List<SavedBookmark> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = obj.optString("url", "").trim()
                if (url.isEmpty()) return@mapNotNull null
                SavedBookmark(
                    title = obj.optString("title", url).ifBlank { url },
                    url = url,
                    savedAt = obj.optLong("savedAt", 0L)
                )
            }
        }.getOrDefault(emptyList())
    }
}
