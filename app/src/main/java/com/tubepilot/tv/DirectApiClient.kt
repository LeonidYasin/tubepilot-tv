package com.tubepilot.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Direct OpenAI-compatible HTTP client supporting OpenRouter, OpenAI, and local LAN llama.cpp servers.
 */
class DirectApiClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        private val THINK_BLOCK_RE = Regex("(?is)<think>.*?</think>\\s*")

        fun isLocalOrPrivateUrl(baseUrl: String): Boolean {
            val host = runCatching { URI(baseUrl.trim()).host.orEmpty().lowercase() }.getOrDefault("")
            if (host.isBlank()) return false
            if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".local")) return true
            val parts = host.split('.')
            if (parts.size != 4) return false
            val octets = parts.map { it.toIntOrNull() ?: return false }
            val (a, b) = octets[0] to octets[1]
            return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
        }

        fun stripReasoningTags(raw: String): String =
            raw.replace(THINK_BLOCK_RE, "").trim().ifBlank { raw.trim() }
    }

    suspend fun complete(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmedUrl = baseUrl.trim().trimEnd('/')
            require(trimmedUrl.startsWith("http://") || trimmedUrl.startsWith("https://")) {
                "Укажите корректный Direct API Base URL (http://... или https://...)."
            }
            val cleanKey = AppPrefs.normalizeBearerToken(apiKey)
            if (!isLocalOrPrivateUrl(trimmedUrl)) {
                require(cleanKey.isNotBlank()) { "API-ключ не задан в настройках." }
            }
            val endpoint = "$trimmedUrl/chat/completions"
            val bodyJson = JSONObject().apply {
                put("model", model.ifBlank { "gpt-4o-mini" })
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", "Отвечай чётко, структурированно и на русском языке, удобно для чтения с экрана телевизора."))
                    put(JSONObject().put("role", "user").put("content", prompt))
                })
                put("temperature", 0.3)
            }
            val builder = Request.Builder()
                .url(endpoint)
                .header("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            if (cleanKey.isNotBlank()) {
                builder.header("Authorization", "Bearer $cleanKey")
            }
            if (trimmedUrl.contains("openrouter.ai", ignoreCase = true)) {
                builder.header("HTTP-Referer", "https://github.com/LeonidYasin/tubepilot-tv")
                builder.header("X-Title", "TubePilot TV")
            }

            http.newCall(builder.build()).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: ${raw.take(240)}")
                }
                val parsed = JSONObject(raw)
                val choices = parsed.optJSONArray("choices")
                val msg = choices?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
                val cleaned = msg?.let(::stripReasoningTags).orEmpty()
                cleaned.takeIf { it.isNotBlank() } ?: error("Пустой ответ от API.")
            }
        }
    }
}
