package com.tubepilot.tv

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    companion object {
        private const val YOUTUBE_HOME = "https://www.youtube.com/"
        private const val YOUTUBE_TV_URL = "https://www.youtube.com/tv"
        private const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MOBILE_ANDROID_UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val SMART_TV_UA =
            "Mozilla/5.0 (Web0S; Linux/SmartTV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/108.0.5359.211 Safari/537.36 SmartTV"
    }

    private lateinit var prefs: AppPrefs
    private lateinit var rootContainer: FrameLayout
    private lateinit var poolContainer: FrameLayout
    private lateinit var youtubeWebView: WebView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var cursorOverlay: CursorOverlayView
    private lateinit var hudPill: TextView
    private lateinit var tvMenuOverlay: FrameLayout
    private lateinit var tvMenuStatus: TextView
    private lateinit var btnReturnYoutube: Button
    private lateinit var btnCycleNavMode: Button
    private lateinit var btnToggleUa: Button
    private lateinit var btnSelectAiProvider: Button

    private lateinit var readerOverlay: FrameLayout
    private lateinit var readerTitle: TextView
    private lateinit var readerStatus: TextView
    private lateinit var readerBody: TextView
    private lateinit var btnReaderSendToAi: Button
    private lateinit var btnReaderTts: Button

    private lateinit var webAiPool: WebAiPoolManager
    private val directApiClient = DirectApiClient()
    private val tunXboxClient = TunXboxClient()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val transcriptCallbacks = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val seq = AtomicLong(1L)

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isSpeaking = false

    private var activeAiJob: Job? = null
    private var lastTranscriptJson: JSONObject? = null
    private var lastTunXboxSummary: String = "TunXBox: проверка не выполнялась"
    private var lastBackPressMs: Long = 0L
    private var longPressMenuTriggered = false
    private var sysInsetLeft = 0
    private var sysInsetTop = 0
    private var sysInsetRight = 0
    private var sysInsetBottom = 0

    private val navJs: String by lazy { loadAsset("js/tv_nav.js") }
    private val extractorJs: String by lazy { loadAsset("js/yt_transcript.js") }
    private val webAiBridgeJs: String by lazy { loadAsset("js/webai_bridge.js") }

    private val longOkRunnable = Runnable {
        longPressMenuTriggered = true
        if (tvMenuOverlay.visibility != View.VISIBLE && readerOverlay.visibility != View.VISIBLE) {
            openTvMenu()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = AppPrefs(this)
        TelemetryLogBuffer.record("APP", "TubePilot TV v${BuildConfig.VERSION_NAME} started")
        bindViews()
        setupWindowInsets()
        setupTts()
        setupYouTubeWebView()

        webAiPool = WebAiPoolManager(
            context = this,
            poolContainer = poolContainer,
            prefs = prefs,
            desktopUserAgent = DESKTOP_CHROME_UA,
            bridgeAssetJsProvider = { webAiBridgeJs },
            navAssetJsProvider = { navJs }
        )

        cursorOverlay.targetWebViewProvider = { activeWebView() }
        applyNavModeUi()
        updateMenuLabels()
        startTelemetryServer()
        youtubeWebView.loadUrl(YOUTUBE_HOME)
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            sysInsetLeft = bars.left
            sysInsetTop = bars.top
            sysInsetRight = bars.right
            sysInsetBottom = bars.bottom
            applySafeAreaInsets()
            insets
        }
    }

    private fun applySafeAreaInsets() {
        if (customView != null) {
            rootContainer.setPadding(0, 0, 0, 0)
        } else {
            rootContainer.setPadding(sysInsetLeft, sysInsetTop, sysInsetRight, sysInsetBottom)
        }
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        poolContainer = findViewById(R.id.poolContainer)
        youtubeWebView = findViewById(R.id.youtubeWebView)
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        cursorOverlay = findViewById(R.id.cursorOverlay)
        hudPill = findViewById(R.id.hudPill)
        tvMenuOverlay = findViewById(R.id.tvMenuOverlay)
        tvMenuStatus = findViewById(R.id.tvMenuStatus)
        btnReturnYoutube = findViewById(R.id.btnReturnYoutube)
        btnCycleNavMode = findViewById(R.id.btnCycleNavMode)
        btnToggleUa = findViewById(R.id.btnToggleUa)
        btnSelectAiProvider = findViewById(R.id.btnSelectAiProvider)

        readerOverlay = findViewById(R.id.readerOverlay)
        readerTitle = findViewById(R.id.readerTitle)
        readerStatus = findViewById(R.id.readerStatus)
        readerBody = findViewById(R.id.readerBody)
        btnReaderSendToAi = findViewById(R.id.btnReaderSendToAi)
        btnReaderTts = findViewById(R.id.btnReaderTts)

        hudPill.setOnClickListener { openTvMenu() }
        findViewById<Button>(R.id.btnCloseMenu).setOnClickListener { closeTvMenu() }
        btnReturnYoutube.setOnClickListener {
            webAiPool.hideAllTabsToBackground()
            youtubeWebView.visibility = View.VISIBLE
            youtubeWebView.requestFocus()
            closeTvMenu()
            applyNavModeUi()
        }

        btnCycleNavMode.setOnClickListener {
            prefs.navMode = prefs.navMode.next()
            applyNavModeUi()
            updateMenuLabels()
        }

        findViewById<Button>(R.id.btnYouTubeSignIn).setOnClickListener { showYouTubeSignInDialog() }

        btnToggleUa.setOnClickListener {
            prefs.desktopYouTubeUa = !prefs.desktopYouTubeUa
            youtubeWebView.settings.userAgentString =
                if (prefs.desktopYouTubeUa) DESKTOP_CHROME_UA else MOBILE_ANDROID_UA
            TelemetryLogBuffer.record("WEB", "Switched YouTube UA desktop=${prefs.desktopYouTubeUa}")
            updateMenuLabels()
            youtubeWebView.reload()
            closeTvMenu()
        }

        findViewById<Button>(R.id.btnReloadPage).setOnClickListener {
            activeWebView().reload()
            closeTvMenu()
        }

        findViewById<Button>(R.id.btnOpenUrl).setOnClickListener { showOpenUrlDialog() }
        findViewById<Button>(R.id.btnReadTranscript).setOnClickListener { readCurrentTranscript(sendToAiAfter = false) }
        findViewById<Button>(R.id.btnSummarizeVideo).setOnClickListener { readCurrentTranscript(sendToAiAfter = true) }
        findViewById<Button>(R.id.btnAskAboutVideo).setOnClickListener { showAskVideoDialog() }
        btnSelectAiProvider.setOnClickListener { showAiProviderDialog() }
        findViewById<Button>(R.id.btnUnloadAiTabs).setOnClickListener {
            webAiPool.unloadInactiveTabs()
            refreshMenuStatus()
            toast("Фоновые вкладки ИИ выгружены (куки сохранены)")
        }

        findViewById<Button>(R.id.btnTunXboxProfiles).setOnClickListener { showTunXboxProfilesDialog() }
        findViewById<Button>(R.id.btnTunXboxReload).setOnClickListener { reloadTunXboxVpn() }

        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettingsDialog() }
        findViewById<Button>(R.id.btnAbout).setOnClickListener {
            openReader(
                title = "О программе — TubePilot TV",
                body = SystemDocs.buildAboutText(this, prefs, webAiPool.activeTabSummary()),
                showSendToAi = false
            )
        }
        findViewById<Button>(R.id.btnReadme).setOnClickListener {
            openReader(
                title = "README — Документация",
                body = SystemDocs.readmeText,
                showSendToAi = false
            )
        }
        findViewById<Button>(R.id.btnHelp).setOnClickListener {
            openReader(
                title = "Справка по управлению",
                body = SystemDocs.helpText,
                showSendToAi = false
            )
        }

        findViewById<Button>(R.id.btnReaderClose).setOnClickListener { closeReader() }
        btnReaderTts.setOnClickListener { toggleTtsReading() }
        btnReaderSendToAi.setOnClickListener {
            val cached = lastTranscriptJson
            if (cached != null && cached.optBoolean("ok", false)) {
                summarizeTranscript(cached, "Сделай чёткое структурированное резюме видео на русском языке с ключевыми мыслями и таймкодами.")
            }
        }
    }

    private fun setupTts() {
        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val ruRes = tts?.setLanguage(Locale("ru", "RU"))
            ttsReady = ruRes != TextToSpeech.LANG_MISSING_DATA && ruRes != TextToSpeech.LANG_NOT_SUPPORTED
            if (!ttsReady) {
                ttsReady = tts?.setLanguage(Locale.getDefault()) == TextToSpeech.LANG_AVAILABLE
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupYouTubeWebView() {
        youtubeWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = if (prefs.desktopYouTubeUa) DESKTOP_CHROME_UA else MOBILE_ANDROID_UA
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(youtubeWebView, true)
        }
        youtubeWebView.addJavascriptInterface(YouTubeJsBridge(), "TubePilotNative")

        youtubeWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return !(url.startsWith("http://") || url.startsWith("https://"))
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                TelemetryLogBuffer.record("WEB", "Start: ${url.orEmpty()}")
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                TelemetryLogBuffer.record("WEB", "Finish: ${url.orEmpty()}")
                view?.evaluateJavascript(navJs, null)
                view?.evaluateJavascript(extractorJs, null)
                if (url != null && url.contains("accounts.google.com")) {
                    checkGoogleLoginBlock(view)
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    val desc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) error?.description?.toString() else "WebView error"
                    TelemetryLogBuffer.record("WEB", "MainFrame error on ${request.url}: $desc", isError = true)
                }
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                if (request?.isForMainFrame == true) {
                    TelemetryLogBuffer.record("WEB", "HTTP ${errorResponse?.statusCode} on ${request.url}", isError = true)
                }
            }
        }

        youtubeWebView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                consoleMessage?.let { cm ->
                    val isErr = cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR
                    if (isErr || cm.messageLevel() == ConsoleMessage.MessageLevel.WARNING) {
                        TelemetryLogBuffer.record("CONSOLE", "${cm.messageLevel()}: ${cm.message()} (${cm.sourceId()}:${cm.lineNumber()})", isError = isErr)
                    }
                }
                return super.onConsoleMessage(consoleMessage)
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                applySafeAreaInsets()
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenContainer.visibility = View.VISIBLE
                youtubeWebView.visibility = View.GONE
            }

            override fun onHideCustomView() {
                exitVideoFullscreen()
            }
        }
    }

    private fun checkGoogleLoginBlock(view: WebView?) {
        view?.evaluateJavascript(
            "(function(){var t=(document.body&&document.body.innerText)||'';return /browser or app may not be secure|приложение небезопасны|disallowed_useragent/i.test(t);})()"
        ) { res ->
            if (res == "true") {
                TelemetryLogBuffer.record("AUTH", "Google blocked WebView OAuth (disallowed_useragent)", isError = true)
                AlertDialog.Builder(this)
                    .setTitle("Google заблокировал WebView-вход")
                    .setMessage("Google запрещает ввод пароля на accounts.google.com внутри встроенного WebView.\n\nПопробуйте вход через ТВ-код (youtube.com/tv → yt.be/activate) или импортируйте cookies из обычного браузера.")
                    .setPositiveButton("Вход через ТВ-код") { _, _ ->
                        youtubeWebView.settings.userAgentString = SMART_TV_UA
                        youtubeWebView.loadUrl(YOUTUBE_TV_URL)
                    }
                    .setNeutralButton("Импорт cookies") { _, _ ->
                        showImportCookiesDialog()
                    }
                    .setNegativeButton("На YouTube") { _, _ ->
                        youtubeWebView.settings.userAgentString =
                            if (prefs.desktopYouTubeUa) DESKTOP_CHROME_UA else MOBILE_ANDROID_UA
                        youtubeWebView.loadUrl(YOUTUBE_HOME)
                    }
                    .show()
            }
        }
    }

    private fun exitVideoFullscreen() {
        val cv = customView ?: return
        fullscreenContainer.removeView(cv)
        fullscreenContainer.visibility = View.GONE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        applySafeAreaInsets()
        if (webAiPool.visibleProviderId == null) {
            youtubeWebView.visibility = View.VISIBLE
        }
    }

    private fun activeWebView(): WebView {
        return webAiPool.currentVisibleWebView() ?: youtubeWebView
    }

    private fun applyNavModeUi() {
        val mode = prefs.navMode
        cursorOverlay.cursorEnabled = (mode == NavMode.CURSOR &&
            tvMenuOverlay.visibility != View.VISIBLE &&
            readerOverlay.visibility != View.VISIBLE)
        if (mode != NavMode.SPATIAL) {
            activeWebView().evaluateJavascript("window.__tubePilotNav && window.__tubePilotNav.clearFocusRing()", null)
        }
        val tabLabel = webAiPool.visibleProviderId?.let {
            WebAiProviderRegistry.getById(it, prefs.customWebAiUrl).name.removeSuffix(" Web")
        } ?: "YT"
        hudPill.text = if (tabLabel == "YT") "☰" else "☰ $tabLabel"
    }

    private fun updateMenuLabels() {
        btnCycleNavMode.text = "🎮 Режим пульта: ${prefs.navMode.label}"
        btnToggleUa.text = if (prefs.desktopYouTubeUa) "🖥 YouTube: ПК-версия" else "📱 YouTube: Мобильная"
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        btnSelectAiProvider.text = "🤖 ИИ / Открыть вкладку: ${provider.name}"
        btnReturnYoutube.visibility = if (webAiPool.visibleProviderId != null) View.VISIBLE else View.GONE
    }

    private fun refreshMenuStatus() {
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        val activeTab = webAiPool.visibleProviderId?.let {
            "Вкладка: ${WebAiProviderRegistry.getById(it, prefs.customWebAiUrl).name}"
        } ?: "Вкладка: YouTube"
        val debugAddr = if (prefs.debugAllowLan) "0.0.0.0:${prefs.debugServerPort}" else "127.0.0.1:${prefs.debugServerPort}"
        tvMenuStatus.text = buildString {
            appendLine("$activeTab  |  ИИ: ${provider.name}")
            appendLine("${webAiPool.activeTabSummary()}  |  Телеметрия: $debugAddr")
            append(lastTunXboxSummary)
        }
    }

    private fun openTvMenu() {
        cursorOverlay.cursorEnabled = false
        updateMenuLabels()
        refreshMenuStatus()
        tvMenuOverlay.visibility = View.VISIBLE
        btnCycleNavMode.requestFocus()

        lifecycleScope.launch {
            val res = tunXboxClient.fetchStatus(prefs.tunXboxBaseUrl, prefs.tunXboxToken)
            lastTunXboxSummary = res.fold(
                onSuccess = { st ->
                    val prof = st.activeProfileName.ifBlank { st.selectedProfileName.ifBlank { "не выбран" } }
                    "TunXBox ${st.versionName}: ${st.vpnState} • Профиль: $prof"
                },
                onFailure = { err ->
                    "TunXBox (${prefs.tunXboxBaseUrl}): ${err.message ?: "недоступен"}"
                }
            )
            if (tvMenuOverlay.visibility == View.VISIBLE) {
                refreshMenuStatus()
            }
        }
    }

    private fun closeTvMenu() {
        tvMenuOverlay.visibility = View.GONE
        applyNavModeUi()
        activeWebView().requestFocus()
    }

    private fun showYouTubeSignInDialog() {
        val options = arrayOf(
            "1. Войти через ТВ-код (youtube.com/tv → yt.be/activate)",
            "2. Вернуться на обычный youtube.com (ПК-версия)",
            "3. Импортировать cookies (.youtube.com) вручную",
            "4. Проверить вход в системном браузере"
        )
        AlertDialog.Builder(this)
            .setTitle("Вход в YouTube аккаунт")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        webAiPool.hideAllTabsToBackground()
                        youtubeWebView.visibility = View.VISIBLE
                        youtubeWebView.settings.userAgentString = SMART_TV_UA
                        youtubeWebView.loadUrl(YOUTUBE_TV_URL)
                        TelemetryLogBuffer.record("AUTH", "Opened youtube.com/tv for yt.be/activate sign-in")
                        closeTvMenu()
                        toast("Нажмите «Войти» на экране YouTube TV, введите код на yt.be/activate с телефона, затем вернитесь на обычный youtube.com")
                    }
                    1 -> {
                        webAiPool.hideAllTabsToBackground()
                        youtubeWebView.visibility = View.VISIBLE
                        youtubeWebView.settings.userAgentString =
                            if (prefs.desktopYouTubeUa) DESKTOP_CHROME_UA else MOBILE_ANDROID_UA
                        youtubeWebView.loadUrl(YOUTUBE_HOME)
                        closeTvMenu()
                    }
                    2 -> showImportCookiesDialog()
                    3 -> {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://accounts.google.com/")))
                    }
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showImportCookiesDialog() {
        val input = EditText(this).apply {
            hint = "Вставьте строку Cookie (например: SID=...; HSID=...; SAPISID=...)"
            minLines = 3
        }
        AlertDialog.Builder(this)
            .setTitle("Импорт cookies для .youtube.com")
            .setView(input)
            .setPositiveButton("Сохранить") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isNotEmpty()) {
                    val pairs = raw.split(";").map { it.trim() }.filter { it.contains("=") }
                    val cm = CookieManager.getInstance()
                    pairs.forEach { p ->
                        cm.setCookie("https://www.youtube.com", "$p; Domain=.youtube.com; Path=/; Secure")
                    }
                    cm.flush()
                    TelemetryLogBuffer.record("AUTH", "Imported ${pairs.size} cookies for .youtube.com")
                    youtubeWebView.loadUrl(YOUTUBE_HOME)
                    closeTvMenu()
                    toast("Импортировано ${pairs.size} cookie")
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun openReader(
        title: String,
        body: String,
        status: String = "",
        showSendToAi: Boolean = false
    ) {
        cursorOverlay.cursorEnabled = false
        readerTitle.text = title
        readerBody.text = body
        if (status.isNotBlank()) {
            readerStatus.text = status
            readerStatus.visibility = View.VISIBLE
        } else {
            readerStatus.visibility = View.GONE
        }
        btnReaderSendToAi.visibility = if (showSendToAi) View.VISIBLE else View.GONE
        readerOverlay.visibility = View.VISIBLE
        findViewById<ScrollView>(R.id.readerScroll).scrollTo(0, 0)
        findViewById<Button>(R.id.btnReaderClose).requestFocus()
    }

    private fun closeReader() {
        activeAiJob?.cancel()
        stopTts()
        readerOverlay.visibility = View.GONE
        applyNavModeUi()
        if (tvMenuOverlay.visibility == View.VISIBLE) {
            btnCycleNavMode.requestFocus()
        } else {
            activeWebView().requestFocus()
        }
    }

    private fun toggleTtsReading() {
        if (isSpeaking) {
            stopTts()
            return
        }
        if (!ttsReady) {
            toast("Системный синтез речи (TTS) недоступен на этом устройстве.")
            return
        }
        val cleanText = PromptBuilder.stripMarkdownForTts(readerBody.text.toString())
        if (cleanText.isBlank()) return
        isSpeaking = true
        btnReaderTts.text = "⏹ Стоп TTS"
        tts?.speak(cleanText.take(3900), TextToSpeech.QUEUE_FLUSH, null, "tubepilot_tts")
    }

    private fun stopTts() {
        isSpeaking = false
        btnReaderTts.text = "🔊 Озвучить"
        tts?.stop()
    }

    private fun readCurrentTranscript(sendToAiAfter: Boolean, customQuestion: String? = null) {
        if (webAiPool.visibleProviderId != null) {
            webAiPool.hideAllTabsToBackground()
            youtubeWebView.visibility = View.VISIBLE
        }
        closeTvMenu()
        openReader(
            title = "Транскрипт YouTube",
            body = "Извлечение субтитров из открытого видео YouTube...",
            status = "Чтение captionTracks / youtubei / DOM...",
            showSendToAi = false
        )

        lifecycleScope.launch {
            val reqId = "tr_${seq.getAndIncrement()}"
            val deferred = CompletableDeferred<JSONObject>()
            transcriptCallbacks[reqId] = deferred

            youtubeWebView.evaluateJavascript(extractorJs, null)
            youtubeWebView.evaluateJavascript(
                "window.__tubePilotExtractor.runYouTubeTranscript(${JSONObject.quote(reqId)}, ${prefs.includeTimestamps});",
                null
            )

            val res = withTimeoutOrNull(18_000L) { deferred.await() }
            transcriptCallbacks.remove(reqId)

            if (res == null || !res.optBoolean("ok", false)) {
                val err = res?.optString("error")?.ifBlank { null }
                    ?: "Не удалось получить субтитры YouTube (откройте ролик с субтитрами)."
                TelemetryLogBuffer.record("TRANSCRIPT", err, isError = true)
                readerStatus.text = "Ошибка извлечения"
                readerStatus.visibility = View.VISIBLE
                readerBody.text = err
                return@launch
            }

            lastTranscriptJson = res
            val title = res.optString("title", "YouTube видео")
            val text = res.optString("text", "")
            val source = res.optString("source", "")
            val lang = res.optString("language", "")
            TelemetryLogBuffer.record("TRANSCRIPT", "Extracted ${text.length} chars via $source ($lang)")

            if (!sendToAiAfter) {
                readerTitle.text = "Транскрипт: $title"
                readerStatus.text = "Источник: $source • Язык: ${lang.ifBlank { "auto" }} • ${text.length} симв."
                readerStatus.visibility = View.VISIBLE
                readerBody.text = text
                btnReaderSendToAi.visibility = View.VISIBLE
            } else {
                val task = customQuestion?.takeIf { it.isNotBlank() }
                    ?: "Сделай подробное и понятное резюме этого видео на русском языке: главные тезисы, выводы и ключевые таймкоды."
                summarizeTranscript(res, task)
            }
        }
    }

    private fun summarizeTranscript(transcriptObj: JSONObject, userTask: String) {
        activeAiJob?.cancel()
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        val title = transcriptObj.optString("title", "YouTube видео")
        val url = transcriptObj.optString("url", "")
        val fullText = transcriptObj.optString("text", "")

        openReader(
            title = "${provider.name}: $title",
            body = "Подготовка запроса к ${provider.name}...",
            status = "Подключение к ${provider.name}...",
            showSendToAi = false
        )

        activeAiJob = lifecycleScope.launch {
            val chunkLimit = (provider.recommendedMaxChars - 4_000).coerceAtLeast(16_000)
            val chunks = PromptBuilder.splitTextIntoChunks(fullText, chunkLimit)
            if (chunks.isEmpty()) {
                readerStatus.text = "Пустой транскрипт"
                readerBody.text = "Текст субтитров пуст."
                return@launch
            }

            val finalResult: WebAiPoolManager.QueryResult = if (chunks.size == 1) {
                val prompt = PromptBuilder.buildTranscriptPrompt(title, url, chunks[0], userTask, chunkLimit)
                askSinglePrompt(provider, prompt, newChat = false)
            } else {
                val partials = mutableListOf<String>()
                var failed: WebAiPoolManager.QueryResult? = null
                for (i in chunks.indices) {
                    readerStatus.text = "Map-Reduce: часть ${i + 1} из ${chunks.size} (${provider.name})..."
                    val mapPrompt = PromptBuilder.buildMapPrompt(title, url, i, chunks.size, chunks[i])
                    val partRes = askSinglePrompt(provider, mapPrompt, newChat = (i == 0))
                    if (!partRes.ok) {
                        failed = partRes
                        break
                    }
                    partials.add(partRes.text)
                    readerBody.text = partials.mapIndexed { idx, txt -> "## Часть ${idx + 1}\n$txt" }.joinToString("\n\n")
                }
                if (failed != null) {
                    failed
                } else {
                    readerStatus.text = "Map-Reduce: финальный синтез (${provider.name})..."
                    val reducePrompt = PromptBuilder.buildReducePrompt(title, url, partials, userTask)
                    askSinglePrompt(provider, reducePrompt, newChat = false)
                }
            }

            if (finalResult.ok) {
                TelemetryLogBuffer.record("WEBAI", "Query ok (${provider.id}, ${finalResult.text.length} chars)")
                readerStatus.text = "Готово (${provider.name})"
                readerBody.text = finalResult.text
                if (prefs.autoReadTts) {
                    toggleTtsReading()
                }
            } else {
                TelemetryLogBuffer.record("WEBAI", "Query error (${provider.id}): ${finalResult.error}", isError = true)
                readerStatus.text = "Ошибка (${provider.name})"
                readerBody.text = finalResult.error
            }
        }
    }

    private suspend fun askSinglePrompt(
        provider: WebAiProvider,
        prompt: String,
        newChat: Boolean
    ): WebAiPoolManager.QueryResult {
        if (provider.isApi) {
            readerStatus.text = "Отправка в Direct API (${prefs.apiModel})..."
            val apiRes = directApiClient.complete(prefs.apiBaseUrl, prefs.apiKey, prefs.apiModel, prompt)
            return apiRes.fold(
                onSuccess = { WebAiPoolManager.QueryResult(ok = true, text = it) },
                onFailure = { WebAiPoolManager.QueryResult(ok = false, error = it.message ?: "Ошибка API") }
            )
        }
        return webAiPool.queryProvider(
            provider = provider,
            promptText = prompt,
            newChat = newChat,
            onStatus = { st -> readerStatus.text = st },
            onPartialText = { partial -> readerBody.text = partial }
        )
    }

    private fun showOpenUrlDialog() {
        val input = EditText(this).apply {
            hint = "URL или поисковый запрос YouTube"
            setText(activeWebView().url ?: YOUTUBE_HOME)
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Открыть URL / Поиск")
            .setView(input)
            .setPositiveButton("Открыть") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isNotEmpty()) {
                    val target = when {
                        raw.startsWith("http://") || raw.startsWith("https://") -> raw
                        raw.contains('.') && !raw.contains(' ') -> "https://$raw"
                        else -> "https://www.youtube.com/results?search_query=${Uri.encode(raw)}"
                    }
                    activeWebView().loadUrl(target)
                    closeTvMenu()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showAskVideoDialog() {
        val input = EditText(this).apply {
            hint = "Например: Какие 3 главных вывода делает автор?"
        }
        AlertDialog.Builder(this)
            .setTitle("Вопрос ИИ по текущему видео")
            .setView(input)
            .setPositiveButton("Спросить") { _, _ ->
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) {
                    readCurrentTranscript(sendToAiAfter = true, customQuestion = q)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showAiProviderDialog() {
        val providers = WebAiProviderRegistry.all
        val loaded = webAiPool.loadedProviderIds()
        val labels = providers.map { p ->
            buildString {
                if (p.id == prefs.selectedProviderId) append("✓ ")
                append(p.name)
                if (!p.isApi && loaded.contains(p.id)) append(" [в памяти]")
            }
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Провайдер ИИ")
            .setItems(labels) { _, which ->
                val picked = providers[which]
                prefs.selectedProviderId = picked.id
                updateMenuLabels()
                refreshMenuStatus()
                if (!picked.isApi) {
                    AlertDialog.Builder(this)
                        .setTitle(picked.name)
                        .setMessage("Выбран как активный ИИ. Открыть его вкладку на экран (для входа или диалога)?")
                        .setPositiveButton("Открыть вкладку") { _, _ ->
                            youtubeWebView.visibility = View.INVISIBLE
                            webAiPool.showProviderTab(picked)
                            closeTvMenu()
                        }
                        .setNegativeButton("Оставить в фоне", null)
                        .show()
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    private fun showTunXboxProfilesDialog() {
        toast("Запрос профилей TunXBox...")
        lifecycleScope.launch {
            val res = tunXboxClient.fetchProfiles(prefs.tunXboxBaseUrl, prefs.tunXboxToken)
            res.fold(
                onSuccess = { profiles ->
                    if (profiles.isEmpty()) {
                        toast("В TunXBox нет профилей.")
                        return@fold
                    }
                    val labels = profiles.map { p ->
                        val badge = when {
                            p.active -> "🟢 [Активен] "
                            p.selected -> "🔵 [Выбран] "
                            else -> ""
                        }
                        val ping = if (p.pingMs > 0) " (${p.pingMs} ms)" else ""
                        "$badge${p.name} • ${p.type}$ping"
                    }.toTypedArray()

                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Профили TunXBox")
                        .setItems(labels) { _, idx ->
                            switchTunXboxProfile(profiles[idx])
                        }
                        .setNegativeButton("Закрыть", null)
                        .show()
                },
                onFailure = { err ->
                    TelemetryLogBuffer.record("TUNXBOX", "Profiles error: ${err.message}", isError = true)
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("TunXBox недоступен")
                        .setMessage(err.message ?: "Не удалось подключиться к ${prefs.tunXboxBaseUrl}")
                        .setPositiveButton("Настройки") { _, _ -> showSettingsDialog() }
                        .setNegativeButton("Закрыть", null)
                        .show()
                }
            )
        }
    }

    private fun switchTunXboxProfile(profile: TunXboxProfile) {
        lifecycleScope.launch {
            val res = tunXboxClient.selectProfile(prefs.tunXboxBaseUrl, prefs.tunXboxToken, profile.id, reload = true)
            res.fold(
                onSuccess = {
                    TelemetryLogBuffer.record("TUNXBOX", "Switched profile to ${profile.name}")
                    toast("Переключено на ${profile.name}")
                    openTvMenu()
                },
                onFailure = { err ->
                    TelemetryLogBuffer.record("TUNXBOX", "Select profile error: ${err.message}", isError = true)
                    toast(err.message ?: "Ошибка переключения профиля")
                }
            )
        }
    }

    private fun reloadTunXboxVpn() {
        lifecycleScope.launch {
            val res = tunXboxClient.controlVpn(prefs.tunXboxBaseUrl, prefs.tunXboxToken, "reload")
            res.fold(
                onSuccess = {
                    TelemetryLogBuffer.record("TUNXBOX", "VPN reloaded")
                    toast("VPN перезапущен")
                    openTvMenu()
                },
                onFailure = { err ->
                    TelemetryLogBuffer.record("TUNXBOX", "Reload VPN error: ${err.message}", isError = true)
                    toast(err.message ?: "Ошибка управления VPN")
                }
            )
        }
    }

    private fun showSettingsDialog() {
        val scroll = ScrollView(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 12)
        }
        scroll.addView(container)

        fun labeledInput(label: String, value: String, hintText: String = ""): EditText {
            container.addView(TextView(this).apply { text = label; textSize = 13f })
            return EditText(this).apply {
                setText(value)
                hint = hintText
                setSingleLine(true)
            }.also { container.addView(it) }
        }

        val etTunUrl = labeledInput("TunXBox HTTP адрес:", prefs.tunXboxBaseUrl, "http://127.0.0.1:8766")
        val etTunToken = labeledInput("TunXBox Bearer токен:", prefs.tunXboxToken, "Токен из Remote Diagnostics")
        val etPoolLimit = labeledInput("Макс. живых фоновых вкладок ИИ (1–4):", prefs.maxAliveWebAiTabs.toString())
        val etCustomWebUrl = labeledInput("URL для «Другой веб-чат»:", prefs.customWebAiUrl)
        val etApiBase = labeledInput("Direct API Base URL:", prefs.apiBaseUrl)
        val etApiKey = labeledInput("Direct API Key:", prefs.apiKey)
        val etApiModel = labeledInput("Direct API Model:", prefs.apiModel)
        val etDebugToken = labeledInput("Токен LAN-телеметрии (:8778):", prefs.debugToken, "Опционально для доступа по Wi-Fi")

        val cbTimestamps = CheckBox(this).apply {
            text = "Включать таймкоды в транскрипт"
            isChecked = prefs.includeTimestamps
        }
        val cbAutoTts = CheckBox(this).apply {
            text = "Автоматически озвучивать готовый ответ ИИ (TTS)"
            isChecked = prefs.autoReadTts
        }
        val cbDebugLan = CheckBox(this).apply {
            text = "Разрешить LAN-доступ к телеметрии :${prefs.debugServerPort} (для отладки ТВ-приставки)"
            isChecked = prefs.debugAllowLan
        }
        container.addView(cbTimestamps)
        container.addView(cbAutoTts)
        container.addView(cbDebugLan)

        AlertDialog.Builder(this)
            .setTitle("Настройки TubePilot TV")
            .setView(scroll)
            .setPositiveButton("Сохранить") { _, _ ->
                val lanChanged = prefs.debugAllowLan != cbDebugLan.isChecked
                prefs.tunXboxBaseUrl = etTunUrl.text.toString().ifBlank { "http://127.0.0.1:8766" }
                prefs.tunXboxToken = etTunToken.text.toString()
                prefs.maxAliveWebAiTabs = etPoolLimit.text.toString().toIntOrNull() ?: prefs.maxAliveWebAiTabs
                prefs.customWebAiUrl = etCustomWebUrl.text.toString()
                prefs.apiBaseUrl = etApiBase.text.toString()
                prefs.apiKey = etApiKey.text.toString()
                prefs.apiModel = etApiModel.text.toString()
                prefs.debugToken = etDebugToken.text.toString()
                prefs.includeTimestamps = cbTimestamps.isChecked
                prefs.autoReadTts = cbAutoTts.isChecked
                prefs.debugAllowLan = cbDebugLan.isChecked
                if (lanChanged) {
                    TelemetryKeepAliveService.restartServer(prefs)
                }
                refreshMenuStatus()
                toast("Настройки сохранены")
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            TelemetryLogBuffer.record("KEY", "keyCode=$code (${KeyEvent.keyCodeToString(code)}) mode=${prefs.navMode.id}")
        }

        if (code == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) {
            if (readerOverlay.visibility == View.VISIBLE) {
                closeReader()
            } else if (tvMenuOverlay.visibility == View.VISIBLE) {
                closeTvMenu()
            } else {
                openTvMenu()
            }
            return true
        }

        if (code == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                handleBackNavigation()
            }
            return true
        }

        if (readerOverlay.visibility == View.VISIBLE || tvMenuOverlay.visibility == View.VISIBLE) {
            return super.dispatchKeyEvent(event)
        }

        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE ||
            code == KeyEvent.KEYCODE_MEDIA_PLAY ||
            code == KeyEvent.KEYCODE_MEDIA_PAUSE ||
            code == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ||
            code == KeyEvent.KEYCODE_MEDIA_REWIND
        ) {
            if (event.action == KeyEvent.ACTION_UP) {
                val cmd = when (code) {
                    KeyEvent.KEYCODE_MEDIA_PLAY -> "play"
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> "pause"
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "seekForward"
                    KeyEvent.KEYCODE_MEDIA_REWIND -> "seekBack"
                    else -> "togglePlay"
                }
                activeWebView().evaluateJavascript("window.__tubePilotNav && window.__tubePilotNav.playerAction('$cmd')", null)
            }
            return true
        }

        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    longPressMenuTriggered = false
                    mainHandler.removeCallbacks(longOkRunnable)
                    mainHandler.postDelayed(longOkRunnable, 550L)
                }
                return if (prefs.navMode == NavMode.CURSOR) cursorOverlay.handleKeyEvent(event) else true
            } else if (event.action == KeyEvent.ACTION_UP) {
                mainHandler.removeCallbacks(longOkRunnable)
                if (longPressMenuTriggered) {
                    longPressMenuTriggered = false
                    return true
                }
            }
        }

        return when (prefs.navMode) {
            NavMode.CURSOR -> {
                if (cursorOverlay.handleKeyEvent(event)) true else super.dispatchKeyEvent(event)
            }
            NavMode.SPATIAL -> handleSpatialKey(event)
            NavMode.PLAYER -> handlePlayerModeKey(event)
        }
    }

    private fun handleSpatialKey(event: KeyEvent): Boolean {
        val dir = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> "up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            else -> null
        }
        if (dir != null) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                activeWebView().evaluateJavascript(navJs, null)
                activeWebView().evaluateJavascript("window.__tubePilotNav.move('$dir')", null)
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
            if (event.action == KeyEvent.ACTION_UP) {
                activeWebView().evaluateJavascript("window.__tubePilotNav.activate()") { raw ->
                    val parsed = runCatching {
                        val s = JSONObject("{\"v\":$raw}").getString("v")
                        JSONObject(s)
                    }.getOrNull()
                    if (parsed?.optBoolean("isInput", false) == true) {
                        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.showSoftInput(activeWebView(), InputMethodManager.SHOW_IMPLICIT)
                    }
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handlePlayerModeKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) {
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            return when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    activeWebView().evaluateJavascript("window.__tubePilotNav.playerAction('seekBack')", null)
                    true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    activeWebView().evaluateJavascript("window.__tubePilotNav.playerAction('seekForward')", null)
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    activeWebView().evaluateJavascript("window.__tubePilotNav.playerAction('toggleFullscreen')", null)
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    prefs.navMode = NavMode.SPATIAL
                    applyNavModeUi()
                    toast("Режим: D-Pad (по элементам)")
                    true
                }
                else -> super.dispatchKeyEvent(event)
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
            activeWebView().evaluateJavascript("window.__tubePilotNav.playerAction('togglePlay')", null)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun handleBackNavigation() {
        if (readerOverlay.visibility == View.VISIBLE) {
            closeReader()
            return
        }
        if (tvMenuOverlay.visibility == View.VISIBLE) {
            closeTvMenu()
            return
        }
        if (customView != null) {
            exitVideoFullscreen()
            return
        }
        val activeWv = activeWebView()
        if (activeWv.canGoBack()) {
            activeWv.goBack()
            return
        }
        if (webAiPool.visibleProviderId != null) {
            webAiPool.hideAllTabsToBackground()
            youtubeWebView.visibility = View.VISIBLE
            applyNavModeUi()
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs < 2000L) {
            finish()
        } else {
            lastBackPressMs = now
            toast("Нажмите «Назад» ещё раз для выхода")
        }
    }

    private fun startTelemetryServer() {
        TelemetryKeepAliveService.start(this, prefs, TelemetryBackend())
    }

    private fun stopTelemetryServer() {
        TelemetryKeepAliveService.stop(this)
    }

    private inner class TelemetryBackend : DebugTelemetryServer.Backend {
        override fun getStatusJson(): JSONObject = runOnMainBlocking {
            val wv = activeWebView()
            val wvPkg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WebView.getCurrentWebViewPackage()?.let { "${it.packageName} (${it.versionName})" }
            } else null
            JSONObject().apply {
                put("app", "TubePilot TV")
                put("versionName", BuildConfig.VERSION_NAME)
                put("versionCode", BuildConfig.VERSION_CODE)
                put("currentUrl", wv.url.orEmpty())
                put("pageTitle", wv.title.orEmpty())
                put("visibleTab", webAiPool.visibleProviderId ?: "youtube")
                put("navMode", prefs.navMode.id)
                put("desktopUa", prefs.desktopYouTubeUa)
                put("uaString", wv.settings.userAgentString)
                put("menuOpen", tvMenuOverlay.visibility == View.VISIBLE)
                put("readerOpen", readerOverlay.visibility == View.VISIBLE)
                put("fullscreen", customView != null)
                put("webViewPackage", wvPkg ?: "unknown")
                put("webAiPool", webAiPool.activeTabSummary())
                put("tunXboxSummary", lastTunXboxSummary)
                put("lastError", TelemetryLogBuffer.lastError)
            }
        }

        override fun getSnapshotJson(): JSONObject {
            val script = """
                (function() {
                  var v = document.querySelector('video');
                  return JSON.stringify({
                    url: window.location.href,
                    title: document.title || '',
                    readyState: document.readyState,
                    interactiveCount: document.querySelectorAll('a,button,input,textarea,[role=button]').length,
                    video: v ? { paused: !!v.paused, currentTime: Math.floor(v.currentTime||0), duration: Math.floor(v.duration||0) } : null,
                    bodySnippet: (document.body && document.body.innerText ? document.body.innerText : '').replace(/\s+/g,' ').trim().slice(0, 800)
                  });
                })()
            """.trimIndent()
            val res = evalJs(script)
            val raw = res.optString("result", "")
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
            return parsed ?: res
        }

        override fun evalJs(js: String): JSONObject {
            val deferred = CompletableDeferred<String?>()
            mainHandler.post {
                activeWebView().evaluateJavascript(js) { value ->
                    deferred.complete(value)
                }
            }
            val raw = runBlocking { withTimeoutOrNull(4_000L) { deferred.await() } }
            if (raw == null) return JSONObject().put("ok", false).put("error", "eval timeout")
            val unwrapped = runCatching {
                if (raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw
            }.getOrDefault(raw)
            return JSONObject().put("ok", true).put("result", unwrapped)
        }

        override fun dispatchRemoteKey(keyCode: Int): JSONObject {
            mainHandler.post {
                val now = SystemClock.uptimeMillis()
                dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
                dispatchKeyEvent(KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, keyCode, 0))
            }
            return JSONObject().put("ok", true).put("keyCode", keyCode)
        }

        override fun performAction(req: JSONObject): JSONObject {
            val action = req.optString("action", "")
            mainHandler.post {
                when (action) {
                    "open_menu" -> openTvMenu()
                    "close_menu" -> closeTvMenu()
                    "navigate" -> req.optString("url", "").takeIf { it.isNotBlank() }?.let { activeWebView().loadUrl(it) }
                    "set_nav_mode" -> {
                        prefs.navMode = NavMode.fromId(req.optString("mode", ""))
                        applyNavModeUi()
                        updateMenuLabels()
                    }
                    "set_ua" -> {
                        val dt = req.optBoolean("desktopUa", true)
                        prefs.desktopYouTubeUa = dt
                        youtubeWebView.settings.userAgentString = if (dt) DESKTOP_CHROME_UA else MOBILE_ANDROID_UA
                        updateMenuLabels()
                    }
                    "read_transcript" -> readCurrentTranscript(sendToAiAfter = false)
                    "switch_tab" -> {
                        val pid = req.optString("providerId", "")
                        val prov = WebAiProviderRegistry.getById(pid, prefs.customWebAiUrl)
                        if (!prov.isApi) {
                            youtubeWebView.visibility = View.INVISIBLE
                            webAiPool.showProviderTab(prov)
                            applyNavModeUi()
                        }
                    }
                    "return_youtube" -> {
                        webAiPool.hideAllTabsToBackground()
                        youtubeWebView.visibility = View.VISIBLE
                        applyNavModeUi()
                    }
                    "unload_ai" -> webAiPool.unloadInactiveTabs()
                }
            }
            return JSONObject().put("ok", true).put("action", action)
        }

        override fun importCookies(url: String, cookies: List<String>): JSONObject {
            val cm = CookieManager.getInstance()
            cookies.forEach { cm.setCookie(url, it) }
            cm.flush()
            TelemetryLogBuffer.record("AUTH", "Imported ${cookies.size} cookies via telemetry API")
            return JSONObject().put("ok", true).put("count", cookies.size)
        }

        override fun captureScreenshotPng(): ByteArray? {
            val w = window.decorView.width
            val h = window.decorView.height
            if (w <= 0 || h <= 0) return null
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val latch = CountDownLatch(1)
            var copyOk = false
            mainHandler.post {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching {
                        PixelCopy.request(window, bmp, { result ->
                            copyOk = (result == PixelCopy.SUCCESS)
                            latch.countDown()
                        }, mainHandler)
                    }.onFailure {
                        runCatching {
                            val canvas = Canvas(bmp)
                            window.decorView.draw(canvas)
                            copyOk = true
                        }
                        latch.countDown()
                    }
                } else {
                    runCatching {
                        val canvas = Canvas(bmp)
                        window.decorView.draw(canvas)
                        copyOk = true
                    }
                    latch.countDown()
                }
            }
            latch.await(3, TimeUnit.SECONDS)
            if (!copyOk) {
                bmp.recycle()
                return null
            }
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
            bmp.recycle()
            return out.toByteArray()
        }

        private fun <T> runOnMainBlocking(block: () -> T): T {
            if (Looper.myLooper() == Looper.getMainLooper()) return block()
            val deferred = CompletableDeferred<T>()
            mainHandler.post { deferred.complete(block()) }
            return runBlocking { deferred.await() }
        }
    }

    private fun loadAsset(path: String): String {
        return assets.open(path).bufferedReader().use { it.readText() }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        youtubeWebView.onPause()
    }

    override fun onResume() {
        super.onResume()
        youtubeWebView.onResume()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        stopTelemetryServer()
        activeAiJob?.cancel()
        tts?.stop()
        tts?.shutdown()
        webAiPool.destroyAll()
        youtubeWebView.destroy()
        super.onDestroy()
    }

    private inner class YouTubeJsBridge {
        @JavascriptInterface
        fun onTranscriptResult(requestId: String, jsonPayload: String) {
            val parsed = runCatching { JSONObject(jsonPayload) }.getOrNull()
                ?: JSONObject().put("ok", false).put("error", "Invalid transcript JSON")
            transcriptCallbacks.remove(requestId)?.complete(parsed)
        }
    }
}
