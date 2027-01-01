package com.anonymousx97.rei.service

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.anonymousx97.rei.R

/**
 * `ScrollView` that clamps its height synchronously during `onMeasure()` so prompt cards
 * never overflow `anchor.top - safeTop` on the first layout pass and always allow smooth
 * vertical scrolling of long message bodies in both IME and overlay hosts.
 */
internal class MaxHeightScrollView(
    context: Context,
    maxHeightPx: Int
) : ScrollView(context) {
    var maxHeightPx: Int = maxHeightPx.coerceAtLeast(1)
        set(value) {
            val next = value.coerceAtLeast(1)
            if (field != next) {
                field = next
                requestLayout()
            }
        }

    var forcedHeightPx: Int? = null

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val forced = forcedHeightPx
        val clamped = if (forced != null) {
            MeasureSpec.makeMeasureSpec(forced.coerceIn(1, maxHeightPx), MeasureSpec.EXACTLY)
        } else {
            val mode = MeasureSpec.getMode(heightMeasureSpec)
            val size = MeasureSpec.getSize(heightMeasureSpec)
            if (mode == MeasureSpec.UNSPECIFIED) {
                MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
            } else {
                MeasureSpec.makeMeasureSpec(minOf(size, maxHeightPx), MeasureSpec.AT_MOST)
            }
        }
        super.onMeasure(widthMeasureSpec, clamped)
    }
}

/**
 * Gives the docked IME sheet a `210dp` floor by expanding [bodyScroll] (clamped to `maxHeightPx`)
 * instead of leaving an empty gap above the action chips, without ever expanding to full screen.
 */
private class DockedSheetLayout(
    context: Context,
    private val minSheetHeightPx: Int,
    private val bodyScroll: MaxHeightScrollView?
) : LinearLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val scroll = bodyScroll
        if (scroll != null && minSheetHeightPx > 0) {
            scroll.forcedHeightPx = null
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            val shortfall = minSheetHeightPx - measuredHeight
            if (shortfall > 0) {
                val target = (scroll.measuredHeight + shortfall).coerceAtMost(scroll.maxHeightPx)
                if (target > scroll.measuredHeight) {
                    scroll.forcedHeightPx = target
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }
        } else {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
}

/**
 * Builds the monochrome SwiftSlate prompt UI reused by both
 * [com.anonymousx97.rei.service.ime.Dialog] (`dockedSheetMode = true`) and [PromptOverlay]:
 * optional `header` pill row, full-width reply strip, borderless tonal scrollable text box
 * (`strokePx = 0`, `radius = 12dp`), optional `footer` pill row, and aligned pill action row
 * (`Reject | Insert | Send`). All child edges align flush inside the container padding.
 */
internal object PromptCardBuilder {

    data class BuiltCard(
        val root: LinearLayout,
        val editText: EditText?,
        val bodyScroll: MaxHeightScrollView?
    )

    fun defaultBodyCapPx(context: Context, scale: Float = 1.0f): Int {
        val screenCap = (context.resources.displayMetrics.heightPixels * 0.35f).toInt()
        val scaledCap = PromptStyle.dpPx(context, PromptStyle.MAX_BODY_HEIGHT_DP * scale)
        return minOf(scaledCap, screenCap.coerceAtLeast(context.dp(72)))
    }

    /** Estimates non-body chrome height (padding + optional slots/quote + pill row). */
    fun estimateChromeHeightPx(
        context: Context,
        spec: PromptStyle.PromptSpec,
        stackedButtons: Boolean = false,
        scale: Float = 1.0f
    ): Int {
        fun sdp(v: Float): Int = PromptStyle.dpPx(context, v * scale)
        val pad = sdp(PromptStyle.CARD_PAD_V_DP.toFloat()) * 2
        val gap = sdp(PromptStyle.SECTION_GAP_DP.toFloat())
        val contentGap = sdp(PromptStyle.CONTENT_GAP_DP.toFloat())
        val pillH = sdp(PromptStyle.PILL_HEIGHT_DP.toFloat())
        val btnH = sdp(PromptStyle.BTN_HEIGHT_DP.toFloat())
        val btnGap = sdp(PromptStyle.BTN_GAP_DP.toFloat())
        val headerH = if (spec.header?.isVisible() == true) pillH + contentGap else 0
        val footerH = if (spec.footer?.isVisible() == true) pillH + contentGap else 0
        val quoteH = if (spec.details != null) sdp(42f) + contentGap else 0
        val extraBtnH = if (stackedButtons) {
            (spec.buttons.size - 1).coerceAtLeast(0) * (btnH + btnGap)
        } else 0
        return pad + headerH + footerH + quoteH + gap + btnH + extraBtnH
    }

    fun build(
        context: Context,
        spec: PromptStyle.PromptSpec,
        overlayMode: Boolean,
        allowInlineEdit: Boolean,
        maxBodyHeightCapPx: Int? = null,
        stackButtonsVertically: Boolean = false,
        dockedSheetMode: Boolean = false,
        drawableWidthPx: Int = 0,
        onChoice: (String) -> Unit
    ): BuiltCard {
        val pal = PromptStyle.palette(context)
        val dark = PromptStyle.isDarkMode(context)
        val dm = context.resources.displayMetrics
        val effWidthPx = drawableWidthPx.takeIf { it > 0 } ?: dm.widthPixels
        val widthDp = effWidthPx / dm.density.coerceAtLeast(0.5f)
        val scale = PromptStyle.computeVisualScale(widthDp)
        fun sdp(v: Float): Int = PromptStyle.dpPx(context, v * scale)
        fun dp(v: Int): Int = context.dp(v)

        val strokePx = PromptStyle.dpPx(context, PromptStyle.BORDER_WIDTH_DP * scale)
        val padH = sdp(PromptStyle.CARD_PAD_H_DP.toFloat())
        val padV = sdp(PromptStyle.CARD_PAD_V_DP.toFloat())
        val sectionGap = sdp(PromptStyle.SECTION_GAP_DP.toFloat())
        val contentGap = sdp(PromptStyle.CONTENT_GAP_DP.toFloat())

        val headerSlot = spec.header?.takeIf { it.isVisible() }
        val footerSlot = spec.footer?.takeIf { it.isVisible() }
        val hasQuote = spec.details != null
        val showEdit = allowInlineEdit && spec.editable
        val hasBody = showEdit || spec.body.isNotEmpty()
        var editView: EditText? = null
        var bodyScroll: MaxHeightScrollView? = null

        if (hasBody) {
            val defaultCap = defaultBodyCapPx(context, scale)
            val minCap = dp(PromptStyle.MIN_BODY_HEIGHT_DP)
            val effCap = maxBodyHeightCapPx?.coerceIn(minCap, defaultCap) ?: defaultCap
            val scroll = MaxHeightScrollView(context, effCap).apply {
                isVerticalScrollBarEnabled = true
                isNestedScrollingEnabled = true
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                background = PromptStyle.roundedRect(
                    fill = pal.surfaceVariant,
                    radiusPx = dp(PromptStyle.BOX_RADIUS_DP).toFloat(),
                    strokePx = 0,
                    strokeColor = Color.TRANSPARENT
                )
            }
            val boxPadH = sdp(PromptStyle.BODY_PAD_H_DP.toFloat())
            val boxPadV = sdp(PromptStyle.BODY_PAD_V_DP.toFloat())
            if (showEdit) {
                val et = EditText(context).apply {
                    setText(spec.body)
                    setSelection(text?.length ?: 0)
                    setTextColor(pal.onSurface)
                    setHintTextColor(pal.onSurfaceVariant)
                    textSize = 14f * scale
                    setLineSpacing(0f, 1.24f)
                    inputType = InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                    gravity = Gravity.TOP or Gravity.START
                    minLines = 1
                    background = null
                    setPadding(boxPadH, boxPadV, boxPadH, boxPadV)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        textCursorDrawable?.setTint(pal.onSurface)
                    }
                }
                editView = et
                scroll.addView(
                    et,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            } else {
                val tv = TextView(context).apply {
                    text = spec.body
                    textSize = 14f * scale
                    setTextColor(pal.onSurface)
                    setLineSpacing(0f, 1.24f)
                    gravity = Gravity.TOP or Gravity.START
                    setPadding(boxPadH, boxPadV, boxPadH, boxPadV)
                }
                scroll.addView(
                    tv,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            bodyScroll = scroll
        }

        val minSheetH = if (dockedSheetMode) dp(PromptStyle.SHEET_MIN_HEIGHT_DP) else 0
        val card: LinearLayout = if (dockedSheetMode) {
            DockedSheetLayout(context, minSheetH, bodyScroll)
        } else {
            LinearLayout(context)
        }
        card.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, padV)
            if (dockedSheetMode) {
                background = PromptStyle.dockedSheetBackground(
                    fill = pal.sheetBg,
                    topBorder = pal.outline,
                    radiusPx = dp(PromptStyle.CARD_RADIUS_DP).toFloat(),
                    strokePx = strokePx
                )
                elevation = dp(4).toFloat()
            } else {
                background = PromptStyle.roundedRect(
                    fill = if (overlayMode) pal.overlayCardBg else pal.cardBg,
                    radiusPx = dp(PromptStyle.CARD_RADIUS_DP).toFloat(),
                    strokePx = strokePx,
                    strokeColor = pal.outline
                )
                elevation = dp(if (overlayMode) 6 else 4).toFloat()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val shadowColor = if (dark) 0xAA000000.toInt() else 0x22000000
                outlineAmbientShadowColor = shadowColor
                outlineSpotShadowColor = shadowColor
            }
            PromptStyle.disableForceDarkIfSupported(this)
        }

        var hasAbove = false
        fun addSection(view: View, gapPx: Int) {
            card.addView(view, matchWrap().apply { if (hasAbove) topMargin = gapPx })
            hasAbove = true
        }

        if (headerSlot != null) {
            addSection(buildMetaPillRow(context, headerSlot, pal, scale), contentGap)
        }
        if (hasQuote) {
            addSection(buildQuoteStrip(context, spec.details.orEmpty(), pal, scale), contentGap)
        }
        if (bodyScroll != null) {
            addSection(bodyScroll, contentGap)
        }
        if (footerSlot != null) {
            addSection(buildMetaPillRow(context, footerSlot, pal, scale), contentGap)
        }

        val orderedButtons = PromptStyle.orderButtonsTopDown(spec.buttons)
        val btnGap = sdp(PromptStyle.BTN_GAP_DP.toFloat())
        val actions = LinearLayout(context).apply {
            orientation = if (stackButtonsVertically) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for ((idx, btn) in orderedButtons.withIndex()) {
            val lp = if (stackButtonsVertically) {
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (idx > 0) topMargin = btnGap
                }
            } else {
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = btnGap
                }
            }
            actions.addView(buildChipButton(context, btn, pal, scale, strokePx) { onChoice(btn.id) }, lp)
        }
        addSection(actions, sectionGap)

        return BuiltCard(root = card, editText = editView, bodyScroll = bodyScroll)
    }

    private fun buildMetaPillRow(
        context: Context,
        slot: PromptStyle.MetaSlot,
        pal: PromptStyle.Palette,
        scale: Float
    ): View {
        fun sdp(v: Float): Int = PromptStyle.dpPx(context, v * scale)
        fun dp(v: Int): Int = context.dp(v)

        val pillH = sdp(PromptStyle.PILL_HEIGHT_DP.toFloat())
        val pillGap = sdp(PromptStyle.PILL_GAP_DP.toFloat())
        val pillPadH = sdp(PromptStyle.PILL_PAD_H_DP.toFloat())
        val labelPadH = sdp(PromptStyle.PILL_LABEL_PAD_H_DP.toFloat())
        val iconSize = sdp(PromptStyle.PILL_ICON_DP.toFloat())
        val iconGap = sdp(PromptStyle.PILL_ICON_GAP_DP.toFloat())
        val pillRadius = dp(PromptStyle.BTN_RADIUS_DP).toFloat()
        val textSizeSp = 11.5f * scale

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }

        val iconRes = resolveSlotIcon(slot.icon)
        val hasIcon = iconRes != null
        val hasText = !slot.text.isNullOrBlank()
        val hasLabel = !slot.label.isNullOrBlank()

        if (hasIcon || hasText) {
            val primaryPill = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = PromptStyle.roundedRect(pal.primary, pillRadius, 0, Color.TRANSPARENT)
                val horizPad = if (hasText) pillPadH else 0
                setPadding(horizPad, 0, horizPad, 0)
            }
            if (iconRes != null) {
                primaryPill.addView(
                    ImageView(context).apply {
                        setImageResource(iconRes)
                        setColorFilter(pal.onPrimary)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    },
                    LinearLayout.LayoutParams(iconSize, iconSize).apply {
                        if (hasText) marginEnd = iconGap
                    }
                )
            }
            if (hasText) {
                primaryPill.addView(
                    TextView(context).apply {
                        text = slot.text
                        textSize = textSizeSp
                        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                        setTextColor(pal.onPrimary)
                        includeFontPadding = false
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    },
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }
            val pillW = if (hasText) LinearLayout.LayoutParams.WRAP_CONTENT else pillH
            row.addView(primaryPill, LinearLayout.LayoutParams(pillW, pillH))
        }

        if (hasLabel) {
            val labelPill = TextView(context).apply {
                text = slot.label
                textSize = textSizeSp
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(pal.onSurface)
                includeFontPadding = false
                gravity = Gravity.CENTER
                minWidth = pillH
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(labelPadH, 0, labelPadH, 0)
                background = PromptStyle.roundedRect(pal.surfaceVariant, pillRadius, 0, Color.TRANSPARENT)
            }
            row.addView(
                labelPill,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, pillH).apply {
                    if (hasIcon || hasText) marginStart = pillGap
                }
            )
        }
        return row
    }

    private fun resolveSlotIcon(name: String?): Int? = when (name?.trim()?.lowercase()) {
        null, "", "none" -> null
        "app", "rei", "ophis", "serpent", "cmd" -> R.drawable.ic_notification
        else -> null
    }

    private fun buildQuoteStrip(
        context: Context,
        details: String,
        pal: PromptStyle.Palette,
        scale: Float
    ): View {
        fun sdp(v: Float): Int = PromptStyle.dpPx(context, v * scale)
        fun dp(v: Int): Int = context.dp(v)
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = PromptStyle.roundedRect(
                fill = pal.surfaceVariant,
                radiusPx = dp(PromptStyle.QUOTE_RADIUS_DP).toFloat(),
                strokePx = 0,
                strokeColor = Color.TRANSPARENT
            )
            setPadding(
                sdp(PromptStyle.QUOTE_PAD_H_DP.toFloat()),
                sdp(PromptStyle.QUOTE_PAD_V_DP.toFloat()),
                sdp(PromptStyle.QUOTE_PAD_H_DP.toFloat()),
                sdp(PromptStyle.QUOTE_PAD_V_DP.toFloat())
            )
            addView(
                View(context).apply {
                    background = PromptStyle.roundedRect(pal.onSurfaceVariant, dp(2).toFloat(), 0, Color.TRANSPARENT)
                },
                LinearLayout.LayoutParams(dp(PromptStyle.QUOTE_BAR_W_DP), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                    marginEnd = sdp(PromptStyle.QUOTE_GAP_DP.toFloat())
                }
            )
            addView(
                TextView(context).apply {
                    text = details
                    textSize = 12f * scale
                    setLineSpacing(0f, 1.15f)
                    setTextColor(pal.onSurfaceVariant)
                    includeFontPadding = false
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
        }
    }

    private fun buildChipButton(
        context: Context,
        btn: PromptStyle.BtnSpec,
        pal: PromptStyle.Palette,
        scale: Float,
        strokePx: Int,
        onClick: () -> Unit
    ): View {
        fun sdp(v: Float): Int = PromptStyle.dpPx(context, v * scale)
        fun dp(v: Int): Int = context.dp(v)
        val isReject = PromptStyle.isRejectButton(btn)
        val (bg, border, fg, bold) = when {
            btn.primary -> Quad(pal.primary, pal.primary, pal.onPrimary, true)
            isReject -> Quad(pal.rejectBg, pal.outline, pal.secondary, false)
            else -> Quad(pal.surfaceVariant, pal.insertOutline, pal.onSurface, true)
        }
        val radius = dp(PromptStyle.BTN_RADIUS_DP).toFloat()
        val padH = sdp(PromptStyle.BTN_PAD_H_DP.toFloat())
        val padV = sdp(PromptStyle.BTN_PAD_V_DP.toFloat())
        val base = PromptStyle.roundedRect(bg, radius, strokePx, border)
        val mask = PromptStyle.roundedRect(Color.WHITE, radius, 0, Color.TRANSPARENT)
        return TextView(context).apply {
            text = btn.label
            textSize = 13f * scale
            typeface = Typeface.create("sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(fg)
            includeFontPadding = false
            gravity = Gravity.CENTER
            minHeight = sdp(PromptStyle.BTN_HEIGHT_DP.toFloat())
            setPadding(padH, padV, padH, padV)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            background = RippleDrawable(ColorStateList.valueOf(pal.ripple), base, mask)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun matchWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )

    private data class Quad(val bg: Int, val border: Int, val fg: Int, val bold: Boolean)
}
