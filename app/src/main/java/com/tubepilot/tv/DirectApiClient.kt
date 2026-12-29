package com.tubepilot.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Direct OpenAI-compatible HTTP client supporting SSE streaming, OpenRouter Auto-Best `:free`
 * model ranking & automatic failover (matching BionicForge), OpenAI, and local LAN servers,
 * with client-side multi-turn session history that preserves the immutable KV prefix across follow-ups.
 */
class DirectApiClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val streamHttp: OkHttpClient by lazy {
        http.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(95, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .build()
    }

    data class ChatMessage(val role: String, val content: String)

    data class CompletionMeta(
        val text: String,
        val usedModel: String,
        val promptChars: Int,
        val elapsedMs: Long,
        val reusedSession: Boolean
    )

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
    private val lastThreadModel = ConcurrentHashMap<String, String>()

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

        fun stripReasoningTags(raw: String): String {
            var cleaned = raw.replace(THINK_BLOCK_RE, "")
            val openThink = cleaned.indexOf("<think>", ignoreCase = true)
            if (openThink >= 0) {
                cleaned = cleaned.substring(0, openThink)
            }
            return cleaned.trim()
        }

        fun parseSseDelta(rawDataLine: String): Pair<String, String>? {
            val payload = rawDataLine.trim().removePrefix("data:").trim()
            if (payload.isBlank() || payload == "[DONE]") return null
            val obj = runCatching { JSONObject(payload) }.getOrNull() ?: return null
            val errObj = obj.optJSONObject("error")
            if (errObj != null) {
                val msg = errObj.optString("message").ifBlank { errObj.toString() }
                error(msg)
            }
            val ch = obj.optJSONArray("choices")?.optJSONObject(0) ?: return null
            val delta = ch.optJSONObject("delta") ?: ch.optJSONObject("message") ?: return null
            val text = delta.optString("content")
            val reasoning = delta.optString("reasoning_content").ifBlank { delta.optString("reasoning") }
            return text to reasoning
        }
    }

    fun resolvedModelForSession(threadKey: String, baseUrl: String, configuredModel: String): String {
        val prev = lastThreadModel[threadKey.trim()]
        if (!prev.isNullOrBlank() && sessionTracker.canReuse(threadKey, baseUrl, prev)) {
            return prev
        }
        return configuredModel.ifBlank { "gpt-4o-mini" }.trim()
    }

    fun canReuseSession(threadKey: String, baseUrl: String, model: String): Boolean {
        if (threadKey.isBlank()) return false
        val effModel = resolvedModelForSession(threadKey, baseUrl, model)
        return sessionTracker.canReuse(threadKey, baseUrl, effModel)
    }

    fun clearSession(threadKey: String? = null) {
        sessionTracker.clear(threadKey)
        if (threadKey == null) lastThreadModel.clear() else lastThreadModel.remove(threadKey.trim())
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
    ): Result<String> = streamSession(
        threadKey = threadKey,
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        prompt = prompt,
        newChat = newChat,
        autoBestFreeOpenRouter = false
    ).map { it.text }

    suspend fun streamSession(
        threadKey: String?,
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        newChat: Boolean,
        autoBestFreeOpenRouter: Boolean = false,
        onStatus: (String) -> Unit = {},
        onPartialText: (String) -> Unit = {}
    ): Result<CompletionMeta> = withContext(Dispatchers.IO) {
        runCatching {
            val startedMs = System.currentTimeMillis()
            val trimmedUrl = baseUrl.trim().trimEnd('/')
                .ifBlank { if (autoBestFreeOpenRouter) "https://openrouter.ai/api/v1" else "" }
            require(trimmedUrl.startsWith("http://") || trimmedUrl.startsWith("https://")) {
                "Укажите корректный API Base URL (http://... или https://...)."
            }
            val cleanKey = AppPrefs.normalizeBearerToken(apiKey)
            if (!isLocalOrPrivateUrl(trimmedUrl)) {
                require(cleanKey.isNotBlank()) { "API-ключ не задан в настройках." }
            }

            val existingModel = threadKey?.takeIf { !newChat && it.isNotBlank() }?.let {
                val m = lastThreadModel[it.trim()]
                if (!m.isNullOrBlank() && sessionTracker.canReuse(it, trimmedUrl, m)) m else null
            }
            val effectiveNew = newChat || threadKey.isNullOrBlank() || existingModel == null
            val useAutoFree = existingModel == null &&
                OpenRouterFreeSelector.shouldUseAutoBestFree(trimmedUrl, model, autoBestFreeOpenRouter)

            val candidates: List<Pair<String, Double>> = when {
                existingModel != null -> listOf(existingModel to 0.0)
                useAutoFree -> {
                    onStatus("🔍 OpenRouter: подбираю самую мощную бесплатную :free модель...")
                    val ranked = OpenRouterFreeSelector.fetchRankedFreeModels(streamHttp, trimmedUrl, cleanKey).getOrNull()
                    if (!ranked.isNullOrEmpty()) {
                        val top = ranked.take(5).map { it.id to it.intelScore }
                        val first = ranked.first()
                        onStatus("🏆 OpenRouter: #1 ${first.id} (AI ${first.intelScore}, ${first.contextLength / 1000}k)")
                        top
                    } else {
                        onStatus("⚠ OpenRouter список недоступен — пробую openrouter/free")
                        listOf("openrouter/free" to 0.0)
                    }
                }
                else -> listOf(model.ifBlank { "gpt-4o-mini" }.trim() to 0.0)
            }

            var lastErr: Throwable? = null
            for (idx in candidates.indices) {
                val (candModel, score) = candidates[idx]
                val messages = sessionTracker.buildRequestMessages(
                    threadKey = threadKey,
                    baseUrl = trimmedUrl,
                    model = candModel,
                    userPrompt = prompt,
                    newChat = effectiveNew
                )
                val promptChars = messages.sumOf { it.content.length }
                val scoreLabel = if (score > 0.0) " (AI $score)" else ""
                onStatus("📤 Подключение к $candModel$scoreLabel · промпт $promptChars симв...")

                val attempt = executeStreamingChat(
                    baseUrl = trimmedUrl,
                    cleanKey = cleanKey,
                    model = candModel,
                    messages = messages,
                    startedMs = startedMs,
                    onStatus = onStatus,
                    onPartialText = onPartialText
                )
                if (attempt.isSuccess) {
                    val reply = attempt.getOrThrow()
                    if (!threadKey.isNullOrBlank()) {
                        sessionTracker.commitTurn(threadKey, trimmedUrl, candModel, prompt, reply, effectiveNew)
                        lastThreadModel[threadKey.trim()] = candModel
                    }
                    return@runCatching CompletionMeta(
                        text = reply,
                        usedModel = candModel,
                        promptChars = promptChars,
                        elapsedMs = System.currentTimeMillis() - startedMs,
                        reusedSession = !effectiveNew
                    )
                }

                val err = attempt.exceptionOrNull()!!
                lastErr = err
                val canFailover = idx < candidates.lastIndex &&
                    (useAutoFree || OpenRouterFreeSelector.isFailoverableError(err.message.orEmpty()))
                if (!canFailover) {
                    if (!effectiveNew && !threadKey.isNullOrBlank()) sessionTracker.clear(threadKey)
                    throw err
                }
                val nextCand = candidates[idx + 1]
                val shortErr = err.message.orEmpty().take(48)
                onStatus("🔄 OpenRouter $candModel ($shortErr) → пробую #${idx + 2} ${nextCand.first}...")
            }
            if (!effectiveNew && !threadKey.isNullOrBlank()) sessionTracker.clear(threadKey)
            throw (lastErr ?: IllegalStateException("Все модели OpenRouter недоступны"))
        }
    }

    private fun executeStreamingChat(
        baseUrl: String,
        cleanKey: String,
        model: String,
        messages: List<ChatMessage>,
        startedMs: Long,
        onStatus: (String) -> Unit,
        onPartialText: (String) -> Unit
    ): Result<String> = runCatching {
        val endpoint = "$baseUrl/chat/completions"
        val msgArray = JSONArray().apply {
            messages.forEach { m ->
                put(JSONObject().put("role", m.role).put("content", m.content))
            }
        }
        val bodyJson = JSONObject().apply {
            put("model", model)
            put("messages", msgArray)
            put("temperature", 0.3)
            put("stream", true)
        }
        val builder = Request.Builder()
            .url(endpoint)
            .header("Content-Type", "application/json")
            .header("Accept", "text/event-stream")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (cleanKey.isNotBlank()) builder.header("Authorization", "Bearer $cleanKey")
        if (baseUrl.contains("openrouter.ai", ignoreCase = true)) {
            builder.header("HTTP-Referer", "https://github.com/LeonidYasin/tubepilot-tv")
            builder.header("X-Title", "TubePilot TV")
        }

        streamHttp.newCall(builder.build()).execute().use { resp ->
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (!resp.isSuccessful) {
                val errBody = resp.body?.string().orEmpty()
                error("HTTP ${resp.code}: ${errBody.take(220)}")
            }
            val body = resp.body ?: error("Пустое тело ответа сервера.")
            if (!contentType.contains("event-stream")) {
                val raw = body.string()
                val parsed = JSONObject(raw)
                val choices = parsed.optJSONArray("choices")
                val msg = choices?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
                val cleaned = msg?.let(::stripReasoningTags).orEmpty()
                return@use cleaned.takeIf { it.isNotBlank() } ?: error("Пустой ответ от API.")
            }

            val rawAcc = StringBuilder()
            var reasoningChars = 0
            var lastEmitMs = 0L
            BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank() || line.startsWith(":")) continue
                    if (line.startsWith("data:")) {
                        val parsedDelta = parseSseDelta(line) ?: continue
                        val (deltaContent, deltaReasoning) = parsedDelta
                        if (deltaReasoning.isNotEmpty()) reasoningChars += deltaReasoning.length
                        if (deltaContent.isNotEmpty()) rawAcc.append(deltaContent)

                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 160L) {
                            lastEmitMs = now
                            val sec = (now - startedMs) / 1000L
                            val visible = stripReasoningTags(rawAcc.toString())
                            if (visible.isNotEmpty()) {
                                onPartialText(visible)
                                onStatus("✍ $model · ${visible.length} симв. · ${sec}с")
                            } else {
                                val thinkSize = rawAcc.length + reasoningChars
                                onStatus("💭 $model рассуждает ($thinkSize симв.) · ${sec}с...")
                            }
                        }
                    }
                }
            }
            val finalClean = stripReasoningTags(rawAcc.toString())
            if (finalClean.isNotBlank()) {
                onPartialText(finalClean)
                finalClean
            } else {
                error("Пустой ответ от API ($model).")
            }
        }
    }

    suspend fun complete(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>
    ): Result<String> = withContext(Dispatchers.IO) {
        executeStreamingChat(
            baseUrl = baseUrl.trim().trimEnd('/'),
            cleanKey = AppPrefs.normalizeBearerToken(apiKey),
            model = model.ifBlank { "gpt-4o-mini" },
            messages = messages,
            startedMs = System.currentTimeMillis(),
            onStatus = {},
            onPartialText = {}
        )
    }
}
