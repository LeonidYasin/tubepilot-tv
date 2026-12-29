package com.tubepilot.tv

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Pure Kotlin UI & D-Pad controller for the `⚡ Нативный YouTube` tab:
 * - Tabs: Home, Subscriptions, History (multi-page + instant filter/search), Playlists (+ search), Search, Favorites
 * - Native 3-column TV / 1-column Phone card grid where `[Card] <-> [✨ Суть]` are directly D-Pad focusable
 * - Native Watch View powered by [NativeWebVideoPlayer] (isolated WebView as video-only surface + Kotlin controls, Related, Comments)
 */
class NativeYouTubeController(
    private val context: Context,
    private val scope: LifecycleCoroutineScope,
    private val httpClient: OkHttpClient,
    private val prefs: AppPrefs,
    private val rootView: View,
    private val isTvDevice: Boolean,
    private val onSummarizeVideoRequested: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onToggleLiveTtsRequested: (YouTubeFeedParser.NativeVideoItem?, List<SubtitleCueMatcher.CueSegment>) -> Unit,
    private val onOpenVoiceSearchRequested: ((String) -> Unit) -> Unit,
    private val onOpenAccountSignInRequested: () -> Unit,
    private val onRequestQualityMenu: (List<String>, String, (String) -> Unit) -> Unit,
    private val onFullscreenChanged: (Boolean) -> Unit,
    private val onRestoreTopBarRequested: () -> Unit,
    private val onOpenMenuRequested: () -> Unit,
    private val onStatusToast: (String) -> Unit
) {
    enum class FeedTab { HOME, SUBSCRIPTIONS, HISTORY, PLAYLISTS, SEARCH, FAVORITES }
    enum class WatchBottomTab { RELATED, COMMENTS, DESCRIPTION }

    val innerTubeClient = YouTubeInnerTubeClient(
        httpClient = httpClient,
        cookieProvider = {
            runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
        },
        hlProvider = { prefs.youtubeHl },
        glProvider = { prefs.youtubeGl }
    )
    private val thumbLoader = ThumbnailLoader(httpClient)

    // Views - Feed
    private val feedPane: LinearLayout = rootView.findViewById(R.id.nativeFeedPane)
    private val btnTabHome: Button = rootView.findViewById(R.id.btnNativeTabHome)
    private val btnTabSubs: Button = rootView.findViewById(R.id.btnNativeTabSubs)
    private val btnTabHistory: Button = rootView.findViewById(R.id.btnNativeTabHistory)
    private val btnTabPlaylists: Button = rootView.findViewById(R.id.btnNativeTabPlaylists)
    private val btnTabSearch: Button = rootView.findViewById(R.id.btnNativeTabSearch)
    private val btnTabFavs: Button = rootView.findViewById(R.id.btnNativeTabFavs)
    private val btnRefreshFeed: Button = rootView.findViewById(R.id.btnNativeRefreshFeed)
    private val btnAccountPill: Button = rootView.findViewById(R.id.btnNativeAccountPill)
    private val btnShowTopBar: Button = rootView.findViewById(R.id.btnNativeShowTopBar)
    private val btnNativeMenu: Button = rootView.findViewById(R.id.btnNativeMenu)
    private var topToolbarCurrentlyVisible: Boolean = true

    private val searchFilterRow: LinearLayout = rootView.findViewById(R.id.nativeSearchFilterRow)
    private val btnPlaylistBack: Button = rootView.findViewById(R.id.btnNativePlaylistBack)
    private val etQuery: EditText = rootView.findViewById(R.id.etNativeQuery)
    private val btnQueryGo: Button = rootView.findViewById(R.id.btnNativeQueryGo)
    private val btnQueryClear: Button = rootView.findViewById(R.id.btnNativeQueryClear)
    private val btnVoiceQuery: Button = rootView.findViewById(R.id.btnNativeVoiceQuery)
    private val tvFeedStatus: TextView = rootView.findViewById(R.id.tvNativeFeedStatus)
    private val rvFeed: RecyclerView = rootView.findViewById(R.id.rvNativeFeed)
    private val tvEmptyState: TextView = rootView.findViewById(R.id.tvNativeEmptyState)

    // Views - Watch
    private val watchPane: LinearLayout = rootView.findViewById(R.id.nativeWatchPane)
    private val watchPlayerBox: FrameLayout = rootView.findViewById(R.id.nativeWatchPlayerBox)
    private val watchWebView: WebView = rootView.findViewById(R.id.nativeWatchWebView)
    private val tvSeekFlash: TextView = rootView.findViewById(R.id.tvNativeWebSeekFlash)
    private val controlsBar: View = rootView.findViewById(R.id.nativeWebControlsBar)
    private val sbProgress: SeekBar = rootView.findViewById(R.id.sbNativeWebProgress)
    private val tvTime: TextView = rootView.findViewById(R.id.tvNativeWebTime)
    private val btnRewind: Button = rootView.findViewById(R.id.btnNativeWebRewind)
    private val btnPlayPause: Button = rootView.findViewById(R.id.btnNativeWebPlayPause)
    private val btnForward: Button = rootView.findViewById(R.id.btnNativeWebForward)
    private val btnEssence: Button = rootView.findViewById(R.id.btnNativeWebEssence)
    private val btnTts: Button = rootView.findViewById(R.id.btnNativeWebTts)
    private val btnSound: Button = rootView.findViewById(R.id.btnNativeWebSound)
    private val btnSpeed: Button = rootView.findViewById(R.id.btnNativeWebSpeed)
    private val btnQuality: Button = rootView.findViewById(R.id.btnNativeWebQuality)
    private val btnFullscreen: Button = rootView.findViewById(R.id.btnNativeWebFullscreen)
    private val btnWatchBack: Button = rootView.findViewById(R.id.btnNativeWatchBack)
    private val watchBottomPane: LinearLayout = rootView.findViewById(R.id.nativeWatchBottomPane)
    private val tvWatchTitle: TextView = rootView.findViewById(R.id.tvNativeWatchTitle)
    private val tvWatchMeta: TextView = rootView.findViewById(R.id.tvNativeWatchMeta)
    private val btnWatchTabRelated: Button = rootView.findViewById(R.id.btnNativeWatchTabRelated)
    private val btnWatchTabComments: Button = rootView.findViewById(R.id.btnNativeWatchTabComments)
    private val btnWatchTabDesc: Button = rootView.findViewById(R.id.btnNativeWatchTabDesc)
    private val rvWatchRelated: RecyclerView = rootView.findViewById(R.id.rvNativeWatchRelated)
    private val rvWatchComments: RecyclerView = rootView.findViewById(R.id.rvNativeWatchComments)
    private val svWatchDesc: ScrollView = rootView.findViewById(R.id.svNativeWatchDesc)
    private val tvWatchDescBody: TextView = rootView.findViewById(R.id.tvNativeWatchDescBody)

    val webPlayer: NativeWebVideoPlayer = NativeWebVideoPlayer(
        webView = watchWebView,
        controlsBar = controlsBar,
        btnPlayPause = btnPlayPause,
        btnRewind = btnRewind,
        btnForward = btnForward,
        seekBar = sbProgress,
        tvTime = tvTime,
        tvSeekFlash = tvSeekFlash,
        btnSpeed = btnSpeed,
        btnQuality = btnQuality,
        btnFullscreen = btnFullscreen,
        isTvDevice = isTvDevice,
        onStateTelemetry = { _, _, _, _, _ -> },
        onFullscreenToggleRequested = { full -> applyWatchFullscreenLayout(full) },
        onRequestQualityPicker = onRequestQualityMenu,
        onPlaybackEnded = { },
        btnSound = btnSound,
        preloadSecondsProvider = { prefs.bufferPreloadSeconds }
    )

    private val videoAdapter = NativeVideoCardAdapter(
        thumbLoader = thumbLoader,
        onOpenVideo = { openVideo(it) },
        onSummarizeVideo = { onSummarizeVideoRequested(it) },
        onNearEnd = { loadMoreIfAvailable() }
    )
    private val playlistAdapter = NativePlaylistCardAdapter(
        thumbLoader = thumbLoader,
        onOpenPlaylist = { openPlaylist(it) }
    )
    private val relatedAdapter = NativeVideoCardAdapter(
        thumbLoader = thumbLoader,
        onOpenVideo = { openVideo(it) },
        onSummarizeVideo = { onSummarizeVideoRequested(it) },
        onNearEnd = { }
    )
    private val commentsAdapter = NativeCommentsAdapter()

    var currentTab: FeedTab = FeedTab.HOME
        private set
    private var watchBottomTab: WatchBottomTab = WatchBottomTab.RELATED
    private var openedPlaylist: YouTubeFeedParser.NativePlaylistItem? = null
    private var allLoadedVideos = mutableListOf<YouTubeFeedParser.NativeVideoItem>()
    private var allLoadedPlaylists = mutableListOf<YouTubeFeedParser.NativePlaylistItem>()
    private var currentContinuation: String? = null
    private var currentFilterQuery: String = ""
    private var activeWatchVideo: YouTubeFeedParser.NativeVideoItem? = null
    private var activeWatchCues: List<SubtitleCueMatcher.CueSegment> = emptyList()
    private var activeCommentsContinuation: String? = null
    private var loadedComments = mutableListOf<YouTubeFeedParser.NativeCommentItem>()

    private var feedLoadJob: Job? = null
    private var watchMetaJob: Job? = null
    private var isLoadingPage = false
    private var lastGridFocusViewPos: Int = 0

    init {
        setupGrids()
        bindListeners()
        updateTabButtonsUi()
    }

    private fun computeSpanCount(): Int {
        val isPortrait = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        return if (isPortrait && !isTvDevice) 1 else 3
    }

    private fun setupGrids() {
        rvFeed.layoutManager = GridLayoutManager(context, computeSpanCount())
        rvFeed.adapter = videoAdapter
        rvWatchRelated.layoutManager = GridLayoutManager(context, computeSpanCount())
        rvWatchRelated.adapter = relatedAdapter
        rvWatchComments.layoutManager = LinearLayoutManager(context)
        rvWatchComments.adapter = commentsAdapter
    }

    fun onConfigurationChanged() {
        (rvFeed.layoutManager as? GridLayoutManager)?.spanCount = computeSpanCount()
        (rvWatchRelated.layoutManager as? GridLayoutManager)?.spanCount = computeSpanCount()
    }

    private fun bindListeners() {
        btnTabHome.setOnClickListener { switchFeedTab(FeedTab.HOME) }
        btnTabSubs.setOnClickListener { switchFeedTab(FeedTab.SUBSCRIPTIONS) }
        btnTabHistory.setOnClickListener { switchFeedTab(FeedTab.HISTORY) }
        btnTabPlaylists.setOnClickListener { switchFeedTab(FeedTab.PLAYLISTS) }
        btnTabSearch.setOnClickListener {
            switchFeedTab(FeedTab.SEARCH)
            etQuery.requestFocus()
        }
        btnTabFavs.setOnClickListener { switchFeedTab(FeedTab.FAVORITES) }
        btnRefreshFeed.setOnClickListener { reloadCurrentFeed() }
        btnAccountPill.setOnClickListener { onOpenAccountSignInRequested() }
        btnShowTopBar.setOnClickListener { onRestoreTopBarRequested() }
        btnNativeMenu.setOnClickListener { onOpenMenuRequested() }
        btnPlaylistBack.setOnClickListener {
            openedPlaylist = null
            currentFilterQuery = ""
            etQuery.setText("")
            loadPlaylistsGrid()
        }

        etQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                if (currentTab == FeedTab.HISTORY || currentTab == FeedTab.PLAYLISTS) {
                    currentFilterQuery = q
                    applyLocalFilter()
                }
            }
        })
        etQuery.setOnEditorActionListener { _, actionId, ev ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                (ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)
            ) {
                executeSearchOrFilter()
                true
            } else false
        }
        btnQueryGo.setOnClickListener { executeSearchOrFilter() }
        btnQueryClear.setOnClickListener {
            etQuery.setText("")
            currentFilterQuery = ""
            if (currentTab == FeedTab.HISTORY || currentTab == FeedTab.PLAYLISTS) {
                applyLocalFilter()
                if (currentTab == FeedTab.HISTORY && openedPlaylist == null) {
                    loadHistoryFeed(serverQuery = null)
                }
            }
        }
        btnVoiceQuery.setOnClickListener {
            onOpenVoiceSearchRequested { spoken ->
                etQuery.setText(spoken)
                etQuery.setSelection(spoken.length)
                executeSearchOrFilter()
            }
        }

        btnEssence.setOnClickListener {
            activeWatchVideo?.let { onSummarizeVideoRequested(it) }
        }
        btnTts.setOnClickListener {
            onToggleLiveTtsRequested(activeWatchVideo, activeWatchCues)
        }
        btnWatchBack.setOnClickListener { closeWatchView() }
        btnWatchTabRelated.setOnClickListener { switchWatchBottomTab(WatchBottomTab.RELATED) }
        btnWatchTabComments.setOnClickListener { switchWatchBottomTab(WatchBottomTab.COMMENTS) }
        btnWatchTabDesc.setOnClickListener { switchWatchBottomTab(WatchBottomTab.DESCRIPTION) }
    }

    fun isWatchOpen(): Boolean = watchPane.visibility == View.VISIBLE

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE

    fun showAndEnsureLoaded() {
        rootView.visibility = View.VISIBLE
        if (!isLoadingPage && allLoadedVideos.isEmpty() && allLoadedPlaylists.isEmpty() && !isWatchOpen()) {
            reloadCurrentFeed()
        } else if (!isWatchOpen() && !isLoadingPage) {
            focusDefaultInFeed()
        }
    }

    fun hide() {
        if (isWatchOpen()) {
            webPlayer.pause()
        }
        rootView.visibility = View.GONE
    }

    fun setTopToolbarVisible(visible: Boolean) {
        topToolbarCurrentlyVisible = visible
        btnShowTopBar.visibility = if (visible) View.GONE else View.VISIBLE
    }

    fun focusDefaultInFeed() {
        if (isWatchOpen()) {
            requestFocusRobust(btnPlayPause, "default_watch")
        } else {
            rvFeed.post {
                val vh = rvFeed.findViewHolderForAdapterPosition(lastGridFocusViewPos)
                    ?: rvFeed.findViewHolderForAdapterPosition(0)
                val target = (vh as? NativeVideoCardAdapter.VH)?.mainFocus ?: vh?.itemView ?: activeTabButton()
                requestFocusRobust(target, "default_feed")
            }
        }
    }

    private fun activeTabButton(): Button = when (currentTab) {
        FeedTab.HOME -> btnTabHome
        FeedTab.SUBSCRIPTIONS -> btnTabSubs
        FeedTab.HISTORY -> btnTabHistory
        FeedTab.PLAYLISTS -> btnTabPlaylists
        FeedTab.SEARCH -> btnTabSearch
        FeedTab.FAVORITES -> btnTabFavs
    }

    private fun visibleTopStripButtons(): List<View> = listOf(
        btnTabHome, btnTabSubs, btnTabHistory, btnTabPlaylists,
        btnTabSearch, btnTabFavs, btnRefreshFeed, btnAccountPill,
        btnShowTopBar, btnNativeMenu
    ).filter { it.visibility == View.VISIBLE }

    private fun visibleSearchRowViews(): List<View> = listOf(
        btnPlaylistBack, etQuery, btnQueryGo, btnQueryClear, btnVoiceQuery
    ).filter { it.visibility == View.VISIBLE }

    private fun visibleWatchControls(): List<View> = listOf(
        btnRewind, btnPlayPause, btnForward, btnEssence, btnTts,
        btnSpeed, btnQuality, btnFullscreen, btnWatchBack
    ).filter { it.visibility == View.VISIBLE }

    private fun visibleWatchBottomTabs(): List<View> = listOf(
        btnWatchTabRelated, btnWatchTabComments, btnWatchTabDesc
    ).filter { it.visibility == View.VISIBLE }

    private fun isDescendant(child: View?, parent: View): Boolean {
        var cur: Any? = child
        while (cur is View) {
            if (cur === parent) return true
            cur = cur.parent
        }
        return false
    }

    private fun requestFocusRobust(target: View, tag: String): Boolean {
        val ok = target.requestFocus()
        if (!ok) {
            TelemetryLogBuffer.record(
                "NYT_DBG",
                "requestFocus($tag) FALSE cls=${target.javaClass.simpleName} vis=${target.visibility} attached=${target.isAttachedToWindow} touch=${target.isInTouchMode} focusable=${target.isFocusable}"
            )
            val wasTouch = target.isFocusableInTouchMode
            if (!wasTouch) {
                target.isFocusableInTouchMode = true
                val ok2 = target.requestFocus()
                target.isFocusableInTouchMode = false
                TelemetryLogBuffer.record("NYT_DBG", "requestFocus($tag) touchFallback=$ok2")
                return ok2
            }
        }
        return ok
    }

    private fun ensureGridItemVisibleAndFocus(rv: RecyclerView, targetPos: Int, focusEssence: Boolean) {
        val count = rv.adapter?.itemCount ?: 0
        if (targetPos < 0 || targetPos >= count) return
        val existing = rv.findViewHolderForAdapterPosition(targetPos)
        val dp = context.resources.displayMetrics.density
        if (existing != null) {
            val itemView = existing.itemView
            val pad = (12 * dp).toInt()
            if (itemView.top < 0) {
                rv.scrollBy(0, itemView.top - pad)
            } else if (itemView.bottom > rv.height) {
                rv.scrollBy(0, itemView.bottom - rv.height + pad)
            }
            if (existing is NativeVideoCardAdapter.VH && focusEssence) {
                TvActiveCardTracker.onCardOrStripFocused(existing.itemView)
            }
            val target = if (existing is NativeVideoCardAdapter.VH) {
                if (focusEssence) existing.btnEssence else existing.mainFocus
            } else {
                itemView
            }
            requestFocusRobust(target, "grid_pos_$targetPos")
            return
        }
        rv.scrollToPosition(targetPos)
        rv.post {
            val vh = rv.findViewHolderForAdapterPosition(targetPos)
            if (vh != null) {
                val itemView = vh.itemView
                val pad = (12 * dp).toInt()
                if (itemView.top < 0) {
                    rv.scrollBy(0, itemView.top - pad)
                } else if (itemView.bottom > rv.height) {
                    rv.scrollBy(0, itemView.bottom - rv.height + pad)
                }
                if (vh is NativeVideoCardAdapter.VH && focusEssence) {
                    TvActiveCardTracker.onCardOrStripFocused(vh.itemView)
                }
                val target = if (vh is NativeVideoCardAdapter.VH) {
                    if (focusEssence) vh.btnEssence else vh.mainFocus
                } else {
                    itemView
                }
                requestFocusRobust(target, "grid_post_$targetPos")
            }
        }
    }

    private fun handleGridKey(
        rv: RecyclerView,
        focused: View,
        keyCode: Int,
        upExitTarget: () -> View
    ): Boolean {
        val itemView = rv.findContainingItemView(focused)
        val pos = if (itemView != null) rv.getChildAdapterPosition(itemView) else RecyclerView.NO_POSITION
        val vh = if (itemView != null) rv.findContainingViewHolder(itemView) else null
        if (itemView == null || pos == RecyclerView.NO_POSITION || vh == null) {
            TelemetryLogBuffer.record("NYT_DBG", "handleGridKey abort: itemView=${itemView != null} pos=$pos vh=${vh != null} focused=${focused.javaClass.simpleName}")
            return false
        }
        val span = (rv.layoutManager as? GridLayoutManager)?.spanCount ?: 1
        val count = rv.adapter?.itemCount ?: 0
        val col = pos % span
        val lastRow = (count - 1) / span
        val row = pos / span

        if (vh is NativeVideoCardAdapter.VH) {
            val onEssence = (focused === vh.btnEssence)
            return when (keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (col + 1 < span && pos + 1 < count) {
                        ensureGridItemVisibleAndFocus(rv, pos + 1, focusEssence = onEssence)
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (col > 0) {
                        ensureGridItemVisibleAndFocus(rv, pos - 1, focusEssence = onEssence)
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (onEssence) {
                        requestFocusRobust(vh.mainFocus, "card_${pos}_main")
                    } else {
                        val nextPos = when {
                            pos + span < count -> pos + span
                            row < lastRow -> count - 1
                            else -> -1
                        }
                        if (nextPos >= 0) {
                            ensureGridItemVisibleAndFocus(rv, nextPos, focusEssence = false)
                        }
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (!onEssence) {
                        TvActiveCardTracker.onCardOrStripFocused(vh.itemView, colsHint = span)
                        requestFocusRobust(vh.btnEssence, "card_${pos}_essence")
                    } else if (pos - span >= 0) {
                        ensureGridItemVisibleAndFocus(rv, pos - span, focusEssence = false)
                    } else {
                        requestFocusRobust(upExitTarget(), "grid_up_exit")
                    }
                    true
                }
                else -> false
            }
        } else {
            // Playlist Grid
            return when (keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (col + 1 < span && pos + 1 < count) {
                        ensureGridItemVisibleAndFocus(rv, pos + 1, focusEssence = false)
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (col > 0) {
                        ensureGridItemVisibleAndFocus(rv, pos - 1, focusEssence = false)
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    val nextPos = when {
                        pos + span < count -> pos + span
                        row < lastRow -> count - 1
                        else -> -1
                    }
                    if (nextPos >= 0) {
                        ensureGridItemVisibleAndFocus(rv, nextPos, focusEssence = false)
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (pos - span >= 0) {
                        ensureGridItemVisibleAndFocus(rv, pos - span, focusEssence = false)
                    } else {
                        requestFocusRobust(upExitTarget(), "pl_up_exit")
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun focusSearchBar() {
        if (isWatchOpen()) closeWatchView()
        switchFeedTab(FeedTab.SEARCH)
        etQuery.post { etQuery.requestFocus() }
    }

    fun activeOrFocusedVideo(): YouTubeFeedParser.NativeVideoItem? {
        if (isWatchOpen()) return activeWatchVideo
        val focused = rootView.findFocus() ?: return null
        var cur: Any? = focused
        while (cur is View && cur.parent !== rvFeed) {
            cur = cur.parent
        }
        val itemView = cur as? View ?: return null
        val pos = rvFeed.getChildAdapterPosition(itemView)
        return videoAdapter.getItemAt(pos)
    }

    fun getCurrentCues(): List<SubtitleCueMatcher.CueSegment> = activeWatchCues

    fun handleBack(): Boolean {
        if (!isVisible()) return false
        if (isWatchOpen()) {
            if (webPlayer.isFullscreen) {
                webPlayer.setFullscreen(false)
                return true
            }
            closeWatchView()
            return true
        }
        if (currentTab == FeedTab.PLAYLISTS && openedPlaylist != null) {
            openedPlaylist = null
            currentFilterQuery = ""
            etQuery.setText("")
            loadPlaylistsGrid()
            return true
        }
        if (currentTab != FeedTab.HOME) {
            switchFeedTab(FeedTab.HOME)
            return true
        }
        return false
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (!isVisible()) return false
        if (isWatchOpen() && webPlayer.handleKeyWhenPlayerBarFocused(event)) {
            return true
        }
        val code = event.keyCode
        val isDir = code == KeyEvent.KEYCODE_DPAD_UP ||
            code == KeyEvent.KEYCODE_DPAD_DOWN ||
            code == KeyEvent.KEYCODE_DPAD_LEFT ||
            code == KeyEvent.KEYCODE_DPAD_RIGHT
        if (!isDir) return false

        val focused = rootView.findFocus()
        TelemetryLogBuffer.record(
            "NYT_TRACE",
            "key=$code act=${event.action} watch=${isWatchOpen()} focused=${focused?.javaClass?.simpleName}@${focused?.id} inRv=${isDescendant(focused, rvFeed)}"
        )
        // Allow cursor movement inside EditText query except at text edges or UP/DOWN
        if (focused === etQuery) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (event.action == KeyEvent.ACTION_DOWN) activeTabButton().requestFocus()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        ensureGridItemVisibleAndFocus(rvFeed, 0, focusEssence = false)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    val start = etQuery.selectionStart
                    if (start <= 0 && btnPlaylistBack.visibility == View.VISIBLE) {
                        if (event.action == KeyEvent.ACTION_DOWN) btnPlaylistBack.requestFocus()
                        return true
                    }
                    return false
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val end = etQuery.selectionEnd
                    val len = etQuery.text?.length ?: 0
                    if (end >= len) {
                        if (event.action == KeyEvent.ACTION_DOWN) btnQueryGo.requestFocus()
                        return true
                    }
                    return false
                }
            }
        }

        // Consume directional key UP cleanly too so ViewRootImpl never double-moves focus
        if (event.action != KeyEvent.ACTION_DOWN) {
            return true
        }

        if (isWatchOpen()) {
            if (focused == null) {
                btnPlayPause.requestFocus()
                return true
            }
            if (focused === sbProgress) {
                return when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                        webPlayer.seekByMs(if (code == KeyEvent.KEYCODE_DPAD_LEFT) -10_000L else 10_000L)
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (!webPlayer.isFullscreen) onRestoreTopBarRequested()
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        btnPlayPause.requestFocus()
                        true
                    }
                    else -> true
                }
            }
            val watchBtns = visibleWatchControls()
            val wIdx = watchBtns.indexOf(focused)
            if (wIdx >= 0) {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (wIdx > 0) watchBtns[wIdx - 1].requestFocus()
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (wIdx < watchBtns.size - 1) watchBtns[wIdx + 1].requestFocus()
                    KeyEvent.KEYCODE_DPAD_UP -> sbProgress.requestFocus()
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (!webPlayer.isFullscreen) {
                            when (watchBottomTab) {
                                WatchBottomTab.RELATED -> btnWatchTabRelated.requestFocus()
                                WatchBottomTab.COMMENTS -> btnWatchTabComments.requestFocus()
                                WatchBottomTab.DESCRIPTION -> btnWatchTabDesc.requestFocus()
                            }
                        }
                    }
                }
                return true
            }
            val bTabs = visibleWatchBottomTabs()
            val bIdx = bTabs.indexOf(focused)
            if (bIdx >= 0) {
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (bIdx > 0) bTabs[bIdx - 1].requestFocus()
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if (bIdx < bTabs.size - 1) bTabs[bIdx + 1].requestFocus()
                    KeyEvent.KEYCODE_DPAD_UP -> btnPlayPause.requestFocus()
                    KeyEvent.KEYCODE_DPAD_DOWN -> {
                        when (watchBottomTab) {
                            WatchBottomTab.RELATED -> ensureGridItemVisibleAndFocus(rvWatchRelated, 0, focusEssence = false)
                            WatchBottomTab.COMMENTS -> ensureGridItemVisibleAndFocus(rvWatchComments, 0, focusEssence = false)
                            WatchBottomTab.DESCRIPTION -> svWatchDesc.requestFocus()
                        }
                    }
                }
                return true
            }
            if (isDescendant(focused, rvWatchRelated)) {
                return handleGridKey(rvWatchRelated, focused, code) { btnWatchTabRelated }
            }
            if (isDescendant(focused, rvWatchComments)) {
                val itemView = rvWatchComments.findContainingItemView(focused)
                val pos = if (itemView != null) rvWatchComments.getChildAdapterPosition(itemView) else 0
                val count = rvWatchComments.adapter?.itemCount ?: 0
                when (code) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> if (pos + 1 < count) ensureGridItemVisibleAndFocus(rvWatchComments, pos + 1, false)
                    KeyEvent.KEYCODE_DPAD_UP -> if (pos > 0) ensureGridItemVisibleAndFocus(rvWatchComments, pos - 1, false) else btnWatchTabComments.requestFocus()
                }
                return true
            }
            if (focused === svWatchDesc) {
                val step = maxOf((svWatchDesc.height * 0.45f).toInt(), 160)
                when (code) {
                    KeyEvent.KEYCODE_DPAD_DOWN -> svWatchDesc.smoothScrollBy(0, step)
                    KeyEvent.KEYCODE_DPAD_UP -> {
                        if (svWatchDesc.scrollY <= 8) btnWatchTabDesc.requestFocus()
                        else svWatchDesc.smoothScrollBy(0, -step)
                    }
                }
                return true
            }
            return true
        }

        // Feed Pane Navigation
        if (focused == null) {
            TelemetryLogBuffer.record("NYT_DBG", "feedPane focused==null on key=$code -> focusDefaultInFeed")
            focusDefaultInFeed()
            return true
        }
        val strip = visibleTopStripButtons()
        val sIdx = strip.indexOf(focused)
        if (sIdx >= 0) {
            TvActiveCardTracker.clear()
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (sIdx > 0) requestFocusRobust(strip[sIdx - 1], "strip_l")
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (sIdx < strip.size - 1) requestFocusRobust(strip[sIdx + 1], "strip_r")
                KeyEvent.KEYCODE_DPAD_UP -> onRestoreTopBarRequested()
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (searchFilterRow.visibility == View.VISIBLE) requestFocusRobust(etQuery, "strip_d_et")
                    else ensureGridItemVisibleAndFocus(rvFeed, 0, focusEssence = false)
                }
            }
            return true
        }
        val qRow = visibleSearchRowViews()
        val qIdx = qRow.indexOf(focused)
        if (qIdx >= 0) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (qIdx > 0) requestFocusRobust(qRow[qIdx - 1], "q_l")
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (qIdx < qRow.size - 1) requestFocusRobust(qRow[qIdx + 1], "q_r")
                KeyEvent.KEYCODE_DPAD_UP -> requestFocusRobust(activeTabButton(), "q_u")
                KeyEvent.KEYCODE_DPAD_DOWN -> ensureGridItemVisibleAndFocus(rvFeed, 0, focusEssence = false)
            }
            return true
        }
        if (isDescendant(focused, rvFeed)) {
            return handleGridKey(rvFeed, focused, code) {
                if (searchFilterRow.visibility == View.VISIBLE) etQuery else activeTabButton()
            }
        }
        TelemetryLogBuffer.record("NYT_DBG", "feedPane unhandled focused=${focused.javaClass.simpleName}@${focused.id}")
        return false
    }

    fun switchFeedTab(tab: FeedTab) {
        if (isWatchOpen()) closeWatchView()
        currentTab = tab
        if (tab != FeedTab.PLAYLISTS) openedPlaylist = null
        currentFilterQuery = ""
        etQuery.setText("")
        updateTabButtonsUi()
        reloadCurrentFeed()
    }

    fun reloadCurrentFeed() {
        when (currentTab) {
            FeedTab.HOME -> loadVideoFeed(isHome = true)
            FeedTab.SUBSCRIPTIONS -> loadVideoFeed(isHome = false)
            FeedTab.HISTORY -> loadHistoryFeed(serverQuery = currentFilterQuery.takeIf { it.isNotBlank() })
            FeedTab.PLAYLISTS -> {
                val pl = openedPlaylist
                if (pl != null) loadPlaylistVideos(pl) else loadPlaylistsGrid()
            }
            FeedTab.SEARCH -> {
                val q = currentFilterQuery.trim().ifBlank { etQuery.text?.toString()?.trim().orEmpty() }
                if (q.isNotBlank()) runYouTubeSearch(q) else {
                    allLoadedVideos.clear()
                    rvFeed.adapter = videoAdapter
                    videoAdapter.submitList(emptyList())
                    tvFeedStatus.text = "Введите запрос для поиска по YouTube"
                    tvEmptyState.visibility = View.GONE
                }
            }
            FeedTab.FAVORITES -> loadLocalFavorites()
        }
    }

    private fun updateTabButtonsUi() {
        val tabBtns = listOf(
            FeedTab.HOME to btnTabHome,
            FeedTab.SUBSCRIPTIONS to btnTabSubs,
            FeedTab.HISTORY to btnTabHistory,
            FeedTab.PLAYLISTS to btnTabPlaylists,
            FeedTab.SEARCH to btnTabSearch,
            FeedTab.FAVORITES to btnTabFavs
        )
        tabBtns.forEach { (tab, btn) ->
            val selected = tab == currentTab
            btn.setTextColor(
                ContextCompat.getColor(context, if (selected) R.color.tv_focus else R.color.tv_text_primary)
            )
            btn.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        }
        val showFilter = currentTab == FeedTab.SEARCH || currentTab == FeedTab.HISTORY || currentTab == FeedTab.PLAYLISTS
        searchFilterRow.visibility = if (showFilter) View.VISIBLE else View.GONE
        btnPlaylistBack.visibility = if (currentTab == FeedTab.PLAYLISTS && openedPlaylist != null) View.VISIBLE else View.GONE
        etQuery.hint = when {
            currentTab == FeedTab.HISTORY -> "Фильтр / поиск по всей истории просмотров..."
            currentTab == FeedTab.PLAYLISTS && openedPlaylist != null -> "Поиск внутри «${openedPlaylist?.title}»..."
            currentTab == FeedTab.PLAYLISTS -> "Поиск по всем плейлистам..."
            else -> "Поиск видео на YouTube..."
        }
    }

    private fun executeSearchOrFilter() {
        hideKeyboard()
        val q = etQuery.text?.toString()?.trim().orEmpty()
        currentFilterQuery = q
        when (currentTab) {
            FeedTab.SEARCH -> if (q.isNotBlank()) runYouTubeSearch(q)
            FeedTab.HISTORY -> {
                applyLocalFilter()
                if (q.isNotBlank()) loadHistoryFeed(serverQuery = q)
            }
            FeedTab.PLAYLISTS -> applyLocalFilter()
            else -> {
                switchFeedTab(FeedTab.SEARCH)
                etQuery.setText(q)
                currentFilterQuery = q
                if (q.isNotBlank()) runYouTubeSearch(q)
            }
        }
    }

    private fun applyLocalFilter() {
        if (currentTab == FeedTab.PLAYLISTS && openedPlaylist == null) {
            val filtered = YouTubeFeedParser.filterPlaylistsByQuery(allLoadedPlaylists, currentFilterQuery)
            rvFeed.adapter = playlistAdapter
            playlistAdapter.submitList(filtered)
            tvEmptyState.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            tvFeedStatus.text = if (currentFilterQuery.isBlank()) {
                "Плейлисты: ${filtered.size} шт."
            } else {
                "Плейлисты по «$currentFilterQuery»: ${filtered.size} из ${allLoadedPlaylists.size}"
            }
        } else {
            val filtered = YouTubeFeedParser.filterVideosByQuery(allLoadedVideos, currentFilterQuery)
            rvFeed.adapter = videoAdapter
            videoAdapter.submitList(filtered)
            tvEmptyState.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            if (currentTab == FeedTab.HISTORY) {
                tvFeedStatus.text = if (currentFilterQuery.isBlank()) {
                    "История просмотров: загружено ${filtered.size} роликов"
                } else {
                    "Найдено в истории («$currentFilterQuery»): ${filtered.size} из ${allLoadedVideos.size}"
                }
            }
        }
    }

    private fun loadVideoFeed(isHome: Boolean) {
        feedLoadJob?.cancel()
        isLoadingPage = true
        allLoadedVideos.clear()
        currentContinuation = null
        rvFeed.adapter = videoAdapter
        tvEmptyState.visibility = View.GONE
        tvFeedStatus.text = if (isHome) "Загрузка главной ленты..." else "Загрузка подписок..."

        feedLoadJob = scope.launch {
            val res = withContext(Dispatchers.IO) {
                if (isHome) innerTubeClient.fetchHomeFeed(forceRefresh = true)
                else innerTubeClient.fetchSubscriptionsFeed()
            }
            isLoadingPage = false
            res.onSuccess { page ->
                prefs.recordShownVideos(page.videos, if (isHome) "Главная" else "Подписки")
                allLoadedVideos.addAll(page.videos)
                currentContinuation = page.continuationToken
                videoAdapter.submitList(allLoadedVideos)
                updateAccountIndicator(page.loggedIn)
                TelemetryLogBuffer.record("NATIVE_YT", "Loaded ${if (isHome) "HOME" else "SUBS"} count=${allLoadedVideos.size} loggedIn=${page.loggedIn}")
                tvEmptyState.visibility = if (allLoadedVideos.isEmpty()) View.VISIBLE else View.GONE
                tvFeedStatus.text = if (isHome) {
                    if (page.loggedIn) "Главная • ${allLoadedVideos.size} роликов"
                    else "Главная (рекомендации без входа) • ${allLoadedVideos.size} роликов"
                } else {
                    "Подписки • ${allLoadedVideos.size} роликов"
                }
                if (isVisible() && !isWatchOpen()) {
                    focusDefaultInFeed()
                }
            }.onFailure { err ->
                TelemetryLogBuffer.record("NATIVE_YT", "Feed load error: ${err.message}", isError = true)
                tvFeedStatus.text = "Ошибка загрузки: ${err.message}"
            }
        }
    }

    private fun loadHistoryFeed(serverQuery: String?) {
        feedLoadJob?.cancel()
        isLoadingPage = true
        if (serverQuery.isNullOrBlank()) {
            allLoadedVideos.clear()
            currentContinuation = null
        }
        rvFeed.adapter = videoAdapter
        tvEmptyState.visibility = View.GONE
        tvFeedStatus.text = "Загрузка истории просмотров..."

        feedLoadJob = scope.launch {
            val res = withContext(Dispatchers.IO) {
                innerTubeClient.fetchHistoryFeed(query = serverQuery)
            }
            if (res.isSuccess) {
                val firstPage = res.getOrThrow()
                if (!serverQuery.isNullOrBlank()) {
                    // Merge server search results cleanly into history pool so local filter sees them too
                    val existing = allLoadedVideos.map { it.videoId }.toHashSet()
                    val combined = mutableListOf<YouTubeFeedParser.NativeVideoItem>()
                    combined += firstPage.videos
                    allLoadedVideos.forEach { if (existing.add(it.videoId) || firstPage.videos.none { s -> s.videoId == it.videoId }) combined += it }
                    allLoadedVideos.clear()
                    allLoadedVideos.addAll(firstPage.videos)
                } else {
                    allLoadedVideos.addAll(firstPage.videos)
                }
                currentContinuation = firstPage.continuationToken
                updateAccountIndicator(firstPage.loggedIn)
                applyLocalFilter()

                // Prefetch 2 more pages of history automatically so search covers deep history immediately!
                var nextTok = currentContinuation
                var extraPages = 0
                while (!nextTok.isNullOrBlank() && extraPages < 2 && serverQuery.isNullOrBlank()) {
                    val more = withContext(Dispatchers.IO) { innerTubeClient.fetchHistoryFeed(continuation = nextTok) }.getOrNull() ?: break
                    val seen = allLoadedVideos.mapTo(HashSet()) { it.videoId }
                    val added = more.videos.filter { seen.add(it.videoId) }
                    allLoadedVideos.addAll(added)
                    nextTok = more.continuationToken
                    currentContinuation = nextTok
                    extraPages++
                    if (currentFilterQuery.isBlank() && added.isNotEmpty()) {
                        videoAdapter.appendItems(added)
                        tvFeedStatus.text = "История просмотров: загружено ${allLoadedVideos.size} роликов"
                    } else if (added.isNotEmpty()) {
                        applyLocalFilter()
                    }
                }
            } else {
                tvFeedStatus.text = "История: войдите в аккаунт или проверьте сеть (${res.exceptionOrNull()?.message})"
            }
            isLoadingPage = false
        }
    }

    private fun loadPlaylistsGrid() {
        feedLoadJob?.cancel()
        isLoadingPage = true
        openedPlaylist = null
        updateTabButtonsUi()
        allLoadedPlaylists.clear()
        currentContinuation = null
        rvFeed.adapter = playlistAdapter
        tvEmptyState.visibility = View.GONE
        tvFeedStatus.text = "Загрузка всех плейлистов..."

        feedLoadJob = scope.launch {
            val res = withContext(Dispatchers.IO) { innerTubeClient.fetchPlaylists() }
            isLoadingPage = false
            res.onSuccess { page ->
                allLoadedPlaylists.addAll(page.playlists)
                currentContinuation = page.continuationToken
                updateAccountIndicator(page.loggedIn)
                applyLocalFilter()
            }.onFailure { err ->
                tvFeedStatus.text = "Ошибка плейлистов: ${err.message}"
            }
        }
    }

    private fun openPlaylist(playlist: YouTubeFeedParser.NativePlaylistItem) {
        openedPlaylist = playlist
        currentFilterQuery = ""
        etQuery.setText("")
        updateTabButtonsUi()
        loadPlaylistVideos(playlist)
    }

    private fun loadPlaylistVideos(playlist: YouTubeFeedParser.NativePlaylistItem) {
        feedLoadJob?.cancel()
        isLoadingPage = true
        allLoadedVideos.clear()
        currentContinuation = null
        rvFeed.adapter = videoAdapter
        tvEmptyState.visibility = View.GONE
        tvFeedStatus.text = "Загрузка плейлиста «${playlist.title}»..."

        feedLoadJob = scope.launch {
            val res = withContext(Dispatchers.IO) { innerTubeClient.fetchPlaylistVideos(playlist.playlistId) }
            isLoadingPage = false
            res.onSuccess { page ->
                allLoadedVideos.addAll(page.videos)
                currentContinuation = page.continuationToken
                applyLocalFilter()
                tvFeedStatus.text = "📂 ${playlist.title} • ${allLoadedVideos.size} видео"
            }.onFailure { err ->
                tvFeedStatus.text = "Ошибка плейлиста: ${err.message}"
            }
        }
    }

    private fun runYouTubeSearch(query: String) {
        feedLoadJob?.cancel()
        isLoadingPage = true
        allLoadedVideos.clear()
        currentContinuation = null
        rvFeed.adapter = videoAdapter
        tvEmptyState.visibility = View.GONE
        tvFeedStatus.text = "Поиск «$query»..."

        feedLoadJob = scope.launch {
            val res = withContext(Dispatchers.IO) { innerTubeClient.searchVideos(query) }
            isLoadingPage = false
            res.onSuccess { page ->
                prefs.recordShownVideos(page.videos, "Поиск")
                allLoadedVideos.addAll(page.videos)
                currentContinuation = page.continuationToken
                videoAdapter.submitList(allLoadedVideos)
                tvEmptyState.visibility = if (allLoadedVideos.isEmpty()) View.VISIBLE else View.GONE
                tvFeedStatus.text = "🔍 $query • найдено ${allLoadedVideos.size}"
            }.onFailure { err ->
                tvFeedStatus.text = "Ошибка поиска: ${err.message}"
            }
        }
    }

    private fun loadLocalFavorites() {
        val list = prefs.getBookmarks().mapNotNull { b ->
            val vid = Regex("[?&]v=([a-zA-Z0-9_-]{6,})").find(b.url)?.groupValues?.getOrNull(1)
                ?: Regex("youtu\\.be/([a-zA-Z0-9_-]{6,})").find(b.url)?.groupValues?.getOrNull(1)
                ?: return@mapNotNull null
            YouTubeFeedParser.NativeVideoItem(
                videoId = vid,
                title = b.title,
                channelName = "⭐ Избранное",
                metaText = b.url,
                durationText = "",
                thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
            )
        }
        allLoadedVideos.clear()
        allLoadedVideos.addAll(list)
        currentContinuation = null
        rvFeed.adapter = videoAdapter
        videoAdapter.submitList(allLoadedVideos)
        tvEmptyState.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        tvFeedStatus.text = "⭐ Избранное • ${list.size} роликов"
    }

    private fun loadMoreIfAvailable() {
        val tok = currentContinuation ?: return
        if (isLoadingPage || currentTab == FeedTab.FAVORITES) return
        if (currentFilterQuery.isNotBlank() && currentTab != FeedTab.SEARCH) return

        isLoadingPage = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                when (currentTab) {
                    FeedTab.HOME -> innerTubeClient.fetchHomeFeed(continuation = tok)
                    FeedTab.SUBSCRIPTIONS -> innerTubeClient.fetchSubscriptionsFeed(continuation = tok)
                    FeedTab.HISTORY -> innerTubeClient.fetchHistoryFeed(continuation = tok)
                    FeedTab.PLAYLISTS -> openedPlaylist?.let { innerTubeClient.fetchPlaylistVideos(it.playlistId, continuation = tok) }
                        ?: innerTubeClient.fetchPlaylists(continuation = tok)
                    FeedTab.SEARCH -> innerTubeClient.searchVideos("", continuation = tok)
                    FeedTab.FAVORITES -> Result.success(YouTubeFeedParser.FeedPage(emptyList()))
                }
            }
            isLoadingPage = false
            res.onSuccess { more ->
                currentContinuation = more.continuationToken
                if (currentTab == FeedTab.PLAYLISTS && openedPlaylist == null) {
                    val seen = allLoadedPlaylists.mapTo(HashSet()) { it.playlistId }
                    val addedPl = more.playlists.filter { seen.add(it.playlistId) }
                    if (addedPl.isNotEmpty()) {
                        allLoadedPlaylists.addAll(addedPl)
                        if (currentFilterQuery.isBlank()) {
                            playlistAdapter.appendItems(addedPl)
                            tvFeedStatus.text = "Плейлисты: ${allLoadedPlaylists.size} шт."
                        } else {
                            applyLocalFilter()
                        }
                    }
                } else {
                    val seen = allLoadedVideos.mapTo(HashSet()) { it.videoId }
                    val added = more.videos.filter { seen.add(it.videoId) }
                    if (added.isNotEmpty()) {
                        val src = when (currentTab) {
                            FeedTab.HOME -> "Главная"
                            FeedTab.SUBSCRIPTIONS -> "Подписки"
                            FeedTab.SEARCH -> "Поиск"
                            else -> ""
                        }
                        if (src.isNotEmpty()) prefs.recordShownVideos(added, src)
                        allLoadedVideos.addAll(added)
                        if (currentFilterQuery.isBlank()) {
                            videoAdapter.appendItems(added)
                        } else {
                            applyLocalFilter()
                        }
                    }
                }
            }
        }
    }

    fun openVideo(item: YouTubeFeedParser.NativeVideoItem, startSeconds: Long = 0L) {
        val focusedChild = rvFeed.findFocus()
        if (focusedChild != null) {
            var cur: View? = focusedChild
            while (cur != null && cur.parent !== rvFeed) cur = cur.parent as? View
            if (cur != null) lastGridFocusViewPos = rvFeed.getChildAdapterPosition(cur).coerceAtLeast(0)
        }
        activeWatchVideo = item
        activeWatchCues = emptyList()
        loadedComments.clear()
        activeCommentsContinuation = null

        feedPane.visibility = View.GONE
        watchPane.visibility = View.VISIBLE
        tvWatchTitle.text = item.title
        tvWatchMeta.text = listOf(item.channelName, item.metaText).filter { it.isNotBlank() }.joinToString(" • ")
        tvWatchDescBody.text = "Загрузка описания..."
        relatedAdapter.submitList(emptyList())
        commentsAdapter.submitList(emptyList())
        switchWatchBottomTab(WatchBottomTab.RELATED)
        applyWatchFullscreenLayout(false)

        webPlayer.loadVideo(item.videoId, startSeconds)
        btnPlayPause.post { btnPlayPause.requestFocus() }

        watchMetaJob?.cancel()
        watchMetaJob = scope.launch {
            // Load Watch-Next metadata + related + comments continuation AND pre-fetch captions in parallel
            val metaJob = launch(Dispatchers.IO) {
                innerTubeClient.fetchWatchNext(item.videoId).onSuccess { meta ->
                    withContext(Dispatchers.Main) {
                        if (activeWatchVideo?.videoId != item.videoId) return@withContext
                        if (meta.title.isNotBlank()) tvWatchTitle.text = meta.title
                        val combinedMeta = listOf(meta.channelName, meta.metaText).filter { it.isNotBlank() }.joinToString(" • ")
                        if (combinedMeta.isNotBlank()) tvWatchMeta.text = combinedMeta
                        tvWatchDescBody.text = meta.description.ifBlank { "Описание отсутствует" }
                        prefs.recordShownVideos(meta.relatedVideos, "Похожие")
                        relatedAdapter.submitList(meta.relatedVideos)
                        activeCommentsContinuation = meta.commentsContinuation
                    }
                }
            }
            val cuesJob = launch(Dispatchers.IO) {
                val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
                val tr = YouTubeTranscriptClient.fetchTranscript(
                    httpClient = httpClient,
                    innerTubeClient = innerTubeClient,
                    cookieProvider = { cookies },
                    videoId = item.videoId,
                    fallbackTitle = item.title,
                    preferredLang = prefs.liveTtsTargetLang,
                    includeTimestamps = prefs.includeTimestamps,
                    translateToTarget = true
                )
                if (tr.ok) {
                    withContext(Dispatchers.Main) {
                        if (activeWatchVideo?.videoId == item.videoId) {
                            activeWatchCues = tr.cues
                        }
                    }
                }
            }
            metaJob.join()
            cuesJob.join()
        }
    }

    fun closeWatchView() {
        watchMetaJob?.cancel()
        if (webPlayer.isFullscreen) {
            webPlayer.setFullscreen(false)
        }
        webPlayer.pauseAndStop()
        watchPane.visibility = View.GONE
        feedPane.visibility = View.VISIBLE
        focusDefaultInFeed()
    }

    private fun switchWatchBottomTab(tab: WatchBottomTab) {
        watchBottomTab = tab
        val pairs = listOf(
            WatchBottomTab.RELATED to btnWatchTabRelated,
            WatchBottomTab.COMMENTS to btnWatchTabComments,
            WatchBottomTab.DESCRIPTION to btnWatchTabDesc
        )
        pairs.forEach { (t, b) ->
            val sel = t == tab
            b.setTextColor(ContextCompat.getColor(context, if (sel) R.color.tv_focus else R.color.tv_text_primary))
            b.setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
        }
        rvWatchRelated.visibility = if (tab == WatchBottomTab.RELATED) View.VISIBLE else View.GONE
        rvWatchComments.visibility = if (tab == WatchBottomTab.COMMENTS) View.VISIBLE else View.GONE
        svWatchDesc.visibility = if (tab == WatchBottomTab.DESCRIPTION) View.VISIBLE else View.GONE

        if (tab == WatchBottomTab.COMMENTS && loadedComments.isEmpty()) {
            val cont = activeCommentsContinuation
            if (cont.isNullOrBlank()) {
                onStatusToast("Комментарии недоступны или отключены")
            } else {
                scope.launch {
                    val res = withContext(Dispatchers.IO) { innerTubeClient.fetchComments(cont) }
                    res.onSuccess { page ->
                        loadedComments.addAll(page.items)
                        activeCommentsContinuation = page.continuationToken
                        commentsAdapter.submitList(loadedComments)
                    }
                }
            }
        }
    }

    private fun applyWatchFullscreenLayout(full: Boolean) {
        watchBottomPane.visibility = if (full) View.GONE else View.VISIBLE
        val lp = watchPlayerBox.layoutParams as LinearLayout.LayoutParams
        if (full) {
            lp.height = 0
            lp.weight = 1f
        } else {
            val isPortrait = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            val targetDp = if (isPortrait) 220 else 300
            lp.height = (targetDp * context.resources.displayMetrics.density).toInt()
            lp.weight = 0f
        }
        watchPlayerBox.layoutParams = lp
        onFullscreenChanged(full)
    }

    private fun updateAccountIndicator(loggedIn: Boolean) {
        if (loggedIn) {
            btnAccountPill.text = "👤 Вход OK"
            btnAccountPill.setTextColor(ContextCompat.getColor(context, R.color.tv_success))
        } else {
            btnAccountPill.text = "👤 Войти"
            btnAccountPill.setTextColor(ContextCompat.getColor(context, R.color.tv_warning))
        }
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etQuery.windowToken, 0)
    }
}
