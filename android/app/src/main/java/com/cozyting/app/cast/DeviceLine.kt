package com.cozyting.app.cast

import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.cozyting.app.R
import java.text.BreakIterator
import kotlin.math.ceil

/** Only the receiver area moves. SystemUI drives the animation while the shade is visible. */
internal data class DeviceLine(
    val title: String,
    val fixed: String = title,
    val pages: List<String> = emptyList(),
    val total: String = "",
    val cellPx: Int = 0,
) {
    fun bind(ctx: Context, views: RemoteViews, home: PendingIntent) {
        views.setTextViewText(R.id.notice_heading, fixed)
        views.setTextViewText(R.id.notice_total, total)
        views.setViewVisibility(R.id.notice_total, if (total.isEmpty()) View.GONE else View.VISIBLE)
        views.setOnClickPendingIntent(R.id.notice_total, home)
        views.applyHeadingColor(ctx, R.id.notice_total)
        views.removeAllViews(R.id.notice_devices)
        views.setViewVisibility(R.id.notice_devices, if (pages.isEmpty()) View.GONE else View.VISIBLE)
        if (pages.isEmpty()) return

        // The second half of each strip duplicates the first half of the next.
        // Translation is linear for the entire interval. SystemUI owns the clock.
        val roll = RemoteViews(ctx.packageName, R.layout.link_notice_devices)
        repeat(maxOf(2, pages.size)) { i ->
            val strip = RemoteViews(ctx.packageName, R.layout.link_notice_device)
            if (Build.VERSION.SDK_INT >= 31) {
                strip.setViewLayoutWidth(R.id.notice_strip, cellPx * 2f, TypedValue.COMPLEX_UNIT_PX)
            }
            strip.setTextViewText(R.id.notice_device, pages[i % pages.size])
            strip.setTextViewText(R.id.notice_successor, pages[(i + 1) % pages.size])
            strip.applyHeadingColor(ctx, R.id.notice_device)
            strip.applyHeadingColor(ctx, R.id.notice_successor)
            roll.addView(R.id.notice_roll, strip)
        }
        roll.setDisplayedChild(R.id.notice_roll, 0)
        views.addView(R.id.notice_devices, roll)
        views.setContentDescription(R.id.notice_devices, pages.joinToString("、"))
        views.setOnClickPendingIntent(R.id.notice_devices, home)
    }

    private fun RemoteViews.applyHeadingColor(ctx: Context, id: Int) {
        if (Build.VERSION.SDK_INT >= 31) setColor(id, "setTextColor", R.color.notice_headline)
        else setTextColor(id, ctx.getColor(R.color.notice_headline))
    }

    companion object {
        private val separator = Regex("""\s*·\s*""")

        fun compose(ctx: Context, source: String, receivers: List<String>): DeviceLine {
            if (receivers.isEmpty()) return DeviceLine(source)
            val r = ctx.resources
            val zh = r.configuration.locales[0].language == "zh"
            val names = receivers.map { raw ->
                raw.replace('\n', ' ').trim().ifBlank { ctx.getString(R.string.notice_receiver) }
            }
            val summary = if (names.size == 1) names.first()
                else ctx.getString(R.string.notice_device_count, names.first(), names.size)
            val title = ctx.getString(R.string.notice_heading_device, source, summary)
            val dm = r.displayMetrics
            val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, dm)
            }
            // Leave room for the system's icon, edge padding and the gap between slides.
            val width = (r.configuration.screenWidthDp - 80).coerceIn(178, 320) * dm.density
            if (names.size == 1 && paint.measureText(title) <= width - 3 * dm.density) return DeviceLine(title)
            val dot = ctx.getString(R.string.notice_heading_device, "", "")
            val total = if (names.size > 1) ctx.getString(R.string.notice_device_count, "", names.size).trim() else ""
            val limit = width * 0.50f - paint.measureText(dot)
            val label = if (zh && paint.measureText(source) > limit) separator.replace(source, "·") else source
            val lead = TextUtils.ellipsize(label, paint, limit, TextUtils.TruncateAt.END).toString() + dot
            val visible = width - paint.measureText(lead) - paint.measureText(total)
            val gap = 18 * dm.density
            // API 29–30 use the width from the XML. Bound each chunk to avoid
            // oversized RemoteViews while preserving grapheme boundaries.
            val cap = if (Build.VERSION.SDK_INT >= 31) 240 * dm.density else 192 * dm.density
            val slides = names.flatMap { chunks(it, paint, cap - gap) }.take(24)
            val longest = slides.maxOf { paint.measureText(it) }
            val slot = maxOf(longest + gap, visible + 6 * dm.density).coerceAtMost(cap)
            return DeviceLine(title, lead, slides, total, ceil(slot).toInt())
        }

        private fun chunks(s: String, p: TextPaint, width: Float): List<String> {
            if (p.measureText(s) <= width) return listOf(s)
            val boundaries = BreakIterator.getCharacterInstance().apply { setText(s) }
            val pieces = mutableListOf<String>()
            var start = 0
            while (start < s.length) {
                val guess = start + p.breakText(s, start, s.length, true, width, null)
                val end = if (guess == s.length) guess else {
                    val cut = boundaries.preceding(guess + 1)
                    if (cut > start) cut else boundaries.following(start)
                }
                pieces += s.substring(start, end)
                start = end
            }
            return pieces
        }
    }
}
