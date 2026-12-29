package com.cozyting.app.ui

import android.animation.ValueAnimator
import android.content.Context
import android.view.Gravity
import android.view.animation.LinearInterpolator
import android.widget.TextView
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Distance is in pixels. Keep the same visual speed at every density and
 * leave the full first and last words still for a second at each end. */
internal class NameTravel(val distance: Int, density: Float) {
    val movingMs = (distance * 1000f / (22f * density)).roundToInt().coerceAtLeast(1)
    val durationMs = movingMs + 2000
    fun offset(ms:Int):Int =
        (distance * ((ms-1000).toFloat()/movingMs).coerceIn(0f,1f)).roundToInt()
}

/** Only the glyphs move. Neither the controls nor the accessibility label
 * follow the scroll offset. Each card owns its animator for its visible life. */
internal class SpeakerNameView(context: Context):TextView(context) {
    private var ticker:ValueAnimator?=null
    private var lastOverflow=0
    private var visibleToUser=false
    init {
        isSingleLine=true
        setHorizontallyScrolling(true)
        ellipsize=null
        gravity=Gravity.START or Gravity.CENTER_VERTICAL
        isHorizontalScrollBarEnabled=false
        isVerticalScrollBarEnabled=false
        isFocusable=false
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        super.onLayout(changed,l,t,r,b)
        updateScroll()
    }
    override fun onVisibilityAggregated(isVisible:Boolean){
        super.onVisibilityAggregated(isVisible)
        visibleToUser=isVisible
        updateScroll()
    }
    override fun onDetachedFromWindow(){
        visibleToUser=false
        stopScroll()
        super.onDetachedFromWindow()
    }
    private fun stopScroll(){
        ticker?.cancel()
        ticker=null
        lastOverflow=0
        scrollTo(0,0)
    }
    private fun updateScroll(){
        val available=width-compoundPaddingLeft-compoundPaddingRight
        val line=layout
        if(!visibleToUser || !isAttachedToWindow || available<=0 || line==null ||
            line.lineCount==0 || !ValueAnimator.areAnimatorsEnabled()){
            stopScroll()
            return
        }
        val extra=ceil(line.getLineWidth(0)).toInt()-available
        if(extra<=0){stopScroll();return}
        if(extra==lastOverflow && ticker!=null)return
        stopScroll()
        lastOverflow=extra
        val travel=NameTravel(extra,resources.displayMetrics.density)
        ticker=ValueAnimator.ofInt(0,travel.durationMs).apply{
            duration=travel.durationMs.toLong()
            repeatCount=ValueAnimator.INFINITE
            repeatMode=ValueAnimator.REVERSE
            interpolator=LinearInterpolator()
            addUpdateListener { step->
                val x=travel.offset(step.animatedValue as Int)
                if(x!=scrollX)scrollTo(x,0)
            }
            start()
        }
    }
}
