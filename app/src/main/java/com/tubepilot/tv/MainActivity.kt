package com.tubepilot.tv

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.UiModeManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.util.Base64
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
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
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.TooltipCompat
import androidx.appcompat.app.AppCompatDelegate
import java.io.File
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.CompoundButtonCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
    private lateinit var mainWorkspace: LinearLayout
    private lateinit var topToolbar: HorizontalScrollView
    private lateinit var addressBar: LinearLayout
    private lateinit var tvAddressUrl: TextView
    private lateinit var btnIpBadge: TextView
    private lateinit var tbTabsStrip: LinearLayout
    private lateinit var tbSplitMode: Button
    private lateinit var tbTvCode: Button
    private lateinit var tbNativePlayer: Button
    private lateinit var tbLeanbackYt: Button
    private lateinit var tbNativeYt: Button
    private lateinit var tbToggleUa: Button
    private lateinit var tbExitTvMode: Button
    private lateinit var webWorkspace: FrameLayout
    private lateinit var poolContainer: FrameLayout
    private lateinit var youtubeWebView: WebView
    private lateinit var leanbackYoutubeContainer: ViewGroup
    private lateinit var leanbackYoutube: LeanbackYouTubeController
    private lateinit var nativeYoutubeContainer: ViewGroup
    private lateinit var nativeYoutube: NativeYouTubeController
    private var inSyntheticKeyDispatch: Boolean = false
    private var switchingMode: Boolean = false
    private lateinit var splitBorderOverlay: SplitBorderOverlayView
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var nativePlayerContainer: FrameLayout
    private lateinit var nativePlayer: NativeVideoPlayerController
    private lateinit var cursorOverlay: CursorOverlayView
    private lateinit var hudPill: TextView
    private lateinit var btnQuickSummaryBadge: Button
    private lateinit var tvMenuOverlay: FrameLayout
    private lateinit var tvMenuStatus: TextView
    private lateinit var btnReturnYoutube: Button
    private lateinit var btnCycleNavMode: Button
    private lateinit var btnToggleToolbar: Button
    private lateinit var btnToggleUa: Button
    private lateinit var btnToggleTheme: Button
    private lateinit var btnToggleNativePlayer: Button
    private lateinit var btnPlayerSpeed: Button
    private lateinit var btnSelectAiProvider: Button
    private lateinit var btnToggleCursorDrag: Button
    private lateinit var btnQuickDeepSeekLogin: Button
    private lateinit var tbSummarize: Button
    private lateinit var tbComments: Button
    private lateinit var tbTtsDub: Button
    private lateinit var btnNativeTtsDub: Button
    private lateinit var tbAiTab: Button
    private lateinit var tbCursorMode: Button
    private lateinit var tbCursorDrag: Button
    private lateinit var tbPageZoom: Button
    private lateinit var btnToggleLiveSubTts: Button
    private lateinit var btnLiveTtsSettings: Button

    private lateinit var readerOverlay: FrameLayout
    private lateinit var readerCard: LinearLayout
    private lateinit var readerTitle: TextView
    private lateinit var readerStatus: TextView
    private lateinit var readerBody: TextView
    private lateinit var readerChipsBar: HorizontalScrollView
    private lateinit var readerFooterBar: LinearLayout
    private lateinit var readerTimestampsScroll: HorizontalScrollView
    private lateinit var readerTimestampsRow: LinearLayout
    private lateinit var btnReaderDock: Button
    private lateinit var btnReaderDetailed: Button
    private lateinit var btnReaderFull: Button
    private lateinit var btnReaderOpenVideo: Button
    private lateinit var btnReaderBackToFeed: Button
    private lateinit var btnReaderRefresh: Button
    private lateinit var btnReaderExecuteActions: Button
    private lateinit var btnReaderOpenAiTab: Button
    private lateinit var btnReaderSendToAi: Button
    private lateinit var btnReaderTts: Button

    private lateinit var tabsOverlay: FrameLayout
    private lateinit var tabsCustomHeader: TextView
    private lateinit var tabsCustomContainer: LinearLayout
    private lateinit var tabsAiContainer: LinearLayout
    private lateinit var btnTabsSendSelectedToAi: Button

    private lateinit var tvModalOverlay: FrameLayout
    private lateinit var modalTitle: TextView
    private lateinit var modalScroll: ScrollView
    private lateinit var modalBody: LinearLayout
    private lateinit var modalFooter: LinearLayout
    private lateinit var btnCloseModal: Button
    private var modalReturnFocusView: View? = null
    private var qrTargetCallback: ((String) -> Unit)? = null
    private var menuReturnFocusView: View? = null
    private var tabsReturnFocusView: View? = null
    private var readerReturnFocusView: View? = null

    private lateinit var webAiPool: WebAiPoolManager
    private lateinit var browserTabs: BrowserTabManager
    private lateinit var summaryCache: SummaryCacheStore
    private lateinit var credentialVault: CredentialVault
    private var lastAutoFilledLoginStage: String = ""
    private var pendingRemoteAutoSubmitUntilMs: Long = 0L
    private var autoFillWatchToken: Long = 0L
    private var returnToTvOnAuthComplete: Boolean = false
    private var autoPushTvAfterAuth: Boolean = false
    private var sawGoogleAuthPageInTempFlow: Boolean = false
    private var tempGoogleAuthUaApplied: Boolean = false
    private var lastDpHintUrl: String = ""
    private val googleAuthUserAgent: String by lazy {
        GoogleAuthUaHelper.sanitizeWebViewUserAgent(
            runCatching { WebSettings.getDefaultUserAgent(this) }.getOrDefault(MOBILE_ANDROID_UA)
        )
    }

    private val directApiClient = DirectApiClient()
    private val tunXboxClient = TunXboxClient()

    private val mainHandler = Handler(Looper.getMainLooper())
    private val transcriptCallbacks = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val streamCallbacks = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val streamHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()
    }
    private val seq = AtomicLong(1L)

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var nativeLaunchJob: Job? = null
    private var activeNativeLaunchVideoId: String = ""
    private var suppressedNativeVideoId: String = ""

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isSpeaking = false

    private var activeAiJob: Job? = null
    private var prefetchJob: Job? = null
    private var bgSummarizeJob: Job? = null
    private var lastTranscriptJson: JSONObject? = null
    private var lastDescCommentsJson: JSONObject? = null
    private var activeReaderKind: String = "other"
    private val transcriptCache = object : LinkedHashMap<String, JSONObject>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, JSONObject>?): Boolean = size > 20
    }
    private var lastPrefetchedVideoId: String = ""
    private var activeSummaryPreset: String = "full"
    private var activeAiThreadVideoId: String = ""
    private var activeAiThreadProviderId: String = ""
    private val selectedTabIdsForAi = linkedSetOf<String>()
    private var pendingAiActions: List<AiActionPlan.ProposedAction> = emptyList()
    private var lastActionTargetTabIds: List<String> = emptyList()
    private var lastActionTaskText: String = ""
    private var cachedVideoBottomInRootPx: Int = -1
    private var cachedVideoTopInRootPx: Int = -1
    private var cachedVideoRightInRootPx: Int = -1
    private var readerDockedMode = true
    private var lastSummaryTask: String = PromptBuilder.DEFAULT_SUMMARY_TASK
    private var activeReaderVideoId: String = ""
    private var activeFeedVideoUrl: String = ""
    private var pendingManualAiProviderId: String = ""
    private var lastTimestampsSignature: String = ""
    private var lastTunXboxSummary: String = "TunXBox: проверка не выполнялась"
    private var lastBackPressMs: Long = 0L
    private var spatialMoveBusyUntilMs: Long = 0L
    private var longPressMenuTriggered = false
    private var longBackTriggered = false
    private var googleBlockDialogShownForUrl: String = ""
    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var activeVoiceInputTarget: EditText? = null
    private var activeVoiceCallback: ((String) -> Unit)? = null
    private var sysInsetLeft = 0
    private var sysInsetTop = 0
    private var sysInsetRight = 0
    private var sysInsetBottom = 0

    private var splitPaneCount: Int = 1
    private var activePaneId: String = "youtube"
    private val splitPaneOrder = mutableListOf<String>()
    private var confirmedRuProtectionAtMs: Long = 0L
    private val confirmedDirectHosts = mutableSetOf<String>()
    private var verificationDirectAligned: Boolean = false
    private val antiBotToastShownHosts = mutableSetOf<String>()
    private var lastIpFetchError: String? = null
    private var ipRefreshRunning: Boolean = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private var liveSubTtsJob: kotlinx.coroutines.Job? = null
    private var liveSubCuesVideoId: String = ""
    private var liveSubCues: List<SubtitleCueMatcher.CueSegment> = emptyList()
    private var liveSubLastIdx: Int = -1
    private var liveSubLastPosMs: Long = -1L
    private var liveSubLastDomText: String = ""
    private var liveSubDuckedVideo: Boolean = false
    private var liveSubLoadingVideoId: String = ""
    private var liveSubFailedVideoId: String = ""
    private var liveSubFailedAtMs: Long = 0L
    private val pendingTtsUtteranceIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val pageReadUtteranceIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private lateinit var jsOverrides: JsOverrideManager
    private fun navJs(): String = jsOverrides.loadModule("tv_nav.js")
    private fun extractorJs(): String = jsOverrides.loadModule("yt_transcript.js")
    private fun pageReaderJs(): String = jsOverrides.loadModule("page_reader.js")
    private fun webAiBridgeJs(): String = jsOverrides.loadModule("webai_bridge.js")

    private val longBackRunnable = Runnable {
        longBackTriggered = true
        when {
            tvModalOverlay.visibility == View.VISIBLE -> closeTvModal()
            tabsOverlay.visibility == View.VISIBLE -> closeTabsHub()
            tvMenuOverlay.visibility == View.VISIBLE -> closeTvMenu()
            else -> openTvMenu()
        }
        TelemetryLogBuffer.record("KEY", "Long BACK toggled TV menu")
    }

    private val longOkRunnable = Runnable {
        if (activeOverlayRoot() != null || isFocusInNativeBar() || isNativePlayerVisible()) {
            return@Runnable
        }
        if (prefs.navMode == NavMode.CURSOR) {
            longPressMenuTriggered = true
            val nowDragging = cursorOverlay.toggleDragAtCursor()
            TelemetryLogBuffer.record("KEY", "Long OK toggled cursor drag=$nowDragging")
            toast(
                if (nowDragging) {
                    "🖐 Захват включён: ведите стрелками, OK — отпустить, BACK — отмена"
                } else {
                    "🖐 Объект отпущен"
                }
            )
            return@Runnable
        }
        if (prefs.navMode == NavMode.SPATIAL) {
            val wv = activeWebView()
            val curUrl = wv.url.orEmpty()
            if (curUrl.contains("youtube.com/tv") && !isYouTubeVideoUrl(curUrl)) {
                wv.evaluateJavascript(
                    "(function(){ return (window.__tubePilotNav && window.__tubePilotNav.getFocusedVideoInfo) ? window.__tubePilotNav.getFocusedVideoInfo() : ''; })()"
                ) { raw ->
                    val unwrapped = runCatching {
                        if (raw != null && raw.startsWith("\"")) org.json.JSONTokener(raw).nextValue()?.toString().orEmpty() else raw.orEmpty()
                    }.getOrDefault("")
                    val info = runCatching { if (unwrapped.startsWith("{")) JSONObject(unwrapped) else null }.getOrNull()
                    val vid = info?.optString("vid").orEmpty()
                    if (vid.isNotBlank()) {
                        longPressMenuTriggered = true
                        TelemetryLogBuffer.record("KEY", "Long OK opened TV tile essence: $vid")
                        toast("✨ Суть выбранного ролика...")
                        summarizeVideoByIdFromFeed(
                            vid,
                            info?.optString("title").orEmpty().ifBlank { "YouTube видео" },
                            info?.optString("url").orEmpty()
                        )
                        return@evaluateJavascript
                    }
                    if (prefs.longPressMenuEnabled) {
                        longPressMenuTriggered = true
                        openTvMenu()
                    }
                }
                return@Runnable
            }
            wv.evaluateJavascript("window.__tubePilotNav && window.__tubePilotNav.openContextMenu ? window.__tubePilotNav.openContextMenu() : JSON.stringify({opened:false})") { raw ->
                val unwrapped = runCatching {
                    if (raw != null && raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw.orEmpty()
                }.getOrDefault("")
                val opened = runCatching { JSONObject(unwrapped).optBoolean("opened", false) }.getOrDefault(false)
                if (opened) {
                    longPressMenuTriggered = true
                    TelemetryLogBuffer.record("KEY", "Long OK opened video card context menu")
                } else if (prefs.longPressMenuEnabled) {
                    longPressMenuTriggered = true
                    openTvMenu()
                }
            }
            return@Runnable
        }
        if (prefs.longPressMenuEnabled) {
            longPressMenuTriggered = true
            openTvMenu()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        prefs = AppPrefs(this)
        AdTrackBlocker.enabled = prefs.adBlockerEnabled
        if (!prefs.phoneMode && !intent.getBooleanExtra("force_phone_mode", false)) {
            switchingMode = true
            super.onCreate(savedInstanceState)
            startActivity(Intent(this, TvMainActivity::class.java).apply {
                putExtra("force_tv_mode", true)
            })
            finish()
            return
        }
        val temporaryAuthFlow = intent.getBooleanExtra("temporary_auth_flow", false)
        if (intent.getBooleanExtra("force_phone_mode", false) && !temporaryAuthFlow) {
            prefs.phoneMode = true
        }
        returnToTvOnAuthComplete = temporaryAuthFlow
        autoPushTvAfterAuth = intent.getBooleanExtra("auto_push_tv_after_login", false)
        sawGoogleAuthPageInTempFlow = false
        jsOverrides = JsOverrideManager(filesDir) { loadAsset(it) }
        jsOverrides.ensureForBuild(BuildConfig.VERSION_CODE)
        applyNightModeOnly()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        summaryCache = SummaryCacheStore(this)
        credentialVault = CredentialVault(this)
        TelemetryLogBuffer.record("APP", "TubePilot TV v${BuildConfig.VERSION_NAME} started (isTv=${isTvDevice()}, theme=${prefs.themeMode.id})")
        bindViews()
        setupWindowInsets()
        requestNotificationPermissionIfNeeded()
        setupTts()
        setupYouTubeWebView()

        webAiPool = WebAiPoolManager(
            context = this,
            poolContainer = poolContainer,
            prefs = prefs,
            desktopUserAgent = DESKTOP_CHROME_UA,
            bridgeAssetJsProvider = { webAiBridgeJs() },
            navAssetJsProvider = { navJs() }
        ).apply {
            tvFitScaleEnabled = true
            onUiStateChanged = {
                mainHandler.post {
                    refreshAddressBarUi()
                    applyNavModeUi()
                }
            }
            onPopupGoogleBlocked = { blockedUrl ->
                mainHandler.post {
                    showTvChoiceModal(
                        title = "Google отклонил OAuth в WebView",
                        subtitle = "Google часто блокирует встроенный WebView на странице входа ($blockedUrl). В DeepSeek проще всего войти по Email/паролю (или коду на почту) с обычного D-Pad пульта и QR-ввода с телефона.",
                        options = listOf(
                            "◀ Вернуться к форме DeepSeek (Email / Пароль)" to {
                                closeTvModal()
                                webAiPool.closeActivePopup()
                            },
                            "⌨️ Ввести Email / пароль с телефона (QR)" to {
                                closeTvModal()
                                webAiPool.closeActivePopup()
                                showRemotePhoneInputModal()
                            }
                        )
                    )
                }
            }
        }

        browserTabs = BrowserTabManager(
            context = this,
            tabsContainer = poolContainer,
            navAssetJsProvider = { navJs() },
            onTabsChanged = {
                mainHandler.post {
                    applyWorkspaceLayout()
                    if (tabsOverlay.visibility == View.VISIBLE) {
                        refreshTabsHubUi()
                    }
                }
            },
            onAntiBotDetected = { tab, title ->
                mainHandler.post {
                    val host = SearchUrlResolver.registrableDirectHost(tab.url).ifBlank { "сайт" }
                    TelemetryLogBuffer.record("VPN", "Anti-bot on direct tab $host (aligned=$verificationDirectAligned): $title", isError = true)
                    if (antiBotToastShownHosts.add(host)) {
                        val msg = if (!verificationDirectAligned) {
                            "⚠️ $host: проверка IP — нажмите «🇷🇺 RU · ⚠️» в адресной строке"
                        } else {
                            "⚠️ $host: ограничение/капча — подождите и пройдите вручную"
                        }
                        toast(msg)
                    }
                    refreshAddressBarUi()
                }
            }
        )

        cursorOverlay.targetWebViewProvider = { activeWebView() }
        cursorOverlay.onAfterTap = { wv ->
            wv.evaluateJavascript("window.__tubePilotNav ? window.__tubePilotNav.isActiveInputFocused() : false") { res ->
                if (res == "true") {
                    showSoftKeyboardFor(wv)
                }
            }
        }
        cursorOverlay.onDragStateChanged = {
            applyNavModeUi()
            updateMenuLabels()
        }
        cursorOverlay.onHitTopEdge = {
            if (topToolbar.visibility == View.VISIBLE || btnQuickSummaryBadge.visibility == View.VISIBLE) {
                focusTopNativeBar(preferredView = if (::tbCursorMode.isInitialized) tbCursorMode else null)
                true
            } else {
                false
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackNavigation()
            }
        })
        val enableMouseAtLaunch = intent.getBooleanExtra("enable_mouse_mode", false)
        if (!enableMouseAtLaunch && prefs.navMode == NavMode.CURSOR) {
            prefs.navMode = NavMode.SPATIAL
        }
        applyToolbarUi()
        applyToolbarTooltips()
        applyNavModeUi()
        updateMenuLabels()
        networkCallback = WebViewNetworkHelper.registerNetworkCallback(this) {
            mainHandler.post { syncAllWebViewsNetworkState() }
        }
        syncAllWebViewsNetworkState()
        val fromTvSwitch = intent.getBooleanExtra("force_phone_mode", false)
        val openProviderId = intent.getStringExtra("open_ai_provider").orEmpty().trim()
        val openGoogleSignIn = intent.getBooleanExtra("open_google_signin", false)
        val openTvModeLogin = intent.getBooleanExtra("open_tv_mode_login", false)
        val autoSubmitSignIn = intent.getBooleanExtra("auto_submit_signin", false)
        startTelemetryServer()
        when {
            openProviderId.isNotBlank() -> handleShortcutIntentExtras(intent)
            openGoogleSignIn -> launchGoogleSignInFlow(autoSubmitSignIn)
            openTvModeLogin -> openTvMode()
            !fromTvSwitch && prefs.startInNativeYouTube -> {
                activePaneId = "native_yt"
                splitPaneOrder.clear()
                splitPaneOrder.add("native_yt")
                applyWorkspaceLayout()
                applyNavModeUi()
                updateMenuLabels()
            }
            else -> {
                youtubeWebView.loadUrl(YOUTUBE_HOME)
                mainHandler.post {
                    if (isTvDevice() && topToolbar.visibility == View.VISIBLE && ::tbLeanbackYt.isInitialized) {
                        tbLeanbackYt.requestFocus()
                    } else {
                        youtubeWebView.requestFocus()
                    }
                }
            }
        }
    }

    private fun handleShortcutIntentExtras(srcIntent: Intent?) {
        val pid = srcIntent?.getStringExtra("open_ai_provider")?.trim().orEmpty()
        if (pid.isBlank()) return
        val enableMouse = srcIntent?.getBooleanExtra("enable_mouse_mode", false) == true
        val prov = WebAiProviderRegistry.getById(pid, prefs.customWebAiUrl)
        switchToProviderTab(prov)
        if (enableMouse) {
            prefs.navMode = NavMode.CURSOR
            applyToolbarUi()
            applyNavModeUi()
            updateMenuLabels()
            toast("🖱 Режим мыши включён — пройдите проверку и нажмите «📺 LB ТВ» наверху")
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::leanbackYoutube.isInitialized) {
            leanbackYoutube.onConfigurationChanged()
        }
        if (::nativeYoutube.isInitialized) {
            nativeYoutube.onConfigurationChanged()
        }
        if (prefs.uaProfile == UaProfile.AUTO && isMainYouTubeVisible()) {
            val prevUa = youtubeWebView.settings.userAgentString
            applyYouTubeWebSettingsUa()
            val ua = youtubeWebView.settings.userAgentString
            browserTabs.updateUserAgentAll(ua, ua == MOBILE_ANDROID_UA)
            if (ua != prevUa) {
                TelemetryLogBuffer.record("WEB", "Orientation changed -> updated Auto UA")
            }
        }
        if (readerOverlay.visibility == View.VISIBLE) {
            applyReaderLayout()
        }
    }

    private fun isTvDevice(): Boolean {
        val um = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        return um?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    private fun resolveYouTubeUserAgent(): String {
        return when (prefs.uaProfile) {
            UaProfile.DESKTOP -> DESKTOP_CHROME_UA
            UaProfile.MOBILE -> MOBILE_ANDROID_UA
            UaProfile.SMART_TV -> SMART_TV_UA
            UaProfile.AUTO -> {
                val isPortrait = resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
                if (!isTvDevice() && isPortrait) MOBILE_ANDROID_UA else DESKTOP_CHROME_UA
            }
        }
    }

    private fun applyYouTubeWebSettingsUa() {
        val ua = resolveYouTubeUserAgent()
        val isMobile = (ua == MOBILE_ANDROID_UA)
        youtubeWebView.settings.userAgentString = ua
        youtubeWebView.settings.loadWithOverviewMode = !isMobile
        youtubeWebView.settings.useWideViewPort = !isMobile
        youtubeWebView.settings.textZoom = 100
        tempGoogleAuthUaApplied = false
    }

    private fun syncUserAgentForUrl(url: String) {
        if (!::youtubeWebView.isInitialized) return
        if (GoogleAuthUaHelper.isGoogleAuthUrl(url)) {
            if (!tempGoogleAuthUaApplied || youtubeWebView.settings.userAgentString != googleAuthUserAgent) {
                youtubeWebView.settings.userAgentString = googleAuthUserAgent
                youtubeWebView.settings.loadWithOverviewMode = false
                youtubeWebView.settings.useWideViewPort = false
                tempGoogleAuthUaApplied = true
                TelemetryLogBuffer.record("AUTH", "Applied clean Android Chrome UA for Google Sign-In")
            }
        } else if (tempGoogleAuthUaApplied && !HistoryBackResolver.isTransientAuthUrl(url) && !url.contains("youtube.com/tv")) {
            applyYouTubeWebSettingsUa()
        }
    }

    private fun showSoftKeyboardFor(target: View) {
        target.requestFocus()
        mainHandler.postDelayed({
            if (!target.isAttachedToWindow) return@postDelayed
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager ?: return@postDelayed
            if (!imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT)) {
                imm.showSoftInput(target, InputMethodManager.SHOW_FORCED)
            }
        }, 60L)
    }

    private fun hideSoftKeyboard(target: View? = window?.decorView) {
        val token = target?.windowToken ?: window?.decorView?.windowToken ?: return
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(token, 0)
    }

    private val voiceSearchLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val spoken = result.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        val et = activeVoiceInputTarget
        val cb = activeVoiceCallback
        activeVoiceInputTarget = null
        activeVoiceCallback = null
        if (spoken.isEmpty()) return@registerForActivityResult
        if (cb != null) {
            cb(spoken)
            return@registerForActivityResult
        }
        if (et != null && tvModalOverlay.visibility == View.VISIBLE && et.isAttachedToWindow) {
            et.setText(spoken)
            et.setSelection(spoken.length)
            closeTvModal()
            closeTvMenu()
            switchToYouTube()
            youtubeWebView.loadUrl(SearchUrlResolver.resolve(spoken, SearchTarget.YOUTUBE))
        } else {
            switchToYouTube()
            youtubeWebView.loadUrl(SearchUrlResolver.resolve(spoken, SearchTarget.YOUTUBE))
        }
    }

    private fun launchVoiceSearch(targetInput: EditText? = null, onResult: ((String) -> Unit)? = null) {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Скажите запрос для YouTube...")
        }
        if (intent.resolveActivity(packageManager) != null) {
            activeVoiceInputTarget = targetInput
            activeVoiceCallback = onResult
            TelemetryLogBuffer.record("VOICE", "Launching system ACTION_RECOGNIZE_SPEECH")
            runCatching { voiceSearchLauncher.launch(intent) }
                .onFailure {
                    activeVoiceInputTarget = null
                    activeVoiceCallback = null
                    TelemetryLogBuffer.record("VOICE", "Speech intent failed: ${it.message}", isError = true)
                    toast("Не удалось открыть голосовой ввод: ${it.message}")
                }
        } else {
            TelemetryLogBuffer.record("VOICE", "No ACTION_RECOGNIZE_SPEECH activity on firmware", isError = true)
            showTvChoiceModal(
                title = "🎙 Голосовой ввод недоступен на приставке",
                subtitle = "На этой прошивке нет системного приложения Google SpeechRecognizer.\nВы можете сразу надиктовать запрос с микрофона клавиатуры смартфона по QR (или ввести его текстом):",
                options = listOf(
                    "📱 Надиктовать / ввести с телефона по QR" to { showRemotePhoneInputModal() },
                    "🔎 Вернуться к поиску" to { closeTvModal() }
                )
            )
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 102) {
            val req = pendingWebPermissionRequest
            pendingWebPermissionRequest = null
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (req != null) {
                if (granted && PermissionRequest.RESOURCE_AUDIO_CAPTURE in req.resources) {
                    req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                } else {
                    req.deny()
                }
            }
        }
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            sysInsetLeft = bars.left
            sysInsetTop = bars.top
            sysInsetRight = bars.right
            sysInsetBottom = bars.bottom
            applySafeAreaInsets()
            if (readerOverlay.visibility == View.VISIBLE) {
                applyReaderLayout()
            }
            insets
        }
    }

    private fun isNativePlayerVisible(): Boolean =
        ::nativePlayerContainer.isInitialized && nativePlayerContainer.visibility == View.VISIBLE

    private fun isLeanbackYtVisible(): Boolean =
        ::leanbackYoutube.isInitialized && leanbackYoutube.isVisible()

    private fun isLeanbackYtFullscreen(): Boolean =
        isLeanbackYtVisible() && leanbackYoutube.webPlayer.isFullscreen

    private fun isNativeYtVisible(): Boolean =
        ::nativeYoutube.isInitialized && nativeYoutube.isVisible()

    private fun isNativeYtFullscreen(): Boolean =
        isNativeYtVisible() && nativeYoutube.webPlayer.isFullscreen

    private fun isAnyNativeYouTubeVisible(): Boolean =
        isLeanbackYtVisible() || isNativeYtVisible()

    private fun isAnyNativeWatchOpen(): Boolean =
        (isLeanbackYtVisible() && leanbackYoutube.isWatchOpen()) ||
            (isNativeYtVisible() && nativeYoutube.isWatchOpen())

    private fun activeNativeVideoItem(): YouTubeFeedParser.NativeVideoItem? = when {
        isLeanbackYtVisible() -> leanbackYoutube.activeOrFocusedVideo()
        isNativeYtVisible() -> nativeYoutube.activeOrFocusedVideo()
        else -> null
    }

    private fun activeNativePlayer(): NativeWebVideoPlayer? = when {
        isLeanbackYtVisible() && leanbackYoutube.isWatchOpen() -> leanbackYoutube.webPlayer
        isNativeYtVisible() && nativeYoutube.isWatchOpen() -> nativeYoutube.webPlayer
        else -> null
    }

    private fun activeNativeCues(): List<SubtitleCueMatcher.CueSegment> = when {
        isLeanbackYtVisible() -> leanbackYoutube.getCurrentCues()
        isNativeYtVisible() -> nativeYoutube.getCurrentCues()
        else -> emptyList()
    }

    private fun applySafeAreaInsets() {
        val controller = WindowInsetsControllerCompat(window, rootContainer)
        if (customView != null || isNativePlayerVisible() || isNativeYtFullscreen() || isLeanbackYtFullscreen()) {
            rootContainer.setPadding(0, 0, 0, 0)
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            rootContainer.setPadding(sysInsetLeft, sysInsetTop, sysInsetRight, sysInsetBottom)
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        mainWorkspace = findViewById(R.id.mainWorkspace)
        topToolbar = findViewById(R.id.topToolbar)
        addressBar = findViewById(R.id.addressBar)
        tvAddressUrl = findViewById(R.id.tvAddressUrl)
        btnIpBadge = findViewById(R.id.btnIpBadge)
        tbTabsStrip = findViewById(R.id.tbTabsStrip)
        tbSplitMode = findViewById(R.id.tbSplitMode)
        webWorkspace = findViewById(R.id.webWorkspace)
        poolContainer = findViewById(R.id.poolContainer)
        youtubeWebView = findViewById(R.id.youtubeWebView)
        nativeYoutubeContainer = findViewById(R.id.nativeYoutubeContainer)
        nativeYoutube = NativeYouTubeController(
            context = this,
            scope = lifecycleScope,
            httpClient = streamHttpClient,
            prefs = prefs,
            rootView = nativeYoutubeContainer,
            isTvDevice = isTvDevice(),
            onSummarizeVideoRequested = { item ->
                summarizeVideoByIdFromFeed(item.videoId, item.title, item.watchUrl)
            },
            onToggleLiveTtsRequested = { item, cues ->
                if (item != null && cues.isNotEmpty() && liveSubCuesVideoId != item.videoId) {
                    liveSubCues = SubtitleCueMatcher.mergeSegments(cues)
                    liveSubCuesVideoId = item.videoId
                    liveSubLastIdx = -1
                    liveSubLastPosMs = -1L
                }
                handleTtsDubButtonTap()
            },
            onOpenVoiceSearchRequested = { cb ->
                launchVoiceSearch(targetInput = null, onResult = cb)
            },
            onOpenAccountSignInRequested = {
                showYouTubeSignInDialog()
            },
            onRequestQualityMenu = { variants, current, onPick ->
                showNativeWebQualityPicker(variants, current, onPick)
            },
            onFullscreenChanged = { _ ->
                applySafeAreaInsets()
                applyToolbarUi()
                syncOverlayFocusContainment()
            },
            onRestoreTopBarRequested = {
                if (!prefs.showTopToolbar) {
                    prefs.showTopToolbar = true
                    applyToolbarUi()
                    updateMenuLabels()
                    toast("🧭 Верхняя панель возвращена")
                }
                focusTopNativeBar()
            },
            onOpenMenuRequested = {
                openTvMenu()
            },
            onStatusToast = { msg -> toast(msg) }
        )
        leanbackYoutubeContainer = findViewById(R.id.leanbackYoutubeContainer)
        leanbackYoutube = LeanbackYouTubeController(
            context = this,
            scope = lifecycleScope,
            httpClient = streamHttpClient,
            prefs = prefs,
            rootView = leanbackYoutubeContainer,
            innerTubeClient = nativeYoutube.innerTubeClient,
            onCardClicked = { item ->
                showLeanbackCardActionModal(item)
            },
            onSummarizeVideoRequested = { item ->
                summarizeVideoByIdFromFeed(item.videoId, item.title, item.watchUrl)
            },
            onToggleLiveTtsRequested = { item, cues ->
                if (item != null && cues.isNotEmpty() && liveSubCuesVideoId != item.videoId) {
                    liveSubCues = SubtitleCueMatcher.mergeSegments(cues)
                    liveSubCuesVideoId = item.videoId
                    liveSubLastIdx = -1
                    liveSubLastPosMs = -1L
                }
                handleTtsDubButtonTap()
            },
            onOpenVoiceSearchRequested = { cb ->
                launchVoiceSearch(targetInput = null, onResult = cb)
            },
            onOpenAccountSignInRequested = {
                showYouTubeSignInDialog()
            },
            onSwitchToWebYouTubeRequested = {
                switchToYouTube()
            },
            onSwitchToNativeGridRequested = {
                switchToNativeYouTube()
            },
            onRestoreTopBarRequested = {
                if (!prefs.showTopToolbar) {
                    prefs.showTopToolbar = true
                    applyToolbarUi()
                    updateMenuLabels()
                    toast("🧭 Верхняя панель возвращена")
                }
                focusTopNativeBar()
            },
            onOpenMenuRequested = {
                openTvMenu()
            },
            onRequestQualityMenu = { variants, current, onPick ->
                showNativeWebQualityPicker(variants, current, onPick)
            },
            onFullscreenChanged = { _ ->
                applySafeAreaInsets()
                applyToolbarUi()
                syncOverlayFocusContainment()
            },
            onStatusToast = { msg -> toast(msg) }
        )
        splitBorderOverlay = findViewById(R.id.splitBorderOverlay)
        webWorkspace.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if ((r - l) != (oldR - oldL) || (b - t) != (oldT - oldB)) {
                webWorkspace.post { applyWorkspaceLayout() }
            }
        }
        attachPaneTouchHook(youtubeWebView, "youtube")
        fullscreenContainer = findViewById(R.id.fullscreenContainer)
        nativePlayerContainer = findViewById(R.id.nativePlayerContainer)
        nativePlayer = NativeVideoPlayerController(
            context = this,
            httpClient = streamHttpClient,
            container = nativePlayerContainer,
            surfaceFrame = findViewById(R.id.nativeSurfaceFrame),
            surfaceView = findViewById(R.id.nativeSurfaceView),
            osdContainer = findViewById(R.id.nativeOsdContainer),
            bufferPill = findViewById(R.id.nativeBufferPill),
            bufferText = findViewById(R.id.tvNativeBuffer),
            bufferSpinner = findViewById(R.id.nativeBufferSpinner),
            seekFlashPill = findViewById(R.id.tvNativeSeekFlash),
            tvTitle = findViewById(R.id.tvNativeTitle),
            tvStats = findViewById(R.id.tvNativeStats),
            seekBar = findViewById(R.id.nativeSeekBar),
            tvTime = findViewById(R.id.tvNativeTime),
            btnPlayPause = findViewById(R.id.btnNativePlayPause),
            btnSpeed = findViewById(R.id.btnNativeSpeed),
            btnQuality = findViewById(R.id.btnNativeQuality),
            onVisibilityChanged = { visible ->
                applySafeAreaInsets()
                applyToolbarUi()
                syncOverlayFocusContainment()
                if (visible) {
                    cursorOverlay.visibility = View.GONE
                    cursorOverlay.cursorEnabled = false
                    youtubeWebView.visibility = View.GONE
                } else {
                    if (isMainYouTubeVisible() && customView == null) {
                        youtubeWebView.visibility = View.VISIBLE
                    }
                    applyNavModeUi()
                }
            },
            onFallbackToWeb = { _, posMs, reason ->
                if (isMainYouTubeVisible()) {
                    youtubeWebView.visibility = View.VISIBLE
                }
                val sec = (posMs / 1000L).toInt()
                youtubeWebView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video');if(v){v.muted=false;if($sec>0)v.currentTime=$sec;try{v.play();}catch(e){}}})()",
                    null
                )
                toast("Переключено на WebView-плеер" + if (!reason.isNullOrBlank()) " ($reason)" else "")
            },
            onRequestQualityMenu = { variants, current, onPick ->
                showNativeQualityPicker(variants, current, onPick)
            }
        )
        cursorOverlay = findViewById(R.id.cursorOverlay)
        hudPill = findViewById(R.id.hudPill)
        btnQuickSummaryBadge = findViewById(R.id.btnQuickSummaryBadge)
        tvMenuOverlay = findViewById(R.id.tvMenuOverlay)
        tvMenuStatus = findViewById(R.id.tvMenuStatus)
        btnReturnYoutube = findViewById(R.id.btnReturnYoutube)
        btnCycleNavMode = findViewById(R.id.btnCycleNavMode)
        btnToggleToolbar = findViewById(R.id.btnToggleToolbar)
        btnToggleUa = findViewById(R.id.btnToggleUa)
        btnToggleTheme = findViewById(R.id.btnToggleTheme)
        btnToggleNativePlayer = findViewById(R.id.btnToggleNativePlayer)
        btnPlayerSpeed = findViewById(R.id.btnPlayerSpeed)
        btnSelectAiProvider = findViewById(R.id.btnSelectAiProvider)
        btnToggleCursorDrag = findViewById(R.id.btnToggleCursorDrag)
        btnQuickDeepSeekLogin = findViewById(R.id.btnQuickDeepSeekLogin)
        tbSummarize = findViewById(R.id.tbSummarize)
        tbComments = findViewById(R.id.tbComments)
        tbTtsDub = findViewById(R.id.tbTtsDub)
        btnNativeTtsDub = findViewById(R.id.btnNativeTtsDub)
        tbAiTab = findViewById(R.id.tbAiTab)
        tbCursorMode = findViewById(R.id.tbCursorMode)
        tbCursorDrag = findViewById(R.id.tbCursorDrag)
        tbPageZoom = findViewById(R.id.tbPageZoom)
        btnToggleLiveSubTts = findViewById(R.id.btnToggleLiveSubTts)
        btnLiveTtsSettings = findViewById(R.id.btnLiveTtsSettings)
        tbTtsDub.setOnClickListener { handleTtsDubButtonTap() }
        btnNativeTtsDub.setOnClickListener {
            handleTtsDubButtonTap()
            nativePlayer.showOsdAndScheduleHide(focusPlay = false)
        }
        btnToggleLiveSubTts.setOnClickListener { toggleLiveSubtitleTts() }
        btnLiveTtsSettings.setOnClickListener { showLiveTtsSettingsDialog() }

        readerOverlay = findViewById(R.id.readerOverlay)
        readerCard = findViewById(R.id.readerCard)
        readerTitle = findViewById(R.id.readerTitle)
        readerStatus = findViewById(R.id.readerStatus)
        readerBody = findViewById(R.id.readerBody)
        readerChipsBar = findViewById(R.id.readerChipsBar)
        readerFooterBar = findViewById(R.id.readerFooterBar)
        readerTimestampsScroll = findViewById(R.id.readerTimestampsScroll)
        readerTimestampsRow = findViewById(R.id.readerTimestampsRow)
        readerBody.setTextIsSelectable(false)
        readerBody.movementMethod = LinkMovementMethod.getInstance()
        btnReaderDock = findViewById(R.id.btnReaderDock)
        btnReaderDetailed = findViewById(R.id.btnReaderDetailed)
        btnReaderFull = findViewById(R.id.btnReaderFull)
        btnReaderOpenVideo = findViewById(R.id.btnReaderOpenVideo)
        btnReaderBackToFeed = findViewById(R.id.btnReaderBackToFeed)
        btnReaderRefresh = findViewById(R.id.btnReaderRefresh)
        btnReaderDetailed.setOnClickListener {
            runPresetSummary("detailed", PromptBuilder.DETAILED_SUMMARY_TASK)
        }
        btnReaderFull.setOnClickListener {
            runPresetSummary("full", PromptBuilder.FULL_SUMMARY_TASK)
        }
        btnReaderBackToFeed.setOnClickListener { closeReader() }
        btnReaderOpenVideo.setOnClickListener {
            val vid = activeReaderVideoId.trim()
            val cur = youtubeWebView.url.orEmpty()
            val videoUrl = activeFeedVideoUrl.trim().ifBlank {
                if (vid.isNotBlank()) "https://www.youtube.com/watch?v=$vid" else ""
            }
            if (isLeanbackYtVisible() && vid.isNotBlank()) {
                closeReader()
                leanbackYoutube.openVideo(
                    YouTubeFeedParser.NativeVideoItem(
                        videoId = vid,
                        title = readerTitle.text.toString(),
                        channelName = "",
                        metaText = "",
                        durationText = "",
                        thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                        isLive = false
                    )
                )
                return@setOnClickListener
            }
            if (isNativeYtVisible() && vid.isNotBlank()) {
                closeReader()
                nativeYoutube.openVideo(
                    YouTubeFeedParser.NativeVideoItem(
                        videoId = vid,
                        title = readerTitle.text.toString(),
                        channelName = "",
                        metaText = "",
                        durationText = "",
                        thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                        isLive = false
                    )
                )
                return@setOnClickListener
            }
            val u = if (cur.contains("youtube.com/tv") && vid.isNotBlank()) {
                "https://www.youtube.com/tv#/watch?v=$vid"
            } else {
                videoUrl
            }
            if (u.isNotBlank()) {
                closeReader()
                switchToYouTube()
                if (cur.contains("youtube.com/tv") && vid.isNotBlank()) {
                    youtubeWebView.evaluateJavascript("location.hash = '#/watch?v=$vid';", null)
                } else {
                    youtubeWebView.loadUrl(u)
                }
            }
        }
        btnReaderExecuteActions = findViewById(R.id.btnReaderExecuteActions)
        btnReaderOpenAiTab = findViewById(R.id.btnReaderOpenAiTab)
        btnReaderSendToAi = findViewById(R.id.btnReaderSendToAi)
        btnReaderTts = findViewById(R.id.btnReaderTts)
        tabsOverlay = findViewById(R.id.tabsOverlay)
        tabsCustomHeader = findViewById(R.id.tabsCustomHeader)
        tabsCustomContainer = findViewById(R.id.tabsCustomContainer)
        tabsAiContainer = findViewById(R.id.tabsAiContainer)
        btnTabsSendSelectedToAi = findViewById(R.id.btnTabsSendSelectedToAi)

        tvModalOverlay = findViewById(R.id.tvModalOverlay)
        modalTitle = findViewById(R.id.modalTitle)
        modalScroll = findViewById(R.id.modalScroll)
        modalBody = findViewById(R.id.modalBody)
        modalFooter = findViewById(R.id.modalFooter)
        btnCloseModal = findViewById(R.id.btnCloseModal)
        btnCloseModal.setOnClickListener { closeTvModal() }

        btnQuickSummaryBadge.setOnClickListener {
            readCurrentTranscript(sendToAiAfter = true, preset = "tldr")
        }

        // Top toolbar actions (non-overlapping UX)
        findViewById<Button>(R.id.tbBack).setOnClickListener { handleBackNavigation() }
        findViewById<Button>(R.id.tbHome).setOnClickListener {
            when {
                activePaneId == "leanback_yt" -> leanbackYoutube.switchFeedTab(LeanbackYouTubeController.FeedTab.HOME)
                activePaneId == "native_yt" -> nativeYoutube.switchFeedTab(NativeYouTubeController.FeedTab.HOME)
                !isMainYouTubeVisible() -> switchToYouTube()
                else -> returnToYouTubeHome()
            }
        }
        findViewById<Button>(R.id.tbReload).setOnClickListener {
            when (activePaneId) {
                "leanback_yt" -> leanbackYoutube.reloadCurrentFeed()
                "native_yt" -> nativeYoutube.reloadCurrentFeed()
                else -> activeWebView().reload()
            }
        }
        findViewById<Button>(R.id.tbSearch).setOnClickListener {
            when (activePaneId) {
                "leanback_yt" -> leanbackYoutube.focusSearchBar()
                "native_yt" -> nativeYoutube.focusSearchBar()
                else -> showOpenUrlDialog()
            }
        }
        findViewById<Button>(R.id.tbBookmark).setOnClickListener { saveCurrentPageBookmark() }
        findViewById<Button>(R.id.tbTranscript).setOnClickListener { readActivePageOrTranscript(sendToAiAfter = false) }
        tbComments.setOnClickListener { readCurrentDescriptionAndComments() }
        tbSummarize.setOnClickListener { readActivePageOrTranscript(sendToAiAfter = true) }
        tbAiTab.setOnClickListener { openTabsHub() }
        findViewById<Button>(R.id.tbHideBar).setOnClickListener {
            prefs.showTopToolbar = false
            applyToolbarUi()
            updateMenuLabels()
            returnFocusToWebView()
            toast("Панель свёрнута (вернуть: MENU или ☰ внизу)")
        }
        findViewById<Button>(R.id.tbMenu).setOnClickListener { openTvMenu() }

        tvAddressUrl.setOnClickListener {
            val cur = activeWebView().url.orEmpty()
            showOpenUrlDialog(defaultNewTab = false, prefillUrl = cur)
        }
        tvAddressUrl.setOnLongClickListener {
            val cur = activeWebView().url.orEmpty()
            if (cur.isNotBlank()) {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("TubePilot URL", cur))
                toast("📋 URL скопирован")
                true
            } else false
        }
        btnIpBadge.setOnClickListener {
            showIpRouteInfoDialog()
        }

        btnReaderExecuteActions.setOnClickListener { showExecuteActionsConfirmDialog() }
        btnTabsSendSelectedToAi.setOnClickListener {
            val picked = selectedTabIdsForAi.toList().ifEmpty {
                val activeId = activeTabIdForAi()
                if (activeId == "youtube") browserTabs.listTabs().map { it.id } else listOf(activeId)
            }
            if (picked.isEmpty()) {
                toast("Откройте или выберите вкладку для передачи в ИИ")
                return@setOnClickListener
            }
            closeTabsHub()
            showAnalyzeTabsDialog(picked)
        }

        findViewById<Button>(R.id.btnOpenTabsHub).setOnClickListener {
            closeTvMenu()
            openTabsHub()
        }
        findViewById<Button>(R.id.btnCloseTabsHub).setOnClickListener { closeTabsHub() }
        findViewById<Button>(R.id.btnTabsYoutube).setOnClickListener {
            closeTabsHub()
            switchToYouTube()
        }
        findViewById<Button>(R.id.btnTabsGoogle).setOnClickListener {
            closeTabsHub()
            openNewBrowserTab("https://www.google.com/", directBypass = false)
        }
        findViewById<Button>(R.id.btnTabsYandex).setOnClickListener {
            closeTabsHub()
            openNewBrowserTab("https://ya.ru/", directBypass = true)
        }
        findViewById<Button>(R.id.btnTabsNewTab).setOnClickListener {
            closeTabsHub()
            showOpenUrlDialog(defaultNewTab = true)
        }
        findViewById<Button>(R.id.btnSplit1).setOnClickListener {
            closeTabsHub()
            setSplitMode(1)
        }
        findViewById<Button>(R.id.btnSplit2).setOnClickListener {
            closeTabsHub()
            setSplitMode(2, autoOpenMissing = true)
        }
        findViewById<Button>(R.id.btnSplit3).setOnClickListener {
            closeTabsHub()
            setSplitMode(3, autoOpenMissing = true)
        }
        findViewById<Button>(R.id.btnSplit4).setOnClickListener {
            closeTabsHub()
            setSplitMode(4, autoOpenMissing = true)
        }
        tbSplitMode.setOnClickListener { handleSplitButtonClick() }
        tbCursorMode.setOnClickListener {
            if (prefs.navMode == NavMode.CURSOR) {
                prefs.navMode = NavMode.SPATIAL
                toast("Режим: D-Pad (по элементам)")
            } else {
                prefs.navMode = NavMode.CURSOR
                cursorOverlay.showControlHint = true
                toast("Режим 🖱 мыши: OK — клик • Удерж. OK (0.5с) — 🖐 захват")
            }
            applyNavModeUi()
            updateMenuLabels()
        }
        tbCursorDrag.setOnClickListener {
            if (prefs.navMode != NavMode.CURSOR) {
                prefs.navMode = NavMode.CURSOR
            }
            cursorOverlay.cursorEnabled = true
            val dragging = cursorOverlay.toggleDragAtCursor()
            applyNavModeUi()
            updateMenuLabels()
            returnFocusToWebView()
            toast(
                if (dragging) {
                    "🖐 Захват активен: ведите стрелками, OK — отпустить"
                } else {
                    "🖐 Отпущено"
                }
            )
        }
        tbPageZoom.setOnClickListener {
            webAiPool.tvFitScaleEnabled = !webAiPool.tvFitScaleEnabled
            val curWv = activeWebView()
            if (curWv !== youtubeWebView) {
                val want = if (webAiPool.tvFitScaleEnabled) "fit" else "100"
                val js = """
                    (function(){
                      var meta = document.querySelector('meta[name="viewport"]');
                      if (!meta) {
                        meta = document.createElement('meta');
                        meta.name = 'viewport';
                        if (document.head) document.head.appendChild(meta);
                      }
                      if (!meta) return;
                      meta.setAttribute('content', '$want' === 'fit'
                        ? 'width=1260, initial-scale=0.76, minimum-scale=0.45, maximum-scale=2.0, user-scalable=yes'
                        : 'width=device-width, initial-scale=1.0, minimum-scale=0.5, maximum-scale=2.0, user-scalable=yes');
                    })();
                """.trimIndent()
                curWv.evaluateJavascript(js, null)
            }
            applyNavModeUi()
            toast(if (webAiPool.tvFitScaleEnabled) "Масштаб: 76% (вместить в экран ТВ)" else "Масштаб: 100%")
        }

        tbTvCode = findViewById(R.id.tbTvCode)
        tbNativePlayer = findViewById(R.id.tbNativePlayer)
        tbLeanbackYt = findViewById(R.id.tbLeanbackYt)
        tbNativeYt = findViewById(R.id.tbNativeYt)
        tbToggleUa = findViewById(R.id.tbToggleUa)
        tbExitTvMode = findViewById(R.id.tbExitTvMode)
        tbLeanbackYt.setOnClickListener {
            switchToTvLeanbackActivity()
        }
        findViewById<Button>(R.id.btnSwitchTvLeanback).setOnClickListener {
            closeTvMenu()
            switchToTvLeanbackActivity()
        }
        tbNativeYt.setOnClickListener {
            if (activePaneId == "native_yt") {
                switchToYouTube()
            } else {
                switchToNativeYouTube()
            }
        }
        tbNativePlayer.setOnClickListener {
            val vid = extractVideoIdFromUrl(youtubeWebView.url.orEmpty())
            if (vid.isNotBlank()) {
                suppressedNativeVideoId = ""
                launchNativePlayerForVideo(vid, force = true)
            } else {
                toast("Откройте видео на YouTube")
            }
        }
        findViewById<Button>(R.id.btnNativeRew).setOnClickListener {
            nativePlayer.seekBy(-10_000L)
            nativePlayer.showOsdAndScheduleHide(focusPlay = false)
        }
        findViewById<Button>(R.id.btnNativeFwd).setOnClickListener {
            nativePlayer.seekBy(10_000L)
            nativePlayer.showOsdAndScheduleHide(focusPlay = false)
        }
        findViewById<Button>(R.id.btnNativeTranscript).setOnClickListener {
            readCurrentTranscript(sendToAiAfter = false)
        }
        findViewById<Button>(R.id.btnNativeSummarize).setOnClickListener {
            readCurrentTranscript(sendToAiAfter = true)
        }
        findViewById<Button>(R.id.btnNativeSwitchWeb).setOnClickListener {
            prefs.nativePlayerEnabled = false
            updateMenuLabels()
            val posMs = closeNativePlayer(suppressCurrent = true)
            val sec = (posMs / 1000L).toInt()
            youtubeWebView.evaluateJavascript(
                "(function(){var v=document.querySelector('video');if(v){v.muted=false;if($sec>0)v.currentTime=$sec;try{v.play();}catch(e){}}})()",
                null
            )
            toast("Включён WebView-плеер")
        }
        findViewById<Button>(R.id.btnNativeClose).setOnClickListener {
            closeNativePlayer(suppressCurrent = true)
        }
        findViewById<Button>(R.id.btnNativeComments).setOnClickListener {
            closeNativePlayer(suppressCurrent = true)
        }
        btnToggleNativePlayer.setOnClickListener {
            prefs.nativePlayerEnabled = !prefs.nativePlayerEnabled
            updateMenuLabels()
            toast(
                if (prefs.nativePlayerEnabled) {
                    "Нативный SurfaceView плеер включён (0 потерь кадров)"
                } else {
                    "Нативный плеер выключен (используется WebView)"
                }
            )
            if (prefs.nativePlayerEnabled) {
                val vid = extractVideoIdFromUrl(youtubeWebView.url.orEmpty())
                if (vid.isNotBlank() && isMainYouTubeVisible() && tvMenuOverlay.visibility != View.VISIBLE) {
                    suppressedNativeVideoId = ""
                    launchNativePlayerForVideo(vid, force = true)
                }
            }
        }
        tbToggleUa.setOnClickListener {
            val curIsMobile = (resolveYouTubeUserAgent() == MOBILE_ANDROID_UA)
            prefs.uaProfile = if (curIsMobile) UaProfile.DESKTOP else UaProfile.MOBILE
            applyYouTubeWebSettingsUa()
            TelemetryLogBuffer.record("WEB", "TopBar toggled UA profile=${prefs.uaProfile.id}")
            updateMenuLabels()
            updateTvModeBarForUrl(youtubeWebView.url.orEmpty())
            youtubeWebView.loadUrl(YOUTUBE_HOME)
            toast(if (prefs.uaProfile == UaProfile.MOBILE) "Вид: 📱 Мобильный YouTube" else "Вид: 🖥 ПК YouTube")
        }
        tbTvCode.setOnClickListener {
            val cur = youtubeWebView.url.orEmpty()
            if (cur.contains("youtube.com/tv")) {
                extractTvActivationCode()
            } else if (credentialVault.hasCredentials()) {
                showVaultAutofillQuickMenu()
            } else {
                showRemotePhoneInputModal()
            }
        }
        tbExitTvMode.setOnClickListener {
            if (youtubeWebView.url.orEmpty().contains("youtube.com/tv")) {
                returnToYouTubeHome()
            } else {
                openTvMode()
            }
        }

        hudPill.setOnClickListener { openTvMenu() }
        findViewById<Button>(R.id.btnCloseMenu).setOnClickListener { closeTvMenu() }
        btnReturnYoutube.setOnClickListener {
            if (youtubeWebView.url.orEmpty().contains("youtube.com/tv")) {
                returnToYouTubeHome()
            } else {
                switchToYouTube()
            }
            closeTvMenu()
        }

        btnCycleNavMode.setOnClickListener {
            prefs.navMode = prefs.navMode.next()
            applyNavModeUi()
            updateMenuLabels()
        }
        btnToggleCursorDrag.setOnClickListener {
            closeTvMenu()
            if (prefs.navMode != NavMode.CURSOR) {
                prefs.navMode = NavMode.CURSOR
            }
            cursorOverlay.showControlHint = true
            applyNavModeUi()
            updateMenuLabels()
            toast("🖱 Мышь включена: наведите курсор на ползунок и удерживайте OK (0.5с) для 🖐 перетаскивания")
        }

        btnToggleToolbar.setOnClickListener {
            prefs.showTopToolbar = !prefs.showTopToolbar
            applyToolbarUi()
            updateMenuLabels()
        }

        findViewById<Button>(R.id.btnYouTubeSignIn).setOnClickListener { showYouTubeSignInDialog() }

        btnToggleUa.setOnClickListener {
            prefs.uaProfile = prefs.uaProfile.next()
            applyYouTubeWebSettingsUa()
            TelemetryLogBuffer.record("WEB", "Switched UA profile=${prefs.uaProfile.id}")
            updateMenuLabels()
            if (prefs.uaProfile == UaProfile.SMART_TV) {
                youtubeWebView.loadUrl(YOUTUBE_TV_URL)
            } else {
                youtubeWebView.loadUrl(YOUTUBE_HOME)
            }
            closeTvMenu()
        }

        findViewById<Button>(R.id.btnBookmarks).setOnClickListener { showBookmarksDialog() }
        findViewById<Button>(R.id.btnReloadPage).setOnClickListener {
            activeWebView().reload()
            closeTvMenu()
        }

        findViewById<Button>(R.id.btnOpenUrl).setOnClickListener { showOpenUrlDialog() }
        findViewById<Button>(R.id.btnReadTranscript).setOnClickListener { readActivePageOrTranscript(sendToAiAfter = false) }
        findViewById<Button>(R.id.btnReadDescComments).setOnClickListener { readCurrentDescriptionAndComments() }
        findViewById<Button>(R.id.btnSummarizeVideo).setOnClickListener { readActivePageOrTranscript(sendToAiAfter = true) }
        findViewById<Button>(R.id.btnAskAboutVideo).setOnClickListener { showAskVideoDialog() }
        findViewById<Button>(R.id.btnSummaryHistory).setOnClickListener { showSummaryHistoryDialog() }
        findViewById<Button>(R.id.btnShownVideosJournal).setOnClickListener { showShownVideosDialog() }
        btnSelectAiProvider.setOnClickListener { showAiProviderDialog() }
        findViewById<Button>(R.id.btnUnloadAiTabs).setOnClickListener {
            webAiPool.unloadInactiveTabs()
            refreshMenuStatus()
            toast("Фоновые вкладки ИИ выгружены (куки сохранены)")
        }
        btnQuickDeepSeekLogin.setOnClickListener {
            val prov = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
                .takeIf { !it.isApi }
                ?: WebAiProviderRegistry.getById("deepseek")
            openAiProviderForManualAuth(prov)
        }
        btnReaderOpenAiTab.setOnClickListener {
            val targetId = pendingManualAiProviderId.ifBlank { prefs.selectedProviderId }
            val prov = WebAiProviderRegistry.getById(targetId, prefs.customWebAiUrl)
            openAiProviderForManualAuth(prov)
        }

        findViewById<Button>(R.id.btnTunXboxProfiles).setOnClickListener { showTunXboxProfilesDialog() }
        findViewById<Button>(R.id.btnTunXboxReload).setOnClickListener { reloadTunXboxVpn() }

        findViewById<Button>(R.id.btnSettings).setOnClickListener { showSettingsDialog() }
        btnToggleTheme.setOnClickListener {
            prefs.themeMode = prefs.themeMode.next()
            applyThemePreference(reloadYouTube = true)
            updateMenuLabels()
            toast("Тема: ${prefs.themeMode.label}")
        }
        btnPlayerSpeed.setOnClickListener {
            activeWebView().evaluateJavascript(
                "window.__tubePilotNav ? window.__tubePilotNav.playerAction('cycleSpeed') : '{}'"
            ) { raw ->
                val unwrapped = runCatching {
                    if (raw != null && raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw.orEmpty()
                }.getOrDefault("")
                val obj = runCatching { JSONObject(unwrapped) }.getOrNull()
                if (obj?.optBoolean("ok") == true) {
                    val rate = obj.optDouble("playbackRate", 1.0)
                    val rateLabel = if (rate == rate.toInt().toDouble()) "${rate.toInt()}x" else "${rate}x"
                    btnPlayerSpeed.text = "⚡ Скорость: $rateLabel"
                    toast("Скорость видео: $rateLabel")
                } else {
                    toast("Откройте видео для смены скорости")
                }
            }
        }
        findViewById<Button>(R.id.btnClearCache).setOnClickListener { clearAppAndWebCache() }
        findViewById<Button>(R.id.btnAbout).setOnClickListener {
            openReader(
                title = "О программе — TubePilot TV",
                body = SystemDocs.buildAboutText(this, prefs, webAiPool.activeTabSummary()),
                showSendToAi = false,
                dockable = false,
                formatMarkdown = false
            )
        }
        findViewById<Button>(R.id.btnReadme).setOnClickListener {
            openReader(
                title = "README — Документация",
                body = SystemDocs.readmeText,
                showSendToAi = false,
                dockable = false,
                formatMarkdown = false
            )
        }
        findViewById<Button>(R.id.btnHelp).setOnClickListener {
            openReader(
                title = "Справка по управлению",
                body = SystemDocs.helpText,
                showSendToAi = false,
                dockable = false,
                formatMarkdown = false
            )
        }

        findViewById<Button>(R.id.btnReaderClose).setOnClickListener { closeReader() }
        btnReaderDock.setOnClickListener {
            readerDockedMode = !readerDockedMode
            applyReaderLayout()
        }
        btnReaderRefresh.setOnClickListener {
            if (activeReaderKind == "desc_comments") {
                readCurrentDescriptionAndComments()
                return@setOnClickListener
            }
            if (activeSummaryPreset == "comments") {
                analyzeYouTubeFullPageAndComments(forceRefresh = true)
                return@setOnClickListener
            }
            val targetVid = activeReaderVideoId.ifBlank { extractVideoIdFromUrl(youtubeWebView.url.orEmpty()) }
            val cachedTr = (if (targetVid.isNotBlank()) transcriptCache[targetVid] else null) ?: lastTranscriptJson
            if (cachedTr != null && cachedTr.optBoolean("ok", false) &&
                (targetVid.isBlank() || cachedTr.optString("videoId") == targetVid)
            ) {
                summarizeTranscript(cachedTr, lastSummaryTask, forceRefresh = true, preset = activeSummaryPreset)
            } else if (activeFeedVideoUrl.isNotBlank() && targetVid.isNotBlank()) {
                summarizeVideoByIdFromFeed(targetVid, readerTitle.text.toString(), activeFeedVideoUrl, customTask = lastSummaryTask, preset = activeSummaryPreset, forceRefresh = true)
            } else {
                readCurrentTranscript(sendToAiAfter = true, customQuestion = lastSummaryTask, forceRefresh = true, preset = activeSummaryPreset)
            }
        }
        btnReaderTts.setOnClickListener { toggleTtsReading() }
        btnReaderSendToAi.setOnClickListener {
            if (activeReaderKind == "desc_comments") {
                val dc = lastDescCommentsJson
                if (dc != null && dc.optBoolean("ok", false)) {
                    val activeVid = extractVideoIdFromUrl(youtubeWebView.url.orEmpty())
                    val tr = if (activeVid.isNotBlank()) transcriptCache[activeVid] else lastTranscriptJson
                    val payload = JSONObject(dc.toString())
                    if (tr != null && tr.optBoolean("ok", false) &&
                        (activeVid.isBlank() || tr.optString("videoId") == activeVid)
                    ) {
                        val trText = tr.optString("text", "")
                        if (trText.isNotBlank()) {
                            payload.put("text", dc.optString("text", "") + "\n\n=== ТРАНСКРИПТ ВИДЕО ===\n" + trText)
                        }
                    }
                    summarizeTranscript(payload, PromptBuilder.PAGE_AND_COMMENTS_TASK, forceRefresh = true, preset = "comments")
                }
                return@setOnClickListener
            }
            val cached = lastTranscriptJson
            if (cached != null && cached.optBoolean("ok", false)) {
                summarizeTranscript(cached, PromptBuilder.CLASSIC_SUMMARY_TASK, preset = "tldr")
            }
        }
        findViewById<Button>(R.id.chipTldr).setOnClickListener {
            runPresetSummary("tldr", PromptBuilder.CLASSIC_SUMMARY_TASK)
        }
        findViewById<Button>(R.id.chipChapters).setOnClickListener {
            runPresetSummary("chapters", PromptBuilder.CHAPTERS_TASK)
        }
        findViewById<Button>(R.id.chipComments).setOnClickListener {
            analyzeYouTubeFullPageAndComments(forceRefresh = false)
        }
        findViewById<Button>(R.id.chipAsk).setOnClickListener { showAskVideoDialog() }
    }

    private fun allManagedTabIds(): List<String> = buildList {
        add("leanback_yt")
        add("native_yt")
        add("youtube")
        browserTabs.listTabs().forEach { add(it.id) }
        webAiPool.loadedProviderIds().forEach { add(it) }
    }

    private fun attachPaneTouchHook(wv: WebView, paneId: String) {
        if (wv.tag == "tp_hook_$paneId") return
        wv.tag = "tp_hook_$paneId"
        wv.setOnTouchListener { _, ev ->
            if (ev.action == MotionEvent.ACTION_DOWN && splitPaneCount > 1 && activePaneId != paneId) {
                activePaneId = paneId
                applyWorkspaceLayout()
            }
            false
        }
    }

    private fun ensurePaneInSplitOrder(paneId: String) {
        splitPaneOrder.remove(paneId)
        splitPaneOrder.add(0, paneId)
    }

    private fun visibleSplitPaneIds(): List<String> {
        val available = allManagedTabIds()
        if (splitPaneCount <= 1 || customView != null || isNativePlayerVisible()) {
            val id = if (available.contains(activePaneId)) activePaneId else "youtube"
            return listOf(id)
        }
        return SplitLayoutPlanner.selectSplitTabIds(
            activeTabId = activePaneId,
            requestedIds = splitPaneOrder,
            availableIds = available,
            targetCount = minOf(splitPaneCount, available.size)
        )
    }

    private fun handleSplitButtonClick() {
        val extraCount = browserTabs.count() + webAiPool.loadedProviderIds().size
        val available = allManagedTabIds()
        if (splitPaneCount <= 1) {
            if (extraCount >= 1) {
                setSplitMode(minOf(extraCount + 1, 4), autoOpenMissing = false)
            } else {
                val base = activePaneId.takeIf { it == "leanback_yt" || it == "native_yt" || it == "youtube" } ?: "youtube"
                val g = openNewBrowserTabInternal("https://www.google.com/", directBypass = false)
                setSplitMode(2, autoOpenMissing = false, requestedIds = listOf(base, g.id))
                toast("Открыто 2 экрана: YouTube + Google")
            }
            return
        }
        showTvChoiceModal(
            title = "Режим экранов (Split-Screen)",
            subtitle = "Можно открыть 2, 3 или 4 вкладки рядом на большом экране и переключаться в верхней панели.",
            options = listOf(
                "▢ 1 экран (одна активная вкладка)" to { closeTvModal(); setSplitMode(1) },
                "⊞ 2 экрана (рядом 1×2)" to { closeTvModal(); setSplitMode(2, autoOpenMissing = true) },
                "⊞ 3 экрана (YouTube + 2 вкладки)" to { closeTvModal(); setSplitMode(3, autoOpenMissing = true) },
                "⊞ 4 экрана (сетка 2×2)" to { closeTvModal(); setSplitMode(4, autoOpenMissing = true) }
            )
        )
    }

    private fun setSplitMode(count: Int, autoOpenMissing: Boolean = false, requestedIds: List<String>? = null) {
        val target = count.coerceIn(1, 4)
        splitPaneCount = target
        if (target > 1 && isNativePlayerVisible()) {
            closeNativePlayer(suppressCurrent = false)
        }
        if (requestedIds != null) {
            splitPaneOrder.clear()
            splitPaneOrder.addAll(requestedIds.distinct())
        }
        if (target > 1 && autoOpenMissing) {
            val seedUrls = listOf(
                "https://www.google.com/" to false,
                "https://ya.ru/" to true,
                "https://duckduckgo.com/" to false
            )
            var idx = 0
            while (allManagedTabIds().size < target && idx < seedUrls.size) {
                val (u, bypass) = seedUrls[idx++]
                val t = openNewBrowserTabInternal(u, bypass)
                if (!splitPaneOrder.contains(t.id)) splitPaneOrder.add(t.id)
            }
            if (activePaneId != "youtube" && !allManagedTabIds().contains(activePaneId)) {
                activePaneId = "youtube"
            }
        }
        applyWorkspaceLayout()
        applyNavModeUi()
        updateMenuLabels()
        TelemetryLogBuffer.record("TAB", "Split view count=$splitPaneCount panes=${visibleSplitPaneIds().joinToString(",")}")
    }

    private fun applyWorkspaceLayout() {
        val available = allManagedTabIds()
        if (!available.contains(activePaneId)) {
            activePaneId = "youtube"
        }
        val panes = visibleSplitPaneIds()
        if (panes.size > 1) {
            splitPaneOrder.clear()
            splitPaneOrder.addAll(panes)
        }

        val w = webWorkspace.width
        val h = webWorkspace.height
        val dp = resources.displayMetrics.density
        val rects = if (w > 0 && h > 0) {
            SplitLayoutPlanner.computePanes(w, h, panes.size, gapPx = if (panes.size > 1) (4 * dp).toInt() else 0)
        } else {
            panes.indices.map { SplitLayoutPlanner.PaneRect(it, 0, 0, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
        }
        val paneToRect = LinkedHashMap<String, SplitLayoutPlanner.PaneRect>()
        panes.forEachIndexed { idx, id -> paneToRect[id] = rects[idx] }

        // Position primary YouTube WebView
        val ytRect = paneToRect["youtube"]
        if (ytRect != null && !isNativePlayerVisible()) {
            val lp = (youtubeWebView.layoutParams as? FrameLayout.LayoutParams)
                ?: FrameLayout.LayoutParams(ytRect.width, ytRect.height)
            lp.width = ytRect.width
            lp.height = ytRect.height
            lp.leftMargin = ytRect.left
            lp.topMargin = ytRect.top
            youtubeWebView.layoutParams = lp
            youtubeWebView.visibility = View.VISIBLE
            youtubeWebView.isFocusable = true
            youtubeWebView.isFocusableInTouchMode = true
            youtubeWebView.onResume()
        } else {
            youtubeWebView.visibility = if (isNativePlayerVisible()) View.GONE else View.INVISIBLE
            youtubeWebView.isFocusable = false
        }

        // Position Leanback TV YouTube pane
        val leanbackRect = paneToRect["leanback_yt"]
        if (leanbackRect != null && !isNativePlayerVisible()) {
            val lp = (leanbackYoutubeContainer.layoutParams as? FrameLayout.LayoutParams)
                ?: FrameLayout.LayoutParams(leanbackRect.width, leanbackRect.height)
            lp.width = leanbackRect.width
            lp.height = leanbackRect.height
            lp.leftMargin = leanbackRect.left
            lp.topMargin = leanbackRect.top
            leanbackYoutubeContainer.layoutParams = lp
            leanbackYoutube.showAndEnsureLoaded()
        } else {
            leanbackYoutube.hide()
        }

        // Position Native Kotlin YouTube pane
        val nativeRect = paneToRect["native_yt"]
        if (nativeRect != null && !isNativePlayerVisible()) {
            val lp = (nativeYoutubeContainer.layoutParams as? FrameLayout.LayoutParams)
                ?: FrameLayout.LayoutParams(nativeRect.width, nativeRect.height)
            lp.width = nativeRect.width
            lp.height = nativeRect.height
            lp.leftMargin = nativeRect.left
            lp.topMargin = nativeRect.top
            nativeYoutubeContainer.layoutParams = lp
            nativeYoutube.showAndEnsureLoaded()
        } else {
            nativeYoutube.hide()
        }

        browserTabs.listTabs().forEach { attachPaneTouchHook(it.webView, it.id) }
        webAiPool.loadedProviderIds().forEach { pid ->
            webAiPool.getWebView(pid)?.let { attachPaneTouchHook(it, pid) }
        }
        browserTabs.applyPaneBounds(paneToRect, activePaneId)
        webAiPool.applyPaneBounds(paneToRect, activePaneId)

        if (panes.size > 1 && w > 0 && h > 0) {
            val decorations = panes.mapIndexed { idx, id ->
                SplitBorderOverlayView.PaneDecoration(
                    rect = rects[idx],
                    active = (id == activePaneId),
                    label = shortLabelForTabId(id)
                )
            }
            splitBorderOverlay.setPanes(decorations)
        } else {
            splitBorderOverlay.setPanes(emptyList())
        }

        applyToolbarUi()
        syncLiveSubtitleTtsState()
    }

    private fun shortLabelForTabId(tabId: String): String {
        if (tabId == "leanback_yt") return "📺 LB"
        if (tabId == "native_yt") return "⚡ YT"
        if (tabId == "youtube") return "▶ YT"
        browserTabs.getTab(tabId)?.let { tab ->
            val host = runCatching { Uri.parse(tab.url).host.orEmpty().removePrefix("www.") }.getOrDefault("")
            val label = when {
                host.contains("google.") -> "G"
                host.contains("ya.ru") || host.contains("yandex.") -> "Я"
                host.contains("ozon.") -> "Ozon"
                host.contains("wildberries.") -> "WB"
                host.contains("avito.") -> "Avito"
                host.contains("hh.") -> "hh"
                host.isNotBlank() -> host.substringBefore('.').take(9)
                else -> tab.id
            }
            return label
        }
        return WebAiProviderRegistry.getById(tabId, prefs.customWebAiUrl).name.removeSuffix(" Web").take(9)
    }

    private fun refreshTopBarTabStrip() {
        val customList = browserTabs.listTabs()
        val aiIds = webAiPool.loadedProviderIds().toList()
        val panes = visibleSplitPaneIds()
        val hasExtra = customList.isNotEmpty() || aiIds.isNotEmpty() || panes.size > 1
        tbSplitMode.text = if (panes.size > 1) "⊞${panes.size}" else "⊞"
        tbSplitMode.setTextColor(
            ContextCompat.getColor(
                this,
                if (panes.size > 1) R.color.tv_focus else R.color.tv_text_primary
            )
        )
        if (!hasExtra) {
            tbTabsStrip.tag = null
            tbTabsStrip.removeAllViews()
            tbTabsStrip.visibility = View.GONE
            return
        }
        val allIds = buildList {
            add("leanback_yt")
            add("native_yt")
            add("youtube")
            customList.forEach { add(it.id) }
            aiIds.forEach { add(it) }
        }
        val stripSig = "$activePaneId|${panes.joinToString(",")}|${allIds.joinToString(",")}"
        val expectedChildren = allIds.size + 1 + if (allIds.size >= 4) 1 else 0
        tbTabsStrip.visibility = View.VISIBLE
        if (tbTabsStrip.tag == stripSig && tbTabsStrip.childCount == expectedChildren) {
            return
        }
        tbTabsStrip.tag = stripSig
        tbTabsStrip.removeAllViews()
        val dp = resources.displayMetrics.density
        allIds.forEach { id ->
            val isActive = (id == activePaneId)
            val inSplit = panes.contains(id) && panes.size > 1
            val textColor = when {
                isActive -> ContextCompat.getColor(this@MainActivity, R.color.tv_focus)
                inSplit -> 0xFF93C5FD.toInt()
                else -> ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary)
            }
            if (id == "youtube" || id == "native_yt" || id == "leanback_yt") {
                val pill = Button(this).apply {
                    text = (if (isActive) "• " else "") + shortLabelForTabId(id)
                    isAllCaps = false
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                    backgroundTintList = null
                    setBackgroundResource(R.drawable.tv_button_bg)
                    setTextColor(textColor)
                    setPadding((7 * dp).toInt(), 0, (7 * dp).toInt(), 0)
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        (34 * dp).toInt()
                    ).apply { marginEnd = (3 * dp).toInt() }
                    setOnClickListener {
                        when (id) {
                            "leanback_yt" -> switchToLeanbackYouTube()
                            "native_yt" -> switchToNativeYouTube()
                            else -> switchToYouTube()
                        }
                    }
                }
                tbTabsStrip.addView(pill)
            } else {
                val capsule = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setBackgroundResource(R.drawable.tv_button_bg)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        (34 * dp).toInt()
                    ).apply { marginEnd = (3 * dp).toInt() }
                }
                val btnSelect = TextView(this).apply {
                    text = (if (isActive) "• " else "") + shortLabelForTabId(id)
                    textSize = 11.5f
                    gravity = Gravity.CENTER_VERTICAL
                    setTextColor(textColor)
                    setPadding((8 * dp).toInt(), 0, (3 * dp).toInt(), 0)
                    isFocusable = true
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setOnClickListener {
                        when {
                            browserTabs.getTab(id) != null -> switchToCustomTab(id)
                            else -> switchToProviderTab(WebAiProviderRegistry.getById(id, prefs.customWebAiUrl))
                        }
                    }
                    setOnLongClickListener {
                        openTabsHub()
                        true
                    }
                }
                val btnClosePill = TextView(this).apply {
                    text = "×"
                    contentDescription = "Закрыть вкладку ${shortLabelForTabId(id)}"
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setTextColor(if (isActive) 0xFFFCA5A5.toInt() else ContextCompat.getColor(this@MainActivity, R.color.tv_text_secondary))
                    setPadding((5 * dp).toInt(), 0, (8 * dp).toInt(), 0)
                    minWidth = (22 * dp).toInt()
                    isFocusable = true
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setOnClickListener { closeTabById(id) }
                    TooltipCompat.setTooltipText(this, "Закрыть вкладку ${shortLabelForTabId(id)}")
                }
                TooltipCompat.setTooltipText(btnSelect, "Переключиться на ${shortLabelForTabId(id)} (удержание — список вкладок)")
                capsule.addView(btnSelect)
                capsule.addView(btnClosePill)
                tbTabsStrip.addView(capsule)
            }
        }
        val btnQuickNew = Button(this).apply {
            text = "+"
            isAllCaps = false
            textSize = 13f
            gravity = Gravity.CENTER
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            backgroundTintList = null
            setBackgroundResource(R.drawable.tv_button_bg)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_focus))
            setPadding((7 * dp).toInt(), 0, (7 * dp).toInt(), 0)
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                (34 * dp).toInt()
            ).apply { marginEnd = (3 * dp).toInt() }
            setOnClickListener { showOpenUrlDialog(defaultNewTab = true) }
        }
        TooltipCompat.setTooltipText(btnQuickNew, "Открыть новую вкладку или ввести URL")
        tbTabsStrip.addView(btnQuickNew)
        if (allIds.size >= 4) {
            val btnCloseAll = Button(this).apply {
                text = "×Все"
                contentDescription = "Закрыть все дополнительные вкладки"
                isAllCaps = false
                textSize = 11f
                gravity = Gravity.CENTER
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                backgroundTintList = null
                setBackgroundResource(R.drawable.tv_button_bg)
                setTextColor(0xFFFCA5A5.toInt())
                setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    (34 * dp).toInt()
                ).apply { marginEnd = (3 * dp).toInt() }
                setOnClickListener { closeAllExtraTabs() }
            }
            TooltipCompat.setTooltipText(btnCloseAll, "Закрыть все дополнительные вкладки")
            tbTabsStrip.addView(btnCloseAll)
        }
        tbTabsStrip.post {
            tbTabsStrip.requestLayout()
            topToolbar.requestLayout()
        }
    }

    private fun closeTabById(tabId: String) {
        if (tabId == "youtube" || tabId == "native_yt" || tabId == "leanback_yt") return
        selectedTabIdsForAi -= tabId
        val wasActive = (activePaneId == tabId)
        val closedCustom = browserTabs.closeTab(tabId)
        val closedAi = if (!closedCustom) webAiPool.closeProvider(tabId) else false
        if (!closedCustom && !closedAi) return
        splitPaneOrder.remove(tabId)
        if (wasActive || activePaneId == tabId) {
            val fallback = browserTabs.listTabs().lastOrNull()?.id
                ?: webAiPool.loadedProviderIds().lastOrNull()
            activePaneId = fallback ?: "youtube"
        }
        applyWorkspaceLayout()
        applyNavModeUi()
        updateMenuLabels()
        if (tabsOverlay.visibility == View.VISIBLE) {
            refreshTabsHubUi()
        }
    }

    private fun closeAllExtraTabs() {
        val customIds = browserTabs.listTabs().map { it.id }
        customIds.forEach {
            selectedTabIdsForAi -= it
            browserTabs.closeTab(it)
            splitPaneOrder.remove(it)
        }
        val aiIds = webAiPool.loadedProviderIds().toList()
        aiIds.forEach {
            webAiPool.closeProvider(it)
            splitPaneOrder.remove(it)
        }
        activePaneId = "youtube"
        splitPaneCount = 1
        applyWorkspaceLayout()
        applyNavModeUi()
        updateMenuLabels()
        toast("Закрыты все дополнительные вкладки")
    }

    private fun isMainYouTubeVisible(): Boolean {
        return activePaneId == "youtube" || visibleSplitPaneIds().contains("youtube")
    }

    private fun switchToTvLeanbackActivity() {
        runCatching { CookieManager.getInstance().flush() }
        switchingMode = true
        prefs.phoneMode = false
        startActivity(Intent(this, TvMainActivity::class.java).apply {
            putExtra("force_tv_mode", true)
        })
        finish()
    }

    private fun switchToLeanbackYouTube() {
        if (isNativePlayerVisible()) closeNativePlayer(suppressCurrent = false)
        activePaneId = "leanback_yt"
        ensurePaneInSplitOrder("leanback_yt")
        applyWorkspaceLayout()
        leanbackYoutube.showAndEnsureLoaded()
        applyNavModeUi()
        updateMenuLabels()
        mainHandler.post { leanbackYoutube.focusDefault() }
    }

    private fun showLeanbackCardActionModal(item: YouTubeFeedParser.NativeVideoItem) {
        val subtitle = listOf(item.channelName, item.metaText, item.durationText)
            .filter { it.isNotBlank() }
            .joinToString(" • ")
            .ifBlank { item.watchUrl }
        showTvChoiceModal(
            title = item.title.ifBlank { "Видео YouTube" },
            subtitle = subtitle,
            options = listOf(
                "▶ Смотреть видео" to {
                    closeTvModal()
                    leanbackYoutube.openVideo(item)
                },
                "✨ Суть (краткое резюме)" to {
                    closeTvModal()
                    summarizeVideoByIdFromFeed(item.videoId, item.title, item.watchUrl, preset = "tldr")
                },
                "📖 Суть подробнее" to {
                    closeTvModal()
                    summarizeVideoByIdFromFeed(item.videoId, item.title, item.watchUrl, preset = "detailed")
                },
                "📚 Суть полностью + транскрипт" to {
                    closeTvModal()
                    summarizeVideoByIdFromFeed(item.videoId, item.title, item.watchUrl, preset = "full")
                },
                "⭐ Сохранить в Избранное" to {
                    prefs.addBookmark(item.title, item.watchUrl)
                    closeTvModal()
                    toast("Сохранено в Избранное")
                }
            )
        )
    }

    private fun switchToNativeYouTube() {
        if (isNativePlayerVisible()) closeNativePlayer(suppressCurrent = false)
        activePaneId = "native_yt"
        ensurePaneInSplitOrder("native_yt")
        applyWorkspaceLayout()
        nativeYoutube.showAndEnsureLoaded()
        applyNavModeUi()
        updateMenuLabels()
    }

    private fun switchToYouTube() {
        activePaneId = "youtube"
        ensurePaneInSplitOrder("youtube")
        if (youtubeWebView.url.isNullOrBlank()) {
            youtubeWebView.loadUrl(YOUTUBE_HOME)
        }
        applyWorkspaceLayout()
        youtubeWebView.requestFocus()
        applyNavModeUi()
        updateMenuLabels()
    }

    private fun switchToProviderTab(provider: WebAiProvider) {
        if (provider.isApi) {
            showAiProviderDialog()
            return
        }
        if (isNativePlayerVisible()) closeNativePlayer(suppressCurrent = false)
        webAiPool.showProviderTab(provider)
        activePaneId = provider.id
        ensurePaneInSplitOrder(provider.id)
        applyWorkspaceLayout()
        webAiPool.getWebView(provider.id)?.requestFocus()
        applyToolbarUi()
        applyNavModeUi()
        updateMenuLabels()
        if (provider.id == "deepseek") {
            ensureTunXboxBypassForHosts(SearchUrlResolver.AI_DIRECT_HOSTS, explicit = false, ruleName = "TubePilot DeepSeek Direct")
        }
    }

    private fun openNewBrowserTabInternal(url: String, directBypass: Boolean? = null, skipAsyncBypass: Boolean = false): BrowserTabManager.CustomTab {
        val effectiveBypass = directBypass ?: SearchUrlResolver.isRussianDomain(url)
        val ua = resolveYouTubeUserAgent().let { if (it == SMART_TV_UA) DESKTOP_CHROME_UA else it }
        val tab = browserTabs.openNewTab(url, ua, isMobile = (ua == MOBILE_ANDROID_UA), directBypass = effectiveBypass)
        attachPaneTouchHook(tab.webView, tab.id)
        if (effectiveBypass && !skipAsyncBypass) {
            ensureTunXboxBypassForUrl(url, explicit = (directBypass == true))
        }
        return tab
    }

    private fun openNewBrowserTab(url: String, directBypass: Boolean? = null, skipAsyncBypass: Boolean = false): BrowserTabManager.CustomTab {
        if (isNativePlayerVisible()) closeNativePlayer(suppressCurrent = false)
        val tab = openNewBrowserTabInternal(url, directBypass, skipAsyncBypass)
        activePaneId = tab.id
        ensurePaneInSplitOrder(tab.id)
        applyWorkspaceLayout()
        tab.webView.requestFocus()
        applyNavModeUi()
        updateMenuLabels()
        return tab
    }

    private fun ensureTunXboxBypassForUrl(url: String, explicit: Boolean = false) {
        val host = SearchUrlResolver.registrableDirectHost(url)
        ensureTunXboxBypassForHosts(
            hosts = if (host.isNotBlank()) listOf(host) else emptyList(),
            explicit = explicit
        )
    }

    private fun ensureTunXboxBypassForHosts(
        hosts: List<String>,
        explicit: Boolean = false,
        ruleName: String? = null
    ) {
        val label = hosts.firstOrNull().orEmpty()
        lifecycleScope.launch {
            val res = applyTunXboxBypassSync(
                action = if (hosts.isNotEmpty()) "add" else "list",
                domains = hosts,
                enableRu = true,
                ruleName = ruleName
            )
            if (explicit) {
                val ok = res.optBoolean("ok", false)
                val fallback = res.optString("fallback", "")
                val allRu = hosts.isNotEmpty() && hosts.all { SearchUrlResolver.isRussianDomain(it) }
                val msg = when {
                    !ok -> "⚠️ TunXBox не ответил (откройте TunXBox / проверьте :8766): ${res.optString("error")}"
                    fallback == "ru_protection_only" && !allRu ->
                        "⚠️ TunXBox не поддерживает direct_domains — ${label.ifBlank { "сайт" }} остаётся через VPN"
                    fallback == "ru_protection_only" -> "🛡 TunXBox: Защита РФ активна (.ru мимо VPN)"
                    label.isNotBlank() -> "🌐 $label направлен мимо VPN через TunXBox"
                    else -> "🌐 Прямой доступ мимо VPN включён в TunXBox"
                }
                toast(msg)
            }
        }
    }

    private suspend fun applyTunXboxBypassSync(
        action: String,
        domains: List<String> = emptyList(),
        enableRu: Boolean? = null,
        reload: Boolean = true,
        ruleName: String? = null
    ): JSONObject {
        val baseUrl = prefs.tunXboxBaseUrl
        val token = prefs.tunXboxToken
        val normalized = domains.mapNotNull { raw ->
            val clean = SearchUrlResolver.registrableDirectHost(raw)
            clean.takeIf { it.isNotBlank() }
        }.distinct()
        val nowMs = System.currentTimeMillis()
        val ruRecentlyConfirmed = (nowMs - confirmedRuProtectionAtMs) in 0L..180_000L
        if (action == "add" && ruRecentlyConfirmed && normalized.isNotEmpty() &&
            normalized.all { confirmedDirectHosts.contains(it) || SearchUrlResolver.isRussianDomain(it) }
        ) {
            return JSONObject()
                .put("ok", true)
                .put("cached", true)
                .put("ruProtection", true)
                .put("domains", org.json.JSONArray(normalized))
        }
        val res = if (action == "enable_ru") {
            tunXboxClient.configureRuProtection(baseUrl, token, enabled = true, reload = reload)
        } else {
            tunXboxClient.configureDirectDomains(
                baseUrl = baseUrl,
                token = token,
                action = action,
                domains = normalized,
                enableRuProtection = enableRu,
                reload = reload,
                packages = if (!ruleName.isNullOrBlank()) listOf(BuildConfig.APPLICATION_ID) else emptyList(),
                ruleName = ruleName
            )
        }
        return res.fold(
            onSuccess = { obj ->
                val ruOn = obj.optBoolean("ruProtection", true)
                val fallbackOnly = obj.optString("fallback") == "ru_protection_only"
                if (ruOn) confirmedRuProtectionAtMs = System.currentTimeMillis()
                if (action == "add" || action == "set") {
                    if (fallbackOnly) {
                        normalized.forEach { host ->
                            if (SearchUrlResolver.isRussianDomain(host)) {
                                confirmedDirectHosts.add(host)
                            } else {
                                confirmedDirectHosts.remove(host)
                            }
                        }
                        withContext(Dispatchers.Main) {
                            if (::browserTabs.isInitialized) {
                                browserTabs.listTabs().forEach { tab ->
                                    val th = SearchUrlResolver.registrableDirectHost(tab.url)
                                    if (th in normalized && !SearchUrlResolver.isRussianDomain(tab.url)) {
                                        browserTabs.setTabDirectBypass(tab.id, false)
                                    }
                                }
                            }
                            refreshAddressBarUi()
                        }
                    } else {
                        confirmedDirectHosts.addAll(normalized)
                        withContext(Dispatchers.Main) { refreshAddressBarUi() }
                    }
                }
                if (action == "remove" || action == "clear") {
                    if (action == "clear") confirmedDirectHosts.clear() else confirmedDirectHosts.removeAll(normalized.toSet())
                    withContext(Dispatchers.Main) { refreshAddressBarUi() }
                }
                val count = if (fallbackOnly) 0 else obj.optInt("count", obj.optJSONArray("domains")?.length() ?: 0)
                lastTunXboxSummary = if (fallbackOnly) {
                    "TunXBox: РФ=${if (ruOn) "прямо" else "выкл"} • нет direct_domains (нужно обновление TunXBox)"
                } else {
                    "TunXBox: РФ=${if (ruOn) "прямо" else "выкл"} • Direct правил: $count"
                }
                TelemetryLogBuffer.record(
                    "VPN",
                    "Direct bypass ($action): domains=$normalized ok=true fallback=$fallbackOnly"
                )
                obj
            },
            onFailure = { err ->
                val msg = err.message ?: "TunXBox error"
                if (action == "add" || action == "set") {
                    normalized.forEach { host ->
                        if (!SearchUrlResolver.isRussianDomain(host)) confirmedDirectHosts.remove(host)
                    }
                    withContext(Dispatchers.Main) {
                        if (::browserTabs.isInitialized) {
                            browserTabs.listTabs().forEach { tab ->
                                val th = SearchUrlResolver.registrableDirectHost(tab.url)
                                if (th in normalized && !SearchUrlResolver.isRussianDomain(tab.url)) {
                                    browserTabs.setTabDirectBypass(tab.id, false)
                                }
                            }
                        }
                        refreshAddressBarUi()
                    }
                }
                TelemetryLogBuffer.record("VPN", "Direct bypass ($action) failed: $msg", isError = true)
                JSONObject().put("ok", false).put("error", msg)
            }
        )
    }

    private fun switchToCustomTab(tabId: String) {
        if (isNativePlayerVisible()) closeNativePlayer(suppressCurrent = false)
        val target = browserTabs.getTab(tabId)
        if (target == null) {
            switchToYouTube()
            return
        }
        activePaneId = tabId
        ensurePaneInSplitOrder(tabId)
        applyWorkspaceLayout()
        target.webView.requestFocus()
        applyNavModeUi()
        updateMenuLabels()
    }

    private fun returnToYouTubeHome() {
        if (isNativePlayerVisible()) closeNativePlayer(suppressCurrent = false)
        suppressedNativeVideoId = ""
        activePaneId = "youtube"
        ensurePaneInSplitOrder("youtube")
        if (prefs.uaProfile == UaProfile.SMART_TV) {
            prefs.uaProfile = UaProfile.AUTO
        }
        applyYouTubeWebSettingsUa()
        youtubeWebView.loadUrl(YOUTUBE_HOME)
        applyWorkspaceLayout()
        youtubeWebView.requestFocus()
        applyNavModeUi()
        updateMenuLabels()
    }

    private fun openTvMode() {
        if (isNativePlayerVisible()) closeNativePlayer(suppressCurrent = false)
        activePaneId = "youtube"
        splitPaneCount = 1
        youtubeWebView.settings.userAgentString = SMART_TV_UA
        youtubeWebView.loadUrl(YOUTUBE_TV_URL)
        TelemetryLogBuffer.record("AUTH", "Opened youtube.com/tv mode via top bar / menu")
        applyWorkspaceLayout()
        applyNavModeUi()
        updateMenuLabels()
        youtubeWebView.requestFocus()
    }

    private fun openTabsHub() {
        cursorOverlay.cursorEnabled = false
        if (tabsOverlay.visibility != View.VISIBLE) {
            tabsReturnFocusView = if (tvMenuOverlay.visibility == View.VISIBLE) {
                menuReturnFocusView
            } else {
                window?.decorView?.findFocus() ?: currentFocus
            }
        }
        closeTvMenu()
        refreshTabsHubUi()
        tabsOverlay.visibility = View.VISIBLE
        syncOverlayFocusContainment()
        applyBadgeUi()
        findViewById<Button>(R.id.btnTabsGoogle).requestFocus()
    }

    private fun closeTabsHub() {
        if (tabsOverlay.visibility != View.VISIBLE) return
        tabsOverlay.visibility = View.GONE
        syncOverlayFocusContainment()
        applyToolbarUi()
        applyToolbarTooltips()
        applyNavModeUi()
        val prev = tabsReturnFocusView
        tabsReturnFocusView = null
        restoreFocusTarget(prev, activeWebView())
    }

    private fun refreshTabsHubUi() {
        val dm = resources.displayMetrics
        val gapPx = (6 * dm.density).toInt()
        val padPx = (10 * dm.density).toInt()

        val customList = browserTabs.listTabs()
        val validIds = buildSet {
            add("youtube")
            customList.forEach { add(it.id) }
        }
        selectedTabIdsForAi.retainAll(validIds)

        tabsCustomContainer.removeAllViews()
        tabsCustomHeader.visibility = if (customList.isEmpty()) View.GONE else View.VISIBLE
        btnTabsSendSelectedToAi.visibility = if (customList.isNotEmpty() || !isMainYouTubeVisible()) View.VISIBLE else View.GONE

        fun updateSendSelectedButtonLabel() {
            val n = selectedTabIdsForAi.size
            btnTabsSendSelectedToAi.text = if (n > 0) {
                "✨ Передать в ИИ (выбрано: $n)"
            } else {
                "✨ Передать открытые вкладки в ИИ"
            }
        }
        updateSendSelectedButtonLabel()

        if (customList.isNotEmpty()) {
            val ytRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = gapPx }
            }
            val cbYt = CheckBox(this).apply {
                isChecked = selectedTabIdsForAi.contains("youtube")
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedTabIdsForAi += "youtube" else selectedTabIdsForAi -= "youtube"
                    updateSendSelectedButtonLabel()
                }
            }
            val btnYtRow = Button(this).apply {
                val ytTitle = youtubeWebView.title?.take(30)?.ifBlank { "YouTube" } ?: "YouTube"
                text = (if (isMainYouTubeVisible()) "● " else "") + "YouTube: $ytTitle"
                isAllCaps = false
                textSize = 13f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isMainYouTubeVisible()) R.color.tv_focus else R.color.tv_text_primary
                    )
                )
                setBackgroundResource(R.drawable.tv_button_bg)
                isFocusable = true
                setPadding(padPx, padPx, padPx, padPx)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    closeTabsHub()
                    switchToYouTube()
                }
            }
            ytRow.addView(cbYt)
            ytRow.addView(btnYtRow)
            tabsCustomContainer.addView(ytRow)
        }

        customList.forEach { tab ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = gapPx }
            }
            val cbTab = CheckBox(this).apply {
                isChecked = selectedTabIdsForAi.contains(tab.id)
                setBackgroundResource(R.drawable.tv_button_bg)
                setPadding(padPx, padPx, padPx, padPx)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = gapPx }
                CompoundButtonCompat.setButtonTintList(
                    this,
                    ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(
                            ContextCompat.getColor(this@MainActivity, R.color.tv_focus),
                            ContextCompat.getColor(this@MainActivity, R.color.tv_accent),
                            ContextCompat.getColor(this@MainActivity, R.color.tv_text_secondary)
                        )
                    )
                )
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedTabIdsForAi += tab.id else selectedTabIdsForAi -= tab.id
                    updateSendSelectedButtonLabel()
                }
            }
            val isCurrent = browserTabs.visibleTabId == tab.id
            val btnOpen = Button(this).apply {
                val bypassPrefix = if (tab.directBypass) "🌐 " else ""
                text = (if (isCurrent) "● " else "") + bypassPrefix + tab.title.take(32)
                isAllCaps = false
                textSize = 13f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isCurrent) R.color.tv_focus else R.color.tv_text_primary
                    )
                )
                setBackgroundResource(R.drawable.tv_button_bg)
                isFocusable = true
                setPadding(padPx, padPx, padPx, padPx)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = gapPx
                }
                setOnClickListener {
                    closeTabsHub()
                    switchToCustomTab(tab.id)
                }
            }
            val btnToggleDirect = Button(this).apply {
                text = if (tab.directBypass) "🌐" else "🛡"
                contentDescription = if (tab.directBypass) "Идёт мимо VPN (нажмите для сброса)" else "Открыть мимо VPN напрямую"
                textSize = 13f
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (tab.directBypass) R.color.tv_focus else R.color.tv_text_secondary
                    )
                )
                setBackgroundResource(R.drawable.tv_button_bg)
                isFocusable = true
                minWidth = 0
                minimumWidth = 0
                setPadding(padPx, padPx, padPx, padPx)
                layoutParams = LinearLayout.LayoutParams(
                    (46 * dm.density).toInt(),
                    ViewGroup.LayoutParams.MATCH_PARENT
                ).apply { marginEnd = gapPx }
                setOnClickListener {
                    val next = !tab.directBypass
                    browserTabs.setTabDirectBypass(tab.id, next)
                    val host = SearchUrlResolver.registrableDirectHost(tab.url)
                    lifecycleScope.launch {
                        val res = applyTunXboxBypassSync(
                            action = if (next) "add" else "remove",
                            domains = if (host.isNotBlank()) listOf(host) else emptyList(),
                            enableRu = if (next) true else null
                        )
                        toast(
                            if (res.optBoolean("ok", false)) {
                                if (next) "🌐 $host → мимо VPN (обновляю)" else "🔒 $host → по правилам VPN"
                            } else {
                                "⚠️ TunXBox: ${res.optString("error")}"
                            }
                        )
                        tab.webView.reload()
                    }
                    refreshTabsHubUi()
                }
            }
            val btnClose = Button(this).apply {
                text = "✕"
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
                setBackgroundResource(R.drawable.tv_button_bg)
                isFocusable = true
                minWidth = 0
                minimumWidth = 0
                setPadding(padPx, padPx, padPx, padPx)
                layoutParams = LinearLayout.LayoutParams(
                    (46 * dm.density).toInt(),
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setOnClickListener {
                    selectedTabIdsForAi -= tab.id
                    val wasVisible = (browserTabs.visibleTabId == tab.id)
                    browserTabs.closeTab(tab.id)
                    if (wasVisible) {
                        val fallback = browserTabs.listTabs().lastOrNull()
                        if (fallback != null) {
                            switchToCustomTab(fallback.id)
                        } else {
                            switchToYouTube()
                        }
                    }
                    refreshTabsHubUi()
                }
            }
            row.addView(cbTab)
            row.addView(btnOpen)
            row.addView(btnToggleDirect)
            row.addView(btnClose)
            tabsCustomContainer.addView(row)
        }

        val loadedAi = webAiPool.loadedProviderIds()
        tabsAiContainer.removeAllViews()
        WebAiProviderRegistry.webProviders().forEach { provider ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = gapPx }
            }
            val isVisible = webAiPool.visibleProviderId == provider.id
            val isDefault = prefs.selectedProviderId == provider.id
            val memTag = if (loadedAi.contains(provider.id)) " [в памяти]" else ""
            val btnOpenAi = Button(this).apply {
                text = (if (isVisible) "● " else "") + provider.name + memTag
                isAllCaps = false
                textSize = 13f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isVisible) R.color.tv_focus else R.color.tv_text_primary
                    )
                )
                setBackgroundResource(R.drawable.tv_button_bg)
                isFocusable = true
                setPadding(padPx, padPx, padPx, padPx)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = gapPx
                }
                setOnClickListener {
                    closeTabsHub()
                    switchToProviderTab(provider)
                }
            }
            val btnStar = Button(this).apply {
                text = if (isDefault) "★" else "☆"
                textSize = 15f
                setTextColor(
                    ContextCompat.getColor(
                        this@MainActivity,
                        if (isDefault) R.color.tv_focus else R.color.tv_text_secondary
                    )
                )
                setBackgroundResource(R.drawable.tv_button_bg)
                isFocusable = true
                minWidth = 0
                minimumWidth = 0
                setPadding(padPx, padPx, padPx, padPx)
                layoutParams = LinearLayout.LayoutParams(
                    (46 * dm.density).toInt(),
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setOnClickListener {
                    prefs.selectedProviderId = provider.id
                    updateMenuLabels()
                    refreshMenuStatus()
                    refreshTabsHubUi()
                    toast("ИИ для саммари: ${provider.name}")
                }
            }
            row.addView(btnOpenAi)
            row.addView(btnStar)
            tabsAiContainer.addView(row)
        }
    }

    private fun applyToolbarUi() {
        val inFull = customView != null || isNativePlayerVisible() || isNativeYtFullscreen() || isLeanbackYtFullscreen()
        val visible = prefs.showTopToolbar && !inFull
        topToolbar.visibility = if (visible) View.VISIBLE else View.GONE
        addressBar.visibility = if (visible) View.VISIBLE else View.GONE
        hudPill.visibility = if (!visible && !inFull) View.VISIBLE else View.GONE
        if (::leanbackYoutube.isInitialized) {
            leanbackYoutube.setTopToolbarVisible(visible)
        }
        if (::nativeYoutube.isInitialized) {
            nativeYoutube.setTopToolbarVisible(visible)
        }
        refreshAddressBarUi()
        if (::tbLeanbackYt.isInitialized) {
            val isLbActive = (activePaneId == "leanback_yt")
            tbLeanbackYt.text = if (isLbActive) "📺 LB✓" else "📺 LB ТВ"
            tbLeanbackYt.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (isLbActive) R.color.tv_focus else R.color.tv_focus
                )
            )
        }
        if (::tbNativeYt.isInitialized) {
            val isNativeActive = (activePaneId == "native_yt")
            tbNativeYt.text = if (isNativeActive) "⚡ Нат.✓" else "⚡ Нат."
            tbNativeYt.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (isNativeActive) R.color.tv_focus else R.color.tv_text_primary
                )
            )
        }
        val totalExtraTabs = browserTabs.count() + webAiPool.loadedProviderIds().size
        tbAiTab.text = when {
            (activePaneId == "youtube" || activePaneId == "native_yt" || activePaneId == "leanback_yt") && totalExtraTabs > 0 -> "🗂 $totalExtraTabs"
            browserTabs.getTab(activePaneId) != null -> "🗂 ${browserTabs.count()}"
            activePaneId != "youtube" && activePaneId != "native_yt" && activePaneId != "leanback_yt" -> "🗂 ИИ"
            totalExtraTabs > 0 -> "🗂 $totalExtraTabs"
            else -> "🗂"
        }
        refreshTopBarTabStrip()
        applyBadgeUi()
        updateTvModeBarForUrl(youtubeWebView.url.orEmpty())
    }

    private fun applyToolbarTooltips() {
        TooltipCompat.setTooltipText(findViewById(R.id.tbBack), "Назад по истории страницы")
        TooltipCompat.setTooltipText(findViewById(R.id.tbHome), "Главная YouTube / вернуться на YouTube")
        TooltipCompat.setTooltipText(findViewById(R.id.tbReload), "Обновить текущую страницу")
        TooltipCompat.setTooltipText(findViewById(R.id.tbSearch), "Поиск или ввод URL / адреса сайта")
        TooltipCompat.setTooltipText(findViewById(R.id.tbBookmark), "Сохранить страницу в избранное")
        TooltipCompat.setTooltipText(findViewById(R.id.tbTranscript), "Транскрипт видео / текст страницы")
        TooltipCompat.setTooltipText(findViewById(R.id.tbComments), "Описание и комментарии под видео")
        TooltipCompat.setTooltipText(findViewById(R.id.tbTtsDub), "Живая озвучка субтитров и текста (TTS)")
        TooltipCompat.setTooltipText(findViewById(R.id.tbSummarize), "Резюме видео или страницы через ИИ")
        TooltipCompat.setTooltipText(findViewById(R.id.tbAiTab), "Менеджер вкладок и веб-ИИ")
        TooltipCompat.setTooltipText(findViewById(R.id.tbSplitMode), "Открыть 2 / 3 / 4 вкладки рядом (Split)")
        TooltipCompat.setTooltipText(tbCursorMode, "Режим 🖱 мыши: стрелки — курсор, удержание OK — 🖐 захват")
        TooltipCompat.setTooltipText(tbCursorDrag, "🖐 Захват и перетаскивание курсором (для ползунков)")
        TooltipCompat.setTooltipText(tbPageZoom, "Переключить масштаб страницы (76% — вместить на экран ТВ / 100%)")
        TooltipCompat.setTooltipText(findViewById(R.id.tbTvCode), "Код входа в YouTube TV (yt.be/activate)")
        TooltipCompat.setTooltipText(findViewById(R.id.tbNativePlayer), "Аппаратный Media3 плеер (0 потерь кадров)")
        TooltipCompat.setTooltipText(findViewById(R.id.tbLeanbackYt), "📺 Leanback ТВ — крупный интерфейс Android TV (без багов фокуса)")
        TooltipCompat.setTooltipText(findViewById(R.id.tbNativeYt), "⚡ Нативный YouTube (Kotlin-интерфейс + история и плейлисты с поиском)")
        TooltipCompat.setTooltipText(findViewById(R.id.tbToggleUa), "Переключить вид: ПК / Мобильный / Авто")
        TooltipCompat.setTooltipText(findViewById(R.id.tbExitTvMode), "Переключить обычный YouTube / ТВ-режим")
        TooltipCompat.setTooltipText(findViewById(R.id.tbHideBar), "Свернуть верхнюю панель")
        TooltipCompat.setTooltipText(findViewById(R.id.tbMenu), "Меню, настройки и справка")
        TooltipCompat.setTooltipText(tvAddressUrl, "Тап — изменить/ввести URL • Удержание — скопировать")
        TooltipCompat.setTooltipText(btnIpBadge, "Страна IP и маршрут (VPN / напрямую) — тап для деталей")
    }

    private fun isCurrentTabDirectBypass(url: String): Boolean {
        val host = SearchUrlResolver.registrableDirectHost(url)
        if (SearchUrlResolver.isRussianDomain(url)) {
            val tab = if (::browserTabs.isInitialized) browserTabs.getTab(activePaneId) else null
            return tab?.directBypass ?: true
        }
        return host.isNotBlank() && host in confirmedDirectHosts
    }

    private fun refreshAddressBarUi() {
        if (!::addressBar.isInitialized || !::tvAddressUrl.isInitialized || !::btnIpBadge.isInitialized) return
        val curUrl = when {
            activePaneId == "leanback_yt" && ::leanbackYoutube.isInitialized -> {
                val watchVid = if (leanbackYoutube.isWatchOpen()) leanbackYoutube.webPlayer.activeVideoId else ""
                if (watchVid.isNotBlank()) "https://www.youtube.com/watch?v=$watchVid" else "leanback://youtube/${leanbackYoutube.currentTab.name.lowercase()}"
            }
            activePaneId == "native_yt" && ::nativeYoutube.isInitialized -> {
                val watchVid = if (nativeYoutube.isWatchOpen()) nativeYoutube.webPlayer.activeVideoId else ""
                if (watchVid.isNotBlank()) "https://www.youtube.com/watch?v=$watchVid" else "native://youtube/${nativeYoutube.currentTab.name.lowercase()}"
            }
            !::youtubeWebView.isInitialized -> ""
            !::browserTabs.isInitialized || !::webAiPool.isInitialized -> youtubeWebView.url.orEmpty()
            else -> activeWebView().url.orEmpty().ifBlank {
                browserTabs.getTab(activePaneId)?.url.orEmpty()
            }
        }
        val curTab = if (::browserTabs.isInitialized) browserTabs.getTab(activePaneId) else null
        val curAntiBot = curTab != null && SearchUrlResolver.isAntiBotTitle(curTab.title)
        val direct = isCurrentTabDirectBypass(curUrl)
        val prefix = if (direct) "🏠 " else "🔒 "
        tvAddressUrl.text = if (curUrl.isNotBlank()) prefix + curUrl else "${prefix}about:blank"
        val ruKnownOn = confirmedRuProtectionAtMs > 0L || lastTunXboxSummary.contains("РФ=прямо")
        btnIpBadge.text = IpInfoHelper.formatCompactBadge(
            snapshot = IpInfoHelper.cached,
            isDirectBypass = direct,
            ruProtectionKnownOn = ruKnownOn,
            fetchError = lastIpFetchError,
            antiBotWarning = curAntiBot,
            verificationAligned = verificationDirectAligned
        )
        btnIpBadge.setTextColor(
            when {
                direct && curAntiBot && !verificationDirectAligned -> 0xFFFBBF24.toInt()
                direct -> 0xFF86EFAC.toInt()
                else -> ContextCompat.getColor(this, R.color.tv_focus)
            }
        )
    }

    private fun refreshIpInfoAsync(force: Boolean = false) {
        if (ipRefreshRunning) return
        ipRefreshRunning = true
        lifecycleScope.launch(Dispatchers.IO) {
            val res = IpInfoHelper.fetchFresh(force = force)
            withContext(Dispatchers.Main) {
                ipRefreshRunning = false
                res.fold(
                    onSuccess = { lastIpFetchError = null },
                    onFailure = { err -> lastIpFetchError = err.message ?: "unavailable" }
                )
                refreshAddressBarUi()
            }
        }
    }

    private fun showIpRouteInfoDialog() {
        val curUrl = activeWebView().url.orEmpty()
        val tab = browserTabs.getTab(activePaneId)
        val direct = isCurrentTabDirectBypass(curUrl)
        val antiBot = tab != null && SearchUrlResolver.isAntiBotTitle(tab.title)
        val snap = IpInfoHelper.cached
        val subtitle = buildString {
            appendLine("Текущий адрес:")
            appendLine(curUrl.ifBlank { "(пусто)" })
            appendLine()
            appendLine("Маршрут вкладки: ${if (direct) "🏠 Напрямую мимо VPN (bypass)" else "🔒 Через VPN / прокси"}")
            appendLine("Виджеты проверки (geetest/hcaptcha): ${if (verificationDirectAligned) "🏠 напрямую (только TubePilot)" else "🔒 по правилам VPN"}")
            if (snap != null) {
                appendLine("Внешний IP (VPN/по умолч.): ${snap.flagEmoji} ${snap.countryName} (${snap.countryCode}) • ${snap.ip}")
                if (snap.city.isNotBlank() || snap.isp.isNotBlank()) {
                    appendLine("Город / провайдер: ${listOf(snap.city, snap.isp).filter { it.isNotBlank() }.joinToString(" • ")}")
                }
                appendLine("Источник: ${snap.source}")
            } else {
                appendLine("Внешний IP: недоступен (${lastIpFetchError ?: "ещё загружается"})")
            }
            appendLine(lastTunXboxSummary)
            val advice = SearchUrlResolver.buildRouteAdvice(
                url = curUrl,
                directBypass = direct,
                antiBot = antiBot,
                verificationAligned = verificationDirectAligned
            )
            if (advice.isNotBlank()) {
                appendLine()
                append(advice)
            }
        }
        val options = mutableListOf<Pair<String, () -> Unit>>()
        if (direct || verificationDirectAligned) {
            val alignNext = !verificationDirectAligned
            val alignLabel = if (alignNext) {
                "🛠 Выровнять IP проверок (geetest/hcaptcha → прямо)"
            } else {
                "🔄 Вернуть geetest/hcaptcha в VPN"
            }
            options += alignLabel to {
                closeTvModal()
                lifecycleScope.launch {
                    val res = tunXboxClient.configureVerificationAlignment(
                        baseUrl = prefs.tunXboxBaseUrl,
                        token = prefs.tunXboxToken,
                        alignDirect = alignNext
                    )
                    res.fold(
                        onSuccess = { obj ->
                            val fallback = obj.optString("fallback", "")
                            if (fallback == "ru_protection_only") {
                                TelemetryLogBuffer.record("VPN", "Verification align skipped: TunXBox lacks direct_domains API", isError = true)
                                toast("⚠️ Обновите TunXBox для точечного правила geetest/hcaptcha (Защита РФ включена)")
                            } else {
                                verificationDirectAligned = alignNext
                                if (alignNext) antiBotToastShownHosts.clear()
                                TelemetryLogBuffer.record("VPN", "Verification align=$alignNext ok=true rule=${obj.optString("ruleName")}")
                                toast(
                                    if (alignNext) "✓ geetest/hcaptcha → напрямую для TubePilot"
                                    else "🔄 geetest/hcaptcha возвращены в VPN"
                                )
                            }
                            refreshAddressBarUi()
                        },
                        onFailure = { err ->
                            TelemetryLogBuffer.record("VPN", "Verification align=$alignNext failed: ${err.message}", isError = true)
                            toast("⚠️ TunXBox: ${err.message}")
                        }
                    )
                }
            }
        }
        if (curUrl.contains("deepseek.com", ignoreCase = true)) {
            options += "🌐 Направить DeepSeek + hCaptcha мимо VPN (TunXBox)" to {
                closeTvModal()
                lifecycleScope.launch {
                    val res = tunXboxClient.configureDirectDomains(
                        baseUrl = prefs.tunXboxBaseUrl,
                        token = prefs.tunXboxToken,
                        action = "add",
                        domains = listOf("deepseek.com", "hcaptcha.com"),
                        enableRuProtection = true,
                        packages = listOf(BuildConfig.APPLICATION_ID),
                        ruleName = "TubePilot DeepSeek Direct"
                    )
                    res.fold(
                        onSuccess = {
                            toast("✓ DeepSeek + hCaptcha направлены мимо VPN в TunXBox")
                            activeWebView().reload()
                        },
                        onFailure = { err ->
                            toast("⚠️ TunXBox (${prefs.tunXboxBaseUrl}): включите Remote Control / :8766 на приставке (${err.message})")
                        }
                    )
                }
            }
        }
        options += "🔄 Обновить IP и страну" to {
            refreshIpInfoAsync(force = true)
            toast("Обновляю внешний IP…")
            closeTvModal()
        }
        if (curUrl.isNotBlank()) {
            options += "📋 Скопировать полный URL" to {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("TubePilot URL", curUrl))
                toast("📋 URL скопирован")
                closeTvModal()
            }
        }
        if (tab != null) {
            val next = !tab.directBypass
            options += (if (next) "🌐 Направить ${SearchUrlResolver.registrableDirectHost(curUrl)} мимо VPN" else "🔒 Убрать обход VPN для вкладки") to {
                closeTvModal()
                browserTabs.setTabDirectBypass(tab.id, next)
                val host = SearchUrlResolver.registrableDirectHost(curUrl)
                lifecycleScope.launch {
                    val res = applyTunXboxBypassSync(
                        action = if (next) "add" else "remove",
                        domains = if (host.isNotBlank()) listOf(host) else emptyList(),
                        enableRu = if (next) true else null
                    )
                    toast(
                        if (res.optBoolean("ok", false)) {
                            if (next) "🌐 $host → мимо VPN (обновляю)" else "🔒 $host → по правилам VPN"
                        } else {
                            "⚠️ TunXBox: ${res.optString("error")}"
                        }
                    )
                    refreshAddressBarUi()
                    tab.webView.reload()
                }
            }
        }
        if (packageManager.getLaunchIntentForPackage("com.tunxbox.app") != null) {
            options += "📡 Открыть TunXBox (разбудить :8766)" to {
                closeTvModal()
                runCatching {
                    packageManager.getLaunchIntentForPackage("com.tunxbox.app")?.let { startActivity(it) }
                }.onFailure {
                    toast("Не удалось открыть TunXBox")
                }
            }
        }
        options += "❓ Подсказки по всем кнопкам" to { showToolbarLegendDialog() }
        options += "Закрыть" to { closeTvModal() }
        showTvChoiceModal(
            title = "🌍 IP, страна и маршрут",
            subtitle = subtitle,
            options = options
        )
    }

    private fun showToolbarLegendDialog() {
        val text = """
            ◀ — Назад по истории текущей вкладки
            🏠 — Главная YouTube / вернуться на вкладку YouTube
            ↻ — Обновить страницу
            🔍 — Поиск или ручной ввод URL / адреса сайта
            ⭐ — Добавить страницу или видео в локальное избранное
            📄 — Транскрипт видео / чтение текста страницы
            💬 — Описание и комментарии под видео
            🗣 — Живая озвучка субтитров и текста (TTS)
            ✨ ИИ — Резюме видео или страницы через ИИ
            🗂 — Менеджер всех вкладок и веб-ИИ
            ⊞ — Разделить экран на 2 / 3 / 4 вкладки рядом
            🖥 / 📱 — Вид YouTube (ПК / Мобильный / Авто)
            📺 ТВ — Режим Smart TV (youtube.com/tv)
            ▲ — Свернуть верхнюю панель и строку адреса
            ☰ — Меню, настройки, О программе, README и Справка
            + — Открыть новую вкладку (поиск или URL)
            × / ×Все — Закрыть вкладку / все доп. вкладки

            Совет: долгое нажатие на любую кнопку показывает всплывающую подсказку.
        """.trimIndent()
        showTvChoiceModal(
            title = "❓ Подсказки по кнопкам",
            subtitle = text,
            options = listOf("Понятно" to { closeTvModal() })
        )
    }

    private fun markTtsUtteranceFinished(utteranceId: String?) {
        if (utteranceId == null) return
        pendingTtsUtteranceIds.remove(utteranceId)
        if (pageReadUtteranceIds.remove(utteranceId) && pageReadUtteranceIds.isEmpty() && isSpeaking) {
            mainHandler.post {
                if (pageReadUtteranceIds.isEmpty()) {
                    isSpeaking = false
                    btnReaderTts.text = "🔊 Озвуч."
                    updateTvModeBarForUrl(activeWebView().url.orEmpty())
                }
            }
        }
    }

    private fun setupTts() {
        tts = TextToSpeech(this, this)
        tts?.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = markTtsUtteranceFinished(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = markTtsUtteranceFinished(utteranceId)
            override fun onError(utteranceId: String?, errorCode: Int) = markTtsUtteranceFinished(utteranceId)
        })
    }

    private fun stopAndClearLiveTts() {
        pendingTtsUtteranceIds.clear()
        pageReadUtteranceIds.clear()
        liveSubLastPosMs = -1L
        tts?.stop()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val ruRes = tts?.setLanguage(Locale("ru", "RU"))
            ttsReady = ruRes != TextToSpeech.LANG_MISSING_DATA && ruRes != TextToSpeech.LANG_NOT_SUPPORTED
            if (!ttsReady) {
                ttsReady = tts?.setLanguage(Locale.getDefault()) == TextToSpeech.LANG_AVAILABLE
            }
            applySelectedTtsVoice()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupYouTubeWebView() {
        // Keep LAYER_TYPE_NONE so Chromium composes hardware video frames directly without HWUI FBO extra copies
        youtubeWebView.setLayerType(View.LAYER_TYPE_NONE, null)
        youtubeWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            mediaPlaybackRequiresUserGesture = false
            textZoom = 100
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            youtubeWebView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
            youtubeWebView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }
        applyYouTubeWebSettingsUa()
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(youtubeWebView, true)
        }
        WebViewNetworkHelper.syncWebViewNetwork(youtubeWebView)
        syncYouTubeThemeCookie()
        youtubeWebView.addJavascriptInterface(YouTubeJsBridge(), "TubePilotNative")

        youtubeWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                if (request.isForMainFrame) {
                    syncUserAgentForUrl(url)
                }
                return !(url.startsWith("http://") || url.startsWith("https://"))
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                val url = request?.url?.toString() ?: return null
                if (AdTrackBlocker.shouldBlockUrl(url)) {
                    AdTrackBlocker.incrementBlocked()
                    val mime = if (AdTrackBlocker.isJavaScriptUrl(url)) "application/javascript" else "text/plain"
                    val origin = request.requestHeaders?.entries
                        ?.firstOrNull { it.key.equals("Origin", ignoreCase = true) }
                        ?.value
                        ?.takeIf { it.isNotBlank() }
                    val headers = if (origin != null) {
                        mapOf(
                            "Access-Control-Allow-Origin" to origin,
                            "Access-Control-Allow-Credentials" to "true",
                            "Vary" to "Origin"
                        )
                    } else {
                        mapOf("Access-Control-Allow-Origin" to "*")
                    }
                    return WebResourceResponse(
                        mime,
                        "utf-8",
                        204,
                        "No Content",
                        headers,
                        java.io.ByteArrayInputStream(ByteArray(0))
                    )
                }
                return null
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val u = url.orEmpty()
                syncUserAgentForUrl(u)
                WebViewNetworkHelper.syncWebViewNetwork(view)
                TelemetryLogBuffer.record("WEB", "Start: $u")
                updateTvModeBarForUrl(u)
                injectTvPerfIfNeeded(view, u)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val current = url.orEmpty()
                WebViewNetworkHelper.syncWebViewNetwork(view)
                TelemetryLogBuffer.record("WEB", "Finish: $current")
                updateTvModeBarForUrl(current)
                injectTvPerfIfNeeded(view, current)
                view?.evaluateJavascript(navJs(), null)
                view?.evaluateJavascript(extractorJs(), null)
                schedulePrefetchIfVideo(current)
                maybeAutoLaunchNativePlayer(current)
                syncLiveSubtitleTtsState()
                syncGoogleAuthPageState(current)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                val current = url.orEmpty()
                updateTvModeBarForUrl(current)
                injectTvPerfIfNeeded(view, current)
                schedulePrefetchIfVideo(current)
                maybeAutoLaunchNativePlayer(current)
                syncLiveSubtitleTtsState()
                syncGoogleAuthPageState(current)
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
            override fun getDefaultVideoPoster(): Bitmap {
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                val req = request ?: return
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in req.resources) {
                    if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                        req.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    } else {
                        pendingWebPermissionRequest?.deny()
                        pendingWebPermissionRequest = req
                        ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.RECORD_AUDIO), 102)
                    }
                } else {
                    req.deny()
                }
            }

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
                applyToolbarUi()
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenContainer.visibility = View.VISIBLE
                youtubeWebView.visibility = View.GONE
                injectTvPerfIfNeeded(youtubeWebView, youtubeWebView.url.orEmpty())
            }

            override fun onHideCustomView() {
                exitVideoFullscreen()
            }
        }
    }

    private fun injectTvPerfIfNeeded(view: WebView?, url: String) {
        if (view == null || !url.contains("youtube.com") || !isTvDevice()) return
        val js = """
            (function(){
              try {
                if (!window.__tpTvPerfPatched) {
                  window.__tpTvPerfPatched = true;
                  if (window.MediaSource && MediaSource.isTypeSupported &&
                      MediaSource.isTypeSupported('video/mp4; codecs="avc1.4d401f"')) {
                    var origMs = MediaSource.isTypeSupported.bind(MediaSource);
                    MediaSource.isTypeSupported = function(t){
                      if (/vp9|vp09|vp8|av01|av1/i.test(t)) return false;
                      return origMs(t);
                    };
                  }
                  if (navigator.mediaCapabilities && navigator.mediaCapabilities.decodingInfo) {
                    var origMc = navigator.mediaCapabilities.decodingInfo.bind(navigator.mediaCapabilities);
                    navigator.mediaCapabilities.decodingInfo = function(cfg){
                      var ct = (cfg && cfg.video && cfg.video.contentType) || '';
                      var fr = (cfg && cfg.video && cfg.video.framerate) ? Number(cfg.video.framerate) : 0;
                      if (/vp9|vp09|vp8|av01|av1/i.test(ct) || fr > 32) {
                        return Promise.resolve({supported:false, smooth:false, powerEfficient:false});
                      }
                      return origMc(cfg);
                    };
                  }
                }
                var syncTvRootClass = function(){
                  try {
                    var isTv = location.pathname.indexOf('/tv') === 0 || !!document.querySelector('ytlr-app');
                    document.documentElement.classList.toggle('__tp_yt_tv', isTv);
                  } catch(_) {}
                };
                syncTvRootClass();
                if (!window.__tpTvClsHashBound) {
                  window.__tpTvClsHashBound = true;
                  window.addEventListener('hashchange', syncTvRootClass);
                }
                var ensureStyle = function(){
                  syncTvRootClass();
                  if (document.getElementById('__tp_tv_perf_css')) return;
                  var host = document.head || document.documentElement;
                  if (!host) return;
                  var st = document.createElement('style');
                  st.id = '__tp_tv_perf_css';
                  st.textContent = '#cinematics, #cinematics-container, ytd-watch-flexy #cinematics canvas, ytd-moving-thumbnail-renderer, ytd-video-preview, #video-preview, #preview, ytd-merch-shelf-renderer, #donation-shelf, ytd-mealbar-promo-renderer, ytd-ghost-grid-renderer, #ghost-cards, tp-yt-paper-ripple, yt-interaction .stroke, yt-interaction .fill, :fullscreen #secondary, :fullscreen #below, :fullscreen #masthead-container, :fullscreen ytd-miniplayer, ytd-watch-flexy[fullscreen] #secondary, ytd-watch-flexy[fullscreen] #below, ytd-watch-flexy[fullscreen] #masthead-container, ytd-watch-flexy[fullscreen] ytd-miniplayer, ytd-watch-flexy #chat-container { display: none !important; } #masthead-container, ytd-masthead, #chips-wrapper, .ytp-popup, ytm-mobile-topbar-renderer { backdrop-filter: none !important; -webkit-backdrop-filter: none !important; } ytd-rich-item-renderer, ytd-compact-video-renderer, ytd-video-renderer, ytd-grid-video-renderer, yt-lockup-view-model, ytd-comment-thread-renderer, ytm-rich-item-renderer, ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-comment-thread-renderer { content-visibility: auto; contain-intrinsic-size: 320px 260px; contain: layout style paint; } ytlr-tile-renderer { contain: layout style; } ytd-rich-item-renderer *, ytd-compact-video-renderer *, yt-lockup-view-model *, #masthead-container *, tp-yt-app-drawer *, ytm-rich-item-renderer *, ytm-video-with-context-renderer * { transition: none !important; animation-duration: 0.001ms !important; } *:focus, *:focus-visible { outline: none !important; } html.__tp_yt_tv .ytp-caption-window-container { position: fixed !important; left: 0 !important; top: 0 !important; right: 0 !important; bottom: 0 !important; width: 100% !important; height: 100% !important; pointer-events: none !important; z-index: 40 !important; } html.__tp_yt_tv .caption-window { display: flex !important; flex-direction: column !important; justify-content: flex-end !important; height: auto !important; min-height: 0 !important; max-height: 28vh !important; top: auto !important; overflow: hidden !important; transform: none !important; } html.__tp_yt_tv .caption-window.ytp-caption-window-top { bottom: 6% !important; } html.__tp_yt_tv .caption-window .captions-text { transform: none !important; display: block !important; position: static !important; top: auto !important; bottom: auto !important; } html.__tp_yt_tv .caption-window .caption-visual-line { transform: none !important; position: static !important; top: auto !important; bottom: auto !important; } html.__tp_yt_tv .caption-window .caption-visual-line:not(:nth-last-child(-n+2)) { display: none !important; } html.__tp_yt_tv .caption-window:not(:has(.caption-visual-line)) .ytp-caption-segment { transform: none !important; position: static !important; } html.__tp_yt_tv .caption-window:not(:has(.caption-visual-line)) .ytp-caption-segment:not(:nth-last-child(-n+6)) { display: none !important; }';
                  host.appendChild(st);
                };
                ensureStyle();
                if (!document.getElementById('__tp_tv_perf_css') && !window.__tpCssWaiter) {
                  window.__tpCssWaiter = true;
                  document.addEventListener('DOMContentLoaded', ensureStyle, {once:true});
                }
              } catch(_) {}
            })()
        """.trimIndent()
        view.evaluateJavascript(js, null)
    }

    private fun syncTtsDubButtonAppearance(btn: Button) {
        val ttsLangUp = prefs.liveTtsTargetLang.uppercase()
        val isCompactPortrait = resources.configuration.screenWidthDp in 1..520
        btn.visibility = View.VISIBLE
        btn.text = when {
            isSpeaking -> "⏹ Стоп"
            prefs.liveSubtitleTtsEnabled -> {
                if (prefs.liveTtsOrigVolumePercent <= 0) "🗣 $ttsLangUp 🔇▾" else "🗣 $ttsLangUp ${prefs.liveTtsOrigVolumePercent}%▾"
            }
            isCompactPortrait -> "🗣"
            else -> "🗣 Озвучка"
        }
        btn.contentDescription = "Озвучка и настройки голоса (все режимы: язык, голос, тембр, громкость)"
        btn.setTextColor(
            ContextCompat.getColor(
                this,
                if (isSpeaking || prefs.liveSubtitleTtsEnabled) R.color.tv_focus else R.color.tv_text_primary
            )
        )
    }

    private fun updateTvModeBarForUrl(url: String) {
        syncTtsDubButtonAppearance(tbTtsDub)
        if (::btnNativeTtsDub.isInitialized) {
            syncTtsDubButtonAppearance(btnNativeTtsDub)
        }
        refreshAddressBarUi()
        val onMainYouTube = isMainYouTubeVisible() && customView == null && !isNativePlayerVisible()
        val isTvPage = onMainYouTube && url.contains("youtube.com/tv")
        if (!onMainYouTube) {
            tbComments.visibility = View.GONE
            tbNativePlayer.visibility = View.GONE
            tbToggleUa.visibility = View.GONE
            tbExitTvMode.visibility = View.GONE
            tbTvCode.visibility = View.GONE
            return
        }
        val onWatch = !isTvPage && isYouTubeVideoUrl(url)
        tbComments.visibility = if (onWatch) View.VISIBLE else View.GONE
        tbNativePlayer.visibility = if (onWatch) View.VISIBLE else View.GONE
        tbExitTvMode.visibility = View.VISIBLE
        if (isTvPage) {
            tbToggleUa.visibility = View.GONE
            tbExitTvMode.text = "◀ Обычный YT"
            tbExitTvMode.contentDescription = "Вернуться на обычный YouTube"
            tbTvCode.text = "🔑 Код"
            tbTvCode.contentDescription = "Код ТВ-входа"
            refreshTvCodeButtonVisibility()
            mainHandler.postDelayed({ refreshTvCodeButtonVisibility() }, 1_100L)
        } else {
            val isMob = (resolveYouTubeUserAgent() == MOBILE_ANDROID_UA)
            tbToggleUa.text = if (isMob) "📱 Моб" else "🖥 ПК"
            tbToggleUa.contentDescription = if (isMob) "Сейчас мобильный YouTube (нажмите для ПК-вида)" else "Сейчас ПК-вид YouTube (нажмите для мобильного)"
            tbToggleUa.visibility = View.VISIBLE
            tbExitTvMode.text = "📺 ТВ"
            tbExitTvMode.contentDescription = "Открыть ТВ-режим (youtube.com/tv)"
            if (HistoryBackResolver.isTransientAuthUrl(url)) {
                tbTvCode.text = if (credentialVault.hasCredentials()) "⚡ Автозаполнение" else "⌨️ С телефона"
                tbTvCode.contentDescription = "Автозаполнение / ввод логина с телефона по QR"
                tbTvCode.visibility = View.VISIBLE
            } else {
                tbTvCode.visibility = View.GONE
            }
        }
    }

    private fun refreshTvCodeButtonVisibility() {
        val curUrl = youtubeWebView.url.orEmpty()
        if (!curUrl.contains("youtube.com/tv") || webAiPool.visibleProviderId != null) {
            tbTvCode.visibility = View.GONE
            return
        }
        val js = """
            (function(){
              var txt = (document.body && document.body.innerText) || '';
              var hasCode = /yt\.be\/activate/i.test(txt) || /\b[A-Z0-9]{3,4}[-\s][A-Z0-9]{3,4}[-\s][A-Z0-9]{3,4}\b/.test(txt);
              var hasId = !!(localStorage.getItem('yt.leanback.default::last-identity-used') || '').trim();
              var hasSignInPrompt = /войти в аккаунт|войти\b|sign in/i.test(txt);
              return (hasCode || (!hasId && hasSignInPrompt)) ? '1' : '0';
            })()
        """.trimIndent()
        youtubeWebView.evaluateJavascript(js) { raw ->
            val showCode = raw?.contains("1") == true
            tbTvCode.visibility = if (showCode) View.VISIBLE else View.GONE
        }
    }

    private fun checkGoogleLoginBlock(view: WebView?, currentUrl: String) {
        val isRejectedUrl = currentUrl.contains("/signin/rejected")
        view?.evaluateJavascript(
            "(function(){var t=(document.body&&document.body.innerText)||'';return /browser or app may not be secure|приложение небезопасны|disallowed_useragent/i.test(t);})()"
        ) { res ->
            if ((res == "true" || isRejectedUrl) && googleBlockDialogShownForUrl != currentUrl) {
                googleBlockDialogShownForUrl = currentUrl
                TelemetryLogBuffer.record("AUTH", "Google blocked WebView OAuth ($currentUrl)", isError = true)
                showTvChoiceModal(
                    title = "Google отклонил WebView-вход (/signin/rejected)",
                    subtitle = "Google ограничил прямой ввод пароля в WebView (часто при смене UA или VPN). Надёжнее всего передать вход с TubePilot на телефоне или по QR cookies:",
                    options = listOf(
                        "1. 🍪 Передать cookies с телефона / ПК по QR (надёжнее всего)" to {
                            showQrCookieLoginModal()
                        },
                        "2. 🔄 Повторить с чистым Android-профилем WebView" to {
                            closeTvModal()
                            googleBlockDialogShownForUrl = ""
                            lastDpHintUrl = ""
                            launchGoogleSignInFlow(autoSubmit = credentialVault.hasCredentials())
                        },
                        "3. ◀ Вернуться на YouTube" to {
                            closeTvModal()
                            returnToYouTubeHome()
                        }
                    )
                )
            }
        }
    }

    private fun extractTvActivationCode() {
        lifecycleScope.launch {
            toast("Поиск кода активации на youtube.com/tv...")
            val clickOtherJs = """
                (function() {
                  var nodes = Array.from(document.querySelectorAll('button,[role=button],a,ytlr-button,yt-formatted-string'));
                  for (var i = 0; i < nodes.length; i++) {
                    var t = ((nodes[i].innerText || nodes[i].textContent || nodes[i].getAttribute('aria-label') || '') + '').trim();
                    if (/ещё варианты|more options|другой способ|try another way|ввести код|use a code/i.test(t)) {
                      nodes[i].click();
                      return 'clicked:' + t;
                    }
                  }
                  return 'none';
                })()
            """.trimIndent()
            evalOnActiveWebView(clickOtherJs)
            delay(1100L)

            val readCodeJs = """
                (function() {
                  var text = (document.body && document.body.innerText) || '';
                  var m = text.match(/\b([A-Z]{3,5}-[A-Z]{3,5}|[A-Z0-9]{4}-[A-Z0-9]{4})\b/);
                  var urlMatch = '';
                  var els = document.querySelectorAll('[href],[src],[aria-label]');
                  for (var i = 0; i < els.length; i++) {
                    var a = (els[i].getAttribute('href') || els[i].getAttribute('src') || els[i].getAttribute('aria-label') || '');
                    if (a.indexOf('yt.be/activate') >= 0 || a.indexOf('user_code=') >= 0) { urlMatch = a; break; }
                  }
                  var uc = urlMatch.match(/user_code=([A-Za-z0-9-]+)/);
                  var code = (m && m[1]) || (uc && uc[1]) || '';
                  return JSON.stringify({ code: code, urlMatch: urlMatch, snippet: text.replace(/\s+/g,' ').trim().slice(0, 600) });
                })()
            """.trimIndent()

            val raw = evalOnActiveWebView(readCodeJs)
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            val code = obj?.optString("code", "").orEmpty()
            val urlMatch = obj?.optString("urlMatch", "").orEmpty()

            if (code.isNotBlank() || urlMatch.isNotBlank()) {
                val displayCode = code.ifBlank { "открыть ссылку активации" }
                val targetUrl = if (urlMatch.startsWith("http")) urlMatch else "https://yt.be/activate"
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Код активации YouTube TV")
                    .setMessage("Код: $displayCode\n\nНажмите кнопку ниже — код скопируется в буфер обмена и откроется yt.be/activate в обычном браузере этого телефона.")
                    .setPositiveButton("Копировать и открыть yt.be/activate") { _, _ ->
                        if (code.isNotBlank()) {
                            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("YouTube TV Code", code))
                            toast("Код $code скопирован!")
                        }
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))) }
                    }
                    .setNegativeButton("Закрыть", null)
                    .show()
            } else {
                val snippet = obj?.optString("snippet", "Код не обнаружен на текущей странице.")
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Код пока не виден")
                    .setMessage("Сначала нажмите на экране YouTube TV кнопку «Войти» или «Ещё варианты» (если страница ещё грузится), либо откройте yt.be/activate вручную.\n\nТекст экрана:\n$snippet")
                    .setPositiveButton("Открыть yt.be/activate") { _, _ ->
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://yt.be/activate"))) }
                    }
                    .setNegativeButton("Закрыть", null)
                    .show()
            }
        }
    }

    private suspend fun evalOnActiveWebView(script: String): String {
        val deferred = CompletableDeferred<String>()
        mainHandler.post {
            activeWebView().evaluateJavascript(script) { value ->
                val raw = value ?: ""
                val unwrapped = runCatching {
                    if (raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw
                }.getOrDefault(raw)
                deferred.complete(unwrapped)
            }
        }
        return withTimeoutOrNull(4_000L) { deferred.await() } ?: ""
    }

    private fun saveCurrentPageBookmark() {
        val wv = activeWebView()
        val url = wv.url.orEmpty()
        if (url.isBlank()) return
        val title = wv.title?.replace(Regex("\\s*-\\s*YouTube$"), "")?.trim().orEmpty()
        prefs.addBookmark(title, url)
        toast("Сохранено в Избранное")
    }

    private fun showBookmarksDialog() {
        val items = prefs.getBookmarks()
        if (items.isEmpty()) {
            showTvChoiceModal(
                title = "⭐ Избранное",
                subtitle = "Список пока пуст.\n\nНажмите кнопку ⭐ на верхней панели во время просмотра видео или канала, чтобы сохранить его локально без аккаунта Google.",
                options = emptyList(),
                footerActions = listOf("💾 Сохранить текущую" to {
                    closeTvModal()
                    saveCurrentPageBookmark()
                })
            )
            return
        }
        val labels = items.map { "${it.title}\n${it.url}" }
        showTvChoiceModal(
            title = "⭐ Избранное (${items.size})",
            options = labels.mapIndexed { idx, text ->
                text to {
                    closeTvModal()
                    switchToYouTube()
                    youtubeWebView.loadUrl(items[idx].url)
                    closeTvMenu()
                }
            },
            footerActions = listOf(
                "+ Сохранить текущую" to {
                    closeTvModal()
                    saveCurrentPageBookmark()
                },
                "🗑 Удалить запись" to {
                    showTvChoiceModal(
                        title = "Удалить из избранного",
                        options = labels.mapIndexed { delIdx, text ->
                            "🗑 $text" to {
                                prefs.removeBookmark(items[delIdx].url)
                                toast("Удалено")
                                closeTvModal()
                            }
                        }
                    )
                }
            )
        )
    }

    private fun exitVideoFullscreen() {
        val cv = customView ?: return
        fullscreenContainer.removeView(cv)
        fullscreenContainer.visibility = View.GONE
        customView = null
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        applySafeAreaInsets()
        applyToolbarUi()
        if (isMainYouTubeVisible()) {
            youtubeWebView.visibility = View.VISIBLE
        }
    }

    private fun activeWebView(): WebView {
        return resolveTabWebView(activePaneId)
    }

    private fun applyNavModeUi() {
        val mode = prefs.navMode
        val isCursorVisible = (mode == NavMode.CURSOR && !isNativePlayerVisible())
        if (isCursorVisible) {
            runCatching {
                activeWebView().evaluateJavascript("window.__tubePilotNav && window.__tubePilotNav.clearFocusRing && window.__tubePilotNav.clearFocusRing()", null)
            }
        }
        cursorOverlay.visibility = if (isCursorVisible) View.VISIBLE else View.GONE
        cursorOverlay.cursorEnabled = (isCursorVisible &&
            tvMenuOverlay.visibility != View.VISIBLE &&
            tabsOverlay.visibility != View.VISIBLE &&
            readerOverlay.visibility != View.VISIBLE)
        val onNonYoutubePane = if (::webAiPool.isInitialized && ::browserTabs.isInitialized) {
            webAiPool.visibleProviderId != null || browserTabs.getTab(activePaneId) != null
        } else {
            activePaneId != "youtube" && activePaneId != "native_yt" && activePaneId != "leanback_yt"
        }
        cursorOverlay.showControlHint = isCursorVisible && (cursorOverlay.isDragging || onNonYoutubePane)
        if (::tbCursorMode.isInitialized) {
            tbCursorMode.text = if (mode == NavMode.CURSOR) "🖱✓" else "🖱"
            tbCursorMode.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (mode == NavMode.CURSOR) R.color.tv_focus else R.color.tv_text_primary
                )
            )
        }
        if (::tbCursorDrag.isInitialized) {
            tbCursorDrag.visibility = if (isCursorVisible) View.VISIBLE else View.GONE
            if (cursorOverlay.isDragging) {
                tbCursorDrag.text = "🖐 Отпустить"
                tbCursorDrag.setTextColor(0xFFF97316.toInt())
            } else {
                tbCursorDrag.text = "🖐 Захват"
                tbCursorDrag.setTextColor(ContextCompat.getColor(this, R.color.tv_text_primary))
            }
        }
        if (::tbPageZoom.isInitialized) {
            val showZoom = (activePaneId != "youtube" && activePaneId != "native_yt" && activePaneId != "leanback_yt" && !isNativePlayerVisible())
            tbPageZoom.visibility = if (showZoom) View.VISIBLE else View.GONE
            val fitOn = if (::webAiPool.isInitialized) webAiPool.tvFitScaleEnabled else true
            tbPageZoom.text = if (fitOn) "🔍 76%" else "🔍 100%"
            tbPageZoom.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (fitOn) R.color.tv_focus else R.color.tv_text_primary
                )
            )
        }
        if (mode != NavMode.SPATIAL && activePaneId != "native_yt" && activePaneId != "leanback_yt") {
            activeWebView().evaluateJavascript("window.__tubePilotNav && window.__tubePilotNav.clearFocusRing()", null)
        }
        val tabLabel = when {
            activePaneId == "leanback_yt" -> "📺LB"
            activePaneId == "native_yt" -> "⚡YT"
            activePaneId == "youtube" -> "YT"
            browserTabs.getTab(activePaneId) != null -> "WEB"
            else -> WebAiProviderRegistry.getById(activePaneId, prefs.customWebAiUrl).name.removeSuffix(" Web")
        }
        hudPill.text = if (tabLabel == "YT") "☰" else "☰ $tabLabel"
        applyBadgeUi()
        updateTvModeBarForUrl(youtubeWebView.url.orEmpty())
    }

    private fun updateMenuLabels() {
        btnCycleNavMode.text = "🎮 Пульт: ${prefs.navMode.label}"
        if (::btnToggleCursorDrag.isInitialized) {
            btnToggleCursorDrag.text = when {
                prefs.navMode == NavMode.CURSOR && cursorOverlay.isDragging -> "🖐 Захват: ВКЛ (отпустить)"
                prefs.navMode == NavMode.CURSOR -> "🖐 Мышь + перетаскивание ✓"
                else -> "🖐 Мышь + перетаскивание"
            }
        }
        btnToggleToolbar.text = if (prefs.showTopToolbar) "🧭 Панель сверху: Вкл" else "🧭 Панель сверху: Скрыта"
        btnToggleUa.text = "🖥 Вид: ${prefs.uaProfile.label}"
        btnToggleTheme.text = when (prefs.themeMode) {
            ThemeMode.DARK -> "🌙 Тема: Тёмная"
            ThemeMode.LIGHT -> "☀️ Тема: Светлая"
            ThemeMode.AUTO -> "🌗 Тема: Системная"
        }
        btnToggleNativePlayer.text = if (prefs.nativePlayerEnabled) {
            "🧪 Плеер: Эксперим. SurfaceView (HLS / превью)"
        } else {
            "🎬 Плеер: WebView H.264 + Fullscreen (стабильный)"
        }
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        btnSelectAiProvider.text = "🤖 ИИ / Открыть вкладку: ${provider.name}"
        val showReturnYt = !isMainYouTubeVisible() || youtubeWebView.url.orEmpty().contains("youtube.com/tv")
        btnReturnYoutube.visibility = if (showReturnYt) View.VISIBLE else View.GONE
        btnReturnYoutube.text = if (activePaneId == "native_yt" || activePaneId == "leanback_yt") {
            "🌐 Веб-YouTube (ПК / Моб / ТВ)"
        } else {
            "▶ На YouTube"
        }
        val langUp = prefs.liveTtsTargetLang.uppercase()
        btnToggleLiveSubTts.text = if (prefs.liveSubtitleTtsEnabled) {
            "🗣 Автоозвучка субтитров ($langUp): Вкл"
        } else {
            "🗣 Автоозвучка субтитров ($langUp): Выкл"
        }
        btnToggleLiveSubTts.setTextColor(
            ContextCompat.getColor(
                this,
                if (prefs.liveSubtitleTtsEnabled) R.color.tv_focus else R.color.tv_text_primary
            )
        )
        val volTxt = if (prefs.liveTtsOrigVolumePercent <= 0) "0% (выкл)" else "${prefs.liveTtsOrigVolumePercent}%"
        val vShort = prefs.liveTtsVoiceName.ifBlank { "по умолч." }.take(18)
        btnLiveTtsSettings.text = "🎚 Озвучка [$langUp]: звук $volTxt • ${prefs.liveTtsSpeedPercent}% • $vShort"
    }

    private fun refreshMenuStatus() {
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        val activeTab = webAiPool.visibleProviderId?.let {
            "Вкладка: ${WebAiProviderRegistry.getById(it, prefs.customWebAiUrl).name}"
        } ?: browserTabs.currentVisibleTab()?.let {
            "Вкладка: ${it.title.take(28)}"
        } ?: "Вкладка: YouTube"
        val lanIps = if (prefs.debugAllowLan) LanDiscoveryBeacon.findPhysicalLanIps() else emptyList()
        val debugAddr = when {
            !prefs.debugAllowLan -> "127.0.0.1:${prefs.debugServerPort}"
            lanIps.isNotEmpty() -> "${lanIps.first()}:${prefs.debugServerPort} (LAN + UDP ${LanDiscoveryBeacon.DISCOVERY_PORT})"
            else -> "0.0.0.0:${prefs.debugServerPort} (LAN)"
        }
        tvMenuStatus.text = buildString {
            appendLine("$activeTab  |  ИИ: ${provider.name}")
            appendLine("${webAiPool.activeTabSummary()} • Сайты: ${browserTabs.count()}  |  OTA: $debugAddr")
            append(lastTunXboxSummary)
        }
    }

    private fun openTvMenu() {
        cursorOverlay.cursorEnabled = false
        if (tvMenuOverlay.visibility != View.VISIBLE) {
            menuReturnFocusView = window?.decorView?.findFocus() ?: currentFocus
        }
        updateMenuLabels()
        refreshMenuStatus()
        tvMenuOverlay.visibility = View.VISIBLE
        syncOverlayFocusContainment()
        applyBadgeUi()
        if (isTvDevice()) {
            findViewById<Button>(R.id.btnSwitchTvLeanback).requestFocus()
        } else {
            btnCycleNavMode.requestFocus()
        }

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
        if (tvMenuOverlay.visibility != View.VISIBLE) return
        tvMenuOverlay.visibility = View.GONE
        syncOverlayFocusContainment()
        applyToolbarUi()
        applyToolbarTooltips()
        applyNavModeUi()
        val prev = menuReturnFocusView
        menuReturnFocusView = null
        if (tabsOverlay.visibility != View.VISIBLE &&
            readerOverlay.visibility != View.VISIBLE &&
            tvModalOverlay.visibility != View.VISIBLE
        ) {
            if (isNativePlayerVisible()) {
                nativePlayer.showOsdAndScheduleHide(focusPlay = true)
            } else {
                restoreFocusTarget(prev, activeWebView())
            }
        }
    }

    private fun showYouTubeSignInDialog() {
        showTvChoiceModal(
            title = "Вход в YouTube аккаунт",
            subtitle = "Выберите удобный способ входа без набора длинных паролей с пульта:",
            options = listOf(
                "1. ⚡ Автозаполнение (сохранённый вход / настройка)" to {
                    showVaultCredentialsDialog()
                },
                "2. ⌨️ Передать логин и пароль с телефона по QR" to {
                    showRemotePhoneInputModal()
                },
                "3. 📲 Передать вход на приставку в 1 клик" to {
                    pushAccountToTvOneClickFromPhone()
                },
                "4. 📺 Войти в ТВ-режим по QR (youtube.com/tv → yt.be/activate)" to {
                    closeTvModal()
                    openTvMode()
                    closeTvMenu()
                },
                "5. 💻 Импорт cookies по QR / вручную (Cookie-Editor JSON)" to {
                    showQrCookieLoginModal()
                },
                "6. 🔑 Открыть страницу входа Google прямо здесь" to {
                    closeTvModal()
                    closeTvMenu()
                    webAiPool.hideAllTabsToBackground()
                    browserTabs.hideAllTabs()
                    activePaneId = "youtube"
                    ensurePaneInSplitOrder("youtube")
                    applyWorkspaceLayout()
                    if (prefs.uaProfile == UaProfile.SMART_TV) {
                        prefs.uaProfile = UaProfile.AUTO
                        applyYouTubeWebSettingsUa()
                    }
                    val signInUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F"
                    syncUserAgentForUrl(signInUrl)
                    youtubeWebView.loadUrl(signInUrl)
                }
            )
        )
    }

    private fun showVaultAutofillQuickMenu() {
        val masked = CredentialVault.maskEmail(credentialVault.load()?.email.orEmpty())
        showTvChoiceModal(
            title = "⚡ Автозаполнение Google",
            subtitle = if (masked.isNotBlank()) "Сохранён аккаунт: $masked (зашифровано в Android Keystore)" else "Локальное автозаполнение",
            options = listOf(
                "⚡ Подставить данные в форму сейчас и нажать «Далее»" to {
                    closeTvModal()
                    tryAutoFillGoogleSignIn(youtubeWebView.url.orEmpty(), forceSubmit = true)
                },
                "⌨️ Передать другой логин/пароль по QR с телефона" to {
                    showRemotePhoneInputModal()
                },
                "✏️ Изменить или очистить сохранённый вход" to {
                    showVaultCredentialsDialog()
                }
            )
        )
    }

    private fun showVaultCredentialsDialog() {
        val existing = credentialVault.load()
        val dp = resources.displayMetrics.density
        val info = TextView(this).apply {
            text = if (existing != null) {
                "Активен зашифрованный вход для ${CredentialVault.maskEmail(existing.email)} (Android Keystore AES-256-GCM).\nНа экране входа Google данные подставятся автоматически."
            } else {
                "Сохраните логин/пароль локально в зашифрованном виде (Android Keystore), или передайте их напрямую с менеджера паролей смартфона через QR."
            }
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_secondary))
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        val etEmail = EditText(this).apply {
            id = View.generateViewId()
            setText(existing?.email.orEmpty())
            hint = "Email или телефон Google"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val etPass = EditText(this).apply {
            id = View.generateViewId()
            setText("")
            hint = if (existing?.password?.isNotEmpty() == true) "Пароль сохранён (введите новый для замены)" else "Пароль Google"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val btnSave = createModalButton("💾 Сохранить") {
            val em = etEmail.text.toString().trim()
            val pw = etPass.text.toString()
            if (credentialVault.save(em, pw)) {
                lastAutoFilledLoginStage = ""
                TelemetryLogBuffer.record("AUTH", "Vault saved encrypted credentials")
                updateTvModeBarForUrl(youtubeWebView.url.orEmpty())
                closeTvModal()
                if (HistoryBackResolver.isTransientAuthUrl(youtubeWebView.url.orEmpty())) {
                    tryAutoFillGoogleSignIn(youtubeWebView.url.orEmpty(), forceSubmit = false)
                }
                toast("Зашифрованный вход сохранён")
            } else {
                toast("Введите логин и пароль")
            }
        }
        val btnQr = createModalButton("📱 С телефона по QR") { showRemotePhoneInputModal() }
        val btnClear = createModalButton("🗑 Удалить") {
            credentialVault.clear()
            lastAutoFilledLoginStage = ""
            updateTvModeBarForUrl(youtubeWebView.url.orEmpty())
            closeTvModal()
            toast("Сохранённый вход удалён")
        }
        val btnCancel = createModalButton("Отмена") { closeTvModal() }
        val footer = if (existing != null) listOf(btnSave, btnQr, btnClear, btnCancel) else listOf(btnSave, btnQr, btnCancel)
        openTvModal(
            title = "⚡ Локальное автозаполнение Google",
            bodyViews = listOf(info, etEmail, etPass),
            focusChain = listOf(etEmail, etPass),
            footerButtons = footer,
            initialFocus = etEmail
        )
    }

    private fun scheduleGoogleAutofillWatch(url: String) {
        val token = ++autoFillWatchToken
        val delays = longArrayOf(350L, 1_100L, 2_100L, 3_400L, 5_000L)
        delays.forEach { delayMs ->
            mainHandler.postDelayed({
                if (token != autoFillWatchToken) return@postDelayed
                val liveUrl = youtubeWebView.url.orEmpty()
                if (!liveUrl.contains("accounts.google.com") && !liveUrl.contains("/signin")) return@postDelayed
                if (liveUrl.contains("/signin/rejected")) return@postDelayed
                if (!credentialVault.hasCredentials() && PendingAuthTransfer.credentials == null) return@postDelayed
                val isPwdChallenge = liveUrl.contains("/challenge/pwd")
                if (isPwdChallenge && lastAutoFilledLoginStage.startsWith("pwd:")) {
                    autoFillWatchToken++
                    return@postDelayed
                }
                val shouldAutoSubmit = System.currentTimeMillis() < pendingRemoteAutoSubmitUntilMs
                tryAutoFillGoogleSignIn(liveUrl, forceSubmit = shouldAutoSubmit) { ok, _ ->
                    if (ok && isPwdChallenge && lastAutoFilledLoginStage.startsWith("pwd:")) {
                        pendingRemoteAutoSubmitUntilMs = 0L
                        autoFillWatchToken++
                    }
                }
            }, delayMs)
        }
    }

    private fun syncGoogleAuthPageState(current: String) {
        if (current.contains("accounts.google.com") || current.contains("/signin")) {
            if (returnToTvOnAuthComplete) sawGoogleAuthPageInTempFlow = true
            syncUserAgentForUrl(current)
            checkGoogleLoginBlock(youtubeWebView, current)
            if (current.contains("/signin/rejected")) {
                pendingRemoteAutoSubmitUntilMs = 0L
                autoFillWatchToken++
            } else {
                if (current.contains("/challenge/dp") && lastDpHintUrl != current) {
                    lastDpHintUrl = current
                    toast("📱 Подтвердите вход в уведомлении Google на телефоне (не нажимайте Назад на приставке)")
                }
                if (credentialVault.hasCredentials() || PendingAuthTransfer.credentials != null) {
                    scheduleGoogleAutofillWatch(current)
                }
            }
            return
        }
        lastDpHintUrl = ""
        googleBlockDialogShownForUrl = ""
        lastAutoFilledLoginStage = ""
        pendingRemoteAutoSubmitUntilMs = 0L
        autoFillWatchToken++
        if (tempGoogleAuthUaApplied && !HistoryBackResolver.isTransientAuthUrl(current) && !current.contains("youtube.com/tv")) {
            applyYouTubeWebSettingsUa()
        }
        if (
            returnToTvOnAuthComplete &&
            sawGoogleAuthPageInTempFlow &&
            current.contains("youtube.com") &&
            !HistoryBackResolver.isTransientAuthUrl(current) &&
            hasLocalYouTubeAccountCookies()
        ) {
            val shouldPushTv = autoPushTvAfterAuth
            returnToTvOnAuthComplete = false
            autoPushTvAfterAuth = false
            sawGoogleAuthPageInTempFlow = false
            PendingAuthTransfer.clear()
            runCatching { CookieManager.getInstance().flush() }
            if (shouldPushTv) {
                toast("✅ Вход выполнен! Отправляю сессию на приставку...")
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        TvSessionTransferHelper.pushSessionToTvBlocking(
                            context = this@MainActivity,
                            prefs = prefs,
                            httpClient = streamHttpClient
                        )
                    }
                    when (res) {
                        is TvSessionTransferHelper.TransferResult.Success ->
                            toast("✅ Вход выполнен и передан на ТВ (${res.hostUrl})!")
                        is TvSessionTransferHelper.TransferResult.AuthTokenRequired ->
                            toast("✅ Вход выполнен! Нажмите «На ТВ в 1 клик», чтобы ввести OTA-токен (${res.hostUrl}).")
                        is TvSessionTransferHelper.TransferResult.NoTvFound ->
                            toast("✅ Вход на телефоне выполнен, но приставка в сети не найдена.")
                        is TvSessionTransferHelper.TransferResult.Error ->
                            toast("✅ Вход на телефоне выполнен (ошибка передачи на ТВ: ${res.message}).")
                        TvSessionTransferHelper.TransferResult.NotLoggedInOnPhone -> Unit
                    }
                    if (!isFinishing && !isDestroyed && !switchingMode) {
                        switchToTvLeanbackActivity()
                    }
                }
            } else {
                toast("✅ Вход в YouTube выполнен! Возвращаюсь в ТВ-режим...")
                mainHandler.postDelayed({
                    if (!isFinishing && !isDestroyed && !switchingMode) {
                        switchToTvLeanbackActivity()
                    }
                }, 900L)
            }
        }
    }

    private fun launchGoogleSignInFlow(autoSubmit: Boolean) {
        activePaneId = "youtube"
        splitPaneOrder.clear()
        splitPaneOrder.add("youtube")
        applyWorkspaceLayout()
        if (prefs.uaProfile == UaProfile.SMART_TV) {
            prefs.uaProfile = UaProfile.AUTO
            applyYouTubeWebSettingsUa()
        }
        lastAutoFilledLoginStage = ""
        lastDpHintUrl = ""
        if (autoSubmit || PendingAuthTransfer.consumeShouldAutoSubmit()) {
            pendingRemoteAutoSubmitUntilMs = System.currentTimeMillis() + 90_000L
        }
        val signInUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F"
        syncUserAgentForUrl(signInUrl)
        updateTvModeBarForUrl(signInUrl)
        youtubeWebView.loadUrl(signInUrl)
        mainHandler.post { youtubeWebView.requestFocus() }
        val hasCreds = credentialVault.hasCredentials() || PendingAuthTransfer.credentials != null
        toast(
            if (hasCreds) "⚡ Открываю вход Google — логин и пароль подставятся автоматически"
            else "🔑 Открыт вход Google — при необходимости нажмите «⌨️ С телефона» вверху"
        )
    }

    private fun tryAutoFillGoogleSignIn(
        currentUrl: String,
        forceSubmit: Boolean,
        overrideCreds: CredentialVault.SavedCredentials? = null,
        onDone: ((Boolean, String) -> Unit)? = null
    ) {
        val creds = overrideCreds ?: PendingAuthTransfer.credentials ?: credentialVault.load()
        if (creds == null) {
            onDone?.invoke(false, "Нет сохранённого логина и пароля")
            return
        }
        val quotedEmail = JSONObject.quote(creds.email)
        val quotedPass = JSONObject.quote(creds.password)
        val submitJs = if (forceSubmit) "true" else "false"
        val stageUrlKey = currentUrl.substringBefore('?')
        val skipDup = if (overrideCreds != null) "false" else "true"
        val lastStageJs = JSONObject.quote(lastAutoFilledLoginStage)
        val isChallengePageJs = if (currentUrl.contains("/challenge/")) "true" else "false"

        val js = """
            (function(){
              var email = $quotedEmail;
              var pass = $quotedPass;
              var doSubmit = $submitJs;
              var skipDup = $skipDup;
              var lastStage = $lastStageJs;
              var isChallengePage = $isChallengePageJs;
              var isVis = function(el){
                if (!el || el.disabled) return false;
                var t = (el.type || '').toLowerCase();
                if (t === 'hidden' || t === 'checkbox' || t === 'radio' || t === 'button' || t === 'submit' || t === 'reset' || t === 'file' || t === 'image' || el.name === 'hiddenPassword') return false;
                var st = window.getComputedStyle(el);
                if (st.display === 'none' || st.visibility === 'hidden') return false;
                var r = el.getBoundingClientRect();
                return r.width > 10 && r.height > 10;
              };
              var allInputs = Array.from(document.querySelectorAll('input')).filter(isVis);
              var pwdEl = allInputs.find(function(i){ return (i.type||'').toLowerCase() === 'password' || i.name === 'Passwd'; });
              var emailEl = isChallengePage ? null : allInputs.find(function(i){
                var ac = (i.getAttribute('autocomplete')||'').toLowerCase();
                var it = (i.type||'').toLowerCase();
                return i.id === 'identifierId' || i.name === 'identifier' || i.name === 'Email' || it === 'email' || ac.indexOf('username') !== -1 || ac.indexOf('email') !== -1;
              });

              if (pwdEl && !pass) {
                return JSON.stringify({
                  ok: false,
                  missingPassword: true,
                  stage: 'pwd_missing:' + ${JSONObject.quote(stageUrlKey)},
                  message: 'Логин сохранён, но пароль в хранилище пуст. Передайте пароль через 📱 QR или «⚡ Автозаполнение».'
                });
              }

              var target = null;
              var valueToSet = '';
              var stage = '';
              if (pwdEl && pass) {
                target = pwdEl;
                valueToSet = pass;
                stage = 'pwd:' + ${JSONObject.quote(stageUrlKey)};
              } else if (emailEl && email) {
                target = emailEl;
                valueToSet = email;
                stage = 'email:' + ${JSONObject.quote(stageUrlKey)};
              }
              if (!target) return JSON.stringify({ok:false, stage:'', message:'Подходящее поле (логин/пароль) не найдено'});
              if (skipDup && lastStage === stage && target.value === valueToSet) {
                return JSON.stringify({ok:false, skipped:true, stage:stage, message:'Уже заполнено'});
              }
              try { target.focus(); } catch(_) {}
              try {
                var desc = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');
                if (desc && desc.set) desc.set.call(target, valueToSet);
                else target.value = valueToSet;
              } catch(_) { target.value = valueToSet; }
              ['input','change'].forEach(function(ev){
                try { target.dispatchEvent(new Event(ev, {bubbles:true, cancelable:true})); } catch(_) {}
              });
              try { target.dispatchEvent(new KeyboardEvent('keyup', {key:'Unidentified', bubbles:true})); } catch(_) {}

              if (doSubmit) {
                setTimeout(function(){
                  var btns = Array.from(document.querySelectorAll("#identifierNext button, #passwordNext button, button[type='submit'], button, [role='button']"))
                    .filter(function(b){ return b.offsetWidth > 0 && b.offsetHeight > 0; });
                  var nextBtn = btns.find(function(b){
                    if (b.closest && b.closest('#identifierNext, #passwordNext')) return true;
                    var t = (b.innerText || b.getAttribute('aria-label') || '').trim();
                    return /^(Далее|Next|Войти|Sign in)$/i.test(t);
                  }) || btns.find(function(b){ return (b.type||'').toLowerCase() === 'submit'; });
                  if (nextBtn) {
                    nextBtn.click();
                  } else {
                    ['keydown','keyup'].forEach(function(ev){
                      target.dispatchEvent(new KeyboardEvent(ev, {key:'Enter', code:'Enter', keyCode:13, which:13, bubbles:true, cancelable:true}));
                    });
                  }
                }, 140);
              }
              return JSON.stringify({ok:true, stage:stage, field:(stage.indexOf('pwd')===0?'password':'email')});
            })()
        """.trimIndent()

        youtubeWebView.evaluateJavascript(js) { raw ->
            val unwrapped = runCatching {
                if (raw != null && raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw.orEmpty()
            }.getOrDefault("")
            val obj = runCatching { JSONObject(unwrapped) }.getOrNull()
            val ok = obj?.optBoolean("ok", false) == true
            val missingPassword = obj?.optBoolean("missingPassword", false) == true
            val stage = obj?.optString("stage", "").orEmpty()
            val field = obj?.optString("field", "").orEmpty()
            if (missingPassword && stage.isNotEmpty() && lastAutoFilledLoginStage != stage) {
                lastAutoFilledLoginStage = stage
                pendingRemoteAutoSubmitUntilMs = 0L
                autoFillWatchToken++
                TelemetryLogBuffer.record("AUTH", "Vault password is empty on password step", isError = true)
                toast(obj?.optString("message", "Пароль в хранилище пуст").orEmpty())
            } else if (ok && stage.isNotEmpty()) {
                lastAutoFilledLoginStage = stage
                if (field == "password" && forceSubmit) {
                    pendingRemoteAutoSubmitUntilMs = 0L
                }
                TelemetryLogBuffer.record("AUTH", "Vault autofill applied ($field)")
                if (!forceSubmit && overrideCreds == null) {
                    val label = if (field == "password") "пароль подставлен" else "логин подставлен"
                    toast("⚡ Автозаполнение: $label — нажмите «Далее»")
                }
            }
            val msg = if (ok) {
                if (field == "password") "Пароль подставлен на ТВ" else "Логин подставлен на ТВ"
            } else {
                obj?.optString("message", "Не удалось заполнить поле").orEmpty()
            }
            onDone?.invoke(ok, msg)
        }
    }

    private fun showRemotePhoneInputModal() {
        if (!prefs.debugAllowLan) {
            prefs.debugAllowLan = true
            TelemetryKeepAliveService.restartServer(this, prefs)
        }
        val dp = resources.displayMetrics.density
        val lanIp = LanDiscoveryBeacon.findPhysicalLanIps().firstOrNull() ?: "127.0.0.1"
        val remoteUrl = QrCodeHelper.buildRemoteLoginUrl(lanIp, prefs.debugServerPort, prefs.ensureDebugToken())
        val qrBitmap = runCatching { QrCodeHelper.renderQrBitmap(remoteUrl, (240 * dp).toInt().coerceIn(240, 420)) }.getOrNull()

        val bodyViews = mutableListOf<View>()
        bodyViews += TextView(this).apply {
            text = "Отсканируйте QR камерой смартфона (в той же Wi-Fi сети): на телефоне откроется удобный ввод логина, пароля и кнопок пульта с автозаполнением."
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_secondary))
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        if (qrBitmap != null) {
            bodyViews += ImageView(this).apply {
                setImageBitmap(qrBitmap)
                adjustViewBounds = true
                setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
                setBackgroundColor(0xFFFFFFFF.toInt())
                layoutParams = LinearLayout.LayoutParams((220 * dp).toInt(), (220 * dp).toInt()).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = (10 * dp).toInt()
                }
            }
        }
        bodyViews += TextView(this).apply {
            text = "Адрес: $remoteUrl"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_focus))
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val btnOpenLogin = createModalButton("🔑 Экран входа Google") {
            closeTvModal()
            closeTvMenu()
            webAiPool.hideAllTabsToBackground()
            browserTabs.hideAllTabs()
            youtubeWebView.visibility = View.VISIBLE
            youtubeWebView.loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F")
        }
        val btnClose = createModalButton("Закрыть") { closeTvModal() }
        openTvModal(
            title = "⌨️ Ввод логина / пароля с телефона (QR)",
            bodyViews = bodyViews,
            focusChain = emptyList(),
            footerButtons = listOf(btnOpenLogin, btnClose),
            initialFocus = btnClose
        )
    }

    private fun hasLocalYouTubeAccountCookies(): Boolean =
        TvSessionTransferHelper.hasLocalYouTubeAccountCookies()

    private fun collectLocalYouTubeAuthCookies(): List<String> =
        TvSessionTransferHelper.collectLocalYouTubeAuthCookies()

    private fun pushAccountToTvOneClickFromPhone() {
        if (!hasLocalYouTubeAccountCookies()) {
            showSendSessionToTvDialog()
            return
        }
        closeTvModal()
        toast("🔎 Ищу приставку и передаю вход в 1 клик...")
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                TvSessionTransferHelper.pushSessionToTvBlocking(
                    context = this@MainActivity,
                    prefs = prefs,
                    httpClient = streamHttpClient
                )
            }
            when (res) {
                is TvSessionTransferHelper.TransferResult.Success -> {
                    toast("✅ Аккаунт передан на ТВ (${res.deviceName} • ${res.cookieCount} cookies)!")
                }
                else -> {
                    showSendSessionToTvDialog()
                    if (res is TvSessionTransferHelper.TransferResult.AuthTokenRequired) {
                        toast("Найдено ТВ ${res.hostUrl} — введите OTA-токен один раз")
                    }
                }
            }
        }
    }

    private fun runPeerDiscoveryIntoUi(
        statusTxt: TextView,
        peersRow: LinearLayout,
        etHost: EditText,
        dp: Float
    ) {
        statusTxt.text = "Ищу приставку TubePilot TV в сети (UDP :${LanDiscoveryBeacon.DISCOVERY_PORT} + сканирование /24 :8778)..."
        peersRow.removeAllViews()
        lifecycleScope.launch(Dispatchers.IO) {
            val peers = LanDiscoveryBeacon.discoverLanPeers(this@MainActivity, 1_100, prefs.debugServerPort)
            withContext(Dispatchers.Main) {
                if (tvModalOverlay.visibility != View.VISIBLE) return@withContext
                peersRow.removeAllViews()
                if (peers.isNotEmpty()) {
                    val first = peers.first()
                    if (etHost.text.isNullOrBlank() || etHost.text.toString().contains("192.168.0.101")) {
                        etHost.setText("http://${first.ip}:${first.port}")
                    }
                    peers.take(4).forEach { peer ->
                        val ver = if (peer.version.isNotBlank()) " v${peer.version}" else ""
                        peersRow.addView(Button(this@MainActivity).apply {
                            text = "📺 ${peer.ip}:${peer.port}$ver"
                            textSize = 12f
                            isAllCaps = false
                            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
                            setBackgroundResource(R.drawable.tv_button_bg)
                            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { rightMargin = (8 * dp).toInt() }
                            setOnClickListener {
                                etHost.setText("http://${peer.ip}:${peer.port}")
                                statusTxt.text = "Выбрана приставка: ${peer.device}$ver (${peer.ip}:${peer.port}). Введите OTA-токен и отправьте."
                            }
                        })
                    }
                    statusTxt.text = "Найдено ТВ-устройств: ${peers.size}. Нажмите на нужную приставку или введите OTA-токен (напр. 2)."
                } else {
                    statusTxt.text = "Приставка не ответила автоматически — проверьте, что на ТВ включён «Разрешить LAN/OTA (:8778)», или введите IP вручную."
                }
            }
        }
    }

    private fun showSendSessionToTvDialog() {
        val cookies = collectLocalYouTubeAuthCookies()
        if (!hasLocalYouTubeAccountCookies()) {
            showTvChoiceModal(
                title = "📲 Передача входа с телефона на ТВ",
                subtitle = "На этом телефоне в TubePilot пока нет активного входа в YouTube (${cookies.size} служебных cookies).",
                options = listOf(
                    "🔑 Войти в YouTube на этом телефоне (а затем передать на ТВ)" to {
                        closeTvModal()
                        launchGoogleSignInFlow(autoSubmit = false)
                    },
                    "⌨️ Отправить логин и пароль с этого телефона на ТВ (без cookies)" to {
                        showDirectPushCredentialsToTvDialog()
                    },
                    "Закрыть" to { closeTvModal() }
                )
            )
            return
        }
        val dp = resources.displayMetrics.density
        val statusTxt = TextView(this).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_focus))
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        val peersRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val etHost = EditText(this).apply {
            id = View.generateViewId()
            val saved = prefs.lastTvPeerUrl
            setText(saved.ifBlank { "http://10.189.113.237:8778" })
            hint = "http://10.189.113.237:8778"
            setSingleLine(true)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val etTok = EditText(this).apply {
            id = View.generateViewId()
            setText(prefs.lastTvPeerToken)
            hint = "OTA-токен приставки (из Настроек на ТВ, напр. 2)"
            setSingleLine(true)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val btnSend = createModalButton("🚀 Передать аккаунт (${cookies.size})") {
            val freshCookies = collectLocalYouTubeAuthCookies()
            val base = etHost.text.toString().trim().trimEnd('/').let {
                if (it.startsWith("http://") || it.startsWith("https://")) it else "http://$it"
            }
            val tok = AppPrefs.normalizeBearerToken(etTok.text.toString())
            prefs.lastTvPeerUrl = base
            prefs.lastTvPeerToken = tok
            statusTxt.text = "Отправляю сессию (${freshCookies.size} cookies) на $base..."
            lifecycleScope.launch(Dispatchers.IO) {
                val client = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()
                val payload = JSONObject()
                    .put("url", YOUTUBE_HOME)
                    .put("cookies", org.json.JSONArray(freshCookies))
                    .toString()
                val reqBuilder = Request.Builder()
                    .url("$base/api/v1/cookies")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                if (tok.isNotEmpty()) {
                    reqBuilder.header("Authorization", "Bearer $tok")
                }
                val result = runCatching {
                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        Triple(resp.code, resp.isSuccessful, body)
                    }
                }
                withContext(Dispatchers.Main) {
                    result.fold(
                        onSuccess = { (code, ok, body) ->
                            if (ok) {
                                val accepted = runCatching { JSONObject(body).optInt("count", freshCookies.size) }.getOrDefault(freshCookies.size)
                                TelemetryLogBuffer.record("AUTH", "Transferred $accepted cookies to TV peer ($base)")
                                closeTvModal()
                                toast("✅ Аккаунт передан на ТВ ($accepted cookies)!")
                            } else if (code == 401) {
                                statusTxt.text = "❌ Неверный OTA-токен (HTTP 401). Проверьте токен в Настройках на приставке."
                            } else {
                                statusTxt.text = "Ошибка ТВ ($code): $body"
                            }
                        },
                        onFailure = { err ->
                            statusTxt.text = "Нет связи с ТВ ($base): ${err.message}"
                        }
                    )
                }
            }
        }
        val btnRescan = createModalButton("🔎 Найти ТВ") { runPeerDiscoveryIntoUi(statusTxt, peersRow, etHost, dp) }
        val btnCancel = createModalButton("Отмена") { closeTvModal() }
        openTvModal(
            title = "📲 Передача входа YouTube на ТВ",
            bodyViews = listOf(statusTxt, peersRow, etHost, etTok),
            focusChain = listOf(etHost, etTok),
            footerButtons = listOf(btnSend, btnRescan, btnCancel),
            initialFocus = btnSend
        )
        runPeerDiscoveryIntoUi(statusTxt, peersRow, etHost, dp)
    }

    private fun showDirectPushCredentialsToTvDialog() {
        val existing = credentialVault.load()
        val dp = resources.displayMetrics.density
        val statusTxt = TextView(this).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_focus))
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        val peersRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val etHost = EditText(this).apply {
            id = View.generateViewId()
            setText(prefs.lastTvPeerUrl.ifBlank { "http://10.189.113.237:8778" })
            hint = "http://10.189.113.237:8778"
            setSingleLine(true)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (6 * dp).toInt() }
        }
        val etTok = EditText(this).apply {
            id = View.generateViewId()
            setText(prefs.lastTvPeerToken)
            hint = "OTA-токен приставки (напр. 2)"
            setSingleLine(true)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (6 * dp).toInt() }
        }
        val etEmail = EditText(this).apply {
            id = View.generateViewId()
            setText(existing?.email.orEmpty())
            hint = "Email Google"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (6 * dp).toInt() }
        }
        val etPass = EditText(this).apply {
            id = View.generateViewId()
            setText(existing?.password.orEmpty())
            hint = "Пароль Google"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (8 * dp).toInt() }
        }
        val btnSend = createModalButton("⚡ Отправить на ТВ") {
            val base = etHost.text.toString().trim().trimEnd('/').let {
                if (it.startsWith("http://") || it.startsWith("https://")) it else "http://$it"
            }
            val tok = AppPrefs.normalizeBearerToken(etTok.text.toString())
            val email = etEmail.text.toString().trim()
            val pass = etPass.text.toString()
            if (email.isBlank() && pass.isBlank()) {
                statusTxt.text = "Введите email или пароль"
                return@createModalButton
            }
            prefs.lastTvPeerUrl = base
            prefs.lastTvPeerToken = tok
            statusTxt.text = "Отправляю логин и пароль на $base..."
            lifecycleScope.launch(Dispatchers.IO) {
                val client = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).build()
                val payload = JSONObject()
                    .put("email", email)
                    .put("password", pass)
                    .put("saveToVault", true)
                    .put("submit", true)
                    .toString()
                val req = Request.Builder()
                    .url("$base/api/v1/credentials")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .apply { if (tok.isNotEmpty()) header("Authorization", "Bearer $tok") }
                    .build()
                val result = runCatching {
                    client.newCall(req).execute().use { resp ->
                        Triple(resp.code, resp.isSuccessful, resp.body?.string().orEmpty())
                    }
                }
                withContext(Dispatchers.Main) {
                    result.fold(
                        onSuccess = { (code, ok, body) ->
                            if (ok) {
                                closeTvModal()
                                toast("⚡ Данные переданы на ТВ — подтвердите вход на экране приставки!")
                            } else if (code == 401) {
                                statusTxt.text = "❌ Неверный OTA-токен (HTTP 401)."
                            } else {
                                statusTxt.text = "Ошибка ТВ ($code): $body"
                            }
                        },
                        onFailure = { err ->
                            statusTxt.text = "Нет связи с ТВ: ${err.message}"
                        }
                    )
                }
            }
        }
        val btnCancel = createModalButton("Отмена") { closeTvModal() }
        openTvModal(
            title = "⌨️ Отправить логин/пароль на ТВ",
            bodyViews = listOf(statusTxt, peersRow, etHost, etTok, etEmail, etPass),
            focusChain = listOf(etHost, etTok, etEmail, etPass),
            footerButtons = listOf(btnSend, btnCancel),
            initialFocus = etEmail
        )
        runPeerDiscoveryIntoUi(statusTxt, peersRow, etHost, dp)
    }

    private fun showQrCookieLoginModal() {
        if (!prefs.debugAllowLan) {
            prefs.debugAllowLan = true
            TelemetryKeepAliveService.restartServer(this, prefs)
        }
        val dp = resources.displayMetrics.density
        val lanIp = LanDiscoveryBeacon.findPhysicalLanIps().firstOrNull() ?: "127.0.0.1"
        val companionUrl = QrCodeHelper.buildCookiesCompanionUrl(lanIp, prefs.debugServerPort, prefs.ensureDebugToken())
        val qrBitmap = runCatching { QrCodeHelper.renderQrBitmap(companionUrl, (240 * dp).toInt().coerceIn(240, 420)) }.getOrNull()

        val bodyViews = mutableListOf<View>()
        val focusables = mutableListOf<View>()
        bodyViews += TextView(this).apply {
            text = "Отсканируйте QR-код камерой смартфона (в той же Wi-Fi сети), вставьте cookies .youtube.com и нажмите «Отправить на ТВ» — приставка сразу откроет обычный YouTube под вашим аккаунтом:"
            textSize = 13f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_secondary))
            setPadding(0, 0, 0, (10 * dp).toInt())
        }
        if (qrBitmap != null) {
            val qrView = ImageView(this).apply {
                setImageBitmap(qrBitmap)
                adjustViewBounds = true
                setPadding((10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
                setBackgroundColor(0xFFFFFFFF.toInt())
                layoutParams = LinearLayout.LayoutParams(
                    (220 * dp).toInt(),
                    (220 * dp).toInt()
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = (10 * dp).toInt()
                }
            }
            bodyViews += qrView
        }
        bodyViews += TextView(this).apply {
            text = "Адрес: $companionUrl"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_focus))
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val btnManual = createModalButton("✏️ Вставить вручную") { showImportCookiesDialog() }
        val btnClose = createModalButton("Закрыть") { closeTvModal() }
        openTvModal(
            title = "📱 Вход в обычный YouTube по QR (Wi-Fi)",
            bodyViews = bodyViews,
            focusChain = focusables,
            footerButtons = listOf(btnManual, btnClose),
            initialFocus = btnClose
        )
    }

    private fun showImportCookiesDialog() {
        val dp = resources.displayMetrics.density
        val input = EditText(this).apply {
            id = View.generateViewId()
            hint = "SID=...; HSID=...; SAPISID=... (из браузера на ПК/телефоне)"
            minLines = 3
            textSize = 13.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (12 * dp).toInt(), (14 * dp).toInt(), (12 * dp).toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val info = TextView(this).apply {
            text = "Как получить: откройте youtube.com в браузере под своим аккаунтом и скопируйте cookies для .youtube.com."
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_secondary))
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        val btnSave = createModalButton("💾 Сохранить и войти") {
            val raw = input.text.toString().trim()
            val entries = CookieImportParser.parseToEntries(raw)
            if (entries.isNotEmpty()) {
                val cm = CookieManager.getInstance()
                entries.forEach { entry ->
                    cm.setCookie(entry.url, entry.header)
                }
                cm.flush()
                TelemetryLogBuffer.record("AUTH", "Imported ${entries.size} cookies for YouTube")
                closeTvModal()
                returnToYouTubeHome()
                closeTvMenu()
                toast("Импортировано ${entries.size} cookie")
            } else {
                toast("Вставьте cookies (строка, JSON или cookies.txt)")
            }
        }
        val btnQr = createModalButton("📱 Показать QR") { showQrCookieLoginModal() }
        val btnCancel = createModalButton("Отмена") { closeTvModal() }
        openTvModal(
            title = "Импорт cookies для .youtube.com",
            bodyViews = listOf(info, input),
            focusChain = listOf(input),
            footerButtons = listOf(btnSave, btnQr, btnCancel),
            initialFocus = input
        )
    }

    private fun extractVideoIdFromUrl(rawUrl: String): String {
        if (rawUrl.isBlank()) return ""
        return runCatching {
            val uri = Uri.parse(rawUrl)
            uri.getQueryParameter("v")?.takeIf { it.isNotBlank() }
                ?: run {
                    val frag = uri.fragment.orEmpty()
                    if (frag.contains("v=")) {
                        val fq = if (frag.contains("?")) frag.substringAfter("?") else frag.trimStart('/')
                        Uri.parse("https://dummy/?$fq").getQueryParameter("v")
                    } else null
                }?.takeIf { it.isNotBlank() }
                ?: if (uri.host?.contains("youtu.be") == true) uri.lastPathSegment.orEmpty()
                else {
                    val segs = uri.pathSegments
                    val idx = segs.indexOf("shorts")
                    if (idx >= 0 && idx + 1 < segs.size) segs[idx + 1] else ""
                }
        }.getOrDefault("")
    }

    private fun seekYouTubeTo(seconds: Int) {
        val safeSec = seconds.coerceAtLeast(0)
        if (isNativePlayerVisible()) {
            nativePlayer.seekToMs(safeSec * 1000L)
            val mins = safeSec / 60
            val secs = safeSec % 60
            toast(String.format(Locale.US, "Перемотка к %d:%02d", mins, secs))
            return
        }
        val nativeP = activeNativePlayer()
        if (nativeP != null) {
            nativeP.seekToMs(safeSec * 1000L)
            val mins = safeSec / 60
            val secs = safeSec % 60
            toast(String.format(Locale.US, "Перемотка к %d:%02d", mins, secs))
            return
        }
        val js = """
            (function(){
              var v = document.querySelector('video');
              if (v) {
                v.currentTime = $safeSec;
                if (v.paused) { try { v.play(); } catch(e) {} }
                return true;
              }
              return false;
            })()
        """.trimIndent()
        youtubeWebView.evaluateJavascript(js, null)
        val mins = safeSec / 60
        val secs = safeSec % 60
        toast(String.format(Locale.US, "Перемотка к %d:%02d", mins, secs))
    }

    private fun maybeAutoLaunchNativePlayer(rawUrl: String) {
        if (!prefs.nativePlayerEnabled) return
        if (!isMainYouTubeVisible() || rawUrl.contains("youtube.com/tv") || rawUrl.contains("youtube.com/shorts/")) return
        val videoId = extractVideoIdFromUrl(rawUrl)
        if (videoId.isBlank()) {
            if (isNativePlayerVisible()) closeNativePlayer(suppressCurrent = false)
            suppressedNativeVideoId = ""
            return
        }
        if (videoId == suppressedNativeVideoId) return
        if (isNativePlayerVisible() && nativePlayer.activeVideoId == videoId) return
        if (videoId == activeNativeLaunchVideoId) return
        launchNativePlayerForVideo(videoId, force = false)
    }

    private fun pauseBackgroundWebVideo() {
        val js = """
            (function(){
              var v = document.querySelector('video');
              if (!v) return;
              try { v.muted = true; v.pause(); } catch(e) {}
            })()
        """.trimIndent()
        youtubeWebView.evaluateJavascript(js, null)
    }

    private fun launchNativePlayerForVideo(videoId: String, force: Boolean) {
        if (videoId.isBlank()) return
        if (!force && (videoId == suppressedNativeVideoId || videoId == activeNativeLaunchVideoId)) return
        if (isNativePlayerVisible() && nativePlayer.activeVideoId == videoId && !force) return

        nativeLaunchJob?.cancel()
        activeNativeLaunchVideoId = videoId
        if (force && !isMainYouTubeVisible()) {
            switchToYouTube()
        }
        pauseBackgroundWebVideo()
        nativePlayer.showLoading("Загрузка HD потока ($videoId)…")

        nativeLaunchJob = lifecycleScope.launch {
            // Grab current web video position (e.g. &t=82s) if already initialized
            val posSecDeferred = CompletableDeferred<Long>()
            mainHandler.post {
                youtubeWebView.evaluateJavascript(
                    "(function(){var v=document.querySelector('video'); if(v){v.muted=true;v.pause();return Math.floor(v.currentTime||0);} return 0;})()"
                ) { raw ->
                    val sec = raw?.trim()?.trim('"')?.toLongOrNull() ?: 0L
                    posSecDeferred.complete(sec.coerceAtLeast(0L))
                }
            }
            val startPosMs = (withTimeoutOrNull(900L) { posSecDeferred.await() } ?: 0L) * 1000L

            val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com") }.getOrNull()
            val okRes = withContext(Dispatchers.IO) {
                YouTubeStreamResolver.fetchFromInnertube(
                    httpClient = streamHttpClient,
                    videoId = videoId,
                    cookies = cookies,
                    preferredMaxHeight = prefs.nativePreferredHeight
                )
            }
            var resolved = okRes.getOrNull()?.takeIf { it.isPlayable }
            if (resolved == null) {
                // Fallback: query InnerTube from WebView Chromium context (shares full TLS/visitor state)
                val reqId = "st_${seq.getAndIncrement()}"
                val deferred = CompletableDeferred<String>()
                streamCallbacks[reqId] = deferred
                mainHandler.post {
                    youtubeWebView.evaluateJavascript(YouTubeStreamResolver.buildWebViewPlayerFetchJs(reqId, videoId), null)
                }
                val rawJson = withTimeoutOrNull(6_000L) { deferred.await() }.orEmpty()
                streamCallbacks.remove(reqId)
                if (rawJson.isNotBlank()) {
                    resolved = YouTubeStreamResolver.parsePlayerResponse(videoId, rawJson, prefs.nativePreferredHeight)
                        ?.takeIf { it.isPlayable }
                }
            }

            if (activeNativeLaunchVideoId != videoId) return@launch
            activeNativeLaunchVideoId = ""

            if (resolved == null) {
                TelemetryLogBuffer.record("EXO", "Fallback to WebView for $videoId (${okRes.exceptionOrNull()?.message ?: "no stream"})")
                suppressedNativeVideoId = videoId
                nativePlayer.close(notifyFallback = true, reason = "поток недоступен")
                return@launch
            }

            if (customView != null) {
                exitVideoFullscreen()
            }
            pauseBackgroundWebVideo()
            mainHandler.postDelayed({ if (isNativePlayerVisible()) pauseBackgroundWebVideo() }, 800L)
            mainHandler.postDelayed({ if (isNativePlayerVisible()) pauseBackgroundWebVideo() }, 1800L)
            nativePlayer.playStreams(resolved, startPositionMs = startPosMs, speed = 1.0f)
        }
    }

    private fun closeNativePlayer(suppressCurrent: Boolean, fallbackToWeb: Boolean = false): Long {
        nativeLaunchJob?.cancel()
        val launchingId = activeNativeLaunchVideoId
        activeNativeLaunchVideoId = ""
        val activeId = nativePlayer.activeVideoId.ifBlank { launchingId }
        if (suppressCurrent && activeId.isNotBlank()) {
            suppressedNativeVideoId = activeId
        }
        val posMs = nativePlayer.close(notifyFallback = fallbackToWeb)
        if (!fallbackToWeb && posMs > 0L) {
            val sec = (posMs / 1000L).toInt()
            youtubeWebView.evaluateJavascript(
                "(function(){var v=document.querySelector('video');if(v){v.muted=false;v.currentTime=$sec;v.pause();}})()",
                null
            )
        }
        return posMs
    }

    private fun showNativeQualityPicker(
        variants: List<YouTubeStreamResolver.VideoVariant>,
        current: YouTubeStreamResolver.VideoVariant?,
        onPick: (YouTubeStreamResolver.VideoVariant) -> Unit
    ) {
        val options = variants.map { v ->
            val mark = if (current?.itag == v.itag) "✓ " else ""
            "$mark${v.label} (${v.width}×${v.height})" to {
                prefs.nativePreferredHeight = v.height
                onPick(v)
                toast("Качество: ${v.label}")
                closeTvModal()
            }
        }
        showTvChoiceModal(
            title = "Качество видео (SurfaceView)",
            subtitle = "Выберите аппаратный видеопоток H.264 / MP4:",
            options = options
        )
    }

    private fun showNativeWebQualityPicker(
        variants: List<String>,
        current: String,
        onPick: (String) -> Unit
    ) {
        val options = variants.map { q ->
            val mark = if (current == q) "✓ " else ""
            "$mark$q" to {
                onPick(q)
                toast("Качество: $q")
                closeTvModal()
            }
        }
        showTvChoiceModal(
            title = "Качество видео",
            subtitle = "Выберите разрешение плеера:",
            options = options
        )
    }

    private fun getDisplayRefreshRateHz(): Float {
        return runCatching {
            val disp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else @Suppress("DEPRECATION") windowManager.defaultDisplay
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && disp != null) {
                disp.mode.refreshRate
            } else {
                disp?.refreshRate ?: 60f
            }
        }.getOrDefault(60f)
    }

    private fun setFormattedReaderText(
        rawText: String,
        formatMarkdown: Boolean = true,
        isStreaming: Boolean = false
    ) {
        val readerScroll = findViewById<ScrollView>(R.id.readerScroll)
        val prevScrollY = readerScroll?.scrollY ?: 0
        readerBody.text = if (formatMarkdown) {
            MarkdownFormatter.format(
                markdown = rawText,
                onTimestampClick = { sec -> seekYouTubeTo(sec) },
                onUrlClick = { clickedUrl ->
                    closeReader()
                    openNewBrowserTab(clickedUrl)
                }
            )
        } else {
            rawText
        }
        if (isStreaming && readerScroll != null && prevScrollY > 0) {
            readerScroll.post {
                if (readerOverlay.visibility == View.VISIBLE && kotlin.math.abs(readerScroll.scrollY - prevScrollY) > 4) {
                    readerScroll.scrollTo(0, prevScrollY)
                }
            }
        }
        if (formatMarkdown) {
            populateTimestampsRow(rawText, isStreaming)
        } else {
            lastTimestampsSignature = ""
            readerTimestampsScroll.visibility = View.GONE
        }
    }

    private fun updateReaderPresetChipsUi(activePreset: String?) {
        val pairs = listOf(
            "tldr" to R.id.chipTldr,
            "detailed" to R.id.btnReaderDetailed,
            "full" to R.id.btnReaderFull,
            "chapters" to R.id.chipChapters,
            "comments" to R.id.chipComments,
            "ask" to R.id.chipAsk
        )
        pairs.forEach { (presetKey, viewId) ->
            val btn = findViewById<Button>(viewId) ?: return@forEach
            val selected = (activeReaderKind == "ai" && activePreset == presetKey)
            btn.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (selected) R.color.tv_focus else R.color.tv_text_primary
                )
            )
            btn.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }

    private fun populateTimestampsRow(rawText: String, isStreaming: Boolean = false) {
        val chapters = MarkdownFormatter.extractChapters(rawText)
        if (chapters.isEmpty()) {
            lastTimestampsSignature = ""
            readerTimestampsScroll.visibility = View.GONE
            return
        }
        val signature = chapters.joinToString("|") { "${it.seconds}:${it.label}" }
        if (isStreaming && signature == lastTimestampsSignature && readerTimestampsRow.childCount > 0) {
            readerTimestampsScroll.visibility = View.VISIBLE
            return
        }
        lastTimestampsSignature = signature
        readerTimestampsRow.removeAllViews()
        val dm = resources.displayMetrics
        val heightPx = (28 * dm.density).toInt()
        val padPx = (9 * dm.density).toInt()
        val marginEndPx = (5 * dm.density).toInt()
        chapters.forEach { ch ->
            val btn = Button(this).apply {
                text = "${ch.timestamp} ${ch.label}"
                isAllCaps = false
                textSize = 11f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_focus))
                setBackgroundResource(R.drawable.tv_button_bg)
                isFocusable = true
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                setPadding(padPx, 0, padPx, 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    heightPx
                ).apply { marginEnd = marginEndPx }
                setOnClickListener { seekYouTubeTo(ch.seconds) }
            }
            readerTimestampsRow.addView(btn)
        }
        readerTimestampsScroll.visibility = View.VISIBLE
        if (!isStreaming) {
            readerTimestampsScroll.scrollTo(0, 0)
        }
    }

    private fun applyBadgeUi() {
        if (!::btnQuickSummaryBadge.isInitialized || !::tbSummarize.isInitialized) return
        val url = youtubeWebView.url.orEmpty()
        val nativeVid = activeNativeVideoItem()?.videoId.orEmpty()
        val onVideo = isYouTubeVideoUrl(url) || nativeVid.isNotBlank()
        if (!onVideo) {
            cachedVideoTopInRootPx = -1
            cachedVideoRightInRootPx = -1
            cachedVideoBottomInRootPx = -1
        }
        val vid = when {
            nativeVid.isNotBlank() -> nativeVid
            isYouTubeVideoUrl(url) -> extractVideoIdFromUrl(url)
            else -> ""
        }
        val hasSummary = onVideo && summaryCache.getLatestForVideo(vid) != null
        val hasTranscript = onVideo && transcriptCache.containsKey(vid)

        // Highlight the top toolbar button cleanly
        when {
            hasSummary -> {
                tbSummarize.text = "✨ Суть ✓"
                tbSummarize.setTextColor(ContextCompat.getColor(this, R.color.tv_focus))
            }
            hasTranscript -> {
                tbSummarize.text = "✨ Суть•"
                tbSummarize.setTextColor(ContextCompat.getColor(this, R.color.tv_focus))
            }
            else -> {
                tbSummarize.text = "✨ Суть"
                tbSummarize.setTextColor(ContextCompat.getColor(this, R.color.tv_text_primary))
            }
        }

        // Always show floating top-right "✨ Суть" badge over every active video (including fullscreen & visible toolbar)
        val canShowFloating = onVideo &&
            isMainYouTubeVisible() &&
            !isAnyNativeYouTubeVisible() &&
            !isNativePlayerVisible() &&
            readerOverlay.visibility != View.VISIBLE &&
            tvMenuOverlay.visibility != View.VISIBLE &&
            tabsOverlay.visibility != View.VISIBLE &&
            tvModalOverlay.visibility != View.VISIBLE
        if (!canShowFloating) {
            btnQuickSummaryBadge.visibility = View.GONE
            return
        }
        when {
            hasSummary -> {
                btnQuickSummaryBadge.text = "✨ Суть ✓"
                btnQuickSummaryBadge.setTextColor(ContextCompat.getColor(this, R.color.tv_focus))
            }
            hasTranscript -> {
                btnQuickSummaryBadge.text = "✨ Суть •"
                btnQuickSummaryBadge.setTextColor(ContextCompat.getColor(this, R.color.tv_focus))
            }
            else -> {
                btnQuickSummaryBadge.text = "✨ Суть"
                btnQuickSummaryBadge.setTextColor(0xFFF8FAFC.toInt())
            }
        }
        applyQuickBadgePosition()
        btnQuickSummaryBadge.visibility = View.VISIBLE
    }

    private fun applyQuickBadgePosition() {
        val lp = (btnQuickSummaryBadge.layoutParams as? FrameLayout.LayoutParams)
            ?: FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        val dm = resources.displayMetrics
        val padPx = (10 * dm.density).toInt()
        val rootW = (rootContainer.width - rootContainer.paddingLeft - rootContainer.paddingRight)
            .takeIf { it > 0 } ?: (dm.widthPixels - sysInsetLeft - sysInsetRight)
        val toolbarOffsetPx = if (customView == null && prefs.showTopToolbar && ::topToolbar.isInitialized) {
            (topToolbar.height + addressBar.height).takeIf { it > 0 } ?: (62 * dm.density).toInt()
        } else {
            0
        }
        lp.gravity = Gravity.TOP or Gravity.END
        if (customView == null && cachedVideoRightInRootPx > (140 * dm.density).toInt() && cachedVideoTopInRootPx >= 0) {
            lp.topMargin = maxOf(toolbarOffsetPx + padPx, cachedVideoTopInRootPx + padPx)
            lp.rightMargin = (rootW - cachedVideoRightInRootPx + padPx).coerceIn(padPx, (rootW * 0.55f).toInt())
        } else {
            lp.topMargin = toolbarOffsetPx + padPx
            lp.rightMargin = (12 * dm.density).toInt()
        }
        btnQuickSummaryBadge.layoutParams = lp
    }

    private fun isYouTubeVideoUrl(url: String): Boolean {
        return url.contains("youtube.com/watch") ||
            url.contains("youtube.com/tv#/watch") ||
            url.contains("youtube.com/shorts/") ||
            url.contains("youtube.com/live/") ||
            url.contains("youtube.com/embed/") ||
            url.contains("youtu.be/")
    }

    private fun schedulePrefetchIfVideo(rawUrl: String) {
        applyBadgeUi()
        val videoId = extractVideoIdFromUrl(rawUrl)
        if (!isYouTubeVideoUrl(rawUrl) || videoId.isBlank()) {
            return
        }

        // Sync open docked AI/transcript reader when navigating between YouTube videos
        if (readerOverlay.visibility == View.VISIBLE &&
            readerDockedMode &&
            videoId != activeReaderVideoId &&
            (activeReaderKind == "ai" || activeReaderKind == "transcript")
        ) {
            val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
            val cachedSum = if (activeReaderKind == "ai") {
                summaryCache.get(videoId, provider.id, activeSummaryPreset)
                    ?: summaryCache.getLatestForVideo(videoId, activeSummaryPreset)
            } else null
            val cachedTr = transcriptCache[videoId]
            if (cachedSum != null) {
                activeReaderVideoId = videoId
                readerTitle.text = "${cachedSum.providerName}: ${cachedSum.title}"
                readerStatus.text = "Из кэша (${cachedSum.providerName}, ${cachedSum.modeTag}) • [MM:SS] кликабельны"
                readerStatus.visibility = View.VISIBLE
                btnReaderOpenAiTab.visibility = View.GONE
                setFormattedReaderText(cachedSum.text, formatMarkdown = true)
            } else if (activeReaderKind == "transcript" && cachedTr != null && cachedTr.optBoolean("ok", false)) {
                activeReaderVideoId = videoId
                val trText = cachedTr.optString("text", "")
                readerTitle.text = "Транскрипт: ${cachedTr.optString("title", "YouTube видео")}"
                readerStatus.text = "Источник: ${cachedTr.optString("source")} • ${trText.length} симв."
                readerStatus.visibility = View.VISIBLE
                btnReaderOpenAiTab.visibility = View.GONE
                setFormattedReaderText(trText, formatMarkdown = true)
            } else if (activeAiJob?.isActive != true) {
                readerStatus.text = "Новое видео ($videoId) — нажмите ↻ или чипс для обновления"
                readerStatus.visibility = View.VISIBLE
                btnReaderRefresh.visibility = View.VISIBLE
            }
        }

        if (!prefs.autoPrefetchTranscript) {
            refreshVideoBottomMeasurement()
            return
        }
        if (videoId == lastPrefetchedVideoId && transcriptCache.containsKey(videoId)) {
            refreshVideoBottomMeasurement()
            return
        }
        prefetchJob?.cancel()
        prefetchJob = lifecycleScope.launch {
            delay(900L)
            refreshVideoBottomMeasurement()
            delay(700L)
            val currentVid = extractVideoIdFromUrl(youtubeWebView.url.orEmpty())
            if (currentVid != videoId || webAiPool.visibleProviderId != null) return@launch
            lastPrefetchedVideoId = videoId

            val cachedTr = transcriptCache[videoId]
            val trObj = cachedTr ?: prefetchTranscriptSilently(videoId) ?: return@launch
            transcriptCache[videoId] = trObj
            lastTranscriptJson = trObj
            TelemetryLogBuffer.record(
                "PREFETCH",
                "Ready $videoId (${trObj.optString("text").length} chars via ${trObj.optString("source")})"
            )
            applyBadgeUi()

            if (prefs.autoSummarizeOnOpen &&
                summaryCache.getLatestForVideo(videoId, "tldr") == null &&
                activeAiJob?.isActive != true &&
                bgSummarizeJob?.isActive != true
            ) {
                runSilentAutoSummary(trObj)
            }
        }
    }

    private suspend fun prefetchTranscriptSilently(expectedVideoId: String): JSONObject? {
        val reqId = "pf_${seq.getAndIncrement()}"
        val deferred = CompletableDeferred<JSONObject>()
        transcriptCallbacks[reqId] = deferred
        youtubeWebView.evaluateJavascript(extractorJs(), null)
        youtubeWebView.evaluateJavascript(
            "window.__tubePilotExtractor.runYouTubeTranscript(${JSONObject.quote(reqId)}, ${prefs.includeTimestamps}, true);",
            null
        )
        val res = withTimeoutOrNull(14_000L) { deferred.await() }
        transcriptCallbacks.remove(reqId)
        if (res == null || !res.optBoolean("ok", false)) return null
        val extractedVid = res.optString("videoId", "")
        if (extractedVid.isNotBlank() && extractedVid != expectedVideoId) return null
        return res
    }

    private fun runSilentAutoSummary(transcriptObj: JSONObject) {
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        val title = transcriptObj.optString("title", "YouTube видео")
        val url = transcriptObj.optString("url", "")
        val videoId = transcriptObj.optString("videoId", "")
        val fullText = transcriptObj.optString("text", "")
        if (videoId.isBlank() || fullText.isBlank()) return

        bgSummarizeJob?.cancel()
        bgSummarizeJob = lifecycleScope.launch {
            val res: WebAiPoolManager.QueryResult = if (!provider.isApi) {
                val fileContent = buildString {
                    appendLine("YouTube: $title")
                    if (url.isNotBlank()) appendLine("URL: $url")
                    appendLine()
                    append(fullText)
                }
                val filePrompt = buildString {
                    appendLine("Изучи прикреплённый файл транскрипта видео YouTube («$title»${if (url.isNotBlank()) ", $url" else ""}) целиком.")
                    append("Задача: ${PromptBuilder.DEFAULT_SUMMARY_TASK}")
                }
                webAiPool.queryProvider(
                    provider = provider,
                    promptText = filePrompt,
                    newChat = true,
                    attachmentName = "transcript_$videoId.txt",
                    attachmentText = fileContent,
                    onStatus = {},
                    onPartialText = {}
                )
            } else {
                val chunk = PromptBuilder.splitTextIntoChunks(fullText, 32_000).firstOrNull().orEmpty()
                val prompt = PromptBuilder.buildTranscriptPrompt(title, url, chunk, PromptBuilder.DEFAULT_SUMMARY_TASK)
                directApiClient.completeSession(
                    threadKey = videoId,
                    baseUrl = prefs.apiBaseUrl,
                    apiKey = prefs.apiKey,
                    model = prefs.apiModel,
                    prompt = prompt,
                    newChat = true
                ).fold(
                    onSuccess = { WebAiPoolManager.QueryResult(ok = true, text = it) },
                    onFailure = { WebAiPoolManager.QueryResult(ok = false, error = it.message ?: "API error") }
                )
            }

            if (res.ok && res.text.isNotBlank()) {
                val modeTag = if (res.attachedFile) "файл .txt" else "текст"
                summaryCache.put(
                    SummaryCacheStore.Entry(
                        key = SummaryCacheStore.makeKey(videoId, provider.id, "tldr"),
                        videoId = videoId,
                        providerId = provider.id,
                        providerName = provider.name,
                        title = title,
                        url = url,
                        text = res.text,
                        modeTag = modeTag,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
                activeAiThreadVideoId = videoId
                activeAiThreadProviderId = provider.id
                TelemetryLogBuffer.record("PREFETCH", "Auto-summary ready ($videoId via ${provider.id})")
                applyBadgeUi()
                if (readerOverlay.visibility == View.VISIBLE &&
                    readerDockedMode &&
                    activeReaderKind == "ai" &&
                    extractVideoIdFromUrl(youtubeWebView.url.orEmpty()) == videoId
                ) {
                    activeReaderVideoId = videoId
                    readerTitle.text = "${provider.name}: $title"
                    readerStatus.text = "Готово (${provider.name}, $modeTag) • Нажмите [MM:SS] для перемотки"
                    readerStatus.visibility = View.VISIBLE
                    btnReaderOpenAiTab.visibility = View.GONE
                    setFormattedReaderText(res.text, formatMarkdown = true)
                }
            }
        }
    }

    private fun refreshVideoBottomMeasurement() {
        val js = """
            (function(){
              var v = document.querySelector('video');
              if (!v) return '';
              var r = v.getBoundingClientRect();
              if (r.width < 100 || r.height < 50) return '';
              return Math.round(r.left) + ',' + Math.round(r.top) + ',' + Math.round(r.right) + ',' + Math.round(r.bottom);
            })()
        """.trimIndent()
        youtubeWebView.evaluateJavascript(js) { raw ->
            val clean = raw?.trim('"', ' ', '\n', '\r').orEmpty()
            val parts = clean.split(',').mapNotNull { it.trim().toFloatOrNull() }
            if (parts.size == 4 && parts[3] > 60f) {
                val dm = resources.displayMetrics
                val locWv = IntArray(2)
                val locRoot = IntArray(2)
                youtubeWebView.getLocationInWindow(locWv)
                rootContainer.getLocationInWindow(locRoot)
                val dx = locWv[0] - locRoot[0]
                val dy = locWv[1] - locRoot[1]
                val pxTop = dy + (parts[1] * dm.density).toInt()
                val pxRight = dx + (parts[2] * dm.density).toInt()
                val pxBottom = dy + (parts[3] * dm.density).toInt()
                val changed = (pxBottom != cachedVideoBottomInRootPx || pxTop != cachedVideoTopInRootPx || pxRight != cachedVideoRightInRootPx)
                cachedVideoTopInRootPx = pxTop
                cachedVideoRightInRootPx = pxRight
                cachedVideoBottomInRootPx = pxBottom
                if (changed) {
                    if (btnQuickSummaryBadge.visibility == View.VISIBLE) {
                        applyQuickBadgePosition()
                    }
                    if (readerOverlay.visibility == View.VISIBLE && readerDockedMode) {
                        applyReaderLayout()
                    }
                }
            }
        }
    }

    private fun applyReaderLayout() {
        val dm = resources.displayMetrics
        val sideMarginPx = (6 * dm.density).toInt()
        val fullMarginPx = (8 * dm.density).toInt()
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        if (!readerDockedMode) {
            lp.setMargins(fullMarginPx, fullMarginPx, fullMarginPx, fullMarginPx)
            lp.gravity = Gravity.FILL
            btnReaderDock.text = "◫"
        } else {
            val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val contentH = (rootContainer.height - rootContainer.paddingTop - rootContainer.paddingBottom)
                .takeIf { it > 0 } ?: (dm.heightPixels - sysInsetTop - sysInsetBottom)
            if (isLandscape) {
                val baseW = (rootContainer.width - rootContainer.paddingLeft - rootContainer.paddingRight)
                    .takeIf { it > 0 } ?: (dm.widthPixels - sysInsetLeft - sysInsetRight)
                val toolbarH = if (customView == null && prefs.showTopToolbar && ::topToolbar.isInitialized) {
                    (topToolbar.height + addressBar.height).takeIf { it > 0 } ?: (62 * dm.density).toInt()
                } else {
                    0
                }
                val topOff = if (customView == null && cachedVideoTopInRootPx > toolbarH) {
                    cachedVideoTopInRootPx + (6 * dm.density).toInt()
                } else {
                    toolbarH + (8 * dm.density).toInt()
                }
                lp.width = (baseW * 0.43f).toInt().coerceIn((320 * dm.density).toInt(), (540 * dm.density).toInt())
                val ratioH = if (activeSummaryPreset == "tldr" && activeReaderKind == "ai") 0.68f else 0.78f
                lp.height = (contentH * ratioH).toInt().coerceAtLeast((240 * dm.density).toInt())
                lp.gravity = Gravity.TOP or Gravity.END
                lp.setMargins(fullMarginPx, topOff, (10 * dm.density).toInt(), fullMarginPx)
            } else {
                val playerClearancePx = (12 * dm.density).toInt()
                val desiredHeight = if (cachedVideoBottomInRootPx > 0) {
                    val belowPlayer = contentH - cachedVideoBottomInRootPx - playerClearancePx
                    val minH = (contentH * 0.38f).toInt()
                    val maxH = (contentH * 0.56f).toInt()
                    belowPlayer.coerceIn(minH, maxH)
                } else {
                    (contentH * 0.48f).toInt()
                }
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                lp.height = desiredHeight.coerceAtLeast((220 * dm.density).toInt())
                lp.gravity = Gravity.BOTTOM
                lp.setMargins(sideMarginPx, 0, sideMarginPx, sideMarginPx)
            }
            btnReaderDock.text = "⛶"
        }
        readerCard.layoutParams = lp
    }

    private fun openReader(
        title: String,
        body: String,
        status: String = "",
        showSendToAi: Boolean = false,
        showRefresh: Boolean = false,
        showChips: Boolean = false,
        dockable: Boolean = true,
        formatMarkdown: Boolean = true
    ) {
        cursorOverlay.cursorEnabled = false
        readerDockedMode = dockable
        if (dockable) {
            refreshVideoBottomMeasurement()
        }
        applyReaderLayout()
        readerTitle.text = title
        setFormattedReaderText(body, formatMarkdown)
        if (status.isNotBlank()) {
            readerStatus.text = status
            readerStatus.visibility = View.VISIBLE
        } else {
            readerStatus.visibility = View.GONE
        }
        readerChipsBar.visibility = if (showChips) View.VISIBLE else View.GONE
        readerFooterBar.visibility = if (showChips) View.VISIBLE else View.GONE
        if (readerOverlay.visibility != View.VISIBLE) {
            readerReturnFocusView = window?.decorView?.findFocus() ?: currentFocus
        }
        btnReaderDock.visibility = if (dockable) View.VISIBLE else View.GONE
        val showOpenFeedBtn = dockable && activeFeedVideoUrl.isNotBlank() &&
            extractVideoIdFromUrl(youtubeWebView.url.orEmpty()) != activeReaderVideoId
        btnReaderOpenVideo.visibility = if (showOpenFeedBtn) View.VISIBLE else View.GONE
        btnReaderRefresh.visibility = if (showRefresh) View.VISIBLE else View.GONE
        btnReaderExecuteActions.visibility = View.GONE
        btnReaderOpenAiTab.visibility = View.GONE
        btnReaderSendToAi.visibility = if (showSendToAi) View.VISIBLE else View.GONE
        readerOverlay.visibility = View.VISIBLE
        syncOverlayFocusContainment()
        applyBadgeUi()
        val readerScroll = findViewById<ScrollView>(R.id.readerScroll)
        readerScroll.scrollTo(0, 0)
        activeReaderKind = "other"
        updateReaderPresetChipsUi(null)
        mainHandler.post {
            if (title.startsWith("Транскрипт", ignoreCase = true) ||
                title.startsWith("Описание", ignoreCase = true)
            ) {
                readerScroll.requestFocus()
            } else if (readerFooterBar.visibility == View.VISIBLE) {
                btnReaderDetailed.requestFocus()
            } else {
                findViewById<Button>(R.id.btnReaderClose).requestFocus()
            }
        }
    }

    private fun handleReaderScrollKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_DPAD_DOWN && code != KeyEvent.KEYCODE_DPAD_UP &&
            code != KeyEvent.KEYCODE_PAGE_DOWN && code != KeyEvent.KEYCODE_PAGE_UP
        ) {
            return false
        }
        val readerScroll = findViewById<ScrollView>(R.id.readerScroll) ?: return false
        val focused = window?.decorView?.findFocus() ?: currentFocus
        if (focused !== readerScroll && !isDescendantOf(focused, readerScroll)) {
            return false
        }
        val step = maxOf((readerScroll.height * 0.65f).toInt(), 180)
        val childHeight = readerScroll.getChildAt(0)?.height ?: 0
        val maxScroll = maxOf(0, childHeight - readerScroll.height + readerScroll.paddingTop + readerScroll.paddingBottom)
        fun updateScrollHint(targetY: Int) {
            if (maxScroll > 20) {
                val pct = ((targetY.coerceIn(0, maxScroll).toFloat() / maxScroll.toFloat()) * 100f).toInt()
                val base = readerStatus.text?.toString()?.substringBefore(" • Прокрутка")?.trim().orEmpty()
                val prefix = if (base.isNotBlank()) "$base • " else ""
                readerStatus.text = "${prefix}Прокрутка: $pct% (↓/↑ читать • ниже кнопки)"
                readerStatus.visibility = View.VISIBLE
            }
        }
        if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_PAGE_DOWN) {
            if (readerScroll.canScrollVertically(1)) {
                val nextY = (readerScroll.scrollY + step).coerceAtMost(maxScroll)
                readerScroll.smoothScrollTo(0, nextY)
                updateScrollHint(nextY)
                return true
            }
            // Allow DPAD_DOWN at bottom (or when text fits without scrolling) to move down to footer buttons!
            return false
        }
        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_PAGE_UP) {
            if (readerScroll.canScrollVertically(-1) && readerScroll.scrollY > 4) {
                val prevY = (readerScroll.scrollY - step).coerceAtLeast(0)
                readerScroll.smoothScrollTo(0, prevY)
                updateScrollHint(prevY)
                return true
            }
        }
        return false
    }

    private fun closeReader() {
        activeAiJob?.cancel()
        stopTts()
        activeFeedVideoUrl = ""
        if (::btnReaderOpenVideo.isInitialized) btnReaderOpenVideo.visibility = View.GONE
        if (readerOverlay.visibility != View.VISIBLE) return
        readerOverlay.visibility = View.GONE
        syncOverlayFocusContainment()
        applyToolbarUi()
        applyToolbarTooltips()
        applyNavModeUi()
        val prev = readerReturnFocusView
        readerReturnFocusView = null
        restoreFocusTarget(prev, btnCycleNavMode)
    }

    private fun splitTextForTtsChunks(cleanText: String, maxChunkChars: Int = 3200): List<String> {
        val text = cleanText.trim()
        if (text.length <= maxChunkChars) return if (text.isEmpty()) emptyList() else listOf(text)
        val out = mutableListOf<String>()
        var idx = 0
        while (idx < text.length) {
            val end = (idx + maxChunkChars).coerceAtMost(text.length)
            var split = end
            if (end < text.length) {
                val para = text.lastIndexOf('\n', end)
                val dot = text.lastIndexOf(". ", end)
                val space = text.lastIndexOf(' ', end)
                split = when {
                    para > idx + maxChunkChars / 2 -> para + 1
                    dot > idx + maxChunkChars / 2 -> dot + 2
                    space > idx + maxChunkChars / 2 -> space + 1
                    else -> end
                }
            }
            val part = text.substring(idx, split).trim()
            if (part.isNotEmpty()) out += part
            idx = split
        }
        return out
    }

    private fun speakLongTextWithSelectedVoice(rawText: String) {
        if (!ttsReady) {
            toast("Системный синтез речи (TTS) недоступен на этом устройстве.")
            return
        }
        val cleanText = PromptBuilder.stripMarkdownForTts(rawText)
        val chunks = splitTextForTtsChunks(cleanText)
        if (chunks.isEmpty()) {
            toast("На странице нет текста для озвучки")
            return
        }
        pendingTtsUtteranceIds.clear()
        pageReadUtteranceIds.clear()
        applySelectedTtsVoice()
        tts?.setPitch(prefs.liveTtsPitchPercent / 100f)
        tts?.setSpeechRate(prefs.liveTtsSpeedPercent / 100f)
        isSpeaking = true
        btnReaderTts.text = "⏹ Стоп TTS"
        updateTvModeBarForUrl(activeWebView().url.orEmpty())
        chunks.forEachIndexed { idx, chunk ->
            val id = "tp_read_${seq.getAndIncrement()}"
            pageReadUtteranceIds.add(id)
            val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts?.speak(chunk, mode, null, id)
        }
    }

    private fun speakActivePageText() {
        val wv = activeWebView()
        wv.evaluateJavascript(pageReaderJs(), null)
        wv.evaluateJavascript(
            "(function(){try{var res=window.__tubePilotPageReader?window.__tubePilotPageReader.extract({maxChars:18000,maxElements:0}):null;return (res&&res.text)?res.text:(document.body?(document.body.innerText||''):'');}catch(_){return document.body?(document.body.innerText||''):'';}})()"
        ) { raw ->
            val decoded = runCatching {
                if (raw != null && raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw.orEmpty()
            }.getOrDefault("")
            if (decoded.trim().length < 5) {
                toast("Текст на странице не найден")
            } else {
                speakLongTextWithSelectedVoice(decoded)
                toast("🔊 Озвучивание страницы (${liveTtsLangLabel(prefs.liveTtsTargetLang)})")
            }
        }
    }

    private fun resolveDubbingTargetWebView(): WebView {
        val cur = activeWebView()
        if (isYouTubeVideoUrl(cur.url.orEmpty())) return cur
        if (isMainYouTubeVisible() && isYouTubeVideoUrl(youtubeWebView.url.orEmpty())) return youtubeWebView
        return cur
    }

    private fun handleTtsDubButtonTap() {
        if (isSpeaking) {
            stopTts()
            return
        }
        val targetUrl = resolveDubbingTargetWebView().url.orEmpty()
        val hasVideoContext = isNativePlayerVisible() ||
            isAnyNativeWatchOpen() ||
            isYouTubeVideoUrl(targetUrl)
        if (hasVideoContext && !prefs.liveSubtitleTtsEnabled) {
            toggleLiveSubtitleTts(forceState = true)
        } else {
            showLiveTtsQuickMenu()
        }
    }

    private fun toggleTtsReading() {
        if (isSpeaking) {
            stopTts()
            return
        }
        speakLongTextWithSelectedVoice(readerBody.text.toString())
    }

    private fun stopTts() {
        isSpeaking = false
        pageReadUtteranceIds.clear()
        btnReaderTts.text = "🔊 Озвуч."
        tts?.stop()
        updateTvModeBarForUrl(activeWebView().url.orEmpty())
    }

    private val liveTtsLangChoices: List<Pair<String, String>> = listOf(
        "ru" to "Русский (RU)",
        "en" to "English (EN)",
        "uk" to "Українська (UK)",
        "de" to "Deutsch (DE)",
        "es" to "Español (ES)",
        "fr" to "Français (FR)",
        "it" to "Italiano (IT)",
        "pt" to "Português (PT)",
        "pl" to "Polski (PL)",
        "tr" to "Türkçe (TR)"
    )

    private fun ttsLocaleForCode(langCode: String): Locale {
        return when (langCode.lowercase().trim()) {
            "ru" -> Locale("ru", "RU")
            "en" -> Locale.US
            "uk" -> Locale("uk", "UA")
            "de" -> Locale.GERMANY
            "es" -> Locale("es", "ES")
            "fr" -> Locale.FRANCE
            "it" -> Locale.ITALY
            "pt" -> Locale("pt", "BR")
            "pl" -> Locale("pl", "PL")
            "tr" -> Locale("tr", "TR")
            else -> Locale(langCode.lowercase().trim())
        }
    }

    private fun liveTtsLangLabel(langCode: String): String {
        return liveTtsLangChoices.firstOrNull { it.first.equals(langCode, ignoreCase = true) }?.second
            ?: langCode.uppercase()
    }

    private fun availableTtsVoicesForLang(langCode: String = prefs.liveTtsTargetLang): List<android.speech.tts.Voice> {
        val all = runCatching { tts?.voices?.toList().orEmpty() }.getOrDefault(emptyList())
        if (all.isEmpty()) return emptyList()
        val base = langCode.lowercase().substringBefore('-').ifBlank { "ru" }
        val filtered = all.filter { it.locale?.language.equals(base, ignoreCase = true) }
        val pool = if (filtered.isNotEmpty()) filtered else all
        return pool.sortedWith(
            compareBy<android.speech.tts.Voice> { it.isNetworkConnectionRequired }
                .thenBy {
                    when (SubtitleCueMatcher.classifyVoiceGender(it.name, it.features ?: emptySet())) {
                        SubtitleCueMatcher.VoiceGender.MALE -> 0
                        SubtitleCueMatcher.VoiceGender.FEMALE -> 1
                        SubtitleCueMatcher.VoiceGender.UNKNOWN -> 2
                    }
                }
                .thenByDescending { it.quality }
                .thenBy { it.name }
        )
    }

    private fun availableRussianTtsVoices(): List<android.speech.tts.Voice> =
        availableTtsVoicesForLang(prefs.liveTtsTargetLang)

    private fun friendlyTtsVoiceLabel(v: android.speech.tts.Voice): String {
        val gender = SubtitleCueMatcher.classifyVoiceGender(v.name, v.features ?: emptySet())
        val genderTag = when (gender) {
            SubtitleCueMatcher.VoiceGender.MALE -> "👨 Муж. • "
            SubtitleCueMatcher.VoiceGender.FEMALE -> "👩 Жен. • "
            SubtitleCueMatcher.VoiceGender.UNKNOWN -> ""
        }
        val shortName = v.name
            .replace(Regex("^[a-z]{2}-[a-z]{2}-x-", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^[a-z]{2}-[A-Z]{2}-language$"), "системный")
            .ifBlank { v.name }
            .take(22)
        val net = if (v.isNetworkConnectionRequired) "онлайн" else "оффлайн"
        val loc = v.locale?.toLanguageTag() ?: prefs.liveTtsTargetLang
        return "$genderTag$shortName ($loc, $net)"
    }

    private fun bestVoiceForGender(
        gender: SubtitleCueMatcher.VoiceGender,
        langCode: String = prefs.liveTtsTargetLang,
        preferSecond: Boolean = false
    ): android.speech.tts.Voice? {
        val matches = availableTtsVoicesForLang(langCode).filter {
            SubtitleCueMatcher.classifyVoiceGender(it.name, it.features ?: emptySet()) == gender
        }
        if (matches.isEmpty()) return null
        return if (preferSecond && matches.size > 1) matches[1] else matches.first()
    }

    private fun applySelectedTtsVoice() {
        val engine = tts ?: return
        engine.setPitch(prefs.liveTtsPitchPercent / 100f)
        val baseLang = prefs.liveTtsTargetLang.lowercase().substringBefore('-').ifBlank { "ru" }
        val wanted = prefs.liveTtsVoiceName
        if (wanted.isNotBlank() && wanted != "system_default") {
            val match = runCatching {
                engine.voices?.firstOrNull {
                    it.name == wanted && it.locale?.language.equals(baseLang, ignoreCase = true)
                }
            }.getOrNull()
            if (match != null) {
                runCatching { engine.voice = match }
                return
            }
        }
        if (wanted.isBlank()) {
            // If user has never explicitly overridden voice, default to an offline male voice when available
            val autoMale = bestVoiceForGender(SubtitleCueMatcher.VoiceGender.MALE, baseLang)
            if (autoMale != null) {
                prefs.liveTtsVoiceName = autoMale.name
                runCatching { engine.voice = autoMale }
                return
            }
        }
        engine.setLanguage(ttsLocaleForCode(baseLang))
    }

    private fun applyLiveVideoVolumeImmediate() {
        val pct = prefs.liveTtsOrigVolumePercent
        val vol = (pct / 100.0f).coerceIn(0f, 1f)
        val muted = (pct <= 0)
        if (::nativePlayer.isInitialized && isNativePlayerVisible()) {
            nativePlayer.setVolume(if (prefs.liveSubtitleTtsEnabled) vol else 1.0f)
        }
        val js = if (prefs.liveSubtitleTtsEnabled) {
            "(function(){document.querySelectorAll('video').forEach(function(v){v.muted=${if (muted) "true" else "false"};v.volume=$vol;});})()"
        } else {
            "(function(){document.querySelectorAll('video').forEach(function(v){v.muted=false;v.volume=1.0;});})()"
        }
        resolveDubbingTargetWebView().evaluateJavascript(js, null)
    }

    private fun selectLiveTtsLanguage(langCode: String) {
        val clean = langCode.lowercase().trim().ifBlank { "ru" }
        if (prefs.liveTtsTargetLang != clean) {
            prefs.liveTtsTargetLang = clean
            val compatible = availableTtsVoicesForLang(clean).any { it.name == prefs.liveTtsVoiceName }
            if (!compatible) prefs.liveTtsVoiceName = ""
            liveSubCuesVideoId = ""
            liveSubFailedVideoId = ""
            liveSubCues = emptyList()
            liveSubLastIdx = -1
            liveSubLastDomText = ""
            stopAndClearLiveTts()
        }
        applySelectedTtsVoice()
        updateMenuLabels()
        updateTvModeBarForUrl(activeWebView().url.orEmpty())
        refreshMenuStatus()
        if (prefs.liveSubtitleTtsEnabled) {
            syncLiveSubtitleTtsState()
        }
        toast("Язык озвучки: ${liveTtsLangLabel(clean)}")
    }

    private fun speakTtsSample(sampleRu: String, sampleEn: String) {
        val curLang = prefs.liveTtsTargetLang
        tts?.setPitch(prefs.liveTtsPitchPercent / 100f)
        tts?.setSpeechRate(prefs.liveTtsSpeedPercent / 100f)
        tts?.speak(if (curLang == "ru") sampleRu else sampleEn, TextToSpeech.QUEUE_FLUSH, null, "tp_voice_test")
    }

    private fun selectTtsVoicePreset(voice: android.speech.tts.Voice?, fallbackPitchPct: Int? = null, sampleRu: String, sampleEn: String) {
        if (voice != null) {
            prefs.liveTtsVoiceName = voice.name
        }
        if (fallbackPitchPct != null) {
            prefs.liveTtsPitchPercent = fallbackPitchPct
        }
        applySelectedTtsVoice()
        updateMenuLabels()
        speakTtsSample(sampleRu, sampleEn)
        toast(voice?.let { friendlyTtsVoiceLabel(it) } ?: "Тембр: ${prefs.liveTtsPitchPercent}%")
    }

    private fun showLiveTtsLanguageDialog(returnToSettings: Boolean = false) {
        val cur = prefs.liveTtsTargetLang
        val opts = liveTtsLangChoices.map { (code, label) ->
            val mark = if (cur.equals(code, ignoreCase = true)) "✓ " else ""
            val voicesCount = availableTtsVoicesForLang(code).count {
                it.locale?.language.equals(code, ignoreCase = true)
            }
            "${mark}🌐 $label • голосов: $voicesCount" to {
                selectLiveTtsLanguage(code)
                closeTvModal()
                if (returnToSettings) showLiveTtsSettingsDialog() else showLiveTtsQuickMenu()
            }
        }
        showTvChoiceModal(
            title = "🌐 Язык автоозвучки и субтитров",
            subtitle = "Выберите язык перевода титров (tlang) и синтеза речи TTS:",
            options = opts
        )
    }

    private fun showLiveTtsQuickMenu() {
        val curPct = prefs.liveTtsOrigVolumePercent
        val langLabel = liveTtsLangLabel(prefs.liveTtsTargetLang)
        val voices = availableTtsVoicesForLang()
        val male1 = bestVoiceForGender(SubtitleCueMatcher.VoiceGender.MALE, preferSecond = false)
        val male2 = bestVoiceForGender(SubtitleCueMatcher.VoiceGender.MALE, preferSecond = true)
        val female1 = bestVoiceForGender(SubtitleCueMatcher.VoiceGender.FEMALE, preferSecond = false)

        val quickOptions = mutableListOf<Pair<String, () -> Unit>>()
        if (isSpeaking) {
            quickOptions += "⏹ Остановить чтение текста" to {
                closeTvModal()
                stopTts()
            }
        }
        if (!isNativePlayerVisible() && !isYouTubeVideoUrl(resolveDubbingTargetWebView().url.orEmpty())) {
            quickOptions += "📖 Озвучить текст текущей страницы / статьи" to {
                closeTvModal()
                speakActivePageText()
            }
        }
        quickOptions += (if (prefs.liveSubtitleTtsEnabled) "⏹ Выключить автоозвучку видео" else "▶ Включить автоозвучку видео (все режимы)") to {
            closeTvModal()
            toggleLiveSubtitleTts()
        }
        if (male1 != null) {
            val mark = if (prefs.liveTtsVoiceName == male1.name) "✓ " else ""
            quickOptions += "${mark}👨 Мужской голос (${friendlyTtsVoiceLabel(male1).removePrefix("👨 Муж. • ")})" to {
                selectTtsVoicePreset(male1, 100, "Включён мужской голос озвучки", "Male voice selected")
                closeTvModal()
                showLiveTtsQuickMenu()
            }
        }
        if (male2 != null && male2.name != male1?.name) {
            val mark = if (prefs.liveTtsVoiceName == male2.name) "✓ " else ""
            quickOptions += "${mark}👨 Мужской голос 2 (${friendlyTtsVoiceLabel(male2).removePrefix("👨 Муж. • ")})" to {
                selectTtsVoicePreset(male2, 100, "Включён второй мужской голос", "Second male voice selected")
                closeTvModal()
                showLiveTtsQuickMenu()
            }
        }
        if (female1 != null) {
            val mark = if (prefs.liveTtsVoiceName == female1.name) "✓ " else ""
            quickOptions += "${mark}👩 Женский голос (${friendlyTtsVoiceLabel(female1).removePrefix("👩 Жен. • ")})" to {
                selectTtsVoicePreset(female1, 100, "Включён женский голос озвучки", "Female voice selected")
                closeTvModal()
                showLiveTtsQuickMenu()
            }
        }
        quickOptions += "🎚 Все голоса (${voices.size}), тембр, скорость и громкость..." to {
            closeTvModal()
            showLiveTtsSettingsDialog()
        }
        quickOptions += "🌐 Сменить язык озвучки ($langLabel)..." to {
            closeTvModal()
            showLiveTtsLanguageDialog(returnToSettings = false)
        }
        quickOptions += if (curPct <= 0) {
            "🔊 Вернуть громкость оригинала (10%)" to {
                prefs.liveTtsOrigVolumePercent = 10
                applyLiveVideoVolumeImmediate()
                updateMenuLabels()
                updateTvModeBarForUrl(activeWebView().url.orEmpty())
                closeTvModal()
                toast("Громкость оригинала: 10%")
            }
        } else {
            "🔇 Выключить звук оригинала полностью (0%)" to {
                prefs.liveTtsOrigVolumePercent = 0
                applyLiveVideoVolumeImmediate()
                updateMenuLabels()
                updateTvModeBarForUrl(activeWebView().url.orEmpty())
                closeTvModal()
                toast("Оригинал выключен (0%), играет только озвучка")
            }
        }
        showTvChoiceModal(
            title = "🗣 Озвучка (все режимы): $langLabel",
            subtitle = "Оригинал: ${curPct}% • Скорость: ${prefs.liveTtsSpeedPercent}% • Тембр: ${prefs.liveTtsPitchPercent}% • Вариантов: ${voices.size}",
            options = quickOptions
        )
    }

    private fun showLiveTtsSettingsDialog() {
        val volPresets = listOf(0 to "0% (совсем без звука оригинала)", 5 to "5%", 10 to "10%", 20 to "20%", 35 to "35%", 50 to "50%", 100 to "100% (полная)")
        val speedPresets = listOf(85, 100, 110, 125, 140, 160)
        val pitchPresets = listOf(78 to "78% (глубже / бас)", 88 to "88% (ниже)", 100 to "100% (обычный)", 112 to "112% (выше)")
        val curLang = prefs.liveTtsTargetLang
        val langLabel = liveTtsLangLabel(curLang)
        val voices = availableTtsVoicesForLang(curLang)

        val options = mutableListOf<Pair<String, () -> Unit>>()
        options += (if (prefs.liveSubtitleTtsEnabled) "⏸ Выключить автоозвучку субтитров" else "▶ Включить автоозвучку субтитров") to {
            toggleLiveSubtitleTts()
            closeTvModal()
            showLiveTtsSettingsDialog()
        }
        options += "🌐 Язык озвучки: $langLabel (сменить)" to {
            closeTvModal()
            showLiveTtsLanguageDialog(returnToSettings = true)
        }
        voices.forEach { v ->
            val mark = if (prefs.liveTtsVoiceName == v.name) "✓ " else ""
            options += "${mark}🎙 Голос: ${friendlyTtsVoiceLabel(v)}" to {
                selectTtsVoicePreset(v, null, "Проверка выбранного голоса", "Testing selected voice")
                closeTvModal()
                showLiveTtsSettingsDialog()
            }
        }
        val defMark = if (prefs.liveTtsVoiceName == "system_default") "✓ " else ""
        options += "${defMark}🎙 Голос: Системный по умолчанию ($langLabel)" to {
            prefs.liveTtsVoiceName = "system_default"
            applySelectedTtsVoice()
            updateMenuLabels()
            speakTtsSample("Выбран системный голос по умолчанию", "System default voice selected")
            closeTvModal()
            showLiveTtsSettingsDialog()
        }
        pitchPresets.forEach { (pPct, pLabel) ->
            val mark = if (prefs.liveTtsPitchPercent == pPct) "✓ " else ""
            options += "${mark}🎚 Тембр голоса (Pitch): $pLabel" to {
                prefs.liveTtsPitchPercent = pPct
                applySelectedTtsVoice()
                updateMenuLabels()
                speakTtsSample("Проверка выбранного тембра речи", "Testing voice pitch")
                closeTvModal()
                showLiveTtsSettingsDialog()
            }
        }
        volPresets.forEach { (pct, label) ->
            val mark = if (prefs.liveTtsOrigVolumePercent == pct) "✓ " else ""
            options += "${mark}🔊 Громкость оригинала: $label" to {
                prefs.liveTtsOrigVolumePercent = pct
                applyLiveVideoVolumeImmediate()
                updateMenuLabels()
                updateTvModeBarForUrl(youtubeWebView.url.orEmpty())
                toast("Громкость оригинала: $label")
                closeTvModal()
                showLiveTtsSettingsDialog()
            }
        }
        speedPresets.forEach { sp ->
            val mark = if (prefs.liveTtsSpeedPercent == sp) "✓ " else ""
            options += "${mark}⚡ Скорость озвучки: ${sp}%" to {
                prefs.liveTtsSpeedPercent = sp
                updateMenuLabels()
                toast("Скорость TTS: ${sp}%")
                closeTvModal()
                showLiveTtsSettingsDialog()
            }
        }

        val hintText = if (voices.size <= 1) {
            "\nСейчас найдено голосов для ${curLang.uppercase()}: ${voices.size}. Доп. пакеты можно скачать в Настройках TTS Android или RHVoice."
        } else {
            "\nНайдено вариантов голоса (${curLang.uppercase()}): ${voices.size}. Нажмите любой для прослушивания и выбора."
        }
        showTvChoiceModal(
            title = "🎚 Настройки озвучки ($langLabel)",
            subtitle = "Удерживайте BACK (>0.5с) на пульте или нажмите Вверх до панели.$hintText",
            options = options,
            footerActions = listOf(
                "⚙️ Настройки TTS Android" to {
                    runCatching {
                        startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                    }.onFailure {
                        toast("Настройки TTS скрыты прошивкой ТВ; используйте системные Настройки -> Спец. возможности / TTS")
                    }
                }
            )
        )
    }

    private fun restoreVideoVolumeIfDucked() {
        if (!liveSubDuckedVideo) return
        liveSubDuckedVideo = false
        mainHandler.post {
            if (::nativePlayer.isInitialized && isNativePlayerVisible()) {
                nativePlayer.setVolume(1.0f)
            }
            activeNativePlayer()?.setVolume(1.0f)
            val resetJs = "(function(){document.querySelectorAll('video').forEach(function(v){v.muted=false;v.volume=1.0;});})()"
            youtubeWebView.evaluateJavascript(resetJs, null)
            val cur = activeWebView()
            if (cur !== youtubeWebView) {
                cur.evaluateJavascript(resetJs, null)
            }
        }
    }

    private fun toggleLiveSubtitleTts(forceState: Boolean? = null) {
        val next = forceState ?: !prefs.liveSubtitleTtsEnabled
        prefs.liveSubtitleTtsEnabled = next
        if (!next) {
            liveSubTtsJob?.cancel()
            liveSubTtsJob = null
            liveSubLastIdx = -1
            liveSubLastDomText = ""
            stopAndClearLiveTts()
            tts?.setSpeechRate(1.0f)
            tts?.setPitch(1.0f)
            restoreVideoVolumeIfDucked()
            toast("Автоозвучка выключена")
        } else {
            if (!ttsReady) {
                toast("Системный синтез речи (TTS) недоступен на устройстве")
                prefs.liveSubtitleTtsEnabled = false
                updateMenuLabels()
                updateTvModeBarForUrl(activeWebView().url.orEmpty())
                return
            }
            applySelectedTtsVoice()
            toast("🗣 Автоозвучка (${liveTtsLangLabel(prefs.liveTtsTargetLang)}) включена для всех режимов")
            syncLiveSubtitleTtsState()
        }
        updateMenuLabels()
        updateTvModeBarForUrl(activeWebView().url.orEmpty())
        refreshMenuStatus()
        TelemetryLogBuffer.record("TTS", "Live subtitle dubbing enabled=${prefs.liveSubtitleTtsEnabled}")
    }

    private fun shouldRetryCueLoad(videoId: String): Boolean {
        if (videoId.isBlank()) return false
        if (videoId == liveSubCuesVideoId || videoId == liveSubLoadingVideoId) return false
        if (videoId == liveSubFailedVideoId) {
            val elapsed = android.os.SystemClock.elapsedRealtime() - liveSubFailedAtMs
            if (elapsed in 0L..3_999L) return false
        }
        return true
    }

    private fun speakCuesForPosition(posMs: Long, playbackRate: Float) {
        val plan = SubtitleCueMatcher.planSequentialDispatch(
            cues = liveSubCues,
            lastSpokenIdx = liveSubLastIdx,
            positionMs = posMs,
            lastPollPosMs = liveSubLastPosMs,
            pendingQueueSize = pendingTtsUtteranceIds.size
        )
        liveSubLastPosMs = posMs
        if (plan.cueIndicesToSpeak.isEmpty()) return
        for ((offset, cueIdx) in plan.cueIndicesToSpeak.withIndex()) {
            val cue = liveSubCues[cueIdx]
            val cueDur = (cue.endMs - cue.startMs).coerceAtLeast(800L)
            val queueMode = if (plan.flushFirst && offset == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            if (queueMode == TextToSpeech.QUEUE_FLUSH) {
                pendingTtsUtteranceIds.clear()
            }
            val uttId = "tp_sub_${cueIdx}_${seq.getAndIncrement()}"
            val queueDepthBefore = pendingTtsUtteranceIds.size
            pendingTtsUtteranceIds.add(uttId)
            val sp = SubtitleCueMatcher.computeCatchUpSpeechRate(
                baseSpeedPercent = prefs.liveTtsSpeedPercent,
                playbackRate = playbackRate,
                pendingQueueSize = queueDepthBefore,
                cueTextLen = cue.text.length,
                cueDurationMs = cueDur
            )
            tts?.setPitch(prefs.liveTtsPitchPercent / 100f)
            tts?.setSpeechRate(sp)
            tts?.speak(cue.text.take(400), queueMode, null, uttId)
        }
        liveSubLastIdx = plan.newLastIdx
    }

    private fun syncLiveSubtitleTtsState() {
        if (!prefs.liveSubtitleTtsEnabled) {
            liveSubTtsJob?.cancel()
            liveSubTtsJob = null
            stopAndClearLiveTts()
            restoreVideoVolumeIfDucked()
            return
        }
        val targetWv = resolveDubbingTargetWebView()
        val url = targetWv.url.orEmpty()
        val activePlayerInit = activeNativePlayer()
        val activeCuesInit = activeNativeCues()
        val vid = when {
            isNativePlayerVisible() -> nativePlayer.getTelemetrySnapshot().videoId
            activePlayerInit != null -> activePlayerInit.activeVideoId
            else -> extractVideoIdFromUrl(url)
        }
        if (shouldRetryCueLoad(vid)) {
            liveSubCues = emptyList()
            liveSubLastIdx = -1
            liveSubLastPosMs = -1L
            liveSubLastDomText = ""
            if (activePlayerInit != null && activeCuesInit.isNotEmpty()) {
                liveSubCues = SubtitleCueMatcher.mergeSegments(activeCuesInit)
                liveSubCuesVideoId = vid
            } else {
                loadRussianCuesAsync(vid)
            }
        }
        if (liveSubTtsJob?.isActive == true) return
        liveSubTtsJob = lifecycleScope.launch {
            while (prefs.liveSubtitleTtsEnabled) {
                delay(250L)
                if (isSpeaking) {
                    // Do not interleave live captions while explicitly reading a page or summary aloud
                    continue
                }
                val curWv = resolveDubbingTargetWebView()
                val curUrl = curWv.url.orEmpty()
                val curNativePlayer = activeNativePlayer()
                val curNativeCues = activeNativeCues()
                val curVid = when {
                    isNativePlayerVisible() -> nativePlayer.getTelemetrySnapshot().videoId
                    curNativePlayer != null -> curNativePlayer.activeVideoId
                    else -> extractVideoIdFromUrl(curUrl)
                }
                if (shouldRetryCueLoad(curVid)) {
                    liveSubCues = emptyList()
                    liveSubLastIdx = -1
                    liveSubLastPosMs = -1L
                    liveSubLastDomText = ""
                    if (curNativePlayer != null && curNativeCues.isNotEmpty()) {
                        liveSubCues = SubtitleCueMatcher.mergeSegments(curNativeCues)
                        liveSubCuesVideoId = curVid
                    } else {
                        loadRussianCuesAsync(curVid)
                    }
                }
                if (curNativePlayer != null) {
                    if (!curNativePlayer.isPlaying) {
                        restoreVideoVolumeIfDucked()
                        continue
                    }
                    val wantPct = prefs.liveTtsOrigVolumePercent
                    val wantVol = (wantPct / 100.0f).coerceIn(0f, 1f)
                    if (wantPct < 100) {
                        liveSubDuckedVideo = true
                        curNativePlayer.setVolume(wantVol)
                    } else if (liveSubDuckedVideo) {
                        restoreVideoVolumeIfDucked()
                    }
                    speakCuesForPosition(curNativePlayer.currentPositionMs, curNativePlayer.currentRate)
                    continue
                }
                if (isNativePlayerVisible()) {
                    val np = nativePlayer.getTelemetrySnapshot()
                    if (!np.active || np.state != "READY") {
                        restoreVideoVolumeIfDucked()
                        continue
                    }
                    val wantPct = prefs.liveTtsOrigVolumePercent
                    val wantVol = (wantPct / 100.0f).coerceIn(0f, 1f)
                    if (wantPct < 100) {
                        liveSubDuckedVideo = true
                        nativePlayer.setVolume(wantVol)
                    } else if (liveSubDuckedVideo) {
                        restoreVideoVolumeIfDucked()
                    }
                    speakCuesForPosition(np.positionMs, np.speed)
                } else {
                    val pollDone = CompletableDeferred<JSONObject?>()
                    val wantPct = prefs.liveTtsOrigVolumePercent
                    val wantDuck = (wantPct / 100.0).coerceIn(0.0, 1.0).toString()
                    val wantMuted = if (wantPct <= 0) "true" else "false"
                    mainHandler.post {
                        curWv.evaluateJavascript(
                            """
                            (function(){
                              var videos = Array.from(document.querySelectorAll('video'));
                              var v = videos.find(function(x){return !x.paused && !x.ended && x.readyState >= 2;}) || videos[0];
                              if (!v) return JSON.stringify({has:false});
                              var playing = !v.paused && !v.ended && v.readyState >= 2;
                              if (playing) { try { v.muted = $wantMuted; v.volume = $wantDuck; } catch(_){} }
                              else { try { v.muted = false; v.volume = 1.0; } catch(_){} }
                              var domTxt = '';
                              var lines = Array.from(document.querySelectorAll('.ytp-caption-window-container .caption-visual-line, .ytp-caption-window-container .ytp-caption-segment'));
                              if (lines.length) {
                                domTxt = lines.slice(-2).map(function(n){return (n.innerText||'').replace(/\s+/g,' ').trim();}).filter(Boolean).join(' ');
                              }
                              if (!domTxt && v.textTracks && v.textTracks.length) {
                                try {
                                  var trackParts = [];
                                  for (var i = 0; i < v.textTracks.length; i++) {
                                    var tr = v.textTracks[i];
                                    if (tr && tr.activeCues && tr.activeCues.length) {
                                      for (var j = 0; j < tr.activeCues.length; j++) {
                                        var ct = tr.activeCues[j].text;
                                        if (ct) trackParts.push(ct);
                                      }
                                    }
                                  }
                                  domTxt = trackParts.join(' ');
                                } catch(_) {}
                              }
                              if (!domTxt) {
                                var gen = Array.from(document.querySelectorAll('.vjs-text-track-display, [class*="subtitle" i], [class*="caption" i]')).slice(0, 6);
                                for (var k = 0; k < gen.length; k++) {
                                  var gt = (gen[k].innerText || '').replace(/\s+/g, ' ').trim();
                                  if (gt.length >= 3 && gt.length <= 240) { domTxt = gt; break; }
                                }
                              }
                              return JSON.stringify({
                                has: true,
                                playing: playing,
                                posMs: Math.round((v.currentTime || 0) * 1000),
                                rate: Number(v.playbackRate || 1.0),
                                dom: domTxt
                              });
                            })()
                            """.trimIndent()
                        ) { raw ->
                            val parsed = runCatching {
                                val u = if (raw != null && raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw.orEmpty()
                                JSONObject(u)
                            }.getOrNull()
                            pollDone.complete(parsed)
                        }
                    }
                    val state = withTimeoutOrNull(1_500L) { pollDone.await() } ?: continue
                    if (!state.optBoolean("has", false) || !state.optBoolean("playing", false)) {
                        if (liveSubDuckedVideo) restoreVideoVolumeIfDucked()
                        delay(250L)
                        continue
                    }
                    liveSubDuckedVideo = (wantPct < 100)
                    val posMs = state.optLong("posMs", 0L)
                    val rate = state.optDouble("rate", 1.0).toFloat()
                    if (curVid.isNotBlank() && curVid == liveSubCuesVideoId && liveSubCues.isNotEmpty()) {
                        speakCuesForPosition(posMs, rate)
                    } else {
                        val domClean = SubtitleCueMatcher.cleanCueText(state.optString("dom", ""))
                        if (SubtitleCueMatcher.shouldEnqueueDomFallback(liveSubLastDomText, domClean, pendingTtsUtteranceIds.size)) {
                            liveSubLastDomText = domClean
                            val uttId = "tp_sub_dom_${seq.getAndIncrement()}"
                            val depthBefore = pendingTtsUtteranceIds.size
                            pendingTtsUtteranceIds.add(uttId)
                            val sp = SubtitleCueMatcher.computeCatchUpSpeechRate(
                                baseSpeedPercent = prefs.liveTtsSpeedPercent,
                                playbackRate = rate,
                                pendingQueueSize = depthBefore,
                                cueTextLen = domClean.length,
                                cueDurationMs = 2400L
                            )
                            tts?.setPitch(prefs.liveTtsPitchPercent / 100f)
                            tts?.setSpeechRate(sp)
                            tts?.speak(domClean.take(400), TextToSpeech.QUEUE_ADD, null, uttId)
                        }
                    }
                }
            }
        }
    }

    private fun loadRussianCuesAsync(videoId: String) {
        liveSubLoadingVideoId = videoId
        lifecycleScope.launch {
            val targetLang = prefs.liveTtsTargetLang
            if (isAnyNativeYouTubeVisible() || youtubeWebView.url.isNullOrBlank()) {
                val tr = withContext(Dispatchers.IO) {
                    YouTubeTranscriptClient.fetchTranscript(
                        httpClient = streamHttpClient,
                        innerTubeClient = nativeYoutube.innerTubeClient,
                        cookieProvider = {
                            runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
                        },
                        videoId = videoId,
                        fallbackTitle = activeNativeVideoItem()?.title.orEmpty().ifBlank { "YouTube видео" },
                        preferredLang = targetLang,
                        includeTimestamps = true,
                        translateToTarget = true
                    )
                }
                liveSubLoadingVideoId = ""
                if (!tr.ok || tr.cues.isEmpty()) {
                    TelemetryLogBuffer.record("TTS", "Native cues unavailable for $videoId (${tr.error})")
                    liveSubFailedVideoId = videoId
                    liveSubFailedAtMs = android.os.SystemClock.elapsedRealtime()
                    liveSubCues = emptyList()
                    return@launch
                }
                liveSubFailedVideoId = ""
                liveSubFailedAtMs = 0L
                liveSubCues = SubtitleCueMatcher.mergeSegments(tr.cues)
                liveSubCuesVideoId = videoId
                liveSubLastIdx = -1
                liveSubLastPosMs = -1L
                TelemetryLogBuffer.record("TTS", "Loaded ${liveSubCues.size} pure-Kotlin RU TTS cues for $videoId")
                return@launch
            }
            val reqId = "tts_cues_${seq.getAndIncrement()}"
            val deferred = CompletableDeferred<JSONObject>()
            transcriptCallbacks[reqId] = deferred
            mainHandler.post {
                youtubeWebView.evaluateJavascript(extractorJs(), null)
                youtubeWebView.evaluateJavascript(
                    "window.__tubePilotExtractor && window.__tubePilotExtractor.runYouTubeRussianTimedCues(${JSONObject.quote(reqId)}, ${JSONObject.quote(targetLang)}, ${JSONObject.quote(videoId)});",
                    null
                )
            }
            val res = withTimeoutOrNull(14_000L) { deferred.await() }
            transcriptCallbacks.remove(reqId)
            liveSubLoadingVideoId = ""
            if (res == null || !res.optBoolean("ok", false)) {
                TelemetryLogBuffer.record("TTS", "No timed cues for $videoId (${res?.optString("error")}); will retry or use DOM fallback")
                liveSubFailedVideoId = videoId
                liveSubFailedAtMs = android.os.SystemClock.elapsedRealtime()
                liveSubCues = emptyList()
                return@launch
            }
            liveSubFailedVideoId = ""
            liveSubFailedAtMs = 0L
            val rawArr = res.optJSONArray("cues")
            val rawList = mutableListOf<SubtitleCueMatcher.CueSegment>()
            if (rawArr != null) {
                for (i in 0 until rawArr.length()) {
                    val obj = rawArr.optJSONObject(i) ?: continue
                    val t = obj.optString("text", "")
                    if (t.isNotBlank()) {
                        rawList += SubtitleCueMatcher.CueSegment(
                            startMs = obj.optLong("startMs", 0L),
                            endMs = obj.optLong("endMs", 2500L),
                            text = t
                        )
                    }
                }
            }
            liveSubCues = SubtitleCueMatcher.mergeSegments(rawList)
            liveSubCuesVideoId = videoId
            liveSubLastIdx = -1
            liveSubLastPosMs = -1L
            TelemetryLogBuffer.record("TTS", "Loaded ${liveSubCues.size} merged RU TTS cues (lang=${res.optString("language")}) for $videoId")
        }
    }

    private fun analyzeYouTubeFullPageAndComments(forceRefresh: Boolean = false) {
        if (!isMainYouTubeVisible()) {
            switchToYouTube()
        }
        closeTvMenu()

        val activeVideoId = extractVideoIdFromUrl(youtubeWebView.url.orEmpty())
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        activeSummaryPreset = "comments"
        lastSummaryTask = PromptBuilder.PAGE_AND_COMMENTS_TASK

        if (!forceRefresh && activeVideoId.isNotBlank()) {
            val cached = summaryCache.get(activeVideoId, provider.id, "comments")
            if (cached != null) {
                openReader(
                    title = "${cached.providerName}: ${cached.title}",
                    body = cached.text,
                    status = "Из кэша (Страница + комменты • ${cached.providerName})",
                    showSendToAi = false,
                    showRefresh = true,
                    showChips = true,
                    dockable = true
                )
                return
            }
        }

        openReader(
            title = "Страница ролика + комментарии",
            body = "Сбор транскрипта, описания под видео и комментариев зрителей...",
            status = "Загрузка описания и комментариев YouTube...",
            showSendToAi = false,
            showRefresh = true,
            showChips = true,
            dockable = true
        )

        lifecycleScope.launch {
            val reqId = "ytfull_${seq.getAndIncrement()}"
            val deferred = CompletableDeferred<JSONObject>()
            transcriptCallbacks[reqId] = deferred

            youtubeWebView.evaluateJavascript(extractorJs(), null)
            youtubeWebView.evaluateJavascript(
                "window.__tubePilotExtractor.runYouTubeFullPage(${JSONObject.quote(reqId)}, ${prefs.includeTimestamps});",
                null
            )

            val res = withTimeoutOrNull(22_000L) { deferred.await() }
            transcriptCallbacks.remove(reqId)

            if (res == null || !res.optBoolean("ok", false)) {
                val err = res?.optString("error")?.ifBlank { null }
                    ?: "Не удалось собрать страницу и комментарии ролика."
                TelemetryLogBuffer.record("YTFULL", err, isError = true)
                readerStatus.text = "Ошибка сбора страницы"
                setFormattedReaderText(err, formatMarkdown = false)
                return@launch
            }

            val cmCount = res.optInt("commentsCount", 0)
            val trChars = res.optInt("transcriptChars", 0)
            TelemetryLogBuffer.record("YTFULL", "Collected full page: transcript=$trChars chars, comments=$cmCount")
            summarizeTranscript(res, PromptBuilder.PAGE_AND_COMMENTS_TASK, forceRefresh = true, preset = "comments")
        }
    }

    private fun readCurrentDescriptionAndComments() {
        if (!isMainYouTubeVisible()) {
            switchToYouTube()
        }
        closeTvMenu()

        val activeVideoId = extractVideoIdFromUrl(youtubeWebView.url.orEmpty())
        openReader(
            title = "Описание и комментарии",
            body = "Сбор описания под видео и комментариев зрителей...",
            status = "Чтение описания и комментариев YouTube...",
            showSendToAi = false,
            showRefresh = true,
            showChips = false,
            dockable = true,
            formatMarkdown = false
        )
        activeReaderKind = "desc_comments"

        lifecycleScope.launch {
            val reqId = "dc_${seq.getAndIncrement()}"
            val deferred = CompletableDeferred<JSONObject>()
            transcriptCallbacks[reqId] = deferred

            youtubeWebView.evaluateJavascript(extractorJs(), null)
            youtubeWebView.evaluateJavascript(
                "window.__tubePilotExtractor.runYouTubeDescriptionAndComments(${JSONObject.quote(reqId)});",
                null
            )

            val res = withTimeoutOrNull(20_000L) { deferred.await() }
            transcriptCallbacks.remove(reqId)

            if (res == null || !res.optBoolean("ok", false)) {
                val err = res?.optString("error")?.ifBlank { null }
                    ?: "Не удалось прочитать описание и комментарии (откройте страницу ролика YouTube)."
                TelemetryLogBuffer.record("COMMENTS", err, isError = true)
                readerStatus.text = "Ошибка чтения описания и комментариев"
                readerStatus.visibility = View.VISIBLE
                setFormattedReaderText(err, formatMarkdown = false)
                return@launch
            }

            if (activeVideoId.isNotBlank() && res.optString("videoId").isBlank()) {
                res.put("videoId", activeVideoId)
            }
            lastDescCommentsJson = res
            val title = res.optString("title", "YouTube видео")
            val text = res.optString("text", "")
            val cmCount = res.optInt("commentsCount", 0)
            val hasDesc = res.optBoolean("hasDescription", false)
            TelemetryLogBuffer.record("COMMENTS", "Loaded desc=$hasDesc, comments=$cmCount (${text.length} chars)")
            readerTitle.text = "Описание и комментарии: $title"
            readerStatus.text = "Описание: ${if (hasDesc) "да" else "нет"} • Комментариев: $cmCount • D-Pad ↓/↑"
            readerStatus.visibility = View.VISIBLE
            setFormattedReaderText(text, formatMarkdown = false)
            btnReaderSendToAi.visibility = View.VISIBLE
            readerChipsBar.visibility = View.VISIBLE
        }
    }

    private fun runPresetSummary(preset: String, promptTask: String) {
        val targetVid = activeReaderVideoId.ifBlank { extractVideoIdFromUrl(youtubeWebView.url.orEmpty()) }
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        if (targetVid.isNotBlank()) {
            val cachedSummary = summaryCache.get(targetVid, provider.id, preset)
            if (cachedSummary != null) {
                openReader(
                    title = "${cachedSummary.providerName}: ${cachedSummary.title}",
                    body = cachedSummary.text,
                    status = "Пульт: ◀▶ выбор • OK — нажать • BACK — назад",
                    showSendToAi = false,
                    showRefresh = true,
                    showChips = true,
                    dockable = true
                )
                activeReaderVideoId = targetVid
                activeReaderKind = "ai"
                activeSummaryPreset = preset
                lastSummaryTask = promptTask
                updateReaderPresetChipsUi(preset)
                if (activeFeedVideoUrl.isNotBlank()) btnReaderOpenVideo.visibility = View.VISIBLE
                focusReaderPresetResult(preset)
                return
            }
        }
        val cachedTr = (if (targetVid.isNotBlank()) transcriptCache[targetVid] else null) ?: lastTranscriptJson
        if (cachedTr != null && cachedTr.optBoolean("ok", false) &&
            (targetVid.isBlank() || cachedTr.optString("videoId") == targetVid)
        ) {
            summarizeTranscript(cachedTr, promptTask, forceRefresh = false, preset = preset)
            if (activeFeedVideoUrl.isNotBlank()) btnReaderOpenVideo.visibility = View.VISIBLE
        } else if (targetVid.isNotBlank() && activeFeedVideoUrl.isNotBlank()) {
            summarizeVideoByIdFromFeed(targetVid, readerTitle.text.toString(), activeFeedVideoUrl, customTask = promptTask, preset = preset, forceRefresh = false)
        } else {
            readCurrentTranscript(sendToAiAfter = true, customQuestion = promptTask, preset = preset)
        }
    }

    private fun focusReaderPresetResult(preset: String) {
        val readerScroll = findViewById<ScrollView>(R.id.readerScroll)
        mainHandler.post {
            if (readerOverlay.visibility != View.VISIBLE) return@post
            if ((preset == "detailed" || preset == "full" || preset == "chapters" || preset == "comments") &&
                readerScroll != null && readerScroll.canScrollVertically(1)
            ) {
                readerScroll.requestFocus()
            } else if (readerFooterBar.visibility == View.VISIBLE) {
                when (preset) {
                    "detailed" -> btnReaderFull.requestFocus()
                    "full" -> if (btnReaderOpenVideo.visibility == View.VISIBLE) btnReaderOpenVideo.requestFocus() else btnReaderBackToFeed.requestFocus()
                    else -> btnReaderDetailed.requestFocus()
                }
            }
        }
    }

    private fun activeTabIdForAi(): String = activePaneId

    private fun resolveTabWebView(tabId: String?): WebView {
        val id = tabId?.trim().orEmpty()
        if (id.isEmpty() || id == "youtube" || id == "native_yt" || id == "leanback_yt") return youtubeWebView
        return browserTabs.getTab(id)?.webView
            ?: webAiPool.getInteractableWebView(id)
            ?: youtubeWebView
    }

    private fun readActivePageOrTranscript(sendToAiAfter: Boolean) {
        if (isAnyNativeYouTubeVisible()) {
            val focusedOrActive = activeNativeVideoItem()
            if (focusedOrActive == null) {
                toast("Откройте видео или наведите фокус на карточку ролика")
                return
            }
            if (sendToAiAfter) {
                summarizeVideoByIdFromFeed(
                    focusedOrActive.videoId,
                    focusedOrActive.title,
                    focusedOrActive.watchUrl
                )
            } else {
                readCurrentTranscript(sendToAiAfter = false, preset = "full")
            }
            return
        }
        val currentUrl = youtubeWebView.url.orEmpty()
        if (isMainYouTubeVisible() && isYouTubeVideoUrl(currentUrl)) {
            readCurrentTranscript(sendToAiAfter = sendToAiAfter, preset = "tldr")
            return
        }
        if (sendToAiAfter && isMainYouTubeVisible() && currentUrl.contains("youtube.com")) {
            youtubeWebView.evaluateJavascript(
                "(function(){ return (window.__tubePilotNav && window.__tubePilotNav.getFocusedVideoInfo) ? window.__tubePilotNav.getFocusedVideoInfo() : ''; })()"
            ) { raw ->
                val obj = runCatching {
                    val unwrapped = org.json.JSONTokener(raw ?: "\"\"").nextValue()?.toString().orEmpty()
                    if (unwrapped.startsWith("{")) JSONObject(unwrapped) else null
                }.getOrNull()
                val vid = obj?.optString("vid").orEmpty()
                if (vid.isNotBlank()) {
                    summarizeVideoByIdFromFeed(
                        vid,
                        obj?.optString("title").orEmpty().ifBlank { "YouTube видео" },
                        obj?.optString("url").orEmpty()
                    )
                } else {
                    summarizeFocusedOrPageTab(sendToAiAfter)
                }
            }
            return
        }
        summarizeFocusedOrPageTab(sendToAiAfter)
    }

    private fun summarizeFocusedOrPageTab(sendToAiAfter: Boolean) {
        val tabId = activeTabIdForAi()
        if (!sendToAiAfter) {
            closeTvMenu()
            openReader(
                title = "Текст и элементы страницы",
                body = "Чтение содержимого текущей вкладки...",
                status = "Извлечение DOM и интерактивных элементов...",
                showSendToAi = false,
                dockable = false,
                formatMarkdown = false
            )
            lifecycleScope.launch {
                val res = extractPageSnapshotAsync(tabId)
                if (res == null || !res.optBoolean("ok", false)) {
                    readerStatus.text = "Не удалось прочитать страницу"
                    setFormattedReaderText("Страница ещё загружается или недоступна.", formatMarkdown = false)
                    return@launch
                }
                val title = res.optString("title", "Веб-страница").ifBlank { res.optString("url") }
                val text = res.optString("text", "")
                val map = res.optString("elementsMap", "")
                lastActionTargetTabIds = listOf(tabId)
                readerTitle.text = title
                readerStatus.text = "${res.optString("url")} • ${text.length} симв."
                setFormattedReaderText(
                    buildString {
                        appendLine(text)
                        if (map.isNotBlank()) {
                            appendLine()
                            appendLine("=== ИНТЕРАКТИВНЫЕ ЭЛЕМЕНТЫ ===")
                            append(map)
                        }
                    },
                    formatMarkdown = false
                )
            }
        } else {
            closeTvMenu()
            showAnalyzeTabsDialog(listOf(tabId))
        }
    }

    private suspend fun extractPageSnapshotAsync(tabId: String): JSONObject? {
        val wv = resolveTabWebView(tabId)
        val deferred = CompletableDeferred<String?>()
        mainHandler.post {
            wv.evaluateJavascript(pageReaderJs()) {
                wv.evaluateJavascript("window.__tubePilotPageReader.readPage(36000, 70)") { res ->
                    deferred.complete(res)
                }
            }
        }
        val raw = withTimeoutOrNull(8_000L) { deferred.await() } ?: return null
        val unwrapped = runCatching {
            if (raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw
        }.getOrDefault(raw)
        return runCatching { JSONObject(unwrapped) }.getOrNull()
    }

    private fun showAnalyzeTabsDialog(tabIds: List<String>) {
        val dp = resources.displayMetrics.density
        val input = EditText(this).apply {
            id = View.generateViewId()
            hint = "Задача (пусто = краткий разбор и выводы по странице)"
            setSingleLine(true)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        val btnSend = createModalButton("✨ В ИИ") {
            val task = input.text.toString().trim().ifBlank {
                "Проанализируй содержимое прикреплённых веб-страниц, выдели главное, цены/факты и ответь кратко и структурированно на русском языке."
            }
            closeTvModal()
            analyzeTabsWithAi(tabIds, task)
        }
        val btnReadOnly = createModalButton("📄 Только прочитать") {
            val task = input.text.toString().trim().ifBlank {
                "Сделай структурированную выжимку текста выбранных страниц на русском языке."
            }
            closeTvModal()
            analyzeTabsWithAi(tabIds, task, allowActionsPrompt = false)
        }
        val btnCancel = createModalButton("Отмена") { closeTvModal() }
        openTvModal(
            title = "Отправить вкладки в ИИ (${tabIds.size} шт.)",
            bodyViews = listOf(input),
            focusChain = listOf(input),
            footerButtons = listOf(btnSend, btnReadOnly, btnCancel),
            initialFocus = input
        )
    }

    private fun analyzeTabsWithAi(
        tabIds: List<String>,
        userTask: String,
        allowActionsPrompt: Boolean = prefs.aiCanProposePageActions
    ) {
        activeAiJob?.cancel()
        pendingAiActions = emptyList()
        lastActionTargetTabIds = tabIds
        lastActionTaskText = userTask
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)

        openReader(
            title = "${provider.name}: Анализ вкладок (${tabIds.size})",
            body = "Сбор текста и интерактивных элементов выбранных вкладок...",
            status = "Чтение ${tabIds.size} вкладок...",
            showSendToAi = false,
            dockable = false
        )

        activeAiJob = lifecycleScope.launch {
            val bundle = StringBuilder()
            var readCount = 0
            for (tid in tabIds) {
                val snap = extractPageSnapshotAsync(tid) ?: continue
                if (!snap.optBoolean("ok", false)) continue
                readCount++
                val pageTitle = snap.optString("title", tid)
                val pageUrl = snap.optString("url", "")
                val text = snap.optString("text", "")
                val elMap = snap.optString("elementsMap", "")
                bundle.appendLine("===== ВКЛАДКА [$tid] =====")
                bundle.appendLine("Заголовок: $pageTitle")
                bundle.appendLine("URL: $pageUrl")
                bundle.appendLine()
                bundle.appendLine(text)
                if (allowActionsPrompt && elMap.isNotBlank()) {
                    bundle.appendLine()
                    bundle.appendLine("=== ЭЛЕМЕНТЫ НА СТРАНИЦЕ [$tid] ===")
                    bundle.appendLine(elMap)
                }
                bundle.appendLine()
            }

            if (readCount == 0 || bundle.isBlank()) {
                readerStatus.text = "Нет данных со страниц"
                setFormattedReaderText("Не удалось извлечь текст выбранных вкладок (убедитесь, что страницы загрузились).", formatMarkdown = false)
                return@launch
            }

            val actionSpec = if (allowActionsPrompt) {
                "\n\nЕсли задача требует действий на странице (клик по элементу, ввод текста в поиск, прокрутка или переход по ссылке), предложи их СТРОГО в конце ответа в JSON-блоке:\n```json\n{\"actions\":[{\"tabId\":\"${tabIds.first()}\",\"op\":\"click|type|scroll|open\",\"el\":1,\"text\":\"...\",\"submit\":true,\"reason\":\"почему\"}]}\n```\nБез согласия пользователя ничего само не выполнится."
            } else {
                ""
            }
            val fullPrompt = "Изучи прикреплённые данные открытых веб-вкладок.\nЗадача пользователя: $userTask$actionSpec"

            var finalResult: WebAiPoolManager.QueryResult? = null
            if (!provider.isApi) {
                val attRes = webAiPool.queryProvider(
                    provider = provider,
                    promptText = fullPrompt,
                    newChat = true,
                    attachmentName = "browser_pages_${System.currentTimeMillis() % 100000}.txt",
                    attachmentText = bundle.toString(),
                    onStatus = { st -> readerStatus.text = st },
                    onPartialText = { partial -> setFormattedReaderText(partial, formatMarkdown = true, isStreaming = true) }
                )
                if (attRes.ok || !attRes.noFileInput) {
                    finalResult = attRes
                }
            }
            if (finalResult == null) {
                val limit = (provider.recommendedMaxChars - 4_000).coerceAtLeast(16_000)
                val chunk = PromptBuilder.splitTextIntoChunks(bundle.toString(), limit).firstOrNull().orEmpty()
                val textPrompt = "$fullPrompt\n\n=== КОНТЕНТ СТРАНИЦ ===\n$chunk"
                finalResult = askSinglePrompt(provider, textPrompt, newChat = true)
            }

            if (finalResult.ok) {
                val modeTag = if (finalResult.attachedFile) "файл .txt" else "текст"
                TelemetryLogBuffer.record("WEBAI", "Pages ok (${provider.id}, $readCount tabs, $modeTag, ${finalResult.text.length} chars)")
                val proposed = if (allowActionsPrompt) AiActionPlan.parse(finalResult.text) else emptyList()
                pendingAiActions = proposed
                btnReaderExecuteActions.visibility = if (proposed.isNotEmpty()) {
                    btnReaderExecuteActions.text = "⚡ Действия (${proposed.size})"
                    View.VISIBLE
                } else {
                    View.GONE
                }
                readerStatus.text = if (proposed.isNotEmpty()) {
                    "Готово (${provider.name}) • Найдено действий: ${proposed.size} (нужно подтверждение)"
                } else {
                    "Готово (${provider.name}, $readCount вкладок, $modeTag)"
                }
                setFormattedReaderText(finalResult.text, formatMarkdown = true)
            } else {
                TelemetryLogBuffer.record("WEBAI", "Pages error (${provider.id}): ${finalResult.error}", isError = true)
                readerStatus.text = "Ошибка (${provider.name})"
                if (finalResult.needsManualTab && !provider.isApi) {
                    showManualAiAuthInReader(provider, finalResult.error)
                } else {
                    btnReaderOpenAiTab.visibility = View.GONE
                    setFormattedReaderText(finalResult.error, formatMarkdown = false)
                }
            }
        }
    }

    private fun showExecuteActionsConfirmDialog() {
        val actions = pendingAiActions
        if (actions.isEmpty()) return
        val defaultTab = actions.firstOrNull { it.targetTabId.isNotBlank() }?.targetTabId
            ?: lastActionTargetTabIds.firstOrNull()
            ?: activeTabIdForAi()

        val labels = actions.mapIndexed { idx, act -> "${idx + 1}. ${act.describe()}" }.toTypedArray()
        val checked = BooleanArray(actions.size) { true }

        AlertDialog.Builder(this)
            .setTitle("Разрешить действия на [$defaultTab]?")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("▶ Разрешить и выполнить") { _, _ ->
                val chosen = actions.filterIndexed { idx, _ -> checked[idx] }
                if (chosen.isNotEmpty()) {
                    executeApprovedActions(chosen, defaultTab)
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun executeApprovedActions(actions: List<AiActionPlan.ProposedAction>, targetTabId: String) {
        val wv = resolveTabWebView(targetTabId)
        closeReader()
        if (targetTabId == "youtube") {
            switchToYouTube()
        } else if (browserTabs.getTab(targetTabId) != null) {
            switchToCustomTab(targetTabId)
        }

        lifecycleScope.launch {
            val report = mutableListOf<String>()
            for (act in actions) {
                val deferred = CompletableDeferred<String?>()
                mainHandler.post {
                    wv.evaluateJavascript(pageReaderJs()) {
                        wv.evaluateJavascript(
                            "window.__tubePilotPageReader.executeAction(${act.toJsCallJson()})",
                            { res -> deferred.complete(res) }
                        )
                    }
                }
                val raw = withTimeoutOrNull(4_000L) { deferred.await() } ?: "{}"
                TelemetryLogBuffer.record("PAGE_ACT", "$targetTabId: ${act.op} -> $raw")
                report += "${act.describe()} → ok"
                delay(650L)
            }
            toast("Выполнено шагов: ${report.size}")
        }
    }

    private suspend fun fetchTranscriptViaInnerTube(videoId: String, title: String): JSONObject {
        val tr = withContext(Dispatchers.IO) {
            YouTubeTranscriptClient.fetchTranscript(
                httpClient = streamHttpClient,
                innerTubeClient = nativeYoutube.innerTubeClient,
                cookieProvider = {
                    runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
                },
                videoId = videoId,
                fallbackTitle = title,
                preferredLang = "ru",
                includeTimestamps = prefs.includeTimestamps,
                translateToTarget = true
            )
        }
        return tr.toTranscriptJson()
    }

    private fun summarizeVideoByIdFromFeed(
        videoId: String,
        rawTitle: String,
        rawUrl: String,
        customTask: String = PromptBuilder.CLASSIC_SUMMARY_TASK,
        preset: String = "tldr",
        forceRefresh: Boolean = false
    ) {
        val cleanVid = videoId.trim()
        if (cleanVid.isBlank()) return
        if (!isMainYouTubeVisible() && !isAnyNativeYouTubeVisible()) switchToYouTube()
        closeTvMenu()

        val title = rawTitle.trim().ifBlank { "YouTube видео" }
        val videoUrl = rawUrl.trim().ifBlank { "https://www.youtube.com/watch?v=$cleanVid" }
        activeFeedVideoUrl = videoUrl
        activeReaderVideoId = cleanVid
        activeSummaryPreset = preset
        lastSummaryTask = customTask
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)

        if (!forceRefresh) {
            val cachedSummary = summaryCache.get(cleanVid, provider.id, preset)
            if (cachedSummary != null) {
                openReader(
                    title = "${cachedSummary.providerName}: ${cachedSummary.title.ifBlank { title }}",
                    body = cachedSummary.text,
                    status = "Пульт: ◀▶ выбор • OK — нажать • BACK — к роликам",
                    showSendToAi = false,
                    showRefresh = true,
                    showChips = true,
                    dockable = true
                )
                activeReaderVideoId = cleanVid
                activeReaderKind = "ai"
                updateReaderPresetChipsUi(preset)
                btnReaderOpenVideo.visibility = View.VISIBLE
                focusReaderPresetResult(preset)
                return
            }
        }

        val cachedTr = transcriptCache[cleanVid]
        if (cachedTr != null && cachedTr.optBoolean("ok", false)) {
            lastTranscriptJson = cachedTr
            summarizeTranscript(cachedTr, customTask, forceRefresh = forceRefresh, preset = preset)
            btnReaderOpenVideo.visibility = View.VISIBLE
            return
        }

        openReader(
            title = "Суть: $title",
            body = "Извлечение субтитров ролика из ленты...",
            status = "Получение субтитров без открытия ролика...",
            showSendToAi = false,
            showRefresh = true,
            showChips = true,
            dockable = true
        )
        activeReaderVideoId = cleanVid
        activeReaderKind = "ai"
        updateReaderPresetChipsUi(preset)
        btnReaderOpenVideo.visibility = View.VISIBLE

        lifecycleScope.launch {
            val res: JSONObject? = if (isAnyNativeYouTubeVisible() || youtubeWebView.url.isNullOrBlank()) {
                fetchTranscriptViaInnerTube(cleanVid, title)
            } else {
                val reqId = "feedtr_${seq.getAndIncrement()}"
                val deferred = CompletableDeferred<JSONObject>()
                transcriptCallbacks[reqId] = deferred

                youtubeWebView.evaluateJavascript(extractorJs(), null)
                youtubeWebView.evaluateJavascript(
                    "window.__tubePilotExtractor.runYouTubeTranscriptForVideo(${JSONObject.quote(reqId)}, ${JSONObject.quote(cleanVid)}, ${JSONObject.quote(title)}, ${prefs.includeTimestamps}, true);",
                    null
                )

                val webRes = withTimeoutOrNull(18_000L) { deferred.await() }
                transcriptCallbacks.remove(reqId)
                webRes
            }

            if (res == null || !res.optBoolean("ok", false)) {
                val err = res?.optString("error")?.ifBlank { null }
                    ?: "Не удалось получить субтитры этого ролика (возможно, у видео нет субтитров)."
                TelemetryLogBuffer.record("TRANSCRIPT", "Feed $cleanVid error: $err", isError = true)
                readerStatus.text = "Субтитры не найдены"
                setFormattedReaderText(err, formatMarkdown = false)
                return@launch
            }

            lastTranscriptJson = res
            transcriptCache[cleanVid] = res
            applyBadgeUi()
            summarizeTranscript(res, customTask, forceRefresh = forceRefresh, preset = preset)
            btnReaderOpenVideo.visibility = View.VISIBLE
        }
    }

    private fun readCurrentTranscript(
        sendToAiAfter: Boolean,
        customQuestion: String? = null,
        forceRefresh: Boolean = false,
        preset: String = "full"
    ) {
        if (!isMainYouTubeVisible() && !isAnyNativeYouTubeVisible()) {
            switchToYouTube()
        }
        closeTvMenu()
        activeFeedVideoUrl = ""

        val nativeVid = activeNativeVideoItem()
        val activeVideoId = nativeVid?.videoId?.takeIf { it.isNotBlank() }
            ?: extractVideoIdFromUrl(youtubeWebView.url.orEmpty())
        val fallbackTitle = nativeVid?.title?.ifBlank { null }
            ?: youtubeWebView.title?.replace(Regex("\\s*-\\s*YouTube$"), "")?.trim().orEmpty().ifBlank { "YouTube видео" }
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        val task = customQuestion?.takeIf { it.isNotBlank() } ?: PromptBuilder.DEFAULT_SUMMARY_TASK
        if (sendToAiAfter) {
            lastSummaryTask = task
            activeSummaryPreset = preset
        }

        // Fast Gemini-style instant hit from persistent disk cache
        if (sendToAiAfter && !forceRefresh && preset != "ask" && activeVideoId.isNotBlank()) {
            val cachedSummary = summaryCache.get(activeVideoId, provider.id, preset)
            if (cachedSummary != null) {
                val title = cachedSummary.title.ifBlank {
                    youtubeWebView.title?.replace(Regex("\\s*-\\s*YouTube$"), "")?.trim().orEmpty().ifBlank { "YouTube видео" }
                }
                openReader(
                    title = "${cachedSummary.providerName}: $title",
                    body = cachedSummary.text,
                    status = "Из кэша (${cachedSummary.providerName}, ${cachedSummary.modeTag}) • [MM:SS] кликабельны",
                    showSendToAi = false,
                    showRefresh = true,
                    showChips = true,
                    dockable = true
                )
                activeReaderVideoId = activeVideoId
                activeReaderKind = "ai"
                updateReaderPresetChipsUi(preset)
                focusReaderPresetResult(preset)
                return
            }
        }

        // Instant hit from background-prefetched transcript cache
        if (activeVideoId.isNotBlank() && !forceRefresh) {
            val prefetched = transcriptCache[activeVideoId]
            if (prefetched != null && prefetched.optBoolean("ok", false)) {
                lastTranscriptJson = prefetched
                if (!sendToAiAfter) {
                    val title = prefetched.optString("title", "YouTube видео")
                    val text = prefetched.optString("text", "")
                    val source = prefetched.optString("source", "")
                    val lang = prefetched.optString("language", "")
                    openReader(
                        title = "Транскрипт: $title",
                        body = text,
                        status = "Источник: $source • Язык: ${lang.ifBlank { "auto" }} • ${text.length} симв.",
                        showSendToAi = true,
                        showChips = true,
                        dockable = true
                    )
                    activeReaderVideoId = activeVideoId
                    activeReaderKind = "transcript"
                    updateReaderPresetChipsUi(null)
                } else {
                    summarizeTranscript(prefetched, task, forceRefresh = false, preset = preset)
                }
                return
            }
        }

        openReader(
            title = "Транскрипт YouTube",
            body = "Извлечение субтитров из открытого видео YouTube...",
            status = "Чтение captionTracks / youtubei / DOM...",
            showSendToAi = false,
            showRefresh = sendToAiAfter,
            showChips = sendToAiAfter,
            dockable = true
        )
        if (!sendToAiAfter) {
            activeReaderKind = "transcript"
        }

        lifecycleScope.launch {
            val res: JSONObject? = if ((isAnyNativeYouTubeVisible() || youtubeWebView.url.isNullOrBlank()) && activeVideoId.isNotBlank()) {
                fetchTranscriptViaInnerTube(activeVideoId, fallbackTitle)
            } else {
                val reqId = "tr_${seq.getAndIncrement()}"
                val deferred = CompletableDeferred<JSONObject>()
                transcriptCallbacks[reqId] = deferred

                youtubeWebView.evaluateJavascript(extractorJs(), null)
                youtubeWebView.evaluateJavascript(
                    "window.__tubePilotExtractor.runYouTubeTranscript(${JSONObject.quote(reqId)}, ${prefs.includeTimestamps});",
                    null
                )

                val webRes = withTimeoutOrNull(18_000L) { deferred.await() }
                transcriptCallbacks.remove(reqId)
                webRes
            }

            if (res == null || !res.optBoolean("ok", false)) {
                val err = res?.optString("error")?.ifBlank { null }
                    ?: "Не удалось получить субтитры YouTube (откройте ролик с субтитрами)."
                TelemetryLogBuffer.record("TRANSCRIPT", err, isError = true)
                readerStatus.text = "Ошибка извлечения"
                readerStatus.visibility = View.VISIBLE
                setFormattedReaderText(err, formatMarkdown = false)
                return@launch
            }

            lastTranscriptJson = res
            val extractedVid = res.optString("videoId", activeVideoId)
            if (extractedVid.isNotBlank()) transcriptCache[extractedVid] = res
            applyBadgeUi()

            val title = res.optString("title", "YouTube видео")
            val text = res.optString("text", "")
            val source = res.optString("source", "")
            val lang = res.optString("language", "")
            TelemetryLogBuffer.record("TRANSCRIPT", "Extracted ${text.length} chars via $source ($lang)")

            if (!sendToAiAfter) {
                readerTitle.text = "Транскрипт: $title"
                readerStatus.text = "Источник: $source • Язык: ${lang.ifBlank { "auto" }} • ${text.length} симв. • [MM:SS] кликабельны"
                readerStatus.visibility = View.VISIBLE
                setFormattedReaderText(text, formatMarkdown = true)
                btnReaderSendToAi.visibility = View.VISIBLE
                readerChipsBar.visibility = View.VISIBLE
            } else {
                summarizeTranscript(res, task, forceRefresh = forceRefresh, preset = preset)
            }
        }
    }

    private fun summarizeTranscript(
        transcriptObj: JSONObject,
        userTask: String,
        forceRefresh: Boolean = false,
        preset: String = "full"
    ) {
        activeAiJob?.cancel()
        bgSummarizeJob?.cancel()
        val provider = WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl)
        val title = transcriptObj.optString("title", "YouTube видео")
        val url = transcriptObj.optString("url", "")
        val videoId = transcriptObj.optString("videoId", "").ifBlank { "youtube" }
        val fullText = transcriptObj.optString("text", "")
        lastSummaryTask = userTask
        activeSummaryPreset = preset

        if (!forceRefresh && preset != "ask" && videoId != "youtube") {
            val cached = summaryCache.get(videoId, provider.id, preset)
            if (cached != null) {
                openReader(
                    title = "${cached.providerName}: $title",
                    body = cached.text,
                    status = "Из кэша (${cached.providerName}, ${cached.modeTag}) • Нажмите [MM:SS] для перемотки",
                    showSendToAi = false,
                    showRefresh = true,
                    showChips = true,
                    dockable = true
                )
                activeReaderVideoId = videoId
                activeReaderKind = "ai"
                updateReaderPresetChipsUi(preset)
                focusReaderPresetResult(preset)
                return
            }
        }

        openReader(
            title = "${provider.name}: $title",
            body = "Подготовка запроса к ${provider.name}...",
            status = "Подключение к ${provider.name}...",
            showSendToAi = false,
            showRefresh = true,
            showChips = true,
            dockable = true
        )
        activeReaderVideoId = videoId
        activeReaderKind = "ai"
        updateReaderPresetChipsUi(preset)

        activeAiJob = lifecycleScope.launch {
            if (fullText.isBlank()) {
                readerStatus.text = "Пустой транскрипт"
                setFormattedReaderText("Текст субтитров пуст.", formatMarkdown = false)
                return@launch
            }

            // 1. Reuse open chat thread for follow-ups on the same video when transcript/session is active
            val canReuseThread = !forceRefresh &&
                videoId != "youtube" &&
                activeAiThreadVideoId == videoId &&
                activeAiThreadProviderId == provider.id &&
                (!provider.isApi || directApiClient.canReuseSession(videoId, prefs.apiBaseUrl, prefs.apiModel))

            var finalResult: WebAiPoolManager.QueryResult? = null
            if (!provider.isApi) {
                if (canReuseThread) {
                    val followPrompt = "По этому же видео («$title»), опираясь на уже загруженный транскрипт:\n$userTask"
                    val followRes = webAiPool.queryProvider(
                        provider = provider,
                        promptText = followPrompt,
                        newChat = false,
                        onStatus = { st -> readerStatus.text = st },
                        onPartialText = { partial -> setFormattedReaderText(partial, formatMarkdown = true, isStreaming = true) }
                    )
                    if (followRes.ok) {
                        finalResult = followRes
                    }
                }
                if (finalResult == null) {
                    val fileContent = buildString {
                        appendLine("YouTube: $title")
                        if (url.isNotBlank()) appendLine("URL: $url")
                        appendLine()
                        append(fullText)
                    }
                    val filePrompt = buildString {
                        appendLine("Изучи прикреплённый файл транскрипта видео YouTube («$title»${if (url.isNotBlank()) ", $url" else ""}) целиком.")
                        append("Задача: $userTask")
                    }
                    val attRes = webAiPool.queryProvider(
                        provider = provider,
                        promptText = filePrompt,
                        newChat = true,
                        attachmentName = "transcript_$videoId.txt",
                        attachmentText = fileContent,
                        onStatus = { st -> readerStatus.text = st },
                        onPartialText = { partial -> setFormattedReaderText(partial, formatMarkdown = true, isStreaming = true) }
                    )
                    if (attRes.ok || !attRes.noFileInput) {
                        finalResult = attRes
                    }
                }
            }

            // 2. Fallback to Direct API or multi-part / Map-Reduce chunks when prompt exceeds safe limit
            if (finalResult == null) {
                val chunkLimit = PromptBuilder.computeSingleTurnCharLimit(
                    isApi = provider.isApi,
                    recommendedMaxChars = provider.recommendedMaxChars,
                    baseUrl = prefs.apiBaseUrl,
                    model = prefs.apiModel
                )
                val chunks = PromptBuilder.splitTextIntoChunks(fullText, (chunkLimit * 0.78).toInt().coerceAtLeast(24_000))
                finalResult = if (provider.isApi && canReuseThread) {
                    val followPrompt = PromptBuilder.buildFollowUpPrompt(userTask)
                    askSinglePrompt(provider, followPrompt, newChat = false, sessionKey = videoId)
                } else if (fullText.length <= chunkLimit) {
                    val prompt = PromptBuilder.buildTranscriptPrompt(title, url, fullText, userTask)
                    askSinglePrompt(provider, prompt, newChat = true, sessionKey = videoId)
                } else if (fullText.length <= 280_000 && chunks.size <= 4) {
                    var failed: WebAiPoolManager.QueryResult? = null
                    var finalRes: WebAiPoolManager.QueryResult? = null
                    for (i in chunks.indices) {
                        val isLast = (i == chunks.lastIndex)
                        readerStatus.text = "Передаю полный транскрипт: часть ${i + 1} из ${chunks.size}..."
                        val partPrompt = if (isLast) {
                            PromptBuilder.buildContinuationFinalPrompt(i + 1, chunks.size, title, url, chunks[i], userTask)
                        } else {
                            PromptBuilder.buildContinuationPartPrompt(i + 1, chunks.size, title, chunks[i])
                        }
                        val partRes = askSinglePrompt(provider, partPrompt, newChat = (i == 0), sessionKey = videoId)
                        if (!partRes.ok) {
                            failed = partRes
                            break
                        }
                        if (isLast) finalRes = partRes
                    }
                    failed ?: finalRes ?: WebAiPoolManager.QueryResult(ok = false, error = "Ошибка многочастной передачи")
                } else {
                    val partials = mutableListOf<String>()
                    var failed: WebAiPoolManager.QueryResult? = null
                    val mrSessionKey = "${videoId}_mr"
                    for (i in chunks.indices) {
                        readerStatus.text = "Map-Reduce: часть ${i + 1} из ${chunks.size} (${provider.name})..."
                        val mapPrompt = PromptBuilder.buildMapPrompt(title, url, i, chunks.size, chunks[i])
                        val partRes = askSinglePrompt(provider, mapPrompt, newChat = (i == 0), sessionKey = mrSessionKey)
                        if (!partRes.ok) {
                            failed = partRes
                            break
                        }
                        partials.add(partRes.text)
                        setFormattedReaderText(
                            partials.mapIndexed { idx, txt -> "## Часть ${idx + 1}\n$txt" }.joinToString("\n\n"),
                            formatMarkdown = true,
                            isStreaming = true
                        )
                    }
                    if (failed != null) {
                        failed
                    } else {
                        readerStatus.text = "Map-Reduce: финальный синтез (${provider.name})..."
                        val reducePrompt = PromptBuilder.buildReducePrompt(title, url, partials, userTask)
                        askSinglePrompt(provider, reducePrompt, newChat = false, sessionKey = mrSessionKey)
                    }
                }
            }

            if (finalResult.ok) {
                val modeTag = if (finalResult.attachedFile) "файл .txt" else if (canReuseThread) "диалог" else "текст"
                TelemetryLogBuffer.record("WEBAI", "Query ok (${provider.id}, $modeTag, ${finalResult.text.length} chars)")
                if (videoId != "youtube") {
                    activeAiThreadVideoId = videoId
                    activeAiThreadProviderId = provider.id
                }
                if (preset != "ask" && videoId != "youtube") {
                    summaryCache.put(
                        SummaryCacheStore.Entry(
                            key = SummaryCacheStore.makeKey(videoId, provider.id, preset),
                            videoId = videoId,
                            providerId = provider.id,
                            providerName = provider.name,
                            title = title,
                            url = url,
                            text = finalResult.text,
                            modeTag = modeTag,
                            updatedAtMs = System.currentTimeMillis()
                        )
                    )
                    applyBadgeUi()
                }
                readerStatus.text = if (preset == "tldr") {
                    "Пульт: ◀▶ выбор кнопки • OK — нажать • BACK — к роликам"
                } else {
                    "Готово (${provider.name}, $modeTag) • Нажмите [MM:SS] или ↓↑ для чтения"
                }
                setFormattedReaderText(finalResult.text, formatMarkdown = true)
                focusReaderPresetResult(preset)
                if (prefs.autoReadTts) {
                    toggleTtsReading()
                }
            } else {
                TelemetryLogBuffer.record("WEBAI", "Query error (${provider.id}): ${finalResult.error}", isError = true)
                readerStatus.text = "Ошибка (${provider.name})"
                if (finalResult.needsManualTab && !provider.isApi) {
                    showManualAiAuthInReader(provider, finalResult.error)
                } else {
                    btnReaderOpenAiTab.visibility = View.GONE
                    setFormattedReaderText(finalResult.error, formatMarkdown = false)
                }
            }
        }
    }

    private fun showManualAiAuthInReader(provider: WebAiProvider, rawError: String) {
        pendingManualAiProviderId = provider.id
        btnReaderOpenAiTab.text = "🔑 Войти в ${provider.name}"
        btnReaderOpenAiTab.visibility = View.VISIBLE
        val guidance = buildString {
            appendLine("### Требуется ручной вход или проверка (${provider.name})")
            appendLine()
            appendLine(rawError)
            appendLine()
            appendLine("#### Как удобно пройти на ТВ-приставке:")
            appendLine("1. Нажмите кнопку **🔑 Войти в ${provider.name}** выше — откроется страница входа в привычном **D-Pad режиме** (перемещайтесь по кнопкам и полям обычными стрелками пульта).")
            appendLine("2. Для ввода Email/пароля нажмите **OK** на поле или используйте **⌨️ Ввод с телефона по QR** в Меню → Вход/поиск.")
            appendLine("3. Если появится **капча с ползунком**: перейдите стрелкой Вверх на кнопку **🖱** (или нажмите **Меню → 🖐 Мышь**), наведите курсор на ползунок, **удерживайте OK (~0.5 сек)** для **🖐 Захвата**, сдвиньте стрелками **◀ / ▶** и нажмите **OK**, чтобы отпустить.")
            appendLine("4. После входа нажмите **◀ Назад** к YouTube и **↻ Обновить** в этой панели.")
        }
        setFormattedReaderText(guidance, formatMarkdown = true)
        mainHandler.post { btnReaderOpenAiTab.requestFocus() }
    }

    private fun openAiProviderForManualAuth(provider: WebAiProvider) {
        if (readerOverlay.visibility == View.VISIBLE) closeReader()
        closeTvModal()
        closeTvMenu()
        prefs.selectedProviderId = provider.id
        switchToProviderTab(provider)
        prefs.navMode = NavMode.SPATIAL
        applyToolbarUi()
        applyNavModeUi()
        updateMenuLabels()
        TelemetryLogBuffer.record("WEBAI", "Opened manual auth tab for ${provider.id} with SPATIAL D-Pad mode")
        toast("Стрелками D-Pad выберите вход. Когда появится капча — включите 🖱 наверху (или ☰ → 🖐 Мышь)")
    }

    private suspend fun askSinglePrompt(
        provider: WebAiProvider,
        prompt: String,
        newChat: Boolean,
        sessionKey: String? = null
    ): WebAiPoolManager.QueryResult {
        if (provider.isApi) {
            val rawBase = prefs.apiBaseUrl.trim()
            val isOrPreset = provider.id == "openrouter_free"
            val effBase = if (isOrPreset && !rawBase.contains("openrouter.ai", ignoreCase = true)) {
                "https://openrouter.ai/api/v1"
            } else {
                rawBase
            }
            val effModel = if (isOrPreset && prefs.apiModel.isBlank()) "auto:free" else prefs.apiModel
            val autoBestFree = OpenRouterFreeSelector.shouldUseAutoBestFree(
                baseUrl = effBase,
                model = effModel,
                autoFlag = isOrPreset || prefs.openRouterAutoBestFree
            )
            readerStatus.text = if (newChat || sessionKey.isNullOrBlank()) {
                "Отправка в Direct API (${if (autoBestFree) "OpenRouter Авто :free" else effModel})..."
            } else {
                "Продолжение диалога Direct API (${effModel})..."
            }
            val apiRes = directApiClient.streamSession(
                threadKey = sessionKey,
                baseUrl = effBase,
                apiKey = prefs.apiKey,
                model = effModel,
                prompt = prompt,
                newChat = newChat,
                autoBestFreeOpenRouter = autoBestFree,
                onStatus = { st -> mainHandler.post { readerStatus.text = st } },
                onPartialText = { partial ->
                    mainHandler.post {
                        if (partial.isNotBlank()) {
                            setFormattedReaderText(partial, formatMarkdown = true, isStreaming = true)
                        }
                    }
                }
            )
            return apiRes.fold(
                onSuccess = { WebAiPoolManager.QueryResult(ok = true, text = it.text) },
                onFailure = { WebAiPoolManager.QueryResult(ok = false, error = it.message ?: "Ошибка API") }
            )
        }
        return webAiPool.queryProvider(
            provider = provider,
            promptText = prompt,
            newChat = newChat,
            onStatus = { st -> readerStatus.text = st },
            onPartialText = { partial -> setFormattedReaderText(partial, formatMarkdown = true, isStreaming = true) }
        )
    }

    private fun showOpenUrlDialog(defaultNewTab: Boolean = false, prefillUrl: String = "") {
        val dp = resources.displayMetrics.density
        val bodyViews = mutableListOf<View>()
        val focusables = mutableListOf<View>()

        val input = EditText(this).apply {
            id = View.generateViewId()
            hint = "Запрос (Google / Яндекс / Ozon / WB / YouTube) или URL (site.ru)"
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            textSize = 14f
            if (prefillUrl.isNotBlank()) {
                setText(prefillUrl)
                setSelection(prefillUrl.length)
            }
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
            setOnClickListener { showSoftKeyboardFor(this) }
        }
        bodyViews += input
        focusables += input

        var userTouchedBypassCheck = false
        val cbDirectBypass = CheckBox(this).apply {
            id = View.generateViewId()
            text = "🌐 Мимо VPN напрямую (TunXBox Защита РФ / прямое правило)"
            isChecked = prefillUrl.isNotBlank() && SearchUrlResolver.isRussianDomain(prefillUrl)
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setBackgroundResource(R.drawable.tv_button_bg)
            setPadding((10 * dp).toInt(), (8 * dp).toInt(), (10 * dp).toInt(), (8 * dp).toInt())
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
            setOnClickListener { userTouchedBypassCheck = true }
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!userTouchedBypassCheck) {
                    cbDirectBypass.isChecked = SearchUrlResolver.isRussianDomain(s?.toString().orEmpty())
                }
            }
        })
        bodyViews += cbDirectBypass
        focusables += cbDirectBypass

        bodyViews += TextView(this).apply {
            text = "Быстрый переход (в отдельной вкладке):"
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_secondary))
            setPadding(0, (2 * dp).toInt(), 0, (6 * dp).toInt())
        }

        val quickLinks = listOf(
            Triple("G Google", "https://www.google.com/", false),
            Triple("Я Яндекс", "https://ya.ru/", true),
            Triple("DuckDuckGo", "https://duckduckgo.com/", false),
            Triple("Ozon", "https://www.ozon.ru/", true),
            Triple("Wildberries", "https://www.wildberries.ru/", true),
            Triple("Avito", "https://www.avito.ru/", true),
            Triple("hh.ru", "https://hh.ru/", true),
            Triple("DeepSeek", "https://chat.deepseek.com/", false),
            Triple("Claude", "https://claude.ai/new", false),
            Triple("ChatGPT", "https://chatgpt.com/", false),
            Triple("Gemini", "https://gemini.google.com/app", false),
            Triple("Perplexity", "https://www.perplexity.ai/", false)
        )
        val quickRowContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        // Build 3 clean rows of 4 TV-focusable buttons (vertical chain links across rows)
        val rowLists = mutableListOf<List<Button>>()
        quickLinks.chunked(4).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * dp).toInt() }
            }
            val rowBtns = mutableListOf<Button>()
            chunk.forEachIndexed { idx, (title, url, directRu) ->
                val chip = createModalButton(title) {
                    closeTvModal()
                    closeTvMenu()
                    openNewBrowserTab(url, directBypass = cbDirectBypass.isChecked || directRu)
                }.apply {
                    textSize = 12f
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (idx < chunk.size - 1) marginEnd = (6 * dp).toInt()
                    }
                }
                row.addView(chip)
                rowBtns += chip
            }
            rowBtns.forEachIndexed { i, b ->
                if (i > 0) b.nextFocusLeftId = rowBtns[i - 1].id
                if (i < rowBtns.size - 1) b.nextFocusRightId = rowBtns[i + 1].id
            }
            rowLists += rowBtns
            quickRowContainer.addView(row)
        }
        rowLists.forEach { r -> r.firstOrNull()?.let { focusables += it } }
        bodyViews += quickRowContainer

        val btnYandex = createModalButton("Я Яндекс") {
            val raw = input.text.toString().trim()
            val target = SearchUrlResolver.resolve(raw, SearchTarget.YANDEX)
            val bypass = cbDirectBypass.isChecked || SearchUrlResolver.isRussianDomain(target)
            closeTvModal()
            closeTvMenu()
            openNewBrowserTab(target, directBypass = bypass)
        }
        val btnGoogle = createModalButton("G Google") {
            val raw = input.text.toString().trim()
            val target = SearchUrlResolver.resolve(raw, SearchTarget.GOOGLE)
            closeTvModal()
            closeTvMenu()
            openNewBrowserTab(target, directBypass = cbDirectBypass.isChecked)
        }
        val btnUrlOrTab = createModalButton("+ URL") {
            val raw = input.text.toString().trim()
            val target = SearchUrlResolver.resolve(raw, SearchTarget.DIRECT_URL)
            val bypass = cbDirectBypass.isChecked || SearchUrlResolver.isRussianDomain(target)
            closeTvModal()
            closeTvMenu()
            openNewBrowserTab(target, directBypass = bypass)
        }
        val btnYt = createModalButton("▶ YouTube") {
            val raw = input.text.toString().trim()
            hideSoftKeyboard(input)
            closeTvModal()
            if (raw.isNotEmpty()) {
                closeTvMenu()
                switchToYouTube()
                youtubeWebView.loadUrl(SearchUrlResolver.resolve(raw, SearchTarget.YOUTUBE))
            }
        }
        val btnVoice = createModalButton("🎙 Голос") {
            hideSoftKeyboard(input)
            launchVoiceSearch(input)
        }
        val btnQrType = createModalButton("⌨️ QR") {
            hideSoftKeyboard(input)
            showRemotePhoneInputModal()
        }
        val btnCancel = createModalButton("Отмена") { closeTvModal() }

        input.setOnEditorActionListener { _, actionId, keyEvent ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_GO ||
                actionId == EditorInfo.IME_ACTION_DONE ||
                (keyEvent != null && keyEvent.keyCode == KeyEvent.KEYCODE_ENTER && keyEvent.action == KeyEvent.ACTION_UP)
            ) {
                if (defaultNewTab) btnGoogle.performClick() else btnYt.performClick()
                true
            } else {
                false
            }
        }

        val footer = if (defaultNewTab) {
            listOf(btnGoogle, btnYandex, btnUrlOrTab, btnYt, btnVoice, btnCancel)
        } else {
            listOf(btnYt, btnGoogle, btnYandex, btnVoice, btnQrType, btnCancel)
        }
        openTvModal(
            title = if (defaultNewTab) "Новая вкладка: поиск или URL" else "Поиск (YouTube / Google / Яндекс / URL)",
            bodyViews = bodyViews,
            focusChain = focusables,
            footerButtons = footer,
            initialFocus = input
        )
    }

    private fun showAskVideoDialog() {
        val dp = resources.displayMetrics.density
        val bodyViews = mutableListOf<View>()
        val focusables = mutableListOf<View>()
        val input = EditText(this).apply {
            id = View.generateViewId()
            hint = "Например: Какие 3 главных вывода делает автор?"
            setSingleLine(true)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        bodyViews += input
        focusables += input

        val presets = listOf(
            "💡 3 главных вывода автора" to "Какие 3 главных вывода делает автор? Ответь кратко.",
            "📊 Цифры, даты и факты" to "Выпиши все конкретные цифры, даты, цены и факты из видео.",
            "⚖️ Аргументы ЗА и ПРОТИВ" to "Какие основные аргументы за и против звучат в ролике?"
        )
        presets.forEach { (label, query) ->
            val btn = createModalButton(label) {
                closeTvModal()
                readCurrentTranscript(sendToAiAfter = true, customQuestion = query, preset = "ask")
            }.apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (6 * dp).toInt() }
            }
            bodyViews += btn
            focusables += btn
        }

        val btnAsk = createModalButton("💬 Спросить ИИ") {
            val q = input.text.toString().trim()
            if (q.isNotEmpty()) {
                closeTvModal()
                readCurrentTranscript(sendToAiAfter = true, customQuestion = q, preset = "ask")
            } else {
                toast("Введите вопрос или выберите шаблон")
            }
        }
        val btnCancel = createModalButton("Отмена") { closeTvModal() }
        openTvModal(
            title = "Вопрос ИИ по текущему видео",
            bodyViews = bodyViews,
            focusChain = focusables,
            footerButtons = listOf(btnAsk, btnCancel),
            initialFocus = input
        )
    }

    private fun showSummaryHistoryDialog() {
        val items = summaryCache.listRecent()
        if (items.isEmpty()) {
            showTvChoiceModal(
                title = "📚 История саммари",
                subtitle = "Сохранённых конспектов пока нет.\n\nНажмите «✨ Саммари» или «✨ ИИ» на любом видео с субтитрами — готовые ответы будут автоматически сохраняться здесь для мгновенного повторного просмотра.",
                options = emptyList()
            )
            return
        }
        val labels = items.map { entry ->
            val shortPreview = entry.text.replace(Regex("[#*]"), "").replace(Regex("\\s+"), " ").trim().take(72)
            "${entry.title}\n[${entry.providerName}] $shortPreview…"
        }

        showTvChoiceModal(
            title = "📚 История саммари (${items.size})",
            options = labels.mapIndexed { idx, text ->
                text to {
                    val picked = items[idx]
                    closeTvModal()
                    closeTvMenu()
                    openReader(
                        title = "${picked.providerName}: ${picked.title}",
                        body = picked.text,
                        status = "Из истории (${picked.providerName}, ${picked.modeTag}) • [MM:SS] кликабельны",
                        showSendToAi = false,
                        showRefresh = picked.url.isNotBlank(),
                        showChips = true,
                        dockable = true
                    )
                }
            },
            footerActions = listOf(
                "🗑 Очистить" to {
                    summaryCache.clear()
                    applyBadgeUi()
                    toast("История саммари очищена")
                    closeTvModal()
                }
            )
        )
    }

    private fun showShownVideosDialog() {
        val all = prefs.getShownVideos()
        if (all.isEmpty()) {
            showTvChoiceModal(
                title = "📒 Журнал показанных роликов",
                subtitle = "Журнал пока пуст.\n\nВсе ролики, которые показываются в лентах «Главная», «Подписки», «Поиск» и «Похожие», будут автоматически сохраняться здесь для быстрого поиска.",
                options = emptyList()
            )
            return
        }
        val dp = resources.displayMetrics.density
        val bodyViews = mutableListOf<View>()
        val focusables = mutableListOf<View>()
        val etSearch = EditText(this).apply {
            id = View.generateViewId()
            hint = "Поиск по названию, каналу или разделу..."
            setSingleLine(true)
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setHintTextColor(0xFF64748B.toInt())
            setBackgroundResource(R.drawable.tv_input_bg)
            setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
            isFocusable = true
            isFocusableInTouchMode = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }
        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val tvCount = TextView(this).apply {
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_secondary))
            setPadding(0, 0, 0, (6 * dp).toInt())
        }
        fun renderMatches(q: String) {
            listBox.removeAllViews()
            focusables.clear()
            focusables += etSearch
            val matches = YouTubeFeedParser.filterVideosByQuery(all, q).take(80)
            tvCount.text = if (q.isBlank()) "Показано последних: ${matches.size} из ${all.size}"
            else "Найдено: ${matches.size} (показано до 80) из ${all.size}"
            matches.forEach { item ->
                val sub = listOf(item.channelName, item.metaText).filter { it.isNotBlank() }.joinToString(" • ")
                val btn = createModalButton("${item.title}\n$sub") {
                    closeTvModal()
                    closeTvMenu()
                    when (activePaneId) {
                        "leanback_yt" -> leanbackYoutube.openVideo(item)
                        "native_yt" -> nativeYoutube.openVideo(item)
                        else -> {
                            switchToYouTube()
                            youtubeWebView.loadUrl(item.watchUrl)
                        }
                    }
                }.apply {
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = (6 * dp).toInt() }
                }
                listBox.addView(btn)
                focusables += btn
            }
        }
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = renderMatches(s?.toString().orEmpty())
        })
        bodyViews += etSearch
        bodyViews += tvCount
        bodyViews += listBox
        renderMatches("")

        val btnClearLog = createModalButton("🗑 Очистить") {
            prefs.clearShownVideos()
            toast("Журнал показанных роликов очищен")
            closeTvModal()
        }
        val btnClose = createModalButton("Закрыть") { closeTvModal() }
        openTvModal(
            title = "📒 Журнал показанных роликов (${all.size})",
            bodyViews = bodyViews,
            focusChain = focusables,
            footerButtons = listOf(btnClearLog, btnClose),
            initialFocus = etSearch
        )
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
        }

        showTvChoiceModal(
            title = "Провайдер ИИ",
            options = labels.mapIndexed { which, text ->
                text to {
                    val picked = providers[which]
                    prefs.selectedProviderId = picked.id
                    updateMenuLabels()
                    refreshMenuStatus()
                    if (!picked.isApi) {
                        showTvChoiceModal(
                            title = picked.name,
                            subtitle = "Выбран как активный ИИ. Открыть его вкладку на экран (для входа или диалога)?",
                            options = listOf(
                                "🔑 Открыть для входа (D-Pad пульт)" to {
                                    openAiProviderForManualAuth(picked)
                                },
                                "🚀 Открыть вкладку как обычно" to {
                                    closeTvModal()
                                    switchToProviderTab(picked)
                                    closeTvMenu()
                                },
                                "⏳ Оставить в фоне" to {
                                    closeTvModal()
                                }
                            )
                        )
                    } else {
                        closeTvModal()
                    }
                }
            }
        )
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
                    }

                    showTvChoiceModal(
                        title = "Профили TunXBox",
                        options = labels.mapIndexed { idx, text ->
                            text to {
                                closeTvModal()
                                switchTunXboxProfile(profiles[idx])
                            }
                        }
                    )
                },
                onFailure = { err ->
                    TelemetryLogBuffer.record("TUNXBOX", "Profiles error: ${err.message}", isError = true)
                    showTvChoiceModal(
                        title = "TunXBox недоступен",
                        subtitle = err.message ?: "Не удалось подключиться к ${prefs.tunXboxBaseUrl}",
                        options = listOf(
                            "⚙️ Открыть Настройки" to {
                                closeTvModal()
                                showSettingsDialog()
                            }
                        )
                    )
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

    private fun createModalButton(label: String, onClick: () -> Unit): Button {
        val dp = resources.displayMetrics.density
        return Button(this).apply {
            id = View.generateViewId()
            text = label
            isAllCaps = false
            textSize = 13.5f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
            setBackgroundResource(R.drawable.tv_button_bg)
            isFocusable = true
            isFocusableInTouchMode = false
            setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
            setOnClickListener { onClick() }
        }
    }

    private fun openTvModal(
        title: String,
        bodyViews: List<View>,
        focusChain: List<View>,
        footerButtons: List<Button>,
        initialFocus: View? = focusChain.firstOrNull() ?: footerButtons.firstOrNull()
    ) {
        if (tvModalOverlay.visibility != View.VISIBLE) {
            modalReturnFocusView = window?.decorView?.findFocus() ?: currentFocus
        }
        val dp = resources.displayMetrics.density
        modalTitle.text = title
        modalBody.removeAllViews()
        bodyViews.forEach { modalBody.addView(it) }

        modalFooter.removeAllViews()
        footerButtons.forEachIndexed { idx, btn ->
            if (btn.id == View.NO_ID) btn.id = View.generateViewId()
            btn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (idx < footerButtons.size - 1) marginEnd = (8 * dp).toInt()
            }
            modalFooter.addView(btn)
        }

        // Wire explicit bidirectional D-Pad chain so ScrollView never traps focus before footer buttons
        val chain = focusChain.filter { it.isFocusable }.onEach { v ->
            if (v.id == View.NO_ID) v.id = View.generateViewId()
        }
        if (btnCloseModal.id == View.NO_ID) btnCloseModal.id = View.generateViewId()
        if (chain.isNotEmpty()) {
            btnCloseModal.nextFocusDownId = chain.first().id
            chain.first().nextFocusUpId = btnCloseModal.id
        for (i in 0 until chain.size - 1) {
            chain[i].nextFocusDownId = chain[i + 1].id
            chain[i + 1].nextFocusUpId = chain[i].id
        }
        // Let DPAD_DOWN / DPAD_UP step through single-line EditTexts in 1 press instead of stopping at line end,
        // and let DPAD_CENTER open software keyboard reliably on TV remotes
        chain.filterIsInstance<EditText>().forEach { et ->
            et.setOnClickListener { showSoftKeyboardFor(et) }
            et.setOnKeyListener { v, keyCode, keyEvent ->
                if (keyEvent.action == KeyEvent.ACTION_DOWN) {
                    if (et.maxLines == 1) {
                        val targetId = when (keyCode) {
                            KeyEvent.KEYCODE_DPAD_DOWN -> v.nextFocusDownId
                            KeyEvent.KEYCODE_DPAD_UP -> v.nextFocusUpId
                            else -> View.NO_ID
                        }
                        if (targetId != View.NO_ID) {
                            tvModalOverlay.findViewById<View>(targetId)?.requestFocus()
                            return@setOnKeyListener true
                        }
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
                        showSoftKeyboardFor(et)
                        return@setOnKeyListener true
                    }
                }
                false
            }
        }
        }
        if (footerButtons.isNotEmpty()) {
            val firstFooter = footerButtons.first()
            val upTargetId = chain.lastOrNull()?.id ?: btnCloseModal.id
            chain.lastOrNull()?.nextFocusDownId = firstFooter.id
            if (chain.isEmpty()) btnCloseModal.nextFocusDownId = firstFooter.id
            footerButtons.forEachIndexed { i, btn ->
                btn.nextFocusUpId = upTargetId
                btn.nextFocusDownId = btn.id
                btn.nextFocusLeftId = if (i > 0) footerButtons[i - 1].id else btn.id
                btn.nextFocusRightId = if (i < footerButtons.size - 1) footerButtons[i + 1].id else btn.id
            }
        }
        btnCloseModal.nextFocusUpId = btnCloseModal.id
        btnCloseModal.nextFocusLeftId = btnCloseModal.id
        btnCloseModal.nextFocusRightId = btnCloseModal.id

        tvModalOverlay.visibility = View.VISIBLE
        syncOverlayFocusContainment()
        modalScroll.isFocusable = false
        modalScroll.isFocusableInTouchMode = false
        modalScroll.scrollTo(0, 0)
        mainHandler.post {
            (initialFocus ?: btnCloseModal).requestFocus()
        }
    }

    private fun closeTvModal() {
        if (tvModalOverlay.visibility != View.VISIBLE) return
        hideSoftKeyboard(tvModalOverlay)
        tvModalOverlay.visibility = View.GONE
        modalBody.removeAllViews()
        modalFooter.removeAllViews()
        syncOverlayFocusContainment()
        val prev = modalReturnFocusView
        modalReturnFocusView = null
        val fallback = when {
            tabsOverlay.visibility == View.VISIBLE -> btnTabsSendSelectedToAi
            readerOverlay.visibility == View.VISIBLE -> btnReaderDock
            tvMenuOverlay.visibility == View.VISIBLE -> btnCycleNavMode
            else -> activeWebView()
        }
        restoreFocusTarget(prev, fallback)
    }

    private fun showTvChoiceModal(
        title: String,
        subtitle: String = "",
        options: List<Pair<String, () -> Unit>>,
        footerActions: List<Pair<String, () -> Unit>> = emptyList()
    ) {
        val dp = resources.displayMetrics.density
        val bodyViews = mutableListOf<View>()
        val focusables = mutableListOf<View>()
        if (subtitle.isNotBlank()) {
            bodyViews += TextView(this).apply {
                text = subtitle
                textSize = 13.5f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_secondary))
                setPadding(0, 0, 0, (10 * dp).toInt())
            }
        }
        options.forEach { (label, action) ->
            val btn = createModalButton(label, action).apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
            }
            bodyViews += btn
            focusables += btn
        }
        val footerBtns = footerActions.map { (label, action) -> createModalButton(label, action) } +
            listOf(createModalButton("Закрыть") { closeTvModal() })
        openTvModal(
            title = title,
            bodyViews = bodyViews,
            focusChain = focusables,
            footerButtons = footerBtns,
            initialFocus = focusables.firstOrNull() ?: footerBtns.firstOrNull()
        )
    }

    private fun showSettingsDialog() {
        val dp = resources.displayMetrics.density
        val bodyViews = mutableListOf<View>()
        val focusables = mutableListOf<View>()

        val focusTint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(
                ContextCompat.getColor(this, R.color.tv_focus),
                ContextCompat.getColor(this, R.color.tv_focus),
                ContextCompat.getColor(this, R.color.tv_text_secondary)
            )
        )

        fun labeledInput(label: String, value: String, hintText: String = ""): EditText {
            bodyViews += TextView(this).apply {
                text = label
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_secondary))
                setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
            }
            return EditText(this).apply {
                id = View.generateViewId()
                setText(value)
                hint = hintText
                setSingleLine(true)
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NEXT
                textSize = 14f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
                setHintTextColor(0xFF64748B.toInt())
                setBackgroundResource(R.drawable.tv_input_bg)
                setPadding((14 * dp).toInt(), (11 * dp).toInt(), (14 * dp).toInt(), (11 * dp).toInt())
                isFocusable = true
                isFocusableInTouchMode = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * dp).toInt() }
            }.also {
                bodyViews += it
                focusables += it
            }
        }

        fun tvCheckBox(label: String, checked: Boolean): CheckBox {
            return CheckBox(this).apply {
                id = View.generateViewId()
                text = label
                isChecked = checked
                textSize = 13.5f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.tv_text_primary))
                setBackgroundResource(R.drawable.tv_button_bg)
                CompoundButtonCompat.setButtonTintList(this, focusTint)
                setPadding((12 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt(), (12 * dp).toInt())
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (8 * dp).toInt() }
            }.also {
                bodyViews += it
                focusables += it
            }
        }

        val etTunUrl = labeledInput("TunXBox HTTP адрес:", prefs.tunXboxBaseUrl, "http://127.0.0.1:8766")
        val etTunToken = labeledInput("TunXBox Bearer токен:", prefs.tunXboxToken, "Токен из Remote Diagnostics")
        val btnPasteTunToken = createModalButton("📋 Вставить TunXBox токен из буфера") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clipText = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
            val parsed = AppPrefs.normalizeBearerToken(clipText)
            if (parsed.isBlank()) {
                toast("Буфер обмена пуст или не содержит токен TunXBox")
            } else {
                etTunToken.setText(parsed)
                if (etTunUrl.text.toString().isBlank()) {
                    etTunUrl.setText("http://127.0.0.1:8766")
                }
                toast("✅ Токен TunXBox вставлен (${parsed.take(6)}…)")
            }
        }.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }.also {
            bodyViews += it
            focusables += it
        }
        val etPoolLimit = labeledInput("Макс. живых фоновых вкладок ИИ (1–4):", prefs.maxAliveWebAiTabs.toString())
        val etCustomWebUrl = labeledInput("URL для «Другой веб-чат»:", prefs.customWebAiUrl)
        val etApiBase = labeledInput("Direct API Base URL:", prefs.apiBaseUrl)
        val etApiKey = labeledInput("Direct API Key (для ПК llama.cpp можно пусто):", prefs.apiKey)
        createModalButton("📋 Вставить API Key из буфера") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val raw = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
            val parsed = AppPrefs.normalizeBearerToken(raw)
            if (parsed.isBlank()) {
                toast("Буфер обмена пуст — скопируйте ключ или используйте ввод по QR")
            } else {
                etApiKey.setText(parsed)
                toast("✅ API Key вставлен (${parsed.take(6)}…)")
            }
        }.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }.also {
            bodyViews += it
            focusables += it
        }
        createModalButton("📱 Ввести API Key с телефона по QR") {
            if (!prefs.debugAllowLan) {
                prefs.debugAllowLan = true
                TelemetryKeepAliveService.restartServer(this, prefs)
            }
            val lanIp = LanDiscoveryBeacon.findPhysicalLanIps().firstOrNull() ?: "127.0.0.1"
            val remoteUrl = QrCodeHelper.buildRemoteCompanionUrl(lanIp, prefs.debugServerPort, prefs.ensureDebugToken())
            val bmp = QrCodeHelper.renderQrBitmap(remoteUrl, 340)
            val iv = ImageView(this).apply {
                setImageBitmap(bmp)
                setPadding(24, 20, 24, 12)
            }
            var dlg: android.app.AlertDialog? = null
            qrTargetCallback = { raw ->
                val clean = AppPrefs.normalizeBearerToken(raw)
                if (clean.isNotBlank()) {
                    etApiKey.setText(clean)
                    toast("✅ API Key получен с телефона (${clean.take(6)}…)")
                    dlg?.dismiss()
                }
            }
            dlg = android.app.AlertDialog.Builder(this)
                .setTitle("📱 API Key с телефона по QR")
                .setMessage("Отсканируйте QR телефоном, вставьте ключ и нажмите «Вставить ключ на ТВ».\n$remoteUrl")
                .setView(iv)
                .setPositiveButton("Закрыть", null)
                .create()
            dlg.setOnDismissListener { qrTargetCallback = null }
            dlg.show()
        }.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }.also {
            bodyViews += it
            focusables += it
        }
        val etApiModel = labeledInput("Direct API Model:", prefs.apiModel)
        createModalButton("🖥 Шаблон: ПК llama.cpp (192.168.0.50:8080)") {
            etApiBase.setText("http://192.168.0.50:8080/v1")
            etApiModel.setText("Qwen3-14B")
            toast("Подставлен ПК-сервер (выберите провайдер «Прямой API»)")
        }.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }.also {
            bodyViews += it
            focusables += it
        }
        createModalButton("🌐 Шаблон: OpenRouter (Авто-лучшая :free)") {
            etApiBase.setText("https://openrouter.ai/api/v1")
            etApiModel.setText("auto:free")
            prefs.selectedProviderId = "openrouter_free"
            prefs.openRouterAutoBestFree = true
            toast("Подставлен OpenRouter Free (автовыбор топ :free модели) — укажите API Key")
        }.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * dp).toInt() }
        }.also {
            bodyViews += it
            focusables += it
        }
        val currentDebugToken = prefs.ensureDebugToken()
        val etDebugToken = labeledInput("Токен LAN-отладки / OTA (:8778):", currentDebugToken, "Bearer токен для push_to_tv.py")

        val cbTimestamps = tvCheckBox("Включать таймкоды в транскрипт", prefs.includeTimestamps)
        val cbAutoPrefetch = tvCheckBox("Авто-префетч субтитров и кнопка «✨ Саммари» на видео", prefs.autoPrefetchTranscript)
        val cbAutoSummarize = tvCheckBox("Тихо готовить саммари в фоне сразу при открытии видео", prefs.autoSummarizeOnOpen)
        val cbAutoTts = tvCheckBox("Автоматически озвучивать готовый ответ ИИ (TTS)", prefs.autoReadTts)
        val cbLiveTtsDuck = tvCheckBox("Приглушать звук видео при автоозвучке субтитров (TTS)", prefs.liveTtsDuckVideo)
        val cbAiPageActions = tvCheckBox("Разрешать ИИ предлагать действия на открытых страницах (по подтверждению)", prefs.aiCanProposePageActions)
        val cbLongPressMenu = tvCheckBox("Открывать меню удержанием кнопки OK (для пультов без ☰)", prefs.longPressMenuEnabled)
        val cbAutoRefreshRecs = tvCheckBox("🔄 Автообновление рекомендаций (иначе — только кнопкой Обновить)", prefs.autoRefreshRecommendationsEnabled)
        val preloadSteps = listOf(0, 10, 20, 30, 60)
        var pickedPreload = prefs.bufferPreloadSeconds
        val btnPreloadBuffer = createModalButton("⏳ Предзагрузка буфера видео: ${NativeWebVideoPlayer.formatPreloadLabel(pickedPreload)}") { }.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (8 * dp).toInt() }
        }
        btnPreloadBuffer.setOnClickListener {
            val idx = preloadSteps.indexOf(pickedPreload)
            pickedPreload = preloadSteps[((if (idx >= 0) idx else 0) + 1) % preloadSteps.size]
            btnPreloadBuffer.text = "⏳ Предзагрузка буфера видео: ${NativeWebVideoPlayer.formatPreloadLabel(pickedPreload)}"
        }
        bodyViews += btnPreloadBuffer
        focusables += btnPreloadBuffer
        val cbStartLeanbackTv = tvCheckBox("📺 Запускать «Leanback ТВ» при старте (рекомендовано для ТВ-приставки)", prefs.startInLeanbackTv)
        val cbStartNativeYt = tvCheckBox("⚡ Запускать «Нативный YouTube» при старте (сетка Kotlin + пульт)", prefs.startInNativeYouTube)
        val cbDebugLan = tvCheckBox("Разрешить LAN + UDP ${LanDiscoveryBeacon.DISCOVERY_PORT} (отладка и Wi-Fi OTA)", prefs.debugAllowLan)

        val btnSave = createModalButton("💾 Сохранить") {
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
            prefs.autoPrefetchTranscript = cbAutoPrefetch.isChecked
            prefs.autoSummarizeOnOpen = cbAutoSummarize.isChecked
            prefs.autoReadTts = cbAutoTts.isChecked
            if (!cbLiveTtsDuck.isChecked) {
                prefs.liveTtsOrigVolumePercent = 100
            } else if (prefs.liveTtsOrigVolumePercent >= 100) {
                prefs.liveTtsOrigVolumePercent = 10
            }
            applyLiveVideoVolumeImmediate()
            prefs.aiCanProposePageActions = cbAiPageActions.isChecked
            prefs.longPressMenuEnabled = cbLongPressMenu.isChecked
            prefs.autoRefreshRecommendationsEnabled = cbAutoRefreshRecs.isChecked
            prefs.bufferPreloadSeconds = pickedPreload
            prefs.startInLeanbackTv = cbStartLeanbackTv.isChecked
            prefs.startInNativeYouTube = cbStartNativeYt.isChecked && !cbStartLeanbackTv.isChecked
            prefs.debugAllowLan = cbDebugLan.isChecked
            if (lanChanged) {
                TelemetryKeepAliveService.restartServer(this, prefs)
            }
            applyBadgeUi()
            refreshMenuStatus()
            closeTvModal()
            toast("Настройки сохранены")
        }
        val btnResetJs = createModalButton("🔄 Сброс JS") {
            jsOverrides.clearOverride(null)
            hotReloadJsModules(null)
            toast("JS-скрипты сброшены к встроенным версиям APK")
        }
        val btnCopyToken = createModalButton("📋 Копировать OTA") {
            val tok = etDebugToken.text.toString().trim().ifBlank { currentDebugToken }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("TubePilot OTA Token", tok))
            toast("Токен :8778 скопирован в буфер обмена")
        }
        val btnCancel = createModalButton("Отмена") { closeTvModal() }

        openTvModal(
            title = "Настройки TubePilot TV",
            bodyViews = bodyViews,
            focusChain = focusables,
            footerButtons = listOf(btnSave, btnCopyToken, btnResetJs, btnCancel),
            initialFocus = etTunUrl
        )
    }

    private fun hotReloadJsModules(moduleNameOrNull: String?) {
        val metas = if (moduleNameOrNull.isNullOrBlank()) {
            JsOverrideManager.MODULES
        } else {
            listOfNotNull(JsOverrideManager.resolveModule(moduleNameOrNull))
        }
        if (metas.isEmpty()) return
        val targets = buildList {
            add(youtubeWebView)
            browserTabs.listTabs().forEach { add(it.webView) }
            webAiPool.loadedProviderIds().forEach { pid -> webAiPool.getWebView(pid)?.let { add(it) } }
        }
        targets.forEach { wv ->
            metas.forEach { meta ->
                wv.evaluateJavascript(meta.resetGlobalJs, null)
                val code = jsOverrides.loadModule(meta.fileName)
                if (code.isNotBlank()) {
                    wv.evaluateJavascript(code, null)
                }
            }
        }
        TelemetryLogBuffer.record("JS", "Hot-reloaded ${metas.joinToString(",") { it.fileName }} across ${targets.size} WebView(s)")
    }

    private fun isDescendantOf(view: View?, ancestor: View): Boolean {
        var cur = view
        while (cur != null) {
            if (cur === ancestor) return true
            cur = cur.parent as? View
        }
        return false
    }

    private fun isFocusInNativeBar(): Boolean {
        val focused = window?.decorView?.findFocus() ?: currentFocus ?: return false
        return isDescendantOf(focused, topToolbar) ||
            isDescendantOf(focused, addressBar) ||
            focused === btnQuickSummaryBadge ||
            focused === hudPill
    }

    private fun focusTopNativeBar(preferredView: View? = null) {
        val target: View? = when {
            preferredView != null && preferredView.visibility == View.VISIBLE -> preferredView
            topToolbar.visibility == View.VISIBLE -> tbSummarize
            btnQuickSummaryBadge.visibility == View.VISIBLE -> btnQuickSummaryBadge
            else -> null
        }
        target?.let {
            it.requestFocus()
            if (!isAnyNativeYouTubeVisible()) {
                activeWebView().evaluateJavascript("window.__tubePilotNav && window.__tubePilotNav.clearFocusRing()", null)
            }
        }
    }

    private fun returnFocusToWebView() {
        if (isLeanbackYtVisible()) {
            leanbackYoutube.focusDefault()
            return
        }
        if (isNativeYtVisible()) {
            nativeYoutube.focusDefaultInFeed()
            return
        }
        val wv = activeWebView()
        wv.requestFocus()
        wv.evaluateJavascript(
            "(function(){if(!window.__tubePilotNav)return '__INIT__';return window.__tubePilotNav.focusCurrentOrPickDown();})()"
        ) { raw ->
            if (raw != null && raw.contains("__INIT__")) {
                wv.evaluateJavascript(navJs()) {
                    wv.evaluateJavascript("window.__tubePilotNav && window.__tubePilotNav.focusCurrentOrPickDown()", null)
                }
            }
        }
    }

    private fun isDescendantOf(child: View?, parent: ViewGroup): Boolean {
        var cur: Any? = child
        while (cur is View) {
            if (cur === parent) return true
            cur = cur.parent
        }
        return false
    }

    private fun activeOverlayRoot(): ViewGroup? = when {
        tvModalOverlay.visibility == View.VISIBLE -> tvModalOverlay
        tabsOverlay.visibility == View.VISIBLE -> tabsOverlay
        readerOverlay.visibility == View.VISIBLE -> readerOverlay
        tvMenuOverlay.visibility == View.VISIBLE -> tvMenuOverlay
        isNativePlayerVisible() -> nativePlayerContainer
        else -> null
    }

    private fun syncOverlayFocusContainment() {
        val top = activeOverlayRoot()
        val layers: List<ViewGroup> = listOf(mainWorkspace, nativePlayerContainer, tvMenuOverlay, readerOverlay, tabsOverlay, tvModalOverlay)
        layers.forEach { layer ->
            val allowed = (top == null && layer === mainWorkspace) || (layer === top)
            layer.descendantFocusability = if (allowed) {
                ViewGroup.FOCUS_AFTER_DESCENDANTS
            } else {
                ViewGroup.FOCUS_BLOCK_DESCENDANTS
            }
        }
        if (::btnQuickSummaryBadge.isInitialized) {
            btnQuickSummaryBadge.isFocusable = (top == null)
        }
    }

    private fun overlayDefaultFocusTarget(scope: ViewGroup): View? = when (scope) {
        readerOverlay -> when {
            btnReaderOpenAiTab.visibility == View.VISIBLE -> btnReaderOpenAiTab
            readerFooterBar.visibility == View.VISIBLE && btnReaderDetailed.visibility == View.VISIBLE -> btnReaderDetailed
            else -> findViewById(R.id.btnReaderClose)
        }
        tabsOverlay -> if (::btnTabsSendSelectedToAi.isInitialized && btnTabsSendSelectedToAi.visibility == View.VISIBLE) {
            btnTabsSendSelectedToAi
        } else {
            findViewById(R.id.btnCloseTabsHub)
        }
        tvMenuOverlay -> findViewById(R.id.btnCycleNavMode)
        else -> btnCloseModal
    }

    private fun restoreFocusTarget(candidate: View?, fallback: View?) {
        val scope = activeOverlayRoot() ?: mainWorkspace
        val validCandidate = candidate?.takeIf {
            it.isAttachedToWindow &&
                it.isFocusable &&
                it.visibility == View.VISIBLE &&
                isDescendantOf(it, scope)
        }
        if (scope === mainWorkspace) {
            if (validCandidate != null && topToolbar.visibility == View.VISIBLE && isDescendantOf(validCandidate, topToolbar)) {
                validCandidate.requestFocus()
                activeWebView().evaluateJavascript("window.__tubePilotNav && window.__tubePilotNav.clearFocusRing()", null)
            } else {
                returnFocusToWebView()
            }
            return
        }
        val target = validCandidate
            ?: fallback?.takeIf { it.isAttachedToWindow && it.isFocusable && it.visibility == View.VISIBLE && isDescendantOf(it, scope) }
            ?: overlayDefaultFocusTarget(scope)?.takeIf {
                it.isAttachedToWindow && it.isFocusable && it.visibility == View.VISIBLE && isDescendantOf(it, scope)
            }
            ?: scope
        target.requestFocus()
    }

    private fun tryMoveNativeFocus(code: Int): Boolean {
        val dir = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
            else -> 0
        }
        if (dir == 0) return false
        val scopeRoot = activeOverlayRoot() ?: mainWorkspace
        val focused = window?.decorView?.findFocus()?.takeIf { isDescendantOf(it, scopeRoot) }
            ?: scopeRoot.findFocus()
        if (focused == null || focused === scopeRoot) {
            val defaultTarget = overlayDefaultFocusTarget(scopeRoot)
            if (defaultTarget != null && defaultTarget.requestFocus()) return true
        }
        val next = focused?.focusSearch(dir)?.takeIf { isDescendantOf(it, scopeRoot) }
            ?: android.view.FocusFinder.getInstance().findNextFocus(scopeRoot, focused, dir)
                ?.takeIf { isDescendantOf(it, scopeRoot) }
        return next != null && next !== focused && next.requestFocus(dir)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            TelemetryLogBuffer.record("KEY", "keyCode=$code (${KeyEvent.keyCodeToString(code)}) mode=${prefs.navMode.id}")
        }

        if (code == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) {
            when {
                tvModalOverlay.visibility == View.VISIBLE -> closeTvModal()
                readerOverlay.visibility == View.VISIBLE -> closeReader()
                tabsOverlay.visibility == View.VISIBLE -> closeTabsHub()
                tvMenuOverlay.visibility == View.VISIBLE -> closeTvMenu()
                else -> openTvMenu()
            }
            return true
        }

        if (code == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    longBackTriggered = false
                    mainHandler.removeCallbacks(longBackRunnable)
                    mainHandler.postDelayed(longBackRunnable, 520L)
                }
            } else if (event.action == KeyEvent.ACTION_UP) {
                mainHandler.removeCallbacks(longBackRunnable)
                if (longBackTriggered) {
                    longBackTriggered = false
                    return true
                }
                handleBackNavigation()
            }
            return true
        }

        if (activeOverlayRoot() === nativePlayerContainer && nativePlayer.handleKeyEvent(event)) {
            return true
        }

        if (activeOverlayRoot() === readerOverlay && handleReaderScrollKey(event)) {
            return true
        }

        if (activeOverlayRoot() != null) {
            val isDirKey = code == KeyEvent.KEYCODE_DPAD_UP ||
                code == KeyEvent.KEYCODE_DPAD_DOWN ||
                code == KeyEvent.KEYCODE_DPAD_LEFT ||
                code == KeyEvent.KEYCODE_DPAD_RIGHT
            val scope = activeOverlayRoot()!!
            val preFocus = window?.decorView?.findFocus()
            if (isDirKey && event.action == KeyEvent.ACTION_DOWN && !(preFocus is EditText && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT))) {
                if (tryMoveNativeFocus(code)) return true
                if (preFocus == null || !isDescendantOf(preFocus, scope)) {
                    restoreFocusTarget(null, overlayDefaultFocusTarget(scope))
                }
                return true
            }
            if (super.dispatchKeyEvent(event)) {
                val nowFocus = window?.decorView?.findFocus()
                val postScope = activeOverlayRoot()
                if (postScope != null && nowFocus != null && !isDescendantOf(nowFocus, postScope)) {
                    restoreFocusTarget(preFocus, overlayDefaultFocusTarget(postScope))
                }
                return true
            }
            if (event.action == KeyEvent.ACTION_DOWN && tryMoveNativeFocus(code)) return true
            return isDirKey
        }

        if (event.action == KeyEvent.ACTION_DOWN &&
            (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_MUTE)
        ) {
            activeNativePlayer()?.let { p ->
                if (code == KeyEvent.KEYCODE_VOLUME_UP) p.ensureUnmuted()
                else p.toggleMute()
            }
        }

        if (isFocusInNativeBar()) {
            val focused = window?.decorView?.findFocus() ?: currentFocus
            if (focused === topToolbar && ::tbLeanbackYt.isInitialized) {
                tbLeanbackYt.requestFocus()
            }
            val inAddressBar = focused != null && isDescendantOf(focused, addressBar)
            when (code) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (!inAddressBar && addressBar.visibility == View.VISIBLE && ::btnIpBadge.isInitialized && btnIpBadge.visibility == View.VISIBLE && btnIpBadge.isFocusable) {
                            btnIpBadge.requestFocus()
                        } else {
                            returnFocusToWebView()
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (inAddressBar) {
                        if (event.action == KeyEvent.ACTION_DOWN) {
                            focusTopNativeBar()
                        }
                        return true
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (super.dispatchKeyEvent(event)) return true
                    if (event.action == KeyEvent.ACTION_DOWN && tryMoveNativeFocus(code)) return true
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        return true
                    } else if (event.action == KeyEvent.ACTION_UP) {
                        val target = window?.decorView?.findFocus() ?: currentFocus
                        if (target !== topToolbar) {
                            target?.performClick()
                        }
                        return true
                    }
                }
            }
        }

        if (isLeanbackYtVisible()) {
            if (leanbackYoutube.handleKeyEvent(event)) return true
            if (super.dispatchKeyEvent(event)) return true
            if (inSyntheticKeyDispatch && event.action == KeyEvent.ACTION_DOWN && tryMoveNativeFocus(code)) return true
            return false
        }

        if (isNativeYtVisible()) {
            if (nativeYoutube.handleKeyEvent(event)) return true
            if (super.dispatchKeyEvent(event)) return true
            if (inSyntheticKeyDispatch && event.action == KeyEvent.ACTION_DOWN && tryMoveNativeFocus(code)) return true
            return false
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
                    val holdMs = if (prefs.navMode == NavMode.CURSOR) 430L else 550L
                    mainHandler.postDelayed(longOkRunnable, holdMs)
                }
                return if (prefs.navMode == NavMode.CURSOR) cursorOverlay.handleKeyEvent(event) else true
            } else if (event.action == KeyEvent.ACTION_UP) {
                mainHandler.removeCallbacks(longOkRunnable)
                if (longPressMenuTriggered) {
                    longPressMenuTriggered = false
                    if (prefs.navMode == NavMode.CURSOR &&
                        cursorOverlay.isDragging &&
                        cursorOverlay.consumeDragMovedFlag()
                    ) {
                        cursorOverlay.releaseDrag(cancel = false)
                        toast("🖐 Отпущено")
                    }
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

    private fun switchToCursorForInteractiveIframe(reason: String) {
        if (prefs.navMode == NavMode.CURSOR) return
        prefs.navMode = NavMode.CURSOR
        cursorOverlay.centerCursor()
        cursorOverlay.showControlHint = true
        applyNavModeUi()
        updateMenuLabels()
        TelemetryLogBuffer.record("NAV", "Auto-switched to CURSOR for blocking iframe ($reason)")
        toast("Открыт виджет проверки: включён 🖱 курсор (OK — клик, удерж. OK — 🖐 захват)")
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
                val now = SystemClock.uptimeMillis()
                if (event.repeatCount > 0 && now < spatialMoveBusyUntilMs) {
                    return true
                }
                spatialMoveBusyUntilMs = now + 220L
                val wv = activeWebView()
                val handleResult = { raw: String? ->
                    spatialMoveBusyUntilMs = 0L
                    if (raw != null) {
                        val unwrapped = runCatching {
                            if (raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw
                        }.getOrDefault(raw)
                        val obj = runCatching { JSONObject(unwrapped) }.getOrNull()
                        if (obj?.optBoolean("blockedByIframe", false) == true && activePaneId != "youtube") {
                            switchToCursorForInteractiveIframe("move_$dir")
                        } else if (dir == "up" && (obj == null || obj.optBoolean("hitTopEdge", false))) {
                            focusTopNativeBar()
                        }
                    }
                }
                wv.evaluateJavascript(
                    "(function(){if(!window.__tubePilotNav)return '__INIT__';return window.__tubePilotNav.move('$dir');})()"
                ) { raw ->
                    if (raw != null && raw.contains("__INIT__")) {
                        wv.evaluateJavascript(navJs()) {
                            wv.evaluateJavascript("window.__tubePilotNav.move('$dir')", handleResult)
                        }
                    } else {
                        handleResult(raw)
                    }
                }
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
            if (event.action == KeyEvent.ACTION_UP) {
                val wv = activeWebView()
                val clickedPaneId = activePaneId
                wv.evaluateJavascript("window.__tubePilotNav.activate()") { raw ->
                    val parsed = runCatching {
                        val s = JSONObject("{\"v\":$raw}").getString("v")
                        JSONObject(s)
                    }.getOrNull()
                    if (parsed?.optBoolean("isInput", false) == true) {
                        showSoftKeyboardFor(wv)
                    } else if (clickedPaneId != "youtube") {
                        lifecycleScope.launch {
                            for (waitMs in listOf(1_400L, 2_400L, 3_200L)) {
                                delay(waitMs)
                                if (prefs.navMode != NavMode.SPATIAL ||
                                    activePaneId != clickedPaneId ||
                                    activeOverlayRoot() != null ||
                                    isFocusInNativeBar()
                                ) {
                                    break
                                }
                                val checkDeferred = CompletableDeferred<String?>()
                                activeWebView().evaluateJavascript(
                                    "window.__tubePilotNav && window.__tubePilotNav.hasBlockingIframe ? window.__tubePilotNav.hasBlockingIframe() : false"
                                ) { r -> checkDeferred.complete(r) }
                                val res = withTimeoutOrNull(1_200L) { checkDeferred.await() }
                                if (res == "true") {
                                    switchToCursorForInteractiveIframe("after_activate")
                                    break
                                }
                            }
                        }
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

    private fun navigateBackOutOfAuth(wv: WebView): Boolean {
        val list = wv.copyBackForwardList()
        val urls = (0 until list.size).map { idx -> list.getItemAtIndex(idx)?.url.orEmpty() }
        val steps = HistoryBackResolver.resolveSafeBackSteps(urls, list.currentIndex)
        lastBackPressMs = 0L
        return if (steps < 0) {
            wv.goBackOrForward(steps)
            true
        } else if (returnToTvOnAuthComplete) {
            PendingAuthTransfer.clear()
            switchToTvLeanbackActivity()
            true
        } else if (wv === youtubeWebView) {
            returnToYouTubeHome()
            true
        } else {
            false
        }
    }

    private fun handleBackNavigation() {
        if (prefs.navMode == NavMode.CURSOR && cursorOverlay.isDragging) {
            lastBackPressMs = 0L
            cursorOverlay.releaseDrag(cancel = true)
            toast("Перетаскивание отменено")
            return
        }
        if (tvModalOverlay.visibility == View.VISIBLE) {
            lastBackPressMs = 0L
            closeTvModal()
            return
        }
        if (tabsOverlay.visibility == View.VISIBLE) {
            lastBackPressMs = 0L
            closeTabsHub()
            return
        }
        if (readerOverlay.visibility == View.VISIBLE) {
            lastBackPressMs = 0L
            closeReader()
            return
        }
        if (tvMenuOverlay.visibility == View.VISIBLE) {
            lastBackPressMs = 0L
            closeTvMenu()
            return
        }
        if (isNativePlayerVisible()) {
            lastBackPressMs = 0L
            closeNativePlayer(suppressCurrent = true)
            return
        }
        if (customView != null) {
            lastBackPressMs = 0L
            exitVideoFullscreen()
            return
        }
        if (isFocusInNativeBar()) {
            lastBackPressMs = 0L
            returnFocusToWebView()
            return
        }
        if (isLeanbackYtVisible() && leanbackYoutube.handleBack()) {
            lastBackPressMs = 0L
            return
        }
        if (isNativeYtVisible() && nativeYoutube.handleBack()) {
            lastBackPressMs = 0L
            return
        }

        val activeWv = activeWebView()
        val preUrl = activeWv.url.orEmpty()
        if (activeWv === youtubeWebView && HistoryBackResolver.isTransientAuthUrl(preUrl)) {
            navigateBackOutOfAuth(activeWv)
            return
        }

        activeWv.evaluateJavascript("window.__tubePilotNav ? window.__tubePilotNav.dismissOverlay() : JSON.stringify({dismissed:false})") { raw ->
            val unwrapped = runCatching {
                if (raw != null && raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw.orEmpty()
            }.getOrDefault("")
            val dismissed = runCatching { JSONObject(unwrapped).optBoolean("dismissed", false) }.getOrDefault(false)
            if (dismissed) {
                lastBackPressMs = 0L
                hideSoftKeyboard(activeWv)
                TelemetryLogBuffer.record("KEY", "BACK dismissed web overlay ($unwrapped)")
                return@evaluateJavascript
            }
            val curUrl = activeWv.url.orEmpty()
            if (curUrl.contains("youtube.com/tv#/watch")) {
                lastBackPressMs = 0L
                activeWv.evaluateJavascript(
                    """
                    (function(){
                      var fireEsc = function(){
                        ['keydown','keyup'].forEach(function(ev){
                          document.dispatchEvent(new KeyboardEvent(ev,{key:'Escape',code:'Escape',keyCode:27,which:27,bubbles:true,cancelable:true}));
                        });
                      };
                      fireEsc();
                      setTimeout(function(){
                        if (location.href.indexOf('youtube.com/tv#/watch') !== -1) fireEsc();
                      }, 180);
                    })()
                    """.trimIndent(),
                    null
                )
                return@evaluateJavascript
            }
            if (curUrl.contains("youtube.com/tv#/") && !curUrl.endsWith("/tv#/")) {
                lastBackPressMs = 0L
                activeWv.evaluateJavascript(
                    "['keydown','keyup'].forEach(function(ev){document.dispatchEvent(new KeyboardEvent(ev,{key:'Escape',code:'Escape',keyCode:27,which:27,bubbles:true,cancelable:true}));})",
                    null
                )
                return@evaluateJavascript
            }
            if (activeWv.canGoBack()) {
                if (activeWv === youtubeWebView) {
                    val list = activeWv.copyBackForwardList()
                    val prevItemUrl = list.getItemAtIndex(list.currentIndex - 1)?.url.orEmpty()
                    if (HistoryBackResolver.isTransientAuthUrl(prevItemUrl)) {
                        val urls = (0 until list.size).map { idx -> list.getItemAtIndex(idx)?.url.orEmpty() }
                        val safeSteps = HistoryBackResolver.resolveSafeBackSteps(urls, list.currentIndex)
                        if (safeSteps < 0) {
                            lastBackPressMs = 0L
                            TelemetryLogBuffer.record("KEY", "BACK goBackOrForward($safeSteps) skipping auth")
                            activeWv.goBackOrForward(safeSteps)
                            return@evaluateJavascript
                        }
                        // No real page before abandoned login -> treat as root instead of backing into login
                    } else {
                        lastBackPressMs = 0L
                        TelemetryLogBuffer.record("KEY", "BACK WebView.goBack() from $curUrl")
                        activeWv.goBack()
                        return@evaluateJavascript
                    }
                } else {
                    lastBackPressMs = 0L
                    TelemetryLogBuffer.record("KEY", "BACK tab.goBack() from $curUrl")
                    activeWv.goBack()
                    return@evaluateJavascript
                }
            }
            if (webAiPool.hasActivePopup()) {
                lastBackPressMs = 0L
                webAiPool.closeActivePopup()
                return@evaluateJavascript
            }
            if (!isMainYouTubeVisible()) {
                lastBackPressMs = 0L
                switchToYouTube()
                return@evaluateJavascript
            }
            // Fallback for YouTube SPA pushState pages where WebView.canGoBack() lags behind window.history
            val isYoutubeSubpage = curUrl.contains("youtube.com/") &&
                !curUrl.endsWith("youtube.com/") &&
                !curUrl.endsWith("youtube.com") &&
                !curUrl.contains("youtube.com/tv#/")
            if (isYoutubeSubpage) {
                lastBackPressMs = 0L
                TelemetryLogBuffer.record("KEY", "BACK SPA fallback on $curUrl")
                activeWv.evaluateJavascript(
                    "(function(){ if (window.history && window.history.length > 1) { window.history.back(); return 'hist'; } return 'root'; })()"
                ) { res ->
                    if (res != null && res.contains("root")) {
                        returnToYouTubeHome()
                    }
                }
                return@evaluateJavascript
            }
            if (prefs.navMode == NavMode.CURSOR) {
                lastBackPressMs = 0L
                prefs.navMode = NavMode.SPATIAL
                applyNavModeUi()
                updateMenuLabels()
                toast("🖱 Режим мыши выключен -> D-Pad (по элементам)")
                return@evaluateJavascript
            }
            val now = System.currentTimeMillis()
            if (now - lastBackPressMs < 2000L) {
                finish()
            } else {
                lastBackPressMs = now
                TelemetryLogBuffer.record("KEY", "BACK root toast on $curUrl")
                toast("Нажмите «Назад» ещё раз для выхода")
            }
        }
    }

    private fun startTelemetryServer() {
        TelemetryKeepAliveService.attachBackend(this, prefs, TelemetryBackend())
    }

    private fun applyNightModeOnly() {
        val target = when (prefs.themeMode) {
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.AUTO -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != target) {
            AppCompatDelegate.setDefaultNightMode(target)
        }
    }

    private fun isEffectiveDarkTheme(): Boolean = when (prefs.themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.AUTO -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    }

    private fun syncYouTubeThemeCookie() {
        val cm = CookieManager.getInstance()
        val existingPref = ThemeCookieHelper.extractPrefCookieValue(cm.getCookie("https://www.youtube.com"))
        val updatedPref = ThemeCookieHelper.updateYouTubePrefValue(existingPref, dark = isEffectiveDarkTheme())
        cm.setCookie("https://www.youtube.com", "PREF=$updatedPref; Domain=.youtube.com; Path=/; Secure")
        cm.flush()
    }

    private fun applyThemePreference(reloadYouTube: Boolean) {
        applyNightModeOnly()
        syncYouTubeThemeCookie()
        TelemetryLogBuffer.record("APP", "Switched themeMode=${prefs.themeMode.id}")
        if (reloadYouTube) {
            val darkJs = if (isEffectiveDarkTheme()) {
                "document.documentElement && document.documentElement.setAttribute('dark','');"
            } else {
                "document.documentElement && document.documentElement.removeAttribute('dark');"
            }
            youtubeWebView.evaluateJavascript(darkJs, null)
            youtubeWebView.reload()
        }
    }

    private fun dirSizeBytes(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        var total = 0L
        dir.listFiles()?.forEach { child -> total += dirSizeBytes(child) }
        return total
    }

    private fun clearAppAndWebCache() {
        val beforeBytes = dirSizeBytes(cacheDir) + dirSizeBytes(codeCacheDir) +
            dirSizeBytes(File(applicationInfo.dataDir, "app_webview/Default/Cache"))
        runCatching { youtubeWebView.clearCache(true) }
        runCatching {
            cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            codeCacheDir.listFiles()?.forEach { it.deleteRecursively() }
        }
        val freedMb = String.format(Locale.US, "%.1f", beforeBytes / (1024.0 * 1024.0))
        TelemetryLogBuffer.record("APP", "Cleared WebView/app cache (~$freedMb MB freed, cookies preserved)")
        refreshMenuStatus()
        toast("Кэш очищен (~$freedMb МБ), вход в аккаунт сохранён")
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
                put("visibleTab", activePaneId)
                put("splitCount", visibleSplitPaneIds().size)
                put("visiblePanes", org.json.JSONArray(visibleSplitPaneIds()))
                put("customTabsCount", browserTabs.count())
                put("tabsHubOpen", tabsOverlay.visibility == View.VISIBLE)
                put("navMode", prefs.navMode.id)
                put("cursorDragging", cursorOverlay.isDragging)
                put("uaProfile", prefs.uaProfile.id)
                put("themeMode", prefs.themeMode.id)
                put("showTopToolbar", prefs.showTopToolbar)
                put("uaString", wv.settings.userAgentString)
                put("menuOpen", tvMenuOverlay.visibility == View.VISIBLE)
                put("modalOpen", tvModalOverlay.visibility == View.VISIBLE)
                put("readerOpen", readerOverlay.visibility == View.VISIBLE)
                put("focusedInToolbar", isFocusInNativeBar())
                val focusedView = window?.decorView?.findFocus()
                val focusedText = when (focusedView) {
                    is TextView -> focusedView.text?.toString()
                    else -> focusedView?.contentDescription?.toString()
                        ?: focusedView?.findViewById<TextView>(R.id.tvLbTitle)?.text?.toString()
                        ?: focusedView?.findViewById<TextView>(R.id.tvLbPlTitle)?.text?.toString()
                        ?: focusedView?.findViewById<TextView>(R.id.tvCardTitle)?.text?.toString()
                        ?: focusedView?.findViewById<TextView>(R.id.tvPlaylistTitle)?.text?.toString()
                }.orEmpty().take(60)
                put("focusedLabel", focusedText)
                put("focusedClass", focusedView?.javaClass?.simpleName.orEmpty())
                put("inTouchMode", focusedView?.isInTouchMode ?: false)
                put("quickBadgeText", if (btnQuickSummaryBadge.visibility == View.VISIBLE) btnQuickSummaryBadge.text.toString() else "")
                put("timestampsChipsCount", readerTimestampsRow.childCount)
                put("fullscreen", customView != null || isNativePlayerVisible() || isNativeYtFullscreen() || isLeanbackYtFullscreen())
                put("leanbackYtVisible", isLeanbackYtVisible())
                put("leanbackYtTab", if (::leanbackYoutube.isInitialized) leanbackYoutube.currentTab.name else "")
                put("leanbackYtWatchOpen", isLeanbackYtVisible() && leanbackYoutube.isWatchOpen())
                put("leanbackYtVideoId", if (isLeanbackYtVisible() && leanbackYoutube.isWatchOpen()) leanbackYoutube.webPlayer.activeVideoId else "")
                put("nativeYtVisible", isNativeYtVisible())
                put("nativeYtTab", if (::nativeYoutube.isInitialized) nativeYoutube.currentTab.name else "")
                put("nativeYtWatchOpen", isNativeYtVisible() && nativeYoutube.isWatchOpen())
                put("nativeYtVideoId", if (isNativeYtVisible() && nativeYoutube.isWatchOpen()) nativeYoutube.webPlayer.activeVideoId else "")
                put("liveSubtitleTts", prefs.liveSubtitleTtsEnabled)
                put("liveTtsTargetLang", prefs.liveTtsTargetLang)
                put("liveSubCuesCount", liveSubCues.size)
                put("liveTtsQueueSize", pendingTtsUtteranceIds.size)
                put("liveTtsOrigVolumePercent", prefs.liveTtsOrigVolumePercent)
                put("liveTtsSpeedPercent", prefs.liveTtsSpeedPercent)
                put("liveTtsVoiceName", prefs.liveTtsVoiceName)
                put("availableRuVoices", org.json.JSONArray(availableRussianTtsVoices().map { friendlyTtsVoiceLabel(it) + "|" + it.name }))
                put("displayRefreshRateHz", getDisplayRefreshRateHz().toDouble())
                val np = nativePlayer.getTelemetrySnapshot()
                put("nativePlayerEnabled", prefs.nativePlayerEnabled)
                put("nativePlayerActive", np.active)
                put("nativeVideoId", np.videoId)
                put("nativeResolution", np.resolution)
                put("nativeCodec", np.codec)
                put("nativeDecoder", np.decoderName)
                put("nativeTotalFrames", np.totalFrames)
                put("nativeDroppedFrames", np.droppedFrames)
                put("nativeSpeed", np.speed.toDouble())
                put("nativePositionMs", np.positionMs)
                put("nativeDurationMs", np.durationMs)
                put("nativeState", np.state)
                put("adBlockedCount", AdTrackBlocker.blockedCount)
                put("webViewPackage", wvPkg ?: "unknown")
                put("webAiPool", webAiPool.activeTabSummary())
                put("tunXboxSummary", lastTunXboxSummary)
                put("verificationDirectAligned", verificationDirectAligned)
                val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val memInfo = ActivityManager.MemoryInfo()
                am?.getMemoryInfo(memInfo)
                val pssKb = runCatching {
                    am?.getProcessMemoryInfo(intArrayOf(Process.myPid()))?.firstOrNull()?.totalPss ?: 0
                }.getOrDefault(0)
                val st = runCatching { StatFs(filesDir.absolutePath) }.getOrNull()
                val cacheBytes = dirSizeBytes(cacheDir) + dirSizeBytes(codeCacheDir) +
                    dirSizeBytes(File(applicationInfo.dataDir, "app_webview/Default/Cache"))
                put("ramAvailMb", memInfo.availMem / (1024L * 1024L))
                put("ramTotalMb", memInfo.totalMem / (1024L * 1024L))
                put("systemLowMem", memInfo.lowMemory)
                put("processPssMb", pssKb / 1024)
                put("diskFreeMb", (st?.availableBytes ?: 0L) / (1024L * 1024L))
                put("diskTotalMb", (st?.totalBytes ?: 0L) / (1024L * 1024L))
                put("cacheMb", String.format(Locale.US, "%.1f", cacheBytes / (1024.0 * 1024.0)).toDoubleOrNull() ?: 0.0)
                val (hasVaultEmail, hasVaultPassword) = credentialVault.statusFlags()
                put("hasVaultEmail", hasVaultEmail)
                put("hasVaultPassword", hasVaultPassword)
                put("lastError", TelemetryLogBuffer.lastError)
                put("lastUpdate", ApkPushInstaller.getStatusJson(this@MainActivity))
            }
        }

        override fun getTabsJson(): JSONObject = runOnMainBlocking {
            val visibleSet = visibleSplitPaneIds().toSet()
            val arr = org.json.JSONArray()
            arr.put(
                JSONObject()
                    .put("id", "youtube")
                    .put("kind", "primary")
                    .put("title", youtubeWebView.title.orEmpty())
                    .put("url", youtubeWebView.url.orEmpty())
                    .put("active", activePaneId == "youtube")
                    .put("visible", visibleSet.contains("youtube"))
            )
            browserTabs.listTabs().forEach { tab ->
                arr.put(
                    JSONObject()
                        .put("id", tab.id)
                        .put("kind", "browser")
                        .put("title", tab.title)
                        .put("url", tab.url)
                        .put("directBypass", tab.directBypass)
                        .put("active", activePaneId == tab.id)
                        .put("visible", visibleSet.contains(tab.id))
                )
            }
            webAiPool.loadedProviderIds().forEach { pid ->
                val prov = WebAiProviderRegistry.getById(pid, prefs.customWebAiUrl)
                val wv = webAiPool.getWebView(pid)
                arr.put(
                    JSONObject()
                        .put("id", pid)
                        .put("kind", "webai")
                        .put("title", wv?.title.orEmpty().ifBlank { prov.name })
                        .put("url", wv?.url.orEmpty().ifBlank { prov.homeUrl })
                        .put("active", activePaneId == pid)
                        .put("visible", visibleSet.contains(pid))
                )
            }
            JSONObject()
                .put("ok", true)
                .put("visibleTab", activePaneId)
                .put("splitCount", visibleSet.size)
                .put("visiblePanes", org.json.JSONArray(visibleSplitPaneIds()))
                .put("tabs", arr)
        }

        override fun getSnapshotJson(tabId: String?): JSONObject {
            val script = """
                (function() {
                  var v = document.querySelector('video');
                  return JSON.stringify({
                    url: window.location.href,
                    title: document.title || '',
                    readyState: document.readyState,
                    interactiveCount: document.querySelectorAll('a,button,input,textarea,[role=button]').length,
                    video: v ? { paused: !!v.paused, currentTime: Math.floor(v.currentTime||0), duration: Math.floor(v.duration||0) } : null,
                    bodySnippet: (document.body && document.body.innerText ? document.body.innerText : '').replace(/\s+/g,' ').trim().slice(0, 1200)
                  });
                })()
            """.trimIndent()
            val res = evalJs(script, tabId)
            val raw = res.optString("result", "")
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
            return parsed ?: res
        }

        override fun getUiAuditJson(): JSONObject = runOnMainBlocking {
            val tbIds = listOf(
                R.id.tbBack, R.id.tbHome, R.id.tbReload, R.id.tbSearch,
                R.id.tbBookmark, R.id.tbTranscript, R.id.tbComments, R.id.tbSummarize, R.id.tbAiTab, R.id.tbMenu
            )
            val toolbarChecks = org.json.JSONArray()
            tbIds.forEach { id ->
                val v = findViewById<Button>(id)
                val lineHeight = v.paint.fontMetricsInt.let { it.descent - it.ascent }
                val contentHeight = v.height - v.paddingTop - v.paddingBottom
                toolbarChecks.put(
                    JSONObject()
                        .put("text", v.text.toString())
                        .put("width", v.width)
                        .put("height", v.height)
                        .put("textHeight", lineHeight)
                        .put("clippedVertically", v.height > 0 && contentHeight < lineHeight)
                )
            }
            JSONObject().apply {
                put("textZoom", youtubeWebView.settings.textZoom)
                put("loadWithOverviewMode", youtubeWebView.settings.loadWithOverviewMode)
                put("useWideViewPort", youtubeWebView.settings.useWideViewPort)
                put("topToolbarVisible", topToolbar.visibility == View.VISIBLE)
                put("tbTabsStripWidth", tbTabsStrip.width)
                put("tbTabsStripHeight", tbTabsStrip.height)
                put("tbTabsStripChildCount", tbTabsStrip.childCount)
                put("tbTabsStripFirstChildHeight", tbTabsStrip.getChildAt(0)?.height ?: -1)
                put("splitBorderVisible", splitBorderOverlay.visibility == View.VISIBLE)
                put("splitBorderCount", splitBorderOverlay.currentCount())
                put("readerTitleWidth", readerTitle.width)
                put("toolbarButtons", toolbarChecks)
            }
        }

        override fun evalJs(js: String, tabId: String?): JSONObject {
            val deferred = CompletableDeferred<String?>()
            mainHandler.post {
                val targetWv = resolveTabWebView(tabId)
                targetWv.evaluateJavascript(js) { value ->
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
            val done = CompletableDeferred<JSONObject>()
            mainHandler.post {
                val cb = qrTargetCallback
                if (cb != null) {
                    cb.invoke(text)
                    done.complete(JSONObject().put("ok", true).put("target", "qr_key_callback"))
                    return@post
                }
                if (tvModalOverlay.visibility == View.VISIBLE) {
                    val focusedEt = (window?.decorView?.findFocus() as? EditText)
                        ?: (0 until modalBody.childCount).map { modalBody.getChildAt(it) }.filterIsInstance<EditText>().firstOrNull()
                    if (focusedEt != null) {
                        focusedEt.setText(text)
                        focusedEt.setSelection(text.length)
                        if (submit && modalFooter.childCount > 0) {
                            modalFooter.getChildAt(0)?.performClick()
                        }
                        done.complete(JSONObject().put("ok", true).put("target", "modal_edittext"))
                        return@post
                    }
                }
                val wv = activeWebView()
                wv.requestFocus()
                val quotedText = JSONObject.quote(text)
                val submitFlag = if (submit) "true" else "false"
                val js = """
                    (function(){
                      var txt = $quotedText;
                      var submit = $submitFlag;
                      var isEditable = function(e){
                        if (!e || e.disabled) return false;
                        var t = (e.tagName || '').toLowerCase();
                        var it = (e.type || '').toLowerCase();
                        if (it === 'hidden' || e.name === 'hiddenPassword') return false;
                        var st = window.getComputedStyle(e);
                        if (st.display === 'none' || st.visibility === 'hidden') return false;
                        var r = e.getBoundingClientRect();
                        if (r.width < 10 || r.height < 10) return false;
                        return t === 'input' || t === 'textarea' || e.isContentEditable;
                      };
                      var el = isEditable(document.activeElement) ? document.activeElement : null;
                      if (!el) {
                        el = Array.from(document.querySelectorAll("input, textarea, [contenteditable='true']")).find(isEditable);
                      }
                      if (!el) return JSON.stringify({ok:false, error:'Активное поле ввода не найдено'});
                      try { el.focus(); } catch(_) {}
                      try {
                        var proto = el.tagName && el.tagName.toLowerCase() === 'textarea' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
                        var desc = Object.getOwnPropertyDescriptor(proto, 'value');
                        if (desc && desc.set) desc.set.call(el, txt);
                        else if (el.isContentEditable) el.textContent = txt;
                        else el.value = txt;
                      } catch(_) {
                        el.value = txt;
                      }
                      ['input','change'].forEach(function(ev){
                        try { el.dispatchEvent(new Event(ev, {bubbles:true, cancelable:true})); } catch(_) {}
                      });
                      try { el.dispatchEvent(new KeyboardEvent('keyup', {key:'Unidentified', bubbles:true})); } catch(_) {}
                      if (submit) {
                        setTimeout(function(){
                          var btns = Array.from(document.querySelectorAll("#identifierNext button, #passwordNext button, button.ytSearchboxComponentSearchButton, #search-icon-legacy, button[type='submit'], button, [role='button']"))
                            .filter(function(b){ return b.offsetWidth > 0 && b.offsetHeight > 0; });
                          var nextBtn = btns.find(function(b){
                            if (b.closest && b.closest('#identifierNext, #passwordNext, button.ytSearchboxComponentSearchButton, #search-icon-legacy')) return true;
                            var t = (b.innerText || b.getAttribute('aria-label') || '').trim();
                            return /^(Далее|Next|Войти|Sign in|Поиск|Search)$/i.test(t);
                          }) || btns.find(function(b){ return (b.type||'').toLowerCase() === 'submit'; });
                          if (nextBtn) {
                            nextBtn.click();
                          } else {
                            var form = el.closest && el.closest('form');
                            if (form && form.requestSubmit) { try { form.requestSubmit(); return; } catch(_) {} }
                            ['keydown','keyup'].forEach(function(ev){
                              el.dispatchEvent(new KeyboardEvent(ev, {key:'Enter', code:'Enter', keyCode:13, which:13, bubbles:true, cancelable:true}));
                            });
                          }
                        }, 120);
                      }
                      return JSON.stringify({ok:true, tag:el.tagName||'', type:el.type||''});
                    })()
                """.trimIndent()
                wv.evaluateJavascript(js) { raw ->
                    val unwrapped = runCatching {
                        if (raw != null && raw.startsWith("\"")) JSONObject("{\"v\":$raw}").getString("v") else raw.orEmpty()
                    }.getOrDefault("")
                    val parsed = runCatching { JSONObject(unwrapped) }.getOrNull()
                        ?: JSONObject().put("ok", false).put("error", "Eval failed")
                    done.complete(parsed)
                }
            }
            return runCatching { runBlocking { withTimeout(5_000L) { done.await() } } }
                .getOrDefault(JSONObject().put("ok", false).put("error", "Timeout"))
        }

        override fun applyRemoteCredentials(
            email: String,
            password: String,
            saveToVault: Boolean,
            submit: Boolean
        ): JSONObject {
            val done = CompletableDeferred<JSONObject>()
            mainHandler.post {
                val cleanEmail = email.trim()
                if (cleanEmail.isBlank() && password.isBlank()) {
                    done.complete(JSONObject().put("ok", false).put("error", "Empty credentials"))
                    return@post
                }
                if (saveToVault) {
                    credentialVault.save(cleanEmail, password)
                    lastAutoFilledLoginStage = ""
                }
                closeTvModal()
                closeTvMenu()
                webAiPool.hideAllTabsToBackground()
                browserTabs.hideAllTabs()
                youtubeWebView.visibility = View.VISIBLE
                youtubeWebView.requestFocus()
                val curUrl = youtubeWebView.url.orEmpty()
                updateTvModeBarForUrl(curUrl)

                val existing = credentialVault.load()
                val creds = CredentialVault.SavedCredentials(
                    email = cleanEmail.ifBlank { existing?.email.orEmpty() },
                    password = password.ifEmpty { existing?.password.orEmpty() }
                )
                if (saveToVault) {
                    TelemetryLogBuffer.record("AUTH", "Vault saved via /remote (email=${creds.email.isNotBlank()}, pass=${creds.password.isNotEmpty()})")
                }
                pendingRemoteAutoSubmitUntilMs = if (submit) System.currentTimeMillis() + 90_000L else 0L

                if (!HistoryBackResolver.isTransientAuthUrl(curUrl)) {
                    val signInUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fwww.youtube.com%2F"
                    TelemetryLogBuffer.record("AUTH", "Auto-opening Google Sign-In after /remote credential transfer")
                    youtubeWebView.loadUrl(signInUrl)
                    val statusMsg = when {
                        creds.password.isEmpty() -> "Сохранено только имя/email (пароль пуст!). Открываю вход Google."
                        saveToVault -> "Сохранено! Открываю экран входа Google — логин и пароль подставятся автоматически."
                        else -> "Открываю экран входа Google — данные подставятся автоматически."
                    }
                    toast(statusMsg)
                    done.complete(
                        JSONObject()
                            .put("ok", true)
                            .put("filled", false)
                            .put("saved", saveToVault)
                            .put("navigating", true)
                            .put("message", statusMsg)
                    )
                    return@post
                }

                tryAutoFillGoogleSignIn(
                    currentUrl = curUrl,
                    forceSubmit = submit,
                    overrideCreds = creds
                ) { ok, msg ->
                    val statusMsg = if (ok) {
                        if (saveToVault) "$msg и сохранено на приставке." else msg
                    } else if (saveToVault) {
                        "Сохранено в автозаполнение на ТВ. Откройте экран входа Google."
                    } else {
                        msg
                    }
                    toast(statusMsg)
                    done.complete(
                        JSONObject()
                            .put("ok", ok || saveToVault)
                            .put("filled", ok)
                            .put("saved", saveToVault)
                            .put("message", statusMsg)
                    )
                }
            }
            return runCatching { runBlocking { withTimeout(5_000L) { done.await() } } }
                .getOrDefault(JSONObject().put("ok", false).put("error", "Timeout"))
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
                    "toggle_cursor_drag", "cursor_drag" -> {
                        if (prefs.navMode != NavMode.CURSOR) {
                            prefs.navMode = NavMode.CURSOR
                        }
                        applyNavModeUi()
                        val want = if (req.has("dragging")) req.optBoolean("dragging") else !cursorOverlay.isDragging
                        if (want && !cursorOverlay.isDragging) {
                            cursorOverlay.startDrag()
                        } else if (!want && cursorOverlay.isDragging) {
                            cursorOverlay.releaseDrag(cancel = false)
                        }
                        applyNavModeUi()
                        updateMenuLabels()
                    }
                    "set_ua" -> {
                        val profileId = req.optString("profile", "")
                        if (profileId.isNotBlank()) {
                            prefs.uaProfile = UaProfile.fromId(profileId)
                        } else {
                            prefs.uaProfile = if (req.optBoolean("desktopUa", true)) UaProfile.DESKTOP else UaProfile.MOBILE
                        }
                        youtubeWebView.settings.userAgentString = resolveYouTubeUserAgent()
                        updateMenuLabels()
                    }
                    "toggle_toolbar" -> {
                        prefs.showTopToolbar = req.optBoolean("show", !prefs.showTopToolbar)
                        applyToolbarUi()
                        updateMenuLabels()
                    }
                    "read_transcript" -> readActivePageOrTranscript(sendToAiAfter = false)
                    "summarize_video" -> readActivePageOrTranscript(sendToAiAfter = true)
                    "read_page" -> readActivePageOrTranscript(sendToAiAfter = false)
                    "summary_history" -> showSummaryHistoryDialog()
                    "open_tabs_hub" -> openTabsHub()
                    "open_tab" -> {
                        val engine = SearchTarget.fromId(req.optString("engine", "direct_url"))
                        val rawInput = req.optString("url", req.optString("query", "https://www.google.com/"))
                        val url = SearchUrlResolver.resolve(rawInput, engine)
                        val directBypass = if (req.has("direct_bypass")) req.optBoolean("direct_bypass", false) else null
                        openNewBrowserTab(url, directBypass = directBypass)
                    }
                    "search_google" -> {
                        val q = req.optString("query", "")
                        val url = SearchUrlResolver.resolve(q, SearchTarget.GOOGLE)
                        openNewBrowserTab(url, directBypass = false)
                    }
                    "close_tab" -> {
                        val tid = req.optString("tabId", "")
                        val targetId = tid.ifBlank { browserTabs.visibleTabId.orEmpty() }
                        if (targetId.isNotBlank()) {
                            selectedTabIdsForAi -= targetId
                            browserTabs.closeTab(targetId)
                            if (activePaneId == targetId) activePaneId = "youtube"
                            applyWorkspaceLayout()
                        }
                    }
                    "split_view" -> {
                        val count = req.optInt("count", 2)
                        val arr = req.optJSONArray("tab_ids")
                        val ids = (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optString(it)?.takeIf { s -> s.isNotBlank() } }
                        req.optString("active_tab_id", "").takeIf { it.isNotBlank() }?.let { activePaneId = it }
                        setSplitMode(count, autoOpenMissing = false, requestedIds = if (ids.isNotEmpty()) ids else null)
                    }
                    "switch_tab" -> {
                        val pid = req.optString("providerId", "")
                        val prov = WebAiProviderRegistry.getById(pid, prefs.customWebAiUrl)
                        switchToProviderTab(prov)
                    }
                    "return_youtube" -> switchToYouTube()
                    "switch_tv_mode" -> switchToTvLeanbackActivity()
                    "open_leanback_yt", "leanback_yt" -> {
                        closeTvModal()
                        closeTvMenu()
                        closeReader()
                        switchToLeanbackYouTube()
                    }
                    "leanback_yt_tab" -> {
                        closeTvModal()
                        closeTvMenu()
                        closeReader()
                        switchToLeanbackYouTube()
                        val tabName = req.optString("tab", "HOME").uppercase().trim()
                        val tab = runCatching { LeanbackYouTubeController.FeedTab.valueOf(tabName) }
                            .getOrDefault(LeanbackYouTubeController.FeedTab.HOME)
                        leanbackYoutube.switchFeedTab(tab)
                    }
                    "leanback_yt_open_video" -> {
                        val vid = req.optString("videoId", "").trim()
                        if (vid.isNotBlank()) {
                            closeTvModal()
                            closeTvMenu()
                            closeReader()
                            switchToLeanbackYouTube()
                            leanbackYoutube.openVideo(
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
                    "open_native_yt", "native_yt" -> switchToNativeYouTube()
                    "native_yt_tab" -> {
                        switchToNativeYouTube()
                        val tabName = req.optString("tab", "HOME").uppercase().trim()
                        val tab = runCatching { NativeYouTubeController.FeedTab.valueOf(tabName) }
                            .getOrDefault(NativeYouTubeController.FeedTab.HOME)
                        nativeYoutube.switchFeedTab(tab)
                    }
                    "native_yt_open_video" -> {
                        val vid = req.optString("videoId", "").trim()
                        if (vid.isNotBlank()) {
                            switchToNativeYouTube()
                            nativeYoutube.openVideo(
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
                    "open_tv_mode" -> openTvMode()
                    "unload_ai" -> webAiPool.unloadInactiveTabs()
                    "open_settings" -> showSettingsDialog()
                    "set_tunxbox_credentials" -> {
                        req.optString("base_url", "").trim().takeIf { it.isNotBlank() }?.let { prefs.tunXboxBaseUrl = it }
                        if (req.has("token")) {
                            prefs.tunXboxToken = req.optString("token", "")
                        }
                        confirmedRuProtectionAtMs = 0L
                        confirmedDirectHosts.clear()
                        lastTunXboxSummary = "TunXBox: токен сохранён"
                        toast("Токен TunXBox сохранён")
                    }
                    "set_ai_config" -> {
                        req.optString("provider_id", "").trim().takeIf { it.isNotBlank() }?.let { pid ->
                            prefs.selectedProviderId = pid
                        }
                        req.optString("api_base_url", "").trim().takeIf { it.isNotBlank() }?.let { u ->
                            prefs.apiBaseUrl = u
                        }
                        if (req.has("api_key")) {
                            prefs.apiKey = req.optString("api_key", "")
                        }
                        req.optString("api_model", "").trim().takeIf { it.isNotBlank() }?.let { m ->
                            prefs.apiModel = m
                        }
                        if (req.has("auto_summarize")) {
                            prefs.autoSummarizeOnOpen = req.optBoolean("auto_summarize", false)
                        }
                        updateMenuLabels()
                        refreshMenuStatus()
                        toast("ИИ-провайдер: ${WebAiProviderRegistry.getById(prefs.selectedProviderId, prefs.customWebAiUrl).name}")
                    }
                    "open_signin" -> showYouTubeSignInDialog()
                    "open_qr_login" -> showQrCookieLoginModal()
                    "play_native" -> {
                        val vid = req.optString("videoId", "").ifBlank {
                            extractVideoIdFromUrl(youtubeWebView.url.orEmpty())
                        }
                        if (vid.isNotBlank()) {
                            suppressedNativeVideoId = ""
                            launchNativePlayerForVideo(vid, force = true)
                        }
                    }
                    "close_native" -> closeNativePlayer(suppressCurrent = true)
                    "scroll_comments" -> activeWebView().evaluateJavascript("window.__tubePilotNav && window.__tubePilotNav.scrollToComments()", null)
                    "read_comments" -> readCurrentDescriptionAndComments()
                    "native_seek" -> nativePlayer.seekToMs(req.optLong("positionMs", 0L))
                    "native_speed" -> nativePlayer.setSpeed(req.optDouble("speed", 1.0).toFloat())
                    "native_quality" -> nativePlayer.selectHeight(req.optInt("height", 1080))
                    "set_native_player" -> {
                        prefs.nativePlayerEnabled = req.optBoolean("enabled", true)
                        updateMenuLabels()
                    }
                    "set_live_tts" -> {
                        if (req.has("origVolumePercent")) {
                            prefs.liveTtsOrigVolumePercent = req.optInt("origVolumePercent", prefs.liveTtsOrigVolumePercent)
                        }
                        if (req.has("speedPercent")) {
                            prefs.liveTtsSpeedPercent = req.optInt("speedPercent", prefs.liveTtsSpeedPercent)
                        }
                        if (req.has("voiceName")) {
                            prefs.liveTtsVoiceName = req.optString("voiceName", "")
                            applySelectedTtsVoice()
                        }
                        if (req.has("enabled")) {
                            toggleLiveSubtitleTts(forceState = req.optBoolean("enabled", true))
                        } else {
                            applyLiveVideoVolumeImmediate()
                            updateMenuLabels()
                            updateTvModeBarForUrl(youtubeWebView.url.orEmpty())
                        }
                    }
                }
            }
            return JSONObject().put("ok", true).put("action", action)
        }

        override fun jsOverrideAction(req: JSONObject): JSONObject {
            val action = req.optString("action", "list").lowercase().trim()
            val name = req.optString("name", "").trim()
            return when (action) {
                "list" -> JSONObject()
                    .put("ok", true)
                    .put("modules", jsOverrides.listStatus())
                "get" -> {
                    if (name.isBlank()) JSONObject().put("ok", false).put("error", "Missing JS module name")
                    else jsOverrides.getModuleSource(name)
                }
                "set" -> {
                    val code = req.optString("code", "")
                    val res = jsOverrides.setOverride(name, code)
                    if (res.optBoolean("ok", false)) {
                        runOnMainBlocking { hotReloadJsModules(name) }
                    }
                    res.put("hotReloaded", res.optBoolean("ok", false))
                }
                "clear" -> {
                    val res = jsOverrides.clearOverride(name.ifBlank { null })
                    if (res.optBoolean("ok", false)) {
                        runOnMainBlocking { hotReloadJsModules(name.ifBlank { null }) }
                    }
                    res.put("hotReloaded", res.optBoolean("ok", false))
                }
                else -> JSONObject().put("ok", false).put("error", "Unknown js_override action: $action")
            }
        }

        override fun importCookies(url: String, cookies: List<String>): JSONObject {
            val cm = CookieManager.getInstance()
            val entries = cookies.flatMap { CookieImportParser.parseToEntries(it, url) }
            entries.forEach { entry ->
                cm.setCookie(entry.url, entry.header)
            }
            cm.flush()
            TelemetryLogBuffer.record("AUTH", "Imported ${entries.size} cookies via telemetry/QR API")
            if (entries.isNotEmpty()) {
                mainHandler.post {
                    closeTvModal()
                    closeTvMenu()
                    when {
                        isLeanbackYtVisible() -> leanbackYoutube.reloadCurrentFeed()
                        isNativeYtVisible() -> nativeYoutube.reloadCurrentFeed()
                        else -> returnToYouTubeHome()
                    }
                    toast("Cookies (${entries.size}) приняты — обновляю YouTube!")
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
            var copyOk = false
            mainHandler.post {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching {
                        PixelCopy.request(window, bmp, { result ->
                            if (result == PixelCopy.SUCCESS) {
                                copyOk = true
                                latch.countDown()
                            } else {
                                runCatching {
                                    val canvas = Canvas(bmp)
                                    window.decorView.draw(canvas)
                                    copyOk = true
                                }
                                latch.countDown()
                            }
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

        override fun handleMcp(rawBody: String): TubePilotMcpProtocol.HttpResponseData {
            return TubePilotMcpProtocol.handleMcp(rawBody, mcpBackend)
        }

        private val mcpBackend = object : TubePilotMcpProtocol.Backend {
            override fun statusJson(): JSONObject = getStatusJson()
            override fun tabsJson(): JSONObject = getTabsJson()
            override fun recentLogs(lines: Int): org.json.JSONArray = TelemetryLogBuffer.recent(lines)

            override fun openTabTool(args: JSONObject): JSONObject {
                val queryOrUrl = args.optString("url_or_query", "").trim()
                if (queryOrUrl.isBlank()) return JSONObject().put("ok", false).put("error", "Missing url_or_query")
                val engine = SearchTarget.fromId(args.optString("engine", "direct_url"))
                val targetUrl = SearchUrlResolver.resolve(queryOrUrl, engine)
                val hasDirect = args.has("direct_bypass")
                val directBypass = if (hasDirect) args.optBoolean("direct_bypass", false) else SearchUrlResolver.isRussianDomain(targetUrl)
                val waitMs = (args.optDouble("wait_sec", 5.0) * 1000.0).toLong().coerceIn(0L, 20_000L)

                var bypassRes: JSONObject? = null
                if (directBypass) {
                    val host = SearchUrlResolver.registrableDirectHost(targetUrl)
                    bypassRes = runBlocking {
                        applyTunXboxBypassSync(
                            action = if (host.isNotBlank()) "add" else "list",
                            domains = if (host.isNotBlank()) listOf(host) else emptyList(),
                            enableRu = true
                        )
                    }
                }

                val tabDeferred = CompletableDeferred<Pair<BrowserTabManager.CustomTab, CompletableDeferred<Boolean>>>()
                mainHandler.post {
                    val tab = openNewBrowserTab(targetUrl, directBypass = directBypass, skipAsyncBypass = true)
                    val waiter = browserTabs.prepareLoadWaiter(tab.id)
                    tabDeferred.complete(tab to waiter)
                }
                val (tab, waiter) = runBlocking { tabDeferred.await() }
                if (waitMs > 0) {
                    runBlocking { withTimeoutOrNull(waitMs) { waiter.await() } }
                }
                val finalInfo = runOnMainBlocking {
                    val curTitle = tab.webView.title ?: tab.title
                    val antiBot = SearchUrlResolver.isAntiBotTitle(curTitle)
                    JSONObject()
                        .put("ok", true)
                        .put("tabId", tab.id)
                        .put("url", tab.webView.url ?: tab.url)
                        .put("title", curTitle)
                        .put("directBypass", tab.directBypass)
                        .apply {
                            if (antiBot) {
                                put("blockedByAntiBot", true)
                                put("note", "Site returned anti-bot / IP rate-limit check (HTTP 429/CAPTCHA). Do NOT open duplicate tabs or loop retries; ask the user to complete verification manually or use a search engine.")
                            }
                        }
                }
                if (bypassRes != null) {
                    finalInfo.put("bypassResult", bypassRes)
                    if (directBypass && !bypassRes.optBoolean("ok", false)) {
                        finalInfo.put("bypassWarning", "Direct bypass failed (${bypassRes.optString("error")}); page may have loaded through VPN.")
                    }
                }
                return finalInfo
            }

            override fun switchTabTool(args: JSONObject): JSONObject {
                val tid = args.optString("tab_id", "").trim()
                if (tid.isBlank()) return JSONObject().put("ok", false).put("error", "Missing tab_id")
                val ok = runOnMainBlocking {
                    when {
                        tid == "youtube" -> { switchToYouTube(); true }
                        browserTabs.getTab(tid) != null -> { switchToCustomTab(tid); true }
                        WebAiProviderRegistry.all.any { it.id == tid } -> {
                            switchToProviderTab(WebAiProviderRegistry.getById(tid, prefs.customWebAiUrl))
                            true
                        }
                        else -> false
                    }
                }
                return if (ok) {
                    JSONObject().put("ok", true).put("tabId", tid)
                } else {
                    JSONObject().put("ok", false).put("error", "Unknown tab_id: $tid")
                }
            }

            override fun closeTabTool(args: JSONObject): JSONObject {
                val tid = args.optString("tab_id", "").trim()
                if (tid.isBlank()) return JSONObject().put("ok", false).put("error", "Missing tab_id")
                val closed = runOnMainBlocking {
                    val had = (browserTabs.getTab(tid) != null) || webAiPool.loadedProviderIds().contains(tid)
                    if (had) closeTabById(tid)
                    had
                }
                return JSONObject().put("ok", closed).put("tabId", tid)
            }

            override fun navigateTool(args: JSONObject): JSONObject {
                val queryOrUrl = args.optString("url_or_query", "").trim()
                if (queryOrUrl.isBlank()) return JSONObject().put("ok", false).put("error", "Missing url_or_query")
                val tabId = args.optString("tab_id", "").takeIf { it.isNotBlank() }
                val engine = SearchTarget.fromId(args.optString("engine", "direct_url"))
                val targetUrl = SearchUrlResolver.resolve(queryOrUrl, engine)
                val hasDirect = args.has("direct_bypass")
                val directBypass = if (hasDirect) args.optBoolean("direct_bypass", false) else SearchUrlResolver.isRussianDomain(targetUrl)
                val waitMs = (args.optDouble("wait_sec", 5.0) * 1000.0).toLong().coerceIn(0L, 20_000L)

                var bypassRes: JSONObject? = null
                if (directBypass) {
                    val host = SearchUrlResolver.registrableDirectHost(targetUrl)
                    bypassRes = runBlocking {
                        applyTunXboxBypassSync(
                            action = if (host.isNotBlank()) "add" else "list",
                            domains = if (host.isNotBlank()) listOf(host) else emptyList(),
                            enableRu = true
                        )
                    }
                }

                val waiter = runOnMainBlocking {
                    val wv = resolveTabWebView(tabId)
                    val resolvedTabId = tabId ?: (webAiPool.visibleProviderId ?: browserTabs.visibleTabId ?: "youtube")
                    if (browserTabs.getTab(resolvedTabId) != null) {
                        browserTabs.setTabDirectBypass(resolvedTabId, directBypass)
                    }
                    val w = if (browserTabs.getTab(resolvedTabId) != null) {
                        browserTabs.prepareLoadWaiter(resolvedTabId)
                    } else null
                    wv.loadUrl(targetUrl)
                    w
                }
                if (waiter != null && waitMs > 0) {
                    runBlocking { withTimeoutOrNull(waitMs) { waiter.await() } }
                } else if (waitMs > 0) {
                    Thread.sleep(minOf(waitMs, 2500L))
                }
                return runOnMainBlocking {
                    val wv = resolveTabWebView(tabId)
                    val curTitle = wv.title.orEmpty()
                    val antiBot = SearchUrlResolver.isAntiBotTitle(curTitle)
                    JSONObject()
                        .put("ok", true)
                        .put("url", wv.url ?: targetUrl)
                        .put("title", curTitle)
                        .put("directBypass", directBypass)
                        .apply {
                            if (bypassRes != null) {
                                put("bypassResult", bypassRes)
                                if (directBypass && !bypassRes.optBoolean("ok", false)) {
                                    put("bypassWarning", "Direct bypass failed (${bypassRes.optString("error")}); page may have loaded through VPN.")
                                }
                            }
                            if (antiBot) {
                                put("blockedByAntiBot", true)
                                put("note", "Site returned anti-bot / IP rate-limit check (HTTP 429/CAPTCHA). Do NOT open duplicate tabs or loop retries; ask the user to complete verification manually or use a search engine.")
                            }
                        }
                }
            }

            override fun extractPageTool(args: JSONObject): JSONObject {
                val tabId = args.optString("tab_id", "").takeIf { it.isNotBlank() }
                val maxChars = args.optInt("max_chars", 14_000).coerceIn(500, 45_000)
                val maxElements = args.optInt("max_elements", 60).coerceIn(5, 150)
                evalJs(pageReaderJs(), tabId)
                val res = evalJs(
                    "window.__tubePilotPageReader ? window.__tubePilotPageReader.readPage($maxChars, $maxElements) : JSON.stringify({ok:false,error:'pageReader unavailable'})",
                    tabId
                )
                val parsed = runCatching { JSONObject(res.optString("result", "")) }.getOrNull()
                return parsed ?: res
            }

            private fun dispatchNativeTapOnTab(tabId: String?, normX: Float, normY: Float): Boolean {
                return runOnMainBlocking {
                    val wv = resolveTabWebView(tabId)
                    val dm = resources.displayMetrics
                    val w = wv.width.takeIf { it > 0 }
                        ?: youtubeWebView.width.takeIf { it > 0 }
                        ?: dm.widthPixels
                    val h = wv.height.takeIf { it > 0 }
                        ?: youtubeWebView.height.takeIf { it > 0 }
                        ?: (dm.heightPixels * 0.82f).toInt().coerceAtLeast(1)
                    if (w <= 0 || h <= 0) return@runOnMainBlocking false
                    if (wv.width <= 0 || wv.height <= 0) {
                        wv.measure(
                            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
                        )
                        wv.layout(0, 0, w, h)
                    }
                    val x = normX.coerceIn(0.01f, 0.99f) * w
                    val y = normY.coerceIn(0.01f, 0.99f) * h
                    val downTime = SystemClock.uptimeMillis()
                    val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0).apply {
                        source = InputDevice.SOURCE_TOUCHSCREEN
                    }
                    wv.requestFocus()
                    wv.dispatchTouchEvent(down)
                    down.recycle()
                    mainHandler.postDelayed({
                        val upTime = SystemClock.uptimeMillis()
                        val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, x, y, 0).apply {
                            source = InputDevice.SOURCE_TOUCHSCREEN
                        }
                        wv.dispatchTouchEvent(up)
                        up.recycle()
                    }, 45L)
                    true
                }
            }

            private fun runPageAction(tabId: String?, actionObj: JSONObject): JSONObject {
                val useNativeTap = actionObj.optString("op") == "click" && actionObj.optBoolean("nativeTap", true)
                if (useNativeTap) actionObj.put("nativeOnly", true)
                evalJs(pageReaderJs(), tabId)
                val res = evalJs(
                    "window.__tubePilotPageReader ? window.__tubePilotPageReader.executeAction(${actionObj}) : JSON.stringify({ok:false,error:'pageReader unavailable'})",
                    tabId
                )
                val parsed = runCatching { JSONObject(res.optString("result", "")) }.getOrNull() ?: return res
                if (useNativeTap && parsed.optBoolean("ok", false) && parsed.has("nx") && parsed.has("ny")) {
                    val nx = parsed.optDouble("nx", -1.0).toFloat()
                    val ny = parsed.optDouble("ny", -1.0).toFloat()
                    val tapped = if (nx in 0.0f..1.0f && ny in 0.0f..1.0f) {
                        dispatchNativeTapOnTab(tabId, nx, ny)
                    } else false
                    parsed.put("nativeTap", tapped)
                    if (!tapped) {
                        actionObj.put("nativeOnly", false)
                        evalJs("window.__tubePilotPageReader && window.__tubePilotPageReader.executeAction(${actionObj})", tabId)
                    }
                }
                return parsed
            }

            override fun clickTool(args: JSONObject): JSONObject {
                val tabId = args.optString("tab_id", "").takeIf { it.isNotBlank() }
                val payload = JSONObject().put("op", "click")
                if (args.has("el")) payload.put("el", args.optInt("el"))
                if (args.has("marker")) payload.put("marker", args.optString("marker"))
                if (args.has("selector")) payload.put("selector", args.optString("selector"))
                if (args.has("text")) payload.put("text", args.optString("text"))
                if (args.has("nth")) payload.put("nth", args.optInt("nth", 0))
                payload.put("nativeTap", args.optBoolean("native_tap", true))
                val res = runPageAction(tabId, payload)
                val waitMs = (args.optDouble("wait_sec", 0.3) * 1000.0).toLong().coerceIn(0L, 10_000L)
                if (waitMs > 0) Thread.sleep(waitMs)
                return res
            }

            override fun typeTool(args: JSONObject): JSONObject {
                val tabId = args.optString("tab_id", "").takeIf { it.isNotBlank() }
                val payload = JSONObject()
                    .put("op", "type")
                    .put("text", args.optString("text", ""))
                    .put("clear", args.optBoolean("clear", true))
                    .put("submit", args.optBoolean("submit", false))
                if (args.has("el")) payload.put("el", args.optInt("el"))
                if (args.has("marker")) payload.put("marker", args.optString("marker"))
                if (args.has("selector")) payload.put("selector", args.optString("selector"))
                if (args.has("placeholder")) payload.put("placeholder", args.optString("placeholder"))
                val res = runPageAction(tabId, payload)
                val waitMs = (args.optDouble("wait_sec", 0.2) * 1000.0).toLong().coerceIn(0L, 10_000L)
                if (waitMs > 0) Thread.sleep(waitMs)
                return res
            }

            override fun scrollTool(args: JSONObject): JSONObject {
                val tabId = args.optString("tab_id", "").takeIf { it.isNotBlank() }
                val payload = JSONObject()
                    .put("op", "scroll")
                    .put("dir", args.optString("dir", "down"))
                if (args.has("pixels")) payload.put("pixels", args.optInt("pixels"))
                if (args.has("selector")) payload.put("selector", args.optString("selector"))
                return runPageAction(tabId, payload)
            }

            override fun backTool(args: JSONObject): JSONObject {
                val tabId = args.optString("tab_id", "").takeIf { it.isNotBlank() }
                return runOnMainBlocking {
                    val wv = resolveTabWebView(tabId)
                    val couldGoBack = wv.canGoBack()
                    if (couldGoBack) wv.goBack()
                    JSONObject().put("ok", true).put("wentBack", couldGoBack).put("url", wv.url.orEmpty())
                }
            }

            override fun reloadTool(args: JSONObject): JSONObject {
                val tabId = args.optString("tab_id", "").takeIf { it.isNotBlank() }
                return runOnMainBlocking {
                    val wv = resolveTabWebView(tabId)
                    wv.reload()
                    JSONObject().put("ok", true).put("url", wv.url.orEmpty())
                }
            }

            override fun evalJsTool(args: JSONObject): JSONObject {
                val js = args.optString("js", "")
                val tabId = args.optString("tab_id", "").takeIf { it.isNotBlank() }
                return if (js.isBlank()) {
                    JSONObject().put("ok", false).put("error", "Missing js")
                } else {
                    evalJs(js, tabId)
                }
            }

            override fun screenshotTool(): JSONObject {
                val png = captureScreenshotPng()
                if (png == null || png.isEmpty()) {
                    return JSONObject().put("ok", false).put("error", "Screenshot capture unavailable")
                }
                return JSONObject()
                    .put("ok", true)
                    .put("bytes", png.size)
                    .put("mimeType", "image/png")
                    .put(TubePilotMcpProtocol.IMAGE_PAYLOAD_KEY, Base64.encodeToString(png, Base64.NO_WRAP))
            }

            override fun sendKeyTool(args: JSONObject): JSONObject {
                val k = args.optString("key", "").uppercase()
                val keyCode = when (k) {
                    "UP", "DPAD_UP" -> KeyEvent.KEYCODE_DPAD_UP
                    "DOWN", "DPAD_DOWN" -> KeyEvent.KEYCODE_DPAD_DOWN
                    "LEFT", "DPAD_LEFT" -> KeyEvent.KEYCODE_DPAD_LEFT
                    "RIGHT", "DPAD_RIGHT" -> KeyEvent.KEYCODE_DPAD_RIGHT
                    "OK", "CENTER", "DPAD_CENTER" -> KeyEvent.KEYCODE_DPAD_CENTER
                    "ENTER" -> KeyEvent.KEYCODE_ENTER
                    "MENU" -> KeyEvent.KEYCODE_MENU
                    "BACK" -> KeyEvent.KEYCODE_BACK
                    else -> return JSONObject().put("ok", false).put("error", "Unknown key: $k")
                }
                return dispatchRemoteKey(keyCode)
            }

            override fun youtubeInfoTool(args: JSONObject): JSONObject {
                val kind = args.optString("kind", "transcript").lowercase()
                val ts = args.optBoolean("include_timestamps", prefs.includeTimestamps)
                val reqId = "mcp_yt_${seq.getAndIncrement()}"
                val deferred = CompletableDeferred<JSONObject>()
                transcriptCallbacks[reqId] = deferred
                mainHandler.post {
                    youtubeWebView.evaluateJavascript(extractorJs(), null)
                    val callJs = if (kind == "description_comments") {
                        "window.__tubePilotExtractor.runYouTubeDescriptionAndComments(${JSONObject.quote(reqId)});"
                    } else {
                        "window.__tubePilotExtractor.runYouTubeTranscript(${JSONObject.quote(reqId)}, $ts, true);"
                    }
                    youtubeWebView.evaluateJavascript(callJs, null)
                }
                val res = runBlocking { withTimeoutOrNull(20_000L) { deferred.await() } }
                transcriptCallbacks.remove(reqId)
                return res ?: JSONObject().put("ok", false).put("error", "YouTube extraction timeout")
            }

            override fun bypassVpnTool(args: JSONObject): JSONObject {
                val action = args.optString("action", "status").lowercase()
                val arr = args.optJSONArray("domains")
                val domains = (0 until (arr?.length() ?: 0)).mapNotNull { i -> arr?.optString(i) }
                val reload = args.optBoolean("reload", true)
                return runBlocking {
                    when (action) {
                        "status" -> {
                            val listRes = applyTunXboxBypassSync("list", emptyList(), reload = false)
                            val stRes = tunXboxClient.fetchStatus(prefs.tunXboxBaseUrl, prefs.tunXboxToken)
                            val obj = JSONObject()
                                .put("ok", listRes.optBoolean("ok", false) || stRes.isSuccess)
                                .put("tunXboxBaseUrl", prefs.tunXboxBaseUrl)
                                .put("domains", listRes.optJSONArray("domains") ?: org.json.JSONArray())
                            stRes.getOrNull()?.let { st ->
                                obj.put("vpnState", st.vpnState)
                                    .put("activeProfile", st.activeProfileName)
                                    .put("remoteControlEnabled", st.remoteControlEnabled)
                            }
                            obj
                        }
                        "enable_ru" -> applyTunXboxBypassSync("enable_ru", emptyList(), enableRu = true, reload = reload)
                        else -> applyTunXboxBypassSync(action, domains, enableRu = if (action == "add" || action == "set") true else null, reload = reload)
                    }
                }
            }

            override fun googleSearchTool(args: JSONObject): JSONObject {
                val query = args.optString("query", "").trim()
                if (query.isBlank()) return JSONObject().put("ok", false).put("error", "Missing query")
                val targetUrl = SearchUrlResolver.resolve(query, SearchTarget.GOOGLE)
                val requestedTabId = args.optString("tab_id", "").trim()
                val directBypass = args.optBoolean("direct_bypass", false)
                val maxResults = args.optInt("max_results", 10).coerceIn(1, 20)
                val maxChars = args.optInt("max_chars", 8000).coerceIn(500, 30_000)
                val openFirst = args.optBoolean("open_first", false)
                val waitMs = (args.optDouble("wait_sec", 6.0) * 1000.0).toLong().coerceIn(500L, 20_000L)

                if (directBypass) {
                    val host = SearchUrlResolver.registrableDirectHost(targetUrl)
                    runBlocking {
                        applyTunXboxBypassSync(
                            action = if (host.isNotBlank()) "add" else "list",
                            domains = if (host.isNotBlank()) listOf(host) else emptyList(),
                            enableRu = true
                        )
                    }
                }

                val tabPair = runOnMainBlocking {
                    val existingGoogleTab = if (requestedTabId.isNotBlank()) {
                        browserTabs.getTab(requestedTabId)
                    } else {
                        browserTabs.listTabs().firstOrNull { it.url.contains("google.") }
                    }
                    val tab = existingGoogleTab ?: openNewBrowserTab(targetUrl, directBypass = directBypass)
                    if (existingGoogleTab != null) {
                        if (isNativePlayerVisible()) closeNativePlayer(suppressCurrent = false)
                        activePaneId = tab.id
                        ensurePaneInSplitOrder(tab.id)
                        browserTabs.setTabDirectBypass(tab.id, directBypass)
                        val waiter = browserTabs.prepareLoadWaiter(tab.id)
                        tab.webView.loadUrl(targetUrl)
                        applyWorkspaceLayout()
                        tab to waiter
                    } else {
                        val waiter = browserTabs.prepareLoadWaiter(tab.id)
                        tab to waiter
                    }
                }
                val tab = tabPair.first
                val waiter = tabPair.second
                runBlocking { withTimeoutOrNull(minOf(waitMs, 4_500L)) { waiter.await() } }

                var serp = JSONObject().put("ok", false).put("error", "pageReader unavailable")
                val deadlineMs = System.currentTimeMillis() + minOf(waitMs, 8_000L)
                while (true) {
                    evalJs(pageReaderJs(), tab.id)
                    val rawSerp = evalJs(
                        "window.__tubePilotPageReader ? window.__tubePilotPageReader.readGoogleResults($maxResults, $maxChars) : JSON.stringify({ok:false,error:'pageReader unavailable'})",
                        tab.id
                    )
                    val parsed = runCatching { JSONObject(rawSerp.optString("result", "")) }.getOrNull()
                    if (parsed != null) {
                        serp = parsed
                        if (serp.optInt("count", 0) > 0 || serp.optBoolean("captchaDetected", false)) {
                            break
                        }
                    }
                    if (System.currentTimeMillis() >= deadlineMs) break
                    Thread.sleep(400L)
                }
                serp.put("query", query)
                serp.put("tabId", tab.id)

                if (openFirst) {
                    val firstUrl = serp.optJSONArray("results")?.optJSONObject(0)?.optString("url").orEmpty()
                    if (firstUrl.isNotBlank()) {
                        val firstWaiter = runOnMainBlocking {
                            val w = browserTabs.prepareLoadWaiter(tab.id)
                            tab.webView.loadUrl(firstUrl)
                            w
                        }
                        runBlocking { withTimeoutOrNull(minOf(waitMs, 6000L)) { firstWaiter.await() } }
                        serp.put("openedFirstUrl", firstUrl)
                    }
                }
                return serp
            }

            private fun applyAvitoGeoOrFilters(
                tabId: String,
                district: String,
                metro: String,
                condition: String,
                filtersObj: JSONObject?
            ): JSONObject {
                val notes = org.json.JSONArray()
                fun runAct(opPayload: JSONObject): JSONObject = runPageAction(tabId, opPayload)

                // 1) District / Metro via Avito geo drawer
                val geoTargets = listOfNotNull(
                    district.takeIf { it.isNotBlank() },
                    metro.takeIf { it.isNotBlank() }
                )
                if (geoTargets.isNotEmpty()) {
                    val geoClick = runAct(JSONObject().put("op", "click").put("marker", "entry-button/button-geo"))
                    if (!geoClick.optBoolean("ok", false)) {
                        runAct(JSONObject().put("op", "click").put("text", "район, метро"))
                    }
                    Thread.sleep(950L)
                    for (geoTerm in geoTargets) {
                        // Try clicking tab "Метро" / "Район" if present, then type into search input inside geo modal
                        if (geoTerm == metro) {
                            runAct(JSONObject().put("op", "click").put("text", "Метро"))
                            Thread.sleep(350L)
                        } else if (geoTerm == district) {
                            runAct(JSONObject().put("op", "click").put("text", "Район"))
                            Thread.sleep(350L)
                        }
                        val typed = runAct(
                            JSONObject()
                                .put("op", "type")
                                .put("placeholder", "район")
                                .put("text", geoTerm)
                                .put("clear", true)
                        ).let { first ->
                            if (first.optBoolean("ok", false)) first
                            else runAct(JSONObject().put("op", "type").put("placeholder", "метро").put("text", geoTerm).put("clear", true))
                        }.let { second ->
                            if (second.optBoolean("ok", false)) second
                            else runAct(JSONObject().put("op", "type").put("placeholder", "город").put("text", geoTerm).put("clear", true))
                        }
                        if (typed.optBoolean("ok", false)) {
                            Thread.sleep(750L)
                            val picked = runAct(JSONObject().put("op", "click").put("text", geoTerm))
                            notes.put("geo:$geoTerm=${picked.optBoolean("ok", false)}")
                            Thread.sleep(400L)
                        } else {
                            val directPick = runAct(JSONObject().put("op", "click").put("text", geoTerm))
                            notes.put("geoDirect:$geoTerm=${directPick.optBoolean("ok", false)}")
                        }
                    }
                    val applyGeo = runAct(JSONObject().put("op", "click").put("text", "Показать"))
                    if (!applyGeo.optBoolean("ok", false)) {
                        runAct(JSONObject().put("op", "click").put("text", "Выбрать"))
                    }
                    Thread.sleep(1600L)
                }

                // 2) Condition + custom filters via chips / filters drawer
                val allFilters = linkedMapOf<String, String>()
                when (condition.lowercase()) {
                    "used" -> allFilters["Состояние"] = "Б/у"
                    "new" -> allFilters["Состояние"] = "Новое"
                }
                filtersObj?.keys()?.forEach { k ->
                    val v = filtersObj.optString(k, "").trim()
                    if (k.isNotBlank() && v.isNotBlank()) allFilters[k] = v
                }
                if (allFilters.isNotEmpty()) {
                    var openedDrawer = false
                    for ((filterName, filterValue) in allFilters) {
                        // First try direct chip matching value or filterName
                        val chip = runAct(JSONObject().put("op", "click").put("marker", "catalog-sections($filterName)"))
                        if (chip.optBoolean("ok", false)) {
                            Thread.sleep(700L)
                            val opt = runAct(JSONObject().put("op", "click").put("text", filterValue))
                            notes.put("chip:$filterName=$filterValue:${opt.optBoolean("ok", false)}")
                            Thread.sleep(400L)
                            val applyChip = runAct(JSONObject().put("op", "click").put("text", "Показать"))
                            if (applyChip.optBoolean("ok", false)) Thread.sleep(1200L)
                        } else {
                            if (!openedDrawer) {
                                runAct(JSONObject().put("op", "click").put("marker", "entry-button/button-filters"))
                                Thread.sleep(900L)
                                openedDrawer = true
                            }
                            runAct(JSONObject().put("op", "click").put("text", filterName))
                            Thread.sleep(400L)
                            val opt = runAct(JSONObject().put("op", "click").put("text", filterValue))
                            notes.put("filter:$filterName=$filterValue:${opt.optBoolean("ok", false)}")
                            Thread.sleep(350L)
                        }
                    }
                    if (openedDrawer) {
                        runAct(JSONObject().put("op", "click").put("text", "Показать"))
                        Thread.sleep(1500L)
                    }
                }
                return JSONObject().put("appliedNotes", notes)
            }

            override fun avitoSearchTool(args: JSONObject): JSONObject {
                val spec = AvitoUrlBuilder.AvitoSearchSpec(
                    query = args.optString("query", ""),
                    region = args.optString("region", ""),
                    category = args.optString("category", ""),
                    priceMin = if (args.has("price_min")) args.optInt("price_min") else null,
                    priceMax = if (args.has("price_max")) args.optInt("price_max") else null,
                    sort = args.optString("sort", "default"),
                    sellerType = args.optString("seller_type", "all"),
                    deliveryOnly = args.optBoolean("delivery_only", false),
                    page = args.optInt("page", 1).coerceAtLeast(1)
                )
                val targetUrl = AvitoUrlBuilder.buildSearchUrl(spec)
                val requestedTabId = args.optString("tab_id", "").trim()
                val maxResults = args.optInt("max_results", 20).coerceIn(1, 50)
                val waitMs = (args.optDouble("wait_sec", 6.0) * 1000.0).toLong().coerceIn(500L, 20_000L)

                runBlocking {
                    applyTunXboxBypassSync(
                        action = "add",
                        domains = listOf("avito.ru"),
                        enableRu = true
                    )
                }

                val tabPair = runOnMainBlocking {
                    val existingAvitoTab = if (requestedTabId.isNotBlank()) {
                        browserTabs.getTab(requestedTabId)
                    } else {
                        browserTabs.listTabs().firstOrNull { it.url.contains("avito.ru", ignoreCase = true) }
                            ?: browserTabs.listTabs().firstOrNull()
                    }
                    val tab = existingAvitoTab ?: openNewBrowserTab(targetUrl, directBypass = true, skipAsyncBypass = true)
                    if (existingAvitoTab != null) {
                        if (isNativePlayerVisible()) closeNativePlayer(suppressCurrent = false)
                        activePaneId = tab.id
                        ensurePaneInSplitOrder(tab.id)
                        browserTabs.setTabDirectBypass(tab.id, true)
                        val waiter = browserTabs.prepareLoadWaiter(tab.id)
                        tab.webView.loadUrl(targetUrl)
                        applyWorkspaceLayout()
                        tab to waiter
                    } else {
                        val waiter = browserTabs.prepareLoadWaiter(tab.id)
                        tab to waiter
                    }
                }
                val tab = tabPair.first
                val waiter = tabPair.second
                runBlocking { withTimeoutOrNull(minOf(waitMs, 5_000L)) { waiter.await() } }
                Thread.sleep(900L)

                val curTitle = runOnMainBlocking { tab.webView.title.orEmpty() }
                if (SearchUrlResolver.isAntiBotTitle(curTitle)) {
                    return JSONObject()
                        .put("ok", true)
                        .put("tabId", tab.id)
                        .put("url", runOnMainBlocking { tab.webView.url ?: targetUrl })
                        .put("title", curTitle)
                        .put("blockedByAntiBot", true)
                        .put("note", "Avito returned anti-bot / IP check. Do NOT loop retries; ask user to align IP in TunXBox or complete check manually.")
                }

                val district = args.optString("district", "").trim()
                val metro = args.optString("metro", "").trim()
                val condition = args.optString("condition", "all").trim()
                val filtersObj = args.optJSONObject("filters")
                val filterStatus = if (district.isNotEmpty() || metro.isNotEmpty() || condition != "all" || (filtersObj != null && filtersObj.length() > 0)) {
                    applyAvitoGeoOrFilters(tab.id, district, metro, condition, filtersObj)
                } else {
                    null
                }

                evalJs(pageReaderJs(), tab.id)
                val rawSerp = evalJs(
                    "window.__tubePilotPageReader ? window.__tubePilotPageReader.readAvitoSerp($maxResults) : JSON.stringify({ok:false,error:'pageReader unavailable'})",
                    tab.id
                )
                val serp = runCatching { JSONObject(rawSerp.optString("result", "")) }.getOrNull()
                    ?: JSONObject().put("ok", false).put("error", "Avito SERP parse failed")
                serp.put("tabId", tab.id)
                serp.put("requestedUrl", targetUrl)
                if (filterStatus != null) {
                    serp.put("appliedFiltersMeta", filterStatus)
                }
                return serp
            }

            override fun avitoItemTool(args: JSONObject): JSONObject {
                val url = args.optString("url", "").trim()
                val requestedTabId = args.optString("tab_id", "").trim()
                val waitMs = (args.optDouble("wait_sec", 5.0) * 1000.0).toLong().coerceIn(500L, 20_000L)
                val tabId = if (url.isNotBlank()) {
                    val tabPair = runOnMainBlocking {
                        val existing = if (requestedTabId.isNotBlank()) {
                            browserTabs.getTab(requestedTabId)
                        } else {
                            browserTabs.listTabs().firstOrNull { it.url.contains("avito.ru", ignoreCase = true) }
                                ?: browserTabs.listTabs().firstOrNull()
                        }
                        val tab = existing ?: openNewBrowserTab(url, directBypass = true, skipAsyncBypass = true)
                        if (existing != null) {
                            activePaneId = tab.id
                            ensurePaneInSplitOrder(tab.id)
                            browserTabs.setTabDirectBypass(tab.id, true)
                            val w = browserTabs.prepareLoadWaiter(tab.id)
                            tab.webView.loadUrl(url)
                            applyWorkspaceLayout()
                            tab to w
                        } else {
                            val w = browserTabs.prepareLoadWaiter(tab.id)
                            tab to w
                        }
                    }
                    runBlocking { withTimeoutOrNull(minOf(waitMs, 5_000L)) { tabPair.second.await() } }
                    Thread.sleep(700L)
                    tabPair.first.id
                } else {
                    requestedTabId.ifBlank {
                        runOnMainBlocking { browserTabs.visibleTabId ?: browserTabs.listTabs().firstOrNull()?.id.orEmpty() }
                    }
                }
                if (tabId.isBlank()) return JSONObject().put("ok", false).put("error", "No Avito tab open")
                evalJs(pageReaderJs(), tabId)
                val raw = evalJs(
                    "window.__tubePilotPageReader ? window.__tubePilotPageReader.readAvitoItem() : JSON.stringify({ok:false,error:'pageReader unavailable'})",
                    tabId
                )
                val parsed = runCatching { JSONObject(raw.optString("result", "")) }.getOrNull()
                    ?: JSONObject().put("ok", false).put("error", "Avito item parse failed")
                return parsed.put("tabId", tabId)
            }

            override fun updateJsTool(args: JSONObject): JSONObject = jsOverrideAction(args)

            override fun splitViewTool(args: JSONObject): JSONObject {
                return runOnMainBlocking {
                    val arr = args.optJSONArray("tab_ids")
                    val ids = (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optString(it)?.takeIf { s -> s.isNotBlank() } }
                    val activeArg = args.optString("active_tab_id", "").trim()
                    if (activeArg.isNotBlank() && allManagedTabIds().contains(activeArg)) {
                        activePaneId = activeArg
                    }
                    val count = if (args.has("count")) {
                        args.optInt("count", splitPaneCount)
                    } else if (ids.isNotEmpty()) {
                        ids.size
                    } else {
                        splitPaneCount
                    }
                    setSplitMode(
                        count = count,
                        autoOpenMissing = false,
                        requestedIds = if (ids.isNotEmpty()) ids else null
                    )
                    JSONObject()
                        .put("ok", true)
                        .put("splitCount", visibleSplitPaneIds().size)
                        .put("requestedCount", splitPaneCount)
                        .put("activeTabId", activePaneId)
                        .put("visiblePanes", org.json.JSONArray(visibleSplitPaneIds()))
                        .put("availableTabs", org.json.JSONArray(allManagedTabIds()))
                }
            }
        }

        private fun <T> runOnMainBlocking(block: () -> T): T {
            if (Looper.myLooper() == Looper.getMainLooper()) return block()
            val deferred = CompletableDeferred<T>()
            mainHandler.post {
                runCatching { block() }
                    .onSuccess { deferred.complete(it) }
                    .onFailure { deferred.completeExceptionally(it) }
            }
            return runBlocking { withTimeout(5_000L) { deferred.await() } }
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
        ApkPushInstaller.setForegroundActivity(this, false)
        CookieManager.getInstance().flush()
        liveSubTtsJob?.cancel()
        liveSubTtsJob = null
        if (prefs.liveSubtitleTtsEnabled) {
            tts?.stop()
        }
        if (::nativePlayer.isInitialized && isNativePlayerVisible()) {
            nativePlayer.onHostPause()
        }
        youtubeWebView.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntentExtras(intent)
        if (ApkPushInstaller.isAppForeground) {
            ApkPushInstaller.checkPendingUpdateOnResume(this, intent)
        }
    }

    private fun syncAllWebViewsNetworkState() {
        WebViewNetworkHelper.syncWebViewNetwork(youtubeWebView)
        if (::browserTabs.isInitialized) {
            browserTabs.syncNetworkStateAll()
        }
        if (::webAiPool.isInitialized) {
            webAiPool.syncNetworkStateAll()
        }
    }

    override fun onResume() {
        super.onResume()
        ApkPushInstaller.setForegroundActivity(this, true)
        youtubeWebView.onResume()
        syncAllWebViewsNetworkState()
        syncLiveSubtitleTtsState()
        refreshIpInfoAsync(force = false)
        ApkPushInstaller.checkPendingUpdateOnResume(this, intent)
    }

    override fun onDestroy() {
        WebViewNetworkHelper.unregisterNetworkCallback(this, networkCallback)
        networkCallback = null
        mainHandler.removeCallbacksAndMessages(null)
        liveSubTtsJob?.cancel()
        nativeLaunchJob?.cancel()
        if (::nativePlayer.isInitialized) {
            nativePlayer.close(notifyFallback = false)
        }
        if (!switchingMode) {
            stopTelemetryServer()
        }
        activeAiJob?.cancel()
        tts?.stop()
        tts?.shutdown()
        if (::webAiPool.isInitialized) webAiPool.destroyAll()
        if (::browserTabs.isInitialized) browserTabs.destroyAll()
        if (::youtubeWebView.isInitialized) youtubeWebView.destroy()
        super.onDestroy()
    }

    private inner class YouTubeJsBridge {
        @JavascriptInterface
        fun onTranscriptResult(requestId: String, jsonPayload: String) {
            val parsed = runCatching { JSONObject(jsonPayload) }.getOrNull()
                ?: JSONObject().put("ok", false).put("error", "Invalid transcript JSON")
            transcriptCallbacks.remove(requestId)?.complete(parsed)
        }

        @JavascriptInterface
        fun summarizeFeedVideo(videoId: String, title: String, videoUrl: String) {
            mainHandler.post {
                summarizeVideoByIdFromFeed(videoId, title, videoUrl)
            }
        }

        @JavascriptInterface
        fun onSpaUrlChanged(rawUrl: String?) {
            mainHandler.post {
                val u = rawUrl?.takeIf { it.isNotBlank() } ?: youtubeWebView.url.orEmpty()
                if (u.contains("youtube.com")) {
                    updateTvModeBarForUrl(u)
                    injectTvPerfIfNeeded(youtubeWebView, u)
                    schedulePrefetchIfVideo(u)
                    applyBadgeUi()
                }
            }
        }

        @JavascriptInterface
        fun onPlayerStreamResult(requestId: String, jsonPayload: String) {
            streamCallbacks.remove(requestId)?.complete(jsonPayload)
        }

        @JavascriptInterface
        fun focusTopBar() {
            mainHandler.post {
                if (prefs.navMode == NavMode.SPATIAL && customView == null) {
                    if (!prefs.showTopToolbar || topToolbar.visibility != View.VISIBLE) {
                        prefs.showTopToolbar = true
                        applyToolbarUi()
                        updateMenuLabels()
                    }
                    focusTopNativeBar()
                }
            }
        }

        @JavascriptInterface
        fun startVoiceSearch() {
            mainHandler.post {
                launchVoiceSearch(null)
            }
        }

        @JavascriptInterface
        fun tapNormalizedPoint(normX: Float, normY: Float) {
            mainHandler.post {
                val wv = activeWebView()
                val w = wv.width
                val h = wv.height
                if (w <= 0 || h <= 0) return@post
                val x = (normX.coerceIn(0.01f, 0.99f)) * w
                val y = (normY.coerceIn(0.01f, 0.99f)) * h
                val now = SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0).apply {
                    source = InputDevice.SOURCE_TOUCHSCREEN
                }
                val up = MotionEvent.obtain(now, now + 40L, MotionEvent.ACTION_UP, x, y, 0).apply {
                    source = InputDevice.SOURCE_TOUCHSCREEN
                }
                wv.requestFocus()
                wv.dispatchTouchEvent(down)
                wv.dispatchTouchEvent(up)
                down.recycle()
                up.recycle()
            }
        }
    }
}
