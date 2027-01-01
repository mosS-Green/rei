package com.anonymousx97.rei.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * Lightweight Material 3 Expressive circular progress indicator with rounded caps.
 * Supports determinate (0..100%) and indeterminate spinning modes while respecting
 * the system reduced-motion setting (`ANIMATOR_DURATION_SCALE == 0`).
 */
internal class CircularProgressView(
    context: Context,
    private val trackColor: Int,
    private val indicatorColor: Int,
    strokeDp: Float = 3.5f
) : View(context) {

    private val strokePx = context.dp(strokeDp.toInt().coerceAtLeast(2)).toFloat()
    private val arcRect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        strokeCap = Paint.Cap.ROUND
        color = trackColor
    }
    private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        strokeCap = Paint.Cap.ROUND
        color = indicatorColor
    }

    private var progressFraction: Float = 0f
    private var indeterminate: Boolean = true
    private var spinAngle: Float = 0f
    private var spinner: ValueAnimator? = null

    private fun isReducedMotion(): Boolean = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    } catch (_: Exception) {
        false
    }

    fun setState(fraction: Float, isIndeterminate: Boolean) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (progressFraction == clamped && indeterminate == isIndeterminate) return
        progressFraction = clamped
        indeterminate = isIndeterminate
        if (indeterminate && isAttachedToWindow && !isReducedMotion()) {
            startSpinner()
        } else {
            stopSpinner()
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (indeterminate && !isReducedMotion()) startSpinner()
    }

    override fun onDetachedFromWindow() {
        stopSpinner()
        super.onDetachedFromWindow()
    }

    private fun startSpinner() {
        if (spinner != null) return
        spinner = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 1_100L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                spinAngle = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopSpinner() {
        spinner?.cancel()
        spinner = null
    }

    override fun onDraw(canvas: Canvas) {
        val inset = strokePx / 2f + 1f
        arcRect.set(inset, inset, width - inset, height - inset)
        canvas.drawArc(arcRect, 0f, 360f, false, trackPaint)
        if (indeterminate) {
            val start = if (isReducedMotion()) -90f else spinAngle - 90f
            canvas.drawArc(arcRect, start, 100f, false, indicatorPaint)
        } else {
            val sweep = (progressFraction * 360f).coerceAtLeast(4f)
            canvas.drawArc(arcRect, -90f, sweep, false, indicatorPaint)
        }
    }
}
