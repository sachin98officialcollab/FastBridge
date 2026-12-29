package com.fastbridge

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.hypot

class CursorStripView(context: Context) : View(context) {

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = T.NEON
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = T.NEON
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x99C8FF36.toInt()
        strokeWidth = dpf(1.8f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x66C8FF36.toInt()
        strokeWidth = dpf(1.4f)
        strokeCap = Paint.Cap.ROUND
    }
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = T.NEON
        strokeWidth = dpf(2f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = T.NEON
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = T.NEON
    }

    private var glow = 0.35f
    private var glowAnim: ValueAnimator? = null

    private var active = false
    private var lastY = 0f
    private var accY = 0f
    private var scrollAcc = 0f
    private var gain = 1.0f
    private var mode = 0 // 0=none, 1=cursor Y, 2=scroll
    private var thumbPos = 0.5f

    private var rx = 0f
    private var ry = 0f
    private var rRadius = 0f
    private var rAlpha = 0f
    private var rActive = false

    private fun dpf(v: Float) = v * resources.displayMetrics.density

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    private fun animateGlow(target: Float) {
        glowAnim?.cancel()
        glowAnim = ValueAnimator.ofFloat(glow, target).apply {
            duration = 280
            interpolator = DecelerateInterpolator()
            addUpdateListener { glow = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = dpf(20f)

        bgPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(0xFF0E1311.toInt(), 0xFF090C0B.toInt(), 0xFF0B100E.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(1f, 1f, w - 1f, h - 1f, r, r, bgPaint)

        val gs = glow.coerceIn(0.25f, 1f)
        glowPaint.alpha = (32 * gs).toInt()
        glowPaint.strokeWidth = dpf(8f)
        canvas.drawRoundRect(dpf(4f), dpf(4f), w - dpf(4f), h - dpf(4f), r, r, glowPaint)

        borderPaint.alpha = (140 + 90 * gs).toInt().coerceAtMost(255)
        borderPaint.strokeWidth = dpf(1.5f)
        canvas.drawRoundRect(dpf(1.5f), dpf(1.5f), w - dpf(1.5f), h - dpf(1.5f), r, r, borderPaint)

        // Mouse icon
        val cx = w * 0.42f
        val cy = h * 0.50f
        val mw = dpf(16f)
        val mh = dpf(26f)
        val rect = RectF(cx - mw / 2f, cy - mh / 2f, cx + mw / 2f, cy + mh / 2f)
        canvas.drawRoundRect(rect, mw / 2f, mw / 2f, iconPaint)
        canvas.drawLine(cx, rect.top, cx, cy, iconPaint)
        canvas.drawLine(rect.left, cy, rect.right, cy, iconPaint)
        val wheelPaint = Paint(iconPaint).apply { color = T.NEON; strokeWidth = dpf(2.2f) }
        canvas.drawLine(cx, cy - dpf(6f), cx, cy - dpf(1f), wheelPaint)

        // Right vertical scroll track
        val tx = w - dpf(12f)
        val topY = dpf(30f)
        val botY = h - dpf(30f)
        canvas.drawLine(tx, topY, tx, botY, trackPaint)

        val cs = dpf(5f)
        canvas.drawLine(tx - cs, topY - dpf(6f), tx, topY - dpf(11f), chevronPaint)
        canvas.drawLine(tx, topY - dpf(11f), tx + cs, topY - dpf(6f), chevronPaint)

        canvas.drawLine(tx - cs, botY + dpf(6f), tx, botY + dpf(11f), chevronPaint)
        canvas.drawLine(tx, botY + dpf(11f), tx + cs, botY + dpf(6f), chevronPaint)

        val thumbY = topY + (botY - topY) * thumbPos
        canvas.drawCircle(tx, thumbY, dpf(3.2f), thumbPaint)

        if (rActive && rAlpha > 0f) {
            ripplePaint.alpha = (rAlpha * 220).toInt().coerceIn(0, 255)
            ripplePaint.strokeWidth = dpf(1.8f)
            canvas.drawCircle(rx, ry, rRadius, ripplePaint)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val hid = BridgeService.instance?.hid
        val w = width.toFloat()
        val h = height.toFloat()
        val trackZone = w - dpf(22f)

        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                active = true
                lastY = e.y
                accY = 0f; scrollAcc = 0f; gain = 1.0f
                startRipple(e.x, e.y)
                glow = 1f; invalidate()

                if (e.x >= trackZone || e.y <= dpf(26f) || e.y >= h - dpf(26f)) {
                    mode = 2
                    thumbPos = ((e.y - dpf(30f)) / (h - dpf(60f)).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    if (e.y <= dpf(26f)) hid?.sendMouse(0, 0, 0, -1)
                    else if (e.y >= h - dpf(26f)) hid?.sendMouse(0, 0, 0, 1)
                } else {
                    mode = 1
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (!active) return true
                val rawDy = e.y - lastY
                lastY = e.y
                if (mode == 1) {
                    val speed = kotlin.math.abs(rawDy)
                    val targetGain = when {
                        speed < 2f -> 0.65f
                        speed < 6f -> 1.15f
                        speed < 12f -> 1.75f
                        else -> 2.40f
                    }
                    gain = gain * 0.72f + targetGain * 0.28f
                    accY += rawDy * gain
                    val iy = accY.toInt()
                    if (iy != 0) {
                        accY -= iy
                        hid?.sendMouse(0, 0, iy)
                    }
                } else if (mode == 2) {
                    // Gentle scroll like the main trackpad
                    scrollAcc += rawDy * 0.04f
                    val steps = scrollAcc.toInt()
                    if (steps != 0) {
                        scrollAcc -= steps
                        hid?.sendMouse(0, 0, 0, steps.coerceIn(-127, 127))
                    }
                    thumbPos = ((e.y - dpf(30f)) / (h - dpf(60f)).coerceAtLeast(1f)).coerceIn(0f, 1f)
                }
                glow = 1f; invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                active = false; mode = 0
                accY = 0f; scrollAcc = 0f; gain = 1.0f
                animateGlow(0.35f)
            }
        }
        return true
    }

    private fun startRipple(x: Float, y: Float) {
        rx = x; ry = y; rRadius = dpf(6f); rAlpha = 1f; rActive = true
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 450
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val p = it.animatedValue as Float
                rRadius = dpf(6f) + dpf(38f) * p
                rAlpha = (1f - p).coerceAtLeast(0f)
                if (p >= 1f) rActive = false
                invalidate()
            }
            start()
        }
    }
}
