package com.tubepilot.tv

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Pure Kotlin InnerTube client for loading personalized Home, Subscriptions, History,
 * Playlists, Search, Watch-Next, and Comments without Chromium web rendering overhead.
 */
class YouTubeInnerTubeClient(
    private val httpClient: OkHttpClient,
    private val cookieProvider: () -> String,
    private val hlProvider: () -> String = { "ru" },
    private val glProvider: () -> String = { "RU" },
    private val onDeviceRecsProvider: () -> Boolean = { true },
    private val visitorDataGetter: () -> String = { "" },
    private val visitorDataSetter: (String) -> Unit = {},
    private val recentWatchedProvider: () -> List<String> = { emptyList() }
) {
    data class SessionConfig(
        val apiKey: String = "",
        val visitorData: String = "",
        val clientVersion: String = DEFAULT_WEB_VERSION,
        val loggedIn: Boolean = false
    )

    @Volatile
    private var sessionConfig: SessionConfig = SessionConfig()

    @Volatile
    private var lastConfigFetchMs: Long = 0L

    @Volatile
    private var cachedAccountIdentity: YouTubeFeedParser.AccountIdentity? = null

    @Volatile
    private var cachedAccountFetchMs: Long = 0L

    companion object {
        const val WEB_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        const val TV_UA =
            "Mozilla/5.0 (SMART-TV; LINUX; Tizen 6.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.5359.125 TV Safari/537.36"
        const val DEFAULT_WEB_VERSION = "2.20250201.00.00"
        const val DEFAULT_TV_VERSION = "7.20261220.19.00"
        private const val ORIGIN = "https://www.youtube.com"
        private const val CONFIG_TTL_MS = 20 * 60_000L

        /**
         * Combines [supplementary] and [primary] feeds so videos not yet seen in [avoidIds]
         * appear first without duplicates while preserving fallback items if needed.
         */
        fun mergeFreshFeedVideos(
            primary: List<YouTubeFeedParser.NativeVideoItem>,
            supplementary: List<YouTubeFeedParser.NativeVideoItem>,
            avoidIds: Set<String>
        ): List<YouTubeFeedParser.NativeVideoItem> {
            val combined = LinkedHashMap<String, YouTubeFeedParser.NativeVideoItem>()
            supplementary.forEach { if (it.videoId !in avoidIds) combined.putIfAbsent(it.videoId, it) }
            primary.forEach { if (it.videoId !in avoidIds) combined.putIfAbsent(it.videoId, it) }
            supplementary.forEach { combined.putIfAbsent(it.videoId, it) }
            primary.forEach { combined.putIfAbsent(it.videoId, it) }
            return combined.values.toList()
        }

        /**
         * Replaces stale recommendations cleanly without gluing old [avoidIds] at the tail
         * whenever [supplementary] (plus any fresh [primary] items) supplies at least [minFreshCount] new videos.
         */
        fun pickFreshReplacementVideos(
            primary: List<YouTubeFeedParser.NativeVideoItem>,
            supplementary: List<YouTubeFeedParser.NativeVideoItem>,
            avoidIds: Set<String>,
            minFreshCount: Int = 6
        ): List<YouTubeFeedParser.NativeVideoItem> {
            val fresh = LinkedHashMap<String, YouTubeFeedParser.NativeVideoItem>()
            supplementary.forEach { if (it.videoId !in avoidIds) fresh.putIfAbsent(it.videoId, it) }
            primary.forEach { if (it.videoId !in avoidIds) fresh.putIfAbsent(it.videoId, it) }
            if (fresh.size >= minFreshCount) {
                return fresh.values.toList()
            }
            return mergeFreshFeedVideos(primary, supplementary, avoidIds)
        }

        fun buildSapisidAuthHeader(
            cookieHeader: String?,
            nowSec: Long = System.currentTimeMillis() / 1000L
        ): String? {
            if (cookieHeader.isNullOrBlank()) return null
            val cookies = parseCookieMap(cookieHeader)
            val sapisid = cookies["SAPISID"]
                ?: cookies["__Secure-3PAPISID"]
                ?: cookies["__Secure-1PAPISID"]
                ?: return null
            if (sapisid.isBlank()) return null
            val raw = "$nowSec $sapisid $ORIGIN"
            val sha1 = MessageDigest.getInstance("SHA-1")
                .digest(raw.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            return "SAPISIDHASH ${nowSec}_$sha1"
        }

        fun parseCookieMap(rawHeader: String): Map<String, String> {
            val map = LinkedHashMap<String, String>()
            rawHeader.split(";").forEach { pair ->
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val k = pair.substring(0, idx).trim()
                    val v = pair.substring(idx + 1).trim()
                    if (k.isNotEmpty()) map[k] = v
                }
            }
            return map
        }

        fun extractConfigFromHtml(html: String): SessionConfig {
            val apiKey = Regex("\"INNERTUBE_API_KEY\"\\s*:\\s*\"([^\"]+)\"")
                .find(html)?.groupValues?.getOrNull(1).orEmpty()
            val visitorData = Regex("\"VISITOR_DATA\"\\s*:\\s*\"([^\"]+)\"")
                .find(html)?.groupValues?.getOrNull(1).orEmpty()
            val clientVersion = Regex("\"INNERTUBE_CLIENT_VERSION\"\\s*:\\s*\"([^\"]+)\"")
                .find(html)?.groupValues?.getOrNull(1).orEmpty()
                .ifBlank { DEFAULT_WEB_VERSION }
            val loggedIn = Regex("\"LOGGED_IN\"\\s*:\\s*(true|false)")
                .find(html)?.groupValues?.getOrNull(1) == "true"
            return SessionConfig(apiKey, visitorData, clientVersion, loggedIn)
        }

        fun extractBalancedJsonObject(source: String, marker: String): String? {
            val idx = source.indexOf(marker)
            if (idx < 0) return null
            val braceStart = source.indexOf('{', idx + marker.length)
            if (braceStart < 0) return null
            var depth = 0
            var inString = false
            var escaped = false
            for (i in braceStart until source.length) {
                val c = source[i]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (c == '\\' && inString) {
                    escaped = true
                    continue
                }
                if (c == '"') {
                    inString = !inString
                    continue
                }
                if (!inString) {
                    if (c == '{') depth++
                    else if (c == '}') {
                        depth--
                        if (depth == 0) {
                            return source.substring(braceStart, i + 1)
                        }
                    }
                }
            }
            return null
        }

        fun defaultSystemPlaylists(): List<YouTubeFeedParser.NativePlaylistItem> = listOf(
            YouTubeFeedParser.NativePlaylistItem(
                playlistId = "WL",
                title = "Смотреть позже",
                countText = "Системный плейлист",
                authorText = "Вы",
                thumbnailUrl = "",
                isSystem = true
            ),
            YouTubeFeedParser.NativePlaylistItem(
                playlistId = "LL",
                title = "Понравившиеся видео",
                countText = "Системный плейлист",
                authorText = "Вы",
                thumbnailUrl = "",
                isSystem = true
            )
        )
    }

    fun currentConfig(): SessionConfig = sessionConfig

    fun cachedAccountLabel(): String = cachedAccountIdentity?.displayLabel().orEmpty()

    fun invalidateSession() {
        lastConfigFetchMs = 0L
        cachedAccountIdentity = null
        cachedAccountFetchMs = 0L
    }

    fun fetchAccountIdentity(forceRefresh: Boolean = false): YouTubeFeedParser.AccountIdentity? {
        val cookies = cookieProvider().trim()
        if (buildSapisidAuthHeader(cookies) == null) {
            cachedAccountIdentity = null
            return null
        }
        if (!forceRefresh && cachedAccountIdentity != null && System.currentTimeMillis() - cachedAccountFetchMs <= CONFIG_TTL_MS) {
            return cachedAccountIdentity
        }
        return runCatching {
            ensureConfigLoaded()
            val body = JSONObject().put("context", buildWebContext())
            val resp = postInnertube("account/account_menu", body)
            val parsed = YouTubeFeedParser.parseAccountIdentity(resp)
            cachedAccountIdentity = parsed
            cachedAccountFetchMs = System.currentTimeMillis()
            parsed
        }.getOrNull()
    }

    fun fetchHomeFeed(
        continuation: String? = null,
        forceRefresh: Boolean = false,
        avoidVideoIds: Set<String> = emptySet()
    ): Result<YouTubeFeedParser.FeedPage> =
        runCatching {
            if (!continuation.isNullOrBlank()) {
                ensureConfigLoaded(forceRefreshConfig = false)
                val contJson = postInnertube("browse", buildBrowseBody("FEwhat_to_watch", continuation))
                val contPage = YouTubeFeedParser.parseFeedResponse(contJson)
                return@runCatching contPage.copy(loggedIn = contPage.loggedIn || sessionConfig.loggedIn)
            }

            val html = ensureConfigLoaded(forceRefreshConfig = forceRefresh)
            val json = postInnertube("browse", buildBrowseBody("FEwhat_to_watch", null))
            var homePage = YouTubeFeedParser.parseFeedResponse(json)

            // Fallback 1: TVHTML5 InnerTube client if WEB FEwhat_to_watch returns empty (e.g. device-scoped / guest)
            if (homePage.videos.isEmpty() && onDeviceRecsProvider()) {
                val tvBody = buildBrowseBody("FEtopics", null, useTvClient = true)
                val tvJson = runCatching {
                    postInnertube("browse", tvBody, clientNameHeader = "85", clientVersionHeader = DEFAULT_TV_VERSION, userAgent = TV_UA)
                }.getOrDefault("")
                val tvPage = YouTubeFeedParser.parseFeedResponse(tvJson)
                if (tvPage.videos.isNotEmpty()) {
                    homePage = tvPage
                }
            }

            // Fallback 2: ytInitialData HTML payload if InnerTube browse gave empty list
            if (homePage.videos.isEmpty() && html.isNotBlank()) {
                val initJson = extractBalancedJsonObject(html, "var ytInitialData =")
                    ?: extractBalancedJsonObject(html, "window[\"ytInitialData\"] =")
                if (!initJson.isNullOrBlank()) {
                    val htmlPage = YouTubeFeedParser.parseFeedResponse(initJson)
                    if (htmlPage.videos.isNotEmpty()) {
                        homePage = htmlPage
                    }
                }
            }

            // If user explicitly clicked Refresh and page 1 from YouTube repeated almost identically (>=85%),
            // advance directly to page 2 from the YouTube server without mixing or censoring server items.
            if (avoidVideoIds.isNotEmpty() && homePage.videos.isNotEmpty() && !homePage.continuationToken.isNullOrBlank()) {
                val unseenCount = homePage.videos.count { it.videoId !in avoidVideoIds }
                if (unseenCount * 100 / homePage.videos.size < 15) {
                    val nextJson = runCatching {
                        postInnertube("browse", buildBrowseBody("FEwhat_to_watch", homePage.continuationToken))
                    }.getOrDefault("")
                    val nextPage = YouTubeFeedParser.parseFeedResponse(nextJson)
                    if (nextPage.videos.isNotEmpty()) {
                        homePage = nextPage.copy(
                            loggedIn = homePage.loggedIn || nextPage.loggedIn || sessionConfig.loggedIn,
                            continuationToken = nextPage.continuationToken ?: homePage.continuationToken
                        )
                    }
                }
            }

            // On-device fallback ONLY when the feed itself is practically empty (e.g. guest/restricted response).
            if (onDeviceRecsProvider() && homePage.videos.size < 8) {
                val seeds = recentWatchedProvider().take(2)
                if (seeds.isNotEmpty()) {
                    val relatedExtra = LinkedHashMap<String, YouTubeFeedParser.NativeVideoItem>()
                    for (seedId in seeds) {
                        fetchWatchNext(seedId).onSuccess { meta ->
                            meta.relatedVideos.forEach { v -> relatedExtra.putIfAbsent(v.videoId, v) }
                        }
                        if (relatedExtra.size >= 16) break
                    }
                    if (relatedExtra.isNotEmpty()) {
                        homePage = homePage.copy(
                            videos = mergeFreshFeedVideos(homePage.videos, relatedExtra.values.toList(), emptySet())
                        )
                    }
                }
            }

            if (homePage.videos.isEmpty()) {
                val searchBody = JSONObject().apply {
                    put("context", buildWebContext())
                    put("query", "популярные видео сегодня")
                }
                val fallbackJson = postInnertube("search", searchBody)
                val fallbackPage = YouTubeFeedParser.parseFeedResponse(fallbackJson)
                if (fallbackPage.videos.isNotEmpty()) {
                    return@runCatching fallbackPage.copy(loggedIn = homePage.loggedIn || sessionConfig.loggedIn)
                }
            }
            homePage.copy(loggedIn = homePage.loggedIn || sessionConfig.loggedIn)
        }

    fun fetchSubscriptionsFeed(continuation: String? = null): Result<YouTubeFeedParser.FeedPage> =
        runCatching {
            ensureConfigLoaded()
            val json = postInnertube("browse", buildBrowseBody("FEsubscriptions", continuation))
            YouTubeFeedParser.parseFeedResponse(json)
        }

    fun fetchHistoryFeed(query: String? = null, continuation: String? = null): Result<YouTubeFeedParser.FeedPage> =
        runCatching {
            ensureConfigLoaded()
            val body = buildBrowseBody("FEhistory", continuation, query = query)
            val json = postInnertube("browse", body)
            YouTubeFeedParser.parseFeedResponse(json)
        }

    fun fetchPlaylists(continuation: String? = null): Result<YouTubeFeedParser.FeedPage> =
        runCatching {
            ensureConfigLoaded()
            if (!continuation.isNullOrBlank()) {
                val json = postInnertube("browse", buildBrowseBody("FEplaylist_aggregation", continuation))
                return@runCatching YouTubeFeedParser.parseFeedResponse(json)
            }
            val primaryJson = postInnertube("browse", buildBrowseBody("FEplaylist_aggregation", null))
            var page = YouTubeFeedParser.parseFeedResponse(primaryJson)
            if (page.playlists.isEmpty()) {
                val libJson = postInnertube("browse", buildBrowseBody("FElibrary", null))
                page = YouTubeFeedParser.parseFeedResponse(libJson)
            }
            val merged = LinkedHashMap<String, YouTubeFeedParser.NativePlaylistItem>()
            defaultSystemPlaylists().forEach { merged[it.playlistId] = it }
            page.playlists.forEach { pl ->
                val cleanId = pl.playlistId.removePrefix("VL")
                merged[cleanId] = pl.copy(playlistId = cleanId)
            }
            page.copy(playlists = merged.values.toList())
        }

    fun fetchPlaylistVideos(playlistId: String, continuation: String? = null): Result<YouTubeFeedParser.FeedPage> =
        runCatching {
            ensureConfigLoaded()
            val browseId = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
            val json = postInnertube("browse", buildBrowseBody(browseId, continuation))
            YouTubeFeedParser.parseFeedResponse(json)
        }

    fun searchVideos(query: String, continuation: String? = null): Result<YouTubeFeedParser.FeedPage> =
        runCatching {
            ensureConfigLoaded()
            val body = JSONObject().apply {
                put("context", buildWebContext())
                if (!continuation.isNullOrBlank()) put("continuation", continuation)
                else put("query", query.trim())
            }
            val json = postInnertube("search", body)
            YouTubeFeedParser.parseFeedResponse(json)
        }

    fun fetchWatchNext(videoId: String): Result<YouTubeFeedParser.WatchMetaPage> =
        runCatching {
            ensureConfigLoaded()
            val body = JSONObject().apply {
                put("context", buildWebContext())
                put("videoId", videoId)
            }
            val json = postInnertube("next", body)
            YouTubeFeedParser.parseWatchNext(videoId, json)
        }

    fun fetchEndScreenVideos(videoId: String): Result<List<YouTubeFeedParser.NativeVideoItem>> =
        runCatching {
            val cookies = cookieProvider().trim()
            val hl = hlProvider().trim().lowercase().ifBlank { "ru" }
            val gl = glProvider().trim().uppercase().ifBlank { "RU" }
            val reqBuilder = Request.Builder()
                .url("$ORIGIN/watch?v=$videoId&hl=$hl&gl=$gl")
                .header("User-Agent", WEB_UA)
                .header("Accept-Language", "$hl-$gl,$hl;q=0.9,en-US;q=0.8")
            if (cookies.isNotBlank()) reqBuilder.header("Cookie", cookies)
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val html = resp.body?.string().orEmpty()
                val playerJson = extractBalancedJsonObject(html, "var ytInitialPlayerResponse =")
                    ?: extractBalancedJsonObject(html, "window[\"ytInitialPlayerResponse\"] =")
                if (!playerJson.isNullOrBlank()) {
                    val items = YouTubeFeedParser.parseEndScreenItems(playerJson, videoId)
                    if (items.isNotEmpty()) return@runCatching items
                }
            }
            ensureConfigLoaded()
            val body = JSONObject().apply {
                put("context", buildWebContext())
                put("videoId", videoId)
            }
            val playerApiJson = postInnertube("player", body)
            YouTubeFeedParser.parseEndScreenItems(playerApiJson, videoId)
        }

    fun fetchComments(continuation: String): Result<YouTubeFeedParser.CommentsPage> =
        runCatching {
            ensureConfigLoaded()
            val body = JSONObject().apply {
                put("context", buildWebContext())
                put("continuation", continuation)
            }
            val json = postInnertube("next", body)
            YouTubeFeedParser.parseComments(json)
        }

    enum class VideoRating { LIKE, DISLIKE, REMOVE }

    fun rateVideo(videoId: String, rating: VideoRating): Result<Unit> =
        runCatching {
            val cleanVid = videoId.trim()
            require(cleanVid.isNotBlank()) { "videoId обязателен" }
            ensureConfigLoaded()
            val endpoint = when (rating) {
                VideoRating.LIKE -> "like/like"
                VideoRating.DISLIKE -> "like/dislike"
                VideoRating.REMOVE -> "like/removelike"
            }
            val body = JSONObject().apply {
                put("context", buildWebContext())
                put("target", JSONObject().put("videoId", cleanVid))
            }
            val resp = postInnertube(endpoint, body)
            val obj = runCatching { JSONObject(resp) }.getOrNull()
            if (obj?.has("error") == true) {
                val msg = obj.optJSONObject("error")?.optString("message").orEmpty()
                error(msg.ifBlank { "YouTube отклонил оценку ($endpoint) — проверьте вход в аккаунт" })
            }
        }

    fun sendFeedback(feedbackToken: String): Result<Unit> =
        runCatching {
            val cleanTok = feedbackToken.trim()
            require(cleanTok.isNotBlank()) { "Токен обратной связи YouTube недоступен" }
            ensureConfigLoaded()
            val body = JSONObject().apply {
                put("context", buildWebContext())
                put("feedbackTokens", JSONArray().put(cleanTok))
                put("isFeedbackTokenUnencrypted", false)
            }
            val resp = postInnertube("feedback", body)
            val obj = runCatching { JSONObject(resp) }.getOrNull()
            if (obj?.has("error") == true) {
                val msg = obj.optJSONObject("error")?.optString("message").orEmpty()
                error(msg.ifBlank { "Ошибка /youtubei/v1/feedback" })
            }
            val responses = obj?.optJSONArray("feedbackResponses")
            val processed = responses?.optJSONObject(0)?.optBoolean("isProcessed", false) ?: false
            if (!processed) {
                error("YouTube не подтвердил действие (войдите в аккаунт или обновите ленту)")
            }
        }

    fun addVideoToPlaylist(playlistId: String, videoId: String): Result<Unit> =
        runCatching {
            val cleanPl = playlistId.trim().removePrefix("VL")
            val cleanVid = videoId.trim()
            require(cleanPl.isNotBlank() && cleanVid.isNotBlank()) { "playlistId и videoId обязательны" }
            if (cleanPl.equals("LL", ignoreCase = true)) {
                return rateVideo(cleanVid, VideoRating.LIKE)
            }
            ensureConfigLoaded()
            val body = JSONObject().apply {
                put("context", buildWebContext())
                put("playlistId", cleanPl)
                put(
                    "actions",
                    JSONArray().put(
                        JSONObject().apply {
                            put("action", "ACTION_ADD_VIDEO")
                            put("addedVideoId", cleanVid)
                        }
                    )
                )
            }
            val resp = postInnertube("browse/edit_playlist", body)
            val obj = runCatching { JSONObject(resp) }.getOrNull()
            if (obj?.has("error") == true) {
                error(obj.optJSONObject("error")?.optString("message").orEmpty().ifBlank { "Не удалось добавить в плейлист" })
            }
            val status = obj?.optString("status").orEmpty()
            if (status.contains("FAILED", ignoreCase = true)) {
                error("YouTube отклонил добавление ($status) — проверьте вход в аккаунт")
            }
        }

    fun createPlaylistWithVideo(title: String, videoId: String): Result<String> =
        runCatching {
            val cleanTitle = title.trim()
            val cleanVid = videoId.trim()
            require(cleanTitle.isNotBlank()) { "Введите название плейлиста" }
            ensureConfigLoaded()
            val body = JSONObject().apply {
                put("context", buildWebContext())
                put("title", cleanTitle)
                put("privacyStatus", "PRIVATE")
                if (cleanVid.isNotBlank()) {
                    put("videoIds", JSONArray().put(cleanVid))
                }
            }
            val resp = postInnertube("playlist/create", body)
            val obj = runCatching { JSONObject(resp) }.getOrNull()
            if (obj?.has("error") == true) {
                error(obj.optJSONObject("error")?.optString("message").orEmpty().ifBlank { "Не удалось создать плейлист" })
            }
            obj?.optString("playlistId").orEmpty().ifBlank { cleanTitle }
        }

    fun subscribeChannel(channelId: String, subscribe: Boolean = true): Result<Unit> =
        runCatching {
            val cleanCid = channelId.trim()
            require(cleanCid.isNotBlank()) { "channelId недоступен" }
            ensureConfigLoaded()
            val body = JSONObject().apply {
                put("context", buildWebContext())
                put("channelIds", JSONArray().put(cleanCid))
            }
            val endpoint = if (subscribe) "subscription/subscribe" else "subscription/unsubscribe"
            val resp = postInnertube(endpoint, body)
            val obj = runCatching { JSONObject(resp) }.getOrNull()
            if (obj?.has("error") == true) {
                error(obj.optJSONObject("error")?.optString("message").orEmpty().ifBlank { "Ошибка подписки" })
            }
        }

    private fun resolveVisitorData(extractedVisitor: String): String {
        if (onDeviceRecsProvider()) {
            val stored = visitorDataGetter().trim()
            if (stored.isNotBlank()) return stored
            if (extractedVisitor.isNotBlank()) {
                visitorDataSetter(extractedVisitor)
                return extractedVisitor
            }
            return ""
        }
        return extractedVisitor
    }

    private fun ensureConfigLoaded(forceRefreshConfig: Boolean = false): String {
        if (!forceRefreshConfig && sessionConfig.apiKey.isNotBlank() && System.currentTimeMillis() - lastConfigFetchMs <= CONFIG_TTL_MS) {
            return ""
        }
        val cookies = cookieProvider().trim()
        val hl = hlProvider().trim().lowercase().ifBlank { "ru" }
        val gl = glProvider().trim().uppercase().ifBlank { "RU" }
        val reqBuilder = Request.Builder()
            .url("$ORIGIN/?hl=$hl&gl=$gl")
            .header("User-Agent", WEB_UA)
            .header("Accept-Language", "$hl-$gl,$hl;q=0.9,en-US;q=0.8")
        if (cookies.isNotBlank()) reqBuilder.header("Cookie", cookies)
        var capturedHtml = ""
        runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val html = resp.body?.string().orEmpty()
                if (html.isNotBlank()) {
                    capturedHtml = html
                    val cfg = extractConfigFromHtml(html)
                    sessionConfig = cfg.copy(visitorData = resolveVisitorData(cfg.visitorData))
                    lastConfigFetchMs = System.currentTimeMillis()
                }
            }
        }
        return capturedHtml
    }

    private fun buildClientContext(clientName: String, clientVersion: String): JSONObject {
        val cfg = sessionConfig
        val hl = hlProvider().trim().lowercase().ifBlank { "ru" }
        val gl = glProvider().trim().uppercase().ifBlank { "RU" }
        val vis = if (onDeviceRecsProvider()) {
            visitorDataGetter().trim().ifBlank { cfg.visitorData }
        } else {
            cfg.visitorData
        }
        return JSONObject().put(
            "client",
            JSONObject().apply {
                put("clientName", clientName)
                put("clientVersion", clientVersion)
                put("hl", hl)
                put("gl", gl)
                if (vis.isNotBlank()) put("visitorData", vis)
            }
        )
    }

    private fun buildWebContext(): JSONObject =
        buildClientContext("WEB", sessionConfig.clientVersion.ifBlank { DEFAULT_WEB_VERSION })

    private fun buildBrowseBody(
        browseId: String,
        continuation: String?,
        query: String? = null,
        useTvClient: Boolean = false
    ): JSONObject {
        val ctx = if (useTvClient) {
            buildClientContext("TVHTML5", DEFAULT_TV_VERSION)
        } else {
            buildWebContext()
        }
        return JSONObject().apply {
            put("context", ctx)
            if (!continuation.isNullOrBlank()) {
                put("continuation", continuation)
            } else {
                put("browseId", browseId)
                if (!query.isNullOrBlank()) {
                    put("query", query.trim())
                }
            }
        }
    }

    private fun postInnertube(
        endpoint: String,
        bodyJson: JSONObject,
        clientNameHeader: String = "1",
        clientVersionHeader: String = sessionConfig.clientVersion.ifBlank { DEFAULT_WEB_VERSION },
        userAgent: String = WEB_UA
    ): String {
        val keyParam = sessionConfig.apiKey.takeIf { it.isNotBlank() }?.let { "&key=$it" }.orEmpty()
        val cookies = cookieProvider().trim()
        val reqBuilder = Request.Builder()
            .url("$ORIGIN/youtubei/v1/$endpoint?prettyPrint=false$keyParam")
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Content-Type", "application/json")
            .header("User-Agent", userAgent)
            .header("Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-YouTube-Client-Name", clientNameHeader)
            .header("X-YouTube-Client-Version", clientVersionHeader)
        if (cookies.isNotBlank()) {
            reqBuilder.header("Cookie", cookies)
            buildSapisidAuthHeader(cookies)?.let { auth ->
                reqBuilder.header("Authorization", auth)
                reqBuilder.header("X-Goog-AuthUser", "0")
            }
        }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful && text.isBlank()) {
                error("InnerTube $endpoint HTTP ${resp.code}")
            }
            return text
        }
    }
}
