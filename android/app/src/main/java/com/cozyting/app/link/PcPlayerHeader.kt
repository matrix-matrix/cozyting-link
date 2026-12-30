package com.cozyting.app.link

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.ToggleButton
import com.cozyting.app.R
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette

/** The PC owns the ducking preference. Bluetooth mixes upstream of the PC mixer. */
internal class PcPlayerHeader(context: Context, private val palette: UiPalette) : LinearLayout(context) {
    private fun dp(value: Int) = UiComponents.dp(context, value)
    // A 26 dp pill inside a 48 dp target. Use the device-list blues in both themes.
    val touchInset = dp(11)
    private val selected = palette.forSpeakerRows()
    private val dotSize = dp(7)
    private val dotGap = dp(5)
    private val full = context.getString(R.string.desk_duck)
    private val short = context.getString(R.string.desk_duck_short)
    private val title = TextView(context).apply {
        setText(R.string.route_win_controls)
        textSize = 15f
        setTextColor(palette.textPrimary)
        setTypeface(null, Typeface.BOLD)
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.END
    }
    private val duck = ToggleButton(context).apply {
        isAllCaps = false
        textSize = 12f
        setSingleLine()
        gravity = Gravity.CENTER
        contentDescription = full
        tooltipText = full
        stateListAnimator = null
        backgroundTintList = null
        minWidth = 0
        minimumWidth = 0
        isSaveEnabled = false
        setOnCheckedChangeListener { _, checked -> style(checked) }
        setOnClickListener { requestChange() }
    }

    // Ignore stale state packets in flight, but always fall back to the reported value.
    private var waiting = false
    private val expire = Runnable { waiting = false; refresh() }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
        minimumHeight = dp(48) // Keep the playback keys in place when Bluetooth takes over.
        style(false)
        addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(duck, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)).apply { marginStart = dp(8) })
        refresh()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Choose the label for the wider, enabled state in both cases. The
        // wrap-content button itself shrinks when the leading dot disappears.
        val available = MeasureSpec.getSize(widthMeasureSpec) - dp(8) -
            duck.paddingStart - duck.paddingEnd - dotSize - dotGap
        val fits = title.paint.measureText(title.text.toString()) + duck.paint.measureText(full) <= available
        val label = if (fits || MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) full else short
        if (duck.text != label) {
            duck.textOn = label
            duck.textOff = label
            duck.text = label
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun style(on: Boolean) {
        duck.setTextColor(if (on) selected.selectedPillText else palette.textSecondary)
        val fill = UiComponents.rippleSurface(
            if (on) selected.selectedPillBg else palette.rowIdleBg, dp(12).toFloat(),
            palette.ripple, if (on) Color.TRANSPARENT else palette.rowIdleBorder, dp(1)
        )
        duck.background = InsetDrawable(fill, 0, touchInset, 0, touchInset)
        duck.setPadding(dp(9), 0, dp(9), 0)
        val dot = if (on) UiComponents.roundedDrawable(palette.statusSuccess, dotSize / 2f).apply {
            setBounds(0, 0, dotSize, dotSize)
        } else null
        duck.compoundDrawablePadding = if (on) dotGap else 0
        duck.setCompoundDrawablesRelative(dot, null, null, null)
    }

    private fun requestChange() {
        if (DeskLink.btLive) {
            refresh()
            return
        }
        val sent = DeskLink.canControl &&
            DeskLink.send(packet("mix", "k" to "duck", "v" to if (duck.isChecked) 1 else 0))
        if (sent) {
            waiting = true
            duck.isClickable = false
            postDelayed(expire, 1500)
        } else {
            refresh()
            Toast.makeText(context, R.string.desk_pc_off, Toast.LENGTH_SHORT).show()
        }
    }

    fun refresh() {
        val visible = DeskLink.canControl && !DeskLink.btLive
        duck.visibility = if (visible) VISIBLE else GONE
        val current = DeskLink.state.optBoolean("duck")
        if (waiting && visible && duck.isChecked != current) return
        if (waiting) removeCallbacks(expire)
        waiting = false
        duck.isClickable = visible
        if (duck.isChecked != current) duck.isChecked = current
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(expire)
        waiting = false
        super.onDetachedFromWindow()
    }
}
