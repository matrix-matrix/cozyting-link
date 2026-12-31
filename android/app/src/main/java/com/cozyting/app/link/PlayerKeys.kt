package com.cozyting.app.link

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.InsetDrawable
import android.widget.ImageButton
import android.widget.LinearLayout
import com.cozyting.app.R
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette

/** A short highlight acknowledges a tap. Only the peer can change the depicted action. */
internal class PlayerKeys(
    context: Context,
    private val palette: UiPalette,
    private val send: (String, Int) -> Boolean,
) : LinearLayout(context) {
    private fun dp(value: Int) = UiComponents.dp(context, value)
    // Match the compact transport: glyph centres sit 77 dp apart. The two
    // side buttons also accept taps in the unused space out to the row margins.
    private val gap = dp(8)
    private val faceWidth = dp(77) - gap
    private var serial = 0
    private val prev = Key("prev")
    private val middle = Key("toggle")
    private val next = Key("next")

    init {
        orientation = HORIZONTAL
        isBaselineAligned = false
        for (key in listOf(prev, middle, next)) {
            val params = if (key === middle) LayoutParams(faceWidth, dp(48))
                else LayoutParams(0, dp(48), 1f)
            if (key !== prev) params.marginStart = gap
            addView(key, params)
        }
        update("", 0)
    }

    fun update(playback: String, token: Int) {
        serial = token
        val enabled = playback != "idle"
        prev.show("prev", R.drawable.ic_ui_skip_prev, R.string.desk_prev, enabled)
        when (playback) {
            "playing" -> middle.show("pause", R.drawable.ic_ui_pause, R.string.desk_pause, true)
            "paused" -> middle.show("play", R.drawable.ic_ui_play, R.string.desk_play, true)
            else -> middle.show("toggle", R.drawable.ic_ui_play_pause, R.string.desk_toggle, enabled)
        }
        next.show("next", R.drawable.ic_ui_skip_next, R.string.desk_next, enabled)
    }

    private inner class Key(initial: String) : ImageButton(this@PlayerKeys.context) {
        // The three original cells stay wide. Only the visible surface and ripple
        // shrink, keeping the outer controls clear of the screen's corner arcs.
        private val diameter = dp(if (initial == "toggle") 42 else 38)
        private var action = initial
        private val settle = Runnable { paintKey(false) }

        init {
            scaleType = ScaleType.CENTER
            setPadding(0, 0, 0, 0)
            setOnClickListener {
                if (isEnabled && send(action, serial)) {
                    removeCallbacks(settle)
                    paintKey(true)
                    postDelayed(settle, 240)
                }
            }
        }

        fun show(command: String, icon: Int, label: Int, available: Boolean) {
            if (action == command && drawable != null && isEnabled == available) return
            removeCallbacks(settle)
            action = command
            isEnabled = available
            alpha = if (available) 1f else .48f
            contentDescription = context.getString(label)
            tooltipText = contentDescription
            setImageResource(icon)
            paintKey(false)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            paintKey(false)
        }

        private fun paintKey(tapped: Boolean) {
            val strong = action == "pause" || tapped
            val accent = action == "play"
            val fill = when {
                tapped && action == "pause" -> Color.rgb(30, 78, 193)
                strong -> palette.accent
                accent -> palette.accentSoftBg
                action == "prev" || action == "next" -> Color.TRANSPARENT
                else -> palette.controlSurface
            }
            setColorFilter(when {
                strong -> Color.WHITE
                accent -> palette.accentBright
                else -> palette.textSecondary
            })
            val size = minOf(diameter, width, height)
            if (size == 0) return
            val extra = (width - faceWidth).coerceAtLeast(0)
            val padStart = if (action == "prev") extra else 0
            val padEnd = if (action == "next") extra else 0
            val left = if (layoutDirection == LAYOUT_DIRECTION_RTL) padEnd else padStart
            val x = left + (width - padStart - padEnd - size) / 2
            val y = (height - size) / 2
            val disk = UiComponents.rippleSurface(fill, size / 2f,
                if (strong) 0x38ffffff else 0x352563eb)
            background = InsetDrawable(disk, x, y, width - size - x, height - size - y)
            setPaddingRelative(padStart, 0, padEnd, 0)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(settle)
            paintKey(false)
            super.onDetachedFromWindow()
        }
    }
}
