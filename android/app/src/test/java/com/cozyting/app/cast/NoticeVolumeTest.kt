package com.cozyting.app.cast

import android.app.PendingIntent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.cozyting.app.MainActivity
import com.cozyting.app.R
import com.cozyting.app.link.RouteControls
import com.cozyting.app.ui.UiComponents
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "zh-rCN-w360dp-h800dp-notnight-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoticeVolumeTest {
    private val row = NoticeVolume(NoticeVolume.Owner.MIX, "now", 45, false)
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun actionsCannotLeakAcrossSessionsOrControlThePreviousRoute() {
        for (command in SpeakerSteps.stops + listOf(NoticeVolume.UP, NoticeVolume.DOWN, NoticeVolume.MUTE)) {
            val action = row.shortcut(ctx, command)
            assertTrue(shadowOf(action).isBroadcastIntent)
            assertTrue(action.isImmutable)
            val intent = shadowOf(action).savedIntent
            assertEquals(RouteReceiver::class.java.name, intent.component?.className)
            assertEquals(command, row.command(intent))
            assertNull(row.copy(session = "other").command(intent))
            assertNull(row.copy(owner = NoticeVolume.Owner.DESKTOP).command(intent))
            if (command == NoticeVolume.MUTE) assertNull(row.copy(muted = true).command(intent))
        }
        for (command in listOf(-1, 4, 57, 105, NoticeVolume.UNMUTE))
            assertNull(row.command(shadowOf(row.shortcut(ctx, command)).savedIntent))
    }

    @Test fun touchSnapsBeforeReleaseWhileExactFeedbackIsPreserved() {
        val bar = UiComponents.styledVolumeSeekBar(ctx, Color.BLUE, Color.RED, Color.GRAY, Color.WHITE, false)
        val changes = mutableListOf<Int>()
        val previews = mutableListOf<Int>()
        bar.onSpeakerChange({}, { previews.add(it) }, commit = { changes.add(it) })
        bar.progress = 43
        assertEquals(43, bar.progress)
        assertTrue(changes.isEmpty())
        bar.measure(exact(900), exact(120))
        bar.layout(0,0,900,120)
        fun touch(action: Int, percent: Int) {
            val x = bar.paddingLeft + (bar.width - bar.paddingLeft - bar.paddingRight) * percent / 100f
            val event = MotionEvent.obtain(0, 10, action, x, 60f, 0)
            bar.onTouchEvent(event)
            event.recycle()
        }
        touch(MotionEvent.ACTION_DOWN, 42)
        touch(MotionEvent.ACTION_MOVE, 48)
        assertEquals(50, bar.progress)
        assertTrue(changes.isEmpty())
        touch(MotionEvent.ACTION_UP, 48)
        assertEquals(listOf(50), changes)
        assertTrue(previews.isNotEmpty() && previews.all { it in SpeakerSteps.stops })
        bar.progress = 51
        assertEquals(51, bar.progress)
        assertEquals(1, changes.size)
    }

    @Test fun homeStepButtonsKeepTheOffsetOfAnExternalValue() {
        val holder = LinearLayout(ctx)
        val bar = UiComponents.styledVolumeSeekBar(ctx, Color.BLUE, Color.RED, Color.GRAY, Color.WHITE, false)
        bar.progress = 43
        UiComponents.addVolumeSteps(holder, bar, com.cozyting.app.ui.UiPalette.light(), "speaker") { bar.progress = it }
        holder.getChildAt(2).performClick()
        assertEquals(48, bar.progress)
        holder.getChildAt(0).performClick()
        assertEquals(43, bar.progress)
    }

    private fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
    @Test fun compactAndExpanded() = checkRows("day")
    @Test @Config(qualifiers = "zh-rCN-w360dp-h800dp-night-xxhdpi")
    fun compactAndExpandedDark() = checkRows("night")
    @Test @Config(qualifiers = "en-rUS-w360dp-h800dp-notnight-xxhdpi")
    fun englishRows() = checkRows("en")
    @Test @Config(qualifiers = "ja-rJP-w360dp-h800dp-notnight-xxhdpi")
    fun japaneseRows() = checkRows("ja")

    private fun checkRows(name: String) {
        val controls = RouteControls.state(true, false, true, true, true, true, true, false, true, true)
        val home = PendingIntent.getActivity(ctx, 9, MainActivity.homeIntent(ctx), PendingIntent.FLAG_IMMUTABLE)
        val line = DeviceLine.compose(ctx, "单 App", listOf("客厅·智能家庭屏 10", "卧室·智能家庭屏 10"))
        fun buttons(volume: NoticeVolume?) = NoticeRoutes.view(ctx, controls, home, line, volume)
        val parent = FrameLayout(ctx)
        assertNull(buttons(null).apply(ctx, parent).findViewById<View>(R.id.notice_volume_row))
        for (height in listOf(48, 60, 70, 94)) {
            val view = buttons(row).apply(ctx, parent)
            view.measure(exact(288 * 3), View.MeasureSpec.makeMeasureSpec(height * 3, View.MeasureSpec.AT_MOST))
            view.layout(0,0,view.measuredWidth,view.measuredHeight)
            // Two independent half-dp dimensions may each round up in pixels.
            assertTrue(kotlin.math.abs(minOf(70, height) * 3 - view.height) <= 1)
            val actions = view.findViewById<View>(R.id.notice_switches)
            val rowView = view.findViewById<View>(R.id.notice_volume_row)
            assertTrue("row $height height ${rowView.height}", rowView.height >= 14 * 3)
            assertTrue(actions.height >= 14 * 3)
            assertEquals(view.height, rowView.bottom)
            if (height >= 70) {
                assertTrue(kotlin.math.abs(rowView.height - 18 * 3) <= 1)
                assertEquals(20 * 3, actions.height)
                val progress = view.findViewById<View>(R.id.notice_progress)
                for (id in intArrayOf(R.id.notice_minus, R.id.notice_mute, R.id.notice_plus, R.id.notice_percent)) {
                    val target = view.findViewById<View>(id)
                    val center = (target.height + target.paddingTop - target.paddingBottom) / 2
                    assertTrue(kotlin.math.abs(center - (progress.top + progress.bottom) / 2) <= 1)
                }
                val title = view.findViewById<View>(R.id.notice_title_area)
                val titleY = title.top + title.height / 2f
                val keyY = actions.top + actions.height / 2f
                val meterY = rowView.top + progress.top + progress.height / 2f
                val delta = kotlin.math.abs((keyY - titleY) - (meterY - keyY))
                assertTrue("row center spacing delta $delta", delta <= 3f)
                val above = rowView.top + progress.top - actions.bottom
                val below = view.height + 12 * 3 - rowView.top - progress.bottom
                assertTrue("above=$above below=$below", kotlin.math.abs(above - below) <= 9)
            }
            for (id in intArrayOf(R.id.notice_minus, R.id.notice_plus)) {
                val icon = view.findViewById<android.widget.ImageView>(id)
                assertEquals(31 * 3, icon.width)
                assertEquals(14 * 3, icon.drawable.intrinsicWidth)
                assertTrue(icon.contentDescription.contains("5%"))
            }
            val steps = view.findViewById<LinearLayout>(R.id.notice_steps)
            assertEquals(21, steps.childCount)
            for (i in 0..20) {
                val child = steps.getChildAt(i)
                assertTrue("step $i", child.width >= 10 && child.height > 0 && child.isClickable)
                assertTrue(child.contentDescription.toString().endsWith("${i * 5}%"))
            }
            for (id in intArrayOf(R.id.notice_minus, R.id.notice_plus, R.id.notice_mute,
                R.id.notice_phone, R.id.notice_second, R.id.notice_heading))
                assertTrue(view.findViewById<View>(id).isClickable)
            assertEquals(45, view.findViewById<ProgressBar>(R.id.notice_progress).progress)
            assertEquals("45%", view.findViewById<TextView>(R.id.notice_percent).text.toString())
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(if (name == "night") 0xff1d2026.toInt() else Color.WHITE)
            view.draw(Canvas(bitmap))
            val target = File("build/reports/notice/$name-$height.png")
            target.parentFile?.mkdirs()
            target.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            buttons(row.copy(level = 44, muted = true)).reapply(ctx, view)
            assertEquals(21, steps.childCount)
            assertEquals(44, view.findViewById<ProgressBar>(R.id.notice_progress).progress)
            assertEquals("44%", view.findViewById<TextView>(R.id.notice_percent).text.toString())
        }
    }
}
