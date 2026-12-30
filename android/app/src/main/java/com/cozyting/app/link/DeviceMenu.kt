package com.cozyting.app.link

import android.content.Context
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.cozyting.app.R
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette

/** A single layout gives the heading and its smaller count the same text baseline. */
internal class DeviceCount(context: Context, private val colors: UiPalette) : TextView(context) {
    private val heading = context.getString(R.string.main_output_devices)
    private var full: CharSequence = ""
    private var compact: CharSequence = ""
    private var lastCount = -1
    init {
        textSize = 12f
        setTextColor(colors.textSecondary)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
        display(0)
    }

    private fun caption(detail: String): SpannableString {
        val label = SpannableString(heading + " · " + detail)
        val plain = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        label.setSpan(StyleSpan(Typeface.BOLD), 0, heading.length, plain)
        label.setSpan(ForegroundColorSpan(colors.textTertiary), heading.length, label.length, plain)
        label.setSpan(RelativeSizeSpan(11f / 12f), heading.length, label.length, plain)
        return label
    }

    fun display(n: Int) {
        if (lastCount == n) return
        lastCount = n
        full = caption(if (n > 0) context.getString(R.string.main_found_castable_count, n)
            else context.getString(R.string.main_multiroom_support))
        compact = caption(context.getString(R.string.devices_compact, n))
        contentDescription = full.toString()
        text = full
    }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wide = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED ||
            Layout.getDesiredWidth(full, paint) <= MeasureSpec.getSize(widthMeasureSpec) - compoundPaddingLeft - compoundPaddingRight
        val label = if (wide) full else compact
        if (!TextUtils.equals(text, label)) text = label
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

/** The first two presets are directional actions, not persistent modes. */
internal fun showDeviceMenu(anchor: View, colors: UiPalette, applyPreset: (Int) -> Unit): PopupWindow {
    val ctx = anchor.context
    fun dp(v: Int) = UiComponents.dp(ctx, v)
    val rows = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
    }
    val panel = devicePanel(anchor, colors, rows, 282)
    val actions = listOf(
        Triple("←", R.string.assign_phone, R.string.preset_phone_hint),
        Triple("→", R.string.assign_pc, R.string.preset_pc_hint),
        Triple("↔", R.string.assign_all, R.string.preset_all_hint)
    )
    for ((index, item) in actions.withIndex()) {
        val (direction, name, hint) = item
        val row = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            isFocusable = true
            minimumHeight = dp(58)
            setPadding(dp(9), dp(8), dp(9), dp(8))
            background = UiComponents.rippleSurface(0, dp(12).toFloat(), colors.ripple)
            contentDescription = ctx.getString(name) + " · " + ctx.getString(hint)
            setOnClickListener {
                panel.dismiss()
                applyPreset(index + 1)
            }
        }
        val tint = colors.forSpeakerRows()
        row.addView(TextView(ctx).apply {
            text = direction
            textSize = 16f
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setTextColor(tint.selectedPillText)
            background = UiComponents.roundedDrawable(colors.accentSoftBg, dp(9).toFloat())
        }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(10) })
        row.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(ctx).apply {
                setText(name)
                setTextColor(colors.textPrimary)
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
            })
            addView(TextView(ctx).apply {
                setText(hint)
                textSize = 11f
                setTextColor(colors.textSecondary)
                setPadding(0, dp(2), 0, 0)
            })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        rows.addView(row, LinearLayout.LayoutParams(-1, -2))
    }
    // Use the actual localized font metrics and the layout's symmetric padding.
    // 282 dp is only a cap for large text, not a fixed width for short labels.
    val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    rows.measure(free, free)
    panel.width = minOf(panel.width, rows.measuredWidth + dp(1))
    panel.showAsDropDown(anchor, 0, dp(4), Gravity.END)
    return panel
}

private fun devicePanel(anchor: View, colors: UiPalette, rows: LinearLayout, width: Int): PopupWindow {
    fun dp(v: Int) = UiComponents.dp(anchor.context, v)
    return PopupWindow(rows, minOf(dp(width), anchor.rootView.width - dp(24)), -2, true).apply {
        setBackgroundDrawable(UiComponents.roundedDrawable(
            if (colors.isDark) 0xFF1D2532.toInt() else 0xFFFFFFFF.toInt(),
            dp(18).toFloat(), colors.panelBorder, dp(1)))
        elevation = dp(10).toFloat()
        isOutsideTouchable = true
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
    }
}

/** Opening the title never sends a command. The action names exactly one target. */
internal fun showRetryMenu(anchor: View, colors: UiPalette, caption: String, reconnect: () -> Unit): PopupWindow {
    val ctx = anchor.context
    fun dp(v: Int) = UiComponents.dp(ctx, v)
    val rows = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
    }
    val panel = devicePanel(anchor, colors, rows, 270)
    rows.addView(TextView(ctx).apply {
        text = caption
        textSize = 13f
        setTextColor(colors.textSecondary)
        setPadding(dp(10), dp(7), dp(10), dp(8))
    }, LinearLayout.LayoutParams(-1, -2))
    rows.addView(View(ctx).apply { setBackgroundColor(colors.panelBorder) },
        LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart=dp(10); marginEnd=dp(10) })
    val action = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        minimumHeight = dp(56)
        setPadding(dp(10), dp(9), dp(10), dp(9))
        background = UiComponents.rippleSurface(0, dp(12).toFloat(), colors.ripple)
        contentDescription = ctx.getString(R.string.retry_action) + " · " + ctx.getString(R.string.retry_device_hint)
        setOnClickListener {
            panel.dismiss()
            reconnect()
        }
    }
    action.addView(android.widget.ImageView(ctx).apply {
        setImageResource(R.drawable.ic_ui_refresh)
        setColorFilter(colors.forSpeakerRows().selectedPillText)
        setPadding(dp(6),dp(6),dp(6),dp(6))
        background = UiComponents.roundedDrawable(colors.accentSoftBg, dp(9).toFloat())
    }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(10) })
    action.addView(LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(ctx).apply {
            setText(R.string.retry_action)
            setTextColor(colors.textPrimary)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
        })
        addView(TextView(ctx).apply {
            setText(R.string.retry_device_hint)
            textSize = 11f
            setTextColor(colors.textSecondary)
            setPadding(0, dp(2), 0, 0)
        })
    }, LinearLayout.LayoutParams(0, -2, 1f))
    rows.addView(action, LinearLayout.LayoutParams(-1, -2))
    panel.showAsDropDown(anchor, 0, dp(4), Gravity.START)
    return panel
}
