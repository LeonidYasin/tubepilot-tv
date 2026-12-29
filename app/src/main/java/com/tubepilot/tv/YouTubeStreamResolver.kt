package com.tubepilot.tv

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Resolves direct playable video/audio streams from YouTube InnerTube `/youtubei/v1/player`
 * (preferring hardware-friendly H.264 MP4 + AAC M4A or HLS) for native Media3 SurfaceView playback.
 */
object YouTubeStreamResolver {
    const val IOS_CLIENT_NAME = "IOS"
    const val IOS_CLIENT_VERSION = "20.10.4"
    const val IOS_USER_AGENT = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X;)"

    data class VideoVariant(
        val itag: Int,
        val url: String,
        val mimeType: String,
        val width: Int,
        val height: Int,
        val fps: Int,
        val bitrate: Int,
        val isAvc: Boolean
    ) {
        val label: String
            get() = buildString {
                if (height > 0) append("${height}p") else append("${itag}")
                if (fps >= 48) append(fps)
                append(if (isAvc) " H.264" else "")
            }
    }

    data class AudioVariant(
        val itag: Int,
        val url: String,
        val mimeType: String,
        val bitrate: Int,
        val isAutoDubbed: Boolean = false,
        val isDefault: Boolean = false
    )

    data class ResolvedYouTubeStreams(
        val videoId: String,
        val title: String,
        val durationSeconds: Long,
        val playabilityStatus: String,
        val playabilityReason: String,
        val videoVariants: List<VideoVariant>,
        val selectedVideo: VideoVariant?,
        val audio: AudioVariant?,
        val progressiveUrl: String?,
        val hlsManifestUrl: String?
    ) {
        val isPlayable: Boolean
            get() = (selectedVideo != null && audio != null) ||
                !progressiveUrl.isNullOrBlank() ||
                !hlsManifestUrl.isNullOrBlank()
    }

    fun parsePlayerResponse(
        videoId: String,
        rawJson: String,
        preferredMaxHeight: Int = 1080
    ): ResolvedYouTubeStreams? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val playability = root.optJSONObject("playabilityStatus")
        val status = playability?.optString("status").orEmpty()
        val reason = playability?.optString("reason").orEmpty()
        val details = root.optJSONObject("videoDetails")
        val title = details?.optString("title").orEmpty()
        val durationSeconds = details?.optString("lengthSeconds")?.toLongOrNull() ?: 0L

        val streaming = root.optJSONObject("streamingData")
            ?: return ResolvedYouTubeStreams(
                videoId = videoId,
                title = title,
                durationSeconds = durationSeconds,
                playabilityStatus = status,
                playabilityReason = reason,
                videoVariants = emptyList(),
                selectedVideo = null,
                audio = null,
                progressiveUrl = null,
                hlsManifestUrl = null
            )

        val hlsUrl = streaming.optString("hlsManifestUrl").trim().takeIf { it.startsWith("http") }
        val adaptive = streaming.optJSONArray("adaptiveFormats") ?: JSONArray()
        val rawVideos = mutableListOf<VideoVariant>()
        val rawAudios = mutableListOf<AudioVariant>()

        for (i in 0 until adaptive.length()) {
            val item = adaptive.optJSONObject(i) ?: continue
            val url = item.optString("url").trim()
            if (!url.startsWith("http")) continue
            val mime = item.optString("mimeType")
            val bitrate = item.optInt("bitrate", 0)
            val itag = item.optInt("itag", 0)
            when {
                mime.startsWith("video/") -> {
                    val width = item.optInt("width", 0)
                    val height = item.optInt("height", 0)
                    val fps = item.optInt("fps", 30)
                    val isAvc = mime.contains("avc1", ignoreCase = true) || mime.startsWith("video/mp4", ignoreCase = true) && !mime.contains("av01", ignoreCase = true)
                    rawVideos += VideoVariant(
                        itag = itag,
                        url = url,
                        mimeType = mime,
                        width = width,
                        height = height,
                        fps = fps,
                        bitrate = bitrate,
                        isAvc = isAvc
                    )
                }
                mime.startsWith("audio/") -> {
                    val trackMeta = item.optJSONObject("audioTrack")
                    val isDubbed = trackMeta?.optBoolean("isAutoDubbed", false) == true
                    val isDef = trackMeta?.optBoolean("audioIsDefault", false) == true
                    rawAudios += AudioVariant(
                        itag = itag,
                        url = url,
                        mimeType = mime,
                        bitrate = bitrate,
                        isAutoDubbed = isDubbed,
                        isDefault = isDef
                    )
                }
            }
        }

        // Deduplicate by (height, fpsRounded) keeping H.264 first, then higher bitrate.
        val dedupedVideos = rawVideos
            .groupBy { Pair(it.height, if (it.fps >= 48) 60 else 30) }
            .values
            .map { candidates ->
                candidates.sortedWith(
                    compareByDescending<VideoVariant> { it.isAvc }
                        .thenByDescending { it.bitrate }
                ).first()
            }
            .sortedWith(
                compareByDescending<VideoVariant> { it.height }
                    .thenByDescending { it.fps }
                    .thenByDescending { it.isAvc }
                    .thenByDescending { it.bitrate }
            )

        val bestAudio = rawAudios.sortedWith(
            compareByDescending<AudioVariant> { !it.isAutoDubbed }
                .thenByDescending { it.isDefault }
                .thenByDescending { it.itag == 140 }
                .thenByDescending { it.mimeType.startsWith("audio/mp4") }
                .thenByDescending { it.bitrate }
        ).firstOrNull()

        val selectedVideo = chooseBestVariant(dedupedVideos, preferredMaxHeight)

        // Progressive fallback (combined audio+video formats like itag 18/22)
        val progArr = streaming.optJSONArray("formats") ?: JSONArray()
        var bestProgressiveUrl: String? = null
        var bestProgressiveHeight = -1
        for (i in 0 until progArr.length()) {
            val item = progArr.optJSONObject(i) ?: continue
            val url = item.optString("url").trim()
            if (!url.startsWith("http")) continue
            val h = item.optInt("height", 0)
            if (h <= preferredMaxHeight && h >= bestProgressiveHeight) {
                bestProgressiveHeight = h
                bestProgressiveUrl = url
            } else if (bestProgressiveUrl == null) {
                bestProgressiveHeight = h
                bestProgressiveUrl = url
            }
        }

        return ResolvedYouTubeStreams(
            videoId = videoId,
            title = title,
            durationSeconds = durationSeconds,
            playabilityStatus = status,
            playabilityReason = reason,
            videoVariants = dedupedVideos,
            selectedVideo = selectedVideo,
            audio = bestAudio,
            progressiveUrl = bestProgressiveUrl,
            hlsManifestUrl = hlsUrl
        )
    }

    fun chooseBestVariant(variants: List<VideoVariant>, preferredMaxHeight: Int): VideoVariant? {
        if (variants.isEmpty()) return null
        val capped = variants.filter { it.height in 1..preferredMaxHeight }
        val pool = capped.ifEmpty { variants }
        val avcPool = pool.filter { it.isAvc }.ifEmpty { pool }
        return avcPool.sortedWith(
            compareByDescending<VideoVariant> { it.height }
                .thenByDescending { it.fps }
                .thenByDescending { it.bitrate }
        ).firstOrNull()
    }

    fun fetchFromInnertube(
        httpClient: OkHttpClient,
        videoId: String,
        cookies: String? = null,
        preferredMaxHeight: Int = 1080
    ): Result<ResolvedYouTubeStreams> {
        val payload = JSONObject()
            .put("videoId", videoId)
            .put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", IOS_CLIENT_NAME)
                        .put("clientVersion", IOS_CLIENT_VERSION)
                        .put("deviceMake", "Apple")
                        .put("deviceModel", "iPhone16,2")
                        .put("hl", "ru")
                        .put("gl", "RU")
                )
            )
            .toString()

        fun executeAttempt(cookieHeader: String?): ResolvedYouTubeStreams? {
            val reqBuilder = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Content-Type", "application/json")
                .header("User-Agent", IOS_USER_AGENT)
                .header("Accept", "application/json")
            if (!cookieHeader.isNullOrBlank()) {
                reqBuilder.header("Cookie", cookieHeader)
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return null
                return parsePlayerResponse(videoId, body, preferredMaxHeight)
            }
        }

        return runCatching {
            val withCookies = if (!cookies.isNullOrBlank()) executeAttempt(cookies) else null
            if (withCookies != null && withCookies.isPlayable) {
                return@runCatching withCookies
            }
            val anonymous = executeAttempt(null)
            if (anonymous != null && anonymous.isPlayable) {
                return@runCatching anonymous
            }
            val reason = withCookies?.playabilityReason?.ifBlank { withCookies.playabilityStatus }
                ?: anonymous?.playabilityReason?.ifBlank { anonymous.playabilityStatus }
                ?: "Не удалось получить поток воспроизведения"
            error(reason)
        }
    }

    fun buildWebViewPlayerFetchJs(reqId: String, videoId: String): String {
        val qReq = JSONObject.quote(reqId)
        val qVid = JSONObject.quote(videoId)
        return """
            (function(){
              var reqId = $qReq, vid = $qVid;
              fetch('https://www.youtube.com/youtubei/v1/player?prettyPrint=false', {
                method: 'POST',
                credentials: 'include',
                headers: {'Content-Type': 'application/json'},
                body: JSON.stringify({
                  videoId: vid,
                  context: { client: { clientName: '$IOS_CLIENT_NAME', clientVersion: '$IOS_CLIENT_VERSION', deviceMake: 'Apple', deviceModel: 'iPhone16,2' } }
                })
              })
              .then(function(r){ return r.text(); })
              .then(function(txt){
                if (window.TubePilotNative && window.TubePilotNative.onPlayerStreamResult) {
                  window.TubePilotNative.onPlayerStreamResult(reqId, txt);
                }
              })
              .catch(function(e){
                if (window.TubePilotNative && window.TubePilotNative.onPlayerStreamResult) {
                  window.TubePilotNative.onPlayerStreamResult(reqId, JSON.stringify({playabilityStatus:{status:'ERROR',reason:String(e)}}));
                }
              });
            })();
        """.trimIndent()
    }
}
