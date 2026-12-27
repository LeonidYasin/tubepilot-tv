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
        val isLive: Boolean = false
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

    data class WatchMetaPage(
        val videoId: String,
        val title: String,
        val channelName: String,
        val metaText: String,
        val description: String,
        val relatedVideos: List<NativeVideoItem>,
        val commentsContinuation: String? = null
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
        var metaText = ""
        var description = ""
        val related = LinkedHashMap<String, NativeVideoItem>()
        var commentsCont: String? = null

        walkJson(root) { obj ->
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

        return WatchMetaPage(
            videoId = videoId,
            title = title,
            channelName = channelName,
            metaText = metaText,
            description = description,
            relatedVideos = related.values.toList(),
            commentsContinuation = commentsCont
        )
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

        var duration = readText(v.optJSONObject("lengthText"))
        var isLive = false
        if (duration.isBlank()) {
            val overlays = v.optJSONArray("thumbnailOverlays")
            if (overlays != null) {
                for (i in 0 until overlays.length()) {
                    val ts = overlays.optJSONObject(i)?.optJSONObject("thumbnailOverlayTimeStatusRenderer")
                    if (ts != null) {
                        duration = readText(ts.optJSONObject("text"))
                        if (ts.optString("style").equals("LIVE", ignoreCase = true)) {
                            isLive = true
                            if (duration.isBlank()) duration = "LIVE"
                        }
                        break
                    }
                }
            }
        }
        val thumb = pickBestThumb(v.optJSONObject("thumbnail")) ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
        return NativeVideoItem(
            videoId = vid,
            title = title,
            channelName = channel,
            metaText = meta,
            durationText = duration,
            thumbnailUrl = thumb,
            isLive = isLive
        )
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
        val thumbVm = vm.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")
        val overlays = thumbVm?.optJSONArray("overlays")
        if (overlays != null) {
            for (i in 0 until overlays.length()) {
                val o = overlays.optJSONObject(i) ?: continue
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
                    if (duration.isNotBlank()) break
                }
            }
        }
        val thumb = pickBestThumb(thumbVm?.optJSONObject("image")) ?: "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
        return NativeVideoItem(
            videoId = vid,
            title = title,
            channelName = channel,
            metaText = meta,
            durationText = duration,
            thumbnailUrl = thumb,
            isLive = isLive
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

    private fun pickBestThumb(thumbObj: JSONObject?): String? {
        if (thumbObj == null) return null
        val arr = thumbObj.optJSONArray("thumbnails") ?: thumbObj.optJSONArray("sources") ?: return null
        var best: String? = null
        var bestW = -1
        for (i in 0 until arr.length()) {
            val t = arr.optJSONObject(i) ?: continue
            val u = t.optString("url").trim()
            if (u.isBlank()) continue
            val abs = if (u.startsWith("//")) "https:$u" else u
            val w = t.optInt("width", 0)
            // Prefer crisp ~320-480px thumbnails for low-RAM TV grids instead of giant 1280px images
            if (w in 280..540) return abs
            if (w > bestW || best == null) {
                bestW = w
                best = abs
            }
        }
        return best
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
