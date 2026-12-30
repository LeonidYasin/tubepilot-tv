package com.tubepilot.tv

import android.app.AlertDialog
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.HorizontalGridView
import androidx.leanback.widget.ItemBridgeAdapter
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pure Leanback TV Watch screen: isolated non-focusable video WebView driven by native SeekBar/buttons,
 * auto-unmute audio + `🔊 Звук` button, `✨ Суть`, `🗣 Озвучка`, and HorizontalGridView for Related videos.
 */
class TvWatchFragment : Fragment() {

    companion object {
        private const val ARG_VID = "vid"
        private const val ARG_TITLE = "title"
        private const val ARG_CHANNEL = "channel"
        private const val ARG_META = "meta"
        private const val ARG_DUR = "dur"
        private const val ARG_START = "start_sec"

        fun newInstance(item: YouTubeFeedParser.NativeVideoItem, startSec: Long = 0L): TvWatchFragment {
            return TvWatchFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_VID, item.videoId)
                    putString(ARG_TITLE, item.title)
                    putString(ARG_CHANNEL, item.channelName)
                    putString(ARG_META, item.metaText)
                    putString(ARG_DUR, item.durationText)
                    putLong(ARG_START, startSec)
                }
            }
        }
    }

    private lateinit var watchScroll: ScrollView
    private lateinit var playerBox: View
    private lateinit var watchWebView: WebView
    private lateinit var watchSurfaceView: SurfaceView
    private lateinit var seekFlash: TextView
    private lateinit var tvSubtitlesOverlay: TextView
    private lateinit var endScreenBox: View
    private lateinit var tvEndScreenHeader: TextView
    private lateinit var llEndScreenCards: LinearLayout
    private lateinit var btnEndPlayNext: Button
    private lateinit var btnEndReplay: Button
    private lateinit var btnEndClose: Button
    private lateinit var fsControlsSlot: FrameLayout
    private lateinit var windowedControlsSlot: FrameLayout
    private lateinit var controlsBar: View
    private lateinit var tvChapterBanner: TextView
    private lateinit var sbProgress: YouTubeSeekBar
    private lateinit var tvTime: TextView
    private lateinit var tvBufferInfo: TextView
    private lateinit var tvBufferSideInfo: TextView
    private lateinit var errorBanner: View
    private lateinit var tvErrorText: TextView
    private lateinit var btnErrSignIn: Button
    private lateinit var btnErrRetry: Button
    private lateinit var btnErrDismiss: Button
    private lateinit var bufferPill: View
    private lateinit var tvBufferPillText: TextView
    private lateinit var btnRewind: Button
    private lateinit var btnPlayPause: Button
    private lateinit var btnForward: Button
    private lateinit var btnEssence: Button
    private lateinit var btnTts: Button
    private lateinit var btnSound: Button
    private lateinit var btnSpeed: Button
    private lateinit var btnCaptions: Button
    private lateinit var btnQuality: Button
    private lateinit var btnWatchSettings: Button
    private lateinit var btnFullscreen: Button
    private lateinit var btnChapters: Button
    private lateinit var btnPlaylist: Button
    private lateinit var btnComments: Button
    private lateinit var btnDesc: Button
    private lateinit var btnBack: Button
    private lateinit var bottomArea: View
    private lateinit var tvTitle: TextView
    private lateinit var tvMeta: TextView
    private lateinit var btnLike: Button
    private lateinit var btnDislike: Button
    private lateinit var btnSubscribe: Button
    private lateinit var btnWatchLater: Button
    private lateinit var btnShareQuick: Button
    private lateinit var relatedRow: HorizontalGridView
    private lateinit var chaptersSection: View
    private lateinit var chaptersHolder: LinearLayout
    private lateinit var tvDescPreview: TextView
    private lateinit var btnFullDesc: Button
    private lateinit var btnAllComments: Button
    private var focusScrollListener: ViewTreeObserver.OnGlobalFocusChangeListener? = null
    private var isChannelSubscribed = false
    private var currentVideoRating = YouTubeInnerTubeClient.VideoRating.REMOVE

    var webPlayer: NativeWebVideoPlayer? = null
        private set
    var activeVideo: YouTubeFeedParser.NativeVideoItem? = null
        private set
    var activeCues: List<SubtitleCueMatcher.CueSegment> = emptyList()
        private set
    var activeChannelId: String = ""
        private set
    var descriptionText: String = "Загрузка описания..."
        private set
    var activeChaptersList: List<YouTubeFeedParser.VideoChapterMarker> = emptyList()
        private set
    private var activeHeatmapPoints: List<YouTubeFeedParser.HeatmapPoint> = emptyList()
    private var relatedVideosList: List<YouTubeFeedParser.NativeVideoItem> = emptyList()
    private var endScreenVideosList: List<YouTubeFeedParser.NativeVideoItem> = emptyList()
    private var endScreenShownVideos: List<YouTubeFeedParser.NativeVideoItem> = emptyList()
    private var commentsContinuation: String? = null
    private var lastHighlightedChapterIdx: Int = -1
    private var loadedComments = mutableListOf<YouTubeFeedParser.NativeCommentItem>()
    private var exoPlayer: ExoPlayer? = null
    private var exoStreams: YouTubeStreamResolver.ResolvedYouTubeStreams? = null
    private var exoActiveVariant: YouTubeStreamResolver.VideoVariant? = null
    private var exoVideoWidth: Int = 0
    private var exoVideoHeight: Int = 0
    private var exoLoadJob: Job? = null
    private var exoPollJob: Job? = null
    private var exoFallbackTriggered: Boolean = false
    private var exoLastBufPosMs: Long = 0L
    private var exoLastBufCheckAtMs: Long = 0L
    private var exoLastSpeedKbps: Long = 0L

    private var metaJob: Job? = null
    private var captionCueJob: Job? = null
    private var endCountdownJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var captionOverlayCues: List<SubtitleCueMatcher.CueSegment> = emptyList()
    private var captionOverlayLang: String = ""
    var sleepTimerEndOfVideo: Boolean = false
        private set
    var sleepTimerRemainingMin: Int = 0
        private set
    private var sleepTimerDeadlineMs: Long = 0L
    var serverCaptionCatalog: YouTubeTranscriptClient.CaptionCatalog? = null
        private set
    private var serverCaptionVideoId: String = ""
    private var subBgDrawable: android.graphics.drawable.GradientDrawable? = null
    private var lastSubVisible: Boolean = false
    private var lastSubText: String = ""
    private var lastSubStyleSig: String = ""
    private lateinit var relatedAdapter: ArrayObjectAdapter

    private val host: TvMainActivity? get() = activity as? TvMainActivity

    fun serverCaptionCatalogFor(videoId: String): YouTubeTranscriptClient.CaptionCatalog? =
        serverCaptionCatalog?.takeIf { videoId.isNotBlank() && serverCaptionVideoId == videoId }

    fun updateServerCaptionCatalog(cat: YouTubeTranscriptClient.CaptionCatalog?, vid: String = activeVideo?.videoId.orEmpty()) {
        if (cat != null && (vid.isBlank() || vid == activeVideo?.videoId)) {
            serverCaptionCatalog = cat
            serverCaptionVideoId = vid
        }
    }

    fun onBackgroundTranscriptLoaded(tr: YouTubeTranscriptClient.TranscriptResult) {
        if (!isAdded || !tr.ok || activeVideo?.videoId != tr.videoId) return
        updateServerCaptionCatalog(tr.catalog, tr.videoId)
        if (activeCues.isEmpty() && tr.cues.isNotEmpty()) {
            activeCues = tr.cues
        }
        if (webPlayer?.captionsEnabled == true && captionOverlayCues.isEmpty() && tr.cues.isNotEmpty()) {
            captionOverlayCues = SubtitleCueMatcher.buildDisplayCues(tr.cues)
            captionOverlayLang = tr.language.ifBlank { captionOverlayLang }
            webPlayer?.setPreferNativeOverlayCaptions(captionOverlayCues.isNotEmpty())
            syncSubtitleOverlay(webPlayer?.currentPositionMs ?: 0L)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_tv_watch, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val act = host ?: return

        watchScroll = view.findViewById(R.id.tvWatchScroll)
        playerBox = view.findViewById(R.id.tvWatchPlayerBox)
        watchWebView = view.findViewById(R.id.tvWatchWebView)
        watchSurfaceView = view.findViewById(R.id.tvWatchSurfaceView)
        seekFlash = view.findViewById(R.id.tvWatchSeekFlash)
        tvSubtitlesOverlay = view.findViewById(R.id.tvWatchSubtitles)
        endScreenBox = view.findViewById(R.id.tvWatchEndScreen)
        tvEndScreenHeader = view.findViewById(R.id.tvEndScreenHeader)
        llEndScreenCards = view.findViewById(R.id.llEndScreenCards)
        btnEndPlayNext = view.findViewById(R.id.btnEndPlayNext)
        btnEndReplay = view.findViewById(R.id.btnEndReplay)
        btnEndClose = view.findViewById(R.id.btnEndClose)
        fsControlsSlot = view.findViewById(R.id.tvWatchFsControlsSlot)
        windowedControlsSlot = view.findViewById(R.id.tvWatchWindowedControlsSlot)
        controlsBar = view.findViewById(R.id.tvWatchControlsBar)
        tvChapterBanner = view.findViewById(R.id.tvTvChapterBanner)
        sbProgress = view.findViewById(R.id.sbTvProgress)
        tvTime = view.findViewById(R.id.tvTvTime)
        tvBufferInfo = view.findViewById(R.id.tvTvBufferInfo)
        tvBufferSideInfo = view.findViewById(R.id.tvWatchBufferSideInfo)
        errorBanner = view.findViewById(R.id.tvWatchErrorBanner)
        tvErrorText = view.findViewById(R.id.tvWatchErrorText)
        btnErrSignIn = view.findViewById(R.id.btnWatchErrSignIn)
        btnErrRetry = view.findViewById(R.id.btnWatchErrRetry)
        btnErrDismiss = view.findViewById(R.id.btnWatchErrDismiss)
        btnErrSignIn.setOnClickListener { act.showTvAuthDialog(false) }
        btnErrRetry.setOnClickListener { activeVideo?.let { openVideo(it, (webPlayer?.currentPositionMs ?: 0L) / 1000L) } }
        btnErrDismiss.setOnClickListener { errorBanner.visibility = View.GONE }
        bufferPill = view.findViewById(R.id.tvWatchBufferPill)
        tvBufferPillText = view.findViewById(R.id.tvWatchBufferText)
        btnRewind = view.findViewById(R.id.btnTvRewind)
        btnPlayPause = view.findViewById(R.id.btnTvPlayPause)
        btnForward = view.findViewById(R.id.btnTvForward)
        btnEssence = view.findViewById(R.id.btnTvEssence)
        btnTts = view.findViewById(R.id.btnTvTts)
        btnSound = view.findViewById(R.id.btnTvSound)
        btnSpeed = view.findViewById(R.id.btnTvSpeed)
        btnCaptions = view.findViewById(R.id.btnTvCaptions)
        btnQuality = view.findViewById(R.id.btnTvQuality)
        btnWatchSettings = view.findViewById(R.id.btnTvWatchSettings)
        btnFullscreen = view.findViewById(R.id.btnTvFullscreen)
        btnChapters = view.findViewById(R.id.btnTvChapters)
        btnPlaylist = view.findViewById(R.id.btnTvPlaylist)
        btnComments = view.findViewById(R.id.btnTvComments)
        btnDesc = view.findViewById(R.id.btnTvDesc)
        btnBack = view.findViewById(R.id.btnTvBack)
        bottomArea = view.findViewById(R.id.tvWatchBottomArea)
        tvTitle = view.findViewById(R.id.tvWatchTitle)
        tvMeta = view.findViewById(R.id.tvWatchMeta)
        btnLike = view.findViewById(R.id.btnTvLike)
        btnDislike = view.findViewById(R.id.btnTvDislike)
        btnSubscribe = view.findViewById(R.id.btnTvSubscribe)
        btnWatchLater = view.findViewById(R.id.btnTvWatchLater)
        btnShareQuick = view.findViewById(R.id.btnTvShareQuick)
        relatedRow = view.findViewById(R.id.tvWatchRelatedRow)
        chaptersSection = view.findViewById(R.id.tvWatchChaptersSection)
        chaptersHolder = view.findViewById(R.id.tvWatchChaptersHolder)
        tvDescPreview = view.findViewById(R.id.tvWatchDescPreview)
        btnFullDesc = view.findViewById(R.id.btnWatchFullDesc)
        btnAllComments = view.findViewById(R.id.btnWatchAllComments)

        webPlayer = NativeWebVideoPlayer(
            webView = watchWebView,
            controlsBar = controlsBar,
            btnPlayPause = btnPlayPause,
            btnRewind = btnRewind,
            btnForward = btnForward,
            seekBar = sbProgress,
            tvTime = tvTime,
            tvSeekFlash = seekFlash,
            btnSpeed = btnSpeed,
            btnQuality = btnQuality,
            btnFullscreen = btnFullscreen,
            isTvDevice = true,
            onStateTelemetry = { vid, posMs, durMs, _, _ ->
                act.prefs.saveVideoProgress(vid, posMs, durMs)
                updateTimelineMarkersUi(posMs, durMs)
                syncSubtitleOverlay(posMs)
            },
            onFullscreenToggleRequested = { full -> applyFullscreenLayout(full) },
            onRequestQualityPicker = { variants, current, onPick ->
                act.showQualityDialog(variants, current, onPick)
            },
            onPlaybackEnded = {
                if (sleepTimerEndOfVideo) {
                    setSleepTimer(0)
                    act.toast("⏱ Автовыключение: конец видео")
                } else {
                    val endedVid = activeVideo?.videoId.orEmpty()
                    val playerRef = webPlayer
                    if (playerRef != null && endedVid.isNotBlank()) {
                        playerRef.extractEndScreenVideos { domCards ->
                            if (!isAdded || activeVideo?.videoId != endedVid) return@extractEndScreenVideos
                            if (domCards.isNotEmpty()) {
                                endScreenVideosList = domCards
                            }
                            showEndScreen(autoPlayEnabled = act.prefs.watchAutoplayNext)
                        }
                    } else {
                        showEndScreen(autoPlayEnabled = act.prefs.watchAutoplayNext)
                    }
                }
            },
            btnSound = btnSound,
            btnCaptions = btnCaptions,
            isOverlayBlocking = { ::endScreenBox.isInitialized && endScreenBox.visibility == View.VISIBLE },
            isFullscreenUiActive = { ::bottomArea.isInitialized && bottomArea.visibility != View.VISIBLE },
            onPlaybackActive = { vid ->
                act.prefs.recordWatchedVideo(vid)
                act.markBrowseHomeStale()
                if (::errorBanner.isInitialized && errorBanner.visibility == View.VISIBLE) {
                    errorBanner.visibility = View.GONE
                }
                if (activeVideo?.videoId == vid && ::endScreenBox.isInitialized && endScreenBox.visibility == View.VISIBLE) {
                    hideEndScreen(focusPlayPause = false)
                }
            },
            tvBufferInfo = tvBufferInfo,
            bufferPill = bufferPill,
            tvBufferPillText = tvBufferPillText,
            preloadSecondsProvider = { act.prefs.bufferPreloadSeconds },
            tvBufferSideInfo = tvBufferSideInfo,
            bufferInfoModeProvider = { act.prefs.bufferInfoPosition },
            onScrubPosition = { posMs, durMs -> updateTimelineMarkersUi(posMs, durMs) },
            onPlayerErrorDetected = { status, reason, isLoginBotCheck ->
                if (isAdded && ::errorBanner.isInitialized) {
                    val hint = if (isLoginBotCheck) {
                        "\n\nВ гостевом режиме (или через этот VPN-IP) YouTube требует вход в аккаунт или смену IP в TunXBox."
                    } else ""
                    tvErrorText.text = "⚠ YouTube ($status): $reason$hint"
                    btnErrSignIn.visibility = if (isLoginBotCheck) View.VISIBLE else View.GONE
                    errorBanner.visibility = View.VISIBLE
                    if (isLoginBotCheck) btnErrSignIn.post { btnErrSignIn.requestFocus() }
                }
            }
        )
        btnCaptions.setOnLongClickListener {
            val wp = webPlayer ?: return@setOnLongClickListener false
            act.showCaptionPickerFromPlayer(wp)
            true
        }
        webPlayer?.setOnCaptionsChangedListener { enabled, langCode ->
            onCaptionsToggledOrLanguageChanged(enabled, langCode)
        }
        sbProgress.setOnFocusChangeListener { _, _ ->
            updateTimelineMarkersUi(webPlayer?.currentPositionMs ?: 0L, webPlayer?.currentDurationMs ?: 0L)
        }
        btnEndPlayNext.setOnClickListener {
            endCountdownJob?.cancel()
            val next = endScreenShownVideos.firstOrNull() ?: relatedVideosList.firstOrNull()
            hideEndScreen(focusPlayPause = next == null)
            next?.let { openVideo(it) }
        }
        btnEndReplay.setOnClickListener {
            hideEndScreen(focusPlayPause = true)
            webPlayer?.seekToMs(0L)
        }
        btnEndClose.setOnClickListener { hideEndScreen(focusPlayPause = true) }

        val selector = ClassPresenterSelector()
            .addClassPresenter(
                YouTubeFeedParser.NativeVideoItem::class.java,
                TvVideoCardPresenter(
                    thumbLoader = act.thumbLoader,
                    onCardClicked = { item -> openVideo(item) },
                    onEssenceClicked = { item -> act.summarizeVideo(item, preset = "tldr") },
                    onCardLongClicked = { item -> act.summarizeVideo(item, preset = "tldr") },
                    showTopEssenceStrip = false,
                    progressProvider = { id -> act.prefs.getVideoProgressPercent(id) }
                )
            )
        relatedAdapter = ArrayObjectAdapter(selector)
        val bridge = ItemBridgeAdapter(relatedAdapter)
        relatedRow.adapter = bridge

        syncTtsButtonUi()
        btnEssence.setOnClickListener { activeVideo?.let { act.summarizeVideo(it, preset = "tldr") } }
        btnTts.setOnClickListener {
            act.toggleOrConfigureLiveTts(activeVideo, activeCues)
            syncTtsButtonUi()
        }
        btnWatchSettings.setOnClickListener {
            webPlayer?.showControlsAndScheduleHide()
            act.showWatchVideoSettingsDialog(this)
        }
        btnPlaylist.setOnClickListener {
            webPlayer?.showControlsAndScheduleHide()
            activeVideo?.let { act.showAddToPlaylistDialog(it) }
        }
        btnChapters.setOnClickListener {
            val wp = webPlayer ?: return@setOnClickListener
            if (wp.isFullscreen) {
                act.showChaptersPicker(this, wp)
            } else if (chaptersSection.visibility == View.VISIBLE && chaptersHolder.childCount > 0) {
                val offsetPx = (24 * resources.displayMetrics.density).toInt()
                watchScroll.smoothScrollTo(0, (chaptersSection.top - offsetPx).coerceAtLeast(0))
                val targetCard = chaptersHolder.getChildAt(lastHighlightedChapterIdx.coerceAtLeast(0))
                    ?: chaptersHolder.getChildAt(0)
                targetCard?.post { targetCard.requestFocus() }
            } else {
                act.showChaptersPicker(this, wp)
            }
        }
        btnComments.setOnClickListener { showCommentsDialog() }
        btnDesc.setOnClickListener { act.showTextInfoDialog("Описание ролика", descriptionText) }
        btnFullDesc.setOnClickListener { act.showTextInfoDialog("Описание ролика", descriptionText) }
        btnAllComments.setOnClickListener { showCommentsDialog() }
        btnLike.setOnClickListener {
            val vid = activeVideo?.videoId ?: return@setOnClickListener
            val target = if (currentVideoRating == YouTubeInnerTubeClient.VideoRating.LIKE) {
                YouTubeInnerTubeClient.VideoRating.REMOVE
            } else {
                YouTubeInnerTubeClient.VideoRating.LIKE
            }
            viewLifecycleOwner.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) { act.innerTubeClient.rateVideo(vid, target) }
                res.onSuccess {
                    currentVideoRating = target
                    btnLike.text = if (target == YouTubeInnerTubeClient.VideoRating.LIKE) "👍 Нравится ✓" else "👍 Нравится"
                    btnDislike.text = "👎 Не нравится"
                    act.toast(if (target == YouTubeInnerTubeClient.VideoRating.LIKE) "👍 Добавлено в Понравившиеся" else "Оценка снята")
                }.onFailure { err ->
                    act.toast("Не удалось оценить: ${err.message}")
                }
            }
        }
        btnDislike.setOnClickListener {
            val vid = activeVideo?.videoId ?: return@setOnClickListener
            val target = if (currentVideoRating == YouTubeInnerTubeClient.VideoRating.DISLIKE) {
                YouTubeInnerTubeClient.VideoRating.REMOVE
            } else {
                YouTubeInnerTubeClient.VideoRating.DISLIKE
            }
            viewLifecycleOwner.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) { act.innerTubeClient.rateVideo(vid, target) }
                res.onSuccess {
                    currentVideoRating = target
                    btnDislike.text = if (target == YouTubeInnerTubeClient.VideoRating.DISLIKE) "👎 Не нравится ✓" else "👎 Не нравится"
                    btnLike.text = "👍 Нравится"
                    act.toast(if (target == YouTubeInnerTubeClient.VideoRating.DISLIKE) "👎 Отправлено в YouTube: Не нравится" else "Оценка снята")
                }.onFailure { err ->
                    act.toast("Не удалось поставить дизлайк: ${err.message}")
                }
            }
        }
        btnWatchLater.setOnClickListener {
            val vid = activeVideo?.videoId ?: return@setOnClickListener
            viewLifecycleOwner.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) { act.innerTubeClient.addVideoToPlaylist("WL", vid) }
                res.onSuccess {
                    btnWatchLater.text = "🕒 В очереди ✓"
                    act.toast("🕒 Сохранено в «Смотреть позже»")
                }.onFailure { err ->
                    act.toast("Не удалось добавить: ${err.message}")
                }
            }
        }
        btnSubscribe.setOnClickListener {
            val cid = activeChannelId
            if (cid.isBlank()) {
                act.toast("ID канала ещё загружается")
                return@setOnClickListener
            }
            val nextSub = !isChannelSubscribed
            viewLifecycleOwner.lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) { act.innerTubeClient.subscribeChannel(cid, nextSub) }
                res.onSuccess {
                    isChannelSubscribed = nextSub
                    btnSubscribe.text = if (nextSub) "🔔 Вы подписаны ✓" else "🔔 Подписаться"
                    act.toast(if (nextSub) "🔔 Вы подписались на канал" else "Подписка отменена")
                }.onFailure { err ->
                    act.toast("Ошибка подписки: ${err.message}")
                }
            }
        }
        btnShareQuick.setOnClickListener { act.switchToPhoneMode() }

        focusScrollListener = ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
            if (!isAdded || newFocus == null || webPlayer?.isFullscreen == true) return@OnGlobalFocusChangeListener
            if (isDescendantOf(newFocus, controlsBar)) {
                watchScroll.post {
                    if (isAdded && webPlayer?.isFullscreen != true) {
                        watchScroll.smoothScrollTo(0, 0)
                    }
                }
            }
        }.also { listener ->
            watchScroll.viewTreeObserver.addOnGlobalFocusChangeListener(listener)
        }
        btnBack.text = "◀ ${act.returnDestinationLabel()}"
        btnBack.setOnClickListener {
            if (webPlayer?.isFullscreen == true) {
                webPlayer?.setFullscreen(false)
                act.toast("◫ Обычный режим • Ещё раз — ${act.returnDestinationLabel().lowercase()}")
            } else {
                act.exitWatchToPrevious()
            }
        }

        val initialItem = YouTubeFeedParser.NativeVideoItem(
            videoId = arguments?.getString(ARG_VID).orEmpty(),
            title = arguments?.getString(ARG_TITLE).orEmpty(),
            channelName = arguments?.getString(ARG_CHANNEL).orEmpty(),
            metaText = arguments?.getString(ARG_META).orEmpty(),
            durationText = arguments?.getString(ARG_DUR).orEmpty(),
            thumbnailUrl = "https://i.ytimg.com/vi/${arguments?.getString(ARG_VID).orEmpty()}/hqdefault.jpg",
            isLive = false
        )
        openVideo(initialItem, arguments?.getLong(ARG_START, 0L) ?: 0L)
    }

    fun openVideo(item: YouTubeFeedParser.NativeVideoItem, startSec: Long = 0L) {
        val act = host ?: return
        hideEndScreen()
        if (::errorBanner.isInitialized) errorBanner.visibility = View.GONE
        activeVideo = item
        activeCues = emptyList()
        captionOverlayCues = emptyList()
        captionOverlayLang = ""
        if (::tvSubtitlesOverlay.isInitialized) tvSubtitlesOverlay.visibility = View.GONE
        activeChannelId = ""
        serverCaptionCatalog = null
        serverCaptionVideoId = ""
        isChannelSubscribed = false
        activeChaptersList = emptyList()
        if (::btnChapters.isInitialized) btnChapters.visibility = View.GONE
        activeHeatmapPoints = emptyList()
        relatedVideosList = emptyList()
        endScreenVideosList = emptyList()
        endScreenShownVideos = emptyList()
        commentsContinuation = null
        loadedComments.clear()
        sbProgress.setTimelineData(emptyList(), emptyList(), 0L, 0L, false)
        tvChapterBanner.visibility = View.GONE
        chaptersSection.visibility = View.GONE
        chaptersHolder.removeAllViews()
        updateActionRowDownTarget(hasChapters = false)
        descriptionText = "Загрузка описания..."
        tvDescPreview.text = descriptionText
        currentVideoRating = YouTubeInnerTubeClient.VideoRating.REMOVE
        btnLike.text = "👍 Нравится"
        btnDislike.text = "👎 Не нравится"
        btnSubscribe.text = "🔔 Подписаться"
        btnWatchLater.text = "🕒 Посмотреть позже"
        tvTitle.text = item.title
        tvMeta.text = listOf(item.channelName, item.metaText).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "Похожие видео" }
        relatedAdapter.setItems(emptyList<Any>(), TvCardDiffCallback)
        webPlayer?.setFullscreen(false) ?: applyFullscreenLayout(false)
        watchScroll.scrollTo(0, 0)

        webPlayer?.apply {
            setSubtitleStyle(act.prefs.getSubtitleStyleSpec())
            setVoiceBoost(act.prefs.voiceBoostEnabled)
            setStableVolume(act.prefs.stableVolumeEnabled)
            setAutonavEnabled(act.prefs.watchAutoplayNext)
            if (act.prefs.nativePlayerEnabled) {
                prepareExternalVideo(item.videoId, startSec)
            } else {
                stopMedia3Playback()
                loadVideo(item.videoId, startSec)
            }
        }
        if (act.prefs.nativePlayerEnabled) {
            startMedia3Playback(item, startSec)
        }
        act.scheduleWatchTranscriptPrefetch(item)
        btnPlayPause.post { btnPlayPause.requestFocus() }

        metaJob?.cancel()
        metaJob = viewLifecycleOwner.lifecycleScope.launch {
            val j1 = launch(Dispatchers.IO) {
                act.innerTubeClient.fetchWatchNext(item.videoId).onSuccess { meta ->
                    withContext(Dispatchers.Main) {
                        if (activeVideo?.videoId != item.videoId) return@withContext
                        if (meta.title.isNotBlank()) tvTitle.text = meta.title
                        val combined = listOf(meta.channelName, meta.metaText).filter { it.isNotBlank() }.joinToString(" • ")
                        if (combined.isNotBlank()) tvMeta.text = combined
                        activeChannelId = meta.channelId
                        descriptionText = meta.description.ifBlank { "Описание отсутствует" }
                        tvDescPreview.text = descriptionText
                        commentsContinuation = meta.commentsContinuation
                        relatedVideosList = meta.relatedVideos
                        act.prefs.recordShownVideos(meta.relatedVideos, "Похожие")
                        activeChaptersList = meta.chapters
                        activeHeatmapPoints = meta.heatmap
                        populateChapterChips(activeChaptersList)
                        updateTimelineMarkersUi(
                            webPlayer?.currentPositionMs ?: 0L,
                            webPlayer?.currentDurationMs ?: 0L
                        )
                        relatedAdapter.setItems(meta.relatedVideos, TvCardDiffCallback)
                        if (act.prefs.autoPrefetchTranscript) {
                            act.scheduleRecommendationsTranscriptPrefetch(meta.relatedVideos.take(6))
                        }
                    }
                }
            }
            val jEndScreen = launch(Dispatchers.IO) {
                act.innerTubeClient.fetchEndScreenVideos(item.videoId).onSuccess { esItems ->
                    if (esItems.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            if (activeVideo?.videoId == item.videoId && endScreenVideosList.isEmpty()) {
                                endScreenVideosList = esItems
                            }
                        }
                    }
                }
            }
            val j2 = launch(Dispatchers.IO) {
                if (!act.prefs.liveSubtitleTtsEnabled && webPlayer?.captionsEnabled != true) return@launch
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                val cached = act.getCachedTranscript(item.videoId)
                val tr = cached ?: run {
                    val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
                    YouTubeTranscriptClient.fetchTranscript(
                        httpClient = act.streamHttpClient,
                        innerTubeClient = act.innerTubeClient,
                        cookieProvider = { cookies },
                        videoId = item.videoId,
                        fallbackTitle = item.title,
                        preferredLang = act.prefs.liveTtsTargetLang,
                        includeTimestamps = act.prefs.includeTimestamps,
                        translateToTarget = true
                    ).also { act.cacheTranscript(it) }
                }
                if (tr.ok) {
                    withContext(Dispatchers.Main) {
                        if (activeVideo?.videoId == item.videoId) {
                            updateServerCaptionCatalog(tr.catalog, item.videoId)
                            activeCues = tr.cues
                            if (captionOverlayCues.isEmpty()) {
                                captionOverlayCues = SubtitleCueMatcher.buildDisplayCues(tr.cues)
                                captionOverlayLang = tr.language.ifBlank { act.prefs.liveTtsTargetLang }
                            }
                            webPlayer?.setPreferNativeOverlayCaptions(captionOverlayCues.isNotEmpty())
                            syncSubtitleOverlay(webPlayer?.currentPositionMs ?: 0L)
                        }
                    }
                } else if (tr.catalog.tracks.isNotEmpty() || tr.catalog.translationLanguages.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        if (activeVideo?.videoId == item.videoId) updateServerCaptionCatalog(tr.catalog, item.videoId)
                    }
                }
            }
            j1.join()
            jEndScreen.join()
            j2.join()
        }
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        return webPlayer?.handleKeyWhenPlayerBarFocused(event) == true
    }

    fun evalPlayerJs(js: String, onResult: (String) -> Unit): Boolean {
        val wp = webPlayer ?: return false
        wp.evalJs(js, onResult)
        return true
    }

    fun handleBack(): Boolean {
        if (::endScreenBox.isInitialized && endScreenBox.visibility == View.VISIBLE) {
            hideEndScreen()
            return true
        }
        if (webPlayer?.isFullscreen == true) {
            webPlayer?.setFullscreen(false)
            host?.let { act ->
                act.toast("◫ Обычный режим • BACK ещё раз — ${act.returnDestinationLabel().lowercase()}")
            }
            return true
        }
        return false
    }

    private fun onCaptionsToggledOrLanguageChanged(enabled: Boolean, langCode: String) {
        val act = host ?: return
        val vid = activeVideo ?: return
        if (!enabled) {
            if (::tvSubtitlesOverlay.isInitialized) tvSubtitlesOverlay.visibility = View.GONE
            return
        }
        val targetLang = langCode.ifBlank { act.prefs.liveTtsTargetLang }.lowercase()
        if (targetLang == act.prefs.liveTtsTargetLang.lowercase() && activeCues.isNotEmpty()) {
            captionOverlayCues = SubtitleCueMatcher.buildDisplayCues(activeCues)
            captionOverlayLang = targetLang
            webPlayer?.setPreferNativeOverlayCaptions(captionOverlayCues.isNotEmpty())
            syncSubtitleOverlay(webPlayer?.currentPositionMs ?: 0L)
            return
        }
        if (targetLang == captionOverlayLang && captionOverlayCues.isNotEmpty()) {
            webPlayer?.setPreferNativeOverlayCaptions(true)
            syncSubtitleOverlay(webPlayer?.currentPositionMs ?: 0L)
            return
        }
        captionCueJob?.cancel()
        captionCueJob = viewLifecycleOwner.lifecycleScope.launch {
            val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
            val tr = withContext(Dispatchers.IO) {
                YouTubeTranscriptClient.fetchTranscript(
                    httpClient = act.streamHttpClient,
                    innerTubeClient = act.innerTubeClient,
                    cookieProvider = { cookies },
                    videoId = vid.videoId,
                    fallbackTitle = vid.title,
                    preferredLang = targetLang,
                    includeTimestamps = true,
                    translateToTarget = true
                )
            }
            if (activeVideo?.videoId == vid.videoId) {
                updateServerCaptionCatalog(tr.catalog)
                if (tr.ok && tr.cues.isNotEmpty()) {
                    captionOverlayCues = SubtitleCueMatcher.buildDisplayCues(tr.cues)
                    captionOverlayLang = targetLang
                    webPlayer?.setPreferNativeOverlayCaptions(captionOverlayCues.isNotEmpty())
                    syncSubtitleOverlay(webPlayer?.currentPositionMs ?: 0L)
                } else {
                    act.toast("💬 Субтитры ($targetLang): ${tr.error.ifBlank { "дорожка недоступна на сервере" }}")
                }
            }
        }
    }

    fun refreshSubtitleAppearance() {
        lastSubStyleSig = ""
        lastSubText = ""
        syncSubtitleOverlay(webPlayer?.currentPositionMs ?: 0L)
    }

    fun applyRecoveredSttCues(
        recovered: List<SubtitleCueMatcher.CueSegment>,
        langCode: String = host?.prefs?.liveTtsTargetLang ?: "ru"
    ) {
        val vid = activeVideo?.videoId.orEmpty()
        if (!isAdded || vid.isBlank() || recovered.isEmpty()) return
        activeCues = CloudSttClient.mergeRecoveredCues(activeCues, recovered)
        captionOverlayCues = SubtitleCueMatcher.buildDisplayCues(activeCues)
        if (captionOverlayLang.isBlank()) captionOverlayLang = langCode
        lastSubText = ""
        webPlayer?.setCaptionsEnabled(true, captionOverlayLang)
        webPlayer?.setPreferNativeOverlayCaptions(captionOverlayCues.isNotEmpty())
        syncSubtitleOverlay(webPlayer?.currentPositionMs ?: 0L)
    }

    private fun syncSubtitleOverlay(posMs: Long) {
        if (!::tvSubtitlesOverlay.isInitialized) return
        val player = webPlayer ?: return
        if (!player.shouldShowNativeSubtitleFallback() || endScreenBox.visibility == View.VISIBLE) {
            if (lastSubVisible) {
                lastSubVisible = false
                tvSubtitlesOverlay.visibility = View.GONE
            }
            return
        }
        val cues = if (captionOverlayCues.isNotEmpty()) captionOverlayCues else activeCues
        val idx = SubtitleCueMatcher.findActiveCueIndex(cues, posMs)
        if (idx < 0) {
            if (lastSubVisible) {
                lastSubVisible = false
                tvSubtitlesOverlay.visibility = View.GONE
            }
            return
        }
        val cueText = cues[idx].text
        val style = player.subtitleStyle
        val isFs = player.isFullscreen
        val ctrlVis = (controlsBar.visibility == View.VISIBLE)
        val boxW = if (::playerBox.isInitialized && playerBox.width > 0) playerBox.width else resources.displayMetrics.widthPixels
        val styleSig = "${style.position}|${style.scalePercent}|${style.textColorKey}|${style.fontKey}|${style.bgKey}|$isFs|$ctrlVis|$boxW"

        if (styleSig != lastSubStyleSig) {
            lastSubStyleSig = styleSig
            val dm = resources.displayMetrics
            val baseSp = 15.0f * (style.scalePercent / 100f)
            tvSubtitlesOverlay.textSize = baseSp.coerceIn(13f, 28f)
            tvSubtitlesOverlay.setTextColor(NativeWebVideoPlayer.resolveCaptionTextColorInt(style.textColorKey))
            tvSubtitlesOverlay.typeface = when (style.fontKey) {
                "condensed" -> android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL)
                "serif" -> android.graphics.Typeface.SERIF
                "mono" -> android.graphics.Typeface.MONOSPACE
                else -> android.graphics.Typeface.SANS_SERIF
            }
            val bgColor = NativeWebVideoPlayer.resolveCaptionBgColorInt(style.bgKey)
            val gd = subBgDrawable ?: android.graphics.drawable.GradientDrawable().also {
                it.cornerRadius = 6f * dm.density
                subBgDrawable = it
            }
            gd.setColor(bgColor)
            if (tvSubtitlesOverlay.background !== gd) {
                tvSubtitlesOverlay.background = gd
            }
            val padH = (12 * dm.density).toInt()
            val padV = if (style.bgKey == "shadow") (2 * dm.density).toInt() else (4 * dm.density).toInt()
            tvSubtitlesOverlay.setPadding(padH, padV, padH, padV)
            val maxSubW = if (isFs) (boxW * 0.82f).toInt() else (boxW * 0.65f).toInt()
            tvSubtitlesOverlay.maxWidth = maxSubW.coerceAtLeast((240 * dm.density).toInt())
            tvSubtitlesOverlay.maxLines = 3
            if (style.bgKey == "shadow") {
                tvSubtitlesOverlay.setShadowLayer(4.5f * dm.density, 0f, 1.5f * dm.density, 0xFF000000.toInt())
            } else {
                tvSubtitlesOverlay.setShadowLayer(2.0f * dm.density, 0f, 1.0f * dm.density, 0xCC000000.toInt())
            }

            val lp = tvSubtitlesOverlay.layoutParams as? FrameLayout.LayoutParams
            if (lp != null) {
                val wantGravity = if (style.position == "top") {
                    android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL
                } else {
                    android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL
                }
                val wantTopPx = if (style.position == "top") (8 * dm.density).toInt() else 0
                val wantBotDp = when (style.position) {
                    "top" -> 0
                    "low_mid" -> if (isFs && ctrlVis) 108 else 24
                    else -> if (isFs && ctrlVis) 92 else 1
                }
                val wantBotPx = (wantBotDp * dm.density).toInt()
                if (lp.gravity != wantGravity || lp.topMargin != wantTopPx || lp.bottomMargin != wantBotPx) {
                    lp.gravity = wantGravity
                    lp.topMargin = wantTopPx
                    lp.bottomMargin = wantBotPx
                    tvSubtitlesOverlay.layoutParams = lp
                }
            }
        }
        if (cueText != lastSubText) {
            lastSubText = cueText
            tvSubtitlesOverlay.text = cueText
        }
        if (!lastSubVisible) {
            lastSubVisible = true
            tvSubtitlesOverlay.visibility = View.VISIBLE
        }
    }

    fun sleepTimerSummary(): String {
        return when {
            sleepTimerEndOfVideo -> "По окончании видео"
            sleepTimerRemainingMin > 0 -> "Через $sleepTimerRemainingMin мин"
            else -> "Выкл"
        }
    }

    /**
     * Official PC YouTube Sleep Timer (`0` = Off, `-1` = End of video, `>0` = minutes).
     */
    fun setSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        sleepTimerEndOfVideo = false
        sleepTimerRemainingMin = 0
        sleepTimerDeadlineMs = 0L
        if (minutes == 0) return
        if (minutes < 0) {
            sleepTimerEndOfVideo = true
            return
        }
        val totalMs = minutes * 60_000L
        sleepTimerDeadlineMs = System.currentTimeMillis() + totalMs
        sleepTimerRemainingMin = minutes
        sleepTimerJob = viewLifecycleOwner.lifecycleScope.launch {
            while (true) {
                val leftMs = sleepTimerDeadlineMs - System.currentTimeMillis()
                if (leftMs <= 0L) {
                    sleepTimerRemainingMin = 0
                    sleepTimerDeadlineMs = 0L
                    webPlayer?.pause()
                    host?.toast("⏱ Автовыключение: воспроизведение остановлено")
                    return@launch
                }
                sleepTimerRemainingMin = ((leftMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
                delay(15_000L)
            }
        }
    }

    private fun updateTimelineMarkersUi(posMs: Long, durMs: Long) {
        if (!::sbProgress.isInitialized || !::tvChapterBanner.isInitialized) return
        val sbFocused = sbProgress.hasFocus()
        sbProgress.setTimelineData(activeChaptersList, activeHeatmapPoints, posMs, durMs, sbFocused)
        val activeCh = YouTubeFeedParser.findActiveChapter(activeChaptersList, posMs)
        val activeIdx = activeCh?.first ?: -1
        if (activeIdx != lastHighlightedChapterIdx) {
            lastHighlightedChapterIdx = activeIdx
            highlightActiveChapterCard(activeIdx)
        }
        val heat = YouTubeFeedParser.findHeatmapIntensity(activeHeatmapPoints, posMs)
        val parts = mutableListOf<String>()
        if (activeCh != null) {
            val (idx, ch) = activeCh
            parts += "${ch.title}  ›"
            parts += "${idx + 1} / ${activeChaptersList.size}"
        }
        if (heat != null && sbFocused && heat >= 0.72f) {
            parts += "Самый популярный момент"
        }
        if (parts.isEmpty()) {
            tvChapterBanner.visibility = View.GONE
        } else {
            tvChapterBanner.text = parts.joinToString("  •  ")
            tvChapterBanner.visibility = View.VISIBLE
        }
    }

    private fun showEndScreen(autoPlayEnabled: Boolean) {
        val act = host ?: return
        if (!::endScreenBox.isInitialized || !isAdded) return
        endCountdownJob?.cancel()
        llEndScreenCards.removeAllViews()

        val officialRecs = endScreenVideosList.take(4)
        val usingOfficial = officialRecs.isNotEmpty()
        val recs = if (usingOfficial) officialRecs else relatedVideosList.take(3)
        endScreenShownVideos = recs

        val dm = resources.displayMetrics
        val cardW = if (recs.size >= 4) (144 * dm.density).toInt() else (164 * dm.density).toInt()
        val thumbH = if (recs.size >= 4) (76 * dm.density).toInt() else (84 * dm.density).toInt()
        val marginPx = (5 * dm.density).toInt()
        val padPx = (6 * dm.density).toInt()

        val hasNextBtn = recs.isNotEmpty()
        btnEndPlayNext.visibility = if (hasNextBtn) View.VISIBLE else View.GONE
        val actionRowFirstId = if (hasNextBtn) R.id.btnEndPlayNext else R.id.btnEndReplay

        val createdCards = mutableListOf<View>()
        recs.forEach { rec ->
            val cardId = View.generateViewId()
            val card = LinearLayout(act).apply {
                id = cardId
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = marginPx
                    marginStart = marginPx
                }
                setPadding(padPx, padPx, padPx, padPx)
                setBackgroundResource(R.drawable.tv_button_bg)
                isFocusable = true
                isFocusableInTouchMode = false
                isClickable = true
            }
            val iv = ImageView(act).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, thumbH)
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(0xFF111827.toInt())
            }
            act.thumbLoader.load(iv, rec.thumbnailUrl)
            val tvT = TextView(act).apply {
                text = rec.title
                textSize = 11f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(act, R.color.tv_text_primary))
                setPadding(0, (4 * dm.density).toInt(), 0, 0)
            }
            val subTxt = listOf(rec.channelName, rec.durationText, rec.metaText)
                .filter { it.isNotBlank() }
                .take(2)
                .joinToString(" • ")
            val tvC = TextView(act).apply {
                text = subTxt
                textSize = 9.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ContextCompat.getColor(act, R.color.tv_text_secondary))
            }
            card.addView(iv)
            card.addView(tvT)
            card.addView(tvC)
            card.setOnClickListener {
                endCountdownJob?.cancel()
                hideEndScreen(focusPlayPause = false)
                openVideo(rec)
            }
            llEndScreenCards.addView(card)
            createdCards.add(card)
        }

        // Explicit 4-way D-Pad focus wiring inside endScreenBox so DPAD never gets stuck or lost
        createdCards.forEachIndexed { i, card ->
            card.nextFocusUpId = card.id
            card.nextFocusDownId = actionRowFirstId
            card.nextFocusLeftId = if (i > 0) createdCards[i - 1].id else card.id
            card.nextFocusRightId = if (i < createdCards.lastIndex) createdCards[i + 1].id else card.id
        }
        val firstCard = createdCards.firstOrNull()
        val actionBtns = listOfNotNull(
            btnEndPlayNext.takeIf { hasNextBtn },
            btnEndReplay,
            btnEndClose
        )
        actionBtns.forEachIndexed { idx, btn ->
            btn.isFocusable = true
            btn.isFocusableInTouchMode = false
            btn.nextFocusUpId = firstCard?.id ?: btn.id
            btn.nextFocusDownId = btn.id
            btn.nextFocusLeftId = if (idx > 0) actionBtns[idx - 1].id else btn.id
            btn.nextFocusRightId = if (idx < actionBtns.lastIndex) actionBtns[idx + 1].id else btn.id
        }

        controlsBar.visibility = View.GONE
        endScreenBox.visibility = View.VISIBLE
        if (webPlayer?.isFullscreen != true) {
            watchScroll.scrollTo(0, 0)
        }

        if (autoPlayEnabled && recs.isNotEmpty()) {
            val next = recs.first()
            endScreenBox.post {
                if (isAdded && endScreenBox.visibility == View.VISIBLE) {
                    btnEndPlayNext.requestFocus()
                }
            }
            endCountdownJob = viewLifecycleOwner.lifecycleScope.launch {
                for (sec in 5 downTo 1) {
                    if (!isAdded || endScreenBox.visibility != View.VISIBLE) return@launch
                    val prefix = if (usingOfficial) "⏭ Конечная заставка" else "⏭ Далее"
                    tvEndScreenHeader.text = "$prefix через ${sec}с: ${next.title}"
                    delay(1000L)
                }
                if (isAdded && endScreenBox.visibility == View.VISIBLE) {
                    hideEndScreen(focusPlayPause = false)
                    openVideo(next)
                }
            }
        } else {
            tvEndScreenHeader.text = when {
                usingOfficial -> "🏁 Конечная заставка YouTube"
                recs.isNotEmpty() -> "🏁 Конечная заставка не задана • Похожие видео"
                else -> "🏁 Видео завершено"
            }
            val initialFocus = firstCard ?: btnEndReplay
            endScreenBox.post {
                if (isAdded && endScreenBox.visibility == View.VISIBLE) {
                    initialFocus.requestFocus()
                }
            }
        }
    }

    private fun hideEndScreen(focusPlayPause: Boolean = true) {
        endCountdownJob?.cancel()
        if (::endScreenBox.isInitialized) {
            endScreenBox.visibility = View.GONE
        }
        if (::controlsBar.isInitialized) {
            controlsBar.visibility = View.VISIBLE
            webPlayer?.showControlsAndScheduleHide()
            if (focusPlayPause) {
                btnPlayPause.post { btnPlayPause.requestFocus() }
            }
        }
    }

    fun openQualityPickerFromSettings() {
        if (::btnQuality.isInitialized) {
            btnQuality.performClick()
        }
    }

    fun syncTtsButtonUi() {
        val act = host ?: return
        if (!::btnTts.isInitialized) return
        val on = act.prefs.liveSubtitleTtsEnabled
        val langUp = act.prefs.liveTtsTargetLang.uppercase()
        btnTts.text = if (on) "🗣 $langUp✓" else "🗣 Озвучка"
    }

    private var rightDockInsetPx: Int = 0

    fun focusPlayPauseButton() {
        if (!::btnPlayPause.isInitialized) return
        if (webPlayer?.isFullscreen == true) {
            webPlayer?.showControlsAndScheduleHide()
        } else {
            watchScroll.smoothScrollTo(0, 0)
        }
        btnPlayPause.post { btnPlayPause.requestFocus() }
    }

    fun setRightDockInset(rightPx: Int) {
        val clamped = rightPx.coerceAtLeast(0)
        val changed = rightDockInsetPx != clamped
        val wasPlaying = webPlayer?.isPlaying == true
        rightDockInsetPx = clamped
        val root = view ?: return
        root.setPadding(0, 0, clamped, 0)
        if (changed) {
            applyFullscreenLayout(webPlayer?.isFullscreen == true)
            root.post {
                if (isAdded) webPlayer?.notifyContainerResized(resumeIfPaused = wasPlaying)
            }
        }
    }

    private fun applyFullscreenLayout(full: Boolean) {
        val dm = resources.displayMetrics
        val targetSlot = if (full) fsControlsSlot else windowedControlsSlot
        if (controlsBar.parent !== targetSlot) {
            (controlsBar.parent as? ViewGroup)?.removeView(controlsBar)
            targetSlot.addView(
                controlsBar,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        controlsBar.setBackgroundColor(if (full) 0xCC070B14.toInt() else 0xFF0B111E.toInt())
        fsControlsSlot.visibility = if (full) View.VISIBLE else View.GONE
        windowedControlsSlot.visibility = if (full) View.GONE else View.VISIBLE
        bottomArea.visibility = if (full) View.GONE else View.VISIBLE

        val lp = playerBox.layoutParams as LinearLayout.LayoutParams
        if (full) {
            val h = watchScroll.height.takeIf { it > 0 } ?: dm.heightPixels
            lp.height = h
            lp.weight = 0f
            watchScroll.scrollTo(0, 0)
        } else {
            val totalW = (watchScroll.width.takeIf { it > 0 } ?: dm.widthPixels)
            val paneW = (totalW - rightDockInsetPx).coerceAtLeast((240 * dm.density).toInt())
            val fullWindowH = (352 * dm.density).toInt()
            lp.height = if (rightDockInsetPx > 0) {
                (paneW * 9f / 16f).toInt().coerceIn((200 * dm.density).toInt(), fullWindowH)
            } else {
                fullWindowH
            }
            lp.weight = 0f
        }
        playerBox.layoutParams = lp
        if (::watchSurfaceView.isInitialized && watchSurfaceView.visibility == View.VISIBLE) {
            playerBox.post { updateSurfaceAspectRatio() }
        }
        webPlayer?.setSideDockOpen(rightDockInsetPx > 0)
        webPlayer?.refreshBufferInfoDisplay()
    }

    @OptIn(UnstableApi::class)
    private fun startMedia3Playback(item: YouTubeFeedParser.NativeVideoItem, startSec: Long) {
        val act = host ?: return
        stopMedia3Playback()
        exoFallbackTriggered = false
        watchSurfaceView.visibility = View.VISIBLE
        exoLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            val resolvedRes = withContext(Dispatchers.IO) {
                YouTubeStreamResolver.fetchFromInnertube(
                    httpClient = act.streamHttpClient,
                    videoId = item.videoId,
                    preferredMaxHeight = 1080
                )
            }
            if (!isAdded || activeVideo?.videoId != item.videoId) return@launch
            val streams = resolvedRes.getOrNull()
            if (streams == null || (streams.videoVariants.isEmpty() && streams.hlsManifestUrl.isNullOrBlank() && streams.progressiveUrl.isNullOrBlank())) {
                fallbackToWebViewFromMedia3(item.videoId, startSec, resolvedRes.exceptionOrNull()?.message ?: "потоки недоступны")
                return@launch
            }
            attachMedia3ExoPlayer(streams, startSec * 1000L)
        }
    }

    @OptIn(UnstableApi::class)
    private fun attachMedia3ExoPlayer(streams: YouTubeStreamResolver.ResolvedYouTubeStreams, startPosMs: Long) {
        val ctx = context ?: return
        exoStreams = streams
        exoActiveVariant = streams.selectedVideo
        exoVideoWidth = 0
        exoVideoHeight = 0
        exoLastBufPosMs = startPosMs
        exoLastBufCheckAtMs = System.currentTimeMillis()
        exoLastSpeedKbps = 0L

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(10_000, 45_000, 1_500, 3_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val renderers = DefaultRenderersFactory(ctx)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER)
        val exo = ExoPlayer.Builder(ctx, renderers)
            .setLoadControl(loadControl)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        exoPlayer = exo
        exo.setVideoSurfaceView(watchSurfaceView)

        val qualityTokens = buildList {
            add("auto")
            streams.videoVariants.mapNotNull { variantToQualityToken(it.height) }.distinct().forEach { add(it) }
        }
        val activeToken = variantToQualityToken(exoActiveVariant?.height ?: 0) ?: "auto"

        exo.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    exoVideoWidth = videoSize.width
                    exoVideoHeight = videoSize.height
                    updateSurfaceAspectRatio()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (!isAdded || activeVideo?.videoId != streams.videoId) return
                if (playbackState == Player.STATE_ENDED) {
                    val dur = exo.duration.takeIf { it > 0L } ?: 0L
                    webPlayer?.pushExternalMetrics(
                        videoId = streams.videoId,
                        posMs = dur.coerceAtLeast(exo.currentPosition),
                        durMs = dur,
                        bufferedMs = dur,
                        playing = false,
                        buffering = false,
                        vw = exoVideoWidth,
                        vh = exoVideoHeight,
                        rate = exo.playbackParameters.speed,
                        speedKbps = exoLastSpeedKbps,
                        totalF = 0L,
                        droppedF = 0L,
                        qualities = qualityTokens,
                        curQuality = variantToQualityToken(exoActiveVariant?.height ?: 0) ?: activeToken,
                        muted = exo.volume <= 0.01f,
                        ended = true
                    )
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!isAdded || activeVideo?.videoId != streams.videoId || exoFallbackTriggered) return
                exoFallbackTriggered = true
                val resumeSec = (exo.currentPosition / 1000L).coerceAtLeast(0L)
                TelemetryLogBuffer.record("EXO_WATCH", "Fallback to WebView (${error.errorCodeName}) at ${resumeSec}s", isError = true)
                fallbackToWebViewFromMedia3(streams.videoId, resumeSec, error.errorCodeName)
            }
        })

        prepareMedia3Source(exo, streams, exoActiveVariant, startPosMs)

        webPlayer?.externalBackend = object : NativeWebVideoPlayer.ExternalPlaybackBackend {
            override fun togglePlayPause() {
                if (exo.playbackState == Player.STATE_ENDED) {
                    exo.seekTo(0L)
                    exo.play()
                } else if (exo.isPlaying) {
                    exo.pause()
                } else {
                    exo.play()
                }
            }

            override fun pause() {
                exo.pause()
            }

            override fun seekByMs(deltaMs: Long) {
                val dur = exo.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                exo.seekTo((exo.currentPosition + deltaMs).coerceIn(0L, dur))
            }

            override fun seekToMs(targetMs: Long) {
                val dur = exo.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                exo.seekTo(targetMs.coerceIn(0L, dur))
            }

            override fun setSpeed(rate: Float) {
                exo.playbackParameters = PlaybackParameters(rate)
            }

            override fun setQuality(quality: String) {
                val picked = pickVariantForToken(streams.videoVariants, quality) ?: streams.selectedVideo
                if (picked != null && picked !== exoActiveVariant) {
                    exoActiveVariant = picked
                    prepareMedia3Source(exo, streams, picked, exo.currentPosition.coerceAtLeast(0L))
                }
            }

            override fun setMutedOrVolume(muted: Boolean, volume: Float) {
                exo.volume = if (muted) 0f else volume.coerceIn(0f, 1f)
            }

            override fun stopAndDetach() {
                stopMedia3Playback()
            }
        }

        exoPollJob?.cancel()
        exoPollJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive && exoPlayer === exo && activeVideo?.videoId == streams.videoId) {
                val dur = exo.duration.takeIf { it > 0L } ?: 0L
                val pos = exo.currentPosition.coerceAtLeast(0L)
                val buf = exo.bufferedPosition.coerceAtLeast(pos)
                val now = System.currentTimeMillis()
                val dt = (now - exoLastBufCheckAtMs).coerceAtLeast(1L)
                if (dt >= 900L) {
                    val dBufMs = (buf - exoLastBufPosMs).coerceAtLeast(0L)
                    if (dBufMs > 0L) {
                        val estBitrate = ((exoActiveVariant?.bitrate ?: 1_800_000) + (streams.audio?.bitrate ?: 128_000)).toLong()
                        exoLastSpeedKbps = ((dBufMs * estBitrate) / (dt * 1000L)).coerceAtLeast(64L)
                    }
                    exoLastBufPosMs = buf
                    exoLastBufCheckAtMs = now
                }
                val counters = exo.videoDecoderCounters
                val totalF = (counters?.renderedOutputBufferCount ?: 0).toLong() + (counters?.droppedBufferCount ?: 0).toLong()
                val dropF = (counters?.droppedBufferCount ?: 0).toLong() + (counters?.droppedToKeyframeCount ?: 0).toLong()
                val curTok = variantToQualityToken(exoActiveVariant?.height ?: 0) ?: "auto"
                webPlayer?.pushExternalMetrics(
                    videoId = streams.videoId,
                    posMs = pos,
                    durMs = dur,
                    bufferedMs = buf,
                    playing = exo.isPlaying,
                    buffering = exo.playbackState == Player.STATE_BUFFERING,
                    vw = exoVideoWidth,
                    vh = exoVideoHeight,
                    rate = exo.playbackParameters.speed,
                    speedKbps = exoLastSpeedKbps,
                    totalF = totalF,
                    droppedF = dropF,
                    qualities = qualityTokens,
                    curQuality = curTok,
                    muted = exo.volume <= 0.01f,
                    ended = exo.playbackState == Player.STATE_ENDED
                )
                delay(420L)
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun prepareMedia3Source(
        exo: ExoPlayer,
        streams: YouTubeStreamResolver.ResolvedYouTubeStreams,
        variant: YouTubeStreamResolver.VideoVariant?,
        posMs: Long
    ) {
        val act = host ?: return
        val factory = VideoCacheManager.buildDataSourceFactory(
            context = requireContext(),
            httpClient = act.streamHttpClient,
            userAgent = YouTubeStreamResolver.IOS_USER_AGENT,
            multiThread = act.prefs.multiThreadVideoEnabled
        )
        val audio = streams.audio
        val source = when {
            variant != null && audio != null -> {
                val vs = ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(variant.url))
                val aus = ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(audio.url))
                MergingMediaSource(true, true, vs, aus)
            }
            !streams.hlsManifestUrl.isNullOrBlank() -> {
                val hlsHttp = DefaultHttpDataSource.Factory()
                    .setUserAgent(YouTubeStreamResolver.IOS_USER_AGENT)
                    .setAllowCrossProtocolRedirects(true)
                HlsMediaSource.Factory(hlsHttp).createMediaSource(MediaItem.fromUri(streams.hlsManifestUrl))
            }
            !streams.progressiveUrl.isNullOrBlank() -> {
                ProgressiveMediaSource.Factory(factory).createMediaSource(MediaItem.fromUri(streams.progressiveUrl))
            }
            else -> null
        }
        if (source == null) {
            fallbackToWebViewFromMedia3(streams.videoId, posMs / 1000L, "нет совместимого потока")
            return
        }
        exo.setMediaSource(source)
        if (posMs > 0L) exo.seekTo(posMs)
        exo.prepare()
        exo.playWhenReady = true
    }

    private fun fallbackToWebViewFromMedia3(videoId: String, startSec: Long, reason: String?) {
        stopMedia3Playback()
        if (!isAdded || activeVideo?.videoId != videoId) return
        val wp = webPlayer ?: return
        wp.externalBackend = null
        wp.loadVideo(videoId, startSec)
        host?.toast("◫ Переключение на WebView (${reason ?: "fallback"})")
    }

    private fun stopMedia3Playback() {
        exoLoadJob?.cancel()
        exoLoadJob = null
        exoPollJob?.cancel()
        exoPollJob = null
        exoStreams = null
        exoActiveVariant = null
        runCatching {
            exoPlayer?.clearVideoSurface()
            exoPlayer?.stop()
            exoPlayer?.release()
        }
        exoPlayer = null
        if (::watchSurfaceView.isInitialized) {
            watchSurfaceView.visibility = View.GONE
        }
    }

    private fun updateSurfaceAspectRatio() {
        if (!::watchSurfaceView.isInitialized || !::playerBox.isInitialized) return
        val boxW = playerBox.width
        val boxH = playerBox.height
        val vw = exoVideoWidth
        val vh = exoVideoHeight
        val lp = watchSurfaceView.layoutParams as? FrameLayout.LayoutParams ?: return
        if (boxW <= 0 || boxH <= 0 || vw <= 0 || vh <= 0) {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            lp.gravity = Gravity.CENTER
            watchSurfaceView.layoutParams = lp
            return
        }
        val boxRatio = boxW.toFloat() / boxH.toFloat()
        val videoRatio = vw.toFloat() / vh.toFloat()
        if (videoRatio > boxRatio) {
            lp.width = boxW
            lp.height = (boxW / videoRatio).toInt().coerceAtLeast(1)
        } else {
            lp.height = boxH
            lp.width = (boxH * videoRatio).toInt().coerceAtLeast(1)
        }
        lp.gravity = Gravity.CENTER
        watchSurfaceView.layoutParams = lp
    }

    private fun variantToQualityToken(height: Int): String? = when {
        height >= 2160 -> "hd2160"
        height >= 1440 -> "hd1440"
        height >= 1080 -> "hd1080"
        height >= 720 -> "hd720"
        height >= 480 -> "large"
        height >= 360 -> "medium"
        height >= 240 -> "small"
        height > 0 -> "tiny"
        else -> null
    }

    private fun pickVariantForToken(
        variants: List<YouTubeStreamResolver.VideoVariant>,
        token: String
    ): YouTubeStreamResolver.VideoVariant? {
        val targetH = when (token.lowercase()) {
            "hd2160" -> 2160
            "hd1440" -> 1440
            "hd1080" -> 1080
            "hd720" -> 720
            "large" -> 480
            "medium" -> 360
            "small" -> 240
            "tiny" -> 144
            else -> return variants.maxByOrNull { it.height }
        }
        return variants.firstOrNull { it.height == targetH }
            ?: variants.minByOrNull { kotlin.math.abs(it.height - targetH) }
    }

    private fun updateActionRowDownTarget(hasChapters: Boolean) {
        val firstChapterId = chaptersHolder.getChildAt(0)?.id ?: View.NO_ID
        val targetId = if (hasChapters && firstChapterId != View.NO_ID) firstChapterId else R.id.tvWatchRelatedRow
        btnLike.nextFocusDownId = targetId
        btnDislike.nextFocusDownId = targetId
        btnSubscribe.nextFocusDownId = targetId
        btnWatchLater.nextFocusDownId = targetId
        btnShareQuick.nextFocusDownId = targetId
        relatedRow.nextFocusUpId = if (hasChapters && firstChapterId != View.NO_ID) firstChapterId else R.id.btnTvLike
    }

    private fun highlightActiveChapterCard(activeIdx: Int) {
        if (!::chaptersHolder.isInitialized) return
        for (i in 0 until chaptersHolder.childCount) {
            val card = chaptersHolder.getChildAt(i) ?: continue
            val isNow = (i == activeIdx)
            card.findViewById<View>(R.id.tvChapterNowBadge)?.visibility =
                if (isNow) View.VISIBLE else View.GONE
            card.findViewById<View>(R.id.vChapterActiveLine)?.visibility =
                if (isNow) View.VISIBLE else View.GONE
        }
    }

    private fun populateChapterChips(chapters: List<YouTubeFeedParser.VideoChapterMarker>) {
        if (!::chaptersSection.isInitialized || !::chaptersHolder.isInitialized) return
        chaptersHolder.removeAllViews()
        lastHighlightedChapterIdx = -1
        if (chapters.isEmpty()) {
            chaptersSection.visibility = View.GONE
            if (::btnChapters.isInitialized) btnChapters.visibility = View.GONE
            updateActionRowDownTarget(hasChapters = false)
            return
        }
        chaptersSection.visibility = View.VISIBLE
        if (::btnChapters.isInitialized) {
            btnChapters.visibility = View.VISIBLE
            btnChapters.text = "📑 Разделы (${chapters.size})"
        }
        val act = host ?: return
        val fallbackThumb = activeVideo?.videoId?.takeIf { it.isNotBlank() }
            ?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }.orEmpty()
        val shownChapters = chapters.take(40)
        val activeIdx = YouTubeFeedParser.findActiveChapter(
            shownChapters,
            webPlayer?.currentPositionMs ?: 0L
        )?.first ?: 0
        lastHighlightedChapterIdx = activeIdx

        val inflater = LayoutInflater.from(act)
        shownChapters.forEachIndexed { idx, ch ->
            val card = inflater.inflate(R.layout.tv_chapter_card, chaptersHolder, false)
            card.id = View.generateViewId()
            val ivThumb = card.findViewById<ImageView>(R.id.ivChapterThumb)
            val tvTime = card.findViewById<TextView>(R.id.tvChapterTimeBadge)
            val tvTitle = card.findViewById<TextView>(R.id.tvChapterTitle)
            val tvIndex = card.findViewById<TextView>(R.id.tvChapterIndex)
            val nowBadge = card.findViewById<View>(R.id.tvChapterNowBadge)
            val activeLine = card.findViewById<View>(R.id.vChapterActiveLine)

            tvTime.text = formatChapterTime(ch.startMs)
            tvTitle.text = ch.title
            tvIndex.text = "${idx + 1} / ${shownChapters.size}"
            nowBadge.visibility = if (idx == activeIdx) View.VISIBLE else View.GONE
            activeLine.visibility = if (idx == activeIdx) View.VISIBLE else View.GONE
            act.thumbLoader.load(ivThumb, ch.thumbnailUrl.ifBlank { fallbackThumb })

            card.nextFocusUpId = R.id.btnTvLike
            card.nextFocusDownId = R.id.tvWatchRelatedRow
            if (idx == 0) card.nextFocusLeftId = card.id
            if (idx == shownChapters.lastIndex) card.nextFocusRightId = card.id
            card.setOnClickListener {
                webPlayer?.seekToMs(ch.startMs)
                watchScroll.smoothScrollTo(0, 0)
                btnPlayPause.post { btnPlayPause.requestFocus() }
            }
            card.setOnFocusChangeListener { v, hasFocus ->
                val scale = if (hasFocus) 1.02f else 1.0f
                v.animate().scaleX(scale).scaleY(scale).setDuration(90L).start()
            }
            chaptersHolder.addView(card)
        }
        updateActionRowDownTarget(hasChapters = true)
    }

    private fun formatChapterTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
    }

    private fun isDescendantOf(child: View, parent: View): Boolean {
        var cur: View? = child
        while (cur != null) {
            if (cur === parent) return true
            cur = cur.parent as? View
        }
        return false
    }

    private fun showCommentsDialog() {
        val act = host ?: return
        if (loadedComments.isNotEmpty()) {
            val txt = loadedComments.joinToString("\n\n──────────\n\n") { c ->
                val meta = listOf(c.author, c.publishedText, c.likesText).filter { it.isNotBlank() }.joinToString(" • ")
                "$meta\n${c.text}"
            }
            act.showTextInfoDialog("💬 Комментарии (${loadedComments.size})", txt)
            return
        }
        val tok = commentsContinuation
        if (tok.isNullOrBlank()) {
            act.toast("Комментарии недоступны или отключены")
            return
        }
        act.toast("Загружаю комментарии...")
        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { act.innerTubeClient.fetchComments(tok) }
            res.onSuccess { page ->
                loadedComments.addAll(page.items)
                commentsContinuation = page.continuationToken
                if (loadedComments.isEmpty()) {
                    act.toast("Комментариев пока нет")
                } else {
                    val txt = loadedComments.joinToString("\n\n──────────\n\n") { c ->
                        val meta = listOf(c.author, c.publishedText, c.likesText).filter { it.isNotBlank() }.joinToString(" • ")
                        "$meta\n${c.text}"
                    }
                    act.showTextInfoDialog("💬 Комментарии (${loadedComments.size})", txt)
                }
            }.onFailure { err ->
                act.toast("Ошибка комментариев: ${err.message}")
            }
        }
    }

    override fun onDestroyView() {
        focusScrollListener?.let { l ->
            if (::watchScroll.isInitialized) {
                watchScroll.viewTreeObserver.removeOnGlobalFocusChangeListener(l)
            }
        }
        focusScrollListener = null
        sleepTimerJob?.cancel()
        captionCueJob?.cancel()
        endCountdownJob?.cancel()
        metaJob?.cancel()
        stopMedia3Playback()
        webPlayer?.pauseAndStop()
        super.onDestroyView()
    }
}
