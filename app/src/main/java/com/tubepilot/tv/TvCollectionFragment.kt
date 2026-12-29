package com.tubepilot.tv

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.ItemBridgeAdapter
import androidx.leanback.widget.VerticalGridView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pure Leanback VerticalGridView collection screen for:
 * - YouTube Search (+ Voice 🎤)
 * - Deep Watch History + instant client/server search
 * - Playlists + instant filter + opening any playlist with search inside it
 */
class TvCollectionFragment : Fragment() {

    enum class Mode {
        SEARCH, HISTORY, SHOWN_LOG, PLAYLISTS, PLAYLIST_ITEMS
    }

    companion object {
        private const val ARG_MODE = "mode"
        private const val ARG_PL_ID = "pl_id"
        private const val ARG_PL_TITLE = "pl_title"

        fun newInstance(mode: Mode, playlistId: String = "", playlistTitle: String = ""): TvCollectionFragment {
            return TvCollectionFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_MODE, mode.name)
                    putString(ARG_PL_ID, playlistId)
                    putString(ARG_PL_TITLE, playlistTitle)
                }
            }
        }
    }

    private lateinit var mode: Mode
    private var playlistId: String = ""
    private var playlistTitle: String = ""

    private lateinit var btnBack: Button
    private lateinit var tvTitle: TextView
    private lateinit var etQuery: EditText
    private lateinit var btnGo: Button
    private lateinit var btnClear: Button
    private lateinit var btnVoice: Button
    private lateinit var btnKeyboard: Button
    private lateinit var keyboardHolder: LinearLayout
    private lateinit var tvStatus: TextView
    private lateinit var gridView: VerticalGridView
    private lateinit var tvEmpty: TextView

    private lateinit var listAdapter: ArrayObjectAdapter
    private var allVideos = mutableListOf<YouTubeFeedParser.NativeVideoItem>()
    private var allPlaylists = mutableListOf<YouTubeFeedParser.NativePlaylistItem>()
    private var continuationToken: String? = null
    private var isLoadingMore = false
    private var filterQuery: String = ""
    private var loadJob: Job? = null

    private val host: TvMainActivity? get() = activity as? TvMainActivity

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = runCatching { Mode.valueOf(arguments?.getString(ARG_MODE) ?: Mode.SEARCH.name) }
            .getOrDefault(Mode.SEARCH)
        playlistId = arguments?.getString(ARG_PL_ID).orEmpty()
        playlistTitle = arguments?.getString(ARG_PL_TITLE).orEmpty()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_tv_collection, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val act = host ?: return

        btnBack = view.findViewById(R.id.btnColBack)
        tvTitle = view.findViewById(R.id.tvColTitle)
        etQuery = view.findViewById(R.id.etColQuery)
        btnGo = view.findViewById(R.id.btnColGo)
        btnClear = view.findViewById(R.id.btnColClear)
        btnVoice = view.findViewById(R.id.btnColVoice)
        btnKeyboard = view.findViewById(R.id.btnColKeyboard)
        keyboardHolder = view.findViewById(R.id.colKeyboardHolder)
        tvStatus = view.findViewById(R.id.tvColStatus)
        gridView = view.findViewById(R.id.colGrid)
        tvEmpty = view.findViewById(R.id.tvColEmpty)
        syncClockSpacing(view)

        val cols = if (resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT) 1 else 3
        gridView.setNumColumns(cols)

        val selector = ClassPresenterSelector()
            .addClassPresenter(
                YouTubeFeedParser.NativeVideoItem::class.java,
                TvVideoCardPresenter(
                    thumbLoader = act.thumbLoader,
                    onCardClicked = { video -> act.showVideoSideDock(video) },
                    onEssenceClicked = { video -> act.summarizeVideo(video, preset = "tldr") },
                    onCardLongClicked = { video -> act.summarizeVideo(video, preset = "tldr") },
                    progressProvider = { id -> act.prefs.getVideoProgressPercent(id) }
                )
            )
            .addClassPresenter(YouTubeFeedParser.NativePlaylistItem::class.java, TvPlaylistCardPresenter(act.thumbLoader))
        listAdapter = ArrayObjectAdapter(selector)

        val bridge = object : ItemBridgeAdapter(listAdapter) {
            override fun onBind(viewHolder: ViewHolder) {
                super.onBind(viewHolder)
                val pos = viewHolder.bindingAdapterPosition
                val item = viewHolder.item
                if (item is YouTubeFeedParser.NativePlaylistItem) {
                    viewHolder.viewHolder.view.setOnClickListener { act.openPlaylist(item) }
                } else {
                    viewHolder.viewHolder.view.setOnClickListener(null)
                    viewHolder.viewHolder.view.setOnLongClickListener(null)
                }
                if (pos >= listAdapter.size() - 6) {
                    gridView.post { loadMoreIfNeeded() }
                }
            }
        }
        gridView.adapter = bridge

        tvTitle.text = when (mode) {
            Mode.SEARCH -> "🔍 Поиск YouTube"
            Mode.HISTORY -> "🕒 История просмотра"
            Mode.SHOWN_LOG -> "📒 Журнал показанных роликов"
            Mode.PLAYLISTS -> "📂 Плейлисты"
            Mode.PLAYLIST_ITEMS -> "📂 ${playlistTitle.ifBlank { "Плейлист" }}"
        }
        etQuery.hint = when (mode) {
            Mode.SEARCH -> "Введите запрос на YouTube..."
            Mode.HISTORY -> "Фильтр и поиск по всей истории..."
            Mode.SHOWN_LOG -> "Поиск по показанным роликам, каналам, разделам..."
            Mode.PLAYLISTS -> "Поиск среди плейлистов..."
            Mode.PLAYLIST_ITEMS -> "Поиск внутри плейлиста..."
        }

        btnBack.setOnClickListener { parentFragmentManager.popBackStack() }
        btnGo.setOnClickListener { executeQuery() }
        syncClockSpacing(view)
        btnClear.setOnClickListener {
            etQuery.setText("")
            filterQuery = ""
            if (mode != Mode.SEARCH) {
                applyLocalFilter()
            }
        }
        btnVoice.setOnClickListener {
            act.launchVoiceSearch(statusView = btnVoice) { spoken ->
                etQuery.setText(spoken)
                etQuery.setSelection(spoken.length)
                executeQuery()
            }
        }
        keyboardHolder.addView(TvOnScreenKeyboard.build(act, etQuery) {
            keyboardHolder.visibility = View.GONE
            executeQuery()
        })
        btnKeyboard.setOnClickListener {
            val show = keyboardHolder.visibility != View.VISIBLE
            keyboardHolder.visibility = if (show) View.VISIBLE else View.GONE
            if (show) {
                hideKeyboard()
                keyboardHolder.post { (keyboardHolder.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestFocus() }
            }
        }

        etQuery.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (mode != Mode.SEARCH) {
                    filterQuery = s?.toString().orEmpty()
                    applyLocalFilter()
                }
            }
        })
        etQuery.setOnEditorActionListener { _, actionId, ev ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || ev?.keyCode == android.view.KeyEvent.KEYCODE_ENTER) {
                executeQuery()
                true
            } else false
        }

        when (mode) {
            Mode.SEARCH -> {
                tvStatus.text = "Введите запрос или нажмите 🎤 для голосового поиска"
                etQuery.post { etQuery.requestFocus() }
            }
            Mode.HISTORY -> loadHistory(serverQuery = null)
            Mode.SHOWN_LOG -> loadShownLog()
            Mode.PLAYLISTS -> loadPlaylists()
            Mode.PLAYLIST_ITEMS -> loadPlaylistVideos()
        }
    }

    private fun executeQuery() {
        hideKeyboard()
        val q = etQuery.text?.toString()?.trim().orEmpty()
        filterQuery = q
        when (mode) {
            Mode.SEARCH -> if (q.isNotBlank()) runSearch(q)
            Mode.HISTORY -> {
                applyLocalFilter()
                if (q.isNotBlank()) loadHistory(serverQuery = q)
            }
            Mode.SHOWN_LOG, Mode.PLAYLISTS, Mode.PLAYLIST_ITEMS -> applyLocalFilter()
        }
    }

    private fun applyLocalFilter() {
        if (mode == Mode.PLAYLISTS) {
            val filtered = YouTubeFeedParser.filterPlaylistsByQuery(allPlaylists, filterQuery)
            listAdapter.setItems(filtered, TvCardDiffCallback)
            tvEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            tvStatus.text = if (filterQuery.isBlank()) "Плейлисты: ${filtered.size}" else "Найдено плейлистов: ${filtered.size}"
        } else {
            val filtered = YouTubeFeedParser.filterVideosByQuery(allVideos, filterQuery)
            listAdapter.setItems(filtered, TvCardDiffCallback)
            tvEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
            tvStatus.text = when {
                mode == Mode.SHOWN_LOG && filterQuery.isBlank() ->
                    "В журнале показов: ${filtered.size} роликов (поиск по названию, каналу и разделу)"
                filterQuery.isBlank() -> "Роликов: ${filtered.size}"
                else -> "Найдено («$filterQuery»): ${filtered.size} из ${allVideos.size}"
            }
        }
    }

    private fun loadShownLog() {
        val act = host ?: return
        loadJob?.cancel()
        allVideos.clear()
        continuationToken = null
        allVideos.addAll(act.prefs.getShownVideos())
        applyLocalFilter()
        if (allVideos.isEmpty()) {
            tvStatus.text = "Журнал показов пуст — откройте ленты «Главная», «Подписки» или «Поиск»"
        } else {
            gridView.post { gridView.requestFocus() }
        }
    }

    private fun runSearch(query: String) {
        val act = host ?: return
        loadJob?.cancel()
        allVideos.clear()
        continuationToken = null
        tvStatus.text = "Поиск «$query»..."
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { act.innerTubeClient.searchVideos(query) }
            res.onSuccess { page ->
                act.prefs.recordShownVideos(page.videos, "Поиск")
                allVideos.addAll(page.videos)
                continuationToken = page.continuationToken
                listAdapter.setItems(allVideos, TvCardDiffCallback)
                tvEmpty.visibility = if (allVideos.isEmpty()) View.VISIBLE else View.GONE
                tvStatus.text = "Результаты «$query»: ${allVideos.size}"
                if (allVideos.isNotEmpty()) gridView.post { gridView.requestFocus() }
            }.onFailure { err ->
                tvStatus.text = "Ошибка поиска: ${err.message}"
            }
        }
    }

    private fun loadHistory(serverQuery: String?) {
        val act = host ?: return
        loadJob?.cancel()
        allVideos.clear()
        continuationToken = null
        tvStatus.text = "Загрузка истории просмотра..."
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val first = withContext(Dispatchers.IO) { act.innerTubeClient.fetchHistoryFeed(query = serverQuery) }
            first.onSuccess { page ->
                allVideos.addAll(page.videos)
                var nextTok = page.continuationToken
                if (allVideos.size < 45 && !nextTok.isNullOrBlank()) {
                    val p2 = withContext(Dispatchers.IO) { act.innerTubeClient.fetchHistoryFeed(continuation = nextTok) }.getOrNull()
                    if (p2 != null) {
                        val seen = allVideos.mapTo(HashSet()) { it.videoId }
                        allVideos.addAll(p2.videos.filter { seen.add(it.videoId) })
                        nextTok = p2.continuationToken
                    }
                }
                continuationToken = nextTok
                applyLocalFilter()
                if (serverQuery.isNullOrBlank() && allVideos.isNotEmpty()) {
                    gridView.post { gridView.requestFocus() }
                }
            }.onFailure { err ->
                tvStatus.text = "Ошибка истории: ${err.message}"
            }
        }
    }

    private fun loadPlaylists() {
        val act = host ?: return
        loadJob?.cancel()
        allPlaylists.clear()
        continuationToken = null
        tvStatus.text = "Загрузка плейлистов..."
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { act.innerTubeClient.fetchPlaylists() }
            res.onSuccess { page ->
                allPlaylists.addAll(page.playlists)
                continuationToken = page.continuationToken
                applyLocalFilter()
                if (allPlaylists.isNotEmpty()) gridView.post { gridView.requestFocus() }
            }.onFailure { err ->
                tvStatus.text = "Ошибка плейлистов: ${err.message}"
            }
        }
    }

    private fun loadPlaylistVideos() {
        val act = host ?: return
        loadJob?.cancel()
        allVideos.clear()
        continuationToken = null
        tvStatus.text = "Загрузка «$playlistTitle»..."
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { act.innerTubeClient.fetchPlaylistVideos(playlistId) }
            res.onSuccess { page ->
                allVideos.addAll(page.videos)
                continuationToken = page.continuationToken
                applyLocalFilter()
                if (allVideos.isNotEmpty()) gridView.post { gridView.requestFocus() }
            }.onFailure { err ->
                tvStatus.text = "Ошибка плейлиста: ${err.message}"
            }
        }
    }

    private fun loadMoreIfNeeded() {
        val tok = continuationToken ?: return
        val act = host ?: return
        if (isLoadingMore || tok.isBlank()) return
        isLoadingMore = true
        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                when (mode) {
                    Mode.SEARCH -> act.innerTubeClient.searchVideos("", continuation = tok)
                    Mode.HISTORY -> act.innerTubeClient.fetchHistoryFeed(continuation = tok)
                    Mode.SHOWN_LOG -> Result.success(YouTubeFeedParser.FeedPage(emptyList()))
                    Mode.PLAYLISTS -> act.innerTubeClient.fetchPlaylists(continuation = tok)
                    Mode.PLAYLIST_ITEMS -> act.innerTubeClient.fetchPlaylistVideos(playlistId, continuation = tok)
                }
            }
            isLoadingMore = false
            res.onSuccess { more ->
                continuationToken = more.continuationToken
                if (mode == Mode.PLAYLISTS) {
                    val seen = allPlaylists.mapTo(HashSet()) { it.playlistId }
                    allPlaylists.addAll(more.playlists.filter { seen.add(it.playlistId) })
                } else {
                    val seen = allVideos.mapTo(HashSet()) { it.videoId }
                    allVideos.addAll(more.videos.filter { seen.add(it.videoId) })
                }
                applyLocalFilter()
            }
        }
    }

    fun shortBackLabel(): String = when (mode) {
        Mode.SEARCH -> "К поиску"
        Mode.HISTORY -> "К истории"
        Mode.SHOWN_LOG -> "К журналу показов"
        Mode.PLAYLISTS -> "К плейлистам"
        Mode.PLAYLIST_ITEMS -> "К плейлисту"
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && isAdded) {
            if (mode == Mode.SHOWN_LOG) {
                host?.prefs?.let { p ->
                    allVideos.clear()
                    allVideos.addAll(p.getShownVideos())
                    applyLocalFilter()
                }
            }
            view?.let { syncClockSpacing(it) }
            if (::listAdapter.isInitialized && listAdapter.size() > 0) {
                listAdapter.notifyArrayItemRangeChanged(0, listAdapter.size())
            }
            if (::gridView.isInitialized && listAdapter.size() > 0) {
                gridView.post { gridView.requestFocus() }
            }
        }
    }

    private fun syncClockSpacing(root: View) {
        val act = host ?: return
        val bar = root.findViewById<View>(R.id.colHeaderBar) ?: return
        val endPad = if (act.prefs.showTvClock) (86 * resources.displayMetrics.density).toInt() else 0
        bar.setPadding(bar.paddingLeft, bar.paddingTop, endPad, bar.paddingBottom)
    }

    private fun hideKeyboard() {
        val imm = context?.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etQuery.windowToken, 0)
    }
}
