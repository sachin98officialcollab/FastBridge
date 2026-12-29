package com.fastbridge

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.hypot

class TrackpadView(context: Context) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = T.NEON
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = T.NEON
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private var glow = 0.3f
    private var glowAnimator: ValueAnimator? = null
    private val handler = Handler(Looper.getMainLooper())

    private var downTime = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var moved = 0f
    private var twoFinger = false
    private var isDragging = false
    private var scrollAccum = 0f
    private var lastTwoY = 0f
    private var lastTapTime = 0L

    private var accX = 0f
    private var accY = 0f
    private var gain = 1.0f

    private var rx = 0f
    private var ry = 0f
    private var rRadius = 0f
    private var rAlpha = 0f
    private var rActive = false

    private val dragRunnable = Runnable {
        if (downTime > 0 && !twoFinger && moved < dpf(14f) && !isDragging) {
            isDragging = true
            BridgeService.instance?.hid?.sendMouse(1, 0, 0)
            glow = 1f
            invalidate()
        }
    }

    private fun dpf(v: Float) = v * resources.displayMetrics.density

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    private fun animateGlow(target: Float) {
        glowAnimator?.cancel()
        glowAnimator = ValueAnimator.ofFloat(glow, target).apply {
            duration = 300
            interpolator = DecelerateInterpolator()
            addUpdateListener { glow = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = dpf(22f)

        bgPaint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(0xFF0E1311.toInt(), 0xFF090C0B.toInt(), 0xFF0B100E.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, r, r, bgPaint)

        val gs = glow.coerceIn(0.2f, 1f)
        borderPaint.color = T.NEON
        borderPaint.alpha = (36 * gs).toInt()
        borderPaint.strokeWidth = dpf(10f)
        canvas.drawRoundRect(dpf(5f), dpf(5f), w - dpf(5f), h - dpf(5f), r, r, borderPaint)

        borderPaint.alpha = (80 * gs).toInt()
        borderPaint.strokeWidth = dpf(4f)
        canvas.drawRoundRect(dpf(3f), dpf(3f), w - dpf(3f), h - dpf(3f), r, r, borderPaint)

        borderPaint.alpha = (150 + 90 * gs).toInt().coerceAtMost(255)
        borderPaint.strokeWidth = dpf(1.5f)
        canvas.drawRoundRect(dpf(1.5f), dpf(1.5f), w - dpf(1.5f), h - dpf(1.5f), r, r, borderPaint)

        if (rActive && rAlpha > 0f) {
            ripplePaint.alpha = (rAlpha * 220).toInt().coerceIn(0, 255)
            ripplePaint.strokeWidth = dpf(2f)
            canvas.drawCircle(rx, ry, rRadius, ripplePaint)
            ripplePaint.alpha = (rAlpha * 70).toInt().coerceIn(0, 255)
            ripplePaint.strokeWidth = dpf(8f)
            canvas.drawCircle(rx, ry, rRadius * 0.9f, ripplePaint)
        }

        hintPaint.textSize = dpf(11f)
        hintPaint.color = if (isDragging) T.NEON else 0x668A968C.toInt()
        canvas.drawText(if (isDragging) "DRAGGING" else "TRACKPAD", w / 2f, h / 2f, hintPaint)

        hintPaint.textSize = dpf(10f)
        hintPaint.color = 0x558A968C.toInt()
        if (!isDragging) {
            canvas.drawText("TAP • DOUBLE-TAP • LONG-PRESS DRAG • 2-FINGER SCROLL", w / 2f, h / 2f + dpf(22f), hintPaint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val hid = BridgeService.instance?.hid
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = e.x; lastY = e.y
                downTime = System.currentTimeMillis()
                moved = 0f; twoFinger = false; isDragging = false
                scrollAccum = 0f; accX = 0f; accY = 0f; gain = 1.0f
                startRipple(e.x, e.y)
                handler.postDelayed(dragRunnable, 340)
                glow = 1f; invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount >= 2) {
                    twoFinger = true
                    handler.removeCallbacks(dragRunnable)
                    if (isDragging) { hid?.sendMouse(0, 0, 0); isDragging = false }
                    lastTwoY = (e.getY(0) + e.getY(1)) / 2f
                    scrollAccum = 0f; accX = 0f; accY = 0f
                    glow = 1f; invalidate()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (twoFinger && e.pointerCount >= 2) {
                    val avgY = (e.getY(0) + e.getY(1)) / 2f
                    val dy = avgY - lastTwoY
                    lastTwoY = avgY
                    // Gentle discrete wheel scrolling (tuned: ~1 tick per 24px finger move)
                    scrollAccum += dy * 0.04f
                    val steps = scrollAccum.toInt()
                    if (steps != 0) {
                        scrollAccum -= steps
                        hid?.sendMouse(0, 0, 0, steps.coerceIn(-127, 127))
                    }
                } else {
                    val rawDx = e.x - lastX
                    val rawDy = e.y - lastY
                    lastX = e.x; lastY = e.y
                    val speed = hypot(rawDx, rawDy)
                    moved += speed
                    if (moved > dpf(14f)) handler.removeCallbacks(dragRunnable)

                    // Speed-adaptive cursor gain:
                    // slow = precise, fast swipe = crosses Mac screen in ~1 swipe
                    val targetGain = when {
                        speed < 3f -> 0.65f
                        speed < 10f -> 1.15f
                        speed < 20f -> 1.75f
                        else -> 2.50f
                    }
                    gain = gain * 0.72f + targetGain * 0.28f

                    accX += rawDx * gain
                    accY += rawDy * gain
                    val ix = accX.toInt()
                    val iy = accY.toInt()
                    if (ix != 0 || iy != 0) {
                        accX -= ix
                        accY -= iy
                        hid?.sendMouse(if (isDragging) 1 else 0, ix, iy)
                    }
                }
                glow = 1f; invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(dragRunnable)
                val now = System.currentTimeMillis()
                val dur = now - downTime
                if (isDragging) {
                    hid?.sendMouse(0, 0, 0); isDragging = false
                } else if (!twoFinger && e.actionMasked == MotionEvent.ACTION_UP && dur < 260 && moved < dpf(14f)) {
                    if (now - lastTapTime < 300) {
                        hid?.sendDoubleClick(); lastTapTime = 0L; startRipple(e.x, e.y)
                    } else {
                        hid?.sendMouse(1, 0, 0); hid?.sendMouse(0, 0, 0)
                        lastTapTime = now; startRipple(e.x, e.y)
                    }
                }
                downTime = 0; twoFinger = false
                accX = 0f; accY = 0f; scrollAccum = 0f; gain = 1.0f
                animateGlow(0.3f)
            }
        }
        return true
    }

    private fun startRipple(x: Float, y: Float) {
        rx = x; ry = y; rRadius = dpf(8f); rAlpha = 1f; rActive = true
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val p = it.animatedValue as Float
                rRadius = dpf(8f) + dpf(70f) * p
                rAlpha = (1f - p).coerceAtLeast(0f)
                if (p >= 1f) rActive = false
                invalidate()
            }
            start()
        }
    }
}
