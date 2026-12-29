package com.tubepilot.tv

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.leanback.app.BrowseSupportFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.FocusHighlight
import androidx.leanback.widget.HeaderItem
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
    private var rawHomeVideos: List<YouTubeFeedParser.NativeVideoItem> = emptyList()
    private var rawSubsVideos: List<YouTubeFeedParser.NativeVideoItem> = emptyList()
    private var homeContinuationToken: String? = null
    private var homeRefreshPendingOnReturn: Boolean = false
    var selectedVideoItem: YouTubeFeedParser.NativeVideoItem? = null
        private set
    var focusedLabelText: String = ""
        private set
    private var loggedInAccount: Boolean = false

    private val host: TvMainActivity? get() = activity as? TvMainActivity

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        headersState = HEADERS_ENABLED
        isHeadersTransitionOnBackEnabled = true
        brandColor = 0xFF0B1120.toInt()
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

        val rowPresenter = ListRowPresenter(FocusHighlight.ZOOM_FACTOR_NONE).apply {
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

        onItemViewSelectedListener = OnItemViewSelectedListener { _, item, _, _ ->
            selectedVideoItem = item as? YouTubeFeedParser.NativeVideoItem
            focusedLabelText = when (item) {
                is YouTubeFeedParser.NativeVideoItem -> item.title
                is YouTubeFeedParser.NativePlaylistItem -> item.title
                is TvActionCard -> item.title
                else -> ""
            }
        }

        onItemViewClickedListener = OnItemViewClickedListener { _, item, _, _ ->
            when (item) {
                is TvActionCard -> handleAction(item.id)
                is YouTubeFeedParser.NativeVideoItem -> act.showVideoOptionsDialog(item)
                is YouTubeFeedParser.NativePlaylistItem -> act.openPlaylist(item)
            }
        }

        refreshStaticRows()
        loadAllFeeds()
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
            if (homeRefreshPendingOnReturn && host?.prefs?.onDeviceRecommendationsEnabled == true) {
                homeRefreshPendingOnReturn = false
                loadAllFeeds(userRefresh = true, silent = true)
            }
            view?.post {
                if (isVisible && view?.findFocus() == null) {
                    view?.requestFocus()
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

    fun updateHeaderTitle() {
        val act = host ?: return
        val auth = if (loggedInAccount) "Вход OK" else "Гость"
        val tts = if (act.prefs.liveSubtitleTtsEnabled) " • 🗣 TTS ВКЛ" else ""
        title = "TubePilot TV (${BuildConfig.VERSION_NAME}) • $auth$tts"
    }

    fun refreshStaticRows() {
        val act = host ?: return
        val ttsOn = act.prefs.liveSubtitleTtsEnabled
        val pendingVer = ApkPushInstaller.getPendingVersionName(act)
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
            TvActionCard(ACT_SEARCH, "🔍 Поиск и Голос", "Поиск по YouTube (вкл. голосовой 🎤)"),
            TvActionCard(ACT_HISTORY, "🕒 История + поиск", "Вся история просмотра с мгновенным поиском"),
            TvActionCard(ACT_PLAYLISTS, "📂 Плейлисты + поиск", "Смотреть позже, Понравившиеся и все списки"),
            TvActionCard(
                ACT_TTS_TOGGLE,
                if (ttsOn) "🗣 Озвучка: ВКЛ" else "🗣 Озвучка: ВЫКЛ",
                "Русская TTS-озвучка субтитров во время видео",
                highlighted = ttsOn
            ),
            TvActionCard(ACT_REFRESH, "🔄 Обновить ленту", "Перезагрузить Главную, Подписки и Историю"),
            TvActionCard(ACT_PHONE_MODE, "📱 Режим смартфона", "Полный веб-браузер (ПК/Моб/Smart TV, вкладки, Split)")
        ))
        actionsAdapter.setItems(quickItems, TvCardDiffCallback)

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
            TvActionCard(ACT_AUTH, "🔑 Вход в YouTube", "Статус аккаунта, QR-вход cookies или ТВ-код"),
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

    fun applyHiddenFilters() {
        val act = host ?: return
        homeAdapter.setItems(rawHomeVideos.filterNot { act.prefs.isVideoHidden(it) }, TvCardDiffCallback)
        subsAdapter.setItems(rawSubsVideos.filterNot { act.prefs.isVideoHidden(it) }, TvCardDiffCallback)
    }

    fun markHomeRefreshPending() {
        homeRefreshPendingOnReturn = true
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
                    if (nextPage != null && nextPage.videos.count { it.videoId !in prevIds } >= 6) {
                        Result.success(
                            nextPage.copy(
                                videos = YouTubeInnerTubeClient.mergeFreshFeedVideos(rawHomeVideos, nextPage.videos, prevIds)
                            )
                        )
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
                rawHomeVideos = page.videos
                val visible = rawHomeVideos.filterNot { act.prefs.isVideoHidden(it) }
                homeAdapter.setItems(visible, TvCardDiffCallback)
                val newCount = visible.count { it.videoId !in prevIds }
                TelemetryLogBuffer.record("TV_LB", "Loaded HOME count=${page.videos.size} new=$newCount loggedIn=${page.loggedIn}")
                updateHeaderTitle()
                if (userRefresh && !silent) {
                    act.toast("Лента обновлена: ${visible.size} видео (новых: $newCount)")
                }
            }.onFailure { err ->
                TelemetryLogBuffer.record("TV_LB", "HOME error: ${err.message}", isError = true)
                if (userRefresh && !silent) {
                    act.toast("Не удалось обновить ленту: ${err.message}")
                }
            }

            val subsRes = withContext(Dispatchers.IO) { client.fetchSubscriptionsFeed() }
            subsRes.onSuccess { page ->
                rawSubsVideos = page.videos
                subsAdapter.setItems(rawSubsVideos.filterNot { act.prefs.isVideoHidden(it) }, TvCardDiffCallback)
            }

            val histRes = withContext(Dispatchers.IO) { client.fetchHistoryFeed() }
            histRes.onSuccess { page ->
                val list = mutableListOf<Any>(
                    TvActionCard(ACT_HISTORY, "🔍 Вся история и поиск", "Открыть полный список и поиск по истории (${page.videos.size}+)", highlighted = true)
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
        }
    }
}
