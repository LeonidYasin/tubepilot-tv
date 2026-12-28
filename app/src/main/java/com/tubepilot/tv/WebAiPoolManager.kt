package com.tubepilot.tv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages a lazy LRU pool of background WebView tabs for Web AI providers (DeepSeek, Claude,
 * ChatGPT, Qwen, Gemini, Grok, Custom URL) so memory stays safe on 2 GB RAM devices like Mi Box 4
 * while preserving login sessions in CookieManager.
 */
class WebAiPoolManager(
    private val context: Context,
    private val poolContainer: FrameLayout,
    private val prefs: AppPrefs,
    private val desktopUserAgent: String,
    private val bridgeAssetJsProvider: () -> String,
    private val navAssetJsProvider: () -> String,
    private val keepPoolWebViewsVisible: Boolean = false
) {
    data class PoolEntry(
        val providerId: String,
        val webView: WebView,
        var pageFinished: Boolean = false,
        var activeTranscriptVideoId: String = ""
    )

    data class QueryResult(
        val ok: Boolean,
        val text: String = "",
        val error: String = "",
        val needsManualTab: Boolean = false,
        val attachedFile: Boolean = false,
        val noFileInput: Boolean = false
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val pool = LinkedHashMap<String, PoolEntry>(4, 0.75f, true)
    private val injectCallbacks = ConcurrentHashMap<String, CompletableDeferred<JSONObject>>()
    private val reqSeq = AtomicLong(1L)

    var visibleProviderId: String? = null
        private set

    var activePopupWebView: WebView? = null
        private set

    var tvFitScaleEnabled: Boolean = true
        set(value) {
            field = value
            applyTvFitScaleToVisible()
        }

    var onUiStateChanged: (() -> Unit)? = null
    var onPopupGoogleBlocked: ((String) -> Unit)? = null

    fun activeTabSummary(): String {
        if (pool.isEmpty()) return "Фоновые вкладки ИИ: 0 (ленивый режим)"
        val names = pool.keys.joinToString(", ") { id ->
            WebAiProviderRegistry.getById(id, prefs.customWebAiUrl).name.removeSuffix(" Web")
        }
        return "В памяти (${pool.size}/${prefs.maxAliveWebAiTabs}): $names"
    }

    fun loadedProviderIds(): Set<String> = pool.keys.toSet()

    fun canReuseTranscriptSession(providerId: String, videoId: String): Boolean {
        if (videoId.isBlank()) return false
        val entry = pool[providerId] ?: return false
        if (!entry.pageFinished || entry.activeTranscriptVideoId != videoId) return false
        val curUrl = entry.webView.url.orEmpty().lowercase()
        return curUrl.isNotBlank() && !curUrl.contains("login") && !curUrl.contains("auth")
    }

    fun markTranscriptSession(providerId: String, videoId: String) {
        pool[providerId]?.activeTranscriptVideoId = videoId
    }

    fun clearTranscriptSession(providerId: String) {
        pool[providerId]?.activeTranscriptVideoId = ""
    }

    fun getWebView(providerId: String): WebView? = pool[providerId]?.webView

    fun getInteractableWebView(providerId: String): WebView? {
        return activePopupWebView ?: pool[providerId]?.webView
    }

    fun hasActivePopup(): Boolean = activePopupWebView != null

    fun currentVisibleWebView(): WebView? {
        if (activePopupWebView != null) return activePopupWebView
        val id = visibleProviderId ?: return null
        return pool[id]?.webView
    }

    fun closeActivePopup(): Boolean {
        val popup = activePopupWebView ?: return false
        activePopupWebView = null
        runCatching {
            CookieManager.getInstance().flush()
            popup.stopLoading()
            popup.onPause()
            poolContainer.removeView(popup)
            popup.destroy()
        }
        val parentWv = visibleProviderId?.let { pool[it]?.webView }
        parentWv?.let {
            it.visibility = View.VISIBLE
            it.isFocusable = true
            it.isFocusableInTouchMode = true
            it.bringToFront()
            it.requestFocus()
        }
        TelemetryLogBuffer.record("WEBAI", "Closed WebAI OAuth popup")
        onUiStateChanged?.invoke()
        return true
    }

    fun applyTvFitScaleToVisible() {
        visibleProviderId?.let { pid ->
            pool[pid]?.webView?.let { injectTvFitViewport(it) }
        }
        activePopupWebView?.let { injectTvFitViewport(it) }
    }

    fun showProviderTab(provider: WebAiProvider): WebView {
        closeActivePopup()
        val entry = getOrCreateEntry(provider)
        visibleProviderId = provider.id
        pool.values.forEach { other ->
            if (other.providerId == provider.id) {
                other.webView.visibility = View.VISIBLE
                other.webView.isFocusable = true
                other.webView.isFocusableInTouchMode = true
                other.webView.onResume()
                other.webView.bringToFront()
                other.webView.requestFocus()
                injectTvFitViewport(other.webView)
            } else {
                other.webView.visibility = View.INVISIBLE
                other.webView.isFocusable = false
            }
        }
        return entry.webView
    }

    fun hideAllTabsToBackground() {
        closeActivePopup()
        visibleProviderId = null
        pool.values.forEach { entry ->
            entry.webView.visibility = View.INVISIBLE
            entry.webView.isFocusable = false
        }
    }

    fun applyPaneBounds(rects: Map<String, SplitLayoutPlanner.PaneRect>, focusedId: String) {
        visibleProviderId = if (rects.containsKey(focusedId)) focusedId else null
        pool.values.forEach { entry ->
            val rect = rects[entry.providerId]
            if (rect != null) {
                val lp = (entry.webView.layoutParams as? FrameLayout.LayoutParams)
                    ?: FrameLayout.LayoutParams(rect.width, rect.height)
                lp.width = rect.width
                lp.height = rect.height
                lp.leftMargin = rect.left
                lp.topMargin = rect.top
                entry.webView.layoutParams = lp
                entry.webView.visibility = View.VISIBLE
                entry.webView.isFocusable = true
                entry.webView.isFocusableInTouchMode = true
                entry.webView.onResume()
                if (entry.providerId == focusedId) {
                    entry.webView.bringToFront()
                }
            } else {
                entry.webView.visibility = View.INVISIBLE
                entry.webView.isFocusable = false
            }
        }
    }

    fun closeProvider(providerId: String): Boolean {
        val removed = pool.remove(providerId) ?: return false
        if (visibleProviderId == providerId) {
            closeActivePopup()
            visibleProviderId = null
        }
        destroyEntry(removed)
        return true
    }

    fun unloadInactiveTabs() {
        val toRemove = pool.keys.filter { it != visibleProviderId }
        toRemove.forEach { id ->
            pool.remove(id)?.let { destroyEntry(it) }
        }
    }

    fun destroyAll() {
        closeActivePopup()
        pool.values.toList().forEach { destroyEntry(it) }
        pool.clear()
        visibleProviderId = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun getOrCreateEntry(provider: WebAiProvider): PoolEntry {
        pool[provider.id]?.let { existing ->
            return existing
        }

        val maxTabs = prefs.maxAliveWebAiTabs.coerceIn(1, 4)
        while (pool.size >= maxTabs) {
            val eldestKey = pool.keys.firstOrNull { it != visibleProviderId } ?: break
            pool.remove(eldestKey)?.let { destroyEntry(it) }
        }

        val wv = WebView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            visibility = if (keepPoolWebViewsVisible) View.VISIBLE else View.INVISIBLE
            isFocusable = false
        }
        configureWebView(wv)
        wv.addJavascriptInterface(WebAiJsBridge(), "TubePilotNative")

        val entry = PoolEntry(provider.id, wv, pageFinished = false)
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return !(url.startsWith("http://") || url.startsWith("https://"))
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                entry.pageFinished = false
                WebViewNetworkHelper.syncWebViewNetwork(view)
                TelemetryLogBuffer.record("WEBAI", "Start ${provider.id}: ${url.orEmpty()}")
                onUiStateChanged?.invoke()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                entry.pageFinished = true
                WebViewNetworkHelper.syncWebViewNetwork(view)
                val curUrl = url.orEmpty()
                TelemetryLogBuffer.record("WEBAI", "Loaded ${provider.id}: $curUrl")
                CookieManager.getInstance().flush()
                view?.evaluateJavascript(bridgeAssetJsProvider(), null)
                view?.evaluateJavascript(navAssetJsProvider(), null)
                injectTvFitViewport(view)
                checkGoogleOAuthBlock(view, curUrl)
                onUiStateChanged?.invoke()
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val transport = (resultMsg?.obj as? WebView.WebViewTransport) ?: return false
                return openOAuthPopupWindow(transport, resultMsg)
            }

            override fun onCloseWindow(window: WebView?) {
                if (window === activePopupWebView) {
                    closeActivePopup()
                }
            }
        }

        poolContainer.addView(wv)
        pool[provider.id] = entry
        TelemetryLogBuffer.record("WEBAI", "Created WebView tab: ${provider.id}")
        wv.loadUrl(provider.homeUrl)
        return entry
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openOAuthPopupWindow(transport: WebView.WebViewTransport, resultMsg: Message): Boolean {
        closeActivePopup()
        val popupWv = WebView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            visibility = View.VISIBLE
            isFocusable = true
            isFocusableInTouchMode = true
        }
        configureWebView(popupWv)
        popupWv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                return !(u.startsWith("http://") || u.startsWith("https://"))
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                WebViewNetworkHelper.syncWebViewNetwork(view)
                TelemetryLogBuffer.record("WEBAI", "Popup start: ${url.orEmpty()}")
                onUiStateChanged?.invoke()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                WebViewNetworkHelper.syncWebViewNetwork(view)
                val curUrl = url.orEmpty()
                TelemetryLogBuffer.record("WEBAI", "Popup finish: $curUrl")
                CookieManager.getInstance().flush()
                view?.evaluateJavascript(navAssetJsProvider(), null)
                injectTvFitViewport(view)
                checkGoogleOAuthBlock(view, curUrl)
                onUiStateChanged?.invoke()
            }
        }
        popupWv.webChromeClient = object : WebChromeClient() {
            override fun onCloseWindow(window: WebView?) {
                closeActivePopup()
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                nestedMsg: Message?
            ): Boolean {
                val nestedTransport = (nestedMsg?.obj as? WebView.WebViewTransport) ?: return false
                nestedTransport.webView = popupWv
                nestedMsg.sendToTarget()
                return true
            }
        }

        poolContainer.addView(popupWv)
        popupWv.bringToFront()
        popupWv.requestFocus()
        activePopupWebView = popupWv
        transport.webView = popupWv
        resultMsg.sendToTarget()
        TelemetryLogBuffer.record("WEBAI", "Opened WebAI OAuth popup window")
        onUiStateChanged?.invoke()
        return true
    }

    private fun checkGoogleOAuthBlock(view: WebView?, curUrl: String) {
        if (!curUrl.contains("accounts.google.com") && !curUrl.contains("/signin/rejected")) return
        if (curUrl.contains("/signin/rejected")) {
            TelemetryLogBuffer.record("AUTH", "Google blocked WebView OAuth ($curUrl)", isError = true)
            onPopupGoogleBlocked?.invoke(curUrl)
            return
        }
        view?.evaluateJavascript(
            "(function(){var t=(document.body&&document.body.innerText)||'';return /browser or app may not be secure|приложение небезопасны|disallowed_useragent/i.test(t);})()"
        ) { res ->
            if (res == "true") {
                TelemetryLogBuffer.record("AUTH", "Google disallowed_useragent in WebAI ($curUrl)", isError = true)
                onPopupGoogleBlocked?.invoke(curUrl)
            }
        }
    }

    private fun injectTvFitViewport(wv: WebView?) {
        wv ?: return
        val wantMode = if (tvFitScaleEnabled) "fit" else "100"
        val js = """
            (function(){
              var w = window.innerWidth || 0;
              var h = window.innerHeight || 0;
              var sw = (window.screen && window.screen.width) || w;
              var sh = (window.screen && window.screen.height) || h;
              var want = '$wantMode';
              var isWideCompact = (sw > sh && (h < 600 || sw < 1200));
              if (want === 'fit' && !isWideCompact) return;
              var meta = document.querySelector('meta[name="viewport"]');
              if (!meta) {
                meta = document.createElement('meta');
                meta.name = 'viewport';
                if (document.head) document.head.appendChild(meta);
              }
              if (!meta) return;
              if (want === 'fit') {
                meta.setAttribute('content', 'width=1260, initial-scale=0.76, minimum-scale=0.45, maximum-scale=2.0, user-scalable=yes');
              } else {
                meta.setAttribute('content', 'width=device-width, initial-scale=1.0, minimum-scale=0.5, maximum-scale=2.0, user-scalable=yes');
              }
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: WebView) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = 100
            userAgentString = desktopUserAgent
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        WebViewNetworkHelper.syncWebViewNetwork(wv)
    }

    fun syncNetworkStateAll() {
        pool.values.forEach { WebViewNetworkHelper.syncWebViewNetwork(it.webView) }
        WebViewNetworkHelper.syncWebViewNetwork(activePopupWebView)
    }

    private fun destroyEntry(entry: PoolEntry) {
        runCatching {
            entry.webView.stopLoading()
            entry.webView.onPause()
            poolContainer.removeView(entry.webView)
            entry.webView.destroy()
        }
    }

    suspend fun queryProvider(
        provider: WebAiProvider,
        promptText: String,
        newChat: Boolean = false,
        attachmentName: String = "",
        attachmentText: String = "",
        onStatus: (String) -> Unit,
        onPartialText: (String) -> Unit
    ): QueryResult = withContext(Dispatchers.Main) {
        val entry = getOrCreateEntry(provider)
        if (keepPoolWebViewsVisible) {
            entry.webView.visibility = View.VISIBLE
            entry.webView.isFocusable = false
        }
        entry.webView.onResume()
        onStatus("Загрузка ${provider.name}...")

        val deadlineMs = System.currentTimeMillis() + 55_000L
        var readyObj: JSONObject? = null
        var lastReason = ""
        var lastDiag = ""
        var loggedMid = false
        while (System.currentTimeMillis() < deadlineMs) {
            if (entry.pageFinished) {
                val bridgeCode = bridgeAssetJsProvider()
                val raw = evaluateAsync(
                    entry.webView,
                    """
                    (function(){
                      if (!window.__tubePilotWebAi) {
                        $bridgeCode
                      }
                      if (window.__tubePilotWebAi) {
                        return window.__tubePilotWebAi.checkReady(${provider.toJsJson()});
                      }
                      return JSON.stringify({
                        ready: false,
                        reason: 'bridge_missing',
                        title: document.title || '',
                        url: location.href || '',
                        bodyLen: (document.body && document.body.innerText) ? document.body.innerText.length : 0
                      });
                    })()
                    """.trimIndent()
                )
                val parsed = parseEvalJson(raw)
                if (parsed?.optBoolean("ready", false) == true) {
                    readyObj = parsed
                    break
                }
                val reason = parsed?.optString("reason", "").orEmpty()
                if (reason.isNotBlank()) lastReason = reason
                val diagTitle = parsed?.optString("title", "").orEmpty()
                val diagUrl = parsed?.optString("url", "").orEmpty()
                val bodyLen = parsed?.optInt("bodyLen", -1) ?: -1
                lastDiag = "title='$diagTitle' url='$diagUrl' rawLen=${raw.length} body=$bodyLen"
                if (!loggedMid && System.currentTimeMillis() > deadlineMs - 38_000L) {
                    loggedMid = true
                    TelemetryLogBuffer.record("WEBAI", "${provider.id} still waiting: reason=$lastReason $lastDiag")
                }
                if (reason == "challenge") {
                    TelemetryLogBuffer.record("WEBAI", "${provider.id} blocked in checkReady: reason=$reason $lastDiag", isError = true)
                    return@withContext QueryResult(
                        ok = false,
                        error = parsed?.optString("message", "Требуется проверка безопасности во вкладке ${provider.name}.").orEmpty(),
                        needsManualTab = true
                    )
                }
                if (reason == "login_required") {
                    val elapsedMs = 55_000L - (deadlineMs - System.currentTimeMillis())
                    if (elapsedMs >= 8_000L && diagUrl.isNotBlank() && bodyLen > 120) {
                        TelemetryLogBuffer.record("WEBAI", "${provider.id} blocked in checkReady: reason=$reason $lastDiag", isError = true)
                        return@withContext QueryResult(
                            ok = false,
                            error = parsed?.optString("message", "Требуется вход во вкладке ${provider.name}.").orEmpty(),
                            needsManualTab = true
                        )
                    }
                }
            }
            delay(750L)
        }

        if (readyObj == null) {
            TelemetryLogBuffer.record("WEBAI", "${provider.id} readiness timeout (pageFinished=${entry.pageFinished}, lastReason=$lastReason, $lastDiag)", isError = true)
            return@withContext QueryResult(
                ok = false,
                error = "Вкладка ${provider.name} не успела открыть чат ($lastReason). Нажмите «📱 Режим смартфона» и проверьте вкладку ${provider.name}.",
                needsManualTab = true
            )
        }

        if (attachmentText.isNotBlank() && !readyObj.optBoolean("hasFileInput", false)) {
            return@withContext QueryResult(
                ok = false,
                error = "У ${provider.name} не найдено поле загрузки файла.",
                noFileInput = true
            )
        }

        if (newChat) {
            entry.activeTranscriptVideoId = ""
            val ncRaw = evaluateAsync(
                entry.webView,
                "window.__tubePilotWebAi && window.__tubePilotWebAi.triggerNewChat(${provider.toJsJson()})"
            )
            val ncClicked = parseEvalJson(ncRaw)?.optBoolean("clicked", false) ?: false
            val curUrlNow = entry.webView.url.orEmpty().lowercase()
            if (!ncClicked && (curUrlNow.contains("/a/chat/") || curUrlNow.contains("/chat/") || readyObj.optInt("assistantCount", 0) > 0)) {
                entry.pageFinished = false
                entry.webView.loadUrl(provider.homeUrl)
                val navDeadline = System.currentTimeMillis() + 12_000L
                while (System.currentTimeMillis() < navDeadline) {
                    delay(450L)
                    if (entry.pageFinished) {
                        val bCode = bridgeAssetJsProvider()
                        val r2 = evaluateAsync(
                            entry.webView,
                            "(function(){if(!window.__tubePilotWebAi){$bCode}return window.__tubePilotWebAi?window.__tubePilotWebAi.checkReady(${provider.toJsJson()}):'{}';})()"
                        )
                        val p2 = parseEvalJson(r2)
                        val rsn2 = p2?.optString("reason", "").orEmpty()
                        if (rsn2 == "challenge" || rsn2 == "login_required") {
                            TelemetryLogBuffer.record("WEBAI", "${provider.id} blocked after home reload: $rsn2", isError = true)
                            return@withContext QueryResult(
                                ok = false,
                                error = p2?.optString("message").orEmpty().ifBlank { "Требуется проверка или вход в ${provider.name}." },
                                needsManualTab = true
                            )
                        }
                        if (p2?.optBoolean("ready", false) == true) break
                    }
                }
            } else {
                delay(1100L)
            }
        }

        onStatus(
            if (attachmentText.isNotBlank()) "Загрузка файла $attachmentName в ${provider.name}..."
            else "Отправка запроса в ${provider.name}..."
        )
        val reqId = "req_${reqSeq.getAndIncrement()}"
        val deferred = CompletableDeferred<JSONObject>()
        injectCallbacks[reqId] = deferred

        val promptJson = JSONObject.quote(promptText)
        val reqIdJson = JSONObject.quote(reqId)
        val attNameJson = JSONObject.quote(attachmentName)
        val attTextJson = JSONObject.quote(attachmentText)
        entry.webView.evaluateJavascript(
            "window.__tubePilotWebAi.injectAndSubmit($reqIdJson, ${provider.toJsJson()}, $promptJson, $attNameJson, $attTextJson);",
            null
        )

        val waitTimeoutMs = if (attachmentText.isNotBlank()) 38_000L else 24_000L
        val injectRes = withTimeoutOrNull(waitTimeoutMs) { deferred.await() }
        injectCallbacks.remove(reqId)
        if (injectRes == null || !injectRes.optBoolean("ok", false)) {
            val isChallenge = injectRes?.optBoolean("challenge", false) == true
            val errMsg = injectRes?.optString("error")?.ifBlank { null }
                ?: "Вкладка ${provider.name} перезагрузилась или не ответила вовремя — нажмите «🖱 Открыть ${provider.name.removeSuffix(" Web")}» ниже."
            TelemetryLogBuffer.record("WEBAI", "${provider.id} inject failed (challenge=$isChallenge, nullRes=${injectRes == null}): $errMsg", isError = true)
            return@withContext QueryResult(
                ok = false,
                error = errMsg,
                needsManualTab = true
            )
        }
        val wasAttached = injectRes.optBoolean("attached", false)
        if (!injectRes.optBoolean("cleared", true)) {
            TelemetryLogBuffer.record("WEBAI", "${provider.id} inject not cleared (url=${entry.webView.url})", isError = true)
            return@withContext QueryResult(
                ok = false,
                error = "Текст остался в поле ввода ${provider.name} (кнопка отправки не сработала или идёт проверка). Нажмите «🖱 Пройти проверку / Чат» ниже.",
                needsManualTab = true
            )
        }

        val preCount = injectRes.optInt("preCount", 0)
        val preLastTextJson = JSONObject.quote(injectRes.optString("preLastText", ""))

        onStatus("Ожидание ответа от ${provider.name}...")
        var lastText = ""
        var stablePolls = 0
        val pollDeadline = System.currentTimeMillis() + 140_000L
        while (System.currentTimeMillis() < pollDeadline) {
            delay(700L)
            val rawProgress = evaluateAsync(
                entry.webView,
                "window.__tubePilotWebAi.readProgress(${provider.toJsJson()}, $preCount, $preLastTextJson)"
            )
            val progress = parseEvalJson(rawProgress) ?: continue
            if (progress.optBoolean("challenge", false)) {
                val errMsg = progress.optString("error").ifBlank {
                    "${provider.name} запросил проверку «Я человек» (hCaptcha). Нажмите «🖱 Пройти проверку» ниже."
                }
                TelemetryLogBuffer.record("WEBAI", "${provider.id} challenge mid-stream: $errMsg", isError = true)
                return@withContext QueryResult(
                    ok = false,
                    error = errMsg,
                    needsManualTab = true
                )
            }
            val hasResp = progress.optBoolean("hasResponse", false)
            val isGen = progress.optBoolean("isGenerating", false)
            val text = progress.optString("text", "")

            if (hasResp && text.isNotBlank()) {
                if (text != lastText) {
                    lastText = text
                    stablePolls = 0
                    onPartialText(text)
                } else if (!isGen) {
                    stablePolls += 1
                    if (stablePolls >= 3) {
                        return@withContext QueryResult(ok = true, text = lastText, attachedFile = wasAttached)
                    }
                }
            }
        }

        if (lastText.isNotBlank()) {
            QueryResult(ok = true, text = lastText, attachedFile = wasAttached)
        } else {
            QueryResult(ok = false, error = "Превышено время ожидания ответа от ${provider.name}.")
        }
    }

    private suspend fun evaluateAsync(webView: WebView, script: String): String {
        val deferred = CompletableDeferred<String>()
        mainHandler.post {
            webView.evaluateJavascript(script) { value ->
                deferred.complete(value ?: "")
            }
        }
        return withTimeoutOrNull(8_000L) { deferred.await() } ?: ""
    }

    private fun parseEvalJson(rawEvalResult: String): JSONObject? {
        if (rawEvalResult.isBlank() || rawEvalResult == "null") return null
        return runCatching {
            val unwrapped = if (rawEvalResult.startsWith("\"")) {
                JSONObject("{\"v\":$rawEvalResult}").getString("v")
            } else {
                rawEvalResult
            }
            JSONObject(unwrapped)
        }.getOrNull()
    }

    private inner class WebAiJsBridge {
        @JavascriptInterface
        fun onWebAiInjectResult(requestId: String, jsonPayload: String) {
            val parsed = runCatching { JSONObject(jsonPayload) }.getOrNull()
                ?: JSONObject().put("ok", false).put("error", "Invalid JSON from bridge")
            injectCallbacks.remove(requestId)?.complete(parsed)
        }
    }
}
