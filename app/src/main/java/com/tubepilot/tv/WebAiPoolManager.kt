package com.tubepilot.tv

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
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
    private val navAssetJsProvider: () -> String
) {
    data class PoolEntry(
        val providerId: String,
        val webView: WebView,
        var pageFinished: Boolean = false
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

    fun activeTabSummary(): String {
        if (pool.isEmpty()) return "Фоновые вкладки ИИ: 0 (ленивый режим)"
        val names = pool.keys.joinToString(", ") { id ->
            WebAiProviderRegistry.getById(id, prefs.customWebAiUrl).name.removeSuffix(" Web")
        }
        return "В памяти (${pool.size}/${prefs.maxAliveWebAiTabs}): $names"
    }

    fun loadedProviderIds(): Set<String> = pool.keys.toSet()

    fun getWebView(providerId: String): WebView? = pool[providerId]?.webView

    fun currentVisibleWebView(): WebView? {
        val id = visibleProviderId ?: return null
        return pool[id]?.webView
    }

    fun showProviderTab(provider: WebAiProvider): WebView {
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
            } else {
                other.webView.visibility = View.INVISIBLE
                other.webView.isFocusable = false
            }
        }
        return entry.webView
    }

    fun hideAllTabsToBackground() {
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
            visibility = View.INVISIBLE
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

            override fun onPageFinished(view: WebView?, url: String?) {
                entry.pageFinished = true
                TelemetryLogBuffer.record("WEBAI", "Loaded ${provider.id}: ${url.orEmpty()}")
                view?.evaluateJavascript(bridgeAssetJsProvider(), null)
                view?.evaluateJavascript(navAssetJsProvider(), null)
            }
        }
        wv.webChromeClient = WebChromeClient()

        poolContainer.addView(wv)
        pool[provider.id] = entry
        TelemetryLogBuffer.record("WEBAI", "Created WebView tab: ${provider.id}")
        wv.loadUrl(provider.homeUrl)
        return entry
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: WebView) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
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
        entry.webView.onResume()
        onStatus("Подготовка вкладки ${provider.name}...")

        val deadlineMs = System.currentTimeMillis() + 25_000L
        var readyObj: JSONObject? = null
        while (System.currentTimeMillis() < deadlineMs) {
            if (entry.pageFinished) {
                evaluateAsync(entry.webView, bridgeAssetJsProvider())
                val raw = evaluateAsync(
                    entry.webView,
                    "window.__tubePilotWebAi ? window.__tubePilotWebAi.checkReady(${provider.toJsJson()}) : JSON.stringify({ready:false,reason:'loading'})"
                )
                val parsed = parseEvalJson(raw)
                if (parsed?.optBoolean("ready", false) == true) {
                    readyObj = parsed
                    break
                }
                val reason = parsed?.optString("reason", "")
                if (reason == "login_required" || reason == "challenge") {
                    return@withContext QueryResult(
                        ok = false,
                        error = parsed.optString("message", "Требуется вход во вкладке ${provider.name}."),
                        needsManualTab = true
                    )
                }
            }
            delay(650L)
        }

        if (readyObj == null) {
            return@withContext QueryResult(
                ok = false,
                error = "Вкладка ${provider.name} не успела загрузить поле ввода. Откройте её вручную из меню, чтобы проверить вход.",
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
            evaluateAsync(
                entry.webView,
                "window.__tubePilotWebAi && window.__tubePilotWebAi.triggerNewChat(${provider.toJsJson()})"
            )
            delay(1100L)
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

        val injectRes = withTimeoutOrNull(22_000L) { deferred.await() }
        injectCallbacks.remove(reqId)
        if (injectRes == null || !injectRes.optBoolean("ok", false)) {
            return@withContext QueryResult(
                ok = false,
                error = injectRes?.optString("error")?.ifBlank { null }
                    ?: "Не удалось отправить промпт в ${provider.name}."
            )
        }
        val wasAttached = injectRes.optBoolean("attached", false)
        if (!injectRes.optBoolean("cleared", true)) {
            return@withContext QueryResult(
                ok = false,
                error = "Текст остался в поле ввода ${provider.name} (кнопка отправки не сработала или файл ещё грузится). Откройте вкладку «🤖 Чат» и проверьте."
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
        return withTimeoutOrNull(4_000L) { deferred.await() } ?: ""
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
