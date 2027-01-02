package com.anonymousx97.rei.service

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.anonymousx97.rei.mem.MemStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Minimal, non-focusable floating overlay host for plugins (`sdk.overlay.*`).
 *
 * Uses `TYPE_APPLICATION_OVERLAY` when `SYSTEM_ALERT_WINDOW` is granted and falls back to
 * `TYPE_ACCESSIBILITY_OVERLAY` when hosted by `AssistantService`. Styled with Material 3
 * Expressive shape contrast (`28dp` container / `999dp` pill buttons, `48dp` touch targets)
 * and dynamic accent color on API 31+.
 */
internal class PluginOverlay(
    private val context: Context,
    private val handler: Handler,
    private val memStore: MemStore,
    private val onAction: (overlayId: String, eventKind: String, actionId: String) -> Unit
) {
    private class Entry(
        val id: String,
        val root: LinearLayout,
        val params: WindowManager.LayoutParams,
        val progress: CircularProgressView,
        val titleView: TextView,
        val subtitleView: TextView,
        val itemsScroll: HorizontalScrollView,
        val itemsRow: LinearLayout,
        val buttonsRow: LinearLayout,
        var dismissOnAction: Boolean,
        var hasDismissCb: Boolean,
        var watchdog: Runnable? = null
    )

    private val entries = LinkedHashMap<String, Entry>()

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 60_000L
        private const val MIN_TIMEOUT_MS = 5_000L
        private const val MAX_TIMEOUT_MS = 300_000L
        private const val MAX_BUTTONS = 3
        private const val MAX_ITEMS = 24
        private const val MAX_CONCURRENT = 3

        fun canDrawOverlays(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    Settings.canDrawOverlays(context)
                } catch (_: Exception) {
                    false
                }
            } else {
                true
            }
    }

    private fun dp(value: Int): Int = context.dp(value)

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && canDrawOverlays(context)) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        }

    fun show(specJson: String, anchorBounds: PromptStyle.PromptAnchor? = null): Boolean {
        val spec = try {
            JSONObject(specJson)
        } catch (_: Exception) {
            return false
        }
        val id = spec.optString("id", "").trim().take(64)
        if (id.isEmpty()) return false

        handler.post { showOnMain(id, spec, anchorBounds) }
        return true
    }

    fun dismiss(overlayId: String) {
        handler.post { removeEntry(overlayId, notifyDismiss = false) }
    }

    fun dismissAll() {
        handler.post {
            val ids = entries.keys.toList()
            for (id in ids) removeEntry(id, notifyDismiss = false)
        }
    }

    private fun showOnMain(id: String, spec: JSONObject, anchorBounds: PromptStyle.PromptAnchor?) {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val pal = PromptStyle.palette(context)
        val accent = resolveAccentColor(pal.primary)
        val onAccent = if (isColorDark(accent)) Color.WHITE else Color.BLACK

        val existing = entries[id]
        val entry = existing ?: createEntry(id, pal, accent).also { created ->
            while (entries.size >= MAX_CONCURRENT) {
                val oldest = entries.keys.firstOrNull() ?: break
                removeEntry(oldest, notifyDismiss = true)
            }
            entries[id] = created
        }

        entry.dismissOnAction = spec.optBoolean("dismiss_on_action", true)
        entry.hasDismissCb = spec.optBoolean("has_dismiss", false)

        val title = spec.optString("title", "").trim()
        val subtitle = spec.optString("subtitle", "").trim()
        entry.titleView.text = title
        entry.titleView.visibility = if (title.isNotEmpty()) View.VISIBLE else View.GONE
        entry.subtitleView.text = subtitle
        entry.subtitleView.visibility = if (subtitle.isNotEmpty()) View.VISIBLE else View.GONE

        val progObj = spec.optJSONObject("progress")
        if (progObj != null) {
            val max = progObj.optDouble("max", 100.0).coerceAtLeast(1.0)
            val cur = progObj.optDouble("current", 0.0).coerceIn(0.0, max)
            val indet = progObj.optBoolean("indeterminate", false)
            entry.progress.setState((cur / max).toFloat(), indet)
            entry.progress.visibility = View.VISIBLE
        } else {
            entry.progress.visibility = View.GONE
        }

        bindItems(entry, spec.optJSONArray("items"), pal)
        bindButtons(entry, spec.optJSONArray("buttons"), pal, accent, onAccent)

        val anchor = spec.optString("anchor", "bottom").lowercase()
        applyLayoutParams(entry.params, anchor, anchorBounds)

        if (existing == null) {
            try {
                wm.addView(entry.root, entry.params)
            } catch (_: Exception) {
                entries.remove(id)
                return
            }
        } else {
            try {
                wm.updateViewLayout(entry.root, entry.params)
            } catch (_: Exception) {
            }
        }

        val timeoutMs = spec.optLong("timeout_ms", DEFAULT_TIMEOUT_MS)
            .coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        entry.watchdog?.let { handler.removeCallbacks(it) }
        val r = Runnable { removeEntry(id, notifyDismiss = true) }
        entry.watchdog = r
        handler.postDelayed(r, timeoutMs)
    }

    private fun createEntry(id: String, pal: PromptStyle.Palette, accent: Int): Entry {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dp(8).toFloat()
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(pal.cardBg)
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), pal.outline)
            }
            PromptStyle.disableForceDarkIfSupported(this)
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val progress = CircularProgressView(
            context = context,
            trackColor = pal.surfaceVariant,
            indicatorColor = accent,
            strokeDp = 3f
        ).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(12) }
            visibility = View.GONE
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleView = TextView(context).apply {
            setTextColor(pal.onSurface)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val subtitleView = TextView(context).apply {
            setTextColor(pal.onSurfaceVariant)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(titleView)
        textCol.addView(subtitleView)
        val closeBtn = TextView(context).apply {
            text = "✕"
            setTextColor(pal.onSurfaceVariant)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            contentDescription = "Dismiss overlay"
            minimumWidth = dp(40)
            minimumHeight = dp(40)
            setOnClickListener { removeEntry(id, notifyDismiss = true) }
        }
        headerRow.addView(progress)
        headerRow.addView(textCol)
        headerRow.addView(closeBtn)
        root.addView(headerRow)

        val itemsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val itemsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(itemsRow)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        root.addView(itemsScroll)

        val buttonsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        root.addView(buttonsRow)

        val params = WindowManager.LayoutParams(
            resolveCardWidth(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            windowAnimations = 0
        }

        return Entry(id, root, params, progress, titleView, subtitleView, itemsScroll, itemsRow, buttonsRow, true, false)
    }

    private fun bindItems(entry: Entry, items: JSONArray?, pal: PromptStyle.Palette) {
        entry.itemsRow.removeAllViews()
        if (items == null || items.length() == 0) {
            entry.itemsScroll.visibility = View.GONE
            return
        }
        val count = items.length().coerceAtMost(MAX_ITEMS)
        var added = 0
        for (i in 0 until count) {
            val obj = items.optJSONObject(i) ?: continue
            val itemId = obj.optString("id", "item_$i")
            val memId = obj.optString("mem_id", "")
            val bytes = if (memId.isNotEmpty()) memStore.get(memId)?.bytes else null
            val bmp = if (bytes != null) BitmapFactory.decodeByteArray(bytes, 0, bytes.size) else null
            if (bmp == null) continue

            val frame = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    setColor(pal.surfaceVariant)
                    cornerRadius = dp(14).toFloat()
                }
                clipToOutline = true
                contentDescription = obj.optString("label", "Select item")
                setOnClickListener {
                    onAction(entry.id, "select", itemId)
                    if (entry.dismissOnAction) removeEntry(entry.id, notifyDismiss = false)
                }
            }
            val img = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(bmp)
            }
            frame.addView(img, FrameLayout.LayoutParams(dp(72), dp(72)))
            entry.itemsRow.addView(
                frame,
                LinearLayout.LayoutParams(dp(72), dp(72)).apply {
                    if (added > 0) marginStart = dp(8)
                }
            )
            added++
        }
        entry.itemsScroll.visibility = if (added > 0) View.VISIBLE else View.GONE
    }

    private fun bindButtons(
        entry: Entry,
        buttons: JSONArray?,
        pal: PromptStyle.Palette,
        accent: Int,
        onAccent: Int
    ) {
        entry.buttonsRow.removeAllViews()
        if (buttons == null || buttons.length() == 0) {
            entry.buttonsRow.visibility = View.GONE
            return
        }
        val count = buttons.length().coerceAtMost(MAX_BUTTONS)
        for (i in 0 until count) {
            val btn = buttons.optJSONObject(i) ?: continue
            val actionId = btn.optString("id", "btn_$i").ifBlank { "btn_$i" }
            val label = btn.optString("label", actionId)
            val style = btn.optString("style", if (btn.optBoolean("primary", false)) "filled" else "tonal")
            val bgColor = when (style) {
                "filled" -> accent
                "text" -> Color.TRANSPARENT
                else -> pal.surfaceVariant
            }
            val fgColor = when (style) {
                "filled" -> onAccent
                else -> pal.onSurface
            }
            val pill = TextView(context).apply {
                text = label
                setTextColor(fgColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                minHeight = dp(42)
                setPadding(dp(18), dp(8), dp(18), dp(8))
                background = GradientDrawable().apply {
                    setColor(bgColor)
                    cornerRadius = dp(999).toFloat()
                }
                setOnClickListener {
                    onAction(entry.id, "button", actionId)
                    if (entry.dismissOnAction) removeEntry(entry.id, notifyDismiss = false)
                }
            }
            entry.buttonsRow.addView(
                pill,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (i > 0) marginStart = dp(8) }
            )
        }
        entry.buttonsRow.visibility = View.VISIBLE
    }

    private fun applyLayoutParams(
        params: WindowManager.LayoutParams,
        anchor: String,
        anchorBounds: PromptStyle.PromptAnchor?
    ) {
        val dm = context.resources.displayMetrics
        params.type = overlayWindowType()
        when (anchor) {
            "top" -> {
                params.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                params.x = 0
                params.y = dp(48)
                params.width = (dm.widthPixels - dp(32)).coerceIn(dp(220), dp(380))
            }
            "input" -> {
                val inputBounds = anchorBounds?.input
                val span = PromptStyle.snapSpanIfNearFullWidth(
                    PromptStyle.computeAnchorSpan(
                        anchor = inputBounds,
                        windowLeftPx = 0,
                        windowWidthPx = dm.widthPixels,
                        sideMarginPx = dp(12),
                        minWidthPx = dp(240),
                        fallbackMaxWidthPx = resolveCardWidth()
                    ),
                    dm.widthPixels
                )
                params.width = span.width
                if (inputBounds != null && inputBounds.top > 0) {
                    params.gravity = Gravity.BOTTOM or Gravity.START
                    params.x = span.left
                    params.y = (dm.heightPixels - inputBounds.top + dp(8)).coerceIn(dp(64), dm.heightPixels - dp(120))
                } else {
                    params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    params.x = 0
                    params.y = dp(88)
                }
            }
            else -> {
                params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                params.x = 0
                params.y = dp(88)
                params.width = resolveCardWidth()
            }
        }
    }

    private fun resolveCardWidth(): Int {
        val dm = context.resources.displayMetrics
        return (dm.widthPixels - dp(28)).coerceIn(dp(260), dp(440))
    }

    private fun resolveAccentColor(fallback: Int): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                context.getColor(android.R.color.system_accent1_600)
            } catch (_: Exception) {
                fallback
            }
        } else {
            fallback
        }

    private fun isColorDark(color: Int): Boolean {
        val lum = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return lum < 150
    }

    private fun removeEntry(id: String, notifyDismiss: Boolean) {
        val entry = entries.remove(id) ?: return
        entry.watchdog?.let { handler.removeCallbacks(it) }
        entry.watchdog = null
        try {
            entry.root.visibility = View.GONE
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            wm?.removeView(entry.root)
        } catch (_: Exception) {
        }
        if (notifyDismiss && entry.hasDismissCb) {
            onAction(id, "dismiss", "")
        }
    }
}
