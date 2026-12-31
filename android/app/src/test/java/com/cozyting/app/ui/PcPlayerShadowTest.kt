package com.cozyting.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.InsetDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import com.cozyting.app.link.PcPlayerDock
import com.cozyting.app.link.PcPlayerHeader
import com.cozyting.app.link.PcPlayerPage
import com.cozyting.app.link.PlayerKeys
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29, 35], qualifiers = "zh-rCN-w369dp-h750dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PcPlayerShadowTest {
    @Test fun roundSurfacesKeepTheirCentersAndFullWidthHitTargets() {
        val context = RuntimeEnvironment.getApplication()
        fun dp(n: Int) = UiComponents.dp(context, n)
        fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
        val events = mutableListOf<String>()
        val keys = PlayerKeys(context, UiPalette.light()) { command, _ -> events.add(command) }
        for (width in listOf(dp(337), dp(288), dp(400))) {
            val image = Bitmap.createBitmap(width, dp(48), Bitmap.Config.ARGB_8888)
            keys.measure(exact(width), exact(dp(48)))
            keys.layout(0, 0, width, dp(48))
            for (state in listOf("playing", "paused", "idle")) {
                keys.update(state, 7)
                image.eraseColor(Color.TRANSPARENT)
                keys.draw(Canvas(image))
                for (i in 0..2) {
                    val key = keys.getChildAt(i)
                    val disk = requireNotNull((key.background as InsetDrawable).drawable).bounds
                    assertEquals(dp(if (i == 1) 42 else 38), disk.width())
                    assertEquals(disk.width(), disk.height())
                    val expected = width / 2f + (i - 1) * dp(77)
                    assertEquals(expected, key.left + disk.exactCenterX(), 1f)
                    val iconX = key.left + (key.width + key.paddingLeft - key.paddingRight) / 2f
                    assertEquals(expected, iconX, 1f)
                    assertEquals(key.height / 2f, disk.exactCenterY(), 0.5f)
                    assertEquals(dp(48), key.height)
                    assertTrue(key.width > disk.width())
                    assertTrue(key.left + disk.left + dp(16) >= dp(40))
                    assertTrue(width - key.left - disk.right + dp(16) >= dp(40))
                    // Outside the glyph, only the centre button has a resting fill.
                    val x = key.left + disk.centerX() + dp(14)
                    val alpha = Color.alpha(image.getPixel(x, disk.centerY()))
                    if (i == 1) assertTrue(alpha > 0) else assertEquals(0, alpha)
                    assertEquals(state != "idle", key.isEnabled)
                }
                if (state != "idle") assertTrue(keys.getChildAt(1).performClick())
            }
            image.recycle()
        }
        assertEquals(List(3) { listOf("pause", "play") }.flatten(), events)
    }

    @Test fun shadowFollowsPositionAndAvailableSpaceWithoutChangingTheDock() {
        val context = RuntimeEnvironment.getApplication()
        val width = 738
        val height = 1200
        val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
        fun dp(n: Int) = UiComponents.dp(context, n)
        for (dark in listOf(false, true)) {
            val theme = UiPalette.forMode(dark)
            val keys = PlayerKeys(context, theme) { _, _ -> error("Folding must not control media") }
            val dock = PcPlayerDock(context, theme, PcPlayerHeader(context, theme), keys, true) {}
            // A uniform backing makes the shadow opacity measurable independently of the list.
            // ScrollView gives its direct child an unbounded height. Use a measured
            // child within the content frame, like the real list of device cards.
            val list = View(context).apply { setBackgroundColor(Color.WHITE) }
            val content = FrameLayout(context).apply { addView(list, FrameLayout.LayoutParams(-1, dp(900))) }
            val scroll = ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                isVerticalFadingEdgeEnabled = false
                addView(content, FrameLayout.LayoutParams(-1, -2))
            }
            val page = PcPlayerPage(context, scroll, dock, theme)
            fun layout() {
                page.measure(exact(width), exact(height))
                page.layout(0, 0, width, height)
            }
            fun draw() {
                image.eraseColor(Color.WHITE)
                page.draw(canvas)
            }
            fun shade(x: Int, d: Int) = 255 - Color.red(image.getPixel(x, dock.top - d))
            fun at(remainingDp: Int): Int {
                scroll.scrollTo(0, content.height - scroll.height - dp(remainingDp))
                draw()
                return shade(width / 2, 1)
            }
            layout()
            assertEquals(dp(112), dock.height)
            assertEquals(height, dock.bottom)
            assertEquals(dock.top, scroll.bottom)
            assertEquals(dp(900), content.height)
            val full = at(120)
            assertTrue("Top edge needs contrast: shade=$full, scroll=" + scroll.scrollY, full > 10)
            assertTrue(shade(width / 2, dp(3)) in 1 until full)
            assertEquals(0, shade(width / 2, dp(6) + 1))
            assertEquals(shade(12, 1), shade(width - 13, 1))
            assertTrue(shade(1, 1) < full)
            assertEquals(full, at(48))
            val half = at(24)
            assertTrue(half in 1 until full)
            assertTrue(at(12) in 0 until half)
            assertEquals(0, at(0))
            assertEquals(full, at(96))
            assertEquals(dp(112), dock.height)

            // At this height the list fits only when the drawer is closed.
            scroll.scrollTo(0, 0)
            list.layoutParams = FrameLayout.LayoutParams(-1, height - dp(52))
            layout()
            draw()
            assertEquals(full, shade(width / 2, 1))
            assertTrue(dock.handle.performClick())
            layout()
            draw()
            assertEquals(dp(30), dock.height)
            assertEquals(0, shade(width / 2, 1))
            list.layoutParams = FrameLayout.LayoutParams(-1, dp(900))
            layout()
            assertEquals(full, at(80))
            assertEquals(0, at(0))

            dock.visibility = View.GONE
            layout()
            assertEquals(height, scroll.height)
            scroll.scrollTo(0, 0)
            draw()
            assertEquals(Color.WHITE, image.getPixel(width / 2, height - 1))
        }
        image.recycle()
    }
}
