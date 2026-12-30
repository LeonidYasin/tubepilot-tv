package com.tubepilot.tv

import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class NavMode(val id: String, val label: String) {
    SPATIAL("spatial", "D-Pad (по элементам)"),
    CURSOR("cursor", "Виртуальный курсор"),
    PLAYER("player", "Плеер (перемотка/пауза)");

    fun next(): NavMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromId(id: String?): NavMode = values().firstOrNull { it.id == id } ?: SPATIAL
    }
}

enum class UaProfile(val id: String, val label: String) {
    AUTO("auto", "Авто (Телефон: моб. / ТВ: ПК)"),
    DESKTOP("desktop", "Всегда ПК-версия"),
    MOBILE("mobile", "Всегда мобильная"),
    SMART_TV("tv", "YouTube TV (SmartTV)");

    fun next(): UaProfile {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromId(id: String?): UaProfile = values().firstOrNull { it.id == id } ?: AUTO
    }
}

enum class ThemeMode(val id: String, val label: String) {
    DARK("dark", "Тёмная (ночная)"),
    LIGHT("light", "Светлая"),
    AUTO("auto", "Системная");

    fun next(): ThemeMode {
        val all = values()
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromId(id: String?): ThemeMode = values().firstOrNull { it.id == id } ?: DARK
    }
}

object ThemeCookieHelper {
    fun extractPrefCookieValue(rawCookies: String?): String {
        if (rawCookies.isNullOrBlank()) return ""
        return rawCookies.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("PREF=") }
            ?.removePrefix("PREF=")
            .orEmpty()
    }

    fun updateYouTubePrefValue(existingPrefValue: String?, dark: Boolean): String {
        val parts = existingPrefValue.orEmpty()
            .split("&")
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("f6=") }
            .toMutableList()
        parts += if (dark) "f6=400" else "f6=80000"
        return parts.joinToString("&")
    }
}

object GoogleAuthUaHelper {
    private const val FALLBACK_ANDROID_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    fun isGoogleAuthUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val lower = url.lowercase()
        return lower.contains("://accounts.google.") ||
            lower.contains("://myaccount.google.") ||
            lower.contains("/v3/signin") ||
            lower.contains("/servicelogin")
    }

    /**
     * Converts Android WebView's default User-Agent into a clean Android Chrome User-Agent matching
     * the engine's actual Chromium major version and Sec-CH-UA client hints (stripping `; wv` and
     * `Version/4.0` markers that trigger `accounts.google.com/v3/signin/rejected`).
     */
    fun sanitizeWebViewUserAgent(defaultUa: String?): String {
        val raw = defaultUa?.trim().orEmpty()
        if (raw.isEmpty()) return FALLBACK_ANDROID_CHROME_UA
        var clean = raw
            .replace(Regex(""";\s*wv\b""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\(\s*wv\s*;?\s*""", RegexOption.IGNORE_CASE), "(")
            .replace(Regex("""\bVersion/\d+(?:\.\d+)*\s*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
        return clean.ifBlank { FALLBACK_ANDROID_CHROME_UA }
    }
}

/**
 * Persistent preferences for TubePilot TV remote navigation, WebAI pool, bookmarks, and TunXBox.
 */
class AppPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("tubepilot_prefs", Context.MODE_PRIVATE)

    private val defaultMaxAliveTabs: Int = run {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalMb = memInfo.totalMem / (1024L * 1024L)
        if (totalMb in 1..2560) 1 else 2
    }

    var navMode: NavMode
        get() = NavMode.fromId(prefs.getString("nav_mode", NavMode.SPATIAL.id))
        set(value) = prefs.edit().putString("nav_mode", value.id).apply()

    var uaProfile: UaProfile
        get() = UaProfile.fromId(prefs.getString("ua_profile", UaProfile.AUTO.id))
        set(value) = prefs.edit().putString("ua_profile", value.id).apply()

    var themeMode: ThemeMode
        get() = ThemeMode.fromId(prefs.getString("theme_mode", ThemeMode.DARK.id))
        set(value) = prefs.edit().putString("theme_mode", value.id).apply()

    var adBlockerEnabled: Boolean
        get() = prefs.getBoolean("ad_blocker_enabled", false)
        set(value) {
            prefs.edit().putBoolean("ad_blocker_enabled", value).apply()
            AdTrackBlocker.enabled = value
        }

    var nativePlayerEnabled: Boolean
        get() = prefs.getBoolean("native_player_enabled", false)
        set(value) = prefs.edit().putBoolean("native_player_enabled", value).apply()

    var multiThreadVideoEnabled: Boolean
        get() = prefs.getBoolean("multi_thread_video_enabled", true)
        set(value) = prefs.edit().putBoolean("multi_thread_video_enabled", value).apply()

    var idleVideoPrefetchEnabled: Boolean
        get() = prefs.getBoolean("idle_video_prefetch_enabled", false)
        set(value) = prefs.edit().putBoolean("idle_video_prefetch_enabled", value).apply()

    var nativePreferredHeight: Int
        get() = prefs.getInt("native_preferred_height", 1080)
        set(value) = prefs.edit().putInt("native_preferred_height", value).apply()

    var showTopToolbar: Boolean
        get() = prefs.getBoolean("show_top_toolbar", true)
        set(value) = prefs.edit().putBoolean("show_top_toolbar", value).apply()

    var selectedProviderId: String
        get() = prefs.getString("provider_id", "deepseek") ?: "deepseek"
        set(value) = prefs.edit().putString("provider_id", value).apply()

    var customWebAiUrl: String
        get() = prefs.getString("custom_webai_url", "https://www.perplexity.ai/") ?: "https://www.perplexity.ai/"
        set(value) = prefs.edit().putString("custom_webai_url", value.trim()).apply()

    var maxAliveWebAiTabs: Int
        get() = prefs.getInt("max_alive_webai_tabs", defaultMaxAliveTabs).coerceIn(1, 4)
        set(value) = prefs.edit().putInt("max_alive_webai_tabs", value.coerceIn(1, 4)).apply()

    var includeTimestamps: Boolean
        get() = prefs.getBoolean("include_timestamps", true)
        set(value) = prefs.edit().putBoolean("include_timestamps", value).apply()

    var autoReadTts: Boolean
        get() = prefs.getBoolean("auto_read_tts", false)
        set(value) = prefs.edit().putBoolean("auto_read_tts", value).apply()

    var autoPrefetchTranscript: Boolean
        get() = prefs.getBoolean("auto_prefetch_transcript", true)
        set(value) = prefs.edit().putBoolean("auto_prefetch_transcript", value).apply()

    var autoSummarizeOnOpen: Boolean
        get() = prefs.getBoolean("auto_summarize_on_open", false)
        set(value) = prefs.edit().putBoolean("auto_summarize_on_open", value).apply()

    var aiCanProposePageActions: Boolean
        get() = prefs.getBoolean("ai_can_propose_page_actions", true)
        set(value) = prefs.edit().putBoolean("ai_can_propose_page_actions", value).apply()

    var longPressMenuEnabled: Boolean
        get() = prefs.getBoolean("long_press_menu_enabled", false)
        set(value) = prefs.edit().putBoolean("long_press_menu_enabled", value).apply()

    var liveSubtitleTtsEnabled: Boolean
        get() = prefs.getBoolean("live_subtitle_tts_enabled", false)
        set(value) = prefs.edit().putBoolean("live_subtitle_tts_enabled", value).apply()

    var liveTtsDuckVideo: Boolean
        get() = prefs.getBoolean("live_tts_duck_video", true)
        set(value) = prefs.edit().putBoolean("live_tts_duck_video", value).apply()

    var liveTtsOrigVolumePercent: Int
        get() = if (prefs.contains("live_tts_orig_vol_pct")) {
            prefs.getInt("live_tts_orig_vol_pct", 10).coerceIn(0, 100)
        } else {
            if (liveTtsDuckVideo) 10 else 100
        }
        set(value) {
            val clamped = value.coerceIn(0, 100)
            prefs.edit()
                .putInt("live_tts_orig_vol_pct", clamped)
                .putBoolean("live_tts_duck_video", clamped < 100)
                .apply()
        }

    var liveTtsVoiceName: String
        get() = prefs.getString("live_tts_voice_name", "") ?: ""
        set(value) = prefs.edit().putString("live_tts_voice_name", value.trim()).apply()

    var liveTtsSpeedPercent: Int
        get() = prefs.getInt("live_tts_speed_pct", 110).coerceIn(75, 180)
        set(value) = prefs.edit().putInt("live_tts_speed_pct", value.coerceIn(75, 180)).apply()

    var liveTtsTargetLang: String
        get() = prefs.getString("live_tts_target_lang", "ru")?.ifBlank { "ru" } ?: "ru"
        set(value) = prefs.edit().putString("live_tts_target_lang", value.trim().lowercase().ifBlank { "ru" }).apply()

    var liveTtsPitchPercent: Int
        get() = prefs.getInt("live_tts_pitch_pct", 100).coerceIn(65, 135)
        set(value) = prefs.edit().putInt("live_tts_pitch_pct", value.coerceIn(65, 135)).apply()

    var tunXboxBaseUrl: String
        get() = prefs.getString("tunxbox_url", "http://127.0.0.1:8766") ?: "http://127.0.0.1:8766"
        set(value) = prefs.edit().putString("tunxbox_url", value.trim().trimEnd('/')).apply()

    var tunXboxToken: String
        get() = normalizeTunXboxToken(prefs.getString("tunxbox_token", "") ?: "")
        set(value) = prefs.edit().putString("tunxbox_token", normalizeTunXboxToken(value)).apply()

    companion object {
        private val HEX_64_TOKEN_RE = Regex("(?<![a-zA-Z0-9_-])([0-9a-fA-F]{64})(?![a-zA-Z0-9_-])")

        /** Normalizes LLM/STT API keys (`sk-or-v1-...`, `gsk_...`, `sk-...`) while preserving prefixes intact. */
        fun normalizeApiKey(raw: String): String {
            return raw
                .replace(Regex("[\\r\\n]+"), "")
                .trim()
                .removePrefix("Authorization:")
                .trim()
                .replace(Regex("^Bearer\\s+", RegexOption.IGNORE_CASE), "")
                .trim()
                .trim('"', '\'')
        }

        /** Normalizes TunXBox / OTA 64-hex tokens (safe for extracting hex from Remote Diagnostics text). */
        fun normalizeTunXboxToken(raw: String): String {
            val cleaned = normalizeApiKey(raw)
            HEX_64_TOKEN_RE.find(cleaned)?.groupValues?.getOrNull(1)?.let { hex ->
                return hex.lowercase()
            }
            return cleaned
        }

        /** Preserves `sk-or-v1-...` prefixes (because `-` fails lookbehind) while supporting TunXBox JSON clipboard snippets. */
        fun normalizeBearerToken(raw: String): String = normalizeTunXboxToken(raw)
    }

    var apiBaseUrl: String
        get() = prefs.getString("api_base_url", "https://api.openai.com/v1") ?: "https://api.openai.com/v1"
        set(value) = prefs.edit().putString("api_base_url", value.trim().trimEnd('/')).apply()

    var apiKey: String
        get() = normalizeApiKey(prefs.getString("api_key", "") ?: "")
        set(value) = prefs.edit().putString("api_key", normalizeApiKey(value)).apply()

    var apiModel: String
        get() = prefs.getString("api_model", "gpt-4o-mini") ?: "gpt-4o-mini"
        set(value) = prefs.edit().putString("api_model", value.trim()).apply()

    var openRouterAutoBestFree: Boolean
        get() = prefs.getBoolean("openrouter_auto_best_free", true)
        set(value) = prefs.edit().putBoolean("openrouter_auto_best_free", value).apply()

    var sttBaseUrl: String
        get() = prefs.getString("stt_base_url", "")?.trim() ?: ""
        set(value) = prefs.edit().putString("stt_base_url", value.trim().trimEnd('/')).apply()

    var sttApiKey: String
        get() = normalizeApiKey(prefs.getString("stt_api_key", "") ?: "")
        set(value) = prefs.edit().putString("stt_api_key", normalizeApiKey(value)).apply()

    var sttModel: String
        get() = prefs.getString("stt_model", "")?.trim() ?: ""
        set(value) = prefs.edit().putString("stt_model", value.trim()).apply()

    fun resolveEffectiveSttConfig(): Triple<String, String, String>? {
        val base = sttBaseUrl
        val key = sttApiKey
        if (base.startsWith("http://") || base.startsWith("https://")) {
            val isLocal = DirectApiClient.isLocalOrPrivateUrl(base)
            if (isLocal || key.isNotBlank()) {
                val model = sttModel.ifBlank {
                    when {
                        base.contains("openrouter.ai", ignoreCase = true) -> "google/gemini-2.5-flash"
                        base.contains("groq.com", ignoreCase = true) -> "whisper-large-v3-turbo"
                        else -> "whisper-1"
                    }
                }
                return Triple(base, key, model)
            }
        }
        return null
    }

    private val defaultAllowLan: Boolean = run {
        val um = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        um?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    var debugServerPort: Int
        get() = prefs.getInt("debug_server_port", 8778).coerceIn(1024, 65535)
        set(value) = prefs.edit().putInt("debug_server_port", value.coerceIn(1024, 65535)).apply()

    var debugAllowLan: Boolean
        get() = prefs.getBoolean("debug_allow_lan", defaultAllowLan)
        set(value) = prefs.edit().putBoolean("debug_allow_lan", value).apply()

    var startInNativeYouTube: Boolean
        get() = prefs.getBoolean("start_in_native_yt", defaultAllowLan)
        set(value) = prefs.edit().putBoolean("start_in_native_yt", value).apply()

    var startInLeanbackTv: Boolean
        get() = prefs.getBoolean("start_in_leanback_tv", defaultAllowLan)
        set(value) = prefs.edit().putBoolean("start_in_leanback_tv", value).apply()

    /**
     * TunXBox-style global UI mode flag:
     * false = Pure Android TV Leanback Mode (TvMainActivity)
     * true  = Smartphone / Classic Full Browser Mode (MainActivity)
     */
    var phoneMode: Boolean
        get() = prefs.getBoolean("phone_mode", !defaultAllowLan)
        set(value) = prefs.edit().putBoolean("phone_mode", value).apply()

    var showTvClock: Boolean
        get() = prefs.getBoolean("show_tv_clock", defaultAllowLan)
        set(value) = prefs.edit().putBoolean("show_tv_clock", value).apply()

    /**
     * When true, the Leanback left navigation rail collapses completely (`View.GONE`, 0dp)
     * whenever focus is in the video rows, and unfolds smoothly on `DPAD_LEFT` from col 0.
     */
    var tvLeftRailHidden: Boolean
        get() = prefs.getBoolean("tv_left_rail_hidden", false)
        set(value) = prefs.edit().putBoolean("tv_left_rail_hidden", value).apply()

    var voiceBoostEnabled: Boolean
        get() = prefs.getBoolean("yt_voice_boost", false)
        set(value) = prefs.edit().putBoolean("yt_voice_boost", value).apply()

    var stableVolumeEnabled: Boolean
        get() = prefs.getBoolean("yt_stable_volume", true)
        set(value) = prefs.edit().putBoolean("yt_stable_volume", value).apply()

    var captionScalePercent: Int
        get() = prefs.getInt("caption_scale_pct", 110).coerceIn(85, 175)
        set(value) = prefs.edit().putInt("caption_scale_pct", value.coerceIn(85, 175)).apply()

    /** "bottom" (4dp safe lower edge), "low_mid", or "top". */
    var captionPosition: String
        get() = when (prefs.getString("caption_position", "bottom")) {
            "low_mid", "top", "bottom" -> prefs.getString("caption_position", "bottom") ?: "bottom"
            else -> "bottom"
        }
        set(value) {
            val v = if (value in setOf("bottom", "low_mid", "top")) value else "bottom"
            prefs.edit().putString("caption_position", v).apply()
        }

    /** "white", "yellow", "cream", "cyan", "green". */
    var captionTextColor: String
        get() = when (prefs.getString("caption_text_color", "white")) {
            "white", "yellow", "cream", "cyan", "green" -> prefs.getString("caption_text_color", "white") ?: "white"
            else -> "white"
        }
        set(value) {
            val v = if (value in setOf("white", "yellow", "cream", "cyan", "green")) value else "white"
            prefs.edit().putString("caption_text_color", v).apply()
        }

    /** "sans", "condensed", "serif", "mono". */
    var captionFont: String
        get() = when (prefs.getString("caption_font", "sans")) {
            "sans", "condensed", "serif", "mono" -> prefs.getString("caption_font", "sans") ?: "sans"
            else -> "sans"
        }
        set(value) {
            val v = if (value in setOf("sans", "condensed", "serif", "mono")) value else "sans"
            prefs.edit().putString("caption_font", v).apply()
        }

    /** "shadow" (default borderless drop-shadow, YouTube TV clean), "translucent", "dark", "cinema". */
    var captionBackground: String
        get() = when (prefs.getString("caption_bg_v2", "shadow")) {
            "translucent", "shadow", "dark", "cinema" -> prefs.getString("caption_bg_v2", "shadow") ?: "shadow"
            else -> "shadow"
        }
        set(value) {
            val v = if (value in setOf("translucent", "shadow", "dark", "cinema")) value else "shadow"
            prefs.edit().putString("caption_bg_v2", v).apply()
        }

    fun getSubtitleStyleSpec(): NativeWebVideoPlayer.SubtitleStyleSpec = NativeWebVideoPlayer.SubtitleStyleSpec(
        position = captionPosition,
        scalePercent = captionScalePercent,
        textColorKey = captionTextColor,
        fontKey = captionFont,
        bgKey = captionBackground
    )

    var watchAutoplayNext: Boolean
        get() = prefs.getBoolean("watch_autoplay_next", false)
        set(value) = prefs.edit().putBoolean("watch_autoplay_next", value).apply()

    /**
     * Target seconds of buffered video ahead when starting or recovering from a stall:
     * 0 = Авто (YouTube default), 10, 20, 30, 60 seconds.
     */
    var bufferPreloadSeconds: Int
        get() = prefs.getInt("buffer_preload_seconds", 10).coerceIn(0, 120)
        set(value) = prefs.edit().putInt("buffer_preload_seconds", value.coerceIn(0, 120)).apply()

    /**
     * Where live buffering/speed telemetry is placed in Watch UI:
     * "right" = on the empty black side margin right of 16:9 video,
     * "bar"   = compact line below the SeekBar,
     * "hidden" = hidden.
     */
    var bufferInfoPosition: String
        get() = when (prefs.getString("buffer_info_position", "right")) {
            "bar", "hidden", "right" -> prefs.getString("buffer_info_position", "right") ?: "right"
            else -> "right"
        }
        set(value) {
            val clean = if (value in setOf("right", "bar", "hidden")) value else "right"
            prefs.edit().putString("buffer_info_position", clean).apply()
        }

    var youtubeHl: String
        get() = prefs.getString("yt_hl", "ru")?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: "ru"
        set(value) = prefs.edit().putString("yt_hl", value.trim().lowercase().ifBlank { "ru" }).apply()

    var youtubeGl: String
        get() = prefs.getString("yt_gl", "RU")?.trim()?.uppercase()?.takeIf { it.isNotBlank() } ?: "RU"
        set(value) = prefs.edit().putString("yt_gl", value.trim().uppercase().ifBlank { "RU" }).apply()

    var onDeviceRecommendationsEnabled: Boolean
        get() = prefs.getBoolean("on_device_recommendations", true)
        set(value) = prefs.edit().putBoolean("on_device_recommendations", value).apply()

    var autoRefreshRecommendationsEnabled: Boolean
        get() = prefs.getBoolean("auto_refresh_recommendations", false)
        set(value) = prefs.edit().putBoolean("auto_refresh_recommendations", value).apply()

    var deviceVisitorData: String
        get() = prefs.getString("yt_device_visitor_data", "")?.trim().orEmpty()
        set(value) = prefs.edit().putString("yt_device_visitor_data", value.trim()).apply()

    fun getRecentWatchedVideoIds(): List<String> =
        readStringSet("recent_watched_video_ids").toList().reversed()

    @Volatile
    private var inMemWatchedVideoId: String = ""
    @Volatile
    private var inMemProgressMap: MutableMap<String, Int>? = null
    private val progressLock = Any()

    fun recordWatchedVideo(videoId: String) {
        val clean = videoId.trim()
        if (clean.length < 6) return
        if (inMemWatchedVideoId == clean) return
        inMemWatchedVideoId = clean
        val next = LinkedHashSet(readStringSet("recent_watched_video_ids"))
        if (next.lastOrNull() == clean) return
        next.remove(clean)
        next.add(clean)
        writeStringSet("recent_watched_video_ids", next, limit = 16)
    }

    private fun readStringSet(key: String): Set<String> {
        val raw = prefs.getString(key, "").orEmpty()
        if (raw.isBlank()) return emptySet()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            val set = LinkedHashSet<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotEmpty()) set.add(s)
            }
            set
        }.getOrDefault(emptySet())
    }

    private fun writeStringSet(key: String, values: Set<String>, limit: Int) {
        val list = values.toList().let { if (it.size > limit) it.takeLast(limit) else it }
        val arr = org.json.JSONArray()
        list.forEach { arr.put(it) }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    var debugToken: String
        get() = ensureDebugToken()
        set(value) = prefs.edit().putString("debug_token", normalizeTunXboxToken(value)).apply()

    var lastTvPeerUrl: String
        get() = prefs.getString("last_tv_peer_url", "") ?: ""
        set(value) = prefs.edit().putString("last_tv_peer_url", value.trim().trimEnd('/')).apply()

    var lastTvPeerToken: String
        get() = normalizeTunXboxToken(prefs.getString("last_tv_peer_token", "") ?: "")
        set(value) = prefs.edit().putString("last_tv_peer_token", normalizeTunXboxToken(value)).apply()

    fun ensureDebugToken(): String {
        val existing = normalizeTunXboxToken(prefs.getString("debug_token", "") ?: "")
        if (existing.isNotBlank()) return existing
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val generated = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
        prefs.edit().putString("debug_token", generated).apply()
        return generated
    }

    fun getBookmarks(): List<SavedBookmark> =
        BookmarksCodec.decode(prefs.getString("bookmarks_json", "") ?: "")

    fun addBookmark(title: String, url: String) {
        val cleanUrl = WebAiProviderRegistry.normalizeHttpUrl(url)
        if (cleanUrl.isEmpty()) return
        val current = getBookmarks().filterNot { it.url == cleanUrl }.toMutableList()
        current.add(0, SavedBookmark(title.ifBlank { cleanUrl }, cleanUrl, System.currentTimeMillis()))
        prefs.edit().putString("bookmarks_json", BookmarksCodec.encode(current.take(60))).apply()
    }

    fun removeBookmark(url: String) {
        val current = getBookmarks().filterNot { it.url == url }
        prefs.edit().putString("bookmarks_json", BookmarksCodec.encode(current)).apply()
    }

    private fun ensureProgressMapLocked(): MutableMap<String, Int> {
        inMemProgressMap?.let { return it }
        val map = LinkedHashMap<String, Int>()
        val raw = prefs.getString("watch_progress_json", "") ?: ""
        if (raw.isNotBlank()) {
            runCatching {
                val obj = org.json.JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optInt(k, 0).coerceIn(0, 100)
                    if (v > 0) map[k] = v
                }
            }
        }
        inMemProgressMap = map
        return map
    }

    fun getVideoProgressPercent(videoId: String): Int {
        if (videoId.isBlank()) return 0
        synchronized(progressLock) {
            return ensureProgressMapLocked()[videoId] ?: 0
        }
    }

    fun saveVideoProgress(videoId: String, posMs: Long, durMs: Long) {
        if (videoId.isBlank()) return
        val normalized = NativeWebVideoPlayer.computeWatchProgressPercent(posMs, durMs)
        if (normalized <= 0) return
        synchronized(progressLock) {
            val map = ensureProgressMapLocked()
            val existing = map[videoId] ?: 0
            if (kotlin.math.abs(normalized - existing) < 2 && !(normalized == 100 && existing < 100)) return
            map.remove(videoId)
            map[videoId] = normalized
            while (map.size > 250) {
                val firstKey = map.keys.firstOrNull() ?: break
                map.remove(firstKey)
            }
            val obj = org.json.JSONObject()
            map.forEach { (k, v) -> obj.put(k, v) }
            prefs.edit().putString("watch_progress_json", obj.toString()).apply()
        }
    }

    private val shownJournalLock = Any()

    fun getShownVideos(): List<YouTubeFeedParser.NativeVideoItem> = synchronized(shownJournalLock) {
        ShownVideosCodec.decodeToVideoItems(prefs.getString("shown_videos_journal_json", "") ?: "")
    }

    fun getShownVideosCount(): Int = synchronized(shownJournalLock) {
        ShownVideosCodec.count(prefs.getString("shown_videos_journal_json", "") ?: "")
    }

    fun recordShownVideos(items: List<YouTubeFeedParser.NativeVideoItem>, sourceLabel: String) {
        if (items.isEmpty()) return
        synchronized(shownJournalLock) {
            val prev = prefs.getString("shown_videos_journal_json", "") ?: ""
            val updated = ShownVideosCodec.mergeAndEncode(
                existingJson = prev,
                incoming = items,
                sourceLabel = sourceLabel,
                nowMs = System.currentTimeMillis(),
                limit = 500
            )
            if (updated != prev) {
                prefs.edit().putString("shown_videos_journal_json", updated).apply()
            }
        }
    }

    fun clearShownVideos() {
        synchronized(shownJournalLock) {
            prefs.edit().remove("shown_videos_journal_json").apply()
        }
    }
}

object ShownVideosCodec {
    private data class StoredEntry(
        val videoId: String,
        val title: String,
        val channelName: String,
        val metaText: String,
        val durationText: String,
        val source: String,
        val shownAtMs: Long
    )

    private fun parseRaw(json: String): List<StoredEntry> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(json)
            val list = ArrayList<StoredEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val vid = obj.optString("v", "").trim()
                val title = obj.optString("t", "").trim()
                if (vid.isEmpty() || title.isEmpty()) continue
                list += StoredEntry(
                    videoId = vid,
                    title = title,
                    channelName = obj.optString("c", "").trim(),
                    metaText = obj.optString("m", "").trim(),
                    durationText = obj.optString("d", "").trim(),
                    source = obj.optString("s", "").trim(),
                    shownAtMs = obj.optLong("ts", 0L)
                )
            }
            list
        }.getOrDefault(emptyList())
    }

    fun count(json: String): Int = parseRaw(json).size

    fun mergeAndEncode(
        existingJson: String,
        incoming: List<YouTubeFeedParser.NativeVideoItem>,
        sourceLabel: String,
        nowMs: Long,
        limit: Int = 500
    ): String {
        val prevList = parseRaw(existingJson)
        val prevMap = LinkedHashMap<String, StoredEntry>(prevList.size)
        prevList.forEach { prevMap[it.videoId] = it }

        val cleanSource = sourceLabel.trim().ifBlank { "Лента" }
        val freshEntries = LinkedHashMap<String, StoredEntry>(incoming.size)
        incoming.forEach { item ->
            val vid = item.videoId.trim()
            val title = item.title.trim()
            if (vid.isEmpty() || title.isEmpty()) return@forEach
            val old = prevMap[vid]
            freshEntries[vid] = StoredEntry(
                videoId = vid,
                title = title,
                channelName = item.channelName.trim().ifBlank { old?.channelName.orEmpty() },
                metaText = item.metaText.trim().ifBlank { old?.metaText.orEmpty() },
                durationText = item.durationText.trim().ifBlank { old?.durationText.orEmpty() },
                source = cleanSource,
                shownAtMs = nowMs
            )
        }
        if (freshEntries.isEmpty()) return existingJson

        val merged = ArrayList<StoredEntry>(minOf(limit, freshEntries.size + prevList.size))
        freshEntries.values.forEach {
            if (merged.size < limit) merged += it
        }
        prevList.forEach { old ->
            if (merged.size >= limit) return@forEach
            if (!freshEntries.containsKey(old.videoId)) {
                merged += old
            }
        }

        val out = org.json.JSONArray()
        merged.forEach { e ->
            out.put(org.json.JSONObject().apply {
                put("v", e.videoId)
                put("t", e.title)
                if (e.channelName.isNotEmpty()) put("c", e.channelName)
                if (e.metaText.isNotEmpty()) put("m", e.metaText)
                if (e.durationText.isNotEmpty()) put("d", e.durationText)
                if (e.source.isNotEmpty()) put("s", e.source)
                put("ts", e.shownAtMs)
            })
        }
        return out.toString()
    }

    fun decodeToVideoItems(json: String): List<YouTubeFeedParser.NativeVideoItem> {
        val entries = parseRaw(json)
        if (entries.isEmpty()) return emptyList()
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
        return entries.map { e ->
            val timeStr = if (e.shownAtMs > 0L) fmt.format(Date(e.shownAtMs)) else ""
            val meta = listOf(e.source, timeStr, e.metaText).filter { it.isNotBlank() }.joinToString(" • ")
            YouTubeFeedParser.NativeVideoItem(
                videoId = e.videoId,
                title = e.title,
                channelName = e.channelName.ifBlank { "YouTube" },
                metaText = meta,
                durationText = e.durationText,
                thumbnailUrl = "https://i.ytimg.com/vi/${e.videoId}/hqdefault.jpg",
                isLive = false
            )
        }
    }
}
