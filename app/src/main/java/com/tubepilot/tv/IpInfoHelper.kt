package com.tubepilot.tv

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Fetches real external IP / country info from public endpoints (no API key, no mock fallbacks).
 */
object IpInfoHelper {
    data class IpSnapshot(
        val ip: String,
        val countryCode: String,
        val countryName: String,
        val city: String,
        val isp: String,
        val source: String,
        val fetchedAtMs: Long
    ) {
        val flagEmoji: String get() = countryCodeToFlag(countryCode)
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    @Volatile
    var cached: IpSnapshot? = null
        private set

    fun countryCodeToFlag(rawCode: String?): String {
        val cc = rawCode.orEmpty().trim().uppercase(Locale.ROOT)
        if (cc.length != 2 || cc.any { it !in 'A'..'Z' }) return "🌐"
        val first = Character.toChars(0x1F1E6 + (cc[0] - 'A'))
        val second = Character.toChars(0x1F1E6 + (cc[1] - 'A'))
        return String(first) + String(second)
    }

    fun parseIpWhoIs(body: String, nowMs: Long = System.currentTimeMillis()): IpSnapshot? {
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (!obj.optBoolean("success", false)) return null
        val ip = obj.optString("ip", "").trim()
        val cc = obj.optString("country_code", "").trim().uppercase(Locale.ROOT)
        if (ip.isBlank() || cc.isBlank()) return null
        val isp = obj.optJSONObject("connection")?.optString("isp", "").orEmpty().trim()
        return IpSnapshot(
            ip = ip,
            countryCode = cc,
            countryName = obj.optString("country", cc).trim(),
            city = obj.optString("city", "").trim(),
            isp = isp,
            source = "ipwho.is",
            fetchedAtMs = nowMs
        )
    }

    fun parseIpApi(body: String, nowMs: Long = System.currentTimeMillis()): IpSnapshot? {
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (obj.optString("status") != "success") return null
        val ip = obj.optString("query", "").trim()
        val cc = obj.optString("countryCode", "").trim().uppercase(Locale.ROOT)
        if (ip.isBlank() || cc.isBlank()) return null
        return IpSnapshot(
            ip = ip,
            countryCode = cc,
            countryName = obj.optString("country", cc).trim(),
            city = obj.optString("city", "").trim(),
            isp = obj.optString("isp", "").trim(),
            source = "ip-api.com",
            fetchedAtMs = nowMs
        )
    }

    fun formatCompactBadge(
        snapshot: IpSnapshot?,
        isDirectBypass: Boolean,
        ruProtectionKnownOn: Boolean,
        fetchError: String?,
        antiBotWarning: Boolean = false,
        verificationAligned: Boolean = false
    ): String {
        if (isDirectBypass) {
            return when {
                antiBotWarning && !verificationAligned -> "🇷🇺 RU · ⚠️"
                verificationAligned -> if (ruProtectionKnownOn) "🇷🇺 RU · ✓пр" else "⚡ ✓пр"
                ruProtectionKnownOn -> "🇷🇺 RU · прямо"
                else -> "⚡ прямо"
            }
        }
        if (snapshot != null) {
            return "${snapshot.flagEmoji} ${snapshot.countryCode} ${snapshot.ip}"
        }
        return if (!fetchError.isNullOrBlank()) "🌐 IP: ?" else "🌐 IP: …"
    }

    fun fetchFresh(force: Boolean = false): Result<IpSnapshot> {
        val cur = cached
        val now = System.currentTimeMillis()
        if (!force && cur != null && now - cur.fetchedAtMs < 5 * 60_000L) {
            return Result.success(cur)
        }
        val primaryErr = runCatching {
            val req = Request.Builder()
                .url("https://ipwho.is/")
                .header("User-Agent", "TubePilotTV/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                parseIpWhoIs(body, now) ?: error("invalid ipwho.is json")
            }
        }
        primaryErr.getOrNull()?.let { snap ->
            cached = snap
            return Result.success(snap)
        }
        val fallbackErr = runCatching {
            val req = Request.Builder()
                .url("http://ip-api.com/json/?fields=status,country,countryCode,city,isp,query")
                .header("User-Agent", "TubePilotTV/1.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                parseIpApi(body, now) ?: error("invalid ip-api json")
            }
        }
        fallbackErr.getOrNull()?.let { snap ->
            cached = snap
            return Result.success(snap)
        }
        return Result.failure(fallbackErr.exceptionOrNull() ?: primaryErr.exceptionOrNull() ?: IllegalStateException("IP lookup unavailable"))
    }
}
