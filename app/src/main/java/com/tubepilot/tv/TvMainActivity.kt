package com.tubepilot.tv

import android.Manifest
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.text.InputType
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.View
import android.webkit.CookieManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure Android TV Leanback Activity modeled on TunXBox MainActivityTv:
 * hosts BrowseSupportFragment (`TvBrowseFragment`), Leanback collections, isolated Watch player,
 * AI summaries, Live TTS voice dubbing, and shared :8778 Telemetry/OTA backend.
 */
class TvMainActivity : FragmentActivity(), TextToSpeech.OnInitListener {

    lateinit var prefs: AppPrefs
        private set
    lateinit var summaryCache: SummaryCacheStore
        private set
    lateinit var jsOverrides: JsOverrideManager
        private set
    lateinit var webAiPool: WebAiPoolManager
        private set
    lateinit var thumbLoader: ThumbnailLoader
        private set

    val streamHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
    val innerTubeClient: YouTubeInnerTubeClient by lazy {
        YouTubeInnerTubeClient(
            httpClient = streamHttpClient,
            cookieProvider = {
                runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
            },
            hlProvider = { prefs.youtubeHl },
            glProvider = { prefs.youtubeGl },
            onDeviceRecsProvider = { prefs.onDeviceRecommendationsEnabled },
            visitorDataGetter = { prefs.deviceVisitorData },
            visitorDataSetter = { v -> prefs.deviceVisitorData = v },
            recentWatchedProvider = { prefs.getRecentWatchedVideoIds() }
        )
    }
    private val directApiClient = DirectApiClient()
    private val tunXboxClient = TunXboxClient()
    private val credentialVault by lazy { CredentialVault(this) }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val seq = AtomicLong(1L)

    private lateinit var tvContainer: FrameLayout
    private lateinit var tvPoolContainer: FrameLayout
    private lateinit var tvClockOverlay: View
    private lateinit var rightDockOverlay: FrameLayout
    private lateinit var rightDockPanel: LinearLayout
    private lateinit var tvDockTitle: TextView
    private lateinit var tvDockSub: TextView
    private lateinit var dockActionsPane: View
    private lateinit var dockReaderPane: LinearLayout
    private lateinit var btnDockWatch: Button
    private lateinit var btnDockTldr: Button
    private lateinit var btnDockDetailed: Button
    private lateinit var btnDockFull: Button
    private lateinit var btnDockTranscript: Button
    private lateinit var btnDockPlaylist: Button
    private lateinit var btnDockFavorite: Button
    private lateinit var btnDockDislike: Button
    private lateinit var btnDockNotInterested: Button
    private lateinit var btnDockHideChannel: Button
    private lateinit var btnDockCloseMenu: Button

    private lateinit var svSumBody: ScrollView
    private lateinit var tvSumBody: TextView
    private lateinit var btnSumWatch: Button
    private lateinit var btnSumTts: Button
    private lateinit var btnSumExpand: Button
    private lateinit var btnSumClose: Button
    private lateinit var btnSumTldr: Button
    private lateinit var btnSumDetailed: Button
    private lateinit var btnSumFull: Button
    private lateinit var btnSumTimestamps: Button
    private lateinit var btnSumTranscript: Button
    private lateinit var btnSumAsk: Button
    private lateinit var btnSumSolveCaptcha: Button

    private var summaryVideo: YouTubeFeedParser.NativeVideoItem? = null
    private var summaryPreset: String = "tldr"
    private var summaryRawText: String = ""
    private var summaryExpanded: Boolean = false
    private var dockReturnFocusView: View? = null
    private var summaryJob: Job? = null
    private val transcriptLruCache = android.util.LruCache<String, YouTubeTranscriptClient.TranscriptResult>(24)
    private var bgWatchPrefetchJob: Job? = null
    private var bgRecsPrefetchJob: Job? = null
    private var bgVideoPrefetchJob: Job? = null
    @Volatile
    private var rateLimitBackoffUntilMs: Long = 0L
    private val prefetchFailedIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var lastDockBaseStatus: String = ""

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isReadingAloud = false
    private var liveSubJob: Job? = null
    private var liveSubVideoId = ""
    private var liveSubCues: List<SubtitleCueMatcher.CueSegment> = emptyList()
    private var liveSubLastIdx = -1
    private var liveSubLastPosMs = -1L
    private var liveSubLoadingVideoId = ""
    private val pendingTtsIds = ConcurrentHashMap.newKeySet<String>()

    private var activeDialogEditText: java.lang.ref.WeakReference<EditText>? = null
    private var activeDialogTextCallback: ((String) -> Unit)? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var voiceCallback: ((String) -> Unit)? = null
    private var voicePermCallback: (() -> Unit)? = null
    private val voicePermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        TelemetryLogBuffer.record("VOICE", "RECORD_AUDIO granted=$granted")
        val cb = voicePermCallback
        voicePermCallback = null
        cb?.invoke()
    }
    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
            ?: data?.getStringArrayListExtra(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
            ?: ""
        TelemetryLogBuffer.record("VOICE", "ActivityResult code=${res.resultCode} spokenLen=${spoken.length}")
        val cb = voiceCallback
        voiceCallback = null
        if (spoken.isNotBlank()) {
            cb?.invoke(spoken)
        } else {
            toast("Речь не распознана (code=${res.resultCode}). Попробуйте встроенную клавиатуру или микрофон.")
        }
    }

    private var switchingMode = false
    private var inSyntheticKeyDispatch = false
    private var dpadActionRunning = false
    private var dpadPostFrameGate = false
    private var dpadAcceptAfterEventTimeMs = 0L
    private var lastDpadRepeatAcceptedAtMs = 0L
    private val absorbedDpadKeyCodes = HashSet<Int>()
    private var markdownJob: Job? = null
    private var lastStreamFormatAtMs: Long = 0L
    private var longBackTriggered = false
    private val longBackRunnable = Runnable {
        longBackTriggered = true
        val frag = currentFragment()
        if (frag is TvBrowseFragment) {
            frag.selectedVideoItem?.let { showVideoOptionsDialog(it) } ?: showTvSettingsDialog()
        } else {
            showTvSettingsDialog()
        }
    }

    private val telemetryBackend = TvTelemetryBackend()

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = AppPrefs(this)
        AdTrackBlocker.enabled = prefs.adBlockerEnabled
        if (prefs.phoneMode && !intent.getBooleanExtra("force_tv_mode", false)) {
            switchingMode = true
            startActivity(Intent(this, MainActivity::class.java).apply {
                putExtra("force_phone_mode", true)
            })
            finish()
            return
        }
        if (intent.getBooleanExtra("force_tv_mode", false)) {
            prefs.phoneMode = false
        }

        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tv_main)

        summaryCache = SummaryCacheStore(this)
        jsOverrides = JsOverrideManager(filesDir) { loadAsset(it) }
        jsOverrides.ensureForBuild(BuildConfig.VERSION_CODE)
        thumbLoader = ThumbnailLoader(streamHttpClient)
        tvContainer = findViewById(R.id.tvContainer)
        tvPoolContainer = findViewById(R.id.tvWebAiPoolContainer)
        tvClockOverlay = findViewById(R.id.tvClockOverlay)
        syncClockVisibility()
        webAiPool = WebAiPoolManager(
            context = this,
            poolContainer = tvPoolContainer,
            prefs = prefs,
            desktopUserAgent = DESKTOP_UA,
            bridgeAssetJsProvider = { jsOverrides.loadModule("webai_bridge.js") },
            navAssetJsProvider = { jsOverrides.loadModule("tv_nav.js") },
            keepPoolWebViewsVisible = true
        )
        tts = TextToSpeech(this, this)

        bindSummaryOverlay()

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.tvContainer, TvBrowseFragment(), "browse")
                .commit()
        }

        TelemetryKeepAliveService.attachBackend(this, prefs, telemetryBackend)
        TelemetryLogBuffer.record("TV_LB", "TubePilot TV Leanback Mode started (v${BuildConfig.VERSION_NAME})")
        ApkPushInstaller.setForegroundActivity(this, true)
        ApkPushInstaller.checkPendingUpdateOnResume(this, intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ApkPushInstaller.checkPendingUpdateOnResume(this, intent)
    }

    override fun onResume() {
        super.onResume()
        ApkPushInstaller.setForegroundActivity(this, true)
        TelemetryKeepAliveService.attachBackend(this, prefs, telemetryBackend)
        ApkPushInstaller.checkPendingUpdateOnResume(this, intent)
        browseFragment()?.refreshStaticRows()
        syncClockVisibility()
        if (prefs.liveSubtitleTtsEnabled) startLiveSubtitleLoop()
    }

    override fun onPause() {
        ApkPushInstaller.setForegroundActivity(this, false)
        super.onPause()
    }

    fun onOtaUpdateStaged() {
        mainHandler.post {
            browseFragment()?.refreshStaticRows()
        }
    }

    override fun onDestroy() {
        ApkPushInstaller.setForegroundActivity(this, false)
        liveSubJob?.cancel()
        bgWatchPrefetchJob?.cancel()
        bgRecsPrefetchJob?.cancel()
        bgVideoPrefetchJob?.cancel()
        summaryJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        if (!switchingMode && isFinishing) {
            TelemetryKeepAliveService.stop(this)
        }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        tts?.stop()
        tts?.shutdown()
        if (::webAiPool.isInitialized) webAiPool.destroyAll()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            TelemetryLogBuffer.record("KEY", "TV keyCode=$code (${KeyEvent.keyCodeToString(code)})")
        }

        val isNavGateKey = code == KeyEvent.KEYCODE_DPAD_UP ||
            code == KeyEvent.KEYCODE_DPAD_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_LEFT ||
            code == KeyEvent.KEYCODE_DPAD_RIGHT ||
            code == KeyEvent.KEYCODE_DPAD_CENTER ||
            code == KeyEvent.KEYCODE_ENTER ||
            code == KeyEvent.KEYCODE_NUMPAD_ENTER ||
            code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            code == KeyEvent.KEYCODE_MENU

        if (!inSyntheticKeyDispatch && isNavGateKey) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val blockedByBusy = dpadActionRunning || dpadPostFrameGate || event.eventTime < dpadAcceptAfterEventTimeMs
                val throttledRepeat = event.repeatCount > 0 && (event.eventTime - lastDpadRepeatAcceptedAtMs) < 110L
                if (blockedByBusy || throttledRepeat) {
                    if (event.repeatCount == 0) absorbedDpadKeyCodes.add(code)
                    return true
                }
                absorbedDpadKeyCodes.remove(code)
                if (event.repeatCount > 0) {
                    lastDpadRepeatAcceptedAtMs = event.eventTime
                }
                dpadActionRunning = true
                dpadPostFrameGate = true
                return try {
                    dispatchKeyBody(event)
                } finally {
                    dpadActionRunning = false
                    val doneAt = SystemClock.uptimeMillis()
                    dpadAcceptAfterEventTimeMs = doneAt + 32L
                    val decor = window?.decorView
                    if (decor != null) {
                        decor.post {
                            dpadPostFrameGate = false
                            dpadAcceptAfterEventTimeMs = maxOf(dpadAcceptAfterEventTimeMs, SystemClock.uptimeMillis())
                        }
                    } else {
                        dpadPostFrameGate = false
                    }
                }
            } else if (event.action == KeyEvent.ACTION_UP) {
                if (absorbedDpadKeyCodes.remove(code) || dpadActionRunning) {
                    return true
                }
            }
        }
        return dispatchKeyBody(event)
    }

    private fun dispatchKeyBody(event: KeyEvent): Boolean {
        val code = event.keyCode

        if (code == KeyEvent.KEYCODE_VOLUME_UP && event.action == KeyEvent.ACTION_DOWN) {
            watchFragment()?.webPlayer?.ensureUnmuted()
        } else if (code == KeyEvent.KEYCODE_VOLUME_MUTE && event.action == KeyEvent.ACTION_DOWN) {
            watchFragment()?.webPlayer?.toggleMute()
        }

        if (code == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    longBackTriggered = false
                    mainHandler.removeCallbacks(longBackRunnable)
                    mainHandler.postDelayed(longBackRunnable, 550L)
                }
            } else if (event.action == KeyEvent.ACTION_UP) {
                mainHandler.removeCallbacks(longBackRunnable)
                if (longBackTriggered) {
                    longBackTriggered = false
                    return true
                }
                if (handleBackPress()) return true
                return super.onKeyDown(code, event)
            }
            return true
        }

        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && event.action == KeyEvent.ACTION_UP) {
            val wf = watchFragment()
            if (wf != null) {
                wf.webPlayer?.togglePlayPause()
                return true
            }
        }

        if (rightDockOverlay.visibility == View.VISIBLE) {
            val wf = watchFragment()
            val focused = window?.decorView?.findFocus() ?: currentFocus
            val inRightDock = focused != null && isDescendantOf(focused, rightDockPanel)
            if (inRightDock) {
                if (handleSumDockKey(event)) return true
                if (!summaryExpanded && wf != null &&
                    event.action == KeyEvent.ACTION_DOWN &&
                    code == KeyEvent.KEYCODE_DPAD_LEFT
                ) {
                    val nextInside = focused?.let { rightDockPanel.focusSearch(it, View.FOCUS_LEFT) }
                    if (nextInside == null || nextInside === focused || !isDescendantOf(nextInside, rightDockPanel)) {
                        wf.focusPlayPauseButton()
                        return true
                    }
                }
                if (super.dispatchKeyEvent(event)) return true
                if (inSyntheticKeyDispatch && event.action == KeyEvent.ACTION_DOWN && tryMoveTvFocus(code)) return true
                return false
            } else if (!summaryExpanded && wf != null && focused != null && isDescendantOf(focused, tvContainer)) {
                if (event.action == KeyEvent.ACTION_DOWN &&
                    code == KeyEvent.KEYCODE_DPAD_RIGHT &&
                    focused !is android.widget.SeekBar
                ) {
                    val nextInWatch = tvContainer.focusSearch(focused, View.FOCUS_RIGHT)
                    if (nextInWatch == null || nextInWatch === focused || !isDescendantOf(nextInWatch, tvContainer)) {
                        focusRightDockPrimary()
                        return true
                    }
                }
            }
        }

        val wf = watchFragment()
        if (wf != null && wf.handleKeyEvent(event)) {
            return true
        }
        val bfActive = currentFragment() as? TvBrowseFragment
        if (bfActive != null && bfActive.handleBrowseKey(event)) {
            return true
        }

        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && event.action == KeyEvent.ACTION_UP) {
            if (wf != null) {
                wf.webPlayer?.togglePlayPause()
                return true
            }
            val bf = browseFragment()
            val sel = bf?.selectedVideoItem
            if (bf != null && sel != null) {
                openWatch(sel)
                return true
            }
        }

        if (code == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) {
            val bf = browseFragment()
            val sel = bf?.selectedVideoItem
            if (wf != null && wf.activeVideo != null) {
                summarizeVideo(wf.activeVideo!!, preset = "tldr")
            } else if (bf != null && sel != null) {
                showVideoOptionsDialog(sel)
            } else {
                showTvSettingsDialog()
            }
            return true
        }

        if (super.dispatchKeyEvent(event)) return true
        if (inSyntheticKeyDispatch && event.action == KeyEvent.ACTION_DOWN && tryMoveTvFocus(code)) return true
        return false
    }

    private fun tryMoveTvFocus(code: Int): Boolean {
        val dir = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
            else -> 0
        }
        if (dir == 0) return false
        val root = window?.decorView as? android.view.ViewGroup ?: return false
        val focused = root.findFocus() ?: return false
        val next = focused.focusSearch(dir)
            ?: android.view.FocusFinder.getInstance().findNextFocus(root, focused, dir)
        return next != null && next !== focused && next.requestFocus(dir)
    }

    private fun handleBackPress(): Boolean {
        if (rightDockOverlay.visibility == View.VISIBLE) {
            closeRightDock()
            return true
        }
        val wf = watchFragment()
        if (wf != null) {
            if (wf.handleBack()) return true
            exitWatchToPrevious()
            return true
        }
        val bfActive = currentFragment() as? TvBrowseFragment
        if (bfActive != null && bfActive.handleBack()) {
            return true
        }
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
            return true
        }
        return false
    }

    private fun currentFragment(): Fragment? =
        supportFragmentManager.fragments.lastOrNull { it.id == R.id.tvContainer && it.isVisible }
            ?: supportFragmentManager.findFragmentById(R.id.tvContainer)

    private fun browseFragment(): TvBrowseFragment? =
        supportFragmentManager.findFragmentByTag("browse") as? TvBrowseFragment

    private fun watchFragment(): TvWatchFragment? = currentFragment() as? TvWatchFragment

    fun returnDestinationLabel(): String {
        val list = supportFragmentManager.fragments.filter { it.id == R.id.tvContainer }
        val target = if (list.size >= 2) list[list.size - 2] else list.firstOrNull()
        return when (target) {
            is TvCollectionFragment -> target.shortBackLabel()
            is TvBrowseFragment -> "К главной"
            else -> "К списку"
        }
    }

    fun exitWatchToPrevious() {
        val dest = returnDestinationLabel()
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
        }
        toast("◀ Возврат: $dest")
    }

    fun openCollection(mode: TvCollectionFragment.Mode, playlistId: String = "", playlistTitle: String = "") {
        closeRightDock()
        val tx = supportFragmentManager.beginTransaction()
        currentFragment()?.let { tx.hide(it) }
        tx.add(R.id.tvContainer, TvCollectionFragment.newInstance(mode, playlistId, playlistTitle), "col_${mode.name}")
            .addToBackStack("col_${mode.name}")
            .commit()
    }

    fun openPlaylist(pl: YouTubeFeedParser.NativePlaylistItem) {
        openCollection(TvCollectionFragment.Mode.PLAYLIST_ITEMS, pl.playlistId, pl.title)
    }

    fun getCachedTranscript(videoId: String): YouTubeTranscriptClient.TranscriptResult? {
        if (videoId.isBlank()) return null
        return synchronized(transcriptLruCache) {
            transcriptLruCache.get(videoId)?.takeIf { it.ok && it.cues.isNotEmpty() }
        }
    }

    fun cacheTranscript(tr: YouTubeTranscriptClient.TranscriptResult) {
        if (tr.ok && tr.videoId.isNotBlank() && tr.cues.isNotEmpty()) {
            synchronized(transcriptLruCache) {
                transcriptLruCache.put(tr.videoId, tr)
            }
        }
    }

    private suspend fun waitUntilPlaybackHealthy(minBufferAheadMs: Long, maxWaitMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            var busy = false
            val checkLatch = CompletableDeferred<Boolean>()
            mainHandler.post {
                val player = watchFragment()?.webPlayer
                busy = player != null && player.isPlaying && (player.isBuffering || player.bufferAheadMs < minBufferAheadMs)
                checkLatch.complete(busy)
            }
            val isBusy = runCatching { checkLatch.await() }.getOrDefault(false)
            if (!isBusy) return true
            delay(500L)
        }
        return false
    }

    fun scheduleWatchTranscriptPrefetch(item: YouTubeFeedParser.NativeVideoItem) {
        val vid = item.videoId
        if (vid.isBlank() || !prefs.autoPrefetchTranscript) return
        if (getCachedTranscript(vid) != null || prefetchFailedIds.contains(vid)) return
        bgWatchPrefetchJob?.cancel()
        bgWatchPrefetchJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(1_400L)
            if (getCachedTranscript(vid) != null) return@launch
            val waitNow = rateLimitBackoffUntilMs - System.currentTimeMillis()
            if (waitNow > 0L) delay(waitNow.coerceAtMost(60_000L))
            waitUntilPlaybackHealthy(minBufferAheadMs = 6_000L, maxWaitMs = 12_000L)
            if (watchFragment()?.activeVideo?.videoId != vid) return@launch
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
            val lang = prefs.youtubeHl.ifBlank { prefs.liveTtsTargetLang }
            val tr = YouTubeTranscriptClient.fetchTranscript(
                httpClient = streamHttpClient,
                innerTubeClient = innerTubeClient,
                cookieProvider = { cookies },
                videoId = vid,
                fallbackTitle = item.title,
                preferredLang = lang,
                includeTimestamps = prefs.includeTimestamps,
                translateToTarget = true
            )
            if (tr.ok && tr.cues.isNotEmpty()) {
                cacheTranscript(tr)
                TelemetryLogBuffer.record("SUB_PREFETCH", "Watch prefetched $vid (${tr.cues.size} cues, ${tr.language})")
                withContext(Dispatchers.Main) {
                    watchFragment()?.onBackgroundTranscriptLoaded(tr)
                }
            } else {
                if (tr.catalog.tracks.isNotEmpty() || tr.catalog.translationLanguages.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        watchFragment()?.updateServerCaptionCatalog(tr.catalog, vid)
                    }
                }
                if (tr.error.contains("429") || tr.error.contains("403")) {
                    rateLimitBackoffUntilMs = System.currentTimeMillis() + 60_000L
                    prefetchFailedIds.add(vid)
                }
            }
        }
    }

    fun scheduleRecommendationsTranscriptPrefetch(items: List<YouTubeFeedParser.NativeVideoItem>) {
        if (!prefs.autoPrefetchTranscript || items.isEmpty()) return
        val candidates = items.distinctBy { it.videoId }.take(6)
        bgRecsPrefetchJob?.cancel()
        bgRecsPrefetchJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(3_000L)
            val lang = prefs.youtubeHl.ifBlank { prefs.liveTtsTargetLang }
            for (item in candidates) {
                if (!isActive) break
                val vid = item.videoId
                if (vid.isBlank() || getCachedTranscript(vid) != null || prefetchFailedIds.contains(vid)) continue
                val waitBackoff = rateLimitBackoffUntilMs - System.currentTimeMillis()
                if (waitBackoff > 0L) delay(waitBackoff.coerceAtMost(60_000L))
                val healthy = waitUntilPlaybackHealthy(minBufferAheadMs = 8_000L, maxWaitMs = 15_000L)
                if (!healthy) {
                    delay(4_000L)
                    if (!waitUntilPlaybackHealthy(minBufferAheadMs = 6_000L, maxWaitMs = 8_000L)) {
                        continue
                    }
                }
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
                val tr = YouTubeTranscriptClient.fetchTranscript(
                    httpClient = streamHttpClient,
                    innerTubeClient = innerTubeClient,
                    cookieProvider = { cookies },
                    videoId = vid,
                    fallbackTitle = item.title,
                    preferredLang = lang,
                    includeTimestamps = true,
                    translateToTarget = true
                )
                if (tr.ok && tr.cues.isNotEmpty()) {
                    cacheTranscript(tr)
                    TelemetryLogBuffer.record("SUB_PREFETCH", "Rec prefetched $vid (${tr.cues.size} cues, ${tr.language})")
                } else {
                    if (tr.error.contains("429") || tr.error.contains("403")) {
                        rateLimitBackoffUntilMs = System.currentTimeMillis() + 60_000L
                    }
                    prefetchFailedIds.add(vid)
                }
                delay(2_200L)
            }
        }
    }

    fun scheduleIdleVideoPrefetch(items: List<YouTubeFeedParser.NativeVideoItem>) {
        bgVideoPrefetchJob?.cancel()
        if (!prefs.idleVideoPrefetchEnabled || items.isEmpty()) return
        val candidates = items.distinctBy { it.videoId }.take(4)
        bgVideoPrefetchJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(3_200L)
            for (item in candidates) {
                if (!isActive || !prefs.idleVideoPrefetchEnabled) break
                val vid = item.videoId
                if (vid.isBlank()) continue
                // Yield immediately if user entered Watch playback so bandwidth goes strictly to active stream
                if (watchFragment() != null) {
                    delay(4_000L)
                    if (watchFragment() != null) continue
                }
                val waitBackoff = rateLimitBackoffUntilMs - System.currentTimeMillis()
                if (waitBackoff > 0L) delay(waitBackoff.coerceAtMost(60_000L))
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                val res = YouTubeStreamResolver.fetchFromInnertube(
                    httpClient = streamHttpClient,
                    videoId = vid,
                    preferredMaxHeight = 1080
                )
                val streams = res.getOrNull() ?: continue
                streams.selectedVideo?.url?.let { vUrl ->
                    VideoCacheManager.prefetchHeadBytes(
                        context = this@TvMainActivity,
                        httpClient = streamHttpClient,
                        uriStr = vUrl,
                        maxBytes = 1_250_000L
                    )
                }
                streams.audio?.url?.let { aUrl ->
                    VideoCacheManager.prefetchHeadBytes(
                        context = this@TvMainActivity,
                        httpClient = streamHttpClient,
                        uriStr = aUrl,
                        maxBytes = 196_608L
                    )
                }
                TelemetryLogBuffer.record(
                    "VID_PREFETCH",
                    "Warmed $vid (${streams.selectedVideo?.label ?: "none"} start)"
                )
                delay(2_600L)
            }
        }
    }

    fun markBrowseHomeStale() {
        browseFragment()?.markHomeRefreshPending()
    }

    fun openWatch(item: YouTubeFeedParser.NativeVideoItem, startSec: Long = 0L) {
        bgVideoPrefetchJob?.cancel()
        closeRightDock()
        val existing = watchFragment()
        if (existing != null) {
            existing.openVideo(item, startSec)
            return
        }
        val tx = supportFragmentManager.beginTransaction()
        currentFragment()?.let { tx.hide(it) }
        tx.add(R.id.tvContainer, TvWatchFragment.newInstance(item, startSec), "watch")
            .addToBackStack("watch")
            .commit()
    }

    fun showVideoOptionsDialog(item: YouTubeFeedParser.NativeVideoItem) {
        showVideoSideDock(item)
    }

    fun showVideoSideDock(item: YouTubeFeedParser.NativeVideoItem) {
        summaryVideo = item
        dockReturnFocusView = window?.decorView?.findFocus()
        summaryExpanded = false
        tvDockTitle.text = item.title
        tvDockSub.text = listOf(item.channelName, item.metaText, item.durationText)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
            .ifBlank { "Выберите действие (картинка остаётся слева)" }
        dockActionsPane.visibility = View.VISIBLE
        dockReaderPane.visibility = View.GONE
        btnDockNotInterested.visibility = if (item.notInterestedToken.isNotBlank()) View.VISIBLE else View.GONE
        btnDockHideChannel.visibility = if (item.dontRecommendChannelToken.isNotBlank()) View.VISIBLE else View.GONE
        rightDockOverlay.visibility = View.VISIBLE
        applyRightDockSize()
        btnDockWatch.post { btnDockWatch.requestFocus() }
    }

    private fun bindSummaryOverlay() {
        rightDockOverlay = findViewById(R.id.tvRightDockOverlay)
        rightDockPanel = findViewById(R.id.tvRightDockPanel)
        tvDockTitle = findViewById(R.id.tvDockHeaderTitle)
        tvDockSub = findViewById(R.id.tvDockHeaderSub)
        dockActionsPane = findViewById(R.id.tvDockActionsPane)
        dockReaderPane = findViewById(R.id.tvDockReaderPane)

        btnDockWatch = findViewById(R.id.btnDockWatch)
        btnDockTldr = findViewById(R.id.btnDockTldr)
        btnDockDetailed = findViewById(R.id.btnDockDetailed)
        btnDockFull = findViewById(R.id.btnDockFull)
        btnDockTranscript = findViewById(R.id.btnDockTranscript)
        btnDockPlaylist = findViewById(R.id.btnDockPlaylist)
        btnDockFavorite = findViewById(R.id.btnDockFavorite)
        btnDockDislike = findViewById(R.id.btnDockDislike)
        btnDockNotInterested = findViewById(R.id.btnDockNotInterested)
        btnDockHideChannel = findViewById(R.id.btnDockHideChannel)
        btnDockCloseMenu = findViewById(R.id.btnDockCloseMenu)

        svSumBody = findViewById(R.id.svSumBody)
        tvSumBody = findViewById(R.id.tvSumBody)
        svSumBody.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        svSumBody.setOnFocusChangeListener { _, _ -> updateSumScrollStatus() }
        svSumBody.viewTreeObserver.addOnScrollChangedListener {
            if (::svSumBody.isInitialized && svSumBody.hasFocus()) {
                updateSumScrollStatus()
            }
        }
        btnSumWatch = findViewById(R.id.btnSumWatch)
        btnSumTts = findViewById(R.id.btnSumTts)
        btnSumExpand = findViewById(R.id.btnSumExpand)
        btnSumClose = findViewById(R.id.btnSumClose)
        btnSumTldr = findViewById(R.id.btnSumTldr)
        btnSumDetailed = findViewById(R.id.btnSumDetailed)
        btnSumFull = findViewById(R.id.btnSumFull)
        btnSumTimestamps = findViewById(R.id.btnSumTimestamps)
        btnSumTranscript = findViewById(R.id.btnSumTranscript)
        btnSumAsk = findViewById(R.id.btnSumAsk)
        btnSumSolveCaptcha = findViewById(R.id.btnSumSolveCaptcha)
        btnSumSolveCaptcha.setOnClickListener {
            val prov = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
            switchToPhoneMode(openAiProviderId = prov.id, enableMouseMode = true)
        }

        btnDockWatch.setOnClickListener { summaryVideo?.let { openWatch(it) } }
        btnDockTldr.setOnClickListener { summaryVideo?.let { summarizeVideo(it, "tldr") } }
        btnDockDetailed.setOnClickListener { summaryVideo?.let { summarizeVideo(it, "detailed") } }
        btnDockFull.setOnClickListener { summaryVideo?.let { summarizeVideo(it, "full") } }
        btnDockTranscript.setOnClickListener { summaryVideo?.let { readTranscriptOnly(it) } }
        btnDockPlaylist.setOnClickListener { summaryVideo?.let { showAddToPlaylistDialog(it) } }
        btnDockFavorite.setOnClickListener {
            summaryVideo?.let {
                prefs.addBookmark(it.title, it.watchUrl)
                browseFragment()?.refreshStaticRows()
                toast("Сохранено в Избранное")
            }
            closeRightDock()
        }
        btnDockDislike.setOnClickListener {
            val item = summaryVideo ?: return@setOnClickListener
            closeRightDock()
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    innerTubeClient.rateVideo(item.videoId, YouTubeInnerTubeClient.VideoRating.DISLIKE)
                }
                res.onSuccess { toast("👎 Отправлено в YouTube: Не нравится") }
                    .onFailure { err -> toast("Ошибка оценки YouTube: ${err.message}") }
            }
        }
        btnDockNotInterested.setOnClickListener {
            val item = summaryVideo ?: return@setOnClickListener
            val tok = item.notInterestedToken
            closeRightDock()
            if (tok.isBlank()) {
                toast("Токен «Не интересует» доступен только для рекомендаций главной ленты")
                return@setOnClickListener
            }
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) { innerTubeClient.sendFeedback(tok) }
                res.onSuccess {
                    browseFragment()?.removeDismissedVideo(item.videoId)
                    toast("🚫 Отправлено в YouTube: Не интересует")
                }.onFailure { err ->
                    toast("Ошибка YouTube feedback: ${err.message}")
                }
            }
        }
        btnDockHideChannel.setOnClickListener {
            val item = summaryVideo ?: return@setOnClickListener
            val tok = item.dontRecommendChannelToken
            closeRightDock()
            if (tok.isBlank()) {
                toast("Токен «Не рекомендовать канал» недоступен для этой карточки")
                return@setOnClickListener
            }
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) { innerTubeClient.sendFeedback(tok) }
                res.onSuccess {
                    browseFragment()?.removeDismissedChannel(item.channelName)
                    val ch = item.channelName.trim()
                    toast(if (ch.isNotBlank()) "🔇 YouTube: не рекомендовать $ch" else "🔇 Отправлено в YouTube: не рекомендовать канал")
                }.onFailure { err ->
                    toast("Ошибка YouTube feedback: ${err.message}")
                }
            }
        }
        btnDockCloseMenu.setOnClickListener { closeRightDock() }

        btnSumClose.setOnClickListener { closeRightDock() }
        btnSumWatch.setOnClickListener {
            val wf = watchFragment()
            if (wf != null) {
                closeRightDock()
            } else {
                summaryVideo?.let { openWatch(it) }
            }
        }
        btnSumTts.setOnClickListener {
            if (isReadingAloud) {
                stopTtsReading()
            } else if (summaryRawText.isNotBlank()) {
                speakSummaryText(summaryRawText)
            }
        }
        btnSumExpand.setOnClickListener {
            summaryExpanded = !summaryExpanded
            applyRightDockSize()
        }
        btnSumTldr.setOnClickListener { summaryVideo?.let { summarizeVideo(it, "tldr") } }
        btnSumDetailed.setOnClickListener { summaryVideo?.let { summarizeVideo(it, "detailed") } }
        btnSumFull.setOnClickListener { summaryVideo?.let { summarizeVideo(it, "full") } }
        btnSumTimestamps.setOnClickListener { summaryVideo?.let { summarizeVideo(it, "chapters") } }
        btnSumTranscript.setOnClickListener { summaryVideo?.let { readTranscriptOnly(it) } }
        btnSumAsk.setOnClickListener { summaryVideo?.let { showAskDialog(it) } }
    }

    private fun setDockStatus(base: String) {
        lastDockBaseStatus = base
        updateSumScrollStatus()
    }

    private fun updateSumScrollStatus() {
        if (!::svSumBody.isInitialized || !::tvDockSub.isInitialized) return
        if (dockReaderPane.visibility != View.VISIBLE) return
        val childH = svSumBody.getChildAt(0)?.height ?: 0
        val maxScroll = maxOf(0, childH - svSumBody.height + svSumBody.paddingTop + svSumBody.paddingBottom)
        if (svSumBody.hasFocus()) {
            tvDockSub.text = if (maxScroll > 16) {
                val pct = ((svSumBody.scrollY.coerceIn(0, maxScroll).toFloat() / maxScroll.toFloat()) * 100f).toInt()
                "↕ Текст в фокусе ($pct%) • ↑/↓ прокрутка • OK — к кнопкам"
            } else {
                "↕ Текст в фокусе • ↓/OK — к кнопкам"
            }
        } else {
            val base = lastDockBaseStatus.ifBlank { "BACK — назад" }
            tvDockSub.text = if (maxScroll > 16 && !base.contains("↑ к тексту")) {
                "$base • ↑ к тексту"
            } else {
                base
            }
        }
    }

    private fun handleSumDockKey(event: KeyEvent): Boolean {
        if (dockReaderPane.visibility != View.VISIBLE) return false
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val code = event.keyCode
        val focused = window?.decorView?.findFocus() ?: currentFocus
        if (focused === svSumBody || (::svSumBody.isInitialized && svSumBody.hasFocus())) {
            val step = maxOf((svSumBody.height * 0.55f).toInt(), 160)
            return when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                    if (svSumBody.canScrollVertically(1)) {
                        val childH = svSumBody.getChildAt(0)?.height ?: 0
                        val maxScroll = maxOf(0, childH - svSumBody.height + svSumBody.paddingTop + svSumBody.paddingBottom)
                        svSumBody.smoothScrollTo(0, (svSumBody.scrollY + step).coerceAtMost(maxScroll))
                        updateSumScrollStatus()
                    } else {
                        btnSumTldr.requestFocus()
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                    if (svSumBody.canScrollVertically(-1) && svSumBody.scrollY > 4) {
                        svSumBody.smoothScrollTo(0, (svSumBody.scrollY - step).coerceAtLeast(0))
                        updateSumScrollStatus()
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    btnSumTldr.requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> false
            }
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP &&
            (focused === btnSumTldr || focused === btnSumDetailed || focused === btnSumFull)
        ) {
            svSumBody.requestFocus()
            return true
        }
        return false
    }

    private fun isDescendantOf(child: View, parent: View): Boolean {
        var cur: View? = child
        while (cur != null) {
            if (cur === parent) return true
            cur = cur.parent as? View
        }
        return false
    }

    private fun focusRightDockPrimary() {
        val target = if (dockReaderPane.visibility == View.VISIBLE) btnSumTldr else btnDockWatch
        target.post { target.requestFocus() }
    }

    private fun applyRightDockSize() {
        val lp = rightDockPanel.layoutParams as FrameLayout.LayoutParams
        val wf = watchFragment()
        val splitActive = rightDockOverlay.visibility == View.VISIBLE && !summaryExpanded && wf != null
        val totalWidthPx = tvContainer.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val defaultDockPx = (370 * resources.displayMetrics.density).toInt()
        val dockWidthPx = when {
            summaryExpanded -> android.view.ViewGroup.LayoutParams.MATCH_PARENT
            wf != null -> (totalWidthPx / 2).coerceAtLeast((360 * resources.displayMetrics.density).toInt())
            else -> defaultDockPx
        }
        lp.width = dockWidthPx
        rightDockPanel.layoutParams = lp
        btnSumExpand.text = if (summaryExpanded) "◫ Сбоку" else "⛶ Шире"

        // Allow live D-Pad navigation into the video pane when playing 50/50 split-screen
        tvContainer.descendantFocusability = if (splitActive || rightDockOverlay.visibility != View.VISIBLE) {
            android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        } else {
            android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }

        // Never dim or cover the playing video when splitting the TV screen into two panes
        rightDockOverlay.setBackgroundColor(
            if (wf != null || summaryExpanded) 0x00000000 else 0x33000000
        )

        if (wf != null) {
            val inset = if (splitActive) dockWidthPx else 0
            wf.setRightDockInset(inset)
        }
        syncClockVisibility()
    }

    fun syncClockVisibility() {
        if (!::tvClockOverlay.isInitialized) return
        val dockVisible = ::rightDockOverlay.isInitialized && rightDockOverlay.visibility == View.VISIBLE
        tvClockOverlay.visibility = if (prefs.showTvClock && !dockVisible) View.VISIBLE else View.GONE
        browseFragment()?.syncTitleClockSpacing()
    }

    private fun closeRightDock() {
        summaryJob?.cancel()
        rightDockOverlay.visibility = View.GONE
        tvContainer.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        watchFragment()?.setRightDockInset(0)
        syncClockVisibility()
        stopTtsReading()
        dockReturnFocusView?.takeIf { it.isAttachedToWindow && it.isFocusable }?.let { prev ->
            prev.post { prev.requestFocus() }
        }
        dockReturnFocusView = null
    }

    fun summarizeVideo(item: YouTubeFeedParser.NativeVideoItem, preset: String = "tldr", customTask: String? = null) {
        if (rightDockOverlay.visibility != View.VISIBLE) {
            dockReturnFocusView = window?.decorView?.findFocus()
        }
        summaryVideo = item
        summaryPreset = preset
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        dockActionsPane.visibility = View.GONE
        dockReaderPane.visibility = View.VISIBLE
        rightDockOverlay.visibility = View.VISIBLE
        tvContainer.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        applyRightDockSize()
        tvDockTitle.text = "✨ ${item.title}"
        updatePresetChips(preset)

        if (customTask.isNullOrBlank()) {
            summaryCache.get(item.videoId, provider.id, preset)?.let { cached ->
                btnSumSolveCaptcha.visibility = View.GONE
                summaryRawText = cached.text
                svSumBody.scrollTo(0, 0)
                renderSummaryBody(cached.text)
                setDockStatus("${cached.providerName} (кэш) • BACK — назад")
                val focusBtn = when (preset) {
                    "tldr" -> btnSumTldr
                    "detailed" -> btnSumDetailed
                    "full" -> btnSumFull
                    "chapters" -> btnSumTimestamps
                    else -> btnSumDetailed
                }
                focusBtn.post { focusBtn.requestFocus() }
                return
            }
        }

        val taskPrompt = when {
            !customTask.isNullOrBlank() -> customTask
            preset == "tldr" -> PromptBuilder.FAST_TLDR_TASK
            preset == "detailed" -> PromptBuilder.DETAILED_SUMMARY_TASK
            preset == "chapters" -> PromptBuilder.CHAPTERS_TASK
            else -> PromptBuilder.FULL_SUMMARY_TASK
        }

        val rawBaseUrl = prefs.apiBaseUrl.trim()
        val isOpenRouterPreset = provider.id == "openrouter_free"
        val effBaseUrl = if (isOpenRouterPreset && !rawBaseUrl.contains("openrouter.ai", ignoreCase = true)) {
            "https://openrouter.ai/api/v1"
        } else {
            rawBaseUrl
        }
        val effModel = if (isOpenRouterPreset && prefs.apiModel.isBlank()) "auto:free" else prefs.apiModel
        val autoBestFree = provider.isApi && OpenRouterFreeSelector.shouldUseAutoBestFree(
            baseUrl = effBaseUrl,
            model = effModel,
            autoFlag = isOpenRouterPreset || prefs.openRouterAutoBestFree
        )
        val reuseSameChat = if (provider.isApi) {
            directApiClient.canReuseSession(item.videoId, effBaseUrl, effModel)
        } else {
            webAiPool.canReuseTranscriptSession(provider.id, item.videoId)
        }
        btnSumSolveCaptcha.visibility = View.GONE
        svSumBody.scrollTo(0, 0)
        setDockStatus(
            if (reuseSameChat) "Продолжаю в текущем чате ${provider.name}..."
            else "[1/3] Субтитры YouTube..."
        )
        tvSumBody.text = if (reuseSameChat) {
            "Отправляю уточняющий запрос в существующий чат ${provider.name} (транскрипт уже в контексте)..."
        } else {
            "[1/3] Поиск кэша / извлечение субтитров YouTube..."
        }
        val focusBtn = when (preset) {
            "tldr" -> btnSumTldr
            "detailed" -> btnSumDetailed
            "full" -> btnSumFull
            "chapters" -> btnSumTimestamps
            else -> btnSumClose
        }
        focusBtn.post { focusBtn.requestFocus() }

        summaryJob?.cancel()
        summaryJob = lifecycleScope.launch {
            val startedMs = System.currentTimeMillis()
            val logLines = java.util.Collections.synchronizedList(mutableListOf<String>())
            val stageHeaderRef = java.util.concurrent.atomic.AtomicReference(
                if (reuseSameChat) "Чат ${provider.name}" else "[1/3] Субтитры"
            )
            val streamCharsRef = java.util.concurrent.atomic.AtomicInteger(0)
            val activeModelRef = java.util.concurrent.atomic.AtomicReference(
                if (autoBestFree) "OpenRouter Авто :free" else effModel.ifBlank { provider.name }
            )

            fun appendLog(line: String) {
                val sec = ((System.currentTimeMillis() - startedMs) / 1000L).coerceAtLeast(0L)
                logLines.add("[${sec}с] $line")
                if (streamCharsRef.get() == 0) {
                    val snapshot = synchronized(logLines) { logLines.takeLast(14).joinToString("\n") }
                    mainHandler.post {
                        if (streamCharsRef.get() == 0) tvSumBody.text = snapshot
                    }
                }
            }

            val tickerJob = launch {
                while (isActive) {
                    val sec = ((System.currentTimeMillis() - startedMs) / 1000L).coerceAtLeast(0L)
                    val sc = streamCharsRef.get()
                    if (sc > 0) {
                        setDockStatus("⚡ ${activeModelRef.get()} · $sc симв. · ${sec}с")
                    } else {
                        setDockStatus("${stageHeaderRef.get()} · ${sec}с")
                    }
                    delay(1_000L)
                }
            }

            var transcriptText = ""
            var transcriptTitle = item.title
            var transcriptLang = prefs.youtubeHl
            val useNewChat = !reuseSameChat
            if (!reuseSameChat) {
                val wantTs = prefs.includeTimestamps || preset == "chapters"
                val cached = getCachedTranscript(item.videoId)
                var tr = if (cached != null) {
                    appendLog("Кэш субтитров найден (${cached.cues.size} фраз, ${cached.language}, источник: ${cached.source})")
                    cached.copy(
                        text = YouTubeTranscriptClient.formatCuesAsText(cached.cues, wantTs)
                    )
                } else {
                    appendLog("Кэш пуст → запрашиваю сервер YouTube...")
                    withContext(Dispatchers.IO) {
                        runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                        YouTubeTranscriptClient.fetchTranscript(
                            httpClient = streamHttpClient,
                            innerTubeClient = innerTubeClient,
                            cookieProvider = { runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("") },
                            videoId = item.videoId,
                            fallbackTitle = item.title,
                            preferredLang = prefs.youtubeHl,
                            includeTimestamps = wantTs,
                            translateToTarget = true,
                            onProgress = { msg ->
                                stageHeaderRef.set("[1/3] $msg")
                                appendLog("Субтитры: $msg")
                            }
                        )
                    }.also { cacheTranscript(it) }
                }
                val watchDurMs = watchFragment()?.takeIf { it.activeVideo?.videoId == item.videoId }
                    ?.webPlayer?.currentDurationMs ?: 0L
                val sttCfg = prefs.resolveEffectiveSttConfig()
                val rawCues = if (tr.ok) tr.cues else emptyList()
                val gaps = CloudSttClient.findUncaptionedGaps(rawCues, watchDurMs, minGapMs = 15_000L)
                if (gaps.isNotEmpty() && sttCfg != null) {
                    val (sttUrl, sttKey, sttModel) = sttCfg
                    val recoveredAll = mutableListOf<SubtitleCueMatcher.CueSegment>()
                    for (g in gaps.take(4)) {
                        val rangeTxt = "${CloudSttClient.formatTimeMs(g.startMs)}–${CloudSttClient.formatTimeMs(g.endMs)}"
                        stageHeaderRef.set("[1/3] STT речи ($rangeTxt)")
                        appendLog("Пропуск субтитров ($rangeTxt) → облачный STT ($sttModel)...")
                        CloudSttClient.run {
                            transcribeGapPreferringWebMse(
                                videoId = item.videoId,
                                gap = g,
                                sttBase = sttUrl,
                                sttKey = sttKey,
                                sttModel = sttModel,
                                langHint = prefs.youtubeHl,
                                onStatus = { st -> stageHeaderRef.set("[1/3] $st") }
                            )
                        }.onSuccess { segs ->
                            recoveredAll += segs
                            appendLog("STT ($rangeTxt): распознано ${segs.size} фраз")
                        }.onFailure { err ->
                            appendLog("STT ($rangeTxt) пропущен: ${err.message}")
                        }
                    }
                    if (recoveredAll.isNotEmpty()) {
                        val mergedCues = CloudSttClient.mergeRecoveredCues(rawCues, recoveredAll)
                        val mergedText = YouTubeTranscriptClient.formatCuesAsText(mergedCues, wantTs)
                        tr = tr.copy(
                            ok = true,
                            source = if (tr.source.isBlank()) "cloud_stt" else "${tr.source}+stt",
                            language = tr.language.ifBlank { prefs.youtubeHl },
                            text = mergedText,
                            cues = mergedCues
                        )
                        cacheTranscript(tr)
                        withContext(Dispatchers.Main) {
                            watchFragment()?.onBackgroundTranscriptLoaded(tr)
                        }
                    }
                } else if (gaps.isNotEmpty()) {
                    val g0 = gaps.first()
                    appendLog("ℹ Участок без субтитров YouTube (${CloudSttClient.formatTimeMs(g0.startMs)}–${CloudSttClient.formatTimeMs(g0.endMs)}); для его расшифровки настройте Cloud STT.")
                }

                if (!tr.ok || tr.text.isBlank()) {
                    tickerJob.cancel()
                    setDockStatus("Субтитры недоступны")
                    appendLog("ОШИБКА субтитров: ${tr.error.ifBlank { "не найдены" }}")
                    tvSumBody.text = synchronized(logLines) { logLines.joinToString("\n") }
                    return@launch
                }
                transcriptText = tr.text
                transcriptTitle = tr.title.ifBlank { item.title }
                transcriptLang = tr.language.ifBlank { prefs.youtubeHl }
                watchFragment()?.updateServerCaptionCatalog(tr.catalog, item.videoId)
                appendLog("[2/3] Полный транскрипт: ${tr.cues.size} фраз, ${transcriptText.length} симв. (100%, ${transcriptLang}, ${tr.source})")
            }

            stageHeaderRef.set(if (useNewChat) "[2/3] Отправка → ${activeModelRef.get()}" else "Чат → ${activeModelRef.get()}")
            setDockStatus(stageHeaderRef.get())
            if (!provider.isApi && provider.id == "deepseek") {
                runCatching {
                    val bypassRes = withTimeoutOrNull(2_500L) {
                        tunXboxClient.configureDirectDomains(
                            baseUrl = prefs.tunXboxBaseUrl,
                            token = prefs.tunXboxToken,
                            action = "add",
                            domains = SearchUrlResolver.AI_DIRECT_HOSTS,
                            enableRuProtection = true,
                            reload = false,
                            packages = listOf(BuildConfig.APPLICATION_ID),
                            ruleName = "TubePilot DeepSeek Direct"
                        )
                    }
                    if (bypassRes?.isFailure == true) {
                        TelemetryLogBuffer.record(
                            "VPN",
                            "DeepSeek on-demand TunXBox bypass unreachable (${prefs.tunXboxBaseUrl}): ${bypassRes.exceptionOrNull()?.message}",
                            isError = false
                        )
                    }
                }
            }
            var apiMeta: DirectApiClient.CompletionMeta? = null
            val singleTurnLimit = PromptBuilder.computeSingleTurnCharLimit(
                isApi = provider.isApi,
                recommendedMaxChars = provider.recommendedMaxChars,
                baseUrl = effBaseUrl,
                model = effModel
            )

            suspend fun queryApiTurn(promptBody: String, startNewChat: Boolean): WebAiPoolManager.QueryResult {
                return directApiClient.streamSession(
                    threadKey = item.videoId,
                    baseUrl = effBaseUrl,
                    apiKey = prefs.apiKey,
                    model = effModel,
                    prompt = promptBody,
                    newChat = startNewChat,
                    autoBestFreeOpenRouter = autoBestFree,
                    onStatus = { st ->
                        stageHeaderRef.set("[3/3] $st")
                        appendLog(st)
                    },
                    onPartialText = { partial ->
                        if (partial.isNotBlank()) {
                            streamCharsRef.set(partial.length)
                            mainHandler.post { renderSummaryBody(partial, isStreaming = true) }
                        }
                    }
                ).fold(
                    onSuccess = { meta ->
                        apiMeta = meta
                        if (meta.usedModel.isNotBlank()) activeModelRef.set(meta.usedModel)
                        WebAiPoolManager.QueryResult(ok = true, text = meta.text)
                    },
                    onFailure = {
                        val msg = it.message ?: "API error"
                        appendLog("ОШИБКА API: $msg")
                        WebAiPoolManager.QueryResult(ok = false, error = msg)
                    }
                )
            }

            suspend fun queryWebTurn(promptBody: String, startNewChat: Boolean): WebAiPoolManager.QueryResult {
                return webAiPool.queryProvider(
                    provider = provider,
                    promptText = promptBody,
                    newChat = startNewChat,
                    onStatus = { msg -> stageHeaderRef.set(msg); appendLog(msg); mainHandler.post { setDockStatus(msg) } },
                    onPartialText = { part ->
                        if (part.isNotBlank()) {
                            streamCharsRef.set(part.length)
                            mainHandler.post { renderSummaryBody(part, isStreaming = true) }
                        }
                    }
                )
            }

            val res: WebAiPoolManager.QueryResult = if (provider.isApi) {
                if (reuseSameChat) {
                    val prompt = PromptBuilder.buildFollowUpPrompt(taskPrompt)
                    appendLog("[3/3] Доп. запрос (${prompt.length} симв.) → ${effBaseUrl.ifBlank { "(не задан URL)" }}...")
                    queryApiTurn(prompt, false)
                } else if (transcriptText.length <= singleTurnLimit) {
                    val prompt = PromptBuilder.buildTranscriptPrompt(
                        title = transcriptTitle,
                        url = item.watchUrl,
                        transcriptText = transcriptText,
                        userQuestion = taskPrompt
                    )
                    appendLog("[3/3] Отправляю 100% транскрипта (${transcriptText.length} симв., 1 сообщение) → ${activeModelRef.get()}...")
                    val singleRes = queryApiTurn(prompt, true)
                    if (!singleRes.ok && (singleRes.error.contains("context", true) || singleRes.error.contains("413") || singleRes.error.contains("too long", true))) {
                        val parts = PromptBuilder.splitTextIntoChunks(transcriptText, 50_000)
                        appendLog("Контекст модели меньше → переключаюсь на передачу частями (${parts.size} ч.)...")
                        var accFail: WebAiPoolManager.QueryResult? = null
                        var accOk: WebAiPoolManager.QueryResult? = null
                        for (i in parts.indices) {
                            val isLast = (i == parts.lastIndex)
                            appendLog("Передача части ${i + 1}/${parts.size} (${parts[i].length} симв.)...")
                            val pPrompt = if (isLast) {
                                PromptBuilder.buildContinuationFinalPrompt(i + 1, parts.size, transcriptTitle, item.watchUrl, parts[i], taskPrompt)
                            } else {
                                PromptBuilder.buildContinuationPartPrompt(i + 1, parts.size, transcriptTitle, parts[i])
                            }
                            val r = queryApiTurn(pPrompt, i == 0)
                            if (!r.ok) { accFail = r; break }
                            if (isLast) accOk = r
                        }
                        accFail ?: accOk ?: singleRes
                    } else {
                        singleRes
                    }
                } else {
                    val safeChunkChars = (singleTurnLimit * 0.72).toInt().coerceIn(32_000, 140_000)
                    val chunks = PromptBuilder.splitTextIntoChunks(transcriptText, safeChunkChars)
                    if (transcriptText.length <= 280_000 && chunks.size <= 4) {
                        appendLog("[3/3] Полный транскрипт (${transcriptText.length} симв.) → последовательно ${chunks.size} частями в одном чате...")
                        var failRes: WebAiPoolManager.QueryResult? = null
                        var lastOk: WebAiPoolManager.QueryResult? = null
                        for (i in chunks.indices) {
                            val isLast = (i == chunks.lastIndex)
                            appendLog("Передаю часть ${i + 1}/${chunks.size} (${chunks[i].length} симв.)...")
                            val partPrompt = if (isLast) {
                                PromptBuilder.buildContinuationFinalPrompt(i + 1, chunks.size, transcriptTitle, item.watchUrl, chunks[i], taskPrompt)
                            } else {
                                PromptBuilder.buildContinuationPartPrompt(i + 1, chunks.size, transcriptTitle, chunks[i])
                            }
                            val turnRes = queryApiTurn(partPrompt, i == 0)
                            if (!turnRes.ok) { failRes = turnRes; break }
                            if (isLast) lastOk = turnRes
                        }
                        failRes ?: lastOk ?: WebAiPoolManager.QueryResult(ok = false, error = "Ошибка многочастной передачи")
                    } else {
                        appendLog("[3/3] Длинный транскрипт (${transcriptText.length} симв.) → Map-Reduce по ${chunks.size} частям (100% текста)...")
                        val partials = mutableListOf<String>()
                        var failRes: WebAiPoolManager.QueryResult? = null
                        for (i in chunks.indices) {
                            appendLog("Map ${i + 1}/${chunks.size} (${chunks[i].length} симв.)...")
                            val mp = PromptBuilder.buildMapPrompt(transcriptTitle, item.watchUrl, i, chunks.size, chunks[i])
                            val r = queryApiTurn(mp, true)
                            if (!r.ok) { failRes = r; break }
                            partials += r.text
                        }
                        if (failRes != null) failRes else {
                            appendLog("Reduce: объединяю все ${partials.size} частей...")
                            val rp = PromptBuilder.buildReducePrompt(transcriptTitle, item.watchUrl, partials, taskPrompt)
                            queryApiTurn(rp, true)
                        }
                    }
                }
            } else if (reuseSameChat) {
                val followPrompt = PromptBuilder.buildFollowUpPrompt(taskPrompt)
                appendLog("[3/3] Отправка follow-up (${followPrompt.length} симв.) в ${provider.name}...")
                queryWebTurn(followPrompt, false)
            } else {
                val inlineThreshold = singleTurnLimit
                var webRes: WebAiPoolManager.QueryResult? = null
                if (transcriptText.length > inlineThreshold) {
                    val fileContent = buildString {
                        appendLine("YouTube: $transcriptTitle")
                        appendLine("URL: ${item.watchUrl}")
                        appendLine()
                        append(transcriptText)
                    }
                    val filePrompt = "Изучи прикреплённый файл полного транскрипта видео YouTube («$transcriptTitle», ${item.watchUrl}) целиком.\nЗадача: $taskPrompt"
                    appendLog("[3/3] Отправка полным файлом (${fileContent.length} симв.) → ${provider.name}...")
                    val attRes = webAiPool.queryProvider(
                        provider = provider,
                        promptText = filePrompt,
                        newChat = true,
                        attachmentName = "transcript_${item.videoId}.txt",
                        attachmentText = fileContent,
                        onStatus = { msg -> stageHeaderRef.set(msg); appendLog(msg); mainHandler.post { setDockStatus(msg) } },
                        onPartialText = { part ->
                            if (part.isNotBlank()) {
                                streamCharsRef.set(part.length)
                                mainHandler.post { renderSummaryBody(part, isStreaming = true) }
                            }
                        }
                    )
                    if (attRes.ok || !attRes.noFileInput) {
                        webRes = attRes
                    }
                }
                webRes ?: run {
                    val chunks = PromptBuilder.splitTextIntoChunks(transcriptText, inlineThreshold)
                    if (chunks.size == 1) {
                        val inlinePrompt = PromptBuilder.buildTranscriptPrompt(
                            title = transcriptTitle,
                            url = item.watchUrl,
                            transcriptText = transcriptText,
                            userQuestion = taskPrompt
                        )
                        appendLog("[3/3] Отправка 100% текстом (${inlinePrompt.length} симв.) → ${provider.name}...")
                        queryWebTurn(inlinePrompt, true)
                    } else {
                        appendLog("[3/3] Разбиваю транскрипт (${transcriptText.length} симв.) на ${chunks.size} частей для ${provider.name}...")
                        var failRes: WebAiPoolManager.QueryResult? = null
                        var lastOk: WebAiPoolManager.QueryResult? = null
                        for (i in chunks.indices) {
                            val isLast = (i == chunks.lastIndex)
                            appendLog("Часть ${i + 1}/${chunks.size} (${chunks[i].length} симв.)...")
                            val partPrompt = if (isLast) {
                                PromptBuilder.buildContinuationFinalPrompt(i + 1, chunks.size, transcriptTitle, item.watchUrl, chunks[i], taskPrompt)
                            } else {
                                PromptBuilder.buildContinuationPartPrompt(i + 1, chunks.size, transcriptTitle, chunks[i])
                            }
                            val r = queryWebTurn(partPrompt, i == 0)
                            if (!r.ok) { failRes = r; break }
                            if (isLast) lastOk = r
                        }
                        failRes ?: lastOk ?: WebAiPoolManager.QueryResult(ok = false, error = "Ошибка передачи частей")
                    }
                }
            }

            tickerJob.cancel()
            val totalSec = ((System.currentTimeMillis() - startedMs) / 1000L).coerceAtLeast(1L)
            if (res.ok && res.text.isNotBlank()) {
                btnSumSolveCaptcha.visibility = View.GONE
                if (!provider.isApi) {
                    webAiPool.markTranscriptSession(provider.id, item.videoId)
                }
                summaryRawText = res.text
                if (customTask.isNullOrBlank()) {
                    summaryCache.put(
                        SummaryCacheStore.Entry(
                            key = SummaryCacheStore.makeKey(item.videoId, provider.id, preset),
                            videoId = item.videoId,
                            providerId = provider.id,
                            providerName = apiMeta?.usedModel?.ifBlank { provider.name } ?: provider.name,
                            title = item.title,
                            url = item.watchUrl,
                            text = res.text,
                            modeTag = preset,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    )
                }
                renderSummaryBody(res.text)
                val doneLabel = apiMeta?.usedModel?.takeIf { it.isNotBlank() } ?: provider.name
                setDockStatus("$doneLabel · готово за ${totalSec}с · BACK — назад")
                if (prefs.autoReadTts) speakSummaryText(res.text)
            } else {
                if (!provider.isApi) {
                    webAiPool.clearTranscriptSession(provider.id)
                }
                setDockStatus(
                    if (res.needsManualTab) "Проверка / вход в ${provider.name} (${totalSec}с)"
                    else "Ошибка ${provider.name} (${totalSec}с)"
                )
                val errDetails = res.error.ifBlank {
                    "Откройте «📱 Режим смартфона» и войдите в ${provider.name}, либо укажите Direct API Key (или OpenRouter :free) в Настройках."
                }
                val fullTrace = synchronized(logLines) { logLines.takeLast(12).joinToString("\n") }
                tvSumBody.text = if (fullTrace.isNotBlank()) {
                    "$errDetails\n\n─── Журнал выполнения ───\n$fullTrace"
                } else {
                    errDetails
                }
                if (res.needsManualTab) {
                    btnSumSolveCaptcha.text = "🖱 Открыть ${provider.name.removeSuffix(" Web")} (пройти проверку)"
                    btnSumSolveCaptcha.visibility = View.VISIBLE
                    btnSumSolveCaptcha.post { btnSumSolveCaptcha.requestFocus() }
                } else {
                    btnSumSolveCaptcha.visibility = View.GONE
                }
            }
        }
    }

    private fun readTranscriptOnly(item: YouTubeFeedParser.NativeVideoItem) {
        if (rightDockOverlay.visibility != View.VISIBLE) {
            dockReturnFocusView = window?.decorView?.findFocus()
        }
        summaryVideo = item
        summaryPreset = "transcript"
        updatePresetChips("transcript")
        dockActionsPane.visibility = View.GONE
        dockReaderPane.visibility = View.VISIBLE
        rightDockOverlay.visibility = View.VISIBLE
        tvContainer.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        applyRightDockSize()
        tvDockTitle.text = "📄 Транскрипт: ${item.title}"
        svSumBody.scrollTo(0, 0)
        setDockStatus("Загрузка текста субтитров...")
        tvSumBody.text = "Загрузка..."
        btnSumTranscript.post { btnSumTranscript.requestFocus() }
        summaryJob?.cancel()
        summaryJob = lifecycleScope.launch {
            val cached = getCachedTranscript(item.videoId)
            val tr = if (cached != null) {
                cached.copy(
                    text = YouTubeTranscriptClient.formatCuesAsText(cached.cues, prefs.includeTimestamps)
                )
            } else {
                withContext(Dispatchers.IO) {
                    runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                    YouTubeTranscriptClient.fetchTranscript(
                        httpClient = streamHttpClient,
                        innerTubeClient = innerTubeClient,
                        cookieProvider = { runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("") },
                        videoId = item.videoId,
                        fallbackTitle = item.title,
                        preferredLang = prefs.youtubeHl,
                        includeTimestamps = prefs.includeTimestamps,
                        translateToTarget = true
                    )
                }.also { cacheTranscript(it) }
            }
            if (tr.ok) {
                summaryRawText = tr.text
                renderSummaryBody(tr.text)
                setDockStatus("${tr.language} (${tr.source})")
            } else {
                setDockStatus("Ошибка")
                tvSumBody.text = tr.error
            }
        }
    }

    private fun renderSummaryBody(raw: String, isStreaming: Boolean = false) {
        val now = System.currentTimeMillis()
        if (isStreaming && (now - lastStreamFormatAtMs) < 550L) {
            tvSumBody.text = raw
            return
        }
        lastStreamFormatAtMs = now
        val targetVid = summaryVideo?.videoId
        markdownJob?.cancel()
        markdownJob = lifecycleScope.launch {
            val formatted = withContext(Dispatchers.Default) {
                MarkdownFormatter.format(
                    markdown = raw,
                    onTimestampClick = { sec ->
                        mainHandler.post {
                            val wf = watchFragment()
                            if (wf != null && wf.activeVideo?.videoId == targetVid) {
                                wf.webPlayer?.seekToMs(sec * 1000L)
                                toast("Перемотка к ${sec / 60}:${"%02d".format(sec % 60)}")
                            } else {
                                summaryVideo?.let { vid -> openWatch(vid, startSec = sec.toLong()) }
                            }
                        }
                    },
                    onUrlClick = { _ -> }
                )
            }
            if (isActive && !isFinishing && !isDestroyed) {
                tvSumBody.text = formatted
                svSumBody.post { updateSumScrollStatus() }
            }
        }
    }

    private fun updatePresetChips(preset: String) {
        listOf(
            "tldr" to btnSumTldr,
            "detailed" to btnSumDetailed,
            "full" to btnSumFull,
            "chapters" to btnSumTimestamps,
            "transcript" to btnSumTranscript
        ).forEach { (p, btn) ->
            btn.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (p == preset) R.color.tv_focus else R.color.tv_text_primary
                )
            )
        }
    }

    private fun showAskDialog(item: YouTubeFeedParser.NativeVideoItem) {
        val dm = resources.displayMetrics
        val pad = (12 * dm.density).toInt()
        val gap = (6 * dm.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(0xFF0B1120.toInt())
        }
        val et = EditText(this).apply {
            hint = "Вопрос по ролику (голосом 🎤, с кнопок ниже или с телефона QR)..."
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
            maxLines = 3
            setBackgroundResource(R.drawable.tv_input_bg)
            setTextColor(ContextCompat.getColor(this@TvMainActivity, R.color.tv_text_primary))
            setHintTextColor(ContextCompat.getColor(this@TvMainActivity, R.color.tv_text_secondary))
            setPadding(pad, (8 * dm.density).toInt(), pad, (8 * dm.density).toInt())
        }
        activeDialogEditText = java.lang.ref.WeakReference(et)

        lateinit var dlg: AlertDialog
        val submitAsk = {
            val q = et.text?.toString()?.trim().orEmpty()
            if (q.isNotBlank()) {
                dlg.dismiss()
                summarizeVideo(item, "ask", customTask = q)
            } else {
                toast("Сначала введите или надиктуйте вопрос")
            }
        }

        val toolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, gap, 0, gap)
        }
        fun makeToolBtn(label: String, colorRes: Int = R.color.tv_text_primary): Button =
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 12f
                minWidth = 0
                minHeight = 0
                setPadding((10 * dm.density).toInt(), (6 * dm.density).toInt(), (10 * dm.density).toInt(), (6 * dm.density).toInt())
                setBackgroundResource(R.drawable.tv_button_bg)
                setTextColor(ContextCompat.getColor(this@TvMainActivity, colorRes))
                layoutParams = LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                    (36 * dm.density).toInt()
                ).apply { marginEnd = gap }
            }

        val btnSend = makeToolBtn("✅ Спросить", R.color.tv_success)
        val btnVoiceAsk = makeToolBtn("🎤 Голосом (RU)", R.color.tv_focus)
        val btnToggleKbd = makeToolBtn("⌨ Скрыть клав.", R.color.tv_focus)
        val btnQr = makeToolBtn("📱 QR с телефона")
        val btnPresets = makeToolBtn("💡 Готовые")

        val keyboardView = TvOnScreenKeyboard.build(this, et) { submitAsk() }

        btnSend.setOnClickListener { submitAsk() }
        btnVoiceAsk.setOnClickListener {
            val before = et.text?.toString()?.trim().orEmpty()
            launchVoiceSearch(
                statusView = btnVoiceAsk,
                onPartial = { partial ->
                    if (partial.isNotBlank()) {
                        val txt = if (before.isBlank()) partial else "$before $partial"
                        et.setText(txt)
                        et.setSelection(txt.length)
                    }
                },
                onResult = { spoken ->
                    val txt = if (before.isBlank()) spoken else "$before $spoken"
                    et.setText(txt)
                    et.setSelection(txt.length)
                }
            )
        }
        btnToggleKbd.setOnClickListener {
            val show = keyboardView.visibility != View.VISIBLE
            keyboardView.visibility = if (show) View.VISIBLE else View.GONE
            btnToggleKbd.text = if (show) "⌨ Скрыть клав." else "⌨ Рус. кнопки"
        }
        btnQr.setOnClickListener { showRemoteInputQrDialog() }
        btnPresets.setOnClickListener {
            val presets = arrayOf(
                "🎯 Какие главные выводы, цифры и факты в ролике?",
                "⚖ Какие аргументы ЗА и ПРОТИВ приводит автор?",
                "💡 Что автор советует делать на практике?",
                "❓ Что осталось недосказанным или спорным в этой теме?"
            )
            AlertDialog.Builder(this)
                .setTitle("Выберите готовый вопрос")
                .setItems(presets) { _, i ->
                    dlg.dismiss()
                    summarizeVideo(item, "ask", customTask = presets[i].substringAfter(" "))
                }
                .show()
        }

        toolsRow.addView(btnSend)
        toolsRow.addView(btnVoiceAsk)
        toolsRow.addView(btnToggleKbd)
        toolsRow.addView(btnQr)
        toolsRow.addView(btnPresets)

        et.setOnEditorActionListener { _, actionId, ev ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND ||
                actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                ev?.keyCode == KeyEvent.KEYCODE_ENTER
            ) {
                submitAsk()
                true
            } else false
        }

        box.addView(et)
        box.addView(toolsRow)
        box.addView(keyboardView)

        dlg = AlertDialog.Builder(this)
            .setTitle("💬 Спросить ИИ о видео")
            .setView(box)
            .create()
        dlg.setOnDismissListener {
            runCatching { speechRecognizer?.cancel() }
            if (activeDialogEditText?.get() === et) activeDialogEditText = null
        }
        dlg.show()
        btnVoiceAsk.post { btnVoiceAsk.requestFocus() }
    }

    private fun showRemoteInputQrDialog(
        targetEt: EditText? = activeDialogEditText?.get(),
        title: String = "📱 Ввести / надиктовать с телефона",
        message: String = "Отсканируйте QR телефоном — текст с клавиатуры, буфера обмена или микрофона смартфона сразу вставится в поле ввода.",
        normalizeMode: String = "text",
        onReceived: () -> Unit = {}
    ) {
        if (!prefs.debugAllowLan) {
            prefs.debugAllowLan = true
            TelemetryKeepAliveService.restartServer(this, prefs)
        }
        val lanIp = LanDiscoveryBeacon.findPhysicalLanIps().firstOrNull() ?: "127.0.0.1"
        val remoteUrl = QrCodeHelper.buildRemoteCompanionUrl(lanIp, prefs.debugServerPort, prefs.ensureDebugToken())
        val bmp = QrCodeHelper.renderQrBitmap(remoteUrl, 340)
        val iv = android.widget.ImageView(this).apply {
            setImageBitmap(bmp)
            setPadding(24, 20, 24, 12)
        }
        var qrDlg: AlertDialog? = null
        activeDialogEditText = targetEt?.let { java.lang.ref.WeakReference(it) }
        activeDialogTextCallback = { raw ->
            val clean = when (normalizeMode) {
                "tun" -> AppPrefs.normalizeTunXboxToken(raw)
                "apikey" -> AppPrefs.normalizeApiKey(raw)
                else -> raw.trim()
            }
            if (clean.isNotBlank()) {
                targetEt?.setText(clean)
                targetEt?.setSelection(clean.length)
                onReceived()
                toast("✅ Получено с телефона (${clean.take(10)}… · ${clean.length} симв.)")
                qrDlg?.dismiss()
            }
        }
        qrDlg = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("$message\n$remoteUrl")
            .setView(iv)
            .setPositiveButton("Закрыть", null)
            .create()
        qrDlg.setOnDismissListener {
            activeDialogTextCallback = null
        }
        qrDlg.show()
    }

    private fun buildKeyEntryButtons(
        targetEt: EditText,
        label: String,
        isTunToken: Boolean = false,
        onAfterPaste: () -> Unit = {}
    ): List<Button> {
        val normMode = if (isTunToken) "tun" else "apikey"
        val btnPaste = Button(this).apply {
            text = "📋 Вставить $label из буфера ТВ"
            isFocusable = true
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val raw = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
                val parsed = if (isTunToken) AppPrefs.normalizeTunXboxToken(raw) else AppPrefs.normalizeApiKey(raw)
                if (parsed.isBlank()) {
                    toast("Буфер обмена ТВ пуст — скопируйте ключ или используйте кнопку QR ниже")
                } else {
                    targetEt.setText(parsed)
                    targetEt.setSelection(parsed.length)
                    onAfterPaste()
                    toast("✅ $label вставлен (${parsed.take(10)}… · ${parsed.length} симв.)")
                }
            }
        }
        val btnQr = Button(this).apply {
            text = "📱 Ввести $label с телефона по QR"
            isFocusable = true
            setOnClickListener {
                showRemoteInputQrDialog(
                    targetEt = targetEt,
                    title = "📱 $label с телефона",
                    message = "Отсканируйте QR телефоном, вставьте ключ из буфера смартфона и нажмите «Вставить ключ на ТВ» — окно закроется само и ключ появится в настройках.",
                    normalizeMode = normMode,
                    onReceived = onAfterPaste
                )
            }
        }
        return listOf(btnPaste, btnQr)
    }

    fun showQualityDialog(variants: List<String>, current: String, onPick: (String) -> Unit) {
        val list = if (variants.isEmpty()) listOf("auto", "hd1080", "hd720", "large", "medium") else listOf("auto") + variants.distinct()
        val labels = list.map { NativeWebVideoPlayer.formatQualityLabel(it) + if (it == current) " ✓" else "" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Качество видео")
            .setItems(labels) { _, idx -> onPick(list[idx]) }
            .show()
    }

    fun showAddToPlaylistDialog(item: YouTubeFeedParser.NativeVideoItem) {
        toast("Загружаю ваши плейлисты YouTube...")
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { innerTubeClient.fetchPlaylists() }
            val lists = res.getOrNull()?.playlists.orEmpty().ifEmpty {
                YouTubeInnerTubeClient.defaultSystemPlaylists()
            }
            val labels = lists.map { pl ->
                val badge = if (pl.playlistId == "WL") "🕒 " else if (pl.playlistId == "LL") "👍 " else "📂 "
                val cnt = pl.countText.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                "$badge${pl.title}$cnt"
            } + "➕ Создать новый плейлист..."
            AlertDialog.Builder(this@TvMainActivity)
                .setTitle("Сохранить в плейлист YouTube")
                .setItems(labels.toTypedArray()) { _, idx ->
                    if (idx == lists.size) {
                        val et = EditText(this@TvMainActivity).apply {
                            hint = "Название нового плейлиста"
                            setPadding(24, 18, 24, 18)
                        }
                        AlertDialog.Builder(this@TvMainActivity)
                            .setTitle("Новый плейлист YouTube")
                            .setView(et)
                            .setPositiveButton("Создать и сохранить") { _, _ ->
                                val name = et.text?.toString()?.trim().orEmpty()
                                if (name.isNotBlank()) {
                                    lifecycleScope.launch {
                                        val cr = withContext(Dispatchers.IO) {
                                            innerTubeClient.createPlaylistWithVideo(name, item.videoId)
                                        }
                                        cr.onSuccess {
                                            toast("Создан плейлист «$name» и видео добавлено")
                                            browseFragment()?.loadAllFeeds()
                                        }.onFailure { err ->
                                            toast("Ошибка: ${err.message}")
                                        }
                                    }
                                }
                            }
                            .setNegativeButton("Отмена", null)
                            .show()
                    } else {
                        val picked = lists[idx]
                        lifecycleScope.launch {
                            val addRes = withContext(Dispatchers.IO) {
                                innerTubeClient.addVideoToPlaylist(picked.playlistId, item.videoId)
                            }
                            addRes.onSuccess {
                                toast("Добавлено в «${picked.title}»")
                            }.onFailure { err ->
                                toast("Ошибка добавления: ${err.message}")
                            }
                        }
                    }
                }
                .setNegativeButton("Отмена", null)
                .show()
        }
    }

    fun showWatchVideoSettingsDialog(wf: TvWatchFragment) {
        val player = wf.webPlayer ?: return
        val ccState = if (player.captionsEnabled) "Вкл (${player.activeCaptionLang.ifBlank { "авто" }})" else "Выкл"
        val ttsState = if (prefs.liveSubtitleTtsEnabled) "Вкл (${prefs.liveTtsTargetLang.uppercase()})" else "Выкл"
        val audioName = player.activeAudioTrackName.ifBlank {
            if (player.availableAudioTracks.size > 1) "${player.availableAudioTracks.size} дорожек" else "Оригинал"
        }
        val vbTxt = when {
            player.voiceBoostEnabled && player.audioDspActive ->
                String.format(Locale.US, "Вкл (DSP +%.1f дБ, речь 3 кГц)", player.actualAudioBoostDb)
            player.voiceBoostEnabled -> "Вкл (WebAudio DSP)"
            player.voiceBoostState == 2 -> "Вкл (YouTube)"
            else -> "Выкл"
        }
        val drcTxt = when {
            player.stableVolumeEnabled && player.audioDspActive -> "Вкл (WebAudio компрессор)"
            player.stableVolumeEnabled -> if (player.hasDrcTrack || player.drcState == 0) "Вкл" else "Вкл (компрессор)"
            else -> "Выкл"
        }
        val sleepTxt = wf.sleepTimerSummary()
        val loopTxt = if (player.isLooping) "Вкл" else "Выкл"
        val autoNextTxt = if (prefs.watchAutoplayNext) "Вкл" else "Выкл"
        val clockTxt = if (prefs.showTvClock) "Вкл" else "Выкл"
        val preloadTxt = NativeWebVideoPlayer.formatPreloadLabel(prefs.bufferPreloadSeconds)
        val bufPosTxt = NativeWebVideoPlayer.formatBufferPositionLabel(prefs.bufferInfoPosition)
        val aheadSec = (player.bufferAheadMs / 1000L)
        val spdTxt = NativeWebVideoPlayer.formatSpeed(player.downloadSpeedKbps)

        val actualRes = NativeWebVideoPlayer.formatActualResolutionLabel(player.actualVideoWidth, player.actualVideoHeight)
        val qualityRowLabel = if (actualRes.isNotEmpty()) {
            val targetLbl = NativeWebVideoPlayer.formatQualityLabel(player.currentQuality)
            val targetSuffix = if (player.currentQuality != "auto" && actualRes != targetLbl) " (цель: $targetLbl)" else ""
            "$actualRes (${player.actualVideoWidth}×${player.actualVideoHeight})$targetSuffix"
        } else {
            NativeWebVideoPlayer.formatQualityLabel(player.currentQuality)
        }

        val curVid = wf.activeVideo?.videoId.orEmpty()
        val serverCat = wf.serverCaptionCatalogFor(curVid)
        val subTrackInfo = if (serverCat != null && (serverCat.tracks.isNotEmpty() || serverCat.translationLanguages.isNotEmpty())) {
            "${serverCat.tracks.size} дост. · ${serverCat.translationLanguages.size} переводов"
        } else {
            "${player.availableCaptionTracks.size} в плеере + все с сервера"
        }
        val gaps = CloudSttClient.findUncaptionedGaps(wf.activeCues, player.currentDurationMs, minGapMs = 12_000L)
        val curGap = CloudSttClient.pickGapForPosition(gaps, player.currentPositionMs)
        val sttRowLabel = if (curGap != null) {
            "🎙 Распознать пропуск субтитров (${CloudSttClient.formatTimeMs(curGap.startMs)}–${CloudSttClient.formatTimeMs(curGap.endMs)} · облако STT)"
        } else {
            "🎙 Облачный STT для субтитров (настроить / запустить)"
        }

        val items = arrayOf(
            "⏳ Предзагрузка буфера: $preloadTxt (+${aheadSec}с · ↓ $spdTxt)",
            "📊 Положение панели буфера: $bufPosTxt",
            "📈 Статистика плеера (буфер, скорость, пропуски кадров)",
            "📢 Усиление и разборчивость речи: $vbTxt",
            "🔉 Постоянный уровень громкости: $drcTxt",
            "🗣 Звуковая дорожка: $audioName",
            "💬 Субтитры: $ccState",
            "🌐 Язык субтитров ($subTrackInfo)",
            sttRowLabel,
            "📝 Стиль и положение субтитров (${prefs.captionScalePercent}% · ${NativeWebVideoPlayer.formatCaptionPositionLabel(prefs.captionPosition)})",
            "⏱ Автовыключение: $sleepTxt",
            "⚡ Скорость воспроизведения: ${String.format(Locale.US, "%.2gx", player.currentRate).replace(".00x", "x")}",
            "📺 Качество: $qualityRowLabel",
            "🔁 Повтор видео: $loopTxt",
            "⏭ Автовоспроизведение: $autoNextTxt",
            "📑 Главы ролика",
            "👍 Лайк / 🔔 Подписка / 📂 В плейлист",
            "🗣 Живая TTS-озвучка субтитров: $ttsState (${prefs.liveTtsOrigVolumePercent}% ориг.)",
            "🌐 Язык и голос TTS (${prefs.liveTtsTargetLang.uppercase()})",
            "📱 Поделиться ссылкой (QR-код)",
            "🕒 Часы в правом углу: $clockTxt",
            if (player.isFullscreen) "◫ Выйти из полного экрана" else "⛶ На весь экран (панель скроется через 4с)"
        )
        AlertDialog.Builder(this)
            .setTitle("⚙ Настройки видео (YouTube ПК)")
            .setItems(items) { _, idx ->
                when (idx) {
                    0 -> showBufferPreloadPicker()
                    1 -> showBufferPositionPicker(player)
                    2 -> showPlayerStatsDialog(player)
                    3 -> {
                        val next = !prefs.voiceBoostEnabled
                        prefs.voiceBoostEnabled = next
                        player.setVoiceBoost(next)
                        toast(if (next) "📢 Усиление речи (DSP +3 кГц/ФВЧ/гейн) включено" else "📢 Усиление речи выключено")
                    }
                    4 -> {
                        val next = !prefs.stableVolumeEnabled
                        prefs.stableVolumeEnabled = next
                        player.setStableVolume(next)
                        toast(if (next) "🔉 Выравнивание громкости (компрессор + автогейн) включено" else "🔉 Выравнивание громкости выключено")
                    }
                    5 -> showAudioTrackPicker(player)
                    6 -> {
                        val on = player.toggleCaptions()
                        toast(if (on) "💬 Субтитры включены" else "💬 Субтитры выключены")
                    }
                    7 -> showCaptionTrackPicker(player)
                    8 -> runCloudSttForWatchVideo(wf, player)
                    9 -> showSubtitleCustomizationMenu(wf, player)
                    10 -> showSleepTimerDialog(wf)
                    11 -> showPlaybackSpeedPicker(player)
                    12 -> wf.openQualityPickerFromSettings()
                    13 -> {
                        val on = player.toggleLoop()
                        toast(if (on) "🔁 Повтор видео включён" else "🔁 Повтор выключен")
                    }
                    14 -> {
                        val next = !prefs.watchAutoplayNext
                        prefs.watchAutoplayNext = next
                        player.setAutonavEnabled(next)
                        toast(if (next) "⏭ Автовоспроизведение включено" else "⏭ Автовоспроизведение выключено")
                    }
                    15 -> showChaptersPicker(wf, player)
                    16 -> showLikeSubscribeMenu(wf)
                    17 -> {
                        toggleOrConfigureLiveTts(wf.activeVideo, wf.activeCues)
                        wf.syncTtsButtonUi()
                    }
                    18 -> showTtsHubMenu(wf)
                    19 -> wf.activeVideo?.let { showShareQrDialog(it) }
                    20 -> {
                        prefs.showTvClock = !prefs.showTvClock
                        syncClockVisibility()
                        toast(if (prefs.showTvClock) "🕒 Часы в углу включены" else "🕒 Часы скрыты")
                    }
                    21 -> player.setFullscreen(!player.isFullscreen)
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showBufferPreloadPicker(onPicked: (Int) -> Unit = {}) {
        val options = listOf(
            0 to "Авто (без паузы на старте)",
            10 to "10 секунд (рекомендовано)",
            20 to "20 секунд (для нестабильного Wi-Fi / VPN)",
            30 to "30 секунд (максимальный запас)",
            60 to "60 секунд (долгое упреждение)"
        )
        val cur = prefs.bufferPreloadSeconds
        val labels = options.map { (sec, label) ->
            label + if (cur == sec) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("⏳ Предзагрузка буфера видео")
            .setItems(labels) { _, idx ->
                val chosen = options[idx].first
                prefs.bufferPreloadSeconds = chosen
                onPicked(chosen)
                toast("⏳ Предзагрузка: ${NativeWebVideoPlayer.formatPreloadLabel(chosen)}")
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showBufferPositionPicker(player: NativeWebVideoPlayer? = null, onPicked: (String) -> Unit = {}) {
        val options = listOf(
            "right" to "Справа от видео (на чёрном поле)",
            "bar" to "Под полосой прогресса",
            "hidden" to "Скрыть"
        )
        val cur = prefs.bufferInfoPosition
        val labels = options.map { (mode, label) ->
            label + if (cur == mode) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("📊 Положение сведений о буфере")
            .setItems(labels) { _, idx ->
                val chosen = options[idx].first
                prefs.bufferInfoPosition = chosen
                player?.refreshBufferInfoDisplay()
                onPicked(chosen)
                toast("📊 Панель буфера: ${NativeWebVideoPlayer.formatBufferPositionLabel(chosen)}")
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showPlayerStatsDialog(player: NativeWebVideoPlayer) {
        val aheadSec = player.bufferAheadMs / 1000L
        val durSec = player.currentDurationMs / 1000L
        val bufSec = player.bufferedPositionMs / 1000L
        val aheadPct = if (player.currentDurationMs > 0L) {
            ((player.bufferAheadMs * 100L) / player.currentDurationMs).toInt().coerceIn(0, 100)
        } else 0
        val dropPct = if (player.totalFrames > 0L) {
            ((player.droppedFrames * 1000L) / player.totalFrames) / 10.0
        } else 0.0
        val actualRes = NativeWebVideoPlayer.formatActualResolutionLabel(player.actualVideoWidth, player.actualVideoHeight)
        val resLine = if (actualRes.isNotEmpty()) {
            "$actualRes (${player.actualVideoWidth}×${player.actualVideoHeight}) · цель YouTube: ${NativeWebVideoPlayer.formatQualityLabel(player.currentQuality)}"
        } else {
            "${NativeWebVideoPlayer.formatQualityLabel(player.currentQuality)} (${player.currentQuality})"
        }
        val msg = buildString {
            appendLine("• Качество (фактически): $resLine")
            appendLine("• Позиция: ${NativeWebVideoPlayer.formatMs(player.currentPositionMs)} / ${NativeWebVideoPlayer.formatMs(player.currentDurationMs)}")
            appendLine("• Скачано вперёд: +${aheadSec}с ($aheadPct% вперёд · край буфера на ${bufSec}с / ${durSec}с)")
            appendLine("• Скорость загрузки: ${NativeWebVideoPlayer.formatSpeed(player.downloadSpeedKbps)}")
            appendLine("• Настройка предзагрузки: ${NativeWebVideoPlayer.formatPreloadLabel(prefs.bufferPreloadSeconds)}")
            appendLine("• Пропущено кадров: ${player.droppedFrames} / ${player.totalFrames} (${String.format(Locale.US, "%.1f", dropPct)}%)")
            appendLine("• Громкость ролика YouTube: ${String.format(Locale.US, "%.1f", player.videoRelLoudnessDb)} дБ")
            appendLine("• Речевой WebAudio DSP: ${if (player.audioDspActive) String.format(Locale.US, "активен (+%.1f дБ)", player.actualAudioBoostDb) else "выкл"}")
            appendLine()
            if (dropPct >= 5.0) {
                appendLine("⚠ Замечены пропуски кадров (>5%): на ТВ-приставке чаще всего это нагрузка WebView GPU/декодера или фоновых вкладок ИИ. Рекомендуется выбрать качество 480p/360p или закрыть неиспользуемые вкладки ИИ.")
            } else {
                appendLine("✓ Пропусков кадров почти нет; если тормозит сеть — увеличьте предзагрузку до 20–30с.")
            }
        }
        showTextInfoDialog("📊 Статистика буфера и декодера", msg)
    }

    private fun showAudioTrackPicker(player: NativeWebVideoPlayer) {
        val tracks = player.availableAudioTracks
        if (tracks.size <= 1) {
            toast("YouTube отдал 1 дорожку для этого видео (для перевода используйте 🗣 Живую TTS-озвучку)")
            return
        }
        val labels = tracks.map { t ->
            t.displayName + if (t.isActive) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("🗣 Звуковая дорожка")
            .setItems(labels) { _, idx ->
                player.setAudioTrack(idx)
                toast("🗣 Дорожка: ${tracks[idx].displayName}")
            }
            .show()
    }

    private fun showSleepTimerDialog(wf: TvWatchFragment) {
        val options = listOf(
            0 to "Выкл",
            10 to "10 минут",
            15 to "15 минут",
            20 to "20 минут",
            30 to "30 минут",
            45 to "45 минут",
            60 to "1 час",
            -1 to "По окончании видео"
        )
        val cur = when {
            wf.sleepTimerEndOfVideo -> -1
            wf.sleepTimerRemainingMin > 0 -> wf.sleepTimerRemainingMin
            else -> 0
        }
        val labels = options.map { (min, label) ->
            val checked = (min == 0 && cur == 0) || (min < 0 && cur < 0) || (min > 0 && cur > 0 && kotlin.math.abs(cur - min) <= 2)
            label + if (checked) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("⏱ Автовыключение (Таймер сна)")
            .setItems(labels) { _, idx ->
                val (min, label) = options[idx]
                wf.setSleepTimer(min)
                toast("⏱ Автовыключение: $label")
            }
            .show()
    }

    private fun showPlaybackSpeedPicker(player: NativeWebVideoPlayer) {
        val rates = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
        val labels = rates.map { r ->
            val lbl = if (r == 1.0f) "Обычная (1x)" else "${String.format(Locale.US, "%.2gx", r).replace(".00x", "x")}"
            lbl + if (kotlin.math.abs(r - player.currentRate) < 0.04f) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("⚡ Скорость воспроизведения")
            .setItems(labels) { _, idx ->
                val chosen = rates[idx]
                player.setSpeed(chosen)
                toast("⚡ Скорость: ${labels[idx].removeSuffix(" ✓")}")
            }
            .show()
    }

    private fun applyUpdatedSubtitleStyle(wf: TvWatchFragment?, player: NativeWebVideoPlayer?) {
        val spec = prefs.getSubtitleStyleSpec()
        player?.setSubtitleStyle(spec)
        wf?.refreshSubtitleAppearance()
    }

    private fun showSubtitleCustomizationMenu(wf: TvWatchFragment?, player: NativeWebVideoPlayer?) {
        val items = arrayOf(
            "↕ Положение: ${NativeWebVideoPlayer.formatCaptionPositionLabel(prefs.captionPosition)}",
            "🔠 Размер шрифта: ${prefs.captionScalePercent}%",
            "🎨 Цвет текста: ${NativeWebVideoPlayer.formatCaptionColorLabel(prefs.captionTextColor)}",
            "✒ Шрифт: ${NativeWebVideoPlayer.formatCaptionFontLabel(prefs.captionFont)}",
            "⬛ Фон подложки: ${NativeWebVideoPlayer.formatCaptionBgLabel(prefs.captionBackground)}",
            "↺ Сбросить к стандарту YouTube TV (Внизу · 110% · Без фона)"
        )
        AlertDialog.Builder(this)
            .setTitle("📝 Настройка субтитров")
            .setItems(items) { _, idx ->
                when (idx) {
                    0 -> showCaptionPositionPicker(wf, player)
                    1 -> showCaptionScalePicker(wf, player)
                    2 -> showCaptionColorPicker(wf, player)
                    3 -> showCaptionFontPicker(wf, player)
                    4 -> showCaptionBgPicker(wf, player)
                    5 -> {
                        prefs.captionPosition = "bottom"
                        prefs.captionScalePercent = 110
                        prefs.captionTextColor = "white"
                        prefs.captionFont = "sans"
                        prefs.captionBackground = "shadow"
                        applyUpdatedSubtitleStyle(wf, player)
                        toast("📝 Субтитры сброшены к стандарту YouTube TV (внизу без фона)")
                    }
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showCaptionPositionPicker(wf: TvWatchFragment?, player: NativeWebVideoPlayer?) {
        val keys = listOf("bottom", "low_mid", "top")
        val cur = prefs.captionPosition
        val labels = keys.map { k ->
            NativeWebVideoPlayer.formatCaptionPositionLabel(k) + if (k == cur) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("↕ Положение субтитров")
            .setItems(labels) { _, idx ->
                prefs.captionPosition = keys[idx]
                applyUpdatedSubtitleStyle(wf, player)
                showSubtitleCustomizationMenu(wf, player)
            }
            .show()
    }

    private fun showCaptionScalePicker(wf: TvWatchFragment?, player: NativeWebVideoPlayer?) {
        val scales = listOf(85, 100, 110, 125, 145, 170)
        val cur = prefs.captionScalePercent
        val labels = scales.map { s ->
            when (s) {
                85 -> "Мелкий (85%)"
                100 -> "Обычный (100%)"
                110 -> "Стандарт ТВ (110%)"
                125 -> "Крупный (125%)"
                145 -> "Очень крупный (145%)"
                else -> "Максимальный (170%)"
            } + if (s == cur) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("🔠 Размер субтитров")
            .setItems(labels) { _, idx ->
                prefs.captionScalePercent = scales[idx]
                applyUpdatedSubtitleStyle(wf, player)
                showSubtitleCustomizationMenu(wf, player)
            }
            .show()
    }

    private fun showCaptionColorPicker(wf: TvWatchFragment?, player: NativeWebVideoPlayer?) {
        val keys = listOf("white", "yellow", "cream", "cyan", "green")
        val cur = prefs.captionTextColor
        val labels = keys.map { k ->
            NativeWebVideoPlayer.formatCaptionColorLabel(k) + if (k == cur) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("🎨 Цвет текста субтитров")
            .setItems(labels) { _, idx ->
                prefs.captionTextColor = keys[idx]
                applyUpdatedSubtitleStyle(wf, player)
                showSubtitleCustomizationMenu(wf, player)
            }
            .show()
    }

    private fun showCaptionFontPicker(wf: TvWatchFragment?, player: NativeWebVideoPlayer?) {
        val keys = listOf("sans", "condensed", "serif", "mono")
        val cur = prefs.captionFont
        val labels = keys.map { k ->
            NativeWebVideoPlayer.formatCaptionFontLabel(k) + if (k == cur) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("✒ Шрифт субтитров")
            .setItems(labels) { _, idx ->
                prefs.captionFont = keys[idx]
                applyUpdatedSubtitleStyle(wf, player)
                showSubtitleCustomizationMenu(wf, player)
            }
            .show()
    }

    private fun showCaptionBgPicker(wf: TvWatchFragment?, player: NativeWebVideoPlayer?) {
        val keys = listOf("translucent", "shadow", "dark", "cinema")
        val cur = prefs.captionBackground
        val labels = keys.map { k ->
            NativeWebVideoPlayer.formatCaptionBgLabel(k) + if (k == cur) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("⬛ Фон подложки субтитров")
            .setItems(labels) { _, idx ->
                prefs.captionBackground = keys[idx]
                applyUpdatedSubtitleStyle(wf, player)
                showSubtitleCustomizationMenu(wf, player)
            }
            .show()
    }

    fun showChaptersPicker(wf: TvWatchFragment, player: NativeWebVideoPlayer) {
        val official = wf.activeChaptersList
        val fallback = if (official.isEmpty()) {
            MarkdownFormatter.extractChapters(wf.descriptionText).map {
                YouTubeFeedParser.VideoChapterMarker(it.label, it.seconds * 1000L)
            }
        } else official
        if (fallback.isEmpty()) {
            toast("В этом видео и описании не найдены главы")
            return
        }
        val curPos = player.currentPositionMs
        val activeIdx = YouTubeFeedParser.findActiveChapter(fallback, curPos)?.first ?: -1
        val labels = fallback.mapIndexed { idx, ch ->
            val prefix = if (idx == activeIdx) "▶ " else ""
            "$prefix[${NativeWebVideoPlayer.formatMs(ch.startMs)}] ${ch.title}"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("📑 Главы ролика (${fallback.size})")
            .setItems(labels) { _, idx ->
                val ch = fallback[idx]
                player.seekToMs(ch.startMs)
                toast("⏩ ${NativeWebVideoPlayer.formatMs(ch.startMs)} • ${ch.title}")
            }
            .show()
    }

    private fun showLikeSubscribeMenu(wf: TvWatchFragment) {
        val vid = wf.activeVideo ?: return
        val cid = wf.activeChannelId
        val items = mutableListOf(
            "👍 Нравится (добавить в «Понравившиеся»)",
            "👎 Не нравится (Dislike на YouTube)",
            "📂 Сохранить в плейлист YouTube...",
            "⭐ Сохранить в локальное Избранное"
        )
        if (cid.isNotBlank()) {
            items += "🔔 Подписаться на канал (${vid.channelName.ifBlank { cid }})"
            items += "🔕 Отписаться от канала"
        }
        AlertDialog.Builder(this)
            .setTitle("Взаимодействие с видео")
            .setItems(items.toTypedArray()) { _, idx ->
                when (idx) {
                    0 -> lifecycleScope.launch {
                        val r = withContext(Dispatchers.IO) {
                            innerTubeClient.rateVideo(vid.videoId, YouTubeInnerTubeClient.VideoRating.LIKE)
                        }
                        r.onSuccess { toast("👍 Отправлено в YouTube: Нравится") }
                            .onFailure { toast("Ошибка: ${it.message}") }
                    }
                    1 -> lifecycleScope.launch {
                        val r = withContext(Dispatchers.IO) {
                            innerTubeClient.rateVideo(vid.videoId, YouTubeInnerTubeClient.VideoRating.DISLIKE)
                        }
                        r.onSuccess { toast("👎 Отправлено в YouTube: Не нравится") }
                            .onFailure { toast("Ошибка: ${it.message}") }
                    }
                    2 -> showAddToPlaylistDialog(vid)
                    3 -> {
                        prefs.addBookmark(vid.title, vid.watchUrl)
                        browseFragment()?.refreshStaticRows()
                        toast("⭐ Сохранено в Избранное")
                    }
                    4 -> if (cid.isNotBlank()) lifecycleScope.launch {
                        val r = withContext(Dispatchers.IO) { innerTubeClient.subscribeChannel(cid, true) }
                        r.onSuccess { toast("🔔 Подписка оформлена") }
                            .onFailure { toast("Ошибка подписки: ${it.message}") }
                    }
                    5 -> if (cid.isNotBlank()) lifecycleScope.launch {
                        val r = withContext(Dispatchers.IO) { innerTubeClient.subscribeChannel(cid, false) }
                        r.onSuccess { toast("🔕 Вы отписались") }
                            .onFailure { toast("Ошибка: ${it.message}") }
                    }
                }
            }
            .show()
    }

    private fun showTtsHubMenu(wf: TvWatchFragment) {
        val opts = arrayOf(
            "🌐 Язык озвучки TTS (${prefs.liveTtsTargetLang.uppercase()})",
            "👨/👩 Голос озвучки TTS",
            "🎚 Громкость оригинала при TTS (${prefs.liveTtsOrigVolumePercent}%)"
        )
        AlertDialog.Builder(this)
            .setTitle("Настройки TTS-озвучки")
            .setItems(opts) { _, idx ->
                when (idx) {
                    0 -> showTtsLanguagePicker(wf)
                    1 -> showTvVoiceSettingsDialog()
                    2 -> showTtsMixSettingsDialog()
                }
            }
            .show()
    }

    private fun showShareQrDialog(item: YouTubeFeedParser.NativeVideoItem) {
        val bmp = QrCodeHelper.renderQrBitmap(item.watchUrl, 360)
        val iv = android.widget.ImageView(this).apply {
            setImageBitmap(bmp)
            setPadding(24, 24, 24, 12)
        }
        AlertDialog.Builder(this)
            .setTitle("QR-код ссылки на видео")
            .setMessage(item.watchUrl)
            .setView(iv)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    fun showCaptionPickerFromPlayer(player: NativeWebVideoPlayer) {
        showCaptionTrackPicker(player)
    }

    private fun showCaptionTrackPicker(player: NativeWebVideoPlayer) {
        val wf = watchFragment()
        val vid = wf?.activeVideo?.videoId.orEmpty()
        val existingCatalog = wf?.serverCaptionCatalogFor(vid)
        if (existingCatalog != null || vid.isBlank()) {
            presentCaptionCatalogDialog(player, existingCatalog ?: YouTubeTranscriptClient.CaptionCatalog())
            return
        }
        toast("Загружаю все языки субтитров с сервера YouTube...")
        lifecycleScope.launch {
            val fetched = withContext(Dispatchers.IO) {
                val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
                YouTubeTranscriptClient.fetchServerCaptionCatalog(
                    httpClient = streamHttpClient,
                    innerTubeClient = innerTubeClient,
                    cookieProvider = { cookies },
                    videoId = vid
                )
            }
            wf?.updateServerCaptionCatalog(fetched, vid)
            if (!isFinishing && !isDestroyed) {
                presentCaptionCatalogDialog(player, fetched)
            }
        }
    }

    private fun presentCaptionCatalogDialog(
        player: NativeWebVideoPlayer,
        catalog: YouTubeTranscriptClient.CaptionCatalog
    ) {
        val mergedTracks = LinkedHashMap<String, YouTubeTranscriptClient.CaptionTrack>()
        catalog.tracks.forEach { t ->
            if (t.langCode.isNotBlank()) mergedTracks[t.langCode.lowercase()] = t
        }
        player.availableCaptionTracks.forEach { pt ->
            val key = pt.languageCode.lowercase()
            if (key.isNotBlank() && !mergedTracks.containsKey(key)) {
                mergedTracks[key] = YouTubeTranscriptClient.CaptionTrack(
                    baseUrl = "",
                    langCode = pt.languageCode,
                    isAutoGenerated = false,
                    languageName = pt.languageName,
                    isTranslatable = true
                )
            }
        }
        val origTracks = mergedTracks.values.toList()
        val transPool = catalog.translationLanguages
        val popularPairs = listOf(
            "ru" to "Русский",
            "en" to "English",
            "uk" to "Українська",
            "de" to "Deutsch",
            "es" to "Español",
            "fr" to "Français",
            "zh-Hans" to "中文(简体)",
            "ja" to "日本語"
        )
        val quickTrans = popularPairs.filter { (code, _) ->
            !mergedTracks.containsKey(code.lowercase()) &&
                (transPool.isEmpty() || transPool.any { it.langCode.equals(code, ignoreCase = true) })
        }

        val labels = mutableListOf("✕ Выключить субтитры")
        val actions = mutableListOf<() -> Unit>({
            player.setCaptionsEnabled(false)
            toast("💬 Субтитры выключены")
        })

        origTracks.forEach { tr ->
            val autoTag = if (tr.isAutoGenerated) " [авто]" else ""
            val check = if (player.captionsEnabled && tr.langCode.equals(player.activeCaptionLang, ignoreCase = true)) " ✓" else ""
            labels += "• ${tr.languageName.ifBlank { tr.langCode.uppercase() }} (${tr.langCode})$autoTag$check"
            actions += {
                player.setCaptionsEnabled(true, tr.langCode)
                toast("💬 Субтитры: ${tr.languageName.ifBlank { tr.langCode }}")
            }
        }
        quickTrans.forEach { (code, name) ->
            val check = if (player.captionsEnabled && code.equals(player.activeCaptionLang, ignoreCase = true)) " ✓" else ""
            labels += "🌐 Перевод YouTube → $name ($code)$check"
            actions += {
                player.setCaptionsEnabled(true, code)
                toast("🌐 Автоперевод субтитров: $name ($code)")
            }
        }
        if (transPool.isNotEmpty()) {
            labels += "🌍 Все языки перевода сервера YouTube (${transPool.size})..."
            actions += {
                val allLabels = transPool.map { tl ->
                    val check = if (player.captionsEnabled && tl.langCode.equals(player.activeCaptionLang, ignoreCase = true)) " ✓" else ""
                    "${tl.langName} (${tl.langCode})$check"
                }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle("Автоперевод сервера YouTube (${transPool.size})")
                    .setItems(allLabels) { _, idx ->
                        val picked = transPool[idx]
                        player.setCaptionsEnabled(true, picked.langCode)
                        toast("🌐 Автоперевод: ${picked.langName}")
                    }
                    .setNegativeButton("Назад", null)
                    .show()
            }
        }

        val titleCount = if (origTracks.isNotEmpty() || transPool.isNotEmpty()) {
            "Субтитры: ${origTracks.size} дорожек · ${transPool.size} переводов"
        } else {
            "Субтитры плеера (выбор языка)"
        }
        val wfCur = watchFragment()
        if (wfCur != null) {
            val gaps = CloudSttClient.findUncaptionedGaps(wfCur.activeCues, player.currentDurationMs, minGapMs = 12_000L)
            val gapHere = CloudSttClient.pickGapForPosition(gaps, player.currentPositionMs)
            labels += if (gapHere != null) {
                "🎙 Распознать пропуск субтитров (${CloudSttClient.formatTimeMs(gapHere.startMs)}–${CloudSttClient.formatTimeMs(gapHere.endMs)} · облачный STT)"
            } else {
                "🎙 Распознать речь ролика облачным STT..."
            }
            actions += { runCloudSttForWatchVideo(wfCur, player) }
        }
        AlertDialog.Builder(this)
            .setTitle(titleCount)
            .setItems(labels.toTypedArray()) { _, idx -> actions.getOrNull(idx)?.invoke() }
            .show()
    }

    private suspend fun transcribeGapPreferringWebMse(
        videoId: String,
        gap: CloudSttClient.TimeGap,
        sttBase: String,
        sttKey: String,
        sttModel: String,
        langHint: String,
        onStatus: (String) -> Unit
    ): Result<List<SubtitleCueMatcher.CueSegment>> {
        val player = watchFragment()
            ?.takeIf { it.activeVideo?.videoId == videoId }
            ?.webPlayer
            ?.takeIf { it.activeVideoId == videoId && it.externalBackend == null }
        if (player != null) {
            val mseClip = java.io.File(cacheDir, "stt_mse_${videoId}_${gap.startMs / 1000L}.m4a")
            try {
                onStatus("🎵 Извлекаю MSE-аудиофрагмент из плеера (${CloudSttClient.formatTimeMs(gap.startMs)}–${CloudSttClient.formatTimeMs(gap.endMs)})...")
                val cap = player.captureAudioSliceM4a(gap.startMs, gap.endMs, mseClip)
                if (cap.isSuccess) {
                    return CloudSttClient.transcribeLocalAudioFile(
                        http = streamHttpClient,
                        cacheDir = cacheDir,
                        audioFile = cap.getOrThrow(),
                        gap = gap,
                        sttBaseUrl = sttBase,
                        sttApiKey = sttKey,
                        sttModel = sttModel,
                        langHint = langHint,
                        onStatus = onStatus
                    )
                } else {
                    TelemetryLogBuffer.record("STT", "MSE capture skipped: ${cap.exceptionOrNull()?.message}")
                }
            } finally {
                runCatching { mseClip.delete() }
            }
        }
        return CloudSttClient.transcribeGap(
            http = streamHttpClient,
            cacheDir = cacheDir,
            videoId = videoId,
            gap = gap,
            sttBaseUrl = sttBase,
            sttApiKey = sttKey,
            sttModel = sttModel,
            langHint = langHint,
            onStatus = onStatus
        )
    }

    private fun runCloudSttForWatchVideo(wf: TvWatchFragment, player: NativeWebVideoPlayer) {
        val vid = wf.activeVideo?.videoId.orEmpty()
        if (vid.isBlank()) {
            toast("Видео не выбрано")
            return
        }
        val cfg = prefs.resolveEffectiveSttConfig()
        if (cfg == null) {
            showCloudSttSetupDialog {
                runCloudSttForWatchVideo(wf, player)
            }
            return
        }
        val gaps = CloudSttClient.findUncaptionedGaps(wf.activeCues, player.currentDurationMs, minGapMs = 12_000L)
        val pickedGap = CloudSttClient.pickGapForPosition(gaps, player.currentPositionMs)
            ?: CloudSttClient.TimeGap(
                startMs = (player.currentPositionMs - 10_000L).coerceAtLeast(0L),
                endMs = minOf(
                    (player.currentPositionMs + 80_000L),
                    if (player.currentDurationMs > 0L) player.currentDurationMs else player.currentPositionMs + 80_000L
                )
            )
        val (sttBase, sttKey, sttModel) = cfg
        val rangeTxt = "${CloudSttClient.formatTimeMs(pickedGap.startMs)}–${CloudSttClient.formatTimeMs(pickedGap.endMs)}"
        toast("🎙 Запускаю облачный STT для фрагмента $rangeTxt...")
        lifecycleScope.launch {
            val sttRes = transcribeGapPreferringWebMse(
                videoId = vid,
                gap = pickedGap,
                sttBase = sttBase,
                sttKey = sttKey,
                sttModel = sttModel,
                langHint = prefs.liveTtsTargetLang.ifBlank { prefs.youtubeHl },
                onStatus = { msg -> mainHandler.post { TelemetryLogBuffer.record("STT", msg) } }
            )
            if (isFinishing || isDestroyed) return@launch
            sttRes.onSuccess { segs ->
                if (segs.isEmpty()) {
                    toast("🎙 Речь в фрагменте $rangeTxt не обнаружена")
                    return@onSuccess
                }
                wf.applyRecoveredSttCues(segs, prefs.liveTtsTargetLang.ifBlank { "ru" })
                val updatedCues = wf.activeCues
                val existingCache = getCachedTranscript(vid)
                cacheTranscript(
                    (existingCache ?: YouTubeTranscriptClient.TranscriptResult(
                        ok = true,
                        videoId = vid,
                        title = wf.activeVideo?.title.orEmpty(),
                        source = "cloud_stt",
                        language = prefs.liveTtsTargetLang.ifBlank { "ru" },
                        text = "",
                        cues = updatedCues
                    )).copy(
                        ok = true,
                        source = if (existingCache != null && !existingCache.source.contains("stt")) "${existingCache.source}+stt" else existingCache?.source ?: "cloud_stt",
                        cues = updatedCues,
                        text = YouTubeTranscriptClient.formatCuesAsText(updatedCues, prefs.includeTimestamps)
                    )
                )
                toast("✅ Распознано ${segs.size} фраз ($rangeTxt) — добавлено в субтитры!")
            }.onFailure { err ->
                TelemetryLogBuffer.record("STT", "Ошибка STT: ${err.message}", isError = true)
                AlertDialog.Builder(this@TvMainActivity)
                    .setTitle("Ошибка облачного STT")
                    .setMessage(err.message ?: "Неизвестная ошибка")
                    .setPositiveButton("Настроить STT") { _, _ -> showCloudSttSetupDialog() }
                    .setNegativeButton("Закрыть", null)
                    .show()
            }
        }
    }

    private fun showCloudSttSetupDialog(onConfigured: () -> Unit = {}) {
        val dp = resources.displayMetrics.density
        val pad = (16 * dp).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val info = TextView(this).apply {
            text = "Для распознавания кусков речи без встроенных субтитров выберите облачный STT (Groq Whisper бесплатно по ключу, OpenAI Whisper или OpenRouter Audio):"
            textSize = 13f
        }
        val etUrl = EditText(this).apply { hint = "STT Base URL"; setText(prefs.sttBaseUrl) }
        val etKey = EditText(this).apply { hint = "STT API Key"; setText(prefs.sttApiKey) }
        val etModel = EditText(this).apply { hint = "STT Model"; setText(prefs.sttModel) }
        val btnGroq = Button(this).apply {
            text = "⚡ Groq Whisper Free (whisper-large-v3-turbo)"
            setOnClickListener {
                etUrl.setText("https://api.groq.com/openai/v1")
                etModel.setText("whisper-large-v3-turbo")
                toast("Укажите бесплатный ключ console.groq.com")
            }
        }
        val btnOpenAi = Button(this).apply {
            text = "🎙 OpenAI Whisper (whisper-1)"
            setOnClickListener {
                etUrl.setText("https://api.openai.com/v1")
                etModel.setText("whisper-1")
            }
        }
        val btnOpenRouterAudio = Button(this).apply {
            text = "☁ OpenRouter Audio (взять ваш OpenRouter Key)"
            setOnClickListener {
                etUrl.setText("https://openrouter.ai/api/v1")
                if (prefs.apiKey.isNotBlank() && prefs.apiBaseUrl.contains("openrouter.ai", true)) {
                    etKey.setText(prefs.apiKey)
                }
                etModel.setText("google/gemini-2.5-flash")
                toast("OpenRouter аудио-модель (нужен положительный баланс центы/мин)")
            }
        }
        val sttKeyButtons = buildKeyEntryButtons(etKey, "STT Key")
        (listOf(info, btnGroq, btnOpenAi, btnOpenRouterAudio, etUrl, etKey) + sttKeyButtons + listOf(etModel)).forEach { box.addView(it) }
        AlertDialog.Builder(this)
            .setTitle("🎙 Настройка облачного распознавания речи")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Сохранить и запустить") { _, _ ->
                prefs.sttBaseUrl = etUrl.text.toString()
                prefs.sttApiKey = etKey.text.toString()
                prefs.sttModel = etModel.text.toString()
                if (prefs.resolveEffectiveSttConfig() != null) {
                    onConfigured()
                } else {
                    toast("Укажите URL и API-ключ STT")
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showTtsLanguagePicker(wf: TvWatchFragment) {
        val langs = listOf("ru" to "Русский (RU)", "en" to "English (EN)", "uk" to "Українська (UK)", "de" to "Deutsch (DE)", "es" to "Español (ES)", "fr" to "Français (FR)")
        val cur = prefs.liveTtsTargetLang.lowercase()
        val labels = langs.map { (code, name) -> name + if (code == cur) " ✓" else "" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Язык озвучки субтитров (TTS)")
            .setItems(labels) { _, idx ->
                val picked = langs[idx].first
                prefs.liveTtsTargetLang = picked
                tts?.language = Locale(picked)
                liveSubVideoId = ""
                wf.syncTtsButtonUi()
                toast("🗣 Язык озвучки: ${langs[idx].second}")
            }
            .show()
    }

    private fun showTtsMixSettingsDialog() {
        val origVols = listOf(0, 10, 25, 50, 100)
        val labels = origVols.map { v ->
            val desc = if (v == 0) "0% (оригинал выключен)" else "$v% громкости оригинала"
            desc + if (v == prefs.liveTtsOrigVolumePercent) " ✓" else ""
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Громкость оригинала при TTS-озвучке")
            .setItems(labels) { _, idx ->
                prefs.liveTtsOrigVolumePercent = origVols[idx]
                toast("🎚 Громкость оригинала при озвучке: ${origVols[idx]}%")
            }
            .show()
    }

    fun showTextInfoDialog(title: String, bodyText: String) {
        val sv = ScrollView(this).apply {
            setPadding(24, 16, 24, 16)
            setBackgroundResource(R.drawable.tv_scroll_bg)
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
            isFocusable = true
            isFocusableInTouchMode = true
            isVerticalScrollBarEnabled = true
        }
        val tv = TextView(this).apply {
            text = bodyText
            textSize = 14f
            isFocusable = false
            setTextColor(ContextCompat.getColor(this@TvMainActivity, R.color.tv_text_primary))
            setLineSpacing(4f, 1.15f)
        }
        sv.addView(tv)
        sv.setOnKeyListener { _, keyCode, ev ->
            if (ev.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            val step = maxOf((sv.height * 0.55f).toInt(), 160)
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> {
                    if (sv.canScrollVertically(1)) {
                        sv.smoothScrollBy(0, step)
                        true
                    } else false
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP -> {
                    if (sv.canScrollVertically(-1)) {
                        sv.smoothScrollBy(0, -step)
                        true
                    } else false
                }
                else -> false
            }
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(sv)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    fun showTvSettingsDialog() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 16, 28, 16)
        }
        val tvTunLabel = TextView(this).apply {
            text = "TunXBox (:8766)"
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@TvMainActivity, R.color.tv_text_secondary))
        }
        val etTunUrl = EditText(this).apply {
            hint = "TunXBox URL (http://127.0.0.1:8766)"
            setText(prefs.tunXboxBaseUrl)
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val etTunToken = EditText(this).apply {
            hint = "TunXBox Bearer токен (из Remote Diagnostics)"
            setText(prefs.tunXboxToken)
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val tunKeyButtons = buildKeyEntryButtons(etTunToken, "TunXBox токен", isTunToken = true) {
            if (etTunUrl.text.toString().isBlank()) etTunUrl.setText("http://127.0.0.1:8766")
        }
        val etApiUrl = EditText(this).apply { hint = "API Base URL"; setText(prefs.apiBaseUrl) }
        val etApiKey = EditText(this).apply { hint = "Direct API Key (для OpenRouter / LAN)"; setText(prefs.apiKey) }
        val apiKeyButtons = buildKeyEntryButtons(etApiKey, "API Key")
        val etApiModel = EditText(this).apply { hint = "API Model (auto:free для авто-лучшей)"; setText(prefs.apiModel) }
        val cbOpenRouterAutoFree = CheckBox(this).apply {
            text = "🏆 OpenRouter: автовыбор самой мощной :free модели (+фолбэк)"
            isChecked = prefs.openRouterAutoBestFree
        }
        val btnOpenRouterPreset = Button(this).apply {
            text = "🌐 Шаблон: OpenRouter Free (Авто-лучшая :free)"
            setOnClickListener {
                etApiUrl.setText("https://openrouter.ai/api/v1")
                etApiModel.setText("auto:free")
                cbOpenRouterAutoFree.isChecked = true
                prefs.selectedProviderId = "openrouter_free"
                toast("Подставлен OpenRouter Free (автовыбор топ :free модели) — введите API Key и нажмите Сохранить")
            }
        }
        val btnOpenRouterRanking = Button(this).apply {
            text = "📊 Рейтинг :free моделей OpenRouter (live)"
            setOnClickListener {
                val urlInput = etApiUrl.text.toString().trim()
                val effUrl = if (urlInput.contains("openrouter.ai", ignoreCase = true)) urlInput else "https://openrouter.ai/api/v1"
                showOpenRouterFreeRankingDialog(
                    baseUrl = effUrl,
                    apiKey = etApiKey.text.toString().trim(),
                    onPicked = { pickedId ->
                        etApiUrl.setText("https://openrouter.ai/api/v1")
                        etApiModel.setText(pickedId)
                        val isAuto = pickedId == "auto:free" || pickedId == "openrouter/free"
                        cbOpenRouterAutoFree.isChecked = isAuto
                    }
                )
            }
        }
        val etSttUrl = EditText(this).apply { hint = "Cloud STT URL (Groq / OpenAI / OpenRouter)"; setText(prefs.sttBaseUrl) }
        val etSttKey = EditText(this).apply { hint = "Cloud STT API Key"; setText(prefs.sttApiKey) }
        val sttKeyButtonsSettings = buildKeyEntryButtons(etSttKey, "STT Key")
        val etSttModel = EditText(this).apply { hint = "Cloud STT Model (whisper-large-v3-turbo / gemini-2.5-flash)"; setText(prefs.sttModel) }
        val btnSttGroqPreset = Button(this).apply {
            text = "🎙 Шаблон STT: Groq Whisper Free"
            setOnClickListener {
                etSttUrl.setText("https://api.groq.com/openai/v1")
                etSttModel.setText("whisper-large-v3-turbo")
                toast("Подставлен Groq Whisper Free — введите ключ Groq и сохраните")
            }
        }
        val etYtHl = EditText(this).apply { hint = "YouTube язык hl (ru, en, uk...)"; setText(prefs.youtubeHl) }
        val etYtGl = EditText(this).apply { hint = "YouTube регион gl (RU, US, DE, TR...)"; setText(prefs.youtubeGl) }
        val cbOnDeviceRecs = CheckBox(this).apply {
            text = "📺 Рекомендации на этом устройстве (персонализация профиля ТВ)"
            isChecked = prefs.onDeviceRecommendationsEnabled
        }
        val cbAutoRefreshRecs = CheckBox(this).apply {
            text = "🔄 Автообновление рекомендаций (при переходе и возврате)"
            isChecked = prefs.autoRefreshRecommendationsEnabled
        }
        val tvBgSectionLabel = TextView(this).apply {
            text = "📡 Фоновые процессы и ускорение видео (Media3)"
            textSize = 13f
            setPadding(0, 12, 0, 4)
            setTextColor(ContextCompat.getColor(this@TvMainActivity, R.color.tv_text_secondary))
        }
        val cbAutoPrefetchSubs = CheckBox(this).apply {
            text = "📥 Фоновая предзагрузка субтитров открытого и ленточных видео"
            isChecked = prefs.autoPrefetchTranscript
        }
        val cbNativePlayer = CheckBox(this).apply {
            text = "⚡ Нативный Media3 плеер (1080p SurfaceView; авто-переход в WebView при 403)"
            isChecked = prefs.nativePlayerEnabled
        }
        val cbMultiThreadVideo = CheckBox(this).apply {
            text = "🚀 Многопоточная загрузка Media3 (2–3 Range-потока)"
            isChecked = prefs.multiThreadVideoEnabled
        }
        val cbIdleVideoPrefetch = CheckBox(this).apply {
            text = "📦 Предзагрузка старта видео (до 1080p) в простое"
            isChecked = prefs.idleVideoPrefetchEnabled
        }
        val cbAdBlocker = CheckBox(this).apply {
            text = "🛡 Фильтр трекеров/рекламы (AdTrackBlocker, опционально)"
            isChecked = prefs.adBlockerEnabled
        }
        val initCacheMb = VideoCacheManager.getCacheSizeBytes(this) / (1024.0 * 1024.0)
        val btnClearCaches = Button(this).apply {
            text = String.format(Locale.US, "🗑 Очистить кэш видео и субтитров (%.1f МБ)", initCacheMb)
            setOnClickListener {
                VideoCacheManager.clearCache(this@TvMainActivity)
                synchronized(transcriptLruCache) { transcriptLruCache.evictAll() }
                summaryCache.clear()
                prefetchFailedIds.clear()
                text = "🗑 Очистить кэш видео и субтитров (0.0 МБ)"
                toast("🗑 Кэш видео, субтитров и саммари очищен")
            }
        }
        val cbAutoTts = CheckBox(this).apply { text = "Автоозвучка ответов ИИ"; isChecked = prefs.autoReadTts }
        val cbDuck = CheckBox(this).apply { text = "Приглушать видео при TTS-дубляже"; isChecked = prefs.liveTtsDuckVideo }
        val cbClock = CheckBox(this).apply { text = "🕒 Показывать часы в верхнем правом углу"; isChecked = prefs.showTvClock }
        val cbAutoNext = CheckBox(this).apply { text = "⏭ Автопереход к следующему видео"; isChecked = prefs.watchAutoplayNext }
        val cbLan = CheckBox(this).apply { text = "Разрешить LAN/OTA (:8778)"; isChecked = prefs.debugAllowLan }
        val tok = prefs.ensureDebugToken()
        val etOtaToken = EditText(this).apply {
            hint = "OTA токен (:8778)"
            setText(tok)
            isFocusable = true
            isFocusableInTouchMode = true
        }
        val btnShortOtaTok = Button(this).apply {
            text = "🔑 Задать короткий OTA-токен: 2"
            setOnClickListener {
                etOtaToken.setText("2")
                prefs.debugToken = "2"
                toast("OTA-токен установлен: 2")
            }
        }
        cbLan.setOnCheckedChangeListener { _, isChecked ->
            if (prefs.debugAllowLan != isChecked) {
                prefs.debugAllowLan = isChecked
                TelemetryKeepAliveService.restartServer(this@TvMainActivity, prefs)
                toast(if (isChecked) "📡 LAN/OTA :8778 включён" else "📡 Только localhost :8778")
            }
        }
        var settingsDlg: AlertDialog? = null
        fun applyDialogSettings(): Boolean {
            prefs.tunXboxBaseUrl = etTunUrl.text.toString().ifBlank { "http://127.0.0.1:8766" }
            prefs.tunXboxToken = etTunToken.text.toString()
            prefs.apiBaseUrl = etApiUrl.text.toString()
            prefs.apiKey = etApiKey.text.toString()
            prefs.apiModel = etApiModel.text.toString()
            prefs.openRouterAutoBestFree = cbOpenRouterAutoFree.isChecked
            prefs.sttBaseUrl = etSttUrl.text.toString()
            prefs.sttApiKey = etSttKey.text.toString()
            prefs.sttModel = etSttModel.text.toString()
            val oldHl = prefs.youtubeHl
            val oldGl = prefs.youtubeGl
            val oldOnDeviceRecs = prefs.onDeviceRecommendationsEnabled
            prefs.youtubeHl = etYtHl.text.toString()
            prefs.youtubeGl = etYtGl.text.toString()
            prefs.onDeviceRecommendationsEnabled = cbOnDeviceRecs.isChecked
            prefs.autoRefreshRecommendationsEnabled = cbAutoRefreshRecs.isChecked
            prefs.autoPrefetchTranscript = cbAutoPrefetchSubs.isChecked
            prefs.nativePlayerEnabled = cbNativePlayer.isChecked
            prefs.multiThreadVideoEnabled = cbMultiThreadVideo.isChecked
            prefs.idleVideoPrefetchEnabled = cbIdleVideoPrefetch.isChecked
            prefs.adBlockerEnabled = cbAdBlocker.isChecked
            if (!prefs.autoPrefetchTranscript) {
                bgWatchPrefetchJob?.cancel()
                bgRecsPrefetchJob?.cancel()
            }
            if (!prefs.idleVideoPrefetchEnabled) {
                bgVideoPrefetchJob?.cancel()
            }
            if (!prefs.onDeviceRecommendationsEnabled) {
                prefs.deviceVisitorData = ""
            }
            val feedConfigChanged = (oldHl != prefs.youtubeHl || oldGl != prefs.youtubeGl || oldOnDeviceRecs != prefs.onDeviceRecommendationsEnabled)
            browseFragment()?.refreshStaticRows()
            prefs.autoReadTts = cbAutoTts.isChecked
            prefs.liveTtsOrigVolumePercent = if (cbDuck.isChecked) 10 else 100
            prefs.showTvClock = cbClock.isChecked
            prefs.watchAutoplayNext = cbAutoNext.isChecked
            syncClockVisibility()
            val otaInput = etOtaToken.text.toString().trim()
            if (otaInput.isNotBlank()) {
                prefs.debugToken = otaInput
            }
            val lanChanged = prefs.debugAllowLan != cbLan.isChecked
            prefs.debugAllowLan = cbLan.isChecked
            if (lanChanged) TelemetryKeepAliveService.restartServer(this, prefs)
            return feedConfigChanged
        }
        val btnPreload = Button(this).apply {
            text = "⏳ Предзагрузка буфера видео: ${NativeWebVideoPlayer.formatPreloadLabel(prefs.bufferPreloadSeconds)}"
            setOnClickListener {
                showBufferPreloadPicker { chosen ->
                    text = "⏳ Предзагрузка буфера видео: ${NativeWebVideoPlayer.formatPreloadLabel(chosen)}"
                }
            }
        }
        val btnBufPos = Button(this).apply {
            text = "📊 Панель буфера: ${NativeWebVideoPlayer.formatBufferPositionLabel(prefs.bufferInfoPosition)}"
            setOnClickListener {
                showBufferPositionPicker(watchFragment()?.webPlayer) { chosen ->
                    text = "📊 Панель буфера: ${NativeWebVideoPlayer.formatBufferPositionLabel(chosen)}"
                }
            }
        }
        val btnSubStyle = Button(this).apply {
            text = "📝 Субтитры: ${prefs.captionScalePercent}% · ${NativeWebVideoPlayer.formatCaptionPositionLabel(prefs.captionPosition)}"
            setOnClickListener {
                val wf = watchFragment()
                showSubtitleCustomizationMenu(wf, wf?.webPlayer)
            }
        }
        val btnExitApp = Button(this).apply {
            text = "⏻ Закрыть / Перезапустить приложение"
            setOnClickListener {
                applyDialogSettings()
                settingsDlg?.dismiss()
                showExitAppDialog()
            }
        }

        (listOf(
            tvTunLabel,
            etTunUrl,
            etTunToken
        ) + tunKeyButtons + listOf(
            etApiUrl,
            etApiKey
        ) + apiKeyButtons + listOf(
            etApiModel,
            btnOpenRouterPreset,
            btnOpenRouterRanking,
            cbOpenRouterAutoFree,
            btnSttGroqPreset,
            etSttUrl,
            etSttKey
        ) + sttKeyButtonsSettings + listOf(
            etSttModel,
            etYtHl,
            etYtGl,
            cbOnDeviceRecs,
            cbAutoRefreshRecs,
            tvBgSectionLabel,
            cbAutoPrefetchSubs,
            cbNativePlayer,
            cbMultiThreadVideo,
            cbIdleVideoPrefetch,
            cbAdBlocker,
            btnClearCaches,
            btnPreload,
            btnBufPos,
            btnSubStyle,
            cbAutoTts,
            cbDuck,
            cbClock,
            cbAutoNext,
            cbLan,
            etOtaToken,
            btnShortOtaTok,
            btnExitApp
        )).forEach { wrap.addView(it) }

        val scroll = ScrollView(this).apply { addView(wrap) }
        settingsDlg = AlertDialog.Builder(this)
            .setTitle("Настройки TubePilot TV")
            .setView(scroll)
            .setPositiveButton("Сохранить") { _, _ ->
                val feedConfigChanged = applyDialogSettings()
                if (feedConfigChanged) {
                    innerTubeClient.invalidateSession()
                    browseFragment()?.loadAllFeeds()
                    toast("Сохранено • Обновляю ленту (${prefs.youtubeHl}/${prefs.youtubeGl})")
                } else {
                    toast("Настройки сохранены")
                }
            }
            .setNeutralButton("Провайдер ИИ") { _, _ -> showProviderPickerDialog() }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    fun showExitAppDialog() {
        AlertDialog.Builder(this)
            .setTitle("Выход из TubePilot TV")
            .setMessage("Полностью закрыть приложение и остановить фоновый процесс (WebView/плеер/кэш сессии), чтобы при следующем запуске всё стартовало с нуля?")
            .setPositiveButton("⏻ Закрыть полностью") { _, _ -> closeAppCompletely(restart = false) }
            .setNeutralButton("🔄 Перезапустить") { _, _ -> closeAppCompletely(restart = true) }
            .setNegativeButton("Отмена", null)
            .show()
    }

    fun closeAppCompletely(restart: Boolean = false) {
        switchingMode = false
        liveSubJob?.cancel()
        bgWatchPrefetchJob?.cancel()
        bgRecsPrefetchJob?.cancel()
        bgVideoPrefetchJob?.cancel()
        summaryJob?.cancel()
        stopTtsReading()
        runCatching { watchFragment()?.webPlayer?.pauseAndStop() }
        if (restart) {
            runCatching {
                val restartIntent = Intent(this, TvMainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra("force_tv_mode", true)
                }
                val pi = PendingIntent.getActivity(
                    this,
                    901,
                    restartIntent,
                    PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                am?.set(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + 450L, pi)
            }
        }
        TelemetryKeepAliveService.stop(this)
        finishAffinity()
        mainHandler.postDelayed({
            runCatching { android.os.Process.killProcess(android.os.Process.myPid()) }
            kotlin.system.exitProcess(0)
        }, 140L)
    }

    private fun showProviderPickerDialog() {
        val list = WebAiProviderRegistry.all
        val labels = list.map { p -> p.name + if (p.id == prefs.selectedProviderId) " ✓" else "" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Провайдер ИИ для «✨ Суть»")
            .setItems(labels) { _, idx ->
                val chosen = list[idx]
                prefs.selectedProviderId = chosen.id
                if (chosen.id == "openrouter_free") {
                    if (!prefs.apiBaseUrl.contains("openrouter.ai", ignoreCase = true)) {
                        prefs.apiBaseUrl = "https://openrouter.ai/api/v1"
                    }
                    if (prefs.apiModel.isBlank()) prefs.apiModel = "auto:free"
                    prefs.openRouterAutoBestFree = true
                    if (prefs.apiKey.isBlank()) {
                        toast("Выбран OpenRouter Free — укажите OpenRouter API Key в Настройках")
                        showTvSettingsDialog()
                        return@setItems
                    }
                }
                toast("Выбран ИИ: ${chosen.name}")
            }
            .setNeutralButton("🏆 Топ :free OpenRouter") { _, _ ->
                showOpenRouterFreeRankingDialog(
                    baseUrl = if (prefs.apiBaseUrl.contains("openrouter.ai", ignoreCase = true)) prefs.apiBaseUrl else "https://openrouter.ai/api/v1",
                    apiKey = prefs.apiKey,
                    onPicked = { pickedId ->
                        prefs.selectedProviderId = "openrouter_free"
                        prefs.apiBaseUrl = "https://openrouter.ai/api/v1"
                        prefs.apiModel = pickedId
                        prefs.openRouterAutoBestFree = (pickedId == "auto:free" || pickedId == "openrouter/free")
                    }
                )
            }
            .show()
    }

    private fun showOpenRouterFreeRankingDialog(
        baseUrl: String,
        apiKey: String,
        onPicked: (String) -> Unit
    ) {
        toast("Загружаю каталог и рейтинг :free моделей OpenRouter...")
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                OpenRouterFreeSelector.fetchRankedFreeModels(
                    http = streamHttpClient,
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    forceRefresh = true
                )
            }
            if (isFinishing || isDestroyed) return@launch
            res.fold(
                onSuccess = { list ->
                    val rows = listOf("⚡ auto:free — Автовыбор топ :free + фолбэк") + list.take(25).mapIndexed { idx, m ->
                        val ctxK = (m.contextLength / 1000).coerceAtLeast(0)
                        val toolsTag = if (m.supportsTools) " [tools]" else ""
                        "#${idx + 1} ${m.id} · ${String.format(Locale.US, "%.1f", m.intelScore)}pts · ${ctxK}k$toolsTag"
                    }
                    AlertDialog.Builder(this@TvMainActivity)
                        .setTitle("OpenRouter Free рейтинг (${list.size} моделей)")
                        .setItems(rows.toTypedArray()) { _, idx ->
                            val picked = if (idx == 0) "auto:free" else list[idx - 1].id
                            onPicked(picked)
                            toast("Выбрана модель: $picked")
                        }
                        .setNegativeButton("Закрыть", null)
                        .show()
                },
                onFailure = { err ->
                    toast("Не удалось загрузить OpenRouter /models: ${err.message}")
                }
            )
        }
    }

    fun showTvVoiceSettingsDialog() {
        val voices = availableRussianVoices()
        val items = voices.map { v ->
            val gender = if (SubtitleCueMatcher.classifyVoiceGender(v.name, v.features) == SubtitleCueMatcher.VoiceGender.MALE) "👨 Муж." else "👩 Жен."
            "$gender • ${v.name}" + if (v.name == prefs.liveTtsVoiceName) " ✓" else ""
        }
        if (items.isEmpty()) {
            toast("Системные голоса ru-RU не найдены")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Голос русской озвучки (TTS)")
            .setItems(items.toTypedArray()) { _, idx ->
                val chosen = voices[idx]
                prefs.liveTtsVoiceName = chosen.name
                tts?.voice = chosen
                toast("Выбран голос: ${chosen.name}")
            }
            .setNeutralButton(if (prefs.liveSubtitleTtsEnabled) "Выключить озвучку" else "Включить озвучку") { _, _ ->
                toggleLiveTtsSetting()
                browseFragment()?.refreshStaticRows()
            }
            .show()
    }

    fun vaultEmailOrEmpty(): String = credentialVault.load()?.email.orEmpty()

    fun pushAccountToTvOneClick(explicitToken: String? = null) {
        if (!TvSessionTransferHelper.hasLocalYouTubeAccountCookies()) {
            AlertDialog.Builder(this)
                .setTitle("📲 Передать аккаунт на ТВ")
                .setMessage("На этом устройстве вход в YouTube ещё не выполнен.\n\nВойти сейчас в Google на этом телефоне — после входа аккаунт автоматически отправится на приставку?")
                .setPositiveButton("🔑 Войти и передать на ТВ") { _, _ ->
                    openPhoneAuthFlow(openGoogleSignIn = true, autoPushTv = true)
                }
                .setNeutralButton("Способы входа") { _, _ -> showTvAuthDialog(false) }
                .setNegativeButton("Отмена", null)
                .show()
            return
        }
        toast("🔎 Ищу приставку и передаю вход в 1 клик...")
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                TvSessionTransferHelper.pushSessionToTvBlocking(
                    context = this@TvMainActivity,
                    prefs = prefs,
                    httpClient = streamHttpClient,
                    explicitToken = explicitToken
                )
            }
            when (res) {
                is TvSessionTransferHelper.TransferResult.Success -> {
                    AlertDialog.Builder(this@TvMainActivity)
                        .setTitle("✅ Аккаунт передан на ТВ")
                        .setMessage("Устройство: ${res.deviceName} (${res.hostUrl})\nПередано cookies: ${res.cookieCount}\n\nЛента и подписки на приставке сейчас обновятся.")
                        .setPositiveButton("ОК", null)
                        .show()
                }
                is TvSessionTransferHelper.TransferResult.AuthTokenRequired -> {
                    val et = EditText(this@TvMainActivity).apply {
                        hint = "OTA-токен приставки (напр. 2)"
                        setText(prefs.lastTvPeerToken.ifBlank { "2" })
                        setSingleLine(true)
                        setPadding(24, 16, 24, 16)
                    }
                    AlertDialog.Builder(this@TvMainActivity)
                        .setTitle("🔑 Требуется OTA-токен ТВ (${res.hostUrl})")
                        .setMessage("Приставка ${res.deviceName} найдена, введите её OTA-токен из Настроек (запомнится автоматически):")
                        .setView(et)
                        .setPositiveButton("Передать") { _, _ ->
                            pushAccountToTvOneClick(et.text.toString())
                        }
                        .setNegativeButton("Отмена", null)
                        .show()
                }
                is TvSessionTransferHelper.TransferResult.NoTvFound -> {
                    AlertDialog.Builder(this@TvMainActivity)
                        .setTitle("📺 Приставка не найдена")
                        .setMessage("${res.detail}\n\nУбедитесь, что на ТВ включён «Разрешить LAN/OTA (:8778)» и устройства в одной Wi-Fi / точке доступа.")
                        .setPositiveButton("🔄 Повторить") { _, _ -> pushAccountToTvOneClick() }
                        .setNegativeButton("Закрыть", null)
                        .show()
                }
                is TvSessionTransferHelper.TransferResult.Error -> {
                    toast("❌ Ошибка передачи: ${res.message}")
                }
                TvSessionTransferHelper.TransferResult.NotLoggedInOnPhone -> {
                    toast("Сначала выполните вход в YouTube на телефоне")
                }
            }
        }
    }

    fun showTvAuthDialog(loggedIn: Boolean) {
        val signedIn = loggedIn || TvSessionTransferHelper.hasLocalYouTubeAccountCookies()
        val acctLabel = innerTubeClient.cachedAccountLabel()
            .ifBlank { CredentialVault.maskEmail(credentialVault.load()?.email.orEmpty()) }
        val statusPrefix = if (signedIn) {
            if (acctLabel.isNotBlank()) "✅ Вход: $acctLabel" else "✅ Вход в YouTube выполнен"
        } else {
            "🔒 Гостевой режим (вход не выполнен)"
        }
        val options = arrayOf(
            "1. 📲 Передать мой вход с телефона на приставку (в 1 клик)",
            "2. ⌨️ Передать логин и пароль с телефона по QR",
            "3. ⚡ Ввести / изменить сохранённый логин и пароль",
            "4. 🍪 Импорт cookies по QR с телефона",
            "5. 📺 Войти по коду ТВ (youtube.com/tv → yt.be/activate)",
            "6. 🌐 Открыть страницу входа Google здесь",
            "7. 📱 Переключиться в Режим смартфона (полный браузер)"
        )
        AlertDialog.Builder(this)
            .setTitle(statusPrefix)
            .setItems(options) { _, idx ->
                when (idx) {
                    0 -> pushAccountToTvOneClick()
                    1 -> showTvRemoteCredentialsQrDialog()
                    2 -> showTvVaultCredentialsDialog()
                    3 -> showTvQrCookiesDialog()
                    4 -> openPhoneAuthFlow(openTvCode = true)
                    5 -> openPhoneAuthFlow(openGoogleSignIn = true)
                    else -> switchToPhoneMode()
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun ensureLanServerForAuth(): Triple<String, Int, String> {
        if (!prefs.debugAllowLan) {
            prefs.debugAllowLan = true
            TelemetryKeepAliveService.restartServer(this, prefs)
        }
        val lanIp = LanDiscoveryBeacon.findPhysicalLanIps().firstOrNull() ?: "127.0.0.1"
        val tok = prefs.ensureDebugToken()
        return Triple(lanIp, prefs.debugServerPort, tok)
    }

    private fun showTvQrCompanionModal(
        title: String,
        description: String,
        url: String,
        positiveLabel: String,
        onPositive: () -> Unit
    ) {
        val dm = resources.displayMetrics
        val pad = (18 * dm.density).toInt()
        val qrSize = (230 * dm.density).toInt().coerceIn(220, 400)
        val qrBmp = runCatching { QrCodeHelper.renderQrBitmap(url, qrSize) }.getOrNull()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
        }
        root.addView(TextView(this).apply {
            text = description
            textSize = 13.5f
            setTextColor(ContextCompat.getColor(this@TvMainActivity, R.color.tv_text_secondary))
            setPadding(0, 0, 0, (12 * dm.density).toInt())
        })
        if (qrBmp != null) {
            root.addView(ImageView(this).apply {
                setImageBitmap(qrBmp)
                adjustViewBounds = true
                setPadding(10, 10, 10, 10)
                setBackgroundColor(0xFFFFFFFF.toInt())
                layoutParams = LinearLayout.LayoutParams(qrSize, qrSize).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = (10 * dm.density).toInt()
                }
            })
        }
        root.addView(TextView(this).apply {
            text = "Адрес: $url\nOTA-токен: ${prefs.ensureDebugToken()}"
            textSize = 12.5f
            gravity = Gravity.CENTER_HORIZONTAL
            setTextColor(ContextCompat.getColor(this@TvMainActivity, R.color.tv_focus))
        })
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(root)
            .setPositiveButton(positiveLabel) { _, _ -> onPositive() }
            .setNeutralButton("← Способы входа") { _, _ -> showTvAuthDialog(false) }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showTvRemoteCredentialsQrDialog() {
        val (lanIp, port, tok) = ensureLanServerForAuth()
        val remoteUrl = QrCodeHelper.buildRemoteLoginUrl(lanIp, port, tok)
        showTvQrCompanionModal(
            title = "⌨️ Логин и пароль с телефона по QR",
            description = "1. Отсканируйте QR-код камерой смартфона (в той же Wi-Fi сети).\n2. На телефоне сразу откроется форма «Вход Google / логин и пароль» — можно выбрать данные из менеджера паролей.\n3. Нажмите «⚡ Передать на ТВ и войти»: приставка сама откроет вход Google, подставит данные и вернётся в ТВ-режим.",
            url = remoteUrl,
            positiveLabel = "🌐 Открыть вход Google сейчас",
            onPositive = { openPhoneAuthFlow(openGoogleSignIn = true, autoSubmit = true) }
        )
    }

    private fun showTvQrCookiesDialog() {
        val (lanIp, port, tok) = ensureLanServerForAuth()
        val cookiesUrl = QrCodeHelper.buildCookiesCompanionUrl(lanIp, port, tok)
        showTvQrCompanionModal(
            title = "🍪 Импорт cookies по QR",
            description = "Отсканируйте QR-код смартфоном (в той же Wi-Fi сети), вставьте cookies .youtube.com (строку или Cookie-Editor JSON) и нажмите «Отправить на ТВ и войти» — ТВ-лента обновится сразу без выхода из Leanback.",
            url = cookiesUrl,
            positiveLabel = "🔄 Обновить ленту сейчас",
            onPositive = { browseFragment()?.loadAllFeeds() }
        )
    }

    private fun showTvReceivePhoneSessionDialog() {
        val (lanIp, port, tok) = ensureLanServerForAuth()
        AlertDialog.Builder(this)
            .setTitle("📲 Передать вход с TubePilot на телефоне")
            .setMessage(
                "Если вы уже вошли в YouTube в TubePilot на смартфоне:\n\n" +
                    "1. На телефоне откройте ☰ Меню → «Войти в YouTube» → «3. 📲 Передать вход с телефона».\n" +
                    "2. Укажите адрес приставки: http://$lanIp:$port\n" +
                    "3. Введите OTA-токен: $tok\n" +
                    "4. Нажмите «🚀 Передать аккаунт на ТВ» — приставка примет вход и обновит ваши подписки и рекомендации."
            )
            .setPositiveButton("🔑 Сменить OTA-токен") { _, _ -> showTvSettingsDialog() }
            .setNeutralButton("← Способы входа") { _, _ -> showTvAuthDialog(false) }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showTvVaultCredentialsDialog() {
        val existing = credentialVault.load()
        val dm = resources.displayMetrics
        val pad = (18 * dm.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
        }
        root.addView(TextView(this).apply {
            text = if (existing != null) {
                "Активен зашифрованный вход для ${CredentialVault.maskEmail(existing.email)} (Android Keystore).\nУдобнее передать длинный пароль через QR с телефона."
            } else {
                "Данные шифруются в Android Keystore (AES-256-GCM) на этом устройстве и подставляются в форму входа Google."
            }
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@TvMainActivity, R.color.tv_text_secondary))
            setPadding(0, 0, 0, (10 * dm.density).toInt())
        })
        val etEmail = EditText(this).apply {
            setText(existing?.email.orEmpty())
            hint = "Email или телефон Google"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setPadding(20, 14, 20, 14)
        }
        val etPass = EditText(this).apply {
            setText(existing?.password.orEmpty())
            hint = if (existing?.password?.isNotEmpty() == true) "Пароль сохранён (можно заменить)" else "Пароль Google"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(20, 14, 20, 14)
        }
        root.addView(etEmail)
        root.addView(etPass)
        AlertDialog.Builder(this)
            .setTitle("⚡ Автозаполнение Google")
            .setView(root)
            .setPositiveButton("🚀 Сохранить и войти") { _, _ ->
                val em = etEmail.text.toString().trim()
                val pw = etPass.text.toString()
                if (credentialVault.save(em, pw)) {
                    TelemetryLogBuffer.record("AUTH", "Vault saved from Leanback dialog")
                    openPhoneAuthFlow(openGoogleSignIn = true, autoSubmit = true)
                } else {
                    toast("Введите email и пароль")
                }
            }
            .setNeutralButton("⌨️ С телефона по QR") { _, _ -> showTvRemoteCredentialsQrDialog() }
            .setNegativeButton(if (existing != null) "🗑 Удалить" else "Отмена") { _, _ ->
                if (existing != null) {
                    credentialVault.clear()
                    toast("Сохранённый вход удалён")
                }
            }
            .show()
    }

    fun openPhoneAuthFlow(
        openGoogleSignIn: Boolean = false,
        openTvCode: Boolean = false,
        autoSubmit: Boolean = false,
        autoPushTv: Boolean = false
    ) {
        switchingMode = true
        startActivity(Intent(this, MainActivity::class.java).apply {
            putExtra("force_phone_mode", true)
            putExtra("temporary_auth_flow", true)
            putExtra("open_google_signin", openGoogleSignIn)
            putExtra("open_tv_mode_login", openTvCode)
            putExtra("auto_submit_signin", autoSubmit)
            putExtra("auto_push_tv_after_login", autoPushTv)
        })
        finish()
    }

    fun switchToPhoneMode(openAiProviderId: String? = null, enableMouseMode: Boolean = false) {
        switchingMode = true
        prefs.phoneMode = true
        startActivity(Intent(this, MainActivity::class.java).apply {
            putExtra("force_phone_mode", true)
            if (!openAiProviderId.isNullOrBlank()) {
                putExtra("open_ai_provider", openAiProviderId)
            }
            if (enableMouseMode) {
                putExtra("enable_mouse_mode", true)
            }
        })
        finish()
    }

    fun launchVoiceSearch(
        statusView: Button? = null,
        onPartial: ((String) -> Unit)? = null,
        onResult: (String) -> Unit
    ) {
        val originalLabel = statusView?.text?.toString() ?: ""
        val fallbackIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Говорите по-русски...")
        }

        fun launchSystemActivity() {
            voiceCallback = onResult
            TelemetryLogBuffer.record("VOICE", "Launching ACTION_RECOGNIZE_SPEECH activity (ru-RU)")
            runCatching { voiceLauncher.launch(fallbackIntent) }.onFailure { err ->
                voiceCallback = null
                TelemetryLogBuffer.record("VOICE", "voiceLauncher error: ${err.message}", isError = true)
                toast("Голосовой поиск недоступен на этом устройстве")
            }
        }

        fun startInProcessSpeech() {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                TelemetryLogBuffer.record("VOICE", "In-process SpeechRecognizer unavailable, using Intent")
                launchSystemActivity()
                return
            }
            runCatching { speechRecognizer?.destroy() }
            val sr = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    TelemetryLogBuffer.record("VOICE", "SpeechRecognizer ready (ru-RU)")
                    statusView?.text = "🔴 Слушаю..."
                    toast("🎤 Говорите по-русски...")
                }

                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    if (statusView != null && originalLabel.isNotBlank()) statusView.text = originalLabel
                }

                override fun onError(error: Int) {
                    if (statusView != null && originalLabel.isNotBlank()) statusView.text = originalLabel
                    TelemetryLogBuffer.record("VOICE", "SpeechRecognizer onError=$error", isError = true)
                    if (error == SpeechRecognizer.ERROR_CLIENT ||
                        error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                    ) {
                        launchSystemActivity()
                    } else if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        toast("Речь не услышана. Нажмите ещё раз или наберите на клавиатуре ниже.")
                    } else {
                        launchSystemActivity()
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (statusView != null && originalLabel.isNotBlank()) statusView.text = originalLabel
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    TelemetryLogBuffer.record("VOICE", "SpeechRecognizer onResults len=${spoken.length}")
                    if (spoken.isNotBlank()) {
                        onResult(spoken)
                    } else {
                        toast("Не удалось распознать речь — попробуйте снова")
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val part = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (part.isNotBlank()) onPartial?.invoke(part)
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val srIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            sr.startListening(srIntent)
        }

        val hasAudioPerm = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (hasAudioPerm) {
            startInProcessSpeech()
        } else {
            TelemetryLogBuffer.record("VOICE", "Requesting RECORD_AUDIO runtime permission")
            voicePermCallback = {
                val nowGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                if (nowGranted) startInProcessSpeech() else launchSystemActivity()
            }
            voicePermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun toggleLiveTtsSetting() {
        prefs.liveSubtitleTtsEnabled = !prefs.liveSubtitleTtsEnabled
        if (prefs.liveSubtitleTtsEnabled) {
            startLiveSubtitleLoop()
            toast("🗣 Автоозвучка субтитров включена")
        } else {
            liveSubJob?.cancel()
            pendingTtsIds.clear()
            tts?.stop()
            watchFragment()?.webPlayer?.setVolume(1.0f)
            toast("🗣 Автоозвучка субтитров выключена")
        }
    }

    fun toggleOrConfigureLiveTts(video: YouTubeFeedParser.NativeVideoItem?, cues: List<SubtitleCueMatcher.CueSegment>) {
        if (video != null && cues.isNotEmpty() && liveSubVideoId != video.videoId) {
            liveSubCues = SubtitleCueMatcher.mergeSegments(cues)
            liveSubVideoId = video.videoId
            liveSubLastIdx = -1
            liveSubLastPosMs = -1L
        }
        toggleLiveTtsSetting()
    }

    private fun startLiveSubtitleLoop() {
        if (liveSubJob?.isActive == true) return
        liveSubJob = lifecycleScope.launch {
            var lastAppliedVol = -1f
            while (prefs.liveSubtitleTtsEnabled) {
                delay(260L)
                if (isReadingAloud) continue
                val wf = watchFragment()
                val player = wf?.webPlayer ?: continue
                val vid = player.activeVideoId
                if (vid.isBlank()) continue
                if (liveSubVideoId != vid && liveSubLoadingVideoId != vid) {
                    val wc = wf.activeCues
                    if (wc.isNotEmpty()) {
                        liveSubCues = SubtitleCueMatcher.mergeSegments(wc)
                        liveSubVideoId = vid
                        liveSubLastIdx = -1
                        liveSubLastPosMs = -1L
                        lastAppliedVol = -1f
                    } else {
                        loadCuesAsync(vid, wf.activeVideo?.title.orEmpty())
                    }
                }
                if (!player.isPlaying) {
                    if (lastAppliedVol != 1.0f) {
                        lastAppliedVol = 1.0f
                        player.setVolume(1.0f)
                    }
                    continue
                }
                val wantVol = (prefs.liveTtsOrigVolumePercent / 100f).coerceIn(0f, 1f)
                if (kotlin.math.abs(wantVol - lastAppliedVol) > 0.01f) {
                    lastAppliedVol = wantVol
                    player.setVolume(wantVol)
                }
                val plan = SubtitleCueMatcher.planSequentialDispatch(
                    cues = liveSubCues,
                    lastSpokenIdx = liveSubLastIdx,
                    positionMs = player.currentPositionMs,
                    lastPollPosMs = liveSubLastPosMs,
                    pendingQueueSize = pendingTtsIds.size
                )
                liveSubLastPosMs = player.currentPositionMs
                if (plan.cueIndicesToSpeak.isNotEmpty()) {
                    for ((offset, cueIdx) in plan.cueIndicesToSpeak.withIndex()) {
                        val cue = liveSubCues[cueIdx]
                        val dur = (cue.endMs - cue.startMs).coerceAtLeast(800L)
                        val mode = if (plan.flushFirst && offset == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                        if (mode == TextToSpeech.QUEUE_FLUSH) pendingTtsIds.clear()
                        val uid = "lb_sub_${cueIdx}_${seq.getAndIncrement()}"
                        val depth = pendingTtsIds.size
                        pendingTtsIds.add(uid)
                        val sp = SubtitleCueMatcher.computeCatchUpSpeechRate(prefs.liveTtsSpeedPercent, player.currentRate, depth, cue.text.length, dur)
                        tts?.setPitch(prefs.liveTtsPitchPercent / 100f)
                        tts?.setSpeechRate(sp)
                        tts?.speak(cue.text.take(400), mode, null, uid)
                    }
                    liveSubLastIdx = plan.newLastIdx
                }
            }
        }
    }

    private fun loadCuesAsync(videoId: String, title: String) {
        liveSubLoadingVideoId = videoId
        lifecycleScope.launch {
            val tr = withContext(Dispatchers.IO) {
                YouTubeTranscriptClient.fetchTranscript(
                    httpClient = streamHttpClient,
                    innerTubeClient = innerTubeClient,
                    cookieProvider = { runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("") },
                    videoId = videoId,
                    fallbackTitle = title.ifBlank { "YouTube" },
                    preferredLang = prefs.liveTtsTargetLang,
                    includeTimestamps = true,
                    translateToTarget = true
                )
            }
            liveSubLoadingVideoId = ""
            if (tr.ok && tr.cues.isNotEmpty()) {
                liveSubCues = SubtitleCueMatcher.mergeSegments(tr.cues)
                liveSubVideoId = videoId
                liveSubLastIdx = -1
                liveSubLastPosMs = -1L
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            ttsReady = true
            tts?.language = Locale("ru", "RU")
            val wanted = availableRussianVoices().firstOrNull { it.name == prefs.liveTtsVoiceName }
                ?: availableRussianVoices().firstOrNull()
            wanted?.let { tts?.voice = it }
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit
                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { pendingTtsIds.remove(it) }
                    if (utteranceId?.startsWith("lb_read_") == true) {
                        isReadingAloud = false
                        mainHandler.post { btnSumTts.text = "🔊 Вслух" }
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { pendingTtsIds.remove(it) }
                }
            })
        }
    }

    private fun availableRussianVoices(): List<Voice> {
        val all = runCatching { tts?.voices.orEmpty() }.getOrDefault(emptySet())
        return all.filter { it.locale?.language.equals("ru", ignoreCase = true) }.sortedBy { it.name }
    }

    private fun speakSummaryText(raw: String) {
        if (!ttsReady) return
        isReadingAloud = true
        btnSumTts.text = "⏹ Стоп"
        val clean = PromptBuilder.stripMarkdownForTts(raw).take(3500)
        tts?.setPitch(prefs.liveTtsPitchPercent / 100f)
        tts?.setSpeechRate(prefs.liveTtsSpeedPercent / 100f)
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "lb_read_${seq.getAndIncrement()}")
    }

    private fun stopTtsReading() {
        isReadingAloud = false
        tts?.stop()
        btnSumTts.text = "🔊 Вслух"
    }

    fun extractVideoId(url: String): String {
        val re = Regex("(?:v=|/shorts/|youtu\\.be/|/embed/)([A-Za-z0-9_-]{11})")
        return re.find(url)?.groupValues?.getOrNull(1).orEmpty()
    }

    fun webAiSummary(): String = "Провайдер: ${WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl).name}"

    fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun loadAsset(path: String): String =
        runCatching { assets.open(path).bufferedReader().use { it.readText() } }.getOrDefault("")

    private fun <T> runOnMainBlocking(block: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        val deferred = CompletableDeferred<T>()
        mainHandler.post { runCatching { deferred.complete(block()) }.onFailure { deferred.completeExceptionally(it) } }
        return runBlocking { withTimeoutOrNull(4_000L) { deferred.await() } ?: block() }
    }

    private inner class TvTelemetryBackend : DebugTelemetryServer.Backend {
        override fun getStatusJson(): JSONObject = runOnMainBlocking {
            val focused = window?.decorView?.findFocus()
            val wf = watchFragment()
            val bf = browseFragment()
            val focusedLabel = when (focused) {
                is TextView -> focused.text?.toString()
                else -> focused?.contentDescription?.toString()
                    ?: focused?.findViewById<TextView>(R.id.tvTvTitle)?.text?.toString()
                    ?: focused?.findViewById<TextView>(R.id.tvTvActionTitle)?.text?.toString()
                    ?: focused?.findViewById<TextView>(R.id.tvTvPlTitle)?.text?.toString()
            }.orEmpty().take(70)
            JSONObject().apply {
                put("app", "TubePilot TV")
                put("versionName", BuildConfig.VERSION_NAME)
                put("versionCode", BuildConfig.VERSION_CODE)
                put("uiMode", "tv_leanback")
                put("phoneMode", prefs.phoneMode)
                put("focusedClass", focused?.javaClass?.simpleName.orEmpty())
                put("focusedLabel", focusedLabel)
                put("selectedRowItem", bf?.focusedLabelText.orEmpty())
                put("inTouchMode", focused?.isInTouchMode ?: false)
                put("tvWatchOpen", wf != null)
                put("tvVideoId", wf?.activeVideo?.videoId.orEmpty())
                put("fullscreen", wf?.webPlayer?.isFullscreen ?: false)
                put("summaryOpen", rightDockOverlay.visibility == View.VISIBLE && dockReaderPane.visibility == View.VISIBLE)
                put("rightDockOpen", rightDockOverlay.visibility == View.VISIBLE)
                put("liveSubtitleTts", prefs.liveSubtitleTtsEnabled)
                put("adBlockedCount", AdTrackBlocker.blockedCount)
                val (hasVaultEmail, hasVaultPassword) = credentialVault.statusFlags()
                put("hasVaultEmail", hasVaultEmail)
                put("hasVaultPassword", hasVaultPassword)
                put("lastError", TelemetryLogBuffer.lastError)
                put("lastUpdate", ApkPushInstaller.getStatusJson(this@TvMainActivity))
            }
        }

        override fun getTabsJson(): JSONObject = JSONObject().put("tabs", JSONArray())
        override fun getSnapshotJson(tabId: String?): JSONObject = getStatusJson()
        override fun getUiAuditJson(): JSONObject = getStatusJson()
        override fun evalJs(js: String, tabId: String?): JSONObject {
            val res = CompletableDeferred<JSONObject>()
            mainHandler.post {
                val wf = watchFragment()
                if (wf == null || !wf.evalPlayerJs(js) { out ->
                        res.complete(JSONObject().put("ok", true).put("result", out))
                    }
                ) {
                    res.complete(JSONObject().put("ok", false).put("error", "No active player WebView in TV Leanback mode"))
                }
            }
            return runBlocking {
                withTimeoutOrNull(4_000L) { res.await() }
                    ?: JSONObject().put("ok", false).put("error", "evalJs timeout")
            }
        }

        override fun dispatchRemoteKey(keyCode: Int): JSONObject {
            mainHandler.post {
                val now = SystemClock.uptimeMillis()
                inSyntheticKeyDispatch = true
                try {
                    dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
                    dispatchKeyEvent(KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, keyCode, 0))
                } finally {
                    inSyntheticKeyDispatch = false
                }
            }
            return JSONObject().put("ok", true).put("keyCode", keyCode)
        }

        override fun typeTextInActive(text: String, submit: Boolean): JSONObject {
            val res = CompletableDeferred<JSONObject>()
            mainHandler.post {
                val cb = activeDialogTextCallback
                if (cb != null) {
                    cb.invoke(text)
                    res.complete(JSONObject().put("ok", true))
                    return@post
                }
                val et = (window?.decorView?.findFocus() as? EditText)
                    ?: activeDialogEditText?.get()?.takeIf { it.isAttachedToWindow }
                if (et != null) {
                    et.setText(text)
                    et.setSelection(text.length)
                    if (submit) et.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)
                    res.complete(JSONObject().put("ok", true))
                } else {
                    res.complete(JSONObject().put("ok", false).put("error", "No EditText focused"))
                }
            }
            return runBlocking { withTimeoutOrNull(3_000L) { res.await() } ?: JSONObject().put("ok", false) }
        }

        override fun applyRemoteCredentials(email: String, password: String, saveToVault: Boolean, submit: Boolean): JSONObject {
            val cleanEmail = email.trim()
            if (cleanEmail.isBlank() && password.isBlank()) {
                return JSONObject().put("ok", false).put("error", "Empty credentials")
            }
            if (saveToVault) {
                credentialVault.save(cleanEmail, password)
            }
            val existing = credentialVault.load()
            val finalEmail = cleanEmail.ifBlank { existing?.email.orEmpty() }
            val finalPass = password.ifEmpty { existing?.password.orEmpty() }
            PendingAuthTransfer.stage(finalEmail, finalPass, autoSubmit = submit)
            TelemetryLogBuffer.record(
                "AUTH",
                "Credentials received in Leanback via /remote (saveToVault=$saveToVault, email=${finalEmail.isNotBlank()}, pass=${finalPass.isNotEmpty()})"
            )
            val msg = when {
                finalPass.isEmpty() -> "Получено только имя/email (пароль пуст!). Открываю вход Google."
                saveToVault -> "Данные сохранены! Открываю вход Google на ТВ — логин и пароль подставятся автоматически."
                else -> "Данные получены! Открываю вход Google на ТВ — подстановка начнётся автоматически."
            }
            mainHandler.post {
                toast(msg)
                openPhoneAuthFlow(openGoogleSignIn = true, autoSubmit = submit)
            }
            return JSONObject()
                .put("ok", true)
                .put("filled", false)
                .put("saved", saveToVault)
                .put("navigating", true)
                .put("message", msg)
        }

        override fun performAction(req: JSONObject): JSONObject {
            val action = req.optString("action", "")
            mainHandler.post {
                when (action) {
                    "switch_phone_mode" -> switchToPhoneMode()
                    "tv_open_collection", "open_collection" -> {
                        val modeStr = req.optString("mode", "SEARCH").uppercase()
                        val m = runCatching { TvCollectionFragment.Mode.valueOf(modeStr) }.getOrDefault(TvCollectionFragment.Mode.SEARCH)
                        openCollection(m)
                    }
                    "tv_open_video", "leanback_yt_open_video" -> {
                        val vid = req.optString("videoId", "").trim()
                        if (vid.isNotBlank()) {
                            openWatch(
                                YouTubeFeedParser.NativeVideoItem(
                                    videoId = vid,
                                    title = req.optString("title", "YouTube"),
                                    channelName = "",
                                    metaText = "",
                                    durationText = "",
                                    thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                                    isLive = false
                                )
                            )
                        }
                    }
                    "tv_summarize" -> {
                        val vid = req.optString("videoId", "").trim()
                        if (vid.isNotBlank()) {
                            summarizeVideo(
                                YouTubeFeedParser.NativeVideoItem(
                                    videoId = vid,
                                    title = req.optString("title", "YouTube"),
                                    channelName = "",
                                    metaText = "",
                                    durationText = "",
                                    thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                                    isLive = false
                                ),
                                preset = req.optString("preset", "tldr")
                            )
                        }
                    }
                    "open_settings" -> showTvSettingsDialog()
                    "unload_ai" -> webAiPool.unloadInactiveTabs()
                    "close_app" -> closeAppCompletely(restart = false)
                    "restart_app" -> closeAppCompletely(restart = true)
                }
            }
            return JSONObject().put("ok", true).put("action", action)
        }

        override fun jsOverrideAction(req: JSONObject): JSONObject = JSONObject().put("ok", true)

        override fun importCookies(url: String, cookies: List<String>): JSONObject {
            val cm = CookieManager.getInstance()
            val entries = cookies.flatMap { CookieImportParser.parseToEntries(it, url) }
            entries.forEach { cm.setCookie(it.url, it.header) }
            cm.flush()
            innerTubeClient.invalidateSession()
            TelemetryLogBuffer.record("AUTH", "Leanback imported ${entries.size} cookies via LAN API")
            if (entries.isNotEmpty()) {
                mainHandler.post {
                    browseFragment()?.loadAllFeeds()
                    toast("✅ Вход принят (${entries.size} cookies)! Обновляю ленту...")
                }
            }
            return JSONObject().put("ok", true).put("count", entries.size)
        }

        override fun captureScreenshotPng(): ByteArray? {
            val w = window.decorView.width
            val h = window.decorView.height
            if (w <= 0 || h <= 0) return null
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val latch = CountDownLatch(1)
            var ok = false
            mainHandler.post {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching {
                        PixelCopy.request(window, bmp, { res ->
                            ok = (res == PixelCopy.SUCCESS)
                            latch.countDown()
                        }, mainHandler)
                    }.onFailure { latch.countDown() }
                } else {
                    latch.countDown()
                }
            }
            latch.await(1500L, TimeUnit.MILLISECONDS)
            if (!ok) {
                val drawLatch = CountDownLatch(1)
                mainHandler.post {
                    runCatching { window.decorView.draw(android.graphics.Canvas(bmp)) }
                    drawLatch.countDown()
                }
                drawLatch.await(800L, TimeUnit.MILLISECONDS)
            }
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 92, out)
            bmp.recycle()
            return out.toByteArray()
        }

        override fun handleMcp(rawBody: String): TubePilotMcpProtocol.HttpResponseData {
            return TubePilotMcpProtocol.handleMcp(rawBody, object : TubePilotMcpProtocol.Backend {
                override fun statusJson() = getStatusJson()
                override fun tabsJson() = getTabsJson()
                override fun recentLogs(lines: Int) = TelemetryLogBuffer.recent(lines)
                override fun openTabTool(args: JSONObject) = JSONObject().put("ok", false).put("error", "Switch to Phone Mode")
                override fun switchTabTool(args: JSONObject) = JSONObject().put("ok", false)
                override fun closeTabTool(args: JSONObject) = JSONObject().put("ok", false)
                override fun navigateTool(args: JSONObject) = JSONObject().put("ok", false)
                override fun extractPageTool(args: JSONObject) = getStatusJson()
                override fun clickTool(args: JSONObject) = JSONObject().put("ok", false)
                override fun typeTool(args: JSONObject) = typeTextInActive(args.optString("text", ""), args.optBoolean("submit", false))
                override fun scrollTool(args: JSONObject) = JSONObject().put("ok", false)
                override fun backTool(args: JSONObject) = dispatchRemoteKey(KeyEvent.KEYCODE_BACK)
                override fun reloadTool(args: JSONObject) = performAction(JSONObject().put("action", "reload"))
                override fun evalJsTool(args: JSONObject) = evalJs(args.optString("js", ""), null)
                override fun screenshotTool() = JSONObject().put("ok", true)
                override fun sendKeyTool(args: JSONObject) = dispatchRemoteKey(args.optInt("keyCode", KeyEvent.KEYCODE_DPAD_CENTER))
                override fun youtubeInfoTool(args: JSONObject) = getStatusJson()
                override fun bypassVpnTool(args: JSONObject) = JSONObject().put("ok", false)
                override fun googleSearchTool(args: JSONObject) = JSONObject().put("ok", false)
                override fun avitoSearchTool(args: JSONObject) = JSONObject().put("ok", false)
                override fun avitoItemTool(args: JSONObject) = JSONObject().put("ok", false)
                override fun updateJsTool(args: JSONObject) = JSONObject().put("ok", false)
                override fun splitViewTool(args: JSONObject) = JSONObject().put("ok", false)
            })
        }
    }

    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
