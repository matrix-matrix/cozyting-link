package com.cozyting.app.link

import android.content.Context
import android.graphics.Color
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
    private var serial = 0
    private val prev = Key("prev")
    private val middle = Key("toggle")
    private val next = Key("next")

    init {
        orientation = HORIZONTAL
        isBaselineAligned = false
        for (key in listOf(prev, middle, next)) {
            addView(key, LayoutParams(0, dp(48), 1f).apply {
                if (childCount > 0) marginStart = dp(8)
            })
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

        private fun paintKey(tapped: Boolean) {
            val strong = action == "pause" || tapped
            val accent = action == "play"
            val fill = when {
                tapped && action == "pause" -> Color.rgb(30, 78, 193)
                strong -> palette.accent
                accent -> palette.accentSoftBg
                else -> palette.controlSurface
            }
            setColorFilter(when {
                strong -> Color.WHITE
                accent -> palette.accentBright
                else -> palette.textSecondary
            })
            background = UiComponents.rippleSurface(fill, dp(10).toFloat(),
                if (strong) 0x38ffffff else 0x352563eb)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(settle)
            paintKey(false)
            super.onDetachedFromWindow()
        }
    }
}
