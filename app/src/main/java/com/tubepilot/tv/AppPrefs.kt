package com.tubepilot.tv

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences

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

/**
 * Persistent preferences for TubePilot TV remote navigation, WebAI pool, and TunXBox endpoint.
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

    var selectedProviderId: String
        get() = prefs.getString("provider_id", "deepseek") ?: "deepseek"
        set(value) = prefs.edit().putString("provider_id", value).apply()

    var customWebAiUrl: String
        get() = prefs.getString("custom_webai_url", "https://www.perplexity.ai/") ?: "https://www.perplexity.ai/"
        set(value) = prefs.edit().putString("custom_webai_url", value.trim()).apply()

    var maxAliveWebAiTabs: Int
        get() = prefs.getInt("max_alive_webai_tabs", defaultMaxAliveTabs).coerceIn(1, 4)
        set(value) = prefs.edit().putInt("max_alive_webai_tabs", value.coerceIn(1, 4)).apply()

    var desktopYouTubeUa: Boolean
        get() = prefs.getBoolean("desktop_yt_ua", true)
        set(value) = prefs.edit().putBoolean("desktop_yt_ua", value).apply()

    var includeTimestamps: Boolean
        get() = prefs.getBoolean("include_timestamps", true)
        set(value) = prefs.edit().putBoolean("include_timestamps", value).apply()

    var autoReadTts: Boolean
        get() = prefs.getBoolean("auto_read_tts", false)
        set(value) = prefs.edit().putBoolean("auto_read_tts", value).apply()

    var tunXboxBaseUrl: String
        get() = prefs.getString("tunxbox_url", "http://127.0.0.1:8766") ?: "http://127.0.0.1:8766"
        set(value) = prefs.edit().putString("tunxbox_url", value.trim().trimEnd('/')).apply()

    var tunXboxToken: String
        get() = prefs.getString("tunxbox_token", "") ?: ""
        set(value) = prefs.edit().putString("tunxbox_token", value.trim()).apply()

    var apiBaseUrl: String
        get() = prefs.getString("api_base_url", "https://api.openai.com/v1") ?: "https://api.openai.com/v1"
        set(value) = prefs.edit().putString("api_base_url", value.trim().trimEnd('/')).apply()

    var apiKey: String
        get() = prefs.getString("api_key", "") ?: ""
        set(value) = prefs.edit().putString("api_key", value.trim()).apply()

    var apiModel: String
        get() = prefs.getString("api_model", "gpt-4o-mini") ?: "gpt-4o-mini"
        set(value) = prefs.edit().putString("api_model", value.trim()).apply()

    var debugServerPort: Int
        get() = prefs.getInt("debug_server_port", 8778).coerceIn(1024, 65535)
        set(value) = prefs.edit().putInt("debug_server_port", value.coerceIn(1024, 65535)).apply()

    var debugAllowLan: Boolean
        get() = prefs.getBoolean("debug_allow_lan", false)
        set(value) = prefs.edit().putBoolean("debug_allow_lan", value).apply()

    var debugToken: String
        get() = prefs.getString("debug_token", "") ?: ""
        set(value) = prefs.edit().putString("debug_token", value.trim()).apply()
}
