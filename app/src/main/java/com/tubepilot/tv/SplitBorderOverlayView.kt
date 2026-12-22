package com.tubepilot.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * Draws crisp frame borders over active and inactive split-screen WebView panes using Canvas
 * so multi-pane focus highlight is always rendered reliably above WebView surfaces.
 */
class SplitBorderOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    data class PaneDecoration(
        val rect: SplitLayoutPlanner.PaneRect,
        val active: Boolean,
        val label: String
    )

    private val dp = resources.displayMetrics.density
    private val activeStrokePx = (3f * dp).coerceAtLeast(3f)
    private val inactiveStrokePx = (1.5f * dp).coerceAtLeast(2f)

    private val activeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = activeStrokePx
        color = 0xFFFACC15.toInt()
    }

    private val inactiveBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = inactiveStrokePx
        color = 0xFF475569.toInt()
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * dp
        isFakeBoldText = true
    }

    private var panes: List<PaneDecoration> = emptyList()

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
    }

    fun setPanes(newPanes: List<PaneDecoration>) {
        panes = newPanes
        visibility = if (newPanes.size > 1) VISIBLE else GONE
        invalidate()
    }

    fun currentCount(): Int = panes.size

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (panes.size <= 1) return

        val padH = 6f * dp
        val badgeH = 18f * dp
        val radius = 5f * dp

        panes.forEach { pane ->
            val r = pane.rect
            val paint = if (pane.active) activeBorderPaint else inactiveBorderPaint
            val inset = paint.strokeWidth / 2f
            val left = r.left + inset
            val top = r.top + inset
            val right = (r.left + r.width) - inset
            val bottom = (r.top + r.height) - inset
            if (right > left && bottom > top) {
                canvas.drawRect(left, top, right, bottom, paint)
            }

            if (pane.label.isNotBlank()) {
                val tw = badgeTextPaint.measureText(pane.label)
                val bw = tw + padH * 2f
                val bx = (r.left + r.width - bw - 6f * dp).coerceAtLeast(r.left + 4f * dp)
                val by = r.top + 4f * dp
                if (pane.active) {
                    badgeBgPaint.color = 0xEEFACC15.toInt()
                    badgeTextPaint.color = 0xFF0F172A.toInt()
                } else {
                    badgeBgPaint.color = 0xCC1E293B.toInt()
                    badgeTextPaint.color = 0xFFE2E8F0.toInt()
                }
                canvas.drawRoundRect(bx, by, bx + bw, by + badgeH, radius, radius, badgeBgPaint)
                val baseline = by + (badgeH / 2f) - ((badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f)
                canvas.drawText(pane.label, bx + padH, baseline, badgeTextPaint)
            }
        }
    }
}
