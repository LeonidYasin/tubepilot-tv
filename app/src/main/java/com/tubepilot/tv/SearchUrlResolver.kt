package com.tubepilot.tv

import java.net.URLEncoder

enum class SearchTarget {
    YOUTUBE,
    GOOGLE,
    DIRECT_URL
}

/**
 * Pure Kotlin URL & search query resolver supporting YouTube search, Google search,
 * and direct website URLs for both main YouTube tab and arbitrary browser tabs.
 */
object SearchUrlResolver {

    fun looksLikeUrl(raw: String): Boolean {
        val s = raw.trim()
        if (s.isEmpty() || s.contains(' ')) return false
        if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
            return true
        }
        return s.contains('.') && !s.startsWith(".") && !s.endsWith(".")
    }

    fun normalizeDirectUrl(raw: String): String {
        val s = raw.trim()
        if (s.isEmpty()) return ""
        return if (s.startsWith("http://", ignoreCase = true) || s.startsWith("https://", ignoreCase = true)) {
            s
        } else {
            "https://$s"
        }
    }

    fun resolve(rawInput: String, target: SearchTarget): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return when (target) {
                SearchTarget.YOUTUBE -> "https://www.youtube.com/"
                SearchTarget.GOOGLE, SearchTarget.DIRECT_URL -> "https://www.google.com/"
            }
        }
        if (looksLikeUrl(trimmed)) {
            return normalizeDirectUrl(trimmed)
        }
        val encoded = URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
        return when (target) {
            SearchTarget.YOUTUBE -> "https://www.youtube.com/results?search_query=$encoded"
            SearchTarget.GOOGLE, SearchTarget.DIRECT_URL -> "https://www.google.com/search?q=$encoded"
        }
    }
}
