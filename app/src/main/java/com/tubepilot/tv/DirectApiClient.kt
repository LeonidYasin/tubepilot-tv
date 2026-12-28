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
 * Direct OpenAI-compatible HTTP client supporting OpenRouter, OpenAI, and local LAN llama.cpp / PolyStrata servers,
 * with client-side multi-turn session history that preserves the immutable KV prefix across follow-ups.
 */
class DirectApiClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    data class ChatMessage(val role: String, val content: String)

    /**
     * Thread-safe LRU cache of recent per-video OpenAI chat conversations so follow-up presets and questions
     * reuse the initial transcript turn without re-fetching captions or breaking prompt prefix KV caches.
     */
    class SessionTracker(private val maxSessions: Int = 4, private val maxMessagesPerSession: Int = 17) {
        private data class ScopeKey(val threadKey: String, val baseUrl: String, val model: String)

        private val lock = Any()
        private val sessions = object : LinkedHashMap<ScopeKey, MutableList<ChatMessage>>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ScopeKey, MutableList<ChatMessage>>?): Boolean =
                size > maxSessions
        }

        private fun normalizeScope(threadKey: String, baseUrl: String, model: String): ScopeKey =
            ScopeKey(
                threadKey = threadKey.trim(),
                baseUrl = baseUrl.trim().trimEnd('/').lowercase(),
                model = model.ifBlank { "gpt-4o-mini" }.trim()
            )

        fun canReuse(threadKey: String, baseUrl: String, model: String): Boolean {
            if (threadKey.isBlank()) return false
            val key = normalizeScope(threadKey, baseUrl, model)
            synchronized(lock) {
                return sessions[key]?.size?.let { it >= 3 } == true
            }
        }

        fun buildRequestMessages(
            threadKey: String?,
            baseUrl: String,
            model: String,
            userPrompt: String,
            newChat: Boolean,
            systemPrompt: String = DEFAULT_SYSTEM_PROMPT
        ): List<ChatMessage> {
            val userMsg = ChatMessage("user", userPrompt)
            if (newChat || threadKey.isNullOrBlank()) {
                return listOf(ChatMessage("system", systemPrompt), userMsg)
            }
            val key = normalizeScope(threadKey, baseUrl, model)
            synchronized(lock) {
                val existing = sessions[key]
                return if (existing != null && existing.size >= 3) {
                    existing + userMsg
                } else {
                    listOf(ChatMessage("system", systemPrompt), userMsg)
                }
            }
        }

        fun commitTurn(
            threadKey: String?,
            baseUrl: String,
            model: String,
            userPrompt: String,
            assistantReply: String,
            newChat: Boolean,
            systemPrompt: String = DEFAULT_SYSTEM_PROMPT
        ) {
            if (threadKey.isNullOrBlank()) return
            val key = normalizeScope(threadKey, baseUrl, model)
            val userMsg = ChatMessage("user", userPrompt)
            val assistantMsg = ChatMessage("assistant", assistantReply)
            synchronized(lock) {
                val existing = if (newChat) null else sessions[key]
                if (existing != null && existing.size >= 3) {
                    existing.add(userMsg)
                    existing.add(assistantMsg)
                    trimOverflow(existing)
                    sessions[key] = existing
                } else {
                    sessions[key] = mutableListOf(ChatMessage("system", systemPrompt), userMsg, assistantMsg)
                }
            }
        }

        private fun trimOverflow(msgs: MutableList<ChatMessage>) {
            // Keep [0]=system, [1]=initial transcript turn, [2]=initial reply, and drop oldest middle pairs
            if (msgs.size <= maxMessagesPerSession || msgs.size <= 5) return
            val prefix = msgs.subList(0, 3).toList()
            val tailCount = (maxMessagesPerSession - 3).coerceAtLeast(2)
            val tail = msgs.subList((msgs.size - tailCount).coerceAtLeast(3), msgs.size).toList()
            msgs.clear()
            msgs.addAll(prefix)
            msgs.addAll(tail)
        }

        fun clear(threadKey: String? = null) {
            synchronized(lock) {
                if (threadKey == null) {
                    sessions.clear()
                } else {
                    val clean = threadKey.trim()
                    sessions.keys.removeAll { it.threadKey == clean }
                }
            }
        }
    }

    private val sessionTracker = SessionTracker()

    companion object {
        const val DEFAULT_SYSTEM_PROMPT =
            "Отвечай чётко, структурированно и на русском языке, удобно для чтения с экрана телевизора."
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

    fun canReuseSession(threadKey: String, baseUrl: String, model: String): Boolean =
        sessionTracker.canReuse(threadKey, baseUrl, model)

    fun clearSession(threadKey: String? = null) {
        sessionTracker.clear(threadKey)
    }

    suspend fun complete(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String
    ): Result<String> = complete(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        messages = listOf(ChatMessage("system", DEFAULT_SYSTEM_PROMPT), ChatMessage("user", prompt))
    )

    suspend fun completeSession(
        threadKey: String?,
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        newChat: Boolean
    ): Result<String> {
        val effectiveNew = newChat || threadKey.isNullOrBlank() || !sessionTracker.canReuse(threadKey, baseUrl, model)
        val messages = sessionTracker.buildRequestMessages(threadKey, baseUrl, model, prompt, effectiveNew)
        val result = complete(baseUrl, apiKey, model, messages)
        result.onSuccess { reply ->
            sessionTracker.commitTurn(threadKey, baseUrl, model, prompt, reply, effectiveNew)
        }.onFailure {
            if (!effectiveNew) sessionTracker.clear(threadKey)
        }
        return result
    }

    suspend fun complete(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>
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
            val msgArray = JSONArray().apply {
                messages.forEach { m ->
                    put(JSONObject().put("role", m.role).put("content", m.content))
                }
            }
            val bodyJson = JSONObject().apply {
                put("model", model.ifBlank { "gpt-4o-mini" })
                put("messages", msgArray)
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
