package com.tubepilot.tv

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure Kotlin/JVM parser for YouTube InnerTube (`browse`, `search`, `next`, `ytInitialData`)
 * payloads covering Home, Subscriptions, History, Playlists, Watch-Next, and Comments.
 */
object YouTubeFeedParser {

    data class NativeVideoItem(
        val videoId: String,
        val title: String,
        val channelName: String,
        val metaText: String,
        val durationText: String,
        val thumbnailUrl: String,
        val isLive: Boolean = false,
        val watchProgressPercent: Int = 0,
        val notInterestedToken: String = "",
        val dontRecommendChannelToken: String = ""
    ) {
        val watchUrl: String
            get() = "https://www.youtube.com/watch?v=$videoId"
    }

    data class NativePlaylistItem(
        val playlistId: String,
        val title: String,
        val countText: String,
        val authorText: String,
        val thumbnailUrl: String,
        val isSystem: Boolean = false
    ) {
        val browseId: String
            get() = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
    }

    data class FeedPage(
        val videos: List<NativeVideoItem>,
        val playlists: List<NativePlaylistItem> = emptyList(),
        val continuationToken: String? = null,
        val loggedIn: Boolean = false
    )

    data class VideoChapterMarker(
        val title: String,
        val startMs: Long,
        val thumbnailUrl: String = ""
    )

    data class HeatmapPoint(
        val startMs: Long,
        val durationMs: Long,
        val intensity: Float
    )

    data class WatchMetaPage(
        val videoId: String,
        val title: String,
        val channelName: String,
        val metaText: String,
        val description: String,
        val relatedVideos: List<NativeVideoItem>,
        val commentsContinuation: String? = null,
        val channelId: String = "",
        val chapters: List<VideoChapterMarker> = emptyList(),
        val heatmap: List<HeatmapPoint> = emptyList()
    )

    data class NativeCommentItem(
        val author: String,
        val text: String,
        val likesText: String,
        val publishedText: String
    )

    data class CommentsPage(
        val items: List<NativeCommentItem>,
        val continuationToken: String? = null
    )

    data class AccountIdentity(
        val name: String = "",
        val handle: String = "",
        val email: String = ""
    ) {
        fun displayLabel(): String {
            val n = name.trim()
            val h = handle.trim()
            val e = email.trim()
            return when {
                n.isNotBlank() && h.isNotBlank() -> "$n ($h)"
                h.isNotBlank() -> h
                n.isNotBlank() -> n
                e.isNotBlank() -> e
                else -> ""
            }
        }
    }

    fun parseAccountIdentity(rawJson: String): AccountIdentity? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        var name = ""
        var handle = ""
        var email = ""
        walkJson(root) { obj ->
            val hdr = obj.optJSONObject("googleAccountHeaderRenderer")
                ?: obj.optJSONObject("activeAccountHeaderRenderer")
            val target = hdr ?: obj
            if (hdr != null || obj.has("accountName") || obj.has("channelHandle")) {
                if (name.isBlank()) name = readText(target.optJSONObject("accountName"))
                if (handle.isBlank()) handle = readText(target.optJSONObject("channelHandle"))
                if (email.isBlank()) email = readText(target.optJSONObject("email"))
            }
        }
        val id = AccountIdentity(name = name, handle = handle, email = email)
        return if (id.displayLabel().isNotBlank()) id else null
    }

    fun filterVideosByQuery(items: List<NativeVideoItem>, rawQuery: String): List<NativeVideoItem> {
        val terms = rawQuery.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return items
        return items.filter { item ->
            val hay = "${item.title} ${item.channelName} ${item.metaText}".lowercase()
            terms.all { hay.contains(it) }
        }
    }

    fun filterPlaylistsByQuery(items: List<NativePlaylistItem>, rawQuery: String): List<NativePlaylistItem> {
        val terms = rawQuery.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return items
        return items.filter { item ->
            val hay = "${item.title} ${item.authorText} ${item.countText}".lowercase()
            terms.all { hay.contains(it) }
        }
    }

    fun parseFeedResponse(rawJson: String): FeedPage {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return FeedPage(emptyList())
        val videos = LinkedHashMap<String, NativeVideoItem>()
        val playlists = LinkedHashMap<String, NativePlaylistItem>()
        val continuations = mutableListOf<String>()

        walkJson(root) { obj ->
            when {
                obj.has("lockupViewModel") -> {
                    val vm = obj.optJSONObject("lockupViewModel")
                    if (vm != null) {
                        parseLockupPlaylist(vm)?.let { pl ->
                            playlists.putIfAbsent(pl.playlistId, pl)
                        } ?: parseLockupVideo(vm)?.let { v ->
                            videos.putIfAbsent(v.videoId, v)
                        }
                    }
                }
                obj.has("videoRenderer") -> {
                    obj.optJSONObject("videoRenderer")?.let { parseLegacyVideo(it) }?.let { v ->
                        videos.putIfAbsent(v.videoId, v)
                    }
                }
                obj.has("compactVideoRenderer") -> {
                    obj.optJSONObject("compactVideoRenderer")?.let { parseLegacyVideo(it) }?.let { v ->
                        videos.putIfAbsent(v.videoId, v)
                    }
                }
                obj.has("gridVideoRenderer") -> {
                    obj.optJSONObject("gridVideoRenderer")?.let { parseLegacyVideo(it) }?.let { v ->
                        videos.putIfAbsent(v.videoId, v)
                    }
                }
                obj.has("playlistVideoRenderer") -> {
                    obj.optJSONObject("playlistVideoRenderer")?.let { parseLegacyVideo(it) }?.let { v ->
                        videos.putIfAbsent(v.videoId, v)
                    }
                }
                obj.has("tileRenderer") -> {
                    obj.optJSONObject("tileRenderer")?.let { parseTileVideo(it) }?.let { v ->
                        videos.putIfAbsent(v.videoId, v)
                    }
                }
                obj.has("playlistRenderer") -> {
                    obj.optJSONObject("playlistRenderer")?.let { parseLegacyPlaylist(it) }?.let { pl ->
                        playlists.putIfAbsent(pl.playlistId, pl)
                    }
                }
                obj.has("gridPlaylistRenderer") -> {
                    obj.optJSONObject("gridPlaylistRenderer")?.let { parseLegacyPlaylist(it) }?.let { pl ->
                        playlists.putIfAbsent(pl.playlistId, pl)
                    }
                }
                obj.has("compactPlaylistRenderer") -> {
                    obj.optJSONObject("compactPlaylistRenderer")?.let { parseLegacyPlaylist(it) }?.let { pl ->
                        playlists.putIfAbsent(pl.playlistId, pl)
                    }
                }
                obj.has("continuationItemRenderer") -> {
                    val tok = extractContinuationToken(obj.optJSONObject("continuationItemRenderer"))
                    if (!tok.isNullOrBlank()) continuations += tok
                }
            }
        }

        val loggedIn = extractLoggedIn(root)
        return FeedPage(
            videos = videos.values.toList(),
            playlists = playlists.values.toList(),
            continuationToken = continuations.firstOrNull(),
            loggedIn = loggedIn
        )
    }

    fun parseWatchNext(videoId: String, rawJson: String): WatchMetaPage {
        val root = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return WatchMetaPage(videoId, "", "", "", "", emptyList(), null)

        var title = ""
        var channelName = ""
        var channelId = ""
        var metaText = ""
        var description = ""
        val related = LinkedHashMap<String, NativeVideoItem>()
        var commentsCont: String? = null
        var creatorChapters = emptyList<VideoChapterMarker>()
        var autoChapters = emptyList<VideoChapterMarker>()
        val heatmapPts = mutableListOf<HeatmapPoint>()

        walkJson(root) { obj ->
            if (obj.has("multiMarkersPlayerBarRenderer")) {
                val map = obj.optJSONObject("multiMarkersPlayerBarRenderer")?.optJSONArray("markersMap")
                if (map != null) {
                    for (i in 0 until map.length()) {
                        val entry = map.optJSONObject(i) ?: continue
                        val key = entry.optString("key")
                        val chArr = entry.optJSONObject("value")?.optJSONArray("chapters") ?: continue
                        val parsed = ArrayList<VideoChapterMarker>(chArr.length())
                        for (j in 0 until chArr.length()) {
                            val cr = chArr.optJSONObject(j)?.optJSONObject("chapterRenderer") ?: continue
                            val chTitle = readText(cr.optJSONObject("title")).trim()
                            val startMs = cr.optLong("timeRangeStartMillis", -1L)
                            val chThumb = pickBestThumb(cr.optJSONObject("thumbnail")).orEmpty()
                            if (startMs >= 0L && chTitle.isNotBlank()) {
                                parsed += VideoChapterMarker(chTitle, startMs, chThumb)
                            }
                        }
                        if (parsed.isNotEmpty()) {
                            if (key.contains("DESCRIPTION", ignoreCase = true) || key.contains("CREATOR", ignoreCase = true)) {
                                if (creatorChapters.isEmpty()) creatorChapters = parsed
                            } else if (autoChapters.isEmpty()) {
                                autoChapters = parsed
                            }
                        }
                    }
                }
            }
            if (heatmapPts.isEmpty() && obj.has("macroMarkersListEntity")) {
                val mml = obj.optJSONObject("macroMarkersListEntity")?.optJSONObject("markersList")
                if (mml != null && mml.optString("markerType") == "MARKER_TYPE_HEATMAP") {
                    val markers = mml.optJSONArray("markers")
                    if (markers != null) {
                        for (i in 0 until markers.length()) {
                            val m = markers.optJSONObject(i) ?: continue
                            val st = m.optString("startMillis").toLongOrNull() ?: m.optLong("startMillis", -1L)
                            val dur = m.optString("durationMillis").toLongOrNull() ?: m.optLong("durationMillis", 1000L)
                            val score = m.optDouble("intensityScoreNormalized", -1.0).toFloat()
                            if (st >= 0L && score >= 0f) {
                                heatmapPts += HeatmapPoint(
                                    startMs = st,
                                    durationMs = dur.coerceAtLeast(100L),
                                    intensity = score.coerceIn(0f, 1f)
                                )
                            }
                        }
                    }
                }
            }
            if (title.isBlank() && obj.has("videoPrimaryInfoRenderer")) {
                val p = obj.optJSONObject("videoPrimaryInfoRenderer")
                title = readText(p?.optJSONObject("title"))
                val views = readText(p?.optJSONObject("viewCount")?.optJSONObject("videoViewCountRenderer")?.optJSONObject("viewCount"))
                val date = readText(p?.optJSONObject("dateText"))
                metaText = listOf(views, date).filter { it.isNotBlank() }.joinToString(" • ")
            }
            if (channelName.isBlank() && obj.has("videoSecondaryInfoRenderer")) {
                val s = obj.optJSONObject("videoSecondaryInfoRenderer")
                val owner = s?.optJSONObject("owner")?.optJSONObject("videoOwnerRenderer")
                channelName = readText(owner?.optJSONObject("title"))
                if (channelId.isBlank()) {
                    channelId = owner?.optJSONObject("navigationEndpoint")
                        ?.optJSONObject("browseEndpoint")
                        ?.optString("browseId")
                        .orEmpty()
                        .ifBlank {
                            s?.optJSONObject("subscribeButton")
                                ?.optJSONObject("subscribeButtonRenderer")
                                ?.optString("channelId")
                                .orEmpty()
                        }
                }
                val sub = readText(owner?.optJSONObject("subscriberCountText"))
                if (sub.isNotBlank() && metaText.isBlank()) metaText = sub
                val descRuns = readText(s?.optJSONObject("attributedDescription"))
                    .ifBlank { readText(s?.optJSONObject("description")) }
                if (descRuns.isNotBlank()) description = descRuns
            }
            if (obj.has("compactVideoRenderer")) {
                obj.optJSONObject("compactVideoRenderer")?.let { parseLegacyVideo(it) }?.let { v ->
                    if (v.videoId != videoId) related.putIfAbsent(v.videoId, v)
                }
            }
            if (obj.has("lockupViewModel")) {
                obj.optJSONObject("lockupViewModel")?.let { parseLockupVideo(it) }?.let { v ->
                    if (v.videoId != videoId) related.putIfAbsent(v.videoId, v)
                }
            }
            if (commentsCont.isNullOrBlank() && obj.has("commentsEntryPointHeaderRenderer")) {
                // Header itself rarely has token; keep checking continuationItemRenderer inside comments section
            }
            if (commentsCont.isNullOrBlank() && obj.has("itemSectionRenderer")) {
                val isr = obj.optJSONObject("itemSectionRenderer")
                val sectionId = isr?.optString("sectionIdentifier").orEmpty()
                val targetId = isr?.optString("targetId").orEmpty()
                if (sectionId.contains("comment", ignoreCase = true) || targetId.contains("comment", ignoreCase = true)) {
                    val contents = isr?.optJSONArray("contents")
                    if (contents != null) {
                        for (i in 0 until contents.length()) {
                            val item = contents.optJSONObject(i) ?: continue
                            val tok = extractContinuationToken(item.optJSONObject("continuationItemRenderer"))
                            if (!tok.isNullOrBlank()) {
                                commentsCont = tok
                                break
                            }
                        }
                    }
                }
            }
            if (commentsCont.isNullOrBlank() && obj.has("continuationItemRenderer")) {
                val tok = extractContinuationToken(obj.optJSONObject("continuationItemRenderer"))
                // Next response comment continuations often use sectionIdentifier or appear in secondary/comments
                if (!tok.isNullOrBlank() && obj.toString().contains("comment", ignoreCase = true)) {
                    commentsCont = tok
                }
            }
        }

        val rawChapters = when {
            creatorChapters.isNotEmpty() -> creatorChapters
            autoChapters.isNotEmpty() -> autoChapters
            else -> MarkdownFormatter.extractChapters(description, maxItems = 40)
                .takeIf { it.size >= 2 }
                ?.map { VideoChapterMarker(title = it.label, startMs = it.seconds * 1000L) }
                ?: emptyList()
        }
        val cleanChapters = rawChapters
            .sortedBy { it.startMs }
            .distinctBy { it.startMs }
        val cleanHeatmap = heatmapPts.sortedBy { it.startMs }

        return WatchMetaPage(
            videoId = videoId,
            title = title,
            channelName = channelName,
            metaText = metaText,
            description = description,
            relatedVideos = related.values.toList(),
            commentsContinuation = commentsCont,
            channelId = channelId,
            chapters = cleanChapters,
            heatmap = cleanHeatmap
        )
    }

    fun findActiveChapter(chapters: List<VideoChapterMarker>, posMs: Long): Pair<Int, VideoChapterMarker>? {
        if (chapters.isEmpty()) return null
        val t = posMs.coerceAtLeast(0L)
        var foundIdx = -1
        for (i in chapters.indices) {
            if (chapters[i].startMs <= t) foundIdx = i else break
        }
        return if (foundIdx >= 0) foundIdx to chapters[foundIdx] else 0 to chapters.first()
    }

    fun findHeatmapIntensity(heatmap: List<HeatmapPoint>, posMs: Long): Float? {
        if (heatmap.isEmpty()) return null
        val t = posMs.coerceAtLeast(0L)
        for (pt in heatmap) {
            if (t >= pt.startMs && t < pt.startMs + pt.durationMs) return pt.intensity
        }
        return heatmap.minByOrNull { kotlin.math.abs((it.startMs + it.durationMs / 2L) - t) }?.intensity
    }

    fun parseComments(rawJson: String): CommentsPage {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return CommentsPage(emptyList())
        val items = mutableListOf<NativeCommentItem>()
        val entityComments = LinkedHashMap<String, NativeCommentItem>()
        var nextCont: String? = null

        // Modern YouTube Web returns comments either in commentRenderer OR frameworkUpdates.entityBatchUpdate.mutations
        walkJson(root) { obj ->
            if (obj.has("commentRenderer")) {
                val c = obj.optJSONObject("commentRenderer")
                if (c != null) {
                    val author = readText(c.optJSONObject("authorText"))
                    val text = readText(c.optJSONObject("contentText"))
                    val likes = c.optString("voteCount").ifBlank { readText(c.optJSONObject("voteCount")) }
                    val time = readText(c.optJSONObject("publishedTimeText"))
                    if (text.isNotBlank()) {
                        items += NativeCommentItem(author, text, likes, time)
                    }
                }
            }
            if (obj.has("commentEntityPayload")) {
                val p = obj.optJSONObject("commentEntityPayload")
                if (p != null) {
                    val props = p.optJSONObject("properties")
                    val authorObj = p.optJSONObject("author")
                    val toolbar = p.optJSONObject("toolbar")
                    val key = props?.optString("commentId").orEmpty()
                    val author = authorObj?.optString("displayName").orEmpty()
                    val text = props?.optJSONObject("content")?.optString("content").orEmpty()
                    val time = props?.optString("publishedTime").orEmpty()
                    val likes = toolbar?.optString("likeCountLiked").orEmpty()
                        .ifBlank { toolbar?.optString("likeCountNotliked").orEmpty() }
                    if (text.isNotBlank()) {
                        entityComments[key.ifBlank { "${items.size}_${text.hashCode()}" }] =
                            NativeCommentItem(author, text, likes, time)
                    }
                }
            }
            if (nextCont.isNullOrBlank() && obj.has("continuationItemRenderer")) {
                val tok = extractContinuationToken(obj.optJSONObject("continuationItemRenderer"))
                if (!tok.isNullOrBlank()) nextCont = tok
            }
        }

        val combined = if (items.isNotEmpty()) items else entityComments.values.toList()
        return CommentsPage(items = combined, continuationToken = nextCont)
    }

    private fun parseLegacyVideo(v: JSONObject): NativeVideoItem? {
        val vid = v.optString("videoId").trim()
        if (vid.length < 6) return null
        val title = readText(v.optJSONObject("title")).ifBlank { readText(v.optJSONObject("headline")) }
        if (title.isBlank()) return null

        val channel = readText(v.optJSONObject("ownerText"))
            .ifBlank { readText(v.optJSONObject("longBylineText")) }
            .ifBlank { readText(v.optJSONObject("shortBylineText")) }
        val views = readText(v.optJSONObject("shortViewCountText"))
            .ifBlank { readText(v.optJSONObject("viewCountText")) }
        val published = readText(v.optJSONObject("publishedTimeText"))
        val meta = listOf(views, published).filter { it.isNotBlank() }.joinToString(" • ")

        val (duration, isLive, progressPct) = extractLegacyOverlays(v.optJSONArray("thumbnailOverlays"))
        val thumb = pickBestThumb(v.optJSONObject("thumbnail")) ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
        val (notIntTok, dontRecTok) = extractCardFeedbackTokens(v)
        return NativeVideoItem(
            videoId = vid,
            title = title,
            channelName = channel,
            metaText = meta,
            durationText = duration,
            thumbnailUrl = thumb,
            isLive = isLive,
            watchProgressPercent = progressPct,
            notInterestedToken = notIntTok,
            dontRecommendChannelToken = dontRecTok
        )
    }

    private fun parseTileVideo(tile: JSONObject): NativeVideoItem? {
        val cType = tile.optString("contentType")
        if (cType.contains("PLAYLIST", ignoreCase = true) || cType.contains("CHANNEL", ignoreCase = true)) return null
        val onSel = tile.optJSONObject("onSelectCommand")
        val vid = onSel?.optJSONObject("watchEndpoint")?.optString("videoId")?.trim().orEmpty()
            .ifBlank { tile.optString("contentId").trim() }
        if (vid.length < 6) return null

        val metaObj = tile.optJSONObject("metadata")?.optJSONObject("tileMetadataRenderer") ?: return null
        val title = readText(metaObj.optJSONObject("title")).trim()
        if (title.isBlank()) return null

        val parts = mutableListOf<String>()
        val lines = metaObj.optJSONArray("lines")
        if (lines != null) {
            for (i in 0 until lines.length()) {
                val items = lines.optJSONObject(i)?.optJSONObject("lineRenderer")?.optJSONArray("items") ?: continue
                for (j in 0 until items.length()) {
                    val txt = readText(items.optJSONObject(j)?.optJSONObject("lineItemRenderer")?.optJSONObject("text")).trim()
                    if (txt.isNotBlank()) parts += txt
                }
            }
        }
        val channel = parts.firstOrNull().orEmpty()
        val meta = parts.drop(1).joinToString(" • ")

        val hdr = tile.optJSONObject("header")?.optJSONObject("tileHeaderRenderer")
        val (duration, isLive, progressPct) = extractLegacyOverlays(hdr?.optJSONArray("thumbnailOverlays"))
        val thumb = pickBestThumb(hdr?.optJSONObject("thumbnail")) ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
        val (notIntTok, dontRecTok) = extractCardFeedbackTokens(tile)
        return NativeVideoItem(
            videoId = vid,
            title = title,
            channelName = channel,
            metaText = meta,
            durationText = duration,
            thumbnailUrl = thumb,
            isLive = isLive,
            watchProgressPercent = progressPct,
            notInterestedToken = notIntTok,
            dontRecommendChannelToken = dontRecTok
        )
    }

    private fun extractLegacyOverlays(overlays: JSONArray?): Triple<String, Boolean, Int> {
        var duration = ""
        var isLive = false
        var progressPct = 0
        if (overlays != null) {
            for (i in 0 until overlays.length()) {
                val item = overlays.optJSONObject(i) ?: continue
                if (duration.isBlank()) {
                    val ts = item.optJSONObject("thumbnailOverlayTimeStatusRenderer")
                    if (ts != null) {
                        duration = readText(ts.optJSONObject("text"))
                        if (ts.optString("style").equals("LIVE", ignoreCase = true)) {
                            isLive = true
                            if (duration.isBlank()) duration = "LIVE"
                        }
                    }
                }
                val prog = item.optJSONObject("thumbnailOverlayResumePlaybackProgressRenderer")
                if (prog != null && prog.has("percentDurationWatched")) {
                    progressPct = prog.optInt("percentDurationWatched", 0).coerceIn(0, 100)
                }
            }
        }
        return Triple(duration, isLive, progressPct)
    }

    private fun parseLockupVideo(vm: JSONObject): NativeVideoItem? {
        val contentType = vm.optString("contentType")
        if (contentType.contains("PLAYLIST", ignoreCase = true)) return null
        val vid = vm.optString("contentId").trim()
        if (vid.length < 6) return null

        val metaModel = vm.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
        val title = metaModel?.optJSONObject("title")?.optString("content").orEmpty().trim()
        if (title.isBlank()) return null

        val parts = mutableListOf<String>()
        val rows = metaModel?.optJSONObject("metadata")
            ?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val rowParts = rows.optJSONObject(i)?.optJSONArray("metadataParts") ?: continue
                for (j in 0 until rowParts.length()) {
                    val txt = rowParts.optJSONObject(j)?.optJSONObject("text")?.optString("content").orEmpty().trim()
                    if (txt.isNotBlank()) parts += txt
                }
            }
        }
        val channel = parts.firstOrNull().orEmpty()
        val meta = parts.drop(1).joinToString(" • ")

        var duration = ""
        var isLive = false
        var progressPct = 0
        val thumbVm = vm.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")
        val overlays = thumbVm?.optJSONArray("overlays")
        if (overlays != null) {
            for (i in 0 until overlays.length()) {
                val o = overlays.optJSONObject(i) ?: continue
                if (duration.isBlank()) {
                    val badge = o.optJSONObject("thumbnailBottomOverlayViewModel")
                        ?.optJSONArray("badges")
                        ?.optJSONObject(0)
                        ?.optJSONObject("thumbnailBadgeViewModel")
                        ?: o.optJSONObject("thumbnailOverlayBadgeViewModel")
                            ?.optJSONArray("thumbnailBadges")
                            ?.optJSONObject(0)
                            ?.optJSONObject("thumbnailBadgeViewModel")
                    if (badge != null) {
                        duration = badge.optString("text").trim()
                        if (badge.optString("badgeStyle").contains("LIVE", ignoreCase = true)) {
                            isLive = true
                            if (duration.isBlank()) duration = "LIVE"
                        }
                    }
                }
                val pbPct = o.optJSONObject("thumbnailBottomOverlayViewModel")
                    ?.optJSONObject("progressBar")
                    ?.optJSONObject("thumbnailOverlayProgressBarViewModel")
                    ?.optInt("startPercent", -1)
                    ?: o.optJSONObject("thumbnailOverlayProgressBarViewModel")
                        ?.optInt("startPercent", -1)
                    ?: -1
                if (pbPct >= 0) {
                    progressPct = pbPct.coerceIn(0, 100)
                }
            }
        }
        val thumb = pickBestThumb(thumbVm?.optJSONObject("image")) ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
        val (notIntTok, dontRecTok) = extractCardFeedbackTokens(vm)
        return NativeVideoItem(
            videoId = vid,
            title = title,
            channelName = channel,
            metaText = meta,
            durationText = duration,
            thumbnailUrl = thumb,
            isLive = isLive,
            watchProgressPercent = progressPct,
            notInterestedToken = notIntTok,
            dontRecommendChannelToken = dontRecTok
        )
    }

    private fun parseLegacyPlaylist(pl: JSONObject): NativePlaylistItem? {
        val id = pl.optString("playlistId").trim()
        if (id.isBlank()) return null
        val title = readText(pl.optJSONObject("title"))
        if (title.isBlank()) return null
        val count = readText(pl.optJSONObject("videoCountText"))
            .ifBlank { readText(pl.optJSONObject("videoCountShortText")) }
            .ifBlank { pl.optString("videoCount").takeIf { it.isNotBlank() }?.let { "$it видео" }.orEmpty() }
        val author = readText(pl.optJSONObject("shortBylineText"))
            .ifBlank { readText(pl.optJSONObject("longBylineText")) }
        val thumb = pickBestThumb(pl.optJSONObject("thumbnail"))
            ?: pickBestThumb(pl.optJSONArray("thumbnails")?.optJSONObject(0))
            ?: ""
        return NativePlaylistItem(
            playlistId = id,
            title = title,
            countText = count,
            authorText = author,
            thumbnailUrl = thumb
        )
    }

    private fun parseLockupPlaylist(vm: JSONObject): NativePlaylistItem? {
        val contentType = vm.optString("contentType")
        if (!contentType.contains("PLAYLIST", ignoreCase = true)) return null
        val id = vm.optString("contentId").trim()
        if (id.isBlank()) return null
        val metaModel = vm.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
        val title = metaModel?.optJSONObject("title")?.optString("content").orEmpty().trim()
        if (title.isBlank()) return null

        val parts = mutableListOf<String>()
        val rows = metaModel?.optJSONObject("metadata")
            ?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val rowParts = rows.optJSONObject(i)?.optJSONArray("metadataParts") ?: continue
                for (j in 0 until rowParts.length()) {
                    val txt = rowParts.optJSONObject(j)?.optJSONObject("text")?.optString("content").orEmpty().trim()
                    if (txt.isNotBlank()) parts += txt
                }
            }
        }
        val thumbVm = vm.optJSONObject("contentImage")
            ?.optJSONObject("collectionThumbnailViewModel")
            ?.optJSONObject("primaryThumbnail")
            ?.optJSONObject("thumbnailViewModel")
            ?: vm.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")
        var countText = parts.firstOrNull { it.contains("видео", ignoreCase = true) || it.contains("video", ignoreCase = true) }.orEmpty()
        if (countText.isBlank()) {
            val overlays = thumbVm?.optJSONArray("overlays")
            if (overlays != null) {
                for (i in 0 until overlays.length()) {
                    val txt = overlays.optJSONObject(i)
                        ?.optJSONObject("thumbnailOverlayBadgeViewModel")
                        ?.optJSONArray("thumbnailBadges")
                        ?.optJSONObject(0)
                        ?.optJSONObject("thumbnailBadgeViewModel")
                        ?.optString("text")
                        .orEmpty()
                    if (txt.isNotBlank()) {
                        countText = txt
                        break
                    }
                }
            }
        }
        val author = parts.firstOrNull { it != countText && !it.contains("Обновлено", ignoreCase = true) }.orEmpty()
        val thumb = pickBestThumb(thumbVm?.optJSONObject("image")).orEmpty()
        return NativePlaylistItem(
            playlistId = id,
            title = title,
            countText = countText,
            authorText = author,
            thumbnailUrl = thumb
        )
    }

    private fun extractContinuationToken(cont: JSONObject?): String? {
        if (cont == null) return null
        val ep = cont.optJSONObject("continuationEndpoint")
        return ep?.optJSONObject("continuationCommand")?.optString("token")?.takeIf { it.isNotBlank() }
            ?: ep?.optJSONObject("commandExecutorCommand")?.optJSONArray("commands")
                ?.let { cmds ->
                    (0 until cmds.length()).firstNotNullOfOrNull { idx ->
                        cmds.optJSONObject(idx)?.optJSONObject("continuationCommand")?.optString("token")?.takeIf { it.isNotBlank() }
                    }
                }
            ?: cont.optJSONObject("button")?.optJSONObject("buttonRenderer")
                ?.optJSONObject("command")?.optJSONObject("continuationCommand")
                ?.optString("token")?.takeIf { it.isNotBlank() }
    }

    private fun extractLoggedIn(root: JSONObject): Boolean {
        val trackers = root.optJSONObject("responseContext")?.optJSONArray("serviceTrackingParams") ?: return false
        for (i in 0 until trackers.length()) {
            val params = trackers.optJSONObject(i)?.optJSONArray("params") ?: continue
            for (j in 0 until params.length()) {
                val p = params.optJSONObject(j) ?: continue
                if (p.optString("key") == "logged_in") {
                    return p.optString("value") == "1"
                }
            }
        }
        return false
    }

    fun extractCardFeedbackTokens(cardObj: JSONObject): Pair<String, String> {
        var notInterested = ""
        var dontRecommend = ""

        fun findFeedbackToken(node: Any?): String {
            var found = ""
            walkJson(node) { obj ->
                if (found.isNotEmpty()) return@walkJson
                val direct = obj.optJSONObject("feedbackEndpoint")?.optString("feedbackToken")?.trim().orEmpty()
                if (direct.isNotBlank()) found = direct
            }
            return found
        }

        fun classify(iconName: String, labelText: String, token: String) {
            if (token.isBlank()) return
            val iconUp = iconName.uppercase()
            val lblLow = labelText.lowercase()
            val isDontRec = iconUp.contains("DO_NOT_RECOMMEND") ||
                iconUp.contains("DONT_RECOMMEND") ||
                iconUp.contains("PERSON_MINUS") ||
                iconUp.contains("HIDE_CHANNEL") ||
                lblLow.contains("не рекоменд") ||
                lblLow.contains("скрыть канал") ||
                lblLow.contains("don't recommend") ||
                lblLow.contains("do not recommend") ||
                lblLow.contains("dont recommend")
            val isNotInt = iconUp.contains("NOT_INTERESTED") ||
                iconUp.contains("EYES_CROSSED") ||
                iconUp.contains("VISIBILITY_OFF") ||
                lblLow.contains("не интерес") ||
                lblLow.contains("not interested")
            when {
                isDontRec && dontRecommend.isBlank() -> dontRecommend = token
                isNotInt && notInterested.isBlank() -> notInterested = token
            }
        }

        walkJson(cardObj) { obj ->
            obj.optJSONObject("listItemViewModel")?.let { li ->
                val lbl = li.optJSONObject("title")?.optString("content").orEmpty()
                val icon = li.optJSONObject("leadingImage")
                    ?.optJSONArray("sources")?.optJSONObject(0)
                    ?.optJSONObject("clientResource")?.optString("imageName").orEmpty()
                val tok = findFeedbackToken(li.optJSONObject("rendererContext"))
                classify(icon, lbl, tok)
            }
            obj.optJSONObject("menuServiceItemRenderer")?.let { ms ->
                val lbl = readText(ms.optJSONObject("text"))
                val icon = ms.optJSONObject("icon")?.optString("iconType").orEmpty()
                val tok = findFeedbackToken(ms.optJSONObject("serviceEndpoint"))
                classify(icon, lbl, tok)
            }
        }
        return notInterested to dontRecommend
    }

    private fun pickBestThumb(thumbObj: JSONObject?): String? {
        if (thumbObj == null) return null
        val arr = thumbObj.optJSONArray("thumbnails") ?: thumbObj.optJSONArray("sources") ?: return null
        var bestHd: String? = null
        var bestHdW = -1
        var bestFallback: String? = null
        var bestFallbackW = -1
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val u = t.optString("url").trim()
            if (u.isBlank()) continue
            val abs = if (u.startsWith("//")) "https:$u" else u
            val w = t.optInt("width", 0)
            // Prefer crisp 16:9 HD thumbnails (~540..960px, e.g. hq720) for TV grids instead of blurry 320px/360px thumbs
            if (w in 540..960 && w > bestHdW) {
                bestHdW = w
                bestHd = abs
            }
            if (w > bestFallbackW || bestFallback == null) {
                bestFallbackW = w
                bestFallback = abs
            }
        }
        return bestHd ?: bestFallback
    }

    fun readText(obj: JSONObject?): String {
        if (obj == null) return ""
        obj.optString("simpleText").takeIf { it.isNotBlank() }?.let { return it.trim() }
        obj.optString("content").takeIf { it.isNotBlank() }?.let { return it.trim() }
        val runs = obj.optJSONArray("runs") ?: return ""
        return buildString {
            for (i in 0 until runs.length()) {
                append(runs.optJSONObject(i)?.optString("text").orEmpty())
            }
        }.trim()
    }

    /**
     * Parses YouTube official video end-screen elements from:
     * 1) Player response JSON (`endscreen.endscreenRenderer.elements` / `endscreenElementRenderer`)
     * 2) Live WebView DOM `.ytp-ce-element` + `endscreenRenderer` JSON extracted by [NativeWebVideoPlayer].
     */
    fun parseEndScreenItems(rawJson: String, currentVideoId: String = ""): List<NativeVideoItem> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val results = LinkedHashMap<String, NativeVideoItem>()

        fun extractVidFromHref(href: String): String {
            if (href.isBlank()) return ""
            Regex("[?&]v=([a-zA-Z0-9_-]{6,})").find(href)?.groupValues?.getOrNull(1)?.let { return it }
            Regex("youtu\\.be/([a-zA-Z0-9_-]{6,})").find(href)?.groupValues?.getOrNull(1)?.let { return it }
            Regex("/shorts/([a-zA-Z0-9_-]{6,})").find(href)?.groupValues?.getOrNull(1)?.let { return it }
            return ""
        }

        // 1. Prefer live resolved DOM endscreen cards (includes personalized BEST_FOR_VIEWER / MOST_RECENT)
        val domArr = root.optJSONArray("domCards")
        if (domArr != null) {
            for (i in 0 until domArr.length()) {
                val o = domArr.optJSONObject(i) ?: continue
                val vid = o.optString("videoId").trim().ifBlank { extractVidFromHref(o.optString("href")) }
                if (vid.isBlank() || vid == currentVideoId) continue
                val title = o.optString("title").trim().ifBlank { "Рекомендуемое видео" }
                val dur = o.optString("duration").trim()
                val meta = o.optString("meta").trim()
                val thumb = o.optString("thumb").trim().ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }
                results.putIfAbsent(
                    vid,
                    NativeVideoItem(
                        videoId = vid,
                        title = title,
                        channelName = meta,
                        metaText = "Конечная заставка YouTube",
                        durationText = dur,
                        thumbnailUrl = thumb
                    )
                )
            }
        }

        // 2. Parse structured InnerTube/player endscreenRenderer.elements
        val elements = root.optJSONObject("endscreen")
            ?.optJSONObject("endscreenRenderer")
            ?.optJSONArray("elements")
            ?: root.optJSONObject("endscreenRenderer")?.optJSONArray("elements")
            ?: root.optJSONArray("elements")
        if (elements != null) {
            for (i in 0 until elements.length()) {
                val r = elements.optJSONObject(i)?.optJSONObject("endscreenElementRenderer")
                    ?: elements.optJSONObject(i)
                    ?: continue
                val style = r.optString("style").uppercase()
                if (style == "CHANNEL" || style == "WEBSITE" || style == "MERCHANDISE") continue
                val ep = r.optJSONObject("endpoint")
                val watchEp = ep?.optJSONObject("watchEndpoint")
                val urlMeta = ep?.optJSONObject("commandMetadata")?.optJSONObject("webCommandMetadata")?.optString("url").orEmpty()
                val vid = watchEp?.optString("videoId").orEmpty().trim()
                    .ifBlank { extractVidFromHref(urlMeta) }
                if (vid.isBlank() || vid == currentVideoId) continue

                val title = readText(r.optJSONObject("title")).ifBlank {
                    r.optJSONObject("title")?.optJSONObject("accessibility")?.optJSONObject("accessibilityData")
                        ?.optString("label").orEmpty()
                }.trim()
                if (title.isBlank()) continue

                val meta = readText(r.optJSONObject("metadata"))
                    .ifBlank { readText(r.optJSONObject("playlistLength")) }
                var duration = ""
                val overlays = r.optJSONArray("thumbnailOverlays")
                if (overlays != null) {
                    for (j in 0 until overlays.length()) {
                        val tsr = overlays.optJSONObject(j)?.optJSONObject("thumbnailOverlayTimeStatusRenderer")
                        val txt = readText(tsr?.optJSONObject("text"))
                        if (txt.isNotBlank()) {
                            duration = txt
                            break
                        }
                    }
                }
                val thumb = pickBestThumb(r.optJSONObject("image"))
                    ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                results.putIfAbsent(
                    vid,
                    NativeVideoItem(
                        videoId = vid,
                        title = title,
                        channelName = if (style == "PLAYLIST") "Плейлист" else "",
                        metaText = meta.ifBlank { "Конечная заставка YouTube" },
                        durationText = duration,
                        thumbnailUrl = thumb
                    )
                )
            }
        }

        return results.values.toList()
    }

    private fun walkJson(node: Any?, onObject: (JSONObject) -> Unit) {
        when (node) {
            is JSONObject -> {
                onObject(node)
                val keys = node.keys()
                while (keys.hasNext()) {
                    walkJson(node.opt(keys.next()), onObject)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    walkJson(node.opt(i), onObject)
                }
            }
        }
    }
}
