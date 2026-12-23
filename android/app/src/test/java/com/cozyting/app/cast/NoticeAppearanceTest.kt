package com.cozyting.app.cast

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.cozyting.app.MainActivity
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
    @Test fun exampleWithShortRoomLabels() = render(true, example = true)
    @Test fun phoneWithShortRoomLabels() = render(false, example = true)

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h800dp-notnight-xxhdpi")
    fun connectedLocalDay() = render(true, night = false, local = true)

    @Test fun connectedLocalNight() = render(true, local = true)

    @Test
    @Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h800dp-notnight-xxhdpi")
    fun castDay() = render(true, night = false)

    @Test
    fun directDesktopAndMixKeepBothRoomNamesForIdenticalModels() {
        val ctx = RuntimeEnvironment.getApplication()
        val model = "Xiaomi 智能家庭屏 10"
        fun device(id: String, room: String) = CastRouteSelection.Device(
            id, model, CastRouteSelection.Kind.SPEAKER, true, roomName = room)
        fun remote(id: String, room: String) = org.json.JSONObject()
            .put("id", id).put("name", "$room·$model").put("roomName", room).put("deviceName", model)
        val a = device("a", "客厅")
        val b = device("b", "卧室")
        val remote = listOf(remote("b", "卧室"), remote("a", "客厅"))
        for (labels in listOf(
            SpeakerLabels.labels(listOf(a, b), emptyList()),
            SpeakerLabels.labels(emptyList(), remote),
            SpeakerLabels.labels(listOf(a, b.copy(roomName = "")), remote)
        )) {
            val line = DeviceLine.compose(ctx, "全局媒体", listOf(labels.getValue("a"), labels.getValue("b")))
            assertEquals(listOf("客厅·Xiaomi 智能家庭屏 10", "卧室·Xiaomi 智能家庭屏 10"), line.pages)
            assertEquals("等 2 台", line.total)
            assertEquals("全局媒体 · ", line.fixed)
        }
        assertEquals("书房·Studio · Pro  7", SpeakerLabels.display("书房", "Studio · Pro  7"))
        assertEquals("Xiaomi Sound 2", SpeakerLabels.display("", "Xiaomi Sound 2"))
        assertEquals("客厅·My Speaker", SpeakerLabels.labels(listOf(a),
            listOf(org.json.JSONObject().put("id", "a").put("roomName", "客厅")
                .put("deviceName", "My Speaker")))["a"])
        assertEquals(model, SpeakerLabels.labels(listOf(b.copy(roomName = "")), emptyList())["b"])
        assertEquals("", SpeakerLabels.labels(listOf(a.copy(name = "a", roomName = "")), emptyList())["a"])
    }

    @Test
    fun shortAndLongNames() {
        val ctx = RuntimeEnvironment.getApplication()
        val short = DeviceLine.compose(ctx, "全局媒体", listOf("卧室"))
        assertEquals("全局媒体 · 卧室", short.fixed)
        assertTrue(short.pages.isEmpty())
        val longRoom = "东侧长走廊尽头靠窗的书房·小米智能家庭屏10"
        val long = DeviceLine.compose(ctx, "全局媒体", listOf(longRoom))
        assertTrue(long.pages.size > 1)
        assertEquals(longRoom, long.pages.joinToString(""))
        assertEquals("全局媒体 · ", long.fixed)
    }

    @Test
    fun roomsChangeWithoutReusingStaleSlides() {
        val ctx = RuntimeEnvironment.getApplication()
        val home = PendingIntent.getActivity(ctx, 9, MainActivity.homeIntent(ctx), PendingIntent.FLAG_IMMUTABLE)
        val state = RouteControls.state(true, false, true, true, true, true, true, false, true, true)
        fun layout(vararg rooms: String) = NoticeRoutes.view(ctx, state, home,
            DeviceLine.compose(ctx, "音乐", rooms.toList()))
        val banner = layout("客厅", "卧室").apply(ctx, FrameLayout(ctx))
        val slides = banner.findViewById<android.widget.ViewFlipper>(R.id.notice_roll)
        slides.showNext()
        assertEquals("卧室", slides.currentView.findViewById<TextView>(R.id.notice_device).text)
        assertTrue(banner.findViewById<View>(R.id.notice_devices).isClickable)
        layout("书房").reapply(ctx, banner)
        assertEquals(View.GONE, banner.findViewById<View>(R.id.notice_devices).visibility)
        assertNull(banner.findViewById<View>(R.id.notice_roll))
        assertEquals("音乐 · 书房", banner.findViewById<TextView>(R.id.notice_heading).text)
    }

    private fun render(linked: Boolean, night: Boolean = true, local: Boolean = false, example: Boolean = false) {
        val ctx = RuntimeEnvironment.getApplication()
        val home = PendingIntent.getActivity(ctx, 9, MainActivity.homeIntent(ctx), PendingIntent.FLAG_IMMUTABLE)
        val demoNames = if (example) listOf("客厅·家庭屏", "卧室·音箱")
            else listOf("客厅·Xiaomi 智能家庭屏 10", "卧室·Xiaomi 智能家庭屏 10")
        val line = if (local) DeviceLine(ctx.getString(R.string.link_notice_local_connected))
            else DeviceLine.compose(ctx,
                ctx.getString(R.string.cast_notif_title_casting, ctx.getString(R.string.cast_notif_global_media)),
                demoNames)
        val mode = RouteControls.state(!local, false, linked, linked, linked && !local, linked && !local, linked && !local, false, linked, true)
        val view = NoticeRoutes.view(ctx, mode, home, line).apply(ctx, FrameLayout(ctx))
        val scale = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * scale).toInt()
        view.measure(View.MeasureSpec.makeMeasureSpec(dp(288), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dp(48), View.MeasureSpec.AT_MOST))
        view.layout(0,0,view.measuredWidth,view.measuredHeight)
        val heading = view.findViewById<TextView>(R.id.notice_heading)
        val first = view.findViewById<TextView>(R.id.notice_phone)
        val second = view.findViewById<TextView>(R.id.notice_second)
        if (linked) {
            assertEquals(if (local) "手机·本地" else "手机·投送中", first.text.toString())
            assertEquals(if (local) "电脑·本地" else "电脑·投送中", second.text.toString())
        }
        assertEquals(line.fixed, heading.text)
        if (!local) {
            val roll = view.findViewById<android.widget.ViewFlipper>(R.id.notice_roll)
            assertEquals(demoNames, line.pages)
            assertEquals(2, roll.childCount)
            assertNotNull(roll.inAnimation)
            assertEquals(5200L, roll.inAnimation.duration)
            assertTrue(roll.inAnimation.interpolator is android.view.animation.LinearInterpolator)
            val total = view.findViewById<TextView>(R.id.notice_total)
            assertEquals("等 2 台", total.text)
            assertEquals(view.width, total.right)
            assertEquals(heading.baseline, total.baseline)
            assertEquals(0, total.layout.getEllipsisCount(0))
            assertTrue(roll.isAutoStart)
            val strip = roll.currentView
            val page = strip.findViewById<TextView>(R.id.notice_device)
            val next = strip.findViewById<TextView>(R.id.notice_successor)
            assertEquals(line.cellPx * 2, strip.width)
            assertEquals(line.cellPx, next.left)
            assertEquals(line.pages.last(), next.text)
            assertTrue(roll.width <= page.width)
            assertEquals(0, next.layout.getEllipsisCount(0))
            assertEquals(0f, roll.inAnimation.interpolator.getInterpolation(0f), 0.001f)
            assertEquals(0.5f, roll.inAnimation.interpolator.getInterpolation(0.5f), 0.001f)
            assertEquals(1f, roll.inAnimation.interpolator.getInterpolation(1f), 0.001f)
            assertEquals(0, page.layout.getEllipsisCount(0))
            assertEquals(line.pages.first(), page.text)
            assertEquals(heading.baseline, page.baseline)
        }
        assertTrue(view.height in dp(42)..dp(43))
        val switches = view.findViewById<View>(R.id.notice_switches)
        assertEquals(dp(4), switches.top - heading.bottom)
        assertEquals(0, heading.left + heading.compoundPaddingLeft)
        assertEquals(heading.left, switches.left + first.left)
        assertEquals(view.width, switches.left + second.right)
        assertEquals(dp(6), second.left - first.right)
        for (button in listOf(first, second)) {
            val background = button.background as android.graphics.drawable.GradientDrawable
            assertEquals(dp(4).toFloat(), background.cornerRadius, 0.5f)
        }
        val expectedSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, 14f, ctx.resources.displayMetrics)
        assertEquals(expectedSize, heading.textSize, 1f)
        assertTrue(heading.lineHeight <= heading.height)
        assertTrue(heading.layout.getLineWidth(0) <= heading.width + 1f)
        for (v in listOf(heading,first,second)) {
            assertTrue(v.isClickable)
            assertFalse(v.typeface?.isBold == true)
            assertEquals(1,v.lineCount)
            assertEquals(0, v.layout.getEllipsisCount(0))
            if (night || (v !== heading && linked && !local)) {
                assertTrue(Color.luminance(v.currentTextColor) > .80f)
            } else {
                assertTrue(Color.luminance(v.currentTextColor) < .25f)
            }
        }
        val image = Bitmap.createBitmap(view.width+dp(16),view.height+dp(12),Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        canvas.drawColor(if (night) Color.rgb(35,39,46) else Color.WHITE)
        canvas.translate(dp(8).toFloat(),dp(6).toFloat())
        view.draw(canvas)
        val dir = File("build/ui-previews").apply { mkdirs() }
        val name = when {
            example -> if (linked) "notification-example.png" else "notification-phone-example.png"
            local -> if (night) "notification-local-dark.png" else "notification-local-day.png"
            !night -> "notification-day.png"
            linked -> "notification-dark.png"
            else -> "notification-phone.png"
        }
        File(dir, name).outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }
}
