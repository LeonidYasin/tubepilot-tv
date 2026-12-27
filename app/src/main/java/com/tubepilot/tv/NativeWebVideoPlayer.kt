package com.tubepilot.tv

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale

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
    private val btnSound: Button? = null
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val speeds = floatArrayOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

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
    private var availableQualities: List<String> = emptyList()
    private var userScrubbing = false
    private var pendingVolume: Float = 1.0f
    private var userExplicitMute: Boolean = false
    private var lastAutoPlayAttemptMs: Long = 0L

    private val hideFlashRunnable = Runnable { tvSeekFlash.visibility = View.GONE }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (activeVideoId.isNotBlank() && webView.visibility == View.VISIBLE) {
                syncPlaybackMetricsFromJs()
                mainHandler.postDelayed(this, 450L)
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
                    return WebResourceResponse(
                        mime,
                        "utf-8",
                        204,
                        "No Content",
                        mapOf("Access-Control-Allow-Origin" to "*"),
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
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                injectVideoOnlyIsolationJs()
            }
        }
    }

    private fun bindControls() {
        btnPlayPause.setOnClickListener { togglePlayPause() }
        btnRewind.setOnClickListener { seekByMs(-10_000L) }
        btnForward.setOnClickListener { seekByMs(10_000L) }
        btnSound?.setOnClickListener { toggleMute() }
        btnSpeed.setOnClickListener { cycleSpeed() }
        btnQuality.setOnClickListener {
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
        seekBar.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN) {
                when (keyCode) {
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
                    else -> false
                }
            } else {
                false
            }
        }
    }

    fun loadVideo(videoId: String, startSeconds: Long = 0L) {
        val clean = videoId.trim()
        if (clean.isBlank()) return
        activeVideoId = clean
        isPlaying = false
        userExplicitMute = false
        currentPositionMs = startSeconds * 1000L
        currentDurationMs = 0L
        availableQualities = emptyList()
        currentQuality = "auto"
        btnQuality.text = "📺 Авто"
        btnPlayPause.text = "⏸ Пауза"
        updateSoundButtonUi(muted = false)
        tvTime.text = "00:00 / --:--"
        seekBar.progress = 0
        lastAutoPlayAttemptMs = System.currentTimeMillis()

        val tParam = if (startSeconds > 0L) "&t=${startSeconds}s" else ""
        webView.onResume()
        webView.loadUrl("https://m.youtube.com/watch?v=$clean$tParam")
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.postDelayed(pollRunnable, 450L)
    }

    fun pauseAndStop() {
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.removeCallbacks(hideFlashRunnable)
        activeVideoId = ""
        isPlaying = false
        webView.evaluateJavascript("(function(){var v=document.querySelector('video');if(v){v.pause();v.src='';}})()", null)
        webView.loadUrl("about:blank")
    }

    fun setFullscreen(full: Boolean) {
        isFullscreen = full
        btnFullscreen.text = if (full) "◫ Выйти" else "⛶ Экран"
        onFullscreenToggleRequested(full)
    }

    fun togglePlayPause() {
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(!v)return;if(v.paused){v.play().catch(function(){});}else{v.pause();}})()",
            null
        )
    }

    fun pause() {
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(v&&!v.paused)v.pause();})()",
            null
        )
    }

    fun seekByMs(deltaMs: Long) {
        val deltaSec = deltaMs / 1000.0
        showSeekFlash(if (deltaMs >= 0) "+${deltaMs / 1000}с" else "${deltaMs / 1000}с")
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(!v)return;var d=isFinite(v.duration)?v.duration:999999;v.currentTime=Math.max(0,Math.min(d,(v.currentTime||0)+($deltaSec)));})()",
            null
        )
    }

    fun seekToMs(targetMs: Long) {
        val sec = (targetMs.coerceAtLeast(0L)) / 1000.0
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
        webView.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(v)v.playbackRate=$currentRate;})()",
            null
        )
    }

    fun setQuality(quality: String) {
        currentQuality = quality.ifBlank { "auto" }
        btnQuality.text = "📺 ${formatQualityLabel(currentQuality)}"
        val q = JSONObject.quote(currentQuality)
        webView.evaluateJavascript(
            "(function(){var p=document.getElementById('movie_player');if(p&&p.setPlaybackQualityRange){p.setPlaybackQualityRange($q,$q);}})()",
            null
        )
    }

    fun setVolume(volume: Float) {
        pendingVolume = volume.coerceIn(0f, 1f)
        applyVolumeImmediate(pendingVolume)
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
        if (!isFullscreen || event.action != KeyEvent.ACTION_DOWN) return false
        return when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                if (controlsBar.visibility != View.VISIBLE) {
                    seekByMs(-10_000L)
                    true
                } else false
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (controlsBar.visibility != View.VISIBLE) {
                    seekByMs(10_000L)
                    true
                } else false
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (controlsBar.visibility != View.VISIBLE) {
                    togglePlayPause()
                    true
                } else false
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (controlsBar.visibility != View.VISIBLE) {
                    controlsBar.visibility = View.VISIBLE
                    btnPlayPause.requestFocus()
                    true
                } else false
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
        val now = System.currentTimeMillis()
        val tryKickPlay = (now - lastAutoPlayAttemptMs < 14_000L)
        val wantMuted = userExplicitMute || pendingVolume <= 0.01f
        val wantVol = if (wantMuted) 0f else pendingVolume.coerceIn(0f, 1f)
        webView.evaluateJavascript(
            """
            (function(){
              var v = document.querySelector('video');
              var p = document.getElementById('movie_player');
              if (!v) return '';
              if (!$wantMuted) {
                var u = document.querySelector('.ytp-unmute, button.ytp-unmute, button[aria-label*="Включить звук" i], button[aria-label*="Unmute" i]');
                if (u) { try { u.click(); } catch(_) {} }
                if (p && p.isMuted && p.isMuted() && p.unMute) { try { p.unMute(); } catch(_) {} }
                if (v.muted) { try { v.muted = false; } catch(_) {} }
                if (Math.abs((v.volume || 1) - $wantVol) > 0.03) { try { v.volume = $wantVol; } catch(_) {} }
              } else {
                if (!v.muted) { try { v.muted = true; } catch(_) {} }
              }
              if ($tryKickPlay && v.paused && v.readyState >= 1 && (v.currentTime || 0) < 0.8) {
                try {
                  var lp = document.querySelector('.ytp-large-play-button, button[aria-label*="Воспроизвести" i], button[aria-label*="Play" i]');
                  if (lp) lp.click();
                  if (p && p.playVideo) p.playVideo();
                  v.play().catch(function(){
                    if (!$wantMuted) {
                      v.muted = true;
                      v.play().then(function(){ v.muted = false; }).catch(function(){});
                    }
                  });
                } catch(_) {}
              }
              var q = (p && p.getAvailableQualityLevels) ? p.getAvailableQualityLevels() : [];
              var curQ = (p && p.getPlaybackQuality) ? p.getPlaybackQuality() : 'auto';
              return JSON.stringify({
                posMs: Math.round((v.currentTime || 0) * 1000),
                durMs: isFinite(v.duration) ? Math.round(v.duration * 1000) : 0,
                playing: !v.paused && !v.ended,
                ended: !!v.ended,
                muted: !!v.muted,
                rate: v.playbackRate || 1,
                curQ: curQ,
                quals: q
              });
            })()
            """.trimIndent()
        ) { raw ->
            val json = runCatching {
                val unwrapped = org.json.JSONTokener(raw ?: "\"\"").nextValue()?.toString().orEmpty()
                if (unwrapped.startsWith("{")) JSONObject(unwrapped) else null
            }.getOrNull() ?: return@evaluateJavascript

            val posMs = json.optLong("posMs", 0L).coerceAtLeast(0L)
            val durMs = json.optLong("durMs", 0L).coerceAtLeast(0L)
            val playing = json.optBoolean("playing", false)
            val ended = json.optBoolean("ended", false)
            val muted = json.optBoolean("muted", false)
            val rate = json.optDouble("rate", 1.0).toFloat()
            val curQ = json.optString("curQ", "auto").ifBlank { "auto" }
            val qArr = json.optJSONArray("quals") ?: JSONArray()
            val quals = (0 until qArr.length()).mapNotNull { qArr.optString(it).takeIf { s -> s.isNotBlank() && s != "auto" } }

            val wasEnded = ended && !isPlaying && durMs > 0L && posMs >= durMs - 800L
            currentPositionMs = posMs
            currentDurationMs = durMs
            isPlaying = playing
            currentRate = rate
            if (quals.isNotEmpty()) availableQualities = quals
            if (curQ.isNotBlank()) currentQuality = curQ

            btnPlayPause.text = if (playing) "⏸ Пауза" else "▶ Пуск"
            updateSoundButtonUi(userExplicitMute || muted)
            if (!userScrubbing) {
                seekBar.progress = if (durMs > 0L) ((posMs * 1000L) / durMs).toInt().coerceIn(0, 1000) else 0
                tvTime.text = "${formatMs(posMs)} / ${if (durMs > 0L) formatMs(durMs) else "--:--"}"
            }
            btnQuality.text = "📺 ${formatQualityLabel(currentQuality)}"
            onStateTelemetry(activeVideoId, posMs, durMs, playing, rate)
            if (wasEnded) {
                onPlaybackEnded()
            }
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
                $tvCodecGuard
                var ensure = function(){
                  if (document.getElementById('__tp_video_only_css')) return;
                  var host = document.head || document.documentElement;
                  if (!host) return;
                  var st = document.createElement('style');
                  st.id = '__tp_video_only_css';
                  st.textContent =
                    'html, body { background: #000 !important; overflow: hidden !important; margin: 0 !important; padding: 0 !important; }' +
                    'ytm-mobile-topbar-renderer, ytm-watch-next-secondary-results-renderer, ytm-item-section-renderer, .related-chips-slot-wrapper, ytm-slim-video-metadata-section-renderer, ytm-engagement-panel-section-list-renderer, #player-control-overlay, .player-controls-content, ytm-pivot-bar-renderer, bottom-sheet-container, .ytp-chrome-top, .ytp-chrome-bottom, .ytp-gradient-top, .ytp-gradient-bottom, .ytp-watermark { display: none !important; }' +
                    '.ytp-unmute { opacity: 0 !important; pointer-events: none !important; }' +
                    '#player-container-id, #player, #movie_player, .html5-video-player, video.html5-main-video { position: fixed !important; inset: 0 !important; width: 100vw !important; height: 100vh !important; max-height: 100vh !important; z-index: 9999 !important; background: #000 !important; }' +
                    'video.html5-main-video { object-fit: contain !important; }';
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

    private inner class PlayerJsBridge {
        @JavascriptInterface
        fun onEvent(type: String) {
            mainHandler.post {
                if (type == "ended") onPlaybackEnded()
            }
        }
    }

    companion object {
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
