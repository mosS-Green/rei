package com.anonymousx97.rei.service

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.anonymousx97.rei.ui.components.SlateToastTokens

/**
 * Renders a compact `WRAP_CONTENT` `TYPE_ACCESSIBILITY_OVERLAY` working pill (never full-screen):
 * non-touchable (`FLAG_NOT_FOCUSABLE | FLAG_NOT_TOUCHABLE`) spinner shown while a module callback
 * runs (>400 ms debounced or explicitly via `ctx.working()`).
 */
internal class FloatingPillOverlay(private val context: Context, private val handler: Handler) {

    // All overlay fields are mutated strictly on the main thread so queued post/remove calls
    // execute in deterministic FIFO order and can never leak a delayed working pill.
    private var workingView: View? = null
    private var workingLabelView: TextView? = null
    private var workingDelayRunnable: Runnable? = null
    private var workingWatchdogRunnable: Runnable? = null
    private var workingToken: Long = 0L
    private val pendingWorkingLabels = LinkedHashMap<String, String>()
    private val activeWorkingLabels = LinkedHashMap<String, String>()

    private fun dp(value: Int): Int = context.dp(value)

    fun scheduleWorking(ownerId: String, label: String, delayMs: Long = AUTO_WORKING_DELAY_MS) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { scheduleWorking(ownerId, label, delayMs) }
            return
        }
        val cleanLabel = label.take(40)
        if (workingView != null) {
            pendingWorkingLabels.remove(ownerId)
            activeWorkingLabels[ownerId] = cleanLabel
            workingLabelView?.text = cleanLabel
            rescheduleWorkingWatchdog()
            return
        }
        pendingWorkingLabels[ownerId] = cleanLabel
        if (workingDelayRunnable != null) return
        val token = ++workingToken
        val r = Runnable {
            if (token != workingToken) return@Runnable
            workingDelayRunnable = null
            if (pendingWorkingLabels.isEmpty()) return@Runnable
            val latestLabel = pendingWorkingLabels.values.last()
            activeWorkingLabels.putAll(pendingWorkingLabels)
            pendingWorkingLabels.clear()
            renderWorkingView(latestLabel)
        }
        workingDelayRunnable = r
        handler.postDelayed(r, delayMs.coerceAtLeast(0L))
    }

    fun showWorking(ownerId: String, label: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { showWorking(ownerId, label) }
            return
        }
        val cleanLabel = label.take(40)
        cancelWorkingDelay()
        workingToken++
        pendingWorkingLabels.remove(ownerId)
        activeWorkingLabels[ownerId] = cleanLabel
        if (workingView != null) {
            workingLabelView?.text = cleanLabel
            rescheduleWorkingWatchdog()
            return
        }
        renderWorkingView(cleanLabel)
    }

    private fun renderWorkingView(label: String) {
        removeWorkingViewOnly()
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return

        val pal = PromptStyle.palette(context)
        val spinner = CircularProgressView(
            context = context,
            trackColor = pal.surfaceVariant,
            indicatorColor = pal.primary,
            strokeDp = 2.5f
        ).apply {
            setState(0f, isIndeterminate = true)
        }
        val text = TextView(context).apply {
            this.text = label
            setTextColor(pal.onSurface)
            textSize = 12f
        }
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            elevation = dp(6).toFloat()
            setPadding(dp(12), dp(7), dp(14), dp(7))
            background = GradientDrawable().apply {
                setColor(pal.cardBg)
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1), pal.outline)
            }
            PromptStyle.disableForceDarkIfSupported(this)
            addView(spinner, LinearLayout.LayoutParams(dp(18), dp(18)))
            addView(
                text,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(8) }
            )
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(48)
            windowAnimations = 0
        }

        try {
            wm.addView(pill, params)
            workingView = pill
            workingLabelView = text
            rescheduleWorkingWatchdog()
        } catch (_: Exception) {
            workingView = null
            workingLabelView = null
        }
    }

    fun dismissWorking(ownerId: String) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { dismissWorking(ownerId) }
            return
        }
        pendingWorkingLabels.remove(ownerId)
        activeWorkingLabels.remove(ownerId)
        if (activeWorkingLabels.isEmpty()) {
            cancelWorkingWatchdog()
            removeWorkingViewOnly()
            if (pendingWorkingLabels.isEmpty()) {
                cancelWorkingDelay()
                workingToken++
            }
        } else {
            workingLabelView?.text = activeWorkingLabels.values.last()
        }
    }

    fun dismissWorkingAll() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            handler.post { dismissWorkingAll() }
            return
        }
        workingToken++
        pendingWorkingLabels.clear()
        activeWorkingLabels.clear()
        cancelWorkingDelay()
        cancelWorkingWatchdog()
        removeWorkingViewOnly()
    }

    fun dismissAll() {
        dismissWorkingAll()
    }

    private fun rescheduleWorkingWatchdog() {
        cancelWorkingWatchdog()
        val token = workingToken
        val watchdog = Runnable {
            if (token == workingToken) {
                dismissWorkingAll()
            }
        }
        workingWatchdogRunnable = watchdog
        handler.postDelayed(watchdog, WORKING_WATCHDOG_MS)
    }

    private fun cancelWorkingDelay() {
        workingDelayRunnable?.let { handler.removeCallbacks(it) }
        workingDelayRunnable = null
    }

    private fun cancelWorkingWatchdog() {
        workingWatchdogRunnable?.let { handler.removeCallbacks(it) }
        workingWatchdogRunnable = null
    }

    private fun removeWorkingViewOnly() {
        workingView?.let { view ->
            try {
                view.visibility = View.GONE
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.removeView(view)
            } catch (_: Exception) {
            }
            workingView = null
            workingLabelView = null
        }
    }

    companion object {
        const val AUTO_WORKING_DELAY_MS = 400L
        private const val WORKING_WATCHDOG_MS = 35_000L
    }
}
