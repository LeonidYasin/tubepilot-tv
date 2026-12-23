package com.tubepilot.tv

import java.net.URI
import java.net.URLEncoder

enum class SearchTarget(val id: String, val label: String) {
    YOUTUBE("youtube", "YouTube"),
    GOOGLE("google", "Google"),
    YANDEX("yandex", "Яндекс"),
    DUCKDUCKGO("duckduckgo", "DuckDuckGo"),
    BING("bing", "Bing"),
    OZON("ozon", "Ozon"),
    WILDBERRIES("wildberries", "Wildberries"),
    AVITO("avito", "Avito"),
    HH("hh", "hh.ru"),
    DIRECT_URL("direct_url", "URL");

    companion object {
        fun fromId(raw: String?): SearchTarget {
            return when (raw?.trim()?.lowercase()) {
                "youtube", "yt" -> YOUTUBE
                "google", "g" -> GOOGLE
                "yandex", "ya" -> YANDEX
                "duckduckgo", "ddg" -> DUCKDUCKGO
                "bing" -> BING
                "ozon" -> OZON
                "wildberries", "wb" -> WILDBERRIES
                "avito" -> AVITO
                "hh", "hh.ru" -> HH
                else -> DIRECT_URL
            }
        }
    }
}

/**
 * Pure Kotlin URL, search-engine, marketplace query resolver, and Russian-domain bypass detector.
 */
object SearchUrlResolver {

    private val RU_ECOSYSTEM_HOSTS = setOf(
        "yandex.com",
        "yandex.net",
        "yandex.st",
        "yastatic.net",
        "vk.com",
        "vk.me",
        "userapi.com",
        "vk-cdn.net",
        "mvk.com",
        "mycdn.me",
        "wbstatic.net",
        "sberbank.com",
        "avito.st",
        "2gis.com",
        "hhcdn.ru"
    )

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

    fun extractHost(rawUrlOrDomain: String): String {
        val s = rawUrlOrDomain.trim().lowercase()
        if (s.isEmpty()) return ""
        val host = if (s.contains("://")) {
            runCatching { URI(s).host }.getOrNull().orEmpty()
        } else {
            s.substringBefore('/').substringBefore('?').substringBefore('#').substringBefore(':')
        }
        return host.trim('.').lowercase()
    }

    private val MULTI_PART_SLDS = setOf("co", "com", "org", "net", "edu", "gov", "ac")

    fun registrableDirectHost(rawUrlOrDomain: String): String {
        val host = extractHost(rawUrlOrDomain).removePrefix("www.")
        if (host.isEmpty()) return ""
        val parts = host.split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return host
        val secondLast = parts[parts.size - 2]
        val keep3 = secondLast in MULTI_PART_SLDS && parts.last().length == 2
        return if (keep3 && parts.size >= 3) {
            parts.takeLast(3).joinToString(".")
        } else {
            parts.takeLast(2).joinToString(".")
        }
    }

    fun isRussianDomain(rawUrlOrDomain: String): Boolean {
        val host = extractHost(rawUrlOrDomain)
        if (host.isEmpty()) return false
        if (host.endsWith(".ru") || host.endsWith(".xn--p1ai") || host.endsWith(".su") ||
            host.endsWith(".moscow") || host.endsWith(".tatar") || host.endsWith(".xn--80adxhks") ||
            host.endsWith(".xn--p1acf")
        ) {
            return true
        }
        return RU_ECOSYSTEM_HOSTS.any { root -> host == root || host.endsWith(".$root") }
    }

    fun isAntiBotTitle(title: String?): Boolean {
        val low = title.orEmpty().lowercase()
        if (low.isBlank()) return false
        return low.contains("доступ ограничен") ||
            low.contains("проблема с ip") ||
            low.contains("captcha") ||
            low.contains("проверка безопасности") ||
            low.contains("just a moment") ||
            low.contains("checking your browser") ||
            low.contains("robot or human") ||
            low.contains("access denied")
    }

    fun resolve(rawInput: String, target: SearchTarget): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return when (target) {
                SearchTarget.YOUTUBE -> "https://www.youtube.com/"
                SearchTarget.YANDEX -> "https://ya.ru/"
                SearchTarget.DUCKDUCKGO -> "https://duckduckgo.com/"
                SearchTarget.BING -> "https://www.bing.com/"
                SearchTarget.OZON -> "https://www.ozon.ru/"
                SearchTarget.WILDBERRIES -> "https://www.wildberries.ru/"
                SearchTarget.AVITO -> "https://www.avito.ru/"
                SearchTarget.HH -> "https://hh.ru/"
                SearchTarget.GOOGLE, SearchTarget.DIRECT_URL -> "https://www.google.com/"
            }
        }
        if (looksLikeUrl(trimmed)) {
            return normalizeDirectUrl(trimmed)
        }
        val encoded = URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
        return when (target) {
            SearchTarget.YOUTUBE -> "https://www.youtube.com/results?search_query=$encoded"
            SearchTarget.YANDEX -> "https://yandex.ru/search/?text=$encoded"
            SearchTarget.DUCKDUCKGO -> "https://duckduckgo.com/?q=$encoded"
            SearchTarget.BING -> "https://www.bing.com/search?q=$encoded"
            SearchTarget.OZON -> "https://www.ozon.ru/search/?text=$encoded"
            SearchTarget.WILDBERRIES -> "https://www.wildberries.ru/catalog/0/search.aspx?search=$encoded"
            SearchTarget.AVITO -> "https://www.avito.ru/all?q=$encoded"
            SearchTarget.HH -> "https://hh.ru/search/vacancy?text=$encoded"
            SearchTarget.GOOGLE, SearchTarget.DIRECT_URL -> "https://www.google.com/search?q=$encoded"
        }
    }
}
