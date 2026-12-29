package com.tubepilot.tv

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import okhttp3.OkHttpClient
import java.util.Locale

/**
 * Hardware-accelerated native Media3 ExoPlayer overlay backed by a direct SurfaceView HWC plane.
 * Avoids Chromium WebView SurfaceTexture GL-compositor bottlenecks on Android TV / low-RAM devices.
 */
@OptIn(UnstableApi::class)
class NativeVideoPlayerController(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val container: FrameLayout,
    private val surfaceFrame: FrameLayout,
    private val surfaceView: SurfaceView,
    private val osdContainer: FrameLayout,
    private val bufferPill: LinearLayout,
    private val bufferText: TextView,
    private val bufferSpinner: ProgressBar,
    private val seekFlashPill: TextView,
    private val tvTitle: TextView,
    private val tvStats: TextView,
    private val seekBar: SeekBar,
    private val tvTime: TextView,
    private val btnPlayPause: Button,
    private val btnSpeed: Button,
    private val btnQuality: Button,
    private val onVisibilityChanged: (Boolean) -> Unit,
    private val onFallbackToWeb: (videoId: String, positionMs: Long, reason: String?) -> Unit,
    private val onRequestQualityMenu: (List<YouTubeStreamResolver.VideoVariant>, YouTubeStreamResolver.VideoVariant?, (YouTubeStreamResolver.VideoVariant) -> Unit) -> Unit
) {
    data class TelemetrySnapshot(
        val active: Boolean,
        val videoId: String,
        val title: String,
        val resolution: String,
        val codec: String,
        val decoderName: String,
        val totalFrames: Long,
        val droppedFrames: Long,
        val speed: Float,
        val positionMs: Long,
        val durationMs: Long,
        val state: String,
        val paused: Boolean
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var currentStreams: YouTubeStreamResolver.ResolvedYouTubeStreams? = null
    private var activeVariant: YouTubeStreamResolver.VideoVariant? = null
    private var videoWidth = 0
    private var videoHeight = 0
    private var currentDecoderName = ""
    private var currentSpeed = 1.0f
    private var accumulatedRendered = 0L
    private var accumulatedDropped = 0L
    private var isUserScrubbing = false
    private var fallbackInvokedForCurrent = false
    private val speedSteps = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    val isVisible: Boolean
        get() = container.visibility == View.VISIBLE

    val activeVideoId: String
        get() = currentStreams?.videoId.orEmpty()

    val isOsdVisible: Boolean
        get() = osdContainer.visibility == View.VISIBLE

    private val hideOsdRunnable = Runnable {
        if (player?.isPlaying == true && !isUserScrubbing) {
            osdContainer.visibility = View.GONE
        }
    }

    private val hideSeekFlashRunnable = Runnable {
        seekFlashPill.visibility = View.GONE
    }

    private val progressTicker = object : Runnable {
        override fun run() {
            if (!isVisible) return
            refreshUiTick()
            mainHandler.postDelayed(this, 500L)
        }
    }

    init {
        surfaceView.setZOrderMediaOverlay(false)
        surfaceFrame.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if ((right - left) != (oldRight - oldLeft) || (bottom - top) != (oldBottom - oldTop)) {
                updateSurfaceAspectRatio()
            }
        }
        surfaceFrame.setOnClickListener {
            if (osdContainer.visibility == View.VISIBLE) {
                if (player?.isPlaying == true) osdContainer.visibility = View.GONE
            } else {
                showOsdAndScheduleHide(focusPlay = false)
            }
        }

        seekBar.max = 1000
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val dur = player?.duration ?: 0L
                if (dur > 0L) {
                    val targetMs = (dur * progress) / 1000L
                    tvTime.text = "${formatMs(targetMs)} / ${formatMs(dur)}"
                }
                scheduleOsdAutoHide()
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                isUserScrubbing = true
                mainHandler.removeCallbacks(hideOsdRunnable)
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                isUserScrubbing = false
                val dur = player?.duration ?: 0L
                if (dur > 0L && sb != null) {
                    player?.seekTo((dur * sb.progress) / 1000L)
                }
                scheduleOsdAutoHide()
            }
        })

        btnPlayPause.setOnClickListener {
            togglePlayPause()
            showOsdAndScheduleHide(focusPlay = false)
        }
        btnSpeed.setOnClickListener {
            cycleSpeed()
            showOsdAndScheduleHide(focusPlay = false)
        }
        btnQuality.setOnClickListener {
            val streams = currentStreams ?: return@setOnClickListener
            if (streams.videoVariants.isEmpty()) return@setOnClickListener
            mainHandler.removeCallbacks(hideOsdRunnable)
            onRequestQualityMenu(streams.videoVariants, activeVariant) { picked ->
                switchVariant(picked)
            }
        }
    }

    fun showLoading(title: String = "Загрузка HD потока…") {
        container.visibility = View.VISIBLE
        onVisibilityChanged(true)
        tvTitle.text = title
        tvStats.text = "SurfaceView · Подготовка..."
        bufferText.text = title
        bufferSpinner.visibility = View.VISIBLE
        bufferPill.visibility = View.VISIBLE
        showOsdAndScheduleHide(focusPlay = true)
    }

    fun playStreams(
        streams: YouTubeStreamResolver.ResolvedYouTubeStreams,
        startPositionMs: Long = 0L,
        speed: Float = 1.0f
    ) {
        currentStreams = streams
        activeVariant = streams.selectedVideo
        fallbackInvokedForCurrent = false
        currentSpeed = speed
        accumulatedRendered = 0L
        accumulatedDropped = 0L
        videoWidth = streams.selectedVideo?.width ?: 0
        videoHeight = streams.selectedVideo?.height ?: 0

        container.visibility = View.VISIBLE
        onVisibilityChanged(true)
        tvTitle.text = streams.title.ifBlank { "YouTube • ${streams.videoId}" }
        btnSpeed.text = "⚡ ${formatSpeed(currentSpeed)}"
        btnQuality.text = "📺 ${activeVariant?.label ?: "Авто"}"
        btnQuality.visibility = if (streams.videoVariants.size > 1) View.VISIBLE else View.GONE

        ensurePlayer()
        prepareCurrentMedia(startPositionMs)
        updateSurfaceAspectRatio()
        showOsdAndScheduleHide(focusPlay = true)
        mainHandler.removeCallbacks(progressTicker)
        mainHandler.post(progressTicker)
    }

    fun close(notifyFallback: Boolean = false, reason: String? = null): Long {
        val pos = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val vid = activeVideoId
        mainHandler.removeCallbacks(hideOsdRunnable)
        mainHandler.removeCallbacks(hideSeekFlashRunnable)
        mainHandler.removeCallbacks(progressTicker)
        releasePlayer()
        container.visibility = View.GONE
        osdContainer.visibility = View.GONE
        bufferPill.visibility = View.GONE
        seekFlashPill.visibility = View.GONE
        onVisibilityChanged(false)
        if (notifyFallback && vid.isNotBlank()) {
            onFallbackToWeb(vid, pos, reason)
        }
        currentStreams = null
        activeVariant = null
        return pos
    }

    fun onHostPause() {
        player?.pause()
    }

    fun togglePlayPause(): Boolean {
        val p = player ?: return false
        if (p.isPlaying) {
            p.pause()
            btnPlayPause.text = "▶ Пуск"
        } else {
            if (p.playbackState == Player.STATE_ENDED) {
                p.seekTo(0L)
            }
            p.play()
            btnPlayPause.text = "⏸ Пауза"
        }
        refreshUiTick()
        return p.isPlaying
    }

    fun seekBy(deltaMs: Long) {
        val p = player ?: return
        val dur = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        val next = (p.currentPosition + deltaMs).coerceIn(0L, dur)
        p.seekTo(next)
        flashSeek(if (deltaMs >= 0) "⏭ +${deltaMs / 1000}с" else "⏮ ${deltaMs / 1000}с")
        refreshUiTick()
    }

    fun seekToMs(positionMs: Long) {
        val p = player ?: return
        val dur = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        p.seekTo(positionMs.coerceIn(0L, dur))
        refreshUiTick()
    }

    fun cycleSpeed(): Float {
        val idx = speedSteps.indexOfFirst { kotlin.math.abs(it - currentSpeed) < 0.05f }
        val next = speedSteps[(idx + 1) % speedSteps.size]
        setSpeed(next)
        return next
    }

    fun setSpeed(speed: Float) {
        currentSpeed = speed.coerceIn(0.5f, 2.5f)
        player?.playbackParameters = PlaybackParameters(currentSpeed)
        btnSpeed.text = "⚡ ${formatSpeed(currentSpeed)}"
        refreshUiTick()
    }

    fun setVolume(volume: Float) {
        player?.volume = volume.coerceIn(0f, 1f)
    }

    fun switchVariant(variant: YouTubeStreamResolver.VideoVariant) {
        val streams = currentStreams ?: return
        val pos = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        activeVariant = variant
        currentStreams = streams.copy(selectedVideo = variant)
        btnQuality.text = "📺 ${variant.label}"
        snapshotCurrentCounters()
        prepareCurrentMedia(pos)
        refreshUiTick()
    }

    fun selectHeight(targetHeight: Int): Boolean {
        val streams = currentStreams ?: return false
        val picked = YouTubeStreamResolver.chooseBestVariant(streams.videoVariants, targetHeight) ?: return false
        switchVariant(picked)
        return true
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (!isVisible) return false
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) {
            if (isOsdVisible) osdContainer.visibility = View.GONE else showOsdAndScheduleHide(focusPlay = true)
            return true
        }
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            code == KeyEvent.KEYCODE_MEDIA_PLAY ||
            code == KeyEvent.KEYCODE_MEDIA_PAUSE
        ) {
            if (event.action == KeyEvent.ACTION_UP) {
                when (code) {
                    KeyEvent.KEYCODE_MEDIA_PLAY -> player?.play()
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> player?.pause()
                    else -> togglePlayPause()
                }
                showOsdAndScheduleHide(focusPlay = false)
            }
            return true
        }
        if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || code == KeyEvent.KEYCODE_MEDIA_REWIND) {
            if (event.action == KeyEvent.ACTION_UP) {
                seekBy(if (code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) 10_000L else -10_000L)
            }
            return true
        }
        if (!isOsdVisible) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> {
                        seekBy(-10_000L)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        seekBy(10_000L)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        showOsdAndScheduleHide(focusPlay = true)
                        return true
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE -> {
                        togglePlayPause()
                        showOsdAndScheduleHide(focusPlay = true)
                        return true
                    }
                }
            }
            if (code == KeyEvent.KEYCODE_DPAD_LEFT ||
                code == KeyEvent.KEYCODE_DPAD_RIGHT ||
                code == KeyEvent.KEYCODE_DPAD_UP ||
                code == KeyEvent.KEYCODE_DPAD_DOWN ||
                code == KeyEvent.KEYCODE_DPAD_CENTER ||
                code == KeyEvent.KEYCODE_ENTER
            ) return true
            return false
        }

        // OSD is visible: keep D-Pad focus inside OSD and reset hide timer
        scheduleOsdAutoHide()
        if (code == KeyEvent.KEYCODE_DPAD_UP ||
            code == KeyEvent.KEYCODE_DPAD_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_LEFT ||
            code == KeyEvent.KEYCODE_DPAD_RIGHT
        ) {
            val focused = osdContainer.findFocus()
            if (focused === seekBar && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    seekBy(if (code == KeyEvent.KEYCODE_DPAD_RIGHT) 10_000L else -10_000L)
                }
                return true
            }
            return false
        }
        return false
    }

    fun getTelemetrySnapshot(): TelemetrySnapshot {
        val counters = player?.videoDecoderCounters
        val renderedNow = (counters?.renderedOutputBufferCount ?: 0).toLong()
        val droppedNow = ((counters?.droppedBufferCount ?: 0) + (counters?.droppedToKeyframeCount ?: 0)).toLong()
        val total = accumulatedRendered + renderedNow + accumulatedDropped + droppedNow
        val dropped = accumulatedDropped + droppedNow
        val v = activeVariant
        val fpsSuffix = if (v != null && v.fps > 0) "@${v.fps}" else ""
        val resStr = if (videoWidth > 0 && videoHeight > 0) {
            "${videoWidth}x${videoHeight}$fpsSuffix"
        } else if (v != null && v.width > 0 && v.height > 0) {
            "${v.width}x${v.height}$fpsSuffix"
        } else ""
        val p = player
        val stateLabel = when (p?.playbackState) {
            Player.STATE_BUFFERING -> "buffering"
            Player.STATE_READY -> if (p.isPlaying) "playing" else "paused"
            Player.STATE_ENDED -> "ended"
            else -> "idle"
        }
        return TelemetrySnapshot(
            active = isVisible,
            videoId = activeVideoId,
            title = tvTitle.text?.toString().orEmpty(),
            resolution = resStr,
            codec = if (v?.isAvc == true) "avc1" else v?.mimeType?.substringBefore(';').orEmpty(),
            decoderName = currentDecoderName,
            totalFrames = total,
            droppedFrames = dropped,
            speed = currentSpeed,
            positionMs = p?.currentPosition?.coerceAtLeast(0L) ?: 0L,
            durationMs = p?.duration?.takeIf { it > 0L } ?: 0L,
            state = stateLabel,
            paused = !(p?.isPlaying ?: false)
        )
    }

    private fun ensurePlayer() {
        if (player != null) return
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(10_000, 45_000, 1_500, 3_000)
            .build()
        val exo = ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            .build()

        exo.setVideoSurfaceView(surfaceView)
        exo.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        bufferText.text = "Буферизация потока…"
                        bufferSpinner.visibility = View.VISIBLE
                        bufferPill.visibility = View.VISIBLE
                    }
                    Player.STATE_READY -> {
                        bufferPill.visibility = View.GONE
                        scheduleOsdAutoHide()
                    }
                    Player.STATE_ENDED -> {
                        bufferPill.visibility = View.GONE
                        btnPlayPause.text = "↻ Повтор"
                        showOsdAndScheduleHide(focusPlay = true)
                    }
                    else -> {}
                }
                refreshUiTick()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                btnPlayPause.text = if (isPlaying) "⏸ Пауза" else "▶ Пуск"
                if (isPlaying) scheduleOsdAutoHide() else mainHandler.removeCallbacks(hideOsdRunnable)
                refreshUiTick()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoWidth = videoSize.width
                    videoHeight = videoSize.height
                    updateSurfaceAspectRatio()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                TelemetryLogBuffer.record(
                    "EXO",
                    "Playback error (${error.errorCodeName}): ${error.message}",
                    isError = true
                )
                if (!fallbackInvokedForCurrent) {
                    fallbackInvokedForCurrent = true
                    close(notifyFallback = true, reason = error.errorCodeName)
                }
            }
        })

        exo.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long
            ) {
                currentDecoderName = decoderName
                TelemetryLogBuffer.record("EXO", "Hardware decoder: $decoderName")
            }

            override fun onDroppedVideoFrames(
                eventTime: AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long
            ) {
                if (droppedFrames > 0) {
                    TelemetryLogBuffer.record("EXO", "Dropped $droppedFrames frames over ${elapsedMs}ms")
                }
            }
        })

        player = exo
    }

    private fun prepareCurrentMedia(startPositionMs: Long) {
        val exo = player ?: return
        val streams = currentStreams ?: return
        val multiThread = AppPrefs(context).multiThreadVideoEnabled
        val chunkedFactory = VideoCacheManager.buildDataSourceFactory(
            context = context,
            httpClient = httpClient,
            userAgent = YouTubeStreamResolver.IOS_USER_AGENT,
            multiThread = multiThread
        )
        val hlsHttpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(YouTubeStreamResolver.IOS_USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(15_000)

        val video = activeVariant
        val audio = streams.audio
        val hls = streams.hlsManifestUrl
        val prog = streams.progressiveUrl

        val mediaSource = when {
            video != null && audio != null -> {
                val videoSrc = ProgressiveMediaSource.Factory(chunkedFactory)
                    .createMediaSource(MediaItem.fromUri(video.url))
                val audioSrc = ProgressiveMediaSource.Factory(chunkedFactory)
                    .createMediaSource(MediaItem.fromUri(audio.url))
                MergingMediaSource(true, true, videoSrc, audioSrc)
            }
            !hls.isNullOrBlank() -> {
                HlsMediaSource.Factory(hlsHttpFactory)
                    .createMediaSource(MediaItem.fromUri(hls))
            }
            !prog.isNullOrBlank() -> {
                ProgressiveMediaSource.Factory(chunkedFactory)
                    .createMediaSource(MediaItem.fromUri(prog))
            }
            else -> {
                if (!fallbackInvokedForCurrent) {
                    fallbackInvokedForCurrent = true
                    close(notifyFallback = true, reason = "no_direct_stream")
                }
                return
            }
        }

        exo.playbackParameters = PlaybackParameters(currentSpeed)
        exo.setMediaSource(mediaSource)
        if (startPositionMs > 0L) {
            exo.seekTo(startPositionMs)
        }
        exo.prepare()
        exo.playWhenReady = true
        TelemetryLogBuffer.record(
            "EXO",
            "Start ${streams.videoId} (${video?.label ?: if (!hls.isNullOrBlank()) "HLS" else "Prog"}) pos=${startPositionMs}ms"
        )
    }

    private fun snapshotCurrentCounters() {
        val counters = player?.videoDecoderCounters ?: return
        accumulatedRendered += counters.renderedOutputBufferCount
        accumulatedDropped += (counters.droppedBufferCount + counters.droppedToKeyframeCount)
    }

    private fun releasePlayer() {
        val exo = player ?: return
        snapshotCurrentCounters()
        exo.stop()
        exo.clearVideoSurfaceView(surfaceView)
        exo.release()
        player = null
        currentDecoderName = ""
    }

    private fun updateSurfaceAspectRatio() {
        val frameW = surfaceFrame.width
        val frameH = surfaceFrame.height
        if (frameW <= 0 || frameH <= 0) return
        val vw = if (videoWidth > 0) videoWidth else 16
        val vh = if (videoHeight > 0) videoHeight else 9
        val videoAspect = vw.toFloat() / vh.toFloat()
        val frameAspect = frameW.toFloat() / frameH.toFloat()
        val targetW: Int
        val targetH: Int
        if (frameAspect > videoAspect) {
            targetH = frameH
            targetW = (frameH * videoAspect).toInt().coerceAtLeast(1)
        } else {
            targetW = frameW
            targetH = (frameW / videoAspect).toInt().coerceAtLeast(1)
        }
        val lp = surfaceView.layoutParams as? FrameLayout.LayoutParams
            ?: FrameLayout.LayoutParams(targetW, targetH, Gravity.CENTER)
        if (lp.width != targetW || lp.height != targetH) {
            lp.width = targetW
            lp.height = targetH
            lp.gravity = Gravity.CENTER
            surfaceView.layoutParams = lp
        }
    }

    fun showOsdAndScheduleHide(focusPlay: Boolean) {
        osdContainer.visibility = View.VISIBLE
        refreshUiTick()
        if (focusPlay) {
            btnPlayPause.requestFocus()
        }
        scheduleOsdAutoHide()
    }

    private fun scheduleOsdAutoHide() {
        mainHandler.removeCallbacks(hideOsdRunnable)
        if (player?.isPlaying == true && !isUserScrubbing) {
            mainHandler.postDelayed(hideOsdRunnable, 4_000L)
        }
    }

    private fun flashSeek(text: String) {
        seekFlashPill.text = text
        seekFlashPill.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideSeekFlashRunnable)
        mainHandler.postDelayed(hideSeekFlashRunnable, 1_100L)
    }

    private fun refreshUiTick() {
        val snap = getTelemetrySnapshot()
        val pos = snap.positionMs
        val dur = snap.durationMs
        tvTime.text = if (dur > 0L) "${formatMs(pos)} / ${formatMs(dur)}" else formatMs(pos)
        if (!isUserScrubbing && dur > 0L) {
            seekBar.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
        }
        val resPart = snap.resolution.ifBlank { "HD" }
        val codecPart = when {
            snap.decoderName.isNotBlank() -> snap.decoderName.substringAfterLast('.').uppercase(Locale.US)
            snap.codec.isNotBlank() -> snap.codec.uppercase(Locale.US)
            else -> "HW"
        }
        tvStats.text = "SurfaceView · $resPart · $codecPart · Потери: ${snap.droppedFrames}/${snap.totalFrames}"
    }

    private fun formatSpeed(rate: Float): String {
        if (rate % 1f == 0f) return "${rate.toInt()}x"
        val num = String.format(Locale.US, "%.2f", rate).trimEnd('0').trimEnd('.')
        return "${num}x"
    }

    private fun formatMs(ms: Long): String {
        val secTotal = (ms / 1000L).coerceAtLeast(0L)
        val h = secTotal / 3600L
        val m = (secTotal % 3600L) / 60L
        val s = secTotal % 60L
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }
}
