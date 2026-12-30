package com.tubepilot.tv

import android.content.Context
import android.webkit.CookieManager
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Shared 1-click YouTube session (cookies) discovery and LAN transfer helper used by
 * both Leanback (`TvMainActivity`) and Phone/Web mode (`MainActivity`).
 */
object TvSessionTransferHelper {

    sealed class TransferResult {
        data class Success(val hostUrl: String, val deviceName: String, val cookieCount: Int) : TransferResult()
        data class AuthTokenRequired(val hostUrl: String, val deviceName: String) : TransferResult()
        object NotLoggedInOnPhone : TransferResult()
        data class NoTvFound(val detail: String) : TransferResult()
        data class Error(val message: String) : TransferResult()
    }

    fun hasAuthCookies(cookies: List<String>): Boolean =
        cookies.any {
            it.startsWith("SID=") ||
                it.startsWith("SAPISID=") ||
                it.startsWith("__Secure-1PAPISID=") ||
                it.startsWith("__Secure-3PAPISID=") ||
                it.startsWith("LOGIN_INFO=")
        }

    fun buildCandidateTokens(savedToken: String?): List<String> {
        val out = LinkedHashSet<String>()
        val normalized = AppPrefs.normalizeBearerToken(savedToken.orEmpty())
        if (normalized.isNotEmpty()) out += normalized
        out += "2"
        out += ""
        return out.toList()
    }

    fun buildCandidatePeerUrls(
        savedUrl: String?,
        discovered: List<LanDiscoveryBeacon.DiscoveredPeer>
    ): List<Pair<String, String>> {
        val map = LinkedHashMap<String, String>()
        discovered.forEach { p ->
            val u = "http://${p.ip}:${p.port}"
            val ver = if (p.version.isNotBlank()) " v${p.version}" else ""
            map.putIfAbsent(u, "${p.device}$ver".trim())
        }
        val cleanSaved = savedUrl.orEmpty().trim().trimEnd('/')
        if (cleanSaved.startsWith("http://") || cleanSaved.startsWith("https://")) {
            if (!map.containsKey(cleanSaved)) {
                map[cleanSaved] = cleanSaved.removePrefix("http://").removePrefix("https://")
            }
        }
        return map.entries.map { it.key to it.value }
    }

    fun collectLocalYouTubeAuthCookies(): List<String> {
        val cm = CookieManager.getInstance()
        val collected = linkedMapOf<String, String>()
        listOf(
            "https://www.youtube.com" to ".youtube.com",
            "https://m.youtube.com" to ".youtube.com",
            "https://accounts.google.com" to ".google.com"
        ).forEach { (url, domain) ->
            val raw = cm.getCookie(url).orEmpty()
            raw.split(";").map { it.trim() }.forEach { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val name = pair.substring(0, eq).trim()
                    if (name.isNotEmpty()) {
                        val header = if (name.startsWith("__Host-")) {
                            "$pair; Path=/; Secure"
                        } else {
                            "$pair; Domain=$domain; Path=/; Secure"
                        }
                        collected["$domain|$name"] = header
                    }
                }
            }
        }
        return collected.values.toList()
    }

    fun hasLocalYouTubeAccountCookies(): Boolean =
        hasAuthCookies(collectLocalYouTubeAuthCookies())

    fun pushSessionToTvBlocking(
        context: Context,
        prefs: AppPrefs,
        httpClient: OkHttpClient,
        explicitToken: String? = null
    ): TransferResult {
        val cookies = collectLocalYouTubeAuthCookies()
        if (!hasAuthCookies(cookies)) {
            return TransferResult.NotLoggedInOnPhone
        }

        val discovered = LanDiscoveryBeacon.discoverLanPeers(
            context = context,
            timeoutMs = 1_000,
            httpPort = prefs.debugServerPort
        )
        val candidates = buildCandidatePeerUrls(prefs.lastTvPeerUrl, discovered)
        if (candidates.isEmpty()) {
            return TransferResult.NoTvFound(
                "Приставка с включённым LAN (:8778) в одной сети не найдена"
            )
        }

        val tokens = if (explicitToken != null) {
            listOf(AppPrefs.normalizeBearerToken(explicitToken))
        } else {
            buildCandidateTokens(prefs.lastTvPeerToken)
        }

        val client = httpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
        val payload = JSONObject()
            .put("url", "https://www.youtube.com/")
            .put("cookies", JSONArray(cookies))
            .toString()

        var authRequiredHost: Pair<String, String>? = null
        var lastErrorMsg = ""

        for ((baseUrl, deviceName) in candidates) {
            for (tok in tokens) {
                val reqBuilder = Request.Builder()
                    .url("$baseUrl/api/v1/cookies")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (tok.isNotEmpty()) {
                    reqBuilder.header("Authorization", "Bearer $tok")
                }
                val callRes = runCatching {
                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        Triple(resp.code, resp.isSuccessful, body)
                    }
                }
                if (callRes.isFailure) {
                    lastErrorMsg = callRes.exceptionOrNull()?.message ?: "Ошибка сети"
                    break
                }
                val (code, ok, body) = callRes.getOrThrow()
                if (ok) {
                    val accepted = runCatching { JSONObject(body).optInt("count", cookies.size) }
                        .getOrDefault(cookies.size)
                    prefs.lastTvPeerUrl = baseUrl
                    if (tok.isNotEmpty()) {
                        prefs.lastTvPeerToken = tok
                    }
                    TelemetryLogBuffer.record("AUTH", "1-click transferred $accepted cookies -> $baseUrl")
                    return TransferResult.Success(baseUrl, deviceName, accepted)
                }
                if (code == 401) {
                    authRequiredHost = baseUrl to deviceName
                    continue
                }
                lastErrorMsg = "HTTP $code: $body"
                break
            }
        }

        authRequiredHost?.let { (url, name) ->
            return TransferResult.AuthTokenRequired(url, name)
        }
        return if (lastErrorMsg.isNotBlank()) {
            TransferResult.Error(lastErrorMsg)
        } else {
            TransferResult.NoTvFound("Не удалось подключиться к найденным ТВ-устройствам")
        }
    }
}
