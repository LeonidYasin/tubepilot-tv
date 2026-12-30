package com.tubepilot.tv

import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.leanback.app.BrowseSupportFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.FocusHighlight
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.HorizontalGridView
import androidx.leanback.widget.ItemBridgeAdapter
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ListRowPresenter
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.OnItemViewSelectedListener
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pure Android TV Leanback BrowseSupportFragment modeled directly on TunXBox's MainBrowseFragment:
 * all panels (Search Orb title bar, collapsible Left HeadersSupportFragment rail, category rows,
 * History/Playlists/Search launchers, Settings, and Smartphone-mode switcher) live inside native Leanback.
 */
class TvBrowseFragment : BrowseSupportFragment() {

    companion object {
        private const val ROW_ACTIONS = 1L
        private const val ROW_HOME = 2L
        private const val ROW_SUBS = 3L
        private const val ROW_HISTORY = 4L
        private const val ROW_PLAYLISTS = 5L
        private const val ROW_FAVS = 6L
        private const val ROW_SYSTEM = 7L

        const val ACT_SEARCH = 101L
        const val ACT_HISTORY = 102L
        const val ACT_PLAYLISTS = 103L
        const val ACT_TTS_TOGGLE = 104L
        const val ACT_REFRESH = 105L
        const val ACT_PHONE_MODE = 106L
        const val ACT_SETTINGS = 107L
        const val ACT_TTS_VOICES = 108L
        const val ACT_AUTH = 109L
        const val ACT_ABOUT = 110L
        const val ACT_HELP = 111L
        const val ACT_INSTALL_UPDATE = 112L
        const val ACT_EXIT_APP = 113L
        const val ACT_SHOWN_LOG = 114L
        const val ACT_TOGGLE_RAIL = 115L
        const val ACT_PUSH_TV = 116L
    }

    private lateinit var rowsAdapter: ArrayObjectAdapter
    private lateinit var actionsAdapter: ArrayObjectAdapter
    private lateinit var homeAdapter: ArrayObjectAdapter
    private lateinit var subsAdapter: ArrayObjectAdapter
    private lateinit var historyAdapter: ArrayObjectAdapter
    private lateinit var playlistsAdapter: ArrayObjectAdapter
    private lateinit var favsAdapter: ArrayObjectAdapter
    private lateinit var systemAdapter: ArrayObjectAdapter

    private var loadJob: Job? = null
    private val rowRefreshJobs = HashMap<Long, Job>()
    private val rowLastRefreshMs = HashMap<Long, Long>()
    private var lastSelectedRowId: Long = -1L
    private var activeRowId: Long = ROW_HOME

    private var rawHomeVideos: List<YouTubeFeedParser.NativeVideoItem> = emptyList()
    private var rawSubsVideos: List<YouTubeFeedParser.NativeVideoItem> = emptyList()
    private var homeContinuationToken: String? = null
    private var homeRefreshPendingOnReturn: Boolean = false
    var selectedVideoItem: YouTubeFeedParser.NativeVideoItem? = null
        private set
    var focusedLabelText: String = ""
        private set
    private var loggedInAccount: Boolean = false
    private var accountIdentityLabel: String = ""

    private data class RailSpec(
        val key: String,
        val icon: String,
        val label: String,
        val rowId: Long? = null,
        val actionId: Long? = null
    )

    private lateinit var browseInnerRoot: ViewGroup
    private lateinit var leftRailPanel: LinearLayout
    private lateinit var leftRailDivider: View
    private val railItemViews = mutableListOf<LinearLayout>()
    private val railIconViews = mutableListOf<TextView>()
    private val railLabelViews = mutableListOf<TextView>()
    private val railSpecs = listOf(
        RailSpec("toggle_rail", "◧", "Скрыть панель", actionId = ACT_TOGGLE_RAIL),
        RailSpec("auth", "👤", "Профиль / Вход", actionId = ACT_AUTH),
        RailSpec("search", "🔍", "Поиск", actionId = ACT_SEARCH),
        RailSpec("refresh", "🔄", "Обновить ленту", actionId = ACT_REFRESH),
        RailSpec("actions", "▶", "Быстрый доступ", rowId = ROW_ACTIONS),
        RailSpec("home", "🏠", "Главная", rowId = ROW_HOME),
        RailSpec("subs", "📺", "Подписки", rowId = ROW_SUBS),
        RailSpec("history", "🕒", "История", rowId = ROW_HISTORY),
        RailSpec("shown", "📒", "Журнал показов", actionId = ACT_SHOWN_LOG),
        RailSpec("playlists", "📂", "Плейлисты", rowId = ROW_PLAYLISTS),
        RailSpec("favs", "⭐", "Избранное", rowId = ROW_FAVS),
        RailSpec("system", "⚙", "Система и выход", rowId = ROW_SYSTEM)
    )
    private var isRailExpanded: Boolean = false

    private val host: TvMainActivity? get() = activity as? TvMainActivity

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Official YouTube TV style: custom narrow icon rail on the left replaces Leanback's wide text headers
        headersState = HEADERS_DISABLED
        isHeadersTransitionOnBackEnabled = false
        brandColor = 0xFF0B1120.toInt()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val inner = super.onCreateView(inflater, container, savedInstanceState) as ViewGroup
        browseInnerRoot = inner
        val ctx = inflater.context
        val dp = resources.displayMetrics.density

        val shell = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(0xFF060A12.toInt())
        }

        leftRailPanel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0A0F1D.toInt())
            layoutParams = LinearLayout.LayoutParams(
                (60 * dp).toInt(),
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setPadding((6 * dp).toInt(), (18 * dp).toInt(), (6 * dp).toInt(), (12 * dp).toInt())
        }

        val railScroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val railItemsBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        railItemViews.clear()
        railIconViews.clear()
        railLabelViews.clear()

        railSpecs.forEachIndexed { idx, spec ->
            val rowItem = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                isClickable = true
                setBackgroundResource(R.drawable.tv_leanback_card_bg)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    (44 * dp).toInt()
                ).apply {
                    bottomMargin = (4 * dp).toInt()
                }
                setPadding((4 * dp).toInt(), (4 * dp).toInt(), (8 * dp).toInt(), (4 * dp).toInt())
                contentDescription = spec.label
            }
            val tvIcon = TextView(ctx).apply {
                text = spec.icon
                textSize = 20f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams((42 * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val tvLabel = TextView(ctx).apply {
                text = spec.label
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(0xFFF8FAFC.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                visibility = View.GONE
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (6 * dp).toInt()
                }
            }
            rowItem.addView(tvIcon)
            rowItem.addView(tvLabel)
            rowItem.setOnFocusChangeListener { _, hasFocus ->
                if (hasFocus) {
                    TvActiveCardTracker.clear()
                    setRailExpanded(true)
                    spec.rowId?.let { rid ->
                        activeRowId = rid
                        selectRowById(rid)
                        refreshRowOnEnter(rid)
                    }
                    updateRailHighlight()
                } else {
                    leftRailPanel.post {
                        if (isAdded && !isFocusInsideRail()) {
                            setRailExpanded(false)
                        }
                    }
                }
            }
            rowItem.setOnClickListener {
                when {
                    spec.actionId == ACT_REFRESH -> {
                        handleAction(ACT_REFRESH)
                        activeRowId = ROW_HOME
                        selectRowById(ROW_HOME)
                        focusRightRowsArea(collapseRail = true)
                    }
                    spec.actionId == ACT_TOGGLE_RAIL -> {
                        toggleLeftRailVisibility()
                    }
                    spec.actionId != null -> {
                        focusRightRowsArea(collapseRail = true)
                        handleAction(spec.actionId)
                    }
                    spec.rowId != null -> {
                        activeRowId = spec.rowId
                        selectRowById(spec.rowId)
                        refreshRowOnEnter(spec.rowId)
                        focusRightRowsArea(collapseRail = true)
                    }
                }
            }
            railItemViews += rowItem
            railIconViews += tvIcon
            railLabelViews += tvLabel
            railItemsBox.addView(rowItem)
        }

        railScroll.addView(railItemsBox)
        leftRailPanel.addView(railScroll)

        val divider = View(ctx).apply {
            setBackgroundColor(0xFF1E293B.toInt())
            layoutParams = LinearLayout.LayoutParams((1 * dp).toInt().coerceAtLeast(1), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        leftRailDivider = divider

        inner.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        shell.addView(leftRailPanel)
        shell.addView(divider)
        shell.addView(inner)
        return shell
    }

    private fun toggleLeftRailVisibility() {
        val act = host ?: return
        val nextHidden = !act.prefs.tvLeftRailHidden
        act.prefs.tvLeftRailHidden = nextHidden
        syncLeftRailDynamicItems()
        focusRightRowsArea(collapseRail = true)
        refreshStaticRows()
        act.toast(
            if (nextHidden) "◧ Левая панель скрыта (← с 1-й карточки снова откроет её)"
            else "📌 Левая панель закреплена"
        )
    }

    private fun syncLeftRailDynamicItems() {
        val hideMode = host?.prefs?.tvLeftRailHidden == true
        val who = resolvedAccountDisplay()
        railSpecs.forEachIndexed { idx, spec ->
            val iconTv = railIconViews.getOrNull(idx)
            val labelTv = railLabelViews.getOrNull(idx)
            when (spec.actionId) {
                ACT_TOGGLE_RAIL -> {
                    iconTv?.text = if (hideMode) "📌" else "◧"
                    labelTv?.text = if (hideMode) "Закрепить панель" else "Скрыть панель"
                }
                ACT_AUTH -> {
                    iconTv?.text = if (loggedInAccount) "👤" else "🔑"
                    labelTv?.text = if (loggedInAccount) who else "Войти (Гость)"
                }
            }
        }
    }

    private fun setRailExpanded(expanded: Boolean) {
        if (!::leftRailPanel.isInitialized) return
        val hideCompletely = host?.prefs?.tvLeftRailHidden == true
        if (expanded) {
            leftRailPanel.visibility = View.VISIBLE
            if (::leftRailDivider.isInitialized) leftRailDivider.visibility = View.VISIBLE
            leftRailPanel.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        } else {
            leftRailPanel.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            if (hideCompletely) {
                leftRailPanel.visibility = View.GONE
                if (::leftRailDivider.isInitialized) leftRailDivider.visibility = View.GONE
            } else {
                leftRailPanel.visibility = View.VISIBLE
                if (::leftRailDivider.isInitialized) leftRailDivider.visibility = View.VISIBLE
            }
        }
        isRailExpanded = expanded
        val dp = resources.displayMetrics.density
        if (!hideCompletely || expanded) {
            val lp = leftRailPanel.layoutParams
            lp.width = if (expanded) (224 * dp).toInt() else (60 * dp).toInt()
            leftRailPanel.layoutParams = lp
        }
        val vis = if (expanded) View.VISIBLE else View.GONE
        railLabelViews.forEach { it.visibility = vis }
        syncLeftRailDynamicItems()
        updateRailHighlight()
    }

    private fun updateRailHighlight() {
        railSpecs.forEachIndexed { idx, spec ->
            val iconTv = railIconViews.getOrNull(idx) ?: return@forEachIndexed
            val labelTv = railLabelViews.getOrNull(idx)
            val isActive = spec.rowId != null && spec.rowId == activeRowId
            iconTv.alpha = if (isActive || isRailExpanded) 1.0f else 0.72f
            labelTv?.setTextColor(if (isActive) 0xFFFACC15.toInt() else 0xFFF8FAFC.toInt())
        }
    }

    private fun isFocusInsideRail(): Boolean {
        if (!::leftRailPanel.isInitialized) return false
        val focused = view?.findFocus() ?: return false
        var cur: Any? = focused
        while (cur is View) {
            if (cur === leftRailPanel) return true
            cur = cur.parent
        }
        return false
    }

    private fun rowIndexForId(rowId: Long): Int {
        for (i in 0 until rowsAdapter.size()) {
            val row = rowsAdapter.get(i) as? ListRow
            if (row?.id == rowId) return i
        }
        return -1
    }

    private fun selectRowById(rowId: Long) {
        val idx = rowIndexForId(rowId)
        if (idx >= 0) {
            rowsSupportFragment?.setSelectedPosition(idx, true)
        }
    }

    private fun expandAndFocusRail() {
        TvActiveCardTracker.clear()
        setRailExpanded(true)
        val idx = railSpecs.indexOfFirst { it.rowId == activeRowId }
            .takeIf { it >= 0 }
            ?: railSpecs.indexOfFirst { it.rowId == ROW_HOME }.coerceAtLeast(0)
        railItemViews.getOrNull(idx)?.requestFocus()
    }

    private fun resolveRowGridAndCol(focused: View?): Pair<HorizontalGridView?, Int> {
        var cur: Any? = focused
        var directRowGrid: HorizontalGridView? = null
        while (cur is View) {
            if (cur is HorizontalGridView) {
                directRowGrid = cur
                break
            }
            cur = cur.parent
        }
        if (directRowGrid != null) {
            var itemChild: View? = focused
            while (itemChild != null && itemChild.parent !== directRowGrid) {
                itemChild = itemChild.parent as? View
            }
            val pos = if (itemChild != null) directRowGrid.getChildAdapterPosition(itemChild) else -1
            val effectivePos = if (pos >= 0) pos else directRowGrid.selectedPosition
            return directRowGrid to effectivePos
        }

        val vGrid = rowsSupportFragment?.verticalGridView ?: return null to -1
        val selPos = vGrid.selectedPosition
        if (selPos < 0) return null to -1
        val bridgeVh = vGrid.findViewHolderForAdapterPosition(selPos) as? ItemBridgeAdapter.ViewHolder
        val rowVh = bridgeVh?.viewHolder as? ListRowPresenter.ViewHolder
        val rowGrid = rowVh?.gridView as? HorizontalGridView
        return rowGrid to (rowGrid?.selectedPosition ?: -1)
    }

    private fun focusRightRowsAreaNow(collapseRail: Boolean): Boolean {
        val vGrid = rowsSupportFragment?.verticalGridView ?: run {
            if (collapseRail) setRailExpanded(false)
            return false
        }
        val selPos = vGrid.selectedPosition.coerceAtLeast(0)
        val bridgeVh = vGrid.findViewHolderForAdapterPosition(selPos) as? ItemBridgeAdapter.ViewHolder
        val rowVh = bridgeVh?.viewHolder as? ListRowPresenter.ViewHolder
        val rowGrid = rowVh?.gridView
        val focusedOk = if (rowGrid != null && (rowGrid.adapter?.itemCount ?: 0) > 0) {
            val colPos = rowGrid.selectedPosition.coerceAtLeast(0)
            val cardView = rowGrid.findViewHolderForAdapterPosition(colPos)?.itemView
            val cardMain = cardView?.findViewById<View>(R.id.tvVideoCardMain)
            (cardMain != null && cardMain.isFocusable && cardMain.requestFocus()) ||
                (cardView != null && cardView.requestFocus()) ||
                rowGrid.requestFocus()
        } else {
            vGrid.requestFocus()
        }
        if (collapseRail) setRailExpanded(false)
        return focusedOk
    }

    private fun focusRightRowsArea(collapseRail: Boolean = false) {
        val vGrid = rowsSupportFragment?.verticalGridView
        if (vGrid == null) {
            if (collapseRail) setRailExpanded(false)
            return
        }
        if (focusRightRowsAreaNow(collapseRail)) return
        vGrid.post {
            if (isAdded) {
                focusRightRowsAreaNow(collapseRail)
            }
        }
    }

    private fun moveRowSelection(rowGrid: HorizontalGridView, targetPos: Int, preferEssenceStrip: Boolean) {
        val count = rowGrid.adapter?.itemCount ?: 0
        if (targetPos !in 0 until count) return
        rowGrid.setSelectedPositionSmooth(targetPos)
        val applyFocus = Runnable {
            val vh = rowGrid.findViewHolderForAdapterPosition(targetPos) ?: return@Runnable
            val itemView = vh.itemView
            val strip = if (preferEssenceStrip) itemView.findViewById<View>(R.id.btnTvCardEssence) else null
            val main = itemView.findViewById<View>(R.id.tvVideoCardMain)
            when {
                strip != null && strip.visibility == View.VISIBLE && strip.isFocusable -> strip.requestFocus()
                main != null && main.isFocusable -> main.requestFocus()
                else -> itemView.requestFocus()
            }
        }
        if (rowGrid.findViewHolderForAdapterPosition(targetPos) != null) {
            applyFocus.run()
        } else {
            rowGrid.post(applyFocus)
        }
    }

    fun handleBrowseKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val focused = view?.findFocus()
        if (focused != null && isFocusInsideRail()) {
            val idx = railItemViews.indexOf(focused)
            return when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    focusRightRowsArea(collapseRail = true)
                    true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> true
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (idx > 0) railItemViews[idx - 1].requestFocus()
                    true
                }
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (idx >= 0 && idx < railItemViews.size - 1) railItemViews[idx + 1].requestFocus()
                    true
                }
                else -> false
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            val (rowGrid, colPos) = resolveRowGridAndCol(focused)
            val itemCount = rowGrid?.adapter?.itemCount ?: 0
            if (rowGrid == null || itemCount == 0 || colPos <= 0) {
                expandAndFocusRail()
                return true
            }
            moveRowSelection(rowGrid, colPos - 1, focused?.id == R.id.btnTvCardEssence)
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            val (rowGrid, colPos) = resolveRowGridAndCol(focused)
            val itemCount = rowGrid?.adapter?.itemCount ?: 0
            if (rowGrid != null && itemCount > 0) {
                if (colPos in 0 until (itemCount - 1)) {
                    moveRowSelection(rowGrid, colPos + 1, focused?.id == R.id.btnTvCardEssence)
                }
                // Always consume DPAD_RIGHT inside a HorizontalGridView so focus never leaks vertically to a lower row
                return true
            }
        }
        return false
    }

    fun handleBack(): Boolean {
        if (isRailExpanded || isFocusInsideRail()) {
            focusRightRowsArea(collapseRail = true)
            return true
        }
        return false
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val act = host ?: return

        updateHeaderTitle()
        titleView?.findViewById<TextView>(androidx.leanback.R.id.title_text)?.apply {
            textSize = 20f
            maxLines = 1
        }
        syncTitleClockSpacing()

        val videoPresenter = TvVideoCardPresenter(
            thumbLoader = act.thumbLoader,
            onCardClicked = { video -> act.showVideoSideDock(video) },
            onEssenceClicked = { video -> act.summarizeVideo(video, preset = "tldr") },
            onCardLongClicked = { video -> act.summarizeVideo(video, preset = "tldr") },
            onCardFocused = { video ->
                selectedVideoItem = video
                focusedLabelText = video.title
            },
            progressProvider = { id -> act.prefs.getVideoProgressPercent(id) }
        )
        val playlistPresenter = TvPlaylistCardPresenter(act.thumbLoader)
        val actionPresenter = TvActionCardPresenter()

        val cardSelector = ClassPresenterSelector()
            .addClassPresenter(TvActionCard::class.java, actionPresenter)
            .addClassPresenter(YouTubeFeedParser.NativeVideoItem::class.java, videoPresenter)
            .addClassPresenter(YouTubeFeedParser.NativePlaylistItem::class.java, playlistPresenter)

        val rowPresenter = object : ListRowPresenter(FocusHighlight.ZOOM_FACTOR_NONE) {
            override fun initializeRowViewHolder(holder: androidx.leanback.widget.RowPresenter.ViewHolder) {
                super.initializeRowViewHolder(holder)
                val vh = holder as ViewHolder
                vh.gridView.setItemViewCacheSize(8)
                vh.gridView.windowAlignment = androidx.leanback.widget.BaseGridView.WINDOW_ALIGN_LOW_EDGE
                vh.gridView.windowAlignmentOffsetPercent = 0f
                vh.gridView.itemAlignmentOffsetPercent = 0f
            }
        }.apply {
            shadowEnabled = false
            selectEffectEnabled = false
        }
        rowsAdapter = ArrayObjectAdapter(rowPresenter)
        actionsAdapter = ArrayObjectAdapter(cardSelector)
        homeAdapter = ArrayObjectAdapter(cardSelector)
        subsAdapter = ArrayObjectAdapter(cardSelector)
        historyAdapter = ArrayObjectAdapter(cardSelector)
        playlistsAdapter = ArrayObjectAdapter(cardSelector)
        favsAdapter = ArrayObjectAdapter(cardSelector)
        systemAdapter = ArrayObjectAdapter(cardSelector)

        rowsAdapter.add(ListRow(HeaderItem(ROW_ACTIONS, "▶ Быстрый доступ"), actionsAdapter))
        rowsAdapter.add(ListRow(HeaderItem(ROW_HOME, "🏠 Главная"), homeAdapter))
        rowsAdapter.add(ListRow(HeaderItem(ROW_SUBS, "📺 Подписки"), subsAdapter))
        rowsAdapter.add(ListRow(HeaderItem(ROW_HISTORY, "🕒 История"), historyAdapter))
        rowsAdapter.add(ListRow(HeaderItem(ROW_PLAYLISTS, "📂 Плейлисты"), playlistsAdapter))
        rowsAdapter.add(ListRow(HeaderItem(ROW_FAVS, "⭐ Избранное"), favsAdapter))
        rowsAdapter.add(ListRow(HeaderItem(ROW_SYSTEM, "⚙ Система и режим"), systemAdapter))
        adapter = rowsAdapter

        onItemViewSelectedListener = OnItemViewSelectedListener { _, item, _, row ->
            selectedVideoItem = item as? YouTubeFeedParser.NativeVideoItem
            focusedLabelText = when (item) {
                is YouTubeFeedParser.NativeVideoItem -> item.title
                is YouTubeFeedParser.NativePlaylistItem -> item.title
                is TvActionCard -> item.title
                else -> ""
            }
            if (row != null) {
                activeRowId = row.id
                updateRailHighlight()
                if (row.id != lastSelectedRowId) {
                    lastSelectedRowId = row.id
                    refreshRowOnEnter(row.id)
                }
            }
        }

        onItemViewClickedListener = OnItemViewClickedListener { _, item, _, _ ->
            when (item) {
                is TvActionCard -> handleAction(item.id)
                is YouTubeFeedParser.NativeVideoItem -> act.showVideoOptionsDialog(item)
                is YouTubeFeedParser.NativePlaylistItem -> act.openPlaylist(item)
            }
        }

        setRailExpanded(false)
        refreshStaticRows()
        loadAllFeeds()
        view.post {
            if (isAdded) {
                setRailExpanded(false)
                focusRightRowsArea()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStaticRows()
        updateHeaderTitle()
        syncTitleClockSpacing()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && isAdded) {
            refreshStaticRows()
            updateHeaderTitle()
            syncTitleClockSpacing()
            // Refresh card progress bars smoothly without wiping scroll position
            listOf(homeAdapter, subsAdapter, historyAdapter, favsAdapter).forEach { ad ->
                if (ad.size() > 0) ad.notifyArrayItemRangeChanged(0, ad.size())
            }
            if (homeRefreshPendingOnReturn) {
                homeRefreshPendingOnReturn = false
                if (host?.prefs?.autoRefreshRecommendationsEnabled == true &&
                    host?.prefs?.onDeviceRecommendationsEnabled == true
                ) {
                    loadAllFeeds(userRefresh = true, silent = true)
                }
            }
            view?.post {
                if (isVisible && view?.findFocus() == null) {
                    focusRightRowsArea()
                }
            }
        }
    }

    fun syncTitleClockSpacing() {
        val act = host ?: return
        val tv = titleView?.findViewById<TextView>(androidx.leanback.R.id.title_text) ?: return
        val endPad = if (act.prefs.showTvClock) (92 * resources.displayMetrics.density).toInt() else 0
        tv.setPadding(tv.paddingLeft, tv.paddingTop, endPad, tv.paddingBottom)
    }

    private fun resolvedAccountDisplay(): String {
        val act = host ?: return if (loggedInAccount) "Вход OK" else "Гость"
        if (!loggedInAccount && !TvSessionTransferHelper.hasLocalYouTubeAccountCookies()) {
            return "Гость"
        }
        val fromYt = accountIdentityLabel.ifBlank { act.innerTubeClient.cachedAccountLabel() }.trim()
        if (fromYt.isNotBlank()) return fromYt
        val masked = CredentialVault.maskEmail(act.vaultEmailOrEmpty())
        if (masked.isNotBlank()) return masked
        return "Вход OK"
    }

    fun updateHeaderTitle() {
        val act = host ?: return
        val isSigned = loggedInAccount || TvSessionTransferHelper.hasLocalYouTubeAccountCookies()
        val auth = if (isSigned) "👤 ${resolvedAccountDisplay()}" else "🔒 Гость"
        val tts = if (act.prefs.liveSubtitleTtsEnabled) " • 🗣 TTS" else ""
        title = "TubePilot TV (${BuildConfig.VERSION_NAME}) • $auth$tts"
    }

    fun refreshStaticRows() {
        val act = host ?: return
        val ttsOn = act.prefs.liveSubtitleTtsEnabled
        val pendingVer = ApkPushInstaller.getPendingVersionName(act)
        val hasCookies = loggedInAccount || TvSessionTransferHelper.hasLocalYouTubeAccountCookies()
        val who = resolvedAccountDisplay()
        val railHidden = act.prefs.tvLeftRailHidden
        val quickItems = mutableListOf<Any>()
        if (pendingVer != null) {
            quickItems += TvActionCard(
                ACT_INSTALL_UPDATE,
                "⬆ Установить v$pendingVer",
                "Получено по Wi-Fi OTA — нажмите OK для установки",
                highlighted = true
            )
        }
        quickItems.addAll(listOf(
            TvActionCard(
                ACT_REFRESH,
                "🔄 Обновить ленту",
                "Перезагрузить рекомендации (автообновление: ${if (act.prefs.autoRefreshRecommendationsEnabled) "ВКЛ" else "ВЫКЛ"})",
                highlighted = true
            ),
            TvActionCard(
                ACT_AUTH,
                if (hasCookies) "👤 $who" else "👤 Войти (Гость)",
                if (hasCookies) "Вход активен • смена аккаунта, QR или перенос"
                else "Не выполнен • нажмите OK для входа",
                highlighted = !hasCookies
            ),
            TvActionCard(
                ACT_PUSH_TV,
                "📲 На ТВ в 1 клик",
                if (hasCookies) "Передать ваш вход с этого устройства на приставку без ввода пароля"
                else "Войдите здесь на телефоне — сразу передам на приставку",
                highlighted = hasCookies
            ),
            TvActionCard(
                ACT_TOGGLE_RAIL,
                if (railHidden) "◧ Левая панель: Скрыта" else "◧ Левая панель: Иконки",
                if (railHidden) "Нажмите OK закрепить слева (или ← с 1-й карточки)" else "Нажмите OK чтобы скрыть полностью (0dp)",
                highlighted = false
            ),
            TvActionCard(ACT_SEARCH, "🔍 Поиск и Голос", "Поиск по YouTube (вкл. голосовой 🎤)"),
            TvActionCard(ACT_SHOWN_LOG, "📒 Журнал показов", "Все показанные в лентах ролики + мгновенный поиск (${act.prefs.getShownVideosCount()})"),
            TvActionCard(ACT_HISTORY, "🕒 История + поиск", "Вся история просмотра с мгновенным поиском"),
            TvActionCard(ACT_PLAYLISTS, "📂 Плейлисты + поиск", "Смотреть позже, Понравившиеся и все списки"),
            TvActionCard(
                ACT_TTS_TOGGLE,
                if (ttsOn) "🗣 Озвучка: ВКЛ" else "🗣 Озвучка: ВЫКЛ",
                "Русская TTS-озвучка субтитров во время видео",
                highlighted = ttsOn
            ),
            TvActionCard(ACT_PHONE_MODE, "📱 Режим смартфона", "Полный веб-браузер (ПК/Моб/Smart TV, вкладки, Split)")
        ))
        actionsAdapter.setItems(quickItems, TvCardDiffCallback)
        syncLeftRailDynamicItems()

        val sysItems = mutableListOf<Any>()
        if (pendingVer != null) {
            sysItems += TvActionCard(
                ACT_INSTALL_UPDATE,
                "⬆ Установить v$pendingVer",
                "Подтвердить установку обновления без выхода из ТВ-режима",
                highlighted = true
            )
        }
        sysItems.addAll(listOf(
            TvActionCard(ACT_PHONE_MODE, "📱 Режим смартфона", "Переключить на веб-браузер с вкладками, Split и Avito/Google", highlighted = true),
            TvActionCard(ACT_SETTINGS, "⚙ Настройки ИИ и OTA", "DeepSeek/API, TunXBox (:8766), токен Wi-Fi OTA (:8778)"),
            TvActionCard(ACT_TTS_VOICES, "🗣 Голос и озвучка", "Выбор муж./жен. голоса, тембра и громкости оригинала"),
            TvActionCard(
                ACT_AUTH,
                if (loggedInAccount) "✅ Аккаунт YouTube" else "🔑 Вход в YouTube",
                if (loggedInAccount) "Вход выполнен • сменить аккаунт, QR с телефона или cookies"
                else "Логин/пароль по QR с телефона, перенос с TubePilot или cookies"
            ),
            TvActionCard(ACT_HELP, "❓ Справка по пульту", "Управление D-Pad, таймкоды и горячие клавиши"),
            TvActionCard(ACT_ABOUT, "ℹ О программе", "Версия v${BuildConfig.VERSION_NAME}, диагностика ОЗУ и логи"),
            TvActionCard(ACT_EXIT_APP, "⏻ Закрыть / Перезапустить", "Полностью закрыть приложение или перезагрузить заново")
        ))
        systemAdapter.setItems(sysItems, TvCardDiffCallback)

        val bookmarks = act.prefs.getBookmarks().mapNotNull { b ->
            val vid = act.extractVideoId(b.url)
            if (vid.isBlank()) null
            else YouTubeFeedParser.NativeVideoItem(
                videoId = vid,
                title = b.title,
                channelName = "Избранное",
                metaText = "Сохранённая закладка",
                durationText = "",
                thumbnailUrl = "https://i.ytimg.com/vi/$vid/hqdefault.jpg",
                isLive = false
            )
        }
        favsAdapter.setItems(bookmarks, TvCardDiffCallback)
        updateHeaderTitle()
    }

    fun removeDismissedVideo(videoId: String) {
        if (videoId.isBlank()) return
        rawHomeVideos = rawHomeVideos.filterNot { it.videoId == videoId }
        rawSubsVideos = rawSubsVideos.filterNot { it.videoId == videoId }
        homeAdapter.setItems(rawHomeVideos, TvCardDiffCallback)
        subsAdapter.setItems(rawSubsVideos, TvCardDiffCallback)
    }

    fun removeDismissedChannel(channelName: String) {
        val clean = channelName.trim()
        if (clean.isBlank()) return
        rawHomeVideos = rawHomeVideos.filterNot { it.channelName.equals(clean, ignoreCase = true) }
        rawSubsVideos = rawSubsVideos.filterNot { it.channelName.equals(clean, ignoreCase = true) }
        homeAdapter.setItems(rawHomeVideos, TvCardDiffCallback)
        subsAdapter.setItems(rawSubsVideos, TvCardDiffCallback)
    }

    fun markHomeRefreshPending() {
        homeRefreshPendingOnReturn = true
    }

    /**
     * Silently refreshes the target row when the user navigates to it from another row,
     * keeping Home / Subscriptions / History / Playlists / Favorites fresh like official YouTube TV.
     */
    private fun refreshRowOnEnter(rowId: Long) {
        val act = host ?: return
        val now = System.currentTimeMillis()
        val last = rowLastRefreshMs[rowId] ?: 0L
        if (now - last < 6_000L) return
        rowLastRefreshMs[rowId] = now

        if (rowId == ROW_FAVS) {
            refreshStaticRows()
            return
        }
        if (rowId == ROW_HOME || rowId == ROW_SUBS) {
            if (!act.prefs.autoRefreshRecommendationsEnabled) {
                // Keep existing recommendations untouched until the user explicitly presses Refresh or enables auto-refresh
                return
            }
        }
        if (rowId != ROW_HOME && rowId != ROW_SUBS && rowId != ROW_HISTORY && rowId != ROW_PLAYLISTS) {
            return
        }

        rowRefreshJobs[rowId]?.cancel()
        rowRefreshJobs[rowId] = viewLifecycleOwner.lifecycleScope.launch {
            val client = act.innerTubeClient
            when (rowId) {
                ROW_HOME -> {
                    val prevIds = rawHomeVideos.map { it.videoId }.toSet()
                    val res = withContext(Dispatchers.IO) {
                        client.fetchHomeFeed(continuation = null, forceRefresh = true, avoidVideoIds = emptySet())
                    }
                    res.onSuccess { page ->
                        loggedInAccount = page.loggedIn
                        homeContinuationToken = page.continuationToken
                        if (page.videos.isNotEmpty()) {
                            act.prefs.recordShownVideos(page.videos, "Главная")
                            rawHomeVideos = page.videos
                            homeAdapter.setItems(rawHomeVideos, TvCardDiffCallback)
                            updateHeaderTitle()
                        } else if (prevIds.isEmpty()) {
                            homeAdapter.setItems(emptyList<Any>(), TvCardDiffCallback)
                        }
                    }
                }
                ROW_SUBS -> {
                    val res = withContext(Dispatchers.IO) { client.fetchSubscriptionsFeed() }
                    res.onSuccess { page ->
                        act.prefs.recordShownVideos(page.videos, "Подписки")
                        rawSubsVideos = page.videos
                        subsAdapter.setItems(rawSubsVideos, TvCardDiffCallback)
                    }
                }
                ROW_HISTORY -> {
                    val res = withContext(Dispatchers.IO) { client.fetchHistoryFeed() }
                    res.onSuccess { page ->
                        val list = mutableListOf<Any>(
                            TvActionCard(ACT_HISTORY, "🔍 Вся история и поиск", "Открыть полный список и поиск по истории (${page.videos.size}+)", highlighted = true),
                            TvActionCard(ACT_SHOWN_LOG, "📒 Журнал показов", "Все показанные ранее ролики + поиск (${act.prefs.getShownVideosCount()})")
                        )
                        list.addAll(page.videos)
                        historyAdapter.setItems(list, TvCardDiffCallback)
                    }
                }
                ROW_PLAYLISTS -> {
                    val res = withContext(Dispatchers.IO) { client.fetchPlaylists() }
                    res.onSuccess { page ->
                        val list = mutableListOf<Any>(
                            TvActionCard(ACT_PLAYLISTS, "🔍 Поиск по плейлистам", "Открыть все плейлисты и поиск внутри них", highlighted = true)
                        )
                        list.addAll(page.playlists)
                        playlistsAdapter.setItems(list, TvCardDiffCallback)
                    }
                }
            }
        }
    }

    fun loadAllFeeds(userRefresh: Boolean = false, silent: Boolean = false) {
        val act = host ?: return
        loadJob?.cancel()
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val client = act.innerTubeClient
            val prevIds = rawHomeVideos.map { it.videoId }.toSet()
            val cont = if (userRefresh) homeContinuationToken else null
            if (!userRefresh) homeContinuationToken = null

            val homeRes = withContext(Dispatchers.IO) {
                if (!cont.isNullOrBlank()) {
                    val nextPageRes = client.fetchHomeFeed(continuation = cont)
                    val nextPage = nextPageRes.getOrNull()
                    if (nextPage != null && nextPage.videos.isNotEmpty()) {
                        // Use pure server continuation batch directly without appending old cards or filtering server picks
                        Result.success(nextPage)
                    } else {
                        client.fetchHomeFeed(continuation = null, forceRefresh = true, avoidVideoIds = prevIds)
                    }
                } else {
                    client.fetchHomeFeed(
                        continuation = null,
                        forceRefresh = true,
                        avoidVideoIds = if (userRefresh) prevIds else emptySet()
                    )
                }
            }
            homeRes.onSuccess { page ->
                loggedInAccount = page.loggedIn
                homeContinuationToken = page.continuationToken
                act.prefs.recordShownVideos(page.videos, "Главная")
                rawHomeVideos = page.videos
                if (rawHomeVideos.isEmpty()) {
                    homeAdapter.setItems(
                        listOf(
                            TvActionCard(
                                ACT_AUTH,
                                "⚠ YouTube вернул пустую ленту",
                                if (!page.loggedIn) "Гостевой режим может блокироваться YouTube/VPN • Войдите или обновите"
                                else "Попробуйте нажать для входа/обновления ленты",
                                highlighted = true
                            )
                        ),
                        TvCardDiffCallback
                    )
                } else {
                    homeAdapter.setItems(rawHomeVideos, TvCardDiffCallback)
                }
                val newCount = rawHomeVideos.count { it.videoId !in prevIds }
                TelemetryLogBuffer.record("TV_LB", "Loaded HOME count=${page.videos.size} new=$newCount loggedIn=${page.loggedIn}")
                if (act.prefs.autoPrefetchTranscript) {
                    act.scheduleRecommendationsTranscriptPrefetch(rawHomeVideos.take(6))
                }
                if (act.prefs.idleVideoPrefetchEnabled) {
                    act.scheduleIdleVideoPrefetch(rawHomeVideos.take(4))
                }
                if (loggedInAccount || TvSessionTransferHelper.hasLocalYouTubeAccountCookies()) {
                    val acct = withContext(Dispatchers.IO) { client.fetchAccountIdentity() }
                    accountIdentityLabel = acct?.displayLabel().orEmpty()
                } else {
                    accountIdentityLabel = ""
                }
                refreshStaticRows()
                if (userRefresh && !silent) {
                    act.toast("Лента обновлена: ${rawHomeVideos.size} видео (новых: $newCount)")
                }
            }.onFailure { err ->
                TelemetryLogBuffer.record("TV_LB", "HOME error: ${err.message}", isError = true)
                if (rawHomeVideos.isEmpty()) {
                    homeAdapter.setItems(
                        listOf(
                            TvActionCard(
                                ACT_REFRESH,
                                "⚠ Ошибка загрузки YouTube",
                                "${err.message ?: "Сетевая ошибка"} • Проверьте интернет / TunXBox VPN",
                                highlighted = true
                            )
                        ),
                        TvCardDiffCallback
                    )
                }
                if (userRefresh && !silent) {
                    act.toast("Не удалось обновить ленту: ${err.message}")
                }
            }

            val nowTs = System.currentTimeMillis()
            rowLastRefreshMs[ROW_HOME] = nowTs
            rowLastRefreshMs[ROW_SUBS] = nowTs
            rowLastRefreshMs[ROW_HISTORY] = nowTs
            rowLastRefreshMs[ROW_PLAYLISTS] = nowTs

            val subsRes = withContext(Dispatchers.IO) { client.fetchSubscriptionsFeed() }
            subsRes.onSuccess { page ->
                act.prefs.recordShownVideos(page.videos, "Подписки")
                rawSubsVideos = page.videos
                if (rawSubsVideos.isEmpty() && !loggedInAccount) {
                    subsAdapter.setItems(
                        listOf(
                            TvActionCard(
                                ACT_AUTH,
                                "🔑 Подписки недоступны в режиме гостя",
                                "Войдите в аккаунт YouTube, чтобы видеть подписки",
                                highlighted = false
                            )
                        ),
                        TvCardDiffCallback
                    )
                } else {
                    subsAdapter.setItems(rawSubsVideos, TvCardDiffCallback)
                }
            }.onFailure { err ->
                if (rawSubsVideos.isEmpty()) {
                    subsAdapter.setItems(
                        listOf(
                            TvActionCard(
                                ACT_AUTH,
                                "⚠ Ошибка подписок",
                                err.message ?: "Не удалось загрузить подписки",
                                highlighted = false
                            )
                        ),
                        TvCardDiffCallback
                    )
                }
            }

            val histRes = withContext(Dispatchers.IO) { client.fetchHistoryFeed() }
            histRes.onSuccess { page ->
                val list = mutableListOf<Any>(
                    TvActionCard(ACT_HISTORY, "🔍 Вся история и поиск", "Открыть полный список и поиск по истории (${page.videos.size}+)", highlighted = true),
                    TvActionCard(ACT_SHOWN_LOG, "📒 Журнал показов", "Все показанные ранее ролики + поиск (${act.prefs.getShownVideosCount()})")
                )
                list.addAll(page.videos)
                historyAdapter.setItems(list, TvCardDiffCallback)
            }

            val plRes = withContext(Dispatchers.IO) { client.fetchPlaylists() }
            plRes.onSuccess { page ->
                val list = mutableListOf<Any>(
                    TvActionCard(ACT_PLAYLISTS, "🔍 Поиск по плейлистам", "Открыть все плейлисты и поиск внутри них", highlighted = true)
                )
                list.addAll(page.playlists)
                playlistsAdapter.setItems(list, TvCardDiffCallback)
            }
        }
    }

    private fun handleAction(actionId: Long) {
        val act = host ?: return
        when (actionId) {
            ACT_SEARCH -> act.openCollection(TvCollectionFragment.Mode.SEARCH)
            ACT_HISTORY -> act.openCollection(TvCollectionFragment.Mode.HISTORY)
            ACT_SHOWN_LOG -> act.openCollection(TvCollectionFragment.Mode.SHOWN_LOG)
            ACT_PLAYLISTS -> act.openCollection(TvCollectionFragment.Mode.PLAYLISTS)
            ACT_TTS_TOGGLE -> {
                act.toggleLiveTtsSetting()
                refreshStaticRows()
            }
            ACT_REFRESH -> {
                act.toast("Обновляю ленты YouTube...")
                loadAllFeeds(userRefresh = true)
            }
            ACT_PHONE_MODE -> act.switchToPhoneMode()
            ACT_INSTALL_UPDATE -> ApkPushInstaller.triggerPendingUpdate(act)
            ACT_SETTINGS -> act.showTvSettingsDialog()
            ACT_TTS_VOICES -> act.showTvVoiceSettingsDialog()
            ACT_AUTH -> act.showTvAuthDialog(loggedInAccount)
            ACT_HELP -> act.showTextInfoDialog("Справка по управлению пультом", SystemDocs.helpText)
            ACT_ABOUT -> act.showTextInfoDialog(
                "О программе — TubePilot TV",
                SystemDocs.buildAboutText(act, act.prefs, act.webAiSummary())
            )
            ACT_EXIT_APP -> act.showExitAppDialog()
            ACT_TOGGLE_RAIL -> toggleLeftRailVisibility()
            ACT_PUSH_TV -> act.pushAccountToTvOneClick()
        }
    }
}
