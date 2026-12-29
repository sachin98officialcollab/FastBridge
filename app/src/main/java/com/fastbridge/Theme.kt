package com.fastbridge

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.HapticFeedbackConstants
import android.view.View

object T {
    const val BG = 0xFF080A09.toInt()
    const val SURFACE = 0xFF111513.toInt()
    const val SURFACE_2 = 0xFF171D1A.toInt()
    const val SURFACE_3 = 0xFF202823.toInt()
    const val NEON = 0xFFC8FF36.toInt()
    const val NEON_STROKE = 0x55C8FF36
    const val TEXT = 0xFFF2F7F0.toInt()
    const val TEXT_DIM = 0xFF8A968C.toInt()
    const val RED = 0xFFFF5A5F.toInt()
    const val AMBER = 0xFFFFB020.toInt()
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

private fun dm(): Float = android.content.res.Resources.getSystem().displayMetrics.density

fun rounded(color: Int, radiusDp: Float, strokeColor: Int? = null, strokeDp: Float = 1f): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusDp * dm()
        if (strokeColor != null) setStroke((strokeDp * dm()).toInt().coerceAtLeast(1), strokeColor)
    }

fun rippleDrawable(content: GradientDrawable, ripple: Int = 0x66C8FF36): RippleDrawable =
    RippleDrawable(ColorStateList.valueOf(ripple), content, null)

fun View.haptic(t: Int = HapticFeedbackConstants.KEYBOARD_TAP) {
    try { performHapticFeedback(t) } catch (_: Exception) {}
}

fun medium(): Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
