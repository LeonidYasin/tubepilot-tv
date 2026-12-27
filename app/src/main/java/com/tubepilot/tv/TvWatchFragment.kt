package com.tubepilot.tv

import android.app.AlertDialog
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ClassPresenterSelector
import androidx.leanback.widget.HorizontalGridView
import androidx.leanback.widget.ItemBridgeAdapter
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

    private lateinit var playerBox: View
    private lateinit var watchWebView: WebView
    private lateinit var seekFlash: TextView
    private lateinit var controlsBar: View
    private lateinit var sbProgress: SeekBar
    private lateinit var tvTime: TextView
    private lateinit var btnRewind: Button
    private lateinit var btnPlayPause: Button
    private lateinit var btnForward: Button
    private lateinit var btnEssence: Button
    private lateinit var btnTts: Button
    private lateinit var btnSound: Button
    private lateinit var btnSpeed: Button
    private lateinit var btnQuality: Button
    private lateinit var btnFullscreen: Button
    private lateinit var btnComments: Button
    private lateinit var btnDesc: Button
    private lateinit var btnBack: Button
    private lateinit var bottomArea: View
    private lateinit var tvTitle: TextView
    private lateinit var tvMeta: TextView
    private lateinit var relatedRow: HorizontalGridView

    var webPlayer: NativeWebVideoPlayer? = null
        private set
    var activeVideo: YouTubeFeedParser.NativeVideoItem? = null
        private set
    var activeCues: List<SubtitleCueMatcher.CueSegment> = emptyList()
        private set

    private var descriptionText: String = "Загрузка описания..."
    private var commentsContinuation: String? = null
    private var loadedComments = mutableListOf<YouTubeFeedParser.NativeCommentItem>()
    private var metaJob: Job? = null
    private lateinit var relatedAdapter: ArrayObjectAdapter

    private val host: TvMainActivity? get() = activity as? TvMainActivity

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        return inflater.inflate(R.layout.fragment_tv_watch, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val act = host ?: return

        playerBox = view.findViewById(R.id.tvWatchPlayerBox)
        watchWebView = view.findViewById(R.id.tvWatchWebView)
        seekFlash = view.findViewById(R.id.tvWatchSeekFlash)
        controlsBar = view.findViewById(R.id.tvWatchControlsBar)
        sbProgress = view.findViewById(R.id.sbTvProgress)
        tvTime = view.findViewById(R.id.tvTvTime)
        btnRewind = view.findViewById(R.id.btnTvRewind)
        btnPlayPause = view.findViewById(R.id.btnTvPlayPause)
        btnForward = view.findViewById(R.id.btnTvForward)
        btnEssence = view.findViewById(R.id.btnTvEssence)
        btnTts = view.findViewById(R.id.btnTvTts)
        btnSound = view.findViewById(R.id.btnTvSound)
        btnSpeed = view.findViewById(R.id.btnTvSpeed)
        btnQuality = view.findViewById(R.id.btnTvQuality)
        btnFullscreen = view.findViewById(R.id.btnTvFullscreen)
        btnComments = view.findViewById(R.id.btnTvComments)
        btnDesc = view.findViewById(R.id.btnTvDesc)
        btnBack = view.findViewById(R.id.btnTvBack)
        bottomArea = view.findViewById(R.id.tvWatchBottomArea)
        tvTitle = view.findViewById(R.id.tvWatchTitle)
        tvMeta = view.findViewById(R.id.tvWatchMeta)
        relatedRow = view.findViewById(R.id.tvWatchRelatedRow)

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
            onStateTelemetry = { _, _, _, _, _ -> },
            onFullscreenToggleRequested = { full -> applyFullscreenLayout(full) },
            onRequestQualityPicker = { variants, current, onPick ->
                act.showQualityDialog(variants, current, onPick)
            },
            onPlaybackEnded = { },
            btnSound = btnSound
        )

        val selector = ClassPresenterSelector()
            .addClassPresenter(
                YouTubeFeedParser.NativeVideoItem::class.java,
                TvVideoCardPresenter(
                    thumbLoader = act.thumbLoader,
                    onCardClicked = { item -> openVideo(item) },
                    onEssenceClicked = { item -> act.summarizeVideo(item, preset = "tldr") },
                    onCardLongClicked = { item -> act.summarizeVideo(item, preset = "tldr") },
                    showTopEssenceStrip = false
                )
            )
        relatedAdapter = ArrayObjectAdapter(selector)
        val bridge = ItemBridgeAdapter(relatedAdapter)
        relatedRow.adapter = bridge

        btnEssence.setOnClickListener { activeVideo?.let { act.summarizeVideo(it, preset = "tldr") } }
        btnTts.setOnClickListener { act.toggleOrConfigureLiveTts(activeVideo, activeCues) }
        btnComments.setOnClickListener { showCommentsDialog() }
        btnDesc.setOnClickListener { act.showTextInfoDialog("Описание ролика", descriptionText) }
        btnBack.setOnClickListener {
            if (webPlayer?.isFullscreen == true) webPlayer?.setFullscreen(false)
            else parentFragmentManager.popBackStack()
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
        activeVideo = item
        activeCues = emptyList()
        descriptionText = "Загрузка описания..."
        commentsContinuation = null
        loadedComments.clear()
        tvTitle.text = item.title
        tvMeta.text = listOf(item.channelName, item.metaText).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "Похожие видео" }
        relatedAdapter.setItems(emptyList<Any>(), TvCardDiffCallback)
        applyFullscreenLayout(false)

        webPlayer?.loadVideo(item.videoId, startSec)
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
                        descriptionText = meta.description.ifBlank { "Описание отсутствует" }
                        commentsContinuation = meta.commentsContinuation
                        relatedAdapter.setItems(meta.relatedVideos, TvCardDiffCallback)
                    }
                }
            }
            val j2 = launch(Dispatchers.IO) {
                val cookies = runCatching { CookieManager.getInstance().getCookie("https://www.youtube.com").orEmpty() }.getOrDefault("")
                val tr = YouTubeTranscriptClient.fetchTranscript(
                    httpClient = act.streamHttpClient,
                    innerTubeClient = act.innerTubeClient,
                    cookieProvider = { cookies },
                    videoId = item.videoId,
                    fallbackTitle = item.title,
                    preferredLang = act.prefs.liveTtsTargetLang,
                    includeTimestamps = act.prefs.includeTimestamps,
                    translateToTarget = true
                )
                if (tr.ok) {
                    withContext(Dispatchers.Main) {
                        if (activeVideo?.videoId == item.videoId) activeCues = tr.cues
                    }
                }
            }
            j1.join()
            j2.join()
        }
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        return webPlayer?.handleKeyWhenPlayerBarFocused(event) == true
    }

    fun handleBack(): Boolean {
        if (webPlayer?.isFullscreen == true) {
            webPlayer?.setFullscreen(false)
            return true
        }
        return false
    }

    fun setRightDockInset(rightPx: Int) {
        view?.setPadding(0, 0, rightPx.coerceAtLeast(0), 0)
    }

    private fun applyFullscreenLayout(full: Boolean) {
        bottomArea.visibility = if (full) View.GONE else View.VISIBLE
        val lp = playerBox.layoutParams as LinearLayout.LayoutParams
        if (full) {
            lp.height = 0
            lp.weight = 1f
        } else {
            lp.height = (268 * resources.displayMetrics.density).toInt()
            lp.weight = 0f
        }
        playerBox.layoutParams = lp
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
        metaJob?.cancel()
        webPlayer?.pauseAndStop()
        super.onDestroyView()
    }
}
