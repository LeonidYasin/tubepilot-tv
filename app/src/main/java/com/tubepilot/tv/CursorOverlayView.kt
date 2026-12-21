package com.tubepilot.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import kotlin.math.min

/**
 * Lightweight on-screen virtual cursor controlled by TV D-Pad arrows with hold acceleration
 * and edge auto-scrolling for WebView targets.
 */
class CursorOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var cursorEnabled: Boolean = false
        set(value) {
            field = value
            if (!value) {
                stopMoving()
                cursorVisible = false
            } else {
                resetCenterIfNeeded()
                wakeCursor()
            }
            invalidate()
        }

    var targetWebViewProvider: (() -> WebView?)? = null
    var onAfterTap: ((WebView) -> Unit)? = null

    private var cursorX: Float = -1f
    private var cursorY: Float = -1f
    private var cursorVisible: Boolean = false

    private var dirX: Int = 0
    private var dirY: Int = 0
    private var moveTicks: Int = 0

    private val handler = Handler(Looper.getMainLooper())
    private val density = resources.displayMetrics.density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 250, 204, 21)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(245, 15, 23, 42)
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 59, 130, 246)
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
    }

    private val hideRunnable = Runnable {
        cursorVisible = false
        invalidate()
    }

    private val moveRunnable = object : Runnable {
        override fun run() {
            if (!cursorEnabled || (dirX == 0 && dirY == 0)) return
            moveTicks += 1
            val baseStep = 9f * density
            val accel = min(3.2f, 1f + moveTicks * 0.14f)
            val dx = dirX * baseStep * accel
            val dy = dirY * baseStep * accel
            stepCursor(dx, dy)
            handler.postDelayed(this, 24L)
        }
    }

    private fun resetCenterIfNeeded() {
        if (width > 0 && height > 0 && (cursorX < 0f || cursorY < 0f)) {
            cursorX = width / 2f
            cursorY = height / 2f
        }
    }

    private fun wakeCursor() {
        cursorVisible = true
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 10_000L)
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (!cursorEnabled) return false
        resetCenterIfNeeded()
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val nx = when (event.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> -1
                        KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                        else -> 0
                    }
                    val ny = when (event.keyCode) {
                        KeyEvent.KEYCODE_DPAD_UP -> -1
                        KeyEvent.KEYCODE_DPAD_DOWN -> 1
                        else -> 0
                    }
                    if (event.repeatCount == 0 || dirX != nx || dirY != ny) {
                        dirX = nx
                        dirY = ny
                        moveTicks = 0
                        handler.removeCallbacks(moveRunnable)
                        wakeCursor()
                        stepCursor(dirX * 11f * density, dirY * 11f * density)
                        handler.postDelayed(moveRunnable, 120L)
                    }
                } else if (event.action == KeyEvent.ACTION_UP) {
                    stopMoving()
                }
                return true
            }

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> {
                if (event.action == KeyEvent.ACTION_UP && event.eventTime - event.downTime < 500L) {
                    wakeCursor()
                    dispatchTapAtCursor()
                }
                return true
            }
        }
        return false
    }

    fun stopMoving() {
        dirX = 0
        dirY = 0
        moveTicks = 0
        handler.removeCallbacks(moveRunnable)
    }

    private fun stepCursor(dx: Float, dy: Float) {
        if (width <= 0 || height <= 0) return
        val margin = 4f * density
        val maxX = width - margin
        val maxY = height - margin

        val nextX = cursorX + dx
        val nextY = cursorY + dy

        val webView = targetWebViewProvider?.invoke()
        if (webView != null) {
            val edgeThreshold = 42f * density
            if (nextY >= height - edgeThreshold && dy > 0f) {
                webView.scrollBy(0, (24f * density).toInt())
            } else if (nextY <= edgeThreshold && dy < 0f) {
                webView.scrollBy(0, (-24f * density).toInt())
            }
            if (nextX >= width - edgeThreshold && dx > 0f) {
                webView.scrollBy((18f * density).toInt(), 0)
            } else if (nextX <= edgeThreshold && dx < 0f) {
                webView.scrollBy((-18f * density).toInt(), 0)
            }
        }

        cursorX = nextX.coerceIn(margin, maxX)
        cursorY = nextY.coerceIn(margin, maxY)
        wakeCursor()
        invalidate()
    }

    fun dispatchTapAtCursor() {
        val webView = targetWebViewProvider?.invoke() ?: return
        resetCenterIfNeeded()
        val locOverlay = IntArray(2)
        val locWeb = IntArray(2)
        getLocationOnScreen(locOverlay)
        webView.getLocationOnScreen(locWeb)

        val targetX = (cursorX + locOverlay[0] - locWeb[0]).coerceIn(0f, webView.width.toFloat())
        val targetY = (cursorY + locOverlay[1] - locWeb[1]).coerceIn(0f, webView.height.toFloat())

        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, targetX, targetY, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        val up = MotionEvent.obtain(downTime, downTime + 45L, MotionEvent.ACTION_UP, targetX, targetY, 0).apply {
            source = InputDevice.SOURCE_TOUCHSCREEN
        }
        webView.requestFocus()
        webView.dispatchTouchEvent(down)
        webView.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        handler.postDelayed({ onAfterTap?.invoke(webView) }, 120L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!cursorEnabled || !cursorVisible || cursorX < 0f || cursorY < 0f) return
        val r = 10f * density
        canvas.drawCircle(cursorX, cursorY, r + 3.5f * density, haloPaint)
        canvas.drawCircle(cursorX, cursorY, r, fillPaint)
        canvas.drawCircle(cursorX, cursorY, r, borderPaint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacksAndMessages(null)
    }
}
