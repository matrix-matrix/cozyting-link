package com.cozyting.app.link

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.TextView
import com.cozyting.app.R
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette

/** Only UI values live here. The desktop owns the saved mix and its DSP. */
internal class DuckLevelPanel(
    private val ctx: Context,
    private val colors: UiPalette,
    private val choose: (Int, Boolean) -> Unit,
) {
    private fun dp(n:Int) = UiComponents.dp(ctx,n)
    private fun caption(size: Float=12f, strong: Boolean=false) = TextView(ctx).apply {
        textSize=size
        setTextColor(if(strong) colors.textPrimary else colors.textSecondary)
        if(strong) setTypeface(null,Typeface.BOLD)
    }
    private fun row()=LinearLayout(ctx).apply { gravity=Gravity.CENTER_VERTICAL; isBaselineAligned=false }
    private val body=LinearLayout(ctx).apply {
        orientation=LinearLayout.VERTICAL
        setPadding(dp(16),dp(14),dp(16),dp(12))
    }
    private val scroll=android.widget.ScrollView(ctx).apply {
        isFillViewport=false
        addView(body,android.widget.FrameLayout.LayoutParams(-1,-2))
    }
    val window=PopupWindow(scroll,dp(340),-2,true).apply {
        setBackgroundDrawable(UiComponents.roundedDrawable(
            if(colors.isDark)0xFF1D2532.toInt() else 0xFFFFFFFF.toInt(),dp(18).toFloat(),colors.panelBorder,dp(1)))
        elevation=dp(10).toFloat()
        isOutsideTouchable=true
        inputMethodMode=PopupWindow.INPUT_METHOD_NOT_NEEDED
    }
    private val number=caption(18f,true).apply { setTextColor(colors.forSpeakerRows().selectedPillText) }
    val slider=SeekBar(ctx).apply {
        max=100
        progressTintList=ColorStateList.valueOf(colors.accent)
        thumbTintList=ColorStateList.valueOf(colors.accent)
        progressBackgroundTintList=ColorStateList.valueOf(colors.trackIdle)
        setPadding(dp(9),0,dp(9),0)
        contentDescription=ctx.getString(R.string.duck_retain)
    }
    private val summary=caption().apply { gravity=Gravity.CENTER; setPadding(0,dp(8),0,0) }
    private val levels=listOf(15 to R.string.duck_books,32 to R.string.duck_normal,60 to R.string.duck_light)
    val presets=levels.map { (value,label) ->
        caption(12f).apply {
            text=ctx.getString(R.string.duck_preset,ctx.getString(label),value)
            gravity=Gravity.CENTER
            isFocusable=true
            minHeight=dp(44)
            setPadding(dp(2),dp(5),dp(2),dp(5))
            setOnClickListener { choose(value,true) }
        }
    }
    var tracking=false
        private set

    init {
        body.addView(row().apply {
            addView(caption(14f,true).apply { setText(R.string.duck_retain) },LinearLayout.LayoutParams(0,-2,1f))
            addView(number,LinearLayout.LayoutParams(-2,-2).apply { marginStart=dp(6) })
        })
        body.addView(slider, LinearLayout.LayoutParams(-1,dp(48)))
        body.addView(row().apply {
            addView(caption(11f).apply { setText(R.string.duck_mute) },LinearLayout.LayoutParams(0,-2,1f))
            addView(caption(11f).apply { setText(R.string.duck_original) })
        })
        body.addView(row().apply {
            for((i,preset) in presets.withIndex())addView(preset, LinearLayout.LayoutParams(0,-2,1f).apply {
                if(i>0)marginStart=dp(6)
            })
        },LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(10) })
        body.addView(summary,LinearLayout.LayoutParams(-1,-2))
        slider.setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) {tracking=true}
            override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                if(user)choose(value,!tracking)
            }
            override fun onStopTrackingTouch(bar: SeekBar) {tracking=false;choose(bar.progress,true)}
        })
    }

    fun open(anchor: View){
        // Flyme clamps WRAP_CONTENT to the space *below* a bottom anchor.
        // Measure in advance, then place the whole popup in the visible frame.
        val root=anchor.rootView
        val origin=IntArray(2).also {root.getLocationOnScreen(it)}
        val frame=android.graphics.Rect().also {anchor.getWindowVisibleDisplayFrame(it)}
        if(frame.isEmpty)frame.set(origin[0],origin[1],origin[0]+root.width,origin[1]+root.height)
        val pos=IntArray(2).also {anchor.getLocationOnScreen(it)}
        val padding=dp(12)
        val xMin=maxOf(frame.left,origin[0])+padding
        val xMax=minOf(frame.right,origin[0]+root.width)-padding
        val width=minOf(dp(340),(xMax-xMin).coerceAtLeast(1))
        val top=maxOf(frame.top,origin[1])+padding
        val bottom=minOf(frame.bottom,origin[1]+root.height)-padding
        body.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
        val height=minOf(body.measuredHeight,(bottom-top).coerceAtLeast(1))
        val x=(pos[0]+anchor.width-width).coerceIn(xMin,maxOf(xMin,xMax-width))
        val y=popupTop(top,bottom,pos[1],pos[1]+anchor.height,height,dp(2))
        window.width=width
        window.height=height
        window.showAtLocation(root,Gravity.TOP or Gravity.START,x-origin[0],y-origin[1])
    }

    companion object {
        internal fun popupTop(top:Int,bottom:Int,anchorTop:Int,anchorBottom:Int,height:Int,gap:Int):Int {
            val below=anchorBottom+gap
            val above=anchorTop-gap-height
            return when {
                below+height<=bottom -> below
                above>=top -> above
                else -> (anchorTop+(anchorBottom-anchorTop-height)/2).coerceIn(top,maxOf(top,bottom-height))
            }
        }
    }

    fun display(value:Int,enabled:Boolean,pc:Int){
        if(!tracking && slider.progress!=value)slider.progress=value
        number.text=ctx.getString(R.string.duck_pct,value)
        for((i,button) in presets.withIndex()){
            val active=value==levels[i].first
            if(button.background!=null && button.isSelected==active)continue
            button.isSelected=active
            button.setTextColor(if(active) colors.forSpeakerRows().selectedPillText else colors.textSecondary)
            button.background=UiComponents.rippleSurface(if(active)colors.accentSoftBg else colors.rowIdleBg,
                dp(11).toFloat(),colors.ripple,if(active)colors.accent else colors.rowIdleBorder,dp(1))
        }
        val scaled=pc*value
        val effective=if(scaled%100==0)(scaled/100).toString() else
            java.text.NumberFormat.getNumberInstance(ctx.resources.configuration.locales[0]).apply {
                maximumFractionDigits=2
            }.format(scaled/100.0)
        summary.text=if(enabled)ctx.getString(R.string.duck_example,pc,effective) else ctx.getString(R.string.duck_disabled)
    }
}
