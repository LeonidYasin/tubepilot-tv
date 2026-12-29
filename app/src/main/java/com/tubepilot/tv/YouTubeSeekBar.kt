package com.tubepilot.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.LayerDrawable
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatSeekBar
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Single unified official YouTube-style SeekBar combining:
 * - "Most Replayed" popularity heatmap curve growing directly out of the track's top edge
 * - red played progress + gray buffered-ahead progress (`tv_player_seekbar`)
 * - crisp chapter boundary notches directly along the progress track
 * - playhead thumb & active heatmap dot
 */
class YouTubeSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle
) : AppCompatSeekBar(context, attrs, defStyleAttr) {

    private var chapters: List<YouTubeFeedParser.VideoChapterMarker> = emptyList()
    private var heatmap: List<YouTubeFeedParser.HeatmapPoint> = emptyList()
    private var durationMs: Long = 0L
    private var positionMs: Long = 0L
    private var isScrubbingOrFocused: Boolean = false
    private var hasHeatmapApplied: Boolean = false

    private val density = resources.displayMetrics.density

    private val heatFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x42CBD5E1
    }
    private val heatPlayedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x66EF4444
    }
    private val heatStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = 0xB8CBD5E1.toInt()
    }
    private val peakStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        color = 0xFFFACC15.toInt()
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

    fun setTimelineData(
        newChapters: List<YouTubeFeedParser.VideoChapterMarker>,
        newHeatmap: List<YouTubeFeedParser.HeatmapPoint>,
        posMs: Long,
        durMs: Long,
        focused: Boolean
    ) {
        chapters = newChapters
        heatmap = newHeatmap
        positionMs = posMs.coerceAtLeast(0L)
        durationMs = durMs.coerceAtLeast(0L)
        isScrubbingOrFocused = focused

        val wantHeat = newHeatmap.size >= 2
        if (wantHeat != hasHeatmapApplied) {
            hasHeatmapApplied = wantHeat
            val topPx = ((if (wantHeat) 18f else 3f) * density).roundToInt()
            val botPx = ((if (wantHeat) 4f else 3f) * density).roundToInt()
            val hPx = ((if (wantHeat) 38f else 22f) * density).roundToInt()
            setPadding(paddingLeft, topPx, paddingRight, botPx)
            layoutParams?.let { lp ->
                if (lp.height != hPx) {
                    lp.height = hPx
                    layoutParams = lp
                }
            }
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val dur = durationMs
        val bgBounds = (progressDrawable as? LayerDrawable)
            ?.findDrawableByLayerId(android.R.id.background)
            ?.bounds
        val trackLeft = if (bgBounds != null && !bgBounds.isEmpty) {
            paddingLeft + bgBounds.left.toFloat()
        } else {
            paddingLeft.toFloat()
        }
        val trackRight = if (bgBounds != null && !bgBounds.isEmpty) {
            paddingLeft + bgBounds.right.toFloat()
        } else {
            (width - paddingRight).toFloat().coerceAtLeast(trackLeft + 4f)
        }
        val trackTop = if (bgBounds != null && !bgBounds.isEmpty) {
            paddingTop + bgBounds.top.toFloat()
        } else {
            paddingTop + 6f * density
        }
        val trackBottom = if (bgBounds != null && !bgBounds.isEmpty) {
            paddingTop + bgBounds.bottom.toFloat()
        } else {
            (height - paddingBottom - 6f * density).coerceAtLeast(trackTop + 2f * density)
        }
        val trackW = (trackRight - trackLeft).coerceAtLeast(4f)
        val fracMax = max.coerceAtLeast(1).toFloat()
        val thumbFrac = if (dur > 0L) {
            (positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        } else {
            (progress.toFloat() / fracMax).coerceIn(0f, 1f)
        }
        val playX = trackLeft + thumbFrac * trackW

        // 1. Draw "Most Replayed" popularity curve growing directly out of the SeekBar's top edge
        if (dur > 0L && heatmap.size >= 2) {
            val graphBottom = (trackTop + 0.5f * density).coerceAtLeast(4f)
            val graphTop = 2f * density
            val graphAmp = (graphBottom - graphTop).coerceAtLeast(4f)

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

            canvas.save()
            canvas.clipRect(trackLeft, 0f, playX, graphBottom + 1f)
            canvas.drawPath(fillPath, heatPlayedFillPaint)
            canvas.restore()

            canvas.drawPath(
                strokePath,
                if (isScrubbingOrFocused || isFocused || isPressed) peakStrokePaint else heatStrokePaint
            )

            val curIntensity = YouTubeFeedParser.findHeatmapIntensity(heatmap, positionMs)
            if (curIntensity != null && (isScrubbingOrFocused || isFocused || isPressed)) {
                val dotY = graphBottom - (curIntensity.coerceIn(0f, 1f) * graphAmp)
                canvas.drawCircle(playX, dotY, 2.8f * density, playheadDotPaint)
            }
        }

        // 2. Draw standard red/gray SeekBar track + buffer + playhead thumb right along graphBottom
        super.onDraw(canvas)

        // 3. Draw chapter boundary notches along the track itself (keeping clear of the thumb)
        if (dur > 0L && chapters.size >= 2) {
            val halfW = 1.3f * density
            val padY = 0.5f * density
            val thumbClearPx = 6f * density
            for (i in 1 until chapters.size) {
                val frac = (chapters[i].startMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                val dx = trackLeft + frac * trackW
                if (abs(dx - playX) > thumbClearPx) {
                    canvas.drawRect(
                        dx - halfW,
                        trackTop - padY,
                        dx + halfW,
                        trackBottom + padY,
                        dividerPaint
                    )
                }
            }
        }
    }
}
