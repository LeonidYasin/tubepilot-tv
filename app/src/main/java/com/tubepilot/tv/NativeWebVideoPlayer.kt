package com.tubepilot.tv

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Kotlin-first controller for video playback where an isolated, non-focusable [WebView]
 * serves strictly as a YouTube `<video>` engine (`m.youtube.com/watch` with non-player DOM hidden),
 * while all D-Pad navigation, SeekBar, Play/Pause, ±10s, Speed, Quality, `✨ Суть`, and TTS dubbing
 * are pure native Kotlin UI widgets.
 */
class NativeWebVideoPlayer(
    private val webView: WebView,
    private val controlsBar: View,
    private val btnPlayPause: Button,
    private val btnRewind: Button,
    private val btnForward: Button,
    private val seekBar: SeekBar,
    private val tvTime: TextView,
    private val tvSeekFlash: TextView,
    private val btnSpeed: Button,
    private val btnQuality: Button,
    private val btnFullscreen: Button,
    private val isTvDevice: Boolean,
    private val onStateTelemetry: (videoId: String, posMs: Long, durMs: Long, playing: Boolean, rate: Float) -> Unit,
    private val onFullscreenToggleRequested: (Boolean) -> Unit,
    private val onRequestQualityPicker: (List<String>, String, (String) -> Unit) -> Unit,
    private val onPlaybackEnded: () -> Unit,
    private val btnSound: Button? = null,
    private val btnCaptions: Button? = null,
    private val isOverlayBlocking: () -> Boolean = { false },
    private val isFullscreenUiActive: () -> Boolean = { true },
    private val onPlaybackActive: (videoId: String) -> Unit = {},
    private val tvBufferInfo: TextView? = null,
    private val bufferPill: View? = null,
    private val tvBufferPillText: TextView? = null,
    private val preloadSecondsProvider: () -> Int = { 0 },
    private val tvBufferSideInfo: TextView? = null,
    private val bufferInfoModeProvider: () -> String = { "bar" },
    private val onScrubPosition: (posMs: Long, durMs: Long) -> Unit = { _, _ -> },
    private val onPlayerErrorDetected: (status: String, reason: String, isLoginBotCheck: Boolean) -> Unit = { _, _, _ -> }
) {
    interface ExternalPlaybackBackend {
        fun togglePlayPause()
        fun pause()
        fun seekByMs(deltaMs: Long)
        fun seekToMs(targetMs: Long)
        fun setSpeed(rate: Float)
        fun setQuality(quality: String)
        fun setMutedOrVolume(muted: Boolean, volume: Float)
        fun stopAndDetach()
    }

    var externalBackend: ExternalPlaybackBackend? = null

    data class CaptionTrack(
        val languageCode: String,
        val languageName: String
    )

    data class AudioTrackOption(
        val index: Int,
        val displayName: String,
        val isActive: Boolean
    )

    data class SubtitleStyleSpec(
        val position: String = "bottom",
        val scalePercent: Int = 110,
        val textColorKey: String = "white",
        val fontKey: String = "sans",
        val bgKey: String = "shadow"
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val speeds = floatArrayOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

    var activeVideoId: String = ""
        private set
    var isPlaying: Boolean = false
        private set
    var isFullscreen: Boolean = false
        private set
    var currentPositionMs: Long = 0L
        private set
    var currentDurationMs: Long = 0L
        private set
    var currentRate: Float = 1.0f
        private set
    var currentQuality: String = "auto"
        private set
    var actualVideoWidth: Int = 0
        private set
    var actualVideoHeight: Int = 0
        private set
    var captionsEnabled: Boolean = false
        private set
    var domCaptionsVisible: Boolean = false
        private set
    var domCaptionsLatched: Boolean = false
        private set
    var preferNativeOverlayCaptions: Boolean = false
        private set
    private var captionsEnabledAtMs: Long = 0L
    var activeCaptionLang: String = ""
        private set
    var captionScalePercent: Int = 110
        private set
    var subtitleStyle: SubtitleStyleSpec = SubtitleStyleSpec()
        private set
    var availableCaptionTracks: List<CaptionTrack> = emptyList()
        private set
    var availableAudioTracks: List<AudioTrackOption> = emptyList()
        private set
    var activeAudioTrackName: String = ""
        private set
    var voiceBoostEnabled: Boolean = false
        private set
    var voiceBoostState: Int = 1
        private set
    var stableVolumeEnabled: Boolean = true
        private set
    var drcState: Int = 1
        private set
    var hasDrcTrack: Boolean = false
        private set
    var actualAudioBoostDb: Float = 0f
        private set
    var videoRelLoudnessDb: Float = 0f
        private set
    var audioDspActive: Boolean = false
        private set
    var isLooping: Boolean = false
        private set
    var bufferedPositionMs: Long = 0L
        private set
    var bufferAheadMs: Long = 0L
        private set
    var downloadSpeedKbps: Long = 0L
        private set
    var droppedFrames: Long = 0L
        private set
    var totalFrames: Long = 0L
        private set
    var isBuffering: Boolean = false
        private set
    var prebufferHolding: Boolean = false
        private set
    private var onCaptionsChangedListener: ((enabled: Boolean, langCode: String) -> Unit)? = null
    private var availableQualities: List<String> = emptyList()
    private var userScrubbing = false
    private var pendingVolume: Float = 1.0f
    private var userExplicitMute: Boolean = false
    private var userExplicitPause: Boolean = false
    private var lastAutoPlayAttemptMs: Long = 0L
    private var userPlayKickUntilMs: Long = 0L
    private var pollTickCount: Int = 0
    private var endedNotifiedForVideoId: String = ""
    private var initialPrebufferDone: Boolean = false
    private var prebufferStartMs: Long = 0L
    private var lastBufferAdvanceCheckMs: Long = 0L
    private var lastBufferedValueAtHoldMs: Long = 0L
    private var sideDockOpen: Boolean = false
    private var scrubStreakCount: Int = 0
    private var lastScrubKeyTimeMs: Long = 0L
    private var pendingScrubTargetMs: Long = -1L
    private var lastReportedErrorSig: String = ""
    private val audioCaptureSeq = AtomicInteger(0)

    private class PendingAudioCapture(
        val outFile: File,
        val deferred: CompletableDeferred<Result<File>>,
        val buf: ByteArrayOutputStream = ByteArrayOutputStream(),
        var nextPart: Int = 0
    )

    private val pendingAudioCaptures = ConcurrentHashMap<String, PendingAudioCapture>()

    private val commitScrubRunnable = Runnable {
        val target = pendingScrubTargetMs
        pendingScrubTargetMs = -1L
        scrubStreakCount = 0
        if (target >= 0L) {
            userScrubbing = false
            seekToMs(target)
        }
    }

    private val hideFlashRunnable = Runnable { tvSeekFlash.visibility = View.GONE }
    private val hideControlsRunnable = Runnable {
        if (isFullscreen && isFullscreenUiActive() && isPlaying) {
            controlsBar.visibility = View.GONE
            if (captionsEnabled) updateCaptionStyleCssOnly()
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (activeVideoId.isNotBlank() && webView.visibility == View.VISIBLE) {
                syncPlaybackMetricsFromJs()
                val nextDelay = when {
                    isBuffering || prebufferHolding || (!isPlaying && currentPositionMs < 3_000L) -> 420L
                    captionsEnabled && preferNativeOverlayCaptions -> 240L
                    else -> 650L
                }
                mainHandler.postDelayed(this, nextDelay)
            }
        }
    }

    init {
        configureIsolatedWebView()
        bindControls()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureIsolatedWebView() {
        webView.isFocusable = false
        webView.isFocusableInTouchMode = false
        webView.isClickable = false
        webView.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        webView.setLayerType(View.LAYER_TYPE_NONE, null)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString =
                "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        webView.addJavascriptInterface(PlayerJsBridge(), "TubePilotPlayerBridge")

        webView.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): Bitmap =
                Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString().orEmpty()
                return !u.contains("youtube.com") && !u.contains("googlevideo.com")
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val u = request?.url?.toString().orEmpty()
                if (AdTrackBlocker.shouldBlockUrl(u)) {
                    AdTrackBlocker.incrementBlocked()
                    val mime = if (AdTrackBlocker.isJavaScriptUrl(u)) "application/javascript" else "text/plain"
                    val origin = request?.requestHeaders?.get("Origin")
                        ?.takeIf { it.isNotBlank() }
                        ?: "https://m.youtube.com"
                    return WebResourceResponse(
                        mime,
                        "utf-8",
                        204,
                        "No Content",
                        mapOf(
                            "Access-Control-Allow-Origin" to origin,
                            "Access-Control-Allow-Credentials" to "true",
                            "Vary" to "Origin"
                        ),
                        ByteArrayInputStream(ByteArray(0))
                    )
                }
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                injectVideoOnlyIsolationJs()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                injectVideoOnlyIsolationJs()
                applyVolumeImmediate(pendingVolume)
                applyAudioPreferencesToPlayer()
                applyCaptionsCssAndTrack()
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                injectVideoOnlyIsolationJs()
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true && activeVideoId.isNotBlank()) {
                    val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) error?.errorCode ?: -1 else -1
                    val desc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) error?.description?.toString().orEmpty() else ""
                    reportWebError("NET_$code", desc.ifBlank { "Ошибка сети при загрузке видео ($code)" }, false)
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                if (request?.isForMainFrame == true && activeVideoId.isNotBlank()) {
                    val st = errorResponse?.statusCode ?: 0
                    if (st >= 400) {
                        reportWebError("HTTP_$st", "YouTube вернул HTTP $st (${errorResponse?.reasonPhrase.orEmpty()})", st == 429 || st == 403)
                    }
                }
            }
        }
    }

    private fun reportWebError(status: String, reason: String, isLoginBotCheck: Boolean) {
        val sig = "$activeVideoId|$status|$reason"
        val cleanReason = reason.trim().ifBlank { status }
        tvBufferInfo?.text = "⚠ Ошибка YouTube ($status): $cleanReason"
        tvBufferSideInfo?.text = "⚠ $status"
        refreshBufferInfoDisplay()
        if (lastReportedErrorSig != sig) {
            lastReportedErrorSig = sig
            TelemetryLogBuffer.record("PLAYER_ERR", "vid=$activeVideoId status=$status reason=$cleanReason", isError = true)
            onPlayerErrorDetected(status, cleanReason, isLoginBotCheck)
        }
    }

    private fun bindControls() {
        btnPlayPause.setOnClickListener { showControlsAndScheduleHide(); togglePlayPause() }
        btnRewind.setOnClickListener { showControlsAndScheduleHide(); seekByMs(-10_000L) }
        btnForward.setOnClickListener { showControlsAndScheduleHide(); seekByMs(10_000L) }
        btnSound?.setOnClickListener { showControlsAndScheduleHide(); toggleMute() }
        btnCaptions?.setOnClickListener { showControlsAndScheduleHide(); toggleCaptions() }
        btnSpeed.setOnClickListener { showControlsAndScheduleHide(); cycleSpeed() }
        btnQuality.setOnClickListener {
            showControlsAndScheduleHide()
            onRequestQualityPicker(availableQualities, currentQuality) { picked ->
                setQuality(picked)
            }
        }
        btnFullscreen.setOnClickListener {
            setFullscreen(!isFullscreen)
        }
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && currentDurationMs > 0L) {
                    val target = (currentDurationMs * progress) / 1000L
                    tvTime.text = "${formatMs(target)} / ${formatMs(currentDurationMs)}"
                    onScrubPosition(target, currentDurationMs)
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                userScrubbing = true
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                userScrubbing = false
                if (currentDurationMs > 0L) {
                    val target = (currentDurationMs * (sb?.progress ?: 0)) / 1000L
                    seekToMs(target)
                }
            }
        })
        seekBar.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus && pendingScrubTargetMs >= 0L) {
                mainHandler.removeCallbacks(commitScrubRunnable)
                commitScrubRunnable.run()
            }
        }
        seekBar.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> handleAdaptiveSeekKey(-1)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> handleAdaptiveSeekKey(1)
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                        togglePlayPause()
                        true
                    }
                    else -> false
                }
            } else {
                false
            }
        }
    }

    fun prepareExternalVideo(videoId: String, startSeconds: Long = 0L) {
        val clean = videoId.trim()
        if (clean.isBlank()) return
        mainHandler.removeCallbacks(pollRunnable)
        webView.evaluateJavascript(
            "(function(){try{var v=document.querySelector('video');if(v){v.pause();v.removeAttribute('src');v.load();}}catch(_){}})()",
            null
        )
        webView.loadUrl("about:blank")
        webView.visibility = View.GONE
        activeVideoId = clean
        isPlaying = false
        captionsEnabled = false
        domCaptionsVisible = false
        domCaptionsLatched = false
        preferNativeOverlayCaptions = false
        captionsEnabledAtMs = 0L
        activeCaptionLang = ""
        availableCaptionTracks = emptyList()
        availableAudioTracks = emptyList()
        activeAudioTrackName = ""
        isLooping = false
        isFullscreen = false
        mainHandler.removeCallbacks(hideControlsRunnable)
        controlsBar.visibility = View.VISIBLE
        btnFullscreen.text = "⛶ Экран"
        endedNotifiedForVideoId = ""
        currentPositionMs = startSeconds * 1000L
        currentDurationMs = 0L
        availableQualities = emptyList()
        currentQuality = "auto"
        actualVideoWidth = 0
        actualVideoHeight = 0
        actualAudioBoostDb = 0f
        videoRelLoudnessDb = 0f
        audioDspActive = false
        pendingScrubTargetMs = -1L
        scrubStreakCount = 0
        lastReportedErrorSig = ""
        userScrubbing = false
        mainHandler.removeCallbacks(commitScrubRunnable)
        btnQuality.text = "📺 1080p*"
        btnCaptions?.text = "💬 Субт"
        btnPlayPause.text = "⏸ Пауза"
        updateSoundButtonUi(muted = userExplicitMute || pendingVolume <= 0.01f)
        tvTime.text = "00:00 / --:--"
        seekBar.progress = 0
        seekBar.secondaryProgress = 0
        bufferedPositionMs = 0L
        bufferAheadMs = 0L
        downloadSpeedKbps = 0L
        droppedFrames = 0L
        totalFrames = 0L
        isBuffering = true
        prebufferHolding = false
        userExplicitPause = false
        tvBufferInfo?.text = "⚡ Media3 1080p · Буферизация..."
        tvBufferSideInfo?.text = "⚡ Media3"
        refreshBufferInfoDisplay()
        bufferPill?.visibility = View.GONE
    }

    fun pushExternalMetrics(
        videoId: String,
        posMs: Long,
        durMs: Long,
        bufferedMs: Long,
        playing: Boolean,
        buffering: Boolean,
        vw: Int,
        vh: Int,
        rate: Float,
        speedKbps: Long,
        totalF: Long,
        droppedF: Long,
        qualities: List<String>,
        curQuality: String,
        muted: Boolean,
        ended: Boolean
    ) {
        if (videoId.isBlank() || activeVideoId != videoId) return
        if (playing) {
            if (endedNotifiedForVideoId == activeVideoId) endedNotifiedForVideoId = ""
            onPlaybackActive(activeVideoId)
        }
        val clampedBuf = if (durMs > 0L) bufferedMs.coerceIn(posMs, durMs) else bufferedMs.coerceAtLeast(posMs)
        currentPositionMs = posMs
        currentDurationMs = durMs
        bufferedPositionMs = clampedBuf
        bufferAheadMs = (clampedBuf - posMs).coerceAtLeast(0L)
        if (speedKbps > 0L) downloadSpeedKbps = speedKbps
        if (droppedF >= 0L) droppedFrames = droppedF
        if (totalF >= 0L) totalFrames = totalF
        isBuffering = buffering
        isPlaying = playing
        currentRate = rate
        if (vw > 0 && vh > 0) {
            actualVideoWidth = vw
            actualVideoHeight = vh
        }
        if (qualities.isNotEmpty()) availableQualities = qualities
        if (curQuality.isNotBlank()) currentQuality = curQuality
        btnSpeed.text = String.format(Locale.US, "⚡ %.2gx", currentRate).replace(".00x", "x")
        renderMetricsToUi(
            posMs = posMs,
            durMs = durMs,
            clampedBufEndMs = clampedBuf,
            playing = playing,
            jsBuffering = buffering,
            muted = muted,
            rate = rate,
            wasEnded = ended && !isLooping && durMs > 0L && posMs >= durMs - 800L
        )
    }

    fun loadVideo(videoId: String, startSeconds: Long = 0L) {
        externalBackend?.stopAndDetach()
        externalBackend = null
        webView.visibility = View.VISIBLE
        val clean = videoId.trim()
        if (clean.isBlank()) return
        activeVideoId = clean
        isPlaying = false
        userExplicitMute = false
        captionsEnabled = false
        domCaptionsVisible = false
        domCaptionsLatched = false
        preferNativeOverlayCaptions = false
        captionsEnabledAtMs = 0L
        domCaptionsVisible = false
        activeCaptionLang = ""
        availableCaptionTracks = emptyList()
        availableAudioTracks = emptyList()
        activeAudioTrackName = ""
        isLooping = false
        isFullscreen = false
        mainHandler.removeCallbacks(hideControlsRunnable)
        controlsBar.visibility = View.VISIBLE
        btnFullscreen.text = "⛶ Экран"
        endedNotifiedForVideoId = ""
        currentPositionMs = startSeconds * 1000L
        currentDurationMs = 0L
        availableQualities = emptyList()
        currentQuality = "auto"
        actualVideoWidth = 0
        actualVideoHeight = 0
        actualAudioBoostDb = 0f
        videoRelLoudnessDb = 0f
        audioDspActive = false
        pendingScrubTargetMs = -1L
        scrubStreakCount = 0
        lastReportedErrorSig = ""
        userScrubbing = false
        mainHandler.removeCallbacks(commitScrubRunnable)
        btnQuality.text = "📺 Авто"
        btnCaptions?.text = "💬 Субт"
        btnPlayPause.text = "⏸ Пауза"
        updateSoundButtonUi(muted = false)
        tvTime.text = "00:00 / --:--"
        seekBar.progress = 0
        seekBar.secondaryProgress = 0
        bufferedPositionMs = 0L
        bufferAheadMs = 0L
        downloadSpeedKbps = 0L
        droppedFrames = 0L
        totalFrames = 0L
        isBuffering = false
        prebufferHolding = false
        userExplicitPause = false
        initialPrebufferDone = false
        prebufferStartMs = 0L
        lastBufferAdvanceCheckMs = 0L
        lastBufferedValueAtHoldMs = 0L
        tvBufferInfo?.text = "📥 Буфер -- · ↓ -- · Цель: ${formatPreloadLabel(preloadSecondsProvider())}"
        tvBufferSideInfo?.text = "📥 Буфер --"
        refreshBufferInfoDisplay()
        bufferPill?.visibility = View.GONE
        lastAutoPlayAttemptMs = System.currentTimeMillis()
        userPlayKickUntilMs = 0L
        pollTickCount = 0

        val tParam = if (startSeconds > 0L) "&t=${startSeconds}s" else ""
        webView.onResume()
        // Stop and detach previous <video> synchronously before navigating so an in-flight poll
        // or stale ended event from the previous page cannot re-open end-screen on the new video.
        webView.evaluateJavascript(
            "(function(){try{var v=document.querySelector('video');if(v){v.pause();v.removeAttribute('src');v.load();}}catch(_){}})()",
            null
        )
        webView.loadUrl("https://m.youtube.com/watch?v=$clean$tParam")
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.postDelayed(pollRunnable, 450L)
    }

    fun pauseAndStop() {
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.removeCallbacks(hideFlashRunnable)
        mainHandler.removeCallbacks(hideControlsRunnable)
        mainHandler.removeCallbacks(commitScrubRunnable)
        pendingScrubTargetMs = -1L
        scrubStreakCount = 0
        lastReportedErrorSig = ""
        userScrubbing = false
        activeVideoId = ""
        isPlaying = false
        isBuffering = false
        prebufferHolding = false
        userPlayKickUntilMs = 0L
        bufferPill?.visibility = View.GONE
        tvBufferSideInfo?.visibility = View.GONE
        externalBackend?.stopAndDetach()
        externalBackend = null
        webView.visibility = View.VISIBLE
        webView.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){v.pause();v.src='';}})()", null)
        webView.loadUrl("about:blank")
    }

    fun setSideDockOpen(open: Boolean) {
        if (sideDockOpen != open) {
            sideDockOpen = open
            refreshBufferInfoDisplay()
        }
    }

    fun refreshBufferInfoDisplay() {
        val mode = bufferInfoModeProvider()
        val showBar = (mode == "bar")
        val showRight = (mode == "right") && !isFullscreen && !sideDockOpen
        tvBufferInfo?.visibility = if (showBar) View.VISIBLE else View.GONE
        tvBufferSideInfo?.visibility = if (showRight) View.VISIBLE else View.GONE
    }

    private fun handleAdaptiveSeekKey(direction: Int): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastScrubKeyTimeMs <= 450L) {
            scrubStreakCount = (scrubStreakCount + 1).coerceAtMost(30)
        } else {
            scrubStreakCount = 1
        }
        lastScrubKeyTimeMs = now
        val stepMs = computeAdaptiveSeekStepMs(scrubStreakCount, currentDurationMs)
        val basePos = if (pendingScrubTargetMs >= 0L) pendingScrubTargetMs else currentPositionMs
        val dur = currentDurationMs
        val rawTarget = basePos + direction * stepMs
        val target = if (dur > 0L) rawTarget.coerceIn(0L, dur) else rawTarget.coerceAtLeast(0L)
        pendingScrubTargetMs = target
        userScrubbing = true
        if (dur > 0L) {
            seekBar.progress = ((target * 1000L) / dur).toInt().coerceIn(0, 1000)
            tvTime.text = "${formatMs(target)} / ${formatMs(dur)}"
        }
        onScrubPosition(target, dur)
        val stepSign = if (direction >= 0) "+${stepMs / 1000L}с" else "-${stepMs / 1000L}с"
        showSeekFlash("$stepSign → ${formatMs(target)}")
        mainHandler.removeCallbacks(commitScrubRunnable)
        mainHandler.postDelayed(commitScrubRunnable, 160L)
        return true
    }

    fun showControlsAndScheduleHide() {
        controlsBar.visibility = View.VISIBLE
        if (captionsEnabled) updateCaptionStyleCssOnly()
        mainHandler.removeCallbacks(hideControlsRunnable)
        if (isFullscreen && isPlaying) {
            mainHandler.postDelayed(hideControlsRunnable, 3_800L)
        }
    }

    fun hideControlsInFullscreen() {
        if (isFullscreen) {
            mainHandler.removeCallbacks(hideControlsRunnable)
            controlsBar.visibility = View.GONE
            if (captionsEnabled) updateCaptionStyleCssOnly()
        }
    }

    private fun playActiveVideoJs(wantMuted: Boolean): String {
        val mutedFlag = if (wantMuted) "true" else "false"
        return """
            var v = document.querySelector('video');
            var p = document.getElementById('movie_player');
            if (window.__tpAudioCtx && window.__tpAudioCtx.state === 'suspended' && window.__tpAudioCtx.resume) {
              try { window.__tpAudioCtx.resume(); } catch(_) {}
            }
            if (v) {
              // Avoid clicking generic Play/Pause buttons when movie_player.playVideo() exists (double toggle causes pause loop!)
              if (p && p.playVideo) {
                try { p.playVideo(); } catch(_) {}
              } else {
                var lp = document.querySelector('.ytp-large-play-button');
                if (lp) { try { lp.click(); } catch(_) {} }
              }
              if (v.paused) {
                v.play().catch(function(e){
                  try {
                    if (window.TubePilotPlayerBridge) {
                      TubePilotPlayerBridge.onEvent('log:playErr ' + (e && e.name ? e.name : 'err') + ': ' + (e && e.message ? e.message : ''));
                    }
                  } catch(_) {}
                  if (!$mutedFlag) {
                    try { v.muted = true; } catch(_) {}
                    v.play().then(function(){ try { v.muted = false; } catch(_) {} }).catch(function(){});
                  }
                });
              }
            }
        """.trimIndent()
    }

    fun notifyContainerResized(resumeIfPaused: Boolean = false) {
        val wantMuted = userExplicitMute || pendingVolume <= 0.01f
        if (resumeIfPaused) {
            userPlayKickUntilMs = System.currentTimeMillis() + 2_500L
        }
        val resumeFlag = if (resumeIfPaused) "true" else "false"
        val playJs = playActiveVideoJs(wantMuted)
        webView.evaluateJavascript(
            """
            (function(){
              try {
                $OUTER_VIEWPORT_GUARD_JS
                var v0 = document.querySelector('video');
                var p0 = document.getElementById('movie_player');
                var st0 = (p0 && p0.getPlayerState) ? p0.getPlayerState() : -1;
                var shouldPlay = $resumeFlag || !!(v0 && !v0.paused && !v0.ended) || st0 === 1 || st0 === 3;
                window.dispatchEvent(new Event('resize'));
                var fitAndPlay = function(){
                  var v = document.querySelector('video');
                  if (!v) return;
                  v.style.left = '0px';
                  v.style.top = '0px';
                  v.style.width = '100%';
                  v.style.height = '100%';
                  v.style.objectFit = 'contain';
                  if (shouldPlay && v.paused && !v.ended) {
                    $playJs
                  }
                };
                fitAndPlay();
                if (shouldPlay) {
                  setTimeout(fitAndPlay, 180);
                  setTimeout(fitAndPlay, 500);
                }
              } catch(_) {}
            })()
            """.trimIndent(),
            null
        )
    }

    fun setFullscreen(full: Boolean) {
        isFullscreen = full
        btnFullscreen.text = if (full) "◫ Выйти" else "⛶ Экран"
        onFullscreenToggleRequested(full)
        refreshBufferInfoDisplay()
        if (full) {
            showControlsAndScheduleHide()
        } else {
            mainHandler.removeCallbacks(hideControlsRunnable)
            controlsBar.visibility = View.VISIBLE
            if (captionsEnabled) updateCaptionStyleCssOnly()
        }
    }

    fun togglePlayPause() {
        externalBackend?.let { ext ->
            val wantPlay = !isPlaying
            userExplicitPause = !wantPlay
            prebufferHolding = false
            ext.togglePlayPause()
            return
        }
        val wantPlay = !isPlaying
        val wantMuted = userExplicitMute || pendingVolume <= 0.01f
        if (wantPlay) {
            userExplicitPause = false
            prebufferHolding = false
            initialPrebufferDone = true
            userPlayKickUntilMs = System.currentTimeMillis() + 3_500L
        } else {
            userExplicitPause = true
            prebufferHolding = false
            userPlayKickUntilMs = 0L
        }
        val playJs = playActiveVideoJs(wantMuted)
        webView.evaluateJavascript(
            """
            (function(){
              var v = document.querySelector('video');
              var p = document.getElementById('movie_player');
              if (!v) return 'no_video';
              var st = (p && p.getPlayerState) ? p.getPlayerState() : -99;
              if (v.paused || v.ended) {
                if (v.ended) { try { v.currentTime = 0; } catch(_) {} }
                $playJs
                return 'play rs=' + v.readyState + ' st=' + st + ' pausedAfter=' + v.paused;
              } else {
                if (p && p.pauseVideo) { try { p.pauseVideo(); } catch(_) {} }
                if (!v.paused) { try { v.pause(); } catch(_) {} }
                return 'pause rs=' + v.readyState + ' st=' + st;
              }
            })()
            """.trimIndent()
        ) { raw ->
            val msg = raw?.trim('"').orEmpty()
            TelemetryLogBuffer.record("PLAYER", "togglePlayPause -> $msg")
            if (msg.startsWith("pause")) {
                userPlayKickUntilMs = 0L
            } else if (msg.startsWith("play")) {
                userPlayKickUntilMs = System.currentTimeMillis() + 3_500L
            }
        }
    }

    fun pause() {
        userExplicitPause = true
        prebufferHolding = false
        userPlayKickUntilMs = 0L
        externalBackend?.let {
            it.pause()
            return
        }
        webView.evaluateJavascript(
            "(function(){var p=document.getElementById('movie_player');if(p&&p.pauseVideo)try{p.pauseVideo();}catch(_){}var v=document.querySelector('video');if(v&&!v.paused)v.pause();})()",
            null
        )
    }

    fun seekByMs(deltaMs: Long) {
        endedNotifiedForVideoId = ""
        val deltaSec = deltaMs / 1000.0
        showSeekFlash(if (deltaMs >= 0) "+${deltaMs / 1000}с" else "${deltaMs / 1000}с")
        externalBackend?.let {
            it.seekByMs(deltaMs)
            return
        }
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(!v)return;var d=isFinite(v.duration)?v.duration:999999;v.currentTime=Math.max(0,Math.min(d,(v.currentTime||0)+($deltaSec)));})()",
            null
        )
    }

    fun seekToMs(targetMs: Long) {
        endedNotifiedForVideoId = ""
        val clamped = if (currentDurationMs > 0L) targetMs.coerceIn(0L, currentDurationMs) else targetMs.coerceAtLeast(0L)
        currentPositionMs = clamped
        externalBackend?.let {
            it.seekToMs(clamped)
            return
        }
        val sec = clamped / 1000.0
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(v){v.currentTime=$sec;if(v.paused)v.play().catch(function(){});}})()",
            null
        )
    }

    fun cycleSpeed(): Float {
        val curIdx = speeds.indexOfFirst { kotlin.math.abs(it - currentRate) < 0.05f }
        val next = speeds[((if (curIdx >= 0) curIdx else 1) + 1) % speeds.size]
        setSpeed(next)
        return next
    }

    fun setSpeed(rate: Float) {
        currentRate = rate.coerceIn(0.5f, 2.5f)
        btnSpeed.text = String.format(Locale.US, "⚡ %.2gx", currentRate).replace(".00x", "x")
        externalBackend?.let {
            it.setSpeed(currentRate)
            return
        }
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(v)v.playbackRate=$currentRate;})()",
            null
        )
    }

    fun setQuality(quality: String) {
        currentQuality = quality.ifBlank { "auto" }
        btnQuality.text = formatQualityButtonLabel(actualVideoWidth, actualVideoHeight, currentQuality)
        externalBackend?.let {
            it.setQuality(currentQuality)
            return
        }
        val q = JSONObject.quote(currentQuality)
        webView.evaluateJavascript(
            "(function(){var p=document.getElementById('movie_player');if(p){if(p.setPlaybackQualityRange)p.setPlaybackQualityRange($q,$q);if(p.setPlaybackQuality)p.setPlaybackQuality($q);}})()",
            null
        )
    }

    fun setVolume(volume: Float) {
        pendingVolume = volume.coerceIn(0f, 1f)
        userExplicitMute = pendingVolume <= 0.01f
        applyVolumeImmediate(pendingVolume)
        updateSoundButtonUi(userExplicitMute)
    }

    fun getVolumePercent(): Int = if (userExplicitMute) 0 else (pendingVolume * 100f).toInt().coerceIn(0, 100)

    fun setVolumePercent(pct: Int) {
        val clamped = pct.coerceIn(0, 100)
        pendingVolume = clamped / 100f
        userExplicitMute = (clamped <= 0)
        applyVolumeImmediate(pendingVolume)
        updateSoundButtonUi(userExplicitMute)
    }

    fun toggleCaptions(): Boolean {
        val next = !captionsEnabled
        val lang = activeCaptionLang.ifBlank {
            availableCaptionTracks.firstOrNull { it.languageCode.startsWith("ru", ignoreCase = true) }?.languageCode
                ?: availableCaptionTracks.firstOrNull()?.languageCode
                ?: "ru"
        }
        setCaptionsEnabled(next, lang)
        return next
    }

    fun setOnCaptionsChangedListener(listener: ((enabled: Boolean, langCode: String) -> Unit)?) {
        onCaptionsChangedListener = listener
    }

    fun setCaptionsEnabled(enabled: Boolean, langCode: String? = null) {
        captionsEnabled = enabled
        domCaptionsVisible = false
        domCaptionsLatched = false
        captionsEnabledAtMs = if (enabled) System.currentTimeMillis() else 0L
        if (!langCode.isNullOrBlank()) {
            activeCaptionLang = langCode.trim()
        }
        btnCaptions?.text = if (captionsEnabled) {
            if (activeCaptionLang.isNotBlank()) "💬 ${activeCaptionLang.uppercase()}✓" else "💬 Субт✓"
        } else {
            "💬 Субт"
        }
        applyCaptionsCssAndTrack()
        onCaptionsChangedListener?.invoke(captionsEnabled, activeCaptionLang)
    }

    fun setPreferNativeOverlayCaptions(prefer: Boolean) {
        if (preferNativeOverlayCaptions != prefer) {
            preferNativeOverlayCaptions = prefer
            updateCaptionStyleCssOnly()
        }
    }

    /**
     * Uses pre-laid-out static native CueSegment blocks whenever loaded so words never slide or
     * jump mid-phrase; if native cues aren't loaded yet, latches YouTube DOM without doubling.
     */
    fun shouldShowNativeSubtitleFallback(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!captionsEnabled) return false
        if (preferNativeOverlayCaptions) return true
        if (domCaptionsVisible || domCaptionsLatched) return false
        return (nowMs - captionsEnabledAtMs) >= 2_500L
    }

    fun setCaptionScalePercent(pct: Int) {
        setSubtitleStyle(subtitleStyle.copy(scalePercent = pct.coerceIn(85, 175)))
    }

    fun setSubtitleStyle(style: SubtitleStyleSpec) {
        subtitleStyle = style.copy(scalePercent = style.scalePercent.coerceIn(85, 175))
        captionScalePercent = subtitleStyle.scalePercent
        if (captionsEnabled) {
            applyCaptionsCssAndTrack()
        } else {
            updateCaptionStyleCssOnly()
        }
    }

    fun setAudioTrack(index: Int) {
        val chosen = availableAudioTracks.getOrNull(index) ?: return
        activeAudioTrackName = chosen.displayName
        availableAudioTracks = availableAudioTracks.mapIndexed { idx, opt -> opt.copy(isActive = idx == index) }
        webView.evaluateJavascript(
            """
            (function(){
              try {
                var p = document.getElementById('movie_player');
                if (p && p.getAvailableAudioTracks && p.setAudioTrack) {
                  var list = p.getAvailableAudioTracks() || [];
                  if (list[$index]) p.setAudioTrack(list[$index]);
                }
              } catch(_) {}
            })()
            """.trimIndent(),
            null
        )
    }

    private fun buildWebAudioDspJs(vb: Boolean, stable: Boolean): String {
        val vbJs = if (vb) "true" else "false"
        val stJs = if (stable) "true" else "false"
        return """
            (function(){
              var res = { dspOn: false, dspGainDb: 0, relLoudDb: 0 };
              try {
                var v = document.querySelector('video');
                var p = document.getElementById('movie_player');
                var vs = (p && p.getVideoStats) ? p.getVideoStats() : null;
                var relDb = (vs && vs.relative_loudness != null) ? Number(vs.relative_loudness) : 0;
                if (!isFinite(relDb)) relDb = 0;
                res.relLoudDb = Math.round(relDb * 10) / 10;
                var wantVb = $vbJs;
                var wantSt = $stJs;
                var gainDb = 0;
                if (wantSt && relDb < -1.0) {
                  gainDb += Math.min(8.5, Math.max(0, -relDb - 0.5));
                } else if (wantSt) {
                  gainDb += 2.0;
                }
                if (wantVb) {
                  gainDb += 3.5;
                }
                gainDb = Math.min(12.0, gainDb);
                res.dspGainDb = Math.round(gainDb * 10) / 10;
                if (!v) return res;
                if (!v.__tpDsp && (wantVb || wantSt)) {
                  var AC = window.AudioContext || window.webkitAudioContext;
                  if (AC) {
                    var ctx = window.__tpAudioCtx || new AC();
                    window.__tpAudioCtx = ctx;
                    var src = ctx.createMediaElementSource(v);
                    var hp = ctx.createBiquadFilter();
                    var mud = ctx.createBiquadFilter();
                    var pres = ctx.createBiquadFilter();
                    var shelf = ctx.createBiquadFilter();
                    var comp = ctx.createDynamicsCompressor();
                    var gain = ctx.createGain();
                    var lim = ctx.createDynamicsCompressor();
                    src.connect(hp); hp.connect(mud); mud.connect(pres); pres.connect(shelf);
                    shelf.connect(comp); comp.connect(gain); gain.connect(lim); lim.connect(ctx.destination);
                    v.__tpDsp = { ctx: ctx, hp: hp, mud: mud, pres: pres, shelf: shelf, comp: comp, gain: gain, lim: lim };
                  }
                }
                var d = v.__tpDsp;
                if (d) {
                  if (d.ctx && d.ctx.state === 'suspended' && !v.paused && d.ctx.resume) {
                    try { d.ctx.resume(); } catch(_) {}
                  }
                  d.hp.type = 'highpass';
                  d.hp.frequency.value = wantVb ? 105 : 15;
                  d.hp.Q.value = 0.7;
                  d.mud.type = 'peaking';
                  d.mud.frequency.value = 250;
                  d.mud.Q.value = 1.2;
                  d.mud.gain.value = wantVb ? -3.0 : 0;
                  d.pres.type = 'peaking';
                  d.pres.frequency.value = 2900;
                  d.pres.Q.value = 1.05;
                  d.pres.gain.value = wantVb ? 5.5 : 0;
                  d.shelf.type = 'highshelf';
                  d.shelf.frequency.value = 6200;
                  d.shelf.gain.value = wantVb ? 2.0 : 0;
                  d.comp.threshold.value = wantSt ? -26 : (wantVb ? -18 : 0);
                  d.comp.knee.value = 14;
                  d.comp.ratio.value = wantSt ? 5.0 : (wantVb ? 2.5 : 1);
                  d.comp.attack.value = 0.005;
                  d.comp.release.value = 0.16;
                  d.gain.gain.value = Math.pow(10, gainDb / 20);
                  d.lim.threshold.value = -1.5;
                  d.lim.knee.value = 2;
                  d.lim.ratio.value = 20;
                  d.lim.attack.value = 0.001;
                  d.lim.release.value = 0.05;
                  res.dspOn = (wantVb || wantSt);
                }
              } catch(_) {}
              return res;
            })()
        """.trimIndent()
    }

    fun setVoiceBoost(enabled: Boolean): Boolean {
        voiceBoostEnabled = enabled
        val pref = if (enabled) 2 else 1
        val dspJs = buildWebAudioDspJs(voiceBoostEnabled, stableVolumeEnabled)
        webView.evaluateJavascript(
            """
            (function(){
              try {
                var p = document.getElementById('movie_player');
                if (p && p.setVoiceBoostUserPreference) {
                  p.setVoiceBoostUserPreference($pref);
                }
                $dspJs;
              } catch(_) {}
            })()
            """.trimIndent(),
            null
        )
        return voiceBoostEnabled
    }

    fun setStableVolume(enabled: Boolean): Boolean {
        stableVolumeEnabled = enabled
        val pref = if (enabled) 1 else 0
        val dspJs = buildWebAudioDspJs(voiceBoostEnabled, stableVolumeEnabled)
        webView.evaluateJavascript(
            """
            (function(){
              try {
                var p = document.getElementById('movie_player');
                if (p && p.setDrcUserPreference) {
                  p.setDrcUserPreference($pref);
                }
                $dspJs;
              } catch(_) {}
            })()
            """.trimIndent(),
            null
        )
        return stableVolumeEnabled
    }

    fun setAutonavEnabled(enabled: Boolean) {
        val st = if (enabled) 2 else 1
        webView.evaluateJavascript(
            """
            (function(){
              try {
                var p = document.getElementById('movie_player');
                if (p) {
                  if (p.setAutonav) p.setAutonav($enabled);
                  if (p.setAutonavState) p.setAutonavState($st);
                }
              } catch(_) {}
            })()
            """.trimIndent(),
            null
        )
    }

    fun toggleLoop(): Boolean {
        isLooping = !isLooping
        val want = isLooping
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(v)v.loop=$want;})()",
            null
        )
        return isLooping
    }

    private fun applyAudioPreferencesToPlayer() {
        val vbPref = if (voiceBoostEnabled) 2 else 1
        val drcPref = if (stableVolumeEnabled) 1 else 0
        val dspJs = buildWebAudioDspJs(voiceBoostEnabled, stableVolumeEnabled)
        webView.evaluateJavascript(
            """
            (function(){
              try {
                var p = document.getElementById('movie_player');
                if (p) {
                  if (p.setDrcUserPreference) p.setDrcUserPreference($drcPref);
                  if (p.setVoiceBoostUserPreference) p.setVoiceBoostUserPreference($vbPref);
                }
                $dspJs;
              } catch(_) {}
            })()
            """.trimIndent(),
            null
        )
    }

    private fun captionCssText(wantOn: Boolean): String = buildDomCaptionCss(
        style = subtitleStyle,
        isFullscreen = isFullscreen,
        controlsVisible = (controlsBar.visibility == View.VISIBLE),
        wantOn = wantOn && !preferNativeOverlayCaptions
    )

    private fun updateCaptionStyleCssOnly() {
        val cssQuoted = JSONObject.quote(captionCssText(captionsEnabled))
        webView.evaluateJavascript(
            "(function(){try{var h=document.head||document.documentElement;if(!h)return;var s=document.getElementById('__tp_captions_css');if(!s){s=document.createElement('style');s.id='__tp_captions_css';h.appendChild(s);}s.textContent=$cssQuoted;}catch(_){}})()",
            null
        )
    }

    private fun applyCaptionsCssAndTrack() {
        val wantOn = captionsEnabled
        val scale = captionScalePercent.coerceIn(85, 180)
        val fontInc = when {
            scale <= 90 -> -1
            scale <= 105 -> 0
            scale <= 125 -> 1
            scale <= 150 -> 2
            else -> 3
        }
        val langQuoted = JSONObject.quote(activeCaptionLang.ifBlank { "ru" })
        val cssQuoted = JSONObject.quote(captionCssText(wantOn))
        webView.evaluateJavascript(
            """
            (function(){
              try {
                window.__tpWantCap = $wantOn;
                window.__tpCapLang = $langQuoted;
                var host = document.head || document.documentElement;
                if (host) {
                  var st = document.getElementById('__tp_captions_css');
                  if (!st) {
                    st = document.createElement('style');
                    st.id = '__tp_captions_css';
                    host.appendChild(st);
                  }
                  st.textContent = $cssQuoted;
                }
                var applyNow = function(attempt){
                  if (window.__tpWantCap !== $wantOn) return;
                  var p = document.getElementById('movie_player');
                  if (!p) return;
                  try {
                    if ($wantOn) {
                      if (p.loadModule) p.loadModule('captions');
                      if (p.updateSubtitlesUserSettings) {
                        p.updateSubtitlesUserSettings({ fontSizeIncrement: $fontInc });
                      }
                      var tl = (p.getOption && p.getOption('captions', 'tracklist')) || [];
                      if ((!tl || tl.length === 0) && attempt < 5) {
                        setTimeout(function(){ applyNow(attempt + 1); }, 350);
                      }
                      var picked = null;
                      for (var i = 0; i < tl.length; i++) {
                        if (tl[i] && tl[i].languageCode === window.__tpCapLang) { picked = tl[i]; break; }
                      }
                      if (!picked && tl.length > 0) {
                        for (var j = 0; j < tl.length; j++) {
                          if (tl[j] && tl[j].languageCode && tl[j].languageCode.indexOf(window.__tpCapLang) === 0) { picked = tl[j]; break; }
                        }
                      }
                      if (!picked && tl.length > 0) picked = tl[0];
                      if (p.setOption) {
                        p.setOption('captions', 'track', picked || { languageCode: window.__tpCapLang });
                      }
                      if (p.isSubtitlesOn && !p.isSubtitlesOn() && p.toggleSubtitlesOn) {
                        p.toggleSubtitlesOn(true);
                      }
                    } else {
                      if (p.setOption) p.setOption('captions', 'track', {});
                      if (p.isSubtitlesOn && p.isSubtitlesOn() && p.toggleSubtitlesOn) {
                        p.toggleSubtitlesOn(false);
                      }
                    }
                  } catch(_) {}
                };
                applyNow(0);
              } catch(_) {}
            })()
            """.trimIndent(),
            null
        )
    }

    fun toggleMute() {
        userExplicitMute = !userExplicitMute
        if (!userExplicitMute && pendingVolume <= 0.01f) {
            pendingVolume = 1.0f
        }
        applyVolumeImmediate(if (userExplicitMute) 0f else pendingVolume)
        updateSoundButtonUi(userExplicitMute)
    }

    fun ensureUnmuted(restoreVolume: Float = 1.0f) {
        userExplicitMute = false
        if (pendingVolume <= 0.01f) {
            pendingVolume = restoreVolume.coerceIn(0.05f, 1f)
        }
        applyVolumeImmediate(pendingVolume)
        updateSoundButtonUi(false)
    }

    private fun updateSoundButtonUi(muted: Boolean) {
        btnSound?.text = if (muted) "🔇 Без зв." else "🔊 Звук"
    }

    private fun applyVolumeImmediate(vol: Float) {
        val wantMuted = userExplicitMute || vol <= 0.01f
        val effectiveVol = if (wantMuted) 0f else vol.coerceIn(0f, 1f)
        externalBackend?.let {
            it.setMutedOrVolume(wantMuted, effectiveVol)
            return
        }
        webView.evaluateJavascript(
            """
            (function(){
              var p = document.getElementById('movie_player');
              var v = document.querySelector('video');
              if (!$wantMuted) {
                var u = document.querySelector('.ytp-unmute, button.ytp-unmute, button[aria-label*="Включить звук" i], button[aria-label*="Unmute" i]');
                if (u) { try { u.click(); } catch(_) {} }
                if (p && p.unMute) { try { p.unMute(); } catch(_) {} }
                if (p && p.setVolume) { try { p.setVolume(Math.round($effectiveVol * 100)); } catch(_) {} }
              } else {
                if (p && p.mute) { try { p.mute(); } catch(_) {} }
              }
              if (v) {
                v.muted = $wantMuted;
                if (!$wantMuted) v.volume = $effectiveVol;
              }
            })()
            """.trimIndent(),
            null
        )
    }

    fun handleKeyWhenPlayerBarFocused(event: KeyEvent): Boolean {
        if (isOverlayBlocking() || !isFullscreen || !isFullscreenUiActive()) return false
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (controlsBar.visibility == View.VISIBLE) {
            showControlsAndScheduleHide()
            return false
        }
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                seekByMs(-10_000L)
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                seekByMs(10_000L)
                true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                togglePlayPause()
                true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                showControlsAndScheduleHide()
                btnPlayPause.post { btnPlayPause.requestFocus() }
                true
            }
            else -> false
        }
    }

    private fun showSeekFlash(label: String) {
        tvSeekFlash.text = label
        tvSeekFlash.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideFlashRunnable)
        mainHandler.postDelayed(hideFlashRunnable, 650L)
    }

    private fun syncPlaybackMetricsFromJs() {
        val expectedId = activeVideoId
        if (expectedId.isBlank()) return
        val tick = pollTickCount++
        val fetchTracks = (tick % 8 == 0) || (availableQualities.isEmpty() && availableCaptionTracks.isEmpty())
        val checkGuard = (tick % 6 == 0)
        val checkCaptionsDom = captionsEnabled || domCaptionsVisible
        val now = System.currentTimeMillis()
        val tryInitialKick = !prebufferHolding && !userExplicitPause && (now - lastAutoPlayAttemptMs < 14_000L)
        val tryUserKick = !prebufferHolding && !userExplicitPause && (now < userPlayKickUntilMs)
        val wantMuted = userExplicitMute || pendingVolume <= 0.01f
        val wantVol = if (wantMuted) 0f else pendingVolume.coerceIn(0f, 1f)
        val kickPlayJs = playActiveVideoJs(wantMuted)
        val dspJs = buildWebAudioDspJs(voiceBoostEnabled, stableVolumeEnabled)
        webView.evaluateJavascript(
            """
            (function(){
              var v = document.querySelector('video');
              var p = document.getElementById('movie_player');
              var pr = (p && p.getPlayerResponse) ? p.getPlayerResponse() : window.ytInitialPlayerResponse;
              var ps = (pr && pr.playabilityStatus) ? pr.playabilityStatus : null;
              var ytErrSt = (ps && ps.status && ps.status !== 'OK' && ps.status !== 'LIVE_STREAM_OFFLINE') ? String(ps.status) : '';
              var ytErrRsn = (ps && (ps.reason || (ps.errorScreen && ps.errorScreen.playerInterstitialRenderer && ps.errorScreen.playerInterstitialRenderer.content && ps.errorScreen.playerInterstitialRenderer.content.interstitialViewModel && ps.errorScreen.playerInterstitialRenderer.content.interstitialViewModel.title && ps.errorScreen.playerInterstitialRenderer.content.interstitialViewModel.title.content))) || '';
              if (!ytErrRsn) {
                var domErr = document.querySelector('.ytp-error-content-wrap-reason, ytm-player-error-message-renderer, .player-error-message-renderer');
                if (domErr && domErr.textContent) ytErrRsn = domErr.textContent.trim();
              }
              if (!ytErrSt && (location.hostname || '').indexOf('consent.') >= 0) {
                ytErrSt = 'CONSENT_REQUIRED';
                ytErrRsn = 'YouTube требует подтверждение cookie (consent.youtube.com)';
              }
              if (!ytErrSt && (location.hostname || '').indexOf('accounts.google') >= 0) {
                ytErrSt = 'LOGIN_REQUIRED';
                ytErrRsn = 'YouTube перенаправил на вход в аккаунт Google';
              }
              if (!v) {
                if (ytErrSt || ytErrRsn) {
                  return JSON.stringify({ noVideo: true, ytErrSt: ytErrSt || 'ERROR', ytErrRsn: ytErrRsn || ytErrSt });
                }
                return '';
              }
              if ($checkGuard || (p && p.getVisibilityState && p.getVisibilityState() === 7)) {
                $OUTER_VIEWPORT_GUARD_JS
                if (p && p.getVisibilityState && p.getVisibilityState() === 7) {
                  try { window.dispatchEvent(new Event('resize')); } catch(_) {}
                }
              }
              if (!window.__tpBwInstalled && window.PerformanceObserver) {
                window.__tpBwInstalled = true;
                window.__tpBwSamples = [];
                try {
                  if (performance && performance.setResourceTimingBufferSize) performance.setResourceTimingBufferSize(180);
                  var po = new PerformanceObserver(function(list){
                    var entries = list.getEntries();
                    var nowTs = performance.now();
                    for (var i = 0; i < entries.length; i++) {
                      var e = entries[i];
                      if (e && e.name && e.name.indexOf('googlevideo.com') >= 0) {
                        var bytes = e.encodedBodySize || e.transferSize || 0;
                        var dur = (e.responseEnd || 0) - (e.responseStart || 0);
                        if (bytes > 2000 && dur > 5) {
                          window.__tpBwSamples.push({ ts: nowTs, b: bytes, d: dur });
                          if (window.__tpBwSamples.length > 6) window.__tpBwSamples.shift();
                        }
                      }
                    }
                  });
                  po.observe({ type: 'resource', buffered: true });
                } catch(_) {}
              }
              if (!v.__tpMonitored && window.TubePilotPlayerBridge) {
                v.__tpMonitored = true;
                try { v.preload = 'auto'; } catch(_) {}
                if (p && p.setOption) { try { p.setOption('ambient', 'enabled', false); } catch(_) {} }
                v.addEventListener('pause', function(){
                  try {
                    var mp = document.getElementById('movie_player');
                    var st = (mp && mp.getPlayerState) ? mp.getPlayerState() : -1;
                    var vis = (mp && mp.getVisibilityState) ? mp.getVisibilityState() : -1;
                    TubePilotPlayerBridge.onEvent('log:pause t=' + Math.round(v.currentTime || 0) + ' st=' + st + ' rs=' + v.readyState + ' vis=' + vis);
                  } catch(_) {}
                });
                v.addEventListener('stalled', function(){
                  try { TubePilotPlayerBridge.onEvent('log:stalled t=' + Math.round(v.currentTime || 0) + ' rs=' + v.readyState); } catch(_) {}
                });
                v.addEventListener('error', function(){
                  try { TubePilotPlayerBridge.onEvent('log:error code=' + (v.error ? v.error.code : -1)); } catch(_) {}
                });
              }
              var domVid = '';
              try {
                domVid = new URLSearchParams(location.search || '').get('v') || '';
                if (!domVid && p && p.getVideoData) {
                  var vd = p.getVideoData();
                  if (vd && vd.video_id) domVid = vd.video_id;
                }
              } catch(_) {}
              if (!$wantMuted) {
                if ((v.currentTime || 0) < 4 || $fetchTracks) {
                  var u = document.querySelector('.ytp-unmute, button.ytp-unmute, button[aria-label*="Включить звук" i], button[aria-label*="Unmute" i]');
                  if (u) { try { u.click(); } catch(_) {} }
                }
                if (p && p.isMuted && p.isMuted() && p.unMute) { try { p.unMute(); } catch(_) {} }
                if (v.muted) { try { v.muted = false; } catch(_) {} }
                if (Math.abs((v.volume || 1) - $wantVol) > 0.03) { try { v.volume = $wantVol; } catch(_) {} }
              } else {
                if (!v.muted) { try { v.muted = true; } catch(_) {} }
              }
              if ((($tryInitialKick && v.readyState >= 1 && (v.currentTime || 0) < 0.8) || $tryUserKick) && v.paused && !v.ended) {
                try {
                  $kickPlayJs
                } catch(_) {}
              }
              var ctSec = v.currentTime || 0;
              var bufEndSec = ctSec;
              try {
                if (v.buffered && v.buffered.length > 0) {
                  for (var bi = 0; bi < v.buffered.length; bi++) {
                    var bs = v.buffered.start(bi);
                    var be = v.buffered.end(bi);
                    if (bs <= ctSec + 0.6 && be > bufEndSec) bufEndSec = be;
                  }
                }
              } catch(_) {}
              var pState = (p && p.getPlayerState) ? p.getPlayerState() : -1;
              var bufAheadSec = Math.max(0, bufEndSec - ctSec);
              // Only flag buffering when the <video> element actually lacks decoded future data,
              // never while readyState >= 3 and buffer is healthy.
              var isBuf = !v.paused && !v.ended && (v.readyState <= 2 || (pState === 3 && bufAheadSec < 1.0));
              var dlKbps = 0;
              try {
                var smp = window.__tpBwSamples || [];
                var nowPerf = performance.now();
                var sumB = 0, sumD = 0;
                for (var si = 0; si < smp.length; si++) {
                  if (nowPerf - smp[si].ts < 15000) {
                    sumB += smp[si].b;
                    sumD += smp[si].d;
                  }
                }
                if (sumD > 10 && sumB > 0) {
                  dlKbps = Math.round((sumB * 8) / sumD);
                } else if (p && p.getVideoStats) {
                  var vs = p.getVideoStats();
                  var lbwVal = vs && vs.lbw ? Number(vs.lbw) : 0;
                  if (lbwVal > 0) dlKbps = Math.round((lbwVal * 8) / 1000);
                }
              } catch(_) {}
              var droppedF = -1, totalF = -1;
              try {
                if (v.getVideoPlaybackQuality) {
                  var vq = v.getVideoPlaybackQuality();
                  if (vq) { droppedF = vq.droppedVideoFrames || 0; totalF = vq.totalVideoFrames || 0; }
                }
              } catch(_) {}
              var q = ($fetchTracks && p && p.getAvailableQualityLevels) ? p.getAvailableQualityLevels() : [];
              var curQ = (p && p.getPlaybackQuality) ? p.getPlaybackQuality() : 'auto';
              var capList = [];
              var curCap = '';
              var audioList = [];
              var curAudio = '';
              try {
                if ($fetchTracks && p && p.getOption) {
                  var tl = p.getOption('captions', 'tracklist') || [];
                  for (var ti = 0; ti < tl.length; ti++) {
                    if (tl[ti] && tl[ti].languageCode) {
                      capList.push({ c: tl[ti].languageCode, n: tl[ti].languageName || tl[ti].displayName || tl[ti].languageCode });
                    }
                  }
                  var actT = p.getOption('captions', 'track');
                  if (actT && actT.languageCode) curCap = actT.languageCode;
                }
                if ($fetchTracks && p && p.getAvailableAudioTracks) {
                  var atl = p.getAvailableAudioTracks() || [];
                  var actAt = p.getAudioTrack ? p.getAudioTrack() : null;
                  var pickName = function(t){
                    if (!t) return '';
                    if (t.displayName) return String(t.displayName);
                    if (t.name) return String(t.name);
                    if (t.languageName) return String(t.languageName);
                    var ks = Object.keys(t);
                    for (var k = 0; k < ks.length; k++) {
                      var val = t[ks[k]];
                      if (val && typeof val === 'object' && val.name) return String(val.name);
                    }
                    return '';
                  };
                  curAudio = pickName(actAt);
                  for (var ai = 0; ai < atl.length; ai++) {
                    var nm = pickName(atl[ai]) || ('Дорожка ' + (ai + 1));
                    var isAct = !!(actAt && (atl[ai] === actAt || (curAudio && nm === curAudio)));
                    audioList.push({ i: ai, n: nm, a: isAct });
                  }
                }
              } catch(_) {}
              var domCapVis = false;
              if ($checkCaptionsDom) {
                var capEl = document.querySelector('.ytp-caption-segment, .caption-visual-line, .captions-text, .caption-window span');
                domCapVis = !!(capEl && capEl.textContent && capEl.textContent.trim().length > 0);
              }
              var vbState = (p && p.getVoiceBoostState) ? p.getVoiceBoostState() : 1;
              var vbPref = (p && p.getVoiceBoostUserPreference) ? p.getVoiceBoostUserPreference() : 0;
              var drcState = (p && p.getDrcState) ? p.getDrcState() : 1;
              var drcPref = (p && p.getDrcUserPreference) ? p.getDrcUserPreference() : 1;
              var hasDrc = (p && p.hasDrcAudioTrack) ? !!p.hasDrcAudioTrack() : false;
              var dspInfo = (v.readyState >= 1) ? $dspJs : { dspOn: false, dspGainDb: 0, relLoudDb: 0 };
              return JSON.stringify({
                domVid: domVid,
                vw: v.videoWidth || 0,
                vh: v.videoHeight || 0,
                posMs: Math.round(ctSec * 1000),
                durMs: isFinite(v.duration) ? Math.round(v.duration * 1000) : 0,
                bufEndMs: Math.round(bufEndSec * 1000),
                isBuf: isBuf,
                dlKbps: dlKbps,
                droppedF: droppedF,
                totalF: totalF,
                playing: !v.paused && !v.ended,
                ended: !!v.ended,
                muted: !!v.muted,
                rate: v.playbackRate || 1,
                curQ: curQ,
                quals: q,
                capTracks: capList,
                curCap: curCap,
                domCapVis: domCapVis,
                audioTracks: audioList,
                curAudio: curAudio,
                vbState: vbState,
                vbPref: vbPref,
                drcState: drcState,
                drcPref: drcPref,
                hasDrc: hasDrc,
                dspOn: !!dspInfo.dspOn,
                dspGainDb: dspInfo.dspGainDb || 0,
                relLoudDb: dspInfo.relLoudDb || 0,
                ytErrSt: (v.readyState === 0 && ytErrSt) ? ytErrSt : '',
                ytErrRsn: (v.readyState === 0 && ytErrRsn) ? ytErrRsn : ''
              });
            })()
            """.trimIndent()
        ) { raw ->
            if (expectedId != activeVideoId) return@evaluateJavascript
            val json = runCatching {
                val unwrapped = org.json.JSONTokener(raw ?: "\"\"").nextValue()?.toString().orEmpty()
                if (unwrapped.startsWith("{")) JSONObject(unwrapped) else null
            }.getOrNull() ?: return@evaluateJavascript

            val ytErrSt = json.optString("ytErrSt", "").trim()
            val ytErrRsn = json.optString("ytErrRsn", "").trim()
            if (ytErrSt.isNotBlank() || ytErrRsn.isNotBlank()) {
                val low = "$ytErrSt $ytErrRsn".lowercase()
                val isLoginBot = ytErrSt == "LOGIN_REQUIRED" || low.contains("не бот") || low.contains("not a bot") || low.contains("sign in") || low.contains("войдите")
                reportWebError(ytErrSt.ifBlank { "YOUTUBE_ERROR" }, ytErrRsn.ifBlank { ytErrSt }, isLoginBot)
                if (json.optBoolean("noVideo", false)) return@evaluateJavascript
            }
            if (json.optBoolean("noVideo", false)) return@evaluateJavascript

            val domVid = json.optString("domVid", "").trim()
            if (domVid.isNotBlank() && domVid != activeVideoId) return@evaluateJavascript

            val posMs = json.optLong("posMs", 0L).coerceAtLeast(0L)
            val durMs = json.optLong("durMs", 0L).coerceAtLeast(0L)
            val vw = json.optInt("vw", 0).coerceAtLeast(0)
            val vh = json.optInt("vh", 0).coerceAtLeast(0)
            val rawBufEndMs = json.optLong("bufEndMs", posMs).coerceAtLeast(posMs)
            val clampedBufEndMs = if (durMs > 0L) rawBufEndMs.coerceAtMost(durMs) else rawBufEndMs
            val jsBuffering = json.optBoolean("isBuf", false)
            val dlKbps = json.optLong("dlKbps", 0L).coerceAtLeast(0L)
            val dropped = json.optLong("droppedF", -1L)
            val total = json.optLong("totalF", -1L)
            val playing = json.optBoolean("playing", false)
            val ended = json.optBoolean("ended", false)
            val muted = json.optBoolean("muted", false)
            val rate = json.optDouble("rate", 1.0).toFloat()
            val curQ = json.optString("curQ", "auto").ifBlank { "auto" }
            val qArr = json.optJSONArray("quals") ?: JSONArray()
            val quals = (0 until qArr.length()).mapNotNull { qArr.optString(it).takeIf { s -> s.isNotBlank() && s != "auto" } }
            val capArr = json.optJSONArray("capTracks")
            if (capArr != null && capArr.length() > 0) {
                val parsedCaps = mutableListOf<CaptionTrack>()
                for (i in 0 until capArr.length()) {
                    val o = capArr.optJSONObject(i) ?: continue
                    val code = o.optString("c").trim()
                    val name = o.optString("n").trim().ifBlank { code }
                    if (code.isNotBlank()) parsedCaps += CaptionTrack(code, name)
                }
                if (parsedCaps.isNotEmpty()) availableCaptionTracks = parsedCaps
            }
            val curCap = json.optString("curCap", "").trim()
            if (curCap.isNotBlank() && activeCaptionLang.isBlank()) {
                activeCaptionLang = curCap
            }
            val audArr = json.optJSONArray("audioTracks")
            if (audArr != null && audArr.length() > 0) {
                val parsedAud = mutableListOf<AudioTrackOption>()
                for (i in 0 until audArr.length()) {
                    val o = audArr.optJSONObject(i) ?: continue
                    val idx = o.optInt("i", i)
                    val nm = o.optString("n").trim().ifBlank { "Дорожка ${idx + 1}" }
                    val isAct = o.optBoolean("a", false)
                    parsedAud += AudioTrackOption(idx, nm, isAct)
                }
                if (parsedAud.isNotEmpty()) availableAudioTracks = parsedAud
            }
            val curAudio = json.optString("curAudio", "").trim()
            if (curAudio.isNotBlank()) activeAudioTrackName = curAudio
            domCaptionsVisible = json.optBoolean("domCapVis", false)
            if (domCaptionsVisible) domCaptionsLatched = true
            voiceBoostState = json.optInt("vbState", 1)
            drcState = json.optInt("drcState", 1)
            hasDrcTrack = json.optBoolean("hasDrc", false)
            audioDspActive = json.optBoolean("dspOn", false)
            actualAudioBoostDb = json.optDouble("dspGainDb", 0.0).toFloat()
            videoRelLoudnessDb = json.optDouble("relLoudDb", 0.0).toFloat()

            val wasEnded = ended && !isLooping && !isPlaying && durMs > 0L && posMs >= durMs - 800L
            if (playing) {
                if (endedNotifiedForVideoId == activeVideoId) endedNotifiedForVideoId = ""
                onPlaybackActive(activeVideoId)
            }
            currentPositionMs = posMs
            currentDurationMs = durMs
            bufferedPositionMs = clampedBufEndMs
            bufferAheadMs = (clampedBufEndMs - posMs).coerceAtLeast(0L)
            if (dlKbps > 0L) downloadSpeedKbps = dlKbps
            if (dropped >= 0L) droppedFrames = dropped
            if (total >= 0L) totalFrames = total
            isBuffering = jsBuffering
            isPlaying = playing
            currentRate = rate
            if (vw > 0 && vh > 0) {
                actualVideoWidth = vw
                actualVideoHeight = vh
            }
            if (quals.isNotEmpty()) availableQualities = quals
            if (curQ.isNotBlank()) currentQuality = curQ

            // Never call pauseVideo()/v.pause() mid-playback: pausing m.youtube.com freezes MSE chunk
            // fetching and causes false buffering stalls while readyState == 4. Keep prebufferHolding off
            // so YouTube MSE streams continuously and buffer ahead grows naturally.
            val preloadSec = preloadSecondsProvider().coerceIn(0, 120)
            prebufferHolding = false
            initialPrebufferDone = true

            renderMetricsToUi(
                posMs = posMs,
                durMs = durMs,
                clampedBufEndMs = clampedBufEndMs,
                playing = playing,
                jsBuffering = jsBuffering,
                muted = muted,
                rate = rate,
                wasEnded = wasEnded
            )
        }
    }

    private fun renderMetricsToUi(
        posMs: Long,
        durMs: Long,
        clampedBufEndMs: Long,
        playing: Boolean,
        jsBuffering: Boolean,
        muted: Boolean,
        rate: Float,
        wasEnded: Boolean
    ) {
            val preloadSec = preloadSecondsProvider().coerceIn(0, 120)
            if (!playing && !prebufferHolding && isFullscreen && controlsBar.visibility != View.VISIBLE) {
                mainHandler.removeCallbacks(hideControlsRunnable)
                controlsBar.visibility = View.VISIBLE
            }

            val ppLabel = if (playing || prebufferHolding) "⏸ Пауза" else "▶ Пуск"
            if (btnPlayPause.text != ppLabel) btnPlayPause.text = ppLabel
            updateSoundButtonUi(userExplicitMute || muted)
            if (!userScrubbing) {
                val pProg = if (durMs > 0L) ((posMs * 1000L) / durMs).toInt().coerceIn(0, 1000) else 0
                val sProg = if (durMs > 0L) {
                    ((clampedBufEndMs * 1000L) / durMs).toInt().coerceIn(pProg, 1000)
                } else 0
                if (seekBar.progress != pProg) seekBar.progress = pProg
                if (seekBar.secondaryProgress != sProg) seekBar.secondaryProgress = sProg
                val timeStr = "${formatMs(posMs)} / ${if (durMs > 0L) formatMs(durMs) else "--:--"}"
                if (tvTime.text != timeStr) tvTime.text = timeStr
            }
            val bufSummary = formatBufferSummary(
                durMs = durMs,
                posMs = posMs,
                bufferedMs = clampedBufEndMs,
                speedKbps = downloadSpeedKbps,
                dropped = droppedFrames,
                total = totalFrames,
                preloadSec = preloadSec,
                buffering = jsBuffering,
                holding = prebufferHolding
            )
            if (tvBufferInfo != null && tvBufferInfo.text != bufSummary) tvBufferInfo.text = bufSummary
            val sideSummary = formatBufferSideSummary(
                durMs = durMs,
                posMs = posMs,
                bufferedMs = clampedBufEndMs,
                speedKbps = downloadSpeedKbps,
                dropped = droppedFrames,
                total = totalFrames,
                width = actualVideoWidth,
                height = actualVideoHeight,
                audioBoostDb = actualAudioBoostDb,
                dspActive = audioDspActive,
                buffering = jsBuffering
            )
            if (tvBufferSideInfo != null && tvBufferSideInfo.text != sideSummary) tvBufferSideInfo.text = sideSummary
            refreshBufferInfoDisplay()
            val showCenterPill = (jsBuffering || prebufferHolding) && durMs > 0L
            if (showCenterPill) {
                val aheadSec = (bufferAheadMs / 1000L)
                val spd = formatSpeed(downloadSpeedKbps)
                val goalSuffix = if (preloadSec > 0 && prebufferHolding) " / ${minOf(preloadSec, 20)}с" else ""
                val spdSuffix = if (downloadSpeedKbps > 0L) " · ↓ $spd" else ""
                val pillTxt = "⏳ Буферизация: +${aheadSec}с$goalSuffix$spdSuffix"
                if (tvBufferPillText != null && tvBufferPillText.text != pillTxt) tvBufferPillText.text = pillTxt
                if (bufferPill != null && bufferPill.visibility != View.VISIBLE) bufferPill.visibility = View.VISIBLE
            } else if (bufferPill != null && bufferPill.visibility != View.GONE) {
                bufferPill.visibility = View.GONE
            }
            val qLabel = formatQualityButtonLabel(actualVideoWidth, actualVideoHeight, currentQuality)
            if (btnQuality.text != qLabel) btnQuality.text = qLabel
            onStateTelemetry(activeVideoId, posMs, durMs, playing, rate)
            if (wasEnded && endedNotifiedForVideoId != activeVideoId) {
                endedNotifiedForVideoId = activeVideoId
                onPlaybackEnded()
            }
    }

    private fun injectVideoOnlyIsolationJs() {
        val tvCodecGuard = if (isTvDevice) {
            """
            if (!window.__tpNativeWebPerf) {
              window.__tpNativeWebPerf = true;
              if (window.MediaSource && MediaSource.isTypeSupported && MediaSource.isTypeSupported('video/mp4; codecs="avc1.4d401f"')) {
                var oMs = MediaSource.isTypeSupported.bind(MediaSource);
                MediaSource.isTypeSupported = function(t){ if (/vp9|vp09|vp8|av01|av1/i.test(t)) return false; return oMs(t); };
              }
              if (navigator.mediaCapabilities && navigator.mediaCapabilities.decodingInfo) {
                var oMc = navigator.mediaCapabilities.decodingInfo.bind(navigator.mediaCapabilities);
                navigator.mediaCapabilities.decodingInfo = function(c){
                  var ct = (c && c.video && c.video.contentType) || '';
                  var fr = (c && c.video && c.video.framerate) ? Number(c.video.framerate) : 0;
                  if (/vp9|vp09|vp8|av01|av1/i.test(ct) || fr > 32) return Promise.resolve({supported:false,smooth:false,powerEfficient:false});
                  return oMc(c);
                };
              }
            }
            """.trimIndent()
        } else ""

        val js = """
            (function(){
              try {
                $OUTER_VIEWPORT_GUARD_JS
                $MEDIA_SOURCE_AUDIO_HOOK_JS
                $tvCodecGuard
                var ensure = function(){
                  if (document.getElementById('__tp_video_only_css')) return;
                  var host = document.head || document.documentElement;
                  if (!host) return;
                  var st = document.createElement('style');
                  st.id = '__tp_video_only_css';
                  st.textContent =
                    'html, body { background: #000 !important; overflow: hidden !important; width: 100vw !important; height: 100vh !important; margin: 0 !important; padding: 0 !important; }' +
                    '*, *::before, *::after { animation: none !important; transition: none !important; box-shadow: none !important; }' +
                    '#cinematics, #cinematics-canvas, .ytp-cinematics, canvas, .ytp-spinner, .ytp-bezel, .ytp-bezel-text-wrapper, .ytp-paid-content-overlay, .ytp-ce-element-shadow { display: none !important; }' +
                    'ytm-mobile-topbar-renderer, ytm-watch-next-secondary-results-renderer, ytm-item-section-renderer, .related-chips-slot-wrapper, ytm-slim-video-metadata-section-renderer, ytm-engagement-panel-section-list-renderer, #player-control-overlay, .player-controls-content, ytm-pivot-bar-renderer, bottom-sheet-container, .ytp-chrome-top, .ytp-chrome-bottom, .ytp-gradient-top, .ytp-gradient-bottom, .ytp-watermark { display: none !important; }' +
                    '.ytp-unmute { opacity: 0 !important; pointer-events: none !important; }' +
                    '#player-container-id, #player, #movie_player, .html5-video-player { position: fixed !important; inset: 0 !important; top: 0 !important; left: 0 !important; right: 0 !important; bottom: 0 !important; width: 100vw !important; height: 100vh !important; max-width: 100vw !important; max-height: 100vh !important; padding: 0 !important; margin: 0 !important; overflow: hidden !important; z-index: 9990 !important; background: #000 !important; }' +
                    '.html5-video-container { position: fixed !important; inset: 0 !important; top: 0 !important; left: 0 !important; width: 100vw !important; height: 100vh !important; padding: 0 !important; margin: 0 !important; transform: none !important; z-index: 9992 !important; }' +
                    'video.html5-main-video { position: fixed !important; inset: 0 !important; top: 0 !important; left: 0 !important; right: 0 !important; bottom: 0 !important; width: 100vw !important; height: 100vh !important; max-width: 100vw !important; max-height: 100vh !important; padding: 0 !important; margin: 0 !important; transform: none !important; z-index: 9995 !important; object-fit: contain !important; background: transparent !important; }';
                  host.appendChild(st);
                };
                ensure();
                if (!document.getElementById('__tp_video_only_css')) {
                  document.addEventListener('DOMContentLoaded', ensure, {once:true});
                }
                // Auto-dismiss YouTube mobile open-in-app / consent banners if any appear over video
                var btn = document.querySelector('button[aria-label*="Закрыть" i], button[aria-label*="Close" i], .ytp-ad-skip-button');
                if (btn) try { btn.click(); } catch(_) {}
              } catch(_) {}
            })()
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    /**
     * Reads official YouTube end-screen cards directly from the live `#movie_player` DOM
     * (`.ytp-ce-element` / `.ytp-videowall-still`) and `getPlayerResponse().endscreen`.
     */
    fun extractEndScreenVideos(onResult: (List<YouTubeFeedParser.NativeVideoItem>) -> Unit) {
        val expectedId = activeVideoId
        if (expectedId.isBlank()) {
            onResult(emptyList())
            return
        }
        val js = """
            (function(){
              try {
                var domCards = [];
                var pushUrl = function(href, title, thumb, dur, meta){
                  if (!href) return;
                  var m = href.match(/[?&]v=([a-zA-Z0-9_-]{6,})/) || href.match(/youtu\.be\/([a-zA-Z0-9_-]{6,})/);
                  if (!m) return;
                  domCards.push({
                    videoId: m[1],
                    href: href,
                    title: (title || '').trim(),
                    thumb: (thumb || '').trim(),
                    duration: (dur || '').trim(),
                    meta: (meta || '').trim()
                  });
                };
                var ceList = document.querySelectorAll('.ytp-ce-element');
                for (var i = 0; i < ceList.length; i++) {
                  var el = ceList[i];
                  if (el.classList.contains('ytp-ce-channel') || el.classList.contains('ytp-ce-website')) continue;
                  var a = el.querySelector('a.ytp-ce-covering-overlay, a[href*="/watch"], a[href*="youtu.be/"]');
                  if (!a) continue;
                  var tEl = el.querySelector('.ytp-ce-video-title, .ytp-ce-playlist-title, .ytp-ce-link');
                  var dEl = el.querySelector('.ytp-ce-video-duration');
                  var mEl = el.querySelector('.ytp-ce-channel-title, .ytp-ce-video-metadata');
                  var imgEl = el.querySelector('.ytp-ce-covering-image');
                  var thumb = '';
                  if (imgEl && imgEl.style && imgEl.style.backgroundImage) {
                    var bgm = imgEl.style.backgroundImage.match(/url\(["']?([^"')]+)["']?\)/i);
                    if (bgm) thumb = bgm[1];
                  }
                  pushUrl(a.getAttribute('href') || a.href || '', tEl ? tEl.textContent : '', thumb, dEl ? dEl.textContent : '', mEl ? mEl.textContent : '');
                }
                var p = document.getElementById('movie_player');
                var pr = (p && p.getPlayerResponse) ? p.getPlayerResponse() : window.ytInitialPlayerResponse;
                var endscreen = pr && pr.endscreen ? pr.endscreen : null;
                return JSON.stringify({ domCards: domCards, endscreen: endscreen });
              } catch(_) {
                return '';
              }
            })()
        """.trimIndent()
        webView.evaluateJavascript(js) { raw ->
            if (expectedId != activeVideoId) {
                onResult(emptyList())
                return@evaluateJavascript
            }
            val unwrapped = runCatching {
                org.json.JSONTokener(raw ?: "\"\"").nextValue()?.toString().orEmpty()
            }.getOrDefault("")
            val parsed = if (unwrapped.startsWith("{")) {
                YouTubeFeedParser.parseEndScreenItems(unwrapped, expectedId)
            } else {
                emptyList()
            }
            onResult(parsed)
        }
    }

    suspend fun captureAudioSliceM4a(
        startMs: Long,
        endMs: Long,
        outFile: File
    ): Result<File> = withContext(Dispatchers.Main) {
        val vid = activeVideoId
        if (vid.isBlank()) {
            return@withContext Result.failure(IllegalStateException("WebView плеер неактивен"))
        }
        val startSec = (startMs / 1000.0).coerceAtLeast(0.0)
        val endSec = (endMs / 1000.0).coerceAtLeast(startSec + 10.0)

        suspend fun evalJson(script: String): JSONObject {
            val done = CompletableDeferred<String>()
            webView.evaluateJavascript(script) { raw ->
                val unwrapped = runCatching {
                    org.json.JSONTokener(raw ?: "\"\"").nextValue()?.toString().orEmpty()
                }.getOrDefault("")
                done.complete(unwrapped)
            }
            val rawStr = withTimeoutOrNull(3_000L) { done.await() }.orEmpty()
            return runCatching { JSONObject(rawStr) }.getOrDefault(JSONObject())
        }

        val initialState = evalJson(
            "window.__tpAudioState ? window.__tpAudioState($startSec, $endSec) : JSON.stringify({hooked:false})"
        )
        val initialCount = initialState.optInt("matchCount", 0)
        val initialBytes = initialState.optLong("matchBytes", 0L)
        var didSeek = false
        var origTime = initialState.optDouble("origTime", 0.0)
        var origPaused = initialState.optBoolean("origPaused", false)
        var origMuted = initialState.optBoolean("origMuted", false)

        try {
            if (initialCount < 2 || initialBytes < 24_000L) {
                val prep = evalJson(
                    """
                    (function(){
                      try {
                        $MEDIA_SOURCE_AUDIO_HOOK_JS
                        var v = document.querySelector('video');
                        var p = document.getElementById('movie_player');
                        var ot = v ? (Number(v.currentTime) || 0) : 0;
                        var op = v ? !!v.paused : false;
                        var om = v ? !!v.muted : false;
                        if (v) v.muted = true;
                        if (p && p.seekTo) p.seekTo($startSec, true);
                        else if (v) v.currentTime = $startSec;
                        if (p && p.playVideo) p.playVideo();
                        else if (v && v.play) v.play().catch(function(){});
                        return JSON.stringify({ok:true, origTime:ot, origPaused:op, origMuted:om});
                      } catch(e) {
                        return JSON.stringify({ok:false});
                      }
                    })()
                    """.trimIndent()
                )
                if (prep.optBoolean("ok", false)) {
                    didSeek = true
                    origTime = prep.optDouble("origTime", origTime)
                    origPaused = prep.optBoolean("origPaused", origPaused)
                    origMuted = prep.optBoolean("origMuted", origMuted)
                    val spanEndSec = minOf(endSec, startSec + 25.0)
                    for (attempt in 0 until 18) {
                        delay(350L)
                        if (activeVideoId != vid) break
                        val st = evalJson(
                            "window.__tpAudioState ? window.__tpAudioState($startSec, $spanEndSec) : JSON.stringify({hooked:false})"
                        )
                        val cnt = st.optInt("matchCount", 0)
                        val bytes = st.optLong("matchBytes", 0L)
                        if ((cnt >= 3 && bytes >= 40_000L) || (attempt >= 10 && cnt >= 1 && bytes >= 14_000L)) {
                            break
                        }
                    }
                }
            }
        } finally {
            if (didSeek && activeVideoId == vid) {
                val origMuteFlag = if (origMuted || userExplicitMute || pendingVolume <= 0.01f) "true" else "false"
                val pauseCmd = if (origPaused) {
                    "if (p && p.pauseVideo) p.pauseVideo(); else if (v && v.pause) v.pause();"
                } else {
                    "if (p && p.playVideo) p.playVideo(); else if (v && v.play) v.play().catch(function(){});"
                }
                webView.evaluateJavascript(
                    """
                    (function(){
                      try {
                        var v = document.querySelector('video');
                        var p = document.getElementById('movie_player');
                        if (p && p.seekTo) p.seekTo($origTime, true);
                        else if (v) v.currentTime = $origTime;
                        if (v) v.muted = $origMuteFlag;
                        $pauseCmd
                      } catch(_) {}
                    })()
                    """.trimIndent(),
                    null
                )
            }
        }

        val reqId = "aud_${audioCaptureSeq.incrementAndGet()}"
        val deferred = CompletableDeferred<Result<File>>()
        pendingAudioCaptures[reqId] = PendingAudioCapture(outFile = outFile, deferred = deferred)
        try {
            val reqQuoted = JSONObject.quote(reqId)
            webView.evaluateJavascript(
                "window.__tpExportAudioSlice ? window.__tpExportAudioSlice($reqQuoted, $startSec, $endSec) : (window.TubePilotPlayerBridge && TubePilotPlayerBridge.onAudioCapturePart($reqQuoted, -1, 0, 'hook_not_ready'))",
                null
            )
            withTimeoutOrNull(12_000L) { deferred.await() }
                ?: Result.failure(IllegalStateException("Таймаут выгрузки MSE-аудиофрагмента"))
        } finally {
            pendingAudioCaptures.remove(reqId)
        }
    }

    fun evalJs(js: String, onResult: (String) -> Unit) {
        webView.evaluateJavascript(js) { raw ->
            val unwrapped = runCatching {
                org.json.JSONTokener(raw ?: "null").nextValue()?.toString() ?: "null"
            }.getOrDefault(raw ?: "null")
            onResult(unwrapped)
        }
    }

    private inner class PlayerJsBridge {
        @JavascriptInterface
        fun onEvent(type: String) {
            mainHandler.post {
                if (type.startsWith("log:")) {
                    TelemetryLogBuffer.record("PLAYER", type.removePrefix("log:"))
                } else if (type == "ended" && !isLooping && activeVideoId.isNotBlank() && endedNotifiedForVideoId != activeVideoId) {
                    endedNotifiedForVideoId = activeVideoId
                    onPlaybackEnded()
                }
            }
        }

        @JavascriptInterface
        fun onAudioCapturePart(reqId: String, partIndex: Int, totalParts: Int, payload: String) {
            val acc = pendingAudioCaptures[reqId] ?: return
            if (partIndex < 0) {
                pendingAudioCaptures.remove(reqId)
                acc.deferred.complete(
                    Result.failure(IllegalStateException(payload.ifBlank { "MSE аудиофрагмент пуст" }))
                )
                return
            }
            try {
                if (partIndex != acc.nextPart) {
                    throw IllegalStateException("Рассинхронизация частей MSE-аудио ($partIndex != ${acc.nextPart})")
                }
                val chunk = Base64.decode(payload, Base64.DEFAULT)
                acc.buf.write(chunk)
                acc.nextPart++
                if (partIndex >= totalParts - 1) {
                    pendingAudioCaptures.remove(reqId)
                    acc.outFile.parentFile?.mkdirs()
                    acc.outFile.writeBytes(acc.buf.toByteArray())
                    if (acc.outFile.length() > 1024L) {
                        acc.deferred.complete(Result.success(acc.outFile))
                    } else {
                        acc.deferred.complete(
                            Result.failure(IllegalStateException("Захваченный MSE аудиофрагмент слишком мал"))
                        )
                    }
                }
            } catch (t: Throwable) {
                pendingAudioCaptures.remove(reqId)
                acc.deferred.complete(Result.failure(t))
            }
        }
    }

    companion object {
        internal const val MEDIA_SOURCE_AUDIO_HOOK_JS: String =
            "if (!window.__tpMseAudioHooked) {" +
                "window.__tpMseAudioHooked = true;" +
                "window.__tpAudioCap = { seq: 0, sbSeq: 0, chunks: [], lastInit: null, maxChunks: 52 };" +
                "try {" +
                "var snapBuf = function(b){" +
                "  var r=[]; if(!b) return r;" +
                "  try{ for(var i=0;i<b.length;i++) r.push([b.start(i),b.end(i)]); }catch(_){}" +
                "  return r;" +
                "};" +
                "var diffRanges = function(prev, next, fallbackSec){" +
                "  for(var i=0;i<next.length;i++){" +
                "    var ns=next[i][0], ne=next[i][1], matched=false;" +
                "    for(var j=0;j<prev.length;j++){" +
                "      var ps=prev[j][0], pe=prev[j][1];" +
                "      if(Math.abs(ps-ns)<0.25 && pe>=ns){" +
                "        matched=true;" +
                "        if(ne-pe>0.15) return [pe, ne];" +
                "        if(ps-ns>0.15) return [ns, ps];" +
                "      }" +
                "    }" +
                "    if(!matched && ne-ns>0.15) return [ns, ne];" +
                "  }" +
                "  return [fallbackSec, fallbackSec + 5];" +
                "};" +
                "var MS = window.MediaSource;" +
                "var SB = window.SourceBuffer;" +
                "if (MS && MS.prototype && SB && SB.prototype) {" +
                "  var origAdd = MS.prototype.addSourceBuffer;" +
                "  var origAppend = SB.prototype.appendBuffer;" +
                "  MS.prototype.addSourceBuffer = function(mime){" +
                "    var sb = origAdd.call(this, mime);" +
                "    try {" +
                "      var m = String(mime || '').toLowerCase();" +
                "      if (m.indexOf('audio') >= 0) {" +
                "        sb.__tpIsAudio = true;" +
                "        sb.__tpMime = m;" +
                "        sb.__tpSbId = ++window.__tpAudioCap.sbSeq;" +
                "        sb.addEventListener('updateend', function(){" +
                "          try {" +
                "            var pend = sb.__tpPending;" +
                "            if (!pend) return;" +
                "            sb.__tpPending = null;" +
                "            var after = snapBuf(sb.buffered);" +
                "            var dr = diffRanges(pend.before || [], after, pend.approxSec);" +
                "            pend.entry.segStart = dr[0];" +
                "            pend.entry.segEnd = dr[1];" +
                "          } catch(_) {}" +
                "        });" +
                "      }" +
                "    } catch(_) {}" +
                "    return sb;" +
                "  };" +
                "  SB.prototype.appendBuffer = function(buf){" +
                "    try {" +
                "      if (this.__tpIsAudio && buf) {" +
                "        var view = (buf instanceof ArrayBuffer) ? new Uint8Array(buf) : new Uint8Array(buf.buffer, buf.byteOffset || 0, buf.byteLength || 0);" +
                "        if (view && view.length > 0 && view.length < 3000000) {" +
                "          var copy = new Uint8Array(view.length); copy.set(view);" +
                "          var tag = copy.length >= 8 ? String.fromCharCode(copy[4], copy[5], copy[6], copy[7]) : '';" +
                "          var isWebmInit = copy.length >= 4 && copy[0]===0x1a && copy[1]===0x45 && copy[2]===0xdf && copy[3]===0xa3;" +
                "          var isInit = (tag === 'ftyp' || tag === 'moov' || isWebmInit);" +
                "          if (isInit) {" +
                "            this.__tpInit = copy;" +
                "            window.__tpAudioCap.lastInit = copy;" +
                "          } else {" +
                "            var v = document.querySelector('video');" +
                "            var aSec = v ? (Number(v.currentTime) || 0) : 0;" +
                "            var e = { seq: ++window.__tpAudioCap.seq, sbId: this.__tpSbId || 0, init: this.__tpInit || window.__tpAudioCap.lastInit, bytes: copy, approxSec: aSec, segStart: -1, segEnd: -1 };" +
                "            this.__tpPending = { before: snapBuf(this.buffered), approxSec: aSec, entry: e };" +
                "            var list = window.__tpAudioCap.chunks;" +
                "            list.push(e);" +
                "            while (list.length > window.__tpAudioCap.maxChunks) list.shift();" +
                "          }" +
                "        }" +
                "      }" +
                "    } catch(_) {}" +
                "    return origAppend.apply(this, arguments);" +
                "  };" +
                "}" +
                "var matchChunks = function(sSec, eSec){" +
                "  var list = window.__tpAudioCap.chunks || [];" +
                "  var out = [];" +
                "  for(var i=0;i<list.length;i++){" +
                "    var c = list[i];" +
                "    if(c.segEnd >= 0){ if(c.segEnd >= sSec - 3 && c.segStart <= eSec + 2) out.push(c); }" +
                "    else if(Math.abs(c.approxSec - sSec) <= 45) out.push(c);" +
                "  }" +
                "  if (out.length === 0) return out;" +
                "  var targetSbId = out[out.length - 1].sbId;" +
                "  var filtered = [];" +
                "  for(var j=0;j<out.length;j++){ if(out[j].sbId === targetSbId) filtered.push(out[j]); }" +
                "  return filtered;" +
                "};" +
                "window.__tpAudioState = function(sSec, eSec){" +
                "  var v = document.querySelector('video');" +
                "  var m = matchChunks(sSec, eSec);" +
                "  var b = 0; for(var i=0;i<m.length;i++) b += m[i].bytes.length;" +
                "  return JSON.stringify({ hooked:true, count:(window.__tpAudioCap.chunks||[]).length, matchCount:m.length, matchBytes:b, origTime:v?(Number(v.currentTime)||0):0, origPaused:v?!!v.paused:false, origMuted:v?!!v.muted:false });" +
                "};" +
                "window.__tpExportAudioSlice = function(reqId, sSec, eSec){" +
                "  try {" +
                "    var m = matchChunks(sSec, eSec);" +
                "    if (!m || m.length === 0) {" +
                "      if(window.TubePilotPlayerBridge) TubePilotPlayerBridge.onAudioCapturePart(reqId, -1, 0, 'no_mse_audio_chunks');" +
                "      return;" +
                "    }" +
                "    var initSeg = m[m.length - 1].init || window.__tpAudioCap.lastInit;" +
                "    var total = initSeg ? initSeg.length : 0;" +
                "    for(var i=0;i<m.length;i++) total += m[i].bytes.length;" +
                "    var merged = new Uint8Array(total);" +
                "    var off = 0;" +
                "    if(initSeg){ merged.set(initSeg, 0); off += initSeg.length; }" +
                "    for(var i=0;i<m.length;i++){ merged.set(m[i].bytes, off); off += m[i].bytes.length; }" +
                "    var sliceSize = 90000;" +
                "    var totalParts = Math.max(1, Math.ceil(merged.length / sliceSize));" +
                "    for(var p=0;p<totalParts;p++){" +
                "      var sub = merged.subarray(p * sliceSize, Math.min(merged.length, (p + 1) * sliceSize));" +
                "      var bin = '';" +
                "      for(var k=0;k<sub.length;k+=8192){" +
                "        bin += String.fromCharCode.apply(null, sub.subarray(k, Math.min(sub.length, k+8192)));" +
                "      }" +
                "      var b64 = btoa(bin);" +
                "      TubePilotPlayerBridge.onAudioCapturePart(reqId, p, totalParts, b64);" +
                "    }" +
                "  } catch(err) {" +
                "    if(window.TubePilotPlayerBridge) TubePilotPlayerBridge.onAudioCapturePart(reqId, -1, 0, String(err && err.message ? err.message : err));" +
                "  }" +
                "};" +
                "} catch(_) {}" +
                "}"

        // Prevent YouTube player anti-PiP resize check (outerWidth*outerHeight / screen area < 0.33)
        // from setting visibilityState=7 and pausing playback on every timeupdate in 50/50 split-screen.
        internal const val OUTER_VIEWPORT_GUARD_JS: String =
            "if (!window.__tpOuterVpGuard) {" +
                "window.__tpOuterVpGuard = true;" +
                "try {" +
                "var tpW = function(){ return Math.max(window.innerWidth || 0, (window.screen && window.screen.width) || 960); };" +
                "var tpH = function(){ return Math.max(window.innerHeight || 0, (window.screen && window.screen.height) || 540); };" +
                "Object.defineProperty(window, 'outerWidth', { configurable: true, get: tpW });" +
                "Object.defineProperty(window, 'outerHeight', { configurable: true, get: tpH });" +
                "} catch(_) {}" +
                "}"

        fun computeWatchProgressPercent(posMs: Long, durMs: Long): Int {
            if (durMs < 10_000L || posMs < 2_000L) return 0
            val pct = ((posMs * 100L) / durMs).toInt().coerceIn(0, 100)
            return if (pct >= 96) 100 else pct
        }

        fun formatQualityLabel(q: String): String = when (q.lowercase()) {
            "hd2160" -> "4K"
            "hd1440" -> "1440p"
            "hd1080" -> "1080p"
            "hd720" -> "720p"
            "large" -> "480p"
            "medium" -> "360p"
            "small" -> "240p"
            "tiny" -> "144p"
            else -> "Авто"
        }

        fun formatActualResolutionLabel(width: Int, height: Int): String {
            if (width <= 0 || height <= 0) return ""
            val maxDim = maxOf(width, height)
            val minDim = minOf(width, height)
            return when {
                maxDim >= 3840 || minDim >= 2160 -> "4K"
                maxDim >= 2560 || minDim >= 1440 -> "1440p"
                maxDim >= 1920 || minDim >= 1080 -> "1080p"
                maxDim >= 1280 || minDim >= 720 -> "720p"
                maxDim >= 854 || minDim >= 480 -> "480p"
                maxDim >= 640 || minDim >= 360 -> "360p"
                maxDim >= 426 || minDim >= 240 -> "240p"
                else -> "144p"
            }
        }

        fun formatQualityButtonLabel(width: Int, height: Int, targetQuality: String): String {
            val actual = formatActualResolutionLabel(width, height)
            val targetLabel = formatQualityLabel(targetQuality)
            if (actual.isEmpty()) return "📺 $targetLabel"
            return if (targetQuality == "auto" || targetQuality.isBlank() || actual == targetLabel) {
                "📺 $actual"
            } else {
                "📺 $actual→$targetLabel"
            }
        }

        fun formatSpeed(kbps: Long): String = when {
            kbps <= 0L -> "--"
            kbps >= 1000L -> String.format(Locale.US, "%.1f Мбит/с", kbps / 1000.0)
            else -> "$kbps кбит/с"
        }

        fun formatPreloadLabel(preloadSec: Int): String =
            if (preloadSec <= 0) "Авто" else "${preloadSec}с"

        fun formatBufferPositionLabel(mode: String): String = when (mode) {
            "right" -> "Справа от видео (на чёрном поле)"
            "bar" -> "Под полосой прогресса"
            "hidden" -> "Скрыть"
            else -> "Справа от видео (на чёрном поле)"
        }

        fun computeAdaptiveSeekStepMs(streak: Int, durationMs: Long): Long = when {
            streak <= 2 -> 5_000L
            streak <= 5 -> 10_000L
            streak <= 10 -> 20_000L
            durationMs >= 1_800_000L -> 45_000L
            else -> 30_000L
        }

        fun formatBufferSideSummary(
            durMs: Long,
            posMs: Long,
            bufferedMs: Long,
            speedKbps: Long,
            dropped: Long,
            total: Long,
            width: Int,
            height: Int,
            audioBoostDb: Float,
            dspActive: Boolean,
            buffering: Boolean
        ): String {
            val aheadMs = (bufferedMs - posMs).coerceAtLeast(0L)
            val aheadSec = aheadMs / 1000L
            val aheadPct = if (durMs > 0L) ((aheadMs * 100L) / durMs).toInt().coerceIn(0, 100) else 0
            val line1 = if (buffering) {
                "⏳ Буфер +${aheadSec}с" + if (durMs > 0L) " ($aheadPct%)" else ""
            } else {
                "📥 Буфер +${aheadSec}с" + if (durMs > 0L) " ($aheadPct%)" else ""
            }
            val line2Parts = mutableListOf<String>()
            if (speedKbps > 0L) line2Parts += "↓ ${formatSpeed(speedKbps)}"
            val res = formatActualResolutionLabel(width, height)
            if (res.isNotEmpty()) line2Parts += "📺 $res"
            val lines = mutableListOf(line1)
            if (line2Parts.isNotEmpty()) lines += line2Parts.joinToString(" · ")
            if (dspActive && audioBoostDb >= 0.5f) {
                lines += String.format(Locale.US, "📢 Речь +%.1f дБ", audioBoostDb)
            }
            if (total >= 120L && dropped > 0L) {
                val dropPct = ((dropped * 100L) / total).toInt().coerceIn(0, 100)
                if (dropPct >= 5) {
                    lines += "⚠ Пропуски $dropPct%"
                }
            }
            return lines.joinToString("\n")
        }

        fun formatBufferSummary(
            durMs: Long,
            posMs: Long,
            bufferedMs: Long,
            speedKbps: Long,
            dropped: Long,
            total: Long,
            preloadSec: Int,
            buffering: Boolean,
            holding: Boolean
        ): String {
            val aheadMs = (bufferedMs - posMs).coerceAtLeast(0L)
            val aheadSec = aheadMs / 1000L
            val aheadPct = if (durMs > 0L) ((aheadMs * 100L) / durMs).toInt().coerceIn(0, 100) else 0
            val prefix = if (buffering || holding) "⏳ Буферизация" else "📥 Буфер"
            val parts = mutableListOf<String>()
            parts += if (durMs > 0L) "$prefix +${aheadSec}с ($aheadPct% вперёд)" else "$prefix +${aheadSec}с"
            if (speedKbps > 0L) parts += "↓ ${formatSpeed(speedKbps)}"
            parts += "Цель: ${formatPreloadLabel(preloadSec)}"
            if (total >= 120L && dropped > 0L) {
                val dropPct = ((dropped * 100L) / total).toInt().coerceIn(0, 100)
                if (dropPct >= 5) {
                    parts += "пропуски $dropPct%"
                }
            }
            return parts.joinToString(" · ")
        }

        fun resolveCaptionTextColorInt(key: String): Int = when (key) {
            "yellow" -> 0xFFFACC15.toInt()
            "cream" -> 0xFFFEF3C7.toInt()
            "cyan" -> 0xFF38BDF8.toInt()
            "green" -> 0xFF4ADE80.toInt()
            else -> 0xFFFFFFFF.toInt()
        }

        fun resolveCaptionTextColorCss(key: String): String = when (key) {
            "yellow" -> "#FACC15"
            "cream" -> "#FEF3C7"
            "cyan" -> "#38BDF8"
            "green" -> "#4ADE80"
            else -> "#FFFFFF"
        }

        fun resolveCaptionBgColorInt(key: String): Int = when (key) {
            "shadow" -> 0x00000000
            "dark" -> 0xD9000000.toInt()
            "cinema" -> 0xB80F172A.toInt()
            else -> 0x8C060A12.toInt()
        }

        fun resolveCaptionBgColorCss(key: String): String = when (key) {
            "shadow" -> "transparent"
            "dark" -> "rgba(0,0,0,0.85)"
            "cinema" -> "rgba(15,23,42,0.72)"
            else -> "rgba(6,10,18,0.55)"
        }

        fun resolveCaptionFontCss(key: String): String = when (key) {
            "condensed" -> "\"Roboto Condensed\", \"Arial Narrow\", sans-serif"
            "serif" -> "Georgia, \"Times New Roman\", serif"
            "mono" -> "\"Roboto Mono\", monospace"
            else -> "Roboto, \"Segoe UI\", Arial, sans-serif"
        }

        fun formatCaptionPositionLabel(key: String): String = when (key) {
            "low_mid" -> "Чуть выше (над нижней третью)"
            "top" -> "Сверху экрана"
            else -> "Внизу (как в YouTube TV)"
        }

        fun formatCaptionColorLabel(key: String): String = when (key) {
            "yellow" -> "Жёлтый (кино/ТВ)"
            "cream" -> "Кремовый (мягкий)"
            "cyan" -> "Голубой"
            "green" -> "Зелёный"
            else -> "Белый (стандарт)"
        }

        fun formatCaptionFontLabel(key: String): String = when (key) {
            "condensed" -> "Компактный ТВ (Condensed)"
            "serif" -> "С засечками (Serif)"
            "mono" -> "Моноширинный"
            else -> "Современный (Sans-Serif)"
        }

        fun formatCaptionBgLabel(key: String): String = when (key) {
            "shadow" -> "Без фона (только тень, как в ТВ)"
            "dark" -> "Плотный тёмный (85%)"
            "cinema" -> "Тёмно-синий кинотеатр"
            else -> "Полупрозрачный (55%)"
        }

        fun buildDomCaptionCss(
            style: SubtitleStyleSpec,
            isFullscreen: Boolean,
            controlsVisible: Boolean,
            wantOn: Boolean
        ): String {
            if (!wantOn) {
                return ".ytp-caption-window-container, .caption-window, .captions-text { display: none !important; }"
            }
            val scale = style.scalePercent.coerceIn(85, 175)
            val effScale = if (isFullscreen) scale else (scale * 0.86f).toInt().coerceAtLeast(78)
            val posCss = when (style.position) {
                "top" -> "top: 8px !important; bottom: auto !important;"
                "low_mid" -> when {
                    !isFullscreen -> "bottom: 24px !important; top: auto !important;"
                    controlsVisible -> "bottom: 112px !important; top: auto !important;"
                    else -> "bottom: 7% !important; top: auto !important;"
                }
                else -> when {
                    !isFullscreen -> "bottom: 1px !important; top: auto !important;"
                    controlsVisible -> "bottom: 92px !important; top: auto !important;"
                    else -> "bottom: 1.5% !important; top: auto !important;"
                }
            }
            val txtColor = resolveCaptionTextColorCss(style.textColorKey)
            val bgColor = resolveCaptionBgColorCss(style.bgKey)
            val fontCss = resolveCaptionFontCss(style.fontKey)
            val padCss = if (style.bgKey == "shadow") "0px 3px" else "2px 7px"
            val shadowCss = if (style.bgKey == "shadow") {
                "0 2px 5px rgba(0,0,0,0.98), 0 0 3px rgba(0,0,0,0.98), 1px 1px 2px rgba(0,0,0,0.95)"
            } else {
                "0 1px 3px rgba(0,0,0,0.85)"
            }
            return """
                .ytp-caption-window-container { display: block !important; visibility: visible !important; opacity: 1 !important; bottom: 0 !important; top: 0 !important; left: 0 !important; right: 0 !important; height: 100% !important; margin: 0 !important; padding: 0 !important; z-index: 10050 !important; pointer-events: none !important; }
                .caption-window, .ytp-caption-window-bottom { display: block !important; visibility: visible !important; opacity: 1 !important; $posCss left: 50% !important; transform: translateX(-50%) !important; margin: 0 !important; padding: 0 !important; width: 76% !important; max-width: 84% !important; text-align: left !important; animation: none !important; transition: none !important; background: transparent !important; font-size: ${effScale}% !important; z-index: 10050 !important; pointer-events: none !important; }
                .captions-text, .caption-visual-line { background: transparent !important; background-color: transparent !important; padding: 0 !important; margin: 0 !important; line-height: 1.24 !important; }
                .ytp-caption-segment { color: $txtColor !important; background-color: $bgColor !important; font-family: $fontCss !important; text-shadow: $shadowCss !important; padding: $padCss !important; border-radius: 4px !important; line-height: 1.24 !important; font-weight: 500 !important; }
            """.trimIndent().replace('\n', ' ')
        }

        fun formatMs(ms: Long): String {
            val totalSec = (ms / 1000L).coerceAtLeast(0L)
            val h = totalSec / 3600L
            val m = (totalSec % 3600L) / 60L
            val s = totalSec % 60L
            return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            else String.format(Locale.US, "%02d:%02d", m, s)
        }
    }
}
