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
        "yandex.by",
        "yandex.kz",
        "yandexcloud.net",
        "yastatic.net",
        "vk.com",
        "vk.me",
        "userapi.com",
        "vk-cdn.net",
        "cdn-vk.net",
        "vkuser.net",
        "vkuservideo.net",
        "vkuseraudio.net",
        "vkuserlive.net",
        "mvk.com",
        "my.com",
        "mycdn.me",
        "okcdn.ru",
        "ozonusercontent.com",
        "wbstatic.net",
        "wbcontent.net",
        "sberbank.com",
        "avito.st",
        "avito.tech",
        "hh.kz",
        "2gis.com",
        "hhcdn.ru"
    )

    val RU_VERIFICATION_RULE_NAME = "TubePilot RU Verification"

    /**
     * Third-party anti-bot / captcha widget domains commonly embedded on Russian sites.
     * Kept separate from [RU_ECOSYSTEM_HOSTS] so global/foreign apps keep VPN egress
     * unless the user or TubePilot explicitly aligns them per-app.
     */
    val RU_VERIFICATION_HOSTS = listOf(
        "geetest.com",
        "hcaptcha.com"
    )

    val AI_DIRECT_HOSTS = listOf(
        "deepseek.com",
        "hcaptcha.com"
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

    fun isVerificationHost(rawUrlOrDomain: String): Boolean {
        val host = extractHost(rawUrlOrDomain)
        if (host.isEmpty()) return false
        return RU_VERIFICATION_HOSTS.any { root -> host == root || host.endsWith(".$root") }
    }

    fun isAntiBotTitle(title: String?): Boolean {
        val low = title.orEmpty().lowercase()
        if (low.isBlank()) return false
        return low.contains("доступ ограничен") ||
            low.contains("проблема с ip") ||
            low.contains("слишком много запросов") ||
            low.contains("подозрительная активность") ||
            low.contains("подтвердите, что вы не робот") ||
            low.contains("введите код с картинки") ||
            low.contains("captcha") ||
            low.contains("проверка безопасности") ||
            low.contains("just a moment") ||
            low.contains("checking your browser") ||
            low.contains("robot or human") ||
            low.contains("access denied") ||
            low.contains("qrator") ||
            low.contains("ddos-guard")
    }

    fun buildRouteAdvice(
        url: String,
        directBypass: Boolean,
        antiBot: Boolean,
        verificationAligned: Boolean
    ): String {
        if (!directBypass) return ""
        val host = registrableDirectHost(url).ifBlank { "сайт" }
        return when {
            antiBot && !verificationAligned ->
                "⚠️ $host идёт напрямую (РФ), а виджеты проверки (geetest.com, hcaptcha.com) могут идти через VPN — из-за разных IP срабатывает блок/403. Нажмите «Выровнять IP проверок»."
            antiBot && verificationAligned ->
                "ℹ️ Маршрут $host и виджетов проверки уже выровнен (напрямую). Если сайт всё ещё показывает ограничение/429 (например QRATOR), подождите несколько минут без частых обновлений и пройдите проверку вручную."
            verificationAligned ->
                "✓ Для $host включено выравнивание проверок (geetest.com, hcaptcha.com → напрямую только для TubePilot). Для зарубежных сайтов внутри TubePilot лучше вернуть их в VPN."
            else -> ""
        }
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
