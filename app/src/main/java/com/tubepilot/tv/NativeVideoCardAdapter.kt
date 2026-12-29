package com.tubepilot.tv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class NativeVideoCardAdapter(
    private val thumbLoader: ThumbnailLoader,
    private val onOpenVideo: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onSummarizeVideo: (YouTubeFeedParser.NativeVideoItem) -> Unit,
    private val onNearEnd: () -> Unit
) : RecyclerView.Adapter<NativeVideoCardAdapter.VH>() {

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
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_native_video_card, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.bind(item, thumbLoader, onOpenVideo, onSummarizeVideo)
        TvActiveCardTracker.syncNewlyBoundCard(holder.itemView, position)
        if (position >= items.size - 6) {
            holder.itemView.post { onNearEnd() }
        }
    }

    class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val mainFocus: View = itemView.findViewById(R.id.cardMainFocus)
        val btnEssence: Button = itemView.findViewById(R.id.btnCardEssence)
        private val ivThumb: ImageView = itemView.findViewById(R.id.ivCardThumb)
        private val tvDuration: TextView = itemView.findViewById(R.id.tvCardDuration)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvCardTitle)
        private val tvChannel: TextView = itemView.findViewById(R.id.tvCardChannel)
        private val tvMeta: TextView = itemView.findViewById(R.id.tvCardMeta)

        fun bind(
            item: YouTubeFeedParser.NativeVideoItem,
            loader: ThumbnailLoader,
            onOpen: (YouTubeFeedParser.NativeVideoItem) -> Unit,
            onSummarize: (YouTubeFeedParser.NativeVideoItem) -> Unit
        ) {
            mainFocus.contentDescription = item.title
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

            mainFocus.setOnClickListener { onOpen(item) }
            mainFocus.setOnLongClickListener {
                onSummarize(item)
                true
            }
            btnEssence.setOnClickListener { onSummarize(item) }

            val focusSync: () -> Unit = {
                itemView.post {
                    val hasInside = mainFocus.isFocused || btnEssence.isFocused || itemView.hasFocus()
                    val scale = if (hasInside) 1.015f else 1.0f
                    itemView.animate().scaleX(scale).scaleY(scale).setDuration(100L).start()
                    if (hasInside) TvActiveCardTracker.onCardOrStripFocused(itemView)
                }
            }
            mainFocus.setOnFocusChangeListener { _, _ -> focusSync() }
            btnEssence.setOnFocusChangeListener { _, _ -> focusSync() }
        }
    }
}

class NativePlaylistCardAdapter(
    private val thumbLoader: ThumbnailLoader,
    private val onOpenPlaylist: (YouTubeFeedParser.NativePlaylistItem) -> Unit
) : RecyclerView.Adapter<NativePlaylistCardAdapter.VH>() {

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

    fun getItemAt(pos: Int): YouTubeFeedParser.NativePlaylistItem? = items.getOrNull(pos)

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_native_playlist_card, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position], thumbLoader, onOpenPlaylist)
    }

    class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivThumb: ImageView = itemView.findViewById(R.id.ivPlaylistThumb)
        private val tvCount: TextView = itemView.findViewById(R.id.tvPlaylistCount)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvPlaylistTitle)
        private val tvAuthor: TextView = itemView.findViewById(R.id.tvPlaylistAuthor)

        fun bind(
            item: YouTubeFeedParser.NativePlaylistItem,
            loader: ThumbnailLoader,
            onOpen: (YouTubeFeedParser.NativePlaylistItem) -> Unit
        ) {
            tvTitle.text = item.title
            tvCount.text = item.countText.ifBlank { "📂 Плейлист" }
            tvAuthor.text = item.authorText.ifBlank { "YouTube" }
            if (item.thumbnailUrl.isNotBlank()) {
                loader.load(ivThumb, item.thumbnailUrl)
            } else {
                ivThumb.setImageDrawable(null)
            }
            itemView.setOnClickListener { onOpen(item) }
        }
    }
}

class NativeCommentsAdapter : RecyclerView.Adapter<NativeCommentsAdapter.VH>() {

    private val items = mutableListOf<YouTubeFeedParser.NativeCommentItem>()

    fun submitList(newItems: List<YouTubeFeedParser.NativeCommentItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_native_comment, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position])
    }

    class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvAuthor: TextView = itemView.findViewById(R.id.tvCommentAuthor)
        private val tvMeta: TextView = itemView.findViewById(R.id.tvCommentMeta)
        private val tvBody: TextView = itemView.findViewById(R.id.tvCommentBody)

        fun bind(item: YouTubeFeedParser.NativeCommentItem) {
            tvAuthor.text = item.author.ifBlank { "Зритель" }
            val metaParts = listOfNotNull(
                item.likesText.takeIf { it.isNotBlank() }?.let { "👍 $it" },
                item.publishedText.takeIf { it.isNotBlank() }
            )
            tvMeta.text = metaParts.joinToString(" • ")
            tvBody.text = item.text
        }
    }
}
