package com.cozyting.app.link

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import com.cozyting.app.R
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette

/** A local disclosure control. Neither folding nor reconnecting sends a media command. */
@android.annotation.SuppressLint("ViewConstructor") // Built in code with live controls, never inflated from XML.
internal class PcPlayerDock(
    context: Context,
    palette: UiPalette,
    val header: PcPlayerHeader,
    val keys: PlayerKeys,
    initiallyExpanded: Boolean,
    saveExpanded: (Boolean) -> Unit,
) : LinearLayout(context) {
    private fun dp(n: Int) = UiComponents.dp(context, n)

    val handle = ImageButton(context).apply {
        setImageResource(R.drawable.ic_ui_drawer_handle)
        setColorFilter(ColorUtils.setAlphaComponent(palette.textSecondary, 175))
        scaleType = android.widget.ImageView.ScaleType.CENTER
        background = UiComponents.rippleSurface(Color.TRANSPARENT, 0f, palette.ripple)
        setPadding(0, 0, 0, 0)
        isFocusable = true
    }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val line = dp(1).coerceAtLeast(1)
        val radius = dp(UiPalette.RADIUS_CARD_DP).toFloat()
        fun surface(fill: Int) = GradientDrawable().apply {
            setColor(fill)
            cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        }
        val fill = palette.panelBg or Color.BLACK
        background = LayerDrawable(arrayOf(
            surface(ColorUtils.compositeColors(palette.panelBorder, fill)), surface(fill)
        )).apply { setLayerInset(1, 0, line, 0, 0) }
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                // The bottom touches the system inset. Clip only the two top corners.
                outline.setRoundRect(0, 0, view.width, view.height + radius.toInt(), radius)
            }
        }
        clipToOutline = true
        setPadding(0, line, 0, 0)

        val top = FrameLayout(context)
        top.addView(header, FrameLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(16), dp(10), dp(16), 0)
        })
        // The handle spans the full width. A tap near the tip must never toggle
        // ducking, whose visible surface starts 11 dp below the header's top.
        top.addView(handle, FrameLayout.LayoutParams(-1, dp(18), Gravity.TOP))
        addView(top, LayoutParams(-1, -2))
        addView(keys, LayoutParams(-1, dp(48)).apply {
            setMargins(dp(16), 0, dp(16), dp(5))
        })
        display(initiallyExpanded)
        handle.setOnClickListener {
            val expand = header.visibility != View.VISIBLE
            display(expand)
            saveExpanded(expand)
        }
    }

    private fun display(expanded: Boolean) {
        header.visibility = if (expanded) VISIBLE else GONE
        keys.visibility = header.visibility
        handle.scaleY = if (expanded) 1f else -1f
        handle.layoutParams = handle.layoutParams.apply { height = dp(if (expanded) 18 else 29) }
        handle.contentDescription = context.getString(
            if (expanded) R.string.pc_player_hide_controls else R.string.pc_player_show_controls
        )
    }
}
