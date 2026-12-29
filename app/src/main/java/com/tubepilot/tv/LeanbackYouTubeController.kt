package com.tubepilot.tv

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.leanback.widget.BaseGridView
import androidx.leanback.widget.VerticalGridView
import androidx.lifecycle.LifecycleCoroutineScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/**
 * Android TV Leanback UI mode (`📺 Leanback ТВ`) powered by `androidx.leanback.widget.VerticalGridView`:
 * - Left TV Navigation Rail (Home, Subscriptions, History + search, Playlists + search, Search, Favorites, Account, mode switchers)
 * - Pure single-focusable Leanback cards with smooth 1.04x focus zoom and zero nested focus traps
 * - Short OK on a card opens a quick 1-tap Leanback action sheet (`▶ Смотреть` / `✨ Суть` / `📖 Подробно` / `⭐ В избранное`);
 *   Long OK triggers `✨ Суть` immediately.
 * - Isolated non-focusable `WebView` video engine (`NativeWebVideoPlayer`) with native SeekBar, ±10s, Speed, Quality, `🗣 Озвучка`.
 */
class LeanbackYouTubeController(
    private val context: Context,
    private val scope: LifecycleCoroutineScope,
    private val httpClient: OkHttpClient,
    private val prefs: AppPrefs,
    private val rootView: View,
    private val innerTubeClient: YouTubeInnerTubeClient,
    private val onCardClicked: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onSummarizeVideoRequested: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onToggleLiveTtsRequested: (YouTubeFeedParser.NativeVideoItem?, List<SubtitleCueMatcher.CueSegment>) -> Unit,
    private val onOpenVoiceSearchRequested: ((String) -> Unit) -> Unit,
    private val onOpenAccountSignInRequested: () -> Unit,
    private val onSwitchToWebYouTubeRequested: () -> Unit,
    private val onSwitchToNativeGridRequested: () -> Unit,
    private val onRestoreTopBarRequested: () -> Unit,
    private val onOpenMenuRequested: () -> Unit,
    private val onRequestQualityMenu: (List<String>, String, (String) -> Unit) -> Unit,
    private val onFullscreenChanged: (Boolean) -> Unit,
    private val onStatusToast: (String) -> Unit
) {
    enum class FeedTab { HOME, SUBSCRIPTIONS, HISTORY, PLAYLISTS, SEARCH, FAVORITES }
    enum class WatchBottomTab { RELATED, COMMENTS, DESCRIPTION }

    private val thumbLoader = ThumbnailLoader(httpClient)

    // Browse Views
    private val browsePane: LinearLayout = rootView.findViewById(R.id.lbBrowsePane)
    private val btnHome: Button = rootView.findViewById(R.id.btnLbHome)
    private val btnSubs: Button = rootView.findViewById(R.id.btnLbSubs)
    private val btnHistory: Button = rootView.findViewById(R.id.btnLbHistory)
    private val btnPlaylists: Button = rootView.findViewById(R.id.btnLbPlaylists)
    private val btnSearch: Button = rootView.findViewById(R.id.btnLbSearch)
    private val btnFavs: Button = rootView.findViewById(R.id.btnLbFavs)
    private val btnRefresh: Button = rootView.findViewById(R.id.btnLbRefresh)
    private val btnAccount: Button = rootView.findViewById(R.id.btnLbAccount)
    private val btnWebYt: Button = rootView.findViewById(R.id.btnLbWebYt)
    private val btnNativeGrid: Button = rootView.findViewById(R.id.btnLbNativeGrid)
    private val btnShowTopBar: Button = rootView.findViewById(R.id.btnLbShowTopBar)
    private val btnMenu: Button = rootView.findViewById(R.id.btnLbMenu)

    private val searchRow: LinearLayout = rootView.findViewById(R.id.lbSearchRow)
    private val btnPlaylistBack: Button = rootView.findViewById(R.id.btnLbPlaylistBack)
    private val etQuery: EditText = rootView.findViewById(R.id.etLbQuery)
    private val btnQueryGo: Button = rootView.findViewById(R.id.btnLbQueryGo)
    private val btnQueryClear: Button = rootView.findViewById(R.id.btnLbQueryClear)
    private val btnVoice: Button = rootView.findViewById(R.id.btnLbVoice)
    private val tvStatus: TextView = rootView.findViewById(R.id.tvLbStatus)
    private val feedGrid: VerticalGridView = rootView.findViewById(R.id.lbFeedGrid)
    private val tvEmpty: TextView = rootView.findViewById(R.id.tvLbEmpty)

    // Watch Views
    private val watchPane: LinearLayout = rootView.findViewById(R.id.lbWatchPane)
    private val watchPlayerBox: FrameLayout = rootView.findViewById(R.id.lbWatchPlayerBox)
    private val watchWebView: WebView = rootView.findViewById(R.id.lbWatchWebView)
    private val tvSeekFlash: TextView = rootView.findViewById(R.id.tvLbSeekFlash)
    private val controlsBar: View = rootView.findViewById(R.id.lbControlsBar)
    private val sbProgress: SeekBar = rootView.findViewById(R.id.sbLbProgress)
    private val tvTime: TextView = rootView.findViewById(R.id.tvLbTime)
    private val btnRewind: Button = rootView.findViewById(R.id.btnLbRewind)
    private val btnPlayPause: Button = rootView.findViewById(R.id.btnLbPlayPause)
    private val btnForward: Button = rootView.findViewById(R.id.btnLbForward)
    private val btnEssence: Button = rootView.findViewById(R.id.btnLbEssence)
    private val btnTts: Button = rootView.findViewById(R.id.btnLbTts)
    private val btnSound: Button = rootView.findViewById(R.id.btnLbSound)
    private val btnSpeed: Button = rootView.findViewById(R.id.btnLbSpeed)
    private val btnQuality: Button = rootView.findViewById(R.id.btnLbQuality)
    private val btnFullscreen: Button = rootView.findViewById(R.id.btnLbFullscreen)
    private val btnWatchBack: Button = rootView.findViewById(R.id.btnLbWatchBack)
    private val watchBottomPane: LinearLayout = rootView.findViewById(R.id.lbWatchBottomPane)
    private val tvWatchTitle: TextView = rootView.findViewById(R.id.tvLbWatchTitle)
    private val tvWatchMeta: TextView = rootView.findViewById(R.id.tvLbWatchMeta)
    private val btnWatchTabRelated: Button = rootView.findViewById(R.id.btnLbWatchTabRelated)
    private val btnWatchTabComments: Button = rootView.findViewById(R.id.btnLbWatchTabComments)
    private val btnWatchTabDesc: Button = rootView.findViewById(R.id.btnLbWatchTabDesc)
    private val watchRelatedGrid: VerticalGridView = rootView.findViewById(R.id.lbWatchRelatedGrid)
    private val watchCommentsRv: RecyclerView = rootView.findViewById(R.id.lbWatchCommentsRv)
    private val watchDescScroll: ScrollView = rootView.findViewById(R.id.lbWatchDescScroll)
    private val tvWatchDescBody: TextView = rootView.findViewById(R.id.tvLbWatchDescBody)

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
        isTvDevice = true,
        onStateTelemetry = { _, _, _, _, _ -> },
        onFullscreenToggleRequested = { full -> applyWatchFullscreenLayout(full) },
        onRequestQualityPicker = onRequestQualityMenu,
        onPlaybackEnded = { },
        btnSound = btnSound,
        preloadSecondsProvider = { prefs.bufferPreloadSeconds }
    )

    private val videoAdapter = LeanbackVideoAdapter(
        thumbLoader = thumbLoader,
        onClick = { item -> openVideo(item) },
        onEssenceClick = { item -> onSummarizeVideoRequested(item) },
        onLongClick = { item -> onCardClicked(item) },
        onFocused = { item -> lastFocusedVideo = item },
        onNearEnd = { loadMoreIfAvailable() }
    )
    private val playlistAdapter = LeanbackPlaylistAdapter(
        thumbLoader = thumbLoader,
        onOpenPlaylist = { openPlaylist(it) }
    )
    private val relatedAdapter = LeanbackVideoAdapter(
        thumbLoader = thumbLoader,
        onClick = { item -> openVideo(item) },
        onEssenceClick = { item -> onSummarizeVideoRequested(item) },
        onLongClick = { item -> onCardClicked(item) },
        onFocused = { item -> lastFocusedVideo = item },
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
    private var lastFocusedVideo: YouTubeFeedParser.NativeVideoItem? = null
    private var activeCommentsContinuation: String? = null
    private var loadedComments = mutableListOf<YouTubeFeedParser.NativeCommentItem>()

    private var feedLoadJob: Job? = null
    private var watchMetaJob: Job? = null
    private var isLoadingPage = false

    init {
        configureLeanbackGrids()
        bindListeners()
        updateRailUi()
    }

    private fun configureLeanbackGrids() {
        val cols = computeColumns()
        feedGrid.apply {
            setNumColumns(cols)
            setWindowAlignment(BaseGridView.WINDOW_ALIGN_NO_EDGE)
            setWindowAlignmentOffsetPercent(45f)
            setItemAlignmentOffsetPercent(50f)
            adapter = videoAdapter
        }
        watchRelatedGrid.apply {
            setNumColumns(cols)
            setWindowAlignment(BaseGridView.WINDOW_ALIGN_NO_EDGE)
            setWindowAlignmentOffsetPercent(45f)
            adapter = relatedAdapter
        }
        watchCommentsRv.layoutManager = LinearLayoutManager(context)
        watchCommentsRv.adapter = commentsAdapter
    }

    private fun computeColumns(): Int {
        val isPortrait = context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        return if (isPortrait) 1 else 3
    }

    fun onConfigurationChanged() {
        val cols = computeColumns()
        feedGrid.setNumColumns(cols)
        watchRelatedGrid.setNumColumns(cols)
    }

    private fun bindListeners() {
        btnHome.setOnClickListener { switchFeedTab(FeedTab.HOME) }
        btnSubs.setOnClickListener { switchFeedTab(FeedTab.SUBSCRIPTIONS) }
        btnHistory.setOnClickListener { switchFeedTab(FeedTab.HISTORY) }
        btnPlaylists.setOnClickListener { switchFeedTab(FeedTab.PLAYLISTS) }
        btnSearch.setOnClickListener {
            switchFeedTab(FeedTab.SEARCH)
            etQuery.requestFocus()
        }
        btnFavs.setOnClickListener { switchFeedTab(FeedTab.FAVORITES) }
        btnRefresh.setOnClickListener { reloadCurrentFeed() }
        btnAccount.setOnClickListener { onOpenAccountSignInRequested() }
        btnWebYt.setOnClickListener { onSwitchToWebYouTubeRequested() }
        btnNativeGrid.setOnClickListener { onSwitchToNativeGridRequested() }
        btnShowTopBar.setOnClickListener { onRestoreTopBarRequested() }
        btnMenu.setOnClickListener { onOpenMenuRequested() }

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
        btnVoice.setOnClickListener {
            onOpenVoiceSearchRequested { spoken ->
                etQuery.setText(spoken)
                etQuery.setSelection(spoken.length)
                executeSearchOrFilter()
            }
        }

        btnEssence.setOnClickListener { activeWatchVideo?.let { onSummarizeVideoRequested(it) } }
        btnTts.setOnClickListener { onToggleLiveTtsRequested(activeWatchVideo, activeWatchCues) }
        btnWatchBack.setOnClickListener { closeWatchView() }
        btnWatchTabRelated.setOnClickListener { switchWatchBottomTab(WatchBottomTab.RELATED) }
        btnWatchTabComments.setOnClickListener { switchWatchBottomTab(WatchBottomTab.COMMENTS) }
        btnWatchTabDesc.setOnClickListener { switchWatchBottomTab(WatchBottomTab.DESCRIPTION) }

        val railButtons = listOf(
            btnHome, btnSubs, btnHistory, btnPlaylists, btnSearch, btnFavs,
            btnRefresh, btnAccount, btnWebYt, btnNativeGrid, btnShowTopBar, btnMenu
        )
        railButtons.forEach { btn ->
            btn.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    if (btn === btnSearch && searchRow.visibility == View.VISIBLE) {
                        etQuery.requestFocus()
                        true
                    } else if ((feedGrid.adapter?.itemCount ?: 0) > 0) {
                        focusDefault()
                        true
                    } else {
                        false
                    }
                } else if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP && btn === btnHome) {
                    onRestoreTopBarRequested()
                    true
                } else {
                    false
                }
            }
        }

        val bottomTabKeyListener = View.OnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                focusWatchBottomContent()
            } else {
                false
            }
        }
        btnWatchTabRelated.setOnKeyListener(bottomTabKeyListener)
        btnWatchTabComments.setOnKeyListener(bottomTabKeyListener)
        btnWatchTabDesc.setOnKeyListener(bottomTabKeyListener)

        watchDescScroll.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_UP && watchDescScroll.scrollY <= 0) {
                btnWatchTabDesc.requestFocus()
                true
            } else {
                false
            }
        }
    }

    private fun focusWatchBottomContent(): Boolean {
        return when (watchBottomTab) {
            WatchBottomTab.RELATED -> {
                if (relatedAdapter.itemCount <= 0) return false
                val vh = watchRelatedGrid.findViewHolderForAdapterPosition(watchRelatedGrid.selectedPosition.coerceAtLeast(0))
                    ?: watchRelatedGrid.findViewHolderForAdapterPosition(0)
                val target = vh?.itemView?.findViewById<View>(R.id.lbCardMain) ?: vh?.itemView ?: watchRelatedGrid
                target.requestFocus()
            }
            WatchBottomTab.COMMENTS -> {
                val first = watchCommentsRv.getChildAt(0) ?: return false
                first.requestFocus() || watchCommentsRv.requestFocus()
            }
            WatchBottomTab.DESCRIPTION -> {
                watchDescScroll.requestFocus()
            }
        }
    }

    private var isTopToolbarVisible: Boolean = true

    fun isVisible(): Boolean = rootView.visibility == View.VISIBLE
    fun isWatchOpen(): Boolean = watchPane.visibility == View.VISIBLE
    fun getCurrentCues(): List<SubtitleCueMatcher.CueSegment> = activeWatchCues

    fun setTopToolbarVisible(visible: Boolean) {
        isTopToolbarVisible = visible
        btnShowTopBar.visibility = if (visible) View.GONE else View.VISIBLE
    }

    fun showAndEnsureLoaded() {
        rootView.visibility = View.VISIBLE
        if (!isLoadingPage && allLoadedVideos.isEmpty() && allLoadedPlaylists.isEmpty() && !isWatchOpen()) {
            reloadCurrentFeed()
        } else if (!isWatchOpen() && !isLoadingPage) {
            focusDefault()
        }
    }

    fun hide() {
        if (isWatchOpen()) webPlayer.pause()
        rootView.visibility = View.GONE
    }

    fun focusDefault() {
        if (isWatchOpen()) {
            btnPlayPause.requestFocus()
        } else {
            feedGrid.post {
                val pos = feedGrid.selectedPosition.coerceAtLeast(0)
                val vh = feedGrid.findViewHolderForAdapterPosition(pos)
                    ?: feedGrid.findViewHolderForAdapterPosition(0)
                val target = vh?.itemView?.findViewById<View>(R.id.lbCardMain)
                    ?: vh?.itemView
                    ?: btnHome
                if (!target.requestFocus() && !target.isFocusableInTouchMode) {
                    target.isFocusableInTouchMode = true
                    target.requestFocus()
                    target.isFocusableInTouchMode = false
                }
            }
        }
    }

    fun focusSearchBar() {
        if (isWatchOpen()) closeWatchView()
        switchFeedTab(FeedTab.SEARCH)
        etQuery.post { etQuery.requestFocus() }
    }

    private fun findGridCardPosition(view: View?, grid: VerticalGridView): Int {
        var cur: Any? = view
        while (cur is View) {
            if (cur.parent === grid) {
                return grid.getChildAdapterPosition(cur)
            }
            cur = cur.parent
        }
        return -1
    }

    fun activeOrFocusedVideo(): YouTubeFeedParser.NativeVideoItem? {
        if (isWatchOpen()) {
            val relPos = findGridCardPosition(rootView.findFocus(), watchRelatedGrid)
            if (relPos >= 0) {
                relatedAdapter.getItemAt(relPos)?.let { return it }
            }
            return activeWatchVideo
        }
        val pos = findGridCardPosition(rootView.findFocus(), feedGrid)
        if (pos >= 0) {
            videoAdapter.getItemAt(pos)?.let { return it }
        }
        return lastFocusedVideo ?: videoAdapter.getItemAt(feedGrid.selectedPosition.coerceAtLeast(0))
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (!isVisible()) return false
        if (isWatchOpen() && webPlayer.handleKeyWhenPlayerBarFocused(event)) {
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            val focused = rootView.findFocus()
            val atWatchTop = isWatchOpen() && (focused === sbProgress || (isDescendant(focused, controlsBar) && sbProgress.visibility != View.VISIBLE))
            val atRailTop = !isWatchOpen() && focused === btnHome
            val atSearchTop = !isWatchOpen() && searchRow.visibility == View.VISIBLE && isDescendant(focused, searchRow)
            val topGridPos = if (!isWatchOpen()) findGridCardPosition(focused, feedGrid) else -1
            // From card main in top row: first UP steps onto its top `✨ Суть` strip;
            // second UP from `btnLbCardEssence` in top row moves up to Search or Top Bar.
            if (!isWatchOpen() && topGridPos in 0..2 && focused?.id == R.id.btnLbCardEssence) {
                if (searchRow.visibility == View.VISIBLE) {
                    etQuery.requestFocus()
                } else {
                    onRestoreTopBarRequested()
                }
                return true
            }
            val atGridTop = !isWatchOpen() && searchRow.visibility != View.VISIBLE &&
                topGridPos in 0..2 && focused?.id != R.id.lbCardMain
            if (atWatchTop || atRailTop || atSearchTop || atGridTop) {
                onRestoreTopBarRequested()
                return true
            }
        }
        // Let native Leanback VerticalGridView and ViewRootImpl handle all D-Pad navigation natively!
        return false
    }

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
        val focused = rootView.findFocus()
        if (focused?.id == R.id.btnLbCardEssence) {
            (focused.parent as? View)?.findViewById<View>(R.id.lbCardMain)?.requestFocus()
            return true
        }
        if (focused != null && isDescendant(focused, searchRow)) {
            focusDefault()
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

    fun switchFeedTab(tab: FeedTab) {
        if (isWatchOpen()) closeWatchView()
        currentTab = tab
        if (tab != FeedTab.PLAYLISTS) openedPlaylist = null
        currentFilterQuery = ""
        etQuery.setText("")
        updateRailUi()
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
                if (q.isNotBlank()) runYouTubeSearch(q)
                else {
                    allLoadedVideos.clear()
                    feedGrid.adapter = videoAdapter
                    videoAdapter.submitList(emptyList())
                    tvStatus.text = "Введите запрос для поиска по YouTube"
                    tvEmpty.visibility = View.GONE
                }
            }
            FeedTab.FAVORITES -> loadLocalFavorites()
        }
    }

    private fun updateRailUi() {
        val pairs = listOf(
            FeedTab.HOME to btnHome,
            FeedTab.SUBSCRIPTIONS to btnSubs,
            FeedTab.HISTORY to btnHistory,
            FeedTab.PLAYLISTS to btnPlaylists,
            FeedTab.SEARCH to btnSearch,
            FeedTab.FAVORITES to btnFavs
        )
        pairs.forEach { (tab, btn) ->
            val sel = tab == currentTab
            btn.setTextColor(ContextCompat.getColor(context, if (sel) R.color.tv_focus else R.color.tv_text_primary))
            btn.setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
        }
        val showSearch = currentTab == FeedTab.SEARCH || currentTab == FeedTab.HISTORY || currentTab == FeedTab.PLAYLISTS
        searchRow.visibility = if (showSearch) View.VISIBLE else View.GONE
        btnPlaylistBack.visibility = if (currentTab == FeedTab.PLAYLISTS && openedPlaylist != null) View.VISIBLE else View.GONE
        val activeRailBtn = pairs.firstOrNull { it.first == currentTab }?.second ?: btnHome
        feedGrid.nextFocusLeftId = activeRailBtn.id
        feedGrid.nextFocusUpId = if (showSearch) R.id.etLbQuery else R.id.tbHome
        btnSearch.nextFocusRightId = if (showSearch) R.id.etLbQuery else R.id.lbFeedGrid
        btnHome.nextFocusUpId = R.id.tbHome
        etQuery.nextFocusUpId = R.id.tbSearch
        etQuery.nextFocusDownId = R.id.lbFeedGrid
        btnQueryGo.nextFocusUpId = R.id.tbSearch
        btnQueryGo.nextFocusDownId = R.id.lbFeedGrid
        btnQueryClear.nextFocusUpId = R.id.tbSearch
        btnQueryClear.nextFocusDownId = R.id.lbFeedGrid
        btnVoice.nextFocusUpId = R.id.tbSearch
        btnVoice.nextFocusDownId = R.id.lbFeedGrid
        btnPlaylistBack.nextFocusUpId = R.id.tbSearch
        btnPlaylistBack.nextFocusDownId = R.id.lbFeedGrid
        etQuery.hint = when {
            currentTab == FeedTab.HISTORY -> "Поиск / фильтр по всей истории просмотров..."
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
            feedGrid.adapter = playlistAdapter
            playlistAdapter.submitList(filtered)
            tvEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            tvStatus.text = if (currentFilterQuery.isBlank()) {
                "Плейлисты: ${filtered.size} шт."
            } else {
                "Плейлисты («$currentFilterQuery»): ${filtered.size} из ${allLoadedPlaylists.size}"
            }
        } else {
            val filtered = YouTubeFeedParser.filterVideosByQuery(allLoadedVideos, currentFilterQuery)
            feedGrid.adapter = videoAdapter
            videoAdapter.submitList(filtered)
            tvEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            if (currentTab == FeedTab.HISTORY) {
                tvStatus.text = if (currentFilterQuery.isBlank()) {
                    "История просмотров: загружено ${filtered.size} роликов"
                } else {
                    "История («$currentFilterQuery»): ${filtered.size} из ${allLoadedVideos.size}"
                }
            }
        }
    }

    private fun loadVideoFeed(isHome: Boolean) {
        feedLoadJob?.cancel()
        isLoadingPage = true
        allLoadedVideos.clear()
        currentContinuation = null
        feedGrid.adapter = videoAdapter
        tvEmpty.visibility = View.GONE
        tvStatus.text = if (isHome) "Загрузка Leanback ленты..." else "Загрузка подписок..."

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
                updateAccountUi(page.loggedIn)
                TelemetryLogBuffer.record("LEANBACK", "Loaded ${if (isHome) "HOME" else "SUBS"} count=${allLoadedVideos.size} loggedIn=${page.loggedIn}")
                tvEmpty.visibility = if (allLoadedVideos.isEmpty()) View.VISIBLE else View.GONE
                tvStatus.text = if (isHome) {
                    if (page.loggedIn) "Главная • ${allLoadedVideos.size} роликов"
                    else "Главная (рекомендации) • ${allLoadedVideos.size} роликов"
                } else {
                    "Подписки • ${allLoadedVideos.size} роликов"
                }
                if (isVisible() && !isWatchOpen()) {
                    focusDefault()
                }
            }.onFailure { err ->
                TelemetryLogBuffer.record("LEANBACK", "Feed error: ${err.message}", isError = true)
                tvStatus.text = "Ошибка загрузки: ${err.message}"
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
        feedGrid.adapter = videoAdapter
        tvEmpty.visibility = View.GONE
        tvStatus.text = "Загрузка истории просмотров..."

        feedLoadJob = scope.launch {
            val res = withContext(Dispatchers.IO) { innerTubeClient.fetchHistoryFeed(query = serverQuery) }
            if (res.isSuccess) {
                val first = res.getOrThrow()
                if (!serverQuery.isNullOrBlank()) {
                    allLoadedVideos.clear()
                    allLoadedVideos.addAll(first.videos)
                } else {
                    allLoadedVideos.addAll(first.videos)
                }
                currentContinuation = first.continuationToken
                updateAccountUi(first.loggedIn)
                applyLocalFilter()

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
                        tvStatus.text = "История просмотров: загружено ${allLoadedVideos.size} роликов"
                    } else if (added.isNotEmpty()) {
                        applyLocalFilter()
                    }
                }
            } else {
                tvStatus.text = "История: войдите в аккаунт (${res.exceptionOrNull()?.message})"
            }
            isLoadingPage = false
        }
    }

    private fun loadPlaylistsGrid() {
        feedLoadJob?.cancel()
        isLoadingPage = true
        openedPlaylist = null
        updateRailUi()
        allLoadedPlaylists.clear()
        currentContinuation = null
        feedGrid.adapter = playlistAdapter
        tvEmpty.visibility = View.GONE
        tvStatus.text = "Загрузка всех плейлистов..."

        feedLoadJob = scope.launch {
            val res = withContext(Dispatchers.IO) { innerTubeClient.fetchPlaylists() }
            isLoadingPage = false
            res.onSuccess { page ->
                allLoadedPlaylists.addAll(page.playlists)
                currentContinuation = page.continuationToken
                updateAccountUi(page.loggedIn)
                applyLocalFilter()
            }.onFailure { err ->
                tvStatus.text = "Ошибка плейлистов: ${err.message}"
            }
        }
    }

    private fun openPlaylist(playlist: YouTubeFeedParser.NativePlaylistItem) {
        openedPlaylist = playlist
        currentFilterQuery = ""
        etQuery.setText("")
        updateRailUi()
        loadPlaylistVideos(playlist)
    }

    private fun loadPlaylistVideos(playlist: YouTubeFeedParser.NativePlaylistItem) {
        feedLoadJob?.cancel()
        isLoadingPage = true
        allLoadedVideos.clear()
        currentContinuation = null
        feedGrid.adapter = videoAdapter
        tvEmpty.visibility = View.GONE
        tvStatus.text = "Загрузка плейлиста «${playlist.title}»..."

        feedLoadJob = scope.launch {
            val res = withContext(Dispatchers.IO) { innerTubeClient.fetchPlaylistVideos(playlist.playlistId) }
            isLoadingPage = false
            res.onSuccess { page ->
                prefs.recordShownVideos(page.videos, "Плейлист")
                allLoadedVideos.addAll(page.videos)
                currentContinuation = page.continuationToken
                applyLocalFilter()
                tvStatus.text = "📂 ${playlist.title} • ${allLoadedVideos.size} видео"
            }.onFailure { err ->
                tvStatus.text = "Ошибка плейлиста: ${err.message}"
            }
        }
    }

    private fun runYouTubeSearch(query: String) {
        feedLoadJob?.cancel()
        isLoadingPage = true
        allLoadedVideos.clear()
        currentContinuation = null
        feedGrid.adapter = videoAdapter
        tvEmpty.visibility = View.GONE
        tvStatus.text = "Поиск «$query»..."

        feedLoadJob = scope.launch {
            val res = withContext(Dispatchers.IO) { innerTubeClient.searchVideos(query) }
            isLoadingPage = false
            res.onSuccess { page ->
                prefs.recordShownVideos(page.videos, "Поиск")
                allLoadedVideos.addAll(page.videos)
                currentContinuation = page.continuationToken
                videoAdapter.submitList(allLoadedVideos)
                tvEmpty.visibility = if (allLoadedVideos.isEmpty()) View.VISIBLE else View.GONE
                tvStatus.text = "🔍 $query • найдено ${allLoadedVideos.size}"
            }.onFailure { err ->
                tvStatus.text = "Ошибка поиска: ${err.message}"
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
        feedGrid.adapter = videoAdapter
        videoAdapter.submitList(allLoadedVideos)
        tvEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
        tvStatus.text = "⭐ Избранное • ${list.size} роликов"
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
                        if (currentFilterQuery.isBlank()) playlistAdapter.appendItems(addedPl) else applyLocalFilter()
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
                        if (currentFilterQuery.isBlank()) videoAdapter.appendItems(added) else applyLocalFilter()
                    }
                }
            }
        }
    }

    fun openVideo(item: YouTubeFeedParser.NativeVideoItem, startSeconds: Long = 0L) {
        activeWatchVideo = item
        activeWatchCues = emptyList()
        loadedComments.clear()
        activeCommentsContinuation = null

        browsePane.visibility = View.GONE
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
            val metaJob = launch(Dispatchers.IO) {
                innerTubeClient.fetchWatchNext(item.videoId).onSuccess { meta ->
                    withContext(Dispatchers.Main) {
                        if (activeWatchVideo?.videoId != item.videoId) return@withContext
                        if (meta.title.isNotBlank()) tvWatchTitle.text = meta.title
                        val combined = listOf(meta.channelName, meta.metaText).filter { it.isNotBlank() }.joinToString(" • ")
                        if (combined.isNotBlank()) tvWatchMeta.text = combined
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
                        if (activeWatchVideo?.videoId == item.videoId) activeWatchCues = tr.cues
                    }
                }
            }
            metaJob.join()
            cuesJob.join()
        }
    }

    fun closeWatchView() {
        watchMetaJob?.cancel()
        if (webPlayer.isFullscreen) webPlayer.setFullscreen(false)
        webPlayer.pauseAndStop()
        watchPane.visibility = View.GONE
        browsePane.visibility = View.VISIBLE
        focusDefault()
    }

    private fun switchWatchBottomTab(tab: WatchBottomTab) {
        watchBottomTab = tab
        listOf(
            WatchBottomTab.RELATED to btnWatchTabRelated,
            WatchBottomTab.COMMENTS to btnWatchTabComments,
            WatchBottomTab.DESCRIPTION to btnWatchTabDesc
        ).forEach { (t, b) ->
            val sel = t == tab
            b.setTextColor(ContextCompat.getColor(context, if (sel) R.color.tv_focus else R.color.tv_text_primary))
            b.setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
        }
        watchRelatedGrid.visibility = if (tab == WatchBottomTab.RELATED) View.VISIBLE else View.GONE
        watchCommentsRv.visibility = if (tab == WatchBottomTab.COMMENTS) View.VISIBLE else View.GONE
        watchDescScroll.visibility = if (tab == WatchBottomTab.DESCRIPTION) View.VISIBLE else View.GONE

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

    private fun updateAccountUi(loggedIn: Boolean) {
        if (loggedIn) {
            btnAccount.text = "👤 Вход OK"
            btnAccount.setTextColor(ContextCompat.getColor(context, R.color.tv_success))
        } else {
            btnAccount.text = "👤 Войти"
            btnAccount.setTextColor(ContextCompat.getColor(context, R.color.tv_warning))
        }
    }

    private fun isDescendant(child: View?, parent: View): Boolean {
        var cur: Any? = child
        while (cur is View) {
            if (cur === parent) return true
            cur = cur.parent
        }
        return false
    }

    private fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etQuery.windowToken, 0)
    }
}

private class LeanbackVideoAdapter(
    private val thumbLoader: ThumbnailLoader,
    private val onClick: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onEssenceClick: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onLongClick: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onFocused: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onNearEnd: () -> Unit
) : RecyclerView.Adapter<LeanbackVideoAdapter.VH>() {

    private val items = mutableListOf<YouTubeFeedParser.NativeVideoItem>()

    fun submitList(newItems: List<YouTubeFeedParser.NativeVideoItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun appendItems(added: List<YouTubeFeedParser.NativeVideoItem>) {
        if (added.isEmpty()) return
        val start = items.size
        items.addAll(added)
        notifyItemRangeInserted(start, added.size)
    }

    fun getItemAt(pos: Int): YouTubeFeedParser.NativeVideoItem? = items.getOrNull(pos)

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_leanback_video_card, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position], thumbLoader, onClick, onEssenceClick, onLongClick, onFocused)
        TvActiveCardTracker.syncNewlyBoundCard(holder.itemView, position)
        if (position >= items.size - 6) {
            holder.itemView.post { onNearEnd() }
        }
    }

    class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val cardMain: View = itemView.findViewById(R.id.lbCardMain)
        private val btnEssence: Button = itemView.findViewById(R.id.btnLbCardEssence)
        private val ivThumb: ImageView = itemView.findViewById(R.id.ivLbThumb)
        private val tvDuration: TextView = itemView.findViewById(R.id.tvLbDuration)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvLbTitle)
        private val tvChannel: TextView = itemView.findViewById(R.id.tvLbChannel)
        private val tvMeta: TextView = itemView.findViewById(R.id.tvLbMeta)

        fun bind(
            item: YouTubeFeedParser.NativeVideoItem,
            loader: ThumbnailLoader,
            onClick: (YouTubeFeedParser.NativeVideoItem) -> Unit,
            onEssenceClick: (YouTubeFeedParser.NativeVideoItem) -> Unit,
            onLongClick: (YouTubeFeedParser.NativeVideoItem) -> Unit,
            onFocused: (YouTubeFeedParser.NativeVideoItem) -> Unit
        ) {
            itemView.contentDescription = item.title
            cardMain.contentDescription = item.title
            tvTitle.text = item.title
            tvChannel.text = item.channelName.ifBlank { "YouTube" }
            tvMeta.text = item.metaText
            tvMeta.visibility = if (item.metaText.isNotBlank()) View.VISIBLE else View.GONE
            if (item.durationText.isNotBlank()) {
                tvDuration.text = item.durationText
                tvDuration.visibility = View.VISIBLE
            } else {
                tvDuration.visibility = View.GONE
            }
            loader.load(ivThumb, item.thumbnailUrl)
            cardMain.setOnClickListener { onClick(item) }
            cardMain.setOnLongClickListener {
                onLongClick(item)
                true
            }
            btnEssence.setOnClickListener { onEssenceClick(item) }

            val syncFocusScale: () -> Unit = {
                itemView.post {
                    val focusedInside = cardMain.isFocused || btnEssence.isFocused || itemView.hasFocus()
                    val scale = if (focusedInside) 1.02f else 1.0f
                    itemView.animate().scaleX(scale).scaleY(scale).setDuration(100L).start()
                    if (focusedInside) {
                        TvActiveCardTracker.onCardOrStripFocused(itemView, colsHint = 3)
                        onFocused(item)
                    }
                }
            }
            cardMain.setOnFocusChangeListener { _, _ -> syncFocusScale() }
            btnEssence.setOnFocusChangeListener { _, _ -> syncFocusScale() }
        }
    }
}

private class LeanbackPlaylistAdapter(
    private val thumbLoader: ThumbnailLoader,
    private val onOpenPlaylist: (YouTubeFeedParser.NativePlaylistItem) -> Unit
) : RecyclerView.Adapter<LeanbackPlaylistAdapter.VH>() {

    private val items = mutableListOf<YouTubeFeedParser.NativePlaylistItem>()

    fun submitList(newItems: List<YouTubeFeedParser.NativePlaylistItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun appendItems(added: List<YouTubeFeedParser.NativePlaylistItem>) {
        if (added.isEmpty()) return
        val start = items.size
        items.addAll(added)
        notifyItemRangeInserted(start, added.size)
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_leanback_playlist_card, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position], thumbLoader, onOpenPlaylist)
    }

    class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivThumb: ImageView = itemView.findViewById(R.id.ivLbPlThumb)
        private val tvCount: TextView = itemView.findViewById(R.id.tvLbPlCount)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvLbPlTitle)
        private val tvAuthor: TextView = itemView.findViewById(R.id.tvLbPlAuthor)

        fun bind(
            item: YouTubeFeedParser.NativePlaylistItem,
            loader: ThumbnailLoader,
            onOpen: (YouTubeFeedParser.NativePlaylistItem) -> Unit
        ) {
            itemView.contentDescription = item.title
            tvTitle.text = item.title
            tvCount.text = item.countText.ifBlank { "📂 Плейлист" }
            tvAuthor.text = item.authorText.ifBlank { "YouTube" }
            if (item.thumbnailUrl.isNotBlank()) loader.load(ivThumb, item.thumbnailUrl)
            else ivThumb.setImageDrawable(null)
            itemView.setOnClickListener { onOpen(item) }
            itemView.setOnFocusChangeListener { v, hasFocus ->
                val scale = if (hasFocus) 1.04f else 1.0f
                v.animate().scaleX(scale).scaleY(scale).setDuration(110L).start()
            }
        }
    }
}
