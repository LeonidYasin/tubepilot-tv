package com.tubepilot.tv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class TunXboxProfile(
    val id: Long,
    val name: String,
    val type: String,
    val pingMs: Int,
    val selected: Boolean,
    val active: Boolean
)

data class TunXboxStatus(
    val connected: Boolean,
    val vpnState: String,
    val versionName: String,
    val activeProfileName: String,
    val selectedProfileName: String,
    val remoteControlEnabled: Boolean
)

object TunXboxParser {
    fun parseStatus(jsonRaw: String): TunXboxStatus {
        val obj = JSONObject(jsonRaw)
        val vpnState = obj.optString("vpnState", "UNKNOWN")
        val versionName = obj.optString("versionName", "")
        val activeObj = obj.optJSONObject("activeProfile")
        val selectedObj = obj.optJSONObject("selectedProfile")
        val settingsObj = obj.optJSONObject("settings")
        return TunXboxStatus(
            connected = vpnState.equals("Connected", ignoreCase = true),
            vpnState = vpnState,
            versionName = versionName,
            activeProfileName = activeObj?.optString("name").orEmpty(),
            selectedProfileName = selectedObj?.optString("name").orEmpty(),
            remoteControlEnabled = settingsObj?.optBoolean("mcpRemoteControl", false) ?: false
        )
    }

    fun parseProfiles(jsonRaw: String): List<TunXboxProfile> {
        val obj = JSONObject(jsonRaw)
        val arr = obj.optJSONArray("profiles") ?: return emptyList()
        val list = ArrayList<TunXboxProfile>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            list.add(
                TunXboxProfile(
                    id = item.optLong("id", -1L),
                    name = item.optString("name", "Profile #${i + 1}"),
                    type = item.optString("type", ""),
                    pingMs = item.optInt("pingMs", -1),
                    selected = item.optBoolean("selected", false),
                    active = item.optBoolean("active", false)
                )
            )
        }
        return list
    }
}

/**
 * HTTP client for the embedded TunXBox LAN/localhost diagnostics server (default :8766).
 */
class TunXboxClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()
) {
    suspend fun fetchStatus(baseUrl: String, token: String): Result<TunXboxStatus> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = get(baseUrl, "/api/v1/status", token)
                TunXboxParser.parseStatus(raw)
            }
        }

    suspend fun fetchProfiles(baseUrl: String, token: String): Result<List<TunXboxProfile>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = get(baseUrl, "/api/v1/profiles", token)
                TunXboxParser.parseProfiles(raw)
            }
        }

    suspend fun selectProfile(baseUrl: String, token: String, profileId: Long, reload: Boolean = true): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject()
                    .put("profile_id", profileId)
                    .put("reload", reload)
                    .toString()
                post(baseUrl, "/api/v1/actions/select", token, body)
            }
        }

    suspend fun controlVpn(baseUrl: String, token: String, action: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = JSONObject().put("action", action).toString()
                post(baseUrl, "/api/v1/actions/vpn", token, body)
            }
        }

    suspend fun callMcpTool(baseUrl: String, token: String, toolName: String, args: JSONObject): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val rpc = JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", 1)
                    .put("method", "tools/call")
                    .put(
                        "params",
                        JSONObject()
                            .put("name", toolName)
                            .put("arguments", args)
                    )
                    .toString()
                val raw = post(baseUrl, "/mcp", token, rpc)
                val envelope = JSONObject(raw)
                if (envelope.has("error")) {
                    error(envelope.optJSONObject("error")?.optString("message") ?: "TunXBox MCP error")
                }
                val result = envelope.optJSONObject("result") ?: JSONObject()
                val isError = result.optBoolean("isError", false)
                val content = result.optJSONArray("content")
                val text = (0 until (content?.length() ?: 0))
                    .mapNotNull { content?.optJSONObject(it) }
                    .firstOrNull { it.optString("type") == "text" }
                    ?.optString("text")
                    .orEmpty()
                val parsed = runCatching { JSONObject(text) }.getOrNull() ?: JSONObject().put("text", text)
                if (isError) {
                    error(parsed.optString("error").ifBlank { text.ifBlank { "TunXBox MCP tool error" } })
                }
                parsed
            }
        }

    suspend fun configureRuProtection(
        baseUrl: String,
        token: String,
        enabled: Boolean,
        reload: Boolean = true
    ): Result<JSONObject> = callMcpTool(
        baseUrl,
        token,
        "configure_ru_protection",
        JSONObject()
            .put("enabled", enabled)
            .put("reload", reload)
    )

    suspend fun configureDirectDomains(
        baseUrl: String,
        token: String,
        action: String,
        domains: List<String> = emptyList(),
        enableRuProtection: Boolean? = null,
        reload: Boolean = true,
        packages: List<String> = emptyList(),
        ruleName: String? = null
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject()
                .put("action", action)
                .put("domains", org.json.JSONArray(domains))
                .put("reload", reload)
            if (enableRuProtection != null) {
                payload.put("enable_ru_protection", enableRuProtection)
            }
            if (packages.isNotEmpty()) {
                payload.put("packages", org.json.JSONArray(packages))
            }
            if (!ruleName.isNullOrBlank()) {
                payload.put("rule_name", ruleName)
            }
            val directRes = runCatching {
                JSONObject(post(baseUrl, "/api/v1/actions/direct_domains", token, payload.toString()))
            }
            if (directRes.isSuccess) {
                directRes.getOrThrow()
            } else {
                val msg = directRes.exceptionOrNull()?.message.orEmpty()
                // Fallback gracefully on TunXBox builds without /actions/direct_domains: ensure RU protection is ON
                if (msg.contains("HTTP 404") || msg.contains("Not found", ignoreCase = true)) {
                    val ruArgs = JSONObject().put("reload", reload)
                    if (enableRuProtection != false) {
                        ruArgs.put("enabled", true)
                    }
                    val ruRes = callMcpTool(baseUrl, token, "configure_ru_protection", ruArgs).getOrThrow()
                    JSONObject()
                        .put("ok", true)
                        .put("fallback", "ru_protection_only")
                        .put("ruProtection", ruRes.optBoolean("ruProtection", true))
                        .put("reloaded", ruRes.optBoolean("reloaded", false))
                        .put("domains", org.json.JSONArray(domains))
                } else {
                    throw directRes.exceptionOrNull()!!
                }
            }
        }
    }

    suspend fun configureVerificationAlignment(
        baseUrl: String,
        token: String,
        alignDirect: Boolean,
        appPackage: String = BuildConfig.APPLICATION_ID,
        reload: Boolean = true
    ): Result<JSONObject> = configureDirectDomains(
        baseUrl = baseUrl,
        token = token,
        action = if (alignDirect) "set" else "clear",
        domains = if (alignDirect) SearchUrlResolver.RU_VERIFICATION_HOSTS else emptyList(),
        enableRuProtection = if (alignDirect) true else null,
        reload = reload,
        packages = if (alignDirect) listOf(appPackage) else emptyList(),
        ruleName = SearchUrlResolver.RU_VERIFICATION_RULE_NAME
    )

    private fun get(baseUrl: String, path: String, token: String): String {
        val url = "${baseUrl.trimEnd('/')}$path"
        val builder = Request.Builder().url(url).get()
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        return execute(builder.build())
    }

    private fun post(baseUrl: String, path: String, token: String, jsonBody: String): String {
        val url = "${baseUrl.trimEnd('/')}$path"
        val builder = Request.Builder()
            .url(url)
            .header("Content-Type", "application/json")
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        return execute(builder.build())
    }

    private fun execute(request: Request): String {
        http.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 401) {
                error("HTTP 401: неверный или не заданный Bearer-токен TunXBox (укажите токен из TunXBox → Remote Diagnostics).")
            }
            if (resp.code == 403) {
                error("HTTP 403: в TunXBox отключено удалённое управление (включите Remote Control в TunXBox).")
            }
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code}: ${raw.take(200)}")
            }
            return raw
        }
    }
}
