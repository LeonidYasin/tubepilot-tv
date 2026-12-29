package com.tubepilot.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.LayerDrawable
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatSeekBar
import kotlin.math.roundToInt

/**
 * Single unified official YouTube TV SeekBar combining:
 * - "Most Replayed" popularity curve anchored directly on the SeekBar's track edge
 * - segmented chapter bars separated by real gaps (thickening the active chapter on focus, matching YouTube)
 * - gray buffered-ahead progress + YouTube red played progress inside each segment
 * - playhead thumb & active heatmap peak indicator
 */
class YouTubeSeekBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = androidx.appcompat.R.attr.seekBarStyle
) : AppCompatSeekBar(context, attrs, defStyleAttr) {

    data class ChapterSegment(
        val startFrac: Float,
        val endFrac: Float,
        val startMs: Long,
        val endMs: Long
    )

    private var chapters: List<YouTubeFeedParser.VideoChapterMarker> = emptyList()
    private var heatmap: List<YouTubeFeedParser.HeatmapPoint> = emptyList()
    private var durationMs: Long = 0L
    private var positionMs: Long = 0L
    private var isScrubbingOrFocused: Boolean = false
    private var hasHeatmapApplied: Boolean = false

    private val density = resources.displayMetrics.density

    private val trackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x48CBD5E1
    }
    private val trackBufPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x9AE2E8F0.toInt()
    }
    private val trackPlayedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFF0033.toInt()
    }
    private val heatFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x42CBD5E1
    }
    private val heatPlayedFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x66FF0033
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
    private val playheadDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFACC15.toInt()
    }

    private val fillPath = Path()
    private val strokePath = Path()
    private val segRect = RectF()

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
        val trackMidY = (trackTop + trackBottom) * 0.5f
        val fracMax = max.coerceAtLeast(1).toFloat()
        val thumbFrac = if (dur > 0L) {
            (positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
        } else {
            (progress.toFloat() / fracMax).coerceIn(0f, 1f)
        }
        val bufFrac = (secondaryProgress.toFloat() / fracMax).coerceIn(thumbFrac, 1f)
        val playX = trackLeft + thumbFrac * trackW
        val bufX = trackLeft + bufFrac * trackW
        val focusedNow = isScrubbingOrFocused || isFocused || isPressed

        // 1. Draw "Most Replayed" popularity curve anchored directly on the track top edge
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

            canvas.drawPath(strokePath, if (focusedNow) peakStrokePaint else heatStrokePaint)

            val curIntensity = YouTubeFeedParser.findHeatmapIntensity(heatmap, positionMs)
            if (curIntensity != null && focusedNow) {
                val dotY = graphBottom - (curIntensity.coerceIn(0f, 1f) * graphAmp)
                canvas.drawCircle(playX, dotY, 2.8f * density, playheadDotPaint)
            }
        }

        // 2. Draw segmented YouTube track bars (with genuine transparent gaps between chapters;
        //    active chapter thickens slightly on focus just like official YouTube)
        val segments = if (dur > 0L) {
            buildChapterSegments(chapters, dur)
        } else {
            listOf(ChapterSegment(0f, 1f, 0L, 1L))
        }
        val halfGap = if (segments.size > 1) 1.35f * density else 0f
        val normalHalfH = 1.9f * density
        val activeHalfH = if (focusedNow && segments.size > 1) 2.9f * density else normalHalfH

        for (i in segments.indices) {
            val seg = segments[i]
            val segLeft = (trackLeft + seg.startFrac * trackW + if (i > 0) halfGap else 0f)
            val segRight = (trackLeft + seg.endFrac * trackW - if (i < segments.lastIndex) halfGap else 0f)
            if (segRight <= segLeft + 1f) continue

            val isActiveSeg = positionMs >= seg.startMs &&
                (i == segments.lastIndex || positionMs < seg.endMs)
            val halfH = if (isActiveSeg) activeHalfH else normalHalfH
            val radius = halfH
            val topY = trackMidY - halfH
            val botY = trackMidY + halfH

            // Background
            segRect.set(segLeft, topY, segRight, botY)
            canvas.drawRoundRect(segRect, radius, radius, trackBgPaint)

            // Buffered-ahead segment slice
            val segBufRight = bufX.coerceIn(segLeft, segRight)
            if (segBufRight > segLeft + 0.5f) {
                segRect.set(segLeft, topY, segBufRight, botY)
                canvas.drawRoundRect(segRect, radius, radius, trackBufPaint)
            }

            // Played YouTube red segment slice
            val segPlayRight = playX.coerceIn(segLeft, segRight)
            if (segPlayRight > segLeft + 0.5f) {
                segRect.set(segLeft, topY, segPlayRight, botY)
                canvas.drawRoundRect(segRect, radius, radius, trackPlayedPaint)
            }
        }

        // 3. Let AbsSeekBar draw only its thumb cleanly on top (track layers are transparent)
        super.onDraw(canvas)
    }

    companion object {
        fun buildChapterSegments(
            chapters: List<YouTubeFeedParser.VideoChapterMarker>,
            durationMs: Long
        ): List<ChapterSegment> {
            if (durationMs <= 0L) return emptyList()
            if (chapters.size < 2) {
                return listOf(ChapterSegment(0f, 1f, 0L, durationMs))
            }
            val result = ArrayList<ChapterSegment>(chapters.size)
            for (i in chapters.indices) {
                val start = if (i == 0) 0L else chapters[i].startMs.coerceIn(0L, durationMs)
                val end = if (i == chapters.lastIndex) {
                    durationMs
                } else {
                    chapters[i + 1].startMs.coerceIn(start, durationMs)
                }
                if (end > start) {
                    result += ChapterSegment(
                        startFrac = (start.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
                        endFrac = (end.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f),
                        startMs = start,
                        endMs = end
                    )
                }
            }
            return if (result.isEmpty()) listOf(ChapterSegment(0f, 1f, 0L, durationMs)) else result
        }
    }
}
