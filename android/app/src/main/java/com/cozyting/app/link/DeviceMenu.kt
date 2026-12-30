package com.cozyting.app.link

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.cozyting.app.R
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette

/** Use the full count beside the heading whenever there is room. */
internal class DeviceCount(context: Context) : TextView(context) {
    private var full = ""
    private var compact = ""
    init {
        textSize = 11f
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
    }
    fun display(n: Int) {
        full = if (n > 0) context.getString(R.string.main_found_castable_count, n)
            else context.getString(R.string.main_multiroom_support)
        compact = context.getString(R.string.devices_compact, n)
        contentDescription = full
        requestLayout()
    }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val label = if (paint.measureText(full) <= MeasureSpec.getSize(widthMeasureSpec)) full else compact
        if (text.toString() != label) text = label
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
    val panel = PopupWindow(rows, minOf(dp(282), anchor.rootView.width - dp(24)), -2, true).apply {
        setBackgroundDrawable(UiComponents.roundedDrawable(
            if (colors.isDark) 0xFF1D2532.toInt() else 0xFFFFFFFF.toInt(),
            dp(18).toFloat(), colors.panelBorder, dp(1)))
        elevation = dp(10).toFloat()
        isOutsideTouchable = true
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
    }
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
    panel.showAsDropDown(anchor, 0, dp(4), Gravity.END)
    return panel
}
