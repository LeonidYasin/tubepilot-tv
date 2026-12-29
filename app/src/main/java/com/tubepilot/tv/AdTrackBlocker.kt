package com.tubepilot.tv

import java.net.URI
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight, zero-overhead host/path filter for YouTube ad & tracking requests.
 * Avoids ~3–4s of wasted network latency and JS parsing on low-end Android TV boxes
 * without interfering with playback (`googlevideo.com`, `youtubei/v1/`, `ytimg.com`, auth).
 */
object AdTrackBlocker {
    @Volatile
    var enabled: Boolean = false

    private val blockedCounter = AtomicLong(0L)

    val blockedCount: Long
        get() = blockedCounter.get()

    fun incrementBlocked() {
        blockedCounter.incrementAndGet()
    }

    private val blockedHostSuffixes = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com"
    )

    private val blockedExactHostPaths = listOf(
        "play.google.com" to "/log"
    )

    private val blockedPathPrefixes = listOf(
        "/pagead/",
        "/api/stats/ads",
        "/api/stats/qoe",
        "/api/stats/atr",
        "/youtubei/v1/log_event",
        "/ptracking"
    )

    private val regionalGoogleRegex = Regex("^([a-z0-9-]+\\.)*google\\.[a-z]{2,3}(\\.[a-z]{2})?$")

    fun shouldBlockUrl(rawUrl: String?): Boolean {
        if (!enabled || rawUrl.isNullOrBlank()) return false
        val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.rawPath?.lowercase().orEmpty()

        // Never block actual video CDN, InnerTube API (playback/player/transcript/browse), thumbnails, or Google auth.
        if (host.endsWith("googlevideo.com") || host.endsWith("ytimg.com") || host.startsWith("accounts.")) {
            return false
        }

        if (blockedHostSuffixes.any { host == it || host.endsWith(".$it") }) {
            return true
        }
        if (blockedExactHostPaths.any { (h, prefix) -> host == h && path.startsWith(prefix) }) {
            return true
        }
        if ((host.endsWith("youtube.com") || host.endsWith("google.com") || regionalGoogleRegex.matches(host)) &&
            blockedPathPrefixes.any { path.startsWith(it) }
        ) {
            return true
        }
        return false
    }

    fun isJavaScriptUrl(rawUrl: String?): Boolean {
        if (rawUrl.isNullOrBlank()) return false
        val path = runCatching { URI(rawUrl).rawPath?.lowercase().orEmpty() }.getOrDefault("")
        return path.endsWith(".js")
    }
}
