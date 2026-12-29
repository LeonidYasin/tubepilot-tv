package com.tubepilot.tv

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import kotlin.math.min

/**
 * Selects and ranks the strongest currently available `:free` OpenRouter models using the
 * BionicForge intelligence-score heuristic (Artificial Analysis indexes, parameter count `B`,
 * `tools` support, context window) and handles automatic failover across candidates on 429/5xx/timeout.
 */
object OpenRouterFreeSelector {

    data class FreeModelCandidate(
        val id: String,
        val name: String,
        val contextLength: Int,
        val supportsTools: Boolean,
        val isFree: Boolean,
        val intelScore: Double
    )

    private val PARAM_BILLIONS_RE = Regex("(?i)(?:^|[-_/])(\\d+(?:\\.\\d+)?)b(?:$|[-_/:])")

    private val cacheLock = Any()
    private var cachedBaseUrl: String = ""
    private var cachedAtMs: Long = 0L
    private var cachedRanked: List<FreeModelCandidate> = emptyList()
    private const val CACHE_TTL_MS = 5 * 60_000L

    fun shouldUseAutoBestFree(baseUrl: String, model: String, autoFlag: Boolean): Boolean {
        val url = baseUrl.trim().lowercase()
        if (!url.contains("openrouter.ai")) return false
        val m = model.trim()
        return autoFlag || m.isBlank() || m.equals("auto:free", ignoreCase = true) || m.equals("openrouter/free", ignoreCase = true)
    }

    fun computeIntelScore(
        id: String,
        ctxLen: Int,
        supportedParams: List<String>,
        aaBenchmarks: Map<String, Double>
    ): Double {
        val weights = mapOf(
            "coding_agent_index" to 2.0,
            "coding_index" to 1.9,
            "agentic_index" to 1.9,
            "intelligence_index" to 1.8,
            "engineering_index" to 1.3,
            "cyber_index" to 1.1,
            "finance_and_accounting_index" to 0.9,
            "legal_index" to 0.9,
            "strategy_and_ops_index" to 0.9,
            "economics_index" to 0.9
        )
        var bench = 0.0
        for ((k, w) in weights) {
            val raw = aaBenchmarks[k] ?: continue
            if (raw > 0.0) {
                val weighted = raw * w
                if (weighted > bench) bench = weighted
            }
        }
        var score = bench
        val paramMatch = PARAM_BILLIONS_RE.find(id)
        if (paramMatch != null) {
            val b = paramMatch.groupValues[1].toDoubleOrNull()
            if (b != null && b > 0.0) {
                score += min(18.0, b * 0.35)
            }
        }
        if (supportedParams.any { it.equals("tools", ignoreCase = true) }) {
            score += 15.0
        }
        if (ctxLen > 0) {
            score += min(10.0, (ctxLen.toDouble() / 200_000.0) * 4.0)
        }
        if (id.startsWith("~")) score -= 50.0
        if (id == "openrouter/free") score -= 30.0
        return ((score * 10.0).toInt()) / 10.0
    }

    fun rankFreeModelsFromJson(rawJson: String): List<FreeModelCandidate> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val data = root.optJSONArray("data") ?: return emptyList()
        val list = mutableListOf<FreeModelCandidate>()
        for (i in 0 until data.length()) {
            val obj = data.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isBlank()) continue
            val pricing = obj.optJSONObject("pricing")
            val promptZero = pricing?.optString("prompt")?.trim()?.toDoubleOrNull() == 0.0
            val compZero = pricing?.optString("completion")?.trim()?.toDoubleOrNull() == 0.0
            val isFree = id.endsWith(":free") || id == "openrouter/free" || (promptZero && compZero)
            if (!isFree) continue

            val ctx = obj.optInt("context_length", 0)
                .takeIf { it > 0 }
                ?: obj.optInt("max_model_len", 0).takeIf { it > 0 }
                ?: 131_072
            val paramsArr = obj.optJSONArray("supported_parameters")
            val supportedParams = mutableListOf<String>()
            if (paramsArr != null) {
                for (p in 0 until paramsArr.length()) {
                    val s = paramsArr.optString(p).trim()
                    if (s.isNotBlank()) supportedParams += s
                }
            }
            val aaObj = obj.optJSONObject("benchmarks")?.optJSONObject("artificial_analysis")
            val aaMap = mutableMapOf<String, Double>()
            if (aaObj != null) {
                val keys = aaObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = aaObj.optDouble(k, Double.NaN)
                    if (!v.isNaN() && v > 0.0) aaMap[k] = v
                }
            }
            val score = computeIntelScore(id, ctx, supportedParams, aaMap)
            val name = obj.optString("name").trim().ifBlank { id }
            list += FreeModelCandidate(
                id = id,
                name = name,
                contextLength = ctx,
                supportsTools = supportedParams.any { it.equals("tools", ignoreCase = true) },
                isFree = true,
                intelScore = score
            )
        }
        val sorted = list.sortedWith(
            compareBy<FreeModelCandidate> { it.id == "openrouter/free" }
                .thenByDescending { it.intelScore }
                .thenByDescending { it.contextLength }
                .thenBy { it.id }
        ).toMutableList()
        if (sorted.none { it.id == "openrouter/free" }) {
            sorted += FreeModelCandidate(
                id = "openrouter/free",
                name = "OpenRouter Free Models Router",
                contextLength = 200_000,
                supportsTools = true,
                isFree = true,
                intelScore = -30.0
            )
        }
        return sorted
    }

    fun isFailoverableError(errMsg: String): Boolean {
        val m = errMsg.lowercase(Locale.US)
        return m.contains("http 429") ||
            m.contains("http 404") ||
            m.contains("http 402") ||
            m.contains("http 403") ||
            m.contains("http 502") ||
            m.contains("http 503") ||
            m.contains("http 524") ||
            m.contains("rate limit") ||
            m.contains("timeout") ||
            m.contains("timed out") ||
            m.contains("пустой ответ")
    }

    fun getCachedContextLength(modelId: String): Int {
        val clean = modelId.trim()
        if (clean.isBlank()) return 0
        synchronized(cacheLock) {
            return cachedRanked.firstOrNull { it.id.equals(clean, ignoreCase = true) }?.contextLength ?: 0
        }
    }

    fun computeSingleTurnCharLimit(modelId: String, isOpenRouter: Boolean): Int {
        val knownCtx = getCachedContextLength(modelId)
        val effCtx = when {
            knownCtx > 0 -> knownCtx
            isOpenRouter -> 131_072
            else -> 96_000
        }
        return (effCtx * 1.85).toInt().coerceIn(60_000, 320_000)
    }

    fun fetchRankedFreeModels(
        http: OkHttpClient,
        baseUrl: String,
        apiKey: String,
        forceRefresh: Boolean = false
    ): Result<List<FreeModelCandidate>> {
        val trimmed = baseUrl.trim().trimEnd('/').ifBlank { "https://openrouter.ai/api/v1" }
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            if (!forceRefresh &&
                cachedBaseUrl.equals(trimmed, ignoreCase = true) &&
                cachedRanked.isNotEmpty() &&
                (now - cachedAtMs) < CACHE_TTL_MS
            ) {
                return Result.success(cachedRanked)
            }
        }
        return runCatching {
            val cleanKey = AppPrefs.normalizeBearerToken(apiKey)
            val req = Request.Builder()
                .url("$trimmed/models")
                .header("Accept", "application/json")
                .header("HTTP-Referer", "https://github.com/LeonidYasin/tubepilot-tv")
                .header("X-Title", "TubePilot TV")
                .apply {
                    if (cleanKey.isNotBlank()) header("Authorization", "Bearer $cleanKey")
                }
                .build()
            val raw = http.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("HTTP ${resp.code}: ${body.take(180)}")
                body
            }
            val ranked = rankFreeModelsFromJson(raw)
            if (ranked.isNotEmpty()) {
                synchronized(cacheLock) {
                    cachedBaseUrl = trimmed
                    cachedRanked = ranked
                    cachedAtMs = System.currentTimeMillis()
                }
            }
            ranked
        }
    }
}
