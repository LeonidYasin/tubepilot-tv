package com.tubepilot.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Direct OpenAI-compatible HTTP client for users who configure an explicit API key.
 */
class DirectApiClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    suspend fun complete(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(apiKey.isNotBlank()) { "API-ключ не задан в настройках." }
            val endpoint = "${baseUrl.trimEnd('/')}/chat/completions"
            val bodyJson = JSONObject().apply {
                put("model", model.ifBlank { "gpt-4o-mini" })
                put("messages", JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", "Отвечай чётко, структурированно и на русском языке, удобно для чтения с экрана телевизора."))
                    put(JSONObject().put("role", "user").put("content", prompt))
                })
                put("temperature", 0.3)
            }
            val request = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            http.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: ${raw.take(240)}")
                }
                val parsed = JSONObject(raw)
                val choices = parsed.optJSONArray("choices")
                val msg = choices?.optJSONObject(0)?.optJSONObject("message")?.optString("content")
                msg?.takeIf { it.isNotBlank() } ?: error("Пустой ответ от API.")
            }
        }
    }
}
