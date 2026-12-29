package com.tubepilot.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatSeekBar

/**
 * Single unified YouTube-style SeekBar supporting:
 * - primary played progress (red)
 * - secondary buffered-ahead indicator (gray via drawable)
 * - crisp chapter boundary notches directly inside the single progress bar
 */
class YouTubeSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle
) : AppCompatSeekBar(context, attrs, defStyleAttr) {

    private var chapters: List<YouTubeFeedParser.VideoChapterMarker> = emptyList()
    private var durationMs: Long = 0L

    private val density = resources.displayMetrics.density
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF060A12.toInt()
    }

    fun setChapters(newChapters: List<YouTubeFeedParser.VideoChapterMarker>, durMs: Long) {
        chapters = newChapters
        durationMs = durMs.coerceAtLeast(0L)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val dur = durationMs
        if (dur <= 0L || chapters.size < 2) return
        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat().coerceAtLeast(left + 4f)
        val trackW = right - left
        val midY = height * 0.5f
        val halfH = 3.0f * density
        val halfW = 1.4f * density
        for (i in 1 until chapters.size) {
            val frac = (chapters[i].startMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val dx = left + frac * trackW
            canvas.drawRect(dx - halfW, midY - halfH, dx + halfW, midY + halfH, dividerPaint)
        }
    }
}
