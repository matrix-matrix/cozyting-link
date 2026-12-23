package com.cozyting.app.cast

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.cozyting.app.QuickCastPanelActivity
import com.cozyting.app.R
import com.cozyting.app.link.RouteControls
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h800dp-night-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoticeAppearanceTest {
    @Test fun pairedSwitches() = render(true)
    @Test fun phoneButtons() = render(false)

    private fun render(linked: Boolean) {
        val ctx = RuntimeEnvironment.getApplication()
        val quick = PendingIntent.getActivity(ctx, 9, QuickCastPanelActivity.createLaunchIntent(ctx), PendingIntent.FLAG_IMMUTABLE)
        val label = ctx.getString(R.string.notice_heading_device,
            ctx.getString(R.string.cast_notif_title_casting, ctx.getString(R.string.cast_notif_global_media)),
            "客厅 · Xiaomi 智能家庭屏 10")
        val mode = RouteControls.state(true, false, linked, linked, linked, linked, linked, false, linked, true)
        val view = NoticeRoutes.view(ctx, mode, quick, label).apply(ctx, FrameLayout(ctx))
        val scale = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * scale).toInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(dp(288), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dp(48), View.MeasureSpec.AT_MOST))
        view.layout(0,0,view.measuredWidth,view.measuredHeight)
        val heading = view.findViewById<TextView>(R.id.notice_heading)
        val first = view.findViewById<TextView>(R.id.notice_phone)
        val second = view.findViewById<TextView>(R.id.notice_second)
        assertEquals(label, heading.text)
        assertTrue(view.height in dp(42)..dp(43))
        assertTrue(heading.bottom <= view.findViewById<View>(R.id.notice_switches).top)
        assertTrue(first.right <= second.left)
        for (v in listOf(heading,first,second)) {
            assertTrue(v.isClickable)
            assertFalse(v.typeface?.isBold == true)
            assertEquals(1,v.lineCount)
            assertEquals(0,v.layout.getEllipsisCount(0))
            assertTrue(Color.luminance(v.currentTextColor) > .80f)
        }
        val image = Bitmap.createBitmap(view.width+dp(16),view.height+dp(12),Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(Color.rgb(35,39,46))
        canvas.translate(dp(8).toFloat(),dp(6).toFloat())
        view.draw(canvas)
        val dir = File("build/ui-previews").apply { mkdirs() }
        File(dir, if (linked) "notification-dark.png" else "notification-phone.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }
}
