package com.tubepilot.tv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.leanback.widget.DiffCallback
import androidx.leanback.widget.HorizontalGridView
import androidx.leanback.widget.Presenter
import androidx.leanback.widget.VerticalGridView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.lang.ref.WeakReference

data class TvActionCard(
    val id: Long,
    val title: String,
    val subtitle: String,
    val highlighted: Boolean = false
)

/**
 * Tracks the currently active video row/card so ONLY the focused row reveals the top
 * `✨ Суть` strip cleanly above thumbnails (1 extra DPAD_UP click onto `✨ Суть`,
 * next DPAD_UP moves up to the row above). Shared across Leanback TV, Leanback tab, and Native grid.
 */
object TvActiveCardTracker {
    data class CardIds(
        val containerId: Int,
        val mainId: Int,
        val essenceId: Int
    )

    private val cardIdVariants = listOf(
        CardIds(R.id.tvVideoCardContainer, R.id.tvVideoCardMain, R.id.btnTvCardEssence),
        CardIds(R.id.lbCardContainer, R.id.lbCardMain, R.id.btnLbCardEssence),
        CardIds(R.id.nativeCardContainer, R.id.cardMainFocus, R.id.btnCardEssence)
    )

    private var activeGridRef: WeakReference<ViewGroup>? = null
    private var activeGridRowIndex: Int = -1
    private var activeGridCols: Int = 3

    private fun findOwningGrid(cardContainer: View): ViewGroup? {
        var cur: Any? = cardContainer.parent
        while (cur is ViewGroup) {
            if (cur is HorizontalGridView || cur is VerticalGridView || cur is RecyclerView) return cur
            cur = cur.parent
        }
        return cardContainer.parent as? ViewGroup
    }

    private fun resolveCardIds(view: View?): CardIds? {
        if (view == null) return null
        return cardIdVariants.firstOrNull {
            view.id == it.containerId || view.findViewById<View>(it.containerId) != null ||
                view.findViewById<View>(it.essenceId) != null
        }
    }

    private fun findCardContainer(view: View?): View? {
        if (view == null) return null
        for (spec in cardIdVariants) {
            if (view.id == spec.containerId) return view
            view.findViewById<View>(spec.containerId)?.let { return it }
        }
        return view
    }

    fun clear() {
        activeGridRef?.get()?.let { grid ->
            for (i in 0 until grid.childCount) {
                setCardStripActive(findCardContainer(grid.getChildAt(i)), false)
            }
        }
        activeGridRef = null
        activeGridRowIndex = -1
    }

    private fun gridSpanCount(grid: ViewGroup, defaultCols: Int): Int {
        if (grid is HorizontalGridView) return 0
        val rv = grid as? RecyclerView
        val gm = rv?.layoutManager as? GridLayoutManager
        return gm?.spanCount ?: defaultCols.coerceAtLeast(1)
    }

    fun onCardOrStripFocused(cardContainer: View, colsHint: Int = 3) {
        val grid = findOwningGrid(cardContainer) ?: return
        val prevGrid = activeGridRef?.get()
        if (prevGrid != null && prevGrid !== grid) {
            for (i in 0 until prevGrid.childCount) {
                setCardStripActive(findCardContainer(prevGrid.getChildAt(i)), false)
            }
        }
        activeGridRef = WeakReference(grid)
        val cols = gridSpanCount(grid, colsHint)
        activeGridCols = cols

        when {
            grid is HorizontalGridView -> {
                activeGridRowIndex = -1
                for (i in 0 until grid.childCount) {
                    setCardStripActive(findCardContainer(grid.getChildAt(i)), true)
                }
            }
            grid is RecyclerView && cols >= 1 -> {
                var itemChild: View? = cardContainer
                while (itemChild != null && itemChild.parent !== grid) {
                    itemChild = itemChild.parent as? View
                }
                val pos = if (itemChild != null) grid.getChildAdapterPosition(itemChild) else -1
                activeGridRowIndex = if (pos >= 0) pos / cols else -1
                for (i in 0 until grid.childCount) {
                    val child = grid.getChildAt(i)
                    val cPos = grid.getChildAdapterPosition(child)
                    val card = findCardContainer(child)
                    val active = (activeGridRowIndex >= 0 && cPos >= 0 && (cPos / cols) == activeGridRowIndex) ||
                        card === cardContainer
                    setCardStripActive(card, active)
                }
            }
            else -> {
                setCardStripActive(cardContainer, true)
            }
        }
    }

    fun syncNewlyBoundCard(cardContainer: View, position: Int) {
        val grid = findOwningGrid(cardContainer) ?: return
        val activeGrid = activeGridRef?.get()
        val cols = activeGridCols.coerceAtLeast(1)
        val effPos = if (position >= 0) position else (grid as? RecyclerView)?.getChildAdapterPosition(cardContainer) ?: -1
        val isActive = when {
            activeGrid !== grid -> false
            grid is HorizontalGridView -> true
            grid is RecyclerView -> activeGridRowIndex >= 0 && effPos >= 0 && (effPos / cols) == activeGridRowIndex
            else -> false
        }
        setCardStripActive(cardContainer, isActive)
    }

    fun setCardStripActive(cardContainer: View?, active: Boolean) {
        val spec = resolveCardIds(cardContainer) ?: return
        val container = cardContainer ?: return
        val btn = container.findViewById<Button>(spec.essenceId) ?: return
        val main = container.findViewById<View>(spec.mainId)
        if (btn.visibility != View.VISIBLE) {
            btn.isFocusable = false
            main?.nextFocusUpId = View.NO_ID
            return
        }
        btn.isFocusable = active
        btn.alpha = if (active) 1.0f else 0.0f
        main?.nextFocusUpId = if (active) spec.essenceId else View.NO_ID
    }
}

class TvVideoCardPresenter(
    private val thumbLoader: ThumbnailLoader,
    private val onCardClicked: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onEssenceClicked: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onCardLongClicked: (YouTubeFeedParser.NativeVideoItem) -> Unit = onEssenceClicked,
    private val onCardFocused: (YouTubeFeedParser.NativeVideoItem) -> Unit = {},
    private val showTopEssenceStrip: Boolean = true,
    private val progressProvider: (String) -> Int = { 0 }
) : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.tv_leanback_video_card, parent, false)
        if (!showTopEssenceStrip) {
            v.findViewById<Button>(R.id.btnTvCardEssence)?.visibility = View.GONE
        }
        return ViewHolder(v)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any?) {
        val video = item as? YouTubeFeedParser.NativeVideoItem ?: return
        val root = viewHolder.view
        val cardMain = root.findViewById<View>(R.id.tvVideoCardMain)
        val btnEssence = root.findViewById<Button>(R.id.btnTvCardEssence)
        val ivThumb = root.findViewById<ImageView>(R.id.ivTvThumb)
        val tvDuration = root.findViewById<TextView>(R.id.tvTvDuration)
        val tvTitle = root.findViewById<TextView>(R.id.tvTvTitle)
        val tvChannel = root.findViewById<TextView>(R.id.tvTvChannel)
        val tvMeta = root.findViewById<TextView>(R.id.tvTvMeta)
        val progressTrack = root.findViewById<View>(R.id.tvTvWatchProgressTrack)
        val progressFill = root.findViewById<View>(R.id.tvTvWatchProgressFill)

        btnEssence.visibility = if (showTopEssenceStrip) View.VISIBLE else View.GONE
        root.contentDescription = video.title
        cardMain.contentDescription = video.title
        btnEssence.contentDescription = "✨ Суть: ${video.title}"
        tvTitle.text = video.title
        tvChannel.text = video.channelName.ifBlank { "YouTube" }
        tvMeta.text = video.metaText
        tvMeta.visibility = if (video.metaText.isNotBlank()) View.VISIBLE else View.GONE
        if (video.durationText.isNotBlank()) {
            tvDuration.text = video.durationText
            tvDuration.visibility = View.VISIBLE
        } else {
            tvDuration.visibility = View.GONE
        }
        val pct = maxOf(video.watchProgressPercent, progressProvider(video.videoId)).coerceIn(0, 100)
        if (pct > 0 && progressTrack != null && progressFill != null) {
            progressTrack.visibility = View.VISIBLE
            val flp = progressFill.layoutParams as? android.widget.LinearLayout.LayoutParams
            if (flp != null) {
                flp.weight = pct.toFloat()
                progressFill.layoutParams = flp
            }
        } else {
            progressTrack?.visibility = View.GONE
        }
        thumbLoader.load(ivThumb, video.thumbnailUrl)

        cardMain.setOnClickListener { onCardClicked(video) }
        cardMain.setOnLongClickListener {
            onCardLongClicked(video)
            true
        }
        btnEssence.setOnClickListener { onEssenceClicked(video) }

        val focusHandler = View.OnFocusChangeListener { _, _ ->
            root.post {
                val hasInside = cardMain.isFocused || btnEssence.isFocused || root.hasFocus()
                val scale = if (hasInside) 1.015f else 1.0f
                root.animate().scaleX(scale).scaleY(scale).setDuration(100L).start()
                if (hasInside) {
                    if (showTopEssenceStrip) TvActiveCardTracker.onCardOrStripFocused(root)
                    else TvActiveCardTracker.clear()
                    onCardFocused(video)
                }
            }
        }
        cardMain.onFocusChangeListener = focusHandler
        btnEssence.onFocusChangeListener = focusHandler

        if (showTopEssenceStrip) {
            val pos = (root.parent as? androidx.recyclerview.widget.RecyclerView)?.getChildAdapterPosition(root) ?: -1
            TvActiveCardTracker.syncNewlyBoundCard(root, pos)
            root.post { TvActiveCardTracker.syncNewlyBoundCard(root, -1) }
        }
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) = Unit
}

class TvPlaylistCardPresenter(
    private val thumbLoader: ThumbnailLoader
) : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.tv_leanback_playlist_card, parent, false)
        v.setOnFocusChangeListener { view, hasFocus ->
            val scale = if (hasFocus) 1.02f else 1.0f
            view.animate().scaleX(scale).scaleY(scale).setDuration(100L).start()
            if (hasFocus) TvActiveCardTracker.clear()
        }
        return ViewHolder(v)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any?) {
        val pl = item as? YouTubeFeedParser.NativePlaylistItem ?: return
        val root = viewHolder.view
        val ivThumb = root.findViewById<ImageView>(R.id.ivTvPlThumb)
        val tvCount = root.findViewById<TextView>(R.id.tvTvPlCount)
        val tvTitle = root.findViewById<TextView>(R.id.tvTvPlTitle)
        val tvAuthor = root.findViewById<TextView>(R.id.tvTvPlAuthor)

        root.contentDescription = pl.title
        tvTitle.text = pl.title
        tvCount.text = pl.countText.ifBlank { "📂 Плейлист" }
        tvAuthor.text = pl.authorText.ifBlank { "YouTube" }
        if (pl.thumbnailUrl.isNotBlank()) thumbLoader.load(ivThumb, pl.thumbnailUrl)
        else ivThumb.setImageDrawable(null)
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) = Unit
}

class TvActionCardPresenter : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.tv_leanback_action_card, parent, false)
        v.setOnFocusChangeListener { view, hasFocus ->
            val scale = if (hasFocus) 1.02f else 1.0f
            view.animate().scaleX(scale).scaleY(scale).setDuration(100L).start()
            if (hasFocus) TvActiveCardTracker.clear()
        }
        return ViewHolder(v)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any?) {
        val act = item as? TvActionCard ?: return
        val root = viewHolder.view
        val tvTitle = root.findViewById<TextView>(R.id.tvTvActionTitle)
        val tvSub = root.findViewById<TextView>(R.id.tvTvActionSubtitle)
        root.contentDescription = act.title
        tvTitle.text = act.title
        tvTitle.setTextColor(
            if (act.highlighted) 0xFFFACC15.toInt() else 0xFFF8FAFC.toInt()
        )
        tvSub.text = act.subtitle
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) = Unit
}

object TvCardDiffCallback : DiffCallback<Any>() {
    override fun areItemsTheSame(oldItem: Any, newItem: Any): Boolean = when {
        oldItem is TvActionCard && newItem is TvActionCard -> oldItem.id == newItem.id
        oldItem is YouTubeFeedParser.NativeVideoItem && newItem is YouTubeFeedParser.NativeVideoItem -> oldItem.videoId == newItem.videoId
        oldItem is YouTubeFeedParser.NativePlaylistItem && newItem is YouTubeFeedParser.NativePlaylistItem -> oldItem.playlistId == newItem.playlistId
        else -> oldItem === newItem
    }

    override fun areContentsTheSame(oldItem: Any, newItem: Any): Boolean = oldItem == newItem
}
