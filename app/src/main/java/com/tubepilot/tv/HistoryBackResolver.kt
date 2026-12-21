package com.tubepilot.tv

/**
 * Pure Kotlin helper for skipping transient Google/YouTube sign-in redirect entries
 * when navigating back with Android TV BACK key.
 */
object HistoryBackResolver {

    fun isTransientAuthUrl(rawUrl: String): Boolean {
        val url = rawUrl.lowercase().trim()
        if (url.isEmpty()) return false
        return url.contains("accounts.google.com/") ||
            url.contains("accounts.youtube.com/") ||
            url.contains("/signin") ||
            url.contains("/servicelogin") ||
            url.contains("/v3/signin")
    }

    /**
     * Returns negative step count for WebView.goBackOrForward(steps), or 0 if no
     * non-auth history entry exists before [currentIndex].
     */
    fun resolveSafeBackSteps(urls: List<String>, currentIndex: Int): Int {
        if (currentIndex <= 0 || currentIndex >= urls.size) return 0
        for (i in (currentIndex - 1) downTo 0) {
            if (!isTransientAuthUrl(urls[i])) {
                return i - currentIndex
            }
        }
        return 0
    }
}
