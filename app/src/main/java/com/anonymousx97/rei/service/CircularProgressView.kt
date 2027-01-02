package com.anonymousx97.rei.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.provider.Settings
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight Material 3 Expressive wavy/squiggle circular progress indicator with rounded caps.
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
    private val waveAmpPx = (strokePx * 0.48f).coerceAtLeast(1.5f)
    private val arcRect = RectF()
    private val wavePath = Path()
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
        strokeJoin = Paint.Join.ROUND
        color = indicatorColor
    }

    private var progressFraction: Float = 0f
    private var indeterminate: Boolean = true
    private var spinAngle: Float = 0f
    private var wavePhase: Float = 0f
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
        if (isAttachedToWindow && !isReducedMotion()) {
            startSpinner()
        } else {
            stopSpinner()
        }
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!isReducedMotion()) startSpinner()
    }

    override fun onDetachedFromWindow() {
        stopSpinner()
        super.onDetachedFromWindow()
    }

    private fun startSpinner() {
        if (spinner != null) return
        spinner = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1_200L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                spinAngle = t * 360f
                wavePhase = t * (2f * PI.toFloat())
                invalidate()
            }
            start()
        }
    }

    private fun stopSpinner() {
        spinner?.cancel()
        spinner = null
    }

    private fun buildWavyArc(cx: Float, cy: Float, baseR: Float, startDeg: Float, sweepDeg: Float, phase: Float) {
        wavePath.reset()
        val steps = (sweepDeg / 3f).toInt().coerceIn(16, 120)
        val waves = 9f
        for (i in 0..steps) {
            val frac = i.toFloat() / steps
            val angleRad = Math.toRadians((startDeg + sweepDeg * frac).toDouble())
            val r = baseR + waveAmpPx * sin(waves * angleRad + phase).toFloat()
            val x = cx + r * cos(angleRad).toFloat()
            val y = cy + r * sin(angleRad).toFloat()
            if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val inset = strokePx / 2f + waveAmpPx + 1f
        val radius = (minOf(width, height) / 2f - inset).coerceAtLeast(2f)
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)
        canvas.drawArc(arcRect, 0f, 360f, false, trackPaint)

        val reduced = isReducedMotion()
        val phase = if (reduced) 0f else wavePhase
        if (indeterminate) {
            val start = if (reduced) -90f else spinAngle - 90f
            buildWavyArc(cx, cy, radius, start, 120f, phase)
        } else {
            val sweep = (progressFraction * 360f).coerceAtLeast(6f)
            buildWavyArc(cx, cy, radius, -90f, sweep, phase)
        }
        canvas.drawPath(wavePath, indicatorPaint)
    }
}
