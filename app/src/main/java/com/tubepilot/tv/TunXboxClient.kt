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
