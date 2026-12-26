package com.cozyting.app.link

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import com.cozyting.app.R
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette

internal enum class OutputChoice(val title: Int, val detail: Int, val phone: Boolean, val pc: Boolean) {
    BOTH(R.string.route_mix, R.string.route_mix_detail, true, true),
    PC(R.string.route_pc, R.string.route_pc_detail, false, true),
    PHONE(R.string.route_phone, R.string.route_phone_detail, true, false),
    LOCAL(R.string.route_local, R.string.route_local_detail, false, false);

    fun togglePhone() = from(!phone, pc)
    fun togglePc() = from(phone, !pc)

    enum class Transition {
        KEEP, START_PC, STOP_PC, RELEASE_TO_PHONE, START_PHONE, YIELD_TO_PC,
        STOP_PHONE, JOIN, HAND_BACK, KEEP_PC, STOP_BOTH
    }

    fun transitionTo(goal: OutputChoice): Transition = when {
        goal == this -> Transition.KEEP
        goal == BOTH -> Transition.JOIN
        this == BOTH -> when (goal) {
            PC -> Transition.KEEP_PC
            PHONE -> Transition.HAND_BACK
            else -> Transition.STOP_BOTH
        }
        goal == PC -> if (this == PHONE) Transition.YIELD_TO_PC else Transition.START_PC
        goal == PHONE -> if (this == PC) Transition.RELEASE_TO_PHONE else Transition.START_PHONE
        this == PC -> Transition.STOP_PC
        else -> Transition.STOP_PHONE
    }

    companion object {
        private fun from(phone: Boolean, pc: Boolean) = entries.first { it.phone == phone && it.pc == pc }

        fun current(phone: Boolean, desktop: Boolean, relay: Boolean, receiving: Boolean): OutputChoice? {
            // Never highlight an unacknowledged handoff as an active route.
            if (relay || receiving) return if (phone && desktop && relay && receiving) BOTH else null
            if (phone && desktop) return null
            return when {
                phone -> PHONE
                desktop -> PC
                else -> LOCAL
            }
        }
    }
}

/** The notification has independent switches. In-app panels keep explicit destinations. */
internal data class RouteKey(val title: Int, val detail: Int, val active: Boolean, val target: OutputChoice?)

internal fun LinearLayout.addOutputChoices(
    palette: UiPalette, controls: RouteControls, waiting: Boolean, compact: Boolean = false,
    choose: (OutputChoice) -> Unit,
) {
    val ctx = context
    fun dp(value: Int) = UiComponents.dp(ctx, value)
    for ((rowIndex, pair) in controls.panelKeys.chunked(2).withIndex()) {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }
        addView(row, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = if (compact && rowIndex == 0) 0 else dp(if (compact) 6 else 8)
        })
        pair.forEachIndexed { index, key ->
            val choice = requireNotNull(key.target)
            val checked = key.active
            val available = controls.permitsExit(choice) || !waiting && !controls.busy && (choice != OutputChoice.BOTH || controls.mixAllowed || checked)
            val tile = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                val vertical = dp(if (compact) 6 else 10)
                setPadding(dp(6), vertical, dp(6), vertical)
                minimumHeight = dp(if (compact) 56 else 70)
                background = UiComponents.rippleSurface(
                    fillColor = if (checked) palette.accentSoftBg else palette.controlSurface,
                    radiusPx = dp(14).toFloat(),
                    rippleColor = palette.ripple,
                    strokeColor = if (checked) palette.accent else palette.panelBorder,
                    strokeWidthPx = dp(if (checked) 2 else 1),
                )
                contentDescription = ctx.getString(key.title) + " · " + ctx.getString(key.detail)
                isSelected = checked
                isFocusable = true
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = android.widget.RadioButton::class.java.name
                        info.isCheckable = true
                        info.isChecked = checked
                    }
                }
                fun caption(value: Int, heading: Boolean) {
                    addView(TextView(ctx).apply {
                        text = if (heading && checked) ctx.getString(R.string.route_selected, ctx.getString(value))
                               else ctx.getString(value)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        gravity = Gravity.CENTER
                        textSize = if (heading) 14f else 11.5f
                        if (heading) setTypeface(null, Typeface.BOLD) else setPadding(0,dp(3),0,0)
                        setTextColor(if (checked) palette.accentBright else if (heading) palette.textPrimary else palette.textSecondary)
                    })
                }
                caption(key.title, true)
                caption(key.detail, false)
                setOnClickListener {
                    val live = RouteControls.live()
                    if (live.linked != controls.linked || live.actionOrigin != controls.actionOrigin) {
                        android.widget.Toast.makeText(ctx, R.string.notice_route_changed, android.widget.Toast.LENGTH_SHORT).show()
                    } else if (!checked) choose(choice)
                }
                isEnabled = available
                if (!available && !checked) alpha = .55f
            }
            row.addView(tile, LinearLayout.LayoutParams(0, -1, 1f).apply { if (index == 0) marginEnd = dp(8) })
        }
    }
}
