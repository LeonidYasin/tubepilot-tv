package com.tubepilot.tv

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.text.method.LinkMovementMethod
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.View
import android.webkit.CookieManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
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
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }
    val innerTubeClient: YouTubeInnerTubeClient by lazy {
        YouTubeInnerTubeClient(
            httpClient = streamHttpClient,
            cookieProvider = {
                runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
            }
        )
    }
    private val directApiClient = DirectApiClient()
    private val tunXboxClient = TunXboxClient()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val seq = AtomicLong(1L)

    private lateinit var tvContainer: FrameLayout
    private lateinit var tvPoolContainer: FrameLayout
    private lateinit var rightDockOverlay: FrameLayout
    private lateinit var rightDockPanel: LinearLayout
    private lateinit var tvDockTitle: TextView
    private lateinit var tvDockSub: TextView
    private lateinit var dockActionsPane: LinearLayout
    private lateinit var dockReaderPane: LinearLayout
    private lateinit var btnDockWatch: Button
    private lateinit var btnDockTldr: Button
    private lateinit var btnDockDetailed: Button
    private lateinit var btnDockFull: Button
    private lateinit var btnDockTranscript: Button
    private lateinit var btnDockFavorite: Button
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

    private var summaryVideo: YouTubeFeedParser.NativeVideoItem? = null
    private var summaryPreset: String = "tldr"
    private var summaryRawText: String = ""
    private var summaryExpanded: Boolean = false
    private var dockReturnFocusView: View? = null
    private var summaryJob: Job? = null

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

    private var voiceCallback: ((String) -> Unit)? = null
    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
        if (spoken.isNotBlank()) {
            voiceCallback?.invoke(spoken)
        }
        voiceCallback = null
    }

    private var switchingMode = false
    private var inSyntheticKeyDispatch = false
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
        webAiPool = WebAiPoolManager(
            context = this,
            poolContainer = tvPoolContainer,
            prefs = prefs,
            desktopUserAgent = DESKTOP_UA,
            bridgeAssetJsProvider = { jsOverrides.loadModule("webai_bridge.js") },
            navAssetJsProvider = { jsOverrides.loadModule("tv_nav.js") }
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
        summaryJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        if (!switchingMode && isFinishing) {
            TelemetryKeepAliveService.stop(this)
        }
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

        if (rightDockOverlay.visibility == View.VISIBLE) {
            return super.dispatchKeyEvent(event)
        }

        val wf = watchFragment()
        if (wf != null && wf.handleKeyEvent(event)) {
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
        if (wf != null && wf.handleBack()) return true
        if (supportFragmentManager.backStackEntryCount > 0) {
            supportFragmentManager.popBackStack()
            return true
        }
        return false
    }

    private fun currentFragment(): Fragment? = supportFragmentManager.findFragmentById(R.id.tvContainer)
    private fun browseFragment(): TvBrowseFragment? = currentFragment() as? TvBrowseFragment
    private fun watchFragment(): TvWatchFragment? = currentFragment() as? TvWatchFragment

    fun openCollection(mode: TvCollectionFragment.Mode, playlistId: String = "", playlistTitle: String = "") {
        supportFragmentManager.beginTransaction()
            .replace(R.id.tvContainer, TvCollectionFragment.newInstance(mode, playlistId, playlistTitle))
            .addToBackStack("col_${mode.name}")
            .commit()
    }

    fun openPlaylist(pl: YouTubeFeedParser.NativePlaylistItem) {
        openCollection(TvCollectionFragment.Mode.PLAYLIST_ITEMS, pl.playlistId, pl.title)
    }

    fun openWatch(item: YouTubeFeedParser.NativeVideoItem, startSec: Long = 0L) {
        closeRightDock()
        val existing = watchFragment()
        if (existing != null) {
            existing.openVideo(item, startSec)
            return
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.tvContainer, TvWatchFragment.newInstance(item, startSec), "watch")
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
        applyRightDockSize()
        tvDockTitle.text = item.title
        tvDockSub.text = listOf(item.channelName, item.metaText, item.durationText)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
            .ifBlank { "Выберите действие (картинка остаётся слева)" }
        dockActionsPane.visibility = View.VISIBLE
        dockReaderPane.visibility = View.GONE
        rightDockOverlay.visibility = View.VISIBLE
        tvContainer.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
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
        btnDockFavorite = findViewById(R.id.btnDockFavorite)
        btnDockCloseMenu = findViewById(R.id.btnDockCloseMenu)

        svSumBody = findViewById(R.id.svSumBody)
        tvSumBody = findViewById(R.id.tvSumBody)
        tvSumBody.movementMethod = LinkMovementMethod.getInstance()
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

        btnDockWatch.setOnClickListener { summaryVideo?.let { openWatch(it) } }
        btnDockTldr.setOnClickListener { summaryVideo?.let { summarizeVideo(it, "tldr") } }
        btnDockDetailed.setOnClickListener { summaryVideo?.let { summarizeVideo(it, "detailed") } }
        btnDockFull.setOnClickListener { summaryVideo?.let { summarizeVideo(it, "full") } }
        btnDockTranscript.setOnClickListener { summaryVideo?.let { readTranscriptOnly(it) } }
        btnDockFavorite.setOnClickListener {
            summaryVideo?.let {
                prefs.addBookmark(it.title, it.watchUrl)
                browseFragment()?.refreshStaticRows()
                toast("Сохранено в Избранное")
            }
            closeRightDock()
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

    private fun applyRightDockSize() {
        val lp = rightDockPanel.layoutParams as FrameLayout.LayoutParams
        val dockWidthPx = if (summaryExpanded) {
            android.view.ViewGroup.LayoutParams.MATCH_PARENT
        } else {
            (370 * resources.displayMetrics.density).toInt()
        }
        lp.width = dockWidthPx
        rightDockPanel.layoutParams = lp
        btnSumExpand.text = if (summaryExpanded) "◫ Сбоку" else "⛶ Шире"

        val wf = watchFragment()
        if (wf != null) {
            val inset = if (rightDockOverlay.visibility == View.VISIBLE && !summaryExpanded && dockReaderPane.visibility == View.VISIBLE) {
                dockWidthPx
            } else {
                0
            }
            wf.setRightDockInset(inset)
        }
    }

    private fun closeRightDock() {
        summaryJob?.cancel()
        rightDockOverlay.visibility = View.GONE
        tvContainer.descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
        watchFragment()?.setRightDockInset(0)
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
                summaryRawText = cached.text
                tvDockSub.text = "${cached.providerName} (кэш) • BACK — назад"
                renderSummaryBody(cached.text)
                btnSumDetailed.post { btnSumDetailed.requestFocus() }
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

        tvDockSub.text = "Загружаю транскрипт YouTube..."
        tvSumBody.text = "Извлечение субтитров ролика..."
        btnSumClose.post { btnSumClose.requestFocus() }

        summaryJob?.cancel()
        summaryJob = lifecycleScope.launch {
            val tr = withContext(Dispatchers.IO) {
                YouTubeTranscriptClient.fetchTranscript(
                    httpClient = streamHttpClient,
                    innerTubeClient = innerTubeClient,
                    cookieProvider = { runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("") },
                    videoId = item.videoId,
                    fallbackTitle = item.title,
                    preferredLang = "ru",
                    includeTimestamps = prefs.includeTimestamps || preset == "chapters",
                    translateToTarget = true
                )
            }
            if (!tr.ok || tr.text.isBlank()) {
                tvDockSub.text = "Субтитры недоступны"
                tvSumBody.text = tr.error.ifBlank { "У этого видео нет доступных субтитров для анализа." }
                return@launch
            }

            val fullPrompt = PromptBuilder.buildTranscriptPrompt(
                title = tr.title.ifBlank { item.title },
                url = item.watchUrl,
                transcriptText = tr.text,
                userQuestion = taskPrompt
            )

            tvDockSub.text = "Отправляю в ${provider.name}..."
            val res: WebAiPoolManager.QueryResult = if (provider.isApi) {
                directApiClient.complete(prefs.apiBaseUrl, prefs.apiKey, prefs.apiModel, fullPrompt).fold(
                    onSuccess = { WebAiPoolManager.QueryResult(ok = true, text = it) },
                    onFailure = { WebAiPoolManager.QueryResult(ok = false, error = it.message ?: "API error") }
                )
            } else {
                webAiPool.queryProvider(
                    provider = provider,
                    promptText = fullPrompt,
                    newChat = true,
                    onStatus = { msg -> mainHandler.post { tvDockSub.text = msg } },
                    onPartialText = { part ->
                        mainHandler.post {
                            if (part.isNotBlank()) renderSummaryBody(part)
                        }
                    }
                )
            }

            if (res.ok && res.text.isNotBlank()) {
                summaryRawText = res.text
                if (customTask.isNullOrBlank()) {
                    summaryCache.put(
                        SummaryCacheStore.Entry(
                            key = SummaryCacheStore.makeKey(item.videoId, provider.id, preset),
                            videoId = item.videoId,
                            providerId = provider.id,
                            providerName = provider.name,
                            title = item.title,
                            url = item.watchUrl,
                            text = res.text,
                            modeTag = preset,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    )
                }
                tvDockSub.text = "${provider.name} • BACK — назад"
                renderSummaryBody(res.text)
                if (prefs.autoReadTts) speakSummaryText(res.text)
            } else {
                tvDockSub.text = "Требуется вход / ошибка ${provider.name}"
                tvSumBody.text = res.error.ifBlank { "Откройте «📱 Режим смартфона» и войдите в ${provider.name}, либо укажите Direct API Key в Настройках." }
            }
        }
    }

    private fun readTranscriptOnly(item: YouTubeFeedParser.NativeVideoItem) {
        if (rightDockOverlay.visibility != View.VISIBLE) {
            dockReturnFocusView = window?.decorView?.findFocus()
        }
        summaryVideo = item
        summaryPreset = "transcript"
        dockActionsPane.visibility = View.GONE
        dockReaderPane.visibility = View.VISIBLE
        rightDockOverlay.visibility = View.VISIBLE
        tvContainer.descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        applyRightDockSize()
        tvDockTitle.text = "📄 Транскрипт: ${item.title}"
        tvDockSub.text = "Загрузка текста субтитров..."
        tvSumBody.text = "Загрузка..."
        btnSumClose.post { btnSumClose.requestFocus() }
        summaryJob?.cancel()
        summaryJob = lifecycleScope.launch {
            val tr = withContext(Dispatchers.IO) {
                YouTubeTranscriptClient.fetchTranscript(
                    httpClient = streamHttpClient,
                    innerTubeClient = innerTubeClient,
                    cookieProvider = { runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("") },
                    videoId = item.videoId,
                    fallbackTitle = item.title,
                    preferredLang = "ru",
                    includeTimestamps = prefs.includeTimestamps,
                    translateToTarget = true
                )
            }
            if (tr.ok) {
                summaryRawText = tr.text
                tvDockSub.text = "${tr.language} (${tr.source})"
                renderSummaryBody(tr.text)
            } else {
                tvDockSub.text = "Ошибка"
                tvSumBody.text = tr.error
            }
        }
    }

    private fun renderSummaryBody(raw: String) {
        tvSumBody.text = MarkdownFormatter.format(
            markdown = raw,
            onTimestampClick = { sec ->
                val wf = watchFragment()
                if (wf != null && wf.activeVideo?.videoId == summaryVideo?.videoId) {
                    wf.webPlayer?.seekToMs(sec * 1000L)
                    toast("Перемотка к ${sec / 60}:${"%02d".format(sec % 60)}")
                } else {
                    summaryVideo?.let { vid -> openWatch(vid, startSec = sec.toLong()) }
                }
            },
            onUrlClick = { _ -> }
        )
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
        val et = EditText(this).apply {
            hint = "Ваш вопрос по этому видео..."
            setPadding(24, 18, 24, 18)
        }
        AlertDialog.Builder(this)
            .setTitle("Спросить ИИ о видео")
            .setView(et)
            .setPositiveButton("Спросить") { _, _ ->
                val q = et.text?.toString()?.trim().orEmpty()
                if (q.isNotBlank()) summarizeVideo(item, "ask", customTask = q)
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    fun showQualityDialog(variants: List<String>, current: String, onPick: (String) -> Unit) {
        val list = if (variants.isEmpty()) listOf("auto", "hd1080", "hd720", "large", "medium") else listOf("auto") + variants.distinct()
        val labels = list.map { NativeWebVideoPlayer.formatQualityLabel(it) + if (it == current) " ✓" else "" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Качество видео")
            .setItems(labels) { _, idx -> onPick(list[idx]) }
            .show()
    }

    fun showTextInfoDialog(title: String, bodyText: String) {
        val sv = ScrollView(this).apply { setPadding(24, 16, 24, 16) }
        val tv = TextView(this).apply {
            text = bodyText
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@TvMainActivity, R.color.tv_text_primary))
            setLineSpacing(4f, 1.15f)
        }
        sv.addView(tv)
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
        val etApiUrl = EditText(this).apply { hint = "API Base URL"; setText(prefs.apiBaseUrl) }
        val etApiKey = EditText(this).apply { hint = "Direct API Key"; setText(prefs.apiKey) }
        val etApiModel = EditText(this).apply { hint = "API Model"; setText(prefs.apiModel) }
        val cbAutoTts = CheckBox(this).apply { text = "Автоозвучка ответов ИИ"; isChecked = prefs.autoReadTts }
        val cbDuck = CheckBox(this).apply { text = "Приглушать видео при TTS-дубляже"; isChecked = prefs.liveTtsDuckVideo }
        val cbLan = CheckBox(this).apply { text = "Разрешить LAN/OTA (:8778)"; isChecked = prefs.debugAllowLan }
        val tok = prefs.ensureDebugToken()
        val tvTok = TextView(this).apply { text = "OTA токен (:8778): ${tok.take(12)}..."; textSize = 12f }

        listOf(etApiUrl, etApiKey, etApiModel, cbAutoTts, cbDuck, cbLan, tvTok).forEach { wrap.addView(it) }

        val scroll = ScrollView(this).apply { addView(wrap) }
        AlertDialog.Builder(this)
            .setTitle("Настройки TubePilot TV")
            .setView(scroll)
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.apiBaseUrl = etApiUrl.text.toString()
                prefs.apiKey = etApiKey.text.toString()
                prefs.apiModel = etApiModel.text.toString()
                prefs.autoReadTts = cbAutoTts.isChecked
                prefs.liveTtsOrigVolumePercent = if (cbDuck.isChecked) 10 else 100
                val lanChanged = prefs.debugAllowLan != cbLan.isChecked
                prefs.debugAllowLan = cbLan.isChecked
                if (lanChanged) TelemetryKeepAliveService.restartServer(this, prefs)
                toast("Настройки сохранены")
            }
            .setNeutralButton("Провайдер ИИ") { _, _ -> showProviderPickerDialog() }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showProviderPickerDialog() {
        val list = WebAiProviderRegistry.all
        val labels = list.map { p -> p.name + if (p.id == prefs.selectedProviderId) " ✓" else "" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Провайдер ИИ для «✨ Суть»")
            .setItems(labels) { _, idx ->
                prefs.selectedProviderId = list[idx].id
                toast("Выбран ИИ: ${list[idx].name}")
            }
            .show()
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

    fun showTvAuthDialog(loggedIn: Boolean) {
        val msg = if (loggedIn) {
            "Аккаунт YouTube активен (cookies сохранены).\n\nЕсли хотите обновить или переключить аккаунт Google/YouTube или войти в DeepSeek/Claude, нажмите «📱 Режим смартфона» или отправьте cookies по Wi-Fi."
        } else {
            "Вход в YouTube ещё не выполнен.\n\nЧтобы войти через браузер Google на приставке или смартфоне, переключитесь на «📱 Режим смартфона» -> ☰ -> «Войти в YouTube» (или импортируйте cookies через OTA/QR)."
        }
        AlertDialog.Builder(this)
            .setTitle("Аккаунт YouTube")
            .setMessage(msg)
            .setPositiveButton("📱 Режим смартфона") { _, _ -> switchToPhoneMode() }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    fun switchToPhoneMode() {
        switchingMode = true
        prefs.phoneMode = true
        startActivity(Intent(this, MainActivity::class.java).apply {
            putExtra("force_phone_mode", true)
        })
        finish()
    }

    fun launchVoiceSearch(onResult: (String) -> Unit) {
        voiceCallback = onResult
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Произнесите запрос...")
        }
        runCatching { voiceLauncher.launch(intent) }.onFailure {
            voiceCallback = null
            toast("Голосовой поиск недоступен на этом устройстве")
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
                    } else {
                        loadCuesAsync(vid, wf.activeVideo?.title.orEmpty())
                    }
                }
                if (!player.isPlaying) {
                    player.setVolume(1.0f)
                    continue
                }
                val wantVol = (prefs.liveTtsOrigVolumePercent / 100f).coerceIn(0f, 1f)
                player.setVolume(wantVol)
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

    private fun loadAsset(name: String): String =
        runCatching { assets.open("js/$name").bufferedReader().use { it.readText() } }.getOrDefault("")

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
                put("lastError", TelemetryLogBuffer.lastError)
                put("lastUpdate", ApkPushInstaller.getStatusJson(this@TvMainActivity))
            }
        }

        override fun getTabsJson(): JSONObject = JSONObject().put("tabs", JSONArray())
        override fun getSnapshotJson(tabId: String?): JSONObject = getStatusJson()
        override fun getUiAuditJson(): JSONObject = getStatusJson()
        override fun evalJs(js: String, tabId: String?): JSONObject =
            JSONObject().put("ok", false).put("error", "WebView eval not active in Pure Leanback TV mode")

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
                val et = window?.decorView?.findFocus() as? EditText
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

        override fun applyRemoteCredentials(email: String, password: String, saveToVault: Boolean, submit: Boolean): JSONObject =
            JSONObject().put("ok", false).put("error", "Switch to Phone Mode for Web login")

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
            if (entries.isNotEmpty()) {
                mainHandler.post {
                    browseFragment()?.loadAllFeeds()
                    toast("Cookies (${entries.size}) приняты!")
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
                override fun evalJsTool(args: JSONObject) = JSONObject().put("ok", false)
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
