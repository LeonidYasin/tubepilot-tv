package com.tubepilot.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

/**
 * Renders YouTube desktop-style popularity ("Most Replayed") heatmap curve and chapter
 * segment dividers directly above the player SeekBar track, aligned 1:1 with the thumb range.
 */
class TimelineMarkersView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var chapters: List<YouTubeFeedParser.VideoChapterMarker> = emptyList()
    private var heatmap: List<YouTubeFeedParser.HeatmapPoint> = emptyList()
    private var durationMs: Long = 0L
    private var positionMs: Long = 0L
    private var isScrubbingOrFocused: Boolean = false

    private val density = resources.displayMetrics.density
    private val sideInsetPx = 12f * density

    private val heatFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x48CBD5E1.toInt()
    }
    private val heatPlayedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x66EF4444.toInt()
    }
    private val heatStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = 0xCCB8C4D4.toInt()
    }
    private val peakStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
        color = 0xFFFACC15.toInt()
    }
    private val chapterBarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x55475569.toInt()
    }
    private val activeChapterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF38BDF8.toInt()
    }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF060A12.toInt()
    }
    private val playheadDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFACC15.toInt()
    }

    private val fillPath = Path()
    private val strokePath = Path()

    fun setMarkers(
        newChapters: List<YouTubeFeedParser.VideoChapterMarker>,
        newHeatmap: List<YouTubeFeedParser.HeatmapPoint>
    ) {
        chapters = newChapters
        heatmap = newHeatmap
        updateCompactVisibility()
        invalidate()
    }

    fun setPlaybackState(posMs: Long, durMs: Long, focused: Boolean) {
        positionMs = posMs.coerceAtLeast(0L)
        durationMs = durMs.coerceAtLeast(0L)
        isScrubbingOrFocused = focused
        updateCompactVisibility()
        invalidate()
    }

    private fun updateCompactVisibility() {
        visibility = if (heatmap.isNotEmpty() || chapters.size >= 2) VISIBLE else GONE
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val dur = durationMs
        if (dur <= 0L) return
        val w = width.toFloat()
        val h = height.toFloat()
        val trackLeft = sideInsetPx
        val trackRight = (w - sideInsetPx).coerceAtLeast(trackLeft + 4f)
        val trackW = trackRight - trackLeft
        val stripBottom = h - 1f * density
        val chapterH = 3.5f * density
        val graphBottom = (stripBottom - chapterH - 2f * density).coerceAtLeast(chapterH + 2f)
        val graphTop = 2f * density
        val graphAmp = (graphBottom - graphTop).coerceAtLeast(4f)

        // 1. Draw popularity ("Most Replayed") heatmap curve if available
        if (heatmap.size >= 2) {
            fillPath.reset()
            strokePath.reset()
            fillPath.moveTo(trackLeft, graphBottom)

            var prevX = trackLeft
            var prevY = graphBottom - (heatmap.first().intensity.coerceIn(0f, 1f) * graphAmp)
            fillPath.lineTo(prevX, prevY)
            strokePath.moveTo(prevX, prevY)

            for (i in 1 until heatmap.size) {
                val pt = heatmap[i]
                val midMs = pt.startMs + pt.durationMs / 2L
                val frac = (midMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                val x = trackLeft + frac * trackW
                val y = graphBottom - (pt.intensity.coerceIn(0f, 1f) * graphAmp)
                val cx = (prevX + x) * 0.5f
                fillPath.cubicTo(cx, prevY, cx, y, x, y)
                strokePath.cubicTo(cx, prevY, cx, y, x, y)
                prevX = x
                prevY = y
            }
            fillPath.lineTo(trackRight, graphBottom)
            fillPath.close()

            canvas.drawPath(fillPath, heatFillPaint)

            // Clip played portion in subtle red/gold accent
            val playFrac = (positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            val playX = trackLeft + playFrac * trackW
            canvas.save()
            canvas.clipRect(trackLeft, 0f, playX, graphBottom + 1f)
            canvas.drawPath(fillPath, heatPlayedFillPaint)
            canvas.restore()

            canvas.drawPath(
                strokePath,
                if (isScrubbingOrFocused) peakStrokePaint else heatStrokePaint
            )

            // Draw bright marker dot along curve at current playback/scrub position
            val curIntensity = YouTubeFeedParser.findHeatmapIntensity(heatmap, positionMs)
            if (curIntensity != null && isScrubbingOrFocused) {
                val dotY = graphBottom - (curIntensity.coerceIn(0f, 1f) * graphAmp)
                canvas.drawCircle(playX, dotY, 3.2f * density, playheadDotPaint)
            }
        }

        // 2. Draw chapter segments & boundary notches along the bottom edge
        if (chapters.size >= 2) {
            val topY = stripBottom - chapterH
            canvas.drawRect(trackLeft, topY, trackRight, stripBottom, chapterBarPaint)

            val active = YouTubeFeedParser.findActiveChapter(chapters, positionMs)
            if (active != null) {
                val (idx, ch) = active
                val startFrac = (ch.startMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                val nextStartMs = chapters.getOrNull(idx + 1)?.startMs ?: dur
                val endFrac = (nextStartMs.toFloat() / dur.toFloat()).coerceIn(startFrac, 1f)
                activeChapterPaint.color = if (isScrubbingOrFocused) 0xFFFACC15.toInt() else 0xFF38BDF8.toInt()
                canvas.drawRect(
                    trackLeft + startFrac * trackW,
                    topY,
                    trackLeft + endFrac * trackW,
                    stripBottom,
                    activeChapterPaint
                )
            }

            val halfDiv = 1.4f * density
            for (i in 1 until chapters.size) {
                val frac = (chapters[i].startMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                val dx = trackLeft + frac * trackW
                canvas.drawRect(dx - halfDiv, topY - 2f * density, dx + halfDiv, stripBottom + 1f, dividerPaint)
            }
        }
    }
}
