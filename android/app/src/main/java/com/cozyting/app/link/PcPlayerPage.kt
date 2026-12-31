package com.cozyting.app.link

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.cozyting.app.ui.UiComponents
import com.cozyting.app.ui.UiPalette
import kotlin.math.roundToInt

/** Paint only between the scrollable content and the opaque dock. No extra row or touch overlay. */
@android.annotation.SuppressLint("ViewConstructor") // Built with the home screen's scroll view and dock.
internal class PcPlayerPage(
    context: Context,
    private val scroll: ScrollView,
    private val dock: PcPlayerDock,
    palette: UiPalette,
) : LinearLayout(context) {
    private val fade = UiComponents.dpf(context, 48f)
    private val spread = UiComponents.dpf(context, 6f)
    private val radius = UiComponents.dp(context, UiPalette.RADIUS_CARD_DP).toFloat()
    private val peakAlpha = if (palette.isDark) 76 else 28
    private val edge = Paint()
    private val corner = Paint()
    private var opacity = 0

    init {
        orientation = VERTICAL
        addView(scroll, LayoutParams(-1, 0, 1f))
        addView(dock, LayoutParams(-1, -2))

        // A line and two matching radial ends follow the existing upper corners.
        // Build the gradients once. Scrolling only adjusts their shared alpha.
        val tint = if (palette.isDark) 0x00040b else 0x182743
        val colors = intArrayOf(255, 142, 56, 12, 0).map { (it shl 24) or tint }.toIntArray()
        val stops = FloatArray(colors.size) { i -> i.toFloat() / colors.lastIndex }
        edge.shader = LinearGradient(0f, 0f, 0f, -spread, colors, stops, Shader.TileMode.CLAMP)
        val arc = FloatArray(stops.size) { i -> (radius + stops[i] * spread) / (radius + spread) }
        corner.shader = RadialGradient(radius, radius, radius + spread, colors, arc, Shader.TileMode.CLAMP)

        scroll.setOnScrollChangeListener { _, _, _, _, _ -> updateShadow() }
        // Device discovery or a change in the capture scope can resize only the content.
        scroll.getChildAt(0).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateShadow() }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        updateShadow()
    }

    private fun updateShadow() {
        val overflow = scroll.getChildAt(0).bottom + scroll.paddingBottom - scroll.height
        val remaining = if (dock.visibility == VISIBLE && overflow > 0)
            overflow - scroll.scrollY.coerceAtLeast(0) else 0
        val t = (remaining / fade).coerceIn(0f, 1f)
        val next = (peakAlpha * t * t * (3f - 2f * t)).roundToInt()
        if (next == opacity) return
        opacity = next
        edge.alpha = next
        corner.alpha = next
        invalidate()
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child === dock && opacity > 0 && child.visibility == VISIBLE) {
            val save = canvas.save()
            val w = dock.width.toFloat()
            canvas.translate(dock.left.toFloat(), dock.top.toFloat())
            canvas.drawRect(radius, -spread, w - radius, 0f, edge)
            canvas.drawRect(0f, -spread, radius, radius, corner)
            canvas.translate(w, 0f)
            canvas.scale(-1f, 1f)
            canvas.drawRect(0f, -spread, radius, radius, corner)
            canvas.restoreToCount(save)
        }
        return super.drawChild(canvas, child, drawingTime)
    }
}
