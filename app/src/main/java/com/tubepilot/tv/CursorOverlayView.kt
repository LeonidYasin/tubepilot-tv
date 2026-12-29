package com.tubepilot.tv

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AttributeSet
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import java.lang.ref.WeakReference

/**
 * Virtual pointer overlay for Android TV D-Pad remotes.
 * Supports smooth movement, edge auto-scroll, tap emulation,
 * and sticky/hold Grab-and-Drag (ACTION_DOWN -> ACTION_MOVE -> ACTION_UP)
 * for manual operation of sliders, maps, and draggable UI controls.
 */
class CursorOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var cursorEnabled: Boolean = false
        set(value) {
            if (!value && isDragging) {
                releaseDrag(cancel = true)
            }
            field = value
            if (!value) stopMove()
            invalidate()
        }

    var isDragging: Boolean = false
        private set

    var showControlHint: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var targetWebViewProvider: (() -> WebView?)? = null
    var onAfterTap: ((WebView) -> Unit)? = null
    var onDragStateChanged: ((Boolean) -> Unit)? = null
    var onHitTopEdge: (() -> Boolean)? = null

    private var cursorX = -1f
    private var cursorY = -1f
    private var dirX = 0
    private var dirY = 0
    private var moveTicks = 0
    private var dragDownTimeMs = 0L
    private var dragMovedSinceGrab = false
    private val moveHandler = Handler(Looper.getMainLooper())
    private var lastInteractionMs = 0L

    private val density = resources.displayMetrics.density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FACC15")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0F172A")
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#55FACC15")
        style = Paint.Style.FILL
    }
    private val dragFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F97316")
        style = Paint.Style.FILL
    }
    private val dragHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5038BDF8")
        style = Paint.Style.FILL
    }
    private val dragRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 2.8f * density
    }
    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
    }
    private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E60F172A")
        style = Paint.Style.FILL
    }
    private val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F97316")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F8FAFC")
        textSize = 11.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val pillRect = RectF()

    private val moveRunnable = object : Runnable {
        override fun run() {
            if (!cursorEnabled || (dirX == 0 && dirY == 0)) return
            stepCursor()
            moveHandler.postDelayed(this, 16L)
        }
    }

    private fun wakeCursor() {
        lastInteractionMs = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (cursorX < 0f && w > 0 && h > 0) {
            cursorX = w / 2f
            cursorY = h / 2f
        } else if (w > 0 && h > 0) {
            cursorX = cursorX.coerceIn(0f, w.toFloat())
            cursorY = cursorY.coerceIn(0f, h.toFloat())
        }
    }

    private fun resetCenterIfNeeded() {
        if (cursorX < 0f && width > 0 && height > 0) {
            cursorX = width / 2f
            cursorY = height / 2f
        }
    }

    fun centerCursor() {
        if (isDragging) return
        if (width > 0 && height > 0) {
            cursorX = width / 2f
            cursorY = height / 2f
        } else {
            cursorX = -1f
            cursorY = -1f
        }
        wakeCursor()
    }

    private fun toWebViewCoords(webView: WebView): Pair<Float, Float> {
        val locOverlay = IntArray(2)
        val locWeb = IntArray(2)
        getLocationOnScreen(locOverlay)
        webView.getLocationOnScreen(locWeb)

        val maxX = (webView.width - 1).coerceAtLeast(1).toFloat()
        val maxY = (webView.height - 1).coerceAtLeast(1).toFloat()
        val targetX = (cursorX + locOverlay[0] - locWeb[0]).coerceIn(1f, maxX)
        val targetY = (cursorY + locOverlay[1] - locWeb[1]).coerceIn(1f, maxY)
        return targetX to targetY
    }

    private fun dispatchWebTouch(
        webView: WebView,
        downTime: Long,
        action: Int,
        x: Float,
        y: Float
    ) {
        val ev = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        webView.dispatchTouchEvent(ev)
        ev.recycle()
    }

    fun startDrag(): Boolean {
        if (!cursorEnabled || isDragging) return false
        val webView = targetWebViewProvider?.invoke() ?: return false
        resetCenterIfNeeded()
        wakeCursor()
        val (tx, ty) = toWebViewCoords(webView)
        dragDownTimeMs = SystemClock.uptimeMillis()
        dragMovedSinceGrab = false
        dispatchWebTouch(webView, dragDownTimeMs, MotionEvent.ACTION_DOWN, tx, ty)
        isDragging = true
        onDragStateChanged?.invoke(true)
        invalidate()
        return true
    }

    fun releaseDrag(cancel: Boolean = false): Boolean {
        if (!isDragging) return false
        val webView = targetWebViewProvider?.invoke()
        if (webView != null) {
            val (tx, ty) = toWebViewCoords(webView)
            dispatchWebTouch(
                webView,
                dragDownTimeMs,
                if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP,
                tx,
                ty
            )
            if (!cancel) {
                onAfterTap?.invoke(webView)
            }
        }
        isDragging = false
        dragMovedSinceGrab = false
        onDragStateChanged?.invoke(false)
        wakeCursor()
        return true
    }

    fun toggleDragAtCursor(): Boolean {
        return if (isDragging) releaseDrag(cancel = false) else startDrag()
    }

    fun consumeDragMovedFlag(): Boolean {
        val moved = dragMovedSinceGrab
        dragMovedSinceGrab = false
        return moved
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
                    val webView = targetWebViewProvider?.invoke()
                    val atPageTop = (webView == null || !webView.canScrollVertically(-1))
                    if (atPageTop && shouldExitToTopToolbar(event.keyCode, event.action, event.repeatCount, isDragging, cursorY, density)) {
                        stopMove()
                        if (onHitTopEdge?.invoke() == true) {
                            return true
                        }
                    }
                    if (event.repeatCount == 0) {
                        dirX = when (event.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> -1
                            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                            else -> 0
                        }
                        dirY = when (event.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP -> -1
                            KeyEvent.KEYCODE_DPAD_DOWN -> 1
                            else -> 0
                        }
                        moveTicks = 0
                        wakeCursor()
                        stepCursor()
                        moveHandler.removeCallbacks(moveRunnable)
                        moveHandler.postDelayed(moveRunnable, 16L)
                    }
                    return true
                } else if (event.action == KeyEvent.ACTION_UP) {
                    stopMove()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    wakeCursor()
                } else if (event.action == KeyEvent.ACTION_UP) {
                    wakeCursor()
                    if (isDragging) {
                        releaseDrag(cancel = false)
                    } else if (event.eventTime - event.downTime < 450L) {
                        dispatchTapAtCursor()
                    }
                }
                return true
            }
        }
        return false
    }

    private fun stopMove() {
        dirX = 0
        dirY = 0
        moveTicks = 0
        moveHandler.removeCallbacks(moveRunnable)
    }

    private fun stepCursor() {
        if (width <= 0 || height <= 0) return
        moveTicks++
        val densityFactor = (density / 1.5f).coerceIn(1.0f, 2.0f)
        val speed = if (isDragging) {
            (6.5f + (moveTicks * 1.4f).coerceAtMost(24f)) * densityFactor
        } else {
            (15f + (moveTicks * 3.4f).coerceAtMost(46f)) * densityFactor
        }

        val prevX = cursorX
        val prevY = cursorY
        val nextX = cursorX + dirX * speed
        val nextY = cursorY + dirY * speed

        val edgePad = 36f
        val webView = targetWebViewProvider?.invoke()

        if (isDragging) {
            cursorX = nextX.coerceIn(0f, width.toFloat())
            cursorY = nextY.coerceIn(0f, height.toFloat())
            if (cursorX != prevX || cursorY != prevY) {
                dragMovedSinceGrab = true
                if (webView != null) {
                    val (tx, ty) = toWebViewCoords(webView)
                    dispatchWebTouch(webView, dragDownTimeMs, MotionEvent.ACTION_MOVE, tx, ty)
                }
            }
        } else {
            if (dirY < 0 && nextY < edgePad && webView != null) {
                webView.scrollBy(0, -speed.toInt())
            } else if (dirY > 0 && nextY > height - edgePad && webView != null) {
                webView.scrollBy(0, speed.toInt())
            }
            if (dirX < 0 && nextX < edgePad && webView != null) {
                webView.scrollBy(-speed.toInt(), 0)
            } else if (dirX > 0 && nextX > width - edgePad && webView != null) {
                webView.scrollBy(speed.toInt(), 0)
            }
            cursorX = nextX.coerceIn(0f, width.toFloat())
            cursorY = nextY.coerceIn(0f, height.toFloat())
        }
        invalidate()
    }

    fun dispatchTapAtCursor() {
        val webView = targetWebViewProvider?.invoke() ?: return
        resetCenterIfNeeded()
        val (targetX, targetY) = toWebViewCoords(webView)

        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, targetX, targetY, 0)
        down.source = InputDevice.SOURCE_TOUCHSCREEN
        val up = MotionEvent.obtain(downTime, downTime + 45L, MotionEvent.ACTION_UP, targetX, targetY, 0)
        up.source = InputDevice.SOURCE_TOUCHSCREEN

        webView.dispatchTouchEvent(down)
        webView.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        onAfterTap?.invoke(webView)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!cursorEnabled) return
        resetCenterIfNeeded()

        val alphaFrac = if (isDragging || showControlHint) {
            1f
        } else {
            val age = SystemClock.uptimeMillis() - lastInteractionMs
            if (age > 4_000L) 0.45f else 1f
        }
        val a = (255 * alphaFrac).toInt().coerceIn(80, 255)

        if (isDragging) {
            canvas.drawCircle(cursorX, cursorY, 21f * density, dragHaloPaint)
            canvas.drawCircle(cursorX, cursorY, 15f * density, dragRingPaint)
            canvas.drawCircle(cursorX, cursorY, 6.5f * density, dragFillPaint)
            val arm = 10f * density
            canvas.drawLine(cursorX - arm, cursorY, cursorX + arm, cursorY, crosshairPaint)
            canvas.drawLine(cursorX, cursorY - arm, cursorX, cursorY + arm, crosshairPaint)
            drawHintPill(
                canvas,
                "🖐 ЗАХВАТ АКТИВЕН • Стрелки: вести • OK: отпустить • BACK: отмена",
                Color.parseColor("#F97316"),
                245
            )
        } else {
            haloPaint.alpha = (85 * alphaFrac).toInt()
            fillPaint.alpha = a
            borderPaint.alpha = a

            val haloR = 17f * density
            val dotR = 8.5f * density
            canvas.drawCircle(cursorX, cursorY, haloR, haloPaint)
            canvas.drawCircle(cursorX, cursorY, dotR, fillPaint)
            canvas.drawCircle(cursorX, cursorY, dotR, borderPaint)

            if (showControlHint) {
                drawHintPill(
                    canvas,
                    "🖱 Мышь: OK — клик • Удерж. OK — 🖐 захват • Вверх у края / BACK — выход",
                    Color.parseColor("#38BDF8"),
                    220
                )
            }
        }
    }

    private fun drawHintPill(canvas: Canvas, label: String, strokeColor: Int, bgAlpha: Int) {
        if (width < 200 || height < 120) return
        val padH = 12f * density
        val padV = 7f * density
        val textW = pillTextPaint.measureText(label)
        val maxW = (width - 24f * density).coerceAtLeast(120f)
        val pillW = (textW + padH * 2f).coerceAtMost(maxW)
        val fm = pillTextPaint.fontMetrics
        val textH = fm.descent - fm.ascent
        val pillH = textH + padV * 2f
        val left = 12f * density
        val bottom = height - 10f * density
        val top = bottom - pillH
        val right = left + pillW
        pillRect.set(left, top, right, bottom)
        pillBgPaint.alpha = bgAlpha
        pillBorderPaint.color = strokeColor
        canvas.drawRoundRect(pillRect, 14f * density, 14f * density, pillBgPaint)
        canvas.drawRoundRect(pillRect, 14f * density, 14f * density, pillBorderPaint)
        val textY = top + padV - fm.ascent
        canvas.save()
        canvas.clipRect(left + padH * 0.5f, top, right - padH * 0.5f, bottom)
        canvas.drawText(label, left + padH, textY, pillTextPaint)
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        stopMove()
        if (isDragging) {
            releaseDrag(cancel = true)
        }
        super.onDetachedFromWindow()
    }

    companion object {
        /**
         * Lets the D-Pad escape from virtual mouse mode onto the top native toolbar
         * when the cursor is already pinned at the top edge without an active drag.
         */
        internal fun shouldExitToTopToolbar(
            keyCode: Int,
            action: Int,
            repeatCount: Int,
            isDragging: Boolean,
            cursorY: Float,
            density: Float
        ): Boolean {
            if (action != KeyEvent.ACTION_DOWN || keyCode != KeyEvent.KEYCODE_DPAD_UP) return false
            if (repeatCount != 0 || isDragging) return false
            return cursorY <= 10f * density.coerceAtLeast(1f)
        }
    }
}
