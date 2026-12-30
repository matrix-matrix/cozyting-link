package com.cozyting.app.link

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.InsetDrawable
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.View
import android.text.TextUtils
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.ToggleButton
import kotlin.math.roundToInt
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

    private val amount = TextView(context).apply {
        textSize=12f
        setSingleLine()
        isFocusable=true
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        minWidth = dp(52)
        setOnClickListener { openLevels() }
    }
    // Use the actual advance of one regular space on each side of the rule.
    // This follows the user's typeface and text scale without changing hit height.
    private val separatorSpace = duck.paint.measureText(" ").roundToInt().coerceAtLeast(1)
    private val divider = View(context).apply { importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO }
    private var panel: DuckLevelPanel? = null
    private var split=false
    private var level=32
    private var lastEdit=0
    private var lastSend=0L
    private var lastSent=-1
    private var pending=false
    private val fallback=Runnable { pending=false;lastEdit=0;refresh() }
    private val trailing=Runnable { sendLevel() }

    private fun openLevels(){
        if(!split || !DeskLink.canControl || DeskLink.btLive)return
        if(panel!=null){panel?.window?.dismiss();return}
        val popup=DuckLevelPanel(context,palette,::chooseLevel)
        panel=popup
        popup.display(level,duck.isChecked,DeskLink.state.optInt("pc",100).coerceIn(0,100))
        popup.window.setOnDismissListener {
            if(panel===popup)panel=null
            if(pending && lastSent!=level)sendLevel()
        }
        popup.open(amount)
    }

    private fun renderLevel(){
        val next=when(level){
            0 -> context.getString(R.string.duck_mute)
            100 -> context.getString(R.string.duck_unchanged)
            else -> context.getString(R.string.duck_to,level)
        }
        if(amount.text!=next)amount.text=next
        amount.contentDescription=context.getString(R.string.duck_desc,level)
        panel?.display(level,duck.isChecked,DeskLink.state.optInt("pc",100).coerceIn(0,100))
    }

    private fun chooseLevel(value:Int,commit:Boolean){
        if(!split || !DeskLink.canControl || DeskLink.btLive)return
        level=value.coerceIn(0,100)
        renderLevel()
        pending=true
        removeCallbacks(fallback)
        removeCallbacks(trailing)
        val delay=45-(SystemClock.elapsedRealtime()-lastSend)
        if (commit || delay<=0)sendLevel() else postDelayed(trailing,delay)
    }

    private fun sendLevel(){
        removeCallbacks(trailing)
        if(!pending || !split || !DeskLink.canControl || DeskLink.btLive)return
        val edit=nextEdit()
        if (DeskLink.send(packet("mix","k" to "duckPercent","v" to level,"edit" to edit))) {
            lastEdit=edit
            lastSent=level
            lastSend=SystemClock.elapsedRealtime()
            removeCallbacks(fallback)
            postDelayed(fallback,1800)
        } else {
            pending=false
            lastEdit=0
            refresh()
            Toast.makeText(context,R.string.desk_pc_off,Toast.LENGTH_SHORT).show()
        }
    }

    private fun cancelEdit(){
        pending=false
        lastEdit=0
        removeCallbacks(trailing)
        removeCallbacks(fallback)
        panel?.window?.dismiss()
    }

    private companion object {
        private var serial=0
        fun nextEdit():Int {serial=if(serial==Int.MAX_VALUE)1 else serial+1;return serial}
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
        addView(divider, LayoutParams(dp(1),dp(48) - 2*touchInset))
        addView(amount, LayoutParams(LayoutParams.WRAP_CONTENT,dp(48)))
        refresh()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Choose the label for the wider, enabled state in both cases. The
        // wrap-content button itself shrinks when the leading dot disappears.
        val available = MeasureSpec.getSize(widthMeasureSpec) - dp(8) -
            duck.paddingStart - duck.paddingEnd - dotSize - dotGap
        val amountWidth = if (split) dp(1) + maxOf(amount.minWidth,
            kotlin.math.ceil(amount.paint.measureText(amount.text.toString())).toInt() +
                amount.compoundPaddingStart + amount.compoundPaddingEnd) else 0
        val room = available - title.paint.measureText(title.text.toString()) - amountWidth
        val label = when {
            MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED || duck.paint.measureText(full)<=room -> full
            !split || duck.paint.measureText(short)<=room -> short
            else -> context.getString(R.string.duck_tiny)
        }
        if (duck.text != label) {
            duck.textOn = label
            duck.textOff = label
            duck.text = label
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    // A single continuous pill for both hit targets. The ripple masks and
    // short divider share that surface, including its outer idle border.
    private var pill: GradientDrawable? = null

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (split && duck.visibility == VISIBLE) {
            pill?.apply {
                setBounds(minOf(duck.left, amount.left), duck.top + touchInset,
                    maxOf(duck.right, amount.right), duck.bottom - touchInset)
                draw(canvas)
            }
        }
        super.dispatchDraw(canvas)
    }

    private fun style(on: Boolean) {
        val tint = if (on) selected.selectedPillText else palette.textSecondary
        val fill = if (on) selected.selectedPillBg else palette.rowIdleBg
        val stroke = if (on) Color.TRANSPARENT else palette.rowIdleBorder
        val r = dp(12).toFloat()
        duck.setTextColor(tint)
        if (!split) {
            pill = null
            val single = UiComponents.rippleSurface(fill, r, palette.ripple, stroke, dp(1))
            duck.background = InsetDrawable(single, 0, touchInset, 0, touchInset)
            duck.setPadding(dp(9), 0, dp(9), 0)
        } else {
            pill = UiComponents.roundedDrawable(fill, r, stroke, dp(1))
            fun half(start: Boolean): InsetDrawable {
                val mask = GradientDrawable().apply {
                    cornerRadii = if (start != (layoutDirection == LAYOUT_DIRECTION_RTL))
                        floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
                    else floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
                    setColor(Color.WHITE)
                }
                val ripple = RippleDrawable(ColorStateList.valueOf(palette.ripple), null, mask)
                return InsetDrawable(ripple, 0, touchInset, 0, touchInset)
            }
            // Keep extra width at the outer edge even for a short percentage.
            duck.background = half(true)
            duck.setPaddingRelative(dp(9), 0, separatorSpace, 0)
            amount.background = half(false)
            amount.setPaddingRelative(separatorSpace, 0, dp(9), 0)
            amount.setTextColor(tint)
            val chevron = context.getDrawable(R.drawable.ic_ui_chevron_down)?.mutate()?.apply {
                setTint(tint)
                setBounds(0, 0, dp(11), dp(11))
            }
            amount.setCompoundDrawablesRelative(null, null, chevron, null)
            amount.compoundDrawablePadding = dp(2)
            val line = android.graphics.drawable.ColorDrawable((tint and 0x00ffffff) or 0x31000000)
            val pad = (dp(48) - 2 * touchInset - dp(13)) / 2
            divider.background = InsetDrawable(line, 0, pad, 0, pad)
        }
        invalidate()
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
        val state=DeskLink.state
        val supports=visible && state.optInt("duckPercent",-1) in 0..100
        if(split!=supports){
            split=supports
            if(!supports)cancelEdit()
            style(duck.isChecked)
            requestLayout()
        }
        amount.visibility=if(split) VISIBLE else GONE
        divider.visibility=amount.visibility
        val current = state.optBoolean("duck")
        if (!waiting || !visible || duck.isChecked == current) {
            if(waiting)removeCallbacks(expire)
            waiting=false
            duck.isClickable=visible
            if(duck.isChecked!=current)duck.isChecked=current
        }
        if(split){
            if(pending && lastEdit!=0 && state.optInt("duckAck")==lastEdit && lastSent==level){
                pending=false
                removeCallbacks(fallback)
            }
            if(!pending && panel?.tracking!=true)level=state.optInt("duckPercent",32).coerceIn(0,100)
            renderLevel()
        }
    }

    override fun onDetachedFromWindow() {
        cancelEdit()
        removeCallbacks(expire)
        waiting = false
        super.onDetachedFromWindow()
    }
}
