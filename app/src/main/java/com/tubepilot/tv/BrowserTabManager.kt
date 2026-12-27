package com.tubepilot.tv

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import java.util.concurrent.atomic.AtomicInteger

/**
 * Manages arbitrary user-opened browser tabs (Google Search, articles, tools, sites)
 * alongside the primary YouTube tab and the background WebAI pool.
 * Keeps up to [MAX_CUSTOM_TABS] open tabs in LRU order so 2 GB RAM TV boxes stay stable.
 */
class BrowserTabManager(
    private val context: Context,
    private val tabsContainer: FrameLayout,
    private val navAssetJsProvider: () -> String,
    private val onTabsChanged: () -> Unit,
    private val onAntiBotDetected: ((CustomTab, String) -> Unit)? = null
) {
    data class CustomTab(
        val id: String,
        val webView: WebView,
        var title: String,
        var url: String,
        var directBypass: Boolean = false
    )

    companion object {
        private const val MAX_CUSTOM_TABS = 5
    }

    private val tabs = LinkedHashMap<String, CustomTab>(6, 0.75f, true)
    private val loadWaiters = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<Boolean>>()
    private val idSeq = AtomicInteger(1)

    var visibleTabId: String? = null
        private set

    fun listTabs(): List<CustomTab> = tabs.values.toList()

    fun getTab(tabId: String): CustomTab? = tabs[tabId]

    fun count(): Int = tabs.size

    fun currentVisibleTab(): CustomTab? = visibleTabId?.let { tabs[it] }

    fun currentVisibleWebView(): WebView? = currentVisibleTab()?.webView

    @SuppressLint("SetJavaScriptEnabled")
    fun openNewTab(url: String, userAgent: String, isMobile: Boolean, directBypass: Boolean = false): CustomTab {
        while (tabs.size >= MAX_CUSTOM_TABS) {
            val oldestId = tabs.keys.firstOrNull { it != visibleTabId } ?: tabs.keys.firstOrNull() ?: break
            tabs.remove(oldestId)?.let { destroyTab(it) }
        }

        val tabId = "tab_${idSeq.getAndIncrement()}"
        val wv = WebView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            visibility = View.INVISIBLE
            isFocusable = false
        }
        applySettings(wv, userAgent, isMobile)

        val tab = CustomTab(
            id = tabId,
            webView = wv,
            title = url.removePrefix("https://").removePrefix("http://").substringBefore("/").ifBlank { "Новая вкладка" },
            url = url,
            directBypass = directBypass
        )

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val u = request?.url?.toString() ?: return false
                return !(u.startsWith("http://") || u.startsWith("https://"))
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                val u = request?.url?.toString() ?: return null
                if (AdTrackBlocker.shouldBlockUrl(u)) {
                    AdTrackBlocker.incrementBlocked()
                    val mime = if (AdTrackBlocker.isJavaScriptUrl(u)) "application/javascript" else "text/plain"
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
                    return android.webkit.WebResourceResponse(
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

            override fun onPageStarted(view: WebView?, newUrl: String?, favicon: Bitmap?) {
                if (!newUrl.isNullOrBlank()) tab.url = newUrl
                WebViewNetworkHelper.syncWebViewNetwork(view)
                TelemetryLogBuffer.record("TAB", "Start ($tabId): ${newUrl.orEmpty()}")
            }

            override fun onPageFinished(view: WebView?, newUrl: String?) {
                if (!newUrl.isNullOrBlank()) tab.url = newUrl
                WebViewNetworkHelper.syncWebViewNetwork(view)
                val t = view?.title?.trim().orEmpty()
                if (t.isNotBlank()) tab.title = t
                view?.evaluateJavascript(navAssetJsProvider(), null)
                loadWaiters.remove(tabId)?.complete(true)
                TelemetryLogBuffer.record("TAB", "Finish ($tabId): ${tab.title}")
                if (tab.directBypass && SearchUrlResolver.isAntiBotTitle(tab.title)) {
                    onAntiBotDetected?.invoke(tab, tab.title)
                }
                onTabsChanged()
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    TelemetryLogBuffer.record("TAB", "Error ($tabId) on ${request.url}", isError = true)
                }
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, newTitle: String?) {
                if (!newTitle.isNullOrBlank()) {
                    tab.title = newTitle.trim()
                    onTabsChanged()
                }
            }
        }

        tabsContainer.addView(wv)
        tabs[tabId] = tab
        showTab(tabId)
        wv.loadUrl(url)
        onTabsChanged()
        return tab
    }

    fun showTab(tabId: String): Boolean {
        val target = tabs[tabId] ?: return false
        visibleTabId = tabId
        tabs.values.forEach { entry ->
            if (entry.id == tabId) {
                entry.webView.visibility = View.VISIBLE
                entry.webView.isFocusable = true
                entry.webView.isFocusableInTouchMode = true
                entry.webView.onResume()
                entry.webView.bringToFront()
                entry.webView.requestFocus()
            } else {
                entry.webView.visibility = View.INVISIBLE
                entry.webView.isFocusable = false
            }
        }
        return true
    }

    fun hideAllTabs() {
        visibleTabId = null
        tabs.values.forEach { entry ->
            entry.webView.visibility = View.INVISIBLE
            entry.webView.isFocusable = false
        }
    }

    fun applyPaneBounds(rects: Map<String, SplitLayoutPlanner.PaneRect>, focusedId: String) {
        visibleTabId = if (rects.containsKey(focusedId)) focusedId else null
        tabs.values.forEach { entry ->
            val rect = rects[entry.id]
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
                if (entry.id == focusedId) {
                    entry.webView.bringToFront()
                }
            } else {
                entry.webView.visibility = View.INVISIBLE
                entry.webView.isFocusable = false
            }
        }
    }

    fun setTabDirectBypass(tabId: String, enabled: Boolean): Boolean {
        val tab = tabs[tabId] ?: return false
        tab.directBypass = enabled
        onTabsChanged()
        return true
    }

    fun prepareLoadWaiter(tabId: String): kotlinx.coroutines.CompletableDeferred<Boolean> {
        val deferred = kotlinx.coroutines.CompletableDeferred<Boolean>()
        loadWaiters.put(tabId, deferred)?.cancel()
        return deferred
    }

    fun closeTab(tabId: String): Boolean {
        val removed = tabs.remove(tabId) ?: return false
        if (visibleTabId == tabId) {
            visibleTabId = null
        }
        destroyTab(removed)
        onTabsChanged()
        return true
    }

    fun updateUserAgentAll(userAgent: String, isMobile: Boolean) {
        tabs.values.forEach { applySettings(it.webView, userAgent, isMobile) }
    }

    fun syncNetworkStateAll() {
        tabs.values.forEach { WebViewNetworkHelper.syncWebViewNetwork(it.webView) }
    }

    fun destroyAll() {
        tabs.values.toList().forEach { destroyTab(it) }
        tabs.clear()
        visibleTabId = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun applySettings(wv: WebView, userAgent: String, isMobile: Boolean) {
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            userAgentString = userAgent
            loadWithOverviewMode = !isMobile
            useWideViewPort = !isMobile
            textZoom = 100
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

    private fun destroyTab(tab: CustomTab) {
        runCatching {
            tab.webView.stopLoading()
            tab.webView.onPause()
            tabsContainer.removeView(tab.webView)
            tab.webView.destroy()
        }
    }
}
